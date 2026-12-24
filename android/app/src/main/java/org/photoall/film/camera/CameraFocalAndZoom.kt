@file:OptIn(ExperimentalCamera2Interop::class)

package org.photoall.film.camera

import org.photoall.film.ui.Space
import android.Manifest
import android.content.Context.MODE_PRIVATE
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

/** Focal-length catalog, multi-lens selector sheet, zoom bar & pinch zoom, tap-to-focus, and EV compensation. */

/** A lens the user can pick: which camera to bind and the zoom ratio that selects it. */
internal class LensOption(val camera: CameraInfo, val zoom: Float, val ratio: Float, val physicalId: String? = null)

/** How far [o]'s camera can zoom, as a magnification of the main lens. */
internal fun CameraActivity.reachOf(o: LensOption): Float {
    val max = o.camera.zoomState.value?.maxZoomRatio ?: o.zoom
    return max * o.ratio / o.zoom
}

/**
 * The format a focal length shoots: RAW only from the main camera at 1x with RAW on (and the
 * phone giving it); every other focal length JPEG.
 */
internal fun CameraActivity.formatOf(o: LensOption, main: CameraInfo?): String {
    if (!store.flag(Settings.RAW)) return "JPEG"
    if (o.camera !== main || o.physicalId != null || abs(o.zoom - 1f) >= 0.05f) return "JPEG"
    val id = Camera2CameraInfo.from(o.camera).cameraId
    if (getSharedPreferences("camera_quirks", MODE_PRIVATE).getBoolean("raw_unusable_$id", false)) return "JPEG"
    // bound on it now: what the camera really gives
    val bound = zsl?.cameraId ?: camera?.let { Camera2CameraInfo.from(it.cameraInfo).cameraId }
    if (bound == id && !lensJpeg) return if (rawCapture) "RAW" else "JPEG"
    return "RAW"
}

/** What a detected lens is, in a word. */
internal fun CameraActivity.lensKind(o: LensOption, main: CameraInfo?): String = when {
    o.ratio < 0.85f -> "超广角"
    o.camera === main && o.physicalId == null && abs(o.zoom - 1f) < 0.05f -> "主摄"
    o.camera === main && o.physicalId == null -> "主摄变焦"
    o.ratio > 1.4f -> "长焦"
    else -> "镜头"
}

/**
 * The user's focal lengths as lens options: each by the nearest lens at or below it, zoomed
 * (a 50 by the main camera at 2.1x, an 85 by a 3x telephoto at 1.2x). One out of this phone's
 * reach (another phone's list, a damaged pref) is skipped, never clamped onto a wrong button.
 */
internal fun CameraActivity.customOptions(detected: List<LensOption>): List<Pair<Int, LensOption?>> {
    if (referenceMm <= 0f) return emptyList()
    return FocalLengths.custom(this).map { mm ->
        val r = mm / referenceMm
        val base = detected.filter { it.ratio <= r * 1.001f && reachOf(it) >= r * 0.999f }.maxByOrNull { it.ratio }
        mm to base?.let { b -> LensOption(b.camera, b.zoom * r / b.ratio, r) }
    }
}

/** The row under the viewfinder: detected lenses and the user's own, less the hidden; never empty. */
internal fun CameraActivity.shownOptions(detected: List<LensOption>): List<LensOption> {
    if (front || detected.isEmpty()) return detected
    val all = detected.toMutableList()
    for ((_, o) in customOptions(detected)) {
        if (o == null || all.any { abs(it.ratio / o.ratio - 1f) < FocalLengths.SAME }) continue
        all += o
    }
    val hidden = FocalLengths.hidden(this)
    val shown = all.filter { focalOf(it.ratio) !in hidden }.sortedBy { it.ratio }
    if (shown.isNotEmpty()) return shown
    // everything hidden (a damaged pref): the main camera at least
    val provider = provider ?: return detected
    val main = mainCamera(lenses(provider))
    return listOfNotNull(detected.firstOrNull { it.camera === main && abs(it.zoom - 1f) < 0.05f } ?: detected.firstOrNull())
}

/**
 * 焦段: the lenses this phone has, ticked to show under the viewfinder; the user's own focal
 * lengths, added by typing (checked: a number, within the phone's reach, not one already
 * there, at most eight) or from the usual ones; each ticked, or taken off.
 */
