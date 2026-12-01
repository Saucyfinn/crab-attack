package com.saucyfinn.crabattack.ar.scene

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How a timed action eases (SCNActionTimingMode). */
enum class Timing { LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT }

private fun ease(t: Float, mode: Timing): Float = when (mode) {
    Timing.LINEAR -> t
    Timing.EASE_IN -> 1 - cos(t * PI.toFloat() / 2)
    Timing.EASE_OUT -> sin(t * PI.toFloat() / 2)
    Timing.EASE_IN_OUT -> (1 - cos(t * PI.toFloat())) / 2
}

/** Runs an action on a node. `advance` returns the time left over when it finishes, or -1 while it is running. */
abstract class ActionRunner {
    abstract fun advance(node: Node, dt: Double): Double
}

/**
 * Something a node does over time (SCNAction): move, turn, scale, fade, wait, or a
 * sequence or group of those. An Action is a recipe; each run gets a fresh runner.
 */
abstract class Action {
    var timing: Timing = Timing.LINEAR
    abstract fun runner(): ActionRunner

    fun timing(mode: Timing): Action { timing = mode; return this }

    companion object {
        fun wait(seconds: Double): Action = timed(seconds, begin = {}) { _, _, _ -> }

        fun moveBy(x: Number, y: Number, z: Number, duration: Double): Action {
            val d = vec3(x, y, z)
            return incremental(duration) { node, step -> node.position = node.position + d * step }
        }

        fun moveTo(to: Vec3, duration: Double): Action {
            var from = Vec3.ZERO
            return timed(duration, begin = { from = it.position }) { node, t, _ -> node.position = mix(from, to, t) }
        }

        fun rotateBy(x: Number, y: Number, z: Number, duration: Double): Action {
            val d = vec3(x, y, z)
            return incremental(duration) { node, step -> node.euler = node.euler + d * step }
        }

        /** Turns to these euler angles. With `shortest`, each angle takes the shorter way round. */
        fun rotateTo(x: Number, y: Number, z: Number, duration: Double, shortest: Boolean = false): Action {
            val target = vec3(x, y, z)
            var from = Vec3.ZERO
            var to = target
            return timed(duration, begin = {
                from = it.euler
                to = if (shortest) Vec3(near(from.x, target.x), near(from.y, target.y), near(from.z, target.z)) else target
            }) { node, t, _ -> node.euler = mix(from, to, t) }
        }

        fun scaleTo(s: Number, duration: Double): Action {
            val target = s.toFloat()
            var from = Vec3.ONE
            return timed(duration, begin = { from = it.scale }) { node, t, _ -> node.scale = mix(from, Vec3.all(target), t) }
        }

        fun fadeOut(duration: Double) = fadeOpacity(0f, duration)
        fun fadeIn(duration: Double) = fadeOpacity(1f, duration)

        fun fadeOpacity(to: Number, duration: Double): Action {
            val target = to.toFloat()
            var from = 1f
            return timed(duration, begin = { from = it.opacity }) { node, t, _ -> node.opacity = from + (target - from) * t }
        }

        fun hide(): Action = run { it.isHidden = true }
        fun unhide(): Action = run { it.isHidden = false }
        fun removeFromParent(): Action = run { it.removeFromParent() }

        /** Runs a block once. */
        fun run(block: (Node) -> Unit): Action = object : Action() {
            override fun runner() = object : ActionRunner() {
                override fun advance(node: Node, dt: Double): Double { block(node); return dt }
            }
        }

        /** Calls `block` every frame for `duration` seconds with the time elapsed (customAction). */
        fun custom(duration: Double, block: (Node, Double) -> Unit): Action =
            timed(duration, begin = {}) { node, _, elapsed -> block(node, elapsed) }

        fun sequence(vararg actions: Action): Action = sequence(actions.toList())

        fun sequence(actions: List<Action>): Action = object : Action() {
            override fun runner() = object : ActionRunner() {
                var index = 0
                var current: ActionRunner? = null
                override fun advance(node: Node, dt: Double): Double {
                    var left = dt
                    while (index < actions.size) {
                        val r = current ?: actions[index].runner().also { current = it }
                        val rest = r.advance(node, left)
                        if (rest < 0) return -1.0
                        left = rest
                        index++
                        current = null
                    }
                    return left
                }
            }
        }

        fun group(vararg actions: Action): Action = object : Action() {
            override fun runner() = object : ActionRunner() {
                val runners = actions.map { it.runner() }.toMutableList()
                var leftover = Double.MAX_VALUE
                override fun advance(node: Node, dt: Double): Double {
                    val it = runners.iterator()
                    while (it.hasNext()) {
                        val rest = it.next().advance(node, dt)
                        if (rest >= 0) { leftover = minOf(leftover, rest); it.remove() }
                    }
                    return if (runners.isEmpty()) (if (leftover == Double.MAX_VALUE) dt else leftover) else -1.0
                }
            }
        }

        fun repeatForever(action: Action): Action = object : Action() {
            override fun runner() = object : ActionRunner() {
                var current = action.runner()
                override fun advance(node: Node, dt: Double): Double {
                    var left = dt
                    var guard = 0
                    while (guard++ < 100) {
                        val rest = current.advance(node, left)
                        if (rest < 0) return -1.0
                        current = action.runner()
                        if (rest <= 0.0) return -1.0
                        left = rest
                    }
                    return -1.0
                }
            }
        }

        fun repeat(action: Action, count: Int): Action = sequence(List(count) { action })

        /** An action that runs over `duration`, calling `update` with the eased progress (0 to 1). */
        private fun timed(duration: Double, begin: (Node) -> Unit, update: (Node, Float, Double) -> Unit): Action =
            object : Action() {
                override fun runner(): ActionRunner {
                    val mode = timing
                    return object : ActionRunner() {
                        var elapsed = 0.0
                        var started = false
                        override fun advance(node: Node, dt: Double): Double {
                            if (!started) { started = true; begin(node) }
                            elapsed += dt
                            if (duration <= 0.0) { update(node, 1f, elapsed); return elapsed }
                            val t = (elapsed / duration).coerceAtMost(1.0).toFloat()
                            update(node, ease(t, mode), minOf(elapsed, duration))
                            return if (elapsed >= duration) elapsed - duration else -1.0
                        }
                    }
                }
            }

        /** A relative action (moveBy, rotateBy): applies its change in steps, so it adds to other actions. */
        private fun incremental(duration: Double, apply: (Node, Float) -> Unit): Action =
            object : Action() {
                override fun runner(): ActionRunner {
                    val mode = timing
                    return object : ActionRunner() {
                        var elapsed = 0.0
                        var done = 0f
                        override fun advance(node: Node, dt: Double): Double {
                            elapsed += dt
                            val t = if (duration <= 0.0) 1f else (elapsed / duration).coerceAtMost(1.0).toFloat()
                            val e = ease(t, mode)
                            apply(node, e - done)
                            done = e
                            return if (duration <= 0.0 || elapsed >= duration) elapsed - maxOf(0.0, duration) else -1.0
                        }
                    }
                }
            }

        private fun near(from: Float, to: Float): Float {
            var d = to - from
            val twoPi = 2 * PI.toFloat()
            d = ((d % twoPi) + twoPi) % twoPi
            if (d > PI.toFloat()) d -= twoPi
            return from + d
        }
    }
}
