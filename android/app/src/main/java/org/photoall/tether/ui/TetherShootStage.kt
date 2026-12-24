package org.photoall.tether.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.photoall.tether.camera.CameraHub
import org.photoall.tether.develop.DevelopQueue
import org.photoall.tether.develop.Library
import org.photoall.tether.develop.Prefs
import org.photoall.tether.engine.FilmEngine
import org.photoall.tether.engine.Films
import org.photoall.tether.engine.LutCatalog
import org.photoall.tether.engine.RawFile
import org.photoall.tether.engine.Recipe
import java.util.concurrent.Executors

/**
 * Unified landscape-first tethered shooting stage (aligned to iOS Sections 2–12):
 * - Disconnected & empty roll -> [TetherGuideView] (per-brand USB guide + error retry)
 * - Read-only card mode -> amber explanation banner + direct jump to card browser
 * - Shooting stage -> ZoomImageView (horizontal swipe), instant small preview, "新照片 ›" pill,
 *   Before/After compare, 7-action single-shot toolbar, switch-film redevelop banner, roll filmstrip
 * - Bottom/Side Recipe Dock -> 胶卷 (with 最近 + 盲盒) / 相纸 / LUT (long-press LUT editor) / 调整,
 *   Export Format pill at bottom-left, contextual Primary CTA at bottom-right.
 */
