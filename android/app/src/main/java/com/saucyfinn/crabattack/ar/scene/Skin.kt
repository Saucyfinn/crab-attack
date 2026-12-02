package com.saucyfinn.crabattack.ar.scene

import kotlin.math.floor
import kotlin.math.sqrt

/** The most joints a skinned model can have (the shader's bone array holds 3 vec4 each). */
const val MAX_JOINTS = 70

/** One animation, baked: for each frame and joint, a 3x4 matrix (rows r0 r1 r2) that moves
 *  a bind-pose vertex to where that joint puts it. */
class SkinClip(val fps: Float, val frames: Int, val data: FloatArray) {
    val duration: Float get() = frames / fps
}

/** What a skinned geometry carries besides its mesh: per-vertex joints and weights, and its clips. */
class Skin(
    val jointCount: Int,
    /** 4 per vertex, as floats so they go straight into a vertex buffer. */
    val joints: FloatArray,
    val weights: FloatArray,
    val clips: Map<String, SkinClip>,
)

/**
 * Plays a skinned model's idle, walk and run, like the iOS game: which one, and how fast,
 * follows how fast the model is moving across the ground. One per model node.
 */
class SkinPlayer(private val skin: Skin, private val fullSizeScale: Float) {
    private enum class Motion(val key: String) { IDLE("idle"), WALK("walk"), RUN("run") }

    private var motion = Motion.IDLE
    private var previous: Motion? = null
    private var blend = 1f                                // 0..1 from previous into motion
    private val time = FloatArray(3)                      // each clip's own time, so blends are smooth
    private var rate = 1f
    private var lastNanos = 0L
    private var lastX = 0f; private var lastZ = 0f
    private var speed = 0f                                // smoothed, metres a second at full size
    private val pose = FloatArray(skin.jointCount * 12)
    private val scratch = FloatArray(skin.jointCount * 12)

    init {
        // Start each copy at a different point in its idle, so a crowd doesn't move in step.
        time[0] = (Math.random() * (skin.clips["idle"]?.duration ?: 1f)).toFloat()
    }

    /** The bone matrices to draw with this frame. [world] is the model's world matrix. */
    fun pose(world: FloatArray, nanos: Long = System.nanoTime()): FloatArray {
        if (lastNanos == 0L) { lastNanos = nanos; lastX = world[12]; lastZ = world[14] }
        val dt = ((nanos - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        if (dt <= 0f) return pose
        lastNanos = nanos

        // How fast across the ground, in the model's own (full-size) metres.
        val scale = sqrt(world[0] * world[0] + world[1] * world[1] + world[2] * world[2]) / fullSizeScale
        val dx = world[12] - lastX; val dz = world[14] - lastZ
        lastX = world[12]; lastZ = world[14]
        val now = if (scale > 1e-6f) sqrt(dx * dx + dz * dz) / dt / scale else 0f
        speed = speed * 0.8f + now * 0.2f
        choose(speed)

        for (m in Motion.entries) {
            val clip = skin.clips[m.key] ?: continue
            if (m == motion || m == previous) time[m.ordinal] = (time[m.ordinal] + dt * (if (m == motion) rate else 1f)) % clip.duration
        }
        blend = (blend + dt / BLEND).coerceAtMost(1f)
        if (blend >= 1f) previous = null

        sample(motion, pose)
        val p = previous
        if (p != null) {
            sample(p, scratch)
            for (i in pose.indices) pose[i] = scratch[i] + (pose[i] - scratch[i]) * blend
        }
        return pose
    }

    private fun choose(metresPerSecond: Float) {
        val (next, r) = when {
            metresPerSecond < 0.08f -> Motion.IDLE to 1f
            metresPerSecond < 1.4f -> Motion.WALK to (metresPerSecond / WALK_PACE).coerceIn(0.5f, 1.6f)
            else -> Motion.RUN to (metresPerSecond / RUN_PACE).coerceIn(0.6f, 1.5f)
        }
        rate = r
        if (next != motion && skin.clips.containsKey(next.key)) {
            previous = motion; motion = next; blend = 0f
            time[next.ordinal] = 0f
        }
    }

    /** One clip's pose at its current time, between its two nearest frames. */
    private fun sample(m: Motion, out: FloatArray) {
        val clip = skin.clips[m.key] ?: skin.clips.getValue("idle")
        val f = time[m.ordinal] * clip.fps
        val a = floor(f).toInt() % clip.frames
        val b = (a + 1) % clip.frames
        val t = f - floor(f)
        val n = skin.jointCount * 12
        val oa = a * n; val ob = b * n
        val d = clip.data
        for (i in 0 until n) out[i] = d[oa + i] + (d[ob + i] - d[oa + i]) * t
    }

    private companion object {
        const val BLEND = 0.25f
        const val WALK_PACE = 0.95f      // how fast each animation moves them (metres a second)
        const val RUN_PACE = 2.6f
    }
}
