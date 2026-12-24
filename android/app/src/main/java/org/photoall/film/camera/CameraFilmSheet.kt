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

/** Film stock selector sheet, LUT selector sheet, accent color picker, and shared sheet UI builders. */

/**
 * Choosing the look (the design's 胶片与相纸 sheet): stocks as cartridges by family,
 * the paper (or a straight scan), the creative LUT and its strength, and the film's
 * grain, halation and couplers. The straight-out switch turns the film off.
 */
internal fun CameraActivity.showFilmSheet() {
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val sheet = Sheet(this, "胶片与相纸", body)
    val stocks = FilmEngine.filmStocks
    val families = org.photoall.film.settings.LookFamilies.FILM.map { f -> f to { n: String -> org.photoall.film.settings.LookFamilies.film(n) == f } }
        .filter { (_, test) -> stocks.any(test) }
    var family = families.indexOfFirst { (_, test) -> test(filmName()) }.coerceAtLeast(0)
    var refreshPending = false
    var syncing = false

    fun styleChip(b: Button, on: Boolean) {
        b.background = Style.surface(this, fill = if (on) Style.TEXT else Color.TRANSPARENT, radiusDp = 18f, stroke = if (on) 0 else Style.HAIRLINE)
        b.setTextColor(if (on) Style.BG else Style.TEXT_2)
    }
    fun styleFilmCard(card: LinearLayout, chosen: Boolean) {
        card.background = Style.surface(this, fill = Style.SURFACE_2, radiusDp = 14f,
            stroke = if (chosen) Style.ACCENT else Style.HAIRLINE)
        card.isSelected = chosen
        card.foreground = if (chosen) GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(2), Style.ACCENT)
        } else null
        if (android.os.Build.VERSION.SDK_INT >= 30) card.stateDescription = if (chosen) "已选" else null
    }

    // Unified spacing tokens for Camera detail sheets
    val sectionGap = dp(18)
    val rowGap = dp(10)
    val chipGap = dp(8)
    val cardGap = dp(12)

    body.setPadding(0, dp(2), 0, dp(8))

    // 1. 直出 switch (updated in place without tearing down the sheet)
    val straightRow = switchRow("直出", "不套胶片，只保留 LUT", !store.flag(Settings.FILM_ON)) {
        if (!syncing) store[Settings.FILM_ON] = if (store.flag(Settings.FILM_ON)) 0f else 1f
    }
    val straightSwitch = straightRow.getChildAt(1) as android.widget.Switch
    body.addView(straightRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = rowGap })

    // 2. Family tabs + reusable horizontal film strip
    val familyChips = mutableListOf<Button>()
    val strip = LinearLayout(this)
    val scroller = android.widget.HorizontalScrollView(this).apply {
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength((28 * resources.displayMetrics.density).toInt())
        isHorizontalScrollBarEnabled = false
        addView(strip)
    }
    val filmCards = mutableListOf<Pair<Int, LinearLayout>>()
    var syncAll: () -> Unit = {}

    fun populateStrip(centerChosen: Boolean) {
        strip.removeAllViews()
        filmCards.clear()
        val filmOn = store.flag(Settings.FILM_ON)
        val current = store["film"].toInt()
        var chosenView: View? = null
        stocks.forEachIndexed { i, name ->
            if (!families[family].second(name)) return@forEachIndexed
            val chosen = filmOn && i == current
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(Space.S), dp(Space.S), dp(Space.S), dp(Space.S))
                styleFilmCard(this, chosen)
                contentDescription = CanisterView.displayName(name)
                addView(CanisterView(this@showFilmSheet).apply { stock = name }, LinearLayout.LayoutParams(dp(64), dp(82)))
                addView(View(this@showFilmSheet), LinearLayout.LayoutParams(1, dp(8)))
                addView(label(12f).apply {
                    text = CanisterView.displayName(name)
                    typeface = Style.medium
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2))
                addView(label(10f).apply {
                    val iso = Regex("(\\d+)[a-z]?$").find(name)?.groupValues?.get(1) ?: ""
                    text = if (name.contains("vision3")) "手卷 $iso" else "ISO $iso"
                    maxLines = 1
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(Style.TEXT_2)
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2))
                Style.pressable(this)
                setOnClickListener {
                    // a stock: a made film's look goes with it, the 调参台's changes stay
                    org.photoall.film.settings.Recipe.switchFilm(store) {
                        if (!store.flag(Settings.FILM_ON)) store[Settings.FILM_ON] = 1f
                        store["film"] = i.toFloat()
                    }
                    haptics.play(Haptics.Event.SEGMENT)
                }
            }
            strip.addView(card, LinearLayout.LayoutParams(dp(114), -2).apply { marginEnd = cardGap })
            filmCards += i to card
            if (chosen) chosenView = card
        }
        scroller.post {
            if (centerChosen) {
                chosenView?.let { v -> scroller.scrollTo((v.left - (scroller.width - v.width) / 2).coerceAtLeast(0), 0) }
                    ?: scroller.scrollTo(0, 0)
            } else {
                scroller.scrollTo(0, 0)
            }
        }
    }

    body.addView(LinearLayout(this).apply {
        setPadding(0, dp(4), 0, rowGap)
        families.forEachIndexed { i, (name, _) ->
            val b = chip(name, i == family) {
                if (family != i) {
                    family = i
                    familyChips.forEachIndexed { idx, btn -> styleChip(btn, idx == family) }
                    populateStrip(centerChosen = false)
                }
            }
            familyChips += b
            addView(b, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = chipGap })
        }
    })
    body.addView(scroller, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

    // 3. Paper strip (reused in place, zero scroll reset or flicker)
    body.addView(sheetTitle("相纸"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = sectionGap - dp(4); bottomMargin = rowGap })
    val paperChips = mutableListOf<Pair<Int, Button>>() // -1 = 直接扫描, 0..N = paper index
    val paperScroller = android.widget.HorizontalScrollView(this).apply {
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength((28 * resources.displayMetrics.density).toInt())
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(this@showFilmSheet).apply {
            val scanBtn = chip("直接扫描", store.flag(Settings.FILM_ON) && !store.flag(Settings.PRINT_ON)) {
                store[Settings.PRINT_ON] = 0f
            }
            paperChips += -1 to scanBtn
            addView(scanBtn, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = chipGap })
            FilmEngine.papers.forEachIndexed { i, name ->
                val b = chip(paperName(name), store.flag(Settings.FILM_ON) && store.flag(Settings.PRINT_ON) && store["paper"].toInt() == i) {
                    store[Settings.PRINT_ON] = 1f
                    store["paper"] = i.toFloat()
                }
                paperChips += i to b
                addView(b, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = chipGap })
            }
        })
    }
    body.addView(paperScroller)
    paperScroller.post {
        val activePaper = if (store.flag(Settings.PRINT_ON)) store["paper"].toInt() else -1
        paperChips.firstOrNull { it.first == activePaper }?.second?.let { v ->
            paperScroller.scrollTo((v.left - (paperScroller.width - v.width) / 2).coerceAtLeast(0), 0)
        }
    }

    // 4. Creative LUT row + strength slider (visibility toggled in place)
    body.addView(sheetTitle("LUT（在胶片之后）"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = sectionGap; bottomMargin = rowGap })
    val lutOffBtn = chip("关", false) { store[Settings.LUT_ON] = 0f }
    val lutPickBtn = chip("选择 LUT…", false) { showLutSheet() }
    body.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(lutOffBtn, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = chipGap })
        addView(lutPickBtn, LinearLayout.LayoutParams(0, dp(36), 1f))
    })
    val lutSlider = sliderRow("LUT 强度", Settings.LUT_STRENGTH, 0f, 1f)
    body.addView(lutSlider, LinearLayout.LayoutParams(-1, -2).apply { topMargin = rowGap })

    // 5. Film character chips + grain size slider (visibility toggled in place)
    body.addView(sheetTitle("颗粒与光学"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = sectionGap; bottomMargin = rowGap })
    val optChips = mutableListOf<Pair<String, Button>>()
    body.addView(LinearLayout(this).apply {
        for ((name, key) in listOf("颗粒" to "grain", "光晕" to "halation", "耦合剂" to "couplers")) {
            val b = chip(name, store.flag(key)) { store[key] = if (store.flag(key)) 0f else 1f }
            optChips += key to b
            addView(b, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = chipGap })
        }
    })
    val grainSlider = sliderRow("颗粒大小", "size", 0.01f, 2.5f)
    body.addView(grainSlider, LinearLayout.LayoutParams(-1, -2).apply { topMargin = rowGap })

    body.addView(Button(this).apply {
        text = "全部胶片参数"
        Style.textButton(this, 14f)
        setTextColor(Style.TEXT_2)
        setOnClickListener { sheet.dismiss(); openSettings() }
    }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })

    syncAll = {
        syncing = true
        val filmOn = store.flag(Settings.FILM_ON)
        val printOn = store.flag(Settings.PRINT_ON)
        val current = store["film"].toInt()
        val paper = store["paper"].toInt()
        val lut = chosenLut()
        val lutActive = store.flag(Settings.LUT_ON) && lut != 0
        if (straightSwitch.isChecked != !filmOn) straightSwitch.isChecked = !filmOn
        for ((idx, card) in filmCards) {
            val chosen = filmOn && idx == current
            if (card.isSelected != chosen) styleFilmCard(card, chosen)
        }
        for ((idx, btn) in paperChips) {
            val on = if (idx < 0) (filmOn && !printOn) else (filmOn && printOn && idx == paper)
            styleChip(btn, on)
        }
        styleChip(lutOffBtn, !lutActive)
        lutPickBtn.text = if (lut == 0) "选择 LUT…" else LutLibrary.name(lut)
        styleChip(lutPickBtn, lutActive)
        lutSlider.visibility = if (lutActive) View.VISIBLE else View.GONE
        for ((key, btn) in optChips) styleChip(btn, store.flag(key))
        grainSlider.visibility = if (store.flag("grain")) View.VISIBLE else View.GONE
        syncing = false
    }

    populateStrip(centerChosen = true)
    syncAll()

    // Update states in place on setting changes — zero removeAllViews(), zero scroll jump or flicker.
    sheetRefresh = { key ->
        if (key in setOf("film","paper",Settings.FILM_ON,Settings.PRINT_ON,Settings.LUT_ON,Settings.LUT,"grain","halation","couplers")
            && !refreshPending) {
            refreshPending = true
            body.postOnAnimation {
                refreshPending = false
                if (body.isAttachedToWindow) syncAll()
            }
        }
    }
    sheet.setOnDismissListener { sheetRefresh = null }
    haptics.play(Haptics.Event.SEGMENT)
    sheet.show()
}

