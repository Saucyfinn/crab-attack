package com.saucyfinn.crabattack.ar

import android.app.Activity
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.view.Surface
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.saucyfinn.crabattack.ar.scene.Background
import com.saucyfinn.crabattack.ar.scene.Color4
import com.saucyfinn.crabattack.ar.scene.Quat
import com.saucyfinn.crabattack.ar.scene.SceneRenderer
import com.saucyfinn.crabattack.ar.scene.Vec2
import com.saucyfinn.crabattack.ar.scene.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * The ARCore session, run on the game's GL thread (adapted from Spitball AR). Each frame it draws the camera
 * picture, moves the scene's camera to match the phone, uploads the depth image so real things hide the crabs,
 * and turns depth into points on the crabs' map of the room. ARCore uses a time-of-flight sensor where the phone
 * has one (Android's nearest thing to LiDAR) and otherwise works depth out from the camera moving.
 */
class CrabArHost(private val activity: Activity, private val game: CrabGame) : ArSurface {
    @Volatile var session: Session? = null
        private set
    private var resumed = false

    private var glReady = false
    private var cameraTexture = 0
    private var program = 0
    private var quadVbo = 0
    private var depthTexture = 0
    private var textureNameSet = false
    private var width = 1
    private var height = 1
    private var geometryChanged = true
    private val ndc = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uvs = FloatArray(8)
    private var frame: Frame? = null
    private var planeTimer = 0
    private var depthTimer = 0
    private var points = FloatArray(3 * 4096)

    var depthSupported = false
        private set
    override val hasDepth: Boolean get() = depthSupported

    /** Makes the session once ARCore is installed and the camera is allowed. */
    fun create(): Boolean {
        if (session != null) return true
        return try {
            val s = Session(activity)
            val config = Config(s)
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            config.focusMode = Config.FocusMode.AUTO
            config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            config.lightEstimationMode = Config.LightEstimationMode.DISABLED
            depthSupported = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
            if (depthSupported) config.depthMode = Config.DepthMode.AUTOMATIC
            s.configure(config)
            session = s
            true
        } catch (e: Exception) {
            android.util.Log.w("CrabArHost", "No AR session", e)
            false
        }
    }

    fun onResume() {
        val s = session ?: return
        if (resumed) return
        try { s.resume(); resumed = true } catch (e: Exception) { android.util.Log.w("CrabArHost", "Can't resume", e) }
    }

    fun onPause() {
        if (!resumed) return
        session?.pause()
        resumed = false
    }

    fun onDestroy() { session?.close(); session = null }

    override fun raycastHorizontal(x: Float, y: Float): Vec3? {
        val f = frame ?: return null
        if (f.camera.trackingState != TrackingState.TRACKING) return null
        val hits = try { f.hitTest(x, y) } catch (_: Exception) { return null }
        val planeHits = hits.filter { (it.trackable as? Plane)?.type == Plane.Type.HORIZONTAL_UPWARD_FACING }
        val best = planeHits.firstOrNull { (it.trackable as Plane).isPoseInPolygon(it.hitPose) }
            ?: planeHits.firstOrNull()
            ?: hits.firstOrNull {
                val p = it.trackable as? Point
                p != null && p.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL && it.hitPose.yAxis[1] > 0.9f
            }
            ?: return null
        val pose = best.hitPose
        return Vec3(pose.tx(), pose.ty(), pose.tz())
    }

    // MARK: GL thread

    fun onSurfaceCreated() { glReady = false; textureNameSet = false }

    fun onSurfaceChanged(width: Int, height: Int) { this.width = width; this.height = height; geometryChanged = true }

    private fun setUpGL() {
        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        cameraTexture = ids[0]
        depthTexture = ids[1]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        // Nearest: the two bytes of each depth value must not be blended with their neighbours'.
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        program = link(BG_VS, BG_FS)
        val b = IntArray(1)
        GLES30.glGenBuffers(1, b, 0)
        quadVbo = b[0]
        glReady = true
        geometryChanged = true
    }

    /** Called every frame before the game runs; returns true if it drew the camera picture. */
    fun beforeFrame(renderer: SceneRenderer): Boolean {
        val s = session ?: return false
        if (!resumed) {
            renderer.depthTexture = 0
            game.scene.background = Background.Solid(Color4.BLACK)
            return false
        }
        if (!glReady) setUpGL()
        if (!textureNameSet) { s.setCameraTextureName(cameraTexture); textureNameSet = true }
        val w = game.scene.viewWidth; val h = game.scene.viewHeight
        if (w != width || h != height) { width = w; height = h; geometryChanged = true }
        if (geometryChanged) { s.setDisplayGeometry(Surface.ROTATION_0, width, height); geometryChanged = false }
        val f = try { s.update() } catch (_: Exception) { frame = null; return false }
        frame = f
        game.scene.background = Background.CameraFeed

        if (f.hasDisplayGeometryChanged() || uvs.all { it == 0f }) {
            f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc, Coordinates2d.TEXTURE_NORMALIZED, uvs)
            val data = FloatArray(16)
            for (i in 0 until 4) {
                data[i * 4] = ndc[i * 2]; data[i * 4 + 1] = ndc[i * 2 + 1]
                data[i * 4 + 2] = uvs[i * 2]; data[i * 4 + 3] = uvs[i * 2 + 1]
            }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 64, floatBuffer(data), GLES30.GL_STATIC_DRAW)
            renderer.depthUvTransform = depthTransform(f)
        }
        drawCamera()

        val camera = f.camera
        val pov = game.scene.pointOfView
        if (camera.trackingState == TrackingState.TRACKING && pov != null) {
            val pose = camera.displayOrientedPose
            pov.position = Vec3(pose.tx(), pose.ty(), pose.tz())
            pov.orientation = Quat(pose.qx(), pose.qy(), pose.qz(), pose.qw())
            pov.camera?.let { cam ->
                val proj = FloatArray(16)
                camera.getProjectionMatrix(proj, 0, cam.zNear, cam.zFar)
                cam.projectionOverride = proj
            }
            if (depthSupported) useDepth(f, renderer) else {
                renderer.depthTexture = 0
                if (game.grid != null && ++depthTimer >= 10) { depthTimer = 0; mapPointCloud(f) }
            }
            if (++planeTimer >= 15) {
                planeTimer = 0
                game.updatePlanes(readPlanes(s), pose.ty())
            }
        }
        return true
    }

    private fun drawCamera() {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uTex"), 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun depthTransform(f: Frame): FloatArray {
        val view = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
        val tex = FloatArray(6)
        f.transformCoordinates2d(Coordinates2d.VIEW_NORMALIZED, view, Coordinates2d.TEXTURE_NORMALIZED, tex)
        val t0x = tex[0]; val t0y = tex[1]; val t1x = tex[2]; val t1y = tex[3]; val t2x = tex[4]; val t2y = tex[5]
        return floatArrayOf(t1x - t0x, -(t2x - t0x), t2x, t1y - t0y, -(t2y - t0y), t2y)
    }

    /** Uploads the depth image for hiding crabs behind real things, and a few times a second maps it into the room. */
    private fun useDepth(f: Frame, renderer: SceneRenderer) {
        try {
            f.acquireDepthImage16Bits().use { image ->
                val plane = image.planes[0]
                val w = image.width; val h = image.height
                val buf = plane.buffer
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
                GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 2)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG8, w, h, 0, GLES30.GL_RG, GLES30.GL_UNSIGNED_BYTE, buf)
                GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
                renderer.depthTexture = depthTexture
                if (game.grid != null && ++depthTimer >= 4) {
                    depthTimer = 0
                    mapDepth(f, buf, plane.rowStride, w, h)
                }
            }
        } catch (_: Exception) {
            // Not ready yet (the first second or so).
        }
    }

    /** Turns depth pixels into world points: through the camera's lens (intrinsics), then its pose. */
    private fun mapDepth(f: Frame, buf: ByteBuffer, rowStride: Int, w: Int, h: Int) {
        val cam = f.camera
        val k = cam.textureIntrinsics
        val dims = k.imageDimensions
        val fl = k.focalLength; val pp = k.principalPoint
        val sx = w.toFloat() / dims[0]; val sy = h.toFloat() / dims[1]
        val fx = fl[0] * sx; val fy = fl[1] * sy; val cx = pp[0] * sx; val cy = pp[1] * sy
        val pose = cam.pose
        val shorts = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val step = maxOf(2, w / 64)
        val local = FloatArray(3); val world = FloatArray(3)
        var count = 0
        var v = step / 2
        while (v < h) {
            var u = step / 2
            while (u < w) {
                val mm = shorts.getShort(v * rowStride + u * 2).toInt() and 0xFFFF
                if (mm in 200..4500) {
                    val d = mm / 1000f
                    local[0] = (u - cx) / fx * d
                    local[1] = -(v - cy) / fy * d
                    local[2] = -d
                    pose.transformPoint(local, 0, world, 0)
                    if (count * 3 + 3 > points.size) points = points.copyOf(points.size * 2)
                    points[count * 3] = world[0]; points[count * 3 + 1] = world[1]; points[count * 3 + 2] = world[2]
                    count++
                }
                u += step
            }
            v += step
        }
        game.addDepthPoints(points, count)
    }

    /** No depth on this phone: use the points ARCore tracks instead (fewer, so they count for less and last longer). */
    private fun mapPointCloud(f: Frame) {
        try {
            f.acquirePointCloud().use { cloud ->
                val buf = cloud.points
                val count = buf.remaining() / 4
                if (count * 3 > points.size) points = FloatArray(count * 3)
                for (i in 0 until count) {
                    points[i * 3] = buf.get(i * 4); points[i * 3 + 1] = buf.get(i * 4 + 1); points[i * 3 + 2] = buf.get(i * 4 + 2)
                }
                game.addDepthPoints(points, count, keep = 0.99f, weight = 0.5f)
            }
        } catch (_: Exception) {}
    }

    private fun readPlanes(s: Session): List<FoundPlane> {
        val out = ArrayList<FoundPlane>()
        for (p in s.getAllTrackables(Plane::class.java)) {
            if (p.trackingState != TrackingState.TRACKING || p.subsumedBy != null) continue
            if (p.type == Plane.Type.HORIZONTAL_DOWNWARD_FACING) continue
            val poly = p.polygon ?: continue
            poly.rewind()
            val pose = p.centerPose
            val corners = ArrayList<Vec3>()
            val local = FloatArray(3); val world = FloatArray(3)
            while (poly.remaining() >= 2) {
                local[0] = poly.get(); local[1] = 0f; local[2] = poly.get()
                pose.transformPoint(local, 0, world, 0)
                corners.add(Vec3(world[0], world[1], world[2]))
            }
            if (corners.size < 3) continue
            out.add(FoundPlane(p.type == Plane.Type.VERTICAL, pose.ty(), corners.map { Vec2(it.x, it.z) }, corners))
        }
        return out
    }

    private fun link(vs: String, fs: String): Int {
        fun compile(type: Int, src: String): Int {
            val sh = GLES30.glCreateShader(type)
            GLES30.glShaderSource(sh, src)
            GLES30.glCompileShader(sh)
            return sh
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glBindAttribLocation(p, 0, "aPos")
        GLES30.glBindAttribLocation(p, 1, "aUV")
        GLES30.glLinkProgram(p)
        return p
    }

    private fun floatBuffer(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { it.put(a); it.position(0) }

    companion object {
        private const val BG_VS = """#version 300 es
            in vec2 aPos;
            in vec2 aUV;
            out vec2 vUV;
            void main() { vUV = aUV; gl_Position = vec4(aPos, 0.0, 1.0); }"""
        private const val BG_FS = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            in vec2 vUV;
            uniform samplerExternalOES uTex;
            out vec4 fragColor;
            void main() { fragColor = texture(uTex, vUV); }"""
    }
}
