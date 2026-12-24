package org.photoall.film.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A strip of looks laid over the viewfinder's lower edge: scroll it and the one in the
 * middle is chosen (it grows and brightens, the others recede); it snaps to the nearest
 * when let go, and a tap brings one to the middle. [onHover] reports each new middle
 * while scrolling (for a tick and a live preview), [onSettle] the one it came to rest on.
 * Colours are fixed: it sits on the picture.
 */
class LookPicker(context: Context) : HorizontalScrollView(context) {
    /** [kept]: in 收藏, framed with a star (see [KeptMark]). */
    class Item(val title: String, val kept: Boolean = false, val icon: (Context) -> View)

    var onHover: (Int) -> Unit = {}
    /** A long press on look [index] (null: none, the press is a tap). */
    var onLongPress: ((Int) -> Unit)? = null
    var onSettle: (Int) -> Unit = {}

    private val density = resources.displayMetrics.density
    private val itemW = (70 * density).roundToInt()
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private var count = 0
    var centered = -1
        private set
    private var lastX = -1
    private val watch = object : Runnable {
        override fun run() {
            // wait for a fling to finish, then snap to the nearest look and settle on it
            if (scrollX != lastX) { lastX = scrollX; postDelayed(this, 50); return }
            val target = centered.coerceIn(0, count - 1) * itemW
            if (scrollX != target) { smoothScrollTo(target, 0); lastX = -1; postDelayed(this, 120); return }
            onSettle(centered)
        }
    }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        // the look in the middle grows (1.08): its frame and star may stand past the strip's top
        clipChildren = false
        clipToPadding = false
        row.clipChildren = false
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    /** New looks, with [selected] in the middle. */
    fun show(items: List<Item>, selected: Int) {
        row.removeAllViews()
        count = items.size
        for (item in items) row.addView(cell(item), LinearLayout.LayoutParams(itemW, LinearLayout.LayoutParams.MATCH_PARENT))
        centered = selected.coerceIn(0, maxOf(0, count - 1))
        post {
            scrollTo(centered * itemW, 0)
            shade()
        }
    }

