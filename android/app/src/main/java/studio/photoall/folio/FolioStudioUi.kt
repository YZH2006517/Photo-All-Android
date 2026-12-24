package studio.photoall.folio

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextPaint
import android.text.TextWatcher
import android.view.*
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.photoall.film.collage.Glassy
import org.photoall.film.collage.Glassy.dp
import org.photoall.film.collage.Glassy.lp
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Space
import org.photoall.film.ui.Style
import org.photoall.film.ui.hapticFeedback
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

internal fun Context.fSpace(step: Int) = (step * resources.displayMetrics.density + 0.5f).toInt()

internal object FolioPanelSpace {
    const val INSET = Space.L        // 16 dp
    const val ITEM = Space.S         //  8 dp
    const val SECTION_LEAD = Space.M // 12 dp
    const val HEADER_TOP = Space.M   // 12 dp
    const val HEADER_BOTTOM = 0      //  0 dp
    const val BOTTOM = Space.L       // 16 dp
}

internal const val FOLIO_MOTION = 460L
internal val FOLIO_EASE get() = PathInterpolator(0.32f, 0.72f, 0f, 1f)

/**
 * Smooth height-easing crossfade container (1:1 with original ZineStudioActivity's Eased).
 */
internal class FolioEased(c: Context) : FrameLayout(c) {
    private var current: View? = null
    private var shown = -1f
    private var goal = -1
    private var grow: ValueAnimator? = null
    private var endedAt = 0L
    private var animOnlyLayout = false
    private var contentDirty = true
    private var cachedWSpec = 0
    private var cachedHSpec = 0
    val moving get() = grow?.isRunning == true || SystemClock.uptimeMillis() - endedAt < 150

    private fun holder(v: View): View? {
        var w: View = v
        while (w.parent !== this) w = w.parent as? View ?: return null
        return w
    }

    override fun requestLayout() {
        if (!animOnlyLayout) contentDirty = true
        super.requestLayout()
    }

    private fun layoutForAnim() {
        animOnlyLayout = true
        super.requestLayout()
        animOnlyLayout = false
    }

    fun show(v: View?) {
        if (v === current && (v == null || v.visibility == VISIBLE)) return
        val old = current
        current = v
        if (old != null && old !== v) {
            old.animate().cancel()
            if (ValueAnimator.areAnimatorsEnabled() && old.visibility == VISIBLE) {
                old.animate().alpha(0f).withLayer().setStartDelay(0)
                    .setDuration(FOLIO_MOTION * 2 / 3).setInterpolator(FOLIO_EASE)
                    .withEndAction { if (current !== old) old.visibility = GONE }.start()
            } else old.visibility = GONE
        }
        if (v != null) {
            v.animate().cancel()
            if (v.visibility != VISIBLE && ValueAnimator.areAnimatorsEnabled()) {
                v.alpha = 0f; v.visibility = VISIBLE
                v.animate().alpha(1f).withLayer().setStartDelay(FOLIO_MOTION / 4)
                    .setDuration(FOLIO_MOTION * 3 / 4).setInterpolator(FOLIO_EASE).start()
            } else if (ValueAnimator.areAnimatorsEnabled()) {
                v.animate().alpha(1f).withLayer().setStartDelay(0)
                    .setDuration(FOLIO_MOTION / 2).setInterpolator(FOLIO_EASE).start()
            } else {
                v.visibility = VISIBLE; v.alpha = 1f
            }
        }
        contentDirty = true
        requestLayout()
    }

