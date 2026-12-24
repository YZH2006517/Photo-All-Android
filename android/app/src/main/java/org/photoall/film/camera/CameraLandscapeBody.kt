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

/** Skeuomorphic landscape film camera body, film wall, light meter, and body exposure/focus sync. */

/**
 * Before the screen is rebuilt in a new theme: the viewfinder frosts over, and the screen as
 * it is (frost and all) is kept for the new theme's entrance to take away.
 */
internal fun CameraActivity.captureForTheme(then: () -> Unit) {
    val vw = viewfinder.width
    val vh = viewfinder.height
    var went = false
    fun go(still: android.graphics.Bitmap?) {
        if (went) return
        went = true
        val frost = runCatching { still?.let { frosted(it) } }.getOrNull()
        // frosting the glass on the old screen first, so the entrance starts from it
        overlay.frost = frost
        overlay.frostAlpha = 1f
        overlay.invalidate()
        main.post {
            // the snapshot is only for the transition: whatever a phone's drawing does
            // with it (Xiaomi 15 Ultra, 0.2.2 build 77: an immutable bitmap), the theme
            // still changes, without its reveal at worst
            runCatching {
                org.photoall.film.ui.Skin.capture(window.decorView)
                // the surface draws nothing in a capture: paint the frost where the glass is
                val shot = org.photoall.film.ui.Skin.lastFrame
                if (shot != null && frost != null && shot.isMutable) {
                    val at = IntArray(2)
                    viewfinderFrame.getLocationInWindow(at)
                    android.graphics.Canvas(shot).drawBitmap(frost, null,
                        android.graphics.RectF(at[0] / 2f, at[1] / 2f, (at[0] + viewfinderFrame.width) / 2f, (at[1] + viewfinderFrame.height) / 2f),
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                }
                org.photoall.film.ui.Skin.lastFinder = frost
            }.onFailure {
                org.photoall.film.CrashReport.note(this, "换主题截图失败，跳过过渡动画", it)
                org.photoall.film.ui.Skin.lastFrame = null
                org.photoall.film.ui.Skin.lastFinder = null
            }
            then()
        }
    }
    if (vw > 0 && vh > 0 && !org.photoall.film.ui.Skin.calm) {
        val still = android.graphics.Bitmap.createBitmap(maxOf(1, vw / 4), maxOf(1, vh / 4), android.graphics.Bitmap.Config.ARGB_8888)
        main.postDelayed({ go(null) }, 200)
        runCatching { android.view.PixelCopy.request(viewfinder, still, { r -> go(if (r == android.view.PixelCopy.SUCCESS) still else null) }, main) }
            .onFailure { go(null) }
    } else go(null)
}

/** The near-full-screen look at the newest photo: grows out of the thumbnail, a tap puts it back. */
internal fun CameraActivity.showLatestLarge() {
    val root = window.decorView as? android.view.ViewGroup ?: return
    val start = IntArray(2)
    thumbnail.getLocationInWindow(start)
    val size = (thumbnail.parent as? View)?.scaleX ?: 1f // larger while the exposure bar is folded away
    val from = android.graphics.RectF(start[0].toFloat(), start[1].toFloat(), start[0] + thumbnail.width * size, start[1] + thumbnail.height * size)
    val shade = View(this).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
    val pic = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        (thumbnail.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { setImageBitmap(it) }
        contentDescription = "最新一张照片"
    }
    val holder = FrameLayout(this).apply {
        isClickable = true
        addView(shade, FrameLayout.LayoutParams(-1, -1))
        addView(pic, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(14), dp(24), dp(14), dp(24)) })
    }
    root.addView(holder, android.view.ViewGroup.LayoutParams(-1, -1))
    var closing = false
    fun shownRect(): android.graphics.RectF {
        val dr = pic.drawable ?: return android.graphics.RectF(0f, 0f, pic.width.toFloat(), pic.height.toFloat())
        val r = android.graphics.RectF(0f, 0f, dr.intrinsicWidth.toFloat(), dr.intrinsicHeight.toFloat())
        pic.imageMatrix.mapRect(r)
        r.offset(pic.left.toFloat(), pic.top.toFloat())
        return r
    }
    fun placeAt(t: Float) {
        // t 0: over the thumbnail; 1: in place. The picture's own rect scales into the thumbnail's.
        val to = shownRect()
        if (to.width() <= 0f) return
        val s = (from.width() / to.width()).coerceAtLeast(from.height() / to.height())
        val sc = s + (1 - s) * t
        pic.pivotX = to.centerX() - pic.left
        pic.pivotY = to.centerY() - pic.top
        pic.scaleX = sc
        pic.scaleY = sc
        pic.translationX = (from.centerX() - to.centerX()) * (1 - t)
        pic.translationY = (from.centerY() - to.centerY()) * (1 - t)
        shade.alpha = 0.88f * t
    }
    val open = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 380
        interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
        addUpdateListener { placeAt(it.animatedValue as Float) }
    }
    holder.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            holder.viewTreeObserver.removeOnPreDrawListener(this)
            placeAt(0f)
            open.start()
            return true
        }
    })
    holder.setOnClickListener {
        if (closing) return@setOnClickListener
        closing = true
        open.cancel()
        android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 280
            interpolator = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener { placeAt(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { root.removeView(holder) }
            })
        }.start()
    }
    // the photo itself, sharp, in place of the thumbnail once it is read
    java.util.concurrent.Executors.newSingleThreadExecutor().execute {
        val photo = runCatching { org.photoall.film.gallery.Photos.list(this).firstOrNull() }.getOrNull() ?: return@execute
        val longSide = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val big = runCatching {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, photo.uri)) { dec, info, _ ->
                val s = longSide.toFloat() / maxOf(info.size.width, info.size.height)
                if (s < 1f) dec.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            }
        }.getOrNull() ?: return@execute
        runOnUiThread { if (!closing && holder.parent != null) pic.setImageBitmap(big) }
    }
}

