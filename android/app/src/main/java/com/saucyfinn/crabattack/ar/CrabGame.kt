package com.saucyfinn.crabattack.ar

import com.saucyfinn.crabattack.ar.scene.Action
import com.saucyfinn.crabattack.ar.scene.Background
import com.saucyfinn.crabattack.ar.scene.Camera
import com.saucyfinn.crabattack.ar.scene.Color4
import com.saucyfinn.crabattack.ar.scene.Geometry
import com.saucyfinn.crabattack.ar.scene.Light
import com.saucyfinn.crabattack.ar.scene.LightType
import com.saucyfinn.crabattack.ar.scene.Material
import com.saucyfinn.crabattack.ar.scene.Node
import com.saucyfinn.crabattack.ar.scene.Scene
import com.saucyfinn.crabattack.ar.scene.Text
import com.saucyfinn.crabattack.ar.scene.Vec2
import com.saucyfinn.crabattack.ar.scene.Vec3
import com.saucyfinn.crabattack.ar.scene.vec3
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** What the on-screen display shows. Made on the game's thread, shown on the main thread. */
data class Hud(
    val phase: CrabGame.Phase,
    val round: Int,
    val roundName: String,
    val score: Int,
    val best: Int,
    val hearts: Int,
    val crabsLeft: Int,
    val ammo: Ammo,
    val ammoReady: Float,
    val canSwitchAmmo: Boolean,
    val message: String,
    val hint: String,
    val title: String,
    val detail: String,
    val primary: String,
    val secondary: String,
    val canPlace: Boolean,
    /** Prizes won but not yet on the floor (before a round), and the one being placed. */
    val tray: List<ArPrize>,
    val placing: ArPrize?,
    /** At Christmas a cleared round's prize comes in a cracker: true until it's pulled. */
    val cracker: Boolean,
    /** The prize just won, shown on the round's card once it's out of the cracker. */
    val won: String,
    /** Markers at the screen's edge pointing to crabs you can't see. */
    val arrows: List<EdgeArrow>,
)

/** A crab (or crabs) off the screen: where its marker goes (pixels), the way to turn (radians, 0 = right, π/2 = down). */
data class EdgeArrow(val x: Float, val y: Float, val angle: Float, var count: Int, var king: Boolean)

/** Something the AR session can do for the game. */
interface ArSurface {
    /** Where a ray through a point on screen (pixels) meets a level surface, or null. */
    fun raycastHorizontal(x: Float, y: Float): Vec3?
    /** True when the depth sensor (LiDAR, a time-of-flight camera or ARCore's depth from motion) is feeding the map. */
    val hasDepth: Boolean
}

/** A level or upright surface ARCore found: its outline in world space (x, z) and its height. */
class FoundPlane(val upright: Boolean, val y: Float, val outline: List<Vec2>, val corners: List<Vec3>)

/**
 * Crab Attack AR, Android. Everything runs on the GL thread: the renderer calls `frame()` once per frame, touches
 * arrive through `send`, and the display is told what to show through `onHud`. The iPhone version is ARCrabGame.swift.
 */
/**
 * `mode` and `towel` are the difficulty and towel picked on the beach game's start screen.
 */
class CrabGame(private val store: Store, val mode: ArMode = ArMode.BEACH_SPORTS, val towel: ArTowel = ArTowel.BEACH) {
    enum class Phase { PLACING, READY, PLAYING, CLEARED, OVER }

    interface Store {
        fun getInt(key: String): Int
        fun putInt(key: String, value: Int)
    }

    val scene = Scene().also {
        it.background = Background.CameraFeed
        val cam = Node("arCamera")
        cam.camera = Camera(fieldOfView = 60f, zNear = 0.01f, zFar = 60f)
        it.root.addChild(cam)
        it.pointOfView = cam
        val sun = Node("sun"); sun.light = Light(LightType.DIRECTIONAL, 900f); sun.euler = vec3(-1.0, 0.6, 0)
        val fill = Node("fill"); fill.light = Light(LightType.AMBIENT, 450f)
        it.root.addChild(sun); it.root.addChild(fill)
    }
    var surface: ArSurface? = null
    var onHud: ((Hud) -> Unit)? = null
    /** Screen pixels per dp, for flick speeds. */
    var density = 1f
    /** Asked when the player wants to go back to the beach game. */
    var onClose: (() -> Unit)? = null

    private val queue = ConcurrentLinkedQueue<CrabGame.() -> Unit>()
    fun send(block: CrabGame.() -> Unit) { queue.add(block) }

    // MARK: State

    private var phase = Phase.PLACING
    private var round = 1
    private var score = 0
    private var scoreAtRoundStart = 0
    private var hearts = CrabRules.hearts
    private var best = store.getInt(mode.key("crabAR-best"))
    private var paused = false

    // Prizes
    private val owned = ArrayList<ArPrize>()
    private class Placed(val prize: ArPrize, val node: Node, val pos: Vec2) {
        var left = prize.uses
        val passed = HashSet<Any>()
    }
    private val placed = ArrayList<Placed>()
    private var placing: ArPrize? = null
    private var won: ArPrize? = null
    private var crackerClosed = false
    private var clearedDetail = ""
    private var message = ""
    private var messageUntil = 0.0
    private var title = ""
    private var detail = ""
    private var primary = ""
    private var secondary = ""
    private var scanOn = false

    private var castle: Node? = null
    private var castlePos = Vec3.ZERO
    private var s = 1f                       // 1 on the floor, CrabRules.tableScale on a table
    private var onTable = false
    private var seaDir = Vec2(0f, -1f)       // from the castle out to where the crabs come from (x, z)
    var grid: ObstacleGrid? = null
        private set
    private var floorY: Float? = null
    private var planes: List<FoundPlane> = emptyList()
    private var reticle: Node? = null
    private var reticleAt: Vec3? = null
    private var aimRing: Node? = null
    private var scanNode: Node? = null
    private var scanVersion = -1
    private var commitTimer = 0.0

    private class Crab(val node: Node, val kind: CrabKind, var pos: Vec2, var hp: Int) {
        var y = 0f
        var path: List<Vec2>? = null
        var step = 0
        var plannedFor = -1
        var planAt = 0.0
        var climbing = false
        var stun = 0.0
        var knock = Vec2.ZERO
        var hopIn = 1.5 + Random.nextDouble() * 2
        var hop = 0.0
        var hopFrom = Vec2.ZERO
        var hopTo = Vec2.ZERO
        var walk = Random.nextFloat() * 6f
        var dead = false
        var popup = false
        var popupAge = 0.0
        var heading = 0f
        var held = 0.0
    }
    private val crabs = ArrayList<Crab>()

