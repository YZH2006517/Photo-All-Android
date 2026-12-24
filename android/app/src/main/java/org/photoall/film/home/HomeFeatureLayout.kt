package org.photoall.film.home

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.OneMoreGlass
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Adaptive home feature tile layout (horizontal compact row -> centered vertical card morph
 * when headroom opens up) and recent-strip fit/fold coordinator.
 */
internal class FeatureFace(
    private val host: HomeActivity,
    private val feature: HomeActivity.Feature,
    private val baseArt: Float,
    private val compact: Boolean,
    private val arranging: Boolean,
) : LinearLayout(host) {
    private val base = host.dp(baseArt)
    private val art get() = getChildAt(0)
    private val labels get() = getChildAt(1) as LinearLayout
    private val title get() = labels.getChildAt(0) as TextView
    private var rise = 0f
    private var centred = 0f
    private var growth = 0f
    private var originalWidth = 0
    private fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p
    private fun smooth(p: Float): Float {
        val x = p.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    private fun sizeArt(physical: Float, printedWidth: Int, printedHeight: Int) {
        when (val model = art) {
            is HomeBookArtView -> model.sizeForTile(physical)
            is HomeMagazineArtView -> model.sizeForTile(physical)
            is FrameLayout -> {
                val print = model.getChildAt(0)
                val lp = print.layoutParams
                if (lp.width != printedWidth || lp.height != printedHeight) {
                    lp.width = printedWidth; lp.height = printedHeight
                    model.forceLayout()
                    print.forceLayout()
                }
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        growth = ((h - host.naturalFeatureHeight).toFloat() / host.dp(32)).coerceIn(0f, 1f)
        val natural = host.dp(baseArt + 10f)
        if (growth <= 0f || !compact) {
            rise = 0f
            centred = 0f
            val extra = if (growth > 0f) minOf(host.dp(7f) * growth, (w - host.dp(140)).coerceAtLeast(0) * .2f) else 0f
            sizeArt(base + extra, natural + extra.roundToInt(), natural + extra.roundToInt())
            title.letterSpacing = growth * .012f
            labels.scaleX = 1f + growth * .035f
            labels.scaleY = labels.scaleX
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            originalWidth = art.measuredWidth
            if (!arranging && !compact) {
                val slotW = host.dp(baseArt * 1.10f + 10f)
                val gap = (slotW - art.measuredWidth).coerceAtLeast(0)
                val lp = art.layoutParams as LayoutParams
                val wantStart = gap / 2
                val wantEnd = host.dp(6) + (gap - wantStart)
                if (lp.marginStart != wantStart || lp.marginEnd != wantEnd) {
                    lp.marginStart = wantStart
                    lp.marginEnd = wantEnd
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
            return
        }
        rise = smooth(growth / .68f)
        centred = smooth((growth - .43f) / .57f)
        val extent = (h - host.dp(38)).coerceIn(base, host.dp(57))
        val target = extent * when (feature) {
            HomeActivity.Feature.JOURNAL -> .855f
            HomeActivity.Feature.BOOK -> .965f
            else -> 1f
        }
        val opacityWidth = if (feature == HomeActivity.Feature.RETOUCH) .767f else .844f
        val maxWidth = max(natural, w - host.dp(if (arranging) 31 else 16))
        val fullWidth = minOf(maxWidth.toFloat(), extent * 1.50f / opacityWidth)
        val fullHeight = when (feature) {
            HomeActivity.Feature.RETOUCH, HomeActivity.Feature.COLLAGE -> minOf(fullWidth * .64f, h - host.dp(27).toFloat())
            else -> h - host.dp(27).toFloat()
        }
        val aw = mix(natural.toFloat(), fullWidth, centred).roundToInt()
        val ah = mix(natural.toFloat(), fullHeight, centred).roundToInt()
        sizeArt(mix(base.toFloat(), target, centred), aw, ah)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        art.measure(free, free)
        if (originalWidth == 0) originalWidth = when (feature) {
            HomeActivity.Feature.BOOK -> host.dp(baseArt * .78f + 10f)
            HomeActivity.Feature.JOURNAL -> host.dp(baseArt * 1.102f + 10f)
            else -> natural
        }
        title.letterSpacing = .026f * centred
        labels.scaleX = 1f + .085f * centred
        labels.scaleY = labels.scaleX
        labels.measure(MeasureSpec.makeMeasureSpec(w - host.dp(24), MeasureSpec.AT_MOST), free)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (growth <= 0f || !compact) {
            super.onLayout(changed, l, t, r, b)
            return
        }
        val w = (r - l).toFloat()
        val h = (b - t).toFloat()
        val centre = w / 2f - if (arranging) host.dp(2) else 0
        fun place(v: View, x: Float, y: Float) {
            val left = (x - v.measuredWidth / 2f).roundToInt()
            val top = (y - v.measuredHeight / 2f).roundToInt()
            v.layout(left, top, left + v.measuredWidth, top + v.measuredHeight)
        }
        val paper = feature == HomeActivity.Feature.BOOK || feature == HomeActivity.Feature.JOURNAL
        val opticalOffset = if (paper) host.dp(2f).toFloat() else 0f
        val first = paddingLeft + originalWidth / 2f
        val second = paddingLeft + originalWidth + host.dp(6) + labels.measuredWidth / 2f
        val cap = h - host.dp(5.75f) - labels.measuredHeight * .54f
        place(art, mix(first, centre + opticalOffset, centred), h / 2f - host.dp(11) * rise)
        place(labels, mix(second, centre, centred), mix(h / 2f, cap, rise))
    }
}

internal fun HomeActivity.buildFeatureTile(
    art: View,
    feature: HomeActivity.Feature,
    baseArt: Float,
    subView: TextView,
    shortGrid: Boolean,
    onClick: () -> Unit,
): OneMoreGlass.GlassView {
    val title = featureLabel(feature)
    val serifTitle = feature == HomeActivity.Feature.JOURNAL
    val cardRow = FeatureFace(this, feature, baseArt, shortGrid, homeEditing != null).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false; clipToPadding = false
        minimumHeight = dp(44)
        if (homeEditing != null) setPadding(dp(8), 0, dp(26), 0)
        else if (shortGrid) setPadding(dp(14), dp(5), dp(12), dp(5))
        else setPadding(dp(14), dp(11), dp(12), dp(10))

        addView(art, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        addView(LinearLayout(this@buildFeatureTile).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@buildFeatureTile).apply {
                text = title; textSize = 16f
                setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                typeface = if (serifTitle) Typeface.create(Typeface.SERIF, Typeface.BOLD) else mediumFace
                setTextColor(cTextPrimary); maxLines = 1
            })
            addView(subView, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    return OneMoreGlass.card(this, radiusDp = 24f, tintAlpha = 0.72f, interactive = true, pullable = false).apply {
        isClickable = true
        contentDescription = title
        setOnClickListener { Haptics.tick(this); onClick() }
        addView(cardRow, FrameLayout.LayoutParams(-1, -1))
    }
}

internal fun HomeActivity.updateRecentFit() {
    if (isDestroyed || pageHome.height <= 0 || homeEditing?.touching == true) return
    if (featureBand != currentBand()) {
        bindHomeFeatures()
        homeEditing?.refresh() ?: updateHomeBook()
    }
    val strip = recentGallery
    val header = recentCountTv.parent as LinearLayout
    val title = header.getChildAt(0)
    val rows = featureHost.childCount
    measuredHeaderPx = max(measuredHeaderPx, header.measuredHeight)
    if (rows == 0 || measuredHeaderPx == 0 || naturalFeatureHeight == 0) return
    fun margin(v: View): Int = (v.layoutParams as android.view.ViewGroup.MarginLayoutParams)
        .let { it.topMargin + it.bottomMargin }
    val viewport = pageHome.height - pageHome.paddingTop - pageHome.paddingBottom
    val headerSpace = measuredHeaderPx + margin(header)
    val top = (0..1).sumOf { column.getChildAt(it).let { v -> v.measuredHeight + margin(v) } }
    val cards = margin(featureHost) + (0 until rows).sumOf { naturalFeatureHeight + margin(featureHost.getChildAt(it)) }
    val room = viewport - top - headerSpace - cards
    val image = room - (strip?.labelReservePx() ?: 0)
    val fold = strip != null && image < dp(if (recentFolded) 79 else 76)
    val bonus = if (fold) room.coerceAtLeast(0) / rows else 0
    if (strip != null && !fold) {
        val cap = minOf(212f, image / d)
        if (cap != strip.galleryHeightDp) {
            strip.galleryHeightDp = cap
            strip.requestLayout()
        }
    }
    val changed = fold != recentFolded
    if (!changed && desiredRowPx == bonus) return
    recentFolded = fold
    desiredRowPx = bonus
    recentMotion?.cancel()
    recentMotion = null
    val start = expandedRowPx
    val alpha = recentHost.alpha
    val endAlpha = if (fold) 0f else 1f
    val animate = changed && pageHome.isShown && android.animation.ValueAnimator.areAnimatorsEnabled()
    fun step(t: Float) {
        expandedRowPx = (start + (bonus - start) * t).roundToInt()
        for (i in 0 until rows) {
            val row = featureHost.getChildAt(i) ?: continue
            val height = naturalFeatureHeight + expandedRowPx
            if (row.layoutParams.height != height) {
                row.layoutParams = row.layoutParams.apply { this.height = height }
            }
        }
        val opacity = alpha + (endAlpha - alpha) * t
        title.alpha = opacity
        recentCountTv.alpha = opacity
        recentHost.alpha = opacity
        recentHost.translationY = (1f - opacity) * dp(6)
        val hidden = fold && t >= 1f
        title.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        recentCountTv.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        recentHost.visibility = if (hidden) View.GONE else View.VISIBLE
        if (t >= 1f) recentMotion = null
    }
    if (!animate) step(1f)
    else {
        recentMotion = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = android.view.animation.PathInterpolator(.22f, .75f, .24f, 1f)
            addUpdateListener { step(it.animatedValue as Float) }
        }
        recentMotion?.start()
    }
}
