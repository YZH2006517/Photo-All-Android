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

/** Orientation watcher, frosted blur transition, rotation coordinate mapping, and crash recovery dialog. */

/**
 * The screen stays put when the phone turns; instead a small button appears in the
 * viewfinder corner for three seconds, upright for the way the phone is held, and
 * switches the layout when tapped. Turning back offers the way back.
 */
/** 自动横屏 is on and the screen is upright (portrait): the phone's turn is shown by the keys alone. */
internal fun CameraActivity.autoTurn() = store.flag(Settings.AUTO_TURN) &&
    resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE

/** What turns upright in 自动横屏: the round keys, the lens chips, the last photo. */
internal fun CameraActivity.turnables(): List<View> = listOf(settingsIcon, flashIcon, quickButton, facingButton, thumbnail) +
    lensButtons.map { it.second }

/** The keys turned to the phone's turn ([heldTurn]; none when 自动横屏 is off). */
internal fun CameraActivity.applyTurn(animate: Boolean) {
    val turn = if (autoTurn()) heldTurn else 0
    // upright: undo the phone's turn (90 clockwise -> the words a quarter back), the short way
    val to = when (turn) { 90 -> -90f; 180 -> 180f; 270 -> 90f; else -> 0f }
    for (v in turnables()) {
        if (v.rotation == to) continue
        v.animate().cancel()
        if (animate) v.animate().rotation(to).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        else v.rotation = to
    }
    // a photo taken now stands the way the phone is held — never mutate mid-capture burst
    if (zsl == null && !capturing) capture?.targetRotation = shotDegrees() / 90
}

/** The screen's turn a photo is taken at: the display's, or in 自动横屏 the phone's own. */
internal fun CameraActivity.shotDegrees(): Int {
    val display = (viewfinder.display?.rotation ?: android.view.Surface.ROTATION_0) * 90
    return if (display == 0 && autoTurn()) (360 - heldTurn) % 360 else display
}

internal fun CameraActivity.startOrientationWatch() {
    orientationListener = object : OrientationEventListener(this) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees == ORIENTATION_UNKNOWN) return
            // Snap with a margin so a phone held near 45 degrees does not flicker (including 180° upside-down).
            val snapped = when (degrees) {
                in 300..360, in 0..60 -> 0
                in 70..110 -> 90
                in 150..210 -> 180
                in 250..290 -> 270
                else -> return
            }
            if (snapped == orientationHeld) return
            orientationHeld = snapped
            // Always keep heldTurn synced with the real physical orientation so switching
            // portrait -> landscape -> portrait never leaves a stale 90/270 heldTurn behind.
            heldTurn = snapped
            // 自动横屏: the screen stays as it is; its keys and words turn upright, the photo
            // turns with the phone
            // (the 横屏 key is still offered: the landscape layout is a tap away)
            if (autoTurn()) {
                applyTurn(animate = true)
            }
            // Device 270 (right side up) is LANDSCAPE, 90 (left side up) REVERSE_LANDSCAPE; 180 keeps current layout.
            if (snapped == 180) return
            val wanted = when (snapped) {
                270 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                90 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            if (wanted == currentOrientation()) {
                main.removeCallbacks(hideRotate)
                rotateButton.dismiss()
                return
            }
            offeredOrientation = wanted
            rotateButton.label = if (wanted == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) "竖屏" else "横屏"
            rotateButton.toLandscape = wanted != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            // Upright for the user: undo both how the phone is held and how the UI is turned.
            val display = (viewfinder.display?.rotation ?: android.view.Surface.ROTATION_0) * 90
            rotateButton.contentRotation = ((360 - snapped - display) % 360 + 360) % 360f
            // the tour's turn step holds the offer out until it is taken
            val ms = if (coachTurn) 120_000L else 3000L
            rotateButton.appear(ms)
            main.removeCallbacks(hideRotate)
            main.postDelayed(hideRotate, ms)
        }
    }
}

/**
 * Files a shot leaves behind when it never finishes (the app closed or killed while
 * developing, a capture that failed half way): the burst's DNGs in the cache, 20-30 MB
 * each, and the JPEG being written. Anything there older than ten minutes is such a
 * leftover. Earlier builds' debug burst copies go too.
 */
