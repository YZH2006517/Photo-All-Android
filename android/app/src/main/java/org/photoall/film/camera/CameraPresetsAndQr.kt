@file:OptIn(ExperimentalCamera2Interop::class)

package org.photoall.film.camera

import org.photoall.film.ui.Space
import android.Manifest
import android.content.Context.CLIPBOARD_SERVICE
import android.content.Context.INPUT_METHOD_SERVICE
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

/** Preset summaries, QR receipt/3D sharing, QR scan import, presets sheet, and flash-mode popover. */

/** A preset in a line: of the parts it holds, film, paper, LUT and the exposure. */
internal fun CameraActivity.presetSummary(v: Map<String, Float>): String {
    fun value(key: String) = v[key] ?: store[key]
    fun on(key: String) = value(key) >= 0.5f
    fun idx(key: String, size: Int) = value(key).toInt().coerceIn(0, maxOf(0, size - 1))
    val parts = mutableListOf<String>()
    if ("film" in v || Settings.FILM_ON in v)
        parts += if (on(Settings.FILM_ON)) CanisterView.displayName(FilmEngine.filmStocks[idx("film", FilmEngine.filmStocks.size)]) else "直出"
    if ("paper" in v || Settings.PRINT_ON in v)
        parts += if (on(Settings.PRINT_ON)) paperName(FilmEngine.papers[idx("paper", FilmEngine.papers.size)]) else "直接扫描"
    if (Settings.LUT in v || Settings.LUT_ON in v) {
        val lut = idx(Settings.LUT, LutLibrary.count)
        parts += if (on(Settings.LUT_ON) && lut != 0) LutLibrary.name(lut) + " " + (value(Settings.LUT_STRENGTH) * 100).roundToInt() + "%" else "无 LUT"
    }
    if (Settings.MANUAL in v)
        parts += if (on(Settings.MANUAL)) "手动 ISO ${Settings.iso(value(Settings.ISO))} · ${Settings.shutterLabel(value(Settings.SHUTTER))}" else "自动曝光"
    return parts.joinToString(" · ").ifEmpty { Presets.Part.values().filter { p -> v.keys.any { Presets.partOf(it) == p } }.joinToString("、") { it.label } }
}

/** The film a preset (or the settings now) shows on its swatch: null for none or 直出. */
internal fun CameraActivity.presetStock(v: Map<String, Float>?): String? {
    fun value(key: String) = v?.get(key) ?: store[key]
    if (v != null && "film" !in v && Settings.FILM_ON !in v) return null
    if (value(Settings.FILM_ON) < 0.5f) return null
    return FilmEngine.filmStocks[value("film").toInt().coerceIn(0, FilmEngine.filmStocks.lastIndex)]
}

/**
 * Presets, on one page: the settings now with a name field and 保存 (keeping film, paper
 * and LUT unless 「保存内容」 says more, on a second level); below, the presets — tap to put one
 * on, 「⋯」 for rename, overwrite and delete in place. The picture behind is not dimmed, and
 * the page is as tall as what it holds.
 */
/**
 * A preset as a QR code: its link (only the values off their defaults, packed) drawn for
 * another phone's camera to scan, which opens it in Photo All there. Shared as a picture
 * or kept in the album; the link itself can be copied too.
 */