internal fun CameraActivity.showFocalLengths() {
    val provider = provider ?: return
    if (front) {
        android.widget.Toast.makeText(this, "先切换到后置镜头，再设置焦段", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(Space.M)) }
    val main = mainCamera(lenses(provider))
    var draft = ""
    var error: String? = null

    fun apply() { buildZoomButtons() }

    fun render() {
        root.removeAllViews()
        val detected = lensOptions(provider)
        if (detected.isEmpty() || referenceMm <= 0f) {
            root.addView(TextView(this).apply {
                text = "读不出这台手机的镜头焦距，暂时不能设置。"; textSize = 14f; setTextColor(Style.TEXT_2)
            })
            return
        }
        val hidden = FocalLengths.hidden(this).toMutableSet()
        val custom = customOptions(detected)
        val lo = detected.minOf { focalOf(it.ratio) }
        val hi = (referenceMm * detected.maxOf { reachOf(it) }).roundToInt().coerceAtMost(1000)
        // ticked: what the row really shows (a damaged pref that hid everything still shows the main)
        val visible = shownOptions(detected).map { focalOf(it.ratio) }.toSet()
        val shownCount = visible.size

        fun caption(t: String) = TextView(this).apply {
            text = t; textSize = 13f; setTextColor(Style.TEXT_2); typeface = Style.medium
            setPadding(dp(Space.XS), dp(Space.M), 0, dp(Space.S))
        }
        fun box() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Style.surface(this@showFocalLengths, fill = Style.SURFACE, radiusDp = 16f, stroke = Style.HAIRLINE)
        }
        /** A focal length's row: its tick, the number, what makes it, and (the user's own) a delete. */
        fun row(box: LinearLayout, mm: Int, detail: String, reachable: Boolean, format: String?, onDelete: (() -> Unit)?) {
            if (box.childCount > 0) box.addView(Style.hairline(this), LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(16) })
            val on = reachable && mm in visible
            box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(54)
                setPadding(dp(Space.L), dp(Space.S), dp(Space.S), dp(Space.S))
                Style.pressable(this)
                addView(TextView(this@showFocalLengths).apply {
                    text = if (on) "✓" else ""
                    gravity = Gravity.CENTER; textSize = 13f; typeface = Style.medium
                    setTextColor(Style.ON_ACCENT)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        if (on) setColor(Style.ACCENT) else setStroke(dp(1).coerceAtLeast(1) + 1, Style.TEXT_3)
                    }
                }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
                addView(TextView(this@showFocalLengths).apply {
                    text = "$mm"; textSize = 18f; typeface = Style.medium
                    setTextColor(if (reachable) Style.TEXT else Style.TEXT_3)
                    Style.numeric(this)
                }, LinearLayout.LayoutParams(dp(52), -2))
                addView(TextView(this@showFocalLengths).apply {
                    text = detail; textSize = 12.5f; setTextColor(Style.TEXT_2)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                // the format this focal length shoots
                if (format != null) addView(TextView(this@showFocalLengths).apply {
                    text = format; textSize = 10.5f; typeface = Style.medium; gravity = Gravity.CENTER
                    letterSpacing = 0.06f
                    val raw = format == "RAW"
                    setTextColor(if (raw) Style.ON_ACCENT else Style.TEXT_2)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        if (raw) setColor(Style.ACCENT) else setStroke(dp(1), Style.TEXT_3)
                    }
                    setPadding(dp(Space.S), dp(Space.XXS), dp(Space.S), dp(Space.XXS))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8); marginEnd = if (onDelete == null) dp(8) else 0 })
                if (onDelete != null) addView(TextView(this@showFocalLengths).apply {
                    text = "✕"; textSize = 14f; setTextColor(Style.TEXT_2); gravity = Gravity.CENTER
                    contentDescription = "删除 $mm mm"
                    setOnClickListener { onDelete() }
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                setOnClickListener {
                    if (!reachable) return@setOnClickListener
                    if (on) {
                        if (shownCount <= 1) {
                            error = "至少留一个焦段在取景框下方"
                            return@setOnClickListener render()
                        }
                        hidden += mm
                    } else hidden -= mm
                    error = null
                    FocalLengths.setHidden(this@showFocalLengths, hidden)
                    haptics.play(Haptics.Event.SEGMENT)
                    apply(); render()
                }
            })
        }

        root.addView(TextView(this).apply {
            text = "勾选的焦段会显示在取景框下方。自定义的焦段用离它最近、比它广的镜头变焦得到。右边标着每个焦段拍出来是 RAW 还是 JPEG：RAW 只来自主摄 1 倍。"
            textSize = 13f; setTextColor(Style.TEXT_2); setLineSpacing(0f, 1.2f)
            setPadding(dp(Space.XS), 0, dp(Space.XS), 0)
        })

        root.addView(caption("这台手机的镜头"))
        val lensBox = box()
        for (o in detected) {
            val z = if (abs(o.zoom - 1f) < 0.05f) "" else " · ${zoomText(o.zoom)}"
            row(lensBox, focalOf(o.ratio), lensKind(o, main) + z, true, formatOf(o, main), null)
        }
        root.addView(lensBox, LinearLayout.LayoutParams(-1, -2))

        root.addView(caption("自定义焦段"))
        if (custom.isNotEmpty()) {
            val customBox = box()
            for ((mm, o) in custom) {
                val base = o?.let { opt -> detected.filter { it.camera === opt.camera && it.ratio <= opt.ratio * 1.001f }.maxByOrNull { it.ratio } }
                val detail = when {
                    o == null -> "这台手机拍不到这个焦段"
                    detected.any { it !== o && abs(it.ratio / o.ratio - 1f) < FocalLengths.SAME } -> "和手机自带的镜头重合"
                    else -> (base?.let { lensKind(it, main) } ?: "变焦") + " · 变焦到 ${zoomText(o.zoom)}"
                }
                row(customBox, mm, detail, o != null, o?.let { formatOf(it, main) }, onDelete = {
                    FocalLengths.setCustom(this, FocalLengths.custom(this).filter { it != mm })
                    error = null
                    haptics.play(Haptics.Event.SEGMENT)
                    apply(); render()
                })
            }
            root.addView(customBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        // typing one in
        fun add(text: String) {
            val taken = detected.map { focalOf(it.ratio) } + FocalLengths.custom(this)
            val result = FocalLengths.check(text, lo, hi, taken, FocalLengths.custom(this).size)
            val mm = result.mm
            if (mm == null) { error = result.error; draft = text; haptics.play(Haptics.Event.LIMIT); return render() }
            FocalLengths.setCustom(this, FocalLengths.custom(this) + mm)
            FocalLengths.setHidden(this, FocalLengths.hidden(this) - mm)
            error = null; draft = ""
            haptics.play(Haptics.Event.SEGMENT)
            apply(); render()
        }
        val field = android.widget.EditText(this).apply {
            setText(draft)
            setSelection(draft.length)
            hint = "如 50"
            textSize = 16f
            setTextColor(Style.TEXT); setHintTextColor(Style.TEXT_3)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(4))
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            background = Style.surface(this@showFocalLengths, fill = Style.SURFACE, radiusDp = 12f, stroke = Style.HAIRLINE)
            setPadding(dp(Space.M), 0, dp(Space.M), 0)
            setOnEditorActionListener { v, _, _ -> add(v.text.toString()); true }
            // after a refusal the field keeps the finger's place: focus and keyboard stay
            if (error != null) post {
                requestFocus()
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(field, LinearLayout.LayoutParams(0, dp(46), 1f))
            addView(TextView(this@showFocalLengths).apply {
                text = "mm"; textSize = 14f; setTextColor(Style.TEXT_2); setPadding(dp(Space.S), 0, dp(Space.S), 0)
            })
            addView(TextView(this@showFocalLengths).apply {
                text = "添加"; textSize = 14f; typeface = Style.medium; gravity = Gravity.CENTER
                setTextColor(Style.ON_ACCENT)
                background = Style.surface(this@showFocalLengths, fill = Style.ACCENT, radiusDp = 12f)
                Style.pressable(this)
                setOnClickListener { add(field.text.toString()) }
            }, LinearLayout.LayoutParams(dp(72), dp(46)))
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = error ?: "可以填 $lo–$hi mm，最多 ${FocalLengths.MAX_CUSTOM} 个"
            textSize = 12.5f
            setTextColor(if (error != null) 0xffe5534b.toInt() else Style.TEXT_3)
            setPadding(dp(Space.XS), dp(Space.S), 0, 0)
        })
        // the usual ones, one tap each
        val taken = detected.map { focalOf(it.ratio) } + FocalLengths.custom(this)
        val usual = listOf(28, 35, 40, 50, 58, 75, 85, 105, 135).filter { mm -> mm in lo..hi && taken.none { FocalLengths.same(it, mm) } }
        if (usual.isNotEmpty() && FocalLengths.custom(this).size < FocalLengths.MAX_CUSTOM) {
            root.addView(android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(LinearLayout(this@showFocalLengths).apply {
                    for (mm in usual) addView(TextView(this@showFocalLengths).apply {
                        text = "+ $mm"; textSize = 13f; setTextColor(Style.TEXT); gravity = Gravity.CENTER
                        Style.numeric(this)
                        background = Style.surface(this@showFocalLengths, fill = Style.SURFACE_2, radiusDp = 16f)
                        setPadding(dp(Space.M), 0, dp(Space.M), 0)
                        Style.pressable(this)
                        setOnClickListener { add("$mm") }
                    }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(8) })
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }
    render()
    org.photoall.film.ui.Sheet(this, "焦段", android.widget.ScrollView(this).apply { addView(root) }, fixedHeight = 0.78f).show()
}

/** A magnification of the main lens as a 35 mm focal length (0.6x of 23 mm is 14). */
internal fun CameraActivity.focalOf(ratio: Float) = if (referenceMm > 0f) (referenceMm * ratio).roundToInt() else (ratio * 24).roundToInt()

/** The tapped lens lights at once; the camera's own report (updateZoom) follows. */
internal fun CameraActivity.markLens(option: LensOption) {
    for ((o, b) in lensButtons) b.show(focalOf(o.ratio), o === option)
    lensWell.show(lensButtons.map { focalOf(it.first.ratio).toString() },
        lensButtons.indexOfFirst { it.first === option }.coerceAtLeast(0), focalOf(option.ratio).toString())
}

/**
 * A lens switch that opens the camera again: the picture frosts over (a still of it), and
 * clears with the first frame of the new lens, instead of freezing and jumping. Without a
 * still (PixelCopy unanswered) the bind goes ahead as before.
 */
internal fun CameraActivity.rebindForLens() {
    if (flipping || turning || lensFrosting || overlay.frost != null) { bindCamera(); return }
    lensFrosting = true
    var done = false
    var revealed = false
    fun reveal() {
        if (revealed) return
        revealed = true
        lensFrosting = false
        viewfinder.onSessionFrame = null
        android.animation.ValueAnimator.ofFloat(overlay.frostAlpha, 0f).apply {
            duration = 260
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { overlay.frostAlpha = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!flipping && !turning) { overlay.frost = null; overlay.frostAlpha = 0f }
                }
            })
            start()
        }
    }
    fun go(still: android.graphics.Bitmap?) {
        if (done) return
        done = true
        val frost = runCatching { still?.let { frosted(it) } }.getOrNull()
        if (frost != null) {
            overlay.frost = frost
            overlay.frostAlpha = 1f
            viewfinder.onSessionFrame = { main.postDelayed({ reveal() }, 60) }
            main.postDelayed({ reveal() }, 3000) // a lens slow to come: uncovered all the same
        } else {
            lensFrosting = false
        }
        bindCamera()
    }
    val vw = viewfinder.width
    val vh = viewfinder.height
    if (vw <= 0 || vh <= 0) return go(null)
    val still = android.graphics.Bitmap.createBitmap(maxOf(1, vw / 4), maxOf(1, vh / 4), android.graphics.Bitmap.Config.ARGB_8888)
    main.postDelayed({ if (!done) { go(null); still.recycle() } }, 120)
    runCatching {
        android.view.PixelCopy.request(viewfinder, still, { result ->
            if (!done && result == android.view.PixelCopy.SUCCESS) go(still)
            else {
                go(null)
                if (!still.isRecycled) still.recycle()
            }
        }, main)
    }.onFailure {
        go(null)
        if (!still.isRecycled) still.recycle()
    }
}

