import ARKit
import SceneKit
import SwiftUI
import UIKit

/// Vibration, which the landing page's 📳 button turns on and off.
enum Haptics {
    static var on: Bool {
        get { UserDefaults.standard.object(forKey: "crabAR-haptics") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "crabAR-haptics") }
    }
    static func impact(_ style: UIImpactFeedbackGenerator.FeedbackStyle) { if on { UIImpactFeedbackGenerator(style: style).impactOccurred() } }
    static func notify(_ type: UINotificationFeedbackGenerator.FeedbackType) { if on { UINotificationFeedbackGenerator().notificationOccurred(type) } }
}

/// A game left part-way through, so the landing page can offer Continue. Kept per difficulty.
struct ARSavedGame {
    var round: Int
    var score: Int
    /// Prizes won and not used up (ones on the floor come back, as the floor may be somewhere else next time).
    var prizes: [ARPrize] = []

    static func load(_ mode: ARMode) -> ARSavedGame? {
        let d = UserDefaults.standard
        let r = d.integer(forKey: mode.key("crabAR-savedRound"))
        let names = (d.string(forKey: mode.key("crabAR-savedPrizes")) ?? "").split(separator: "|").map(String.init)
        return r > 0 ? ARSavedGame(round: r, score: d.integer(forKey: mode.key("crabAR-savedScore")),
                                   prizes: names.compactMap(ARPrize.named)) : nil
    }
    static func save(_ game: ARSavedGame?, _ mode: ARMode) {
        let d = UserDefaults.standard
        d.set(game?.round ?? 0, forKey: mode.key("crabAR-savedRound"))
        d.set(game?.score ?? 0, forKey: mode.key("crabAR-savedScore"))
        d.set((game?.prizes ?? []).map(\.name).joined(separator: "|"), forKey: mode.key("crabAR-savedPrizes"))
    }
}

/// What the on-screen display shows.
struct ARCrabHud: Equatable {
    enum Phase { case placing, ready, playing, cleared, over }
    var phase: Phase = .placing
    var round = 1
    var roundName = ""
    var score = 0
    var best = 0
    var hearts = CrabRules.hearts
    var crabsLeft = 0
    var ammo: Ammo = .jandal
    var ammoReady: Double = 1
    var canSwitchAmmo = false
    var message = ""
    var hint = ""
    var title = ""
    var detail = ""
    var primary = ""
    var secondary = ""
    var canPlace = false
    var lidar = false
    var paused = false
    /// Prizes won but not yet on the floor (shown before a round), and the one being placed.
    var tray: [TrayItem] = []
    var placing: String?
    /// At Christmas a cleared round's prize comes in a cracker: true until it's pulled.
    var cracker = false
    /// The prize just won, shown on the round's card once it's out of the cracker.
    var won = ""

    struct TrayItem: Equatable, Identifiable {
        var id: Int
        var emoji: String
        var name: String
    }
    /// Markers at the screen's edge pointing to crabs you can't see.
    var arrows: [Arrow] = []

    struct Arrow: Equatable, Identifiable {
        var id: Int
        var x: Double
        var y: Double
        var angle: Double      // radians, the way to turn to see it (0 = right, π/2 = down)
        var count: Int
        var king: Bool
    }
}

/// Crab Attack AR, iPhone. ARKit tracks the room; on iPhones with LiDAR its scene mesh is both the crabs' map of the
/// furniture and an invisible screen that hides them behind it. The game runs on the main thread, once a frame.
/// The Android version is CrabGame.kt and follows the same rules.
final class ARCrabGame: NSObject, ObservableObject, ARSCNViewDelegate {
    @Published private(set) var hud = ARCrabHud()

    let mode: ARMode
    let towel: ARTowel
    /// The round (and score) the castle starts at: 1, or where a saved game left off.
    private var startAt: ARSavedGame

    init(mode: ARMode = .beachSports, towel: ARTowel = .beach, from saved: ARSavedGame? = nil) {
        self.mode = mode
        self.towel = towel
        startAt = saved ?? ARSavedGame(round: 1, score: 0)
        owned = saved?.prizes ?? []
        super.init()
        best = UserDefaults.standard.integer(forKey: mode.key("crabAR-best"))
    }

    static let lidar = ARWorldTrackingConfiguration.supportsSceneReconstruction(.mesh)
    static var supported: Bool { ARWorldTrackingConfiguration.isSupported }

    private weak var view: ARSCNView?
    private var root: SCNNode? { view?.scene.rootNode }

    // MARK: State

    private typealias Phase = ARCrabHud.Phase
    private var phase: Phase = .placing
    private var round = 1
    private var score = 0
    private var scoreAtRoundStart = 0
    private var hearts = CrabRules.hearts
    private var best = 0
    private var paused = false

    // Prizes
    private var owned: [ARPrize] = []
    private final class Placed {
        let prize: ARPrize
        let node: SCNNode
        let pos: SIMD2<Float>
        var left: Int
        var passed = Set<ObjectIdentifier>()
        init(prize: ARPrize, node: SCNNode, pos: SIMD2<Float>) { self.prize = prize; self.node = node; self.pos = pos; left = prize.uses }
    }
    private var placed: [Placed] = []
    private var placing: ARPrize?
    private var won: ARPrize?
    private var crackerClosed = false
    private var clearedDetail = ""
    private var message = ""
    private var messageUntil: TimeInterval = 0
    private var title = "", detail = "", primary = "", secondary = ""
    private var scanOn = false

    private var castle: SCNNode?
    private var castlePos = SIMD3<Float>(0, 0, 0)
    private var s: Float = 1
    private var onTable = false
    private var seaDir = SIMD2<Float>(0, -1)
    private var grid: ARCrabGrid?
    private var floorY: Float?
    private var reticle: SCNNode?
    private var reticleAt: SIMD3<Float>?
    private var aimRing: SCNNode?
    private var scanNode: SCNNode?
    private var scanVersion = -1
    private var mapTimer: TimeInterval = 0
    private var mapping = false

    private final class Crab {
        let node: SCNNode
        let kind: CrabKind
        var pos: SIMD2<Float>
        var hp: Int
        var y: Float = 0
        var path: [SIMD2<Float>]?
        var step = 0
        var plannedFor = -1
        var planAt: TimeInterval = 0
        var climbing = false
        var stun: TimeInterval = 0
        var knock = SIMD2<Float>(0, 0)
        var hopIn = 1.5 + Double.random(in: 0...2)
        var hop: TimeInterval = 0
        var hopFrom = SIMD2<Float>(0, 0), hopTo = SIMD2<Float>(0, 0)
        var walk = Float.random(in: 0...6)
        var dead = false
        var popup = false
        var popupAge: TimeInterval = 0
        var heading: Float = 0
        var held: TimeInterval = 0
        init(node: SCNNode, kind: CrabKind, pos: SIMD2<Float>) { self.node = node; self.kind = kind; self.pos = pos; hp = kind.hp }
    }
    private var crabs: [Crab] = []

    private final class Shot {
        let node: SCNNode
        let ammo: Ammo
        var pos: SIMD3<Float>
        var vel: SIMD3<Float>
        var bounces = 0
        var hits = 0
        var hit = Set<ObjectIdentifier>()
        var age: TimeInterval = 0
        var resting: TimeInterval = 0
        var done = false
        var spin = SIMD3<Float>(.random(in: -6...6), .random(in: -6...6), .random(in: -6...6))
        init(node: SCNNode, ammo: Ammo, pos: SIMD3<Float>, vel: SIMD3<Float>) { self.node = node; self.ammo = ammo; self.pos = pos; self.vel = vel }
    }
    private var shots: [Shot] = []