    private class Shot(val node: Node, val ammo: Ammo, var pos: Vec3, var vel: Vec3) {
        var bounces = 0
        var hits = 0
        val hit = HashSet<Any>()
        var age = 0.0
        var resting = 0.0
        var done = false
        var spin = Vec3(Random.nextFloat() * 12 - 6, Random.nextFloat() * 12 - 6, Random.nextFloat() * 12 - 6)
    }
    private val shots = ArrayList<Shot>()

    // Spawning
    private class Pending(val at: Double, val kind: CrabKind, val angle: Float)
    private val pending = ArrayList<Pending>()
    private var surgesDone = 0
    private var surgeIn = 0.0
    private var popupsLeft = 0
    private var popupIn = 0.0
    private var roundTime = 0.0

    // Throwing
    private var ammo = Ammo.JANDAL
    private var rechargeUntil = 0.0
    private var chain = 0
    private var lastKill = -10.0
    private class Sample(val x: Float, val y: Float, val t: Double)
    private val samples = ArrayList<Sample>()
    private var touching = false
    private val swatted = HashSet<Any>()

    private var lastTime = 0.0
    private var now = 0.0
    private var hudTimer = 0.0

    // MARK: Frame

    fun frame() {
        val t = System.nanoTime() / 1e9
        val dt = if (lastTime == 0.0) 0.0 else min(t - lastTime, 0.05)
        lastTime = t
        while (true) { val b = queue.poll() ?: break; b() }
        if (!paused) {
            now += dt
            tick(dt)
            scene.update(dt)
        }
        hudTimer -= dt
        if (hudTimer <= 0) { hudTimer = 0.1; pushHud() }
    }

    private fun tick(dt: Double) {
        when (phase) {
            Phase.PLACING -> updateReticle()
            Phase.PLAYING -> { spawn(dt); moveCrabs(dt); moveShots(dt) }
            Phase.READY, Phase.CLEARED, Phase.OVER -> { moveCrabs(dt); moveShots(dt) }
        }
        grid?.let { g ->
            commitTimer -= dt
            if (commitTimer <= 0) {
                commitTimer = 0.5
                g.commit()
                refreshScan()
            }
        }
    }

    // MARK: Map of the room

    /** Points the depth sensor saw this frame, in world space: x, y, z, x, y, z ... */
    fun addDepthPoints(points: FloatArray, count: Int, keep: Float = 0.97f, weight: Float = 1f) {
        val g = grid ?: return
        g.fade(keep)
        var k = 0
        while (k < count) { g.add(points[k * 3], points[k * 3 + 1], points[k * 3 + 2], weight); k++ }
    }

    fun updatePlanes(found: List<FoundPlane>, cameraY: Float) {
        planes = found
        floorY = found.filter { !it.upright && it.y < cameraY - 0.5f }.minOfOrNull { it.y }
        val g = grid ?: return
        for (p in found) {
            if (!p.upright && abs(p.y - g.surfaceY) < 0.03f) g.addSurface(p.outline)
            if (p.upright) {
                // A wall: block a strip along its foot.
                for (a in p.corners.indices) {
                    val c0 = p.corners[a]; val c1 = p.corners[(a + 1) % p.corners.size]
                    val steps = (distanceXZ(c0, c1) / (g.cell * 0.5f)).toInt().coerceIn(1, 400)
                    for (k in 0..steps) {
                        val q = c0 + (c1 - c0) * (k.toFloat() / steps)
                        g.add(q.x, g.surfaceY + 0.1f * g.scale, q.z, 0.5f)
                    }
                }
            }
        }
    }

    private fun refreshScan() {
        val g = grid ?: return
        if (!scanOn) { scanNode?.removeFromParent(); scanNode = null; return }
        if (g.version == scanVersion && scanNode != null) return
        scanVersion = g.version
        scanNode?.removeFromParent()
        scanNode = if (g.blockedCount > 0) CrabModels.scanTiles(g).also { scene.root.addChild(it) } else null
    }

    // MARK: Placing the castle

    private fun updateReticle() {
        val w = scene.viewWidth.toFloat(); val h = scene.viewHeight.toFloat()
        val hit = surface?.raycastHorizontal(w / 2, h / 2)
        reticleAt = hit
        if (hit == null) { reticle?.isHidden = true; return }
        val r = reticle ?: CrabModels.ring(0.2f, Color4.SYSTEM_YELLOW).also { scene.root.addChild(it); reticle = it }
        r.isHidden = false
        r.position = hit + Vec3(0f, 0.003f, 0f)
        val table = isTable(hit)
        r.scale = Vec3.all(if (table) CrabRules.tableScale else 1f)
        message = if (table) "Tabletop beach! Tap to build your sandcastle here." else "Tap to build your sandcastle on the floor."
    }

    private fun isTable(at: Vec3): Boolean {
        val f = floorY
        val camY = scene.pointOfView?.worldPosition?.y ?: (at.y + 1.4f)
        return if (f != null) at.y - f > 0.3f else camY - at.y < 0.8f
    }

    private fun place() {
        val at = reticleAt ?: return
        val pov = scene.pointOfView ?: return
        reticle?.removeFromParent(); reticle = null
        onTable = isTable(at)
        s = if (onTable) CrabRules.tableScale else 1f
        castlePos = at
        val toCastle = Vec2(at.x - pov.worldPosition.x, at.z - pov.worldPosition.z)
        seaDir = if (toCastle.length > 0.01f) toCastle.normalized() else Vec2(0f, -1f)
        val c = CrabModels.castle()
        c.position = at
        c.scale = Vec3.all(s)
        // Turn the door to face you.
        c.euler = vec3(0, atan2(-seaDir.x, -seaDir.y), 0)
        scene.root.addChild(c)
        castle = c
        c.scale = Vec3.all(0.01f)
        c.runAction(Action.scaleTo(s, 0.4).timing(com.saucyfinn.crabattack.ar.scene.Timing.EASE_OUT))
        grid = ObstacleGrid(at.x, at.z, at.y, s, onTable)
        updatePlanes(planes, pov.worldPosition.y)
        startRound(1, fresh = true)
    }

    // MARK: Rounds

    private fun startRound(n: Int, fresh: Boolean) {
        clearCrabs()
        round = n
        if (fresh) { score = 0; owned.clear(); clearPlaced(returning = false) }
        placing = null
        won = null
        crackerClosed = false
        scoreAtRoundStart = score
        hearts = CrabRules.hearts
        val r = CrabRules.round(n)
        if (ammo.unlockRound > n && CrabRules.lap(n) == 0) ammo = Ammo.JANDAL
        phase = Phase.READY
        title = "Round $n · ${r.name}"
        detail = r.news + if (n == 1) "\n\nWalk round the castle first, so the crabs know their way round your furniture." else ""
        primary = "Start round"
        secondary = ""
    }