internal fun CameraActivity.selectLens(option: LensOption) {
    haptics.play(Haptics.Event.SEGMENT)
    markLens(option)
    // RAW from the lens itself, not the main sensor cropped: pin it (or unpin) and bind again
    // another lens than the main camera: JPEG (see lensJpeg); a change of format binds again
    val jpeg = !onMain(option)
    // the lens to compare with what the camera reports: a listed lens, not a zoom stop
    val mainCam = provider?.let { mainCamera(lenses(it)) }
    lensExpected = option.physicalId ?: Camera2CameraInfo.from(option.camera).cameraId.takeIf { option.camera !== mainCam }
    if (jpeg && store.flag(Settings.RAW) && toldLens.add("jpeg"))
        android.widget.Toast.makeText(this, "RAW 只用主摄（1 倍）拍；其他焦段拍 JPEG", android.widget.Toast.LENGTH_LONG).show()
    if (jpeg != lensJpeg && store.flag(Settings.RAW)) {
        lensJpeg = jpeg
        lensId = Camera2CameraInfo.from(option.camera).cameraId
        pendingZoom = option.zoom
        rebindForLens()
        return
    }
    if (jpeg != lensJpeg) { lensJpeg = jpeg; applyCameraOptions() }
    zsl?.let { session ->
        val id = Camera2CameraInfo.from(option.camera).cameraId
        if (id == session.cameraId) {
            session.zoomTo(option.zoom)
            updateZoom()
        } else {
            lensId = id
            pendingZoom = option.zoom
            rebindForLens()
        }
        return
    }
    val camera = camera ?: return
    val id = Camera2CameraInfo.from(option.camera).cameraId
    if (id == Camera2CameraInfo.from(camera.cameraInfo).cameraId) { zoomAsked = option.zoom; camera.cameraControl.setZoomRatio(option.zoom) }
    else {
        lensId = id
        pendingZoom = option.zoom
        rebindForLens()
    }
}

