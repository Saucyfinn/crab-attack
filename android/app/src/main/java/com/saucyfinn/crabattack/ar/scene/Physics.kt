package com.saucyfinn.crabattack.ar.scene

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A physics shape, in the node's own space. Scaled with the node, so a tabletop
 *  character's hit shapes shrink with it (SceneKit needed them rebuilt; here it is automatic). */
sealed class Shape {
    data class Sphere(val radius: Float) : Shape()
    /** `height` is the whole height, caps included, along y (SCNCapsule). */
    data class Capsule(val radius: Float, val height: Float) : Shape()
    data class Box(val w: Float, val h: Float, val l: Float) : Shape()
}

enum class BodyType { STATIC, KINEMATIC, DYNAMIC }

/** SCNPhysicsBody. Dynamic bodies must be spheres (spitballs). */
class PhysicsBody(
    val type: BodyType,
    val shape: Shape,
    var category: Int = 1,
    var collisionMask: Int = -1,
    var contactMask: Int = 0,
) {
    var restitution = 0.5f
    var friction = 0.5f
    var damping = 0.1f
    var velocity = Vec3.ZERO
    /** A dynamic body can turn off gravity (the remote spitballs in party games move themselves). */
    var affectedByGravity = true
    internal val touching = HashSet<Node>()

    fun copy(): PhysicsBody = PhysicsBody(type, shape, category, collisionMask, contactMask).also {
        it.restitution = restitution; it.friction = friction; it.damping = damping
        it.velocity = velocity; it.affectedByGravity = affectedByGravity
    }
}

/** A contact between a dynamic ball and something it touched (SCNPhysicsContact). */
class Contact(val ball: Node, val other: Node, val point: Vec3, val normal: Vec3)

/**
 * A small physics world: spitballs (dynamic spheres) fly under gravity, bounce off
 * static and kinematic shapes, and report contacts, like SceneKit's didBegin contact.
 */
class PhysicsWorld {
    var gravity = Vec3(0f, -9.81f, 0f)
    var onContact: ((Contact) -> Unit)? = null

    private class Collider(val node: Node, val body: PhysicsBody, val world: FloatArray) {
        var inverse: FloatArray? = null
        fun inv(): FloatArray = inverse ?: Mat4.invert(world).also { inverse = it }
    }

    fun step(root: Node, dt: Double) {
        if (dt <= 0) return
        val balls = ArrayList<Node>()
        val colliders = ArrayList<Collider>()
        collect(root, Mat4.identity(), balls, colliders, root.scene?.pointOfView)
        if (balls.isEmpty()) return
        for (ball in balls) stepBall(ball, dt.toFloat(), colliders)
    }

    private fun collect(node: Node, parentWorld: FloatArray, balls: MutableList<Node>,
                        colliders: MutableList<Collider>, cam: Node?) {
        if (node.isHidden) return
        val world = if (node.billboard && cam != null) node.worldMatrix() else Mat4.multiply(parentWorld, node.localMatrix())
        node.physics?.let { b ->
            if (b.type == BodyType.DYNAMIC) balls.add(node) else colliders.add(Collider(node, b, world))
        }
        for (c in node.children) collect(c, world, balls, colliders, cam)
    }

