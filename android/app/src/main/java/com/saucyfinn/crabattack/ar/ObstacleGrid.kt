package com.saucyfinn.crabattack.ar

import com.saucyfinn.crabattack.ar.scene.Vec2
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A map of the real room around the sandcastle, seen from above, that the crabs find their way across.
 * Shared with the iPhone version (ARCrabGrid.swift).
 *
 * Points the depth sensor sees (the LiDAR mesh on iPhone, ARCore's depth image on Android) are dropped into
 * square cells on the surface the castle stands on. A cell with points a little above the surface has something in
 * it (a chair leg, a box, the sofa); a cell with points on the surface is clear; on a table, a cell whose points are
 * well below the top is off the edge. Things high above the surface (a table top over the floor) don't block crabs:
 * they walk underneath, but a throw still hits them.
 *
 * All heights are compared at floor size, so on a table everything is divided by the game's scale first.
 */
class ObstacleGrid(
    val centreX: Float,
    val centreZ: Float,
    val surfaceY: Float,
    val scale: Float,
    val onTable: Boolean,
) {
    val cell = CELL * scale
    val size = HALF * 2
    private val n = size * size

    private val obstacle = FloatArray(n)
    private val surface = FloatArray(n)
    private val drop = FloatArray(n)
    private val top = FloatArray(n)          // highest thing seen in the cell, metres above the surface (real size)
    private val blocked = BooleanArray(n)    // something is in the cell
    private val walk = BooleanArray(n)       // a crab can stand here (obstacles grown by a crab's width)

    /** Goes up each time `commit` changes the map, so crabs know to find a new way. */
    var version = 0
        private set
    /** How many cells hold something, for the scan view. */
    var blockedCount = 0
        private set

    // MARK: Cells

    fun index(i: Int, j: Int) = j * size + i
    fun inside(i: Int, j: Int) = i in 0 until size && j in 0 until size
    fun cellX(x: Float) = floor((x - centreX) / cell).toInt() + HALF
    fun cellZ(z: Float) = floor((z - centreZ) / cell).toInt() + HALF
    fun worldX(i: Int) = centreX + (i - HALF + 0.5f) * cell
    fun worldZ(j: Int) = centreZ + (j - HALF + 0.5f) * cell

    fun isWalkable(i: Int, j: Int) = inside(i, j) && walk[index(i, j)]
    fun isBlocked(i: Int, j: Int) = inside(i, j) && blocked[index(i, j)]
    fun walkableAt(x: Float, z: Float) = isWalkable(cellX(x), cellZ(z))
    /** Height (real metres above the surface) of whatever is in the cell under a point, or 0 if it's clear. */
    fun obstacleTopAt(x: Float, z: Float): Float {
        val i = cellX(x); val j = cellZ(z)
        if (!inside(i, j)) return 0f
        val k = index(i, j)
        return if (blocked[k] || top[k] > OVERHEAD * scale) top[k] else 0f
    }

    // MARK: Filling the map

    fun clear() {
        obstacle.fill(0f); surface.fill(0f); drop.fill(0f); top.fill(0f)
    }

    /** Old sightings count for less, so things that were moved away stop blocking (Android's depth image). */
    fun fade(keep: Float) {
        for (k in 0 until n) { obstacle[k] *= keep; surface[k] *= keep; drop[k] *= keep }
    }

    /** One point the depth sensor saw, in world space. */
    fun add(x: Float, y: Float, z: Float, weight: Float = 1f) {
        val i = cellX(x); val j = cellZ(z)
        if (!inside(i, j)) return
        val k = index(i, j)
        val h = (y - surfaceY) / scale        // at floor size
        val minH = if (onTable) TABLE_MIN_HEIGHT else FLOOR_MIN_HEIGHT
        when {
            h > MAX_HEIGHT -> return
            h > OVERHEAD -> top[k] = max(top[k], h * scale)
            h > minH -> { obstacle[k] += weight; top[k] = max(top[k], h * scale) }
            h >= -minH -> surface[k] += weight
            onTable && h < -EDGE_DROP -> drop[k] += weight
        }
    }

    /** A level surface ARKit or ARCore found at the castle's height, in world space: mark it clear. */
    fun addSurface(polygon: List<Vec2>) {
        if (polygon.size < 3) return
        val minX = polygon.minOf { it.x }; val maxX = polygon.maxOf { it.x }
        val minZ = polygon.minOf { it.y }; val maxZ = polygon.maxOf { it.y }
        for (j in max(0, cellZ(minZ)) .. min(size - 1, cellZ(maxZ))) {
            for (i in max(0, cellX(minX)) .. min(size - 1, cellX(maxX))) {
                if (contains(polygon, worldX(i), worldZ(j))) surface[index(i, j)] += 2f
            }
        }
    }

    /** Works out which cells are blocked and walkable from what has been seen. Returns true if anything changed. */
    fun commit(): Boolean {
        var changed = false
        var count = 0
        val raw = BooleanArray(n)
        for (k in 0 until n) {
            raw[k] = obstacle[k] >= 2f && obstacle[k] >= 0.25f * surface[k]
            if (raw[k]) count++
        }
        val ci = cellX(centreX); val cj = cellZ(centreZ)
        val castleCells = (CrabRules.castleRadius * scale / cell).toInt() + 1
        for (j in 0 until size) for (i in 0 until size) {
            val k = index(i, j)
            val nearCastle = abs(i - ci) <= castleCells && abs(j - cj) <= castleCells
            var grown = false
            if (!nearCastle) {
                loop@ for (dj in -GROW..GROW) for (di in -GROW..GROW) {
                    val a = i + di; val b = j + dj
                    if (inside(a, b) && raw[index(a, b)]) { grown = true; break@loop }
                }
            }
            val edge = onTable && drop[k] >= 2f && drop[k] > surface[k]
            val known = surface[k] > 0.5f
            val w = nearCastle || (!grown && !edge && (!onTable || known))
            val b = raw[k] && !nearCastle
            if (w != walk[k] || b != blocked[k]) changed = true
            walk[k] = w; blocked[k] = b
        }
        blockedCount = count
        if (changed) version++
        return changed
    }

    // MARK: Finding a way

    /**
     * The way from one point to the castle round everything in the way, as points to walk to (the last one is the
     * goal itself). Null when there's no way through: the crab then climbs straight over.
     */
    fun findPath(fromX: Float, fromZ: Float, toX: Float, toZ: Float, goalRadius: Float): List<Vec2>? {
        val si = cellX(fromX).coerceIn(0, size - 1); val sj = cellZ(fromZ).coerceIn(0, size - 1)
        val gi = cellX(toX); val gj = cellZ(toZ)
        val goalCells = goalRadius / cell
        val start = index(si, sj)
        val g = FloatArray(n) { Float.MAX_VALUE }
        val from = IntArray(n) { -1 }
        val closed = BooleanArray(n)
        val heap = Heap(n)
        fun h(i: Int, j: Int): Float {
            val dx = abs(i - gi).toFloat(); val dz = abs(j - gj).toFloat()
            return max(dx, dz) + (SQRT2 - 1f) * min(dx, dz)
        }
        g[start] = 0f
        heap.push(start, h(si, sj))
        var end = -1
        var expanded = 0
        while (heap.isNotEmpty()) {
            val k = heap.pop()
            if (closed[k]) continue
            closed[k] = true
            val i = k % size; val j = k / size
            val dx = (i - gi).toFloat(); val dz = (j - gj).toFloat()
            if (dx * dx + dz * dz <= goalCells * goalCells) { end = k; break }
            if (++expanded > n) break
            for (d in 0 until 8) {
                val a = i + DI[d]; val b = j + DJ[d]
                if (!isWalkable(a, b)) continue
                // No cutting corners past something solid.
                if (DI[d] != 0 && DJ[d] != 0 && (!isWalkable(i + DI[d], j) || !isWalkable(i, j + DJ[d]))) continue
                val nk = index(a, b)
                if (closed[nk]) continue
                val cost = g[k] + if (DI[d] != 0 && DJ[d] != 0) SQRT2 else 1f
                if (cost < g[nk]) {
                    g[nk] = cost; from[nk] = k
                    heap.push(nk, cost + h(a, b))
                }
            }
        }
        if (end < 0) return null
        val cells = ArrayList<Int>()
        var k = end
        while (k >= 0) { cells.add(k); k = from[k] }
        cells.reverse()
        // Pull the string tight: skip every corner the crab can see past.
        val out = ArrayList<Vec2>()
        var at = 0
        while (at < cells.size - 1) {
            var next = cells.size - 1
            while (next > at + 1 && !clearLine(cells[at], cells[next])) next--
            if (next < cells.size - 1) out.add(Vec2(worldX(cells[next] % size), worldZ(cells[next] / size)))
            at = next
        }
        out.add(Vec2(toX, toZ))
        return out
    }

    /** True if every cell on the straight line between two cells is walkable. */
    fun clearLine(a: Int, b: Int): Boolean {
        val x0 = a % size + 0.5f; val y0 = a / size + 0.5f
        val x1 = b % size + 0.5f; val y1 = b / size + 0.5f
        val steps = (max(abs(x1 - x0), abs(y1 - y0)) * 2).toInt() + 1
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            val i = floor(x0 + (x1 - x0) * t).toInt(); val j = floor(y0 + (y1 - y0) * t).toInt()
            if (!isWalkable(i, j)) return false
        }
        return true
    }

    private class Heap(capacity: Int) {
        private var keys = IntArray(minOf(capacity, 4096))
        private var prio = FloatArray(keys.size)
        private var count = 0
        fun isNotEmpty() = count > 0
        fun push(k: Int, p: Float) {
            if (count == keys.size) { keys = keys.copyOf(count * 2); prio = prio.copyOf(count * 2) }
            var c = count++
            while (c > 0) {
                val parent = (c - 1) / 2
                if (prio[parent] <= p) break
                keys[c] = keys[parent]; prio[c] = prio[parent]; c = parent
            }
            keys[c] = k; prio[c] = p
        }
        fun pop(): Int {
            val top = keys[0]
            val k = keys[--count]; val p = prio[count]
            var c = 0
            while (true) {
                var child = c * 2 + 1
                if (child >= count) break
                if (child + 1 < count && prio[child + 1] < prio[child]) child++
                if (prio[child] >= p) break
                keys[c] = keys[child]; prio[c] = prio[child]; c = child
            }
            keys[c] = k; prio[c] = p
            return top
        }
    }

    companion object {
        /** 5 cm cells, 120 across: 6 m square on the floor, about 2 m on a table. */
        const val CELL = 0.05f
        const val HALF = 60
        /** Anything lower than this (rugs, the sensor's noise) doesn't count. On a table the scale makes it about 2.5 cm. */
        const val FLOOR_MIN_HEIGHT = 0.05f
        const val TABLE_MIN_HEIGHT = 0.07f
        /** Crabs walk under anything higher than this (at floor size). */
        const val OVERHEAD = 0.25f
        const val MAX_HEIGHT = 2.2f
        /** On a table, points this far below the top (at floor size) are over the edge. */
        const val EDGE_DROP = 0.15f
        /** Obstacles grow by this many cells so crabs keep their legs clear. */
        const val GROW = 1
        private const val SQRT2 = 1.4142135f
        private val DI = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
        private val DJ = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)

        fun contains(poly: List<Vec2>, x: Float, z: Float): Boolean {
            var inside = false
            var j = poly.size - 1
            for (i in poly.indices) {
                val a = poly[i]; val b = poly[j]
                if ((a.y > z) != (b.y > z) && x < (b.x - a.x) * (z - a.y) / (b.y - a.y) + a.x) inside = !inside
                j = i
            }
            return inside
        }

        @Suppress("unused") private fun len(x: Float, y: Float) = sqrt(x * x + y * y)
    }
}
