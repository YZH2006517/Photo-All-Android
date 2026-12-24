@file:OptIn(ExperimentalCamera2Interop::class)

package org.photoall.film.camera

import org.photoall.film.ui.Space
import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.view.OrientationEventListener
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.graphics.ImageFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionStrategy
import android.util.Size
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import org.photoall.film.MainActivity
import org.photoall.film.engine.DevelopOptions
import org.photoall.film.engine.Developed
import org.photoall.film.engine.FilmEngine
import org.photoall.film.engine.REFERENCE_EXPOSURE
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.gallery.Photos
import org.photoall.film.settings.LutLibrary
import org.photoall.film.settings.Setting
import org.photoall.film.gallery.Frames
import org.photoall.film.ui.CanisterView
import org.photoall.film.ui.LensWell
import org.photoall.film.ui.Roller
import org.photoall.film.ui.SlideSwitch
import org.photoall.film.ui.SoftKey
import org.photoall.film.ui.Toy
import org.photoall.film.ui.swapText
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.LensButton
import org.photoall.film.ui.LookPicker
import org.photoall.film.ui.Swatch
import org.photoall.film.ui.RulerDial
import org.photoall.film.ui.Segmented
import org.photoall.film.ui.Sheet
import org.photoall.film.ui.Style
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsStore
import org.photoall.film.settings.Presets
import java.io.File
import org.photoall.film.gallery.ShotInfo
import org.photoall.film.gallery.later
import org.photoall.film.gallery.ShotLog
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.random.Random

import org.photoall.film.camera.CameraActivity.Companion.BLACKOUT
import org.photoall.film.camera.CameraActivity.Companion.CURTAIN_SHUT
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_BLIND_BOX_TITLE
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_FROM_BLIND_BOX
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_OPEN_PRESETS
import org.photoall.film.camera.CameraActivity.Companion.EXTRA_RAW_FOR
import org.photoall.film.camera.CameraActivity.Companion.FINDER_RAW_UNDER
import org.photoall.film.camera.CameraActivity.Companion.FORMAT_KEY
import org.photoall.film.camera.CameraActivity.Companion.LAB_KEY
import org.photoall.film.camera.CameraActivity.Companion.LANDSCAPE_RAIL_DP
import org.photoall.film.camera.CameraActivity.Companion.LUT_KEY
import org.photoall.film.camera.CameraActivity.Companion.LUT_STRENGTH_KEY
import org.photoall.film.camera.CameraActivity.Companion.MAX_STILL_PIXELS
import org.photoall.film.camera.CameraActivity.Companion.MIRROR_KEY
import org.photoall.film.camera.CameraActivity.Companion.RAW_FOR_TUNE
import org.photoall.film.camera.CameraActivity.Companion.ROLL_LENGTH
import org.photoall.film.camera.CameraActivity.Companion.STACK_FRAMES
import org.photoall.film.camera.CameraActivity.Companion.TAG
import org.photoall.film.camera.CameraActivity.Companion.TELE_FROM
import org.photoall.film.camera.CameraActivity.Companion.TURN_IN
import org.photoall.film.camera.CameraActivity.Companion.TURN_OUT

/** Look card, film/paper/LUT picker strip, LUT dial, manual exposure bar, and top/bottom control bars. */

/** The card's page: its picture, name, and a line naming the category in the accent. */
internal fun CameraActivity.fillCard(filmOn: Boolean, printOn: Boolean, paper: String, lut: Pair<Int, Float>) {
    canister.visibility = if (lookPage == 0) View.VISIBLE else View.GONE
    swatch.visibility = if (lookPage == 0) View.GONE else View.VISIBLE
    val detail = when (lookPage) {
        0 -> {
            recipeSummary.text = if (filmOn) CanisterView.displayName(shownFilm()) else "直出（无胶片）"
            if (filmOn) org.photoall.film.settings.FilmLab.active(store)?.let {
                "ISO ${it.iso} · 暗房志传奇"
            }
                ?: Regex("(\\d+)[a-z]?$").find(filmName())?.groupValues?.get(1)?.let { "ISO $it" } ?: "" else "不套胶片"
        }
        1 -> {
            swatch.show(if (printOn) Swatch.Kind.PAPER else Swatch.Kind.SCAN, paper)
            recipeSummary.text = if (printOn) paperName(paper) else "直接扫描"
            if (!filmOn) "直出时不用" else if (printOn) "印放" else "不印放，扫描底片"
        }
        else -> {
            val chosen = lut.first
            swatch.show(if (chosen == 0) Swatch.Kind.NONE else Swatch.Kind.LUT, LutLibrary.name(chosen))
            recipeSummary.text = if (chosen == 0) "无 LUT" else LutLibrary.name(chosen)
            if (chosen == 0) "不套 LUT" else "${LutLibrary.group(chosen)} · %.0f%%".format(lut.second * 100)
        }
    }
    recipeSub.text = android.text.SpannableStringBuilder().apply {
        append(lookNames[lookPage])
        setSpan(android.text.style.ForegroundColorSpan(Style.ACCENT), 0, length, 0)
        if (detail.isNotEmpty()) append("  ").append(detail)
    }
    for (i in 0 until pageDots.childCount) pageDots.getChildAt(i).background =
        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (i == lookPage) Style.ACCENT else Style.TEXT_3) }
}

