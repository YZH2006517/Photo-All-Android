package org.photoall.film.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One of a few, drawn as a track with a raised indicator that slides to the choice.
 * Its height follows the text (any system font size), and a label too wide for its
 * cell is drawn smaller rather than cut off.
 */
class Segmented(context: Context, private val options: List<String>) : View(context) {
    var selected = 0
        private set
    /** Whether a choice can be taken (dimmed when not; tapping it calls [onBlocked]). */
    var enabled: (Int) -> Boolean = { true }
    var onPick: (Int) -> Unit = {}
    var onBlocked: (Int) -> Unit = {}
    var trackColor = if (!Style.glass) Style.BG else if (Style.palette.light) 0x14000000 else 0x1affffff
    var indicatorColor = if (!Style.glass) Style.SURFACE_2 else if (Style.palette.light) 0xffffffff.toInt() else 0x40ffffff
    /** A capsule (round ends) instead of rounded corners; the thumb lifted with a soft shadow. */
    var pill = Style.glass
    /** The words' colours, chosen and not (null: the theme's). */
    var onText: Int? = null
    var offText: Int? = null

    private val density = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private var position = 0f // the indicator, in cells (animated)
    private var stretch = 0f  // subtle fluid squash-stretch mid-glide (0..1)
    private var rimShader: android.graphics.LinearGradient? = null
    private var animator: ValueAnimator? = null
    // a pill's thumb sits a little further in: its soft shadow (2.5 dp, 1 dp down) stays inside
    // the track (a 4 dp shadow 1.5 dp down was cut off at the bottom)
    private val pad get() = (if (pill) 4 else 3) * density

    init {
        isClickable = true
        isFocusable = true
    }

    /** Choose [index]; [animate] slides the indicator there. */
    fun select(index: Int, animate: Boolean = true) {
        selected = index.coerceIn(0, options.lastIndex)
        contentDescription = options[selected]
        animator?.cancel()
        if (!animate || !isAttachedToWindow || width == 0) {
            position = selected.toFloat()
            stretch = 0f
            invalidate()
            return
        }
        val from = position
        val to = selected.toFloat()
        val span = kotlin.math.abs(to - from).coerceIn(0.25f, 1.5f)
        animator = ValueAnimator.ofFloat(from, to).apply {
            // fluid spring glide with subtle mid-flight squash-stretch
            duration = if (pill) 285L else 210L
            interpolator = if (pill) android.view.animation.OvershootInterpolator(0.88f) else DecelerateInterpolator(2.2f)
            addUpdateListener { a ->
                position = a.animatedValue as Float
                val f = a.animatedFraction
                stretch = kotlin.math.sin(f * Math.PI).toFloat() * span
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    stretch = 0f
                    invalidate()
                }
            })
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rim.strokeWidth = 1f * density
        rimShader = if (h > 0) android.graphics.LinearGradient(
            0f, pad, 0f, h - pad,
            intArrayOf(0x80ffffff.toInt(), 0x14ffffff, 0x33ffffff),
            floatArrayOf(0f, 0.6f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        ) else null
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        stretch = 0f
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = text.fontMetrics
        val h = max(40 * density, (fm.descent - fm.ascent) + 18 * density)
        // a height given exactly (a 34 dp capsule) is kept: drawn taller, its bottom was cut off
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h.roundToInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = if (pill) h / 2 else 11 * density
        fill.color = trackColor
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, fill)
        val cell = (w - 2 * pad) / options.size
        val extraW = cell * 0.045f * stretch
        val shrinkH = 1.2f * density * stretch
        val left = (pad + position * cell - extraW).coerceAtLeast(pad)
        val right = (pad + (position + 1) * cell + extraW).coerceAtMost(w - pad)
        if (pill) {
            // Lightweight soft contact shadow without per-frame software blur shader
            fill.color = 0x18000000
            rect.set(left, pad + shrinkH + 1.2f * density, right, h - pad - shrinkH + 1.6f * density)
            canvas.drawRoundRect(rect, r - pad, r - pad, fill)
        }
        fill.color = indicatorColor
        rect.set(left, pad + shrinkH, right, h - pad - shrinkH)
        canvas.drawRoundRect(rect, r - pad, r - pad, fill)
        if (pill && rimShader != null) {
            rim.shader = rimShader
            canvas.drawRoundRect(rect, r - pad, r - pad, rim)
        }
        val base = 14 * resources.displayMetrics.scaledDensity
        for ((i, label) in options.withIndex()) {
            text.textSize = base
            val room = cell - 10 * density
            val wide = text.measureText(label)
            if (wide > room) text.textSize = base * room / wide
            // the label brightens as the indicator arrives
            val near = (1f - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
            text.color = when {
                !enabled(i) -> Style.TEXT_3
                else -> blend(offText ?: Style.TEXT_2, onText ?: Style.TEXT, near)
            }
            text.typeface = if (i == selected) Style.medium else Style.regular
            val fm = text.fontMetrics
            canvas.drawText(label, pad + (i + 0.5f) * cell, h / 2 - (fm.ascent + fm.descent) / 2, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val cell = (width - 2 * pad) / options.size
            val i = ((event.x - pad) / cell).toInt().coerceIn(0, options.lastIndex)
            if (!enabled(i)) onBlocked(i)
            else if (i != selected) { select(i); onPick(i) }
            performClick()
        }
        return true
    }

    override fun performClick() = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = android.widget.RadioGroup::class.java.name
        info.text = options.joinToString("、") + "，当前：" + options[selected]
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xff) + (((b shr shift) and 0xff) - ((a shr shift) and 0xff)) * t).roundToInt()
        return (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
