import simd

/// A map of the real room around the sandcastle, seen from above, that the crabs find their way across.
/// Shared with the Android version (ObstacleGrid.kt); see there for the full story.
///
/// Points the depth sensor sees (the LiDAR scene mesh here) are dropped into square cells on the surface the castle
/// stands on. Points a little above the surface block the cell (a chair leg, a box, the sofa); points on the surface
/// clear it; on a table, points well below the top are off the edge. Things high above the surface (a table top over
/// the floor) don't block crabs, who walk underneath, but a throw still hits them.
final class ARCrabGrid {
    static let cellSize: Float = 0.05
    static let half = 60
    static let floorMinHeight: Float = 0.05
    static let tableMinHeight: Float = 0.07
    static let overhead: Float = 0.25
    static let maxHeight: Float = 2.2
    static let edgeDrop: Float = 0.15
    static let grow = 1

    let centreX: Float
    let centreZ: Float
    let surfaceY: Float
    let scale: Float
    let onTable: Bool
    let cell: Float
    let size = ARCrabGrid.half * 2
    private let n: Int

    private var obstacle: [Float]
    private var surface: [Float]
    private var drop: [Float]
    private var top: [Float]
    private var blocked: [Bool]
    private var walk: [Bool]

    /// Goes up each time `commit` changes the map, so crabs know to find a new way.
    private(set) var version = 0
    private(set) var blockedCount = 0

    init(centreX: Float, centreZ: Float, surfaceY: Float, scale: Float, onTable: Bool) {
        self.centreX = centreX; self.centreZ = centreZ; self.surfaceY = surfaceY
        self.scale = scale; self.onTable = onTable
        cell = Self.cellSize * scale
        n = size * size
        obstacle = Array(repeating: 0, count: n)
        surface = Array(repeating: 0, count: n)
        drop = Array(repeating: 0, count: n)
        top = Array(repeating: 0, count: n)
        blocked = Array(repeating: false, count: n)
        walk = Array(repeating: false, count: n)
    }

    // MARK: Cells

    func index(_ i: Int, _ j: Int) -> Int { j * size + i }
    func inside(_ i: Int, _ j: Int) -> Bool { i >= 0 && i < size && j >= 0 && j < size }
    func cellX(_ x: Float) -> Int { Self.cellIndex((x - centreX) / cell) }
    func cellZ(_ z: Float) -> Int { Self.cellIndex((z - centreZ) / cell) }
    /// Int(Float) traps on NaN or huge values, so anything silly lands far outside the grid instead.
    private static func cellIndex(_ f: Float) -> Int {
        guard f.isFinite, abs(f) < 100_000 else { return -100_000 }
        return Int(f.rounded(.down)) + half
    }
    func worldX(_ i: Int) -> Float { centreX + (Float(i - Self.half) + 0.5) * cell }
    func worldZ(_ j: Int) -> Float { centreZ + (Float(j - Self.half) + 0.5) * cell }

    func isWalkable(_ i: Int, _ j: Int) -> Bool { inside(i, j) && walk[index(i, j)] }
    func isBlocked(_ i: Int, _ j: Int) -> Bool { inside(i, j) && blocked[index(i, j)] }
    func walkable(at p: SIMD2<Float>) -> Bool { isWalkable(cellX(p.x), cellZ(p.y)) }

    /// Height (real metres above the surface) of whatever is in the cell under a point, or 0 if it's clear.
    func obstacleTop(x: Float, z: Float) -> Float {
        let i = cellX(x), j = cellZ(z)
        guard inside(i, j) else { return 0 }
        let k = index(i, j)
        return blocked[k] || top[k] > Self.overhead * scale ? top[k] : 0
    }

    // MARK: Filling the map

    func clear() {
        for k in 0..<n { obstacle[k] = 0; surface[k] = 0; drop[k] = 0; top[k] = 0 }
    }

    /// Old sightings count for less, so things that were moved stop blocking.
    func fade(_ keep: Float) {
        for k in 0..<n { obstacle[k] *= keep; surface[k] *= keep; drop[k] *= keep }
    }