    private struct Pending { var at: TimeInterval; var kind: CrabKind; var angle: Float }
    private var pending: [Pending] = []
    private var surgesDone = 0
    private var surgeIn: TimeInterval = 0
    private var popupsLeft = 0
    private var popupIn: TimeInterval = 0
    private var roundTime: TimeInterval = 0

    private var ammo: Ammo = .jandal
    private var rechargeUntil: TimeInterval = 0
    private var chain = 0
    private var lastKill: TimeInterval = -10
    private var samples: [(p: CGPoint, t: TimeInterval)] = []
    private var touching = false
    private var swatted = Set<ObjectIdentifier>()
    private let trail = CAShapeLayer()

    private var lastTick: TimeInterval = 0
    private var now: TimeInterval = 0
    private var hudTimer: TimeInterval = 0

    // MARK: Session

    func attach(to view: ARSCNView) {
        self.view = view
        view.delegate = self
        view.scene = SCNScene()
        view.autoenablesDefaultLighting = true
        view.automaticallyUpdatesLighting = true
        view.rendersContinuously = true
        let press = UILongPressGestureRecognizer(target: self, action: #selector(handleTouch(_:)))
        press.minimumPressDuration = 0
        press.cancelsTouchesInView = false
        view.addGestureRecognizer(press)
        // The towel's swish: a short trail behind the finger.
        trail.strokeColor = UIColor(red: 1, green: 189 / 255, blue: 132 / 255, alpha: 0.85).cgColor
        trail.fillColor = nil
        trail.lineWidth = 14
        trail.lineCap = .round
        trail.lineJoin = .round
        view.layer.addSublayer(trail)
        guard Self.supported else {
            message = "AR needs a real iPhone. It won't run in the Simulator."
            return
        }
        let config = ARWorldTrackingConfiguration()
        config.planeDetection = [.horizontal, .vertical]
        config.environmentTexturing = .automatic
        if Self.lidar {
            // LiDAR: a live mesh of the room, for the crabs' map and to hide them behind real things.
            config.sceneReconstruction = .mesh
        } else if ARWorldTrackingConfiguration.supportsFrameSemantics(.personSegmentationWithDepth) {
            config.frameSemantics.insert(.personSegmentationWithDepth)
        }
        view.session.run(config)
    }

    func pause() { view?.session.pause() }

    func resume() {
        guard let view, Self.supported, let config = view.session.configuration else { return }
        view.session.run(config)
    }

    // MARK: ARSCNViewDelegate (render thread)

    func renderer(_ renderer: SCNSceneRenderer, updateAtTime time: TimeInterval) {
        DispatchQueue.main.async { [weak self] in self?.tick(time) }
    }

    func renderer(_ renderer: SCNSceneRenderer, nodeFor anchor: ARAnchor) -> SCNNode? {
        guard let mesh = anchor as? ARMeshAnchor else { return nil }
        let node = SCNNode(geometry: ARCrabModels.occluder(for: mesh))
        node.renderingOrder = -10
        return node
    }

    func renderer(_ renderer: SCNSceneRenderer, didUpdate node: SCNNode, for anchor: ARAnchor) {
        guard let mesh = anchor as? ARMeshAnchor else { return }
        node.geometry = ARCrabModels.occluder(for: mesh)
    }

    // MARK: Frame

    private func tick(_ time: TimeInterval) {
        let dt = lastTick == 0 ? 0 : min(time - lastTick, 0.05)
        guard dt >= 0 else { return }
        lastTick = time
        if paused { return }
        now += dt
        switch phase {
        case .placing: updateReticle()
        case .playing: spawn(dt); moveCrabs(dt); moveShots(dt)
        case .ready, .cleared, .over: moveCrabs(dt); moveShots(dt)
        }
        mapTimer -= dt
        if grid != nil && mapTimer <= 0 { mapTimer = Self.lidar ? 1.0 : 0.3; updateMap() }
        hudTimer -= dt
        if hudTimer <= 0 { hudTimer = 0.1; pushHud() }
    }

    // MARK: Map of the room

    private func updateMap() {
        guard let grid, let frame = view?.session.currentFrame, !mapping else { return }
        let planes = frame.anchors.compactMap { $0 as? ARPlaneAnchor }
        if Self.lidar {
            // Every vertex of the LiDAR mesh near the castle, gathered off the main thread.
            let meshes = frame.anchors.compactMap { $0 as? ARMeshAnchor }
            let centre = SIMD2(grid.centreX, grid.centreZ)
            let reach = Float(ARCrabGrid.half) * grid.cell
            mapping = true
            let target = grid
            DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                var points: [SIMD3<Float>] = []
                for anchor in meshes {
                    let v = anchor.geometry.vertices
                    let m = anchor.transform
                    let base = v.buffer.contents().advanced(by: v.offset)
                    for i in 0..<v.count {
                        let p = base.advanced(by: v.stride * i).assumingMemoryBound(to: Float.self)
                        let w = m * SIMD4(p[0], p[1], p[2], 1)
                        if abs(w.x - centre.x) < reach && abs(w.z - centre.y) < reach { points.append(SIMD3(w.x, w.y, w.z)) }
                    }
                }
                DispatchQueue.main.async {
                    guard let self else { return }
                    self.mapping = false
                    guard let grid = self.grid, grid === target else { return }
                    grid.clear()
                    for p in points { grid.add(p.x, p.y, p.z) }
                    self.addPlanes(planes, to: grid)
                    grid.commit()
                    self.refreshScan()
                }
            }
        } else {
            // No LiDAR: the feature points ARKit tracks, and the surfaces it has found.
            grid.fade(0.985)
            for p in frame.rawFeaturePoints?.points ?? [] { grid.add(p.x, p.y, p.z, weight: 0.5) }
            addPlanes(planes, to: grid)
            grid.commit()
            refreshScan()
        }
    }

    private func addPlanes(_ planes: [ARPlaneAnchor], to grid: ARCrabGrid) {
        for plane in planes {
            let outline = plane.geometry.boundaryVertices.map { v -> SIMD3<Float> in
                let w = plane.transform * SIMD4(v.x, v.y, v.z, 1)
                return SIMD3(w.x, w.y, w.z)
            }
            guard outline.count >= 3 else { continue }
            if plane.alignment == .horizontal {
                if abs(plane.transform.columns.3.y - grid.surfaceY) < 0.03 { grid.addSurface(outline.map { SIMD2($0.x, $0.z) }) }
            } else {
                // A wall: block a strip along its foot.
                for a in outline.indices {
                    let c0 = outline[a], c1 = outline[(a + 1) % outline.count]
                    let steps = min(max(Int(simd_distance(SIMD2(c0.x, c0.z), SIMD2(c1.x, c1.z)) / (grid.cell * 0.5)), 1), 400)
                    for k in 0...steps {
                        let q = c0 + (c1 - c0) * (Float(k) / Float(steps))
                        grid.add(q.x, grid.surfaceY + 0.1 * grid.scale, q.z, weight: 0.5)
                    }
                }
            }
        }
    }

    private func refreshScan() {
        guard let grid else { return }
        if !scanOn { scanNode?.removeFromParentNode(); scanNode = nil; return }
        if grid.version == scanVersion && scanNode != nil { return }
        scanVersion = grid.version
        scanNode?.removeFromParentNode()
        scanNode = ARCrabModels.scanTiles(grid)
        if let scanNode { root?.addChildNode(scanNode) }
    }

    // MARK: Placing the castle

