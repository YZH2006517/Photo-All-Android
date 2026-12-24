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

/** Interactive guided Coach tour, LUT quick-stepping/import, and shutter sound picker. */

/** The hands-on tour over the real controls; shown once by itself, again from the quick sheet. */
internal fun CameraActivity.startCoach() {
    if (coach != null || isFinishing || isDestroyed) return
    if (pickerOpen) closePicker()
    closeFlashModes()
    // the card starts on the paper page: one swipe left reaches the styles, where the tour goes on
    if (lookPage != 1) { lookPage = 1; updateLabels() }
    val c = org.photoall.film.ui.Coach(this, coachSteps(), onAdvance = { haptics.play(Haptics.Event.SEGMENT) }) { _ ->
        coach = null
        coachFlashDemo = false
        getSharedPreferences("coach", MODE_PRIVATE).edit().putBoolean("camera", true).apply()
    }
    coach = c
    // the way back from landscape is offered at any step, not only the one that asks for it
    c.alwaysThrough = { rotateButton.takeIf { it.alpha > 0.5f } }
    addContentView(c, android.view.ViewGroup.LayoutParams(-1, -1))
    c.start()
}

internal fun CameraActivity.openGithub() {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/YZH2006517/Photo-All-Android"))) }
}

/** The tour's LUT step: the strip turns to the LUT page with a look on, so the ring is out. */
internal fun CameraActivity.coachShowLut() {
    coachPage = lookPage
    coachLutWas = if (store.flag(Settings.LUT_ON) && chosenLut() != 0) null else store[Settings.LUT] to store[Settings.LUT_ON]
    if (!pickerOpen) openPicker()
    if (lookPage == 2 && coachLutWas == null) return // already a style on, the ring is out
    lookPage = 2
    coachLutWas?.let { pickLut(1.coerceAtMost(LutLibrary.count - 1)) }
    updateLabels()
    fillPicker(animate = true)
}

/** Back as it was: the page, and no LUT if there was none before the tour put one on. */
internal fun CameraActivity.coachRestoreLut() {
    coachLutWas?.let { (lut, on) -> store[Settings.LUT] = lut; store[Settings.LUT_ON] = on }
    coachLutWas = null
    if (coachPage >= 0 && lookPage != coachPage) {
        lookPage = coachPage
        updateLabels()
        if (pickerOpen) fillPicker(animate = true)
    }
    coachPage = -1
}