internal fun CameraActivity.sweepLeftovers() = Thread {
    val old = System.currentTimeMillis() - 10 * 60_000L
    cacheDir.listFiles()?.filter { f ->
        f.isFile && f.lastModified() < old && (f.name.endsWith(".dng") || (f.name.startsWith("save") && f.name.endsWith(".jpg")))
    }?.forEach { it.delete() }
    // the debug burst copies of earlier builds
    getExternalFilesDir("bursts")?.takeIf { it.exists() }?.deleteRecursively()
}.apply { priority = Thread.MIN_PRIORITY; start() }

internal fun CameraActivity.currentOrientation() = when (viewfinder.display?.rotation) {
    android.view.Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    android.view.Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

internal fun CameraActivity.rotateTo(orientation: Int) {
    main.removeCallbacks(hideRotate)
    rotateButton.dismiss()
    chosenOrientation = orientation
    Log.i(TAG, "turn to $orientation (turning $turning)")
    // a turn that never finished (a callback a skin never delivered, the screen left
    // mid-way) must not block every later one
    if (turning && android.os.SystemClock.uptimeMillis() - turnStarted < 2500) return
    turning = true
    turnStarted = android.os.SystemClock.uptimeMillis()
    // A still of the picture frosts over it while the controls draw back; the screen
    // turns at once (no system animation) under the frost; the frosted still flies
    // from where it was on the glass into the new viewfinder, and clears to the live
    // picture there. The live viewfinder itself never moves (no stutter, no flash).
    val at = IntArray(2)
    viewfinderFrame.getLocationOnScreen(at)
    turnFrom = android.graphics.Rect(at[0], at[1], at[0] + viewfinderFrame.width, at[1] + viewfinderFrame.height)
    turnFromRotation = viewfinder.display?.rotation ?: android.view.Surface.ROTATION_0
    turnFromScreen = screenSize()
    turnFromCorner = overlay.cornerRadius
    (stage.body as? android.view.ViewGroup)?.let { turnParts(it, out = true) }
    fun frostAndTurn(still: android.graphics.Bitmap?) {
        turnStill = still?.let { frosted(it) }
        overlay.frost = turnStill
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = TURN_OUT
            addUpdateListener { overlay.frostAlpha = it.animatedValue as Float }
        }.start()
        main.postDelayed({ requestedOrientation = orientation }, TURN_OUT + 20) // fixed until the next tap
        // a half turn (landscape to landscape) brings no configuration change
        main.postDelayed(turnStuck, TURN_OUT + 900)
    }
    val vw = viewfinder.width
    val vh = viewfinder.height
    // The still is a nicety: some skins never answer PixelCopy on a camera surface, so
    // the turn goes ahead without it after a short wait.
    var went = false
    fun go(still: android.graphics.Bitmap?) {
        if (went) return
        went = true
        Log.i(TAG, "turn: still ${if (still != null) "copied" else "skipped"}")
        frostAndTurn(still)
    }
    if (vw > 0 && vh > 0) {
        val still = android.graphics.Bitmap.createBitmap(maxOf(1, vw / 4), maxOf(1, vh / 4), android.graphics.Bitmap.Config.ARGB_8888)
        main.postDelayed({ if (!went) { go(null); still.recycle() } }, 200)
        runCatching {
            android.view.PixelCopy.request(viewfinder, still, { result ->
                if (!went && result == android.view.PixelCopy.SUCCESS) go(still)
                else {
                    go(null)
                    if (!still.isRecycled) still.recycle()
                }
            }, main)
        }.onFailure {
            go(null)
            if (!still.isRecycled) still.recycle()
        }
    } else go(null)
}

/**
 * Frosted glass: the still shrunk to ~72 pixels across, box-blurred three times (close
 * to a gaussian), misted a little; drawn back up with filtering it is smooth frost.
 */