/** The bound camera's zoom now and its range: from the session's camera, or CameraX's. */
internal fun CameraActivity.zoomNow(): Triple<Float, Float, Float>? {
    zsl?.let { session ->
        // Android 11+ only (CONTROL_ZOOM_RATIO); before it the session does not zoom
        val range = if (android.os.Build.VERSION.SDK_INT >= 30) session.characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        return Triple(session.zoom, range?.lower ?: 1f, range?.upper ?: 1f)
    }
    val state = camera?.cameraInfo?.zoomState?.value ?: return null
    return Triple(state.zoomRatio, state.minZoomRatio, state.maxZoomRatio)
}

internal fun CameraActivity.zoomTo(z: Float) {
    zsl?.let { session -> session.zoomTo(z); updateZoom(); return }
    zoomAsked = z
    camera?.cameraControl?.setZoomRatio(z)
}

/** The lens buttons give way to the ruler; false when there is nothing to zoom. */
internal fun CameraActivity.beginZoomBar(): Boolean {
    if (pickerOpen) return false
    val (z, lo, hi) = zoomNow() ?: return false
    if (hi <= lo * 1.01f) return false
    val id = zsl?.cameraId ?: camera?.let { Camera2CameraInfo.from(it.cameraInfo).cameraId } ?: return false
    val mine = lensButtons.map { it.first }.filter { Camera2CameraInfo.from(it.camera).cameraId == id }
    // millimetres per unit of this camera's zoom: its lenses' ratios over their zooms
    val scale = mine.firstOrNull()?.let { it.ratio / it.zoom } ?: 1f
    val mmPerZoom = if (referenceMm > 0f) referenceMm * scale else 24f * scale
    main.removeCallbacks(hideZoomBar)
    zoomBar.animate().cancel()
    zoomBar.lo = lo
    // past the longest lens, a doubling more is enough on the ruler
    zoomBar.hi = minOf(hi, maxOf((mine.maxOfOrNull { it.zoom } ?: 1f) * 2f, lo * 4f))
    zoomBar.stops = mine.map { it.zoom to focalOf(it.ratio) }
    zoomBar.mmPerZoom = mmPerZoom
    zoomBar.zoom = z
    zoomBarFrom = zoomBar.zoom
    zoomBarStop = -1
    zoomBar.visibility = View.VISIBLE
    zoomBar.animate().alpha(1f).setDuration(140).start()
    coach?.event("zoom_bar")
    for (v in listOf(lensRow, facingButton)) v.animate().alpha(0f).setDuration(120).withEndAction { v.visibility = View.INVISIBLE }.start()
    haptics.play(Haptics.Event.SEGMENT)
    return true
}