    private func updateReticle() {
        guard let view else { return }
        let centre = CGPoint(x: view.bounds.midX, y: view.bounds.midY)
        var found: ARRaycastResult?
        for target in [ARRaycastQuery.Target.existingPlaneGeometry, .estimatedPlane] {
            if let query = view.raycastQuery(from: centre, allowing: target, alignment: .horizontal),
               let result = view.session.raycast(query).first { found = result; break }
        }
        // The floor: the lowest level surface well below the phone.
        if let frame = view.session.currentFrame, let cam = view.pointOfView?.simdWorldPosition {
            floorY = frame.anchors.compactMap { $0 as? ARPlaneAnchor }
                .filter { $0.alignment == .horizontal && $0.transform.columns.3.y < cam.y - 0.5 }
                .map { $0.transform.columns.3.y }.min()
        }
        guard let result = found else { reticleAt = nil; reticle?.isHidden = true; return }
        let p = SIMD3<Float>(result.worldTransform.columns.3.x, result.worldTransform.columns.3.y, result.worldTransform.columns.3.z)
        reticleAt = p
        if reticle == nil {
            let r = ARCrabModels.ring(radius: 0.2, colour: .systemYellow)
            root?.addChildNode(r)
            reticle = r
        }
        reticle?.isHidden = false
        reticle?.simdWorldPosition = p + SIMD3(0, 0.003, 0)
        let table = isTable(p)
        reticle?.simdScale = SIMD3(repeating: table ? CrabRules.tableScale : 1)
        message = table ? "Tabletop beach! Tap to build your sandcastle here." : "Tap to build your sandcastle on the floor."
    }

    private func isTable(_ at: SIMD3<Float>) -> Bool {
        if let floorY { return at.y - floorY > 0.3 }
        let camY = view?.pointOfView?.simdWorldPosition.y ?? at.y + 1.4
        return camY - at.y < 0.8
    }

    private func place() {
        guard let at = reticleAt, let pov = view?.pointOfView else { return }
        reticle?.removeFromParentNode(); reticle = nil
        onTable = isTable(at)
        s = onTable ? CrabRules.tableScale : 1
        castlePos = at
        let toCastle = SIMD2(at.x - pov.simdWorldPosition.x, at.z - pov.simdWorldPosition.z)
        seaDir = simd_length(toCastle) > 0.01 ? simd_normalize(toCastle) : SIMD2(0, -1)
        let c = ARCrabModels.castle()
        c.simdPosition = at
        c.eulerAngles.y = atan2(-seaDir.x, -seaDir.y)   // the door faces you
        c.simdScale = SIMD3(repeating: 0.01)
        let grow = SCNAction.scale(to: CGFloat(s), duration: 0.4)
        grow.timingMode = .easeOut
        c.runAction(grow)
        root?.addChildNode(c)
        castle = c
        grid = ARCrabGrid(centreX: at.x, centreZ: at.z, surfaceY: at.y, scale: s, onTable: onTable)
        grid?.commit()
        mapTimer = 0
        Haptics.impact(.medium)
        score = startAt.score
        startRound(startAt.round, fresh: false)
    }

    // MARK: Rounds

    private func startRound(_ n: Int, fresh: Bool) {
        clearCrabs()
        round = n
        if fresh { score = 0; owned.removeAll(); clearPlaced(returning: false) }
        placing = nil
        won = nil
        crackerClosed = false
        scoreAtRoundStart = score
        hearts = CrabRules.hearts
        let r = CrabRules.round(n)
        if ammo.unlockRound > n && CrabRules.lap(n) == 0 { ammo = .jandal }
        phase = .ready
        title = "Round \(n) · \(r.name)"
        detail = r.news + (n == 1 ? "\n\nWalk round the castle first, so the crabs know their way round your furniture." : "")
        primary = "Start round"
        secondary = ""
        saveProgress()
    }

    private func begin() {
        let r = CrabRules.round(round)
        phase = .playing
        title = ""; detail = ""; primary = ""; secondary = ""
        surgesDone = 0
        surgeIn = 1.5
        pending.removeAll()
        popupsLeft = Int(Float(r.popups) * CrabRules.countScale(round) * mode.pack)
        popupIn = 1
        roundTime = 0
        notice("Round \(round) · \(r.name)")
    }

    private func spawn(_ dt: TimeInterval) {
        let r = CrabRules.round(round)
        roundTime += dt
        if r.popups > 0 {
            popupIn -= dt
            if popupsLeft > 0 && popupIn <= 0 {
                popupsLeft -= 1
                spawnPopup()
                let total = max(1, Int(Float(r.popups) * CrabRules.countScale(round) * mode.pack))
                let progress = 1 - Double(popupsLeft) / Double(total)
                popupIn = (1.2 - 0.6 * progress) * mode.gap / Double(CrabRules.speedScale(round))
            }
            if popupsLeft == 0 && !crabs.contains(where: { !$0.dead }) { roundCleared() }
            return
        }
        surgeIn -= dt
        if surgeIn <= 0 && surgesDone < r.surges {
            surgeIn = r.gap * mode.gap
            let count = max(1, Int(Float(r.perSurge) * CrabRules.countScale(round) * mode.pack))
            let half = r.arc * .pi / 180
            let centre = Float.random(in: -1...1) * half
            let last = surgesDone >= r.surges - 2
            let kings = last && r.lastKings > 0 ? r.lastKings : r.kings
            for k in 0..<count {
                let kind: CrabKind
                if k >= count - kings { kind = .king }
                else if Float.random(in: 0..<1) < r.shell { kind = .shell }
                else if Float.random(in: 0..<1) < r.jumpy { kind = .jumpy }
                else { kind = .normal }
                let angle = r.train ? centre : min(max(centre + Float.random(in: -0.3...0.3), -half), half)
                pending.append(Pending(at: roundTime + Double(k) * CrabRules.stagger * (r.train ? 1.4 : 1), kind: kind, angle: angle))
            }
            surgesDone += 1
            warnIfUnseen(Self.rotate(seaDir, centre))
        }
        let due = pending.filter { $0.at <= roundTime }
        pending.removeAll { $0.at <= roundTime }
        for p in due { spawnCrab(p.kind, angle: p.angle) }
        if surgesDone >= r.surges && pending.isEmpty && !crabs.contains(where: { !$0.dead }) { roundCleared() }
    }

    private func spawnCrab(_ kind: CrabKind, angle: Float) {
        guard let grid else { return }
        let dir = Self.rotate(seaDir, angle)
        let home = SIMD2(castlePos.x, castlePos.z)
        var spot: SIMD2<Float>?
        var reach = CrabRules.spawnMax
        // The farthest walkable spot in that direction, coming closer if the room (or table) is small.
        tries: for attempt in 0..<5 {
            for _ in 0..<10 {
                let d = (CrabRules.spawnMin + Float.random(in: 0...1) * (reach - CrabRules.spawnMin)) * s * (attempt > 0 ? 0.8 : 1)
                let p = home + Self.rotate(dir, Float.random(in: -0.15...0.15)) * d
                if grid.walkable(at: p) { spot = p; break tries }
            }
            reach *= 0.75
            if reach < CrabRules.spawnMin {
                // A small table: walk out from the castle to its edge instead.
                var lastGood: SIMD2<Float>?
                var d = CrabRules.castleRadius * s * 2
                while d < CrabRules.spawnMax * s {
                    let p = home + dir * d
                    if !grid.walkable(at: p) { break }
                    lastGood = p; d += grid.cell
                }
                spot = lastGood
                break
            }
        }
        let at = spot ?? home + dir * (CrabRules.spawnMin * s)
        let node = ARCrabModels.crab(kind)
        node.simdScale = SIMD3(repeating: s)
        let crab = Crab(node: node, kind: kind, pos: at)
        crab.y = castlePos.y
        crab.planAt = now + Double.random(in: 0...0.3)
        node.simdPosition = SIMD3(at.x, castlePos.y, at.y)
        node.opacity = 0
        node.runAction(.fadeIn(duration: 0.3))
        root?.addChildNode(node)
        crabs.append(crab)
    }