/** Sideways drags on the card turn its page; taps and long presses stay the card's. */
internal fun CameraActivity.cardSwipe() = object : View.OnTouchListener {
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private val slop = android.view.ViewConfiguration.get(this@cardSwipe).scaledTouchSlop

    override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                if (!dragging && abs(dx) > slop && abs(dx) > abs(e.rawY - downY)) {
                    dragging = true
                    v.cancelLongPress()
                    v.isPressed = false
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    cardContent.translationX = dx * 0.6f
                    cardContent.alpha = 1f - (abs(dx) / v.width).coerceAtMost(0.6f)
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                val dx = e.rawX - downX
                turnPage(if (e.actionMasked == android.view.MotionEvent.ACTION_UP && abs(dx) > dp(44)) (if (dx < 0) 1 else -1) else 0)
                // the card must not take the end of a drag as a tap
                val cancel = android.view.MotionEvent.obtain(e).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                v.onTouchEvent(cancel)
                cancel.recycle()
                return true
            }
        }
        return false
    }
}

/** The next (1) or previous (-1) page slides in; 0 springs the card back. */
internal fun CameraActivity.turnPage(step: Int) {
    if (step == 0) {
        cardContent.animate().translationX(0f).alpha(1f).setDuration(180)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
        return
    }
    haptics.play(Haptics.Event.SEGMENT)
    coach?.event("page")
    val w = recipeCard.width.toFloat()
    cardContent.animate().translationX(-step * w * 0.5f).alpha(0f).setDuration(110)
        .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
            lookPage = (lookPage + step + 3) % 3
            updateLabels()
            cardContent.translationX = step * w * 0.35f
            cardContent.animate().translationX(0f).alpha(1f).setDuration(220)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            if (pickerOpen) fillPicker(animate = true)
        }.start()
}

/** Long press: the lenses step aside and the looks of the card's category rise in their place. */
internal fun CameraActivity.openPicker() {
    pickerOpen = true
    pickerBack.isEnabled = true
    haptics.play(Haptics.Event.LOCKED)
    fillPicker(animate = false)
    val portraitNow = resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
    for (v in if (portraitNow) listOf(lensRow, facingButton) else emptyList())
        v.animate().alpha(0f).translationY(dp(10).toFloat()).scaleX(0.9f).scaleY(0.9f).setStartDelay(0).setDuration(140)
            .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction { v.visibility = View.INVISIBLE }.start()
    // The shade rises first; the title, the looks (from the middle outwards) and the
    // tabs follow it in turn, each landing softly.
    val ease = LookPicker.EASE
    pickerPanel.animate().cancel()
    pickerPanel.visibility = View.VISIBLE
    pickerPanel.alpha = 0f
    pickerPanel.translationY = dp(28).toFloat()
    pickerPanel.animate().alpha(1f).translationY(0f).setStartDelay(40).setDuration(320).setInterpolator(ease).start()
    fun rise(v: View, delay: Long, by: Int) {
        v.animate().cancel()
        v.alpha = 0f
        v.translationY = dp(by).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(340).setInterpolator(ease).start()
    }
    rise(pickerTitle, 90, 10)
    picker.bloom(dp(26).toFloat())
    rise(pickerTabs, 200, 14)
    coach?.event("picker_open")
}

internal fun CameraActivity.closePicker() {
    if (!pickerOpen) return
    pickerOpen = false
    coach?.event("picker_close")
    main.removeCallbacks(fadePickerHint)
    syncLutDial()
    pickerBack.isEnabled = false
    pendingPick?.let { main.removeCallbacks(it); it.run() }
    pendingPick = null
    // the reverse, quicker: tabs and title go first, the looks drop, the shade sinks last
    val accel = android.view.animation.AccelerateInterpolator(1.4f)
    pickerTabs.animate().cancel()
    pickerTabs.animate().alpha(0f).translationY(dp(10).toFloat()).setStartDelay(0).setDuration(120).setInterpolator(accel).start()
    pickerTitle.animate().cancel()
    pickerTitle.animate().alpha(0f).translationY(dp(6).toFloat()).setStartDelay(0).setDuration(120).setInterpolator(accel).start()
    picker.sink(dp(22).toFloat(), 150)
    pickerPanel.animate().cancel()
    pickerPanel.animate().alpha(0f).translationY(dp(24).toFloat()).setStartDelay(70).setDuration(190)
        .setInterpolator(accel).withEndAction { pickerPanel.visibility = View.GONE }.start()
    val portrait = resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
    for (v in if (portrait) listOf(lensRow, facingButton) else emptyList()) {
        v.visibility = View.VISIBLE
        v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(170).setDuration(300)
            .setInterpolator(LookPicker.EASE).start()
    }
}

