package studio.photoall.folio

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.*
import android.view.animation.PathInterpolator
import android.widget.*
import org.photoall.film.collage.Glassy
import org.photoall.film.collage.Glassy.dp
import org.photoall.film.collage.Glassy.lp
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Space
import org.photoall.film.ui.Style
import studio.photoall.letter.LetterEngine
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*

class FolioActivity : Activity(), FolioWorkspace.Host {
    private lateinit var work: FolioWorkspace
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        work = FolioWorkspace(this, this)
        setContentView(work)
        window.decorView.setBackgroundColor(Color.rgb(245, 246, 250))
        window.decorView.post {
            if (Build.VERSION.SDK_INT >= 30) {
                val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(flags, flags)
            }
        }
        work.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30) {
                val a = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                work.setSystemInsets(a.left, a.top, a.right, a.bottom)
            } else {
                @Suppress("DEPRECATION")
                work.setSystemInsets(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            }
            i
        }
        work.requestApplyInsets()
        if (state != null) work.restore(state.getString("book"), state.getBoolean("shelf"))
        else intent?.clipData?.takeIf { intent.action == Intent.ACTION_SEND_MULTIPLE }?.let { cd ->
            work.beginAuto(); work.receive(1, List(cd.itemCount) { cd.getItemAt(it).uri }.filterNotNull())
        }
    }

    override fun pick(request: Int, archive: Boolean, multiple: Boolean) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (archive) "*/*" else "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, request + 110)
    }

    override fun share(file: File, type: String) {
        val uri = FolioFiles.uri(this, file)
        val out = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            .apply { clipData = ClipData.newUri(contentResolver, file.name, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        startActivity(Intent.createChooser(out, null))
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK || data == null) return
        val sources = data.clipData?.let { cd -> List(min(200, cd.itemCount)) { cd.getItemAt(it).uri }.filterNotNull() } ?: listOfNotNull(data.data)
        work.receive(request - 110, sources.distinct())
    }

    @Deprecated("framework back")
    override fun onBackPressed() { if (!work.back()) super.onBackPressed() }
    override fun onSaveInstanceState(state: Bundle) { super.onSaveInstanceState(state); work.remember(state) }
    override fun onDestroy() { work.dispose(); super.onDestroy() }
}

class FolioWorkspace(context: Context, private val host: Host) : FrameLayout(context) {
    interface Host {
        fun pick(request: Int, archive: Boolean = false, multiple: Boolean = false)
        fun share(file: File, type: String)
        fun closeHost() {}
    }