    private func spawnPopup() {
        guard let grid else { return }
        let home = SIMD2(castlePos.x, castlePos.z)
        var at: SIMD2<Float>?
        for _ in 0..<20 {
            let p = home + Self.rotate(-seaDir, Float.random(in: -1.8...1.8)) * (Float.random(in: 0.35...1.1) * s)
            if grid.walkable(at: p) { at = p; break }
        }
        guard let p = at else { return }
        let kind: CrabKind = Float.random(in: 0..<1) < 0.25 * CrabRules.round(round).shell + 0.1 * Float(CrabRules.lap(round)) ? .shell : .normal
        let node = ARCrabModels.crab(kind)
        node.simdScale = SIMD3(repeating: s)
        let crab = Crab(node: node, kind: kind, pos: p)
        crab.popup = true
        crab.y = castlePos.y - 0.08 * s
        crab.heading = faceCamera(p)
        node.simdPosition = SIMD3(p.x, crab.y, p.y)
        root?.addChildNode(node)
        crabs.append(crab)
        sandPuff(SIMD3(p.x, castlePos.y, p.y), count: 6)
    }

    private func roundCleared() {
        guard phase == .playing else { return }
        let bonus = CrabRules.roundBonus + CrabRules.heartBonus * hearts
        score += bonus
        saveBest()
        phase = .cleared
        let next = CrabRules.round(round + 1)
        title = "Round \(round) cleared!"
        let unlock = Ammo.allCases.first { $0.unlockRound == round + 1 && CrabRules.lap(round + 1) == 0 }
        let rest = "+\(bonus) for the castle (\(hearts) ❤️ left)\nNext: \(next.name)" + (unlock.map { "\nNew: \($0.emoji) \($0.label)" } ?? "")
        let prize = ARPrize.forRound(round)
        owned.append(prize)
        won = prize
        clearedDetail = "\(prize.name)! It holds up \(prize.uses) crabs: put it on the floor before the next round.\n\n" + rest
        if ARPrize.isChristmas() {
            crackerClosed = true
            title = "Pull the cracker!"
            detail = "Drag across the cracker to see what's inside."
            primary = "Pull!"
        } else {
            title = "Round \(round) cleared! You won"
            detail = clearedDetail
            primary = "Next round"
        }
        secondary = ""
        saveProgress()
        Haptics.notify(.success)
    }

    /// Christmas: pull the cracker open to get the round's prize.
    func pullCracker() {
        guard crackerClosed else { return }
        crackerClosed = false
        title = "Bang! You won"
        detail = clearedDetail
        primary = "Next round"
        Haptics.impact(.heavy)
        pushHud()
    }

    private func gameOver() {
        phase = .over
        saveBest()
        title = "The crabs took your castle!"
        detail = "Score \(score) · Best \(best)\nYou reached round \(round)."
        primary = "Retry round"
        secondary = "Start over"
        pending.removeAll()
        castle?.runAction(.scale(to: CGFloat(s * 0.6), duration: 0.5))
        Haptics.notify(.error)
    }

    private func saveBest() {
        if score > best { best = score; UserDefaults.standard.set(best, forKey: mode.key("crabAR-best")) }
        if round > UserDefaults.standard.integer(forKey: mode.key("crabAR-bestRound")) { UserDefaults.standard.set(round, forKey: mode.key("crabAR-bestRound")) }
    }

    private func clearCrabs() {
        for c in crabs { c.node.removeFromParentNode() }
        crabs.removeAll()
        for sh in shots { sh.node.removeFromParentNode() }
        shots.removeAll()
        pending.removeAll()
        castle?.removeAllActions()
        castle?.simdScale = SIMD3(repeating: s)
    }

    // MARK: Crabs

    private func moveCrabs(_ dt: TimeInterval) {
        guard let grid else { return }
        let r = CrabRules.round(round)
        let goal = SIMD2(castlePos.x, castlePos.z)
        let wet: Float = r.wet ? 1.4 : 1
        let fdt = Float(dt)
        for c in crabs where !c.dead {
            if c.popup { movePopup(c, dt); continue }
            guard phase == .playing else { animate(c, walked: 0); continue }
            // Held up by a prize: stays put, waving its claws, then carries on.
            if c.held > 0 { c.held -= dt; animate(c, walked: dt * 0.15); continue }
            if c.stun > 0 {
                c.stun -= dt
                c.pos += c.knock * fdt
                c.knock *= 0.85
            } else if c.hop > 0 {
                c.hop -= dt
                let t = Float(min(max(1 - c.hop / 0.35, 0), 1))
                c.pos = c.hopFrom + (c.hopTo - c.hopFrom) * t
                c.y = castlePos.y + sin(t * .pi) * 0.07 * s
                if c.hop <= 0 { c.y = castlePos.y; c.path = nil }
            } else {
                // Find (or find again) the way round the room's furniture.
                if (c.path == nil || c.plannedFor != grid.version) && now >= c.planAt {
                    c.path = grid.findPath(from: c.pos, to: goal, goalRadius: CrabRules.castleRadius * s * 0.8)
                    c.climbing = c.path == nil
                    c.step = 0
                    c.plannedFor = grid.version
                    c.planAt = now + 0.6 + Double.random(in: 0...0.4)
                }
                let target = c.path.flatMap { c.step < $0.count ? $0[c.step] : nil } ?? goal
                let to = target - c.pos
                let dist = simd_length(to)
                let speed = c.kind.speed * s * wet * CrabRules.speedScale(round) * mode.speed * (c.climbing ? 0.6 : 1)
                let stepLen = speed * fdt
                if dist <= stepLen {
                    c.pos = target
                    if let path = c.path, c.step < path.count - 1 { c.step += 1 }
                } else {
                    let dir = to / dist
                    c.pos += dir * stepLen
                    c.heading = Self.turn(c.heading, to: atan2(-dir.y, dir.x), rate: fdt * 8)
                }
                // Climbing straight over something: ride up over its top.
                let top: Float = c.climbing ? min(grid.obstacleTop(x: c.pos.x, z: c.pos.y), 0.5 * s) : 0
                c.y += ((castlePos.y + top) - c.y) * min(1, fdt * 6)
                if c.kind == .jumpy {
                    c.hopIn -= dt
                    if c.hopIn <= 0 {
                        c.hopIn = 1.6 + Double.random(in: 0...2)
                        let side: Float = Bool.random() ? 1 : -1
                        let dest = c.pos + Self.perpendicular(goal - c.pos) * (side * 0.14 * s)
                        if grid.walkable(at: dest) { c.hop = 0.35; c.hopFrom = c.pos; c.hopTo = dest }
                    }
                }
            }
            animate(c, walked: dt)
            holdUp(c)
            if simd_distance(c.pos, goal) < CrabRules.castleRadius * s { reachCastle(c) }
        }
        crabs.removeAll { $0.dead && $0.node.parent == nil }
    }

    private func movePopup(_ c: Crab, _ dt: TimeInterval) {
        c.popupAge += dt
        let life = CrabRules.popupLife / Double(CrabRules.speedScale(round))
        let base = castlePos.y
        if c.popupAge < 0.25 { c.y = base - 0.08 * s + Float(c.popupAge / 0.25) * 0.08 * s }
        else if c.popupAge < life { c.y = base + sin(Float(c.popupAge - 0.25) * 9) * 0.06 * s * 0.08 }
        else { c.y = base - Float((c.popupAge - life) / 0.3) * 0.08 * s }
        c.heading = Self.turn(c.heading, to: faceCamera(c.pos), rate: Float(dt) * 6)
        animate(c, walked: dt * 0.3)
        if c.popupAge > life + 0.3 {
            c.dead = true
            c.node.removeFromParentNode()
            notice("Missed one!")
        }
    }

