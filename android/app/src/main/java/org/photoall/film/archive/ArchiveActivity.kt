package org.photoall.film.archive

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import org.photoall.film.camera.CameraActivity
import org.photoall.film.gallery.ImportActivity
import org.photoall.film.gallery.LightboxActivity
import org.photoall.film.gallery.TuneActivity
import org.photoall.film.settings.FilmLab
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsStore
import org.photoall.film.ui.CartridgeSprites
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.Style
import org.photoall.film.zine.ZineActivity
import kotlin.math.roundToInt

/**
 * 暗房志 (Darkroom Archive) — Swiss Obsidian low-density darkroom gallery with 4 sliding
 * chapters (01 传奇 / 02 卷库 / 03 课堂 / 04 指南), 3D PBR canisters, and interactive labs.
 */
class ArchiveActivity : ComponentActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d).roundToInt()
    private fun dp(v: Int) = (v * d).roundToInt()

    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: SettingsStore
    private lateinit var contentHost: FrameLayout
    private lateinit var contentScroll: ScrollView
    private val chapterViews = arrayOfNulls<View>(4)
    private val chapterScrollY = IntArray(4)
    private val chapterActiveSig = arrayOfNulls<String>(4)
    private var builtCatalogFamily: String? = null
    private lateinit var tabBar: FrameLayout
    private lateinit var tabIndicator: View
    private val tabButtons = mutableListOf<LinearLayout>()
    private lateinit var toastPill: LinearLayout
    private lateinit var toastText: TextView

    private var chapter = 0 // 0=传奇, 1=卷库, 2=课堂, 3=指南
    private var familyFilter = "全部"
    private val families = listOf("全部", "彩负", "电影", "反转", "黑白")
    private val chapterCodes = listOf("01", "02", "03", "04")
    private val chapterTitles = listOf("传奇", "卷库", "课堂", "指南")
    private val academyOutlineState = ArchiveOutlineIndex.State()
    private val guideOutlineState = ArchiveOutlineIndex.State()
    private var pendingPhotoPick: ((Uri) -> Unit)? = null

    private val photoPickerLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val cb = pendingPhotoPick
        pendingPhotoPick = null
        if (uri != null) cb?.invoke(uri)
    }

    private fun pickAlbumPhoto(onPicked: (Uri) -> Unit) {
        pendingPhotoPick = onPicked
        runCatching {
            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            pendingPhotoPick = null
            showToast("当前设备无法打开系统选图器")
        }
    }

    private fun loadDossierAndMaybeShoot(dossier: FilmDossier, openCamera: Boolean = true) {
        Recipe.clearFrom(this)
        Recipe.clearBlindBox(this)
        val msg = ArchiveGlass.loadDossierIntoCamera(store, dossier)
        showToast(msg)
        renderChapter(animate = false)
        if (openCamera) {
            main.postDelayed({
                if (!isDestroyed) ArchiveGlass.openActivity(this, CameraActivity::class.java, finishCurrent = true)
            }, 380L)
        }
    }

    private fun openToolById(toolId: String) {
        when (toolId) {
            "compare" -> ArchiveTools.showDualCompare(this, ::pickAlbumPhoto) { doss, paper ->
                loadDossierAndMaybeShoot(doss, openCamera = true)
                ArchiveTools.applyComparePaper(store, paper)
            }
            "roulette" -> ArchiveTools.showFilmRoulette(
                this,
                onAcceptAndShoot = { combo, _ ->
                    Recipe.saveBlindBoxSnapshot(this, store)
                    ArchiveGlass.loadDossierIntoCamera(store, combo.dossier)
                    store[Settings.PRINT_ON] = if (combo.printOn) 1f else 0f
                    if (combo.printOn) store["paper"] = combo.paperIndex.toFloat()
                    store[Settings.FORMAT] = combo.formatIndex.toFloat()
                    store[Settings.PUSH] = combo.push
                    store["stage diffusion"] = combo.diffusion.toFloat()
                    Recipe.setBlindBox(this, "${combo.dossier.displayName} · ${combo.paperName} · ${combo.formatName}", 4)
                    showToast("已装入盲盒（临时生效，可在取景框左下角保存预设）")
                    main.postDelayed({
                        if (!isDestroyed) {
                            org.photoall.film.ui.PageMotion.startCamera(this, Intent(this, CameraActivity::class.java).apply {
                                putExtra(CameraActivity.EXTRA_FROM_BLIND_BOX, true)
                                putExtra(CameraActivity.EXTRA_BLIND_BOX_TITLE, "盲盒 · ${combo.dossier.displayName}")
                            })
                            finish()
                        }
                    }, 260L)
                },
                onOpenLightbox = { ArchiveGlass.openActivity(this, LightboxActivity::class.java) },
            )
            "tune" -> ArchiveGlass.openActivity(this, TuneActivity::class.java)
            "import" -> ArchiveGlass.openActivity(this, ImportActivity::class.java)
            "camera" -> ArchiveGlass.openActivity(this, CameraActivity::class.java, finishCurrent = true)
        }
    }

    private val dossierLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data ?: return@registerForActivityResult
        when (res.resultCode) {
            FilmDossierActivity.RESULT_LOADED -> {
                val msg = data.getStringExtra(FilmDossierActivity.EXTRA_TOAST)
                if (!msg.isNullOrEmpty()) showToast(msg)
                renderChapter(animate = false)
                if (data.getBooleanExtra(FilmDossierActivity.EXTRA_OPEN_CAMERA, false)) {
                    main.postDelayed({
                        if (!isDestroyed) {
                            org.photoall.film.ui.PageMotion.startCamera(this, Intent(this, CameraActivity::class.java))
                            finish()
                        }
                    }, 420L)
                }
            }
        }
    }

    private var firstResume = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION") run {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        store = SettingsStore(this)
        FilmLab.init(this)
        ArchiveCatalog.ensureLabelsRegistered()
        CartridgeSprites.ensureDir(this)
        setContentView(buildRoot())
        CartridgeSprites.attach(this)
        warmVisibleSprites()
        renderChapter(animate = true)
    }

    private fun warmVisibleSprites() {
        val heroSizeFor = kotlin.math.min(dp(176) * 0.86f, dp(136) / 0.76f) * 1.2f
        val gridSizeFor = dp(104) * 0.86f * 1.2f
        for (item in ArchiveCatalog.legendaryDossiers.take(6)) {
            CartridgeSprites.warm(item.spriteKey, heroSizeFor, 0.28f, 0.72f * 25f)
            CartridgeSprites.warm(item.spriteKey, gridSizeFor, 0.28f, 0.56f * 25f)
        }
        // Pre-warm Chapter 02 built-in canisters and pre-build hidden page on idle so switching 01 <-> 02 is instant.
        main.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            for (item in ArchiveCatalog.builtInDossiers().take(8)) {
                CartridgeSprites.warm(item.spriteKey, gridSizeFor, 0.18f, 0.40f * 25f)
            }
            if (chapterViews[1] == null) {
                val page = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                }
                buildBuiltInCatalog(page)
                builtCatalogFamily = familyFilter
                chapterActiveSig[1] = currentActiveSig()
                chapterViews[1] = page
                contentHost.addView(page, FrameLayout.LayoutParams(-1, -2))
            }
        }, 420L)
    }

    private fun currentActiveSig(): String =
        "${store["film"].toInt()}:${store[Settings.LAB].toInt()}:${store.flag(Settings.FILM_ON)}"

    override fun onResume() {
        super.onResume()
        CartridgeSprites.attach(this)
        if (firstResume) {
            firstResume = false
        } else {
            val sig = currentActiveSig()
            if (chapterActiveSig[chapter] != sig) {
                renderChapter(animate = false, forceRebuild = true)
            }
        }
    }

    override fun onDestroy() {
        CartridgeSprites.detach(this)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildRoot(): View {
        val root = FrameLayout(this).apply {
            background = DarkroomGridDrawable(d)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        column.addView(buildMasthead(), LinearLayout.LayoutParams(-1, -2))
        column.addView(buildChapterBar(), LinearLayout.LayoutParams(-1, dp(44)).apply {
            marginStart = dp(18); marginEnd = dp(18); topMargin = dp(12); bottomMargin = dp(10)
        })
        contentHost = FrameLayout(this).apply {
            setPadding(0, dp(6), 0, dp(48))
        }
        contentScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(contentHost, FrameLayout.LayoutParams(-1, -2))
        }
        column.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(-1, -1))

        // Bottom toast pill
        toastText = TextView(this).apply {
            textSize = 13f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(ArchiveTheme.INK_IVORY)
        }
        toastPill = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(11), dp(18), dp(11))
            background = GradientDrawable().apply {
                setColor(0xff1c1917.toInt())
                cornerRadius = 999f * d
                setStroke(dp(1), ArchiveTheme.withAlpha(ArchiveTheme.AMBER_GOLD, 0.45f))
            }
            elevation = 12f * d
            addView(View(this@ArchiveActivity).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ArchiveTheme.AMBER_GOLD) }
            }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
            addView(toastText)
            visibility = View.GONE
        }
        root.addView(toastPill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(32)
        })

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            column.setPadding(bars.left, bars.top + dp(8), bars.right, bars.bottom)
            insets
        }
        return root
    }

    private fun buildMasthead(): View = FrameLayout(this).apply {
        setPadding(dp(18), dp(4), dp(18), dp(4))
        // Back button
        val backBtn = FrameLayout(this@ArchiveActivity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ArchiveTheme.SURFACE_HI)
                setStroke(dp(1), ArchiveTheme.HAIRLINE)
            }
            isClickable = true; Style.pressable(this)
            contentDescription = "返回"
            addView(ImageView(this@ArchiveActivity).apply {
                setImageDrawable(Icon(Icon.Kind.BACK, ArchiveTheme.INK_IVORY, 2.0f))
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { Haptics.tick(this); finish() }
        }
        addView(backBtn, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.START or Gravity.CENTER_VERTICAL))

        // Centered masthead title
        addView(LinearLayout(this@ArchiveActivity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(TextView(this@ArchiveActivity).apply {
                text = "暗房志"; textSize = 22f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(ArchiveTheme.INK_IVORY); letterSpacing = 0.08f
            })
            addView(TextView(this@ArchiveActivity).apply {
                text = "DARKROOM ARCHIVE · 35MM"; textSize = 8.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(ArchiveTheme.INK_FAINT); letterSpacing = 0.20f
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
        }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Right NO.01 red stamp
        addView(TextView(this@ArchiveActivity).apply {
            text = "NO.01"; textSize = 9.5f; gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ArchiveTheme.SAFE_RED)
            setPadding(dp(10), 0, dp(10), 0)
            background = GradientDrawable().apply {
                setColor(ArchiveTheme.withAlpha(ArchiveTheme.SAFE_RED, 0.12f))
                cornerRadius = 999f * d
                setStroke(dp(1), ArchiveTheme.withAlpha(ArchiveTheme.SAFE_RED, 0.35f))
            }
        }, FrameLayout.LayoutParams(-2, dp(26), Gravity.END or Gravity.CENTER_VERTICAL))
    }

    private fun buildChapterBar(): View {
        tabIndicator = View(this).apply {
            background = GradientDrawable().apply {
                setColor(ArchiveTheme.INK_IVORY)
                cornerRadius = 999f * d
            }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabButtons.clear()
        for (i in 0 until 4) {
            val btn = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                isClickable = true
                val codeTv = TextView(this@ArchiveActivity).apply {
                    text = chapterCodes[i]; textSize = 9.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                }
                val titleTv = TextView(this@ArchiveActivity).apply {
                    text = chapterTitles[i]; textSize = 13f
                    typeface = Typeface.create("sans-serif", Typeface.BOLD)
                }
                addView(codeTv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
                addView(titleTv)
                setOnClickListener {
                    if (chapter != i) {
                        chapterScrollY[chapter] = contentScroll.scrollY
                        chapter = i
                        Haptics.tick(this)
                        updateTabBar(animate = true)
                        renderChapter(animate = true)
                    }
                }
            }
            tabButtons += btn
            row.addView(btn, LinearLayout.LayoutParams(0, -1, 1f))
        }
        tabBar = FrameLayout(this).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(ArchiveTheme.SURFACE)
                cornerRadius = 999f * d
                setStroke(dp(1), ArchiveTheme.HAIRLINE)
            }
            addView(tabIndicator, FrameLayout.LayoutParams(0, -1))
            addView(row, FrameLayout.LayoutParams(-1, -1))
            post { updateTabBar(animate = false) }
        }
        return tabBar
    }

    private fun updateTabBar(animate: Boolean) {
        for (i in tabButtons.indices) {
            val active = i == chapter
            val codeTv = tabButtons[i].getChildAt(0) as TextView
            val titleTv = tabButtons[i].getChildAt(1) as TextView
            codeTv.setTextColor(if (active) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.SAFE_RED)
            titleTv.setTextColor(if (active) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.INK_MUTED)
        }
        val innerW = (tabBar.width - tabBar.paddingLeft - tabBar.paddingRight).coerceAtLeast(0)
        if (innerW <= 0) return
        val tabW = innerW / 4
        val lp = tabIndicator.layoutParams as FrameLayout.LayoutParams
        if (lp.width != tabW) {
            lp.width = tabW
            tabIndicator.layoutParams = lp
        }
        val targetX = (chapter * tabW).toFloat()
        if (animate) {
            tabIndicator.animate().translationX(targetX).setDuration(320L)
                .setInterpolator(PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)).start()
        } else {
            tabIndicator.translationX = targetX
        }
    }

    private fun renderChapter(animate: Boolean, forceRebuild: Boolean = false) {
        val sig = currentActiveSig()
        val stale = forceRebuild ||
            chapterViews[chapter] == null ||
            (chapter <= 1 && chapterActiveSig[chapter] != sig) ||
            (chapter == 1 && builtCatalogFamily != familyFilter)
        for (idx in chapterViews.indices) {
            if (idx != chapter) chapterViews[idx]?.visibility = View.GONE
        }
        val target: View = if (!stale) {
            chapterViews[chapter]!!
        } else {
            chapterViews[chapter]?.let { contentHost.removeView(it) }
            val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            when (chapter) {
                0 -> buildLegendsGallery(page)
                1 -> {
                    buildBuiltInCatalog(page)
                    builtCatalogFamily = familyFilter
                }
                2 -> buildCraftTab(page, animate)
                3 -> buildManualTab(page, animate)
            }
            chapterActiveSig[chapter] = sig
            chapterViews[chapter] = page
            contentHost.addView(page, FrameLayout.LayoutParams(-1, -2))
            page
        }
        target.visibility = View.VISIBLE
        val targetScrollY = if (forceRebuild) 0 else chapterScrollY[chapter]
        contentScroll.scrollTo(0, targetScrollY)
        if (animate) {
            target.animate().cancel()
            target.alpha = 0f
            target.translationY = dp(8).toFloat()
            target.animate().alpha(1f).translationY(0f).setDuration(200L)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        } else {
            target.animate().cancel()
            target.alpha = 1f
            target.translationY = 0f
        }
    }

    // ---- Chapter 01: 传奇 -----------------------------------------------------------------------

    private fun buildLegendsGallery(host: LinearLayout) {
        host.addView(sectionHeader("FEATURED", "传奇精选", "轻点进入档案与图表"),
            LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(18); marginEnd = dp(18); bottomMargin = dp(12) })

        // Horizontal featured showcase (first 4 legendary stocks)
        val featuredRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(18), 0, dp(18), 0)
        }
        val animEnabled = android.animation.ValueAnimator.areAnimatorsEnabled()
        val cardEase = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
        for ((idx, item) in ArchiveCatalog.legendaryDossiers.take(4).withIndex()) {
            val card = featuredCard(item)
            featuredRow.addView(card, LinearLayout.LayoutParams(dp(304), dp(196)).apply {
                if (idx > 0) marginStart = dp(12)
            })
            if (animEnabled) {
                card.alpha = 0f
                card.translationX = dp(28).toFloat()
                card.scaleX = 0.965f
                card.scaleY = 0.965f
                card.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(25L + idx * 38L)
                    .setDuration(290L)
                    .setInterpolator(cardEase)
                    .withLayer()
                    .start()
            }
        }
        host.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(featuredRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(24) })

        host.addView(sectionHeader("DATASHEETS", "${ArchiveCatalog.legendaryDossiers.size} 卷官方手册配方", "一键装入相机"),
            LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(18); marginEnd = dp(18); bottomMargin = dp(12) })

        addSpecimenGrid(host, ArchiveCatalog.legendaryDossiers, staggerRows = true)
    }

    private fun featuredCard(item: FilmDossier): View {
        val card = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xff1a1715.toInt(), 0xff0e0d0c.toInt())).apply {
                cornerRadius = 24f * d
                setStroke(dp(1), ArchiveTheme.withAlpha(item.accentColor, 0.55f))
            }
            clipToOutline = true
            isClickable = true; Style.pressable(this)
            setOnClickListener { openDossier(item) }
        }
        // Right 3D PBR canister with radial accent glow
        val canister = ArchiveCanisterView(
            this, item.spriteKey, yaw = 0.28f, leaderRatio = 0.72f,
            glowColor = item.accentColor, glowAlpha = 0.30f, tiltDeg = 5f, castShadow = 0.7f,
        )
        card.addView(canister, FrameLayout.LayoutParams(dp(136), dp(176), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(4)
        })
        // Left editorial column
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(10), dp(16))
            // Code badge + ISO · Process
            addView(LinearLayout(this@ArchiveActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@ArchiveActivity).apply {
                    text = item.code; textSize = 9.5f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(ArchiveTheme.BG_OBSIDIAN)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = GradientDrawable().apply { setColor(item.accentColor); cornerRadius = 5f * d }
                })
                addView(TextView(this@ArchiveActivity).apply {
                    text = "${item.isoLabel} · ${item.process}"; textSize = 10f
                    typeface = Typeface.MONOSPACE; setTextColor(ArchiveTheme.INK_MUTED)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            })
            addView(TextView(this@ArchiveActivity).apply {
                text = item.maker; textSize = 10f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(item.accentColor); letterSpacing = 0.16f
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            addView(TextView(this@ArchiveActivity).apply {
                text = item.displayName; textSize = 19f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
                setTextColor(ArchiveTheme.INK_IVORY); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            addView(TextView(this@ArchiveActivity).apply {
                text = item.tagline; textSize = 11.5f; setTextColor(ArchiveTheme.INK_MUTED)
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            addView(View(this@ArchiveActivity), LinearLayout.LayoutParams(1, 0, 1f))
            // 5-dot color fingerprint
            addView(LinearLayout(this@ArchiveActivity).apply {
                for ((i, c) in item.paletteColors.withIndex()) {
                    addView(View(this@ArchiveActivity).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL; setColor(c)
                            setStroke(dp(1), 0x26ffffff)
                        }
                    }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { if (i > 0) marginStart = dp(5) })
                }
            })
        }
        card.addView(leftCol, FrameLayout.LayoutParams(dp(178), -1, Gravity.START))
        return card
    }

    // ---- Chapter 02: 卷库 -----------------------------------------------------------------------

    private fun buildBuiltInCatalog(host: LinearLayout) {
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(18), 0, dp(18), 0)
        }
        for ((i, f) in families.withIndex()) {
            val active = f == familyFilter
            filterRow.addView(TextView(this).apply {
                text = f; textSize = 12.5f; gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif", if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.INK_MUTED)
                setPadding(dp(14), 0, dp(14), 0)
                background = GradientDrawable().apply {
                    setColor(if (active) ArchiveTheme.AMBER_GOLD else ArchiveTheme.SURFACE)
                    cornerRadius = 999f * d
                    if (!active) setStroke(dp(1), ArchiveTheme.HAIRLINE)
                }
                isClickable = true; Style.pressable(this)
                setOnClickListener {
                    if (familyFilter != f) {
                        familyFilter = f; chapterScrollY[1] = 0; Haptics.tick(this); renderChapter(animate = true, forceRebuild = true)
                    }
                }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { if (i > 0) marginStart = dp(8) })
        }
        host.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(filterRow)
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val all = ArchiveCatalog.builtInDossiers()
        val list = if (familyFilter == "全部") all else all.filter { it.family == familyFilter }
        host.addView(sectionHeader("CATALOG", "${list.size} 卷内置胶片", "点按查看光谱曲线"),
            LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(18); marginEnd = dp(18); bottomMargin = dp(12) })
        addSpecimenGrid(host, list, staggerRows = true)
    }

    private fun addSpecimenGrid(host: LinearLayout, items: List<FilmDossier>, staggerRows: Boolean = false) {
        val activeFilm = store["film"].toInt()
        val activeLab = store[Settings.LAB].toInt()
        val filmOn = store.flag(Settings.FILM_ON)
        val activeLabFilm = FilmLab[activeLab]

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
        }
        for ((rowIdx, pair) in items.chunked(2).withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((colIdx, item) in pair.withIndex()) {
                val isActive = filmOn && (
                    (!item.isLegendary && activeLab == 0 && item.builtInIndex == activeFilm) ||
                    (item.isLegendary && activeLabFilm != null && activeLabFilm.name == item.legendary?.shortLabName && activeLabFilm.iso == item.isoNumber)
                )
                row.addView(specimenTile(item, isActive), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (colIdx > 0) marginStart = dp(12)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(12) })
            grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (rowIdx > 0) topMargin = dp(12) })
            if (staggerRows && rowIdx < 5 && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                row.alpha = 0f
                row.translationY = dp(12).toFloat()
                row.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(22L * rowIdx)
                    .setDuration(210L)
                    .setInterpolator(DecelerateInterpolator(2.2f))
                    .withLayer()
                    .start()
            }
        }
        host.addView(grid, LinearLayout.LayoutParams(-1, -2))
    }

    private fun specimenTile(item: FilmDossier, isActive: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(13), dp(13), dp(13), dp(13))
        background = GradientDrawable().apply {
            setColor(ArchiveTheme.SURFACE)
            cornerRadius = 20f * d
            setStroke(
                dp(if (isActive) 1.2f else 0.8f),
                if (isActive) ArchiveTheme.withAlpha(ArchiveTheme.CYAN_LAB, 0.7f) else ArchiveTheme.HAIRLINE,
            )
        }
        isClickable = true; Style.pressable(this)
        setOnClickListener { openDossier(item) }

        // Top row: process + ISO or active cyan dot
        addView(LinearLayout(this@ArchiveActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@ArchiveActivity).apply {
                text = item.process; textSize = 9.5f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(item.accentColor)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (isActive) {
                addView(View(this@ArchiveActivity).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ArchiveTheme.CYAN_LAB) }
                }, LinearLayout.LayoutParams(dp(7), dp(7)))
            } else {
                addView(TextView(this@ArchiveActivity).apply {
                    text = item.isoLabel.removePrefix("ISO "); textSize = 9.5f
                    typeface = Typeface.MONOSPACE; setTextColor(ArchiveTheme.INK_FAINT)
                })
            }
        })

        // Center 3D PBR canister
        addView(ArchiveCanisterView(
            this@ArchiveActivity, item.spriteKey,
            yaw = if (item.isLegendary) 0.28f else 0.18f,
            leaderRatio = if (item.isLegendary) 0.56f else 0.40f,
            glowColor = item.accentColor, glowAlpha = 0.20f, castShadow = 0.4f,
        ), LinearLayout.LayoutParams(-1, dp(104)).apply { topMargin = dp(4); bottomMargin = dp(6) })

        // Name & tagline
        addView(TextView(this@ArchiveActivity).apply {
            text = item.displayName; textSize = 13.5f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(this@ArchiveActivity).apply {
            text = item.tagline; textSize = 11f; setTextColor(ArchiveTheme.INK_MUTED)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3); bottomMargin = dp(10) })

        // 5-bar color fingerprint strip
        addView(LinearLayout(this@ArchiveActivity).apply {
            for ((i, c) in item.paletteColors.withIndex()) {
                addView(View(this@ArchiveActivity).apply {
                    background = GradientDrawable().apply { setColor(c); cornerRadius = 1.5f * d }
                }, LinearLayout.LayoutParams(0, dp(3), 1f).apply { if (i > 0) marginStart = dp(3) })
            }
        })
    }

    // ---- Chapter 03: 课堂 & Chapter 04: 指南 (verbatim outline index + full-screen reader) ------

    private fun buildCraftTab(host: LinearLayout, animateEntrance: Boolean) {
        host.addView(
            ArchiveOutlineIndex.build(this, ArchiveOutline.academy, "academy", academyOutlineState, animateEntrance),
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    private fun buildManualTab(host: LinearLayout, animateEntrance: Boolean) {
        host.addView(
            ArchiveOutlineIndex.build(this, ArchiveOutline.guide, "guide", guideOutlineState, animateEntrance),
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    private fun sectionHeader(overline: String, title: String, hint: String): View = LinearLayout(this).apply {
        gravity = Gravity.BOTTOM
        addView(TextView(this@ArchiveActivity).apply {
            text = overline; textSize = 10.5f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ArchiveTheme.SAFE_RED); letterSpacing = 0.10f
        })
        addView(TextView(this@ArchiveActivity).apply {
            text = title; textSize = 16f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(ArchiveTheme.INK_IVORY)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        addView(TextView(this@ArchiveActivity).apply {
            text = hint; textSize = 11f; setTextColor(ArchiveTheme.INK_FAINT)
        })
    }

    private fun openDossier(item: FilmDossier) {
        Haptics.tick(window.decorView)
        dossierLauncher.launch(
            Intent(this, FilmDossierActivity::class.java).putExtra(FilmDossierActivity.EXTRA_DOSSIER_ID, item.id),
            org.photoall.film.ui.PageMotion.openCompat(this),
        )
    }

    private fun showToast(msg: String) {
        toastText.text = msg
        toastPill.animate().cancel()
        toastPill.visibility = View.VISIBLE
        toastPill.alpha = 0f; toastPill.translationY = dp(16).toFloat()
        toastPill.animate().alpha(1f).translationY(0f).setDuration(220L).start()
        main.removeCallbacks(hideToast)
        main.postDelayed(hideToast, 2200L)
    }

    private val hideToast = Runnable {
        toastPill.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(240L)
            .withEndAction { toastPill.visibility = View.GONE }.start()
    }
}