    /// One point the depth sensor saw, in world space.
    func add(_ x: Float, _ y: Float, _ z: Float, weight: Float = 1) {
        let i = cellX(x), j = cellZ(z)
        guard inside(i, j) else { return }
        let k = index(i, j)
        let h = (y - surfaceY) / scale
        let minH = onTable ? Self.tableMinHeight : Self.floorMinHeight
        if h > Self.maxHeight { return }
        if h > Self.overhead { top[k] = max(top[k], h * scale) }
        else if h > minH { obstacle[k] += weight; top[k] = max(top[k], h * scale) }
        else if h >= -minH { surface[k] += weight }
        else if onTable && h < -Self.edgeDrop { drop[k] += weight }
    }

    /// A level surface ARKit found at the castle's height, in world space (x, z): mark it clear.
    func addSurface(_ polygon: [SIMD2<Float>]) {
        guard polygon.count >= 3 else { return }
        let xs = polygon.map(\.x), zs = polygon.map(\.y)
        let i0 = max(0, cellX(xs.min()!)), i1 = min(size - 1, cellX(xs.max()!))
        let j0 = max(0, cellZ(zs.min()!)), j1 = min(size - 1, cellZ(zs.max()!))
        guard i0 <= i1, j0 <= j1 else { return }
        for j in j0...j1 {
            for i in i0...i1 where Self.contains(polygon, worldX(i), worldZ(j)) {
                surface[index(i, j)] += 2
            }
        }
    }

    /// Works out which cells are blocked and walkable from what has been seen. Returns true if anything changed.
    @discardableResult
    func commit() -> Bool {
        var changed = false
        var count = 0
        var raw = Array(repeating: false, count: n)
        for k in 0..<n {
            raw[k] = obstacle[k] >= 2 && obstacle[k] >= 0.25 * surface[k]
            if raw[k] { count += 1 }
        }
        let ci = cellX(centreX), cj = cellZ(centreZ)
        let castleCells = Int(CrabRules.castleRadius * scale / cell) + 1
        for j in 0..<size {
            for i in 0..<size {
                let k = index(i, j)
                let nearCastle = abs(i - ci) <= castleCells && abs(j - cj) <= castleCells
                var grown = false
                if !nearCastle {
                    outer: for dj in -Self.grow...Self.grow {
                        for di in -Self.grow...Self.grow {
                            let a = i + di, b = j + dj
                            if inside(a, b) && raw[index(a, b)] { grown = true; break outer }
                        }
                    }
                }
                let edge = onTable && drop[k] >= 2 && drop[k] > surface[k]
                let known = surface[k] > 0.5
                let w = nearCastle || (!grown && !edge && (!onTable || known))
                let b = raw[k] && !nearCastle
                if w != walk[k] || b != blocked[k] { changed = true }
                walk[k] = w; blocked[k] = b
            }
        }
        blockedCount = count
        if changed { version += 1 }
        return changed
    }

    // MARK: Finding a way