/** The strip for the card's category, with the look in use in the middle. */
internal fun CameraActivity.fillPicker(animate: Boolean) {
    val (items, selected) = when (lookPage) {
        0 -> {
            val legs = legendaryFilms()
            val legItems = legs.map { f -> LookPicker.Item(f.label) { c -> CanisterView(c).apply { this.stock = f.stock } } }
            (listOf(LookPicker.Item("直出") { c -> CanisterView(c) }) + FilmEngine.filmStocks.map { stock ->
                LookPicker.Item(CanisterView.displayName(stock)) { c -> CanisterView(c).apply { this.stock = stock } }
            } + legItems) to lookIndex(0)
        }
        1 -> (listOf(LookPicker.Item("直接扫描") { c -> Swatch(c).apply { show(Swatch.Kind.SCAN) } }) + FilmEngine.papers.map { paper ->
            LookPicker.Item(paperName(paper)) { c -> Swatch(c).apply { show(Swatch.Kind.PAPER, paper) } }
        }) to (if (store.flag(Settings.PRINT_ON)) store["paper"].toInt() + 1 else 0)
        else -> {
            // 收藏 first (after 无 LUT), then every LUT in its family (the kept ones again there)
            val kept = (1 until LutLibrary.count).filter { LutLibrary.isFavourite(this, it) }
            val chosen = if (store.flag(Settings.LUT_ON)) chosenLut() else 0
            val order = intArrayOf(0) + kept.toIntArray() + LutLibrary.listed(this, chosen).toIntArray()
            pickerLut = order
            pickerKept = kept.size
            val keptSet = kept.toSet()
            order.map { i ->
                LookPicker.Item(LutLibrary.name(i), kept = i in keptSet) { c -> Swatch(c).apply { show(if (i == 0) Swatch.Kind.NONE else Swatch.Kind.LUT, LutLibrary.name(i)) } }
            // the look in its own family (as positionOf): kept, it stays where it was, the
            // strip not sent to its copy in 收藏
            } to order.lastIndexOf(chosen).coerceAtLeast(0)
        }
    }
    if (lookPage != 2) { pickerLut = null; pickerKept = 0 }
    picker.onLongPress = if (lookPage == 2) { i -> toggleKept(i) } else null
    pickerTitle.text = if (lookPage == 2) "LUT · 左右滑动挑选 · 长按收藏 · 在快门上画圈调强度" else "${lookNames[lookPage]} · 左右滑动挑选 · 点画面收起"
    showPickerHint()
    // the families of this page, each with its first look
    pickerGroupOf = when (lookPage) {
        0 -> { i -> filmGroupOf(lookOf(i)) }
        1 -> { i -> FilmEngine.papers.getOrNull(i - 1)?.let { org.photoall.film.settings.LookFamilies.paper(it) } }
        else -> { i -> if (i == 0) null else if (i <= pickerKept) LutLibrary.FAVOURITES else LutLibrary.group(lookOf(i)).ifEmpty { null } }
    }
    // the films page's tabs are its families (传奇 + built-in families)
    pickerGroups = if (lookPage == 0) filmGroups() else groupsOf(items.size)
    shownPickerGroup = null
    fillPickerTabs()
    picker.show(items, selected)
    markPickerGroup(selected)
    syncLutDial()
    if (animate) {
        // the new page slides in
        picker.animate().cancel()
        picker.alpha = 0f
        picker.translationX = dp(36).toFloat()
        picker.animate().alpha(1f).translationX(0f).setStartDelay(0).setDuration(260).setInterpolator(LookPicker.EASE).start()
        picker.bloom(dp(10).toFloat(), quick = true)
    }
}

internal fun CameraActivity.showPickerHint() {
    main.removeCallbacks(fadePickerHint)
    if (pickerTitle.alpha < 1f) pickerTitle.animate().alpha(1f).setStartDelay(0).setDuration(200).start()
    main.postDelayed(fadePickerHint, 4000)
}

/** The shutter's strength ring comes in (a LUT being picked) or goes, sweeping. */
internal fun CameraActivity.syncLutDial() {
    val want = pickerOpen && lookPage == 2 && store.flag(Settings.LUT_ON) && chosenLut() != 0
    if (!lutDialDragging) lutDial.strength = store[Settings.LUT_STRENGTH]
    if (want == lutDialOn) return
    main.removeCallbacks(lutDialAway)
    lutDialOn = want
    revealLutDial(want)
}

/** The ring sweeps in, or away. */
internal fun CameraActivity.revealLutDial(want: Boolean) {
    lutDialAnim?.cancel()
    lutDialAnim = android.animation.ValueAnimator.ofFloat(lutDial.reveal, if (want) 1f else 0f).apply {
        duration = if (want) 460 else 240
        interpolator = if (want) LookPicker.EASE else android.view.animation.AccelerateInterpolator(1.4f)
        addUpdateListener { lutDial.reveal = it.animatedValue as Float; shutter.invalidate() }
        start()
    }
    if (want) {
        // the ring's glow reaches past the button: its holders must not clip it
        var holder = shutter.parent as? android.view.ViewGroup
        repeat(3) { holder?.clipChildren = false; holder?.clipToPadding = false; holder = holder?.parent as? android.view.ViewGroup }
        // the button gives a small turn as it becomes a dial
        shutter.animate().cancel()
        shutter.rotation = -20f
        shutter.animate().rotation(0f).setDuration(460).setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
    }
}

internal fun CameraActivity.animateDialActive(to: Float) {
    lutDialActiveAnim?.cancel()
    lutDialActiveAnim = android.animation.ValueAnimator.ofFloat(lutDial.active, to).apply {
        duration = if (to > 0f) 180 else 320
        addUpdateListener { lutDial.active = it.animatedValue as Float; shutter.invalidate() }
        start()
    }
}

/**
 * Circles drawn on the shutter turn the strength ring while it is out: clockwise for
 * more, anticlockwise for less, a whole turn for the whole range, so the arc's end
 * follows the finger round. The finger may wander past the button; near its centre
 * nothing turns (the angle there is noise). A tap is still the shutter.
 *
 * With the list closed a LUT in use is turned the same way: the ring comes in once the
 * finger has plainly gone round (a hasty press that slips a little is still a photo), and
 * goes a moment after it is let go.
 */