    private fun begin() {
        val r = CrabRules.round(round)
        phase = Phase.PLAYING
        title = ""; detail = ""; primary = ""; secondary = ""
        surgesDone = 0
        surgeIn = 1.5
        pending.clear()
        popupsLeft = (r.popups * CrabRules.countScale(round) * mode.pack).toInt()
        popupIn = 1.0
        roundTime = 0.0
        notice("Round $round · ${r.name}")
    }

    private fun spawn(dt: Double) {
        val r = CrabRules.round(round)
        roundTime += dt
        if (r.popups > 0) {
            popupIn -= dt
            if (popupsLeft > 0 && popupIn <= 0) {
                popupsLeft--
                spawnPopup()
                val total = max(1, (r.popups * CrabRules.countScale(round) * mode.pack).toInt())
                val progress = 1.0 - popupsLeft.toDouble() / total
                popupIn = (1.2 - 0.6 * progress) * mode.gap / CrabRules.speedScale(round)
            }
            if (popupsLeft == 0 && crabs.none { !it.dead }) roundCleared()
            return
        }
        surgeIn -= dt
        if (surgeIn <= 0 && surgesDone < r.surges) {
            surgeIn = r.gap * mode.gap
            val count = max(1, (r.perSurge * CrabRules.countScale(round) * mode.pack).toInt())
            val half = r.arc * PI.toFloat() / 180f
            val centre = (Random.nextFloat() * 2 - 1) * half
            val last = surgesDone >= r.surges - 2
            val kings = if (last && r.lastKings > 0) r.lastKings else r.kings
            for (k in 0 until count) {
                val kind = when {
                    k >= count - kings -> CrabKind.KING
                    Random.nextFloat() < r.shell -> CrabKind.SHELL
                    Random.nextFloat() < r.jumpy -> CrabKind.JUMPY
                    else -> CrabKind.NORMAL
                }
                val angle = if (r.train) centre else (centre + (Random.nextFloat() * 2 - 1) * 0.3f).coerceIn(-half, half)
                pending.add(Pending(roundTime + k * CrabRules.stagger * (if (r.train) 1.4 else 1.0), kind, angle))
            }
            surgesDone++
            warnIfUnseen(rotate(seaDir, centre))
        }
        val due = pending.filter { it.at <= roundTime }
        pending.removeAll(due)
        for (p in due) spawnCrab(p.kind, p.angle)
        if (surgesDone >= r.surges && pending.isEmpty() && crabs.none { !it.dead }) roundCleared()
    }

    private fun spawnCrab(kind: CrabKind, angle: Float) {
        val g = grid ?: return
        val dir = rotate(seaDir, angle)
        var spot: Vec2? = null
        var reach = CrabRules.spawnMax
        // The farthest walkable spot in that direction, coming closer if the room (or table) is small.
        for (tries in 0 until 5) {
            for (k in 0 until 10) {
                val d = (CrabRules.spawnMin + Random.nextFloat() * (reach - CrabRules.spawnMin)) * s *
                    (if (tries > 0) 0.8f else 1f)
                val a = (Random.nextFloat() * 2 - 1) * 0.15f
                val p = Vec2(castlePos.x, castlePos.z) + rotate(dir, a) * d
                if (g.walkableAt(p.x, p.y)) { spot = p; break }
            }
            if (spot != null) break
            reach *= 0.75f
            if (reach < CrabRules.spawnMin) {
                // A small table: walk out from the castle to its edge instead.
                var last: Vec2? = null
                var d = CrabRules.castleRadius * s * 2
                while (d < CrabRules.spawnMax * s) {
                    val p = Vec2(castlePos.x, castlePos.z) + dir * d
                    if (!g.walkableAt(p.x, p.y)) break
                    last = p; d += g.cell
                }
                spot = last
                break
            }
        }
        val at = spot ?: (Vec2(castlePos.x, castlePos.z) + dir * (CrabRules.spawnMin * s))
        val node = CrabModels.crab(kind)
        node.scale = Vec3.all(s)
        val crab = Crab(node, kind, at, kind.hp)
        crab.y = castlePos.y
        crab.planAt = now + Random.nextDouble() * 0.3
        node.position = Vec3(at.x, castlePos.y, at.y)
        node.opacity = 0f
        node.runAction(Action.fadeIn(0.3))
        scene.root.addChild(node)
        crabs.add(crab)
    }

    private fun spawnPopup() {
        val g = grid ?: return
        var at: Vec2? = null
        for (k in 0 until 20) {
            val a = (Random.nextFloat() * 2 - 1) * 1.8f
            val d = (0.35f + Random.nextFloat() * 0.75f) * s
            val p = Vec2(castlePos.x, castlePos.z) + rotate(-seaDir, a) * d
            if (g.walkableAt(p.x, p.y)) { at = p; break }
        }
        val p = at ?: return
        val kind = if (Random.nextFloat() < 0.25f * CrabRules.round(round).shell + 0.1f * CrabRules.lap(round)) CrabKind.SHELL else CrabKind.NORMAL
        val node = CrabModels.crab(kind)
        node.scale = Vec3.all(s)
        val crab = Crab(node, kind, p, kind.hp)
        crab.popup = true
        crab.y = castlePos.y - 0.08f * s
        crab.heading = faceCamera(p)
        node.position = Vec3(p.x, crab.y, p.y)
        scene.root.addChild(node)
        crabs.add(crab)
        sandPuff(Vec3(p.x, castlePos.y, p.y), 6)
    }

    private fun roundCleared() {
        if (phase != Phase.PLAYING) return
        val bonus = CrabRules.roundBonus + CrabRules.heartBonus * hearts
        score += bonus
        saveBest()
        phase = Phase.CLEARED
        val next = CrabRules.round(round + 1)
        title = "Round $round cleared!"
        val unlock = Ammo.entries.firstOrNull { it.unlockRound == round + 1 && CrabRules.lap(round + 1) == 0 }
        val rest = "+$bonus for the castle (${hearts} ❤️ left)\nNext: ${next.name}" + (unlock?.let { "\nNew: ${it.emoji} ${it.label}" } ?: "")
        val prize = ArPrize.forRound(round)
        owned.add(prize)
        won = prize
        clearedDetail = "${prize.name}! It holds up ${prize.uses} crabs: put it on the floor before the next round.\n\n$rest"
        if (ArPrize.isChristmas()) {
            crackerClosed = true
            title = "Pull the cracker!"
            detail = "Drag across the cracker to see what's inside."
            primary = "Pull!"
        } else {
            title = "Round $round cleared! You won"
            detail = clearedDetail
            primary = "Next round"
        }
        secondary = ""
    }

