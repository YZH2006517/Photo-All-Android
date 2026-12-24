package org.photoall.film.home

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import kotlin.math.max
import kotlin.math.roundToInt

/** Continuous bottom-sheet mechanics & gesture physics for HomeActivity's 暗房工作台 sheet. */
internal fun HomeActivity.peekHeightPx(): Int = dp(38) + navBarBottomPx
internal fun HomeActivity.openTopPx(): Int = statusBarTopPx + dp(10)
internal fun HomeActivity.sheetTravelPx(): Float = max(dp(200).toFloat(), (viewportH - peekHeightPx() - openTopPx()).toFloat())

internal fun HomeActivity.updateBottomHandleHint(armed: Boolean) {
    (bottomHandleBar.background as? GradientDrawable)?.setColor(if (armed) cAccent else 0xffb4b4be.toInt())
    bottomHandleBar.animate().scaleX(if (armed) 1.24f else 1f).setDuration(140L).start()
}

/**
 * Once, the first time the home screen shows: the 暗房工作台 lip hops up twice, its handle
 * lit, under a 「上滑更多」 tag, so it is plain that there is more below. Gives way at once to
 * a touch on the sheet.
 */
internal fun HomeActivity.hintSheet() {
    val prefs = getSharedPreferences(HomeActivity.PREFS, Context.MODE_PRIVATE)
    if (homeEditing != null || isFinishing || isDestroyed || prefs.getBoolean(HomeActivity.KEY_SHEET_HINT, false) || sheetProgress > 0.001f) return
    prefs.edit().putBoolean(HomeActivity.KEY_SHEET_HINT, true).apply()
    val content = findViewById<FrameLayout>(android.R.id.content)
    val tag = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(6), dp(14), dp(6))
        background = GradientDrawable().apply { cornerRadius = 99f * d; setColor(0xf2171717.toInt()) }
        elevation = 20f * d
        addView(ImageView(this@hintSheet).apply {
            setImageDrawable(Icon(Icon.Kind.CHEVRON, Color.WHITE, 2.2f)); rotation = -90f
        }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
        addView(TextView(this@hintSheet).apply {
            text = "上滑更多"; textSize = 12.5f; setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        })
        alpha = 0f
    }
    content.addView(tag, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
        bottomMargin = peekHeightPx() + dp(12)
    })
    val closedY = (viewportH - peekHeightPx()).toFloat()
    val ease = android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f)
    tag.translationY = dp(10).toFloat()
    tag.animate().alpha(1f).translationY(0f).setDuration(360L).setInterpolator(ease).start()
    updateBottomHandleHint(true)
    fun finish() {
        updateBottomHandleHint(false)
        tag.animate().alpha(0f).translationY(dp(8).toFloat()).setDuration(320L).withEndAction { content.removeView(tag) }.start()
    }
    android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600L
        startDelay = 200L
        interpolator = null
        addUpdateListener { a ->
            if (homeEditing != null || sheetProgress > 0.001f) { a.cancel(); return@addUpdateListener }
            val t = a.animatedValue as Float
            val cycle = if (t < 0.5f) t / 0.5f else (t - 0.5f) / 0.5f
            val hop = when {
                cycle < 0.34f -> kotlin.math.sin(Math.PI * cycle / 0.34f).toFloat() * dp(30)
                cycle < 0.6f -> kotlin.math.sin(Math.PI * (cycle - 0.34f) / 0.26f).toFloat() * dp(12)
                else -> 0f
            }
            studioSheet.translationY = closedY - hop
            tag.translationY = -hop
        }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (sheetProgress <= 0.001f) studioSheet.translationY = closedY
                main.postDelayed({ finish() }, 500L)
            }
        })
        start()
    }
}