internal fun CameraActivity.lutDialTouch() = object : View.OnTouchListener {
    var downX = 0f
    var downY = 0f
    var cx = 0f
    var cy = 0f
    var lastAngle: Double? = null
    var turned = 0.0 // degrees, clockwise positive
    var start = 0f
    var lastStep = 0
    var armed = false
    override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
        val down = e.actionMasked == android.view.MotionEvent.ACTION_DOWN
        if (down) armed = lutDialOn || currentLut().first != 0
        if (!armed) return false
        val slop = android.view.ViewConfiguration.get(v.context).scaledTouchSlop
        fun angle(): Double? {
            val rx = e.rawX - cx
            val ry = e.rawY - cy
            return if (Math.hypot(rx.toDouble(), ry.toDouble()) < dp(10)) null
            else Math.toDegrees(Math.atan2(ry.toDouble(), rx.toDouble())) // screen y down: + is clockwise
        }
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                val at = IntArray(2).also { v.getLocationOnScreen(it) }
                cx = at[0] + v.width / 2f
                cy = at[1] + v.height / 2f
                downX = e.rawX; downY = e.rawY
                turned = 0.0
                lastAngle = angle()
                start = store[Settings.LUT_STRENGTH]
                lastStep = (start * 20).roundToInt()
                v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val a = angle()
                val prev = lastAngle
                if (a != null && prev != null) {
                    var d = a - prev
                    if (d > 180) d -= 360
                    if (d < -180) d += 360
                    turned += d
                }
                lastAngle = a
                val moved = Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble())
                if (!lutDialDragging && (if (lutDialOn) Math.abs(turned) > 6 || moved > slop * 2 else Math.abs(turned) > 30 && moved > slop * 2)) {
                    lutDialDragging = true
                    if (!lutDialOn) {
                        turned = 0.0 // from where the ring came in: the strength does not jump
                        main.removeCallbacks(lutDialAway)
                        revealLutDial(true)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    animateDialActive(1f)
                }
                if (lutDialDragging) {
                    val strength = (start + turned / 360.0).toFloat().coerceIn(0f, 1f)
                    lutDial.strength = strength
                    shutter.invalidate()
                    val step = (strength * 20).roundToInt() // a click every 5 %
                    if (step != lastStep) {
                        haptics.play(if (step == 0 || step == 20) Haptics.Event.LIMIT else if (step % 2 == 0) Haptics.Event.STOP else Haptics.Event.TICK)
                        lastStep = step
                    }
                    // past an end the turn does not pile up: turning back moves at once
                    if (start + turned / 360.0 > 1.0) turned = (1.0 - start) * 360.0
                    if (start + turned / 360.0 < 0.0) turned = -start * 360.0
                    val q = (strength * 100).roundToInt() / 100f
                    if (store[Settings.LUT_STRENGTH] != q) store[Settings.LUT_STRENGTH] = q
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(200)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
                if (lutDialDragging) {
                    lutDialDragging = false
                    animateDialActive(0f)
                    if (!lutDialOn) main.postDelayed(lutDialAway, 900)
                    status.text = "LUT 强度 ${(store[Settings.LUT_STRENGTH] * 100).roundToInt()}%"
                    coach?.event("lut_strength")
                } else if (e.actionMasked == android.view.MotionEvent.ACTION_UP &&
                    // with the list closed, sliding off the button takes the press back, as ever
                    (lutDialOn || abs(e.rawX - cx) < v.width / 2f + slop && abs(e.rawY - cy) < v.height / 2f + slop)) v.performClick()
            }
        }
        return true
    }
}

/** The page's families; a page without them keeps the row's room, empty (no jump in height). */
internal fun CameraActivity.fillPickerTabs() {
    pickerGroupTabs.removeAllViews()
    pickerTabScroll.scrollTo(0, 0)
    pickerTabScroll.visibility = if (pickerGroups.size < 2) View.INVISIBLE else View.VISIBLE
    fun tab(text: String, on: Boolean, strong: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        tag = text
        textSize = if (strong) 12.5f else 12f
        gravity = Gravity.CENTER
        maxLines = 1
        includeFontPadding = false
        setPadding(dp(Space.M), 0, dp(Space.M), 0)
        setOnClickListener { onClick() }
        styleTab(this, on, strong)
    }
    if (pickerGroups.size < 2) return
    for ((g, _) in pickerGroups)
        pickerGroupTabs.addView(tab(g, false, false) {
            haptics.play(Haptics.Event.SEGMENT)
            val first = pickerGroups.firstOrNull { it.first == g }?.second ?: -1
            if (first < 0) status.text = if (g == LutLibrary.USER_GROUP) "还没有自制 LUT：可在「LUT 编辑」制作后一键导入，或从文件导入 .cube" else "还没有收藏：长按一款 LUT 收藏，再长按取消"
            else picker.jumpTo(first)
        }, LinearLayout.LayoutParams(-2, dp(28)).apply { marginEnd = dp(4) })
}

internal fun CameraActivity.styleTab(v: TextView, on: Boolean, strong: Boolean) {
    v.setTextColor(if (on) 0xff1a1712.toInt() else if (strong) 0xfff2f0ea.toInt() else 0xffd8d4cc.toInt())
    v.typeface = if (on || strong) Style.medium else android.graphics.Typeface.DEFAULT
    // clear glass on the picture (see GlassKey); the family in view lit, its name in the accent
    if (on) v.setTextColor(Style.ACCENT)
    v.setShadowLayer(4f, 0f, 0f, 0xcc000000.toInt())
    v.background = org.photoall.film.ui.GlassKey.Background(resources.displayMetrics.density, 14f,
        shade = if (on) 0x4d000000 else 0x1f000000, lit = if (on) 1f else 0f)
}

/** The family of the look in the middle lights up, and its tab comes into view. */
internal fun CameraActivity.markPickerGroup(index: Int) {
    val g = pickerGroupOf(index)
    if (g == shownPickerGroup) return
    shownPickerGroup = g
    for (i in 0 until pickerGroupTabs.childCount) {
        val v = pickerGroupTabs.getChildAt(i) as? TextView ?: continue
        styleTab(v, v.tag == g, false)
        if (v.tag == g) pickerTabScroll.post {
            pickerTabScroll.smoothScrollTo((v.left - (pickerTabScroll.width - v.width) / 2).coerceAtLeast(0), 0)
        }
    }
}

/** While scrolling: the look in the middle goes to the viewfinder after a short pause. */
internal fun CameraActivity.schedulePick(index: Int) {
    pendingPick?.let { main.removeCallbacks(it) }
    val page = lookPage
    val look = lookOf(index)
    pendingPick = Runnable { pendingPick = null; applyPick(page, look) }.also { main.postDelayed(it, 160) }
}