/**
 * Choosing a creative LUT: search, a family filter, and the list with the current one
 * marked. Picking one applies it (switching LUTs on) and the sheet sinks away. A long press
 * keeps a LUT in 收藏 (a heart on its row, the first family), another long press lets it go.
 */
internal fun CameraActivity.showLutSheet() {
    val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(2), 0, dp(10)) }
    // only the rows on screen exist, used again as it scrolls: four hundred laid out at once, each
    // on its own live glass, made every scrolled frame late
    val list = android.widget.ListView(this).apply {
        divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        dividerHeight = dp(10)
        clipToPadding = false
        setPadding(0, dp(10), 0, dp(20))
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        cacheColorHint = Color.TRANSPARENT
    }
    // a fixed height: switching families must not make the sheet jump
    val sheet = Sheet(this, "LUT（在胶片之后）", list, header = head, fixedHeight = 0.78f, ownScroll = true)
    lutSheet = sheet
    // the user's own first among the families, then the camera looks, then the films
    val groups = LutLibrary.listed(this).map { LutLibrary.group(it) }.filter { it.isNotEmpty() }.distinct()
        .sortedBy { if (it == LutLibrary.USER_GROUP) 0 else 1 }
    var group: String? = null
    var query = ""
    val chips = LinearLayout(this)
    var shown = listOf<Int>()
    var kept = setOf<Int>()
    var current = 0
    var refill: () -> Unit = {}

    /** One row, filled again for each LUT it comes to show. */
    class Row {
        val name = label(15f)
        val family = label(11f).apply { setTextColor(Style.TEXT_3) }
        val heart = ImageView(this@showLutSheet).apply { setImageDrawable(Icon(Icon.Kind.HEART, Style.ACCENT, 2f, filled = true)) }
        val check = ImageView(this@showLutSheet).apply { setImageDrawable(Icon(Icon.Kind.CHECK, Style.ACCENT, 2f, filled = true)) }
        val pencil = ImageView(this@showLutSheet).apply {
            setImageDrawable(Icon(Icon.Kind.PENCIL, Style.TEXT_3, 1.8f))
            setPadding(dp(Space.S), dp(Space.S), dp(Space.XS), dp(Space.S))
            contentDescription = "重命名"
        }
        val bin = ImageView(this@showLutSheet).apply {
            setImageDrawable(Icon(Icon.Kind.TRASH, Style.TEXT_3, 1.8f))
            setPadding(dp(Space.S), dp(Space.S), 0, dp(Space.S))
            contentDescription = "删除"
        }
        private val plain = Style.surface(this@showLutSheet, fill = if (Style.palette.light) 0x09000000 else 0x10ffffff, radiusDp = 13f, stroke = Style.HAIRLINE)
        private val raised = Style.surface(this@showLutSheet, fill = Style.SURFACE_2, radiusDp = 13f, stroke = Style.ACCENT)
        val view = LinearLayout(this@showLutSheet).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(this@showLutSheet).apply {
                orientation = LinearLayout.VERTICAL
                addView(name)
                addView(family, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(heart, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(Space.S) })
            addView(check, LinearLayout.LayoutParams(dp(20), dp(20)))
            // the user's own can be renamed and removed: the pencil before the bin
            addView(pencil, LinearLayout.LayoutParams(dp(30), dp(30)))
            addView(bin, LinearLayout.LayoutParams(dp(30), dp(30)))
            tag = this@Row
        }

        private fun seen(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }

        fun show(i: Int) {
            val title = LutLibrary.name(i)
            val g = LutLibrary.group(i)
            val chosen = i == current
            name.text = title
            name.setTextColor(if (chosen) Style.ACCENT else Style.TEXT)
            family.text = g
            seen(family, g.isNotEmpty())
            seen(heart, i in kept)
            seen(check, chosen)
            val own = LutLibrary.isUser(i)
            seen(pencil, own)
            seen(bin, own)
            view.background = if (chosen) raised else plain
            view.setPadding(dp(15), dp(13), dp(15), dp(13))
            pencil.setOnClickListener {
                haptics.play(Haptics.Event.SEGMENT)
                org.photoall.film.settings.SettingsSheets.showInputSheet(
                    context = this@showLutSheet,
                    title = "重命名 LUT",
                    message = "只改 App 里显示的名字，LUT 本身和原文件都不变。",
                    initialText = title,
                    hint = "LUT 名称",
                    confirmLabel = "保存",
                    onConfirm = { text ->
                        if (LutLibrary.rename(this@showLutSheet, i, text)) {
                            status.text = "已重命名为 ${LutLibrary.name(i)}"
                            refill()
                        } else status.text = "名字不能为空"
                    },
                )
            }
            bin.setOnClickListener {
                haptics.play(Haptics.Event.LOCKED)
                org.photoall.film.settings.SettingsSheets.showConfirmSheet(
                    context = this@showLutSheet,
                    title = "删除“$title”？",
                    message = "只删除导入到 App 里的这份 LUT，原文件不受影响。",
                    confirmLabel = "删除",
                    cancelLabel = "取消",
                    onConfirm = {
                        val chosenNow = chosenLut()
                        LutLibrary.delete(this@showLutSheet, i)
                        when {
                            chosenNow == i -> { store[Settings.LUT_ON] = 0f; store[Settings.LUT] = 0f }
                            chosenNow > i -> store[Settings.LUT] = (chosenNow - 1).toFloat()
                        }
                        sheet.dismiss()
                        status.text = "已删除 $title"
                    },
                )
            }
            view.setOnClickListener {
                if (i == 0) store[Settings.LUT_ON] = 0f else pickLut(i)
                haptics.play(Haptics.Event.SEGMENT)
                main.postDelayed({ sheet.dismiss() }, 120)
            }
            // 收藏: a long press keeps it, another lets it go
            view.setOnLongClickListener {
                if (i == 0) return@setOnLongClickListener false
                val now = LutLibrary.toggleFavourite(this@showLutSheet, i)
                haptics.play(Haptics.Event.LOCKED)
                status.text = if (now) "已收藏 $title" else "已取消收藏 $title"
                refill()
                true
            }
        }
    }

    // nothing to show: one row of words in its place (the second kind of view)
    val rows = object : android.widget.BaseAdapter() {
        override fun getCount() = shown.size.coerceAtLeast(1)
        override fun getItem(at: Int): Any? = shown.getOrNull(at)
        override fun getItemId(at: Int) = (shown.getOrNull(at) ?: -1).toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(at: Int) = if (shown.isEmpty()) 1 else 0
        override fun areAllItemsEnabled() = false
        override fun isEnabled(at: Int) = false // a row takes its own taps
        override fun getView(at: Int, old: View?, parent: android.view.ViewGroup): View {
            if (shown.isEmpty()) return sheetNote(
                when {
                    group == LutLibrary.FAVOURITES && query.isEmpty() -> "还没有收藏：长按一款 LUT 收藏，再长按取消"
                    group == LutLibrary.USER_GROUP && query.isEmpty() -> "还没有自制 LUT：在「LUT 编辑」制作后可一键导入这里"
                    else -> "没有找到“$query”"
                })
            val row = old?.tag as? Row ?: Row()
            row.show(shown[at])
            return row.view
        }
    }
    /** The list made again; where it stands is kept ([top]: back to its head, another family or search). */
    fun fill(top: Boolean = false) {
        current = if (store.flag(Settings.LUT_ON)) chosenLut() else 0
        kept = (1 until LutLibrary.count).filter { LutLibrary.isFavourite(this, it) }.toSet()
        shown = (listOf(0) + LutLibrary.listed(this, current)).filter { i ->
            val g = LutLibrary.group(i)
            val inGroup = when (group) {
                LutLibrary.FAVOURITES -> i in kept
                LutLibrary.USER_GROUP -> LutLibrary.isUser(i)
                else -> i == 0 || group == null || g == group
            }
            inGroup && (query.isEmpty() || LutLibrary.name(i).contains(query, true) || g.contains(query, true))
        }
        rows.notifyDataSetChanged()
        if (top) list.setSelection(0)
    }
    list.adapter = rows
    refill = { fill() }
    fun fillChips() {
        chips.removeAllViews()
        val ordered = listOf<String?>(null, LutLibrary.FAVOURITES, LutLibrary.USER_GROUP) +
            groups.filter { it != LutLibrary.USER_GROUP }
        for (g in ordered)
            chips.addView(chip(g ?: "全部", g == group) { group = g; fillChips(); fill(top = true) },
                LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(8) })
    }
    head.addView(android.widget.EditText(this).apply {
        hint = "搜索 ${LutLibrary.listed(this@showLutSheet).size} 款 LUT"
        textSize = 15f
        isSingleLine = true
        setTextColor(Style.TEXT)
        setHintTextColor(Style.TEXT_3)
        setPadding(dp(Space.M), dp(Space.S), dp(Space.M), dp(Space.S))
        background = Style.surface(this@showLutSheet, fill = Style.BG, radiusDp = 12f)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { query = e?.toString()?.trim() ?: ""; fill(top = true) }
        })
    }, LinearLayout.LayoutParams(-1, -2))
    head.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength((28 * resources.displayMetrics.density).toInt());
        isHorizontalScrollBarEnabled = false
        setPadding(0, dp(12), 0, dp(10))
        addView(chips)
    })
    // 3D LUTs of the user's own: Adobe / Resolve .cube or .zip archives (single or batch)
    head.addView(chip("＋ 批量导入 LUT（.cube / .zip）", false) {
        sheet.dismiss()
        runCatching { importLut.launch(arrayOf("*/*")) }
            .onFailure { status.text = "打不开文件选择器" }
    }, LinearLayout.LayoutParams(-2, dp(36)).apply { topMargin = dp(2); bottomMargin = dp(10) })
    head.addView(View(this).apply { setBackgroundColor(Style.HAIRLINE) }, LinearLayout.LayoutParams(-1, dp(1).coerceAtLeast(1)))
    fillChips()
    fill()
    sheet.show()
    // open at the LUT in use
    shown.indexOf(current).takeIf { it > 0 }?.let { list.setSelectionFromTop(it, dp(60)) }
}