    private func animate(_ c: Crab, walked: TimeInterval) {
        c.walk += Float(walked * 22)
        c.node.simdPosition = SIMD3(c.pos.x, c.y, c.pos.y)
        c.node.eulerAngles.y = c.heading
        guard let body = c.node.childNode(withName: "body", recursively: false) else { return }
        for leg in body.childNodes where leg.name == "leg" {
            let ph = leg.value(forKey: "phase") as? Float ?? 0
            let side = leg.value(forKey: "side") as? Float ?? 1
            leg.eulerAngles = SCNVector3(sin(c.walk + ph) * 0.45, 0, side * sin(c.walk * 0.5 + ph) * 0.15)
        }
        let snap = sin(Float(now) * 7 + c.walk * 0.1) * 0.15
        body.childNode(withName: "clawL", recursively: false)?.eulerAngles.y = snap
        body.childNode(withName: "clawR", recursively: false)?.eulerAngles.y = -snap
    }

    private func reachCastle(_ c: Crab) {
        c.dead = true
        hearts -= 1
        c.node.runAction(.sequence([.group([.scale(to: 0.01, duration: 0.25), .fadeOut(duration: 0.25)]), .removeFromParentNode()]))
        let k = CGFloat(0.01 * s)
        castle?.runAction(.sequence([.moveBy(x: k, y: 0, z: 0, duration: 0.05), .moveBy(x: -2 * k, y: 0, z: 0, duration: 0.1),
                                     .moveBy(x: k, y: 0, z: 0, duration: 0.05)]))
        sandPuff(castlePos + SIMD3(0, 0.1 * s, 0), count: 10)
        Haptics.impact(.heavy)
        notice(hearts > 0 ? "A crab got your castle! \(hearts) ❤️ left" : "")
        if hearts <= 0 { gameOver() }
    }

    private func hurt(_ c: Crab, damage: Int, from: SIMD3<Float>) {
        guard !c.dead else { return }
        c.hp -= damage
        var away = SIMD2(c.pos.x - from.x, c.pos.y - from.z)
        away = simd_length(away) > 0.001 ? simd_normalize(away) : seaDir
        if c.hp > 0 {
            c.stun = 0.4
            c.knock = away * (0.5 * s)
            c.node.enumerateChildNodes { node, _ in
                if node.name == "armour" { node.runAction(.sequence([.group([.moveBy(x: 0, y: 0.1, z: 0, duration: 0.3), .fadeOut(duration: 0.3)]), .removeFromParentNode()])) }
            }
            floatText("Crack!", at: SIMD3(c.pos.x, c.y + 0.12 * s, c.pos.y), colour: .white)
            Haptics.impact(.light)
            return
        }
        c.dead = true
        chain = now - lastKill < CrabRules.comboWindow ? chain + 1 : 1
        lastKill = now
        let mult = CrabRules.comboMultiplier(chain)
        let points = (c.popup ? 25 : c.kind.points) * mult
        score += points
        floatText(mult > 1 ? "+\(points) ×\(mult)" : "+\(points)", at: SIMD3(c.pos.x, c.y + 0.12 * s, c.pos.y), colour: .systemYellow)
        if c.kind == .king { notice("King crab down! 👑") }
        Haptics.impact(.rigid)
        // Flipped and flung back towards the sea.
        let fx = CGFloat(away.x * 0.35 * s), fz = CGFloat(away.y * 0.35 * s), up = CGFloat(0.18 * s)
        let fly = SCNAction.moveBy(x: fx, y: up, z: fz, duration: 0.35)
        fly.timingMode = .easeOut
        c.node.runAction(.sequence([
            .group([fly, .rotateBy(x: .pi * 1.5, y: 0, z: .pi * 0.5, duration: 0.5)]),
            .group([.moveBy(x: fx * 0.4, y: -up * 1.1, z: fz * 0.4, duration: 0.4), .fadeOut(duration: 0.4)]),
            .removeFromParentNode()]))
    }

    // MARK: Throwing

    @objc private func handleTouch(_ gesture: UILongPressGestureRecognizer) {
        guard let view else { return }
        let p = gesture.location(in: view)
        let t = CACurrentMediaTime()
        switch gesture.state {
        case .began:
            touching = true
            samples = [(p, t)]
            swatted.removeAll()
            drawTrail()
        case .changed:
            guard touching, let prev = samples.last?.p else { return }
            samples.append((p, t))
            if samples.count > 40 { samples.removeFirst() }
            if phase == .playing {
                swat(from: prev, to: p)
                if swatted.isEmpty { previewAim() } else { aimRing?.isHidden = true }
            }
            drawTrail()
        case .ended:
            guard touching else { return }
            touching = false
            let prev = samples.last?.p ?? p
            samples.append((p, t))
            aimRing?.isHidden = true
            fadeTrail()
            switch phase {
            case .placing: if reticleAt != nil, let first = samples.first, hypot(p.x - first.p.x, p.y - first.p.y) < 20 { place() }
            case .ready: if placing != nil, let first = samples.first, hypot(p.x - first.p.x, p.y - first.p.y) < 20 { putPrize(at: p) }
            case .playing:
                swat(from: prev, to: p)
                // A swipe that swatted crabs was the towel; otherwise an upward flick throws.
                if swatted.isEmpty, let shot = flick() { throwAmmo(vel: shot.0, from: shot.1) }
            default: break
            }
        default:
            touching = false
            aimRing?.isHidden = true
            fadeTrail()
        }
    }

    // MARK: The towel

    /// Swats every crab the finger passed over between two points on screen, flinging it the way the swipe went.
    private func swat(from a: CGPoint, to b: CGPoint) {
        guard let view, let pov = view.pointOfView, hypot(b.x - a.x, b.y - a.y) > 2 else { return }
        let right = pov.simdWorldRight
        var ahead = pov.simdWorldFront + pov.simdWorldUp
        ahead.y = 0
        // The swipe's direction on screen, laid on the ground: right is right, up the screen is away from you.
        var push = right * Float(b.x - a.x) + (simd_length(ahead) > 0.01 ? simd_normalize(ahead) : ahead) * Float(a.y - b.y)
        push.y = 0
        push = simd_length(push) > 0.0001 ? simd_normalize(push) : SIMD3(0, 0, -1)
        for c in crabs where !c.dead && !swatted.contains(ObjectIdentifier(c)) {
            let centre = SIMD3(c.pos.x, c.y + c.kind.radius * 0.6 * s, c.pos.y)
            let sp = view.projectPoint(SCNVector3(centre))
            guard sp.z > 0 && sp.z < 1 else { continue }
            let edge = view.projectPoint(SCNVector3(centre + right * (c.kind.radius * s)))
            let size = hypot(CGFloat(edge.x - sp.x), CGFloat(edge.y - sp.y))
            // Only crabs within the towel's reach of the phone.
            guard simd_distance(centre, pov.simdWorldPosition) <= towel.reach else { continue }
            if Self.distance(CGPoint(x: CGFloat(sp.x), y: CGFloat(sp.y)), toSegment: a, b) <= CGFloat(towel.width) + size {
                swatted.insert(ObjectIdentifier(c))
                hurt(c, damage: towel.damage, from: centre - push * 0.2)
            }
        }
    }

    private static func distance(_ p: CGPoint, toSegment a: CGPoint, _ b: CGPoint) -> CGFloat {
        let dx = b.x - a.x, dy = b.y - a.y
        let len2 = dx * dx + dy * dy
        let t = len2 > 0 ? max(0, min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2)) : 0
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private func drawTrail() {
        guard phase == .playing, let last = samples.last else { trail.path = nil; return }
        let recent = samples.filter { last.t - $0.t < 0.15 }
        let path = UIBezierPath()
        if let first = recent.first { path.move(to: first.p); for sample in recent.dropFirst() { path.addLine(to: sample.p) } }
        CATransaction.begin(); CATransaction.setDisableActions(true)
        trail.opacity = 1
        trail.path = path.cgPath
        CATransaction.commit()
    }