    private fun stepBall(ball: Node, dt: Float, colliders: List<Collider>) {
        val body = ball.physics ?: return
        val r = (body.shape as? Shape.Sphere)?.radius ?: return
        val radius = r * Mat4.scaleOf(ball.worldMatrix()).x
        val speed = body.velocity.length
        val steps = min(60, max(1, ceil(speed * dt / max(0.004f, radius * 0.5f)).toInt()))
        val h = dt / steps
        var pos = ball.worldPosition
        var vel = body.velocity
        val touchingNow = HashSet<Node>()
        for (s in 0 until steps) {
            if (body.affectedByGravity) vel += gravity * h
            vel *= (1f - body.damping).coerceIn(0f, 1f).pow(h)
            pos += vel * h
            for (c in colliders) {
                val hit = closest(c, pos) ?: continue
                val (point, normal, dist) = hit
                if (dist >= radius) continue
                val cat = c.body.category
                val collides = (body.collisionMask and cat) != 0 && (c.body.collisionMask and body.category) != 0
                val contacts = (body.contactMask and cat) != 0 || (c.body.contactMask and body.category) != 0
                touchingNow.add(c.node)
                if (contacts && c.node !in body.touching) {
                    body.touching.add(c.node)
                    onContact?.invoke(Contact(ball, c.node, point, normal))
                    if (ball.parent == null) return     // the game took the ball away
                }
                if (collides) {
                    pos += normal * (radius - dist)
                    val vn = vel dot normal
                    if (vn < 0) {
                        val e = body.restitution * c.body.restitution
                        val normalPart = normal * vn
                        val tangent = vel - normalPart
                        val f = (1f - 0.3f * body.friction * c.body.friction).coerceIn(0f, 1f)
                        vel = tangent * f - normalPart * e
                    }
                }
            }
        }
        body.touching.retainAll(touchingNow)
        body.velocity = vel
        ball.worldPosition = pos
    }

    /** The closest point on a collider to `p`, the way out of it, and the distance. */
    private fun closest(c: Collider, p: Vec3): Triple<Vec3, Vec3, Float>? {
        val m = c.world
        val scale = Mat4.scaleOf(m)
        when (val s = c.body.shape) {
            is Shape.Sphere -> {
                val centre = Mat4.position(m)
                val r = s.radius * max(scale.x, max(scale.y, scale.z))
                val d = p - centre
                val len = d.length
                if (len - r > 1f) return null
                val n = if (len > 1e-6f) d / len else Vec3.UP
                return Triple(centre + n * r, n, len - r)
            }
            is Shape.Capsule -> {
                val half = max(0f, s.height / 2 - s.radius)
                val a = Mat4.transformPoint(m, Vec3(0f, half, 0f))
                val b = Mat4.transformPoint(m, Vec3(0f, -half, 0f))
                val r = s.radius * max(scale.x, scale.z)
                val ab = b - a
                val t = if (ab.lengthSquared < 1e-9f) 0f else clamp(((p - a) dot ab) / ab.lengthSquared, 0f, 1f)
                val onAxis = a + ab * t
                val d = p - onAxis
                val len = d.length
                if (len - r > 1f) return null
                val n = if (len > 1e-6f) d / len else Vec3.UP
                return Triple(onAxis + n * r, n, len - r)
            }
            is Shape.Box -> {
                val local = Mat4.transformPoint(c.inv(), p)
                val hx = s.w / 2; val hy = s.h / 2; val hz = s.l / 2
                val q = Vec3(clamp(local.x, -hx, hx), clamp(local.y, -hy, hy), clamp(local.z, -hz, hz))
                if (q == local) {
                    // Inside: push out through the nearest face.
                    val dx = hx - abs(local.x); val dy = hy - abs(local.y); val dz = hz - abs(local.z)
                    val ln = when {
                        dx * scale.x <= dy * scale.y && dx * scale.x <= dz * scale.z -> Vec3(if (local.x >= 0) 1f else -1f, 0f, 0f)
                        dy * scale.y <= dz * scale.z -> Vec3(0f, if (local.y >= 0) 1f else -1f, 0f)
                        else -> Vec3(0f, 0f, if (local.z >= 0) 1f else -1f)
                    }
                    val face = Vec3(if (ln.x != 0f) ln.x * hx else local.x, if (ln.y != 0f) ln.y * hy else local.y,
                        if (ln.z != 0f) ln.z * hz else local.z)
                    val wp = Mat4.transformPoint(m, face)
                    val n = Mat4.transformDir(m, ln).normalized()
                    return Triple(wp, n, -distance(wp, p))
                }
                val wq = Mat4.transformPoint(m, q)
                val d = p - wq
                val len = d.length
                if (len > 1f) return null
                return Triple(wq, if (len > 1e-6f) d / len else Vec3.UP, len)
            }
        }
    }
}
