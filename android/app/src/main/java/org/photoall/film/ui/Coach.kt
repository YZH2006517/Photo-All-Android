package org.photoall.film.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Tactile 35mm film-strip hands-on Coach overlay.
 *
 * Nothing is dimmed so the live viewfinder / home grid stays fully visible:
 * the target control is framed by breathing amber viewfinder brackets and an
 * animated ghost finger, while the instruction rides inside a meticulously drawn
 * 35mm negative strip — beveled triacetate base, die-cut transparent KS-1870
 * sprocket perforations with inner rims, glowing amber Kodak-style edge rebate
 * markings + DX barcode ticks, warm archival cream frame window with crop marks,
 * and smooth mechanical film-advance winding on every step.
 */
class Coach(
    context: Context,
    private val steps: List<Step>,
    private val onAdvance: (() -> Unit)? = null,
    private val light: Boolean = false,
    private val onEnd: (finished: Boolean) -> Unit,
) : FrameLayout(context) {

    enum class Gesture { NONE, TAP, HOLD, SWIPE, SWIPE_UP, DRAG, CIRCLE }

    /** Where the film strip goes: wherever it fits, or kept below the marked control. */
    enum class Place { AUTO, BELOW }

    class Step(
        val title: String,
        val body: String,
        /** The control to mark; none (or one not on screen) centres the film frame. */
        val target: (() -> View?)? = null,
        /** The [event] that completes the step. */
        val waitFor: String? = null,
        val gesture: Gesture = Gesture.NONE,
        /** A button that moves on; without one a waiting step offers to skip it. */
        val button: String? = null,
        /** Where the ghost finger plays, when not on the target itself. */
        val anchor: (() -> View?)? = null,
        /** Touches on the control reach it (a step that waits for one, by default). */
        val through: Boolean = waitFor != null,
        val padDp: Float = 6f,
        val onEnter: (() -> Unit)? = null,
        val onLeave: (() -> Unit)? = null,
        /** Run by the button before moving on (a link to open). */
        val action: (() -> Unit)? = null,
        /** How long the result stays in view after [waitFor] before the film winds on. */
        val dwellMs: Long = 320,
        val place: Place = Place.AUTO,
    )

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    // Archival film-strip material palette
    private val ink = 0xff1d1a16.toInt()
    private val ink2 = 0xff4e473e.toInt()
    private val ink3 = 0xff7e7568.toInt()
    private val amber = 0xffeba938.toInt()
    private val amberDeep = 0xffd58b1f.toInt()
    private val edgeAmber = 0xffe8a035.toInt()

    private var index = -1
    private val step get() = steps.getOrNull(index)

    private val want = RectF()
    private val shown = RectF()
    /** A control that takes touches at every step (e.g. the rotate button). */
    var alwaysThrough: (() -> View?)? = null
    private val passRect = RectF()
    private var hasMark = false
    private var markAlpha = 0f
    private var ending = false
    private var nudge = 0f
    private var stepStarted = 0L
    private var cardY = Float.NaN
    private var cardX = Float.NaN

    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val finger = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val filmFrame = FilmFrame()

    private val title = TextView(context).apply {
        textSize = 18.5f
        setTextColor(ink)
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        letterSpacing = 0.03f
    }

    private val body = TextView(context).apply {
        textSize = 13.8f
        setTextColor(ink2)
        setLineSpacing(0f, 1.44f)
    }

    private val quit = TextView(context).apply {
        textSize = 12.8f
        setTextColor(ink3)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6f).toInt(), dp(12f).toInt(), dp(6f).toInt())
        Style.pressable(this)
        setOnClickListener { end(finished = index >= steps.lastIndex) }
    }

    private val primary = TextView(context).apply {
        textSize = 13.8f
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        gravity = Gravity.CENTER
        letterSpacing = 0.05f
        setPadding(dp(20f).toInt(), 0, dp(20f).toInt(), 0)
        Style.pressable(this)
        setOnClickListener { step?.action?.invoke(); next() }
    }

    private val rule = View(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(1f)
            setColor(edgeAmber)
        }
    }

    /** Scrollable body on short landscape viewports; title and buttons stay anchored. */
    private inner class BodyScroll : android.widget.ScrollView(context) {
        var maxHeight = Int.MAX_VALUE
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
    }

    private val bodyScroll = BodyScroll().apply {
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(16f).toInt())
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(body, LayoutParams(-1, -2))
    }

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(title, LinearLayout.LayoutParams(-1, -2))
        addView(rule, LinearLayout.LayoutParams(dp(26f).toInt(), dp(2f).toInt()).apply { topMargin = dp(8f).toInt() })
        addView(bodyScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f).toInt() })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(quit, LinearLayout.LayoutParams(-2, dp(38f).toInt()))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(primary, LinearLayout.LayoutParams(-2, dp(38f).toInt()))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f).toInt() })
    }

    private val card = FrameLayout(context).apply {
        isClickable = true
        background = filmFrame
        elevation = dp(if (light) 18f else 14f)
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        val topBand = filmFrame.band.toInt()
        setPadding(dp(22f).toInt(), topBand + dp(14f).toInt(), dp(20f).toInt(), topBand + dp(10f).toInt())
        addView(content, LayoutParams(-1, -2))
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        addView(card, LayoutParams(cardWidth(resources.displayMetrics.widthPixels), LayoutParams.WRAP_CONTENT))
        card.alpha = 0f
    }

    fun start() {
        stepStarted = System.currentTimeMillis()
        index = 0
        fill(steps[0])
        steps[0].onEnter?.invoke()
        card.translationY = dp(44f)
        card.rotation = -2.0f
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        card.animate().alpha(1f).translationY(0f).rotation(0f).scaleX(1f).scaleY(1f).setDuration(560)
            .setInterpolator(PathInterpolator(0.2f, 0.9f, 0.25f, 1.04f)).start()
        filmFrame.wind(-5f, 720)
        invalidate()
    }

    /** The app reports something the user did; the step waiting for it moves on. */
    fun event(key: String) {
        val s = step ?: return
        if (!ending && s.waitFor == key) postDelayed({ if (step === s) next() }, s.dwellMs)
    }

    /** Out of the way while a sheet is open, back when it closes. */
    fun pause() { visibility = View.INVISIBLE }
    fun resume() { if (!ending) { visibility = View.VISIBLE; invalidate() } }

    private fun fill(s: Step) {
        title.text = s.title
        body.text = s.body
        bodyScroll.scrollTo(0, 0)
        quit.visibility = if (index >= steps.lastIndex) View.INVISIBLE else View.VISIBLE
        quit.text = "跳过"
        filmFrame.frameNo = index + 1
        filmFrame.frames = steps.size
        filmFrame.invalidateSelf()
        primaryLabel = null
        updatePrimary()
        cardY = Float.NaN
    }

    /** The film strip winds forward one frame; the inner content slides across with it. */
    private fun next() {
        step?.onLeave?.invoke()
        if (index + 1 >= steps.size) { index++; return end(finished = true) }
        index++
        val s = steps[index]
        stepStarted = System.currentTimeMillis()
        onAdvance?.invoke()
        filmFrame.wind(filmFrame.phase + 3.2f, 440)
        content.animate().cancel()
        content.animate().translationX(-dp(34f)).alpha(0f).setDuration(140)
            .setInterpolator(AccelerateInterpolator(1.5f)).withEndAction {
                fill(s)
                content.translationX = dp(38f)
                content.animate().translationX(0f).alpha(1f).setDuration(300)
                    .setInterpolator(DecelerateInterpolator(2.2f)).start()
            }.start()
        s.onEnter?.invoke()
        invalidate()
    }

    private var primaryLabel: String? = null

    private fun updatePrimary() {
        val s = step ?: return
        val label = s.button ?: if (s.waitFor != null) "跳过这步" else if (index >= steps.lastIndex) "知道了" else "下一步"
        if (label == primaryLabel) return
        primaryLabel = label
        primary.text = label
        val filled = isFilled()
        primary.setTextColor(ink)
        primary.background = if (filled) {
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xfff5be52.toInt(), amberDeep)).apply {
                cornerRadius = dp(19f)
                setStroke(dp(0.8f).toInt().coerceAtLeast(1), 0x44ffffff)
            }
        } else {
            GradientDrawable().apply {
                cornerRadius = dp(19f)
                setColor(0x10211e1a)
                setStroke(dp(1.1f).toInt().coerceAtLeast(1), 0x58211e1a)
            }
        }
    }

    private fun isFilled() = step?.button != null || primaryLabel == "下一步" || primaryLabel == "知道了"

    private fun end(finished: Boolean) {
        if (ending) return
        ending = true
        step?.onLeave?.invoke()
        filmFrame.wind(filmFrame.phase + 6f, 380)
        card.animate().alpha(0f).translationY(dp(34f)).rotation(1.4f).setDuration(300)
            .setInterpolator(AccelerateInterpolator(1.4f)).withEndAction {
                (parent as? android.view.ViewGroup)?.removeView(this)
                onEnd(finished)
            }.start()
        invalidate()
    }

    private val at = IntArray(2)
    private val me = IntArray(2)

    private fun rectOf(v: View?, pad: Float, out: RectF): Boolean {
        if (v == null || !v.isAttachedToWindow || !v.isShown || v.width == 0 || v.height == 0 || v.alpha < 0.05f) return false
        v.getLocationInWindow(at)
        getLocationInWindow(me)
        val x = (at[0] - me[0]).toFloat()
        val y = (at[1] - me[1]).toFloat()
        // as drawn: what holds it may be enlarged too (the camera's lower part)
        var sx = v.scaleX; var sy = v.scaleY
        var p = v.parent
        while (p is View) { sx *= p.scaleX; sy *= p.scaleY; p = p.parent }
        out.set(x - pad, y - pad, x + v.width * sx + pad, y + v.height * sy + pad)
        return true
    }

    private enum class Route { CARD, THROUGH, BLOCK }
    private var route = Route.BLOCK

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (visibility != View.VISIBLE || ending) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val inCard = card.alpha > 0.5f && e.x >= card.x && e.x <= card.x + card.width && e.y >= card.y && e.y <= card.y + card.height
            route = when {
                inCard -> Route.CARD
                hasMark && step?.through == true && want.contains(e.x, e.y) -> Route.THROUGH
                rectOf(alwaysThrough?.invoke(), 0f, passRect) && passRect.contains(e.x, e.y) -> Route.THROUGH
                else -> Route.BLOCK
            }
            if (route == Route.BLOCK) {
                nudge = 1f
                card.animate().cancel()
                card.alpha = 1f; card.translationY = 0f; card.rotation = 0f; card.scaleX = 1f; card.scaleY = 1f
                card.translationX = dp(5f)
                card.animate().translationX(0f).setDuration(400)
                    .setInterpolator(OvershootInterpolator(6f)).start()
                primary.animate().cancel()
                primary.scaleX = 1.07f; primary.scaleY = 1.07f
                primary.animate().scaleX(1f).scaleY(1f).setDuration(360)
                    .setInterpolator(OvershootInterpolator(3f)).start()
                invalidate()
            }
        }
        return when (route) {
            Route.CARD -> super.dispatchTouchEvent(e)
            Route.THROUGH -> false
            Route.BLOCK -> true
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = step
        val found = s != null && !ending && rectOf(s.target?.invoke(), dp(s.padDp), want)
        if (found != hasMark) { hasMark = found; updatePrimary() }
        if (found) {
            if (shown.isEmpty || markAlpha < 0.02f) shown.set(want)
            else {
                val k = 0.25f
                shown.left += (want.left - shown.left) * k; shown.top += (want.top - shown.top) * k
                shown.right += (want.right - shown.right) * k; shown.bottom += (want.bottom - shown.bottom) * k
            }
        }
        markAlpha += ((if (found) 1f else 0f) - markAlpha) * 0.18f
        nudge *= 0.92f

        val t = (System.currentTimeMillis() - stepStarted) / 1000f
        if (markAlpha > 0.02f) drawMarks(canvas, t)
        if (s != null && s.gesture != Gesture.NONE && markAlpha > 0.5f) {
            val zone = RectF()
            if (!rectOf(s.anchor?.invoke(), 0f, zone)) zone.set(shown)
            drawFinger(canvas, s.gesture, zone, t)
        }
        placeCard()
        if (!ending || card.alpha > 0f) postInvalidateOnAnimation()
    }

    /** Breathing viewfinder corner brackets + subtle amber halo around the target control. */
    private fun drawMarks(canvas: Canvas, t: Float) {
        val breath = 0.5f + 0.5f * sin(t * 2f * PI.toFloat() / 1.5f)
        val closing = (1f - (t / 0.45f).coerceIn(0f, 1f)).let { it * it }
        val out = dp(3f + 2.8f * breath + 7.5f * nudge) + dp(20f) * closing
        val r = RectF(shown.left - out, shown.top - out, shown.right + out, shown.bottom + out)
        val m = dp(5f)
        r.set(maxOf(r.left, m), maxOf(r.top, m), minOf(r.right, width - m), minOf(r.bottom, height - m))
        val a = markAlpha * (1f - closing * 0.68f)
        mark.color = amber
        mark.strokeWidth = dp(9.5f)
        mark.alpha = ((24 + 28 * breath + 85 * nudge) * a).toInt().coerceIn(0, 255)
        val round = abs(shown.width() - shown.height()) < 0.15f * maxOf(shown.width(), shown.height())
        val radius = if (round) r.width() / 2f else dp(16f)
        canvas.drawRoundRect(r, radius, radius, mark)
        mark.strokeWidth = dp(1.1f)
        mark.alpha = ((95 + 60 * nudge) * a).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(r, radius, radius, mark)
        val len = min(dp(18f), min(r.width(), r.height()) / 3f)
        mark.strokeWidth = dp(3f)
        mark.alpha = (255 * a).toInt().coerceIn(0, 255)
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            canvas.drawLine(x, y, x + dx * len, y, mark)
            canvas.drawLine(x, y, x, y + dy * len, mark)
        }
        corner(r.left, r.top, 1f, 1f); corner(r.right, r.top, -1f, 1f)
        corner(r.left, r.bottom, 1f, -1f); corner(r.right, r.bottom, -1f, -1f)
    }

    private val btnAt = IntArray(2)
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (step == null || !isFilled() || card.alpha < 0.3f || primary.width == 0 || content.alpha < 0.5f) return
        primary.getLocationInWindow(btnAt)
        getLocationInWindow(me)
        val l = (btnAt[0] - me[0]).toFloat()
        val tp = (btnAt[1] - me[1]).toFloat()
        val r = RectF(l, tp, l + primary.width * primary.scaleX, tp + primary.height * primary.scaleY)
        val t = (System.currentTimeMillis() - stepStarted) / 1000f
        val breath = 0.5f + 0.5f * sin(t * 2f * PI.toFloat() / 1.45f)
        glow.color = amber
        for ((w, a) in listOf(12f to 0.15f, 6.5f to 0.28f, 2f to 0.65f)) {
            val grow = dp(2f + 3.5f * breath + 7f * nudge)
            val rr = RectF(r.left - grow, r.top - grow, r.right + grow, r.bottom + grow)
            glow.strokeWidth = dp(w * (0.65f + 0.35f * breath))
            glow.alpha = ((a * (0.55f + 0.45f * breath) + 0.28f * nudge) * 255 * card.alpha * content.alpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rr, rr.height() / 2f, rr.height() / 2f, glow)
        }
    }

    /** Animated ghost finger acting the required gesture on a gentle loop. */
    private fun drawFinger(canvas: Canvas, g: Gesture, zone: RectF, t: Float) {
        val cx = zone.centerX()
        val cy = zone.centerY()
        val r = dp(14.5f)
        fun disc(x: Float, y: Float, a: Float, scale: Float = 1f) {
            finger.style = Paint.Style.FILL
            finger.color = Color.WHITE
            finger.alpha = (a * 180).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, r * scale, finger)
            finger.style = Paint.Style.STROKE
            finger.strokeWidth = dp(2f)
            finger.color = amber
            finger.alpha = (a * 245).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, r * scale, finger)
        }
        fun ripple(x: Float, y: Float, p: Float) {
            if (p <= 0f || p >= 1f) return
            finger.style = Paint.Style.STROKE
            finger.strokeWidth = dp(2f)
            finger.color = amber
            finger.alpha = ((1f - p) * 220).toInt()
            canvas.drawCircle(x, y, r + dp(25f) * p, finger)
        }
        fun ease(x: Float) = (1f - cos(x.coerceIn(0f, 1f) * PI.toFloat())) / 2f
        when (g) {
            Gesture.TAP -> {
                val p = (t % 1.4f) / 1.4f
                val press = if (p in 0.25f..0.4f) 0.83f else 1f
                disc(cx, cy, if (p < 0.15f) p / 0.15f else if (p > 0.8f) (1f - p) / 0.2f else 1f, press)
                ripple(cx, cy, (p - 0.3f) / 0.5f)
            }
            Gesture.HOLD -> {
                val p = (t % 2.15f) / 2.15f
                val a = if (p < 0.1f) p / 0.1f else if (p > 0.85f) (1f - p) / 0.15f else 1f
                disc(cx, cy, a, if (p in 0.15f..0.75f) 0.86f else 1f)
                val fill = ((p - 0.15f) / 0.5f).coerceIn(0f, 1f)
                if (fill > 0f && p < 0.85f) {
                    finger.style = Paint.Style.STROKE; finger.strokeWidth = dp(3f); finger.color = amber
                    finger.alpha = (230 * a).toInt()
                    val o = r + dp(8.5f)
                    canvas.drawArc(cx - o, cy - o, cx + o, cy + o, -90f, 360f * fill, false, finger)
                }
            }
            Gesture.SWIPE, Gesture.DRAG -> {
                val period = if (g == Gesture.SWIPE) 1.6f else 2.3f
                val cycle = (t / period).toInt()
                val p = (t % period) / period
                val span = min(zone.width() * 0.32f, dp(if (g == Gesture.SWIPE) 68f else 86f))
                val dir = if (g == Gesture.SWIPE || cycle % 2 == 0) -1f else 1f
                val x = cx - dir * span + dir * 2f * span * ease((p - 0.15f) / 0.6f)
                val a = if (p < 0.12f) p / 0.12f else if (p > 0.82f) (1f - p) / 0.18f else 1f
                finger.style = Paint.Style.FILL; finger.color = amber
                for (i in 1..5) {
                    val tx = x - dir * dp(7f) * i
                    finger.alpha = (a * (90 - i * 16)).toInt().coerceAtLeast(0)
                    if (abs(tx - cx) <= span) canvas.drawCircle(tx, cy, r * (1f - i * 0.12f), finger)
                }
                disc(x, cy, a, 0.9f)
            }
            Gesture.SWIPE_UP -> {
                val period = 1.7f
                val p = (t % period) / period
                val span = dp(52f)
                val y = cy + dp(10f) - span * ease((p - 0.15f) / 0.6f)
                val a = if (p < 0.12f) p / 0.12f else if (p > 0.82f) (1f - p) / 0.18f else 1f
                finger.style = Paint.Style.FILL; finger.color = amber
                for (i in 1..5) {
                    val ty = y + dp(7f) * i
                    finger.alpha = (a * (90 - i * 16)).toInt().coerceAtLeast(0)
                    canvas.drawCircle(cx, ty, r * (1f - i * 0.12f), finger)
                }
                disc(cx, y, a, 0.9f)
            }
            Gesture.CIRCLE -> {
                val p = (t % 2.0f) / 2.0f
                val o = zone.width() / 2f + dp(15f)
                val ang = -PI.toFloat() / 2f + 2f * PI.toFloat() * ease(p)
                finger.style = Paint.Style.STROKE; finger.strokeWidth = dp(3f); finger.color = amber
                finger.alpha = 210
                canvas.drawArc(cx - o, cy - o, cx + o, cy + o, -90f, 360f * ease(p), false, finger)
                disc(cx + o * cos(ang), cy + o * sin(ang), if (p > 0.9f) (1f - p) / 0.1f else 1f, 0.8f)
            }
            Gesture.NONE -> {}
        }
    }

    private fun cardWidth(w: Int): Int {
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        return min(dp(if (landscape) 540f else 356f), w - dp(26f)).toInt()
    }

    /** Below the marks if it fits, else above, else beside; centred with no marks. */
    private fun placeCard() {
        if (card.width == 0 || card.height == 0) return
        val insets = rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())
        val top = dp(14f) + (insets?.top ?: 0)
        val bottom = height - dp(14f) - (insets?.bottom ?: 0)
        val gap = dp(24f)
        var x = (width - card.width) / 2f
        val y: Float
        val below = step?.place == Place.BELOW
        if (markAlpha < 0.5f) y = (height - card.height) / 2f
        else if (below) y = (shown.bottom + gap).coerceAtMost(bottom - card.height)
        else if (bottom - (shown.bottom + gap) >= card.height) y = shown.bottom + gap
        else if (shown.top - gap - top >= card.height) y = shown.top - gap - card.height
        else {
            x = if (shown.left > width - shown.right) (shown.left - gap - card.width).coerceAtLeast(dp(14f))
            else (shown.right + gap).coerceAtMost(width - card.width - dp(14f))
            y = (shown.centerY() - card.height / 2f).coerceIn(top, bottom - card.height)
        }
        if (cardY.isNaN()) { cardY = y; cardX = x } else { cardY += (y - cardY) * 0.2f; cardX += (x - cardX) * 0.2f }
        card.x = cardX
        card.y = cardY
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post {
            card.layoutParams = (card.layoutParams as LayoutParams).apply { width = cardWidth(w) }
            val insets = rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars())
            val room = h - (insets?.top ?: 0) - (insets?.bottom ?: 0) - dp(28f) - filmFrame.band * 2 - dp(24f) - dp(126f)
            bodyScroll.maxHeight = maxOf(dp(60f).toInt(), room.toInt())
            bodyScroll.requestLayout()
        }
        cardY = Float.NaN
    }

    /**
     * Finely crafted 35mm film strip drawable:
     * - Triacetate charcoal-brown film base with subtle specular sheen & top/bottom edge bevels
     * - True transparent KS-1870 rounded-rect perforations with subtle die-cut inner bevel rims
     * - Kodak/Fuji-style glowing amber rebate edge print, frame pointer, & DX optical barcode ticks
     * - Recessed darkroom mask framing a warm archival cream paper window with subtle corner crop marks
     * - Physical mechanical film-advance winding ([wind]) on step transitions
     */
    private inner class FilmFrame : Drawable() {
        val band = dp(31f)
        var phase = 0f
        var frameNo = 1
        var frames = 1
        private var windAnim: ValueAnimator? = null
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val printGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = dp(8.5f)
            letterSpacing = 0.13f
        }
        private val print = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = dp(8.5f)
            letterSpacing = 0.13f
        }
        private val path = Path().apply { fillType = Path.FillType.EVEN_ODD }
        private val holePath = Path()
        private val rect = RectF()
        private val holeRect = RectF()
        private var cachedH = -1

        // DX barcode bit pattern (classic Kodak 400 edge optical code)
        private val dxBits = intArrayOf(1, 0, 1, 1, 0, 1, 0, 0, 1, 1, 1, 0, 1, 0, 1, 1)

        fun wind(to: Float, ms: Long) {
            windAnim?.cancel()
            windAnim = ValueAnimator.ofFloat(phase, to).apply {
                duration = ms
                interpolator = PathInterpolator(0.28f, 0f, 0.14f, 1f)
                addUpdateListener { phase = it.animatedValue as Float; invalidateSelf() }
                start()
            }
        }

        private fun ensureShaders(b: android.graphics.Rect) {
            if (b.height() == cachedH) return
            cachedH = b.height()
            val top = b.top.toFloat()
            val bot = b.bottom.toFloat()
            // Realistic triacetate polyester film base sheen (warm obsidian-sepia)
            basePaint.shader = LinearGradient(
                0f, top, 0f, bot,
                intArrayOf(0xff26211d.toInt(), 0xff1b1714.toInt(), 0xff151210.toInt(), 0xff1f1a16.toInt()),
                floatArrayOf(0f, 0.14f, 0.86f, 1f),
                Shader.TileMode.CLAMP,
            )
            // Warm archival cream contact-sheet paper inside the exposed gate
            paperPaint.shader = LinearGradient(
                0f, top + band, 0f, bot - band,
                intArrayOf(0xfff9f5eb.toInt(), 0xfff3ece0.toInt(), 0xffebe2d2.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            ensureShaders(b)
            val radius = dp(11f)

            // 1. Film base silhouette with die-cut transparent 35mm KS-1870 sprocket perforations
            path.reset()
            holePath.reset()
            rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            path.addRoundRect(rect, radius, radius, Path.Direction.CW)

            val pitch = dp(18.5f)
            val hw = dp(10.2f)
            val hh = dp(7.0f)
            val hr = dp(2.1f)
            val shift = -(((phase * pitch) % pitch + pitch) % pitch)
            val topCy = b.top + dp(9.8f)
            val botCy = b.bottom - dp(9.8f)

            var x = b.left + dp(7f) + shift
            while (x < b.right) {
                if (x > b.left + dp(5f) && x + hw < b.right - dp(5f)) {
                    for (cy in floatArrayOf(topCy, botCy)) {
                        holeRect.set(x, cy - hh / 2f, x + hw, cy + hh / 2f)
                        path.addRoundRect(holeRect, hr, hr, Path.Direction.CW)
                        holePath.addRoundRect(holeRect, hr, hr, Path.Direction.CW)
                    }
                }
                x += pitch
            }
            canvas.drawPath(path, basePaint)

            // Subtle glossy film-base specular highlight along outer perimeter
            strokePaint.strokeWidth = dp(0.9f)
            strokePaint.color = 0x26ffffff
            rect.set(b.left + dp(0.6f), b.top + dp(0.6f), b.right - dp(0.6f), b.bottom - dp(0.6f))
            canvas.drawRoundRect(rect, radius - dp(0.5f), radius - dp(0.5f), strokePaint)

            // Crisp die-cut bevel rim around every punched sprocket hole
            strokePaint.strokeWidth = dp(0.85f)
            strokePaint.color = 0x2efff2d8
            canvas.drawPath(holePath, strokePaint)

            // Subtle adjacent frame-bar dividers on left/right outer margins (suggesting continuous roll)
            fillPaint.color = 0x16ffffff
            val barTop = b.top + band + dp(6f)
            val barBot = b.bottom - band - dp(6f)
            canvas.drawRoundRect(b.left + dp(2.2f), barTop, b.left + dp(4.2f), barBot, dp(1f), dp(1f), fillPaint)
            canvas.drawRoundRect(b.right - dp(4.2f), barTop, b.right - dp(2.2f), barBot, dp(1f), dp(1f), fillPaint)

            // 2. Exposed film gate recess + archival paper frame
            val gateL = b.left + dp(8f)
            val gateT = b.top + band
            val gateR = b.right - dp(8f)
            val gateB = b.bottom - band
            // Dark recessed film-gate mask lip
            fillPaint.color = 0xff0d0b09.toInt()
            rect.set(gateL - dp(1f), gateT - dp(1f), gateR + dp(1f), gateB + dp(1f))
            canvas.drawRoundRect(rect, dp(5.5f), dp(5.5f), fillPaint)
            // Warm cream paper frame
            rect.set(gateL, gateT, gateR, gateB)
            canvas.drawRoundRect(rect, dp(4.5f), dp(4.5f), paperPaint)
            // Delicate inner paper highlight + archival crop marks at the 4 corners
            strokePaint.strokeWidth = dp(0.8f)
            strokePaint.color = 0x181d1a16
            canvas.drawRoundRect(rect, dp(4.5f), dp(4.5f), strokePaint)
            val cm = dp(6f)
            val cl = dp(7f)
            strokePaint.strokeWidth = dp(0.9f)
            strokePaint.color = 0x261d1a16
            fun crop(cx: Float, cy: Float, dx: Float, dy: Float) {
                canvas.drawLine(cx, cy, cx + dx * cl, cy, strokePaint)
                canvas.drawLine(cx, cy, cx, cy + dy * cl, strokePaint)
            }
            crop(gateL + cm, gateT + cm, 1f, 1f)
            crop(gateR - cm, gateT + cm, -1f, 1f)
            crop(gateL + cm, gateB - cm, 1f, -1f)
            crop(gateR - cm, gateB - cm, -1f, -1f)

            // 3. Authentic amber rebate edge markings (glowing soft orange-gold film imprint)
            val yTop = b.top + band - dp(6.0f)
            val yBot = b.bottom - band + dp(11.5f)

            fun drawImprint(text: String, tx: Float, ty: Float, align: Paint.Align) {
                printGlow.textAlign = align
                printGlow.color = 0x45ffaa2b
                canvas.drawText(text, tx, ty, printGlow)
                print.textAlign = align
                print.color = edgeAmber
                canvas.drawText(text, tx, ty, print)
            }

            // Top rebate: stock code left, subtle DX optical barcode center, frame number right
            drawImprint("PHOTO ALL  400", b.left + dp(16f), yTop, Paint.Align.LEFT)
            drawImprint("▸ %02dA".format(frameNo), b.right - dp(16f), yTop, Paint.Align.RIGHT)

            // Subtle miniature DX optical barcode ticks in the top rebate center
            val dxW = dp(2.2f)
            val dxGap = dp(1.5f)
            val dxTotal = dxBits.size * (dxW + dxGap)
            var dxX = b.exactCenterX() - dxTotal / 2f + dp(8f)
            val dxTop = yTop - dp(5.5f)
            val dxBot = yTop - dp(0.5f)
            for (bit in dxBits) {
                fillPaint.color = if (bit == 1) 0x88e8a035.toInt() else 0x24e8a035
                canvas.drawRoundRect(dxX, dxTop, dxX + dxW, dxBot, dp(0.6f), dp(0.6f), fillPaint)
                dxX += dxW + dxGap
            }

            // Bottom rebate: frame counter left, exposed film-frame progress cells right
            drawImprint("FRAME %02d / %02d".format(frameNo, frames), b.left + dp(16f), yBot, Paint.Align.LEFT)

            val n = frames.coerceAtMost(14)
            val tickW = dp(9.5f)
            val tickH = dp(6.0f)
            val tickGap = dp(3.5f)
            var tx = b.right - dp(16f) - n * (tickW + tickGap) + tickGap
            val ty = yBot - dp(6.4f)
            for (i in 1..n) {
                if (i <= frameNo) {
                    fillPaint.color = if (i == frameNo) 0xfff5b942.toInt() else 0xcce8a035.toInt()
                    canvas.drawRoundRect(tx, ty, tx + tickW, ty + tickH, dp(1.4f), dp(1.4f), fillPaint)
                } else {
                    fillPaint.color = 0x22e8a035
                    canvas.drawRoundRect(tx, ty, tx + tickW, ty + tickH, dp(1.4f), dp(1.4f), fillPaint)
                    strokePaint.strokeWidth = dp(0.75f)
                    strokePaint.color = 0x66e8a035
                    canvas.drawRoundRect(tx, ty, tx + tickW, ty + tickH, dp(1.4f), dp(1.4f), strokePaint)
                }
                tx += tickW + tickGap
            }
        }

        override fun getOutline(outline: Outline) {
            outline.setRoundRect(bounds, dp(11f))
            outline.alpha = 1f
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