    private func fadeTrail() {
        CATransaction.begin()
        CATransaction.setAnimationDuration(0.2)
        trail.opacity = 0
        CATransaction.commit()
    }

    /// The throw the finger's flick asks for: launch velocity and where it leaves the hand. Nil if it isn't a flick.
    private func flick() -> (SIMD3<Float>, SIMD3<Float>)? {
        guard samples.count >= 2, let view, let pov = view.pointOfView, let last = samples.last else { return nil }
        let first = samples.last { last.t - $0.t >= 0.08 } ?? samples[0]
        let span = Float(max(last.t - first.t, 0.016))
        let vx = Float(last.p.x - first.p.x) / span
        let up = -Float(last.p.y - first.p.y) / span
        guard let speed = CrabRules.launchSpeed(up) else { return nil }
        var ahead = pov.simdWorldFront + pov.simdWorldUp
        ahead.y = 0
        if simd_length(ahead) < 0.01 { ahead = pov.simdWorldFront; ahead.y = 0 }
        ahead = simd_normalize(ahead)
        // Aim where the finger let go across the screen, curved a little by a sideways flick.
        let near = view.unprojectPoint(SCNVector3(Float(last.p.x), Float(view.bounds.midY), 0))
        let far = view.unprojectPoint(SCNVector3(Float(last.p.x), Float(view.bounds.midY), 1))
        var ray = SIMD3<Float>(far.x - near.x, 0, far.z - near.z)
        ray = simd_length(ray) > 0.0001 ? simd_normalize(ray) : ahead
        var yaw = atan2(ahead.x * ray.z - ahead.z * ray.x, ahead.x * ray.x + ahead.z * ray.z)
        yaw += atan2(vx, up) * 0.45
        let dir = SIMD3<Float>(ahead.x * cos(yaw) - ahead.z * sin(yaw), 0, ahead.x * sin(yaw) + ahead.z * cos(yaw))
        let a = CrabRules.launchAngleDegrees * .pi / 180
        let vel = (dir * cos(a) + SIMD3(0, 1, 0) * sin(a)) * (speed * s)
        let hand = max(s, 0.5)
        let from = pov.simdWorldPosition + dir * (0.12 * hand) - SIMD3(0, 0.08 * hand, 0)
        return (vel, from)
    }

    private func previewAim() {
        guard let shot = flick() else { aimRing?.isHidden = true; return }
        var p = shot.1, v = shot.0
        let g = CrabRules.gravity * s
        for _ in 0..<240 {
            v.y -= g / 60
            p += v / 60
            if p.y <= castlePos.y { break }
        }
        if aimRing == nil {
            let ring = ARCrabModels.ring(radius: 0.07, colour: UIColor(white: 1, alpha: 0.9))
            root?.addChildNode(ring)
            aimRing = ring
        }
        aimRing?.isHidden = false
        aimRing?.simdScale = SIMD3(repeating: s * ammo.hitRadius / Ammo.jandal.hitRadius)
        aimRing?.simdPosition = SIMD3(p.x, castlePos.y + 0.004, p.z)
    }

    private func throwAmmo(vel: SIMD3<Float>, from: SIMD3<Float>) {
        if ammo.recharge > 0 && now < rechargeUntil { notice("\(ammo.emoji) recharging…"); return }
        if ammo.recharge > 0 { rechargeUntil = now + ammo.recharge }
        let node = ARCrabModels.ammo(ammo)
        node.simdScale = SIMD3(repeating: s)
        node.simdPosition = from
        root?.addChildNode(node)
        shots.append(Shot(node: node, ammo: ammo, pos: from, vel: vel))
        Haptics.impact(.light)
    }

    private func moveShots(_ dt: TimeInterval) {
        let gravity = CrabRules.gravity * s
        let step = Float(dt)
        for sh in shots where !sh.done {
            sh.age += dt
            if sh.resting > 0 {
                sh.resting -= dt
                if sh.resting <= 0 { finish(sh) }
                continue
            }
            sh.vel.y -= gravity * step
            sh.pos += sh.vel * step
            sh.node.simdPosition = sh.pos
            sh.node.simdEulerAngles += sh.spin * step
            for c in crabs where !c.dead && !sh.hit.contains(ObjectIdentifier(c)) && sh.hits < sh.ammo.pierce {
                let centre = SIMD3(c.pos.x, c.y + c.kind.radius * 0.7 * s, c.pos.y)
                if simd_distance(sh.pos, centre) < (sh.ammo.hitRadius + c.kind.radius) * s {
                    sh.hit.insert(ObjectIdentifier(c))
                    if sh.ammo.splash > 0 { splash(sh); break }
                    hurt(c, damage: sh.ammo.damage, from: sh.pos - sh.vel * 0.05)
                    sh.hits += 1
                    if sh.hits >= sh.ammo.pierce { sh.vel = SIMD3(sh.vel.x * -0.2, 0.6 * s, sh.vel.z * -0.2) }
                }
            }
            if sh.done { continue }
            // Real things in the way: the sofa, a box, the table top above the floor.
            if let grid {
                let top = grid.obstacleTop(x: sh.pos.x, z: sh.pos.z)
                let h = sh.pos.y - grid.surfaceY
                if top > 0 && h > 0 && h < top {
                    if sh.ammo.splash > 0 { splash(sh); continue }
                    sh.vel = SIMD3(-sh.vel.x * 0.25, min(sh.vel.y, 0), -sh.vel.z * 0.25)
                    sh.pos += sh.vel * step * 2
                }
            }
            if let ground = groundUnder(sh.pos), sh.pos.y <= ground, sh.vel.y < 0 {
                sh.pos.y = ground
                if sh.ammo.splash > 0 { splash(sh); continue }
                if sh.bounces < sh.ammo.bounces {
                    sh.bounces += 1
                    sh.vel = SIMD3(sh.vel.x * 0.7, -sh.vel.y * 0.55, sh.vel.z * 0.7)
                    sh.hit.removeAll()
                } else {
                    sh.vel = .zero
                    sh.spin = .zero
                    sh.resting = 0.8
                    sandPuff(sh.pos, count: 3)
                }
            }
            if sh.age > 6 || sh.pos.y < castlePos.y - 1.5 { finish(sh) }
        }
        shots.removeAll { $0.done }
    }

    /// The surface under a point, or nil off the edge of a table.
    private func groundUnder(_ p: SIMD3<Float>) -> Float? {
        guard let grid else { return castlePos.y }
        if !onTable { return grid.surfaceY }
        return grid.isWalkable(grid.cellX(p.x), grid.cellZ(p.z)) ? grid.surfaceY : floorY
    }

    private func splash(_ sh: Shot) {
        let radius = sh.ammo.splash * s
        for c in crabs where !c.dead && simd_distance(c.pos, SIMD2(sh.pos.x, sh.pos.z)) < radius + c.kind.radius * s {
            hurt(c, damage: sh.ammo.damage, from: sh.pos)
        }
        let ring = ARCrabModels.ring(radius: radius, colour: UIColor(red: 0.6, green: 0.85, blue: 1, alpha: 0.8))
        ring.simdPosition = SIMD3(sh.pos.x, (groundUnder(sh.pos) ?? sh.pos.y) + 0.005, sh.pos.z)
        ring.simdScale = SIMD3(repeating: 0.2)
        root?.addChildNode(ring)
        ring.runAction(.sequence([.group([.scale(to: 1, duration: 0.35), .fadeOut(duration: 0.45)]), .removeFromParentNode()]))
        for _ in 0..<8 { droplet(sh.pos) }
        finish(sh)
    }

    private func finish(_ sh: Shot) {
        sh.done = true
        sh.node.runAction(.sequence([.fadeOut(duration: 0.25), .removeFromParentNode()]))
    }

    // MARK: Effects