internal fun CameraActivity.showPresetQr(preset: Presets.Preset, from: View? = null) {
    val link = Presets.toLink(preset)
    fun buildCard(): android.graphics.Bitmap? {
        val qr = runCatching { org.photoall.film.ui.QrCode.encode(link, org.photoall.film.ui.QrCode.Ecc.M) }
            .recoverCatching { org.photoall.film.ui.QrCode.encode(link, org.photoall.film.ui.QrCode.Ecc.L) }
            .getOrNull() ?: return null
        val scale = maxOf(4, 960 / (qr.size + 8))
        val image = qr.bitmap(scale)
        val pad = scale * 2; val textH = scale * 10
        val out = android.graphics.Bitmap.createBitmap(image.width + pad * 2, image.height + pad * 2 + textH, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(0xffffffff.toInt())
        c.drawBitmap(image, pad.toFloat(), pad.toFloat(), null)
        image.recycle()
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff1c1c1e.toInt(); textAlign = android.graphics.Paint.Align.CENTER; textSize = scale * 4.2f; typeface = Style.medium
        }
        c.drawText("Photo All 预设 · ${preset.name}", out.width / 2f, image.height + pad + textH * 0.45f, p)
        p.textSize = scale * 2.8f; p.color = 0xff8e8e93.toInt(); p.typeface = Style.regular
        c.drawText("用手机相机或 Photo All 扫码导入", out.width / 2f, image.height + pad + textH * 0.8f, p)
        return out
    }
    val dialog = android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
    val calm = android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    val shade = FrameLayout(this)
    var cardBmp: android.graphics.Bitmap? = null
    val ease = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val diorama = xyz.photoall.qrgarden.InlineQrGardenView(this, link, true).apply {
        alpha = 0f
        scaleX = 0.90f
        scaleY = 0.90f
        translationY = dp(16).toFloat()
    }
    val printer = org.photoall.film.archive.ThermalReceiptPrinterView(this).apply {
        contentDescription = "预设「${preset.name}」的二维码"
    }
    val printerSlot = FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        addView(diorama, FrameLayout.LayoutParams(-1, -1))
        addView(printer, FrameLayout.LayoutParams(-1, -1))
    }
    var closing = false
    var handedOff = false
    var fallback: Runnable? = null
    fun handoffTo3D(delayMs: Long) {
        if (handedOff || closing) return
        handedOff = true
        fallback?.let { printerSlot.removeCallbacks(it) }
        printerSlot.postDelayed({
            if (closing) return@postDelayed
            haptics.play(Haptics.Event.LOCKED)
            printer.animate().cancel()
            printer.animate()
                .alpha(0f)
                .translationY(dp(64).toFloat())
                .scaleX(0.88f)
                .scaleY(0.88f)
                .setDuration(420L)
                .setInterpolator(ease)
                .withEndAction {
                    printer.visibility = View.GONE
                    printer.releaseWebView()
                }
                .start()
            diorama.animate().cancel()
            diorama.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(440L)
                .setInterpolator(ease)
                .start()
            diorama.revealFromPrint()
        }, delayMs)
    }
    lateinit var close: () -> Unit
    fun shareNow() {
        val c = cardBmp ?: return
        runCatching {
            val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
            val file = java.io.File(dir, "PhotoAll_preset.png")
            file.outputStream().use { c.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            val uri = androidx.core.content.FileProvider.getUriForFile(this@showPresetQr, "${this@showPresetQr.packageName}.files", file)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "Photo All 预设「${preset.name}」：用手机相机扫码导入\n$link")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "分享预设"))
        }.onFailure { status.text = "没能分享：${it.message}" }
    }
    printer.setOnPrintedListener { handoffTo3D(360L) }
    printer.setOnTornListener { handoffTo3D(0L) }
    fun key(text: String, filled: Boolean, onClick: (TextView) -> Unit) = TextView(this).apply {
        this.text = text; textSize = 14f; typeface = Style.medium; gravity = Gravity.CENTER
        isSingleLine = true
        setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        setTextColor(if (filled) Style.BG else Style.TEXT)
        background = Style.surface(this@showPresetQr, fill = if (filled) Style.ACCENT else Style.SURFACE_2, radiusDp = 14f)
        Style.pressable(this)
        setOnClickListener { onClick(this) }
    }
    // a key that did its work says so a moment, then reads as before
    fun done(k: TextView, said: String) {
        val was = k.text
        k.animate().cancel()
        k.text = said
        haptics.play(Haptics.Event.LOCKED)
        k.scaleX = 0.94f; k.scaleY = 0.94f
        k.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        k.postDelayed({ k.text = was }, 1600)
    }
    val follow = mutableListOf<View>()
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(Space.L), dp(Space.L), dp(Space.L), dp(Space.L))
        background = Style.surface(this@showPresetQr, fill = Style.SURFACE, radiusDp = 26f, stroke = Style.HAIRLINE)
        elevation = dp(12).toFloat()
        isClickable = true // a tap on the card is not a tap outside it
        addView(TextView(this@showPresetQr).apply {
            text = "分享预设"; textSize = 12f; setTextColor(Style.TEXT_3); gravity = Gravity.CENTER
        }.also { follow += it })
        addView(TextView(this@showPresetQr).apply {
            text = preset.name; textSize = 19f; typeface = Style.medium; setTextColor(Style.TEXT); gravity = Gravity.CENTER
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, dp(Space.M))
        }.also { follow += it })
        addView(printerSlot, LinearLayout.LayoutParams(dp(292), dp(356)))
        addView(TextView(this@showPresetQr).apply {
            text = "含 " + Presets.Part.values().filter { it in preset.parts }.joinToString(" · ") { it.label } +
                "\n对方用手机相机或 Photo All 的「扫码导入」扫它"
            textSize = 12f; setTextColor(Style.TEXT_2); gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f)
            setPadding(0, dp(Space.M), 0, dp(Space.M))
        }.also { follow += it })
        addView(LinearLayout(this@showPresetQr).apply {
            addView(key("复制链接", false) { k ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Photo All 预设", link))
                done(k, "已复制 ✓")
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(key("存到相册", false) { k ->
                val c = cardBmp ?: return@key
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "PhotoAll_预设_${preset.name}_${System.currentTimeMillis() / 1000}.png")
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Photo All 预设")
                }
                val ok = runCatching {
                    val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                    contentResolver.openOutputStream(uri)!!.use { c.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }.isSuccess
                if (ok) done(k, "已存好 ✓") else { k.text = "没能存"; status.text = "没能存到相册" }
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
            addView(key("分享", true) { _ -> shareNow() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
        }.also { follow += it }, LinearLayout.LayoutParams(-1, -2))
    }
    shade.addView(panel, FrameLayout.LayoutParams(dp(320), -2, Gravity.CENTER))
    shade.setOnClickListener { close() }
    dialog.setContentView(shade)
    dialog.window?.setLayout(-1, -1)
    dialog.setOnKeyListener { _, code, e -> if (code == android.view.KeyEvent.KEYCODE_BACK && e.action == android.view.KeyEvent.ACTION_UP) { close(); true } else false }
    dialog.setOnDismissListener {
        closing = true
        fallback?.let { printerSlot.removeCallbacks(it) }
        printer.releaseWebView()
        diorama.release()
    }
    // where the key that opened it sits, relative to the card's centre
    fun offset(): Pair<Float, Float> {
        val k = from ?: return 0f to dp(60).toFloat()
        val a = IntArray(2); k.getLocationOnScreen(a)
        val b = IntArray(2); panel.getLocationOnScreen(b)
        return (a[0] + k.width / 2f - (b[0] + panel.width / 2f)) to (a[1] + k.height / 2f - (b[1] + panel.height / 2f))
    }
    close = {
        if (!closing) {
            closing = true
            fallback?.let { printerSlot.removeCallbacks(it) }
            val (dx, dy) = offset()
            shade.animate().setDuration(200).withEndAction { dialog.dismiss() }
                .setUpdateListener { shade.setBackgroundColor(((1 - it.animatedFraction) * 0x99).toInt() shl 24) }.start()
            panel.animate().translationX(dx).translationY(dy).scaleX(0.3f).scaleY(0.3f).alpha(0f)
                .setDuration(200).setInterpolator(android.view.animation.AccelerateInterpolator()).start()
        }
    }
    dialog.show()
    fun startPrintAsync(delayMs: Long, animatePrint: Boolean) {
        Thread {
            val built = buildCard()
            runOnUiThread {
                if (closing || !dialog.isShowing) return@runOnUiThread
                if (built == null) {
                    status.text = "这个预设内容太多，二维码装不下"
                    close()
                    return@runOnUiThread
                }
                cardBmp = built
                printer.postDelayed({
                    if (dialog.isShowing && !closing) {
                        printer.printShareCard(built, tearPrompt = "", animate = animatePrint)
                        if (!animatePrint) {
                            handoffTo3D(450L)
                        } else {
                            val guard = Runnable { handoffTo3D(0L) }
                            fallback = guard
                            printerSlot.postDelayed(guard, 2900L)
                        }
                    }
                }, delayMs)
            }
        }.start()
    }
    if (calm) {
        shade.setBackgroundColor(0x99000000.toInt())
        startPrintAsync(0L, false)
        return
    }
    panel.alpha = 0f
    for (v in follow) v.alpha = 0f
    panel.post {
        val (dx, dy) = offset()
        panel.translationX = dx; panel.translationY = dy; panel.scaleX = 0.3f; panel.scaleY = 0.3f
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener { shade.setBackgroundColor(((it.animatedValue as Float) * 0x99).toInt() shl 24) }
        }.start()
        panel.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(380).setInterpolator(android.view.animation.OvershootInterpolator(0.9f)).start()
        startPrintAsync(120L, true)
        for ((i, v) in follow.withIndex()) {
            v.translationY = dp(10).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(200L + i * 70L).setDuration(260)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }
}

internal fun CameraActivity.openPresetScan(from: View) {
    scanOpenedAt = System.currentTimeMillis()
    val options = android.app.ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height)
    startActivity(Intent(this, org.photoall.film.settings.PresetScanActivity::class.java)
        .putExtra(org.photoall.film.settings.PresetLinkActivity.EXTRA_STAY, true), options.toBundle())
}

/** Back from the scanner: the preset it brought shown arriving in the list. */
internal fun CameraActivity.presetsAfterScan() {
    val since = scanOpenedAt
    if (since == 0L) return
    scanOpenedAt = 0L
    val brought = Presets.list(this).lastOrNull { it.created >= since } ?: return
    newlyImported = brought.name
    presetsRefresh?.invoke()
}

internal fun CameraActivity.showPresets() {
    val defaultParts = Presets.Part.values().toSet()
    val chosen = defaultParts.toMutableSet()
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(Space.S)) }
    var sheet: org.photoall.film.ui.Sheet? = null
    var opened = -1 // the preset whose actions are showing
    var renaming = -1
    var confirmDelete = -1
    var page = 0 // 0 the presets, 1 what a new preset keeps
    var draftName: String? = null

    fun label(text: String, size: Float, color: Int, medium: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); if (medium) typeface = Style.medium
    }
    fun pill(text: String, filled: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 13f; typeface = Style.medium; gravity = Gravity.CENTER
        setTextColor(if (filled) Style.BG else Style.TEXT)
        setPadding(dp(Space.M), 0, dp(Space.M), 0)
        isSingleLine = true
        setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        background = Style.surface(this@showPresets, fill = if (filled) Style.ACCENT else Style.SURFACE_2, radiusDp = 12f)
        Style.pressable(this)
        setOnClickListener { onClick() }
    }
    fun field(start: String) = android.widget.EditText(this).apply {
        setText(start); setSelection(start.length)
        isSingleLine = true; textSize = 15f
        setTextColor(Style.TEXT); setHintTextColor(Style.TEXT_3)
        hint = "预设名称"
        setPadding(dp(Space.M), 0, dp(Space.M), 0)
        background = Style.surface(this@showPresets, fill = Style.BG, radiusDp = 12f)
        filters = arrayOf(android.text.InputFilter.LengthFilter(24))
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    }
    fun partsText(parts: Set<Presets.Part>) = if (parts.size == Presets.Part.values().size) "整套（胶卷、调参台改动、相纸、LUT、曝光、降噪、边框）"
        else "只存 " + Presets.Part.values().filter { it in parts }.joinToString(" · ") { it.label }

    lateinit var render: () -> Unit
    fun freeName(base: String): String {
        val names = Presets.list(this).map { it.name }.toSet()
        if (base !in names) return base
        var n = 2
        while ("$base $n" in names) n++
        return "$base $n"
    }

    fun mainPage() {
        // the settings now, and saving them
        val now = Presets.capture(store, chosen)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.M), dp(Space.M), dp(Space.M), dp(Space.M))
            background = Style.surface(this@showPresets, fill = Style.SURFACE, radiusDp = 16f, stroke = Style.HAIRLINE)
        }
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(PresetSwatch(presetStock(null)), LinearLayout.LayoutParams(dp(30), dp(40)))
            addView(LinearLayout(this@showPresets).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(Space.M), 0, 0, 0)
                addView(label("当前设置", 11f, Style.TEXT_3))
                addView(label(presetSummary(now), 14f, Style.TEXT, medium = true).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(Space.XXS), 0, 0)
                })
                // the three layers: the film, the 调参台's changes over it, the preset it came from
                addView(label(org.photoall.film.settings.Recipe.status(this@showPresets, store), 11f, Style.TEXT_2).apply {
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(Space.XXS), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        val name = field(draftName ?: freeName(presetSummary(now).substringBefore(" · ").ifEmpty { "预设" }))
        name.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { draftName = e?.toString() }
        })
        fun save() {
            val n = name.text.toString().trim().ifEmpty { freeName("预设") }
            Presets.add(this, n, store, chosen)
            Presets.list(this).lastOrNull()?.let { org.photoall.film.settings.Recipe.setFrom(this, it.created) }
            haptics.play(Haptics.Event.LOCKED)
            status.text = "已存为预设「$n」"
            draftName = null
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(name.windowToken, 0)
            render()
        }
        name.setOnEditorActionListener { _, _, _ -> save(); true }
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(pill("保存", true) { save() }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(Space.S), 0, 0)
            addView(label("保存内容", 12f, Style.TEXT_3))
            addView(label(partsText(chosen), 12f, Style.TEXT_2).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(Space.S), 0, dp(Space.S), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("更多 ›", 12f, Style.ACCENT, medium = true))
            Style.pressable(this)
            setOnClickListener { page = 1; render() }
        })
        root.addView(card, LinearLayout.LayoutParams(-1, -2))

        // a shared preset: its QR code scanned by the phone's camera opens it in the app; a
        // copied link is pasted here
        val importCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.M), dp(Space.M), dp(Space.M), dp(Space.M))
            background = Style.surface(this@showPresets, fill = Style.SURFACE, radiusDp = 16f, stroke = Style.HAIRLINE)
            addView(label("导入别人的预设", 14f, Style.TEXT, medium = true))
            addView(label("扫它的二维码（也可从相册选图），或复制链接后粘贴", 12f, Style.TEXT_3).apply { setPadding(0, dp(Space.XXS), 0, dp(Space.S)) })
        }
        importCard.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(pill("扫码导入", true) {}.also { k -> k.setOnClickListener { openPresetScan(k) } }, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(pill("粘贴链接", false) {
                val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@showPresets)?.toString().orEmpty()
                val shared = Presets.fromLink(text)
                if (shared == null) status.text = if (text.contains(Presets.LINK_PREFIX)) "预设链接已损坏" else "剪贴板里没有 Photo All 的预设链接"
                else {
                    val n = Presets.addShared(this@showPresets, shared)
                    haptics.play(Haptics.Event.LOCKED)
                    status.text = "已导入预设「$n」"
                    newlyImported = n
                    render()
                }
            }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(8) })
        })
        root.addView(importCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Space.S) })

        // the presets
        val presets = Presets.list(this)
        if (presets.isEmpty()) return
        root.addView(label("已存的预设 · ${presets.size}", 12f, Style.TEXT_3).apply { setPadding(dp(Space.XS), dp(Space.XL), 0, dp(Space.S)) })
        for ((i, preset) in presets.withIndex()) {
            val current = Presets.matches(preset, store)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Style.surface(this@showPresets, fill = Style.SURFACE, radiusDp = 14f, stroke = if (current) Style.ACCENT else Style.HAIRLINE)
            }
            val head = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(Space.M), dp(Space.S), dp(Space.XS), dp(Space.S))
                addView(PresetSwatch(presetStock(preset.values)), LinearLayout.LayoutParams(dp(26), dp(36)))
                val texts = LinearLayout(this@showPresets).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(Space.M), 0, dp(Space.XS), 0)
                }
                if (renaming == i) {
                    val edit = field(preset.name)
                    fun done() {
                        Presets.rename(this@showPresets, i, edit.text.toString().trim().ifEmpty { preset.name })
                        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(edit.windowToken, 0)
                        renaming = -1; opened = -1; render()
                    }
                    edit.setOnEditorActionListener { _, _, _ -> done(); true }
                    texts.addView(LinearLayout(this@showPresets).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(edit, LinearLayout.LayoutParams(0, dp(40), 1f))
                        addView(pill("完成", true) { done() }, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(6) })
                    })
                    edit.post { edit.requestFocus() }
                } else {
                    texts.addView(LinearLayout(this@showPresets).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(label(preset.name, 15f, Style.TEXT, medium = true).apply {
                            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        if (current) addView(label("当前", 11f, Style.ACCENT, medium = true).apply { setPadding(dp(Space.S), 0, 0, 0) })
                    })
                    texts.addView(label(presetSummary(preset.values), 12f, Style.TEXT_2).apply {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(Space.XXS), 0, 0)
                    })
                    if (preset.parts != defaultParts) texts.addView(label("含 " + partsText(preset.parts), 11f, Style.TEXT_3).apply {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(1), 0, 0)
                    })
                }
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                if (renaming != i) addView(label("⋯", 20f, if (opened == i) Style.ACCENT else Style.TEXT_2).apply {
                    gravity = Gravity.CENTER
                    contentDescription = "更多操作"
                    Style.pressable(this)
                    setOnClickListener { opened = if (opened == i) -1 else i; confirmDelete = -1; render() }
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                if (renaming != i) {
                    Style.pressable(this)
                    setOnClickListener {
                        val changed = Presets.apply(preset, store)
                        org.photoall.film.settings.Recipe.setFrom(this@showPresets, preset.created)
                        haptics.play(Haptics.Event.SEGMENT)
                        val notes = Presets.lutNote.orEmpty()
                        status.text = (if (changed == 0) "已经是预设「${preset.name}」" else "已换上预设「${preset.name}」") +
                            (if (notes.isNotEmpty()) "；$notes" else "")
                        sheet?.dismiss()
                        studioSheet?.dismiss()
                    }
                }
            }
            row.addView(head)
            if (opened == i && renaming != i) row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(Space.M), 0, dp(Space.M), dp(Space.M))
                addView(LinearLayout(this@showPresets).apply {
                    addView(pill("二维码分享", true) {}.also { k -> k.setOnClickListener { showPresetQr(preset, k) } }, LinearLayout.LayoutParams(0, dp(40), 1f))
                    addView(pill("重命名", false) { renaming = i; render() }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6) })
                })
                addView(LinearLayout(this@showPresets).apply {
                    addView(pill("用当前设置覆盖", false) {
                        Presets.update(this@showPresets, i, store)
                        org.photoall.film.settings.Recipe.setFrom(this@showPresets, preset.created)
                        haptics.play(Haptics.Event.LOCKED)
                        status.text = "预设「${preset.name}」已更新"
                        opened = -1; render()
                    }, LinearLayout.LayoutParams(0, dp(40), 1f))
                    addView(pill(if (confirmDelete == i) "确定删除" else "删除", confirmDelete == i) {
                        if (confirmDelete == i) {
                            Presets.delete(this@showPresets, i)
                            haptics.play(Haptics.Event.LOCKED)
                            opened = -1; confirmDelete = -1
                        } else confirmDelete = i
                        render()
                    }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6) })
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            })
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            if (preset.name == newlyImported) {
                newlyImported = null
                row.background = Style.surface(this@showPresets, fill = Style.SURFACE, radiusDp = 14f, stroke = Style.ACCENT)
                row.alpha = 0f; row.translationY = dp(28).toFloat(); row.scaleX = 0.96f; row.scaleY = 0.96f
                row.post {
                    row.requestRectangleOnScreen(android.graphics.Rect(0, 0, row.width, row.height), false)
                    row.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(160).setDuration(420)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
                    haptics.play(Haptics.Event.LOCKED)
                }
            }
        }
    }

    fun partsPage() {
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("‹ 返回", 14f, Style.ACCENT, medium = true).apply {
                setPadding(dp(Space.XS), dp(Space.S), dp(Space.M), dp(Space.S))
                Style.pressable(this)
                setOnClickListener { page = 0; render() }
            })
            addView(View(this@showPresets), LinearLayout.LayoutParams(0, 1, 1f))
            addView(label("恢复默认", 13f, Style.TEXT_2).apply {
                setPadding(dp(Space.M), dp(Space.S), dp(Space.XS), dp(Space.S))
                Style.pressable(this)
                setOnClickListener { chosen.clear(); chosen += defaultParts; render() }
            })
        })
        root.addView(label("只存一部分", 16f, Style.TEXT, medium = true).apply { setPadding(dp(Space.XS), dp(Space.S), 0, dp(Space.XXS)) })
        root.addView(label("预设默认整套保存，套用时整套换上。关掉某些部分，这个预设套用时就只改它存了的部分。", 12f, Style.TEXT_3).apply { setPadding(dp(Space.XS), 0, 0, dp(Space.S)) })
        val what = mapOf(
            Presets.Part.FILM to "胶卷与胶片模拟开关",
            Presets.Part.PAPER to "相纸与印放开关",
            Presets.Part.LUT to "LUT、开关与强度",
            Presets.Part.DEVELOP to "调参台的全部参数：曝光、反差、颗粒、光晕、滤色等",
            Presets.Part.EXPOSURE to "自动 / 手动、ISO、快门、白平衡、测光、胶片测光、闪光强度",
            Presets.Part.DENOISE to "RAW 降噪与彩色降噪",
            Presets.Part.FRAME to "边框样式、片边文字与日期印",
        )
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.M), dp(Space.XXS), dp(Space.S), dp(Space.XXS))
            background = Style.surface(this@showPresets, fill = Style.SURFACE, radiusDp = 16f, stroke = Style.HAIRLINE)
        }
        for ((k, part) in Presets.Part.values().withIndex()) {
            if (k > 0) box.addView(Style.hairline(this), LinearLayout.LayoutParams(-1, 1))
            box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                addView(LinearLayout(this@showPresets).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(Space.S), dp(Space.S), dp(Space.S))
                    addView(label(part.label, 15f, Style.TEXT))
                    addView(label(what[part] ?: "", 11f, Style.TEXT_3).apply { setPadding(0, dp(1), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(android.widget.Switch(this@showPresets).apply {
                    Style.switch(this)
                    isChecked = part in chosen
                    setOnCheckedChangeListener { _, on ->
                        if (on) chosen += part
                        else if (chosen.size > 1) chosen -= part
                        else { isChecked = true; status.text = "至少保存一项" }
                    }
                })
            })
        }
        root.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    render = {
        root.removeAllViews()
        if (page == 0) mainPage() else partsPage()
    }
    render()
    sheet = org.photoall.film.ui.Sheet(this, "预设", root, dimmed = false)
    presetsRefresh = { if (sheet?.isShowing == true) render() }
    sheet?.setOnDismissListener { presetsRefresh = null }
    sheet?.show()
}

