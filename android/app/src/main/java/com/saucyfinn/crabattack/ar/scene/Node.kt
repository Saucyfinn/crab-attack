package com.saucyfinn.crabattack.ar.scene

/**
 * A node in the scene graph (SCNNode): a transform, an optional geometry, children,
 * running actions, and optionally a physics shape, camera or light.
 * Everything runs on the GL thread.
 */
open class Node(var name: String? = null, var geometry: Geometry? = null) {
    var position: Vec3 = Vec3.ZERO
    /** SceneKit euler angles: x pitch, y yaw, z roll. Setting them drops any [orientation]. */
    var euler: Vec3 = Vec3.ZERO
        set(value) { field = value; orientationOverride = null }
    private var orientationOverride: Quat? = null
    /** The rotation as a quaternion (simdOrientation). Setting it overrides [euler]. */
    var orientation: Quat
        get() = orientationOverride ?: Quat.euler(euler)
        set(value) { orientationOverride = value }
    var scale: Vec3 = Vec3.ONE
    /** Moves the node's own origin (SCNNode.pivot, translation only). */
    var pivot: Vec3 = Vec3.ZERO
    var isHidden = false
    var opacity = 1f
    var renderingOrder = 0
    /** SCNBillboardConstraint: always turned to face the camera. */
    var billboard = false
    /** A billboard that only turns about the vertical axis (freeAxes = .Y). */
    var billboardYOnly = false
    /** False keeps the node out of hit tests (the weapon in your hand, for instance). */
    var hitTestable = true
    var physics: PhysicsBody? = null
    var camera: Camera? = null
    var light: Light? = null
    /** Animates this node's skinned geometry (idle, walk, run). */
    var skinPlayer: SkinPlayer? = null
    /** Free-form tags for the game (SceneKit's setValue(_:forKey:)). */
    val tags = HashMap<String, Any>()

    var parent: Node? = null
        private set
    private val _children = ArrayList<Node>()
    val children: List<Node> get() = _children
    internal var sceneRef: Scene? = null

    // MARK: Hierarchy

    fun addChild(child: Node) {
        child.parent?._children?.remove(child)
        child.parent = this
        _children.add(child)
    }

    fun removeFromParent() {
        parent?._children?.remove(this)
        parent = null
    }

    fun removeAllChildren() {
        for (c in _children) c.parent = null
        _children.clear()
    }

    /** The first descendant with this name (childNode(withName:recursively:)). */
    fun child(name: String, recursive: Boolean = true): Node? {
        for (c in _children) if (c.name == name) return c
        if (recursive) for (c in _children) c.child(name, true)?.let { return it }
        return null
    }

    fun enumerate(block: (Node) -> Unit) {
        block(this)
        for (c in _children.toList()) c.enumerate(block)
    }

    fun isInside(ancestor: Node): Boolean {
        var n: Node? = this
        while (n != null) { if (n === ancestor) return true; n = n.parent }
        return false
    }

    val scene: Scene?
        get() {
            var n: Node = this
            while (true) { n.sceneRef?.let { return it }; n = n.parent ?: return null }
        }

    /** True when the node and all its parents are shown. */
    val isShown: Boolean
        get() {
            var n: Node? = this
            while (n != null) { if (n.isHidden) return false; n = n.parent }
            return true
        }

    /** Opacity including every parent's. */
    val effectiveOpacity: Float
        get() {
            var o = 1f; var n: Node? = this
            while (n != null) { o *= n.opacity; n = n.parent }
            return o
        }

    /** A copy of this node and its children. Geometry is shared, as in SceneKit. */
    open fun clone(): Node {
        val n = Node(name, geometry)
        copyInto(n)
        for (c in _children) n.addChild(c.clone())
        return n
    }

    protected fun copyInto(n: Node) {
        n.position = position; n.euler = euler
        orientationOverride?.let { n.orientation = it }
        n.scale = scale; n.pivot = pivot; n.isHidden = isHidden; n.opacity = opacity
        n.renderingOrder = renderingOrder; n.billboard = billboard; n.billboardYOnly = billboardYOnly
        n.hitTestable = hitTestable
        n.physics = physics?.copy(); n.camera = camera; n.light = light
        n.tags.putAll(tags)
    }

    // MARK: Transforms

    fun localMatrix(): FloatArray {
        val m = Mat4.trs(position, orientation, scale)
        return if (pivot == Vec3.ZERO) m else Mat4.multiply(m, Mat4.translation(-pivot))
    }

