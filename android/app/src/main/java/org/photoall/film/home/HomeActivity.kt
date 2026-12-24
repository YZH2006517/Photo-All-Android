package org.photoall.film.home

import org.photoall.film.R
import org.photoall.film.R.drawable as Equipment
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import org.photoall.film.archive.ArchiveActivity
import org.photoall.film.archive.ArchiveCanisterView
import org.photoall.film.archive.ArchiveCatalog
import org.photoall.film.archive.ArchiveGlass
import org.photoall.film.archive.ArchiveTools
import org.photoall.film.camera.CameraActivity
import org.photoall.film.engine.FilmEngine
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.gallery.ImportActivity
import org.photoall.film.gallery.LightboxActivity
import org.photoall.film.gallery.Photos
import org.photoall.film.gallery.TuneActivity
import org.photoall.film.gallery.ViewerActivity
import org.photoall.film.settings.FilmLab
import org.photoall.film.settings.LookFamilies
import org.photoall.film.settings.LutLibrary
import org.photoall.film.settings.PresetScanActivity
import org.photoall.film.settings.Presets
import org.photoall.film.settings.Recipe
import org.photoall.film.settings.Settings
import org.photoall.film.settings.SettingsActivity
import org.photoall.film.settings.SettingsStore
import org.photoall.film.ui.CanisterView
import org.photoall.film.ui.CartridgeSprites
import org.photoall.film.ui.Christmas
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.LiquidKeys
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Sheet
import org.photoall.film.ui.Style
import studio.photoall.folio.BookStore
import org.photoall.film.zine.ZineActivity
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Software Home Hub — aligned 1:1 with Photo-All-iPhone-Google `PAHomeHubView`:
 * ambient photo backdrop + specular light pool, editorial italic serif header, live 3-layer
 * status capsule, 3D PBR canister hero card with amber CTA, side-by-side PhotoZine & Darkroom
 * Archive feature cards, perforated 35mm filmstrip of recent develops, 2-col darkroom studio grid,
 * and cold-start default screen footer + settings sheet.
 */
class HomeActivity : ComponentActivity() {
    internal val d by lazy { resources.displayMetrics.density }
    internal fun dp(v: Float) = (v * d).roundToInt()
    internal fun dp(v: Int) = (v * d).roundToInt()

    // Light-mode Liquid Glass UI tokens (1:1 with liquidglass.onemorethink.dev styles.css :root)
    internal val cBg = 0xfff5f5f8.toInt()
    internal val cTextPrimary = 0xff0b0b0c.toInt()
    internal val cTextSecondary = 0xff5a5a62.toInt()
    internal val cTextTertiary = 0xff787880.toInt()
    internal val cAccent get() = if (xmas) 0xffb22a1c.toInt() else 0xffc2780e.toInt()
    internal val cOnAccent = 0xffffffff.toInt()
    internal val cObsidian get() = if (xmas) 0xffb02619.toInt() else 0xff171717.toInt()
    internal val cGreenDot = 0xff16a34a.toInt()
    /** 圣诞: the snow at night behind the cards, for its week (Christmas.worn). */
    internal val xmas by lazy { Christmas.worn(this) }
    /** On the ground itself, between the cards: light over the night. */
    internal val cGround1 get() = if (xmas) Christmas.CREAM else cTextPrimary
    internal val cGround2 get() = if (xmas) 0xffd3dfef.toInt() else cTextSecondary
    internal val cGround3 get() = if (xmas) 0xffa9bdd8.toInt() else cTextTertiary
    internal val cGroundAccent get() = if (xmas) Christmas.CANDLE else cAccent
    internal val barsAppearance get() = if (xmas) android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        else android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    internal var snowfall: Christmas.Snowfall? = null
    /** Under the notes' frost: nothing here moves. */
    internal var frosted = false
    private val cSurfaceGlass = 0xd8ffffff.toInt()
    private val cHairline = 0x16000000

    internal val boldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    internal val mediumFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val monoBold: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val monoReg: Typeface = Typeface.MONOSPACE
    private val serifItalic: Typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    internal val main = Handler(Looper.getMainLooper())
    internal lateinit var store: SettingsStore
    internal lateinit var column: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusLineTv: TextView
    private lateinit var canisterHost: FrameLayout
    private lateinit var heroIsoBadge: TextView
    private lateinit var heroCountTv: org.photoall.film.ui.SlidingNumberView
    private lateinit var heroFilmTv: TextView
    private lateinit var heroPaperTv: TextView
    private lateinit var heroLutTv: TextView
    internal lateinit var featureHost: LinearLayout
    internal var featureOrder: List<Feature?> = DEFAULT_FEATURES
    internal lateinit var topActions: View
    private lateinit var homeSettingsBtn: View
    private var onCoachOpenSettings: (() -> Unit)? = null
    internal var homeEditing: HomeEdit? = null
    private var zineCountTv: TextView? = null
    private var zineArtView: HomeBookArtView? = null
    private var workbenchBookArtView: HomeBookArtView? = null
    internal lateinit var recentCountTv: org.photoall.film.ui.SlidingNumberView
    internal lateinit var recentHost: FrameLayout
    private var recentEmptyRow: LinearLayout? = null
    private var recentEmptyCaption: TextView? = null
    private var tuneBadgeTv: TextView? = null
    internal lateinit var studioGridHost: LinearLayout
    internal val isStudioGridReady: Boolean get() = ::studioGridHost.isInitialized
    private var studioRowCount = 5
    private var lastWorkbenchFeatures: List<Feature> = emptyList()
    private lateinit var footerIconView: ImageView
    private lateinit var footerLabelTv: TextView
    internal var latestPhotoUri: Uri? = null
    private var lastCanisterKey: String? = null
    private var pendingToolPhotoPick: ((Uri) -> Unit)? = null
    internal var recentGallery: AccordionGalleryView? = null
    private var lastRecentKey: String = ""
    internal var techTitle: TechTextView? = null
    internal var heroCtaGlass: OneMoreGlass.GlassView? = null
    internal var cameraMorphVeil: CameraMorphVeil? = null
    internal var cameraMorphAnim: android.animation.ValueAnimator? = null
    internal var launchingCamera = false
    private var stageBackdropView: View? = null
    internal var stageBackdropBmp: Bitmap? = null
    /** The sheets' ground: the same as the home screen's, or 圣诞's snow in daylight. */
    internal var sheetBackdropBmp: Bitmap? = null
    private var stageHues: IntArray = intArrayOf(0xffffd6a5.toInt(), 0xffbae6fd.toInt(), 0xffe9d5ff.toInt())

