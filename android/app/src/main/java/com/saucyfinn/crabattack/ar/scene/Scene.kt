package com.saucyfinn.crabattack.ar.scene

/** One thing a hit test found: the node whose geometry the ray met, where, and how far. */
class Hit(val node: Node, val point: Vec3, val distance: Float)

/** What is drawn behind the scene. */
sealed class Background {
    data class Solid(val color: Color4) : Background()
    /** A vertical gradient all around (SceneKit's panorama background of a gradient image). */
    data class Sky(val top: Color4, val horizon: Color4, val ground: Color4) : Background()
    /** The AR camera picture (drawn by the AR renderer). */
    data object CameraFeed : Background()
    data object Clear : Background()
}

/** A scene (SCNScene + the parts of SCNView the game uses: point of view, hit tests, projection). */
class Scene {
    val root = Node("root").also { it.sceneRef = this }
    var pointOfView: Node? = null
    var background: Background = Background.Solid(Color4.BLACK)
    val physics = PhysicsWorld()
    /** The view's size in pixels, kept up to date by the renderer. */
    @Volatile var viewWidth = 1
    @Volatile var viewHeight = 1
    /** Add SceneKit's default light when there is no light in the scene (autoenablesDefaultLighting). */
    var defaultLighting = true

    fun update(dt: Double) {
        root.updateActions(dt)
        physics.step(root, dt)
    }

    val aspect: Float get() = viewWidth.toFloat() / maxOf(1, viewHeight)

    fun projection(): FloatArray = pointOfView?.camera?.projection(aspect) ?: Mat4.perspective(1f, aspect, 0.05f, 100f)

    fun view(): FloatArray = pointOfView?.let { Mat4.invert(it.worldMatrix()) } ?: Mat4.identity()

    fun viewProjection(): FloatArray = Mat4.multiply(projection(), view())

    /** A world point on screen, in pixels (projectPoint). z is in front of the camera when 0 to 1. */
    fun projectPoint(p: Vec3): Vec3 {
        val c = Mat4.project(viewProjection(), p)
        return Vec3((c[0] + 1) / 2 * viewWidth, (1 - c[1]) / 2 * viewHeight, (c[2] + 1) / 2)
    }

    /** The camera's position and the direction through a point on screen (in pixels). */
    fun ray(screenX: Float, screenY: Float): Pair<Vec3, Vec3> {
        val inv = Mat4.invert(viewProjection())
        val nx = screenX / viewWidth * 2 - 1
        val ny = 1 - screenY / viewHeight * 2
        val near = Mat4.project(inv, Vec3(nx, ny, -1f))
        val far = Mat4.project(inv, Vec3(nx, ny, 1f))
        val a = Vec3(near[0], near[1], near[2])
        val b = Vec3(far[0], far[1], far[2])
        val origin = pointOfView?.worldPosition ?: a
        return origin to (b - a).normalized()
    }

    /** Everything a ray through a point on screen meets, nearest first (hitTest with searchMode .all). */
    fun hitTest(screenX: Float, screenY: Float): List<Hit> {
        val (o, d) = ray(screenX, screenY)
        return hitTestRay(o, d)
    }

    fun hitTestRay(origin: Vec3, dir: Vec3, maxDistance: Float = Float.MAX_VALUE): List<Hit> {
        val hits = ArrayList<Hit>()
        collectHits(root, Mat4.identity(), origin, dir, maxDistance, hits)
        hits.sortBy { it.distance }
        return hits
    }

    private fun collectHits(node: Node, parentWorld: FloatArray, o: Vec3, d: Vec3, maxD: Float, out: MutableList<Hit>) {
        if (node.isHidden || !node.hitTestable) return
        val world = if (node.billboard) node.worldMatrix() else Mat4.multiply(parentWorld, node.localMatrix())
        val g = node.geometry
        if (g != null && g.vertexCount > 0) {
            val inv = Mat4.invert(world)
            val lo = Mat4.transformPoint(inv, o)
            val ld = Mat4.transformDir(inv, d)
            val t = g.raycast(lo, ld)
            if (t != null && t <= maxD) out.add(Hit(node, o + d * t, t))
        }
        for (c in node.children) collectHits(c, world, o, d, maxD, out)
    }
}
