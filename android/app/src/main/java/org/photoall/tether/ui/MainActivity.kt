package org.photoall.tether.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.archive.ArchiveCatalog
import org.photoall.film.archive.FilmDossierActivity
import org.photoall.film.export.ExportQueueActivity
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.ui.OneMoreGlass
import org.photoall.tether.camera.CameraHub
import org.photoall.tether.develop.DevelopQueue
import org.photoall.tether.develop.Library
import org.photoall.tether.develop.Prefs
import org.photoall.tether.engine.Recipe

/** A page that lays itself out differently in landscape. */
interface Arrangeable {
    fun arrange(wide: Boolean)
}

/**
 * Photo All Tether Shooting Studio:
 * - Landscape-first with grip auto-rotate + manual lock toggle in the top bar
 * - Top bar: camera status, orientation, Card Browser, Export Queue, Tether Album, Settings
 * - Center stage ([TetherShootStage]): clean pre-connection view, live photo stage + instant preview,
 *   single-shot toolbar, filmstrip, and bottom/side recipe dock
 */
class MainActivity : AdaptiveActivity() {
    private lateinit var stageRoot: FrameLayout
    private lateinit var stageBackdropView: ImageView
    private var stageBackdropBmp: Bitmap? = null
    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var stage: TetherShootStage

    private var arrangedWide: Boolean? = null
    private var started = false
    private var pendingEditSource: Library.Entry? = null
    private var pendingDelete: List<Library.Entry> = emptyList()
    private val shownJobs = HashSet<Long>()
    private val celebrated = HashSet<Long>()

    // Top bar views (§3)
    private lateinit var topDot: PulseDot
    private lateinit var topTitleText: TextView
    private lateinit var topBatteryIcon: BatteryView
    private lateinit var topBatteryText: TextView
    private lateinit var topStatusLine: TextView
    private lateinit var cardBtnLabel: TextView
    private lateinit var queueBtnLabel: TextView
    private lateinit var orientBtnLabel: TextView

    private val queueListener: () -> Unit = { syncTopBar(); stage.syncState(); onQueue() }
    private val libraryListener: () -> Unit = { stage.reloadAll(); syncTopBar() }
    private val hubListener: () -> Unit = { applyScreenOn(); syncTopBar(); stage.syncState() }

    /** Landscape: the screen is wider than tall. */
    val wide: Boolean get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    override fun onCreate(savedInstanceState: Bundle?) {
        org.photoall.tether.TetherRuntime.ensureInit(this)
        super.onCreate(savedInstanceState)
        Prefs.applyOrientation(this)

        stageRoot = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        stageBackdropView = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        stageRoot.addView(stageBackdropView, frameMatch())

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }

        topBar = buildTopBar()
        stage = TetherShootStage(
            activity = this,
            onConnect = { CameraHub.connect() },
            onPickLocal = { pickLocal() },
            onOpenCardBrowser = { openCardBrowserOverlay() },
            onRequestStudioEdit = { entry, mode ->
                pendingEditSource = entry
                TetherShotTools.openStudioForTetherPrint(this, entry, mode)
            },
        )

        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        stageRoot.addView(root, frameMatch())

