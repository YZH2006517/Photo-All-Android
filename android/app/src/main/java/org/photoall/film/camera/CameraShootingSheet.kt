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

/** Roll frame counter, film format cropper, blind-box session guard, active pipeline card, and morphing shooting-settings sheet. */

internal fun CameraActivity.currentFormat(): Int = store[Settings.FORMAT].toInt().coerceIn(0, Settings.formatSpecs.lastIndex)

internal fun CameraActivity.rollLength(): Int = Settings.formatSpec(currentFormat()).exposures

/** Frames already taken on this roll (0 .. rollLength()-1). */
internal fun CameraActivity.rollFrame(): Int = rollPrefs.getInt("frame", 0).coerceIn(0, rollLength() - 1)

/** A photo was saved: one frame on; after the format's roll length a new roll starts. */
internal fun CameraActivity.advanceRoll() {
    val limit = rollLength()
    val next = rollFrame() + 1
    rollPrefs.edit().apply {
        if (next >= limit) putInt("frame", 0).putInt("roll", rollPrefs.getInt("roll", 1) + 1)
        else putInt("frame", next)
    }.apply()
}

/** Centre-crops [src] to the exact physical aspect ratio of [formatIndex] while preserving Android 14+ EDR Gainmap. */
internal fun CameraActivity.cropToFormat(src: Bitmap, formatIndex: Int): Bitmap {
    val spec = Settings.formatSpec(formatIndex)
    val w = src.width
    val h = src.height
    if (w <= 4 || h <= 4) return src
    val isPortrait = h >= w
    val targetAspect = if (isPortrait) spec.shortMm / spec.longMm else spec.longMm / spec.shortMm
    val curAspect = w.toFloat() / h.toFloat()
    val cw: Int
    val ch: Int
    if (curAspect > targetAspect) {
        ch = h
        cw = (h * targetAspect).roundToInt().coerceIn(2, w)
    } else {
        cw = w
        ch = (w / targetAspect).roundToInt().coerceIn(2, h)
    }
    if (kotlin.math.abs(cw - w) <= 2 && kotlin.math.abs(ch - h) <= 2) return src
    val x = ((w - cw) / 2).coerceAtLeast(0)
    val y = ((h - ch) / 2).coerceAtLeast(0)
    val cropped = Bitmap.createBitmap(src, x, y, cw, ch)
    if (android.os.Build.VERSION.SDK_INT >= 34 && src.hasGainmap()) {
        runCatching {
            val gm = src.gainmap
            val gb = gm?.gainmapContents
            if (gm != null && gb != null && !gb.isRecycled) {
                val gx = ((x.toFloat() / w) * gb.width).roundToInt().coerceIn(0, gb.width - 1)
                val gy = ((y.toFloat() / h) * gb.height).roundToInt().coerceIn(0, gb.height - 1)
                val gw = ((cw.toFloat() / w) * gb.width).roundToInt().coerceIn(1, gb.width - gx)
                val gh = ((ch.toFloat() / h) * gb.height).roundToInt().coerceIn(1, gb.height - gy)
                cropped.gainmap = android.graphics.Gainmap(gm, Bitmap.createBitmap(gb, gx, gy, gw, gh))
            }
        }
    }
    src.recycle()
    return cropped
}

/**
 * Flash modes, the main switches as tiles, the viewfinder aids and saving RAW, one tap
 * away (the design's 拍摄设置 sheet). Rebuilt whenever a setting changes while open.
 */
internal fun CameraActivity.hideBlindBoxSavePill() {
    if (!fromBlindBox) return
    fromBlindBox = false
    blindBoxExitBack.isEnabled = false
    if (isBlindBoxPillReady() && blindBoxSavePill.visibility == View.VISIBLE) {
        blindBoxSavePill.animate().alpha(0f).setDuration(180L).withEndAction {
            blindBoxSavePill.visibility = View.GONE
            blindBoxSavePill.alpha = 1f
        }.start()
    }
}

