package com.saucyfinn.crabattack.ar.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A mesh (SCNGeometry): vertices with normals and texture coordinates, and one or more
 * elements (groups of triangles), each drawn with its own material. As in SceneKit, if
 * there are fewer materials than elements the materials repeat.
 */
open class Geometry(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val elements: List<IntArray>,
) {
    var materials: List<Material> = listOf(Material())
    var firstMaterial: Material
        get() = materials.first()
        set(value) { materials = listOf(value) + materials.drop(1) }

    fun material(element: Int): Material = materials[element % materials.size]

    val vertexCount: Int get() = positions.size / 3

    /** Joints, weights and animations, for a model that moves its arms and legs. */
    var skin: Skin? = null

    // GL buffers, made on the GL thread when first drawn (see GLRenderer).
    // Several GL contexts can draw the same geometry (the game and the menu previews):
    // buffers are kept per context: [vbo, ibo for each element..., ibo for them all].
    internal val buffers = java.util.concurrent.ConcurrentHashMap<Int, IntArray>()

    val boundsMin: Vec3
    val boundsMax: Vec3
    val boundingRadius: Float

    init {
        var lo = Vec3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        var hi = Vec3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        var r = 0f
        for (i in 0 until vertexCount) {
            val x = positions[i * 3]; val y = positions[i * 3 + 1]; val z = positions[i * 3 + 2]
            lo = Vec3(min(lo.x, x), min(lo.y, y), min(lo.z, z))
            hi = Vec3(max(hi.x, x), max(hi.y, y), max(hi.z, z))
            r = max(r, sqrt(x * x + y * y + z * z))
        }
        if (vertexCount == 0) { lo = Vec3.ZERO; hi = Vec3.ZERO }
        boundsMin = lo; boundsMax = hi; boundingRadius = r
    }

    /** The nearest place a ray (in this geometry's own space) meets a triangle: the distance along `dir`. */
    fun raycast(origin: Vec3, dir: Vec3, doubleSided: Boolean = true): Float? {
        // Quick test against the bounding sphere first.
        val oc = origin
        val b = oc dot dir
        val c = (oc dot oc) - boundingRadius * boundingRadius
        if (c > 0 && b > 0) return null
        if (b * b - c * (dir dot dir) < 0) return null
        var best = Float.MAX_VALUE
        val p = positions
        for (el in elements) {
            var i = 0
            while (i + 2 < el.size) {
                val a = el[i] * 3; val bb = el[i + 1] * 3; val cc = el[i + 2] * 3
                val t = rayTriangle(origin, dir,
                    p[a], p[a + 1], p[a + 2], p[bb], p[bb + 1], p[bb + 2], p[cc], p[cc + 1], p[cc + 2], doubleSided)
                if (t != null && t < best) best = t
                i += 3
            }
        }
        return if (best < Float.MAX_VALUE) best else null
    }

    companion object {
        // MARK: Primitives, with SceneKit's sizes and element order

        /** SCNBox: centred, faces in SceneKit's order: front (+z), right, back, left, top, bottom. */
        fun box(w: Number, h: Number, l: Number, @Suppress("UNUSED_PARAMETER") chamfer: Number = 0): Geometry {
            val hx = w.toFloat() / 2; val hy = h.toFloat() / 2; val hz = l.toFloat() / 2
            val m = MeshBuilder()
            fun face(n: Vec3, u: Vec3, v: Vec3, du: Float, dv: Float, dn: Float) {
                m.newElement()
                val c = n * dn
                val p0 = c - u * du - v * dv; val p1 = c + u * du - v * dv
                val p2 = c + u * du + v * dv; val p3 = c - u * du + v * dv
                val i0 = m.vertex(p0, n, 0f, 1f); val i1 = m.vertex(p1, n, 1f, 1f)
                val i2 = m.vertex(p2, n, 1f, 0f); val i3 = m.vertex(p3, n, 0f, 0f)
                m.tri(i0, i1, i2); m.tri(i0, i2, i3)
            }
            val X = Vec3(1f, 0f, 0f); val Y = Vec3(0f, 1f, 0f); val Z = Vec3(0f, 0f, 1f)
            face(Z, X, Y, hx, hy, hz)           // front
            face(X, -Z, Y, hz, hy, hx)          // right
            face(-Z, -X, Y, hx, hy, hz)         // back
            face(-X, Z, Y, hz, hy, hx)          // left
            face(Y, X, -Z, hx, hz, hy)          // top
            face(-Y, X, Z, hx, hz, hy)          // bottom
            return m.build()
        }

        /** SCNSphere, centred. */
        fun sphere(r: Number, segments: Int = 36): Geometry {
            val radius = r.toFloat()
            val m = MeshBuilder()
            m.newElement()
            val rings = max(6, segments / 2)
            val idx = Array(rings + 1) { IntArray(segments + 1) }
            for (j in 0..rings) {
                val v = j.toFloat() / rings
                val phi = v * PI.toFloat()
                for (i in 0..segments) {
                    val u = i.toFloat() / segments
                    val theta = u * 2 * PI.toFloat()
                    val n = Vec3(sin(phi) * sin(theta), cos(phi), sin(phi) * cos(theta))
                    idx[j][i] = m.vertex(n * radius, n, u, v)
                }
            }
            for (j in 0 until rings) for (i in 0 until segments) {
                m.quad(idx[j][i], idx[j + 1][i], idx[j + 1][i + 1], idx[j][i + 1])
            }
            return m.build()
        }

        /** SCNCylinder: axis along y, centred. Elements: side, top, bottom. */
        fun cylinder(r: Number, h: Number, radial: Int = 36): Geometry =
            cone(r, r, h, radial)

        /** SCNCone: axis along y, centred. Elements: side, top, bottom. */
        fun cone(topRadius: Number, bottomRadius: Number, h: Number, radial: Int = 36): Geometry {
            val rt = topRadius.toFloat(); val rb = bottomRadius.toFloat(); val hh = h.toFloat() / 2
            val m = MeshBuilder()
            m.newElement()
            val slope = (rb - rt) / (2 * hh)
            for (i in 0..radial) {
                val u = i.toFloat() / radial
                val a = u * 2 * PI.toFloat()
                val n = Vec3(sin(a), slope, cos(a)).normalized()
                m.vertex(Vec3(sin(a) * rt, hh, cos(a) * rt), n, u, 0f)
                m.vertex(Vec3(sin(a) * rb, -hh, cos(a) * rb), n, u, 1f)
            }
            for (i in 0 until radial) {
                val t0 = i * 2; val b0 = i * 2 + 1; val t1 = i * 2 + 2; val b1 = i * 2 + 3
                m.quad(t0, b0, b1, t1)
            }
            for ((y, rad, ny) in listOf(Triple(hh, rt, 1f), Triple(-hh, rb, -1f))) {
                m.newElement()
                if (rad <= 0f) continue
                val n = Vec3(0f, ny, 0f)
                val c = m.vertex(Vec3(0f, y, 0f), n, 0.5f, 0.5f)
                val first = m.count
                for (i in 0..radial) {
                    val a = i.toFloat() / radial * 2 * PI.toFloat()
                    m.vertex(Vec3(sin(a) * rad, y, cos(a) * rad), n, 0.5f + sin(a) / 2, 0.5f + cos(a) / 2)
                }
                for (i in 0 until radial) m.tri(c, first + i, first + i + 1)
            }
            return m.build()
        }

        /** SCNCapsule: `height` is the whole height, caps included; axis along y, centred. */
        fun capsule(capRadius: Number, height: Number, segments: Int = 32): Geometry {
            val r = capRadius.toFloat()
            val half = max(0f, height.toFloat() / 2 - r)
            val m = MeshBuilder()
            m.newElement()
            val rings = 8
            val rows = ArrayList<IntArray>()
            // top cap, then bottom cap: phi from 0 (top) to PI (bottom), split at the middle
            for (j in 0..rings * 2 + 1) {
                val (phi, yOff) = if (j <= rings) Pair(j.toFloat() / rings * PI.toFloat() / 2, half)
                else Pair(PI.toFloat() / 2 + (j - rings - 1).toFloat() / rings * PI.toFloat() / 2, -half)
                val row = IntArray(segments + 1)
                for (i in 0..segments) {
                    val u = i.toFloat() / segments
                    val theta = u * 2 * PI.toFloat()
                    val n = Vec3(sin(phi) * sin(theta), cos(phi), sin(phi) * cos(theta))
                    val p = n * r + Vec3(0f, yOff, 0f)
                    row[i] = m.vertex(p, n, u, j.toFloat() / (rings * 2 + 1))
                }
                rows.add(row)
            }
            for (j in 0 until rows.size - 1) for (i in 0 until segments) {
                m.quad(rows[j][i], rows[j + 1][i], rows[j + 1][i + 1], rows[j][i + 1])
            }
            return m.build()
        }

        /** SCNTorus: the ring lies flat (round the y axis). */
        fun torus(ringRadius: Number, pipeRadius: Number, ringSegments: Int = 40, pipeSegments: Int = 14): Geometry {
            val R = ringRadius.toFloat(); val r = pipeRadius.toFloat()
            val m = MeshBuilder()
            m.newElement()
            val idx = Array(ringSegments + 1) { IntArray(pipeSegments + 1) }
            for (i in 0..ringSegments) {
                val a = i.toFloat() / ringSegments * 2 * PI.toFloat()
                val centre = Vec3(sin(a) * R, 0f, cos(a) * R)
                val out = Vec3(sin(a), 0f, cos(a))
                for (j in 0..pipeSegments) {
                    val b = j.toFloat() / pipeSegments * 2 * PI.toFloat()
                    val n = out * cos(b) + Vec3(0f, sin(b), 0f)
                    idx[i][j] = m.vertex(centre + n * r, n, i.toFloat() / ringSegments, j.toFloat() / pipeSegments)
                }
            }
            for (i in 0 until ringSegments) for (j in 0 until pipeSegments) {
                m.quad(idx[i][j], idx[i + 1][j], idx[i + 1][j + 1], idx[i][j + 1])
            }
            return m.build()
        }

        /** SCNTube: a thick-walled pipe along y. Elements: outer, inner, top, bottom. */
        fun tube(innerRadius: Number, outerRadius: Number, h: Number, radial: Int = 64): Geometry {
            val ri = innerRadius.toFloat(); val ro = outerRadius.toFloat(); val hh = h.toFloat() / 2
            val m = MeshBuilder()
            for (side in 0..1) {
                m.newElement()
                val rad = if (side == 0) ro else ri
                val sign = if (side == 0) 1f else -1f
                val first = m.count
                for (i in 0..radial) {
                    val u = i.toFloat() / radial
                    val a = u * 2 * PI.toFloat()
                    val n = Vec3(sin(a), 0f, cos(a)) * sign
                    m.vertex(Vec3(sin(a) * rad, hh, cos(a) * rad), n, u, 0f)
                    m.vertex(Vec3(sin(a) * rad, -hh, cos(a) * rad), n, u, 1f)
                }
                for (i in 0 until radial) {
                    val t0 = first + i * 2; m.quad(t0, t0 + 1, t0 + 3, t0 + 2)
                }
            }
            for ((y, ny) in listOf(hh to 1f, -hh to -1f)) {
                m.newElement()
                val n = Vec3(0f, ny, 0f)
                val first = m.count
                for (i in 0..radial) {
                    val a = i.toFloat() / radial * 2 * PI.toFloat()
                    m.vertex(Vec3(sin(a) * ro, y, cos(a) * ro), n, i.toFloat() / radial, 0f)
                    m.vertex(Vec3(sin(a) * ri, y, cos(a) * ri), n, i.toFloat() / radial, 1f)
                }
                for (i in 0 until radial) {
                    val t0 = first + i * 2; m.quad(t0, t0 + 1, t0 + 3, t0 + 2)
                }
            }
            return m.build()
        }

        /** SCNPlane: in the xy plane, facing +z, centred. `cornerRadius` rounds the corners (a disc if half the width). */
        fun plane(w: Number, h: Number, cornerRadius: Number = 0): Geometry {
            val hw = w.toFloat() / 2; val hh = h.toFloat() / 2
            val cr = min(cornerRadius.toFloat(), min(hw, hh))
            val n = Vec3(0f, 0f, 1f)
            val m = MeshBuilder()
            m.newElement()
            fun uv(p: Vec3) = Pair(p.x / (2 * hw) + 0.5f, 0.5f - p.y / (2 * hh))
            if (cr <= 0f) {
                val ps = listOf(Vec3(-hw, -hh, 0f), Vec3(hw, -hh, 0f), Vec3(hw, hh, 0f), Vec3(-hw, hh, 0f))
                val ids = ps.map { val (u, v) = uv(it); m.vertex(it, n, u, v) }
                m.tri(ids[0], ids[1], ids[2]); m.tri(ids[0], ids[2], ids[3])
            } else {
                val c = m.vertex(Vec3.ZERO, n, 0.5f, 0.5f)
                val outline = ArrayList<Vec3>()
                val corners = listOf(Vec3(hw - cr, hh - cr, 0f) to 0.0, Vec3(-hw + cr, hh - cr, 0f) to PI / 2,
                    Vec3(-hw + cr, -hh + cr, 0f) to PI, Vec3(hw - cr, -hh + cr, 0f) to PI * 1.5)
                for ((centre, start) in corners) for (k in 0..8) {
                    val a = start + k / 8.0 * PI / 2
                    outline.add(centre + Vec3((cos(a) * cr).toFloat(), (sin(a) * cr).toFloat(), 0f))
                }
                val ids = outline.map { val (u, v) = uv(it); m.vertex(it, n, u, v) }
                for (i in ids.indices) m.tri(c, ids[i], ids[(i + 1) % ids.size])
            }
            return m.build()
        }

        /** SCNFloor: a flat ground at y = 0 facing up, big enough to reach the horizon. */
        fun floor(size: Float = 300f): Geometry {
            val m = MeshBuilder()
            m.newElement()
            val n = Vec3.UP
            val s = size / 2
            val a = m.vertex(Vec3(-s, 0f, -s), n, 0f, 0f); val b = m.vertex(Vec3(s, 0f, -s), n, size, 0f)
            val c = m.vertex(Vec3(s, 0f, s), n, size, size); val d = m.vertex(Vec3(-s, 0f, s), n, 0f, size)
            m.tri(a, c, b); m.tri(a, d, c)
            return m.build()
        }

        /** SCNShape with no depth: a flat polygon in the xy plane, facing +z. */
        fun polygon(points: List<Vec2>): Geometry {
            val m = MeshBuilder()
            m.newElement()
            val n = Vec3(0f, 0f, 1f)
            val ids = points.map { m.vertex(Vec3(it.x, it.y, 0f), n, it.x, it.y) }
            for (t in triangulate(points)) m.tri(ids[t[0]], ids[t[1]], ids[t[2]])
            return m.build()
        }

        /** Ear clipping, for simple polygons in either winding. */
        fun triangulate(p: List<Vec2>): List<IntArray> {
            val out = ArrayList<IntArray>()
            if (p.size < 3) return out
            var area = 0f
            for (i in p.indices) { val a = p[i]; val b = p[(i + 1) % p.size]; area += a.x * b.y - b.x * a.y }
            val idx = p.indices.toMutableList()
            if (area < 0) idx.reverse()
            fun cross(o: Vec2, a: Vec2, b: Vec2) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
            var guard = 0
            while (idx.size > 3 && guard++ < 10_000) {
                var cut = false
                for (i in idx.indices) {
                    val ia = idx[(i - 1 + idx.size) % idx.size]; val ib = idx[i]; val ic = idx[(i + 1) % idx.size]
                    val a = p[ia]; val b = p[ib]; val c = p[ic]
                    if (cross(a, b, c) <= 0f) continue
                    val inside = idx.any { k -> k != ia && k != ib && k != ic &&
                        cross(a, b, p[k]) >= 0 && cross(b, c, p[k]) >= 0 && cross(c, a, p[k]) >= 0 }
                    if (inside) continue
                    out.add(intArrayOf(ia, ib, ic)); idx.removeAt(i); cut = true; break
                }
                if (!cut) break
            }
            if (idx.size >= 3) for (i in 1 until idx.size - 1) out.add(intArrayOf(idx[0], idx[i], idx[i + 1]))
            return out
        }

        /** Möller–Trumbore: the distance along `dir` to a triangle, or null. */
        fun rayTriangle(o: Vec3, d: Vec3,
                        ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
                        cx: Float, cy: Float, cz: Float, doubleSided: Boolean): Float? {
            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
            val px = d.y * e2z - d.z * e2y; val py = d.z * e2x - d.x * e2z; val pz = d.x * e2y - d.y * e2x
            val det = e1x * px + e1y * py + e1z * pz
            if (doubleSided) { if (abs(det) < 1e-9f) return null } else if (det < 1e-9f) return null
            val inv = 1f / det
            val tx = o.x - ax; val ty = o.y - ay; val tz = o.z - az
            val u = (tx * px + ty * py + tz * pz) * inv
            if (u < 0f || u > 1f) return null
            val qx = ty * e1z - tz * e1y; val qy = tz * e1x - tx * e1z; val qz = tx * e1y - ty * e1x
            val v = (d.x * qx + d.y * qy + d.z * qz) * inv
            if (v < 0f || u + v > 1f) return null
            val t = (e2x * qx + e2y * qy + e2z * qz) * inv
            return if (t > 1e-6f) t else null
        }
    }
}

