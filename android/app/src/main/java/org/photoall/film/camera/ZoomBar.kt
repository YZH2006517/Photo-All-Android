package org.photoall.film.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import org.photoall.film.ui.Style
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The zoom as a dial, for a finger sliding along the lens buttons, as a phone camera's own: the
 * top of a wide circle (wider than the picture) dimming the picture's lower part, fine ticks close
 * along its edge, the lenses as long ticks with their factor and focal length under them (turned
 * along the arc), a yellow mark at the top. The lens under the mark is yellow; between lenses the
 * zoom itself is written there in yellow. Slide left to go longer.
 */
class ZoomBar(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val factor = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(2f * d, 0f, 0.5f * d, 0x66000000)
    }
    private val mm = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.04f
        setShadowLayer(2f * d, 0f, 0.5f * d, 0x66000000)
    }
    private val path = Path()

    /** The bound camera's zoom range shown, its lens stops (zoom to focal length), and how the zoom reads in millimetres. */
    var lo = 1f; var hi = 2f
    var stops: List<Pair<Float, Int>> = emptyList()
    /** Millimetres (35 mm equivalent) per unit of this camera's zoom. */
    var mmPerZoom = 24f
    var zoom = 1f
        set(v) { field = v.coerceIn(lo, hi); invalidate() }

    /** The circle's top, under the mark. */
    private val top get() = READOUT * d
    /** The circle's radius: wider than the view, so only its top shows. */
    private val radius get() = maxOf(width * 0.72f, (height - top) * 1.2f)

    /** One doubling of the focal length, in pixels along the arc (the finger's way): a fifth of the width. */
    val octave get() = maxOf(1f, width * 0.21f)

    /** Degrees of the arc per doubling. */
    private val degPerOctave get() = Math.toDegrees((octave / radius).toDouble()).toFloat()

    /** The angle (degrees, 0 = right, -90 = up) of zoom [z] on the arc. */
    private fun angleOf(z: Float) = -90f + (ln(z / zoom) / ln(2f)) * degPerOctave

    /** The zoom a drag of [dx] pixels from [from] lands on. */
    fun dragged(from: Float, dx: Float) = (from * 2f.pow(-dx / octave)).coerceIn(lo, hi)

    /** The lens counted as 1×: the one nearest the camera's own zoom 1. */
    private fun mainZoom() = stops.minByOrNull { abs(ln(it.first)) }?.first ?: 1f

    private fun factorText(f: Float, current: Boolean): String {
        val r = (f * 10).roundToInt() / 10f
        val s = if (abs(r - r.roundToInt()) < 0.05f) r.roundToInt().toString() else "%.1f".format(r)
        return if (current) "$s×" else s
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val r = radius
        if (w <= 0f || r <= 0f) return
        val cx = w / 2; val cy = top + r

        // ---- the dimmed circle, a faint line along its edge ----
        fill.color = 0x5c000000
        c.drawCircle(cx, cy, r, fill)
        edge.strokeWidth = 0.8f * d; edge.color = 0x24ffffff
        c.drawCircle(cx, cy, r - 0.4f * d, edge)

        fun radial(a: Float, from: Float, to: Float) {
            val t = Math.toRadians(a.toDouble())
            val ca = cos(t).toFloat(); val sa = sin(t).toFloat()
            c.drawLine(cx + ca * from, cy + sa * from, cx + ca * to, cy + sa * to, tick)
        }
        // a label turned along the arc, [at] px in from the edge
        fun label(text: String, paint: Paint, a: Float, at: Float) {
            c.save()
            c.rotate(a + 90f, cx, cy)
            c.drawText(text, cx, cy - r + at + paint.textSize * 0.35f, paint)
            c.restore()
        }
        val main = mainZoom()
        val shown = 84f // degrees either side of the mark drawn at all

        // ---- fine ticks: sixteen to a doubling ----
        tick.strokeWidth = 1f * d; tick.color = 0x66ffffff
        val step = 2f.pow(1f / 16f)
        var z = lo
        while (z <= hi * 1.001f) {
            val a = angleOf(z)
            if (abs(a + 90f) < shown) radial(a, r - 11f * d, r - 4f * d)
            z *= step
        }

        // ---- the lenses ----
        val near = stops.firstOrNull { abs(ln(it.first / zoom)) < 0.025f }
        for ((zz, focal) in stops) {
            val a = angleOf(zz)
            if (abs(a + 90f) >= shown) continue
            val current = zz == near?.first
            tick.strokeWidth = 1.6f * d; tick.color = 0xf2ffffff.toInt()
            radial(a, r - 17f * d, r - 4f * d)
            // between lenses the zoom's own label stands at the mark: the lenses near it give way
            val gap = abs(a + 90f) / 180f * Math.PI.toFloat() * r
            val k = if (near != null) 1f else ((gap - 34f * d) / (24f * d)).coerceIn(0f, 1f)
            if (k <= 0f) continue
            val tone = if (current) Style.ACCENT else 0xffffffff.toInt()
            factor.textSize = 17f * d; factor.color = alpha(tone, k)
            label(factorText(zz / main, current), factor, a, 34f * d)
            mm.textSize = 10.5f * d; mm.color = alpha(if (current) Style.ACCENT else 0xb3ffffff.toInt(), k)
            label("${focal}MM", mm, a, 50f * d)
        }
        if (near == null) {
            factor.textSize = 17f * d; factor.color = Style.ACCENT
            label(factorText(zoom / main, true), factor, -90f, 34f * d)
            mm.textSize = 10.5f * d; mm.color = Style.ACCENT
            // in the lenses' own millimetres (the 1× lens's times the factor), else the camera's
            val mainMm = stops.minByOrNull { abs(ln(it.first)) }?.second?.toFloat()
            val at = if (mainMm != null) mainMm * zoom / main else zoom * mmPerZoom
            label("${at.roundToInt()}MM", mm, -90f, 50f * d)
        }

        // ---- the mark at the top ----
        path.reset()
        path.moveTo(cx - 4.5f * d, top - 6f * d); path.lineTo(cx + 4.5f * d, top - 6f * d); path.lineTo(cx, top + 1.5f * d); path.close()
        fill.color = Style.ACCENT
        c.drawPath(path, fill)
    }

    private fun alpha(color: Int, k: Float) = ((((color ushr 24) * k).toInt().coerceIn(0, 255)) shl 24) or (color and 0xffffff)

    companion object {
        /** The room above the circle for the mark, in dp; the view is this much taller than the dial. */
        const val READOUT = 10f
        /** How deep the dial reaches into the picture, in dp. */
        const val MAX_R = 150
    }
}