    fun worldMatrix(): FloatArray {
        val parentWorld = parent?.worldMatrix()
        if (billboard) {
            val cam = scene?.pointOfView
            if (cam != null && cam !== this) {
                val pw = parentWorld ?: Mat4.identity()
                val pos = Mat4.transformPoint(pw, position)
                val s = Mat4.scaleOf(pw) * scale
                val camWorld = cam.worldMatrix()
                val rot = if (billboardYOnly) {
                    val c = Mat4.position(camWorld)
                    Quat.axisAngle(Vec3.UP, kotlin.math.atan2(c.x - pos.x, c.z - pos.z))
                } else Mat4.rotationOf(camWorld)
                val m = Mat4.trs(pos, rot, s)
                return if (pivot == Vec3.ZERO) m else Mat4.multiply(m, Mat4.translation(-pivot))
            }
        }
        val local = localMatrix()
        return if (parentWorld == null) local else Mat4.multiply(parentWorld, local)
    }

    var worldPosition: Vec3
        get() = Mat4.position(worldMatrix())
        set(value) {
            val p = parent
            position = if (p == null) value else Mat4.transformPoint(Mat4.invert(p.worldMatrix()), value)
        }

    /** The node's rotation in the world. */
    var worldOrientation: Quat
        get() = Mat4.rotationOf(worldMatrix())
        set(value) {
            val p = parent
            orientation = if (p == null) value else {
                val pq = Mat4.rotationOf(p.worldMatrix())
                Quat(-pq.x, -pq.y, -pq.z, pq.w) * value
            }
        }

    /** A world point in this node's own space (simdConvertPosition(_:from: nil)). */
    fun convertFromWorld(p: Vec3): Vec3 = Mat4.transformPoint(Mat4.invert(worldMatrix()), p)
    fun convertToWorld(p: Vec3): Vec3 = Mat4.transformPoint(worldMatrix(), p)

    /** The way the node faces in the world (its -z): simdWorldFront. */
    val worldFront: Vec3 get() = Mat4.transformDir(worldMatrix(), Vec3(0f, 0f, -1f)).normalized()
    val worldUp: Vec3 get() = Mat4.transformDir(worldMatrix(), Vec3(0f, 1f, 0f)).normalized()
    val worldRight: Vec3 get() = Mat4.transformDir(worldMatrix(), Vec3(1f, 0f, 0f)).normalized()

    /** Turns the node so its -z points at `target` (SCNNode.look(at:)). */
    fun lookAt(target: Vec3) { worldOrientation = lookRotation(worldPosition, target) }

    // MARK: Actions

    private val actions = ArrayList<Pair<String?, ActionRunner>>()

    fun runAction(action: Action, key: String? = null) {
        if (key != null) removeAction(key)
        actions.add(key to action.runner())
    }

    fun removeAction(key: String) { actions.removeAll { it.first == key } }
    fun removeAllActions() { actions.clear() }
    val hasActions: Boolean get() = actions.isNotEmpty()

    /** Advances every running action here and below (called once a frame). */
    fun updateActions(dt: Double) {
        if (actions.isNotEmpty()) {
            val running = actions.toList()
            for (pair in running) {
                if (pair.second.advance(this, dt) >= 0) actions.remove(pair)
            }
        }
        for (c in _children.toList()) c.updateActions(dt)
    }
}

/** A camera (SCNCamera). The field of view is in degrees, across the width when [horizontal]. */
class Camera(
    var fieldOfView: Float = 60f,
    var horizontal: Boolean = false,
    var zNear: Float = 0.05f,
    var zFar: Float = 100f,
) {
    /** A projection supplied from outside (ARCore's camera), used instead of the field of view. */
    var projectionOverride: FloatArray? = null
    /** Cartoon colour for the arcade (SCNCamera.saturation and contrast). */
    var saturation: Float = 1f
    var contrast: Float = 0f

    fun projection(aspect: Float): FloatArray {
        projectionOverride?.let { return it }
        val fov = Math.toRadians(fieldOfView.toDouble()).toFloat()
        val fovY = if (horizontal) (2 * kotlin.math.atan(kotlin.math.tan(fov / 2) / aspect)) else fov
        return Mat4.perspective(fovY, aspect, zNear, zFar)
    }
}

enum class LightType { AMBIENT, DIRECTIONAL, OMNI }

/** A light (SCNLight). Intensity is in SceneKit's lumens: 1000 is "normal". */
class Light(var type: LightType, var intensity: Float = 1000f, var color: Color4 = Color4.WHITE)