    private func sandPuff(_ at: SIMD3<Float>, count: Int) {
        for _ in 0..<count {
            let sphere = SCNSphere(radius: CGFloat(0.008 * s))
            sphere.firstMaterial?.diffuse.contents = UIColor(red: 0.9, green: 0.78, blue: 0.55, alpha: 1)
            let grain = SCNNode(geometry: sphere)
            grain.simdPosition = at
            root?.addChildNode(grain)
            let a = Float.random(in: 0..<(2 * .pi)), d = Float.random(in: 0.04...0.1) * s
            grain.runAction(.sequence([.group([.moveBy(x: CGFloat(cos(a) * d), y: CGFloat(0.05 * s), z: CGFloat(sin(a) * d), duration: 0.3),
                                               .fadeOut(duration: 0.4)]), .removeFromParentNode()]))
        }
    }

    private func droplet(_ at: SIMD3<Float>) {
        let sphere = SCNSphere(radius: CGFloat(0.01 * s))
        sphere.firstMaterial?.diffuse.contents = UIColor(red: 0.55, green: 0.8, blue: 1, alpha: 0.9)
        sphere.firstMaterial?.lightingModel = .constant
        let drop = SCNNode(geometry: sphere)
        drop.simdPosition = at
        root?.addChildNode(drop)
        let a = Float.random(in: 0..<(2 * .pi)), d = Float.random(in: 0.08...0.2) * s
        drop.runAction(.sequence([.group([.moveBy(x: CGFloat(cos(a) * d), y: CGFloat(0.08 * s), z: CGFloat(sin(a) * d), duration: 0.35),
                                          .fadeOut(duration: 0.45)]), .removeFromParentNode()]))
    }

    private func floatText(_ text: String, at: SIMD3<Float>, colour: UIColor) {
        let glyphs = SCNText(string: text, extrusionDepth: 0)
        glyphs.font = UIFont.systemFont(ofSize: 10, weight: .heavy)
        glyphs.flatness = 0.2
        glyphs.firstMaterial?.diffuse.contents = colour
        glyphs.firstMaterial?.lightingModel = .constant
        let node = SCNNode(geometry: glyphs)
        let k = 0.012 * max(0.45, s)
        node.simdScale = SIMD3(repeating: k)
        let (lo, hi) = node.boundingBox
        node.simdPosition = SIMD3(-(hi.x + lo.x) / 2 * k, 0, 0)
        let holder = SCNNode()
        holder.constraints = [SCNBillboardConstraint()]
        holder.simdPosition = at
        holder.addChildNode(node)
        root?.addChildNode(holder)
        holder.runAction(.sequence([.group([.moveBy(x: 0, y: CGFloat(0.2 * s), z: 0, duration: 1),
                                            .sequence([.wait(duration: 0.6), .fadeOut(duration: 0.4)])]), .removeFromParentNode()]))
    }

    private func notice(_ text: String) {
        message = text
        messageUntil = now + 2
    }

    // MARK: Buttons

    func primaryPressed() {
        switch phase {
        case .ready: begin()
        case .cleared: if crackerClosed { pullCracker(); return } else { startRound(round + 1, fresh: false) }
        case .over: score = scoreAtRoundStart; startRound(round, fresh: false)
        default: break
        }
        pushHud()
    }

    func secondaryPressed() {
        if phase == .over { startRound(1, fresh: true); saveProgress() }
        pushHud()
    }

    func placePressed() { if phase == .placing && reticleAt != nil { place() }; pushHud() }


    func nextAmmo() {
        let open = CrabRules.unlocked(round)
        ammo = open[((open.firstIndex(of: ammo) ?? 0) + 1) % open.count]
        notice("\(ammo.emoji) \(ammo.label)")
        pushHud()
    }

    /// Pick the castle up and build it somewhere else.
    func movePressed() {
        startAt = ARSavedGame(round: round, score: scoreAtRoundStart)
        clearPlaced(returning: true)
        clearCrabs()
        castle?.removeFromParentNode(); castle = nil
        scanNode?.removeFromParentNode(); scanNode = nil
        grid = nil
        phase = .placing
        title = ""; detail = ""; primary = ""; secondary = ""
        pushHud()
    }

    // MARK: Pause and home

    func pausePressed() { paused = true; aimRing?.isHidden = true; touching = false; pushHud() }
    func resumePressed() { paused = false; pushHud() }

    /// Start the game again from round 1 (from the pause menu).
    func restartPressed() {
        paused = false
        if castle != nil { startRound(1, fresh: true) } else { startAt = ARSavedGame(round: 1, score: 0); owned.removeAll() }
        saveProgress()
        pushHud()
    }

    /// Keeps where the game is up to, for Continue on the landing page: the start of this round (or the next one once
    /// this is cleared), with the score as it was then.
    func saveProgress() {
        let at: ARSavedGame
        switch phase {
        case .placing: at = startAt
        case .cleared: at = ARSavedGame(round: round + 1, score: score)
        default: at = ARSavedGame(round: round, score: scoreAtRoundStart)
        }
        var keep = at
        keep.prizes = owned + placed.filter { $0.left > 0 }.map(\.prize)
        ARSavedGame.save(keep.round > 1 || keep.score > 0 || !keep.prizes.isEmpty ? keep : nil, mode)
    }

    /// Leaving for the landing page: save, and stop the camera.
    func leave() {
        saveProgress()
        saveBest()
        pause()
    }

    // MARK: Display

    private func pushHud() {
        let r = CrabRules.round(round)
        let alive = crabs.filter { !$0.dead }.count
        let perSurge = max(1, Int(Float(r.perSurge) * CrabRules.countScale(round) * mode.pack))
        let toCome = r.popups > 0 ? popupsLeft : pending.count + max(0, r.surges - surgesDone) * perSurge
        let ready = ammo.recharge > 0 ? min(max(1 - (rechargeUntil - now) / ammo.recharge, 0), 1) : 1
        let hint: String
        switch phase {
        case .placing: hint = reticleAt == nil ? "Point your phone at the floor or a table and move it slowly." : ""
        case .playing: hint = round == 1 && roundTime < 10 ? "Swipe across crabs to swat them with your towel, or flick up to throw." : ""
        case .ready, .cleared: hint = ""
        case .over: hint = ""
        }
        var h = ARCrabHud()
        h.phase = phase; h.round = round; h.roundName = r.name; h.score = score; h.best = best; h.hearts = hearts
        h.crabsLeft = alive + (phase == .playing ? toCome : 0)
        h.ammo = ammo; h.ammoReady = ready; h.canSwitchAmmo = CrabRules.unlocked(round).count > 1
        h.message = phase == .placing || now < messageUntil ? message : ""
        h.hint = hint; h.title = title; h.detail = detail; h.primary = primary; h.secondary = secondary
        h.canPlace = reticleAt != nil; h.lidar = Self.lidar; h.paused = paused
        h.tray = phase == .ready ? owned.enumerated().map { .init(id: $0.offset, emoji: $0.element.emoji, name: $0.element.name) } : []
        h.placing = phase == .ready ? placing?.name : nil
        h.cracker = phase == .cleared && crackerClosed
        h.won = phase == .cleared && !crackerClosed ? (won?.emoji ?? "") : ""
        h.arrows = phase == .playing ? offscreenArrows() : []
        if h != hud { hud = h }
    }

    // MARK: Prizes

    /// Pick a prize from the tray; the next tap on the floor puts it there. Tapping it again puts it back.
    func selectPrize(_ index: Int) {
        guard phase == .ready, owned.indices.contains(index) else { return }
        let p = owned[index]
        placing = placing == p ? nil : p
        if let placing { notice("Tap the floor to put down the \(placing.name.lowercased())") }
        pushHud()
    }