internal fun CameraActivity.commitPick(index: Int) {
    pendingPick?.let { main.removeCallbacks(it) }
    pendingPick = null
    applyPick(lookPage, lookOf(index))
}

/** The family of the films page's look [look] (0 直出, built-in stocks, 12 传奇). */
internal fun CameraActivity.filmGroupOf(look: Int): String? {
    val stockEnd = FilmEngine.filmStocks.size
    return when {
        look > stockEnd -> LEGENDARY
        else -> FilmEngine.filmStocks.getOrNull(look - 1)?.let { org.photoall.film.settings.LookFamilies.film(it) }
    }
}

/** The films page's families, 传奇 first, each where it starts on the whole strip. */
internal fun CameraActivity.filmGroups(): List<Pair<String, Int>> {
    val firsts = LinkedHashMap<String, Int>()
    val total = FilmEngine.filmStocks.size + 1 + legendaryFilms().size
    for (i in 0 until total) filmGroupOf(i)?.let { g -> if (g !in firsts) firsts[g] = i }
    return firsts.entries.sortedBy {
        if (it.key == LEGENDARY) 0 else 1
    }.map { it.key to it.value }
}

/** The page's families and where each starts on the strip of [count] looks. */
internal fun CameraActivity.groupsOf(count: Int): List<Pair<String, Int>> {
    val firsts = LinkedHashMap<String, Int>()
    for (i in 0 until count) pickerGroupOf(i)?.let { g -> if (g !in firsts) firsts[g] = i }
    var groups = (if (lookPage == 2) firsts.entries.sortedBy { if (it.key == LutLibrary.FAVOURITES) 0 else if (it.key == LutLibrary.USER_GROUP) 1 else 2 }
        else firsts.entries)
        .map { it.key to it.value }
    // 收藏 and 我的 always on the LUT page, so they can be found before anything is kept or imported
    if (lookPage == 2) {
        if (groups.none { it.first == LutLibrary.USER_GROUP }) {
            val at = if (groups.firstOrNull()?.first == LutLibrary.FAVOURITES) 1 else 0
            groups = groups.toMutableList().apply { add(at, LutLibrary.USER_GROUP to -1) }
        }
        if (pickerKept == 0 && groups.none { it.first == LutLibrary.FAVOURITES }) {
            groups = listOf(LutLibrary.FAVOURITES to -1) + groups
        }
    }
    return groups
}

internal fun CameraActivity.lookOf(position: Int) = pickerLut?.getOrNull(position) ?: position

/** Where LUT [look] stands in its family on the strip (the wheel walks the families). */
internal fun CameraActivity.positionOf(look: Int) = pickerLut?.let { o -> o.lastIndexOf(look).takeIf { it >= 0 } } ?: look

/** A long press on the LUT strip: into 收藏, or out of it. */
internal fun CameraActivity.toggleKept(position: Int) {
    val look = lookOf(position)
    if (look == 0) return
    val order = pickerLut?.toMutableList() ?: return
    val kept = LutLibrary.toggleFavourite(this, look)
    haptics.play(Haptics.Event.LOCKED)
    status.text = if (kept) "已收藏 ${LutLibrary.name(look)}" else "已取消收藏 ${LutLibrary.name(look)}"
    // in place, nothing on screen jumps: the look's frame and star come or go, and its
    // copy in 收藏 (at the strip's start) is added or taken away under the others
    if (kept) {
        val rank = (1 until LutLibrary.count).filter { LutLibrary.isFavourite(this, it) }.indexOf(look)
        val at = 1 + rank.coerceAtLeast(0)
        order.add(at, look)
        pickerLut = order.toIntArray()
        pickerKept++
        picker.insert(at, LookPicker.Item(LutLibrary.name(look), kept = true) { c -> Swatch(c).apply { show(Swatch.Kind.LUT, LutLibrary.name(look)) } })
        picker.setKept(order.lastIndexOf(look), true)
    } else {
        val copy = order.indexOf(look)          // its copy in 收藏
        val family = order.lastIndexOf(look)    // where it stands in its family
        picker.setKept(family, false)
        if (copy != family) {
            picker.setKept(copy, false)
            val mid = picker.centered
            val after = if (mid == copy) family - 1 else if (copy < mid) mid - 1 else mid
            order.removeAt(copy)
            pickerLut = order.toIntArray()
            pickerKept--
            picker.remove(copy, after)
        }
    }
    pickerGroups = groupsOf(order.size)
    shownPickerGroup = null
    main.postDelayed({ markPickerGroup(picker.centered) }, 240)
}

/** Item [index] of the picker for [page] (0 is always "none": straight out, scan, no LUT). */
internal fun CameraActivity.applyPick(page: Int, index: Int) {
    coach?.event("pick")
    fun set(key: String, value: Float) { if (store[key] != value) store[key] = value }
    when (page) {
        0 -> {
            val stockEnd = FilmEngine.filmStocks.size
            val legs = legendaryFilms()
            val legEnd = stockEnd + legs.size
            org.photoall.film.settings.Recipe.clearFrom(this)
            if (!fromBlindBox) {
                org.photoall.film.settings.Recipe.clearBlindBox(this)
            }
            when {
                index == 0 -> org.photoall.film.settings.Recipe.switchFilm(store) { set(Settings.FILM_ON, 0f) }
                // 传奇: an Archive legendary film (ephemeral negative ID)
                index > stockEnd -> legs.getOrNull(index - stockEnd - 1)?.let { f ->
                    if (org.photoall.film.settings.FilmLab.active(store)?.id != f.id) org.photoall.film.settings.Recipe.loadFilm(store, f)
                }
                // a stock as it comes: any legendary film on that base is put down too (its look with it; the 调参台's changes stay)
                else -> org.photoall.film.settings.Recipe.switchFilm(store) {
                    set(Settings.LAB, 0f); set("film", (index - 1).toFloat()); set(Settings.FILM_ON, 1f)
                }
            }
        }
        1 -> if (index == 0) set(Settings.PRINT_ON, 0f) else { set("paper", (index - 1).toFloat()); set(Settings.PRINT_ON, 1f) }
        else -> if (index == 0) set(Settings.LUT_ON, 0f) else if (!store.flag(Settings.LUT_ON) || chosenLut() != index) pickLut(index)
    }
}