/** The finger [dx] pixels from where the slide began: the zoom follows, a tick at each lens. */
internal fun CameraActivity.slideZoomBar(dx: Float) {
    val z = zoomBar.dragged(zoomBarFrom, dx)
    val near = zoomBar.stops.indexOfFirst { abs(it.first / z - 1f) < 0.02f }
    if (near >= 0 && near != zoomBarStop) haptics.play(Haptics.Event.TICK)
    zoomBarStop = near
    zoomBar.zoom = z
    zoomTo(z)
}

internal fun CameraActivity.endZoomBar() {
    main.removeCallbacks(hideZoomBar)
    main.postDelayed(hideZoomBar, 1500)
    settleZoomLens()
}

/**
 * After the ruler or a pinch, on the main camera: zoomed to a telephoto's reach (or wider
 * than the main lens) the shot goes over to JPEG, as the focal-length buttons do, so the
 * phone itself can switch to the lens for it; back near 1x, RAW again. Before this the
 * RAW session stayed on the main sensor and only cropped it, whatever the zoom.
 * Done when the fingers lift (a change of format binds the camera again, about a second).
 */
internal fun CameraActivity.settleZoomLens() {
    if (front || !store.flag(Settings.RAW)) return
    val z = (if (zsl == null) zoomAsked else null) ?: zoomNow()?.first ?: return
    val provider = provider ?: return
    val mainCam = mainCamera(lenses(provider)) ?: return
    val mainId = Camera2CameraInfo.from(mainCam).cameraId
    val id = zsl?.cameraId ?: camera?.let { Camera2CameraInfo.from(it.cameraInfo).cameraId } ?: return
    if (id != mainId) return // another lens: JPEG already, by its button
    val jpeg = z >= TELE_FROM || z <= 0.9f
    if (jpeg == lensJpeg) return
    if (jpeg && toldLens.add("jpeg"))
        android.widget.Toast.makeText(this, "RAW 只用主摄（1 倍）拍；变焦到其他焦段拍 JPEG，由手机自己切换镜头", android.widget.Toast.LENGTH_LONG).show()
    lensJpeg = jpeg
    lensExpected = null
    lensId = id
    pendingZoom = z
    rebindForLens()
}

