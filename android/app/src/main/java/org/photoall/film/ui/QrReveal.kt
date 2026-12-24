package org.photoall.film.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot
import kotlin.math.max

/**
 * A QR code that appears: its modules grow from the middle outward, a ripple across the
 * white card, then a gloss passes over it once. Readable at every moment after it ends; the
 * code itself is [qr]'s, drawn crisp (each module a square on whole pixels when still).
 */
class QrReveal(context: Context, private val qr: QrCode) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val card = RectF()
    private val clip = Path()
    private var progress = 0f
    private var gloss = -1f
    private var animators = mutableListOf<ValueAnimator>()

    /** The modules grow in after [delay] ms, then the gloss. */
    fun play(delay: Long = 0L) {
        animators.forEach { it.cancel() }; animators.clear()
        progress = 0f; gloss = -1f; invalidate()
        val grow = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay; duration = 720; interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
        }
        val shine = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = delay + 620; duration = 680; interpolator = DecelerateInterpolator()
            addUpdateListener { gloss = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { gloss = -1f; invalidate() }
            })
        }
        animators += grow; animators += shine
        grow.start(); shine.start()
    }

    /** Shown whole at once (no motion: the system's animations off). */
    fun showNow() { animators.forEach { it.cancel() }; progress = 1f; gloss = -1f; invalidate() }

    override fun onDetachedFromWindow() { animators.forEach { it.cancel() }; super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        card.set(0f, 0f, w, h)
        val radius = 18 * d
        paint.shader = null; paint.style = Paint.Style.FILL; paint.color = 0xffffffff.toInt()
        c.drawRoundRect(card, radius, radius, paint)
        // the code with a quiet zone of 3 modules
        val n = qr.size
        val cell = minOf(w, h) / (n + 6)
        val ox = (w - cell * n) / 2; val oy = (h - cell * n) / 2
        val mid = (n - 1) / 2f
        val far = hypot(mid, mid)
        paint.color = 0xff111114.toInt()
        val still = progress >= 1f
        for (y in 0 until n) for (x in 0 until n) {
            if (!qr[x, y]) continue
            // each module's own moment: the nearer the middle, the sooner
            val t = if (still) 1f else ((progress * 1.45f - hypot(x - mid, y - mid) / far * 0.45f) / 1f).coerceIn(0f, 1f)
            if (t <= 0f) continue
            val e = 1f - (1f - t) * (1f - t)
            val s = cell * e
            val cx = ox + (x + 0.5f) * cell; val cy = oy + (y + 0.5f) * cell
            if (still) c.drawRect(ox + x * cell, oy + y * cell, ox + (x + 1) * cell + 0.5f, oy + (y + 1) * cell + 0.5f, paint)
            else c.drawRoundRect(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2, s * (1 - e) * 0.5f, s * (1 - e) * 0.5f, paint)
        }
        // the gloss: a soft band crossing from top left to bottom right
        if (gloss in 0f..1f) {
            clip.reset(); clip.addRoundRect(card, radius, radius, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            val span = max(w, h)
            val at = -span * 0.6f + gloss * span * 2.2f
            paint.shader = LinearGradient(at - span * 0.25f, at - span * 0.25f, at + span * 0.25f, at + span * 0.25f,
                intArrayOf(0x00ffffff, 0x8cffffff.toInt(), 0x00ffffff), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(card, paint)
            paint.shader = null
            c.restore()
        }
    }
}