/** One half of the ISO / shutter pill: its name and value on one line. */
internal fun CameraActivity.manualChip(title: String, onClick: () -> Unit) = TextView(this).apply {
    tag = title
    includeFontPadding = false
    gravity = Gravity.CENTER
    maxLines = 1
    setPadding(dp(Space.S), 0, dp(Space.S), 0)
    Style.pressable(this)
    setOnClickListener { onClick() }
}

internal fun CameraActivity.chooseManual(key: String) {
    if (manualKey == key) return
    manualKey = key
    haptics.play(Haptics.Event.SEGMENT)
    showManual()
}

/** The chips' values and the ruler for the chosen one (ISO 100..6400, 1/8000..1 s in thirds). */
internal fun CameraActivity.showManual() {
    val iso = store[Settings.ISO].toInt()
    val shutter = store[Settings.SHUTTER].toInt()
    for ((chip, key, text) in listOf(Triple(isoChip, Settings.ISO, "${Settings.iso(iso.toFloat())}"),
        Triple(shutterChip, Settings.SHUTTER, Settings.shutterLabel(shutter.toFloat())))) {
        val on = key == manualKey
        chip.background = Style.surface(this, fill = if (on) Style.SURFACE_2 else Color.TRANSPARENT, radiusDp = 14f)
        // sizes in dp: the pill stays one line at any system font size
        chip.text = android.text.SpannableStringBuilder().apply {
            append(chip.tag as String, android.text.style.AbsoluteSizeSpan(10, true), 0)
            setSpan(android.text.style.ForegroundColorSpan(Style.TEXT_2), 0, length, 0)
            append(" ")
            val start = length
            append(text)
            setSpan(android.text.style.AbsoluteSizeSpan(13, true), start, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(if (on) Style.ACCENT else Style.TEXT), start, length, 0)
            setSpan(android.text.style.TypefaceSpan("monospace"), start, length, 0)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, length, 0)
        }
    }
    val setting = Settings.byKey.getValue(manualKey) as org.photoall.film.settings.Setting.Slider
    manualDial.range = setting.min.toInt()..setting.max.toInt()
    manualDial.labelOf = if (manualKey == Settings.ISO) { t -> if (t % 3 == 0) "${Settings.iso(t.toFloat())}" else null }
        else { t -> if (t % 3 == 0) Settings.shutterLabel(t.toFloat()).replace("1/", "") else null }
    manualDial.thirds = store[manualKey].toInt()
}

/** One third of a stop on the manual ruler; past an end, the end-stop feel. */
internal fun CameraActivity.stepManual(step: Int, key: String = manualKey) {
    val setting = Settings.byKey.getValue(key) as org.photoall.film.settings.Setting.Slider
    val wanted = store[key].toInt() + step
    if (wanted < setting.min.toInt() || wanted > setting.max.toInt()) {
        haptics.play(Haptics.Event.LIMIT)
        return
    }
    haptics.play(if (wanted % 3 == 0) Haptics.Event.STOP else Haptics.Event.TICK)
    store[key] = wanted.toFloat()
}

/**
 * Landscape: the exposure roller in auto, the ISO and shutter wheels in manual; on a
 * switch the one goes down into the body and the other comes up out of it.
 */
internal fun CameraActivity.syncExposureBlocks(animate: Boolean = true) {
    val auto = exposureBlock ?: return
    val manual = manualBlock ?: return
    val on = store.flag(Settings.MANUAL)
    isoWheel.value = store[Settings.ISO].toInt()
    shutterWheel.value = store[Settings.SHUTTER].toInt()
    if (blocksManual == on) return
    blocksManual = on
    val show = if (on) manual else auto
    val hide = if (on) auto else manual
    show.animate().cancel(); hide.animate().cancel()
    if (!animate || !auto.isAttachedToWindow) {
        show.visibility = View.VISIBLE; show.alpha = 1f; show.translationY = 0f; show.scaleY = 1f
        hide.visibility = View.INVISIBLE
        return
    }
    val d = dp(26).toFloat()
    hide.animate().alpha(0f).translationY(d).scaleY(0.9f).setStartDelay(0).setDuration(150)
        .setInterpolator(android.view.animation.AccelerateInterpolator())
        .withEndAction { hide.visibility = View.INVISIBLE; hide.translationY = 0f; hide.scaleY = 1f }.start()
    show.visibility = View.VISIBLE
    show.alpha = 0f; show.translationY = d; show.scaleY = 0.9f
    show.animate().alpha(1f).translationY(0f).scaleY(1f).setStartDelay(110).setDuration(300)
        .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
}

/**
 * The height kept free under the controls for the folded-away EV ruler (both kinds: automatic and
 * manual), so that opening it moves neither the viewfinder nor the shutter. A short screen keeps
 * the room for the picture instead; there the picture gives way while the ruler is out.
 */
internal fun CameraActivity.dialRoom(width: Int): Int {
    val shelf = dialShelf ?: return 0
    val card = cardZoom ?: return 0
    val lp = shelf.layoutParams as LinearLayout.LayoutParams
    val taken = lp.height + lp.topMargin + card.shown - dp(CARD_HEIGHT)
    return maxOf(0, dialHeight(width - controls.paddingLeft - controls.paddingRight) + dp(4) - taken)
}

/** How far (dp) the keys' row reaches up over the free height above it, for the keys at their largest. */
internal const val KEYS_REACH = 32
internal const val CARD_HEIGHT = 56 // dp, with the exposure bar out