internal fun CameraActivity.zoomBy(factor: Float) {
    zsl?.let { session ->
        // Android 11+ only (CONTROL_ZOOM_RATIO); before it the session does not zoom
        val range = if (android.os.Build.VERSION.SDK_INT >= 30) session.characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        val lo = range?.lower ?: 1f
        val hi = range?.upper ?: 1f
        session.zoomTo((session.zoom * factor).coerceIn(lo, hi))
        updateZoom()
        return
    }
    val camera = camera ?: return
    val state = camera.cameraInfo.zoomState.value ?: return
    // from the zoom last asked for: the camera's own state lags a frame or more behind
    val from = zoomAsked ?: state.zoomRatio
    val z = (from * factor).coerceIn(state.minZoomRatio, state.maxZoomRatio)
    zoomAsked = z
    camera.cameraControl.setZoomRatio(z)
}

/** Shows the current magnification and highlights the lens it sits on. */
internal fun CameraActivity.updateZoom() {
    val session = zsl
    val camera = camera
    if (session == null && camera == null) return
    val zoom = session?.zoom ?: camera!!.cameraInfo.zoomState.value?.zoomRatio ?: 1f
    val id = session?.cameraId ?: Camera2CameraInfo.from(camera!!.cameraInfo).cameraId
    val mine = lensButtons.filter { Camera2CameraInfo.from(it.first.camera).cameraId == id }
    val active = mine.lastOrNull { it.first.zoom <= zoom * 1.01f } ?: mine.firstOrNull()
    val scale = active?.let { it.first.ratio / it.first.zoom } ?: 1f
    zoomLabel.text = zoomText(zoom * scale)
    overlay.rfFocal = focalOf(zoom * scale)
    // the lens in use shows where the zoom really is (pinching between lenses)
    for ((option, b) in lensButtons) {
        val inUse = option === active?.first
        b.show(focalOf(if (inUse) zoom * scale else option.ratio), inUse)
    }
    lensWell.show(lensButtons.map { focalOf(it.first.ratio).toString() },
        lensButtons.indexOfFirst { it.first === active?.first }.coerceAtLeast(0), focalOf(zoom * scale).toString())
}

internal fun CameraActivity.zoomText(ratio: Float) =
    if (ratio < 0.995f || (ratio * 10).roundToInt() % 10 != 0) "%.1f×".format(ratio) else "%.0f×".format(ratio)

/** Focus (and meter) at view point (x, y); [lock] holds the focus found (a double tap). */
internal fun CameraActivity.focusAt(x: Float, y: Float, lock: Boolean = false) {
    zsl?.let { session ->
        val controller = exposure ?: return
        val u = (x / viewfinder.width).toDouble()
        val v = (y / viewfinder.height).toDouble()
        if (controller.filmRules && controller.metering != 0) {
            controller.focusX = u
            controller.focusY = v
            controller.push()
        }
        val mode = if (focusMode() == 2) 2 else if (lock) 1 else focusMode()
        if (mode == 2) return overlay.showFocus(x, y, ViewfinderOverlay.Focus.Metering)
        overlay.showFocus(x, y, ViewfinderOverlay.Focus.Focusing)
        // AF-L holds the focus found until the next tap or a mode change.
        session.focus(controller.regionAt(u, v), lock = mode == 1) { ok ->
            main.post {
                showFocusResult(x, y, when {
                    ok != true -> ViewfinderOverlay.Focus.Failed
                    mode == 1 -> ViewfinderOverlay.Focus.Locked
                    else -> ViewfinderOverlay.Focus.Focused
                })
            }
        }
        return
    }
    val camera = camera ?: return
    val factory = DisplayOrientedMeteringPointFactory(viewfinder.display, camera.cameraInfo,
        viewfinder.width.toFloat(), viewfinder.height.toFloat())
    val controller = exposure
    val filmMetering = controller != null && controller.filmRules && controller.metering != 0
    if (filmMetering) {
        // Film rules set the metering pattern; spot metering follows the tap.
        controller!!.focusX = (x / viewfinder.width).toDouble()
        controller.focusY = (y / viewfinder.height).toDouble()
        controller.push()
    }
    val mode = if (focusMode() == 2) 2 else if (lock) 1 else focusMode()
    // With a film metering pattern the HAL only gets the AF part of the tap; manual
    // focus gets no AF at all.
    var flags = if (filmMetering) FocusMeteringAction.FLAG_AF
    else FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB
    if (mode == 2) flags = flags and FocusMeteringAction.FLAG_AF.inv()
    if (flags and FocusMeteringAction.FLAG_AF == 0) {
        overlay.showFocus(x, y, ViewfinderOverlay.Focus.Metering)
        if (flags == 0) return
    } else overlay.showFocus(x, y, ViewfinderOverlay.Focus.Focusing)
    val builder = FocusMeteringAction.Builder(factory.createPoint(x, y), flags)
    if (mode == 1) builder.disableAutoCancel() // AF-L: hold until the next tap or mode change
    val result = camera.cameraControl.startFocusAndMetering(builder.build())
    if (flags and FocusMeteringAction.FLAG_AF == 0) return
    result.addListener({
        // A newer tap cancels this one: its future fails, and its mark has moved on.
        val ok = runCatching { result.get().isFocusSuccessful }.getOrNull() ?: return@addListener
        showFocusResult(x, y, when {
            !ok -> ViewfinderOverlay.Focus.Failed
            mode == 1 -> ViewfinderOverlay.Focus.Locked
            else -> ViewfinderOverlay.Focus.Focused
        })
    }, mainExecutor)
}