    /// Puts the chosen prize on the surface where a tap on the screen points.
    private func putPrize(at point: CGPoint) {
        guard let prize = placing, let grid, let view else { return }
        let near = view.unprojectPoint(SCNVector3(Float(point.x), Float(point.y), 0))
        let far = view.unprojectPoint(SCNVector3(Float(point.x), Float(point.y), 1))
        let a = SIMD3<Float>(near.x, near.y, near.z), b = SIMD3<Float>(far.x, far.y, far.z)
        let d = b - a
        guard abs(d.y) > 0.0001 else { return }
        let t = (grid.surfaceY - a.y) / d.y
        guard t > 0 else { notice("Point at the floor to put it down"); return }
        let hit = a + d * t
        let at = SIMD2(hit.x, hit.z)
        let i = grid.cellX(at.x), j = grid.cellZ(at.y)
        guard grid.inside(i, j), !grid.isBlocked(i, j), simd_distance(at, SIMD2(castlePos.x, castlePos.z)) > CrabRules.castleRadius * s * 1.2,
              !onTable || grid.isWalkable(i, j) else {
            notice("Can't put it there"); Haptics.notify(.error); return
        }
        let node = ARCrabModels.prize(prize)
        node.simdPosition = SIMD3(at.x, grid.surfaceY, at.y)
        if let cam = view.pointOfView?.simdWorldPosition { node.eulerAngles.y = atan2(cam.x - at.x, cam.z - at.y) }
        node.simdScale = SIMD3(repeating: 0.01)
        let grow = SCNAction.scale(to: CGFloat(s), duration: 0.3)
        grow.timingMode = .easeOut
        node.runAction(grow)
        root?.addChildNode(node)
        placed.append(Placed(prize: prize, node: node, pos: at))
        if let k = owned.firstIndex(of: prize) { owned.remove(at: k) }
        placing = nil
        notice("\(prize.emoji) Holds up \(prize.uses) crabs")
        Haptics.impact(.medium)
        sandPuff(SIMD3(at.x, grid.surfaceY, at.y), count: 6)
        saveProgress()
        pushHud()
    }

    /// A crab that walks into a prize is held up for a moment, once per prize; the prize wears out after its uses.
    private func holdUp(_ c: Crab) {
        let id = ObjectIdentifier(c)
        for p in placed where p.left > 0 && !p.passed.contains(id)
            && simd_distance(c.pos, p.pos) < (p.prize.radius + c.kind.radius) * s {
            p.passed.insert(id)
            c.held = p.prize.hold * (c.kind == .king ? 0.5 : 1)
            p.left -= 1
            p.node.runAction(.sequence([.scale(to: CGFloat(s * 1.12), duration: 0.08), .scale(to: CGFloat(s), duration: 0.12)]))
            if p.left <= 0 {
                sandPuff(SIMD3(p.pos.x, castlePos.y + 0.05 * s, p.pos.y), count: 10)
                p.node.runAction(.sequence([.group([.scale(to: 0.01, duration: 0.3), .fadeOut(duration: 0.3)]), .removeFromParentNode()]))
                notice("\(p.prize.emoji) used up")
            }
            break
        }
        placed.removeAll { $0.left <= 0 }
    }

    /// Takes the prizes off the floor: back into the tray (moving the castle), or gone (starting over).
    private func clearPlaced(returning: Bool) {
        for p in placed {
            p.node.removeFromParentNode()
            if returning && p.left > 0 { owned.append(p.prize) }
        }
        placed.removeAll()
        placing = nil
    }

    // MARK: Crabs you can't see

    /// Where a world point is relative to the camera: x right, y up, z behind (metres).
    private func cameraLocal(_ p: SIMD3<Float>) -> SIMD3<Float>? {
        guard let pov = view?.pointOfView else { return nil }
        let d = p - pov.simdWorldPosition
        return SIMD3(simd_dot(d, pov.simdWorldRight), simd_dot(d, pov.simdWorldUp), -simd_dot(d, pov.simdWorldFront))
    }

    private func onScreen(_ p: SIMD3<Float>) -> Bool {
        guard let view else { return true }
        let sp = view.projectPoint(SCNVector3(p))
        let b = view.bounds
        return sp.z > 0 && sp.z < 1 && CGFloat(sp.x) >= 0 && CGFloat(sp.x) <= b.width && CGFloat(sp.y) >= 0 && CGFloat(sp.y) <= b.height
    }

    /// A wave is starting where you aren't looking: say which way to turn, with a buzz.
    private func warnIfUnseen(_ dir: SIMD2<Float>) {
        let home = SIMD2(castlePos.x, castlePos.z)
        let at = home + dir * (CrabRules.spawnMin * s)
        let p = SIMD3(at.x, castlePos.y, at.y)
        guard !onScreen(p), let local = cameraLocal(p) else { return }
        let side: String
        if local.z > 0 && abs(local.x) < local.z { side = "behind you" }
        else { side = local.x < 0 ? "your left" : "your right" }
        notice("🦀 Crabs coming from \(side)!")
        Haptics.notify(.warning)
    }

    /// A marker at the edge of the screen for every crab that's off it, pointing the way to turn.
    /// Crabs close together on screen share one marker with a count.
    private func offscreenArrows() -> [ARCrabHud.Arrow] {
        guard let view else { return [] }
        let b = view.bounds
        // Keep clear of the score bar at the top and the buttons at the bottom.
        let left: CGFloat = 34, right = b.width - 34, top: CGFloat = 120, bottom = b.height - 150
        guard right > left, bottom > top else { return [] }
        let cx = (left + right) / 2, cy = (top + bottom) / 2
        var out: [ARCrabHud.Arrow] = []
        for c in crabs where !c.dead {
            let p = SIMD3(c.pos.x, c.y + c.kind.radius * s, c.pos.y)
            guard !onScreen(p), let local = cameraLocal(p) else { continue }
            var dx = CGFloat(local.x), dy = CGFloat(-local.y)
            if local.z > 0 {
                // Behind you: point down and to the side it's on.
                dy = abs(dy) + CGFloat(local.z) * 0.5
            }
            let len = hypot(dx, dy)
            if len < 0.0001 { dx = 0; dy = 1 } else { dx /= len; dy /= len }
            let t = min(abs(dx) > 0.0001 ? (right - cx) / abs(dx) : .infinity, abs(dy) > 0.0001 ? (bottom - cy) / abs(dy) : .infinity)
            let x = Double(cx + dx * t), y = Double(cy + dy * t)
            if let k = out.firstIndex(where: { hypot($0.x - x, $0.y - y) < 48 }) {
                out[k].count += 1
                out[k].king = out[k].king || c.kind == .king
            } else {
                out.append(.init(id: out.count, x: x, y: y, angle: Double(atan2(dy, dx)), count: 1, king: c.kind == .king))
            }
        }
        return out
    }

    // MARK: Helpers

    private func faceCamera(_ p: SIMD2<Float>) -> Float {
        guard let cam = view?.pointOfView?.simdWorldPosition else { return 0 }
        return atan2(cam.x - p.x, cam.z - p.y)   // a crab's front is its +z
    }

    static func rotate(_ v: SIMD2<Float>, _ a: Float) -> SIMD2<Float> {
        SIMD2(v.x * cos(a) - v.y * sin(a), v.x * sin(a) + v.y * cos(a))
    }

    static func perpendicular(_ v: SIMD2<Float>) -> SIMD2<Float> {
        guard simd_length(v) > 0.0001 else { return SIMD2(1, 0) }
        let n = simd_normalize(v)
        return SIMD2(-n.y, n.x)
    }

    static func turn(_ from: Float, to: Float, rate: Float) -> Float {
        var d = to - from
        while d > .pi { d -= 2 * .pi }
        while d < -.pi { d += 2 * .pi }
        return from + d * min(1, rate)
    }
}