/** Collects vertices and triangles. Each triangle is wound so that it faces the way its vertex normals point. */
class MeshBuilder {
    private val pos = FloatList()
    private val nor = FloatList()
    private val uv = FloatList()
    private val elements = ArrayList<IntList>()
    val count: Int get() = pos.size / 3

    fun newElement() { elements.add(IntList()) }

    fun vertex(p: Vec3, n: Vec3, u: Float, v: Float): Int {
        pos.add(p.x); pos.add(p.y); pos.add(p.z)
        nor.add(n.x); nor.add(n.y); nor.add(n.z)
        uv.add(u); uv.add(v)
        return count - 1
    }

    fun tri(a: Int, b: Int, c: Int) {
        if (elements.isEmpty()) newElement()
        val pa = p(a); val pb = p(b); val pc = p(c)
        val face = (pb - pa) cross (pc - pa)
        val nsum = n(a) + n(b) + n(c)
        val e = elements.last()
        if ((face dot nsum) < 0f) { e.add(a); e.add(c); e.add(b) } else { e.add(a); e.add(b); e.add(c) }
    }

    fun quad(a: Int, b: Int, c: Int, d: Int) { tri(a, b, c); tri(a, c, d) }

    private fun p(i: Int) = Vec3(pos[i * 3], pos[i * 3 + 1], pos[i * 3 + 2])
    private fun n(i: Int) = Vec3(nor[i * 3], nor[i * 3 + 1], nor[i * 3 + 2])

    fun build(): Geometry = Geometry(pos.toArray(), nor.toArray(), uv.toArray(), elements.map { it.toArray() })
}

/** A growable FloatArray without boxing. */
class FloatList(cap: Int = 64) {
    private var a = FloatArray(cap)
    var size = 0; private set
    fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun toArray(): FloatArray = a.copyOf(size)
}

class IntList(cap: Int = 64) {
    private var a = IntArray(cap)
    var size = 0; private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun toArray(): IntArray = a.copyOf(size)
}