internal fun HomeActivity.applySheetProgress(p: Float) {
    val clamped = p.coerceIn(0f, 1f)
    sheetProgress = clamped
    val closedY = (viewportH - peekHeightPx()).toFloat()
    val openY = openTopPx().toFloat()
    studioSheet.translationY = closedY + (openY - closedY) * clamped

    val sheetVis = if (clamped > 0.005f) View.VISIBLE else View.INVISIBLE
    if (studioScroll.visibility != sheetVis) studioScroll.visibility = sheetVis
    studioScroll.alpha = ((clamped - 0.03f) / 0.22f).coerceIn(0f, 1f)

    val bgScale = 1f - 0.032f * clamped
    pageHome.scaleX = bgScale
    pageHome.scaleY = bgScale
    pageHome.translationY = -dp(18) * clamped
    val sheetActive = clamped >= .5f
    val homeCovered = clamped >= 0.88f
    snowfall?.falling = !homeCovered && !frosted
    val homeVis = if (homeCovered) View.INVISIBLE else View.VISIBLE
    if (pageHome.visibility != homeVis) {
        pageHome.visibility = homeVis
        if (homeCovered) techTitle?.onHostPause() else techTitle?.onHostResume()
    }
    pageHome.importantForAccessibility = if (sheetActive) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    studioScroll.importantForAccessibility = if (sheetActive) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    if (!launchingCamera) pageHome.alpha = ((1f - clamped) * 4f).coerceIn(0f, 1f)
    sheetScrim.alpha = clamped
    sheetScrim.visibility = if (clamped > 0.01f) View.VISIBLE else View.GONE

    studioPageBack.isEnabled = clamped > 0.2f
}

internal fun HomeActivity.setSheetHardwareLayer(on: Boolean) {
    val want = if (on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
    if (studioSheet.layerType != want) studioSheet.setLayerType(want, null)
    if (pageHome.layerType != want) pageHome.setLayerType(want, null)
}

internal fun HomeActivity.snapSheet(open: Boolean) {
    sheetAnim?.cancel()
    updateBottomHandleHint(false)
    val shouldStagger = open && sheetProgress < 0.72f
    if (open && studioScroll.scrollY != 0) studioScroll.scrollTo(0, 0)
    val target = if (open) 1f else 0f
    val dist = kotlin.math.abs(sheetProgress - target)
    if (dist < 0.004f) {
        setSheetHardwareLayer(false)
        applySheetProgress(target)
        studioSheet.invalidate()
        if (open) invalidateGlassChildren(studioScroll)
        return
    }
    if (!open) cancelWorkbenchRowStagger()
    setSheetHardwareLayer(true)
    val dur = (210L + (165f * dist).roundToInt()).coerceIn(210L, 375L)
    if (shouldStagger) primeWorkbenchRowStagger()
    sheetAnim = android.animation.ValueAnimator.ofFloat(sheetProgress, target).apply {
        duration = dur
        interpolator = android.view.animation.PathInterpolator(0.26f, 0.56f, 0.33f, 1f)
        addUpdateListener { a -> applySheetProgress(a.animatedValue as Float) }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                setSheetHardwareLayer(false)
                studioSheet.invalidate()
                if (open) {
                    if (shouldStagger) runWorkbenchRowStagger()
                    invalidateGlassChildren(studioScroll)
                }
            }
        })
        start()
    }
}

private val WORKBENCH_STAGGER_EASE = android.view.animation.PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)