internal fun CameraActivity.frosted(still: android.graphics.Bitmap): android.graphics.Bitmap {
    val w = 72
    val h = maxOf(1, (still.height * w.toFloat() / still.width).roundToInt())
    val small = android.graphics.Bitmap.createScaledBitmap(still, w, h, true)
    if (small !== still) still.recycle()
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)
    repeat(3) {
        boxBlur(px, tmp, w, h, 3, horizontal = true)
        boxBlur(tmp, px, w, h, 3, horizontal = false)
    }
    // mist: lift toward white a little
    val mist = if (Style.palette.light) 0.20f else 0.12f
    for (i in px.indices) {
        val c = px[i]
        fun ch(v: Int) = (v + (255 - v) * mist).toInt().coerceIn(0, 255)
        px[i] = (0xff shl 24) or (ch((c shr 16) and 0xff) shl 16) or (ch((c shr 8) and 0xff) shl 8) or ch(c and 0xff)
    }
    val out = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    small.recycle()
    return out
}

/** One pass of a box blur of [radius] along rows or columns, edges clamped. */
internal fun CameraActivity.boxBlur(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int, horizontal: Boolean) {
    val lines = if (horizontal) h else w
    val len = if (horizontal) w else h
    val n = 2 * radius + 1
    for (line in 0 until lines) {
        fun at(i: Int): Int {
            val k = i.coerceIn(0, len - 1)
            return if (horizontal) src[line * w + k] else src[k * w + line]
        }
        var r = 0; var g = 0; var b = 0
        for (i in -radius..radius) {
            val c = at(i)
            r += (c shr 16) and 0xff; g += (c shr 8) and 0xff; b += c and 0xff
        }
        for (i in 0 until len) {
            val o = if (horizontal) line * w + i else i * w + line
            dst[o] = (0xff shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            val add = at(i + radius + 1)
            val sub = at(i - radius)
            r += ((add shr 16) and 0xff) - ((sub shr 16) and 0xff)
            g += ((add shr 8) and 0xff) - ((sub shr 8) and 0xff)
            b += (add and 0xff) - (sub and 0xff)
        }
    }
}

internal fun CameraActivity.rotateStill(b: android.graphics.Bitmap, degrees: Float): android.graphics.Bitmap =
    if (degrees % 360f == 0f) b
    else android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height,
        android.graphics.Matrix().apply { postRotate(degrees) }, true)

@Suppress("DEPRECATION")
internal fun CameraActivity.screenSize() = android.graphics.Point().also { windowManager.defaultDisplay.getRealSize(it) }

/**
 * Where a rectangle of the glass, in the screen's coordinates at rotation [from] on a
 * screen [size] (as it was), lies in the coordinates at rotation [to].
 */
internal fun CameraActivity.mapAcrossTurn(r: android.graphics.Rect, from: Int, to: Int, size: android.graphics.Point): android.graphics.RectF {
    val w = size.x.toFloat()
    val h = size.y.toFloat()
    fun map(x: Float, y: Float): Pair<Float, Float> = when ((to - from + 4) % 4) {
        1 -> y to (w - x)
        2 -> (w - x) to (h - y)
        3 -> (h - y) to x
        else -> x to y
    }
    val a = map(r.left.toFloat(), r.top.toFloat())
    val b = map(r.right.toFloat(), r.bottom.toFloat())
    return android.graphics.RectF(minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second))
}

/**
 * What went wrong last time, to copy and send to the developer. After repeated crashes
 * the camera has already been put on safe settings, and says which.
 */
internal fun CameraActivity.showCrashReport(report: org.photoall.film.CrashReport.Report, then: () -> Unit = {}) {
    if (report.safeMode) {
        // the heavy paths off: flash, a large develop
        store[Settings.FLASH] = 0f
        store[Settings.LONG_EDGE] = 1f
    }
    org.photoall.film.ui.CrashReportSheet.show(this, report,
        onCopied = { status.text = "报告已复制" }, onClosed = then)
}

/** A thread died and the app went on: start again what it was running. */
internal fun CameraActivity.onThreadRecovered(thread: String) {
    if (isFinishing || isDestroyed) return
    when {
        // the viewfinder's GL thread is gone: only a new screen brings it back
        thread.startsWith("GLThread") -> recreate()
        // a camera thread (the zero-lag session's, CameraX's): the camera again
        thread == "zsl" || thread.contains("camera", ignoreCase = true) -> {
            zsl?.close(wait = true); zsl = null
            bindCamera()
        }
    }
}
