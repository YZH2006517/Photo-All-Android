package org.photoall.film.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Clear glass for what sits on the camera's picture (the lens keys, the strip's family tabs,
 * the front / back key, the readout): see-through, a breath of shade only so light words read
 * on a bright scene, light along its top edge and a rim bright above, faint below. Drawn, not
 * the library's glass: that can't see the camera's frames (it showed a black disc there), and
 * a few gradients cost nothing per frame. The gradients are made again only when the size changes.
 */
class GlassKey(private val density: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var forTop = Float.NaN
    private var forBottom = Float.NaN

    /**
     * [r] rounded [radius]; [shade]: the see-through tint (on: a brighter one); [lit]: 0 resting
     * .. 1 chosen (the rim and sheen brighter).
     */
    fun draw(c: Canvas, r: RectF, radius: Float, shade: Int = 0x1f000000, lit: Float = 0f) {
        if (r.top != forTop || r.bottom != forBottom) {
            forTop = r.top; forBottom = r.bottom
            sheen.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(0x33ffffff, 0x0affffff, 0x00ffffff), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            rim.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(0xa6ffffff.toInt(), 0x2effffff, 0x0fffffff, 0x47ffffff), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        }
        fill.color = shade
        c.drawRoundRect(r, radius, radius, fill)
        sheen.alpha = (190 + 65 * lit).toInt().coerceIn(0, 255)
        c.drawRoundRect(r, radius, radius, sheen)
        rim.strokeWidth = (0.9f + 0.5f * lit) * density
        rim.alpha = (200 + 55 * lit).toInt().coerceIn(0, 255)
        val inset = rim.strokeWidth / 2
        c.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset, radius - inset, radius - inset, rim)
    }

    /** As a background: [radiusDp] (negative: round), [shade] its tint; a press lightens it. */
    class Background(density: Float, private val radiusDp: Float = -1f, var shade: Int = 0x1f000000, var lit: Float = 0f) : Drawable() {
        private val glass = GlassKey(density)
        private val d = density
        private val r = RectF()
        private var pressed = false
        override fun isStateful() = true
        override fun onStateChange(state: IntArray): Boolean {
            val now = state.contains(android.R.attr.state_pressed)
            if (now == pressed) return false
            pressed = now; invalidateSelf(); return true
        }
        override fun draw(c: Canvas) {
            r.set(bounds)
            val rad = if (radiusDp < 0) minOf(r.width(), r.height()) / 2 else radiusDp * d
            glass.draw(c, r, rad, if (pressed) 0x33ffffff else shade, lit)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