internal fun CameraActivity.showFlashModes(anchor: View) {
    if (flashDock != null) { closeFlashModes(); return }
    if (exposure?.hasFlash != true) {
        status.text = "这个镜头没有闪光灯"
        haptics.play(Haptics.Event.ERROR)
        return
    }
    val frame = viewfinderFrame
    if (frame.width == 0) return
    // the button's centre in the picture's coordinates, and which edge it is beyond
    val a = IntArray(2).also { anchor.getLocationInWindow(it) }
    val f = IntArray(2).also { frame.getLocationInWindow(it) }
    val ax = a[0] + anchor.width / 2f - f[0]
    val ay = a[1] + anchor.height / 2f - f[1]
    flashAnchor.set(ax, ay)
    val w = frame.width.toFloat()
    val h = frame.height.toFloat()
    val beyond = mapOf('T' to -ay, 'B' to ay - h, 'L' to -ax, 'R' to ax - w)
    val edge = beyond.maxByOrNull { it.value }!!.let { if (it.value > 0f) it.key else
        listOf('T' to ay, 'B' to h - ay, 'L' to ax, 'R' to w - ax).minByOrNull { p -> p.second }!!.first }
    val vertical = edge == 'L' || edge == 'R'
    val dock = org.photoall.film.ui.FlashDock(this, vertical).apply {
        setModes(Settings.flashModes, flashMode()) { i -> i != Settings.FLASH_OVERPOWER || rawCapture }
        onBlocked = { status.text = "压光需要先在参数里开启 RAW"; haptics.play(Haptics.Event.ERROR) }
        onPick = { i ->
            store[Settings.FLASH] = i.toFloat()
            haptics.play(Haptics.Event.SEGMENT)
            main.removeCallbacks(closeFlashSoon)
            main.postDelayed(closeFlashSoon, 380) // let the plate land first
        }
    }
    dock.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
    val dw = dock.measuredWidth.toFloat()
    val dh = dock.measuredHeight.toFloat()
    val margin = dp(10).toFloat()
    // along the edge: level with the button, kept inside the picture
    var x = when (edge) { 'L' -> margin; 'R' -> w - dw - margin; else -> (ax - dw / 2).coerceIn(margin, w - dw - margin) }
    var y = when (edge) { 'T' -> margin; 'B' -> h - dh - margin; else -> (ay - dh / 2).coerceIn(margin, h - dh - margin) }
    // The strip always lies against the edge. Along it, it takes the nearest place to the
    // button that touches nothing on the picture (the readout, the histogram, the
    // controls; not the passing rotate offer). With no such place it stays level with the
    // button, and the readout or histogram under it fades out while it is open.
    val readout = overlay.readoutRect()
    val hist = overlay.histogramRect()
    val taken = mutableListOf<android.graphics.RectF>().apply {
        if (!readout.isEmpty) add(readout)
        if (!hist.isEmpty) add(hist)
    }
    for (i in 0 until frame.childCount) {
        val c = frame.getChildAt(i)
        if (c === viewfinder || c === curtain || c === overlay || c === rotateButton || c.visibility != View.VISIBLE || c.width == 0) continue
        taken += android.graphics.RectF(c.left + c.translationX, c.top + c.translationY,
            c.right + c.translationX, c.bottom + c.translationY)
    }
    fun clear(px: Float, py: Float) = taken.none { android.graphics.RectF.intersects(it, android.graphics.RectF(px, py, px + dw, py + dh)) }
    val along = if (vertical) y else x
    val lo = margin
    val hi = (if (vertical) h - dh else w - dw) - margin
    val step = dp(4).toFloat()
    var found: Float? = null
    var d = 0f
    while (found == null && (along - d >= lo || along + d <= hi)) {
        for (p in floatArrayOf(along - d, along + d)) {
            if (p < lo || p > hi) continue
            if (if (vertical) clear(x, p) else clear(p, y)) { found = p; break }
        }
        d += step
    }
    if (found != null) { if (vertical) y = found!! else x = found!! }
    val box = android.graphics.RectF(x, y, x + dw, y + dh)
    val coverReadout = !readout.isEmpty && android.graphics.RectF.intersects(readout, box)
    val coverHist = !hist.isEmpty && android.graphics.RectF.intersects(hist, box)
    android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
        duration = 200
        addUpdateListener {
            val a = it.animatedValue as Float
            if (coverReadout) overlay.readoutAlpha = a
            if (coverHist) overlay.histogramAlpha = a
        }
        if (coverReadout || coverHist) start()
    }
    x = x.coerceIn(0f, maxOf(0f, w - dw))
    y = y.coerceIn(0f, maxOf(0f, h - dh))
    frame.addView(dock, FrameLayout.LayoutParams(-2, -2))
    dock.x = x
    dock.y = y
    flashDock = dock
    flashBack.isEnabled = true
    // frosted glass: a blurred still of the picture under it
    dock.frostSize.set(w, h)
    dock.frostOrigin.set(x, y)
    val vw = viewfinder.width
    val vh = viewfinder.height
    if (vw > 0 && vh > 0) runCatching {
        val still = android.graphics.Bitmap.createBitmap(maxOf(1, vw / 4), maxOf(1, vh / 4), android.graphics.Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(viewfinder, still, { result ->
            if (result == android.view.PixelCopy.SUCCESS && flashDock === dock) dock.frost = frosted(still)
        }, main)
    }
    // it grows out of the button: from a small blot at the button's centre to its place
    dock.pivotX = (ax - x).coerceIn(0f, dw)
    dock.pivotY = (ay - y).coerceIn(0f, dh)
    dock.alpha = 0f
    dock.scaleX = if (vertical) 0.5f else 0.2f
    dock.scaleY = if (vertical) 0.2f else 0.5f
    dock.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(340)
        .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1.12f)).start()
    dock.stagger(fromStart = if (vertical) ay < y + dh / 2 else ax < x + dw / 2)
    haptics.play(Haptics.Event.SEGMENT)
    main.removeCallbacks(closeFlashSoon)
    main.postDelayed(closeFlashSoon, 5000)
    coach?.event("flash_open")
}