/** A tap's focus scan settled: the mark, and a short confirmation in the hand. */
internal fun CameraActivity.showFocusResult(x: Float, y: Float, state: ViewfinderOverlay.Focus) {
    overlay.showFocus(x, y, state)
    haptics.play(when (state) {
        ViewfinderOverlay.Focus.Failed -> Haptics.Event.FOCUS_FAILED
        ViewfinderOverlay.Focus.Locked -> Haptics.Event.LOCKED
        else -> Haptics.Event.FOCUSED
    })
}

/** Live histogram on the viewfinder when enabled (computed by the preview meter). */
internal fun CameraActivity.applyHistogram(m: PreviewMeter) {
    if (store.flag(Settings.HISTOGRAM)) m.onHistogram = { h -> main.post { overlay.histogram = h } }
    else {
        m.onHistogram = null
        overlay.histogram = null
    }
}

/** Exposure bias in thirds of a stop, sent as the phone AE's compensation. */
internal fun CameraActivity.changeEv(step: Int) {
    coach?.event("ev")
    val controller = exposure ?: return
    if (store.flag(Settings.MANUAL)) return
    val wanted = (evStops * 3).roundToInt() + step
    val thirds = wanted.coerceIn(-9, 9)
    haptics.play(when {
        thirds != wanted -> Haptics.Event.LIMIT
        thirds % 3 == 0 -> Haptics.Event.STOP
        else -> Haptics.Event.TICK
    })
    if (thirds != wanted) return
    evStops = thirds / 3.0
    controller.evStops = sensorEv()
    controller.push()
    syncFinderEv()
    if (evOnFilm() && evStops != 0.0 && !layoutPrefs.getBoolean("ev_film_told", false)) {
        layoutPrefs.edit().putBoolean("ev_film_told", true).apply()
        android.widget.Toast.makeText(this, "拍 RAW 时，EV 调的是胶片曝光：冲洗时加减，高光不会因此被切掉",
            android.widget.Toast.LENGTH_LONG).show()
    }
    updateLabels()
}

/**
 * Where the EV dial acts. A RAW is developed at the reference's own exposure (its meter
 * brings every frame to mid-grey), which undid a compensation given to the sensor and kept
 * only its harm (a frame pushed brighter had its highlights clipped, and came out no
 * brighter): for a RAW, the dial is the film's exposure, added in the develop, the sensor
 * left as metered. A JPEG, already a finished picture, keeps it on the sensor. Manual
 * exposure has its own rule (manualKept).
 */
internal fun CameraActivity.evOnFilm() = rawCapture && !store.flag(Settings.MANUAL)

internal fun CameraActivity.sensorEv() = if (evOnFilm()) 0.0 else evStops

/** The EV the develop adds for the dial, at the shot. */
internal fun CameraActivity.filmEv() = if (evOnFilm()) evStops.toFloat() else 0f

/** The viewfinder shows what the photo will be: its own setting, plus the dial when it acts on the film. */
internal fun CameraActivity.syncFinderEv() {
    viewfinder.exposure = store[Settings.FINDER_EV]
    viewfinder.filmEv = filmEv()
}