    /** Christmas: pull the cracker open to get the round's prize. */
    fun pullCracker() {
        if (!crackerClosed) return
        crackerClosed = false
        title = "Bang! You won"
        detail = clearedDetail
        primary = "Next round"
        onWarn?.invoke()
    }

    private fun gameOver() {
        phase = Phase.OVER
        saveBest()
        title = "The crabs took your castle!"
        detail = "Score $score · Best $best\nYou reached round $round."
        primary = "Retry round"
        secondary = "Start over"
        pending.clear()
        castle?.runAction(Action.sequence(Action.scaleTo(s * 0.6f, 0.5)))
    }

    private fun saveBest() {
        if (score > best) { best = score; store.putInt(mode.key("crabAR-best"), best) }
        if (round > store.getInt(mode.key("crabAR-bestRound"))) store.putInt(mode.key("crabAR-bestRound"), round)
    }

    private fun clearCrabs() {
        for (c in crabs) c.node.removeFromParent()
        crabs.clear()
        for (sh in shots) sh.node.removeFromParent()
        shots.clear()
        pending.clear()
        castle?.let { it.removeAllActions(); it.scale = Vec3.all(s) }
    }

    // MARK: Crabs

    private fun moveCrabs(dt: Double) {
        val g = grid ?: return
        val r = CrabRules.round(round)
        val goal = Vec2(castlePos.x, castlePos.z)
        val wet = if (r.wet) 1.4f else 1f
        for (c in crabs) {
            if (c.dead) continue
            if (c.popup) { movePopup(c, dt); continue }
            if (phase != Phase.PLAYING) { animate(c, 0.0); continue }
            // Held up by a prize: stays put, waving its claws, then carries on.
            if (c.held > 0) { c.held -= dt; animate(c, dt * 0.15); continue }
            var moved = 0f
            if (c.stun > 0) {
                c.stun -= dt
                c.pos = c.pos + c.knock * dt.toFloat()
                c.knock = c.knock * 0.85f
            } else if (c.hop > 0) {
                c.hop -= dt
                val t = (1 - c.hop / 0.35).toFloat().coerceIn(0f, 1f)
                c.pos = c.hopFrom + (c.hopTo - c.hopFrom) * t
                c.y = castlePos.y + sin(t * PI.toFloat()) * 0.07f * s
                moved = 1f
                if (c.hop <= 0) { c.y = castlePos.y; c.path = null }
            } else {
                // Find (or find again) the way round the room's furniture.
                if ((c.path == null || c.plannedFor != g.version) && now >= c.planAt) {
                    c.path = g.findPath(c.pos.x, c.pos.y, goal.x, goal.y, CrabRules.castleRadius * s * 0.8f)
                    c.climbing = c.path == null
                    c.step = 0
                    c.plannedFor = g.version
                    c.planAt = now + 0.6 + Random.nextDouble() * 0.4
                }
                val target = c.path?.getOrNull(c.step) ?: goal
                val to = target - c.pos
                val dist = to.length
                val speed = c.kind.speed * s * wet * CrabRules.speedScale(round) * mode.speed * (if (c.climbing) 0.6f else 1f)
                val stepLen = speed * dt.toFloat()
                if (dist <= stepLen) {
                    c.pos = target
                    if (c.path != null && c.step < c.path!!.size - 1) c.step++
                } else {
                    val dir = to / dist
                    c.pos = c.pos + dir * stepLen
                    c.heading = turn(c.heading, atan2(-dir.y, dir.x), dt.toFloat() * 8f)
                }
                moved = 1f
                // Climbing straight over something: ride up over its top.
                val top = if (c.climbing) min(g.obstacleTopAt(c.pos.x, c.pos.y), 0.5f * s) else 0f
                c.y += ((castlePos.y + top) - c.y) * min(1f, dt.toFloat() * 6f)
                if (c.kind == CrabKind.JUMPY) {
                    c.hopIn -= dt
                    if (c.hopIn <= 0) {
                        c.hopIn = 1.6 + Random.nextDouble() * 2
                        val side = if (Random.nextBoolean()) 1f else -1f
                        val across = perpendicular(goal - c.pos) * (side * 0.14f * s)
                        val dest = c.pos + across
                        if (g.walkableAt(dest.x, dest.y)) { c.hop = 0.35; c.hopFrom = c.pos; c.hopTo = dest }
                    }
                }
            }
            animate(c, moved.toDouble() * dt)
            holdUp(c)
            if (distance2(c.pos, goal) < CrabRules.castleRadius * s) reachCastle(c)
        }
        crabs.removeAll { it.dead && it.node.parent == null }
    }

    private fun movePopup(c: Crab, dt: Double) {
        c.popupAge += dt
        val life = CrabRules.popupLife / CrabRules.speedScale(round)
        val up = 0.06f * s
        val base = castlePos.y
        c.y = when {
            c.popupAge < 0.25 -> base - 0.08f * s + (c.popupAge / 0.25).toFloat() * (0.08f * s)
            c.popupAge < life -> base + sin(((c.popupAge - 0.25) * 9).toFloat()) * up * 0.08f
            else -> base - ((c.popupAge - life) / 0.3).toFloat() * 0.08f * s
        }
        c.heading = turn(c.heading, faceCamera(c.pos), dt.toFloat() * 6f)
        animate(c, dt * 0.3)
        if (c.popupAge > life + 0.3) {
            c.dead = true
            c.node.removeFromParent()
            notice("Missed one!")
        }
    }

    private fun animate(c: Crab, walked: Double) {
        c.walk += (walked * 22).toFloat()
        c.node.position = Vec3(c.pos.x, c.y, c.pos.y)
        c.node.euler = vec3(0, c.heading, 0)
        c.node.child("body", recursive = false)?.let { body ->
            for (leg in body.children) {
                if (leg.name != "leg") continue
                val ph = leg.tags["phase"] as Float
                val side = leg.tags["side"] as Float
                leg.euler = vec3(sin(c.walk + ph) * 0.45f, 0, side * sin(c.walk * 0.5f + ph) * 0.15f)
            }
            val snap = sin(now.toFloat() * 7 + c.walk * 0.1f) * 0.15f
            body.child("clawL", false)?.euler = vec3(0, snap, 0)
            body.child("clawR", false)?.euler = vec3(0, -snap, 0)
        }
    }