    /// The way from one point to the castle round everything in the way, as points to walk to (the last one is the
    /// goal itself). Nil when there's no way through: the crab then climbs straight over.
    func findPath(from: SIMD2<Float>, to goal: SIMD2<Float>, goalRadius: Float) -> [SIMD2<Float>]? {
        let si = min(max(cellX(from.x), 0), size - 1), sj = min(max(cellZ(from.y), 0), size - 1)
        let gi = cellX(goal.x), gj = cellZ(goal.y)
        let goalCells = goalRadius / cell
        let start = index(si, sj)
        var g = Array(repeating: Float.greatestFiniteMagnitude, count: n)
        var cameFrom = Array(repeating: -1, count: n)
        var closed = Array(repeating: false, count: n)
        var heap = Heap()
        func h(_ i: Int, _ j: Int) -> Float {
            let dx = Float(abs(i - gi)), dz = Float(abs(j - gj))
            return max(dx, dz) + (Self.sqrt2 - 1) * min(dx, dz)
        }
        g[start] = 0
        heap.push(start, h(si, sj))
        var end = -1
        var expanded = 0
        while let k = heap.pop() {
            if closed[k] { continue }
            closed[k] = true
            let i = k % size, j = k / size
            let dx = Float(i - gi), dz = Float(j - gj)
            if dx * dx + dz * dz <= goalCells * goalCells { end = k; break }
            expanded += 1
            if expanded > n { break }
            for d in 0..<8 {
                let a = i + Self.di[d], b = j + Self.dj[d]
                guard isWalkable(a, b) else { continue }
                if Self.di[d] != 0 && Self.dj[d] != 0 && (!isWalkable(i + Self.di[d], j) || !isWalkable(i, j + Self.dj[d])) { continue }
                let nk = index(a, b)
                if closed[nk] { continue }
                let cost = g[k] + (Self.di[d] != 0 && Self.dj[d] != 0 ? Self.sqrt2 : 1)
                if cost < g[nk] {
                    g[nk] = cost; cameFrom[nk] = k
                    heap.push(nk, cost + h(a, b))
                }
            }
        }
        guard end >= 0 else { return nil }
        var cells: [Int] = []
        var k = end
        while k >= 0 { cells.append(k); k = cameFrom[k] }
        cells.reverse()
        var out: [SIMD2<Float>] = []
        var at = 0
        while at < cells.count - 1 {
            var next = cells.count - 1
            while next > at + 1 && !clearLine(cells[at], cells[next]) { next -= 1 }
            if next < cells.count - 1 { out.append(SIMD2(worldX(cells[next] % size), worldZ(cells[next] / size))) }
            at = next
        }
        out.append(goal)
        return out
    }

    /// True if every cell on the straight line between two cells is walkable.
    func clearLine(_ a: Int, _ b: Int) -> Bool {
        let x0 = Float(a % size) + 0.5, y0 = Float(a / size) + 0.5
        let x1 = Float(b % size) + 0.5, y1 = Float(b / size) + 0.5
        let steps = Int(max(abs(x1 - x0), abs(y1 - y0)) * 2) + 1
        for s in 0...steps {
            let t = Float(s) / Float(steps)
            let i = Int((x0 + (x1 - x0) * t).rounded(.down)), j = Int((y0 + (y1 - y0) * t).rounded(.down))
            if !isWalkable(i, j) { return false }
        }
        return true
    }

    private struct Heap {
        private var keys: [Int] = []
        private var prio: [Float] = []
        mutating func push(_ k: Int, _ p: Float) {
            keys.append(k); prio.append(p)
            var c = keys.count - 1
            while c > 0 {
                let parent = (c - 1) / 2
                if prio[parent] <= prio[c] { break }
                keys.swapAt(c, parent); prio.swapAt(c, parent); c = parent
            }
        }
        mutating func pop() -> Int? {
            guard !keys.isEmpty else { return nil }
            let top = keys[0]
            keys.swapAt(0, keys.count - 1); prio.swapAt(0, prio.count - 1)
            keys.removeLast(); prio.removeLast()
            var c = 0
            while true {
                var child = c * 2 + 1
                if child >= keys.count { break }
                if child + 1 < keys.count && prio[child + 1] < prio[child] { child += 1 }
                if prio[child] >= prio[c] { break }
                keys.swapAt(c, child); prio.swapAt(c, child); c = child
            }
            return top
        }
    }

    private static let sqrt2: Float = 1.4142135
    private static let di = [1, -1, 0, 0, 1, 1, -1, -1]
    private static let dj = [0, 0, 1, -1, 1, -1, 1, -1]

    static func contains(_ poly: [SIMD2<Float>], _ x: Float, _ z: Float) -> Bool {
        var inside = false
        var j = poly.count - 1
        for i in poly.indices {
            let a = poly[i], b = poly[j]
            if (a.y > z) != (b.y > z) && x < (b.x - a.x) * (z - a.y) / (b.y - a.y) + a.x { inside.toggle() }
            j = i
        }
        return inside
    }
}
