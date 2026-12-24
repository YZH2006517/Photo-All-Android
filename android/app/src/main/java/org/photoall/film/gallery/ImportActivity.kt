package org.photoall.film.gallery

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import org.photoall.film.engine.FilmEngine
import org.photoall.film.export.ExportQueue
import org.photoall.film.export.ExportQueueActivity
import org.photoall.film.export.ExportSheet
import org.photoall.film.export.ExportSpec
import org.photoall.film.settings.FilmLab
import org.photoall.film.settings.LookFamilies
import org.photoall.film.settings.LutLibrary
import org.photoall.film.settings.Presets
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.Setting
import org.photoall.film.settings.SettingValues
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsPanel
import org.photoall.film.settings.SettingsSheets
import org.photoall.film.settings.SettingsStore
import org.photoall.film.ui.CanisterView
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.LookPicker
import org.photoall.film.ui.RulerDial
import org.photoall.film.ui.Segmented
import org.photoall.film.ui.Space
import org.photoall.film.ui.Style
import org.photoall.film.ui.Swatch
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Developing the user's own pictures: the system photo picker first, then the picture, with one
 * set of controls under it at a time (预设, 胶卷, 相纸, LUT: the look strip; 调整: one value on one
 * ruler), the file's format and one button that sends every picture chosen to be developed with
 * that recipe. What is set once and left (胶片色彩, 测光, 边框, 参数) waits behind ⋯ in the title bar.
 * The preview is the engine's own develop, small.
 */
class ImportActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val developer by lazy { PictureDeveloper(this) }
    /** The thumbnails of a long choice, off the preview's thread. */
    private val thumbWorker = Executors.newSingleThreadExecutor()
    private lateinit var store: SettingsStore
    private lateinit var haptics: Haptics

    private var uris: List<Uri> = emptyList()
    private var current = 0

    // the recipe, starting from the camera's (changing it here leaves the camera's alone)
    private var filmOn = true
    private var film = 0
    /** The 传奇 film on (its negative id, [film] its base); 0: none. */
    private var lab = 0
    private var printOn = true
    private var paper = 0
    private var lut = 0
    private var lutStrength = 1f
    private var evThirds = 0
    private var page = FILM
    /** The preset last put on here (its `created`; 0: none). */
    private var presetOn = 0L
    private var presets: List<Presets.Preset> = emptyList()
    // fine adjustments (微调): white balance, how much of the phone's rendering is taken
    // back off, and the EDR headroom; kept between imports
    private val tunePrefs by lazy { getSharedPreferences("import_tune", MODE_PRIVATE) }
    private var temp = 0f
    private var tint = 0f
    private var restore = 1f
    private var edr = 1.5f
    /** 测光: the develop's own exposure judgement (a RAW metered to mid-grey, a picture's scene restore exposure); off, the picture's own brightness. */
    private var meter = true
    /** 导出: the file the develops leave as, kept between imports. */
    private var spec = ExportSpec()
    private lateinit var formatName: TextView
    private lateinit var formatSpace: TextView
    private var framed = false
    private lateinit var scope: ScopeView

    private lateinit var preview: ImageView
    private lateinit var busy: TextView
    private lateinit var thumbs: LinearLayout
    private lateinit var thumbScroll: HorizontalScrollView
    private lateinit var picker: LookPicker
    /** The LUT each place of the strip stands for (0 first: none). */
    private var lutStrip: List<Int> = listOf(0)
    private lateinit var groupTabs: LinearLayout
    private lateinit var groupScroll: HorizontalScrollView
    private lateinit var pages: Segmented
    /** 调整: the values, the one in hand and the ruler it is set on. */
    private lateinit var adjustPane: LinearLayout
    private lateinit var adjustKeys: List<AdjustKey>
    private lateinit var ruler: RulerDial
    private var inHand = 0
    private lateinit var developButton: TextView
    private lateinit var root: LinearLayout
    private lateinit var pickerStrip: LinearLayout
    /** Where the look strip and 调整 take turns: one height, so the picture never moves. */
    private lateinit var slot: FrameLayout
    private lateinit var mainPanel: LinearLayout
    private var paramsPanel: SettingsPanel? = null
    private var bottomInset = 0

    /**
     * The engine's parameters for this import: the camera's to begin with, changed here
     * only (the camera keeps its own). Film and paper come from the strip.
     */
    private val local = HashMap<String, Float>()
    private val values = object : SettingValues {
        // the look is this screen's own, never the camera's (whose 传奇 film would come along)
        override fun get(key: String) = lookNow(key) ?: local[key] ?: store[key]
        override fun set(key: String, value: Float) {
            if (!setLook(key, value)) {
                if (local[key] == value) return
                local[key] = value
            }
            if (quiet) return
            syncPanel()
            schedulePreview(250L)
        }
        override fun resetAll() {
            for (setting in Settings.all) if (engineParam(setting)) local[setting.key] = Recipe.base(this, setting.key)
            paramsPanel?.refresh()
            syncPanel()
            schedulePreview(60L)
        }
    }
    /** Many values going in at once: one refresh after them, not one each. */
    private var quiet = false
    /** The parameters as they were when the screen opened: "adjusted" is a difference from them. */
    private val initial = HashMap<String, Float>()
    private val openSections = mutableSetOf<String>()

    private val closeParams = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = hideParams()
    }
    private lateinit var recipeLine: TextView
    private var currentMegapixels = 0f // the picture's, as it will be exported
    private var source: Bitmap? = null      // the picture shown, small
    /** The picture's RAW (a DNG from the phone's own camera), developed as RAW; null for a JPEG/HEIC. */
    private var sourceDng: java.nio.ByteBuffer? = null
    private var developedPreview: Bitmap? = null
    private var request = 0
    private var developing = false
    private var groups: List<Pair<String, Int>> = emptyList()
    private var groupOf: (Int) -> String? = { null }
    private var shownGroup: String? = null

    private val pick = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(pickLimit())) { chosen ->
        if (chosen.isNotEmpty()) choose(chosen)
        else if (uris.isEmpty()) offerSources(firstTime = true)
    }

    private val albums = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val chosen = org.photoall.film.collage.PhotoPickerActivity.urisOf(result.data)
        if (chosen.isNotEmpty()) choose(chosen.take(MAX))
        else if (uris.isEmpty()) offerSources(firstTime = true)
    }

    private fun pickAllAlbums() = runCatching {
        albums.launch(
            org.photoall.film.collage.PhotoPickerActivity.multiple(this, "手机相册", MAX)
                .putExtra(org.photoall.film.collage.PhotoPickerActivity.EXTRA_ALL, true),
            org.photoall.film.ui.PageMotion.openCompat(this),
        )
    }.onFailure { pickPictures() }

    // camera RAW files (NEF, CR3, ARW…) are not pictures to the photo picker: the file picker
    private val pickRaw = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { chosen ->
        if (chosen.isNotEmpty()) choose(chosen.take(MAX))
        else if (uris.isEmpty()) offerSources(firstTime = true)
    }

    private fun pickRawFiles() = runCatching {
        pickRaw.launch(arrayOf("image/*", "application/octet-stream"))
    }.onFailure { busy.text = "打不开文件选择器"; busy.visibility = View.VISIBLE }

    /** 相册选图 or 选 RAW 文件; [firstTime] when nothing is chosen yet (then 返回 leaves). */
    private fun offerSources(firstTime: Boolean) {
        val queued = ExportQueue.snapshot().isNotEmpty()
        if (firstTime) { busy.text = "请选择待冲洗照片"; busy.visibility = View.VISIBLE }
        val darkGlass = Style.glass && !Style.palette.light
        fun dp(v: Float) = Style.dp(this, v)
        var pickedAction = false
        SettingsSheets.showCustomSheet(
            context = this,
            title = if (firstTime) "导入冲洗" else "更换照片",
            subtitle = "支持 JPG · HEIC · DNG 及相机 RAW 底片",
            onClosed = { if (firstTime && !pickedAction && uris.isEmpty()) finish() },
        ) { content, close ->
            fun sourceCard(
                kind: Icon.Kind,
                title: String,
                desc: String,
                primary: Boolean = false,
                onClick: () -> Unit,
            ): View {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(18f).toFloat()
                        if (primary) {
                            setColor(if (darkGlass) (Style.ACCENT and 0x00FFFFFF) or 0x26000000 else (Style.ACCENT and 0x00FFFFFF) or 0x1c000000)
                            setStroke(dp(1f).coerceAtLeast(1), (Style.ACCENT and 0x00FFFFFF) or 0x66000000)
                        } else {
                            setColor(if (darkGlass) 0x12ffffff else if (Style.palette.light) 0xfff3f4f7.toInt() else Style.SURFACE_2)
                            setStroke(dp(0.75f).coerceAtLeast(1), if (darkGlass) 0x16ffffff else if (Style.palette.light) 0x10121826 else Style.HAIRLINE)
                        }
                    }
                    Style.pressable(this)
                    setOnClickListener {
                        pickedAction = true
                        haptics.play(Haptics.Event.SEGMENT)
                        close()
                        onClick()
                    }
                }
                val iconBox = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12f).toFloat()
                        setColor(if (primary) Style.ACCENT else if (darkGlass) 0x1affffff else 0x14000000)
                    }
                    addView(ImageView(this@ImportActivity).apply {
                        setImageDrawable(Icon(kind, if (primary) Style.ON_ACCENT else Style.TEXT, 1.8f))
                    }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                }
                card.addView(iconBox, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginEnd = dp(12f) })
                val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textCol.addView(TextView(this).apply {
                    text = title
                    textSize = 15.5f
                    typeface = Style.medium
                    setTextColor(if (primary) Style.ACCENT else Style.TEXT)
                })
                textCol.addView(TextView(this).apply {
                    text = desc
                    textSize = 12f
                    setTextColor(Style.TEXT_2)
                    setPadding(0, dp(2f), 0, 0)
                })
                card.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(TextView(this).apply {
                    text = "›"
                    textSize = 19f
                    setTextColor(if (primary) Style.ACCENT else Style.TEXT_3)
                    setPadding(dp(8f), 0, 0, 0)
                })
                return card
            }

            val items = listOfNotNull(
                sourceCard(Icon.Kind.GRID, "手机相册", "浏览本地相册与全部照片，支持多选", primary = true) { pickAllAlbums() },
                sourceCard(Icon.Kind.LIGHTBOX, "系统选图", "使用系统照片选择器快速选取") { pickPictures() },
                sourceCard(Icon.Kind.OPEN, "RAW 文件", "从文件导入 DNG / NEF / CR3 / ARW 原始底片") { pickRawFiles() },
                if (queued) sourceCard(Icon.Kind.SHARE, "导出队列", "查看正在冲洗与待保存的照片") {
                    org.photoall.film.ui.PageMotion.start(this, Intent(this, ExportQueueActivity::class.java))
                } else null,
            )
            items.forEachIndexed { idx, v ->
                content.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = if (idx == items.lastIndex) dp(12f) else dp(8f)
                })
            }
            content.addView(TextView(this).apply {
                text = if (firstTime) "返回" else "取消"
                textSize = 14.5f
                typeface = Style.medium
                gravity = Gravity.CENTER
                setTextColor(Style.TEXT_2)
                background = GradientDrawable().apply {
                    cornerRadius = dp(16f).toFloat()
                    setColor(if (darkGlass) 0x10ffffff else if (Style.palette.light) 0xfff0f1f5.toInt() else Style.SURFACE_2)
                }
                Style.pressable(this)
                setOnClickListener {
                    haptics.play(Haptics.Event.SEGMENT)
                    close()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46f)))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Style.apply(this)
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        LutLibrary.load(this)
        haptics = Haptics(window.decorView) { store[Settings.HAPTICS].toInt() }
        cameraLook()
        meter = tunePrefs.getBoolean("meter", true)
        framed = tunePrefs.getBoolean("frame", false)
        spec = ExportSpec.last(this)
        ExportQueue.load(this)
        // white balance belongs to one picture: each import starts neutral (it was kept, and a
        // cold setting from an earlier photo turned the next ones cold without a word)
        temp = 0f
        tint = 0f
        restore = tunePrefs.getFloat("restore", 1f)
        edr = if (Edr.supported) tunePrefs.getFloat("edr", 1.5f) else 0f
        // an HDR window while the preview has a gain map (Edr.fitWindow): its highlights shown,
        // and the original (no gain map) not dimmed when held up for comparison
        for (setting in Settings.all) if (engineParam(setting)) initial[setting.key] = store[setting.key]
        // the parameters the last import was developed with, straight on again (相机 goes back)
        // (not over a 传奇 film: its parameters are part of it)
        if (lab == 0) lastParams()?.let { use(it) }
        onBackPressedDispatcher.addCallback(this, closeParams)
        build()
        @Suppress("DEPRECATION")
        val saved = savedInstanceState?.getParcelableArrayList<Uri>(URIS)
        if (!saved.isNullOrEmpty()) choose(saved) else offerSources(firstTime = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelableArrayList(URIS, ArrayList(uris))
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        val dev = developer
        worker.later { dev.close() }
        worker.shutdown()
        thumbWorker.shutdownNow()
        super.onDestroy()
    }

    private fun pickPictures() = runCatching {
        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }.onFailure { busy.text = "打不开相册选择器"; busy.visibility = View.VISIBLE }

    // ---- the screen ------------------------------------------------------------------------

    private fun build() {
        val ground = ground()
        val back = iconKey(Icon.Kind.BACK, "返回") { finish() }
        // the recipe is the title: what the picture is being made with
        recipeLine = TextView(this).apply {
            textSize = 13f
            setTextColor(LIGHT)
            typeface = Style.medium
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val more = iconKey(Icon.Kind.TUNE, "更多设置") { if (!developing) showMore() }
        val again = TextView(this).apply {
            text = "换照片"
            textSize = 14f
            setTextColor(LIGHT)
            gravity = Gravity.CENTER
            setPadding(dp(Space.M), 0, dp(Space.M), 0)
            Style.pressable(this)
            setOnClickListener { if (!developing) offerSources(firstTime = false) }
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(Space.XS), 0)
            addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(recipeLine, LinearLayout.LayoutParams(0, -2, 1f))
            addView(more, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(again, LinearLayout.LayoutParams(-2, dp(48)))
        }
        // the histogram / waveform is for judging an adjustment: on the picture's corner, only in 调整
        scope = ScopeView(this, compact = true).apply {
            mode = ScopeView.Mode.entries.getOrElse(tunePrefs.getInt("scope", 0)) { ScopeView.Mode.HISTOGRAM }
            onModeChanged = { m -> haptics.play(Haptics.Event.SEGMENT); tunePrefs.edit().putInt("scope", m.ordinal).apply() }
            visibility = View.GONE
        }
        preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            // hold to see the picture as it came
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> postDelayed(showOriginal, 180)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        removeCallbacks(showOriginal)
                        developedPreview?.let { setImageBitmap(it); Edr.fitWindow(window, it) }
                    }
                }
                true
            }
        }
        busy = TextView(this).apply {
            textSize = 12f
            setTextColor(LIGHT)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0x99000000.toInt()) }
            visibility = View.GONE
        }
        val stage = FrameLayout(this).apply {
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            addView(scope, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { topMargin = dp(Space.S); marginStart = dp(Space.S) })
            addView(busy, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(Space.S) })
        }
        thumbs = LinearLayout(this).apply { setPadding(dp(Space.GUTTER), 0, dp(Space.GUTTER), 0) }
        thumbScroll = HorizontalScrollView(this).apply {
            isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28))
            isHorizontalScrollBarEnabled = false
            addView(thumbs)
            visibility = View.GONE
        }

        // one slot, two sets of controls: the look strip with its families, or 调整
        picker = LookPicker(this).apply {
            onHover = { i -> haptics.play(Haptics.Event.TICK); if (page != PRESET) applyPick(i, settled = false); markGroup(i) }
            onSettle = { i -> applyPick(i, settled = true) }
        }
        groupTabs = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.S), 0, dp(Space.S), 0)
        }
        groupScroll = HorizontalScrollView(this).apply {
            isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28))
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            addView(groupTabs, FrameLayout.LayoutParams(-2, -1))
        }
        pickerStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
            addView(LookPicker.Marker(this@ImportActivity), LinearLayout.LayoutParams(-1, dp(Space.XS)))
            addView(picker, LinearLayout.LayoutParams(-1, dp(88)).apply { topMargin = dp(Space.XXS) })
            addView(groupScroll, LinearLayout.LayoutParams(-1, dp(Space.XXXL)))
        }
        buildAdjust()
        slot = FrameLayout(this).apply {
            addView(pickerStrip, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
            addView(adjustPane, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        }
        pages = Segmented(this, listOf("预设", "胶卷", "相纸", "LUT", "调整")).apply {
            onPick = { p -> if (p != page) { page = p; haptics.play(Haptics.Event.SEGMENT); showPage(animate = true) } }
        }

        // the file it leaves as beside the one button that makes it
        formatName = TextView(this).apply { textSize = 15f; typeface = Style.medium; setTextColor(Style.TEXT); maxLines = 1 }
        formatSpace = TextView(this).apply { textSize = 11.5f; setTextColor(Style.TEXT_2); maxLines = 1 }
        val format = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.XS), 0, dp(Space.L), 0)
            addView(formatName)
            addView(formatSpace)
            Style.pressable(this)
            setOnClickListener {
                if (developing) return@setOnClickListener
                haptics.play(Haptics.Event.SEGMENT)
                ExportSheet.show(this@ImportActivity, spec, currentMegapixels) { next ->
                    spec = next; next.keep(this@ImportActivity); syncPanel()
                }
            }
        }
        developButton = TextView(this).apply {
            textSize = 16f
            typeface = Style.medium
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(Style.ON_ACCENT)
            background = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(Style.ACCENT) }
            Style.pressable(this)
            setOnClickListener { developAll() }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ground)
            addView(pages, LinearLayout.LayoutParams(-1, dp(Space.X4)))
            addView(LinearLayout(this@ImportActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(format, LinearLayout.LayoutParams(-2, -1))
                addView(developButton, LinearLayout.LayoutParams(0, -1, 1f))
            }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(Space.L) })
        }
        mainPanel = panel
        root = LinearLayout(this)
        setContentView(root.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK)
            addView(top, LinearLayout.LayoutParams(-1, dp(52)))
            addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(thumbScroll, LinearLayout.LayoutParams(-1, dp(Space.X5)).apply { topMargin = dp(Space.M) })
            addView(slot, LinearLayout.LayoutParams(-1, dp(SLOT)).apply { topMargin = dp(Space.M) })
            addView(panel, LinearLayout.LayoutParams(-1, -2))
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, 0)
                panel.setPadding(dp(Space.GUTTER), dp(Space.S), dp(Space.GUTTER), dp(Space.M) + bars.bottom)
                bottomInset = bars.bottom
                paramsPanel?.setPadding(0, 0, 0, bars.bottom)
                insets
            }
        })
        window.statusBarColor = DARK
        window.decorView.post { window.insetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) }
        pages.select(page, animate = false)
        showPage(animate = false)

        // Darkroom developing tray & film-strip slide choreography (GPU-only, one-shot).
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            val ease = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
            top.alpha = 0f; top.translationY = -dp(12).toFloat()
            top.animate().alpha(1f).translationY(0f).setDuration(230L).setInterpolator(ease).withLayer().start()

            stage.alpha = 0f; stage.scaleX = 0.945f; stage.scaleY = 0.945f
            stage.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(25L).setDuration(300L).setInterpolator(ease).withLayer().start()

            thumbScroll.alpha = 0f; thumbScroll.translationX = dp(24).toFloat()
            thumbScroll.animate().alpha(1f).translationX(0f).setStartDelay(65L).setDuration(270L).setInterpolator(ease).withLayer().start()

            slot.alpha = 0f; slot.translationY = dp(16).toFloat()
            slot.animate().alpha(1f).translationY(0f).setStartDelay(95L).setDuration(270L).setInterpolator(ease).withLayer().start()

            panel.alpha = 0f; panel.translationY = dp(22).toFloat()
            panel.animate().alpha(1f).translationY(0f).setStartDelay(130L).setDuration(290L).setInterpolator(ease).withLayer().start()
        }
    }

    /** The controls' ground: the page's own dark in 经典, the theme's elsewhere. */
    private fun ground() = if (Style.glass && !Style.palette.light) DARK else Style.BG

    private fun iconKey(kind: Icon.Kind, name: String, onClick: () -> Unit) = ImageView(this).apply {
        contentDescription = name
        setImageDrawable(Icon(kind, LIGHT))
        setPadding(dp(13), dp(13), dp(13), dp(13))
        Style.pressable(this)
        setOnClickListener { haptics.play(Haptics.Event.SEGMENT); onClick() }
    }

    /** The controls of the tab chosen, in the slot. */
    private fun showPage(animate: Boolean) {
        val adjusting = page == ADJUST
        if (!adjusting) fillPicker(animate && pickerStrip.visibility == View.VISIBLE)
        val (come, go) = if (adjusting) adjustPane to pickerStrip else pickerStrip to adjustPane
        for (v in listOf(come, go)) v.animate().cancel()
        go.visibility = View.GONE
        val fresh = come.visibility != View.VISIBLE
        come.visibility = View.VISIBLE
        come.alpha = 1f
        if (animate && fresh) { come.alpha = 0f; come.animate().alpha(1f).setDuration(200).setInterpolator(LookPicker.EASE).start() }
        scope.visibility = if (adjusting) View.VISIBLE else View.GONE
        syncPanel()
    }

    // ---- 调整: one value at a time on one ruler ------------------------------------------------

    /** A value set on the ruler: counted in steps of it. */
    private class Adjust(val name: String, val range: IntRange, val default: Int, val get: () -> Int, val set: (Int) -> Unit,
                         val show: (Int) -> String, val mark: (Int) -> String?, val here: () -> Boolean = { true })

    private val adjusts by lazy {
        fun signed(v: Int) = if (v == 0) "0" else "%+d".format(v)
        listOfNotNull(
            Adjust("曝光", -9..9, 0, { evThirds }, { evThirds = it }, { if (it == 0) "0" else "%+.1f".format(Locale.US, it / 3f) },
                { if (it % 3 == 0) signed(it / 3) else null }),
            Adjust("LUT 强度", 0..20, 20, { (lutStrength * 20).roundToInt() }, { lutStrength = it / 20f }, { "${it * 5}" },
                { if (it % 5 == 0) "${it * 5}" else null }, { lut != 0 }),
            Adjust("色温", -20..20, 0, { (temp * 20).roundToInt() }, { temp = it / 20f }, { signed(it * 5) },
                { if (it == -20) "冷" else if (it == 20) "暖" else if (it % 5 == 0) signed(it * 5) else null }),
            Adjust("色调", -20..20, 0, { (tint * 20).roundToInt() }, { tint = it / 20f }, { signed(it * 5) },
                { if (it == -20) "品" else if (it == 20) "绿" else if (it % 5 == 0) signed(it * 5) else null }),
            Adjust("场景还原", 0..20, 20, { (restore * 20).roundToInt() }, { restore = it / 20f; saveTune() }, { "${it * 5}" },
                { if (it % 5 == 0) "${it * 5}" else null }, { filmOn }),
            if (!Edr.supported) null else Adjust("EDR 高光", 0..25, 15, { (edr * 10).roundToInt() }, { edr = it / 10f; saveTune() },
                { if (it == 0) "关" else "%.1f".format(Locale.US, it / 10f) }, { if (it == 0) "关" else if (it % 5 == 0) "%.1f".format(Locale.US, it / 10f) else null }),
        )
    }

    /** A round key of 调整: the value inside, how far it is from its default as an arc round it, its name under it. */
    private inner class AdjustKey(val adjust: Adjust?) : View(this) {
        private val d = resources.displayMetrics.density
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER }
        private val icon = if (adjust == null) Icon(Icon.Kind.TUNE, Style.TEXT) else null
        init { Style.pressable(this) }
        override fun onDraw(c: android.graphics.Canvas) {
            val on = adjust != null && adjusts.indexOf(adjust) == inHand
            val cx = width / 2f; val r = 21 * d; val cy = r + 2 * d
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 2 * d
            p.color = Style.TEXT_3; p.alpha = 90
            c.drawCircle(cx, cy, r, p)
            if (adjust != null) {
                val v = adjust.get()
                if (v != adjust.default) {
                    val span = if (v > adjust.default) adjust.range.last - adjust.default else adjust.default - adjust.range.first
                    p.color = Style.ACCENT; p.strokeCap = android.graphics.Paint.Cap.ROUND
                    c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * (v - adjust.default) / maxOf(1, span), false, p)
                }
                p.style = android.graphics.Paint.Style.FILL
                p.color = if (on) Style.ACCENT else Style.TEXT
                p.textSize = 14 * d; p.typeface = Style.medium
                c.drawText(adjust.show(v), cx, cy + 5 * d, p)
            } else icon?.let { it.setBounds((cx - 10 * d).toInt(), (cy - 10 * d).toInt(), (cx + 10 * d).toInt(), (cy + 10 * d).toInt()); it.draw(c) }
            p.style = android.graphics.Paint.Style.FILL
            p.color = if (on) Style.ACCENT else Style.TEXT_2
            p.textSize = 11.5f * d; p.typeface = if (on) Style.medium else Style.regular
            c.drawText(adjust?.name ?: "全部参数", cx, height - 3 * d, p)
        }
    }

    private fun buildAdjust() {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(Space.S), 0, dp(Space.S), 0) }
        adjustKeys = (adjusts + null).mapIndexed { i, a ->
            AdjustKey(a).also { k ->
                k.setOnClickListener {
                    if (a == null) { if (!developing) showParams(); return@setOnClickListener }
                    if (i != inHand) { haptics.play(Haptics.Event.SEGMENT); inHand = i; syncAdjust() }
                }
                row.addView(k, LinearLayout.LayoutParams(dp(66), dp(64)))
            }
        }
        ruler = RulerDial(this).apply {
            onStep = { step ->
                val a = adjusts[inHand]
                val next = (a.get() + step).coerceIn(a.range)
                if (next != a.get()) { a.set(next); haptics.play(Haptics.Event.TICK); syncPanel(); schedulePreview() }
            }
            onReset = { val a = adjusts[inHand]; if (a.get() != a.default) { a.set(a.default); haptics.play(Haptics.Event.SEGMENT); syncPanel(); schedulePreview() } }
        }
        adjustPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ground())
            visibility = View.GONE
            addView(HorizontalScrollView(this@ImportActivity).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28))
                addView(row, FrameLayout.LayoutParams(-2, -1))
            }, LinearLayout.LayoutParams(-1, dp(64)))
            addView(ruler, LinearLayout.LayoutParams(-1, dp(Space.TAP)).apply { topMargin = dp(Space.S); marginStart = dp(Space.GUTTER); marginEnd = dp(Space.GUTTER) })
        }
    }

    private fun syncAdjust() {
        if (!adjusts[inHand].here()) inHand = 0
        val a = adjusts[inHand]
        ruler.range = a.range
        ruler.labelOf = a.mark
        ruler.thirds = a.get()
        ruler.contentDescription = "${a.name} ${a.show(a.get())}，双击还原"
        for (k in adjustKeys) {
            k.visibility = if (k.adjust?.here() != false) View.VISIBLE else View.GONE
            k.contentDescription = k.adjust?.let { "${it.name} ${it.show(it.get())}" } ?: "全部参数"
            k.invalidate()
        }
    }

    private fun saveTune() = tunePrefs.edit().remove("temp").remove("tint")
        .putFloat("restore", restore).putFloat("edr", edr).apply()

    private val showOriginal = Runnable { source?.let { preview.setImageBitmap(it); Edr.fitWindow(window, it) } }

    // ---- ⋯: what is set once and left ----------------------------------------------------------

    private fun showMore() = SettingsSheets.showCustomSheet(this, "更多设置") { content, close ->
        fun row(title: String, about: String?, end: View?, onClick: (() -> Unit)?) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(Space.XS), dp(Space.S), dp(Space.XS), dp(Space.S))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { text = title; textSize = 15f; setTextColor(Style.TEXT) })
                about?.let { addView(TextView(context).apply { text = it; textSize = 12.5f; setTextColor(Style.TEXT_2) }) }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(Space.M) })
            end?.let { addView(it) }
            onClick?.let { run -> Style.pressable(this); setOnClickListener { haptics.play(Haptics.Event.SEGMENT); run() } }
            content.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        fun value(text: String) = TextView(this).apply { this.text = "$text ›"; textSize = 14f; setTextColor(Style.TEXT_2); maxLines = 1 }
        fun toggle(title: String, about: String, on: Boolean, set: (Boolean) -> Unit) {
            val sw = android.widget.Switch(this).apply { isChecked = on; isClickable = false; contentDescription = title; Style.switch(this) }
            row(title, about, sw) { sw.isChecked = !sw.isChecked; set(sw.isChecked); syncPanel() }
        }
        val balance = values[Settings.BALANCE].roundToInt()
        val colour = Segmented(this, listOf("校色", "原色")).apply {
            select(if (balance == 0) 1 else 0, animate = false)
            onPick = { i -> haptics.play(Haptics.Event.SEGMENT); values[Settings.BALANCE] = if (i == 0) 1f else 0f }
        }
        row("胶片色彩", "校色把灰还成中性，原色保留胶卷的偏色", null, null)
            .addView(colour, LinearLayout.LayoutParams(dp(132), dp(Space.X4)))
        toggle("自动测光", "按画面自动定曝光；关掉保留原图亮度", meter) {
            meter = it; tunePrefs.edit().putBoolean("meter", it).apply(); schedulePreview()
        }
        toggle("冲好后加边框", "留在这里等冲完，再进边框页", framed) { framed = it; tunePrefs.edit().putBoolean("frame", it).apply() }
        row("引擎参数", null, value(sourceName())) { close(); main.postDelayed({ pickSource() }, 180) }
        if (ExportQueue.snapshot().isNotEmpty()) row("导出队列", null, value(ExportQueue.left().let { if (it > 0) "还剩 $it 张" else "已完成" })) {
            close(); org.photoall.film.ui.PageMotion.start(this, Intent(this, ExportQueueActivity::class.java))
        }
    }

    private fun sourceName(): String = presets.firstOrNull { it.created == presetOn && Presets.matches(it, values) }?.name
        ?: sources().firstOrNull { it.holds() }?.name ?: "已改动"

    /** 引擎参数: the camera's, the last import's, a preset; or these kept as one. */
    private fun pickSource() {
        val list = sources()
        SettingsSheets.showChoiceSheet(this, "引擎参数", list.map { it.name } + "把现在的存为预设…", list.indexOfFirst { it.holds() },
            subtitle = "换一套参数起步，或在「调整 › 全部参数」里细调") { i ->
            if (i == list.size) { savePreset(); return@showChoiceSheet }
            haptics.play(Haptics.Event.SEGMENT)
            list[i].put()
            paramsPanel?.refresh()
            syncPanel(); schedulePreview(60L)
        }
    }

    // ---- 参数: the camera's, the last import's, the 调参台's presets ---------------------------

    /** The engine parameters as one map: every one this screen develops with. */
    private fun engineValues(): Map<String, Float> = Settings.all.filter(::engineParam).associate { it.key to values[it.key] }

    /** What the last import here was developed with (null: none yet). */
    private fun lastParams(): Map<String, Float>? = tunePrefs.getString(LAST_PARAMS, null)?.let { raw ->
        runCatching {
            val o = org.json.JSONObject(raw)
            o.keys().asSequence().filter { k -> Settings.byKey[k]?.let(::engineParam) == true }.associateWith { k -> o.getDouble(k).toFloat() }
        }.getOrNull()
    }

    /** The look's own values (film, paper, LUT: what the strip shows); null: [key] is not one of them. */
    private fun lookNow(key: String): Float? = when (key) {
        Settings.FILM_ON -> if (filmOn) 1f else 0f
        "film" -> film.toFloat()
        Settings.LAB -> lab.toFloat()
        Settings.PRINT_ON -> if (printOn) 1f else 0f
        "paper" -> paper.toFloat()
        Settings.LUT_ON -> if (lutOn) 1f else 0f
        Settings.LUT -> lutKept.toFloat()
        Settings.LUT_STRENGTH -> lutStrength
        else -> null
    }

    /** The LUT named and whether it is on, set apart (as the camera's settings hold them); [lut] is what they come to. */
    private var lutKept = 0
    private var lutOn = false

    private fun setLook(key: String, value: Float): Boolean {
        when (key) {
            Settings.FILM_ON -> filmOn = value >= 0.5f
            // another stock puts a 传奇 film down, as the camera's settings do
            "film" -> { film = value.toInt().coerceIn(0, FilmEngine.filmStocks.lastIndex); lab = 0 }
            Settings.LAB -> lab = value.toInt()
            Settings.PRINT_ON -> printOn = value >= 0.5f
            "paper" -> paper = value.toInt().coerceIn(0, FilmEngine.papers.lastIndex)
            Settings.LUT -> { lutKept = value.toInt().coerceIn(0, LutLibrary.count - 1); lut = if (lutOn) lutKept else 0 }
            Settings.LUT_ON -> { lutOn = value >= 0.5f; lut = if (lutOn) lutKept else 0 }
            Settings.LUT_STRENGTH -> lutStrength = value
            else -> return false
        }
        return true
    }

    /** The film, paper and LUT the camera has on now. */
    private fun cameraLook() {
        filmOn = store.flag(Settings.FILM_ON)
        film = store["film"].toInt().coerceIn(0, FilmEngine.filmStocks.lastIndex)
        lab = FilmLab.active(store)?.id ?: 0
        printOn = store.flag(Settings.PRINT_ON)
        paper = store["paper"].toInt().coerceIn(0, FilmEngine.papers.lastIndex)
        lutKept = store[Settings.LUT].toInt().coerceIn(0, LutLibrary.count - 1)
        lutOn = store.flag(Settings.LUT_ON)
        lut = if (lutOn) lutKept else 0
        lutStrength = store[Settings.LUT_STRENGTH].takeIf { it > 0f } ?: 1f
    }

    /** [target] (keys not in it: the camera's) as this picture's parameters. */
    private fun use(target: Map<String, Float>) {
        local.clear()
        for ((k, v) in target) if (store[k] != v) local[k] = v
    }

    /** Whether the parameters now are [target]'s. */
    private fun holds(target: Map<String, Float>) = Settings.all.filter(::engineParam).all { st -> values[st.key] == (target[st.key] ?: store[st.key]) }

    /** All as the camera has it: the look and every parameter. */
    private fun followCamera() {
        presetOn = 0L
        local.clear()
        cameraLook()
        slideScanned()
        if (::picker.isInitialized && page != ADJUST && page != PRESET) fillPicker(false)
    }

    /** The camera's 预设 [p] on this picture, the way the camera puts it on (a 传奇 film with its own look); what it does not hold is the camera's. */
    private fun usePreset(p: Presets.Preset) {
        quiet = true
        local.clear()
        cameraLook()
        Presets.apply(p, values)
        quiet = false
        presetOn = p.created
        slideScanned()
        Presets.lutNote?.let { android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show() }
        Presets.lutNote = null
        if (::picker.isInitialized && page != ADJUST && page != PRESET) fillPicker(false)
    }

    private class Source(val name: String, val put: () -> Unit, val holds: () -> Boolean)

    /** The presets with something for a picture (a look, or parameters), newest first; one of only a border has nothing. */
    private fun loadPresets() {
        presets = Presets.list(this).filter { p -> p.parts.any { it != Presets.Part.FRAME && it != Presets.Part.EXPOSURE } }.reversed()
    }

    private fun sources(): List<Source> {
        loadPresets()
        val list = ArrayList<Source>()
        list += Source("跟随相机", ::followCamera) { presetOn == 0L && holds(emptyMap()) }
        lastParams()?.let { last -> list += Source("上次冲洗用的", { presetOn = 0L; use(last) }) { holds(last) } }
        for (p in presets) list += Source(p.name, { usePreset(p) }) { Presets.matches(p, values) }
        return list
    }

    /** The can a preset is shown by: its film's; without one, its LUT's or paper's swatch. */
    private fun presetIcon(c: android.content.Context, p: Presets.Preset): View {
        val v = p.values
        val leg = v[Settings.LAB]?.toInt()?.let { FilmLab[it] }
        val stock = leg?.stock ?: p.filmId ?: v["film"]?.toInt()?.let { FilmEngine.filmStocks.getOrNull(it) }
        return when {
            stock != null && (v[Settings.FILM_ON] ?: 1f) >= 0.5f -> CanisterView(c).apply { this.stock = stock }
            p.lutLabel != null && (v[Settings.LUT_ON] ?: 1f) >= 0.5f -> Swatch(c).apply { show(Swatch.Kind.LUT, p.lutLabel) }
            p.paperId != null -> Swatch(c).apply { show(Swatch.Kind.PAPER, p.paperId) }
            else -> CanisterView(c)
        }
    }

    private fun legends() = org.photoall.film.archive.ArchiveCatalog.run {
        ensureLabelsRegistered()
        legendaryDossiers.mapNotNull { legendaryFilmFor(it) }
    }

    /** These parameters kept as a 调参台 engine preset: offered here, on the 调参台 and in 拍摄设置. */
    private fun savePreset() {
        val count = org.photoall.film.settings.Presets.engine(this).size
        val field = android.widget.EditText(this).apply {
            setText("冲洗 ${count + 1}"); selectAll()
            setSingleLine(); textSize = 16f
            setTextColor(Style.TEXT); setHintTextColor(Style.TEXT_3)
            hint = "给这套参数起个名字"
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(field, FrameLayout.LayoutParams(-1, -2))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("存为引擎预设")
            .setMessage("存下现在的全部引擎参数（含降噪），不含胶卷与相纸。导入冲洗、调参台和拍摄设置里都能一键套用。")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val name = field.text.toString().trim().ifEmpty { "冲洗 ${count + 1}" }.take(16)
                org.photoall.film.settings.Presets.add(this, name, values, org.photoall.film.settings.Presets.ENGINE_PARTS, remember = false)
                android.widget.Toast.makeText(this, "已存为预设「$name」", android.widget.Toast.LENGTH_SHORT).show()
                syncPanel()
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            field.requestFocus()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        dialog.show()
    }

    /** The pictures chosen: thumbnails to switch between, the first one previewed. */
    private fun choose(picked: List<Uri>) {
        // a TIFF (one of this app's own exports, usually) is in the picker, but Android reads none
        val chosen = picked.filter { contentResolver.getType(it) != "image/tiff" }
        if (chosen.size < picked.size) android.widget.Toast.makeText(this,
            "手机读不了 TIFF，跳过了 ${picked.size - chosen.size} 张；可以选同名的 JPEG", android.widget.Toast.LENGTH_LONG).show()
        if (chosen.isEmpty()) { if (uris.isEmpty()) offerSources(firstTime = true); return }
        uris = chosen
        current = 0
        thumbs.removeAllViews()
        thumbScroll.visibility = if (uris.size > 1) View.VISIBLE else View.GONE
        for ((i, uri) in uris.withIndex()) {
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xff2a2826.toInt())
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) =
                        outline.setRoundRect(0, 0, view.width, view.height, dp(6).toFloat())
                }
                setOnClickListener { if (i != current) { current = i; markThumb(); loadCurrent() } }
            }
            thumbs.addView(thumb, LinearLayout.LayoutParams(dp(Space.X5), dp(Space.X5)).apply { marginEnd = dp(Space.S) })
            if (uris.size > 1) thumbWorker.later {
                val small = developer.thumbnail(uri, 160)
                runOnUiThread { thumb.setImageBitmap(small) }
            }
        }
        markThumb()
        syncPanel()
        loadCurrent()
    }

    private fun markThumb() {
        for (i in 0 until thumbs.childCount) {
            val v = thumbs.getChildAt(i)
            v.alpha = if (i == current) 1f else 0.5f
            v.foreground = if (i == current) GradientDrawable().apply {
                cornerRadius = dp(6).toFloat(); setStroke(dp(2), Style.ACCENT)
            } else null
        }
    }

    private fun loadCurrent() {
        val uri = uris.getOrNull(current) ?: return
        val ticket = ++request
        busy.text = "读取中…"
        busy.visibility = View.VISIBLE
        worker.later {
            val small = developer.decode(uri, PREVIEW_EDGE)
            val embedded = developer.lastDecodeEmbedded
            val dng = RawSource.read(contentResolver, uri)
            val pixels = developer.megapixels(uri)
            runOnUiThread {
                if (ticket != request) return@runOnUiThread
                if (small == null) { busy.text = "读不出这张照片"; return@runOnUiThread }
                if (embedded) android.widget.Toast.makeText(this,
                    "系统读不出这个 RAW，预览先用相机内嵌的 JPEG；选了胶卷仍按 RAW 冲洗", android.widget.Toast.LENGTH_LONG).show()
                source = small
                currentMegapixels = pixels
                sourceDng = dng
                developedPreview = null
                preview.setImageBitmap(small)
                Edr.fitWindow(window, small)
                schedulePreview()
            }
        }
    }

    // ---- the look strip ----------------------------------------------------------------------

    private fun fillPicker(animate: Boolean) {
        val stocks = FilmEngine.filmStocks
        if (page == PRESET) loadPresets()
        if (page == LUTS) lutStrip = listOf(0) + LutLibrary.listed(this, lut)
        val (items, selected) = when (page) {
            PRESET -> (listOf(LookPicker.Item("跟随相机") { c -> CanisterView(c).apply { stock = FilmLab.stockName(store) ?: stocks.getOrNull(store["film"].toInt())?.takeIf { store.flag(Settings.FILM_ON) } } }) +
                presets.map { p -> LookPicker.Item(p.name) { c -> presetIcon(c, p) } }) to
                (presets.indexOfFirst { it.created == presetOn && Presets.matches(it, values) } + 1)
            FILM -> legends().let { legs ->
                (listOf(LookPicker.Item("直出") { c -> CanisterView(c) }) + (stocks + legs.map { it.stock }).map { stock ->
                    LookPicker.Item(CanisterView.displayName(stock)) { c -> CanisterView(c).apply { this.stock = stock } }
                }) to (if (!filmOn) 0 else legs.indexOfFirst { it.id == FilmLab.active(values)?.id }.let { if (it >= 0) stocks.size + 1 + it else film + 1 })
            }
            PAPER -> (listOf(LookPicker.Item("直接扫描") { c -> Swatch(c).apply { show(Swatch.Kind.SCAN) } }) + FilmEngine.papers.map { p ->
                LookPicker.Item(LookFamilies.paperName(p)) { c -> Swatch(c).apply { show(Swatch.Kind.PAPER, p) } }
            }) to (if (printOn) paper + 1 else 0)
            else -> lutStrip.map { i ->
                LookPicker.Item(LutLibrary.name(i)) { c -> Swatch(c).apply { show(if (i == 0) Swatch.Kind.NONE else Swatch.Kind.LUT, LutLibrary.name(i)) } }
            } to lutStrip.indexOf(lut).coerceAtLeast(0)
        }
        groupOf = when (page) {
            PRESET -> { _ -> null }
            FILM -> { i -> if (i > stocks.size) LEGENDARY else stocks.getOrNull(i - 1)?.let { LookFamilies.film(it) } }
            PAPER -> { i -> FilmEngine.papers.getOrNull(i - 1)?.let { LookFamilies.paper(it) } }
            else -> { i -> LutLibrary.group(lutStrip.getOrElse(i) { 0 }).ifEmpty { null } }
        }
        val firsts = LinkedHashMap<String, Int>()
        for (i in items.indices) groupOf(i)?.let { g -> if (g !in firsts) firsts[g] = i }
        groups = firsts.entries.sortedBy { if (it.key == LutLibrary.USER_GROUP || it.key == LEGENDARY) 0 else 1 }
            .map { it.key to it.value }
        shownGroup = null
        groupTabs.removeAllViews()
        groupTabs.gravity = if (groups.size <= 5) Gravity.CENTER else Gravity.CENTER_VERTICAL
        groupScroll.scrollTo(0, 0)
        groupScroll.visibility = if (groups.size < 2) View.INVISIBLE else View.VISIBLE
        for ((g, first) in groups) groupTabs.addView(TextView(this).apply {
            text = g
            tag = g
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(dp(Space.M), 0, dp(Space.M), 0)
            styleTab(this, false)
            setOnClickListener { haptics.play(Haptics.Event.SEGMENT); picker.jumpTo(first) }
        }, LinearLayout.LayoutParams(-2, dp(Space.XXXL)))
        if (page == PRESET) {
            groupScroll.visibility = View.VISIBLE
            groupTabs.gravity = Gravity.CENTER
            groupTabs.addView(TextView(this).apply {
                text = if (presets.isEmpty()) "还没有预设，先在相机的工具里存一个" else "滑到哪个就套用哪个"
                textSize = 12.5f; maxLines = 1; setTextColor(0xff9a958c.toInt())
            })
        }
        picker.show(items, selected)
        markGroup(selected)
        if (animate) {
            picker.animate().cancel()
            picker.alpha = 0f
            picker.translationX = dp(36).toFloat()
            picker.animate().alpha(1f).translationX(0f).setDuration(260).setInterpolator(LookPicker.EASE).start()
            picker.bloom(dp(10).toFloat(), quick = true)
        } else picker.bloom(dp(22).toFloat())
    }

    private fun styleTab(v: TextView, on: Boolean) {
        v.setTextColor(if (on) LIGHT else 0xff9a958c.toInt())
        v.typeface = if (on) Style.medium else android.graphics.Typeface.DEFAULT
    }

    private fun markGroup(index: Int) {
        val g = groupOf(index)
        if (g == shownGroup) return
        shownGroup = g
        for (i in 0 until groupTabs.childCount) {
            val v = groupTabs.getChildAt(i) as? TextView ?: continue
            styleTab(v, v.tag == g)
            if (v.tag == g) groupScroll.post {
                groupScroll.smoothScrollTo((v.left - (groupScroll.width - v.width) / 2).coerceAtLeast(0), 0)
            }
        }
    }

    /** A slide is the positive itself (on paper it comes out a negative): scanned directly, and said so. */
    private fun slideScanned() {
        if (!filmOn || !printOn || org.photoall.film.settings.FilmLab.kind(film) != org.photoall.film.settings.FilmLab.Kind.Slide) return
        printOn = false
        android.widget.Toast.makeText(this, "反转片本身就是正片，相纸已改为直接扫描", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Film [index] of the strip (the stocks, then 传奇), its own look in or the last 传奇's out, as on the camera. */
    private fun pickFilm(index: Int) {
        quiet = true
        val leg = legends().getOrNull(index - FilmEngine.filmStocks.size - 1)
        when {
            leg != null -> if (lab != leg.id || !filmOn) Recipe.loadFilm(values, leg)
            lab == 0 -> if (index == 0) filmOn = false else { filmOn = true; film = index - 1 }
            else -> Recipe.switchFilm(values) { lab = 0; if (index == 0) filmOn = false else { filmOn = true; film = index - 1 } }
        }
        quiet = false
    }

    /** Look [index] of the page shown (0: straight out, scan, no LUT). */
    private fun applyPick(index: Int, settled: Boolean) {
        when (page) {
            PRESET -> {
                val p = presets.getOrNull(index - 1)
                // settled again on the one in use (changed since or not): nothing to put on
                if (p != null && p.created == presetOn && Presets.matches(p, values)) return
                if (p == null) followCamera() else usePreset(p)
            }
            FILM -> pickFilm(index)
            PAPER -> if (index == 0) printOn = false else { printOn = true; paper = index - 1 }
            else -> { lut = lutStrip.getOrElse(index) { 0 }; lutOn = lut != 0; if (lutOn) lutKept = lut }
        }
        slideScanned()
        syncPanel()
        // while the strip still moves, the preview waits for a pause
        schedulePreview(if (settled) 60L else 260L)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val previewSoon = Runnable { developPreview() }

    private fun schedulePreview(delay: Long = 60L) {
        main.removeCallbacks(previewSoon)
        main.postDelayed(previewSoon, delay)
    }

    private fun syncPanel() {
        if (!::developButton.isInitialized) return
        recipeLine.text = LookFamilies.recipeText(filmOn, printOn, CanisterView.displayName(FilmLab.stockName(values) ?: FilmEngine.filmStocks[film]),
            LookFamilies.paperName(FilmEngine.papers[paper]), lut)
        formatName.text = spec.format.name
        formatSpace.text = spec.space.label
        (formatName.parent as View).contentDescription = "导出格式 ${spec.summary}"
        val count = if (uris.size > 1) " ${uris.size} 张" else ""
        developButton.text = if (developing) "冲洗中…" else "冲洗$count"
        developButton.isEnabled = !developing && uris.isNotEmpty()
        developButton.alpha = if (developButton.isEnabled) 1f else 0.5f
        syncAdjust()
    }

    // ---- developing ----------------------------------------------------------------------

    private fun recipe() = LookRecipe(params(), filmOn, film, printOn, paper, if (lut == 0) null else LutLibrary.id(lut), lutStrength,
        evThirds / 3f, temp, tint, restore, edr, meter, values[Settings.CHROMA_NR], values[Settings.RAW_DENOISE], FilmLab.active(values)?.id ?: 0)

    private fun params(): Map<String, Float> = values.filmParams().toMutableMap().apply {
        this["film"] = film.toFloat()
        this["paper"] = paper.toFloat()
        this["stage film"] = if (filmOn) 1f else 0f
        this["stage print"] = if (printOn) 1f else 0f
        // a phone photo is already rendered: take its own contrast, saturation and clipped
        // shoulder back off before the film, which adds its own (the engine's scene restore)
        this["stage restore"] = if (filmOn) restore else 0f
        this["stage temp"] = temp
        this["stage tint"] = tint
        // a phone photo is a finished picture: without film it leaves as it came
        this["stage display"] = 1f
        // 测光 off: the picture's own brightness (no scene-restore auto exposure)
        this["stage meter"] = if (meter) 1f else 0f
    }

    private var saidFallback: String? = null

    private fun developPreview() {
        val src = source ?: return
        val r = recipe()
        val ticket = ++request
        busy.text = "预览中…"
        busy.visibility = View.VISIBLE
        worker.later {
            val file = uris.getOrNull(current)?.toString()
            val result = runCatching { if (r.straight) src else developer.develop(src, r, PREVIEW_EDGE, 200, sourceDng, file).first }
            val measured = result.getOrNull()?.let { runCatching { ScopeView.measure(it) }.getOrNull() }
            runOnUiThread {
                if (ticket != request) return@runOnUiThread
                result.onSuccess {
                    developedPreview = it
                    preview.setImageBitmap(it)
                    Edr.fitWindow(window, it)
                    scope.show(measured)
                    busy.visibility = View.GONE
                    val why = developer.lastRawFallback
                    if (sourceDng != null && why != null && why != saidFallback) {
                        saidFallback = why
                        android.widget.Toast.makeText(this, "这张 RAW 改按普通照片冲洗：$why", android.widget.Toast.LENGTH_LONG).show()
                    }
                }.onFailure { busy.text = "预览失败：${it.message}" }
            }
        }
    }

    private fun developAll() {
        if (developing || uris.isEmpty()) return
        developing = true
        haptics.play(Haptics.Event.SEGMENT)
        syncPanel()
        // kept for the next import: 上次, and where it starts
        // (a 传奇 film's are its own, wrong on any other)
        if (lab == 0) tunePrefs.edit().putString(LAST_PARAMS, org.json.JSONObject().apply {
            for ((k, v) in engineValues()) put(k, v.toDouble())
        }.toString()).apply()
        if (framed) developHere() else sendToQueue()
    }

    /** Into the background queue, whose screen takes over from this one. */
    private fun sendToQueue() {
        val r = recipe()
        val list = uris
        val quality = store[Settings.JPEG_QUALITY].toInt()
        val private = store.flag(Settings.PRIVATE_PHOTOS)
        busy.text = "正在排队…"; busy.visibility = View.VISIBLE
        thumbWorker.later {
            val lost = ExportQueue.add(applicationContext, list, r, spec, quality, private, store.longEdge)
            runOnUiThread {
                developing = false
                if (lost > 0) android.widget.Toast.makeText(this, "$lost 张读不到原图，没有排进去", android.widget.Toast.LENGTH_LONG).show()
                if (lost == list.size) { busy.text = "读不到原图"; haptics.play(Haptics.Event.ERROR); syncPanel(); return@runOnUiThread }
                ExportQueue.start(applicationContext)
                if (isFinishing) return@runOnUiThread
                org.photoall.film.ui.PageMotion.start(this, Intent(this, ExportQueueActivity::class.java))
                finish()
            }
        }
    }

    /** 边框 on: developed while it is waited for, then each picture to the border page. */
    private fun developHere() {
        val r = recipe()
        val list = uris
        val quality = store[Settings.JPEG_QUALITY].toInt()
        val private = store.flag(Settings.PRIVATE_PHOTOS)
        val longEdge = store.longEdge
        // the border page needs a file it can open
        val file = spec.copy(withJpeg = true)
        worker.later {
            val frameUris = ArrayList<Uri>()
            var failed = 0
            var why = ""
            for ((i, uri) in list.withIndex()) {
                runOnUiThread { busy.text = "冲洗中 ${i + 1} / ${list.size}…"; busy.visibility = View.VISIBLE }
                runCatching { developer.save(uri, r, file, quality, private, longEdge) }
                    .onSuccess { saved ->
                        saved.thumb.recycle()
                        saved.shown?.let { frameUris += it }
                        if (saved.notes.isNotEmpty()) runOnUiThread {
                            android.widget.Toast.makeText(applicationContext, saved.notes.joinToString("；"), android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                    .onFailure { failed++; why = it.message ?: ""; android.util.Log.e("FilmImport", "develop $uri", it) }
            }
            runOnUiThread {
                developing = false
                syncPanel()
                haptics.play(if (failed == 0) Haptics.Event.DEVELOPED else Haptics.Event.ERROR)
                busy.text = if (failed == 0) "已冲洗 ${frameUris.size} 张，存进相册" else "冲洗 ${frameUris.size} 张，$failed 张失败：$why"
                busy.visibility = View.VISIBLE
                // straight on to the new Frame studio with developed photo URIs
                if (frameUris.isNotEmpty()) main.postDelayed({
                    if (isFinishing) return@postDelayed
                    org.photoall.film.ui.PageMotion.start(this, studio.photoall.platform.Workspace.intentMany(this, "frame", frameUris, private))
                    if (failed == 0) finish()
                }, 500)
            }
        }
    }

    /** The settings the engine develops with, apart from the film and paper the strip picks. */
    private fun engineParam(setting: Setting) = setting.group.isNotEmpty() &&
        (!setting.key.startsWith("app.") || setting.key in setOf(Settings.BALANCE, Settings.PUSH, Settings.FORMAT)) && setting.key != "film" && setting.key != "paper"

    // ---- every parameter, in a panel of at most half the screen ----------------------------

    private fun showParams() {
        if (paramsPanel?.visibility == View.VISIBLE) return
        val panel = paramsPanel ?: SettingsPanel(this, values, onBench = null, onClose = { hideParams() },
            title = "全部参数", only = ::engineParam, open = openSections, tabbed = true).also {
            paramsPanel = it
            it.elevation = dp(8).toFloat()
            root.addView(it, LinearLayout.LayoutParams(-1, 0))
        }
        panel.refresh()
        panel.setPadding(0, 0, 0, bottomInset)
        // half of the screen at most: the picture stays in view above it, changing as it is set
        (panel.layoutParams as LinearLayout.LayoutParams).height = root.height / 2
        panel.requestLayout()
        haptics.play(Haptics.Event.SEGMENT)
        mainPanel.visibility = View.GONE
        thumbScroll.visibility = View.GONE
        slot.visibility = View.GONE
        panel.visibility = View.VISIBLE
        panel.translationY = (root.height / 2).toFloat()
        panel.animate().translationY(0f).setDuration(320).setInterpolator(LookPicker.EASE).start()
        closeParams.isEnabled = true
    }

    private fun hideParams() {
        val panel = paramsPanel ?: return
        closeParams.isEnabled = false
        panel.animate().translationY(panel.height.toFloat()).setDuration(200)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f)).withEndAction {
                panel.visibility = View.GONE
                mainPanel.visibility = View.VISIBLE
                slot.visibility = View.VISIBLE
                thumbScroll.visibility = if (uris.size > 1) View.VISIBLE else View.GONE
                syncPanel()
            }.start()
    }

    /** As many as the system's picker lets be chosen at once (it refuses a larger number), at most [MAX]. */
    private fun pickLimit() = if (android.os.Build.VERSION.SDK_INT >= 33)
        minOf(MAX, android.provider.MediaStore.getPickImagesMaxLimit()) else MAX

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    companion object {
        const val URIS = "uris"
        /** The engine parameters the last import was developed with. */
        private const val LAST_PARAMS = "last_params"
        private const val MAX = 100
        /** The tabs. */
        private const val PRESET = 0
        private const val FILM = 1
        private const val PAPER = 2
        private const val LUTS = 3
        private const val ADJUST = 4
        private const val LEGENDARY = "传奇"
        /** dp: the look strip (marker, cans, families), and 调整 within the same. */
        private const val SLOT = 128
        private const val PREVIEW_EDGE = 1280
        private const val DARK = 0xff121110.toInt()
        private const val LIGHT = 0xfff2f0ea.toInt()
    }
}