    internal val store = BookStore.of(context)
    internal val worker = Executors.newSingleThreadExecutor()
    private val portraitLock = Any()
    private val portraitQueue = ArrayDeque<Pair<Int, () -> Unit>>()
    private var portraitRunning = false
    @Volatile private var renderGen = 0
    private val portraitWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "Folio-BookPortrait").apply { isDaemon = true } }
    private val portraitSession = BookPortrait.Session()

    private fun enqueuePortrait(gen: Int, front: Boolean = false, task: () -> Unit) {
        synchronized(portraitLock) {
            if (gen != renderGen || disposed) return
            if (front) portraitQueue.addFirst(gen to task) else portraitQueue.addLast(gen to task)
            if (portraitRunning) return
            portraitRunning = true
        }
        portraitWorker.execute {
            while (!disposed) {
                val next = synchronized(portraitLock) {
                    while (portraitQueue.isNotEmpty() && portraitQueue.first().first != renderGen) {
                        portraitQueue.removeFirst()
                    }
                    if (portraitQueue.isEmpty()) { portraitRunning = false; null }
                    else portraitQueue.removeFirst()
                } ?: break
                if (next.first == renderGen && !disposed) runCatching { next.second() }
            }
        }
    }
    @Volatile private var flatFallback = false
    @Volatile private var disposed = false

    internal val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private var filter: String? = null
    private var studio: AndroidBookStudio? = null
    private var place = "home"
    private var playedHomeEntrance = false
    private var featured = FolioCatalog.items.first()
    private var pendingAuto = false
    private var pendingEdition: FolioEdition? = null
    private var source: List<BookPhoto> = emptyList()
    private var candidate: FolioAuto.Draft? = null
    private var templateModel: SavedTemplate? = null
    private var planVersion = 0
    private var busy: ProgressDialogCompat? = null
    private var sysL = 0; private var sysT = 0; private var sysR = 0; private var sysB = 0

    // Gallery-white Liquid Glass ambient backdrop (matches HomeActivity & original ZineActivity)
    private var ambientHues: IntArray = intArrayOf(0xffe9dec9.toInt(), 0xffc7dce4.toInt(), 0xffe4e6ee.toInt())
    private var stageBmp: Bitmap? = null
    private val stagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val stageDst = Rect()
    private val ease = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    internal val paper = Color.rgb(245, 246, 250)
    internal val ink = Color.rgb(18, 22, 30)
    internal val dim = Color.rgb(104, 110, 122)
    internal val obsidian = 0xff14171f.toInt()

    internal fun dp(x: Int) = (x * resources.displayMetrics.density + .5f).toInt()
    internal fun dpf(x: Float) = x * resources.displayMetrics.density
    internal fun title(s: String, sp: Int = 16, bold: Boolean = false) = TextView(context).apply {
        text = s; textSize = sp.toFloat(); setTextColor(ink)
        typeface = if (bold) Glassy.bold else Glassy.regular
    }
    internal fun box(c: Int, r: Int = 12, stroke: Int? = null) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(r).toFloat(); stroke?.let { setStroke(dp(1), it) }
    }
    internal fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(if (w < 0) w else dp(w), if (h < 0) h else dp(h))
    internal fun row() = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
    internal fun col() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    internal fun section(s: String) = title(s, 13, true).apply { setTextColor(dim); setPadding(dp(2), dp(8), dp(2), dp(6)) }
    internal fun toast(s: String) { Toast.makeText(context, s, Toast.LENGTH_SHORT).show() }
    internal fun requestPhotos(request: Int, multiple: Boolean) = host.pick(request, multiple = multiple)
    internal fun showShare(file: File, type: String) = host.share(file, type)

    init {
        LetterEngine.init(context)
        clipChildren = false; clipToPadding = false
        setBackgroundColor(paper); setWillNotDraw(false)
        addView(root, LayoutParams(-1, -1))
        home()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) rebuildGalleryStage(w, h)
    }

    private fun rebuildGalleryStage(w: Int, h: Int) {
        val bmp = OneMoreGlass.renderGalleryStage(w, h, resources.displayMetrics.density, ambientHues)
        stageBmp = bmp
        OneMoreGlass.setStageBackdrop(this, bmp)
        invalidate()
    }

    private fun updateAmbientFrom(book: PhotoBook) {
        val c0 = book.coverPaper
        val c1 = book.edition?.colors?.getOrElse(2) { book.coverInk } ?: book.style.paper
        val hsv = FloatArray(3)
        fun pastel(argb: Int): Int {
            Color.colorToHSV(argb, hsv)
            hsv[1] = (hsv[1] * 0.48f).coerceIn(0.14f, 0.36f)
            hsv[2] = 0.97f
            return Color.HSVToColor(hsv)
        }
        ambientHues = intArrayOf(pastel(c0), pastel(c1), 0xffe6eaf2.toInt())
        if (width > 0 && height > 0) rebuildGalleryStage(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        if (place == "reader") return
        val bmp = stageBmp
        if (bmp != null && !bmp.isRecycled) {
            stageDst.set(0, 0, width, height)
            canvas.drawBitmap(bmp, null, stageDst, stagePaint)
        } else {
            canvas.drawColor(paper)
        }
    }

    fun setSystemInsets(l: Int, t: Int, r: Int, b: Int) {
        sysL = l; sysT = t; sysR = r; sysB = b
        applyCurrentInsets()
    }

    private fun applyCurrentInsets() {
        if (place == "reader") {
            root.setPadding(0, 0, 0, 0)
            studio?.applySystemInsets(sysL, sysT, sysR, sysB)
        } else {
            root.setPadding(sysL, sysT, sysR, sysB)
        }
    }

    private fun navigate(where: String) {
        val changed = place != where
        renderGen++
        synchronized(portraitLock) { portraitQueue.clear() }
        if (changed && where != "reader") { studio?.close(); studio = null }
        place = where; root.removeAllViews(); applyCurrentInsets()
        if (changed) {
            root.alpha = 0f; root.translationY = dp(10).toFloat()
            root.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(ease).start()
        }
        invalidate()
    }

    // --- Real GLES 3.0 PBR 3D Standing Book View (Zero flat CSS cards!) ------------------------

    private inner class BookModelView(
        private val book: PhotoBook,
        private val centered: Boolean = false,
        private val aspectH: Float = 1f / BookArt.RATIO,
    ) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        private var bmp: Bitmap? = null
        private var askedW = 0

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val hMode = MeasureSpec.getMode(hSpec)
            val hSize = MeasureSpec.getSize(hSpec)
            val h = if (hMode == MeasureSpec.EXACTLY) hSize else (w * aspectH).roundToInt()
            val finalW = if (MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY) w else (h / aspectH).roundToInt()
            setMeasuredDimension(finalW.coerceAtLeast(1), h.coerceAtLeast(1))
        }

        private fun requestPortrait(renderW: Int) {
            if (askedW == renderW || disposed || portraitWorker.isShutdown) return
            askedW = renderW
            val snap = book
            val c = centered
            val gen = renderGen
            enqueuePortrait(gen, front = c) {
                if (disposed || gen != renderGen) return@enqueuePortrait
                val res = if (!flatFallback) {
                    runCatching { portraitSession.getOrRender(context, snap, store, renderW, c) }
                } else Result.failure(IllegalStateException("flat"))
                val out = res.getOrElse { err ->
                    if (!flatFallback) {
                        flatFallback = true
                        android.util.Log.w("BookPortrait", "3D fallback", err)
                        post { toast("立体书本渲染暂不可用，已切换平面封面") }
                    }
                    runCatching { BookArt(snap) { id, e -> store.image(id, e) }.render(0, renderW) }.getOrNull()
                }
                if (out != null && !disposed && gen == renderGen) {
                    post {
                        if (askedW == renderW && !disposed && gen == renderGen) {
                            val first = bmp == null
                            bmp = out
                            if (first) {
                                alpha = 0f; scaleX = 0.96f; scaleY = 0.96f
                                invalidate()
                                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(ease).start()
                            } else {
                                invalidate()
                            }
                        }
                    }
                }
            }
        }

        override fun onDraw(c: Canvas) {
            val targetW = ((min(width, (height / aspectH).roundToInt()) + 63) / 64 * 64).coerceIn(384, 896)
            var b = bmp?.takeIf { !it.isRecycled }
            if (b == null && !flatFallback) {
                b = BookPortrait.cachedInMemory(book, targetW, centered)?.also { bmp = it }
            }
            if (b != null) {
                val scale = min(width.toFloat() / b.width, height.toFloat() / b.height)
                val dw = b.width * scale; val dh = b.height * scale
                val dx = (width - dw) * 0.5f; val dy = (height - dh) * 0.5f
                dst.set(dx, dy, dx + dw, dy + dh)
                c.drawBitmap(b, null, dst, p)
            } else {
                requestPortrait(targetW)
            }
        }
    }

    /** Whisper-subtle gallery shelf ledge beneath each pair of 3D standing books. */
    private fun shelfLedge(): View = View(context).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x1812161e, 0x0612161e, 0x00000000),
        ).apply { cornerRadius = dpf(4f) }
    }

    private fun backGlassKey(desc: String = "返回", action: () -> Unit): View =
        OneMoreGlass.clearPill(context, pill = true, tintAlpha = 0.08f, pullable = true).apply {
            isClickable = true; contentDescription = desc
            setOnClickListener { Haptics.tick(this); action() }
            addView(ImageView(context).apply { setImageDrawable(Icon(Icon.Kind.BACK, ink, 1.9f)) },
                LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }

    private fun groupGlassPill(vararg items: Pair<String, () -> Unit>): View =
        OneMoreGlass.clearPill(context, pill = true, tintAlpha = 0.08f, pullable = true).apply {
            addView(Glassy.row(context) {
                gravity = Gravity.CENTER_VERTICAL
                items.forEachIndexed { idx, (label, act) ->
                    if (idx > 0) {
                        addView(View(context).apply { setBackgroundColor(0x1c0a1428) }, LinearLayout.LayoutParams(dp(1).coerceAtLeast(1), dp(18)))
                    }
                    addView(Glassy.text(context, label, 13.5f, ink, Glassy.semibold).apply {
                        gravity = Gravity.CENTER; isClickable = true; contentDescription = label
                        setPadding(dp(13), 0, dp(13), 0)
                        setOnClickListener { Haptics.tick(this); act() }
                    }, LinearLayout.LayoutParams(-2, -1))
                }
            }, LayoutParams(-2, -1))
        }

    private fun splitActionCta(labelText: String, icon: Icon.Kind = Icon.Kind.BOOK, onClick: () -> Unit): View {
        val tv = Glassy.text(context, labelText, 15f, Color.WHITE, Glassy.bold).apply { gravity = Gravity.CENTER }
        val drop = FrameLayout(context).apply {
            addView(ImageView(context).apply { setImageDrawable(Icon(icon, Color.WHITE, 1.9f)) },
                LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        return OneMoreGlass.actionButton(context, obsidian, pullable = false).apply {
            isClickable = true; contentDescription = labelText
            bodyChild = tv; dropletChild = drop
            addView(tv, LayoutParams(-2, -2, Gravity.CENTER))
            addView(drop, LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
            setOnClickListener {
                Haptics.confirm(this)
                mergeDroplet()
                postDelayed({ onClick(); resetDroplet() }, 140L)
            }
        }
    }

    private fun bookCell3D(
        b: PhotoBook,
        name: String,
        subtitle: String?,
        choose: () -> Unit,
        more: ((View) -> Unit)? = null,
    ): View {
        val col = col().apply {
            isClickable = true; isFocusable = true; contentDescription = name
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); choose() }
            if (more != null) setOnLongClickListener { Haptics.tick(this); more(this); true }
        }
        col.addView(BookModelView(b, centered = false), LinearLayout.LayoutParams(-1, -2))
        val info = row().apply { setPadding(dp(4), dp(8), dp(2), 0); gravity = Gravity.CENTER_VERTICAL }
        val stack = col()
        stack.addView(Glassy.text(context, name, 15f, ink, Glassy.semibold).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        if (!subtitle.isNullOrBlank()) {
            stack.addView(Glassy.text(context, subtitle, 12f, dim, Glassy.regular).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
        }
        info.addView(stack, LinearLayout.LayoutParams(0, -2, 1f))
        if (more != null) {
            info.addView(Glassy.text(context, "···", 15f, dim, Glassy.bold).apply {
                gravity = Gravity.CENTER; contentDescription = "更多操作：$name"
                background = FolioUi.fill(context, 999f, 0x0c0a1428)
                Style.pressable(this)
                setOnClickListener { Haptics.tick(this); more(this) }
            }, lp(30, 30))
        }
        col.addView(info, lp(-1, -2))
        return col
    }

    /** Clean frosted glass panel without dark rectangular corner shadow bleed. */
    private fun frostedBox(radiusDp: Float = 22f, tint: Int = 0xe4f9fafc.toInt()): FrameLayout = FrameLayout(context).apply {
        background = FolioUi.glass(context, tint, radiusDp)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dpf(radiusDp)) }
        }
    }

    /** Compact editorial palette swatch dots for a book edition. */
    private fun paletteDots(colors: IntArray): View = row().apply {
        colors.distinct().take(3).forEachIndexed { idx, argb ->
            addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(argb)
                    setStroke(dp(1).coerceAtLeast(1), 0x26000000)
                }
            }, lp(10, 10).apply { if (idx > 0) marginStart = dp(4) })
        }
    }

    /** Async live miniature inner-page card for the Draft screen's interior rhythm preview. */
    private inner class InnerPageThumbView(
        private val book: PhotoBook,
        private val pageIndex: Int,
    ) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dpf(0.8f); color = 0x1a0a1428
        }
        private val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = book.style.paper }
        private val dst = RectF()
        private var bmp: Bitmap? = null
        private var requested = false

        override fun onDraw(c: Canvas) {
            val r = dpf(6f)
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            val b = bmp?.takeIf { !it.isRecycled }
            if (b != null) {
                c.drawBitmap(b, null, dst, p)
            } else {
                c.drawRoundRect(dst, r, r, bgP)
                if (!requested && !disposed && width > 0) {
                    requested = true
                    val gen = renderGen
                    val snap = book
                    val idx = pageIndex
                    val targetW = (width.coerceIn(140, 260))
                    worker.execute {
                        if (disposed || gen != renderGen) return@execute
                        val out = runCatching { BookArt(snap) { id, e -> store.image(id, e) }.render(idx, targetW) }.getOrNull()
                        if (out != null && !disposed && gen == renderGen) {
                            post {
                                if (!disposed && gen == renderGen) {
                                    bmp = out; alpha = 0f; invalidate()
                                    animate().alpha(1f).setDuration(200).setInterpolator(ease).start()
                                }
                            }
                        }
                    }
                }
            }
            c.drawRoundRect(dst, r, r, borderP)
        }
    }

    // --- 1. HOME: Open-Air 3D Editorial Hero & Curated 3D Template Shelf -----------------------

    private fun home() {
        navigate("home")
        val featBook = featured.specimen()
        updateAmbientFrom(featBook)

        // Floating Liquid Glass Top Header
        val header = FrameLayout(context).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(backGlassKey("返回主页") { host.closeHost() }, LayoutParams(dp(44), dp(44), Gravity.START or Gravity.CENTER_VERTICAL))
            val brand = col().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = "Folio"; textSize = 24f; typeface = Typeface.create(FolioCatalog.serif, Typeface.BOLD)
                    setTextColor(ink); includeFontPadding = false
                })
            }
            addView(brand, LayoutParams(-2, dp(44), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(56) })
            val shelfLabel = if (store.books.isEmpty()) "我的书架" else "书架 · ${store.books.size}"
            addView(
                groupGlassPill("自动成册" to { beginAuto() }, shelfLabel to { shelf() }),
                LayoutParams(-2, dp(44), Gravity.END or Gravity.CENTER_VERTICAL),
            )
        }
        root.addView(header)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false; clipChildren = true; clipToPadding = true
            clipToOutline = true; outlineProvider = ViewOutlineProvider.BOUNDS
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(14))
        }
        val body = col().apply { clipChildren = true; setPadding(dp(16), dp(8), dp(16), dp(32)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Open-Air Split 3D Editorial Hero (stands directly on the luminous gallery stage — zero dark corners!)
        val starred = featured.id in stars()
        val secLabel = FolioCatalog.sections[featured.section] ?: "精选"
        val heroRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(6), dp(2), dp(4))
        }
        val heroBookW = dp(146)
        val heroBookH = (heroBookW / BookArt.RATIO).roundToInt()
        val heroBookView = BookModelView(featBook, centered = true).apply {
            contentDescription = "精选立体书本：${featured.title}"
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); draftScreen(false, featured) }
        }
        heroRow.addView(heroBookView, LinearLayout.LayoutParams(heroBookW, heroBookH))

        val heroMeta = col().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        val badgeRow = row()
        badgeRow.addView(Glassy.text(context, "精选 · No.${"%02d".format(featured.number)}", 11f, dim, Glassy.semibold).apply {
            background = FolioUi.fill(context, 999f, 0x1014171f)
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }, lp(-2, -2))
        badgeRow.addView(View(context), LinearLayout.LayoutParams(0, dp(1), 1f))
        val starBtn = Glassy.text(context, if (starred) "★" else "☆", 16f, if (starred) 0xffd97706.toInt() else ink, Glassy.bold).apply {
            gravity = Gravity.CENTER; isClickable = true
            contentDescription = if (starred) "取消收藏" else "收藏模板"
            background = FolioUi.glass(context, 0xdcffffff.toInt(), 17f)
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); toggleStar(featured.id); home() }
        }
        badgeRow.addView(starBtn, lp(34, 34))
        heroMeta.addView(badgeRow, lp(-1, -2))

        heroMeta.addView(TextView(context).apply {
            text = featured.title; textSize = 24f; typeface = Typeface.create(FolioCatalog.serif, Typeface.BOLD)
            setTextColor(ink); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, 0)
        }, lp(-1, -2))

        val specRow = row().apply { setPadding(0, dp(5), 0, dp(14)) }
        specRow.addView(Glassy.text(context, "$secLabel · ${featured.binding.title}", 12.5f, dim, Glassy.regular),
            lp(-2, -2).apply { marginEnd = dp(8) })
        specRow.addView(paletteDots(intArrayOf(featured.cover, featured.paper, featured.ink)), lp(-2, -2))
        heroMeta.addView(specRow, lp(-1, -2))

        val ctaRow = row()
        ctaRow.addView(FolioGlass.pillBtn(context, "翻看样书", true, heightDp = 38f) { draftScreen(false, featured) }.apply {
            textSize = 13f
        }, LinearLayout.LayoutParams(0, dp(38), 1.05f).apply { marginEnd = dp(8) })
        ctaRow.addView(FolioGlass.pillBtn(context, "选图成册", false, heightDp = 38f) {
            pendingAuto = false; pendingEdition = featured; templateModel = null; host.pick(1, multiple = true)
        }.apply { textSize = 13f }, LinearLayout.LayoutParams(0, dp(38), 1f))
        heroMeta.addView(ctaRow, lp(-1, -2))

        heroRow.addView(heroMeta, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(heroRow, lp(-1, -2))
        body.addView(shelfLedge(), lp(-1, 5).apply { topMargin = dp(4); bottomMargin = dp(18) })

        // Section Title + Count
        val sets = FolioCatalog.items.filter { filter == null || if (filter == "star") it.id in stars() else it.section == filter }
        val secHead = row().apply { setPadding(dp(2), 0, dp(2), dp(10)) }
        secHead.addView(Glassy.text(context, "精选版式书库", 18f, ink, Glassy.bold), LinearLayout.LayoutParams(0, -2, 1f))
        secHead.addView(Glassy.text(context, "${sets.size} 套", 12.5f, dim, Glassy.semibold))
        body.addView(secHead, lp(-1, -2))

        // Category Filter Rail
        val filterScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            clipChildren = false; clipToPadding = false
        }
        val filterRow = row().apply { setPadding(0, dp(2), 0, dp(6)) }
        for ((key, label) in listOf("" to "全部", "star" to "收藏") + FolioCatalog.sections.toList()) {
            val on = filter == (key.ifBlank { null })
            filterRow.addView(FolioGlass.pillBtn(context, label, on, heightDp = 36f) {
                filter = key.ifBlank { null }; home()
            }.apply { textSize = 13f; setPadding(dp(15), 0, dp(15), 0) },
                LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(8) })
        }
        filterScroll.addView(filterRow)
        body.addView(filterScroll, lp(-1, -2).apply { bottomMargin = dp(14) })

        // 2-Column 3D Standing Book Template Shelf
        if (sets.isEmpty()) {
            val emptyCard = frostedBox(24f, 0xdcf9fafc.toInt()).apply {
                addView(col().apply {
                    gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(28), dp(20), dp(28))
                    addView(Glassy.text(context, "还没有收藏的版式", 16f, ink, Glassy.semibold))
                    addView(Glassy.text(context, "轻点右上角 ☆ 或长按任意书本即可收藏", 13f, dim).apply { setPadding(0, dp(6), 0, 0) })
                }, LayoutParams(-1, -2))
            }
            body.addView(emptyCard, lp(-1, -2))
        } else {
            for ((rowIdx, pair) in sets.chunked(2).withIndex()) {
                val r = row().apply { gravity = Gravity.TOP }
                pair.forEachIndexed { idx, e ->
                    val sub = "${FolioCatalog.sections[e.section] ?: ""} · ${e.binding.title}"
                    r.addView(bookCell3D(e.specimen(), e.title, sub, { featured = e; draftScreen(false, e) }) {
                        val isStar = e.id in stars()
                        FolioGlass.menuSheet(context, e.title, listOf("预览此模板", if (isStar) "取消收藏" else "收藏模板", "设为精选展示")) { c ->
                            when (c) {
                                0 -> { featured = e; draftScreen(false, e) }
                                1 -> toggleStar(e.id)
                                2 -> { featured = e; home() }
                            }
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx == 1) marginStart = dp(18) })
                }
                if (pair.size == 1) r.addView(View(context), LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(18) })
                body.addView(r, lp(-1, -2).apply { if (rowIdx > 0) topMargin = dp(20) })
                body.addView(shelfLedge(), lp(-1, 5).apply { topMargin = dp(10) })
            }
        }

        // Gallery pedestal entrance choreography on initial Folio open (GPU-only, one-shot).
        if (!playedHomeEntrance && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            playedHomeEntrance = true
            header.alpha = 0f; header.translationY = -dp(12).toFloat()
            header.animate().alpha(1f).translationY(0f).setDuration(230L).setInterpolator(ease).withLayer().start()

            heroBookView.alpha = 0f; heroBookView.translationY = dp(18).toFloat(); heroBookView.scaleX = 0.93f; heroBookView.scaleY = 0.93f
            heroBookView.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(25L).setDuration(330L).setInterpolator(ease).withLayer().start()

            heroMeta.alpha = 0f; heroMeta.translationX = dp(16).toFloat()
            heroMeta.animate().alpha(1f).translationX(0f)
                .setStartDelay(65L).setDuration(290L).setInterpolator(ease).withLayer().start()

            secHead.alpha = 0f; secHead.translationY = dp(14).toFloat()
            secHead.animate().alpha(1f).translationY(0f)
                .setStartDelay(95L).setDuration(260L).setInterpolator(ease).withLayer().start()

            filterScroll.alpha = 0f; filterScroll.translationX = dp(18).toFloat()
            filterScroll.animate().alpha(1f).translationX(0f)
                .setStartDelay(120L).setDuration(260L).setInterpolator(ease).withLayer().start()

            // Stagger first 2 shelf rows so the 3D gallery settles cleanly without lagging scroll.
            var shelfDelay = 145L
            for (i in 4 until body.childCount.coerceAtMost(8)) {
                val child = body.getChildAt(i)
                child.alpha = 0f; child.translationY = dp(18).toFloat()
                child.animate().alpha(1f).translationY(0f)
                    .setStartDelay(shelfDelay).setDuration(280L).setInterpolator(ease).withLayer().start()
                shelfDelay += 30L
            }
        }
    }

    private fun stars() = context.getSharedPreferences("folio", 0).getStringSet("stars", emptySet()) ?: emptySet()
    private fun toggleStar(id: String) {
        val s = stars().toMutableSet(); if (!s.add(id)) s.remove(id)
        context.getSharedPreferences("folio", 0).edit().putStringSet("stars", s).apply()
        if (filter == "star") home() else toast(if (id in s) "已收藏" else "已取消收藏")
    }

    // --- 2. MY SHELF: True High-Quality 3D Hardcover Bookshelf ---------------------------------

    private fun shelf(restore: Boolean = true) {
        navigate("shelf")
        store.books.firstOrNull()?.let { updateAmbientFrom(it) }

        // Floating Liquid Glass Top Header (1:1 with original ZineActivity)
        val header = FrameLayout(context).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(backGlassKey("返回") { back() }, LayoutParams(dp(44), dp(44), Gravity.START or Gravity.CENTER_VERTICAL))
            addView(
                groupGlassPill("导入" to { host.pick(3, archive = true) }, "＋" to { home() }),
                LayoutParams(-2, dp(44), Gravity.END or Gravity.CENTER_VERTICAL),
            )
        }
        root.addView(header)

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false; clipChildren = true; clipToPadding = true
            clipToOutline = true; outlineProvider = ViewOutlineProvider.BOUNDS
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(14))
        }
        val body = col().apply { clipChildren = true; setPadding(dp(18), dp(6), dp(18), dp(36)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val books = store.books
        val templates = store.templates

        body.addView(Glassy.text(context, "我的书架", 30f, ink, Glassy.bold))
        body.addView(Glassy.text(
            context,
            if (books.isEmpty()) "还没有照片书" else "${books.size} 本精装照片书 · 长按可管理或移除",
            13.5f, dim, Glassy.regular,
        ).apply { setPadding(0, dp(4), 0, dp(22)) })

        if (books.isEmpty() && templates.isEmpty()) {
            val emptyCard = frostedBox(28f, 0xe4f9fafc.toInt()).apply {
                addView(col().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(22), dp(30), dp(22), dp(24))
                    addView(ImageView(context).apply { setImageDrawable(Icon(Icon.Kind.BOOK, ink, 1.5f)) }, lp(44, 44))
                    addView(Glassy.text(context, "书架是空的", 20f, ink, Glassy.bold).apply { gravity = Gravity.CENTER }, lp(-2, -2).apply { topMargin = dp(12) })
                    addView(Glassy.text(context, "从 44 套精选版式开始，一键排成精装照片书；\n支持 3D 翻页、自由文字排版与 PDF / 视频导出。", 13.5f, dim).apply {
                        gravity = Gravity.CENTER; setLineSpacing(0f, 1.4f)
                    }, lp(-2, -2).apply { topMargin = dp(8); bottomMargin = dp(22) })
                    addView(splitActionCta("挑选模板", Icon.Kind.BOOK) { home() }, lp(210, 48))
                    addView(FolioGlass.pillBtn(context, "导入 .photobook 文件", false, heightDp = 42f) { host.pick(3, archive = true) },
                        lp(210, 42).apply { topMargin = dp(10) })
                }, LayoutParams(-1, -2))
            }
            body.addView(emptyCard, lp(-1, -2).apply { topMargin = dp(12) })
            store.loadError?.let(::toast)
            return
        }

        // Trailing "+ 新建照片书" clean frosted glass card matching the standing 3D book proportion (zero corner bleed)
        fun newBookCard(): View = col().apply {
            addView(object : FrameLayout(context) {
                override fun onMeasure(w: Int, h: Int) {
                    val width = MeasureSpec.getSize(w)
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec((width / BookArt.RATIO).roundToInt(), MeasureSpec.EXACTLY))
                }
            }.apply {
                setPadding(dp(6), dp(8), dp(6), dp(14))
                addView(frostedBox(20f, 0xdcffffff.toInt()).apply {
                    isClickable = true; contentDescription = "新建照片书"
                    Style.pressable(this)
                    setOnClickListener { Haptics.tick(this); home() }
                    addView(col().apply {
                        gravity = Gravity.CENTER
                        addView(Glassy.text(context, "＋", 28f, ink, Glassy.regular), lp(-2, -2))
                        addView(Glassy.text(context, "新建照片书", 14f, ink, Glassy.semibold), lp(-2, -2).apply { topMargin = dp(6) })
                        addView(Glassy.text(context, "44 套版式可选", 11.5f, dim), lp(-2, -2).apply { topMargin = dp(3) })
                    }, LayoutParams(-1, -1))
                }, LayoutParams(-1, -1))
            }, lp(-1, -2))
        }

        // 2-Column True 3D Hardcover Bookshelf
        for ((rowIdx, pair) in books.chunked(2).withIndex()) {
            val r = row().apply { gravity = Gravity.TOP }
            pair.forEachIndexed { idx, book ->
                val sub = "${book.pages.size} 页 · ${book.binding.title}"
                r.addView(bookCell3D(book, book.displayTitle, sub, { open(book.copyDeep()) }) {
                    FolioGlass.menuSheet(context, book.displayTitle, listOf("打开编辑", "移除照片书"), destructiveIndices = setOf(1)) { act ->
                        if (act == 0) open(book.copyDeep())
                        else FolioGlass.confirmSheet(context, "移除照片书", "确认移除《${book.displayTitle}》？移除后不可恢复，原图保留在相册中。", "移除", true) {
                            runCatching { store.remove(book.id) }.onFailure { toast("无法移除") }
                            shelf()
                        }
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx == 1) marginStart = dp(20) })
            }
            if (pair.size == 1) r.addView(newBookCard(), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(20) })
            body.addView(r, lp(-1, -2).apply { if (rowIdx > 0) topMargin = dp(22) })
            body.addView(shelfLedge(), lp(-1, 5).apply { topMargin = dp(10) })
        }

        if (books.size % 2 == 0 && books.isNotEmpty()) {
            val r = row().apply { gravity = Gravity.TOP }
            r.addView(newBookCard(), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(View(context), LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(20) })
            body.addView(r, lp(-1, -2).apply { topMargin = dp(22) })
        }

        if (templates.isNotEmpty()) {
            body.addView(Glassy.text(context, "我的模板", 18f, ink, Glassy.bold).apply { setPadding(0, dp(26), 0, dp(14)) })
            for ((rowIdx, pair) in templates.chunked(2).withIndex()) {
                val r = row().apply { gravity = Gravity.TOP }
                pair.forEachIndexed { idx, saved ->
                    r.addView(bookCell3D(saved.preview, saved.name, "自存模板", {
                        templateModel = saved; draftScreen(false, saved.preview.edition, keepTemplate = true)
                    }), LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx == 1) marginStart = dp(20) })
                }
                if (pair.size == 1) r.addView(View(context), LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(20) })
                body.addView(r, lp(-1, -2).apply { if (rowIdx > 0) topMargin = dp(20) })
                body.addView(shelfLedge(), lp(-1, 5).apply { topMargin = dp(10) })
            }
        }
    }

    // --- 3. DRAFT / PREVIEW: Real 3D Standing Book Showcase ------------------------------------

    fun beginAuto() { draftScreen(true, null) }

    private fun draftScreen(auto: Boolean, e: FolioEdition?, keepTemplate: Boolean = false) {
        source = emptyList(); candidate = null; pendingAuto = auto; pendingEdition = e
        if (!keepTemplate) templateModel = null
        draft()
    }

    private fun draft() {
        navigate("draft")
        val pick = pendingEdition ?: candidate?.book?.edition ?: featured
        val b = candidate?.book ?: pick.specimen()
        updateAmbientFrom(b)
        val starred = pick.id in stars()

        val header = FrameLayout(context).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(backGlassKey("返回") { back() }, LayoutParams(dp(44), dp(44), Gravity.START or Gravity.CENTER_VERTICAL))
            addView(Glassy.text(context, if (pendingAuto) "自动成册" else templateModel?.name ?: pick.title, 20f, ink, Glassy.bold).apply {
                gravity = Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LayoutParams(-2, dp(44), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(56); marginEnd = dp(96) })
            if (!pendingAuto) {
                addView(OneMoreGlass.clearPill(context, pill = true, tintAlpha = 0.08f, pullable = true).apply {
                    isClickable = true; contentDescription = if (starred) "已收藏" else "收藏"
                    setOnClickListener { Haptics.tick(this); toggleStar(pick.id); draft() }
                    addView(Glassy.text(context, if (starred) "★ 已收藏" else "☆ 收藏", 13f, if (starred) 0xffd97706.toInt() else ink, Glassy.semibold).apply {
                        gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
                    }, LayoutParams(-2, dp(40), Gravity.CENTER))
                }, LayoutParams(-2, dp(40), Gravity.END or Gravity.CENTER_VERTICAL))
            }
        }
        root.addView(header)

        // Full-viewport balanced showcase (zero dark corners, zero empty bottom void!)
        val centerArea = col().apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }

        // 1) Open-air standing 3D PBR hardcover book with soft radial studio glow (zero box borders!)
        val stageFrame = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
        stageFrame.addView(View(context).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dpf(165f)
                colors = intArrayOf(0x66ffffff, 0x18ffffff, 0x00ffffff)
            }
        }, LayoutParams(dp(320), dp(290), Gravity.CENTER))
        val bookW = dp(196)
        val bookH = (bookW / BookArt.RATIO).roundToInt()
        val bookView = BookModelView(b, centered = true).apply {
            contentDescription = "立体书本预览：${b.displayTitle}"
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); open(b, candidate == null) }
        }
        stageFrame.addView(bookView, LayoutParams(bookW, bookH, Gravity.CENTER))
        centerArea.addView(stageFrame, lp(-1, -2))
        centerArea.addView(shelfLedge(), lp(230, 5).apply { topMargin = dp(2) })

        // 2) Editorial spec & hint bar directly below the 3D book
        val infoRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = FolioUi.fill(context, 999f, 0x0d14171f)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); open(b, candidate == null) }
        }
        val infoText = if (candidate != null) "${b.edition?.title ?: pick.title} · ${b.pages.size} 页 · ${b.binding.title}"
        else "轻点书本 3D 试翻样书  ·  ${pick.binding.title}"
        infoRow.addView(Glassy.text(context, infoText, 12.5f, if (candidate != null) ink else dim, if (candidate != null) Glassy.semibold else Glassy.regular))
        val swatchColors = candidate?.tint?.let { intArrayOf(it, b.coverPaper, b.style.paper) }
            ?: intArrayOf(pick.cover, pick.paper, pick.ink)
        infoRow.addView(paletteDots(swatchColors), lp(-2, -2).apply { marginStart = dp(10) })
        centerArea.addView(infoRow, lp(-2, -2).apply { topMargin = dp(10) })

        // 3) Live Inner Spread Preview Strip (shows actual interior layout rhythm right on Draft!)
        val pageCount = min(5, b.pages.size)
        if (pageCount > 0) {
            val stripHead = row().apply { setPadding(dp(4), dp(18), dp(4), dp(8)) }
            stripHead.addView(Glassy.text(context, "内页版式预览", 13f, ink, Glassy.semibold), LinearLayout.LayoutParams(0, -2, 1f))
            stripHead.addView(Glassy.text(context, "共 ${b.pages.size} 页 · 轻点试翻", 11.5f, dim))
            centerArea.addView(stripHead, lp(-1, -2))

            val stripScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
                clipChildren = false; clipToPadding = false
            }
            val stripRow = row().apply { setPadding(dp(2), dp(2), dp(2), dp(4)) }
            val thumbW = dp(68)
            val thumbH = (thumbW / BookArt.RATIO).roundToInt()
            for (pi in 1..pageCount) {
                val cell = col().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    isClickable = true; Style.pressable(this)
                    contentDescription = "内页预览第 $pi 页"
                    setOnClickListener { Haptics.tick(this); open(b, candidate == null) }
                }
                val thumb = InnerPageThumbView(b, pi).apply {
                    elevation = dpf(3f)
                    clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dpf(6f)) }
                    }
                }
                cell.addView(thumb, LinearLayout.LayoutParams(thumbW, thumbH))
                cell.addView(Glassy.text(context, "%02d".format(pi), 10.5f, dim, Glassy.semibold).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0)
                }, lp(-2, -2))
                stripRow.addView(cell, LinearLayout.LayoutParams(-2, -2).apply { if (pi > 1) marginStart = dp(10) })
            }
            stripScroll.addView(stripRow)
            centerArea.addView(stripScroll, lp(-1, -2))
        }
        root.addView(centerArea, LinearLayout.LayoutParams(-1, 0, 1f))

        // 4) Bottom-Anchored Frosted Action Dock (cleanly grounded above gesture bar — zero bottom void!)
        val dock = frostedBox(26f, 0xe8f9fafc.toInt()).apply {
            addView(col().apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                val controls = row()
                controls.addView(FolioGlass.pillBtn(context, "选择照片", true, heightDp = 42f) { host.pick(1, multiple = true) }.apply {
                    textSize = 13.5f
                }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                controls.addView(FolioGlass.pillBtn(context, "用样片试做", false, heightDp = 42f) { loadSamples() }.apply {
                    textSize = 13.5f
                }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
                controls.addView(FolioGlass.pillBtn(context, "换模板", false, heightDp = 42f) {
                    templatePicker { pendingEdition = it; if (source.isEmpty()) draft() else prepare(source) }
                }.apply { textSize = 13.5f }, LinearLayout.LayoutParams(0, dp(42), 1f))
                addView(controls, lp(-1, -2).apply { bottomMargin = dp(10) })

                addView(
                    splitActionCta(if (candidate == null) "创建空白书" else "设置书名并创建", Icon.Kind.BOOK) { nameAndOpen() },
                    lp(-1, 50),
                )
            }, LayoutParams(-1, -2))
        }
        root.addView(dock, lp(-1, -2).apply {
            marginStart = dp(14); marginEnd = dp(14); bottomMargin = dp(12)
        })
    }

    private fun loadSamples() {
        withBusy("整理样书", {
            val example = (if (pendingAuto) listOf("Coast", "Room", "city", "Ridge", "Lake", "cliff", "Road", "tide")
            else listOf((pendingEdition ?: featured).image, "cliff", "Ridge", "city", "Room", "tide", "Lake", "Road"))
            example.distinct().map { store.sample(it) }
        }, { prepare(it) })
    }

    private fun prepare(items: List<BookPhoto>) {
        if (items.isEmpty()) { toast("没有可用图片"); return }
        val seq = ++planVersion; val choice = pendingEdition; val auto = pendingAuto
        source = items.toList()
        withBusy("正在排版", {
            val stored = templateModel
            val created = if (stored != null) FolioAuto.Draft(stored.assemble(stored.name, items), null)
            else FolioAuto.make(items, choice?.example ?: "未命名照片书", { i, e -> store.image(i, e) }, choice, auto)
            checkNotNull(created)
        }, { if (seq == planVersion) { candidate = it; draft() } })
    }

    internal fun templatePicker(select: (FolioEdition) -> Unit) {
        val all = FolioCatalog.items
        val labels = all.map { "${FolioCatalog.sections[it.section]}  ·  ${it.title}" }
        val cur = all.indexOfFirst { it.id == (pendingEdition ?: featured).id }
        FolioGlass.menuSheet(context, "选择模板 (${all.size})", labels, cur) { i -> select(all[i]) }
    }

    private fun nameAndOpen() {
        val b = candidate?.book?.copyDeep()
            ?: FolioAuto.make(emptyList(), pendingEdition?.example ?: "未命名照片书", { _, _ -> null }, pendingEdition, automatic = false)!!.book
        val l = col()
        l.addView(section("书名"))
        val name = FolioGlass.inputBox(context, "输入书名", b.displayTitle)
        l.addView(name, lp(-1, 46).apply { bottomMargin = dp(10) })
        l.addView(section("副标题或作者"))
        val sub = FolioGlass.inputBox(context, "可选", b.subtitle)
        l.addView(sub, lp(-1, 46).apply { bottomMargin = dp(12) })
        l.addView(section("装帧方式"))
        var chosenBinding = b.binding.ordinal
        l.addView(FolioGlass.segmented(context, BookBinding.entries.map { it.title }, chosenBinding) { chosenBinding = it }, lp(-1, 42))
        var closeRef: (() -> Unit)? = null
        val footer = row()
        footer.addView(FolioGlass.pillBtn(context, "取消", false) { closeRef?.invoke() }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(10) })
        footer.addView(FolioGlass.pillBtn(context, "创建并编辑", true) {
            closeRef?.invoke()
            b.title = name.text.toString(); b.subtitle = sub.text.toString(); b.binding = BookBinding.entries[chosenBinding]
            b.coverMaterial = if (b.binding == BookBinding.CLOTH) CoverMaterial.CLOTH else CoverMaterial.PAPER
            runCatching { store.save(b) }.onFailure { toast("无法保存照片书") }
            open(b)
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        val (_, dismiss) = FolioGlass.sheet(context, "新建照片书", l, footer)
        closeRef = dismiss
    }

    internal fun open(book: PhotoBook, sample: Boolean = false) {
        navigate("reader"); studio?.close()
        studio = AndroidBookStudio(this, book, sample).also { it.applySystemInsets(sysL, sysT, sysR, sysB) }
        root.addView(studio, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    fun back(): Boolean {
        when (place) {
            "reader" -> {
                if (studio?.handleBack() == true) return true
                if (studio?.sample == true) draft() else shelf()
                return true
            }
            "draft", "shelf" -> { planVersion++; home(); return true }
        }
        return false
    }

    fun remember(s: Bundle) { s.putString("book", studio?.takeUnless { it.sample }?.book?.id); s.putBoolean("shelf", place == "shelf") }
    fun restore(id: String?, shelf: Boolean) { val b = store.books.firstOrNull { it.id == id }; if (b != null) open(b.copyDeep()) else if (shelf) shelf() }

    fun dispose() {
        disposed = true
        OneMoreGlass.clearStageBackdrop(this)
        studio?.close(); busy?.dismiss()
        worker.shutdownNow()
        portraitWorker.execute { portraitSession.close() }
        portraitWorker.shutdown()
        stageBmp = null
    }

    fun receive(request: Int, uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (request == 3) {
            withBusy("导入照片书", { context.contentResolver.openInputStream(uris[0])?.use { BookFile.read(context, it) } ?: error("读取失败") }, { open(it) })
            return
        }
        withBusy("导入照片", { uris.mapNotNull { store.import(it) } }, { photos ->
            if (photos.isEmpty()) toast("没有可用图片")
            else when (request) {
                1 -> prepare(photos)
                2 -> studio?.replacePhoto(photos.first())
                4 -> studio?.appendPhotos(photos)
                5 -> studio?.addPhotosToCurrentPage(photos)
            }
        })
    }

    internal fun <T> withBusy(title: String, work: () -> T, success: (T) -> Unit) {
        if (busy != null) return
        val box = ProgressDialogCompat(context, title)
        busy = box; box.show()
        worker.execute {
            val result = runCatching(work)
            post {
                busy = null; box.dismiss()
                result.onSuccess(success).onFailure { toast(it.message?.take(55) ?: "操作失败"); android.util.Log.e("Folio", title, it) }
            }
        }
    }

    private class ProgressDialogCompat(c: Context, label: String) {
        private val dialog = FolioGlass.busyDialog(c, label)
        fun show() = dialog.show()
        fun dismiss() = runCatching { dialog.dismiss() }
    }
}