    private fun reachCastle(c: Crab) {
        c.dead = true
        hearts--
        c.node.runAction(Action.sequence(Action.group(Action.scaleTo(0.01f, 0.25), Action.fadeOut(0.25)), Action.removeFromParent()))
        castle?.runAction(Action.sequence(
            Action.moveBy(0.01f * s, 0, 0, 0.05), Action.moveBy(-0.02f * s, 0, 0, 0.1), Action.moveBy(0.01f * s, 0, 0, 0.05)))
        sandPuff(castlePos + Vec3(0f, 0.1f * s, 0f), 10)
        notice(if (hearts > 0) "A crab got your castle! $hearts ❤️ left" else "")
        if (hearts <= 0) gameOver()
    }

    private fun hurt(c: Crab, damage: Int, from: Vec3) {
        if (c.dead) return
        c.hp -= damage
        val away = Vec2(c.pos.x - from.x, c.pos.y - from.z).let { if (it.length > 0.001f) it.normalized() else seaDir }
        if (c.hp > 0) {
            c.stun = 0.4
            c.knock = away * (0.5f * s)
            if (c.kind == CrabKind.SHELL) c.node.enumerate { if (it.name == "armour") it.runAction(Action.sequence(
                Action.group(Action.moveBy(0, 0.1f, 0, 0.3), Action.fadeOut(0.3)), Action.removeFromParent())) }
            floatText("Crack!", Vec3(c.pos.x, c.y + 0.12f * s, c.pos.y), Color4.WHITE)
            return
        }
        c.dead = true
        chain = if (now - lastKill < CrabRules.comboWindow) chain + 1 else 1
        lastKill = now
        val mult = CrabRules.comboMultiplier(chain)
        val points = (if (c.popup) 25 else c.kind.points) * mult
        score += points
        floatText(if (mult > 1) "+$points ×$mult" else "+$points", Vec3(c.pos.x, c.y + 0.12f * s, c.pos.y), Color4.SYSTEM_YELLOW)
        if (c.kind == CrabKind.KING) notice("King crab down! 👑")
        // Flipped and flung back towards the sea.
        val fling = Vec3(away.x, 0f, away.y) * (0.35f * s)
        c.node.runAction(Action.sequence(
            Action.group(
                Action.moveBy(fling.x, 0.18f * s, fling.z, 0.35).timing(com.saucyfinn.crabattack.ar.scene.Timing.EASE_OUT),
                Action.rotateBy(PI * 1.5, 0, PI * 0.5, 0.5)),
            Action.group(Action.moveBy(fling.x * 0.4f, -0.2f * s, fling.z * 0.4f, 0.4), Action.fadeOut(0.4)),
            Action.removeFromParent()))
    }

    // MARK: Throwing

    fun touchBegan(x: Float, y: Float, at: Double) {
        touching = true
        samples.clear()
        swatted.clear()
        samples.add(Sample(x, y, at))
    }

    fun touchMoved(x: Float, y: Float, at: Double) {
        if (!touching) return
        val prev = samples.last()
        samples.add(Sample(x, y, at))
        if (samples.size > 40) samples.removeAt(0)
        if (phase == Phase.PLAYING) {
            swat(prev.x, prev.y, x, y)
            if (swatted.isEmpty()) previewAim() else aimRing?.isHidden = true
        }
    }

    fun touchEnded(x: Float, y: Float, at: Double) {
        if (!touching) return
        touching = false
        val prev = samples.last()
        samples.add(Sample(x, y, at))
        aimRing?.isHidden = true
        when (phase) {
            Phase.PLACING -> if (reticleAt != null) place()
            Phase.READY -> if (placing != null && abs(x - samples.first().x) + abs(y - samples.first().y) < 40 * density) putPrize(x, y)
            Phase.PLAYING -> {
                swat(prev.x, prev.y, x, y)
                // A swipe that swatted crabs was the towel; otherwise an upward flick throws.
                if (swatted.isEmpty()) flick()?.let { (vel, from) -> throwAmmo(vel, from) }
            }
            else -> {}
        }
    }

    fun touchCancelled() { touching = false; aimRing?.isHidden = true }

    // MARK: The towel

    /** Swats every crab the finger passed over between two points on screen, flinging it the way the swipe went. */
    private fun swat(ax: Float, ay: Float, bx: Float, by: Float) {
        val pov = scene.pointOfView ?: return
        if (abs(bx - ax) + abs(by - ay) < 2f) return
        val right = pov.worldRight
        var ahead = (pov.worldFront + pov.worldUp).flat
        if (ahead.length > 0.01f) ahead = ahead.normalized()
        // The swipe's direction on screen, laid on the ground: right is right, up the screen is away from you.
        var push = (right * (bx - ax) + ahead * (ay - by)).flat
        push = if (push.length > 0.0001f) push.normalized() else Vec3(0f, 0f, -1f)
        val reach = towel.width * density
        for (c in crabs) {
            if (c.dead || c in swatted) continue
            val centre = Vec3(c.pos.x, c.y + c.kind.radius * 0.6f * s, c.pos.y)
            // Only crabs within the towel's reach of the phone.
            if ((centre - pov.worldPosition).length > towel.reach) continue
            val sp = scene.projectPoint(centre)
            if (sp.z <= 0f || sp.z >= 1f) continue
            val edge = scene.projectPoint(centre + right * (c.kind.radius * s))
            val size = sqrt((edge.x - sp.x) * (edge.x - sp.x) + (edge.y - sp.y) * (edge.y - sp.y))
            if (segmentDistance(sp.x, sp.y, ax, ay, bx, by) <= reach + size) {
                swatted.add(c)
                hurt(c, towel.damage, centre - push * 0.2f)
            }
        }
    }