/** From [folded] (the exposure bar away) to [out]. */
private fun between(folded: Float, out: Float, t: Float) = folded + (out - folded) * t

/**
 * The lower part of the portrait screen in its two shapes, and everything between them. The
 * exposure bar folded away: the film card and 曝光 taller and larger, the shutter large and high,
 * the album and the tools larger and further apart. The bar out: all of it draws together and the
 * bar comes out from under the card. One value moves the lot, so nothing runs ahead of the rest;
 * the viewfinder keeps its size and place ([dialRoom] gives back what the card and the bar take).
 */
internal fun CameraActivity.placeKeys(animate: Boolean) {
    val row = keysRow ?: return
    val card = cardZoom ?: return
    val shelf = dialShelf ?: return
    val to = if (evOpen) 1f else 0f
    fun put(t: Float) {
        keysAt = t
        card.set(between(1.15f, 1f, t), between(dp(60).toFloat(), dp(CARD_HEIGHT).toFloat(), t).roundToInt())
        // the keys' cells move, not the keys: their own size and turn belong to a press and to
        // the way the phone is held
        for (i in 0 until row.childCount) row.getChildAt(i).apply {
            val size = between(if (i == 1) 1.24f else 1.18f, 1f, t)
            scaleX = size; scaleY = size
            translationX = between(dp(5).toFloat(), 0f, t) * (i - 1)
            translationY = between(-dp(13).toFloat(), 0f, t)
        }
        val out = t.coerceIn(0f, 1f)
        val lp = shelf.layoutParams as LinearLayout.LayoutParams
        val full = if (out > 0f) dialHeight(shelf.width) else 0
        lp.height = (full * out).roundToInt()
        lp.topMargin = (dp(4) * out).roundToInt()
        shelf.layoutParams = lp
        for (v in listOf(dialRow, manualRow)) {
            v.alpha = ((out - 0.25f) / 0.6f).coerceIn(0f, 1f)
            v.translationY = -dp(14) * (1f - out)
        }
    }
    if (!animate) { keysMove?.cancel(); keysMove = null; put(to); showDial(); return }
    if (keysMove != null) { if (keysMoveTo == to) return } else if (keysAt == to) return
    keysMove?.cancel()
    keysMoveTo = to
    keysMove = android.animation.ValueAnimator.ofFloat(keysAt, to).apply {
        // out briskly; back with a small spring
        duration = if (evOpen) 340 else 440
        interpolator = if (evOpen) android.view.animation.PathInterpolator(0.3f, 0f, 0.1f, 1f)
            else android.view.animation.PathInterpolator(0.25f, 1.25f, 0.45f, 1f)
        addUpdateListener { put(it.animatedValue as Float) }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (keysMove === animation) { keysMove = null; showDial() }
            }
        })
        start()
    }
    showDial()
}

/** Which of the two exposure bars is there: while it folds away, until it is gone. */
internal fun CameraActivity.showDial() {
    val manual = store.flag(Settings.MANUAL)
    val there = evOpen || (dialShelf != null && keysMove != null)
    dialRow.visibility = if (!manual && there) View.VISIBLE else View.GONE
    manualRow.visibility = if (manual && there) View.VISIBLE else View.GONE
}

/** The taller of the two exposure bars, in a row [width] wide. */
private fun CameraActivity.dialHeight(width: Int): Int {
    val w = View.MeasureSpec.makeMeasureSpec(maxOf(0, width), View.MeasureSpec.EXACTLY)
    val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    return listOf(dialRow, manualRow).maxOf { it.measure(w, any); it.measuredHeight }
}

/** One child at the full width, drawn [zoom] times its size: laid out narrower, so its ends stay where they are. */
internal class Zoomed(context: android.content.Context, private val child: View) : android.view.ViewGroup(context) {
    private var zoom = 1f
    private var tall = 0

    init { clipChildren = false; addView(child) }

    /** [height] is the child's own, before [zoom]. */
    fun set(zoom: Float, height: Int) {
        if (zoom == this.zoom && height == tall) return
        this.zoom = zoom; tall = height
        requestLayout()
    }

    val shown: Int get() = (tall * zoom).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        child.measure(View.MeasureSpec.makeMeasureSpec((w / zoom).roundToInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(tall, View.MeasureSpec.EXACTLY))
        setMeasuredDimension(w, shown)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        child.pivotX = 0f; child.pivotY = 0f
        child.scaleX = zoom; child.scaleY = zoom
        child.layout(0, 0, child.measuredWidth, child.measuredHeight)
    }
}

/** Less than 1.9 times as high as it is wide (16:9 and the like). */
internal fun CameraActivity.shortScreen(): Boolean =
    windowManager.currentWindowMetrics.bounds.let { it.height() < it.width() * 1.9f }

/**
 * Flash and HDR on the left; the frame counter and settings on the right. The middle
 * stays free for a centred camera hole (the histogram switch is in the settings sheet).
 */
internal fun CameraActivity.fillTopBar(landscape: Boolean) {
    for (v in listOf(flashIcon, frameCount, frameNote, histogramIcon, settingsIcon))
        (v.parent as? android.view.ViewGroup)?.removeView(v)
    (frameCount.parent as? android.view.ViewGroup)?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    topBar.removeAllViews()
    val icon = dp(if (landscape) 40 else 48)
    topBar.addView(flashIcon, LinearLayout.LayoutParams(icon, icon))
    (studioEntry.parent as? android.view.ViewGroup)?.removeView(studioEntry)
    topBar.addView(studioEntry, LinearLayout.LayoutParams(dp(if (landscape) 84 else 96), icon).apply { marginStart = dp(4) })
    (recButton.parent as? android.view.ViewGroup)?.removeView(recButton)
    if (!landscape) topBar.addView(recButton, LinearLayout.LayoutParams(-2, dp(28)).apply { marginStart = dp(6) })
    topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
    topBar.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (landscape) {
            // a frame counter window in the top plate
            background = org.photoall.film.ui.GlassWindow(resources.displayMetrics.density)
            setPadding(dp(Space.S), 0, dp(Space.S), 0)
        }
        addView(frameCount)
        addView(frameNote, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
    }, LinearLayout.LayoutParams(-2, if (landscape) dp(32) else -1).apply { marginEnd = dp(4) })
    topBar.addView(settingsIcon, LinearLayout.LayoutParams(icon, icon))
}

