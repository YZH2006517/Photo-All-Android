package org.photoall.film.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import kotlin.math.min

/**
 * 经典's real-time refractive liquid glass — pure Android 13+ AGSL [RuntimeShader] + [RenderNode]
 * implementation (zero external dependency, zero native blur `.so`). A key or pane sits inside a
 * [Glass] container that samples [Ground] (or a scrolling [sampleFrom] source), refracts it along
 * a rounded bevel with subtle chromatic dispersion, lights its rim, and swells under the finger.
 *
 * The glass samples [Ground] or the registered source only, never the window itself: glass
 * sampling a tree that holds other glass makes a recursive draw loop.
 */
object LiquidKeys {
    /** On this phone (Android 13+: AGSL lens shader + RenderNode compositing). */
    val able get() = Build.VERSION.SDK_INT >= 33

    /**
     * The ground under an activity's whole screen, as its own view (first in the content): the
     * window's ground, then the screen root's own fill. Drawn again when either changes.
     */
    class Ground(context: Context) : View(context) {
        val glasses: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())
        private val seen = arrayOfNulls<Any>(4)
        private var seenW = -1
        private var seenH = -1
        private val watch = ViewTreeObserver.OnPreDrawListener {
            // what the ground is drawn from (compared by identity, nothing made each frame)
            val bg = window()?.decorView?.background
            val img = (bg as? Style.Ambient)?.image()
            val fill = rootFill()
            val amb = Style.ambient
            if (seen[0] !== bg || seen[1] !== img || seen[2] !== fill || seen[3] !== amb || seenW != width || seenH != height) {
                seen[0] = bg; seen[1] = img; seen[2] = fill; seen[3] = amb; seenW = width; seenH = height
                invalidate(); glasses.forEach { it.invalidate() }
            }
            true
        }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        private fun window() = (context as? Activity)?.window
        private fun rootFill(): android.graphics.drawable.Drawable? {
            val content = parent as? ViewGroup ?: return null
            for (i in 0 until content.childCount) content.getChildAt(i).let { if (it !is Ground) return it.background }
            return null
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnPreDrawListener(watch) }
        override fun onDetachedFromWindow() { viewTreeObserver.removeOnPreDrawListener(watch); super.onDetachedFromWindow() }