    override fun onMeasure(w: Int, h: Int) {
        if (grow?.isRunning == true && !contentDirty && w == cachedWSpec && h == cachedHSpec && measuredWidth > 0) {
            setMeasuredDimension(measuredWidth, shown.toInt().coerceAtLeast(0))
            return
        }
        super.onMeasure(w, h)
        cachedWSpec = w; cachedHSpec = h; contentDirty = false
        val c = current?.let { holder(it) }
        val natural = if (c == null || c.visibility == GONE) 0 else {
            val lp = c.layoutParams as MarginLayoutParams
            c.measuredHeight + lp.topMargin + lp.bottomMargin + paddingTop + paddingBottom
        }
        if (shown < 0f || !ValueAnimator.areAnimatorsEnabled() || !isLaidOut) {
            shown = natural.toFloat(); goal = natural
        } else if (natural != goal) {
            goal = natural
            grow?.cancel()
            grow = ValueAnimator.ofFloat(shown, natural.toFloat()).apply {
                duration = FOLIO_MOTION; interpolator = FOLIO_EASE
                addUpdateListener { shown = it.animatedValue as Float; layoutForAnim() }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) {
                        endedAt = SystemClock.uptimeMillis()
                        contentDirty = true
                        requestLayout()
                    }
                })
                start()
            }
        }
        setMeasuredDimension(measuredWidth, shown.toInt().coerceAtLeast(0))
    }
}

/**
 * Expanding/collapsing inline Liquid Glass panel capped at [share] of screen height
 * (1:1 with original ZineStudioActivity's Capped).
 */
internal class FolioCapped(c: Context, private val share: Float) : LinearLayout(c) {
    init { orientation = VERTICAL; clipChildren = true }
    private var shown = -1f
    private var goal = -1
    private var closing = false
    private var grow: ValueAnimator? = null
    private var endedAt = 0L
    private var animOnlyLayout = false
    private var contentDirty = true
    private var cachedWSpec = 0
    private var cachedHSpec = 0
    val moving get() = grow?.isRunning == true || SystemClock.uptimeMillis() - endedAt < 150

    private var gap = -1
    private var openness = 1f
        set(v) {
            field = v
            val lp = layoutParams as? MarginLayoutParams ?: return
            if (gap < 0) gap = lp.bottomMargin
            val m = (gap * v.coerceIn(0f, 1f)).toInt()
            if (lp.bottomMargin != m) { lp.bottomMargin = m; layoutParams = lp }
        }

    override fun requestLayout() {
        if (!animOnlyLayout) contentDirty = true
        super.requestLayout()
    }

    private fun to(h: Float, end: (() -> Unit)? = null) {
        grow?.cancel()
        val from = max(0f, shown)
        val opening = from == 0f && h > 0f
        val o0 = openness
        grow = ValueAnimator.ofFloat(from, h).apply {
            duration = FOLIO_MOTION; interpolator = FOLIO_EASE
            addUpdateListener {
                animOnlyLayout = true
                shown = it.animatedValue as Float
                if (closing) openness = if (from > 0f) o0 * shown / from else 0f
                else if (opening || o0 < 1f) openness = o0 + (1f - o0) * it.animatedFraction
                super@FolioCapped.requestLayout()
                animOnlyLayout = false
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) {
                    endedAt = SystemClock.uptimeMillis()
                    contentDirty = true
                    if (!cancelled) {
                        end?.invoke()
                        if (visibility == VISIBLE) requestLayout()
                    }
                }
            })
            start()
        }
    }

    fun open() {
        closing = false
        contentDirty = true
        if (visibility != VISIBLE) {
            val eased = ValueAnimator.areAnimatorsEnabled()
            shown = if (eased) 0f else -1f; goal = -1
            openness = if (eased) 0f else 1f
            visibility = VISIBLE
        } else {
            goal = -1; if (grow?.isRunning != true) openness = 1f
        }
        requestLayout()
    }

    fun close() {
        if (visibility != VISIBLE || closing) return
        if (!ValueAnimator.areAnimatorsEnabled() || shown <= 0f) { visibility = GONE; return }
        closing = true
        to(0f) { closing = false; visibility = GONE; shown = -1f; goal = -1; openness = 0f }
    }

    override fun onMeasure(w: Int, h: Int) {
        if (grow?.isRunning == true && !contentDirty && w == cachedWSpec && h == cachedHSpec && measuredWidth > 0) {
            setMeasuredDimension(measuredWidth, shown.toInt().coerceAtLeast(0))
            return
        }
        val most = (resources.displayMetrics.heightPixels * share).toInt()
        val room = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) most else minOf(most, MeasureSpec.getSize(h))
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST))
        cachedWSpec = w; cachedHSpec = h; contentDirty = false
        val natural = measuredHeight
        if (shown < 0f || !ValueAnimator.areAnimatorsEnabled()) { shown = natural.toFloat(); goal = natural; return }
        if (!closing && natural != goal) { goal = natural; to(natural.toFloat()) }
        setMeasuredDimension(measuredWidth, shown.toInt().coerceAtLeast(0))
    }
}