    /** The throw the finger's flick asks for: launch velocity and where it leaves the hand. Null if it isn't a flick. */
    private fun flick(): Pair<Vec3, Vec3>? {
        if (samples.size < 2) return null
        val last = samples.last()
        val first = samples.lastOrNull { last.t - it.t >= 0.08 } ?: samples.first()
        val span = (last.t - first.t).coerceAtLeast(0.016)
        val vx = (last.x - first.x) / density / span.toFloat()
        val up = -(last.y - first.y) / density / span.toFloat()
        val speed = CrabRules.launchSpeed(up) ?: return null
        val pov = scene.pointOfView ?: return null
        var ahead = (pov.worldFront + pov.worldUp).flat
        if (ahead.length < 0.01f) ahead = pov.worldFront.flat
        ahead = ahead.normalized()
        // Aim where the finger let go across the screen, curved a little by a sideways flick.
        val (_, ray) = scene.ray(last.x, scene.viewHeight / 2f)
        val rayFlat = ray.flat.normalized()
        var yaw = atan2(ahead.x * rayFlat.z - ahead.z * rayFlat.x, ahead.x * rayFlat.x + ahead.z * rayFlat.z)
        yaw += atan2(vx, up) * 0.45f
        val dir = Vec3(ahead.x * cos(yaw) - ahead.z * sin(yaw), 0f, ahead.x * sin(yaw) + ahead.z * cos(yaw))
        val a = CrabRules.launchAngleDegrees * PI.toFloat() / 180f
        val vel = (dir * cos(a) + Vec3.UP * sin(a)) * (speed * s)
        val hand = max(s, 0.5f)
        val from = pov.worldPosition + dir * (0.12f * hand) - Vec3.UP * (0.08f * hand)
        return vel to from
    }

    private fun previewAim() {
        val (vel, from) = flick() ?: run { aimRing?.isHidden = true; return }
        var p = from; var v = vel
        val g = CrabRules.gravity * s
        for (k in 0 until 240) {
            v = v - Vec3.UP * (g / 60f)
            p = p + v / 60f
            if (p.y <= castlePos.y) break
        }
        val ring = aimRing ?: CrabModels.ring(0.07f, Color4.rgb(1.0, 1.0, 1.0, 0.9)).also { scene.root.addChild(it); aimRing = it }
        ring.isHidden = false
        ring.scale = Vec3.all(s * ammo.hitRadius / Ammo.JANDAL.hitRadius)
        ring.position = Vec3(p.x, castlePos.y + 0.004f, p.z)
    }

    private fun throwAmmo(vel: Vec3, from: Vec3) {
        if (ammo.recharge > 0 && now < rechargeUntil) { notice("${ammo.emoji} recharging…"); return }
        if (ammo.recharge > 0) rechargeUntil = now + ammo.recharge
        val node = CrabModels.ammo(ammo)
        node.scale = Vec3.all(s)
        node.position = from
        scene.root.addChild(node)
        shots.add(Shot(node, ammo, from, vel))
    }

    fun nextAmmo() {
        val open = CrabRules.unlocked(round)
        ammo = open[(open.indexOf(ammo) + 1) % open.size]
        notice("${ammo.emoji} ${ammo.label}")
    }

    private fun moveShots(dt: Double) {
        val g = grid
        val gravity = CrabRules.gravity * s
        val step = dt.toFloat()
        for (sh in shots) {
            if (sh.done) continue
            sh.age += dt
            if (sh.resting > 0) {
                sh.resting -= dt
                if (sh.resting <= 0) finish(sh)
                continue
            }
            sh.vel = sh.vel - Vec3.UP * (gravity * step)
            sh.pos = sh.pos + sh.vel * step
            sh.node.position = sh.pos
            sh.node.euler = sh.node.euler + sh.spin * step
            // Crabs
            for (c in crabs) {
                if (c.dead || c in sh.hit || sh.hits >= sh.ammo.pierce) continue
                val centre = Vec3(c.pos.x, c.y + c.kind.radius * 0.7f * s, c.pos.y)
                if (distance3(sh.pos, centre) < (sh.ammo.hitRadius + c.kind.radius) * s) {
                    sh.hit.add(c)
                    if (sh.ammo.splash > 0) { splash(sh); break }
                    hurt(c, sh.ammo.damage, sh.pos - sh.vel * 0.05f)
                    sh.hits++
                    if (sh.hits >= sh.ammo.pierce) { sh.vel = Vec3(sh.vel.x * -0.2f, 0.6f * s, sh.vel.z * -0.2f) }
                }
            }
            if (sh.done) continue
            // Real things in the way: the sofa, a box, the table top above the floor.
            if (g != null) {
                val top = g.obstacleTopAt(sh.pos.x, sh.pos.z)
                val h = sh.pos.y - g.surfaceY
                if (top > 0 && h > 0 && h < top) {
                    if (sh.ammo.splash > 0) { splash(sh); continue }
                    sh.vel = Vec3(-sh.vel.x * 0.25f, min(sh.vel.y, 0f), -sh.vel.z * 0.25f)
                    sh.pos = sh.pos + sh.vel * step * 2f
                }
            }
            // The ground
            val ground = groundUnder(sh.pos)
            if (ground != null && sh.pos.y <= ground && sh.vel.y < 0) {
                sh.pos = sh.pos.withY(ground)
                if (sh.ammo.splash > 0) { splash(sh); continue }
                if (sh.bounces < sh.ammo.bounces) {
                    sh.bounces++
                    sh.vel = Vec3(sh.vel.x * 0.7f, -sh.vel.y * 0.55f, sh.vel.z * 0.7f)
                    sh.hit.clear()
                } else {
                    sh.vel = Vec3.ZERO
                    sh.spin = Vec3.ZERO
                    sh.resting = 0.8
                    sandPuff(sh.pos, 3)
                }
            }
            if (sh.age > 6 || sh.pos.y < castlePos.y - 1.5f) finish(sh)
        }
        shots.removeAll { it.done }
    }

    /** The surface under a point, or null off the edge of a table. */
    private fun groundUnder(p: Vec3): Float? {
        val g = grid ?: return castlePos.y
        if (!onTable) return g.surfaceY
        val i = g.cellX(p.x); val j = g.cellZ(p.z)
        return if (g.inside(i, j) && g.isWalkable(i, j)) g.surfaceY else floorY
    }

    private fun splash(sh: Shot) {
        val radius = sh.ammo.splash * s
        for (c in crabs) {
            if (c.dead) continue
            if (distance2(c.pos, Vec2(sh.pos.x, sh.pos.z)) < radius + c.kind.radius * s) hurt(c, sh.ammo.damage, sh.pos)
        }
        val ring = CrabModels.ring(radius, Color4.rgb(0.6, 0.85, 1.0, 0.8))
        ring.position = Vec3(sh.pos.x, (groundUnder(sh.pos) ?: sh.pos.y) + 0.005f, sh.pos.z)
        ring.scale = Vec3.all(0.2f)
        scene.root.addChild(ring)
        ring.runAction(Action.sequence(Action.group(Action.scaleTo(1, 0.35), Action.fadeOut(0.45)), Action.removeFromParent()))
        for (k in 0 until 8) droplet(sh.pos)
        finish(sh)
    }

    private fun finish(sh: Shot) {
        sh.done = true
        sh.node.runAction(Action.sequence(Action.fadeOut(0.25), Action.removeFromParent()))
    }