internal fun CameraActivity.coachSteps(): List<org.photoall.film.ui.Coach.Step> {
    fun step(title: String, body: String, target: (() -> View?)? = null, waitFor: String? = null,
             gesture: org.photoall.film.ui.Coach.Gesture = org.photoall.film.ui.Coach.Gesture.NONE, button: String? = null,
             anchor: (() -> View?)? = null, through: Boolean = waitFor != null, pad: Float = 6f,
             onEnter: (() -> Unit)? = null, onLeave: (() -> Unit)? = null, action: (() -> Unit)? = null,
             dwell: Long = 320, place: org.photoall.film.ui.Coach.Place = org.photoall.film.ui.Coach.Place.AUTO) =
        org.photoall.film.ui.Coach.Step(title, body, target, waitFor, gesture, button, anchor, through, pad, onEnter, onLeave,
            action, dwell, place)
    val landscape = { resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
    val card = { if (landscape()) lookRoller as View else recipeCard }
    return listOf(
        step(
            "胶卷 · 相纸 · LUT",
            "左右轻拨切换三页，轻点展开完整列表。",
            target = card, waitFor = "page", gesture = org.photoall.film.ui.Coach.Gesture.SWIPE,
        ),
        step(
            "长按实时选色",
            "按住卡片滑动预览，含暗房志 11 卷传奇配方。",
            target = card, waitFor = "picker_open", gesture = org.photoall.film.ui.Coach.Gesture.HOLD,
            onEnter = { if (lookPage != 2) { lookPage = 2; updateLabels() } },
        ),
        step(
            "快门画圈调 LUT",
            "绕快门顺时针加浓、逆时针减淡。",
            target = { shutter }, waitFor = "lut_strength", gesture = org.photoall.film.ui.Coach.Gesture.CIRCLE,
            pad = 10f, dwell = 800,
            onEnter = { coachShowLut() }, onLeave = { coachRestoreLut(); closePicker() },
        ),
        step(
            "曝光与变焦尺",
            "点「曝光」收放刻度，拨动调整，长按切手动；按住焦距滑出变焦尺。",
            target = { dialRow.takeIf { it.isShown } ?: evButton }, waitFor = "ev",
            gesture = org.photoall.film.ui.Coach.Gesture.DRAG, dwell = 750,
            onEnter = { evOpen = true; updateLabels() }, onLeave = { evOpen = false; updateLabels() },
        ),
        step(
            "工具与预设",
            "轻点进调参台与观片台，长按滑选秒换预设。",
            target = { studioEntry.takeIf { it.isShown } }, waitFor = "tools",
            gesture = org.photoall.film.ui.Coach.Gesture.HOLD, pad = 2f, dwell = 950,
        ),
        step(
            "按下快门",
            "后台冲洗支持连拍，横拿机身可切横屏布局。",
            target = { shutter }, waitFor = "shot", gesture = org.photoall.film.ui.Coach.Gesture.TAP,
            button = "开拍",
        ),
    )
}

internal fun CameraActivity.stepLut(step: Int) {
    val count = LutLibrary.count
    pickLut((store[Settings.LUT].toInt() + step + count) % count)
}

/** Choosing a LUT while it is switched off switches it back on. */
internal fun CameraActivity.pickLut(index: Int) {
    if (!store.flag(Settings.LUT_ON)) store[Settings.LUT_ON] = 1f
    store[Settings.LUT] = index.toFloat()
}

/**
 * The shutter's sound: each choice a row (tap to choose it and hear it), the user's own sound
 * last, and the volume. Silence is not offered where the law wants every shot heard.
 */
internal fun CameraActivity.showShutterSounds() {
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(Space.S)) }
    fun render() {
        root.removeAllViews()
        val chosen = ShutterSound.kind(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Style.surface(this@showShutterSounds, fill = Style.SURFACE, radiusDp = 16f, stroke = Style.HAIRLINE)
        }
        for ((i, k) in ShutterSound.Kind.values().withIndex()) {
            val custom = k == ShutterSound.Kind.CUSTOM
            val name = if (custom) ShutterSound.customName(this) else null
            if (box.childCount > 0) box.addView(Style.hairline(this), LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(16) })
            box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(Space.L), dp(Space.S), dp(Space.M), dp(Space.S))
                Style.pressable(this)
                // the mark of the one in use
                addView(View(this@showShutterSounds).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        if (k == chosen) { setColor(Style.ACCENT) } else setStroke((1.5f * resources.displayMetrics.density).toInt(), Style.TEXT_3)
                    }
                }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(14) })
                addView(LinearLayout(this@showShutterSounds).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@showShutterSounds).apply {
                        text = k.label; textSize = 15f; setTextColor(if (k == chosen) Style.ACCENT else Style.TEXT); typeface = Style.medium
                    })
                    addView(TextView(this@showShutterSounds).apply {
                        text = if (custom) (name ?: "选择手机里的一段音频（5 秒以内）") else k.about
                        textSize = 12f; setTextColor(Style.TEXT_2); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, dp(Space.XXS), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (custom && name != null) addView(TextView(this@showShutterSounds).apply {
                    text = "更换"; textSize = 13f; setTextColor(Style.ACCENT); typeface = Style.medium
                    setPadding(dp(Space.S), dp(Space.S), dp(Space.XS), dp(Space.S))
                    setOnClickListener { pickShutterSound.launch(arrayOf("audio/*")) }
                })
                if (k != ShutterSound.Kind.OFF && !(custom && name == null)) addView(TextView(this@showShutterSounds).apply {
                    text = "▶"; textSize = 13f; setTextColor(Style.TEXT_2); gravity = Gravity.CENTER
                    contentDescription = "试听"
                    background = Style.surface(this@showShutterSounds, fill = Style.SURFACE_2, radiusDp = 16f)
                    setOnClickListener { ShutterSound.play(this@showShutterSounds, k) }
                }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(8) })
                setOnClickListener {
                    if (custom && name == null) { pickShutterSound.launch(arrayOf("audio/*")); return@setOnClickListener }
                    ShutterSound.setKind(this@showShutterSounds, k)
                    haptics.play(Haptics.Event.SEGMENT)
                    ShutterSound.play(this@showShutterSounds, k)
                    render()
                }
            })
        }
        root.addView(box, LinearLayout.LayoutParams(-1, -2))
        // the volume
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.L), dp(Space.S), dp(Space.M), dp(Space.S))
            background = Style.surface(this@showShutterSounds, fill = Style.SURFACE, radiusDp = 16f, stroke = Style.HAIRLINE)
            addView(TextView(this@showShutterSounds).apply { text = "音量"; textSize = 15f; setTextColor(Style.TEXT); typeface = Style.medium },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
            addView(SeekBar(this@showShutterSounds).apply {
                max = 100
                progress = (ShutterSound.volume(this@showShutterSounds) * 100).toInt()
                progressTintList = android.content.res.ColorStateList.valueOf(Style.ACCENT)
                thumbTintList = android.content.res.ColorStateList.valueOf(Style.ACCENT)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        if (fromUser) ShutterSound.setVolume(this@showShutterSounds, value / 100f)
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {
                        ShutterSound.play(this@showShutterSounds, ShutterSound.kind(this@showShutterSounds).let { if (it == ShutterSound.Kind.OFF) ShutterSound.Kind.SYSTEM else it })
                    }
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }
    render()
    soundSheetRefresh = { render() }
    org.photoall.film.ui.Sheet(this, "快门声", root, dimmed = false).apply {
        setOnDismissListener { soundSheetRefresh = null }
        show()
    }
}

internal fun CameraActivity.importLutAs(uri: android.net.Uri, name: String, input: LutLibrary.Input) {
    status.text = "正在导入 $name…"
    engineThread.later {
        val result = runCatching { LutLibrary.importCube(this, uri, name, input) }
        runOnUiThread {
            result.onSuccess { index ->
                pickLut(index)
                haptics.play(Haptics.Event.DEVELOPED)
                status.text = "已导入 ${LutLibrary.name(index)}，在 LUT 的“${LutLibrary.USER_GROUP}”里"
            }.onFailure {
                haptics.play(Haptics.Event.ERROR)
                status.text = "导入失败：${it.message ?: "不是 3D LUT（.cube）文件"}"
            }
        }
    }
}

internal fun CameraActivity.importLutsBatch(uris: List<android.net.Uri>, forcedInput: LutLibrary.Input?) {
    status.text = "正在批量导入 LUT…"
    engineThread.later {
        val imported = mutableListOf<Int>()
        var failed = 0
        fun queryName(uri: android.net.Uri): String = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty()

        for ((idx, uri) in uris.withIndex()) {
            val rawName = queryName(uri).ifBlank { "LUT_${idx + 1}.cube" }
            val lower = rawName.lowercase(Locale.ROOT)
            runOnUiThread { status.text = "正在导入 LUT（${idx + 1}/${uris.size}）$rawName…" }
            if (lower.endsWith(".zip")) {
                var zipHandled = false
                runCatching {
                    contentResolver.openInputStream(uri)?.use { raw ->
                        java.util.zip.ZipInputStream(raw.buffered()).use { zis ->
                            var entries = 0
                            while (entries < 200) {
                                val entry = zis.nextEntry ?: break
                                if (entry.isDirectory) { zis.closeEntry(); continue }
                                val entryBase = entry.name.substringAfterLast('/')
                                if (entry.name.contains("__MACOSX") || entryBase.startsWith(".") || !entryBase.lowercase(Locale.ROOT).endsWith(".cube")) {
                                    zis.closeEntry(); continue
                                }
                                entries++
                                zipHandled = true
                                val title = entryBase.substringBeforeLast('.').ifBlank { "导入的 LUT" }
                                val out = java.io.ByteArrayOutputStream()
                                val buf = ByteArray(16384)
                                var totalBytes = 0
                                var tooLarge = false
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    totalBytes += n
                                    if (totalBytes > 16 * 1024 * 1024) { tooLarge = true; break }
                                    out.write(buf, 0, n)
                                }
                                zis.closeEntry()
                                if (tooLarge) { failed++; continue }
                                val input = forcedInput ?: LutLibrary.Input.guess(title)
                                runCatching { LutLibrary.importCubeBytes(this, out.toByteArray(), title, input) }
                                    .onSuccess { imported += it }
                                    .onFailure { failed++ }
                            }
                        }
                    } ?: error("无法打开文件")
                }.onFailure { failed++ }
                if (!zipHandled) failed++
            } else {
                val title = rawName.substringBeforeLast('.').ifBlank { "导入的 LUT" }
                val input = forcedInput ?: LutLibrary.Input.guess(title)
                runCatching { LutLibrary.importCube(this, uri, title, input) }
                    .onSuccess { imported += it }
                    .onFailure { failed++ }
            }
        }
        runOnUiThread {
            if (imported.isNotEmpty()) {
                pickLut(imported.first())
                haptics.play(Haptics.Event.DEVELOPED)
                val skipNote = if (failed > 0) "（跳过 $failed 个无效文件）" else ""
                status.text = "已批量导入 ${imported.size} 款 LUT$skipNote，在 LUT 的「${LutLibrary.USER_GROUP}」里"
            } else {
                haptics.play(Haptics.Event.ERROR)
                status.text = "批量导入失败：未找到有效的 3D LUT（.cube）文件"
            }
        }
    }
}

/** Full list to pick from, current entry checked. */
internal fun CameraActivity.pickFrom(title: String, items: List<String>, current: Int, onPick: (Int) -> Unit) {
    org.photoall.film.settings.SettingsSheets.showChoiceSheet(
        context = this,
        title = title,
        options = items,
        selectedIndex = current.coerceIn(0, items.lastIndex),
        onSelect = onPick,
    )
}