/** Saves the current temporary blind-box combo into Presets on explicit user tap. */
internal fun CameraActivity.promptSaveBlindBoxPreset() {
    haptics.play(Haptics.Event.SEGMENT)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(8))
    }
    val sheet = Sheet(this, "保存盲盒预设", box)
    val input = android.widget.EditText(this).apply {
        setText(blindBoxSuggestedName)
        setSelection(text.length)
        setSingleLine(true)
        textSize = 15f
        setTextColor(Style.TEXT)
        setHintTextColor(Style.TEXT_3)
        hint = "输入预设名称"
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = Style.surface(this@promptSaveBlindBoxPreset, fill = Style.SURFACE_2, radiusDp = 14f, stroke = Style.HAIRLINE)
    }
    box.addView(label(12f).apply {
        text = "将保存当前胶卷、相纸、画幅与冲洗/滤镜参数为可复用预设"
        setTextColor(Style.TEXT_3)
    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    box.addView(input, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(12) })
    val saveBtn = TextView(this).apply {
        text = "存为预设"; textSize = 14.5f; typeface = Style.medium; gravity = Gravity.CENTER
        setTextColor(Style.BG)
        background = Style.surface(this@promptSaveBlindBoxPreset, fill = Style.ACCENT, radiusDp = 16f)
        Style.pressable(this)
        setOnClickListener {
            val chosenName = input.text.toString().trim().ifEmpty { blindBoxSuggestedName }
            val parts = setOf(Presets.Part.FILM, Presets.Part.PAPER, Presets.Part.DEVELOP, Presets.Part.LUT, Presets.Part.DENOISE)
            Presets.add(this@promptSaveBlindBoxPreset, chosenName, store, parts, remember = false)
            Presets.list(this@promptSaveBlindBoxPreset).lastOrNull()?.let {
                org.photoall.film.settings.Recipe.setFrom(this@promptSaveBlindBoxPreset, it.created)
            }
            org.photoall.film.settings.Recipe.clearBlindBox(this@promptSaveBlindBoxPreset)
            org.photoall.film.settings.Recipe.clearBlindBoxSnapshot(this@promptSaveBlindBoxPreset)
            haptics.play(Haptics.Event.LOCKED)
            hideBlindBoxSavePill()
            sheet.dismiss()
            android.widget.Toast.makeText(this@promptSaveBlindBoxPreset, "已保存预设「$chosenName」", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    box.addView(saveBtn, LinearLayout.LayoutParams(-1, dp(44)))
    sheet.show()
}

/** Shown when exiting a blind-box camera session: save as preset, or discard & restore pre-blind-box state. */
internal fun CameraActivity.promptExitBlindBox() {
    if (!fromBlindBox) {
        blindBoxExitBack.isEnabled = false
        finish()
        return
    }
    haptics.play(Haptics.Event.SEGMENT)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(8))
    }
    val sheet = Sheet(this, "退出盲盒拍摄", box)
    val input = android.widget.EditText(this).apply {
        setText(blindBoxSuggestedName)
        setSelection(text.length)
        setSingleLine(true)
        textSize = 15f
        setTextColor(Style.TEXT)
        setHintTextColor(Style.TEXT_3)
        hint = "输入预设名称"
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = Style.surface(this@promptExitBlindBox, fill = Style.SURFACE_2, radiusDp = 14f, stroke = Style.HAIRLINE)
    }
    box.addView(label(12.5f).apply {
        text = "是否将本次盲盒组合保存为预设？选择不保存将恢复进入盲盒前的胶卷、画幅与调参状态。"
        setTextColor(Style.TEXT_2)
    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    box.addView(input, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(12) })

    val saveBtn = TextView(this).apply {
        text = "保存为预设并退出"; textSize = 14.5f; typeface = Style.medium; gravity = Gravity.CENTER
        setTextColor(Style.BG)
        background = Style.surface(this@promptExitBlindBox, fill = Style.ACCENT, radiusDp = 16f)
        Style.pressable(this)
        setOnClickListener {
            val chosenName = input.text.toString().trim().ifEmpty { blindBoxSuggestedName }
            val parts = setOf(Presets.Part.FILM, Presets.Part.PAPER, Presets.Part.DEVELOP, Presets.Part.LUT, Presets.Part.DENOISE)
            Presets.add(this@promptExitBlindBox, chosenName, store, parts, remember = false)
            Presets.list(this@promptExitBlindBox).lastOrNull()?.let {
                org.photoall.film.settings.Recipe.setFrom(this@promptExitBlindBox, it.created)
            }
            org.photoall.film.settings.Recipe.clearBlindBox(this@promptExitBlindBox)
            org.photoall.film.settings.Recipe.clearBlindBoxSnapshot(this@promptExitBlindBox)
            haptics.play(Haptics.Event.LOCKED)
            hideBlindBoxSavePill()
            sheet.dismiss()
            android.widget.Toast.makeText(this@promptExitBlindBox, "已保存预设「$chosenName」", android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }
    val discardBtn = TextView(this).apply {
        text = "不保存，恢复原状"; textSize = 14.5f; typeface = Style.medium; gravity = Gravity.CENTER
        setTextColor(Style.TEXT)
        background = Style.surface(this@promptExitBlindBox, fill = Style.SURFACE_2, radiusDp = 16f, stroke = Style.HAIRLINE)
        Style.pressable(this)
        setOnClickListener {
            org.photoall.film.settings.Recipe.restoreBlindBoxSnapshot(this@promptExitBlindBox, store)
            haptics.play(Haptics.Event.SEGMENT)
            hideBlindBoxSavePill()
            sheet.dismiss()
            android.widget.Toast.makeText(this@promptExitBlindBox, "已恢复进入盲盒前的拍摄设置", android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }
    box.addView(saveBtn, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) })
    box.addView(discardBtn, LinearLayout.LayoutParams(-1, dp(44)))
    sheet.show()
}

/**
 * Compact "一条线" vertical timeline card: each node displays ONE crisp summary line by default;
 * tapping any node smoothly expands/collapses its detailed explanation.
 */
internal fun CameraActivity.buildPipelineCard(nodes: List<org.photoall.film.settings.Recipe.PipelineNode>): View {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = Style.surface(this@buildPipelineCard, fill = 0x10ffffff, radiusDp = 13f, stroke = Style.HAIRLINE)
    }
    for ((idx, node) in nodes.withIndex()) {
        val isLast = idx == nodes.lastIndex
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // Left vertical connecting rail + status dot ("一条线")
        val railCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val railW = (1.5f * resources.displayMetrics.density).roundToInt().coerceAtLeast(2)
        railCol.addView(View(this).apply { setBackgroundColor(if (idx == 0) Color.TRANSPARENT else 0x38ffffff) },
            LinearLayout.LayoutParams(railW, dp(6)))
        railCol.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (node.active) setColor(if (isLast) 0xff2de0b8.toInt() else Style.ACCENT)
                else { setColor(Color.TRANSPARENT); setStroke(dp(2), Style.TEXT_3) }
            }
        }, LinearLayout.LayoutParams(dp(7), dp(7)))
        railCol.addView(View(this).apply { setBackgroundColor(if (isLast) Color.TRANSPARENT else 0x38ffffff) },
            LinearLayout.LayoutParams(railW, 0, 1f))
        row.addView(railCol, LinearLayout.LayoutParams(dp(12), -1).apply { marginEnd = dp(9) })

        // Right compact 1-line block (detail collapsed by default; tap row to peek detail!)
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, if (isLast) 0 else dp(8))
        }
        val headRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headRow.addView(TextView(this).apply {
            text = "${node.step.take(2)} ${node.title}"
            textSize = 12f
            typeface = if (node.active) Style.medium else Style.regular
            setTextColor(if (node.active) Style.TEXT else Style.TEXT_3)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        headRow.addView(TextView(this).apply {
            text = node.badge
            textSize = 9.5f
            typeface = Style.medium
            setTextColor(if (node.active) (if (isLast) 0xff0d1210.toInt() else Style.BG) else Style.TEXT_3)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(if (node.active) (if (isLast) 0xff2de0b8.toInt() else Style.ACCENT) else 0x16ffffff)
            }
        })
        textCol.addView(headRow, LinearLayout.LayoutParams(-1, -2))

        val detailTv = TextView(this).apply {
            text = node.detail
            textSize = 11f
            setTextColor(Style.TEXT_2)
            setLineSpacing(0f, 1.15f)
            visibility = View.GONE
        }
        textCol.addView(detailTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        row.setOnClickListener {
            haptics.play(Haptics.Event.SEGMENT)
            detailTv.visibility = if (detailTv.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    return card
}

internal fun CameraActivity.setFocusMode(mode: Int) {
    val m = mode.coerceIn(0, 2)
    camera?.cameraControl?.cancelFocusAndMetering()
    zsl?.unlockFocus()
    overlay.hideFocus()
    if (focusMode() != m) store[Settings.FOCUS] = m.toFloat()
}

internal fun CameraActivity.showQuickSheet() {
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    // Keep dynamic expandable/morphing cards unwrapped so LiquidKeys.Glass never hijacks
    // their LinearLayout.LayoutParams or clips TransitionManager ChangeBounds animations!
    org.photoall.film.ui.LiquidKeys.keepDrawn(body)
    val sheet = Sheet(this, "拍摄设置", body)

    fun animateLayout() {
        val tr = android.transition.TransitionSet().apply {
            ordering = android.transition.TransitionSet.ORDERING_TOGETHER
            addTransition(android.transition.ChangeBounds().apply {
                duration = 240L
                interpolator = android.view.animation.PathInterpolator(0.20f, 0.90f, 0.25f, 1.0f)
            })
            addTransition(android.transition.Fade(android.transition.Fade.IN).apply {
                duration = 190L; startDelay = 45L
            })
            addTransition(android.transition.Fade(android.transition.Fade.OUT).apply {
                duration = 110L
            })
        }
        android.transition.TransitionManager.beginDelayedTransition(body, tr)
    }

    // State inside this sheet (all updated in-place -> ZERO removeAllViews(), ZERO twitch!)
    var pipelineExpanded = false
    var expandedTile: String? = null // null | "format" | "focus" | "guides" | "exposure"
    var themeExpanded = false

    // ---- 1. Collapsed "生效链路" Summary Pill + Smoothly Expandable "一条线" Detail ----
    val pipelineCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = Style.surface(this@showQuickSheet, fill = Style.SURFACE_2, radiusDp = 16f, stroke = Style.HAIRLINE)
    }
    val pipeSummaryTitle = label(13f).apply { typeface = Style.medium; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    val pipeSummaryBadge = TextView(this).apply {
        textSize = 10.5f; typeface = Style.medium
        setPadding(dp(8), dp(3), dp(8), dp(3))
    }
    val pipeChevron = label(12f).apply { text = "▾"; setTextColor(Style.TEXT_3) }
    val pipeHeader = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(View(this@showQuickSheet).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xff2de0b8.toInt()) }
        }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(9) })
        addView(pipeSummaryTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        addView(pipeSummaryBadge, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        addView(pipeChevron)
    }
    val pipeDetailHost = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(0, dp(10), 0, dp(2))
    }
    pipelineCard.addView(pipeHeader, LinearLayout.LayoutParams(-1, -2))
    pipelineCard.addView(pipeDetailHost, LinearLayout.LayoutParams(-1, -2))
    body.addView(pipelineCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

    // ---- 2. 2x2 Morphing Expandable Control Tiles (画幅 | 对焦, 参考线 | 曝光) ----
    class MorphTile(
        val id: String,
        val title: String,
        val root: LinearLayout,
        val valueTv: TextView,
        val subTv: TextView,
        val arrowTv: TextView,
        val detailBox: LinearLayout,
    )

    val tileRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val tileRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val morphTiles = LinkedHashMap<String, MorphTile>()

    lateinit var syncAll: () -> Unit

    fun toggleTile(id: String) {
        haptics.play(Haptics.Event.SEGMENT)
        animateLayout()
        expandedTile = if (expandedTile == id) null else id
        syncAll()
    }

    fun makeMorphTile(id: String, title: String, buildDetail: (LinearLayout) -> Unit): MorphTile {
        val valueTv = label(12f).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            maxLines = 1
        }
        val arrowTv = label(11f).apply { text = "▾"; setTextColor(Style.TEXT_3) }
        val subTv = label(11.5f).apply {
            setTextColor(Style.TEXT_3); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@showQuickSheet).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(14f).apply { text = title; typeface = Style.medium }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(valueTv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(5) })
                addView(arrowTv)
            })
            addView(subTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            setOnClickListener { toggleTile(id) }
        }
        val detailBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10), 0, dp(2))
        }
        buildDetail(detailBox)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(11), dp(13), dp(11))
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(detailBox, LinearLayout.LayoutParams(-1, -2))
        }
        return MorphTile(id, title, card, valueTv, subTv, arrowTv, detailBox).also { morphTiles[id] = it }
    }

    // Option card references for zero-twitch in-place highlight updates
    val formatOptionViews = mutableListOf<Triple<LinearLayout, CameraActivity.FormatWireframeView, List<TextView>>>()
    val focusOptionViews = mutableListOf<Pair<LinearLayout, List<TextView>>>()
    val guideOptionViews = mutableListOf<Pair<LinearLayout, TextView>>()
    val expModeViews = mutableListOf<Pair<LinearLayout, TextView>>()
    val expAidChips = mutableListOf<Triple<TextView, String, String>>()

    // Tile A: 画幅 (6 visual wireframe format cards in 2x3 grid — NO separate duplicate section!)
    val formatTile = makeMorphTile("format", "画幅") { box ->
        for (rowSpecs in Settings.formatSpecs.chunked(3)) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((ci, spec) in rowSpecs.withIndex()) {
                val wire = FormatWireframeView(spec, spec.index == currentFormat())
                val nameTv = label(13f).apply { text = spec.shortName; typeface = Style.medium; gravity = Gravity.CENTER }
                val metaTv = label(10f).apply {
                    text = "${spec.ratioLabel} · ${spec.exposures}张"
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(Style.TEXT_3); gravity = Gravity.CENTER
                }
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    addView(wire, LinearLayout.LayoutParams(dp(34), dp(26)))
                    addView(nameTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                    addView(metaTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) })
                    Style.pressable(this)
                    setOnClickListener {
                        haptics.play(Haptics.Event.SEGMENT)
                        if (currentFormat() != spec.index) store[Settings.FORMAT] = spec.index.toFloat()
                        syncAll()
                    }
                }
                formatOptionViews += Triple(cell, wire, listOf(nameTv, metaTv))
                r.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (ci > 0) marginStart = dp(6) })
            }
            box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { if (box.childCount > 0) topMargin = dp(6) })
        }
    }

    // Tile B: 对焦 (3 direct touch cards)
    val focusDescs = listOf("自动追焦 · 双击锁定", "点按画面即锁焦", "拖动滑杆精确调焦")
    val focusTile = makeMorphTile("focus", "对焦") { box ->
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in Settings.focusModes.indices) {
            val t1 = label(13f).apply { text = Settings.focusModes[i]; typeface = Style.medium; gravity = Gravity.CENTER }
            val t2 = label(10f).apply { text = focusDescs[i]; setTextColor(Style.TEXT_3); gravity = Gravity.CENTER; maxLines = 2 }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(9), dp(8), dp(9))
                addView(t1); addView(t2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                Style.pressable(this)
                setOnClickListener {
                    haptics.play(Haptics.Event.SEGMENT)
                    setFocusMode(i)
                    syncAll()
                }
            }
            focusOptionViews += cell to listOf(t1, t2)
            r.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        box.addView(r, LinearLayout.LayoutParams(-1, -2))
    }

    // Tile C: 参考线 (all 5 guide options in clean wrapped pills)
    val guideTile = makeMorphTile("guides", "参考线") { box ->
        val flow = org.photoall.film.ui.FlowRow(this, dp(6), dp(6))
        for (i in Settings.guideNames.indices) {
            val tv = label(12.5f).apply { text = Settings.guideNames[i]; typeface = Style.medium; gravity = Gravity.CENTER }
            val cell = LinearLayout(this).apply {
                gravity = Gravity.CENTER; setPadding(dp(12), dp(8), dp(12), dp(8))
                addView(tv)
                Style.pressable(this)
                setOnClickListener {
                    haptics.play(Haptics.Event.SEGMENT)
                    store[Settings.GUIDES] = i.toFloat()
                    syncAll()
                }
            }
            guideOptionViews += cell to tv
            flow.addView(cell, android.view.ViewGroup.LayoutParams(-2, dp(36)))
        }
        box.addView(flow, LinearLayout.LayoutParams(-1, -2))
        box.addView(label(10.5f).apply { text = "参考线会自动对齐当前画幅裁切框"; setTextColor(Style.TEXT_3) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    // Tile D: 曝光 (Auto vs Manual + tucked exposure aids: 胶片测光 / 高光保护 / 按胶片 ISO)
    val expTile = makeMorphTile("exposure", "曝光") { box ->
        val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((idx, lbl) in listOf("自动测光", "手动曝光 (M)").withIndex()) {
            val tv = label(13f).apply { text = lbl; typeface = Style.medium; gravity = Gravity.CENTER }
            val cell = LinearLayout(this).apply {
                gravity = Gravity.CENTER; setPadding(dp(10), dp(9), dp(10), dp(9))
                addView(tv); Style.pressable(this)
                setOnClickListener {
                    haptics.play(Haptics.Event.SEGMENT)
                    store[Settings.MANUAL] = idx.toFloat()
                    syncAll()
                }
            }
            expModeViews += cell to tv
            seg.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx > 0) marginStart = dp(6) })
        }
        box.addView(seg, LinearLayout.LayoutParams(-1, -2))
        val aidFlow = org.photoall.film.ui.FlowRow(this, dp(6), dp(6))
        for ((name, key) in listOf("胶片测光" to Settings.SOFT_3A, "高光保护" to Settings.HIGHLIGHT, "按胶片 ISO" to Settings.FILM_ISO)) {
            val pill = TextView(this).apply {
                text = name; textSize = 12f; typeface = Style.medium; gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0); Style.pressable(this)
                setOnClickListener {
                    haptics.play(Haptics.Event.SEGMENT)
                    store[key] = if (store.flag(key)) 0f else 1f
                    syncAll()
                }
            }
            expAidChips += Triple(pill, name, key)
            aidFlow.addView(pill, android.view.ViewGroup.LayoutParams(-2, dp(34)))
        }
        box.addView(aidFlow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    tileRow1.addView(formatTile.root)
    tileRow1.addView(focusTile.root)
    tileRow2.addView(guideTile.root)
    tileRow2.addView(expTile.root)
    body.addView(tileRow1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    body.addView(tileRow2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

    // ---- 3. Compact Quick Toggle Strip (直方图 / 峰值对焦 / 加边框 / 存 RAW [/ 录屏]) ----
    val quickPills = mutableListOf<Triple<TextView, String, () -> Boolean>>()
    val quickFlow = org.photoall.film.ui.FlowRow(this, dp(7), dp(7))
    fun addQuickToggle(name: String, isOn: () -> Boolean, toggle: () -> Unit) {
        val tv = TextView(this).apply {
            text = name; textSize = 12.5f; typeface = Style.medium; gravity = Gravity.CENTER
            setPadding(dp(13), 0, dp(13), 0); Style.pressable(this)
            setOnClickListener {
                haptics.play(Haptics.Event.SEGMENT)
                toggle()
                syncAll()
            }
        }
        quickPills += Triple(tv, name, isOn)
        quickFlow.addView(tv, android.view.ViewGroup.LayoutParams(-2, dp(36)))
    }
    addQuickToggle("直方图", { store.flag(Settings.HISTOGRAM) }) { store[Settings.HISTOGRAM] = if (store.flag(Settings.HISTOGRAM)) 0f else 1f }
    addQuickToggle("峰值对焦", { store.flag(Settings.PEAKING) }) { store[Settings.PEAKING] = if (store.flag(Settings.PEAKING)) 0f else 1f }
    addQuickToggle("拍摄加边框", { store.flag(Settings.FRAME_AUTO) }) { store[Settings.FRAME_AUTO] = if (store.flag(Settings.FRAME_AUTO)) 0f else 1f }
    addQuickToggle("同时存 RAW", { store.flag(Settings.KEEP_RAW) }) { store[Settings.KEEP_RAW] = if (store.flag(Settings.KEEP_RAW)) 0f else 1f }
    if (store.flag(Settings.REEL_ON)) {
        addQuickToggle("拍摄录屏", { org.photoall.film.reel.Reel.state.running }) { toggleReel() }
    }
    body.addView(quickFlow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

    // ---- 4. Tucked-Away Single-Row "外观与主题" Accordion Card ----
    val themeCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = Style.surface(this@showQuickSheet, fill = Style.SURFACE_2, radiusDp = 16f, stroke = Style.HAIRLINE)
    }
    val themeValTv = label(12f).apply { setTextColor(Style.TEXT_2) }
    val themeArrow = label(12f).apply { text = "▾"; setTextColor(Style.TEXT_3) }
    val themeHeader = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(label(13.5f).apply { text = "外观与主题"; typeface = Style.medium }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(themeValTv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        addView(themeArrow)
    }
    val themeBody = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(0, dp(10), 0, dp(2))
        addView(org.photoall.film.ui.ThemePicker(this@showQuickSheet, store[Settings.THEME].toInt()) { index ->
            if (index.toFloat() != store[Settings.THEME]) {
                store[Settings.THEME] = index.toFloat()
                sheet.dismissNow()
                captureForTheme { recreate() }
            }
        }, LinearLayout.LayoutParams(-1, dp(156)))
        if (Style.glass) {
            addView(label(11.5f).apply { text = "主题色 · 自动取最新照片颜色"; setTextColor(Style.TEXT_3); setPadding(0, dp(Space.S), 0, dp(Space.XS)) })
            addView(accentRow { color ->
                if (color != Style.groundColor) {
                    Style.saveGroundColor(this@showQuickSheet, color)
                    sheet.dismissNow()
                    captureForTheme { recreate() }
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
    }
    themeHeader.setOnClickListener {
        haptics.play(Haptics.Event.SEGMENT)
        animateLayout()
        themeExpanded = !themeExpanded
        if (themeExpanded) expandedTile = null
        syncAll()
    }
    themeCard.addView(themeHeader, LinearLayout.LayoutParams(-1, -2))
    themeCard.addView(themeBody, LinearLayout.LayoutParams(-1, -2))
    body.addView(themeCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

    // ---- 5. Bottom Clean Two-Way Actions ----
    fun way(labelText: String, go: () -> Unit) = TextView(this).apply {
        text = labelText; textSize = 13.5f; gravity = Gravity.CENTER; maxLines = 1
        setTextColor(Style.TEXT_2); typeface = Style.medium
        background = Style.surface(this@showQuickSheet, fill = Style.SURFACE_2, radiusDp = 18f)
        Style.pressable(this)
        setOnClickListener { go() }
    }
    body.addView(LinearLayout(this).apply {
        addView(way("全部参数") { sheet.dismiss(); openSettings() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        addView(way("重看新手教程") {
            sheet.dismiss()
            getSharedPreferences("coach", MODE_PRIVATE).edit()
                .putBoolean("home", false)
                .putBoolean("camera", false)
                .putBoolean("gallery", false)
                .putBoolean("lightbox", false)
                .apply()
            main.postDelayed({ startCoach() }, 350)
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(8) })
    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

    // ---- In-Place State Sync (Zero Rebuild, Zero Twitch!) ----
    fun styleOptionBox(v: View, selected: Boolean) {
        v.background = Style.surface(
            this@showQuickSheet,
            fill = if (selected) (Style.ACCENT and 0x00ffffff or 0x22000000) else 0x0cffffff,
            radiusDp = 11f,
            stroke = if (selected) Style.ACCENT else Style.HAIRLINE,
        )
    }

    fun styleChipPill(tv: TextView, on: Boolean) {
        tv.setTextColor(if (on) Style.BG else Style.TEXT_2)
        tv.background = Style.surface(
            this@showQuickSheet,
            fill = if (on) Style.ACCENT else Style.SURFACE_2,
            radiusDp = 999f,
            stroke = if (on) 0 else Style.HAIRLINE,
        )
    }

    // NEVER removeView/addView or assign LinearLayout.LayoutParams to a non-LinearLayout child!
    fun layoutRow(row: LinearLayout, a: MorphTile, b: MorphTile) {
        val rowExpanded = expandedTile == a.id || expandedTile == b.id
        row.orientation = if (rowExpanded) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        fun directChild(v: View): View? = when {
            v.parent === row -> v
            (v.parent as? View)?.parent === row -> v.parent as View
            else -> null
        }
        directChild(a.root)?.layoutParams = if (rowExpanded) {
            LinearLayout.LayoutParams(-1, -2)
        } else {
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(4) }
        }
        directChild(b.root)?.layoutParams = if (rowExpanded) {
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        } else {
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(4) }
        }
    }

    syncAll = {
        // 1. Pipeline summary & optional expanded timeline
        val nodes = org.photoall.film.settings.Recipe.inspect(this, store)
        val changes = org.photoall.film.settings.Recipe.changes(store).size
        val hasBlind = org.photoall.film.settings.Recipe.blindBox(this) != null
        val fmt = Settings.formatSpec(currentFormat())
        val filmTitle = org.photoall.film.settings.Recipe.filmName(store)
        val paperShort = if (!store.flag(Settings.FILM_ON)) "直出"
            else if (store.flag(Settings.PRINT_ON)) paperName(FilmEngine.papers[store["paper"].toInt().coerceIn(0, FilmEngine.papers.lastIndex)])
            else "直扫"
        pipeSummaryTitle.text = "$filmTitle · $paperShort · ${fmt.shortName}"
        pipeSummaryBadge.text = when {
            changes > 0 -> "调参 +$changes"
            hasBlind -> "盲盒中"
            else -> "原值"
        }
        val badgeLit = changes > 0 || hasBlind
        pipeSummaryBadge.setTextColor(if (badgeLit) Style.BG else Style.TEXT_2)
        pipeSummaryBadge.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(if (badgeLit) Style.ACCENT else 0x18ffffff)
        }
        pipeChevron.text = if (pipelineExpanded) "▴" else "▾"
        pipeDetailHost.visibility = if (pipelineExpanded) View.VISIBLE else View.GONE
        if (pipelineExpanded) {
            pipeDetailHost.removeAllViews()
            pipeDetailHost.addView(buildPipelineCard(nodes), LinearLayout.LayoutParams(-1, -2))
            pipeDetailHost.addView(label(10.5f).apply {
                text = "轻点任意一层查看详细说明"
                setTextColor(Style.TEXT_3)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            val actions = org.photoall.film.ui.FlowRow(this, dp(8), dp(8))
            if (changes > 0 || hasBlind) {
                actions.addView(chip("恢复胶卷原值（$changes 项）", true) {
                    val n = org.photoall.film.settings.Recipe.clearChanges(store)
                    org.photoall.film.settings.Recipe.clearBlindBox(this@showQuickSheet)
                    haptics.play(Haptics.Event.SEGMENT)
                    android.widget.Toast.makeText(this@showQuickSheet, "已清除 $n 项覆写，回到「${org.photoall.film.settings.Recipe.filmName(store)}」原样", android.widget.Toast.LENGTH_SHORT).show()
                    syncAll()
                }, android.view.ViewGroup.LayoutParams(-2, dp(34)))
            }
            actions.addView(chip("进入调参台 ›", false) {
                sheet.dismiss()
                tuneBench.launch(Intent(this@showQuickSheet, org.photoall.film.gallery.TuneActivity::class.java), org.photoall.film.ui.PageMotion.openCompat(this@showQuickSheet))
            }, android.view.ViewGroup.LayoutParams(-2, dp(34)))
            pipeDetailHost.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        // 2. Morph tiles header values & expansion states
        val focus = focusMode()
        val guides = store[Settings.GUIDES].toInt().coerceIn(0, Settings.guideNames.lastIndex)
        val manual = store.flag(Settings.MANUAL)

        formatTile.valueTv.text = "${fmt.shortName} ${fmt.ratioLabel}"
        formatTile.subTv.text = if (expandedTile == "format") "${fmt.longMm.toInt()}×${fmt.shortMm.toInt()}mm · ${fmt.exposures}张/卷 · 同步取景与成片裁切" else "${fmt.exposures} 张/卷"

        focusTile.valueTv.text = Settings.focusModes[focus]
        focusTile.subTv.text = focusDescs[focus]

        guideTile.valueTv.text = if (guides == 0) "关" else Settings.guideNames[guides]
        guideTile.subTv.text = if (guides == 0) "构图辅助" else "已对齐画幅框"

        val expAidCount = listOf(Settings.SOFT_3A, Settings.HIGHLIGHT, Settings.FILM_ISO).count { store.flag(it) }
        expTile.valueTv.text = if (manual) "手动 M" else "自动"
        expTile.subTv.text = if (manual) "ISO ${Settings.iso(store[Settings.ISO])} · ${Settings.shutterLabel(store[Settings.SHUTTER])}"
            else if (expAidCount > 0) "已开 $expAidCount 项测光辅助" else "自动测光"

        for (t in morphTiles.values) {
            val isExp = expandedTile == t.id
            val isLit = when (t.id) {
                "format" -> fmt.index != 0
                "focus" -> focus != 0
                "guides" -> guides != 0
                else -> manual || expAidCount > 0
            }
            t.valueTv.setTextColor(if (isExp || isLit) Style.ACCENT else Style.TEXT_2)
            t.arrowTv.text = if (isExp) "▴" else "▾"
            t.arrowTv.setTextColor(if (isExp) Style.ACCENT else Style.TEXT_3)
            t.detailBox.visibility = if (isExp) View.VISIBLE else View.GONE
            t.root.background = Style.surface(
                this@showQuickSheet,
                fill = if (isExp) (Style.ACCENT and 0x00ffffff or 0x16000000) else if (isLit) (Style.ACCENT and 0x00ffffff or 0x0d000000) else Style.SURFACE_2,
                radiusDp = 16f,
                stroke = if (isExp || isLit) Style.ACCENT else Style.HAIRLINE,
            )
        }
        layoutRow(tileRow1, formatTile, focusTile)
        layoutRow(tileRow2, guideTile, expTile)

        // Update option highlights inside each morph tile in-place
        for ((idx, triple) in formatOptionViews.withIndex()) {
            val sel = idx == fmt.index
            styleOptionBox(triple.first, sel)
            triple.second.active = sel
            triple.third[0].setTextColor(if (sel) Style.ACCENT else Style.TEXT)
            triple.third[1].setTextColor(if (sel) Style.TEXT_2 else Style.TEXT_3)
        }
        for ((idx, pair) in focusOptionViews.withIndex()) {
            val sel = idx == focus
            styleOptionBox(pair.first, sel)
            pair.second[0].setTextColor(if (sel) Style.ACCENT else Style.TEXT)
            pair.second[1].setTextColor(if (sel) Style.TEXT_2 else Style.TEXT_3)
        }
        for ((idx, pair) in guideOptionViews.withIndex()) {
            val sel = idx == guides
            styleOptionBox(pair.first, sel)
            pair.second.setTextColor(if (sel) Style.ACCENT else Style.TEXT_2)
        }
        for ((idx, pair) in expModeViews.withIndex()) {
            val sel = (idx == 1) == manual
            styleOptionBox(pair.first, sel)
            pair.second.setTextColor(if (sel) Style.ACCENT else Style.TEXT_2)
        }
        for ((pill, _, key) in expAidChips) {
            styleChipPill(pill, store.flag(key))
        }

        // 3. Quick toggles
        for ((tv, _, isOn) in quickPills) {
            styleChipPill(tv, isOn())
        }

        // 4. Theme drawer
        val themeNames = (Settings.byKey[Settings.THEME] as? org.photoall.film.settings.Setting.Choice)?.options
        themeValTv.text = themeNames?.getOrNull(store[Settings.THEME].toInt()) ?: "主题"
        if (org.photoall.film.ui.Christmas.open && store[Settings.THEME].toInt() != org.photoall.film.ui.Christmas.THEME) themeValTv.append(" · 圣诞限时")
        themeArrow.text = if (themeExpanded) "▴" else "▾"
        themeBody.visibility = if (themeExpanded) View.VISIBLE else View.GONE
    }

    pipeHeader.setOnClickListener {
        haptics.play(Haptics.Event.SEGMENT)
        animateLayout()
        pipelineExpanded = !pipelineExpanded
        if (pipelineExpanded) expandedTile = null
        syncAll()
    }

    syncAll()
    sheetRefresh = { key -> if (key != Settings.FLASH) syncAll() }
    sheet.setOnDismissListener { sheetRefresh = null; coach?.resume() }
    haptics.play(Haptics.Event.SEGMENT)
    coach?.event("quick_open")
    coach?.pause()
    sheet.show()
}