        stageRoot.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            val w = r - l; val h = b - t
            if (w > 0 && h > 0 && (w != or_ - ol || h != ob - ot)) rebuildStageBackdrop(w, h)
        }

        arrangedWide = wide
        setContentView(stageRoot)
        padForSystemBars(root)
        handleUsb(intent)

        // Studio tether console entrance choreography (GPU-only, one-shot).
        if (savedInstanceState == null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            val ease = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
            topBar.alpha = 0f; topBar.translationY = -dp(12).toFloat()
            topBar.animate().alpha(1f).translationY(0f).setDuration(230L).setInterpolator(ease).withLayer().start()

            stage.alpha = 0f; stage.translationY = dp(16).toFloat(); stage.scaleX = 0.96f; stage.scaleY = 0.96f
            stage.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(35L).setDuration(300L).setInterpolator(ease).withLayer().start()
        }

        if (org.photoall.tether.ErrorLog.takeCrashFlag()) {
            OneMoreGlass.showAlertDialog(
                this,
                title = "上次意外退出",
                message = "诊断信息已记录，可复制报告发送给开发者排查。",
                confirmLabel = "复制报告",
                cancelLabel = "查看日志",
                onConfirm = { copy("Photo All 联机诊断", diagnosticReport()) },
                onCancel = { showErrorLog() },
            )
        }
        if (CameraHub.state == CameraHub.State.DISCONNECTED) CameraHub.findCamera()?.let { CameraHub.connect(it) }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun buildTopBar(): LinearLayout {
        topDot = PulseDot(this)
        topTitleText = label("联机模式", 16f, Ui.TEXT, bold = true).single()
        topBatteryIcon = BatteryView(this).apply { visibility = View.GONE }
        topBatteryText = label("", 11f, Ui.SUB, bold = true).apply { typeface = Ui.mono; visibility = View.GONE }
        topStatusLine = label("等待连接相机", 11f, Ui.SUB).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(4))
        }

        // Back pill
        val backPill = OneMoreGlass.clearPill(this, pill = true, tintAlpha = 0.08f, pullable = true).apply {
            addView(IconView(context, Glyph.CHEVRON_LEFT, Ui.TEXT, 17), FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
            contentDescription = "返回主页"
            setOnClickListener { Haptic.select(this); finish() }
        }
        bar.addView(backPill, LinearLayout.LayoutParams(dp(36), dp(36)))

        // Camera name + battery + status line (§3)
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            val line1 = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(topDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(5) })
                addView(topTitleText, LinearLayout.LayoutParams(-2, -2))
                addView(topBatteryIcon, LinearLayout.LayoutParams(dp(20), dp(11)).apply { marginStart = dp(8) })
                addView(topBatteryText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            }
            addView(line1)
            addView(topStatusLine, LinearLayout.LayoutParams(-1, -2))
            setOnClickListener {
                Haptic.tick(this)
                if (CameraHub.state == CameraHub.State.CONNECTED) CameraInfoSheet.show(this@MainActivity)
                else CameraHub.connect()
            }
        }
        bar.addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f))

        fun topChip(glyph: Glyph, text: String, onClick: () -> Unit): TextView {
            val tv = label(text, 11.5f, Ui.TEXT, bold = true).single()
            val pill = OneMoreGlass.clearPill(this, pill = true, tintAlpha = 0.08f, pullable = false).apply {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(dp(9), 0, dp(10), 0)
                    addView(IconView(context, glyph, Ui.TEXT, 14), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(4) })
                    addView(tv)
                }
                addView(row, FrameLayout.LayoutParams(-2, dp(32), Gravity.CENTER))
                setOnClickListener { Haptic.tick(this); onClick() }
            }
            bar.addView(pill, LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(6) })
            return tv
        }

        // Manual orientation / grip auto-rotate toggle (贯穿全程)
        orientBtnLabel = topChip(Glyph.ROTATE, "横") { cycleOrientation() }

        // Card Browser (§9)
        cardBtnLabel = topChip(Glyph.SDCARD, "存储卡") { openCardBrowserOverlay() }

        // Unified Export Queue (§11)
        queueBtnLabel = topChip(Glyph.BOLT, "队列") {
            org.photoall.film.ui.PageMotion.start(this, Intent(this, ExportQueueActivity::class.java))
        }

        // Tether Album shortcut (§11)
        val albumPill = OneMoreGlass.clearPill(this, pill = true, tintAlpha = 0.08f, pullable = false).apply {
            addView(IconView(context, Glyph.PHOTO_STACK, Ui.TEXT, 16), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            contentDescription = "联机相册"
            setOnClickListener { Haptic.select(this); GalleryActivity.openTether(this@MainActivity) }
        }
        bar.addView(albumPill, LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(6) })

        // Settings overlay
        val gearPill = OneMoreGlass.clearPill(this, pill = true, tintAlpha = 0.08f, pullable = false).apply {
            addView(IconView(context, Glyph.GEAR, Ui.TEXT, 16), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            contentDescription = "设置"
            setOnClickListener { Haptic.select(this); openSettingsOverlay() }
        }
        bar.addView(gearPill, LinearLayout.LayoutParams(dp(34), dp(32)))

        return bar
    }

    private fun cycleOrientation() {
        // Cycles: Landscape-auto -> Portrait -> 4-way Auto -> Landscape-locked
        val curOrient = Prefs.orientation(this)
        val curAuto = Prefs.gripAutoRotate(this)
        when {
            curOrient == 2 && curAuto -> {
                Prefs.setGripAutoRotate(this, false)
                Hud.show(this, Glyph.ROTATE, "锁定横屏")
            }
            curOrient == 2 && !curAuto -> {
                Prefs.setOrientation(this, 1)
                Prefs.setGripAutoRotate(this, false)
                Hud.show(this, Glyph.ROTATE, "锁定竖屏")
            }
            curOrient == 1 -> {
                Prefs.setOrientation(this, 0)
                Prefs.setGripAutoRotate(this, true)
                Hud.show(this, Glyph.ROTATE, "自动握持旋转")
            }
            else -> {
                Prefs.setOrientation(this, 2)
                Prefs.setGripAutoRotate(this, true)
                Hud.show(this, Glyph.ROTATE, "横屏为主（自动翻转）")
            }
        }
        Prefs.applyOrientation(this)
        syncTopBar()
    }

    private fun syncTopBar() {
        val st = CameraHub.state
        val connected = st == CameraHub.State.CONNECTED
        val pending = DevelopQueue.pendingCount
        val failed = DevelopQueue.failedCount

        topDot.color = when (st) {
            CameraHub.State.CONNECTED -> Ui.GREEN
            CameraHub.State.CONNECTING, CameraHub.State.WAITING_PERMISSION -> Ui.ACCENT
            CameraHub.State.ERROR -> Ui.RED
            else -> Ui.DIM
        }
        topDot.live = connected || st == CameraHub.State.CONNECTING

        topTitleText.text = if (connected) {
            CameraHub.device?.model?.takeIf { it.isNotEmpty() } ?: "联机相机"
        } else {
            "联机模式"
        }

        val batt = CameraHub.settings.battery
        topBatteryIcon.level = batt
        topBatteryIcon.visibility = if (connected && batt != null) View.VISIBLE else View.GONE
        topBatteryText.text = batt?.let { "$it%" } ?: ""
        topBatteryText.visibility = topBatteryIcon.visibility

        topStatusLine.text = when {
            connected && CameraHub.isReadOnlyCardMode -> "只看存储卡"
            connected && pending > 0 -> "冲洗中 $pending 张"
            connected && !Prefs.tether(this) -> "自动冲洗已关"
            connected -> "已连接"
            st == CameraHub.State.CONNECTING -> "连接中…"
            st == CameraHub.State.WAITING_PERMISSION -> "等待 USB 权限"
            st == CameraHub.State.ERROR -> "连接失败"
            CameraHub.disconnectedUnexpectedly -> "相机已断开"
            else -> "未连接"
        }

        // Card count & Queue count
        val cardN = CameraHub.items.size
        cardBtnLabel.text = if (connected && cardN > 0) "卡 $cardN" else "存储卡"
        queueBtnLabel.text = when {
            pending > 0 -> "队列 $pending"
            failed > 0 -> "失败 $failed"
            else -> "队列"
        }
        orientBtnLabel.text = when {
            Prefs.orientation(this) == 1 -> "竖"
            Prefs.orientation(this) == 2 && !Prefs.gripAutoRotate(this) -> "锁横"
            Prefs.orientation(this) == 2 -> "横"
            else -> "自动"
        }
    }

    private fun openCardBrowserOverlay() {
        val page = CameraPage(this)
        openFullSheet("相机存储卡", page)
    }

    private fun openSettingsOverlay() {
        val page = SettingsPage(this)
        openFullSheet("联机设置", page)
    }

    private fun openFullSheet(title: String, bodyView: View) {
        lateinit var scrim: FrameLayout
        fun dismiss() {
            scrim.animate().alpha(0f).setDuration(180).withEndAction {
                removeOverlay(scrim)
                syncTopBar()
                stage.syncState()
            }.start()
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ui.BG, dp(22).toFloat(), 1, Ui.GLASS_RIM)
            isClickable = true
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(12), dp(8))
                addView(label(title, Ui.TITLE3, Ui.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconButton(Glyph.CLOSE, Ui.SUB, 36, description = "关闭") { dismiss() })
            }
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(bodyView, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        // Edge swipe-back on fullscreen overlay sheet (贯穿全程)
        attachSwipeBack(sheet) { dismiss() }
        scrim = FrameLayout(this).apply {
            setBackgroundColor(0x550B0B0C)
            alpha = 0f
            isClickable = true
            setOnClickListener { dismiss() }
            val pad = dp(if (wide) 14 else 8)
            addView(sheet, FrameLayout.LayoutParams(-1, -1).apply { setMargins(pad, pad, pad, pad) })
        }
        pushOverlay(scrim) { dismiss(); true }
        scrim.animate().alpha(1f).setDuration(190).start()
    }

    private fun rebuildStageBackdrop(w: Int, h: Int) {
        val d = resources.displayMetrics.density
        val bmp = OneMoreGlass.renderGalleryStage(w, h, d, intArrayOf(0xFFFFD6A5.toInt(), 0xFFBAE6FD.toInt(), 0xFFE9D5FF.toInt()))
        val old = stageBackdropBmp
        stageBackdropBmp = bmp
        stageBackdropView.setImageBitmap(bmp)
        OneMoreGlass.setStageBackdrop(window.decorView, bmp)
        invalidateGlassChildren(stageRoot)
        if (old != null && old !== bmp) old.recycle()
    }

    private fun invalidateGlassChildren(v: View) {
        if (v is OneMoreGlass.GlassView) v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) invalidateGlassChildren(v.getChildAt(i))
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (arrangedWide != wide) {
            arrangedWide = wide
            stage.arrange(wide)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsb(intent)
    }

    override fun onResume() {
        super.onResume()
        Ui.light = true
        Prefs.applyOrientation(this)
        // §12: Returning from background automatically catches up any shots missed while backgrounded
        CameraHub.catchUpOnResume()
        stage.reloadAll()
        syncTopBar()
        if (pendingTab >= 0) { showTab(pendingTab); pendingTab = -1 }
    }

    override fun onStart() {
        super.onStart()
        DevelopQueue.addListener(queueListener)
        Library.addListener(libraryListener)
        CameraHub.addListener(hubListener)
        started = true
        DevelopQueue.jobs.filter { it.finished }.forEach { shownJobs += it.id; celebrated += it.id }
        applyScreenOn()
        syncTopBar()
        stage.syncState()
    }

    override fun onStop() {
        DevelopQueue.removeListener(queueListener)
        Library.removeListener(libraryListener)
        CameraHub.removeListener(hubListener)
        started = false
        super.onStop()
    }

    override fun onDestroy() {
        OneMoreGlass.clearStageBackdrop(window.decorView)
        stage.onDestroy()
        stageBackdropBmp?.recycle()
        stageBackdropBmp = null
        super.onDestroy()
    }

    private fun handleUsb(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            CameraHub.deviceOf(intent)?.let { CameraHub.connect(it) }
        }
    }

    /** Backwards-compatible router for inner pages (`CameraPage`, `SettingsPage`, `ImmersiveActivity`). */
    fun showTab(i: Int) {
        when (i) {
            0 -> openCardBrowserOverlay()
            1 -> GalleryActivity.openTether(this)
            2 -> {} // Already on unified shooting & recipe stage
            3 -> openSettingsOverlay()
        }
    }

    fun applyScreenOn() {
        val on = Prefs.keepScreenOn(this) && CameraHub.state == CameraHub.State.CONNECTED
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun onQueue() {
        if (!started) return
        val done = DevelopQueue.jobs.filter { it.develop && it.status == DevelopQueue.Status.DONE && it.id !in celebrated }
        if (done.isNotEmpty()) {
            done.forEach { celebrated += it.id }
            Haptic.success(root)
        }
        if (!Prefs.autoImmersive(this) || ImmersiveActivity.showing) return
        val auto = DevelopQueue.jobs.filter { it.auto && it.status == DevelopQueue.Status.DONE && it.id !in shownJobs }
        if (auto.isEmpty()) return
        auto.forEach { shownJobs += it.id }
        ImmersiveActivity.open(this)
    }

    fun confirmDelete(sender: android.content.IntentSender, entries: List<Library.Entry>) {
        pendingDelete = entries
        @Suppress("DEPRECATION")
        startIntentSenderForResult(sender, REQUEST_DELETE, null, 0, 0, 0)
    }

    fun pickLocal() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/octet-stream"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_PICK)
    }

    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_DELETE -> {
                if (resultCode == RESULT_OK) {
                    Library.forget(this, pendingDelete)
                    Hud.show(this, Glyph.TRASH, "已删除")
                }
                pendingDelete = emptyList()
            }
            TetherShotTools.REQ_STUDIO_EDIT, TetherShotTools.REQ_STUDIO_FRAME -> {
                val savedUri = data?.data
                val src = pendingEditSource
                pendingEditSource = null
                if (resultCode == RESULT_OK && savedUri != null) {
                    val framed = requestCode == TetherShotTools.REQ_STUDIO_FRAME
                    val baseName = (src?.name ?: "Tether").substringBeforeLast('.')
                    Library.registerExternalPrint(
                        this, savedUri, baseName + (if (framed) "_frame.jpg" else "_edit.jpg"), src, isFramed = framed,
                        noteSuffix = if (framed) "\n边框\t装裱\t已存回联机相册" else "\n修图\t微调\t已存回联机相册",
                    )
                    Hud.show(this, Glyph.CHECK, "已存回联机相册", Ui.ACCENT)
                    stage.reloadAll(jumpToLatest = true)
                }
            }
            TetherShotTools.REQ_DOSSIER -> {
                if (resultCode == FilmDossierActivity.RESULT_LOADED && data != null) {
                    val did = data.getStringExtra(FilmDossierActivity.EXTRA_DOSSIER_ID) ?: return
                    ArchiveCatalog.ensureLabelsRegistered()
                    val dossier = ArchiveCatalog.findById(did) ?: return
                    val cur = Recipe.load(this)
                    val next = cur.copy(
                        film = dossier.baseStockIndex.coerceAtLeast(0),
                        filmOn = true,
                        printOn = !dossier.isSlide,
                    )
                    Recipe.save(this, next)
                    Hud.show(this, Glyph.FILM, "已切换 · ${dossier.displayName}", Ui.ACCENT)
                    stage.syncState()
                }
            }
            REQUEST_PICK -> {
                if (resultCode != RESULT_OK || data == null) return
                val uris = buildList {
                    data.clipData?.let { c -> for (i in 0 until c.itemCount) add(c.getItemAt(i).uri) }
                    if (isEmpty()) data.data?.let { add(it) }
                }
                var added = 0
                var refused = 0
                for (uri in uris) {
                    val name = displayName(uri) ?: continue
                    val ext = name.substringAfterLast('.', "").uppercase()
                    if (ext !in org.photoall.tether.ptp.ObjectInfo.RAW_EXTENSIONS && ext !in setOf("JPG", "JPEG", "HIF", "HEIC", "HEIF")) {
                        refused++; continue
                    }
                    DevelopQueue.addLocal(this, uri, name)
                    added++
                }
                if (added > 0) {
                    Hud.show(this, Glyph.WAND, "$added 张冲洗中")
                    stage.syncState()
                } else if (refused > 0) {
                    Hud.show(this, Glyph.CLOSE, "格式不支持", Ui.RED)
                }
            }
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        private const val REQUEST_PICK = 11
        private const val REQUEST_DELETE = 12
        @Volatile var pendingTab = -1
    }
}
