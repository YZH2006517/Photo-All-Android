package org.photoall.film.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lightweight 0-allocation mechanical odometer / film-counter readout (Animate UI SlidingNumber).
 *
 * Cost model:
 * - Single flat [View] (zero child TextViews, zero layout passes during animation).
 * - Zero object allocations inside [onDraw].
 * - Animation runs strictly on discrete value changes and stops completely when settled (0% idle CPU).
 * - Pass `animate = false` during continuous 120Hz slider scrubbing for zero-latency updates.
 */
class SlidingNumberView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * scaledDensity
        color = Style.TEXT_2
        fontFeatureSettings = "tnum"
    }
    private val fm = Paint.FontMetrics()

    private var currentText: String = ""
    private var previousText: String = ""
    private var curWidths = FloatArray(0)
    private var prevWidths = FloatArray(0)
    private var curTotalW = 0f
    private var prevTotalW = 0f
    private var rollDir = 1f // +1: new rolls in from bottom (value increased); -1: from top
    private var progress = 1f
    private var animator: ValueAnimator? = null

    var gravity: Int = Gravity.START or Gravity.CENTER_VERTICAL
        set(v) { field = v; invalidate() }

    var textSize: Float = 13f
        set(sp) {
            field = sp
            paint.textSize = sp * scaledDensity
            remeasureCaches()
            requestLayout()
            invalidate()
        }

    var typeface: Typeface?
        get() = paint.typeface
        set(tf) {
            paint.typeface = tf
            remeasureCaches()
            requestLayout()
            invalidate()
        }

    fun setTextColor(color: Int) {
        if (paint.color != color) {
            paint.color = color
            invalidate()
        }
    }

    var text: String
        get() = currentText
        set(value) = setTextAnimated(value, animate = false)

    fun setTextAnimated(next: String, animate: Boolean = true) {
        if (next == currentText) return
        val shouldAnim = animate && isAttachedToWindow && currentText.isNotEmpty() && !Skin.calm &&
            ValueAnimator.areAnimatorsEnabled()
        val oldW = curTotalW
        if (!shouldAnim) {
            animator?.cancel()
            previousText = next
            currentText = next
            progress = 1f
            remeasureCaches()
            if (abs(curTotalW - oldW) > 1f) requestLayout()
            invalidate()
            return
        }
        val prevNum = parseFirstNumber(currentText)
        val nextNum = parseFirstNumber(next)
        rollDir = when {
            prevNum != null && nextNum != null && nextNum != prevNum -> if (nextNum > prevNum) 1f else -1f
            else -> 1f
        }
        previousText = currentText
        currentText = next
        remeasureCaches()
        if (abs(curTotalW - oldW) > 1f) requestLayout()

        animator?.cancel()
        progress = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 230L
            interpolator = EASE
            addUpdateListener { a ->
                progress = a.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun remeasureCaches() {
        curWidths = FloatArray(currentText.length)
        if (currentText.isNotEmpty()) paint.getTextWidths(currentText, curWidths)
        var s = 0f
        for (w in curWidths) s += w
        curTotalW = s

        prevWidths = FloatArray(previousText.length)
        if (previousText.isNotEmpty()) paint.getTextWidths(previousText, prevWidths)
        var ps = 0f
        for (w in prevWidths) ps += w
        prevTotalW = ps
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        paint.getFontMetrics(fm)
        val textH = (fm.descent - fm.ascent).roundToInt() + paddingTop + paddingBottom
        val textW = max(curTotalW, prevTotalW).roundToInt() + paddingLeft + paddingRight + (2f * density).roundToInt()
        val w = resolveSize(max(minimumWidth, textW), widthMeasureSpec)
        val h = resolveSize(max(minimumHeight, textH), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (currentText.isEmpty() && previousText.isEmpty()) return
        paint.getFontMetrics(fm)
        val lineH = fm.descent - fm.ascent
        val centerY = paddingTop + (height - paddingTop - paddingBottom) * 0.5f
        val baseline = centerY - (fm.ascent + fm.descent) * 0.5f
        val baseAlpha = (paint.alpha).coerceIn(0, 255)

        val drawW = prevTotalW + (curTotalW - prevTotalW) * progress
        val hGrav = gravity and Gravity.HORIZONTAL_GRAVITY_MASK
        val startX = when (hGrav) {
            Gravity.END, Gravity.RIGHT -> width - paddingRight - drawW
            Gravity.CENTER_HORIZONTAL -> paddingLeft + (width - paddingLeft - paddingRight - drawW) * 0.5f
            else -> paddingLeft.toFloat()
        }

        if (progress >= 0.999f || previousText == currentText) {
            canvas.drawText(currentText, startX, baseline, paint)
            return
        }

        val clipTop = baseline + fm.ascent - 1f
        val clipBottom = baseline + fm.descent + 1f
        val save = canvas.save()
        canvas.clipRect(0f, clipTop, width.toFloat(), clipBottom)

        val maxLen = max(currentText.length, previousText.length)
        var x = startX
        val travel = lineH * 0.92f
        val origColor = paint.color
        val origAlpha = (origColor ushr 24) and 0xff

        for (i in 0 until maxLen) {
            val cNew = if (i < currentText.length) currentText[i] else '\u0000'
            val cOld = if (i < previousText.length) previousText[i] else '\u0000'
            val wNew = if (i < curWidths.size) curWidths[i] else 0f
            val wOld = if (i < prevWidths.size) prevWidths[i] else 0f
            val slotW = wOld + (wNew - wOld) * progress

            if (cNew == cOld && cNew != '\u0000') {
                paint.alpha = origAlpha
                canvas.drawText(currentText, i, i + 1, x, baseline, paint)
            } else {
                // Subtle right-to-left digit stagger (like mechanical odometer gears)
                val distFromRight = (maxLen - 1 - i).coerceAtMost(4)
                val delay = distFromRight * 0.055f
                val t = ((progress - delay) / (1f - delay)).coerceIn(0f, 1f)
                if (cOld != '\u0000' && t < 0.98f) {
                    val outAlpha = ((1f - t) * origAlpha).roundToInt().coerceIn(0, origAlpha)
                    paint.alpha = outAlpha
                    val yOld = baseline - rollDir * travel * t
                    canvas.drawText(previousText, i, i + 1, x, yOld, paint)
                }
                if (cNew != '\u0000' && t > 0.02f) {
                    val inAlpha = (t * origAlpha).roundToInt().coerceIn(0, origAlpha)
                    paint.alpha = inAlpha
                    val yNew = baseline + rollDir * travel * (1f - t)
                    canvas.drawText(currentText, i, i + 1, x, yNew, paint)
                }
            }
            x += slotW
        }

        paint.alpha = baseAlpha
        canvas.restoreToCount(save)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        progress = 1f
        super.onDetachedFromWindow()
    }

    private fun parseFirstNumber(s: String): Double? {
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c in '0'..'9' || ((c == '+' || c == '-' || c == '−') && i + 1 < n && s[i + 1] in '0'..'9')) {
                val start = i
                if (c == '+' || c == '-' || c == '−') i++
                var dot = false
                while (i < n) {
                    val ch = s[i]
                    if (ch in '0'..'9') i++
                    else if (ch == '.' && !dot) { dot = true; i++ }
                    else break
                }
                return s.substring(start, i).replace('−', '-').toDoubleOrNull()
            }
            i++
        }
        return null
    }

    companion object {
        private val EASE = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)
    }
}