    /** One look: its picture (in a frame with a star when kept) over its name. */
    private fun cell(item: Item): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        contentDescription = item.title
        addView(FrameLayout(context).apply {
            clipChildren = false
            addView(item.icon(context), FrameLayout.LayoutParams((34 * density).roundToInt(), (44 * density).roundToInt(), Gravity.CENTER))
            addView(KeptMark(context).apply { set(item.kept, animate = false) }, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams((46 * density).roundToInt(), (54 * density).roundToInt()).apply {
            topMargin = (4 * density).roundToInt() // room for the middle one's growth: its star is not cut
        })
        addView(TextView(context).apply {
            text = item.title
            textSize = 10f
            // one line: a name too long for it runs round, in the middle one only (the others
            // fade at the edge), not two lines cut off under the strip
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((10 * density).roundToInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(0xfff2f0ea.toInt())
            setShadowLayer(4f, 0f, 0f, 0xcc000000.toInt())
            setPadding(0, 0, 0, 0)
        }, LinearLayout.LayoutParams(itemW - (6 * density).roundToInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        // where it stands now (looks come and go from 收藏), not where it stood when made
        setOnClickListener { v -> val i = row.indexOfChild(v); smoothScrollTo(i * itemW, 0); lastX = -1; removeCallbacks(watch); postDelayed(watch, 120) }
        setOnLongClickListener { v -> val press = onLongPress ?: return@setOnLongClickListener false; press(row.indexOfChild(v)); true }
    }

    private fun markOf(index: Int): KeptMark? =
        ((row.getChildAt(index) as? LinearLayout)?.getChildAt(0) as? FrameLayout)?.getChildAt(1) as? KeptMark

    /** Look [index] into 收藏 or out of it: its frame and star come or go. */
    fun setKept(index: Int, kept: Boolean) { markOf(index)?.set(kept, animate = true) }

    /**
     * A look comes in at [at] (into 收藏): what is on screen stays where it is (the strip moves
     * along by one under it, before it is drawn), the newcomer rises into its place.
     */
    fun insert(at: Int, item: Item) {
        val v = cell(item)
        row.addView(v, at, LinearLayout.LayoutParams(itemW, LinearLayout.LayoutParams.MATCH_PARENT))
        count++
        val shift = at <= centered
        if (shift) centered++
        val target = centered * itemW
        row.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                row.viewTreeObserver.removeOnPreDrawListener(this)
                if (shift) { following = target; scrollTo(target, 0); following = -1 }
                shade()
                v.translationY = 14 * density
                v.animate().translationY(0f).setDuration(320).setInterpolator(EASE).start()
                return true
            }
        })
    }

    /**
     * Look [at] goes (out of 收藏): it shrinks away, the strip closes up without moving what is
     * on screen, and [centreAfter] (the same look in its family, when it was the one in the
     * middle) glides into the middle, chosen already.
     */
    fun remove(at: Int, centreAfter: Int) {
        val v = row.getChildAt(at) ?: return
        val wasCentre = at == centered
        v.animate().cancel()
        v.animate().alpha(0f).scaleX(0.5f).scaleY(0.5f).setDuration(170).setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                val i = row.indexOfChild(v)
                if (i < 0) return@withEndAction
                row.removeViewAt(i)
                count--
                if (!wasCentre && i < centered) {
                    centered--
                    val target = centered * itemW
                    row.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            row.viewTreeObserver.removeOnPreDrawListener(this)
                            following = target; scrollTo(target, 0); following = -1
                            shade()
                            return true
                        }
                    })
                } else if (wasCentre) {
                    centered = centreAfter.coerceIn(0, maxOf(0, count - 1))
                    // from where it is to the family's copy: one smooth glide, no hover on the way
                    row.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                        override fun onPreDraw(): Boolean {
                            row.viewTreeObserver.removeOnPreDrawListener(this)
                            following = centered * itemW
                            smoothScrollTo(following, 0)
                            shade()
                            return true
                        }
                    })
                } else shade()
            }.start()
    }

    /**
     * The mark of a look in 收藏: a fine amber frame round its picture and a five-pointed star
     * at its corner. It comes with a little spring and goes with a quick fade.
     */
    class KeptMark(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val star = android.graphics.Path()
        private var shown = 0f
        private var anim: android.animation.ValueAnimator? = null

        fun set(kept: Boolean, animate: Boolean) {
            anim?.cancel()
            val to = if (kept) 1f else 0f
            if (!animate) { shown = to; invalidate(); return }
            anim = android.animation.ValueAnimator.ofFloat(shown, to).apply {
                duration = if (kept) 420 else 200
                interpolator = if (kept) android.view.animation.OvershootInterpolator(2.2f) else android.view.animation.AccelerateInterpolator()
                addUpdateListener { shown = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (shown <= 0.001f) return
            val a = shown.coerceIn(0f, 1f)
            val amber = 0xf2b544
            // the frame: drawn in from slightly larger, settling round the picture
            val grow = (1f - shown) * 6 * d
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = 1.6f * d
            paint.color = ((a * 230).toInt() shl 24) or amber
            paint.setShadowLayer(3 * d, 0f, 0f, ((a * 0x99).toInt() shl 24))
            val inset = 2.5f * d - grow
            canvas.drawRoundRect(inset, inset, width - inset, height - inset, 7 * d, 7 * d, paint)
            paint.clearShadowLayer()
            // the star at the top right corner, standing on the frame
            val r = 6f * d * shown.coerceAtLeast(0f)
            // on the frame's corner, wholly inside the cell (its points reach 6 dp out)
            val cx = width - 7f * d; val cy = 7f * d
            star.reset()
            for (k in 0 until 10) {
                val rr = if (k % 2 == 0) r else r * 0.45f
                val ang = Math.toRadians(-90.0 + k * 36.0)
                val x = cx + rr * Math.cos(ang).toFloat(); val y = cy + rr * Math.sin(ang).toFloat()
                if (k == 0) star.moveTo(x, y) else star.lineTo(x, y)
            }
            star.close()
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = ((a * 255).toInt() shl 24) or amber
            paint.setShadowLayer(3 * d, 0f, 1 * d, ((a * 0xaa).toInt() shl 24))
            canvas.drawPath(star, paint)
            paint.clearShadowLayer()
        }
    }

    /** Straight to look [index] (a category's first): a quick fade, no fling past the others. */
    fun jumpTo(index: Int) {
        if (count == 0) return
        val target = index.coerceIn(0, count - 1)
        removeCallbacks(watch)
        animate().cancel()
        animate().alpha(0f).setDuration(90).withEndAction {
            scrollTo(target * itemW, 0)
            shade()
            bloom(10 * density, quick = true)
            animate().alpha(1f).setDuration(180).start()
            lastX = -1
            postDelayed(watch, 60)
        }.start()
    }

    /**
     * Glides to look [index], chosen elsewhere (the film wheel): no hover or settle on the way,
     * the choice is made already.
     */
    fun follow(index: Int) {
        if (count == 0) return
        val target = index.coerceIn(0, count - 1)
        removeCallbacks(watch)
        centered = target
        following = target * itemW
        if (scrollX == following) { following = -1; return }
        smoothScrollTo(following, 0)
    }

    /** The scroll position a [follow] is gliding to (-1: none). */
    private var following = -1

        /** The looks rise into place, the middle one first and the rest spreading out from it. */
    fun bloom(rise: Float, quick: Boolean = false) {
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            v.animate().cancel()
            val d = abs(i - centered)
            if (d > 4) { v.translationY = 0f; continue }
            v.translationY = rise
            v.animate().translationY(0f).setStartDelay((if (quick) 0L else 50L) + d * 32L).setDuration(if (quick) 240L else 380L)
                .setInterpolator(EASE).start()
        }
    }

    /** The looks drop away, the outer ones first. */
    fun sink(fall: Float, ms: Long) {
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            val d = abs(i - centered)
            if (d > 4) continue
            v.animate().cancel()
            v.animate().translationY(fall).setStartDelay((4 - d) * 14L).setDuration(ms)
                .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f)).start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // the holders let the grown look's star through too
        var p = parent as? android.view.ViewGroup
        repeat(2) { p?.clipChildren = false; p?.clipToPadding = false; p = p?.parent as? android.view.ViewGroup }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // side padding so the first and the last can stand in the middle
        val side = (w - itemW) / 2
        row.setPadding(side, 0, side, 0)
        post { scrollTo(centered.coerceAtLeast(0) * itemW, 0); shade() }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        val i = (l.toFloat() / itemW).roundToInt().coerceIn(0, maxOf(0, count - 1))
        if (following >= 0) {
            if (l == following) following = -1
        } else if (i != centered && count > 0) {
            centered = i
            onHover(i)
        }
        shade()
    }

    /** Size and brightness by distance from the middle. */
    private fun shade() {
        val mid = scrollX.toFloat() / itemW
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            val d = abs(i - mid).coerceAtMost(2f)
            val s = 1.08f - 0.14f * d
            v.scaleX = s
            v.scaleY = s
            v.alpha = 1f - 0.28f * d
            (v as? LinearLayout)?.getChildAt(1)?.let { label ->
                // set only when it changes: a typeface set lays the label out again, and this runs every scrolled frame
                val ink = if (d < 0.5f) Style.ACCENT else 0xfff2f0ea.toInt()
                if ((label as TextView).currentTextColor != ink) label.setTextColor(ink)
                val face = if (d < 0.5f) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                if (label.typeface != face) label.typeface = face
                // only the middle one's name runs round (its state set only when it changes)
                if (label.isSelected != (d < 0.5f)) label.isSelected = d < 0.5f
            }
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) following = -1 // a finger takes over
        val handled = super.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(watch)
            lastX = -1
            postDelayed(watch, 60)
        }
        return handled
    }

    /** A thin mark over the middle, where the chosen look stands. */
    class Marker(context: Context) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: android.graphics.Canvas) {
            paint.color = Style.ACCENT
            val d = resources.displayMetrics.density
            canvas.drawRoundRect(width / 2f - 9 * d, 0f, width / 2f + 9 * d, 2.5f * d, d, d, paint)
        }
    }

    companion object {
        /** Emphasised deceleration: quick off the mark, a long soft landing. */
        val EASE = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)

        fun panelParams(density: Float) = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    }
}