    // Continuous bottom-sheet architecture: Home on base layer + ONE unified 暗房工作台 sheet peeking at bottom edge
    internal lateinit var pagerHost: TwoPageVerticalHost
    internal lateinit var pageHome: View
    internal lateinit var sheetScrim: View
    internal lateinit var studioSheet: LinearLayout
    internal lateinit var studioScroll: ScrollView
    internal lateinit var bottomHandleBar: View
    private lateinit var sheetBgFill: Paint
    internal var sheetProgress = 0f // 0f = peeking lip at bottom, 1f = full 暗房工作台 open
    internal var viewportH = 1
    internal var statusBarTopPx = 0
    internal var navBarBottomPx = 0
    internal var sheetAnim: android.animation.ValueAnimator? = null
    internal val studioPageBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = snapSheet(open = false)
    }

    private val tuneBenchLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == TuneActivity.RESULT_SHOOT) shootFor(CameraActivity.RAW_FOR_TUNE)
    }

    internal val pickForFrame = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { org.photoall.film.ui.PageMotion.start(this, studio.photoall.platform.Workspace.intent(this, "frame", it, null, false)) }
    }

    private val toolPhotoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val cb = pendingToolPhotoPick
        pendingToolPhotoPick = null
        if (uri != null) cb?.invoke(uri)
    }

    internal fun pickAlbumPhoto(onPicked: (Uri) -> Unit) {
        pendingToolPhotoPick = onPicked
        runCatching {
            toolPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            pendingToolPhotoPick = null
            Toast.makeText(this, "当前设备无法打开系统选图器", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Style.applyTheme(this, Settings.CLASSIC_THEME)
        super.onCreate(savedInstanceState)
        // Launcher re-entry while another screen is already active in this task:
        // dismiss this duplicate root instance so the user immediately resumes where they left off.
        if (!isTaskRoot && intent?.action == Intent.ACTION_MAIN) {
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            return
        }
        store = SettingsStore(this)
        FilmLab.init(this)
        ArchiveCatalog.ensureLabelsRegistered()
        // If a previous blind-box camera session was force-killed before exiting cleanly, restore pre-blind-box state
        if (savedInstanceState == null && Recipe.hasBlindBoxSnapshot(this)) {
            Recipe.restoreBlindBoxSnapshot(this, store)
        }

        if (savedInstanceState == null && intent?.action == Intent.ACTION_MAIN) {
            val to = when (openChoice(this)) {
                OPEN_CAMERA -> CameraActivity::class.java
                OPEN_ALBUM -> GalleryActivity::class.java
                OPEN_LIGHTBOX -> LightboxActivity::class.java
                OPEN_IMPORT -> ImportActivity::class.java
                OPEN_TUNE -> TuneActivity::class.java
                OPEN_ZINE -> ZineActivity::class.java
                OPEN_ARCHIVE -> ArchiveActivity::class.java
                else -> null
            }
            if (to != null) {
                startActivity(Intent(this, to))
                @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            }
        }

        setContentView(buildRoot())
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (xmas) 0xff0b3a68.toInt() else cBg))
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        // Home always draws a light surface through the navigation inset. AOSP
        // otherwise paints a second, nearly white 3-button scrim across it.
        window.isNavigationBarContrastEnforced = false
        window.decorView.post {
            val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(barsAppearance, lightBars)
        }
        onBackPressedDispatcher.addCallback(this, studioPageBack)
        showChange()
        wallpaper()
        shortcuts()
        rise()
        // opening: the system's icon screen hands over to the home screen with a transition
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { opening(it) }
        // this version's notice, once, when the home screen is what opened: it grows out of the
        // icon screen (opening), or by itself when there was none to come from
        introPending = savedInstanceState == null && (
            (org.photoall.film.BuildConfig.DEBUG && intent?.getBooleanExtra("intro", false) == true) ||
            (intent?.action == Intent.ACTION_MAIN &&
                openChoice(this) == OPEN_HOME && org.photoall.film.settings.WhatsNewActivity.due(this))
        )
        if (introPending) main.postDelayed({ if (introPending && !isDestroyed) startIntro(null) },
            if (android.os.Build.VERSION.SDK_INT >= 31) 1600L else 300L)
        // the first time here: show the Home 4-step Coach (or sheet pull hint once seen)
        else if (savedInstanceState == null) main.postDelayed({
            if (org.photoall.film.BuildConfig.DEBUG && intent?.getBooleanExtra("coach", false) == true) startHomeCoach(force = true)
            else if (!maybeStartHomeCoach()) hintSheet()
        }, 1100L)
    }

    /**
     * The icon screen leaves: the icon drifts up, shrinks a little and fades, the light ground
     * thins out a beat later, and the home screen's rows rise in under it at the same time.
     */
    private var introPending = false

    private var homeCoach: org.photoall.film.ui.Coach? = null
    private lateinit var heroRollCard: View
    private lateinit var bottomHandleArea: View

    /** 更新介绍 over the home screen (LaunchIntro), from the icon screen when there is one. */
    internal fun startIntro(splash: android.window.SplashScreenView?) {
        introPending = false
        val intro = LaunchIntro(this, findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0), filmStage) {
            main.postDelayed({
                if (!maybeStartHomeCoach()) hintSheet()
            }, 420L)
            main.postDelayed({ prewarm() }, 1800L) // (left before it was done under the notes)
        }
        if (splash != null && android.os.Build.VERSION.SDK_INT >= 31) intro.startFromSplash(splash) else intro.start()
    }

    /** Round 圣诞's film: only the ground stays under it, and the cards come up out of the snow after it. */
    private val filmStage = object : LaunchIntro.Stage {
        private var up = false
        override fun clear() {
            up = false
            for (v in listOf(pageHome, studioSheet)) { v.animate().cancel(); v.alpha = 0f }
        }
        override fun reading() = prewarm()
        override fun still(on: Boolean) {
            frosted = on
            snowfall?.falling = !on
            if (on) techTitle?.onHostPause() else techTitle?.onHostResume()
        }
        override fun back(t: Float) {
            if (xmas) stageBackdropView?.run {
                pivotX = width / 2f; pivotY = height * Christmas.NEAR_Y
                scaleX = Christmas.NEAR + (1f - Christmas.NEAR) * t; scaleY = scaleX
            }
            if (up) return
            up = true
            still(false)
            val ease = android.view.animation.PathInterpolator(0.16f, 1f, 0.3f, 1f)
            pageHome.animate().cancel()
            pageHome.alpha = 1f
            for (i in 0 until column.childCount) column.getChildAt(i).apply {
                animate().cancel()
                alpha = 0f; translationY = dp(64).toFloat()
                animate().alpha(1f).translationY(0f).setStartDelay(380L + 90L * i).setDuration(820L).setInterpolator(ease).start()
            }
            studioSheet.animate().cancel()
            studioSheet.animate().alpha(1f).setStartDelay(560L).setDuration(600L).setInterpolator(ease).start()
        }
        override fun landed() {
            stageBackdropView?.run { scaleX = 1f; scaleY = 1f }
            pageHome.alpha = 1f
        }
    }

    internal fun replayIntroAndCoach() {
        org.photoall.film.settings.WhatsNewActivity.clearSeen(this)
        getSharedPreferences("coach", MODE_PRIVATE).edit()
            .putBoolean("home", false)
            .putBoolean("camera", false)
            .putBoolean("gallery", false)
            .putBoolean("lightbox", false)
            .apply()
        if (sheetProgress > 0.05f) snapSheet(open = false)
        main.postDelayed({ if (!isFinishing && !isDestroyed) startIntro(null) }, 220L)
    }

    private fun maybeStartHomeCoach(): Boolean {
        if (isFinishing || isDestroyed || homeCoach != null) return false
        if (getSharedPreferences("coach", MODE_PRIVATE).getBoolean("home", false)) return false
        startHomeCoach(force = false)
        return true
    }

    internal fun startHomeCoach(force: Boolean = false) {
        if (isFinishing || isDestroyed || homeCoach != null) return
        if (!force && getSharedPreferences("coach", MODE_PRIVATE).getBoolean("home", false)) return
        if (sheetProgress > 0.05f) snapSheet(open = false)
        var openedSettingsFromCoach = false
        val steps = listOf(
            org.photoall.film.ui.Coach.Step(
                title = "随时开拍",
                body = "点「开始拍摄」进取景器，上方胶囊切预设。",
                target = { heroRollCard.takeIf { it.isShown } },
                button = "下一步",
                padDp = 6f,
            ),
            org.photoall.film.ui.Coach.Step(
                title = "暗房工作台",
                body = "底部上拉展开全部工具，长按首页卡片可自定义。",
                target = { bottomHandleArea.takeIf { it.isShown } ?: featureHost.takeIf { it.isShown } },
                gesture = org.photoall.film.ui.Coach.Gesture.SWIPE_UP,
                button = "下一步",
                padDp = 8f,
            ),
            org.photoall.film.ui.Coach.Step(
                title = "编辑与扫码",
                body = "编辑首页排列，或扫码一键导入预设。",
                target = { topActions.takeIf { it.isShown } },
                button = "下一步",
                padDp = 6f,
            ),
            org.photoall.film.ui.Coach.Step(
                title = "默认打开页",
                body = "点右上角「主页设置」，可改默认进入相机或任意页。",
                target = { homeSettingsBtn.takeIf { it.isShown } ?: topActions.takeIf { it.isShown } },
                gesture = org.photoall.film.ui.Coach.Gesture.TAP,
                waitFor = "home_settings",
                through = true,
                dwellMs = 0L,
                button = "完成",
                padDp = 4f,
            ),
        )
        val c = org.photoall.film.ui.Coach(
            context = this,
            steps = steps,
            onAdvance = { Haptics.tick(window.decorView) },
            light = true,
        ) { _ ->
            homeCoach = null
            onCoachOpenSettings = null
            getSharedPreferences("coach", MODE_PRIVATE).edit().putBoolean("home", true).apply()
            if (!openedSettingsFromCoach) main.postDelayed({ hintSheet() }, 360L)
        }
        onCoachOpenSettings = { openedSettingsFromCoach = true }
        homeCoach = c
        addContentView(c, android.view.ViewGroup.LayoutParams(-1, -1))
        c.start()
    }

    @android.annotation.TargetApi(31)
    private fun opening(splash: android.window.SplashScreenView) {
        if (introPending) { startIntro(splash); rise(); return }
        val ease = android.view.animation.PathInterpolator(0.22f, 1.0f, 0.36f, 1f)
        splash.iconView?.animate()?.scaleX(0.88f)?.scaleY(0.88f)?.translationY(-dp(28).toFloat())?.alpha(0f)
            ?.setDuration(260L)?.setInterpolator(ease)?.start()
        splash.animate().alpha(0f).setStartDelay(30L).setDuration(260L).setInterpolator(ease)
            .withEndAction { splash.remove() }.start()
        rise()
    }

    private var idlePrewarmed = false
    private var roseOnce = false

    /** Pre-boots Chromium WebView + RAM asset bundles, LUT manifest, Archive 3D canisters, and Gallery thumbnails. */
    private fun prewarm() {
        if (idlePrewarmed) return
        idlePrewarmed = true
        if (isDestroyed || isFinishing) return
        studio.photoall.platform.StudioWebPool.warm(this)
        thread(name = "home-prewarm-luts") {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            runCatching { LutLibrary.load(applicationContext) }
        }
        GalleryActivity.prewarm(this)
        val heroSizeFor = kotlin.math.min(dp(176) * 0.86f, dp(136) / 0.76f) * 1.2f
        val gridSizeFor = dp(104) * 0.86f * 1.2f
        for (item in ArchiveCatalog.legendaryDossiers.take(6)) {
            CartridgeSprites.warm(item.spriteKey, heroSizeFor, 0.28f, 0.72f * 25f)
            CartridgeSprites.warm(item.spriteKey, gridSizeFor, 0.28f, 0.56f * 25f)
        }
    }

    override fun onResume() {
        super.onResume()
        Style.use(Settings.CLASSIC_THEME)
        // 圣诞 came or went (its week is over, or another theme was picked): over into the other look
        if (::pagerHost.isInitialized && xmas != Christmas.worn(this)) main.postDelayed({ changeLook() }, 60L)
        val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(barsAppearance, lightBars)
        CartridgeSprites.attach(this)
        // Staggered one-shot idle pre-warming after Home's first frame settles; under the notes it
        // waits until they stand still (LaunchIntro.Stage.reading): it holds the main thread up.
        if (!introPending && !frosted) main.postDelayed({ prewarm() }, 420L)
        stageBackdropBmp?.takeIf { !it.isRecycled }?.let { OneMoreGlass.setStageBackdrop(window.decorView, it) }
        if (sheetProgress < 0.85f) techTitle?.onHostResume() else techTitle?.onHostPause()
        launchingCamera = false
        restoreFromCameraTransition()
        heroCtaGlass?.resetDroplet(animate = true)
        refreshState()
        showRecent()
    }

    private var changing = false

    /** The screen as it is stays over the new one and thins out. */
    private fun changeLook() {
        if (changing || isFinishing || isDestroyed) return
        changing = true
        val v = window.decorView
        val bmp = runCatching { Bitmap.createBitmap(v.width / 2, v.height / 2, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (bmp == null || !android.animation.ValueAnimator.areAnimatorsEnabled()) { recreate(); return }
        runCatching {
            android.view.PixelCopy.request(window, bmp, { r ->
                if (r == android.view.PixelCopy.SUCCESS) Christmas.before = bmp
                if (!isDestroyed) recreate()
            }, main)
        }.onFailure { recreate() }
    }

    private fun showChange() {
        val old = Christmas.before ?: return
        Christmas.before = null
        val over = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; setImageBitmap(old) }
        addContentView(over, android.view.ViewGroup.LayoutParams(-1, -1))
        over.animate().alpha(0f).setStartDelay(160L).setDuration(700L)
            .withEndAction { (over.parent as? android.view.ViewGroup)?.removeView(over) }.start()
    }

    override fun onPause() {
        homeEditing?.cancelDrag()
        techTitle?.onHostPause()
        super.onPause()
    }

    override fun onDestroy() {
        sheetAnim?.cancel()
        cameraMorphAnim?.cancel()
        techTitle?.release()
        techTitle = null
        recentMotion?.cancel()
        recentGallery?.release()
        recentGallery = null
        OneMoreGlass.clearStageBackdrop(window.decorView)
        stageBackdropBmp = null
        sheetBackdropBmp = null
        CartridgeSprites.detach(this)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            recentGallery?.trimCache()
        }
    }

    // ---- Layout -------------------------------------------------------------------------------

    private fun buildRoot(): View {
        // ---- Base Layer: Single-screen Home (TopBar + Hero + FeaturePair + complete 最近冲印) ----
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        column.addView(buildTopBar(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        heroRollCard = buildHeroRollCard()
        column.addView(heroRollCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        column.addView(buildFeaturePair(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        column.addView(buildRecentSection(), LinearLayout.LayoutParams(-1, 0, 1f))

        // Only tight viewports need an escape hatch: keep the album, caption and print
        // strip at their natural height. The bottom sheet stays outside this scroll view.
        pageHome = if (resources.configuration.screenHeightDp < 810) ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            addView(column, FrameLayout.LayoutParams(-1, -2))
        } else column
        LiquidKeys.keepDrawn(pageHome)

        sheetScrim = View(this).apply {
            setBackgroundColor(0x420b0b0c)
            alpha = 0f
            visibility = View.GONE
            isClickable = true
            setOnClickListener { snapSheet(open = false) }
        }

        // ---- ONE Continuous Physical Sheet: frosted white curved lip & pill handle peeking at bottom ----
        bottomHandleBar = View(this).apply {
            background = GradientDrawable().apply { setColor(0xffb4b4be.toInt()); cornerRadius = 99f * d }
        }
        val handleArea = FrameLayout(this).apply {
            setPadding(0, dp(15), 0, dp(15))
            minimumHeight = dp(44)
            isClickable = true
            contentDescription = "上滑进入暗房工作台"
            setOnClickListener {
                Haptics.tick(this)
                snapSheet(open = sheetProgress < 0.5f)
            }
            addView(bottomHandleBar, FrameLayout.LayoutParams(dp(40), dp(4.5f), Gravity.CENTER))
        }
        bottomHandleArea = handleArea

        val grid = buildStudioGrid()
        val studioColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false // the cards' soft shadow runs out into the margins
            setPadding(dp(18), dp(2), dp(18), dp(6))
            addView(grid, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            addView(buildFooterBar(), LinearLayout.LayoutParams(-1, dp(46)))
        }
        studioScroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // This viewport is below the handle. Exclude the translated
                // top, navigation bar and separate settings footer exactly once.
                val available = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom -
                    studioColumn.paddingTop - studioColumn.paddingBottom - dp(8) - dp(46)
                val rows = studioRowCount.coerceAtLeast(1)
                val headerAndGaps = dp(30 + (rows - 1) * 8)
                val minRow = dp(60) + ((resources.configuration.fontScale-1f).coerceAtLeast(0f)*dp(12)).roundToInt()
                val maxRow = dp(104).coerceAtLeast(minRow)
                val wanted = available.coerceIn(headerAndGaps + rows * minRow, headerAndGaps + rows * maxRow)
                if (grid.layoutParams.height != wanted) {
                    grid.layoutParams.height = wanted
                    grid.forceLayout()
                    studioColumn.forceLayout()
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
            override fun fling(velocityY: Int) {
                // Never relay a fast open as an unconstrained nested scroll.
                val limit = dp(840)
                if (canScrollVertically(if (velocityY > 0) 1 else -1))
                    super.fling(velocityY.coerceIn(-limit, limit))
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false // (the last card's shadow; the padding still cuts what scrolls under the handle)
            clipToPadding = true
            setOnScrollChangeListener { _, _, _, _, _ -> invalidateGlassChildren(this) }
            addView(studioColumn)
        }

        sheetBgFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xfff5f5f8.toInt() }
        val sheetBg = object : android.graphics.drawable.Drawable() {
            private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f * d
                color = 0x180a1428
            }
            private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
            private val dst = android.graphics.Rect()
            private val path = android.graphics.Path()
            private val rimPath = android.graphics.Path()
            override fun draw(canvas: Canvas) {
                val w = bounds.width().toFloat()
                val h = bounds.height().toFloat()
                if (w <= 0f || h <= 0f) return
                val r = minOf(28f * d, w * 0.12f, h)
                path.reset()
                path.moveTo(0f, h)
                path.lineTo(0f, r)
                path.quadTo(0f, 0f, r, 0f)
                path.lineTo(w - r, 0f)
                path.quadTo(w, 0f, w, r)
                path.lineTo(w, h)
                path.close()

                val save = canvas.save()
                canvas.clipPath(path)
                // Solid gallery-white base guarantees the rising sheet is NEVER transparent even inside a cached hardware layer
                canvas.drawPath(path, sheetBgFill)
                // Draw the architectural grid aligned to the sheet's settled open position so it covers 100% of the sheet
                // from pixel 0 of swipe-up AND matches OneMoreGlass window-space refraction when open!
                val bmp = sheetBackdropBmp
                if (bmp != null && !bmp.isRecycled) {
                    bmpP.alpha = 255
                    val topOff = openTopPx()
                    val fullH = max(bounds.height(), viewportH)
                    dst.set(0, -topOff, bounds.width(), fullH - topOff)
                    canvas.drawBitmap(bmp, null, dst, bmpP)
                }
                canvas.restoreToCount(save)

                val inset = 0.5f * d
                rimPath.reset()
                rimPath.moveTo(inset, h)
                rimPath.lineTo(inset, r)
                rimPath.quadTo(inset, inset, r, inset)
                rimPath.lineTo(w - r, inset)
                rimPath.quadTo(w - inset, inset, w - inset, r)
                rimPath.lineTo(w - inset, h)
                canvas.drawPath(rimPath, rimP)
            }
            override fun setAlpha(alpha: Int) { sheetBgFill.alpha = alpha; rimP.alpha = alpha }
            override fun setColorFilter(cf: android.graphics.ColorFilter?) { sheetBgFill.colorFilter = cf; rimP.colorFilter = cf }
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }

        studioSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            background = sheetBg
            elevation = 16f * d
            addView(handleArea, LinearLayout.LayoutParams(-1, -2))
            addView(studioScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        LiquidKeys.keepDrawn(studioSheet)

        // Bright gallery-white Liquid Glass studio stage (soft pastel ambient pools + architectural
        // --rail/--node grid straight from liquidglass.onemorethink.dev styles.css, giving clear
        // glass & frosted cards crisp optical lines and luminous color to refract!)
        val stageBg = object : View(this) {
            private val bp = Paint(Paint.FILTER_BITMAP_FLAG)
            private val dst = android.graphics.Rect()
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (w > 0 && h > 0) rebuildStageBackdrop(w, h)
            }
            override fun onDraw(c: Canvas) {
                val bmp = stageBackdropBmp
                if (bmp != null && !bmp.isRecycled) {
                    dst.set(0, 0, width, height)
                    c.drawBitmap(bmp, null, dst, bp)
                } else {
                    c.drawColor(cBg)
                }
            }
        }
        stageBackdropView = stageBg

        val veil = CameraMorphVeil(this).apply {
            visibility = View.GONE
            elevation = 24f * d
        }
        cameraMorphVeil = veil

        // Keep the original background continuous through the inset. Some
        // AOSP/OEM three-key navigation bars keep white icons even when the
        // window requests dark ones. An optical falloff behind those buttons
        // preserves contrast for either ink; gesture navigation stays clear.
        val keyShade = View(this).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            elevation = dp(18).toFloat()
            visibility = View.GONE
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
                0x00132136, 0x15132136, 0x61132136, 0x90132136.toInt(), 0x99132136.toInt()))
        }
        pagerHost = TwoPageVerticalHost(this).apply {
            clipChildren = false
            addView(stageBg, FrameLayout.LayoutParams(-1, -1))
            if (xmas) addView(Christmas.Snowfall(this@HomeActivity).also { snowfall = it }, FrameLayout.LayoutParams(-1, -1))
            addView(pageHome, FrameLayout.LayoutParams(-1, -1))
            addView(sheetScrim, FrameLayout.LayoutParams(-1, -1))
            addView(studioSheet, FrameLayout.LayoutParams(-1, -1))
            addView(keyShade, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
            addView(veil, FrameLayout.LayoutParams(-1, -1))
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.height > 0 && v.height != viewportH) {
                    viewportH = v.height
                    applySheetProgress(sheetProgress)
                }
            }
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                statusBarTopPx = bars.top
                navBarBottomPx = bars.bottom
                val navigation = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                val keys = navigation >= dp(36) &&
                    insets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0
                keyShade.visibility = if (keys) View.VISIBLE else View.GONE
                if (keys && keyShade.layoutParams.height != navigation + dp(20))
                    keyShade.layoutParams = keyShade.layoutParams.apply { height = navigation + dp(20) }
                // Leave clean space above the peeking bottom lip so 最近冲印 & film label never collide with it
                pageHome.setPadding(bars.left + dp(18), bars.top + dp(8), bars.right + dp(18),
                    if (homeEditing == null) peekHeightPx() + dp(8) else bars.bottom + dp(86))
                studioScroll.setPadding(bars.left, 0, bars.right, bars.bottom + openTopPx() + dp(12))
                applySheetProgress(sheetProgress)
                insets
            }
        }
        pageHome.viewTreeObserver.addOnGlobalLayoutListener { updateRecentFit() }
        return pagerHost
    }

    // Workbench bottom-sheet geometry, hint animation, and TwoPageVerticalHost live in HomeWorkbenchSheet.kt

    // 1. Editorial header (TechText interactive title) + top status capsule
    private fun buildTopBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        addView(LinearLayout(this@HomeActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            val tt = TechTextView(this@HomeActivity).apply {
                text = "Photo All"
                textSizeDp = 30f
                letterSpacingRatio = -0.04f
                inkColor = cGround1
                accentColor = cGroundAccent
                alignLeft = true
                specks = 15
                selection = true
                labels = true
                draggable = true
                bounce = 0.4f
                sweep = true
                clickKick = true
            }
            techTitle = tt
            addView(tt, LinearLayout.LayoutParams(0, dp(48), 1f))
            // GlassButtonGroup (Share verb): crystal-clear liquid glass toolbar pill with floating shadow
            val topGroup = OneMoreGlass.clearPill(this@HomeActivity, pill = true, tintAlpha = 0.06f, pullable = true).apply {
                addView(LinearLayout(this@HomeActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(groupIconBtn(Icon.Kind.PENCIL, "编辑主页") {
                        editHomeFeatures()
                    }, LinearLayout.LayoutParams(dp(44), dp(44)))
                    addView(View(this@HomeActivity).apply {
                        setBackgroundColor(if (xmas) 0x38ffffff else 0x18000000)
                    }, LinearLayout.LayoutParams(dp(1), dp(18)))
                    addView(groupIconBtn(Icon.Kind.QR, "扫码导入预设") {
                        Haptics.tick(this); openRise(PresetScanActivity::class.java)
                    }, LinearLayout.LayoutParams(dp(44), dp(44)))
                    addView(View(this@HomeActivity).apply {
                        setBackgroundColor(if (xmas) 0x38ffffff else 0x18000000)
                    }, LinearLayout.LayoutParams(dp(1), dp(18)))
                    homeSettingsBtn = groupIconBtn(Icon.Kind.TUNE, "主页设置") {
                        Haptics.tick(this)
                        if (homeCoach != null) {
                            onCoachOpenSettings?.invoke()
                            homeCoach?.event("home_settings")
                        }
                        showHomeSettings()
                    }
                    addView(homeSettingsBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
                }, FrameLayout.LayoutParams(-2, -1))
            }
            topActions = topGroup
            addView(topGroup, LinearLayout.LayoutParams(-2, dp(44)))
        })

        // Live 3-layer recipe status capsule — crystal-clear refractive Liquid Glass pill
        statusDot = View(this@HomeActivity).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cGreenDot) }
        }
        statusLineTv = TextView(this@HomeActivity).apply {
            textSize = 12f; typeface = mediumFace; setTextColor(cGround1)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val statusGlass = OneMoreGlass.clearPill(this@HomeActivity, pill = true, tintAlpha = 0.08f, pullable = true).apply {
            isClickable = true
            setOnClickListener { Haptics.tick(this); showPresetsSheet() }
            addView(LinearLayout(this@HomeActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                addView(statusDot, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(7) })
                addView(statusLineTv, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
                addView(ImageView(this@HomeActivity).apply {
                    setImageDrawable(Icon(Icon.Kind.CHEVRON, cGround3, 2f))
                }, LinearLayout.LayoutParams(dp(14), dp(14)))
            }, FrameLayout.LayoutParams(-1, -1))
        }
        addView(statusGlass, LinearLayout.LayoutParams(-1, dp(34)).apply { topMargin = dp(10) })
    }

    // 2. Hero current-roll card with 3D PBR canister + amber CTA
    private fun buildHeroRollCard(): View {
        canisterHost = FrameLayout(this).apply {
            isClickable = true; Style.pressable(this)
            setOnClickListener { Haptics.tick(this); launchCameraFromCta() }
        }
        heroIsoBadge = TextView(this).apply {
            textSize = 10.5f; typeface = monoBold; setTextColor(cAccent)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setColor((cAccent and 0xffffff) or 0x1d000000); cornerRadius = 999f * d
            }
        }
        heroCountTv = org.photoall.film.ui.SlidingNumberView(this).apply {
            textSize = 10.5f; typeface = monoReg; setTextColor(cTextTertiary)
        }
        heroFilmTv = TextView(this).apply {
            textSize = 21f; typeface = boldFace; setTextColor(cTextPrimary)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        heroPaperTv = TextView(this).apply {
            textSize = 13f; setTextColor(cTextSecondary)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        heroLutTv = TextView(this).apply {
            textSize = 11.5f; typeface = mediumFace; setTextColor(cAccent)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }

        // GlassActionButton (Merge verb): obsidian #171717 tinted liquid-glass pill + floating aperture droplet
        // (1:1 with liquidglass.onemorethink.dev `bg-neutral-900 text-white` GlassActionButton)
        val ctaLabel = TextView(this).apply {
            text = getString(R.string.home_start_shoot); textSize = 15.5f; typeface = boldFace; setTextColor(cOnAccent)
            gravity = Gravity.CENTER
        }
        val ctaDropIcon = FrameLayout(this).apply {
            addView(ImageView(this@HomeActivity).apply {
                setImageDrawable(Icon(Icon.Kind.APERTURE, cOnAccent, 2.0f))
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        val cta = OneMoreGlass.actionButton(this, cObsidian, pullable = false).apply {
            isClickable = true
            contentDescription = getString(R.string.home_start_shoot)
            bodyChild = ctaLabel
            dropletChild = ctaDropIcon
            addView(ctaLabel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(ctaDropIcon, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
            setOnClickListener { launchCameraFromCta() }
        }
        heroCtaGlass = cta

        // GlassCard (Hold verb): white frosted liquid glass with radial rim bend, zero CSS border & twin floating shadow
        val cardContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(LinearLayout(this@HomeActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(canisterHost, LinearLayout.LayoutParams(dp(96), dp(108)).apply { marginEnd = dp(14) })
                addView(LinearLayout(this@HomeActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(LinearLayout(this@HomeActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(heroIsoBadge)
                        addView(heroCountTv, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                    })
                    addView(heroFilmTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                    addView(heroPaperTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                    addView(heroLutTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(cta, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(16) })
        }
        return OneMoreGlass.card(this, radiusDp = 28f, tintAlpha = 0.72f, interactive = false).apply {
            addView(cardContent, FrameLayout.LayoutParams(-1, -2))
        }
    }

    // 3. Home shortcuts. Stable IDs are independent of translated labels and enum ordinals.
    // Stable keys back the saved grid. Both surfaces call the same real route.
    internal enum class Feature(
        val key: String,
        val labelRes: Int,
        val icon: Icon.Kind,
        val artRes: Int = 0,
        val lightSurface: Boolean = false,
    ) {
        BOOK("book", R.string.feature_book, Icon.Kind.BOOKS, lightSurface = true),
        JOURNAL("journal", R.string.feature_journal, Icon.Kind.BOOK),
        TETHER("tether", R.string.feature_tether, Icon.Kind.APERTURE, Equipment.wb_tether, lightSurface = true),
        RETOUCH("grain", R.string.feature_retouch, Icon.Kind.EDIT, Equipment.wb_retouch, lightSurface = true),
        COLLAGE("prism", R.string.feature_collage, Icon.Kind.COLLAGE, Equipment.wb_montage, lightSurface = true),
        IMPORT("import", R.string.feature_import, Icon.Kind.IMPORT, Equipment.wb_devtank),
        LIGHTBOX("lightbox", R.string.feature_lightbox, Icon.Kind.LIGHTBOX, Equipment.wb_lightbox),
        TUNE("tune", R.string.feature_tune, Icon.Kind.TUNE, Equipment.wb_dials),
        COMPARE("compare", R.string.feature_compare, Icon.Kind.MIRROR, Equipment.wb_compare, lightSurface = true),
        ROULETTE("roulette", R.string.feature_roulette, Icon.Kind.ROTATE3D, Equipment.wb_blindbox),
        FRAME("frame", R.string.feature_frame, Icon.Kind.FRAME, Equipment.wb_print, lightSurface = true),
        LUT("lut", R.string.feature_lut, Icon.Kind.WAVEFORM, Equipment.wb_grade, lightSurface = true)
    }

    internal fun featureLabel(f: Feature): String = getString(f.labelRes)

    private fun openFeature(f: Feature, source: View? = null) {
        when (f) {
            Feature.BOOK -> openRise(ZineActivity::class.java)
            Feature.JOURNAL -> open(ArchiveActivity::class.java)
            Feature.TETHER -> openRise(org.photoall.tether.ui.MainActivity::class.java)
            Feature.IMPORT -> openRise(ImportActivity::class.java)
            Feature.LIGHTBOX -> openRise(LightboxActivity::class.java)
            Feature.TUNE -> tuneBenchLauncher.launch(Intent(this, TuneActivity::class.java), org.photoall.film.ui.PageMotion.riseCompat(this))
            Feature.COMPARE -> openDualCompare()
            Feature.ROULETTE -> {
                source?.let { v ->
                    v.animate().cancel()
                    v.scaleX = 0.94f; v.scaleY = 0.94f
                    v.animate().scaleX(1f).scaleY(1f).setDuration(220L)
                        .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
                }
                openFilmRoulette()
            }
            Feature.RETOUCH, Feature.COLLAGE, Feature.FRAME, Feature.LUT -> openStudioTool(f.key)
        }
    }

    private fun buildFeaturePair(): View {
        // B159 already persisted "book,journal" etc. A dash now preserves a deliberate vacancy.
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE).all[KEY_HOME_FEATURES] as? String
        val keys = saved?.split(',').orEmpty()
        val slots = keys.map { key -> Feature.entries.firstOrNull { it.key == key } }
        val real = slots.filterNotNull()
        featureOrder = if ((keys.size == 2 || keys.size == 4) && real.isNotEmpty() &&
            keys.indices.all { keys[it] == "-" || slots[it] != null } && real.distinct().size == real.size
        ) slots else DEFAULT_FEATURES
        featureHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
        bindHomeFeatures()
        return featureHost
    }

    internal fun homeArt(feature: Feature, height: Float): View = when (feature) {
        Feature.BOOK -> HomeBookArtView(this, artHeightDp = height)
        Feature.JOURNAL -> HomeMagazineArtView(this, artHeightDp = height)
        else -> FrameLayout(this).apply {
            addView(ImageView(this@HomeActivity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(feature.artRes)
            }, FrameLayout.LayoutParams(dp(height + 10f), dp(height + 10f), Gravity.CENTER))
        }
    }

    internal data class FeatureBand(val tight: Boolean, val compact: Boolean, val short: Boolean)
    internal var featureBand: FeatureBand? = null
    internal fun currentBand(): FeatureBand {
        val grid = (homeEditing?.draft?.size ?: featureOrder.size) == 4
        val body = if (::pageHome.isInitialized) pageHome else null
        val w = body?.width?.takeIf { it > 0 } ?: dp(resources.configuration.screenWidthDp)
        val h = body?.height?.takeIf { it > 0 } ?: dp(resources.configuration.screenHeightDp)
        val tight = w < dp(360)
        return FeatureBand(tight, tight || (grid && h < dp(730)), grid && h < dp(708))
    }
    internal fun bindHomeFeatures() {
        featureHost.removeAllViews()
        recentEmptyRow?.let(::sizeEmptyRow)
        zineCountTv = null
        zineArtView = null
        val editing = homeEditing
        val order = editing?.draft ?: featureOrder
        val band = currentBand()
        featureBand = band
        val (tight, compact, shortGrid) = band
        val artH = when {
            shortGrid -> 24f
            editing != null -> if (tight) 27f else 36f
            compact -> 39f
            else -> 54f
        }
        fun slot(index: Int): View {
            val feature = order[index]
            if (feature == null) {
                val cell = OneMoreGlass.card(this, radiusDp = 23f, tintAlpha = .34f).apply {
                    contentDescription = getString(R.string.home_add_widget)
                    addView(ImageView(this@HomeActivity).apply {
                        setImageDrawable(Icon(Icon.Kind.CROSS, cTextSecondary, 1.85f))
                        rotation = 45f
                    }, FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
                    setOnClickListener { editHomeFeatures(index) }
                }
                editing?.attach(cell, index)
                return cell
            }
            val caption = text("", 11f, cTextTertiary, monoReg).apply {
                maxLines = 1; visibility = View.GONE
            }
            val image = homeArt(feature, artH)
            if (feature == Feature.BOOK) {
                zineCountTv = caption.takeUnless { shortGrid || editing != null }
                zineArtView = image as HomeBookArtView
                if (editing != null) updateHomeBook()
            }
            if (editing == null && feature == Feature.JOURNAL && !shortGrid) {
                caption.text = "VOL.01"
                caption.visibility = View.VISIBLE
            }
            lateinit var cell: OneMoreGlass.GlassView
            cell = buildFeatureTile(image, feature, artH, caption, shortGrid) {
                openFeature(feature, cell)
            }
            if (editing != null) editing.attach(cell, index)
            else cell.setOnLongClickListener {
                editHomeFeatures(index, holding = true)
                true
            }
            return cell
        }
        // Both cells always have equal height, even when one is an empty drop target.
        val rowHeight = if (shortGrid) dp(44) else if (editing != null) dp(if (tight) 60 else 69)
            else dp(artH + 31f)
        naturalFeatureHeight = rowHeight
        for (i in order.indices step 2) {
            featureHost.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false; clipToPadding = false
                addView(slot(i), LinearLayout.LayoutParams(0, -1, 1f))
                addView(slot(i+1), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-1, rowHeight + expandedRowPx).apply { if (i > 0) topMargin = dp(if (shortGrid) 6 else 10) })
        }
    }

    internal fun updateHomeBook() {
        val homeArt = zineArtView
        val wbArt = workbenchBookArtView
        if (homeArt == null && wbArt == null) return
        val books = runCatching { BookStore.of(this).books }.getOrDefault(emptyList())
        zineCountTv?.apply {
            visibility = if (books.isNotEmpty()) View.VISIBLE else View.GONE
            text = if (books.isEmpty()) "" else "${books.size} 本"
        }
        homeArt?.update(books, latestPhotoUri)
        wbArt?.update(books, latestPhotoUri)
    }

    internal var downScreenX = 0f
    internal var downScreenY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downScreenX = event.rawX
            downScreenY = event.rawY
        }
        if (homeEditing?.dispatch(event) == true) return true
        return super.dispatchTouchEvent(event)
    }

    internal fun cancelShelfTouch(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
    }

    // HomeEdit lives in HomeFeatureEditor.kt; FeatureFace, buildFeatureTile & updateRecentFit live in HomeFeatureLayout.kt
    internal var naturalFeatureHeight = 0
    internal var measuredHeaderPx = 0
    internal var expandedRowPx = 0
    internal var recentFolded = false
    internal var desiredRowPx = 0
    internal var recentMotion: android.animation.ValueAnimator? = null

    // 4. Recent develops — borderless mobile swipeable natural-aspect AccordionGallery
    private fun buildRecentSection(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        recentCountTv = org.photoall.film.ui.SlidingNumberView(this@HomeActivity).apply {
            textSize = 12f; typeface = monoReg; setTextColor(cGround3)
        }
        addView(LinearLayout(this@HomeActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
            addView(text(getString(R.string.home_recent_develops), 13f, cGround2, mediumFace).apply { letterSpacing = 0.05f })
            addView(recentCountTv, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
            addView(LinearLayout(this@HomeActivity).apply {
                gravity = Gravity.CENTER_VERTICAL; isClickable = true; Style.pressable(this)
                setOnClickListener { Haptics.tick(this); open(GalleryActivity::class.java) }
                addView(TextView(this@HomeActivity).apply {
                    text = getString(R.string.home_all_album); textSize = 12.5f; typeface = mediumFace; setTextColor(cGroundAccent)
                })
                addView(ImageView(this@HomeActivity).apply {
                    setImageDrawable(Icon(Icon.Kind.CHEVRON, cGroundAccent, 2f))
                }, LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginStart = dp(2) })
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        recentHost = FrameLayout(this@HomeActivity).apply {
            clipChildren = false
            clipToPadding = false
        }
        addView(recentHost, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    // 5. Darkroom studio 2-column grid with pre-rendered 3D physical equipment art (iOS WB* assets)
    // Automatically excludes any feature currently placed on the Home screen so Home & Workbench never duplicate.
    private fun buildStudioGrid(): View {
        studioGridHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
        rebuildStudioGrid(force = true)
        return studioGridHost
    }

    internal fun rebuildStudioGrid(force: Boolean = false) {
        if (!::studioGridHost.isInitialized) return
        val onHome = featureOrder.filterNotNull().toSet()
        val visible = WORKBENCH_ORDER.filter { it !in onHome }
        if (!force && visible == lastWorkbenchFeatures) return
        lastWorkbenchFeatures = visible

        studioGridHost.removeAllViews()
        tuneBadgeTv = null
        workbenchBookArtView = null

        studioGridHost.addView(text(getString(R.string.home_workbench), 13f, cTextSecondary, mediumFace).apply {
            letterSpacing = 0.05f; setPadding(dp(2), 0, 0, dp(10))
        })

        fun shortcut(f: Feature): View {
            val badge = when (f) {
                Feature.TUNE -> badgePill(accent = true).also { it.visibility = View.GONE; tuneBadgeTv = it }
                else -> null
            }
            val customArt: View? = when (f) {
                Feature.BOOK -> HomeBookArtView(this, artHeightDp = 42f).also { workbenchBookArtView = it }
                Feature.JOURNAL -> HomeMagazineArtView(this, artHeightDp = 42f)
                else -> null
            }
            lateinit var tileView: View
            tileView = studioTile(f.artRes, featureLabel(f), badge, customArt) { openFeature(f, tileView) }
            return tileView
        }

        val tiles = visible.map(::shortcut)
        val rows = tiles.chunked(2)
        studioRowCount = rows.size.coerceAtLeast(1)
        for ((i, pair) in rows.withIndex()) {
            studioGridHost.addView(LinearLayout(this).apply {
                clipChildren = false; clipToPadding = false
                // With no partner, the last card takes precisely the span of the pair above.
                addView(pair[0], LinearLayout.LayoutParams(0, -1, 1f))
                if (pair.size == 2) addView(pair[1], LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-1, 0, 1f).apply { if (i > 0) topMargin = dp(8) })
        }
        groundSheetGlass(studioGridHost)
        updateHomeBook()
        updateStudioBadges()
        if (::studioScroll.isInitialized) {
            studioGridHost.requestLayout()
            studioScroll.requestLayout()
        }
    }

    private fun updateStudioBadges() {
        val changesCount = if (::store.isInitialized) runCatching { Recipe.changes(store).size }.getOrDefault(0) else 0
        val tuneOn = changesCount > 0
        tuneBadgeTv?.apply {
            visibility = if (tuneOn) View.VISIBLE else View.GONE
            if (tuneOn) text = "改了 $changesCount 项"
        }
    }

    private fun studioTile(
        artRes: Int, title: String, badgeView: TextView? = null, customArt: View? = null, onClick: () -> Unit,
    ): View {
        val label = text(title, 15.5f, cTextPrimary, mediumFace).apply {
            maxLines = 1
            includeFontPadding = false
            setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val artView: View
        val artLp: FrameLayout.LayoutParams
        if (customArt != null) {
            artView = customArt
            artLp = FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL)
        } else {
            val art = ImageView(this).apply {
                setImageResource(artRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val dr = art.drawable
            val ar = if (dr != null && dr.intrinsicHeight > 0) dr.intrinsicWidth.toFloat() / dr.intrinsicHeight else 1.2f
            var hDp = kotlin.math.sqrt(2950f / ar.coerceIn(0.65f, 2.2f)).coerceIn(38f, 54f)
            val wDp = (hDp * ar).coerceAtMost(80f)
            hDp = (wDp / ar).coerceAtMost(54f)
            artView = art
            artLp = FrameLayout.LayoutParams(dp(wDp.toInt()), dp(hDp.toInt()), Gravity.START or Gravity.CENTER_VERTICAL)
        }
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(5), dp(13), dp(7))
            addView(FrameLayout(this@HomeActivity).apply {
                addView(artView, artLp)
                badgeView?.let { addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP)) }
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(label, LinearLayout.LayoutParams(-1, dp(22)).apply { topMargin = dp(1) })
        }
        return OneMoreGlass.card(this, radiusDp = 24f, tintAlpha = 0.78f, interactive = true, pullable = false).apply {
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { Haptics.tick(this); onClick() }
            addView(tile, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun buildFooterBar(): View {
        footerIconView = ImageView(this)
        footerLabelTv = TextView(this).apply {
            textSize = 12.5f; typeface = mediumFace; setTextColor(cTextSecondary)
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            addView(footerIconView, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) })
            addView(footerLabelTv, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@HomeActivity).apply {
                text = getString(R.string.home_settings_footer); textSize = 12.5f; typeface = mediumFace; setTextColor(cAccent)
            })
        }
        return OneMoreGlass.clearPill(this, radiusDp = 18f, pill = false, tintAlpha = 0.14f, pullable = true).apply {
            isClickable = true
            setOnClickListener { Haptics.tick(this); showHomeSettings() }
            addView(bar, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun groupIconBtn(kind: Icon.Kind, desc: String, onClick: () -> Unit): View = FrameLayout(this).apply {
        isClickable = true
        contentDescription = desc
        addView(ImageView(this@HomeActivity).apply { setImageDrawable(Icon(kind, cGround1, 1.8f)) },
            FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    private fun badgePill(accent: Boolean) = TextView(this).apply {
        textSize = 10.5f; typeface = boldFace
        setTextColor(if (accent) cOnAccent else cTextSecondary)
        setPadding(dp(8), dp(3), dp(8), dp(3))
        background = GradientDrawable().apply {
            setColor(if (accent) cObsidian else 0x12000000)
            cornerRadius = 999f * d
        }
    }

    internal fun text(s: String, size: Float, color: Int, face: Typeface? = null) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); face?.let { typeface = it }
    }

    // ---- Live state binding -------------------------------------------------------------------

    internal fun refreshState() {
        runCatching {
            val filmOn = store.flag(Settings.FILM_ON)
            val printOn = store.flag(Settings.PRINT_ON)
            val stocks = FilmEngine.filmStocks
            val papers = FilmEngine.papers
            val activeLab = FilmLab.active(store)
            val stockIdx = store["film"].toInt().coerceIn(0, stocks.lastIndex)
            val rawStock = stocks[stockIdx]
            val spriteKey = activeLab?.stock ?: if (filmOn) rawStock else null

            // Top status capsule
            val changesCount = Recipe.changes(store).size
            (statusDot.background as? GradientDrawable)?.setColor(if (changesCount > 0) cAccent else cGreenDot)
            statusLineTv.text = Recipe.status(this, store)

            // Hero canister
            if (spriteKey != lastCanisterKey) {
                lastCanisterKey = spriteKey
                canisterHost.removeAllViews()
                if (spriteKey != null) {
                    canisterHost.addView(ArchiveCanisterView(
                        this, spriteKey, yaw = 0f, leaderRatio = 0.40f,
                        glowColor = cAccent, glowAlpha = 0.24f, tiltDeg = -7f, castShadow = 0.7f,
                    ), FrameLayout.LayoutParams(-1, -1))
                } else {
                    canisterHost.addView(CanisterView(this).apply { stock = null; rotation = -7f },
                        FrameLayout.LayoutParams(dp(78), dp(102), Gravity.CENTER))
                }
            }

            // Hero texts
            heroIsoBadge.text = when {
                !filmOn -> "原片直出"
                activeLab != null -> "ISO ${activeLab.iso}"
                else -> "ISO ${Settings.filmIso(rawStock)}"
            }
            heroFilmTv.text = when {
                !filmOn -> "直出（无胶片）"
                activeLab != null -> if (activeLab.name.contains(activeLab.iso.toString())) activeLab.name else "${activeLab.name} ${activeLab.iso}"
                else -> rawStock.replace(Regex("""\s*\((positive|b/w|b/w,\s*positive)\)""", RegexOption.IGNORE_CASE), "")
                    .split(' ').joinToString(" ") { w -> if (w.equals("xtra", true)) "X-TRA" else w.replaceFirstChar(Char::uppercase) }
            }
            heroPaperTv.text = when {
                !filmOn -> "原片直出"
                !printOn -> "直接扫描 · 无相纸"
                else -> "相纸 · ${LookFamilies.paperName(papers[store["paper"].toInt().coerceIn(0, papers.lastIndex)])}"
            }
            val lutIdx = store[Settings.LUT].toInt()
            if (store.flag(Settings.LUT_ON) && lutIdx > 0) {
                LutLibrary.load(this)
                val lutName = runCatching { LutLibrary.name(lutIdx) }.getOrNull()
                if (!lutName.isNullOrBlank() && lutName != "无 LUT") {
                    heroLutTv.text = "LUT · $lutName"
                    heroLutTv.visibility = View.VISIBLE
                } else heroLutTv.visibility = View.GONE
            } else heroLutTv.visibility = View.GONE

            // PhotoZine book count + miniature bound book art
            updateHomeBook()

            // Studio tile badges
            updateStudioBadges()

            // Footer default start page
            val start = START_PAGES.firstOrNull { it.code == openChoice(this) } ?: START_PAGES.first()
            footerIconView.setImageDrawable(Icon(start.icon, cAccent, 1.9f))
            footerLabelTv.text = "默认打开：${getString(start.labelRes)}"
        }
    }

    private fun prettyFilmName(raw: String): String {
        val clean = raw.replace(Regex("""\s*\((positive|b/w|b/w,\s*positive)\)""", RegexOption.IGNORE_CASE), "").trim()
        if (clean.isEmpty()) return "胶片"
        if (clean == "直出") return "直出"
        if (clean.any { it.code > 127 }) return clean
        return clean.split(' ').joinToString(" ") { w ->
            when {
                w.equals("xtra", true) -> "X-TRA"
                w.equals("hp5", true) -> "HP5"
                w.equals("trix", true) -> "Tri-X"
                w.equals("tmax", true) -> "T-MAX"
                else -> w.replaceFirstChar(Char::uppercase)
            }
        }
    }

    private fun sizeEmptyRow(row: LinearLayout) {
        val tinyEdit = homeEditing != null && resources.configuration.screenHeightDp < 685
        recentEmptyCaption?.visibility = if (tinyEdit) View.GONE else View.VISIBLE
        val pad = when {
            tinyEdit -> 0
            (homeEditing != null || featureOrder.size == 4) && resources.configuration.screenHeightDp < 776 -> 6
            else -> 14
        }
        row.setPadding(dp(14), dp(pad), dp(14), dp(pad))
    }

    private fun showRecent() {
        thread(name = "home-recent") {
            val all = runCatching { Photos.list(this) }.getOrDefault(emptyList())
            latestPhotoUri = all.firstOrNull()?.uri
            val key = "${all.size}:${all.firstOrNull()?.uri}:${all.firstOrNull()?.taken}:${all.firstOrNull()?.bytes}:${all.lastOrNull()?.uri}"
            val unchanged = key == lastRecentKey && (all.isEmpty() || recentGallery != null)
            val items: List<AccordionGalleryView.Item> = if (unchanged) emptyList() else {
                all.mapIndexed { idx, p ->
                    val initAspect = if (p.width > 0 && p.height > 0) p.width.toFloat() / p.height.toFloat() else 0.75f
                    AccordionGalleryView.Item(
                        id = "${p.uri}:${p.taken}:${p.bytes}",
                        uri = p.uri,
                        filmName = prettyFilmName(Photos.filmOf(p)),
                        initialAspect = initAspect,
                        photoIndex = idx,
                    )
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val rollCap = Settings.formatSpec(store[Settings.FORMAT].toInt()).exposures
                val countInRoll = (all.size % rollCap) + 1
                heroCountTv.setTextAnimated("第 $countInRoll/$rollCap 张", animate = true)
                recentCountTv.setTextAnimated(if (all.isEmpty()) "" else "· ${all.size} 张", animate = true)
                updateHomeBook()
                if (unchanged) return@runOnUiThread
                lastRecentKey = key

                if (items.isEmpty()) {
                    recentGallery?.release()
                    recentGallery = null
                    recentHost.removeAllViews()
                    val emptyCard = OneMoreGlass.card(this, radiusDp = 24f, tintAlpha = 0.72f, interactive = true).apply {
                        isClickable = true
                        setOnClickListener { Haptics.tick(this); openRise(ImportActivity::class.java) }
                        addView(LinearLayout(this@HomeActivity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            recentEmptyRow = this
                            addView(FrameLayout(this@HomeActivity).apply {
                                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x24e3b341) }
                                addView(ImageView(this@HomeActivity).apply {
                                    setImageDrawable(Icon(Icon.Kind.IMPORT, cAccent, 1.8f))
                                }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
                            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
                            addView(LinearLayout(this@HomeActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(TextView(this@HomeActivity).apply {
                                    text = "暂无照片"; textSize = 14.5f; typeface = boldFace; setTextColor(cTextPrimary)
                                })
                                addView(TextView(this@HomeActivity).apply {
                                    recentEmptyCaption = this
                                    text = "拍摄或导入冲洗"; textSize = 12f; setTextColor(cTextTertiary)
                                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(ImageView(this@HomeActivity).apply {
                                setImageDrawable(Icon(Icon.Kind.CHEVRON, cTextTertiary, 2f))
                            }, LinearLayout.LayoutParams(dp(14), dp(14)))
                        }, FrameLayout.LayoutParams(-1, -2))
                    }
                    recentEmptyRow?.let(::sizeEmptyRow)
                    recentHost.addView(emptyCard, FrameLayout.LayoutParams(-1, -2))
                    return@runOnUiThread
                }

                // Mobile-first borderless swipeable natural-aspect AccordionGallery (auto-fits cleanly above bottom handle!)
                recentEmptyRow = null
                recentEmptyCaption = null
                val gallery = recentGallery ?: AccordionGalleryView(this).apply {
                    galleryHeightDp = 212f
                    gapDp = 10f
                    radiusDp = 16f
                    parallax = 0.5f
                    tiltDeg = 8f
                    grayscale = true
                    overlayColor = 0xff060010.toInt()
                    setLabelStyle(cTextPrimary, 0)
                    onOpenItem = { _, item ->
                        org.photoall.film.ui.PageMotion.start(
                            this@HomeActivity,
                            Intent(this@HomeActivity, ViewerActivity::class.java).putExtra(ViewerActivity.INDEX, item.photoIndex),
                        )
                    }
                }.also { created ->
                    recentGallery = created
                    recentHost.removeAllViews()
                    recentHost.addView(created, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                }
                gallery.setItems(items)
            }
        }
    }

    private fun rebuildStageBackdrop(vw: Int, vh: Int) {
        // Render at 1/2 screen resolution for sharp architectural lines & silky GPU sampling
        val bw = (vw / 2).coerceIn(360, 720)
        val bh = (vh / 2).coerceIn(640, 1440)
        val s = bw.toFloat() / max(1, vw)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (xmas) {
            Christmas.ground(c, bw.toFloat(), bh.toFloat())
            val sheet = Bitmap.createBitmap(bw / 2, bh / 2, Bitmap.Config.ARGB_8888)
            Christmas.drift(Canvas(sheet), sheet.width.toFloat(), sheet.height.toFloat())
            setStage(bmp, sheet)
            return
        }

        // 1. Clean gallery-white studio gradient (#FBFBFC -> #EFEFF3) matching liquidglass.onemorethink.dev
        p.shader = LinearGradient(
            0f, 0f, 0f, bh.toFloat(),
            intArrayOf(0xfffbfbfc.toInt(), 0xfff3f3f6.toInt(), 0xffececf1.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p)

        // 2. Soft luminous pastel color washes behind the glass controls so clear glass & card rims visibly bend color!
        val pools = arrayOf(
            floatArrayOf(0.84f, 0.08f, 0.44f, 0.44f),
            floatArrayOf(0.14f, 0.24f, 0.52f, 0.36f),
            floatArrayOf(0.82f, 0.46f, 0.48f, 0.34f),
        )
        for (i in pools.indices) {
            val col = stageHues[i % stageHues.size]
            val cx = pools[i][0] * bw
            val cy = pools[i][1] * bh
            val rad = pools[i][2] * bw
            val alpha = (pools[i][3] * 255f).roundToInt().coerceIn(0, 255)
            p.shader = RadialGradient(
                cx, cy, rad,
                intArrayOf((alpha shl 24) or (col and 0x00ffffff), col and 0x00ffffff),
                null, Shader.TileMode.CLAMP,
            )
            c.drawCircle(cx, cy, rad, p)
        }
        p.shader = null

        // 3. Delicate architectural stage grid & rivets (--rail / --node from styles.css) so clear glass refraction is unmistakable!
        val step = 28f * d * s
        val railP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x130a1428
            strokeWidth = max(1f, 0.75f * d * s)
        }
        val nodeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x260a1428
            style = Paint.Style.FILL
        }
        var x = step * 0.5f
        while (x < bw) {
            c.drawLine(x, 0f, x, bh.toFloat(), railP)
            x += step
        }
        var y = step * 0.5f
        while (y < bh) {
            c.drawLine(0f, y, bw.toFloat(), y, railP)
            y += step
        }
        val rNode = max(1.1f, 1.35f * d * s)
        var nx = step * 0.5f
        while (nx < bw) {
            var ny = step * 0.5f
            while (ny < bh) {
                c.drawCircle(nx, ny, rNode, nodeP)
                ny += step * 2f
            }
            nx += step * 2f
        }

        setStage(bmp, bmp)
    }

    private fun setStage(bmp: Bitmap, sheet: Bitmap) {
        stageBackdropBmp = bmp
        sheetBackdropBmp = sheet
        OneMoreGlass.setStageBackdrop(window.decorView, bmp)
        stageBackdropView?.invalidate()
        if (::studioSheet.isInitialized) { studioSheet.invalidate(); groundSheetGlass(studioSheet) }
    }

    /** 圣诞: the workbench lies on its own snow; its glass shows that, not the night behind it. */
    private fun groundSheetGlass(v: View) {
        if (!xmas) return
        if (v is OneMoreGlass.GlassView) v.ownStage = sheetBackdropBmp
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) groundSheetGlass(v.getChildAt(i))
    }

    internal fun invalidateGlassChildren(v: View) {
        if (v is OneMoreGlass.GlassView) v.invalidate()
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) invalidateGlassChildren(v.getChildAt(i))
        }
    }

    private fun wallpaper() {
        if (xmas) return // its own ground, not the last photo's colours
        thread(name = "home-wallpaper") {
            val p = runCatching { Photos.list(this).firstOrNull() }.getOrNull() ?: return@thread
            val src = runCatching { contentResolver.loadThumbnail(p.uri, Size(64, 64), null) }.getOrNull() ?: return@thread
            val soft = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return@thread else src
            val w = soft.width; val h = soft.height
            val px = IntArray(w * h); soft.getPixels(px, 0, w, 0, 0, w, h)
            val bins = FloatArray(12); val sumR = FloatArray(12); val sumG = FloatArray(12); val sumB = FloatArray(12)
            val hsv = FloatArray(3)
            for (c in px) {
                Color.colorToHSV(c, hsv)
                val wt = (0.15f + hsv[1]) * (0.2f + hsv[2])
                val b = ((hsv[0] / 360f) * 12f).toInt().coerceIn(0, 11)
                bins[b] += wt
                sumR[b] += Color.red(c) * wt; sumG[b] += Color.green(c) * wt; sumB[b] += Color.blue(c) * wt
            }
            val top = (0 until 12).filter { bins[it] > 0f }.sortedByDescending { bins[it] }.take(3)
            if (top.isEmpty()) return@thread
            val pastel = IntArray(3) { i ->
                val b = top[i % top.size]
                val col = Color.rgb((sumR[b] / bins[b]).toInt(), (sumG[b] / bins[b]).toInt(), (sumB[b] / bins[b]).toInt())
                Color.colorToHSV(col, hsv)
                hsv[1] = (hsv[1] * 0.62f).coerceIn(0.24f, 0.58f)
                hsv[2] = 0.98f
                Color.HSVToColor(hsv)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                stageHues = pastel
                val v = stageBackdropView
                if (v != null && v.width > 0 && v.height > 0) rebuildStageBackdrop(v.width, v.height)
            }
        }
    }

    private fun rise() {
        if (roseOnce) return
        roseOnce = true
        val ease = android.view.animation.PathInterpolator(0.22f, 1.0f, 0.36f, 1f)
        for (i in 0 until column.childCount) column.getChildAt(i).apply {
            animate().cancel()
            alpha = 0f; translationY = dp(16).toFloat()
            animate().alpha(1f).translationY(0f).setStartDelay(24L * i).setDuration(300)
                .setInterpolator(ease).start()
        }
    }

    // Tool launchers & camera transition live in HomeCameraTransition.kt;
    // Liquid Glass modal sheets (Presets & Home Settings) live in HomeSheets.kt.

    companion object {
        internal const val PREFS = "ui"
        internal const val KEY_OPEN = "home_open"
        internal const val KEY_HOME_FEATURES = "home_features_v2"
        internal val DEFAULT_FEATURES = listOf(Feature.IMPORT, Feature.JOURNAL, Feature.TETHER, Feature.RETOUCH)
        internal val WORKBENCH_ORDER = listOf(
            Feature.BOOK, Feature.JOURNAL,
            Feature.TETHER, Feature.IMPORT,
            Feature.LIGHTBOX, Feature.TUNE,
            Feature.COMPARE, Feature.FRAME,
            Feature.ROULETTE, Feature.RETOUCH,
            Feature.COLLAGE, Feature.LUT,
        )
        internal const val KEY_SHEET_HINT = "sheet_hint_seen"
        const val OPEN_HOME = 0
        const val OPEN_CAMERA = 1
        const val OPEN_ALBUM = 2
        const val OPEN_LIGHTBOX = 3
        const val OPEN_IMPORT = 4
        const val OPEN_TUNE = 6
        const val OPEN_ZINE = 8
        const val OPEN_ARCHIVE = 9

        internal data class StartPage(val code: Int, val icon: Icon.Kind, val labelRes: Int, val descRes: Int)
        internal val START_PAGES = listOf(
            StartPage(OPEN_HOME, Icon.Kind.GRID, R.string.start_page_home, R.string.start_page_home_desc),
            StartPage(OPEN_CAMERA, Icon.Kind.APERTURE, R.string.start_page_camera, R.string.start_page_camera_desc),
            StartPage(OPEN_IMPORT, Icon.Kind.IMPORT, R.string.start_page_import, R.string.start_page_import_desc),
            StartPage(OPEN_ALBUM, Icon.Kind.GRID, R.string.start_page_album, R.string.start_page_album_desc),
            StartPage(OPEN_LIGHTBOX, Icon.Kind.LIGHTBOX, R.string.start_page_lightbox, R.string.start_page_lightbox_desc),
            StartPage(OPEN_TUNE, Icon.Kind.TUNE, R.string.start_page_tune, R.string.start_page_tune_desc),
            StartPage(OPEN_ZINE, Icon.Kind.BOOKS, R.string.start_page_zine, R.string.start_page_zine_desc),
            StartPage(OPEN_ARCHIVE, Icon.Kind.BOOK, R.string.start_page_archive, R.string.start_page_archive_desc),
        )

        fun openChoice(context: Context): Int {
            val v = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_OPEN, OPEN_HOME)
            return if (START_PAGES.any { it.code == v }) v else OPEN_HOME
        }
    }
}