private fun HomeActivity.primeWorkbenchRowStagger() {
    if (!isStudioGridReady || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
    // Child 0 is the "暗房工作台" header; children 1..N are the 2-column rows (only 4 rows total).
    for (i in 1 until studioGridHost.childCount) {
        val row = studioGridHost.getChildAt(i)
        row.animate().cancel()
        row.translationY = dp(12).toFloat()
        row.scaleX = 0.975f
        row.scaleY = 0.975f
        row.alpha = 0.45f
    }
}

private fun HomeActivity.runWorkbenchRowStagger() {
    org.photoall.film.archive.ThermalReceiptPrinterView.prewarm(this)
    if (!isStudioGridReady) return
    for (i in 1 until studioGridHost.childCount) {
        val row = studioGridHost.getChildAt(i)
        row.animate().cancel()
        row.animate()
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setStartDelay(22L * (i - 1))
            .setDuration(220L)
            .setInterpolator(WORKBENCH_STAGGER_EASE)
            .withLayer()
            .start()
    }
}

private fun HomeActivity.cancelWorkbenchRowStagger() {
    if (!isStudioGridReady) return
    for (i in 1 until studioGridHost.childCount) {
        val row = studioGridHost.getChildAt(i)
        row.animate().cancel()
        row.translationY = 0f
        row.scaleX = 1f
        row.scaleY = 1f
        row.alpha = 1f
    }
}

/** Continuous damped vertical gesture host driving ONE unified bottom sheet seamlessly from bottom lip to full screen. */
internal class TwoPageVerticalHost(private val host: HomeActivity) : FrameLayout(host) {
    private var startX = 0f
    private var startY = 0f
    private var lastY = 0f
    private var lastT = 0L
    private var velY = 0f
    private var startP = 0f
    private var tracking = false
    private var armedVisual = false
    private var scrollingContent = false
    private val slop = host.dp(8).toFloat()
    private val snapDeltaP = 0.14f

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (host.homeEditing != null) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.rawX; startY = ev.rawY; lastY = startY
                lastT = android.os.SystemClock.uptimeMillis(); velY = 0f
                startP = host.sheetProgress; tracking = false; armedVisual = false
                scrollingContent = startP > .98f && host.studioScroll.scrollY > 0 &&
                    startY > host.openTopPx() + host.studioScroll.top
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - startX
                val dy = ev.rawY - startY
                val vertical = kotlin.math.abs(dy) > slop && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.25f
                if (vertical) {
                    if (scrollingContent) return false
                    if (startP >= .98f && dy < 0f) {
                        scrollingContent = true
                        return false
                    }
                    if (host.sheetProgress <= 0.001f && startY < host.viewportH - host.peekHeightPx() &&
                        host.pageHome.canScrollVertically(if (dy < 0) 1 else -1)) return false
                    val pullUp = host.sheetProgress < 0.98f && dy < 0f
                    val pullDown = host.sheetProgress > 0.02f && dy > 0f && (host.studioScroll.scrollY <= 0 || startY <= host.openTopPx() + host.studioScroll.top)
                    if (pullUp || pullDown) {
                        host.sheetAnim?.cancel()
                        host.setSheetHardwareLayer(true)
                        tracking = true
                        lastY = ev.rawY
                        lastT = ev.eventTime
                        startP = host.sheetProgress
                        velY = (dy * 1000f / max(1L, ev.eventTime - ev.downTime)).coerceIn(-host.dp(1500).toFloat(), host.dp(1500).toFloat())
                        host.applySheetProgress(startP - dy / host.sheetTravelPx())
                        armedVisual = false
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!tracking) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val now = ev.eventTime
                val dt = max(1L, now - lastT)
                val instantVel = (ev.rawY - lastY) / dt * 1000f
                velY = velY * 0.45f + instantVel * 0.55f
                lastY = ev.rawY; lastT = now
                val travel = host.sheetTravelPx()
                val rawDeltaP = -(ev.rawY - startY) / travel
                val nextP = (startP + rawDeltaP * 0.96f).coerceIn(0f, 1f)
                host.applySheetProgress(nextP)
                val armed = if (startP < 0.5f) (nextP - startP) >= snapDeltaP else (startP - nextP) >= snapDeltaP
                if (armed != armedVisual) {
                    armedVisual = armed
                    if (startP < 0.5f) host.updateBottomHandleHint(armed)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                val open = when {
                    ev.actionMasked == MotionEvent.ACTION_CANCEL -> startP >= .5f
                    velY < -host.dp(400) -> true
                    velY > host.dp(400) -> false
                    startP < 0.5f -> host.sheetProgress >= snapDeltaP
                    else -> host.sheetProgress > (1f - snapDeltaP)
                }
                if ((open && startP < 0.5f) || (!open && startP >= 0.5f)) Haptics.tick(this)
                host.snapSheet(open)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }
}
