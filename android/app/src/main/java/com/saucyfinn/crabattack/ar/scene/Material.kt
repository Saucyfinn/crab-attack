package com.saucyfinn.crabattack.ar.scene

import android.graphics.Bitmap

/** An RGBA colour, 0 to 1 (UIColor). */
data class Color4(val r: Float, val g: Float, val b: Float, val a: Float = 1f) {
    fun withAlpha(alpha: Float) = Color4(r, g, b, alpha)

    companion object {
        fun rgb(r: Number, g: Number, b: Number, a: Number = 1) = Color4(r.toFloat(), g.toFloat(), b.toFloat(), a.toFloat())
        fun white(w: Number, a: Number = 1) = Color4(w.toFloat(), w.toFloat(), w.toFloat(), a.toFloat())
        val WHITE = Color4(1f, 1f, 1f)
        val BLACK = Color4(0f, 0f, 0f)
        val CLEAR = Color4(0f, 0f, 0f, 0f)
        val DARK_GRAY = white(1.0 / 3.0)
        val CYAN = Color4(0f, 1f, 1f)
        // The iOS "system" colours (light mode)
        val SYSTEM_YELLOW = rgb(1.0, 0.8, 0.0)
        val SYSTEM_RED = rgb(1.0, 0.231, 0.188)
        val SYSTEM_GREEN = rgb(0.204, 0.78, 0.349)
        val SYSTEM_ORANGE = rgb(1.0, 0.584, 0.0)
        val SYSTEM_BLUE = rgb(0.0, 0.478, 1.0)
    }
}

/** How a material is lit (SCNMaterial.LightingModel). */
enum class Lighting { CONSTANT, LAMBERT, PHONG, PHYSICALLY_BASED }

enum class Cull { BACK, FRONT, NONE }

/** A picture for a material: made in code (a Bitmap) or read from assets. Uploaded to GL when first drawn. */
class Texture(bitmap: Bitmap, val repeat: Boolean = true) {
    @Volatile var bitmap: Bitmap? = bitmap
        private set
    /** GL texture per context: context id to (texture id, uploaded version). */
    internal val handles = java.util.concurrent.ConcurrentHashMap<Int, IntArray>()
    var version = 0
        private set

    /** Swaps in a new picture (text that changes, for instance). */
    fun update(newBitmap: Bitmap) {
        bitmap = newBitmap
        version++
    }
}

/** The look of a surface (SCNMaterial). */
class Material(
    var diffuse: Color4 = Color4.WHITE,
    var texture: Texture? = null,
    var lighting: Lighting = Lighting.PHONG,
) {
    var emission: Color4? = null
    var roughness: Float = 0.5f
    var metalness: Float = 0f
    var doubleSided: Boolean = false
    var cull: Cull = Cull.BACK
    var readsDepth: Boolean = true
    var writesDepth: Boolean = true
    /** False: draws nothing but still fills the depth buffer (an occluder). */
    var writesColor: Boolean = true
    /** 1 is opaque (SCNMaterial.transparency). */
    var transparency: Float = 1f
    /** UV scale for tiling a texture (contentsTransform). */
    var uvScale: Vec2 = Vec2(1f, 1f)

    /** The texture has see-through parts (text, soft discs): draw it blended, after the solid things. */
    var blend: Boolean = false

    val isTransparent: Boolean get() = blend || diffuse.a < 0.999f || transparency < 0.999f

    fun copy(): Material = Material(diffuse, texture, lighting).also {
        it.emission = emission; it.roughness = roughness; it.metalness = metalness
        it.doubleSided = doubleSided; it.cull = cull; it.readsDepth = readsDepth; it.writesDepth = writesDepth
        it.writesColor = writesColor; it.transparency = transparency; it.uvScale = uvScale; it.blend = blend
    }

    companion object {
        fun constant(color: Color4) = Material(color, lighting = Lighting.CONSTANT)
        fun lambert(color: Color4) = Material(color, lighting = Lighting.LAMBERT)
        fun pbr(color: Color4, rough: Float = 0.5f, metal: Float = 0f) =
            Material(color, lighting = Lighting.PHYSICALLY_BASED).also { it.roughness = rough; it.metalness = metal }
        /** Draws nothing, but still fills the depth buffer, so whatever is behind it is hidden. */
        fun occluder() = Material(Color4.WHITE, lighting = Lighting.CONSTANT).also {
            it.writesColor = false; it.doubleSided = true
        }
    }
}
