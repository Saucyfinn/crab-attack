package com.saucyfinn.crabattack.ar.scene

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A 3D vector (SceneKit's simd_float3 / SCNVector3). Immutable. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun times(o: Vec3) = Vec3(x * o.x, y * o.y, z * o.z)
    operator fun div(s: Float) = Vec3(x / s, y / s, z / s)
    operator fun div(o: Vec3) = Vec3(x / o.x, y / o.y, z / o.z)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length: Float get() = sqrt(x * x + y * y + z * z)
    val lengthSquared: Float get() = x * x + y * y + z * z
    fun normalized(): Vec3 { val l = length; return if (l > 0f) this / l else this }
    fun withX(v: Float) = Vec3(v, y, z)
    fun withY(v: Float) = Vec3(x, v, z)
    fun withZ(v: Float) = Vec3(x, y, v)
    /** The level part (y = 0). */
    val flat: Vec3 get() = Vec3(x, 0f, z)
    val xz: Vec2 get() = Vec2(x, z)
    operator fun get(i: Int) = when (i) { 0 -> x; 1 -> y; else -> z }
    fun toList(): List<Float> = listOf(x, y, z)

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val UP = Vec3(0f, 1f, 0f)
        fun all(v: Float) = Vec3(v, v, v)
        fun of(list: List<Float>) = Vec3(list.getOrElse(0) { 0f }, list.getOrElse(1) { 0f }, list.getOrElse(2) { 0f })
    }
}

operator fun Float.times(v: Vec3) = Vec3(this * v.x, this * v.y, this * v.z)
fun vec3(x: Number, y: Number, z: Number) = Vec3(x.toFloat(), y.toFloat(), z.toFloat())
fun distance(a: Vec3, b: Vec3) = (a - b).length
fun mix(a: Vec3, b: Vec3, t: Float) = a + (b - a) * t

/** A 2D vector (simd_float2): x across, y is the world's z for floor positions. */
data class Vec2(val x: Float, val y: Float) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(s: Float) = Vec2(x * s, y * s)
    operator fun div(s: Float) = Vec2(x / s, y / s)
    operator fun unaryMinus() = Vec2(-x, -y)
    infix fun dot(o: Vec2) = x * o.x + y * o.y
    val length: Float get() = sqrt(x * x + y * y)
    fun normalized(): Vec2 { val l = length; return if (l > 0f) this / l else this }

    companion object { val ZERO = Vec2(0f, 0f) }
}

operator fun Float.times(v: Vec2) = Vec2(this * v.x, this * v.y)
fun distance(a: Vec2, b: Vec2) = (a - b).length

/** A rotation as a unit quaternion. */
data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun times(q: Quat) = Quat(
        w * q.x + x * q.w + y * q.z - z * q.y,
        w * q.y - x * q.z + y * q.w + z * q.x,
        w * q.z + x * q.y - y * q.x + z * q.w,
        w * q.w - x * q.x - y * q.y - z * q.z,
    )

    fun rotate(v: Vec3): Vec3 {
        val u = Vec3(x, y, z)
        val t = (u cross v) * 2f
        return v + t * w + (u cross t)
    }

    fun normalized(): Quat {
        val l = sqrt(x * x + y * y + z * z + w * w)
        return if (l > 0f) Quat(x / l, y / l, z / l, w / l) else IDENTITY
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)
        fun axisAngle(axis: Vec3, angle: Float): Quat {
            val a = axis.normalized()
            val s = sin(angle / 2)
            return Quat(a.x * s, a.y * s, a.z * s, cos(angle / 2))
        }
        /** The shortest rotation taking direction `from` to direction `to` (simd_quatf(from:to:)). */
        fun fromTo(from: Vec3, to: Vec3): Quat {
            val a = from.normalized(); val b = to.normalized()
            val d = a dot b
            if (d > 0.999999f) return IDENTITY
            if (d < -0.999999f) {
                var axis = Vec3(1f, 0f, 0f) cross a
                if (axis.length < 1e-4f) axis = Vec3(0f, 1f, 0f) cross a
                return axisAngle(axis, Math.PI.toFloat())
            }
            val c = a cross b
            return Quat(c.x, c.y, c.z, 1f + d).normalized()
        }
        /** SceneKit-style euler angles (x pitch, y yaw, z roll): yaw outermost, then pitch, then roll. */
        fun euler(e: Vec3): Quat =
            axisAngle(Vec3.UP, e.y) * axisAngle(Vec3(1f, 0f, 0f), e.x) * axisAngle(Vec3(0f, 0f, 1f), e.z)
    }
}