/**
 * Portrait: how far down the screen content starts. The top bar shares the status
 * band with a camera hole at the side or in the middle (its items step around a side
 * hole); a wide notch in the middle would cover the bar, so then it moves below.
 */
internal fun CameraActivity.topBarClearance(insets: WindowInsets): Int {
    val cut = insets.displayCutout ?: return 0
    val width = window.decorView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    var left = dp(4)
    var right = dp(4)
    var below = 0
    for (r in cut.boundingRects) {
        if (r.top > dp(8)) continue // not at the top edge
        when {
            r.right < width * 0.4f -> left = maxOf(left, r.right + dp(4))
            r.left > width * 0.6f -> right = maxOf(right, width - r.left + dp(4))
            r.width() > width * 0.2f -> below = maxOf(below, r.bottom) // a wide notch
        }
    }
    topBar.setPadding(left, 0, right, 0)
    return below
}

/**
 * The control rows under the viewfinder: status, lenses, the film card with EV, the
 * film / paper / LUT rows when the card is open, the EV ruler, manual focus.
 */
internal fun CameraActivity.fillControls(landscape: Boolean) {
    // No animation while the layout is rebuilt: a row removed with an animation keeps its
    // old parent until the animation ends, and could not be placed anywhere else.
    val transition = controls.layoutTransition
    controls.layoutTransition = null
    try { fillControlsNow(landscape) } finally { controls.layoutTransition = transition }
}

internal fun CameraActivity.fillControlsNow(landscape: Boolean) {
    // Rows wrap each view in a fresh cell: release the views from the old ones.
    val shared = listOf(status, modeLabel, recipeCard, evButton, dialRow, manualRow, mfRow)
    for (v in shared) (v.parent as? android.view.ViewGroup)?.removeView(v)
    controls.removeAllViews()
    cardZoom = null; dialShelf = null
    if (landscape) return // the camera body holds them
    controls.setPadding(dp(if (landscape) 6 else 16), dp(Space.XS), dp(if (landscape) 6 else 16), dp(Space.XS))
    controls.apply {
        if (landscape) { // the column is narrow: status and mode get a line each
            addView(gridRow(cell(status, 1f), height = dp(24)))
            addView(gridRow(cell(modeLabel, 1f), height = dp(24)))
        } else addView(gridRow(cell(status, 1f), cell(modeLabel, 1f), height = dp(24)))
        val card = Zoomed(this@fillControlsNow, LinearLayout(this@fillControlsNow).apply {
            addView(recipeCard, LinearLayout.LayoutParams(0, -1, 1f))
            addView(evButton, LinearLayout.LayoutParams(dp(if (landscape) 72 else 84), -1).apply { marginStart = dp(8) })
        }).apply { set(1f, dp(CARD_HEIGHT)) }
        addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
        for (v in listOf(dialRow, manualRow)) { v.alpha = 1f; v.translationY = 0f }
        if (shutterHigh() || shortScreen()) {
            // the bar at the foot of the screen, or the picture giving way for it: its own movement
            cardZoom = null; dialShelf = null
            addView(dialRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(manualRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        } else {
            cardZoom = card
            dialShelf = android.widget.FrameLayout(this@fillControlsNow).apply {
                addView(dialRow, android.widget.FrameLayout.LayoutParams(-1, -2))
                addView(manualRow, android.widget.FrameLayout.LayoutParams(-1, -2))
            }
            addView(dialShelf, LinearLayout.LayoutParams(-1, 0))
        }
        addView(mfRow)
    }
}

internal fun CameraActivity.iconButton(description: String, onClick: () -> Unit) = ImageView(this).apply {
    contentDescription = description
    setPadding(dp(Space.M), dp(Space.M), dp(Space.M), dp(Space.M))
    background = Style.surface(this@iconButton, fill = Color.TRANSPARENT, radiusDp = 24f)
    setOnClickListener { onClick() }
}

/**
 * Landscape: the viewfinder gets the full height (4:3, so 4/3 of it in width) and the
 * control column what is left beside it and the shutter rail, within 196-280 dp.
 */
internal fun CameraActivity.landscapeColumnWidth(): Int {
    val dm = resources.displayMetrics
    val long = maxOf(dm.widthPixels, dm.heightPixels)
    val short = minOf(dm.widthPixels, dm.heightPixels)
    val finder = short * 4 / 3
    val spare = long - finder - dp(LANDSCAPE_RAIL_DP) - dp(40) // cutout and gaps
    return spare.coerceIn(dp(196), dp(280))
}

/** Full screen at the top: status bar hidden, swipe down to peek at it. */
internal fun CameraActivity.hideStatusBar() {
    window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // The turn animates itself (a frosted still flies into the new viewfinder): the
        // screen must change at once underneath. SEAMLESS falls back to the system's
        // crossfade or spin whenever a skin decides it cannot rotate seamlessly (RedMagic
        // does); JUMPCUT is a plain cut everywhere. Set ahead of any turn, so it has
        // reached the window manager when the orientation is requested.
        rotationAnimation = android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT
    }
    window.insetsController?.apply {
        hide(WindowInsets.Type.statusBars())
        systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}
