package com.saucyfinn.crabattack.ar.scene

import android.opengl.GLES30
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import kotlin.math.max

/**
 * Draws a [Scene] with OpenGL ES 3.0: lit or flat materials, textures, transparency,
 * depth-only occluders, billboards, the sky gradient, and (in AR) occlusion by the
 * real world's depth. Must be used on the GL thread.
 */
class SceneRenderer {
    private var program = 0
    private var skyProgram = 0
    private var skyVbo = 0
    private var whiteTex = 0
    private var context = 0

    /** Set by the AR renderer while the depth image is available: real things hide virtual ones. */
    var depthTexture = 0
    /** Maps a screen position (0 to 1, origin bottom left) to the depth texture's coordinates. */
    var depthUvTransform: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)   // 2x3 affine, column-major-ish (a b c / d e f)

    private class Item(val geometry: Geometry, val element: Int, val material: Material, val world: FloatArray,
                       val opacity: Float, val order: Int, val depth: Float, val bones: FloatArray?)

    private class LightInfo(val type: LightType, val dir: Vec3, val pos: Vec3, val color: Vec3)

    companion object {
        private val contextCounter = java.util.concurrent.atomic.AtomicInteger(0)

        private val VS = """#version 300 es
            layout(location=0) in vec3 aPos;
            layout(location=1) in vec3 aNor;
            layout(location=2) in vec2 aUV;
            layout(location=3) in vec4 aJoints;
            layout(location=4) in vec4 aWeights;
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform mat3 uNormalM;
            uniform vec2 uUVScale;
            uniform int uSkinned;
            uniform vec4 uBones[${MAX_JOINTS * 3}];   // 3 rows of a 3x4 matrix per joint
            out vec3 vN;
            out vec2 vUV;
            out vec3 vWorld;
            void main() {
                vec4 p = vec4(aPos, 1.0);
                vec3 n = aNor;
                if (uSkinned == 1) {
                    vec3 sp = vec3(0.0); vec3 sn = vec3(0.0);
                    for (int k = 0; k < 4; k++) {
                        float w = aWeights[k];
                        if (w <= 0.0) continue;
                        int j = int(aJoints[k] + 0.5) * 3;
                        vec4 r0 = uBones[j]; vec4 r1 = uBones[j + 1]; vec4 r2 = uBones[j + 2];
                        sp += w * vec3(dot(r0, p), dot(r1, p), dot(r2, p));
                        sn += w * vec3(dot(r0.xyz, n), dot(r1.xyz, n), dot(r2.xyz, n));
                    }
                    p = vec4(sp, 1.0); n = sn;
                }
                vec4 w = uModel * p;
                vWorld = w.xyz;
                vN = uNormalM * n;
                vUV = aUV * uUVScale;
                gl_Position = uMVP * p;
            }"""

        private const val FS = """#version 300 es
            precision mediump float;
            in vec3 vN;
            in vec2 vUV;
            in vec3 vWorld;
            uniform vec4 uColor;
            uniform sampler2D uTex;
            uniform int uLit;
            uniform vec3 uAmbient;
            uniform int uLightCount;
            uniform vec4 uLightVec[4];   // xyz direction towards the light (w = 0) or position (w = 1)
            uniform vec3 uLightColor[4];
            uniform vec3 uEmission;
            uniform float uOpacity;
            uniform vec3 uCamPos;
            uniform float uShine;
            uniform float uSpec;
            uniform float uSaturation;
            uniform float uContrast;
            uniform sampler2D uDepth;
            uniform int uUseDepth;
            uniform vec2 uViewSize;
            uniform mat3 uDepthUv;
            uniform float uNear;
            uniform float uFar;
            out vec4 fragColor;
            void main() {
                vec4 base = uColor * texture(uTex, vUV);
                vec3 c = base.rgb;
                if (uLit == 1) {
                    vec3 n = normalize(vN);
                    if (!gl_FrontFacing) n = -n;
                    vec3 v = normalize(uCamPos - vWorld);
                    vec3 sum = uAmbient;
                    vec3 spec = vec3(0.0);
                    for (int i = 0; i < 4; i++) {
                        if (i >= uLightCount) break;
                        vec3 l = uLightVec[i].w > 0.5 ? normalize(uLightVec[i].xyz - vWorld) : normalize(uLightVec[i].xyz);
                        float d = max(dot(n, l), 0.0);
                        sum += uLightColor[i] * d;
                        if (uSpec > 0.0 && d > 0.0) {
                            vec3 h = normalize(l + v);
                            spec += uLightColor[i] * pow(max(dot(n, h), 0.0), uShine) * uSpec;
                        }
                    }
                    c = c * sum + spec;
                }
                c += uEmission;
                if (uSaturation != 1.0 || uContrast != 0.0) {
                    float grey = dot(c, vec3(0.299, 0.587, 0.114));
                    c = mix(vec3(grey), c, uSaturation);
                    c = (c - 0.5) * (1.0 + uContrast) + 0.5;
                }
                float alpha = base.a * uOpacity;
                if (uUseDepth == 1) {
                    // Hide what is behind a real thing: compare with the AR depth image (millimetres).
                    vec2 screen = gl_FragCoord.xy / uViewSize;
                    vec2 duv = (uDepthUv * vec3(screen, 1.0)).xy;
                    vec2 packed = texture(uDepth, duv).rg;   // millimetres, low byte then high byte
                    float realMm = dot(packed, vec2(255.0, 65280.0));
                    float z = gl_FragCoord.z * 2.0 - 1.0;
                    float virtualM = (2.0 * uNear * uFar) / (uFar + uNear - z * (uFar - uNear));
                    float realM = realMm / 1000.0;
                    if (realM > 0.0) {
                        float behind = clamp((virtualM - realM) / 0.08 + 0.5, 0.0, 1.0);
                        alpha *= 1.0 - behind;
                    }
                }
                if (alpha < 0.003) discard;
                fragColor = vec4(clamp(c, 0.0, 1.0) * alpha, alpha);
            }"""

        private const val SKY_VS = """#version 300 es
            layout(location=0) in vec2 aPos;
            out vec2 vPos;
            void main() { vPos = aPos; gl_Position = vec4(aPos, 0.999, 1.0); }"""

        private const val SKY_FS = """#version 300 es
            precision mediump float;
            in vec2 vPos;
            uniform mat4 uInvVP;
            uniform vec3 uTop;
            uniform vec3 uHorizon;
            uniform vec3 uGround;
            uniform float uSaturation;
            uniform float uContrast;
            out vec4 fragColor;
            void main() {
                vec4 a = uInvVP * vec4(vPos, -1.0, 1.0);
                vec4 b = uInvVP * vec4(vPos, 1.0, 1.0);
                vec3 dir = normalize(b.xyz / b.w - a.xyz / a.w);
                float v = 0.5 - asin(clamp(dir.y, -1.0, 1.0)) / 3.14159265;
                vec3 c = v < 0.5 ? mix(uTop, uHorizon, v / 0.5) : (v < 0.52 ? mix(uHorizon, uGround, (v - 0.5) / 0.02) : uGround);
                float grey = dot(c, vec3(0.299, 0.587, 0.114));
                c = mix(vec3(grey), c, uSaturation);
                c = (c - 0.5) * (1.0 + uContrast) + 0.5;
                fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
            }"""
    }

    /** Call when a GL context is (re)created: everything is uploaded again. */
    fun onSurfaceCreated() {
        context = contextCounter.incrementAndGet()
        program = link(VS, FS)
        skyProgram = link(SKY_VS, SKY_FS)
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        skyVbo = ids[0]
        val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skyVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, floatBuffer(quad), GLES30.GL_STATIC_DRAW)
        GLES30.glGenTextures(1, ids, 0)
        whiteTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, whiteTex)
        val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).put(byteArrayOf(-1, -1, -1, -1))
        px.position(0)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 1, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
    }

    /** Clears and draws the background (unless the AR camera picture was already drawn). */
    fun drawBackground(scene: Scene) {
        when (val bg = scene.background) {
            is Background.Solid -> {
                GLES30.glClearColor(bg.color.r, bg.color.g, bg.color.b, bg.color.a)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            }
            Background.Clear -> {
                GLES30.glClearColor(0f, 0f, 0f, 0f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            }
            Background.CameraFeed -> GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
            is Background.Sky -> {
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
                val cam = scene.pointOfView?.camera
                GLES30.glUseProgram(skyProgram)
                GLES30.glDisable(GLES30.GL_DEPTH_TEST)
                GLES30.glDepthMask(false)
                GLES30.glUniformMatrix4fv(loc(skyProgram, "uInvVP"), 1, false, Mat4.invert(scene.viewProjection()), 0)
                GLES30.glUniform3f(loc(skyProgram, "uTop"), bg.top.r, bg.top.g, bg.top.b)
                GLES30.glUniform3f(loc(skyProgram, "uHorizon"), bg.horizon.r, bg.horizon.g, bg.horizon.b)
                GLES30.glUniform3f(loc(skyProgram, "uGround"), bg.ground.r, bg.ground.g, bg.ground.b)
                GLES30.glUniform1f(loc(skyProgram, "uSaturation"), cam?.saturation ?: 1f)
                GLES30.glUniform1f(loc(skyProgram, "uContrast"), cam?.contrast ?: 0f)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skyVbo)
                GLES30.glEnableVertexAttribArray(0)
                GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
                GLES30.glDisableVertexAttribArray(0)
                GLES30.glDepthMask(true)
            }
        }
    }

    /** Draws every shown node with geometry. */
    fun draw(scene: Scene) {
        val pov = scene.pointOfView ?: return
        val cam = pov.camera ?: Camera()
        val view = Mat4.invert(pov.worldMatrix())
        val proj = scene.projection()
        val vp = Mat4.multiply(proj, view)
        val camPos = pov.worldPosition

        val items = ArrayList<Item>()
        val lights = ArrayList<LightInfo>()
        var ambient = Vec3.ZERO
        collect(scene.root, Mat4.identity(), 1f, view, pov, items, lights)
        for (l in lights) if (l.type == LightType.AMBIENT) ambient += l.color
        val directional = lights.filter { it.type != LightType.AMBIENT }.take(4).toMutableList()
        if (lights.isEmpty() && scene.defaultLighting) {
            // SceneKit's default light: a light at the camera, plus a little ambient.
            directional.add(LightInfo(LightType.DIRECTIONAL, -pov.worldFront, camPos, Vec3(0.9f, 0.9f, 0.9f)))
            ambient = Vec3(0.35f, 0.35f, 0.35f)
        }

        items.sortWith(Comparator { a, b ->
            if (a.order != b.order) return@Comparator a.order.compareTo(b.order)
            val ta = a.material.isTransparent || a.opacity < 0.999f
            val tb = b.material.isTransparent || b.opacity < 0.999f
            if (ta != tb) return@Comparator if (ta) 1 else -1
            if (ta) b.depth.compareTo(a.depth) else 0
        })

        GLES30.glUseProgram(program)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUniform3f(loc(program, "uAmbient"), ambient.x, ambient.y, ambient.z)
        GLES30.glUniform1i(loc(program, "uLightCount"), directional.size)
        val vecs = FloatArray(16); val cols = FloatArray(12)
        directional.forEachIndexed { i, l ->
            if (l.type == LightType.OMNI) { vecs[i * 4] = l.pos.x; vecs[i * 4 + 1] = l.pos.y; vecs[i * 4 + 2] = l.pos.z; vecs[i * 4 + 3] = 1f }
            else { vecs[i * 4] = l.dir.x; vecs[i * 4 + 1] = l.dir.y; vecs[i * 4 + 2] = l.dir.z; vecs[i * 4 + 3] = 0f }
            cols[i * 3] = l.color.x; cols[i * 3 + 1] = l.color.y; cols[i * 3 + 2] = l.color.z
        }
        GLES30.glUniform4fv(loc(program, "uLightVec"), 4, vecs, 0)
        GLES30.glUniform3fv(loc(program, "uLightColor"), 4, cols, 0)
        GLES30.glUniform3f(loc(program, "uCamPos"), camPos.x, camPos.y, camPos.z)
        GLES30.glUniform1f(loc(program, "uSaturation"), cam.saturation)
        GLES30.glUniform1f(loc(program, "uContrast"), cam.contrast)
        GLES30.glUniform1i(loc(program, "uTex"), 0)
        GLES30.glUniform1i(loc(program, "uDepth"), 1)
        GLES30.glUniform2f(loc(program, "uViewSize"), scene.viewWidth.toFloat(), scene.viewHeight.toFloat())
        val t = depthUvTransform
        GLES30.glUniformMatrix3fv(loc(program, "uDepthUv"), 1, false, floatArrayOf(t[0], t[3], 0f, t[1], t[4], 0f, t[2], t[5], 1f), 0)
        GLES30.glUniform1f(loc(program, "uNear"), cam.zNear)
        GLES30.glUniform1f(loc(program, "uFar"), cam.zFar)
        if (depthTexture != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTexture)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }

        for (it in items) drawItem(it, vp)

        GLES30.glDepthMask(true)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(0)
    }

    private fun collect(node: Node, parentWorld: FloatArray, parentOpacity: Float, view: FloatArray, pov: Node,
                        items: MutableList<Item>, lights: MutableList<LightInfo>) {
        if (node.isHidden) return
        val opacity = parentOpacity * node.opacity
        if (opacity <= 0.001f) return
        val world = if (node.billboard) node.worldMatrix() else Mat4.multiply(parentWorld, node.localMatrix())
        node.light?.let { l ->
            val k = l.intensity / 1000f
            lights.add(LightInfo(l.type, -Mat4.transformDir(world, Vec3(0f, 0f, -1f)).normalized(), Mat4.position(world),
                Vec3(l.color.r * k, l.color.g * k, l.color.b * k)))
        }
        val g = node.geometry
        if (g != null && g.vertexCount > 0) {
            val p = Mat4.transformPoint(view, Mat4.position(world))
            val bones = if (g.skin != null) node.skinPlayer?.pose(world) else null
            if (g.materials.size == 1 && g.elements.size > 1) {
                // One material for every element: draw them all at once.
                items.add(Item(g, -1, g.materials[0], world, opacity, node.renderingOrder, -p.z, bones))
            } else {
                for (e in g.elements.indices) {
                    if (g.elements[e].isEmpty()) continue
                    items.add(Item(g, e, g.material(e), world, opacity, node.renderingOrder, -p.z, bones))
                }
            }
        }
        for (c in node.children) collect(c, world, opacity, view, pov, items, lights)
    }

    private fun drawItem(item: Item, vp: FloatArray) {
        val g = item.geometry
        val m = item.material
        val buf = upload(g)
        val tex = m.texture?.let { textureId(it) } ?: whiteTex
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)

        val mvp = Mat4.multiply(vp, item.world)
        GLES30.glUniformMatrix4fv(loc(program, "uMVP"), 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(loc(program, "uModel"), 1, false, item.world, 0)
        GLES30.glUniformMatrix3fv(loc(program, "uNormalM"), 1, false, Mat4.normalMatrix(item.world), 0)
        GLES30.glUniform2f(loc(program, "uUVScale"), m.uvScale.x, m.uvScale.y)
        val alpha = m.diffuse.a * m.transparency
        GLES30.glUniform4f(loc(program, "uColor"), m.diffuse.r, m.diffuse.g, m.diffuse.b, alpha)
        GLES30.glUniform1i(loc(program, "uLit"), if (m.lighting == Lighting.CONSTANT) 0 else 1)
        val e = m.emission
        GLES30.glUniform3f(loc(program, "uEmission"), e?.r ?: 0f, e?.g ?: 0f, e?.b ?: 0f)
        GLES30.glUniform1f(loc(program, "uOpacity"), item.opacity)
        val spec = when (m.lighting) {
            Lighting.PHONG -> 0.25f
            Lighting.PHYSICALLY_BASED -> (1f - m.roughness) * 0.6f + m.metalness * 0.3f
            else -> 0f
        }
        GLES30.glUniform1f(loc(program, "uSpec"), spec)
        GLES30.glUniform1f(loc(program, "uShine"), max(4f, (1f - m.roughness) * 90f))
        GLES30.glUniform1i(loc(program, "uUseDepth"), if (depthTexture != 0 && m.readsDepth) 1 else 0)

        if (m.readsDepth) GLES30.glEnable(GLES30.GL_DEPTH_TEST) else GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(m.writesDepth)
        GLES30.glColorMask(m.writesColor, m.writesColor, m.writesColor, m.writesColor)
        when {
            m.doubleSided || m.cull == Cull.NONE -> GLES30.glDisable(GLES30.GL_CULL_FACE)
            m.cull == Cull.FRONT -> { GLES30.glEnable(GLES30.GL_CULL_FACE); GLES30.glCullFace(GLES30.GL_FRONT) }
            else -> { GLES30.glEnable(GLES30.GL_CULL_FACE); GLES30.glCullFace(GLES30.GL_BACK) }
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buf[0])
        val stride = if (g.skin != null) 64 else 32
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)
        val bones = item.bones
        if (bones != null) {
            GLES30.glUniform1i(loc(program, "uSkinned"), 1)
            GLES30.glUniform4fv(loc(program, "uBones"), bones.size / 4, bones, 0)
            GLES30.glEnableVertexAttribArray(3)
            GLES30.glEnableVertexAttribArray(4)
            GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, stride, 32)
            GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, stride, 48)
        } else {
            GLES30.glUniform1i(loc(program, "uSkinned"), 0)
            GLES30.glDisableVertexAttribArray(3)
            GLES30.glDisableVertexAttribArray(4)
        }
        if (item.element < 0) {
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buf[g.elements.size + 1])
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, g.elements.sumOf { it.size }, GLES30.GL_UNSIGNED_INT, 0)
        } else {
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buf[item.element + 1])
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, g.elements[item.element].size, GLES30.GL_UNSIGNED_INT, 0)
        }
    }

    /** The GL buffers for a geometry in this context, made the first time it is drawn. */
    private fun upload(g: Geometry): IntArray {
        g.buffers[context]?.let { return it }
        val n = g.vertexCount
        val skin = g.skin
        val w = if (skin != null) 16 else 8     // floats per vertex: + 4 joints and 4 weights when skinned
        val data = FloatArray(n * w)
        for (i in 0 until n) {
            val o = i * w
            data[o] = g.positions[i * 3]; data[o + 1] = g.positions[i * 3 + 1]; data[o + 2] = g.positions[i * 3 + 2]
            data[o + 3] = g.normals[i * 3]; data[o + 4] = g.normals[i * 3 + 1]; data[o + 5] = g.normals[i * 3 + 2]
            data[o + 6] = g.uvs.getOrElse(i * 2) { 0f }; data[o + 7] = g.uvs.getOrElse(i * 2 + 1) { 0f }
            if (skin != null) {
                for (k in 0 until 4) { data[o + 8 + k] = skin.joints[i * 4 + k]; data[o + 12 + k] = skin.weights[i * 4 + k] }
            }
        }
        // One index buffer per element, and a last one with them all (for single-material geometry).
        val ids = IntArray(2 + g.elements.size)
        GLES30.glGenBuffers(ids.size, ids, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, floatBuffer(data), GLES30.GL_STATIC_DRAW)
        val all = IntArray(g.elements.sumOf { it.size }).also { a ->
            var k = 0
            for (el in g.elements) { el.copyInto(a, k); k += el.size }
        }
        for ((k, el) in (g.elements + listOf(all)).withIndex()) {
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[k + 1])
            val ib = ByteBuffer.allocateDirect(maxOf(4, el.size * 4)).order(ByteOrder.nativeOrder()).asIntBuffer()
            ib.put(el); ib.position(0)
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, maxOf(4, el.size * 4), ib, GLES30.GL_STATIC_DRAW)
        }
        g.buffers[context] = ids
        return ids
    }

    private fun textureId(t: Texture): Int {
        val bmp = t.bitmap ?: return whiteTex
        val h = t.handles[context]
        if (h != null && h[1] == t.version) return h[0]
        val id = h?.get(0) ?: IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        val wrap = if (t.repeat) GLES30.GL_REPEAT else GLES30.GL_CLAMP_TO_EDGE
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        t.handles[context] = intArrayOf(id, t.version)
        return id
    }

    private val locations = HashMap<Long, Int>()
    private fun loc(prog: Int, name: String): Int {
        val key = (prog.toLong() shl 32) xor name.hashCode().toLong()
        return locations.getOrPut(key) { GLES30.glGetUniformLocation(prog, name) }
    }

    private fun link(vs: String, fs: String): Int {
        fun compile(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("Shader: " + GLES30.glGetShaderInfoLog(s))
            return s
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Link: " + GLES30.glGetProgramInfoLog(p))
        locations.clear()
        return p
    }

    private fun floatBuffer(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { it.put(a); it.position(0) }

    @Suppress("unused")
    private fun intBuffer(a: IntArray): IntBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().also { it.put(a); it.position(0) }
}