@SuppressLint("ViewConstructor")
class TetherShootStage(
    private val activity: AdaptiveActivity,
    private val onConnect: () -> Unit,
    private val onPickLocal: () -> Unit,
    private val onOpenCardBrowser: () -> Unit,
    private val onRequestStudioEdit: (Library.Entry, String) -> Unit,
) : FrameLayout(activity), Arrangeable {

    private val dp = { v: Int -> activity.dp(v) }
    private val loader = Executors.newFixedThreadPool(2) { Thread(it, "tether-stage") }
    private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private var recipe = Recipe.load(activity)
    private var rollPrints: List<Library.Entry> = emptyList()
    private var currentIndex = 0
    private var lastKnownLatestId = 0L
    private var comparingOriginal = false
    private var switchBannerVisible = false
    private var activeMenuTab = 0 // 0=胶卷, 1=相纸, 2=LUT, 3=调整
    private var wideLayout = false

    // Root containers
    private val guideView = TetherGuideView(activity, onConnect, onPickLocal)
    private val stageSplit = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
    }
    private val leftPane = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val rightPane = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    // Banners
    private val readOnlyBanner = LinearLayout(activity)
    private val readOnlyText = activity.label("", Ui.CAPTION, Ui.TEXT).apply { setLineSpacing(0f, 1.25f) }
    private val disconnectBanner = LinearLayout(activity)
    private val switchFilmBanner = LinearLayout(activity)
    private val switchFilmTitle = activity.label("", Ui.CAPTION, Ui.TEXT, bold = true)

    // Photo stage
    private val photoBox = FrameLayout(activity)
    private val photoView = ZoomImageView(activity)
    private val emptyStageHint = LinearLayout(activity)
    private val liveBadge = activity.label("", Ui.CAPTION, Color.WHITE, bold = true)
    private val compareBadge = activity.label("原图对比 · 点对比返回", Ui.CAPTION, Color.WHITE, bold = true)
    private val newPhotoPill = activity.label("新照片 ›", Ui.CAPTION, Ui.ON_CTA, bold = true)
    private val frameCaption = activity.label("", Ui.CAPTION, Color.WHITE, bold = true)

    // Single-shot toolbar (§7)
    private val shotToolbar = LinearLayout(activity)
    private lateinit var compareBtnLabel: TextView

    // Filmstrip (§6)
    private val filmstripScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
    private val filmstripRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    // Bottom / side recipe dock (§4)
    private val dockCard = LinearLayout(activity)
    private val menuTabViews = mutableListOf<TextView>()
    private val menuBodyHost = FrameLayout(activity)
    private val formatPillText = activity.label("", Ui.CAPTION, Ui.TEXT, bold = true)
    private val primaryBtnText = activity.label("", Ui.FOOTNOTE, Ui.ON_CTA, bold = true)
    private lateinit var primaryBtn: LinearLayout

    val currentEntry: Library.Entry? get() = rollPrints.getOrNull(currentIndex)

    init {
        setBackgroundColor(Color.TRANSPARENT)
        buildBanners()
        buildPhotoStage()
        buildShotToolbar()
        buildFilmstrip()
        buildRecipeDock()

        addView(guideView, LayoutParams(-1, -1))
        addView(stageSplit, LayoutParams(-1, -1))

        arrange(activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        reloadAll(jumpToLatest = true)
    }

    private fun buildBanners() {
        // Read-only card mode banner (§2)
        readOnlyBanner.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.ACCENT_DEEP, dp(14).toFloat(), 1, 0x33C2780E)
            setPadding(dp(12), dp(8), dp(10), dp(8))
            visibility = View.GONE
            addView(IconView(activity, Glyph.SDCARD, Ui.ACCENT, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            addView(readOnlyText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.label("看存储卡 ›", Ui.CAPTION, Ui.ACCENT, bold = true).apply {
                setPadding(dp(10), dp(6), dp(8), dp(6))
                setOnClickListener { Haptic.select(this); onOpenCardBrowser() }
            })
        }

        // Unexpected disconnect banner (§12)
        disconnectBanner.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.RED_SOFT, dp(14).toFloat(), 1, 0x33D93829)
            setPadding(dp(12), dp(8), dp(10), dp(8))
            visibility = View.GONE
            addView(IconView(activity, Glyph.CABLE, Ui.RED, 16), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
            addView(activity.label("相机已断开", Ui.CAPTION, Ui.RED, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.label("重连", Ui.CAPTION, Ui.ON_CTA, bold = true).apply {
                background = rounded(Ui.CTA, dp(999).toFloat())
                setPadding(dp(12), dp(5), dp(12), dp(5))
                setOnClickListener { Haptic.select(this); onConnect() }
            })
        }

        // Switch-film redevelop banner
        switchFilmBanner.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.SURFACE_SOLID, dp(14).toFloat(), 1, Ui.GLASS_RIM)
            setPadding(dp(12), dp(7), dp(8), dp(7))
            visibility = View.GONE
            addView(switchFilmTitle, LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.label("重冲这张", Ui.CAPTION, Ui.ON_CTA, bold = true).apply {
                background = rounded(Ui.CTA, dp(999).toFloat())
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    Haptic.confirm(this)
                    currentEntry?.let {
                        DevelopQueue.redevelopPrint(activity, it, recipeOverride = recipe)
                        Hud.show(activity, Glyph.REFRESH, "已加入重冲 · ${Films.short(recipe.film)}", Ui.ACCENT)
                    }
                    switchBannerVisible = false
                    updateSwitchBanner()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
            addView(activity.iconButton(Glyph.CLOSE, Ui.SUB, 26, description = "收起") {
                switchBannerVisible = false
                updateSwitchBanner()
            })
        }
    }

    private fun buildPhotoStage() {
        photoView.apply {
            onSwipe = { dir ->
                val next = (currentIndex + dir).coerceIn(0, (rollPrints.size - 1).coerceAtLeast(0))
                if (next != currentIndex) {
                    Haptic.tick(this)
                    selectFrame(next)
                }
            }
        }

        emptyStageHint.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(20), dp(20), dp(20))
            addView(IconView(activity, Glyph.CAMERA, 0x88FFFFFF.toInt(), 36), LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(activity.label("等待拍照", Ui.SUBHEAD, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        }

        liveBadge.apply {
            background = rounded(0xCC171717.toInt(), dp(999).toFloat())
            setPadding(dp(12), dp(5), dp(12), dp(5))
            visibility = View.GONE
        }
        compareBadge.apply {
            background = rounded(0xCCC2780E.toInt(), dp(999).toFloat())
            setPadding(dp(12), dp(5), dp(12), dp(5))
            visibility = View.GONE
            setOnClickListener { toggleCompare() }
        }
        newPhotoPill.apply {
            background = rounded(Ui.CTA, dp(999).toFloat(), 1, 0x44FFFFFF)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            visibility = View.GONE
            setOnClickListener {
                Haptic.select(this)
                selectFrame(0)
            }
        }
        frameCaption.apply {
            background = rounded(0x99000000.toInt(), dp(999).toFloat())
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }

        photoBox.apply {
            background = rounded(0xFF0E0E10.toInt(), dp(18).toFloat())
            clipToOutline = true
            outlineProvider = roundOutline(dp(18).toFloat())
            addView(photoView, LayoutParams(-1, -1))
            addView(emptyStageHint, LayoutParams(-1, -1))
            addView(liveBadge, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(10), dp(10), 0, 0) })
            addView(compareBadge, LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })
            addView(newPhotoPill, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(10), 0) })
            addView(frameCaption, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(10), 0, 0, dp(10)) })
        }
    }

    private fun buildShotToolbar() {
        shotToolbar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun tool(glyph: Glyph, label: String, onClick: () -> Unit): TextView {
            val tv = activity.label(label, Ui.CAPTION, Ui.TEXT, bold = true).apply {
                isSingleLine = true
                gravity = Gravity.CENTER
            }
            val pill = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = rounded(Ui.SURFACE_SOLID, dp(999).toFloat(), 1, Ui.GLASS_RIM)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                pressable()
                addView(IconView(activity, glyph, Ui.TEXT, 14), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(4) })
                addView(tv)
                setOnClickListener { Haptic.tick(this); onClick() }
            }
            shotToolbar.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            return tv
        }

        // Exact 7 tools from iOS Section 7: 修图、边框、对比、微调、暗房志、分享、沉浸
        tool(Glyph.SLIDERS, "修图") {
            val e = currentEntry ?: return@tool
            onRequestStudioEdit(e, "grain")
        }
        tool(Glyph.PHOTO_STACK, "边框") {
            val e = currentEntry ?: return@tool
            onRequestStudioEdit(e, "frame")
        }
        compareBtnLabel = tool(Glyph.EYE, "对比") { toggleCompare() }
        tool(Glyph.SUN, "微调") {
            val e = currentEntry ?: return@tool
            TetherShotTools.showShotEvSheet(activity, e)
        }
        tool(Glyph.INFO, "暗房志") {
            val idx = currentEntry?.recipe?.optInt("film", recipe.film) ?: recipe.film
            TetherShotTools.openDossierForFilm(activity, idx)
        }
        tool(Glyph.SHARE, "分享") {
            val e = currentEntry ?: return@tool
            val i = Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse(e.uri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(Intent.createChooser(i, "分享成片"))
        }
        tool(Glyph.EXPAND, "沉浸") {
            ImmersiveActivity.open(activity, currentEntry?.id ?: -1L)
        }
    }

    private fun buildFilmstrip() {
        filmstripScroll.addView(filmstripRow, LayoutParams(-2, dp(48)))
    }

    private fun buildRecipeDock() {
        dockCard.apply {
            orientation = LinearLayout.VERTICAL
            background = activity.surfaceCard(20f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        // Top tab row: 胶卷 | 相纸 | LUT | 调整 + 盲盒
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf("胶卷", "相纸", "LUT", "调整").forEachIndexed { idx, label ->
            val tv = activity.label(label, Ui.FOOTNOTE, Ui.SUB, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(6), dp(11), dp(6))
                setOnClickListener {
                    Haptic.tick(this)
                    activeMenuTab = idx
                    renderRecipeDockBody()
                }
            }
            menuTabViews += tv
            tabBar.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = dp(4) })
        }
        tabBar.addView(spacer(activity))
        // Blind box pill
        tabBar.addView(activity.label("盲盒", Ui.CAPTION, Ui.ACCENT, bold = true).apply {
            background = rounded(Ui.ACCENT_DEEP, dp(999).toFloat())
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                Haptic.select(this)
                TetherShotTools.openBlindBox(activity) { updated ->
                    recipe = updated
                    onRecipeChangedByUser(showRedevelopBanner = true)
                }
            }
        })
        dockCard.addView(tabBar, LinearLayout.LayoutParams(-1, -2))
        dockCard.addView(menuBodyHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // Bottom footer: Left = Export Format Pill, Right = Primary Action Button (§4)
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val formatPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.FILL, dp(999).toFloat(), 1, Ui.LINE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            pressable()
            addView(IconView(activity, Glyph.SLIDERS, Ui.SUB, 14), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
            addView(formatPillText.single())
            setOnClickListener {
                Haptic.tick(this)
                TetherShotTools.showExportFormatSheet(activity) { syncFormatPill() }
            }
        }
        primaryBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(Ui.CTA, dp(999).toFloat())
            setPadding(dp(16), dp(9), dp(16), dp(9))
            pressable()
            addView(primaryBtnText.single())
            setOnClickListener {
                Haptic.select(this)
                when {
                    CameraHub.state != CameraHub.State.CONNECTED -> onConnect()
                    CameraHub.isReadOnlyCardMode -> onOpenCardBrowser()
                    else -> ImmersiveActivity.open(activity, currentEntry?.id ?: -1L)
                }
            }
        }
        footer.addView(formatPill, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(primaryBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        dockCard.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        renderRecipeDockBody()
        syncFormatPill()
    }

    private fun renderRecipeDockBody() {
        menuTabViews.forEachIndexed { idx, tv ->
            val on = idx == activeMenuTab
            tv.setTextColor(if (on) Ui.ON_CTA else Ui.SUB)
            tv.background = rounded(if (on) Ui.CTA else Color.TRANSPARENT, dp(999).toFloat())
        }
        menuBodyHost.removeAllViews()
        when (activeMenuTab) {
            0 -> buildFilmTab()
            1 -> buildPaperTab()
            2 -> buildLutTab()
            else -> buildAdjustTab()
        }
    }

    private fun buildFilmTab() {
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        // "最近" recent films strip (§4)
        val recents = Recipe.recentFilms(activity)
        if (recents.isNotEmpty()) {
            val recentRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            recentRow.addView(activity.label("最近", Ui.CAPTION, Ui.SUB, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            recents.forEach { idx ->
                val on = recipe.filmOn && recipe.film == idx
                val chip = activity.label(Films.short(idx), Ui.CAPTION, if (on) Ui.ACCENT else Ui.TEXT, bold = on).apply {
                    background = rounded(if (on) Ui.ACCENT_DEEP else Ui.FILL, dp(999).toFloat())
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setOnClickListener {
                        Haptic.tick(this)
                        applyRecipe(recipe.copy(film = idx, filmOn = true), showBanner = true)
                    }
                }
                recentRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            }
            col.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(recentRow)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        // All built-in film stocks — tap selects
        val stockRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val rawChip = activity.label("直出", Ui.FOOTNOTE, if (!recipe.filmOn) Ui.ON_CTA else Ui.TEXT, bold = true).apply {
            background = rounded(if (!recipe.filmOn) Ui.CTA else Ui.FILL, dp(12).toFloat())
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener {
                Haptic.tick(this)
                applyRecipe(recipe.copy(filmOn = false), showBanner = true)
            }
        }
        stockRow.addView(rawChip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        FilmEngine.filmStocks.indices.forEach { idx ->
            val on = recipe.filmOn && recipe.film == idx
            val pill = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(if (on) Ui.CTA else Ui.FILL, dp(12).toFloat())
                setPadding(dp(12), dp(7), dp(12), dp(7))
                addView(activity.label(Films.short(idx), Ui.CAPTION, if (on) Ui.ON_CTA else Ui.TEXT, bold = true).single())
                addView(activity.label("ISO ${Films.iso(idx)}", 10f, if (on) 0xB8FFFFFF.toInt() else Ui.SUB).single())
                setOnClickListener {
                    Haptic.tick(this)
                    applyRecipe(recipe.copy(film = idx, filmOn = true), showBanner = true)
                }
            }
            stockRow.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        col.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(stockRow)
        }, LinearLayout.LayoutParams(-1, -2))

        menuBodyHost.addView(col, LayoutParams(-1, -2))
    }

    private fun buildPaperTab() {
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val directChip = activity.label("负片直扫", Ui.FOOTNOTE, if (!recipe.printOn) Ui.ON_CTA else Ui.TEXT, bold = true).apply {
            background = rounded(if (!recipe.printOn) Ui.CTA else Ui.FILL, dp(12).toFloat())
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { Haptic.tick(this); applyRecipe(recipe.copy(printOn = false), showBanner = true) }
        }
        row.addView(directChip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        FilmEngine.papers.indices.forEach { idx ->
            val on = recipe.printOn && recipe.paper == idx
            val chip = activity.label(Films.paperShort(idx), Ui.FOOTNOTE, if (on) Ui.ON_CTA else Ui.TEXT, bold = true).apply {
                background = rounded(if (on) Ui.CTA else Ui.FILL, dp(12).toFloat())
                setPadding(dp(12), dp(9), dp(12), dp(9))
                setOnClickListener { Haptic.tick(this); applyRecipe(recipe.copy(paper = idx, printOn = true, filmOn = true), showBanner = true) }
            }
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        menuBodyHost.addView(col, LayoutParams(-1, -2))
    }

    private fun buildLutTab() {
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        val noneOn = recipe.lut == null || !recipe.lutOn
        row.addView(activity.label("无 LUT", Ui.FOOTNOTE, if (noneOn) Ui.ON_CTA else Ui.TEXT, bold = true).apply {
            background = rounded(if (noneOn) Ui.CTA else Ui.FILL, dp(12).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { Haptic.tick(this); applyRecipe(recipe.copy(lut = null, lutOn = false), showBanner = true) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

        val quickIds = (LutCatalog.recent(activity) + LutCatalog.favourites(activity) + LutCatalog.listed.take(12).map { it.id }).distinct().take(12)
        quickIds.forEach { id ->
            val on = recipe.lut == id && recipe.lutOn
            val chip = activity.label(LutCatalog.label(id), Ui.CAPTION, if (on) Ui.ON_CTA else Ui.TEXT, bold = true).apply {
                background = rounded(if (on) Ui.CTA else Ui.FILL, dp(12).toFloat())
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { Haptic.tick(this); applyRecipe(recipe.copy(lut = id, lutOn = true), showBanner = true) }
                setOnLongClickListener {
                    Haptic.confirm(this)
                    TetherShotTools.openLutEditorWithSample(activity, currentEntry)
                    true
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }

        row.addView(activity.label("全部 / 导入 ›", Ui.CAPTION, Ui.ACCENT, bold = true).apply {
            background = rounded(Ui.ACCENT_DEEP, dp(12).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                Haptic.select(this)
                LutPickerSheet.show(activity) {
                    recipe = Recipe.load(activity)
                    onRecipeChangedByUser(showRedevelopBanner = true)
                }
            }
        })

        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        menuBodyHost.addView(col, LayoutParams(-1, -2))
    }

    private fun buildAdjustTab() {
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val evLabel = activity.label("曝光 %+.1f EV".format(recipe.ev), Ui.CAPTION, Ui.TEXT, bold = true).apply { typeface = Ui.mono }
        val evBar = IosSlider(activity, -2f, 2f, recipe.ev, step = 0.1f, default = 0f).apply {
            onDrag = { v -> evLabel.text = "曝光 %+.1f EV".format(v) }
            onRelease = { v ->
                evLabel.text = "曝光 %+.1f EV".format(v)
                applyRecipe(recipe.copy(ev = v), showBanner = true)
            }
        }
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(evLabel, LinearLayout.LayoutParams(0, -2, 1f))
            addView(activity.label("完整调参台 ›", Ui.CAPTION, Ui.ACCENT, bold = true).apply {
                background = rounded(Ui.ACCENT_DEEP, dp(999).toFloat())
                setPadding(dp(11), dp(5), dp(11), dp(5))
                setOnClickListener {
                    Haptic.select(this)
                    TuneDeskSheet.show(activity) {
                        recipe = Recipe.load(activity)
                        onRecipeChangedByUser(showRedevelopBanner = true)
                    }
                }
            })
        }
        col.addView(topRow)
        col.addView(evBar, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(4) })

        // Quick toggle chips: 颗粒 / 光晕 / 柔光
        val chips = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun toggleChip(label: String, on: Boolean, toggle: () -> Unit) {
            chips.addView(activity.label(label, Ui.CAPTION, if (on) Ui.ON_CTA else Ui.SUB, bold = true).apply {
                background = rounded(if (on) Ui.CTA else Ui.FILL, dp(999).toFloat())
                setPadding(dp(11), dp(5), dp(11), dp(5))
                setOnClickListener { Haptic.tick(this); toggle() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        toggleChip(if (recipe.grain) "颗粒 开" else "颗粒 关", recipe.grain) { applyRecipe(recipe.copy(grain = !recipe.grain), showBanner = true) }
        toggleChip(if (recipe.halation) "光晕 开" else "光晕 关", recipe.halation) { applyRecipe(recipe.copy(halation = !recipe.halation), showBanner = true) }
        toggleChip("柔光·${Recipe.diffusionNames[recipe.diffusion]}", recipe.diffusion > 0) {
            applyRecipe(recipe.copy(diffusion = (recipe.diffusion + 1) % Recipe.diffusionNames.size), showBanner = true)
        }
        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(chips) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        menuBodyHost.addView(col, LayoutParams(-1, -2))
    }

    private fun applyRecipe(next: Recipe, showBanner: Boolean) {
        recipe = next
        Recipe.save(activity, next)
        onRecipeChangedByUser(showRedevelopBanner = showBanner)
    }

    private fun onRecipeChangedByUser(showRedevelopBanner: Boolean) {
        if (showRedevelopBanner && rollPrints.isNotEmpty()) {
            switchBannerVisible = true
        }
        renderRecipeDockBody()
        updateSwitchBanner()
    }

    private fun updateSwitchBanner() {
        if (!switchBannerVisible || rollPrints.isEmpty()) {
            switchFilmBanner.visibility = View.GONE
            return
        }
        switchFilmTitle.text = "已切换 ${recipe.summary()}"
        switchFilmBanner.visibility = View.VISIBLE
    }

    override fun arrange(wide: Boolean) {
        wideLayout = wide
        guideView.arrange(wide)
        stageSplit.removeAllViews()
        leftPane.removeAllViews()
        rightPane.removeAllViews()
        listOf(readOnlyBanner, disconnectBanner, photoBox, shotToolbar, switchFilmBanner, filmstripScroll, dockCard).forEach {
            (it.parent as? ViewGroup)?.removeView(it)
        }

        val toolScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(shotToolbar)
        }

        if (wide) {
            // Landscape-first pro layout: Left 62% Photo Stage + Toolbar + Filmstrip; Right 38% Recipe Studio Panel
            stageSplit.orientation = LinearLayout.HORIZONTAL
            stageSplit.setPadding(dp(12), dp(6), dp(12), dp(8))
            leftPane.addView(readOnlyBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            leftPane.addView(disconnectBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            leftPane.addView(photoBox, LinearLayout.LayoutParams(-1, 0, 1f))
            leftPane.addView(toolScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            leftPane.addView(filmstripScroll, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(6) })

            rightPane.addView(switchFilmBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            rightPane.addView(ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                addView(dockCard, LayoutParams(-1, -2))
            }, LinearLayout.LayoutParams(-1, 0, 1f))

            stageSplit.addView(leftPane, LinearLayout.LayoutParams(0, -1, 1.62f))
            stageSplit.addView(rightPane, LinearLayout.LayoutParams(0, -1, 1.0f).apply { marginStart = dp(10) })
        } else {
            // Portrait layout: Photo Stage -> Toolbar -> Switch Banner -> Filmstrip -> Bottom Recipe Dock
            stageSplit.orientation = LinearLayout.VERTICAL
            stageSplit.setPadding(dp(12), dp(4), dp(12), dp(8))
            stageSplit.addView(readOnlyBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            stageSplit.addView(disconnectBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            stageSplit.addView(photoBox, LinearLayout.LayoutParams(-1, 0, 1f))
            stageSplit.addView(toolScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            stageSplit.addView(switchFilmBanner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            stageSplit.addView(filmstripScroll, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(6) })
            stageSplit.addView(dockCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }

    fun syncState() {
        recipe = Recipe.load(activity)
        guideView.syncState()
        syncFormatPill()
        val connected = CameraHub.state == CameraHub.State.CONNECTED
        val hasPrints = rollPrints.isNotEmpty()
        val hasLivePreview = DevelopQueue.livePreview != null
        val showGuide = !connected && !hasPrints && !hasLivePreview && !CameraHub.disconnectedUnexpectedly
        guideView.visibility = if (showGuide) View.VISIBLE else View.GONE
        stageSplit.visibility = if (showGuide) View.GONE else View.VISIBLE

        // Read-only card mode banner
        if (connected && CameraHub.isReadOnlyCardMode) {
            readOnlyText.text = CameraHub.readOnlyCardReason ?: "只看存储卡模式"
            readOnlyBanner.visibility = View.VISIBLE
        } else {
            readOnlyBanner.visibility = View.GONE
        }

        // Unexpected disconnect banner (§12)
        disconnectBanner.visibility = if (!connected && CameraHub.disconnectedUnexpectedly) View.VISIBLE else View.GONE

        // Primary CTA text (§4)
        primaryBtnText.text = when {
            !connected -> "连接相机"
            CameraHub.isReadOnlyCardMode -> "存储卡选片"
            else -> "沉浸看片"
        }

        // Instant small preview (§5.2)
        val lp = DevelopQueue.livePreview
        if (lp != null && currentIndex == 0 && !comparingOriginal) {
            photoView.setImageBitmap(lp.bitmap)
            emptyStageHint.visibility = View.GONE
            liveBadge.text = "预览 · ${lp.summary}"
            liveBadge.visibility = View.VISIBLE
        } else {
            liveBadge.visibility = View.GONE
        }
    }

    fun syncFormatPill() {
        formatPillText.text = TetherShotTools.formatPillSummary(activity)
    }

    fun reloadAll(jumpToLatest: Boolean = false) {
        val nextList = Library.prints()
        val newestId = nextList.firstOrNull()?.id ?: 0L
        val arrived = newestId != 0L && newestId != lastKnownLatestId && lastKnownLatestId != 0L
        lastKnownLatestId = newestId
        rollPrints = nextList

        if (rollPrints.isEmpty()) {
            currentIndex = 0
            newPhotoPill.visibility = View.GONE
        } else if (jumpToLatest || (arrived && currentIndex == 0)) {
            currentIndex = 0
            newPhotoPill.visibility = View.GONE
        } else if (arrived && currentIndex > 0) {
            // Viewing older frame -> keep user on that frame and pop "新照片 ›" pill (§5.5)
            currentIndex = (currentIndex + 1).coerceAtMost(rollPrints.lastIndex)
            newPhotoPill.visibility = View.VISIBLE
        } else {
            currentIndex = currentIndex.coerceIn(0, rollPrints.lastIndex)
        }

        rebuildFilmstrip()
        showCurrentFrame()
        updateSwitchBanner()
        syncState()
    }

    private fun selectFrame(index: Int) {
        if (index !in rollPrints.indices) return
        currentIndex = index
        comparingOriginal = false
        compareBadge.visibility = View.GONE
        compareBtnLabel.text = "对比"
        if (index == 0) newPhotoPill.visibility = View.GONE
        rebuildFilmstrip()
        showCurrentFrame()
    }

    private fun showCurrentFrame() {
        val entry = currentEntry
        shotToolbar.visibility = if (entry != null) View.VISIBLE else View.INVISIBLE
        if (entry == null) {
            if (DevelopQueue.livePreview == null) {
                photoView.setImageBitmap(null)
                emptyStageHint.visibility = View.VISIBLE
                frameCaption.visibility = View.GONE
            }
            return
        }
        emptyStageHint.visibility = View.GONE
        val summary = entry.recipe?.let { runCatching { Recipe.fromJson(it).summary() }.getOrNull() } ?: ""
        val num = rollPrints.size - currentIndex
        frameCaption.text = "#$num / ${rollPrints.size}" + (if (summary.isNotEmpty()) " · $summary" else "")
        frameCaption.visibility = View.VISIBLE

        val targetId = entry.id
        loader.execute {
            val bmp = decodeScaled(Uri.parse(entry.uri), 2048)
            activity.runOnUiThread {
                if (currentEntry?.id == targetId && !comparingOriginal && bmp != null) {
                    photoView.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun toggleCompare() {
        val entry = currentEntry ?: return
        comparingOriginal = !comparingOriginal
        compareBadge.visibility = if (comparingOriginal) View.VISIBLE else View.GONE
        compareBtnLabel.text = if (comparingOriginal) "看成片" else "对比"
        if (!comparingOriginal) {
            showCurrentFrame()
            return
        }
        val targetId = entry.id
        loader.execute {
            val origBmp: Bitmap? = runCatching {
                val cached = Library.cachedRecentOriginal(activity, entry.cameraKey)
                    ?: Library.cachedRecentOriginal(activity, "entry_${entry.id}")
                if (cached != null && cached.exists()) {
                    RawFile.embeddedJpeg(cached.path)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                        ?: BitmapFactory.decodeFile(cached.path)
                } else {
                    val origEntry = entry.original?.let { Library.byUri(it) }
                        ?: entry.cameraKey?.let { Library.originalOf(it) }
                    origEntry?.let { decodeScaled(Uri.parse(it.uri), 1600) }
                }
            }.getOrNull()
            activity.runOnUiThread {
                if (currentEntry?.id != targetId || !comparingOriginal) return@runOnUiThread
                if (origBmp != null) {
                    photoView.setImageBitmap(origBmp)
                } else {
                    comparingOriginal = false
                    compareBadge.visibility = View.GONE
                    compareBtnLabel.text = "对比"
                    Toast.makeText(activity, "这张照片没有缓存原片，无法对比", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun rebuildFilmstrip() {
        filmstripRow.removeAllViews()
        rollPrints.take(60).forEachIndexed { idx, entry ->
            val on = idx == currentIndex
            val frame = FrameLayout(activity).apply {
                background = rounded(if (on) Ui.ACCENT else Ui.FILL, dp(8).toFloat())
                setPadding(dp(2), dp(2), dp(2), dp(2))
                setOnClickListener { Haptic.tick(this); selectFrame(idx) }
            }
            val iv = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(0xFF1C1C1E.toInt(), dp(6).toFloat())
                clipToOutline = true
                outlineProvider = roundOutline(dp(6).toFloat())
            }
            frame.addView(iv, LayoutParams(dp(42), dp(42)))
            filmstripRow.addView(frame, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(6) })

            val cached = thumbCache.get(entry.uri)
            if (cached != null) {
                iv.setImageBitmap(cached)
            } else {
                loader.execute {
                    val bmp = decodeScaled(Uri.parse(entry.uri), 160)
                    if (bmp != null) {
                        thumbCache.put(entry.uri, bmp)
                        activity.runOnUiThread { iv.setImageBitmap(bmp) }
                    }
                }
            }
        }
    }

    private fun decodeScaled(uri: Uri, maxEdge: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val long = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (long / (sample * 2) >= maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }.getOrNull()

    fun onDestroy() {
        loader.shutdownNow()
    }
}