    // MARK: Effects

    private fun sandPuff(at: Vec3, count: Int) {
        for (k in 0 until count) {
            val grain = Node(null, Geometry.sphere(0.008f * s, 6).also { it.materials = listOf(Material.lambert(Color4.rgb(0.9, 0.78, 0.55))) })
            grain.hitTestable = false
            grain.position = at
            scene.root.addChild(grain)
            val a = Random.nextFloat() * 2 * PI.toFloat()
            val d = (0.04f + Random.nextFloat() * 0.06f) * s
            grain.runAction(Action.sequence(
                Action.group(Action.moveBy(cos(a) * d, 0.05f * s, sin(a) * d, 0.3), Action.fadeOut(0.4)),
                Action.removeFromParent()))
        }
    }

    private fun droplet(at: Vec3) {
        val drop = Node(null, Geometry.sphere(0.01f * s, 6).also { it.materials = listOf(Material.constant(Color4.rgb(0.55, 0.8, 1.0, 0.9))) })
        drop.hitTestable = false
        drop.position = at
        scene.root.addChild(drop)
        val a = Random.nextFloat() * 2 * PI.toFloat()
        val d = (0.08f + Random.nextFloat() * 0.12f) * s
        drop.runAction(Action.sequence(
            Action.group(Action.moveBy(cos(a) * d, 0.08f * s, sin(a) * d, 0.35), Action.fadeOut(0.45)),
            Action.removeFromParent()))
    }

    private fun floatText(text: String, at: Vec3, colour: Color4) {
        val glyph = Node(null, Text.geometry(text, 10f, colour))
        glyph.hitTestable = false
        val k = 0.012f * max(0.45f, s)
        glyph.scale = Vec3.all(k)
        val geo = glyph.geometry!!
        glyph.position = Vec3(-(geo.boundsMax.x + geo.boundsMin.x) / 2 * k, 0f, 0f)
        val holder = Node()
        holder.billboard = true
        holder.hitTestable = false
        holder.position = at
        holder.addChild(glyph)
        scene.root.addChild(holder)
        holder.runAction(Action.sequence(
            Action.group(Action.moveBy(0, 0.2f * s, 0, 1.0), Action.sequence(Action.wait(0.6), Action.fadeOut(0.4))),
            Action.removeFromParent()))
    }

    private fun notice(text: String) {
        message = text
        messageUntil = now + 2.0
    }

    // MARK: Buttons

    // MARK: Pause

    fun pausePressed() { paused = true; touching = false; aimRing?.isHidden = true }
    fun resumePressed() { paused = false }
    fun restartPressed() {
        paused = false
        if (castle != null) startRound(1, fresh = true) else owned.clear()
    }
    val isPaused get() = paused

    fun primaryPressed() {
        when (phase) {
            Phase.READY -> begin()
            Phase.CLEARED -> if (crackerClosed) pullCracker() else startRound(round + 1, fresh = false)
            Phase.OVER -> { score = scoreAtRoundStart; castle?.scale = Vec3.all(s); startRound(round, fresh = false) }
            else -> {}
        }
    }

    fun secondaryPressed() {
        if (phase == Phase.OVER) { castle?.scale = Vec3.all(s); startRound(1, fresh = true) }
    }

    fun placePressed() { if (phase == Phase.PLACING && reticleAt != null) place() }


    /** Pick the castle up and build it somewhere else. */
    fun movePressed() {
        clearPlaced(returning = true)
        clearCrabs()
        castle?.removeFromParent(); castle = null
        scanNode?.removeFromParent(); scanNode = null
        grid = null
        phase = Phase.PLACING
        title = ""; detail = ""; primary = ""; secondary = ""
    }

    // MARK: Display

    private fun pushHud() {
        val r = CrabRules.round(round)
        val alive = crabs.count { !it.dead }
        val toCome = if (r.popups > 0) popupsLeft else pending.size +
            max(0, r.surges - surgesDone) * max(1, (r.perSurge * CrabRules.countScale(round) * mode.pack).toInt())
        val ready = if (ammo.recharge > 0) (1 - ((rechargeUntil - now) / ammo.recharge)).toFloat().coerceIn(0f, 1f) else 1f
        val hint = when (phase) {
            Phase.PLACING -> if (reticleAt == null) "Point your phone at the floor or a table and move it slowly." else ""
            Phase.PLAYING -> if (round == 1 && roundTime < 10) "Swipe across crabs to swat them with your towel, or flick up to throw." else ""
            Phase.READY, Phase.CLEARED -> ""
            Phase.OVER -> ""
        }
        val msg = if (phase == Phase.PLACING) message else if (now < messageUntil) message else ""
        onHud?.invoke(Hud(phase, round, r.name, score, best, hearts, alive + (if (phase == Phase.PLAYING) toCome else 0),
            ammo, ready, CrabRules.unlocked(round).size > 1, msg, hint, title, detail, primary, secondary,
            reticleAt != null, if (phase == Phase.READY) owned.toList() else emptyList(), if (phase == Phase.READY) placing else null,
            phase == Phase.CLEARED && crackerClosed, if (phase == Phase.CLEARED && !crackerClosed) won?.emoji ?: "" else "",
            if (phase == Phase.PLAYING) offscreenArrows() else emptyList()))
    }

    // MARK: Prizes

    /** Pick a prize from the tray; the next tap on the floor puts it there. Tapping it again puts it back. */
    fun selectPrize(index: Int) {
        if (phase != Phase.READY || index !in owned.indices) return
        val p = owned[index]
        placing = if (placing == p) null else p
        placing?.let { notice("Tap the floor to put down the ${it.name.lowercase()}") }
    }

    /** Puts the chosen prize on the surface where a tap on the screen points. */
    private fun putPrize(x: Float, y: Float) {
        val prize = placing ?: return
        val g = grid ?: return
        val (origin, dir) = scene.ray(x, y)
        if (abs(dir.y) < 0.0001f) return
        val t = (g.surfaceY - origin.y) / dir.y
        if (t <= 0) { notice("Point at the floor to put it down"); return }
        val hit = origin + dir * t
        val at = Vec2(hit.x, hit.z)
        val i = g.cellX(at.x); val j = g.cellZ(at.y)
        if (!g.inside(i, j) || g.isBlocked(i, j) || distance2(at, Vec2(castlePos.x, castlePos.z)) <= CrabRules.castleRadius * s * 1.2f ||
            (onTable && !g.isWalkable(i, j))) {
            notice("Can't put it there"); return
        }
        val node = CrabModels.prize(prize)
        node.position = Vec3(at.x, g.surfaceY, at.y)
        scene.pointOfView?.worldPosition?.let { cam -> node.euler = vec3(0, atan2(cam.x - at.x, cam.z - at.y), 0) }
        node.scale = Vec3.all(0.01f)
        node.runAction(Action.scaleTo(s, 0.3).timing(com.saucyfinn.crabattack.ar.scene.Timing.EASE_OUT))
        scene.root.addChild(node)
        placed.add(Placed(prize, node, at))
        owned.remove(prize)
        placing = null
        notice("${prize.emoji} Holds up ${prize.uses} crabs")
        sandPuff(Vec3(at.x, g.surfaceY, at.y), 6)
    }