/** 4x4 matrices as column-major FloatArray(16), the GL layout. */
object Mat4 {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (c in 0 until 4) for (rr in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + rr] * b[c * 4 + k]
            r[c * 4 + rr] = s
        }
        return r
    }

    /** Translation * rotation * scale. */
    fun trs(t: Vec3, q: Quat, s: Vec3): FloatArray {
        val m = FloatArray(16)
        val xx = q.x * q.x; val yy = q.y * q.y; val zz = q.z * q.z
        val xy = q.x * q.y; val xz = q.x * q.z; val yz = q.y * q.z
        val wx = q.w * q.x; val wy = q.w * q.y; val wz = q.w * q.z
        m[0] = (1 - 2 * (yy + zz)) * s.x; m[1] = 2 * (xy + wz) * s.x; m[2] = 2 * (xz - wy) * s.x
        m[4] = 2 * (xy - wz) * s.y; m[5] = (1 - 2 * (xx + zz)) * s.y; m[6] = 2 * (yz + wx) * s.y
        m[8] = 2 * (xz + wy) * s.z; m[9] = 2 * (yz - wx) * s.z; m[10] = (1 - 2 * (xx + yy)) * s.z
        m[12] = t.x; m[13] = t.y; m[14] = t.z; m[15] = 1f
        return m
    }

    fun translation(t: Vec3) = identity().also { it[12] = t.x; it[13] = t.y; it[14] = t.z }

    fun transformPoint(m: FloatArray, p: Vec3) = Vec3(
        m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12],
        m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13],
        m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14],
    )

    fun transformDir(m: FloatArray, d: Vec3) = Vec3(
        m[0] * d.x + m[4] * d.y + m[8] * d.z,
        m[1] * d.x + m[5] * d.y + m[9] * d.z,
        m[2] * d.x + m[6] * d.y + m[10] * d.z,
    )

    /** Projects with the w divide (for the camera's view-projection). */
    fun project(m: FloatArray, p: Vec3): FloatArray {
        val x = m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12]
        val y = m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13]
        val z = m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]
        val w = m[3] * p.x + m[7] * p.y + m[11] * p.z + m[15]
        return floatArrayOf(x / w, y / w, z / w, w)
    }

    fun position(m: FloatArray) = Vec3(m[12], m[13], m[14])
    fun scaleOf(m: FloatArray) = Vec3(
        sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]),
        sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6]),
        sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10]),
    )

    /** The rotation part of a matrix (scale removed). */
    fun rotationOf(m: FloatArray): Quat {
        val s = scaleOf(m)
        val r00 = m[0] / s.x; val r10 = m[1] / s.x; val r20 = m[2] / s.x
        val r01 = m[4] / s.y; val r11 = m[5] / s.y; val r21 = m[6] / s.y
        val r02 = m[8] / s.z; val r12 = m[9] / s.z; val r22 = m[10] / s.z
        val tr = r00 + r11 + r22
        return if (tr > 0) {
            val k = sqrt(tr + 1f) * 2
            Quat((r21 - r12) / k, (r02 - r20) / k, (r10 - r01) / k, 0.25f * k)
        } else if (r00 > r11 && r00 > r22) {
            val k = sqrt(1f + r00 - r11 - r22) * 2
            Quat(0.25f * k, (r01 + r10) / k, (r02 + r20) / k, (r21 - r12) / k)
        } else if (r11 > r22) {
            val k = sqrt(1f + r11 - r00 - r22) * 2
            Quat((r01 + r10) / k, 0.25f * k, (r12 + r21) / k, (r02 - r20) / k)
        } else {
            val k = sqrt(1f + r22 - r00 - r11) * 2
            Quat((r02 + r20) / k, (r12 + r21) / k, 0.25f * k, (r10 - r01) / k)
        }.normalized()
    }

    fun invert(m: FloatArray): FloatArray {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        var det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-12f) return identity()
        det = 1f / det
        for (i in 0 until 16) inv[i] *= det
        return inv
    }

    /** A perspective projection. `fovY` in radians. */
    fun perspective(fovY: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(fovY / 2)
        val m = FloatArray(16)
        m[0] = f / aspect; m[5] = f
        m[10] = (far + near) / (near - far); m[11] = -1f
        m[14] = 2 * far * near / (near - far)
        return m
    }

    /** The normal matrix (inverse transpose of the upper 3x3), as a 3x3 column-major array. */
    fun normalMatrix(m: FloatArray): FloatArray {
        val inv = invert(m)
        return floatArrayOf(inv[0], inv[4], inv[8], inv[1], inv[5], inv[9], inv[2], inv[6], inv[10])
    }
}

/** Rotation that makes a node at `from` look at `target` (its -z towards the target), y up. */
fun lookRotation(from: Vec3, target: Vec3, up: Vec3 = Vec3.UP): Quat {
    val f = (target - from).normalized()           // forward = -z
    var r = f cross up
    if (r.length < 1e-5f) r = Vec3(1f, 0f, 0f)
    r = r.normalized()
    val u = r cross f
    // Columns: x = r, y = u, z = -f
    val m = Mat4.identity()
    m[0] = r.x; m[1] = r.y; m[2] = r.z
    m[4] = u.x; m[5] = u.y; m[6] = u.z
    m[8] = -f.x; m[9] = -f.y; m[10] = -f.z
    return Mat4.rotationOf(m)
}

fun clamp(v: Float, lo: Float, hi: Float) = if (v < lo) lo else if (v > hi) hi else v
fun clamp(v: Double, lo: Double, hi: Double) = if (v < lo) lo else if (v > hi) hi else v
fun angleBetween(a: Vec3, b: Vec3): Float = acos(clamp(a.normalized() dot b.normalized(), -1f, 1f))
const val PI_F = Math.PI.toFloat()
