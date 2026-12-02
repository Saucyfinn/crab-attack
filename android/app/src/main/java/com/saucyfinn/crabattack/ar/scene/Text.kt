package com.saucyfinn.crabattack.ar.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.ceil

/**
 * Flat text (SCNText without depth): the words drawn into a texture on a quad, sized like
 * SceneKit's text. One font point is one unit, the baseline is at y = 0 and the text starts
 * at x = 0, so code that centres SCNText with its bounding box works the same.
 */
object Text {
    private const val PX = 64f   // pixels per font point... per `PX` points, see below

    fun geometry(text: String, fontSize: Float, color: Color4 = Color4.WHITE,
                 typeface: Typeface = Typeface.DEFAULT_BOLD): Geometry {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = PX
            this.color = android.graphics.Color.WHITE
        }
        val fm = paint.fontMetrics
        val lines = text.split("\n")
        val lineHeight = fm.descent - fm.ascent
        val widthPx = maxOf(1f, lines.maxOf { paint.measureText(it) })
        val pad = 4
        val bw = ceil(widthPx).toInt() + pad * 2
        val bh = ceil(lineHeight * lines.size).toInt() + pad * 2
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        lines.forEachIndexed { i, line -> c.drawText(line, pad.toFloat(), pad - fm.ascent + i * lineHeight, paint) }

        val k = fontSize / PX            // units per pixel
        val x0 = -pad * k; val x1 = (bw - pad) * k
        val top = (-fm.ascent + pad) * k                        // above the baseline
        val bottom = top - bh * k
        val m = MeshBuilder()
        m.newElement()
        val n = Vec3(0f, 0f, 1f)
        val a = m.vertex(Vec3(x0, bottom, 0f), n, 0f, 1f)
        val b = m.vertex(Vec3(x1, bottom, 0f), n, 1f, 1f)
        val cc = m.vertex(Vec3(x1, top, 0f), n, 1f, 0f)
        val d = m.vertex(Vec3(x0, top, 0f), n, 0f, 0f)
        m.tri(a, b, cc); m.tri(a, cc, d)
        val g = m.build()
        g.materials = listOf(Material.constant(color).also {
            it.texture = Texture(bmp, repeat = false)
            it.blend = true
            it.doubleSided = true
        })
        return g
    }
}

/** Pictures drawn in code (UIGraphicsImageRenderer). */
object Pictures {
    fun draw(w: Int, h: Int, block: (Canvas) -> Unit): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        block(Canvas(bmp))
        return bmp
    }

    fun Color4.argb(): Int = android.graphics.Color.argb(
        (a * 255).toInt().coerceIn(0, 255), (r * 255).toInt().coerceIn(0, 255),
        (g * 255).toInt().coerceIn(0, 255), (b * 255).toInt().coerceIn(0, 255))

    fun fill(color: Color4) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.argb() }
}