internal fun FolioSlider(
    context: Context,
    label: String,
    min: Float,
    max: Float,
    value: Float,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
): View = OneMoreGlass.LiquidSlider(context, label, min, max, value, format, onChange)

/**
 * Original ZineStudioActivity frosted Liquid Glass visual language & controls.
 */
internal object FolioUi {
    const val TEXT = 0xff0b0b0c.toInt()
    const val TEXT_2 = 0xff5a5a62.toInt()
    const val TEXT_3 = 0xff8a8a92.toInt()
    const val OBSIDIAN = 0xff171717.toInt()
    const val RED = 0xffdc2626.toInt()
    const val PANE = 0xf0f8f8fb.toInt()
    const val KEY = 0xe8ffffff.toInt()

    val PALETTE = intArrayOf(
        0xfff7f0de.toInt(), 0xffffffff.toInt(), 0xffe8dcc4.toInt(), 0xffc9a978.toInt(),
        0xffe9c6c0.toInt(), 0xffb8613f.toInt(), 0xff8a3b2a.toInt(), 0xffd9b44a.toInt(),
        0xff9bab8a.toInt(), 0xff5a6644.toInt(), 0xff2f5d62.toInt(), 0xffd6dbe8.toInt(),
        0xff33406a.toInt(), 0xff1f2a44.toInt(), 0xff3a3a3c.toInt(), 0xff111111.toInt(),
    )

    fun label(c: Context, s: String) = Glassy.text(c, s, 13f, TEXT_2, Glassy.semibold)