/** The strip folds back into the flash button and goes. */
internal fun CameraActivity.closeFlashModes() {
    val dock = flashDock ?: return
    coach?.event("flash_close")
    val fromReadout = overlay.readoutAlpha
    val fromHist = overlay.histogramAlpha
    if (fromReadout < 1f || fromHist < 1f) android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 260
        startDelay = 80
        addUpdateListener {
            val k = it.animatedValue as Float
            overlay.readoutAlpha = fromReadout + (1f - fromReadout) * k
            overlay.histogramAlpha = fromHist + (1f - fromHist) * k
        }
        start()
    }
    flashDock = null
    flashBack.isEnabled = false
    main.removeCallbacks(closeFlashSoon)
    dock.isEnabled = false
    dock.animate().cancel()
    dock.animate().alpha(0f).scaleX(if (dock.width > dock.height) 0.2f else 0.5f)
        .scaleY(if (dock.width > dock.height) 0.5f else 0.2f).setDuration(200)
        .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
        .withEndAction { (dock.parent as? android.view.ViewGroup)?.removeView(dock) }.start()
}

/** The flash mode in use: 0 off; a lens with a flash; the mixed mode (overpower) needs RAW. */
internal fun CameraActivity.flashMode(): Int {
    if (exposure?.hasFlash != true) return 0
    val mode = store[Settings.FLASH].toInt().coerceIn(0, Settings.flashModes.lastIndex)
    return if (mode == Settings.FLASH_OVERPOWER && !rawCapture) 0 else mode
}