/** The wall of film: a roll is chosen, loaded (the animation), and the camera is ready at frame 1. */
internal fun CameraActivity.showFilmWall() {
    if (filmWall != null) return
    val wall = org.photoall.film.ui.FilmWall(this, FilmEngine.filmStocks, if (store.flag(Settings.FILM_ON)) store["film"].toInt() else -1).apply {
        onTick = { strong -> haptics.play(if (strong) Haptics.Event.STOP else Haptics.Event.TICK) }
        onInspect = { film ->
            startActivity(android.content.Intent(this@showFilmWall, org.photoall.film.ui.Cartridge3DActivity::class.java)
                .putExtra(org.photoall.film.ui.Cartridge3DActivity.EXTRA_FILM, film))
        }
        onLoadScene = { index ->
            loadScene.launch(android.content.Intent(this@showFilmWall, org.photoall.film.ui.CameraBackActivity::class.java)
                .putExtra(org.photoall.film.ui.CameraBackActivity.EXTRA_FILM, FilmEngine.filmStocks[index])
                .putExtra(org.photoall.film.ui.CameraBackActivity.EXTRA_INDEX, index))
        }
        onLoaded = { index ->
            applyPick(0, index + 1)
            bodyPrefs.edit().putInt("frame", 1).putBoolean("cocked", true).putBoolean("loaded", true).apply()
            syncFilmBody()
            hideFilmWall()
            status.text = "已装片 · 第 1 张"
        }
        onSkip = {
            bodyPrefs.edit().putBoolean("loaded", true).apply()
            hideFilmWall()
        }
    }
    filmWall = wall
    wall.setOnApplyWindowInsetsListener { v, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
    addContentView(wall, android.view.ViewGroup.LayoutParams(-1, -1))
    wall.requestApplyInsets()
}

internal fun CameraActivity.hideFilmWall() {
    filmWall?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    filmWall = null
}

/** The real lens's f-number, for turning the aperture ring into exposure. */
internal fun CameraActivity.realAperture(): Float = boundInfo?.let {
    Camera2CameraInfo.from(it).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
} ?: 1.8f

/**
 * The phone's aperture is fixed: the ring works through the sensor's gain instead, as
 * much brighter or darker as that f-stop would let in. The ASA window sets the film speed.
 */
internal fun CameraActivity.applyBodyExposure() {
    if (!store.flag(Settings.MANUAL)) enterManual()
    val n = lensBarrel.stops[lensBarrel.aperture].toFloat()
    val offset = (6.0 * Math.log(realAperture().toDouble() / n) / Math.log(2.0)).roundToInt()
    val asa = asaSteps[bodyPrefs.getInt("asa", 2).coerceIn(0, asaSteps.lastIndex)]
    store[Settings.ISO] = (asa + offset).coerceIn(0, 18).toFloat()
    speedDial.asa = Settings.iso(asa.toFloat()).toString()
}

/** The focus ring: AF at its far end, then metres from infinity to 0.5 m. */
internal fun CameraActivity.applyBodyFocus(pos: Float) {
    if (pos < 0.5f) {
        if (focusMode() != 0) store[Settings.FOCUS] = 0f
        return
    }
    val metres = floatArrayOf(Float.POSITIVE_INFINITY, 10f, 5f, 3f, 2f, 1.5f, 1f, 0.7f, 0.5f)
    val at = (pos - 1f).coerceIn(0f, 8f)
    val i = at.toInt().coerceAtMost(7)
    val f = at - i
    fun diopters(m: Float) = if (m.isInfinite()) 0f else 1f / m
    val dpt = diopters(metres[i]) + (diopters(metres[i + 1]) - diopters(metres[i])) * f
    val min = minFocusDiopters()
    if (focusMode() != 2) store[Settings.FOCUS] = 2f
    store[Settings.FOCUS_DISTANCE] = if (min > 0f) (dpt / min).coerceIn(0f, 1f) else at / 8f
}

/** Counter, lever and dial from what is set. */
internal fun CameraActivity.syncFilmBody() {
    val frame = bodyPrefs.getInt("frame", 1)
    val cocked = bodyPrefs.getBoolean("cocked", true)
    frameCounter.frame = frame
    frameCounter.locked = !cocked
    windLever.cocked = cocked
    cartridge.frame = frame
    cartridge.film = shownFilm()
    speedDial.index = ((store[Settings.SHUTTER].toInt() - 9) / 3).coerceIn(0, 10)
    speedDial.asa = Settings.iso(asaSteps[bodyPrefs.getInt("asa", 2).coerceIn(0, asaSteps.lastIndex)].toFloat()).toString()
}

/**
 * A manual exposure, kept in the develop. A RAW is developed at the reference spektrafilm's
 * exposure, its meter bringing every frame to mid-grey: right for auto, but on a manual
 * shot it undid the setting (a night scene exposed dark came out lifted, its shadows noisy;
 * vivo X200 Pro). The viewfinder's meter needle says how far the manual setting is from
 * mid-grey: that much is put back. Auto exposure, a flash, an HDR burst: 0, as before.
 */
internal fun CameraActivity.manualKept(controller: FilmExposure?, flash: Boolean, hdr: Boolean): Float {
    if (controller?.manual == null || flash || hdr) return 0f
    val key = meter?.key ?: return 0f
    if (key <= 0f) return 0f
    return (ln(key / 0.18f) / ln(2f)).coerceIn(-6f, 3f)
}

/** The meter needle: how far what the viewfinder shows is from a mid-grey exposure. */
internal fun CameraActivity.updateLightMeter() {
    val now = android.os.SystemClock.uptimeMillis()
    if (now - meterShownAt < 220) return
    meterShownAt = now
    val key = meter?.key ?: return
    if (key <= 0f) return
    lightMeter.stops = (Math.log(key / 0.18) / Math.log(2.0)).toFloat()
    // 旁轴, manual: the display's triangles
    overlay.rfMeter = if (store.flag(Settings.MANUAL)) lightMeter.stops else null
}

/**
 * The film body's side panels: what the 4:3 viewfinder leaves of the width, after the
 * system bars and the camera cutout, shared by the two, within 150..210 dp. On a narrow
 * phone the viewfinder gives up a little height rather than the panels their parts.
 */
internal fun CameraActivity.bodyColumnWidth(): Int {
    val insets = window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
    val dm = resources.displayMetrics
    val long = maxOf(dm.widthPixels, dm.heightPixels) - (insets?.let { it.left + it.right } ?: 0)
    val short = minOf(dm.widthPixels, dm.heightPixels) - (insets?.let { it.top + it.bottom } ?: 0) - dp(16)
    val spare = (long - short * 4 / 3) / 2
    return spare.coerceIn(dp(150), dp(210))
}

/** The two sides of the film body, left (lens, crank, cartridge, keys) and right (meter, dial, shutter, counter, lever). */
internal fun CameraActivity.filmSide(left: Boolean): View {
    fun detach(vararg v: View) = v.forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(Space.M), dp(Space.M), dp(Space.M), dp(Space.M))
        clipChildren = false
        background = org.photoall.film.ui.BodyPlate(resources.displayMetrics.density)
    }
    if (left) {
        detach(lensBarrel, rewindCrank, cartridge, thumbnail, quickButton, settingsIcon, recButton)
        col.addView(lensBarrel, LinearLayout.LayoutParams(-1, dp(176)))
        col.addView(LinearLayout(this).apply {
            addView(rewindCrank, LinearLayout.LayoutParams(dp(62), -1))
            addView(cartridge, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(6) })
        }, LinearLayout.LayoutParams(-1, dp(92)).apply { topMargin = dp(10) })
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        col.addView(recButton, LinearLayout.LayoutParams(-1, dp(32)).apply { topMargin = dp(8); bottomMargin = dp(8) })
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            // three keys spread over the panel's width, whatever it is
            addView(thumbnail, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(View(this@filmSide), LinearLayout.LayoutParams(0, 1, 1f))
            addView(quickButton, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(View(this@filmSide), LinearLayout.LayoutParams(0, 1, 1f))
            addView(settingsIcon, LinearLayout.LayoutParams(dp(40), dp(40)))
        }, LinearLayout.LayoutParams(-1, dp(44)))
    } else {
        detach(lightMeter, speedDial, shutter, frameCounter, facingButton, windLever, flashIcon)
        col.addView(lightMeter, LinearLayout.LayoutParams(-1, dp(26)))
        col.addView(speedDial, LinearLayout.LayoutParams(dp(124), dp(124)).apply { topMargin = dp(6); gravity = Gravity.CENTER_HORIZONTAL })
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(shutter, LinearLayout.LayoutParams(dp(68), dp(68)))
            addView(View(this@filmSide), LinearLayout.LayoutParams(0, 1, 1f))
            addView(frameCounter, LinearLayout.LayoutParams(dp(56), dp(70)))
        }, LinearLayout.LayoutParams(-1, dp(70)).apply { topMargin = dp(4) })
        col.addView(windLever, LinearLayout.LayoutParams(-1, dp(118)).apply { topMargin = dp(2) })
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(flashIcon, LinearLayout.LayoutParams(dp(40), dp(40)))
            (studioEntry.parent as? android.view.ViewGroup)?.removeView(studioEntry)
            addView(studioEntry, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
            addView(facingButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(2) })
    }
    return col
}

internal fun CameraActivity.switchRow(title: String, detail: String, on: Boolean, onToggle: () -> Unit) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    setPadding(0, dp(Space.M), 0, dp(Space.S))
    addView(LinearLayout(this@switchRow).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(14f).apply { text = title })
        addView(label(12f).apply { text = detail; setTextColor(Style.TEXT_3) })
    }, LinearLayout.LayoutParams(0, -2, 1f))
    addView(android.widget.Switch(this@switchRow).apply {
        isChecked = on
        Style.switch(this)
        setOnCheckedChangeListener { _, _ -> onToggle() }
    })
}