    fun glass(c: Context, tint: Int, radiusDp: Float): Drawable {
        val d = c.resources.displayMetrics.density
        val rad = radiusDp * d
        val midTint = (tint and 0x00ffffff) or (((tint ushr 24) - 8).coerceAtLeast(180) shl 24)
        return object : Drawable() {
            private val fillShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(tint, midTint, tint),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            private val rimShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0xe6ffffff.toInt(), 0x160a1428, 0x30fff4e8),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            private val shaderMatrix = Matrix()
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = fillShader }
            private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; shader = rimShader }
            private val r = RectF()
            private var lastH = -1f
            override fun draw(canvas: Canvas) {
                val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
                if (w <= 1f || h <= 1f) return
                if (h != lastH) {
                    lastH = h
                    shaderMatrix.setScale(1f, h)
                    fillShader.setLocalMatrix(shaderMatrix)
                    rimShader.setLocalMatrix(shaderMatrix)
                }
                val rr = minOf(rad, w * 0.5f, h * 0.5f)
                r.set(0.5f * d, 0.5f * d, w - 0.5f * d, h - 0.5f * d)
                canvas.drawRoundRect(r, rr, rr, fillP)
                canvas.drawRoundRect(r, rr, rr, rimP)
            }
            override fun setAlpha(alpha: Int) { fillP.alpha = alpha; rimP.alpha = alpha }
            override fun setColorFilter(cf: ColorFilter?) { fillP.colorFilter = cf; rimP.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
    }

    fun fill(c: Context, radiusDp: Float, color: Int = 0x100a1428) = GradientDrawable().apply {
        setColor(color); cornerRadius = radiusDp * c.resources.displayMetrics.density
    }

    fun field(c: Context, hint: String, value: String, lines: Int = 1, onChange: (String) -> Unit) = EditText(c).apply {
        val d = c.resources.displayMetrics.density
        setText(value); this.hint = hint
        setTextColor(TEXT); setHintTextColor(TEXT_3); textSize = 15f
        background = GradientDrawable().apply {
            setColor(0x0d0a1428); cornerRadius = 14f * d
            setStroke((1f * d).toInt().coerceAtLeast(1), 0x180a1428)
        }
        setPadding(c.fSpace(Space.M), c.fSpace(Space.M), c.fSpace(Space.M), c.fSpace(Space.M))
        inputType = if (lines > 1) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_CLASS_TEXT
        maxLines = lines
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun afterTextChanged(e: Editable?) { onChange(e?.toString() ?: "") }
        })
    }

    fun scroller(c: Context, edgeInset: Int = FolioPanelSpace.INSET, fill: LinearLayout.() -> Unit) = HorizontalScrollView(c).apply {
        isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(c.fSpace(Space.M))
        val pad = c.fSpace(edgeInset)
        setPadding(pad, 0, pad, 0)
        addView(Glassy.row(c) { clipChildren = false; fill() })
    }

    class Tile(
        context: Context,
        private val label: String,
        private val chosen: Boolean,
        private val wellW: Float,
        private val wellH: Float,
        private val art: (Canvas, RectF) -> Unit,
    ) : View(context) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val well = RectF()
        private val ringRect = RectF()
        private val clipPath = Path()
        private var pathBuilt = false
        init { Style.pressable(this) }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(((wellW + 10) * d).toInt(), ((wellH + 28) * d).toInt())

        override fun onDraw(c: Canvas) {
            val r = 12 * d
            if (!pathBuilt) {
                well.set(5 * d, 5 * d, (5 + wellW) * d, (5 + wellH) * d)
                ringRect.set(well.left - 2.2f * d, well.top - 2.2f * d, well.right + 2.2f * d, well.bottom + 2.2f * d)
                clipPath.reset()
                clipPath.addRoundRect(well, r, r, Path.Direction.CW)
                pathBuilt = true
            }
            p.style = Paint.Style.FILL; p.color = 0x16000000
            c.drawRoundRect(well.left, well.top + 2 * d, well.right, well.bottom + 2 * d, r, r, p)
            c.save(); c.clipPath(clipPath)
            p.color = 0xffeaecef.toInt(); c.drawRect(well, p)
            art(c, well)
            c.restore()
            p.style = Paint.Style.STROKE
            if (chosen) {
                p.strokeWidth = 2.2f * d; p.color = OBSIDIAN
                c.drawRoundRect(ringRect, r + 2 * d, r + 2 * d, p)
            } else {
                p.strokeWidth = 1f * d; p.color = 0x1a0a1428
                c.drawRoundRect(well, r, r, p)
            }
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.textSize = 11 * resources.displayMetrics.scaledDensity
            p.typeface = if (chosen) Glassy.bold else Glassy.regular
            p.color = if (chosen) TEXT else TEXT_2
            val shown = if (label.length > 6) label.take(5) + "…" else label
            c.drawText(shown, width / 2f, well.bottom + 17 * d, p)
        }
    }

    class Well(context: Context, private val color: Int, private val chosen: Boolean) : View(context) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { Style.pressable(this) }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(width, height) / 2f - 3.5f * d
            p.style = Paint.Style.FILL; p.color = color; c.drawCircle(cx, cy, if (chosen) r - 3 * d else r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d; p.color = 0x240a1428
            c.drawCircle(cx, cy, if (chosen) r - 3 * d else r, p)
            if (chosen) { p.strokeWidth = 2.2f * d; p.color = OBSIDIAN; c.drawCircle(cx, cy, r + 1.2f * d, p) }
        }
    }

    fun colors(c: Context, value: BookColor?, fallback: Int, onPick: (BookColor?) -> Unit) = scroller(c) {
        addView(Well(c, fallback, value == null).apply {
            contentDescription = "默认"
            setOnClickListener { Haptics.tick(this); onPick(null) }
        }, lp(dp(c, 36f), dp(c, 36f)))
        addView(Glassy.text(c, "默认", 11f, TEXT_2), lp(-2, -2) { marginEnd = c.fSpace(Space.M) })
        for (color in PALETTE) addView(Well(c, color, value?.argb == color).apply {
            setOnClickListener { Haptics.tick(this); onPick(BookColor(color)) }
        }, lp(dp(c, 36f), dp(c, 36f)))
    }

    fun chip(c: Context, s: String, danger: Boolean = false, on: Boolean = false, onClick: () -> Unit) = Glassy.text(
        c, s, 13f,
        if (danger) RED else if (on) 0xffffffff.toInt() else TEXT,
        Glassy.semibold,
    ).apply {
        gravity = Gravity.CENTER
        background = when {
            danger -> fill(c, 999f, 0x18dc2626)
            on -> GradientDrawable().apply { setColor(OBSIDIAN); cornerRadius = 999f }
            else -> fill(c, 999f, 0x0f0a1428)
        }
        setPadding(c.fSpace(Space.M), c.fSpace(Space.S), c.fSpace(Space.M), c.fSpace(Space.S))
        Style.pressable(this)
        setOnClickListener { Haptics.tick(this); onClick() }
    }

    /** Crisp graphic miniature of one of the 44 FolioEdition preset templates (instant, zero main-thread bitmap decode). */
    fun editionArt(e: FolioEdition): (Canvas, RectF) -> Unit = { cv, r ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val bg = e.colors.getOrElse(0) { e.paper }
        val ink = e.colors.getOrElse(1) { 0xff222222.toInt() }
        val accent = e.colors.getOrElse(2) { ink }
        p.color = bg; cv.drawRect(r, p)
        val m = r.width() * 0.13f
        // Framed photo area
        p.color = (ink and 0x00ffffff) or (0x26 shl 24)
        val photo = RectF(r.left + m, r.top + m * 1.1f, r.right - m, r.bottom - r.height() * 0.28f)
        cv.drawRect(photo, p)
        // Accent bar
        p.color = accent
        cv.drawRect(photo.right - r.width() * 0.05f, photo.bottom - r.height() * 0.16f, photo.right + r.width() * 0.03f, photo.bottom - r.height() * 0.05f, p)
        // Border frame line
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = (ink and 0x00ffffff) or (0x55 shl 24)
        cv.drawRect(photo, p)
        // Title bars at bottom
        p.style = Paint.Style.FILL; p.color = (ink and 0x00ffffff) or (0xaa shl 24)
        val y = r.bottom - r.height() * 0.15f
        cv.drawRoundRect(r.centerX() - r.width() * 0.24f, y - 2f, r.centerX() + r.width() * 0.24f, y + 2f, 2f, 2f, p)
        p.color = (ink and 0x00ffffff) or (0x55 shl 24)
        cv.drawRoundRect(r.centerX() - r.width() * 0.15f, y + 6f, r.centerX() + r.width() * 0.15f, y + 8.5f, 2f, 2f, p)
    }

    fun templateArt(t: BookTemplate): (Canvas, RectF) -> Unit = { cv, r ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = t.style.paper; cv.drawRect(r, p)
        val m = r.width() * 0.08f
        val area = RectF(r.left + m, r.top + m, r.right - m, r.bottom - r.height() * 0.24f)
        val sample = if (t == BookTemplate.STREET) 1 else 0
        for ((i, f) in t.layout(sample).frames(t.rhythm[sample], area, r.width() * 0.035f).withIndex()) {
            val tint = if (t.cover == t.style.paper) t.style.ink else t.cover
            p.color = if (i % 2 == 0) (tint and 0x00ffffff) or (0x8c shl 24) else (t.style.ink and 0x00ffffff) or (0x6e shl 24)
            cv.drawRect(f, p)
        }
        p.color = (t.style.ink and 0x00ffffff) or (0x6e shl 24)
        val y = r.bottom - r.height() * 0.11f
        cv.drawRoundRect(r.left + m, y - 1.5f, r.left + m + r.width() * 0.3f, y + 1.5f, 2f, 2f, p)
    }
}