/**
 * 经典's 主题色, the colour of its ground: 自动 (the latest photo's colours), deep grounds of
 * a few hues, and one of the user's own (a hue, its strength and depth, shown as it is
 * chosen). [pick] gets the colour, 0 for 自动.
 */
internal fun CameraActivity.accentRow(pick: (Int) -> Unit): View {
    val presets = intArrayOf(0, 0xff1e3a5f.toInt(), 0xff1d4f57.toInt(), 0xff1f4d3a.toInt(), 0xff3d2a5c.toInt(),
        0xff6b3550.toInt(), 0xff5c1f2e.toInt(), 0xff5a3d24.toInt(), 0xff2e2e33.toInt())
    val current = Style.groundColor
    fun dot(color: Int, chosen: Boolean, custom: Boolean = false) = View(this).apply {
        val fill = color
        background = object : android.graphics.drawable.Drawable() {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            override fun draw(c: android.graphics.Canvas) {
                val b = bounds; val r = minOf(b.width(), b.height()) / 2f; val cx = b.exactCenterX(); val cy = b.exactCenterY()
                if (custom) {
                    p.shader = android.graphics.SweepGradient(cx, cy, intArrayOf(0xffff453a.toInt(), 0xffffd60a.toInt(), 0xff30d158.toInt(),
                        0xff64d2ff.toInt(), 0xff0a84ff.toInt(), 0xffbf5af2.toInt(), 0xffff453a.toInt()), null)
                    c.drawCircle(cx, cy, r - 6 * resources.displayMetrics.density, p); p.shader = null
                } else if (color == 0) {
                    // 自动: the latest photo's colours (the ground as it is made from it)
                    val shot = Style.ambient
                    val rr = r - 6 * resources.displayMetrics.density
                    if (shot != null) {
                        p.shader = android.graphics.BitmapShader(shot, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
                            setLocalMatrix(android.graphics.Matrix().apply { setScale(rr * 2 / shot.width, rr * 2 / shot.height); postTranslate(cx - rr, cy - rr) })
                        }
                    } else p.color = 0xff48484b.toInt()
                    c.drawCircle(cx, cy, rr, p); p.shader = null
                    p.color = 0xffffffff.toInt(); p.textAlign = android.graphics.Paint.Align.CENTER; p.textSize = 11 * resources.displayMetrics.density
                    c.drawText("自动", cx, cy + 4 * resources.displayMetrics.density, p)
                } else { p.color = fill; c.drawCircle(cx, cy, r - 6 * resources.displayMetrics.density, p) }
                if (chosen) {
                    p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 2 * resources.displayMetrics.density; p.color = Style.TEXT
                    c.drawCircle(cx, cy, r - 1.5f * resources.displayMetrics.density, p); p.style = android.graphics.Paint.Style.FILL
                }
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
            @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        contentDescription = if (custom) "自定义背景色" else if (color == 0) "自动：取最新照片的颜色" else "背景色"
        Style.pressable(this)
    }
    return android.widget.HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(this@accentRow).apply {
            gravity = Gravity.CENTER_VERTICAL
            for (c in presets) addView(dot(c, c == current).apply {
                setOnClickListener { haptics.play(Haptics.Event.SEGMENT); pick(c) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            // the user's own: the chosen one when it is none of the above
            addView(dot(current, current != 0 && current !in presets, custom = true).apply {
                setOnClickListener { haptics.play(Haptics.Event.SEGMENT); customAccent(current, pick) }
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
        })
    }
}

/** A colour of the user's own: hue and strength, the swatch showing it as it is set. */
internal fun CameraActivity.customAccent(start: Int, pick: (Int) -> Unit) {
    val hsv = FloatArray(3)
    Color.colorToHSV(if (start == 0) 0xff1e3a5f.toInt() else start, hsv)
    val swatch = View(this)
    fun show() { swatch.background = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(14).toFloat(); setColor(Color.HSVToColor(hsv)) } }
    fun bar(max: Int, value: Int, set: (Int) -> Unit) = android.widget.SeekBar(this).apply {
        this.max = max; progress = value
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, user: Boolean) { set(p); show() }
            override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
        })
    }
    show()
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(Space.L), dp(Space.M), dp(Space.L), 0)
        addView(swatch, LinearLayout.LayoutParams(-1, dp(56)))
        addView(label(12f).apply { text = "色相"; setTextColor(Style.TEXT_2); setPadding(0, dp(Space.M), 0, 0) })
        addView(bar(360, hsv[0].toInt()) { hsv[0] = it.toFloat() })
        addView(label(12f).apply { text = "浓淡"; setTextColor(Style.TEXT_2); setPadding(0, dp(Space.S), 0, 0) })
        addView(bar(100, (hsv[1] * 100).toInt()) { hsv[1] = it / 100f })
        addView(label(12f).apply { text = "明暗"; setTextColor(Style.TEXT_2); setPadding(0, dp(Space.S), 0, 0) })
        addView(bar(100, (hsv[2] * 100).toInt()) { hsv[2] = (it / 100f).coerceAtLeast(0.12f) })
    }
    android.app.AlertDialog.Builder(this)
        .setTitle("自定义背景色")
        .setView(body)
        .setNegativeButton("取消", null)
        .setPositiveButton("使用") { _, _ -> pick(Color.HSVToColor(hsv)) }
        .show()
}