        override fun onDraw(canvas: Canvas) {
            val at = IntArray(2); getLocationInWindow(at)
            window()?.decorView?.background?.let { bg ->
                canvas.save(); canvas.translate(-at[0].toFloat(), -at[1].toFloat()); bg.draw(canvas); canvas.restore()
            }
            rootFill()?.let { fill ->
                val old = android.graphics.Rect(fill.bounds)
                fill.setBounds(0, 0, width, height); fill.draw(canvas); fill.bounds = old
            }
        }
    }

    /**
     * A sheet's ground (a window of its own, over the blurred screen): its panel's own fill,
     * drawn where the panel is, as it slides in. First in the sheet's content, beside the panel,
     * so the glass in the panel never samples its own tree.
     */
    class PaneGround(context: Context, private val pane: View) : View(context) {
        val glasses: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())
        private var seenX = Float.NaN
        private var seenY = Float.NaN
        private var seenBg: Any? = null
        private val watch = ViewTreeObserver.OnPreDrawListener {
            val x = pane.left + pane.translationX; val y = pane.top + pane.translationY
            if (x != seenX || y != seenY || pane.background !== seenBg) {
                seenX = x; seenY = y; seenBg = pane.background
                invalidate(); glasses.forEach { it.invalidate() }
            }
            true
        }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        // no size of its own: the sheet keeps the panel's
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            fun of(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
            setMeasuredDimension(of(widthMeasureSpec), of(heightMeasureSpec))
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnPreDrawListener(watch) }
        override fun onDetachedFromWindow() { viewTreeObserver.removeOnPreDrawListener(watch); super.onDetachedFromWindow() }

        override fun onDraw(canvas: Canvas) {
            val bg = pane.background ?: return
            canvas.save()
            canvas.translate(pane.left + pane.translationX - left, pane.top + pane.translationY - top)
            val old = android.graphics.Rect(bg.bounds)
            bg.setBounds(0, 0, pane.width, pane.height); bg.draw(canvas); bg.bounds = old
            canvas.restore()
        }
    }

    /** The ground of the sheet [view] is in, made the first time; null when it has none to make. */
    private fun paneGround(view: View): PaneGround? {
        val content = view.rootView.findViewById<ViewGroup>(android.R.id.content) ?: return null
        (content.getChildAt(0) as? PaneGround)?.let { return it }
        val pane = content.getChildAt(0) ?: return null
        if (pane.background == null) return null
        return PaneGround(view.context, pane).also { content.addView(it, 0, FrameLayout.LayoutParams(-1, -1)) }
    }

    /**
     * Glass inside a container bends what is under it on the screen ([sampleFrom]'s source: the
     * album's photos scrolling under its header), not only the screen's ground; its rims split
     * the colours (dispersion), as Apple's glass over moving content.
     */
    private val sources = java.util.WeakHashMap<View, java.lang.ref.WeakReference<View>>()
    private val sourceTints = java.util.WeakHashMap<View, Int>()

    /** [tint]: the shade over what it bends (a bright source wants more, for white words). */
    fun sampleFrom(container: View, source: View, tint: Int = CLEAR_TINT) {
        sources[container] = java.lang.ref.WeakReference(source)
        sourceTints[container] = tint
    }

    /** Views whose glass is see-through: no frosting, only the bend at its edges. */
    private val seeThrough = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())

    /** [view]'s glass (now or once wrapped) see-through: what is under it sharp, not frosted. */
    fun seeThrough(view: View) {
        seeThrough += view
        (view.parent as? Glass)?.enableBackdropBlur = false
    }

    /**
     * Views whose glass (all inside them) stays drawn ([Style.Glass]'s own), never the library's:
     * glass over them reading them (the library hides its other glass while it reads) sees them whole.
     */
    private val keepDrawn = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())

    fun keepDrawn(view: View) { keepDrawn += view }

    /** Over moving photos: frosted clear glass with crisp readability over vivid scenes. */
    private const val CLEAR_TINT = 0x44000000

    private fun tintFor(view: View, tint: Int): Int {
        if (tint ushr 24 >= 0x40 || sourceFor(view) == null) return tint
        var p: Any? = view.parent
        while (p is View) { sourceTints[p]?.let { return it }; p = p.parent }
        return CLEAR_TINT
    }

    private fun sourceFor(view: View): View? {
        var p: Any? = view.parent
        while (p is View) {
            sources[p]?.get()?.let { return it.takeUnless { src -> holds(src, view) } }
            p = p.parent
        }
        return null
    }

    /** [outer] holds [view] (a glass sampling it would draw itself, round and round). */
    private fun holds(outer: View, view: View): Boolean {
        var p: Any? = view.parent
        while (p != null) { if (p === outer) return true; p = (p as? android.view.ViewParent)?.parent }
        return false
    }

    /** Every glass inside [v] drawn again (what is under it moved without a scroll of its own). */
    fun refresh(v: View) {
        if (v is Glass) v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) refresh(v.getChildAt(i))
    }

    /**
     * Freeze or thaw live backdrop re-sampling on every [Glass] inside [v].
     * While frozen (e.g. during high-speed gallery fling), each glass blits its cached GPU
     * [android.graphics.RenderNode] in <0.05ms instead of synchronously drawing the scrolling
     * grid on the UI thread for every button/chip; thawing snaps live refraction crisp immediately.
     */
    fun setFrozen(v: View, frozen: Boolean) {
        if (v is Glass) v.setBackdropFrozen(frozen)
        if (v is ViewGroup) for (i in 0 until v.childCount) setFrozen(v.getChildAt(i), frozen)
    }

    /** The screen's [Ground], made the first time. */
    fun ground(activity: Activity): Ground? {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
        (content.getChildAt(0) as? Ground)?.let { return it }
        return Ground(activity).also { content.addView(it, 0, FrameLayout.LayoutParams(-1, -1)) }
    }

    /** Pure AGSL refractive liquid-glass container around a key or pane (API 33+). */
    class Glass(context: Context) : FrameLayout(context) {
        var cornerRadius: Float = 999f
            set(value) { if (field != value) { field = value; invalidate() } }
        var glassTint: Int = 0
            set(value) { if (field != value) { field = value; invalidate() } }
        var backdropSource: View? = null
            set(value) { if (field !== value) { field = value; invalidate() } }
        var enableBackdropBlur: Boolean = true
            set(value) { if (field != value) { field = value; invalidate() } }
        var enableChromaticDispersion: Boolean = false
            set(value) { if (field != value) { field = value; invalidate() } }
        var enableChromaticAberration: Boolean = false
            set(value) { if (field != value) { field = value; invalidate() } }
        var enableShadow: Boolean = true
            set(value) { if (field != value) { field = value; invalidate() } }
        var bevelWidth: Float = 14f * resources.displayMetrics.density
            set(value) { if (field != value) { field = value; invalidate() } }
        var pressScale: Float = 1.06f
        var enablePressEffect: Boolean = true

        private var backdropFrozen = false
        private val frozenNode: RenderNode? =
            if (Build.VERSION.SDK_INT >= 31) RenderNode("LiquidKeysGlass").apply {
                setUseCompositingLayer(true, null)
                setClipToBounds(false)
            } else null
        private var frozenW = -1
        private var frozenH = -1

        private val sampleNode: RenderNode? =
            if (Build.VERSION.SDK_INT >= 33) RenderNode("LiquidKeysBackdrop") else null
        private val shader: RuntimeShader? =
            if (Build.VERSION.SDK_INT >= 33) RuntimeShader(GLASS_SKSL) else null
        private val clipPath = Path()
        private val rectF = RectF()
        private val shadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val selfLoc = IntArray(2)
        private val srcLoc = IntArray(2)
        private var pressed = false

        init {
            setWillNotDraw(false)
        }

        fun setBackdropFrozen(frozen: Boolean) {
            if (backdropFrozen == frozen) return
            backdropFrozen = frozen
            if (!frozen) {
                frozenNode?.discardDisplayList()
                super.invalidate()
            }
        }

        override fun invalidate() {
            if (backdropFrozen && frozenNode?.hasDisplayList() == true) return
            super.invalidate()
        }

        override fun postInvalidate() {
            if (backdropFrozen && frozenNode?.hasDisplayList() == true) return
            super.postInvalidate()
        }

        @RequiresApi(33)
        private fun drawAgslGlass(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 1f || h <= 1f) return
            val r = min(cornerRadius, min(w, h) * 0.5f)
            val d = resources.displayMetrics.density

            if (enableShadow) {
                rectF.set(0f, 1.5f * d, w, h + 1.5f * d)
                shadowPaint.color = 0x18000000
                shadowPaint.setShadowLayer(6f * d, 0f, 2f * d, 0x22000000)
                canvas.drawRoundRect(rectF, r, r, shadowPaint)
                shadowPaint.clearShadowLayer()
            }

            val src = backdropSource
            val node = sampleNode
            val sh = shader
            if (src != null && src.isAttachedToWindow && src.width > 0 && src.height > 0 && node != null && sh != null && canvas.isHardwareAccelerated && !samplingBackdrop) {
                samplingBackdrop = true
                try {
                    val margin = (bevelWidth * 0.85f).toInt().coerceIn(8, 64)
                    val bw = width + margin * 2
                    val bh = height + margin * 2
                    getLocationInWindow(selfLoc)
                    src.getLocationInWindow(srcLoc)
                    val dx = (srcLoc[0] - selfLoc[0] + margin - src.scrollX).toFloat()
                    val dy = (srcLoc[1] - selfLoc[1] + margin - src.scrollY).toFloat()

                    node.setPosition(0, 0, bw, bh)
                    val rec = node.beginRecording(bw, bh)
                    rec.translate(dx, dy)
                    src.draw(rec)
                    node.endRecording()

                    val disp = if (enableChromaticDispersion || enableChromaticAberration) 0.14f else 0.05f
                    val tintA = Color.alpha(glassTint) / 255f
                    val tintR = Color.red(glassTint) / 255f
                    val tintG = Color.green(glassTint) / 255f
                    val tintB = Color.blue(glassTint) / 255f

                    sh.setFloatUniform("uBox", margin.toFloat(), margin.toFloat(), margin + w, margin + h)
                    sh.setFloatUniform("uRadius", r)
                    sh.setFloatUniform("uBevel", bevelWidth.coerceIn(4f, min(w, h) * 0.5f))
                    sh.setFloatUniform("uBend", (bevelWidth * 0.55f).coerceIn(3f, 22f * d))
                    sh.setFloatUniform("uSplit", disp)
                    sh.setFloatUniform("uTint", tintR, tintG, tintB, tintA)
                    sh.setFloatUniform("uDensity", d)

                    val refract = RenderEffect.createRuntimeShaderEffect(sh, "content")
                    val effect = if (enableBackdropBlur) {
                        val blurPx = (10f * d).coerceIn(4f, 28f)
                        RenderEffect.createChainEffect(refract, RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
                    } else refract
                    node.setRenderEffect(effect)

                    val save = canvas.save()
                    rectF.set(0f, 0f, w, h)
                    clipPath.rewind()
                    clipPath.addRoundRect(rectF, r, r, Path.Direction.CW)
                    canvas.clipPath(clipPath)
                    canvas.translate(-margin.toFloat(), -margin.toFloat())
                    canvas.drawRenderNode(node)
                    canvas.restoreToCount(save)
                    return
                } finally {
                    samplingBackdrop = false
                }
            }

            // Fallback solid glass if software canvas or source unavailable
            rectF.set(0f, 0f, w, h)
            shadowPaint.color = if (Color.alpha(glassTint) > 0) glassTint else 0x26FFFFFF
            canvas.drawRoundRect(rectF, r, r, shadowPaint)
        }

        override fun draw(canvas: Canvas) {
            val node = frozenNode
            if (backdropFrozen && node != null && Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated && width > 0 && height > 0 && alpha >= 0.9f) {
                if (!node.hasDisplayList() || frozenW != width || frozenH != height) {
                    node.setPosition(0, 0, width, height)
                    val rec = node.beginRecording(width, height)
                    drawInner(rec)
                    node.endRecording()
                    frozenW = width
                    frozenH = height
                }
                canvas.drawRenderNode(node)
                return
            }
            drawInner(canvas)
        }

        private fun drawInner(canvas: Canvas) {
            if (Build.VERSION.SDK_INT >= 33) drawAgslGlass(canvas)
            super.draw(canvas)
        }

        private val follow = ViewTreeObserver.OnPreDrawListener {
            val inner = getChildAt(0)
            if (inner != null) {
                if (visibility != inner.visibility) visibility = inner.visibility
                // the pane's own moves (a swipe, a fade) carry the glass with it
                if (translationX != inner.translationX) translationX = inner.translationX
                if (translationY != inner.translationY) translationY = inner.translationY
                if (alpha != inner.alpha) alpha = inner.alpha
            }
            true
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnPreDrawListener(follow) }
        override fun onDetachedFromWindow() {
            backdropFrozen = false
            frozenNode?.discardDisplayList()
            sampleNode?.discardDisplayList()
            viewTreeObserver.removeOnPreDrawListener(follow)
            super.onDetachedFromWindow()
        }

        // the glass carries the pane's move: the pane itself is drawn where the glass is
        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
            if (child.translationX == 0f && child.translationY == 0f) return super.drawChild(canvas, child, drawingTime)
            val save = canvas.save()
            canvas.translate(-child.translationX, -child.translationY)
            val drawn = super.drawChild(canvas, child, drawingTime)
            canvas.restoreToCount(save)
            return drawn
        }

        // the key keeps its own taps (and its own touch handling); the glass only feels them:
        // its subtle swell under the finger
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (enablePressEffect) {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> if (!pressed) {
                        pressed = true
                        animate().scaleX(pressScale).scaleY(pressScale).setDuration(110).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pressed) {
                        pressed = false
                        animate().scaleX(1f).scaleY(1f).setDuration(180).start()
                    }
                }
            }
            return super.dispatchTouchEvent(e)
        }

        override fun onTouchEvent(e: MotionEvent) = false

        /** The key's or pane's own background, given back when it leaves (a new layout). */
        var saved: android.graphics.drawable.Drawable? = null

        override fun onViewRemoved(child: View?) {
            super.onViewRemoved(child)
            // leaving for a new holder: its own look back, so it shows (and is wrapped again there)
            if (child != null) {
                if (child.background == null) child.background = saved
                (child.background as? Skin.Shutter)?.bare = false
            }
            // its key went elsewhere: nothing to hold
            if (childCount == 0) post { if (childCount == 0) (parent as? ViewGroup)?.removeView(this) }
        }
    }

    private var samplingBackdrop = false

    private const val GLASS_SKSL = """
uniform shader content;
uniform float4 uBox;
uniform float uRadius;
uniform float uBevel;
uniform float uBend;
uniform float uSplit;
uniform float4 uTint;
uniform float uDensity;

half4 main(float2 coord) {
    float2 center = 0.5 * (uBox.xy + uBox.zw);
    float2 halfSize = 0.5 * (uBox.zw - uBox.xy);
    float2 p = coord - center;
    float r = min(uRadius, min(halfSize.x, halfSize.y));
    float2 q = abs(p) - (halfSize - float2(r));
    float sd = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;

    float depth = clamp(-sd / max(uBevel, 1.0), 0.0, 1.0);
    float2 grad = q.x > 0.0 || q.y > 0.0
        ? normalize(max(q, 0.0001)) * sign(p)
        : (q.x > q.y ? float2(sign(p.x), 0.0) : float2(0.0, sign(p.y)));
    float curve = 1.0 - sqrt(max(0.0, (2.0 - depth) * depth));
    float2 shift = -grad * (uBend * curve);

    float2 sR = shift * (1.0 + uSplit);
    float2 sB = shift * (1.0 - uSplit);
    half4 cR = content.eval(coord + sR);
    half4 cG = content.eval(coord + shift);
    half4 cB = content.eval(coord + sB);
    half3 rgb = half3(cR.r, cG.g, cB.b);

    // Subtle glass tint
    rgb = mix(rgb, half3(uTint.rgb), half(uTint.a));

    // Specular rim caustics (brighter at top-left edge, soft bounce at bottom-right)
    float rim = smoothstep(2.4 * uDensity, 0.0, -sd);
    float lightDir = clamp(-0.65 * grad.x - 0.76 * grad.y, 0.0, 1.0);
    float bounceDir = clamp(0.55 * grad.x + 0.83 * grad.y, 0.0, 1.0);
    float spec = rim * (0.34 * lightDir + 0.14 * bounceDir + 0.08);
    rgb = clamp(rgb + half3(spec), half3(0.0), half3(1.0));
    return half4(rgb, 1.0);
}
"""

    private fun activityOf(context: Context): Activity? {
        var c: Context? = context
        while (c is android.content.ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    /**
     * Wraps [view] in glass (once): a key ([pane] false: round, swells when pressed) or a pane
     * (its corner [radius] px, its [tint]). False when this phone or screen can't (the caller
     * keeps its own glass).
     */
    fun wrap(view: View, pane: Boolean = false, radius: Float = 999f, tint: Int = 0): Boolean {
        if (!able) return false
        val activity = activityOf(view.context) ?: return false
        // the activity's own screen on its ground; a sheet (a window of its own) on its panel's
        val own = view.rootView === activity.window.decorView
        fun groundNow(): View? = if (own) ground(activity) else paneGround(view)
        fun hold(gr: View, g: View) { (gr as? Ground)?.glasses?.add(g); (gr as? PaneGround)?.glasses?.add(g) }
        (view.parent as? Glass)?.let { g ->
            g.cornerRadius = radius; g.glassTint = tintFor(view, tint)
            val gr = groundNow()
            val src = sourceFor(view) ?: gr
            if (src != null && g.backdropSource !== src) { g.backdropSource = src; gr?.let { hold(it, g) } }
            return true
        }
        val holder = view.parent as? ViewGroup ?: return false
        val ground = groundNow() ?: return false
        if (holder === ground.parent) return false // a screen's root: the ground's own
        val d = view.resources.displayMetrics.density
        val glass = runCatching { Glass(view.context) }.getOrNull() ?: return false
        val at = holder.indexOfChild(view)
        val lp = view.layoutParams
        // what it bends, and its tint, while it is still in its place on the screen
        val src = sourceFor(view)
        val tinted = tintFor(view, tint)
        // a holder that animates its changes keeps a removed view as its own until the
        // animation ends: the move goes without it
        val transition = holder.layoutTransition
        holder.layoutTransition = null
        holder.removeView(view)
        if (view.parent != null) { holder.layoutTransition = transition; return false }
        glass.apply {
            layoutParams = lp
            id = View.generateViewId()
            cornerRadius = radius
            backdropSource = src ?: ground
            // clear glass over moving content: no drop shadow of its own (drawn 12 px under it, it
            // was cut off by the holder and read as the key's bottom clipped)
            if (src != null) { enableChromaticDispersion = true; enableChromaticAberration = true; enableShadow = false }
            bevelWidth = (if (pane) 18f else 14f) * d
            glassTint = tinted
            pressScale = 1.06f
            enablePressEffect = !pane
            if (view in seeThrough) enableBackdropBlur = false
            visibility = view.visibility
            clipChildren = false
            clipToPadding = false
        }
        hold(ground, glass)
        glass.saved = view.background
        view.background = null
        try {
            glass.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            holder.addView(glass, at, lp)
        } catch (e: RuntimeException) {
            // put it back as it was
            android.util.Log.w("LiquidKeys", "wrap", e)
            (view.parent as? ViewGroup)?.removeView(view)
            (glass.parent as? ViewGroup)?.removeView(glass)
            holder.addView(view, at, lp)
            holder.layoutTransition = transition
            return false
        }
        holder.layoutTransition = transition
        holder.clipChildren = false
        return true
    }

    /**
     * 经典: a sheet's glass keys and panes ([Style.Glass] behind them) on the library's glass,
     * over the sheet's own fill; the keys swell under the finger. Whenever the sheet is laid out
     * again (its content rebuilt).
     */
    fun install(dialog: android.app.Dialog) {
        if (!able || !Style.glass) return
        val content = dialog.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return
        var busy = false
        fun scan(v: View) {
            if (v in keepDrawn) return
            val bg = v.background
            if (bg is Style.Glass) {
                val g = v.parent as? Glass
                if (g != null) { g.cornerRadius = bg.radius; g.glassTint = bg.tint; v.background = null }
                else if (!isList(v.parent)) wrap(v, pane = !v.isClickable, radius = bg.radius, tint = bg.tint)
            }
            if (v is ViewGroup && !isList(v))
                for (i in v.childCount - 1 downTo 0) v.getChildAt(i)?.let { scan(it) }
        }
        content.viewTreeObserver.addOnGlobalLayoutListener {
            if (busy) return@addOnGlobalLayoutListener
            busy = true
            runCatching { for (i in content.childCount - 1 downTo 0) content.getChildAt(i)?.let { if (it !is PaneGround) scan(it) } }
                .onFailure { android.util.Log.w("LiquidKeys", "sheet", it) }
            busy = false
        }
    }

    /** The tallest a key is (taller: a panel). */
    private fun keyMax(v: View) = (64 * v.resources.displayMetrics.density).toInt()

    private fun isList(v: Any?) = v is android.widget.AdapterView<*> || v?.javaClass?.name?.contains("RecyclerView") == true

    /**
     * 经典: every pane of [activity]'s screen ([Style.Glass] behind it) on the library's glass,
     * now and whenever the screen is laid out again. Lists (their rows come and go) keep the
     * drawn glass.
     */
    fun install(activity: Activity) {
        if (!able || !Style.glass) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        ground(activity)
        var busy = false
        fun scan(v: View) {
            if (v in keepDrawn) return
            val bg = v.background
            // 经典's keys and shutter, moved to a new holder by a turn of the screen
            if (Skin.kind == Skin.CAMERA && v.parent !is Glass && (bg is Skin.Key || bg is Skin.Shutter)) {
                if (wrap(v) && bg is Skin.Shutter) { bg.bare = true; v.background = bg }
            } else if (bg is Style.Glass) {
                val g = v.parent as? Glass
                if (g != null) {
                    g.cornerRadius = bg.radius; g.glassTint = tintFor(v, bg.tint); v.background = null
                    sourceFor(v)?.let { src -> if (g.backdropSource !== src) { g.backdropSource = src; g.enableChromaticDispersion = true; g.enableChromaticAberration = true; g.enableShadow = false } }
                }
                // a small key (a chip, a round button) swells under the finger; a panel stays still
                else if (bg.tint ushr 24 != 0 && !isList(v.parent))
                    wrap(v, pane = !(v.isClickable && v.height in 1..keyMax(v)), radius = bg.radius, tint = bg.tint)
            }
            if (v is ViewGroup && !isList(v))
                for (i in v.childCount - 1 downTo 0) v.getChildAt(i)?.let { scan(it) }
        }
        content.viewTreeObserver.addOnGlobalLayoutListener {
            if (busy) return@addOnGlobalLayoutListener
            busy = true
            runCatching { for (i in content.childCount - 1 downTo 0) content.getChildAt(i)?.let { if (it !is Ground) scan(it) } }
                .onFailure { android.util.Log.w("LiquidKeys", "panes", it) }
            busy = false
        }
    }
}