/**
 * Original PageShelf: ＋ 新建, cover, then pages with long-press drag reorder & drag-up-to-delete!
 */
internal class FolioPageShelf(
    context: Context,
    private val count: Int,
    selected: Int,
    private val thumb: (Int) -> Bitmap?,
    private val onTap: (Int) -> Unit,
    private val onAdd: () -> Unit,
    private val onMove: (Int, Int) -> Unit,
    private val onDelete: (Int) -> Unit,
    private val onDragBin: ((liftedPage: Int, overBin: Boolean) -> Unit)? = null,
) : View(context) {
    private val d = resources.displayMetrics.density
    private val tw = 52 * d; private val th = tw / BookArt.RATIO
    private val gap = context.fSpace(Space.S).toFloat()
    private val topPad = context.fSpace(Space.XS).toFloat()
    private val label = context.fSpace(Space.L) + 4 * d
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11 * resources.displayMetrics.scaledDensity; textAlign = Paint.Align.CENTER
    }
    private val slots get() = count + 2

    var selected = selected
        set(v) { if (v == field) return; field = v; invalidate(); scrollToSelected() }

    private val shownX = HashMap<Int, Float>()
    private var ringX = -1f
    private var lastFrame = 0L
    private var step = 1f

    private fun ease(now: Float?, goal: Float): Float {
        if (now == null) return goal
        val next = now + (goal - now) * step
        if (abs(goal - next) < 0.5f) return goal
        postInvalidateOnAnimation(); return next
    }

    private fun scrollToSelected() {
        val sv = parent as? HorizontalScrollView ?: return
        val x = x(selected + 1).toInt()
        if (x < sv.scrollX || x + tw > sv.scrollX + sv.width) sv.smoothScrollTo((x - sv.width / 2 + tw / 2).toInt().coerceAtLeast(0), 0)
    }

    private var lifted = -1
    private var at = -1
    private var fingerX = 0f; private var fingerY = 0f
    private var overBin = false
    private var downX = 0f; private var downY = 0f; private var downSlot = -1; private var moved = false
    private val lift = Runnable {
        val page = downSlot - 1
        if (page < 1) return@Runnable
        lifted = page; at = page; overBin = false
        hapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        onDragBin?.invoke(lifted, false)
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((slots * tw + (slots - 1) * gap).toInt() + 2, (topPad + th + label).toInt())

    private fun x(slot: Int) = slot * (tw + gap)
    private fun slotAt(x: Float) = ((x + gap / 2) / (tw + gap)).toInt().coerceIn(0, slots - 1)

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFrame = now
        step = 1f - exp(-dt / 0.085f)
        val add = RectF(x(0), topPad, x(0) + tw, topPad + th)
        p.color = 0x120a1428; c.drawRoundRect(add, 6 * d, 6 * d, p)
        text.color = FolioUi.TEXT; text.typeface = Glassy.regular; text.textSize = 22 * resources.displayMetrics.scaledDensity
        c.drawText("＋", add.centerX(), add.centerY() - (text.ascent() + text.descent()) / 2, text)
        text.textSize = 11 * resources.displayMetrics.scaledDensity
        caption(c, "新建", add, false)
        tile(c, 0, 1)
        val order = (1..count).filter { it != lifted }.toMutableList()
        if (lifted > 0) order.add((at - 1).coerceIn(0, order.size), -1)
        for ((k, page) in order.withIndex()) if (page > 0) tile(c, page, k + 2)
        if (lifted > 0) {
            val r = RectF(fingerX - tw / 2, fingerY - th / 2, fingerX + tw / 2, fingerY + th / 2)
            c.save(); c.scale(1.08f, 1.08f, r.centerX(), r.centerY())
            p.color = 0xff000000.toInt(); p.setShadowLayer(10 * d, 0f, 6 * d, 0x40000000)
            c.drawRoundRect(r, 6 * d, 6 * d, p); p.clearShadowLayer()
            picture(c, lifted, r, true)
            c.restore()
        }
    }

    private fun tile(c: Canvas, page: Int, slot: Int) {
        val left = ease(shownX[page], x(slot)).also { shownX[page] = it }
        val r = RectF(left, topPad, left + tw, topPad + th)
        picture(c, page, r, false)
        caption(c, if (page == 0) "封面" else "$page", r, page == selected)
        if (page == selected && lifted < 0) {
            ringX = ease(ringX.takeIf { it >= 0f }, left)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = FolioUi.OBSIDIAN
            c.drawRoundRect(RectF(ringX, topPad, ringX + tw, topPad + th).apply { inset(d, d) }, 6 * d, 6 * d, p)
            p.style = Paint.Style.FILL
        }
    }

    private fun picture(c: Canvas, page: Int, r: RectF, ring: Boolean) {
        c.save(); c.clipPath(Path().apply { addRoundRect(r, 6 * d, 6 * d, Path.Direction.CW) })
        val bmp = thumb(page)
        if (bmp != null) { p.alpha = 255; c.drawBitmap(bmp, null, r, p) } else { p.color = 0x160a1428; c.drawRect(r, p) }
        c.restore()
        if (ring) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = FolioUi.OBSIDIAN
            c.drawRoundRect(RectF(r).apply { inset(d, d) }, 6 * d, 6 * d, p); p.style = Paint.Style.FILL
        }
    }

    private fun caption(c: Canvas, s: String, r: RectF, on: Boolean) {
        text.color = if (on) FolioUi.TEXT else FolioUi.TEXT_2; text.typeface = if (on) Glassy.bold else Glassy.regular
        c.drawText(s, r.centerX(), r.bottom + label - 5 * d, text)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; moved = false
                downSlot = slotAt(e.x)
                if (downSlot >= 2) postDelayed(lift, 380)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (lifted < 0) {
                    if (abs(e.x - downX) > 8 * d || abs(e.y - downY) > 8 * d) { moved = true; removeCallbacks(lift) }
                    return true
                }
                fingerX = e.x; fingerY = e.y
                val nowOver = e.y < -6 * d
                if (nowOver != overBin) {
                    overBin = nowOver
                    onDragBin?.invoke(lifted, overBin)
                    if (overBin) Haptics.tick(this)
                }
                at = (slotAt(e.x) - 1).coerceIn(1, count)
                (parent as? HorizontalScrollView)?.let { sv ->
                    val local = e.x - sv.scrollX
                    if (local < tw * 0.6f) sv.scrollBy(-(8 * d).toInt(), 0) else if (local > sv.width - tw * 0.6f) sv.scrollBy((8 * d).toInt(), 0)
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(lift)
                val page = lifted; val del = overBin
                lifted = -1; overBin = false
                if (page > 0) onDragBin?.invoke(-1, false)
                invalidate()
                if (page > 0) {
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        if (del) onDelete(page) else if (at != page) onMove(page, at)
                    }
                } else if (!moved && e.actionMasked == MotionEvent.ACTION_UP && downSlot >= 0) {
                    if (downSlot == 0) onAdd() else onTap(downSlot - 1)
                }
                return true
            }
        }
        return true
    }
}