/** A titled slider for one setting, the value shown on the right. */
internal fun CameraActivity.sliderRow(title: String, key: String, min: Float, max: Float) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(0, dp(Space.M), 0, 0)
    val value = label(12f).apply { typeface = android.graphics.Typeface.MONOSPACE }
    fun show(v: Float) { value.text = if (max <= 1f) "%.0f%%".format(v * 100) else "%.2f".format(v) }
    show(store[key])
    addView(LinearLayout(this@sliderRow).apply {
        addView(label(12f).apply { text = title; setTextColor(Style.TEXT_2) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(value)
    })
    addView(org.photoall.film.ui.Slider(this@sliderRow).apply {
        this.max = 1000
        progress = ((store[key] - min) / (max - min) * 1000).roundToInt()
        onChange = { p ->
            val v = min + (max - min) * p / 1000f
            store[key] = v
            show(v)
        }
    }, LinearLayout.LayoutParams(-1, dp(32)))
}

/** "kodak portra endura" -> "Portra Endura", "kodak 2383" -> "2383". */
internal fun CameraActivity.paperName(name: String) = org.photoall.film.settings.LookFamilies.paperName(name)

internal fun CameraActivity.sheetTitle(text: String) = label(12f).apply {
    this.text = text
    setTextColor(Style.TEXT_2)
    setPadding(0, dp(Space.M), 0, dp(Space.S))
}

internal fun CameraActivity.sheetNote(text: String) = label(12f).apply {
    this.text = text
    setTextColor(Style.TEXT_3)
    setPadding(0, dp(Space.S), 0, 0)
}

/** A switch tile: title and value on top, a line of detail below; outlined when on. */
internal fun CameraActivity.tile(title: String, value: String, detail: String, on: Boolean, onClick: () -> Unit) =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(Space.M), dp(Space.S), dp(Space.M), dp(Space.S))
        background = Style.surface(this@tile, fill = if (on) (Style.ACCENT and 0x00ffffff or 0x14000000) else Style.SURFACE_2,
            radiusDp = 14f, stroke = if (on) Style.ACCENT else Style.HAIRLINE)
        addView(LinearLayout(this@tile).apply {
            addView(label(14f).apply { text = title; typeface = Style.medium }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label(12f).apply {
                text = value
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(if (on) Style.ACCENT else Style.TEXT_2)
            })
        })
        addView(View(this@tile), LinearLayout.LayoutParams(1, dp(6), 1f))
        addView(label(12f).apply {
            text = detail
            setTextColor(Style.TEXT_2)
            maxLines = 2 // the narrower side panel in landscape wraps rather than cuts
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        Style.pressable(this)
        setOnClickListener { haptics.play(Haptics.Event.SEGMENT); onClick() }
    }

internal fun CameraActivity.tileRow(vararg tiles: View) = LinearLayout(this).apply {
    // wrap the content (large system fonts), at least the design's 76 dp
    tiles.forEachIndexed { i, t ->
        addView(t, LinearLayout.LayoutParams(0, -1, 1f).apply {
            if (i > 0) marginStart = dp(4)
            if (i < tiles.lastIndex) marginEnd = dp(4)
        })
    }
    minimumHeight = dp(76)
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
}

/** An on/off chip: filled in the text colour when on, outlined when off. */
internal fun CameraActivity.chip(text: String, on: Boolean, onClick: () -> Unit) = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = 13f
    stateListAnimator = null
    Style.compact(this, 14f)
    background = Style.surface(this@chip, fill = if (on) Style.TEXT else Color.TRANSPARENT, radiusDp = 18f,
        stroke = if (on) 0 else Style.HAIRLINE)
    setTextColor(if (on) Style.BG else Style.TEXT_2)
    Style.pressable(this)
    setOnClickListener { haptics.play(Haptics.Event.SEGMENT); onClick() }
}