internal fun CameraActivity.updateLabels() {
    if (isShutterReady()) syncLutDial()
    val filmOn = store.flag(Settings.FILM_ON)
    val printOn = store.flag(Settings.PRINT_ON)
    val paper = FilmEngine.papers[store["paper"].toInt().coerceIn(0, FilmEngine.papers.lastIndex)]
    val lut = currentLut()
    // The card: the page in view (film, paper or LUT).
    val shownStock = if (filmOn) shownFilm() else null
    if (lookPage == 0 && canister.stock != shownStock && canister.isAttachedToWindow) {
        // a new roll goes in: the cartridge drops in with a small bounce
        canister.scaleX = 0.7f; canister.scaleY = 0.7f; canister.alpha = 0.2f; canister.translationY = -dp(6).toFloat()
        canister.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f).setDuration(340)
            .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
    }
    canister.stock = shownStock
    fillCard(filmOn, printOn, paper, lut)
    val guides = store[Settings.GUIDES].toInt().coerceIn(0, Settings.guideNames.lastIndex)
    val fmtIdx = currentFormat()
    val fmtSpec = Settings.formatSpec(fmtIdx)
    overlay.formatIndex = fmtIdx
    overlay.post { facingButton.translationX = if (facingButton.parent === viewfinderFrame) -overlay.filmX else 0f }
    overlay.guides = guides
    meter?.let { applyHistogram(it) }
    val manual = store.flag(Settings.MANUAL)
    evLabel.text = if (manual) "手动" else if (evStops == 0.0) "±0.0" else "%+.1f".format(evStops)
    evLabel.setTextColor(if (manual || evStops != 0.0) Style.ACCENT else Style.TEXT)
    evDial.thirds = (evStops * 3).roundToInt()
    // with the shutter moved up, the bar at the foot is always there
    val always = shutterHigh() && resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
    dialRow.visibility = if (!manual && (evOpen || dialPinned || always)) View.VISIBLE else View.GONE
    manualRow.visibility = if (manual && (evOpen || dialPinned || always)) View.VISIBLE else View.GONE
    showBody(manual, false)
    if (manual) showManual()
    val flashMode = flashMode()
    // Top bar: the flash icon, histogram (HDR+ is set in the settings only).
    val onBody = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    if (shownFlash != -1 && shownFlash != flashMode) pop(flashIcon, tilt = true)
    shownFlash = flashMode
    flashIcon.setImageDrawable(Icon(if (flashMode == 0) Icon.Kind.FLASH_OFF else Icon.Kind.FLASH,
        if (flashMode != 0) (if (onBody) Toy.AMBER else Style.ACCENT) else if (onBody) Toy.INK else Style.TEXT))
    flashIcon.contentDescription = "闪光：${Settings.flashModes[flashMode]}"
    val histogramOn = store.flag(Settings.HISTOGRAM)
    histogramIcon.setImageDrawable(Icon(Icon.Kind.HISTOGRAM, if (histogramOn) Style.ACCENT else Style.TEXT))
    histogramIcon.contentDescription = if (histogramOn) "直方图：开" else "直方图：关"
    val maxFrames = rollLength()
    val roll = rollFrame()
    org.photoall.film.ui.Christmas.frame = roll + 1
    frameCount.swapText("${roll + 1}") // the counter rolls on, like a film counter
    val landscapeNow = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    // the counter window on the body is small: just the roll length there
    frameNote.text = if (landscapeNow) "/$maxFrames" else "/ $maxFrames · ${fmtSpec.shortName} · ${if (rawCapture) "RAW" else "JPEG"}"
    modeLabel.text = buildString {
        if (flashMode == Settings.FLASH_STEADY) append("补光常亮 · ")
        if (flashMode != 0 && flashMode != Settings.FLASH_STEADY) append(Settings.flashModes[flashMode])
        else append(if (rawCapture) "RAW" else "JPEG")
        if (rawCapture && !store.flag(Settings.KEEP_RAW)) append("→JPG")
        if (store.flag(Settings.SOFT_3A)) append(" · 胶片测光")
        val wb = store[Settings.WHITE_BALANCE].toInt().coerceIn(0, Settings.whiteBalances.lastIndex)
        if (wb != 0) append(" · ${Settings.whiteBalances[wb]}") // auto is the norm; show only a choice
    }
    // Manual exposure has no live meter; show the fixed values (auto shows them via showLive).
    if (store.flag(Settings.MANUAL))
        overlay.info = "ISO ${Settings.iso(store[Settings.ISO])} · ${Settings.shutterLabel(store[Settings.SHUTTER])} · 手动"
}