    /** A crab that walks into a prize is held up for a moment, once per prize; the prize wears out after its uses. */
    private fun holdUp(c: Crab) {
        for (p in placed) {
            if (p.left <= 0 || c in p.passed) continue
            if (distance2(c.pos, p.pos) >= (p.prize.radius + c.kind.radius) * s) continue
            p.passed.add(c)
            c.held = p.prize.hold * (if (c.kind == CrabKind.KING) 0.5 else 1.0)
            p.left--
            p.node.runAction(Action.sequence(Action.scaleTo(s * 1.12f, 0.08), Action.scaleTo(s, 0.12)))
            if (p.left <= 0) {
                sandPuff(Vec3(p.pos.x, castlePos.y + 0.05f * s, p.pos.y), 10)
                p.node.runAction(Action.sequence(Action.group(Action.scaleTo(0.01f, 0.3), Action.fadeOut(0.3)), Action.removeFromParent()))
                notice("${p.prize.emoji} used up")
            }
            break
        }
        placed.removeAll { it.left <= 0 }
    }

    /** Takes the prizes off the floor: back into the tray (moving the castle), or gone (starting over). */
    private fun clearPlaced(returning: Boolean) {
        for (p in placed) {
            p.node.removeFromParent()
            if (returning && p.left > 0) owned.add(p.prize)
        }
        placed.clear()
        placing = null
    }

    // MARK: Crabs you can't see

    /** Where a world point is relative to the camera: x right, y up, z behind (metres). */
    private fun cameraLocal(p: Vec3): Vec3? {
        val pov = scene.pointOfView ?: return null
        val d = p - pov.worldPosition
        return Vec3(d.dot(pov.worldRight), d.dot(pov.worldUp), -d.dot(pov.worldFront))
    }

    private fun onScreen(p: Vec3): Boolean {
        val local = cameraLocal(p) ?: return true
        if (local.z >= 0f) return false
        val sp = scene.projectPoint(p)
        return sp.x >= 0 && sp.x <= scene.viewWidth && sp.y >= 0 && sp.y <= scene.viewHeight
    }

    /** A wave is starting where you aren't looking: say which way to turn. */
    private fun warnIfUnseen(dir: Vec2) {
        val at = Vec2(castlePos.x, castlePos.z) + dir * (CrabRules.spawnMin * s)
        val p = Vec3(at.x, castlePos.y, at.y)
        if (onScreen(p)) return
        val local = cameraLocal(p) ?: return
        val side = if (local.z > 0 && abs(local.x) < local.z) "behind you" else if (local.x < 0) "your left" else "your right"
        notice("🦀 Crabs coming from $side!")
        onWarn?.invoke()
    }

    /** Called when a wave starts off the screen (the activity buzzes the phone). */
    var onWarn: (() -> Unit)? = null

    /**
     * A marker at the edge of the screen for every crab that's off it, pointing the way to turn. Crabs close together
     * on screen share one marker with a count.
     */
    private fun offscreenArrows(): List<EdgeArrow> {
        val w = scene.viewWidth.toFloat(); val h = scene.viewHeight.toFloat()
        // Keep clear of the score bar at the top and the buttons at the bottom.
        val left = 34 * density; val right = w - 34 * density; val top = 120 * density; val bottom = h - 150 * density
        if (right <= left || bottom <= top) return emptyList()
        val cx = (left + right) / 2; val cy = (top + bottom) / 2
        val out = ArrayList<EdgeArrow>()
        for (c in crabs) {
            if (c.dead) continue
            val p = Vec3(c.pos.x, c.y + c.kind.radius * s, c.pos.y)
            if (onScreen(p)) continue
            val local = cameraLocal(p) ?: continue
            var dx = local.x; var dy = -local.y
            if (local.z > 0) dy = abs(dy) + local.z * 0.5f    // behind you: point down and to its side
            val len = sqrt(dx * dx + dy * dy)
            if (len < 0.0001f) { dx = 0f; dy = 1f } else { dx /= len; dy /= len }
            val tx = if (abs(dx) > 0.0001f) (right - cx) / abs(dx) else Float.MAX_VALUE
            val ty = if (abs(dy) > 0.0001f) (bottom - cy) / abs(dy) else Float.MAX_VALUE
            val t = min(tx, ty)
            val x = cx + dx * t; val y = cy + dy * t
            val near = out.firstOrNull { sqrt((it.x - x) * (it.x - x) + (it.y - y) * (it.y - y)) < 48 * density }
            if (near != null) { near.count++; near.king = near.king || c.kind == CrabKind.KING }
            else out.add(EdgeArrow(x, y, atan2(dy, dx), 1, c.kind == CrabKind.KING))
        }
        return out
    }

    // MARK: Helpers

    private fun faceCamera(p: Vec2): Float {
        val cam = scene.pointOfView?.worldPosition ?: return 0f
        // Face +z towards the camera: the crab's front is its +z.
        return atan2(cam.x - p.x, cam.z - p.y)
    }

    companion object {
        fun rotate(v: Vec2, a: Float) = Vec2(v.x * cos(a) - v.y * sin(a), v.x * sin(a) + v.y * cos(a))
        fun perpendicular(v: Vec2): Vec2 { val n = v.normalized(); return Vec2(-n.y, n.x) }
        fun distance2(a: Vec2, b: Vec2) = (a - b).length
        fun distance3(a: Vec3, b: Vec3) = (a - b).length
        fun segmentDistance(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f) else 0f
            val qx = ax + t * dx - px; val qy = ay + t * dy - py
            return sqrt(qx * qx + qy * qy)
        }
        fun distanceXZ(a: Vec3, b: Vec3) = sqrt((a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z))
        fun turn(from: Float, to: Float, rate: Float): Float {
            var d = to - from
            while (d > PI) d -= 2 * PI.toFloat()
            while (d < -PI) d += 2 * PI.toFloat()
            return from + d * min(1f, rate)
        }
    }
}
