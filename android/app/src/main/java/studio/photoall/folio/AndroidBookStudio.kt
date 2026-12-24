package studio.photoall.folio

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.*
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONObject
import org.photoall.film.collage.Glassy
import org.photoall.film.collage.Glassy.dp
import org.photoall.film.collage.Glassy.lp
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Space
import org.photoall.film.ui.Style
import studio.photoall.letter.LetterSectionPanel
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Photo Book edit mode matching original ZineStudioActivity style & interactions:
 * - Full-screen 3D desk with smoothly gliding book insets
 * - Floating Liquid Glass top bar, floating pager pill, floating live spread thumbnail strip
 * - Travelling white GlassLens 6-tab bottom toolbar: 封面 / 页面 / 排版 / 文字 / 台面 / 导出
 * - Inline smoothly-expanding Liquid Glass panel (FolioCapped, up to 48% screen height)
 * - Includes 44 FolioCatalog preset templates + embedded unified LetterStudio text section
 */
internal class AndroidBookStudio(
    private val ui: FolioWorkspace,
    var book: PhotoBook,
    val sample: Boolean,
) : FrameLayout(ui.context) {

    private enum class Tool(val title: String, val icon: Icon.Kind) {
        COVER("封面", Icon.Kind.BOOK),
        PAGES("页面", Icon.Kind.GRID),
        LAYOUT("排版", Icon.Kind.FRAME),
        TEXT("文字", Icon.Kind.PENCIL),
        SURFACE("台面", Icon.Kind.LAMP),
        EXPORT("导出", Icon.Kind.SHARE),
    }

    private val store = ui.store
    private val main = Handler(Looper.getMainLooper())
    private val thumbExec = Executors.newSingleThreadExecutor()

    private val gl = BookCurlGlView(context)
    private var gpu = true
    private var current = 0
    private var single = true
    private var closed = false
    private var busyTurn = false
    private var prepareSeq = 0
    private var animation: ValueAnimator? = null
    private var selectionIndex = 0
    private var adjustCover = false
    private var selectedPhotoId: String? = null
    private var editionFilter: String = ""
    private val folds = HashSet<String>()

    private var tool: Tool? = null
    private var panelKind = ""
    private var shelf: FolioPageShelf? = null
    private val exportTiles = ArrayList<View>()
    private var exportKind = BookExport.Kind.PDF
    private var exportHigh = true
    private var exportPages: MutableSet<Int>? = null
    private var busyExport: String? = null

    private val snapshots = ArrayDeque<String>()
    private val undone = ArrayDeque<String>()
    private val pageBitmaps = object : LinkedHashMap<Int, Bitmap>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, Bitmap>?) = size > 10
    }
    private val thumbBitmaps = HashMap<Int, Bitmap>()
    private val thumbRequested = HashSet<Int>()
    private var thumbEpoch = 0

    private var saveWork: Runnable? = null
    private var lastSaved = Json.of(book).toString()
    private var st: BookRenderState? = null

    private var insetTopPx = 0f
    private var insetBottomPx = 0f
    private var insetGoal = -1f to -1f
    private var insetMove: ValueAnimator? = null
    private var sysLeft = 0
    private var sysTop = 0
    private var sysRight = 0
    private var sysBottom = 0

    private val fallback = object : View(context) {
        override fun onDraw(c: Canvas) {
            val s = st ?: return
            val from = ReadingSpread(s.fromLeft, s.fromRight, s.fromClosed, s.fromLeftSheets, s.fromRightSheets)
            val to = if (s.turning) ReadingSpread(s.toLeft, s.toRight, s.toClosed, s.toLeftSheets, s.toRightSheets) else null
            BookScene.draw(
                c, width.toFloat(), height.toFloat(), from, to, s.progress, s.direction, s.surface, s.deskColor,
                bottomInset = s.insetBottom, topInset = s.insetTop,
                single = s.single, binding = s.binding, coverColor = s.coverColor, paperColor = s.paperColor, coverMaterial = s.coverMaterial,
            )
        }
    }

    private val titleView: TextView
    private val undoBtn: TextView
    private val redoBtn: TextView
    private val pagerText: TextView
    private val pagerView: LinearLayout
    private val pagerSlot: FolioEased
    private val strip: HorizontalScrollView
    private val stripRow: LinearLayout
    private val under: FolioEased
    private val dragBin: TextView
    private val panel: FolioCapped
    private val panelTitle: TextView
    private val panelBack: View
    private val panelScroll: ScrollView
    private val panelBody: LinearLayout
    private val toolBar: FrameLayout
    private val lens: View
    private val toolsRow: LinearLayout
    private val toolTabs = ArrayList<Triple<Tool, ImageView, TextView>>(6)
    private val topBar: FrameLayout
    private val bottomBar: LinearLayout
    private val bars: FrameLayout

    init {
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(effectiveDeskColor())

        // 1. Full-screen 3D Book GL canvas + software fallback + gesture layer
        gl.onGpuFallback = { m ->
            post {
                gpu = false; gl.visibility = GONE; fallback.visibility = VISIBLE; fallback.invalidate()
                android.util.Log.w("Folio", "GLES fallback: $m")
            }
        }
        addView(gl, LayoutParams(-1, -1))
        fallback.visibility = GONE
        addView(fallback, LayoutParams(-1, -1))

        val gestureLayer = object : View(context) {
            var downX = 0f; var downY = 0f
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; return true }
                    MotionEvent.ACTION_UP -> {
                        val dx = e.x - downX; val dy = e.y - downY
                        if (abs(dx) > ui.dp(26) && abs(dx) > abs(dy)) {
                            turn(if (dx < 0) 1 else -1)
                        } else if (abs(dx) < ui.dp(10) && abs(dy) < ui.dp(10)) {
                            if (tool != null) setTool(null)
                            else if (!sample) {
                                // Tapping the book directly opens its editing controls (Cover or Layout)
                                if (face() == 0) { adjustCover = book.cover != null; setTool(Tool.COVER) }
                                else setTool(Tool.LAYOUT)
                            }
                        }
                        return true
                    }
                }
                return true
            }
        }.apply { contentDescription = "照片书翻页画布" }
        addView(gestureLayer, LayoutParams(-1, -1))

        // 2. Floating Top Bar (exact ZineStudioActivity style)
        val a = context
        val backKey = FrameLayout(a).apply {
            background = FolioUi.glass(a, FolioUi.KEY, 999f)
            elevation = dp(a, 4f).toFloat()
            isClickable = true; contentDescription = "返回"
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); ui.back() }
            addView(ImageView(a).apply { setImageDrawable(Icon(Icon.Kind.BACK, FolioUi.TEXT, 1.9f)) },
                LayoutParams(dp(a, 20f), dp(a, 20f), Gravity.CENTER))
        }
        titleView = Glassy.text(a, book.displayTitle, 14.5f, FolioUi.TEXT, Glassy.semibold).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
            background = FolioUi.glass(a, FolioUi.KEY, 999f)
            setPadding(a.fSpace(Space.L), 0, a.fSpace(Space.L), 0)
            elevation = dp(a, 4f).toFloat()
        }
        undoBtn = Glassy.text(a, "↶", 18f, FolioUi.TEXT, Glassy.semibold).apply {
            gravity = Gravity.CENTER; contentDescription = "撤销"
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); restore(true) }
        }
        redoBtn = Glassy.text(a, "↷", 18f, FolioUi.TEXT, Glassy.semibold).apply {
            gravity = Gravity.CENTER; contentDescription = "重做"
            Style.pressable(this)
            setOnClickListener { Haptics.tick(this); restore(false) }
        }
        val rightCluster = Glassy.row(a) {
            gravity = Gravity.CENTER_VERTICAL
            if (!sample) {
                val histPill = Glassy.row(a) {
                    background = FolioUi.glass(a, FolioUi.KEY, 999f)
                    elevation = dp(a, 4f).toFloat()
                    addView(undoBtn, lp(dp(a, 36f), a.fSpace(Space.TAP)))
                    addView(View(a).apply { setBackgroundColor(0x180a1428) }, lp(1, dp(a, 16f)))
                    addView(redoBtn, lp(dp(a, 36f), a.fSpace(Space.TAP)))
                }
                addView(histPill, lp(-2, a.fSpace(Space.TAP)) { marginEnd = a.fSpace(Space.S) })
                val saveTplKey = Glassy.text(a, "存为模板", 13.5f, FolioUi.TEXT, Glassy.semibold).apply {
                    gravity = Gravity.CENTER
                    background = FolioUi.glass(a, FolioUi.KEY, 999f)
                    elevation = dp(a, 4f).toFloat()
                    setPadding(a.fSpace(Space.M), 0, a.fSpace(Space.M), 0)
                    isClickable = true; contentDescription = "存为模板"
                    Style.pressable(this)
                    setOnClickListener { Haptics.tick(this); saveTemplate() }
                }
                addView(saveTplKey, lp(-2, a.fSpace(Space.TAP)))
            } else {
                val retKey = Glassy.text(a, "返回预览", 13.5f, FolioUi.TEXT, Glassy.semibold).apply {
                    gravity = Gravity.CENTER
                    background = FolioUi.glass(a, FolioUi.KEY, 999f)
                    elevation = dp(a, 4f).toFloat()
                    setPadding(a.fSpace(Space.L), 0, a.fSpace(Space.L), 0)
                    isClickable = true; Style.pressable(this)
                    setOnClickListener { Haptics.tick(this); ui.back() }
                }
                addView(retKey, lp(-2, a.fSpace(Space.TAP)))
            }
        }
        topBar = FrameLayout(a).apply {
            clipChildren = false; clipToPadding = false
            setPadding(a.fSpace(Space.L), a.fSpace(Space.S), a.fSpace(Space.L), a.fSpace(Space.S))
            addView(backKey, LayoutParams(a.fSpace(Space.TAP), a.fSpace(Space.TAP), Gravity.START or Gravity.CENTER_VERTICAL))
            addView(titleView, LayoutParams(-2, a.fSpace(Space.TAP), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = a.fSpace(Space.TAP) + a.fSpace(Space.S)
                marginEnd = dp(a, 176f)
            })
            addView(rightCluster, LayoutParams(-2, a.fSpace(Space.TAP), Gravity.END or Gravity.CENTER_VERTICAL))
        }

        // 3. Floating Pager Pill & Live Spread Thumbnail Strip
        pagerText = Glassy.text(a, "封面", 13f, FolioUi.TEXT, Glassy.semibold).apply {
            gravity = Gravity.CENTER; minWidth = dp(a, 108f)
        }
        pagerView = Glassy.row(a) {
            background = FolioUi.glass(a, FolioUi.KEY, 999f)
            elevation = dp(a, 5f).toFloat()
            addView(Glassy.text(a, "‹", 24f, FolioUi.TEXT, Glassy.semibold).apply {
                gravity = Gravity.CENTER; contentDescription = "上一页"
                setOnClickListener { Haptics.tick(this); turn(-1) }
            }, lp(a.fSpace(Space.TAP), -1))
            addView(pagerText, lp(-2, -2))
            addView(Glassy.text(a, "›", 24f, FolioUi.TEXT, Glassy.semibold).apply {
                gravity = Gravity.CENTER; contentDescription = "下一页"
                setOnClickListener { Haptics.tick(this); turn(1) }
            }, lp(a.fSpace(Space.TAP), -1))
        }

        stripRow = Glassy.row(a) {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.fSpace(Space.S), a.fSpace(Space.S), a.fSpace(Space.S), a.fSpace(Space.S))
        }
        strip = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(a.fSpace(Space.M))
            background = FolioUi.glass(a, FolioUi.PANE, 20f)
            elevation = dp(a, 6f).toFloat()
            addView(stripRow)
        }

        dragBin = Glassy.text(a, "拖到这里删除", 13.5f, 0xffffffff.toInt(), Glassy.semibold).apply {
            gravity = Gravity.CENTER
            background = FolioUi.fill(a, 999f, 0xd9dc2626.toInt())
            setPadding(a.fSpace(Space.XL), 0, a.fSpace(Space.XL), 0)
            visibility = GONE; alpha = 0f
        }

        // 4. Inline Expanding Liquid Glass Panel (FolioCapped, up to 48% screen height)
        panelTitle = Glassy.text(a, "", 17f, FolioUi.TEXT, Glassy.bold)
        panelBack = flatKey("‹", 22f) {
            selectedPhotoId = null; adjustCover = false; buildPanel()
        }
        panelBody = Glassy.vertical(a) {
            clipChildren = false; clipToPadding = false
            setPadding(a.fSpace(FolioPanelSpace.INSET), a.fSpace(FolioPanelSpace.HEADER_BOTTOM), a.fSpace(FolioPanelSpace.INSET), a.fSpace(FolioPanelSpace.BOTTOM))
        }
        panelScroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; clipChildren = false; addView(panelBody) }
        panel = FolioCapped(a, 0.48f).apply {
            background = FolioUi.glass(a, FolioUi.PANE, 28f)
            elevation = dp(a, 10f).toFloat()
            visibility = GONE
            addView(Glassy.row(a) {
                setPadding(a.fSpace(FolioPanelSpace.INSET), a.fSpace(FolioPanelSpace.HEADER_TOP), a.fSpace(FolioPanelSpace.INSET), a.fSpace(FolioPanelSpace.HEADER_BOTTOM))
                addView(panelBack, lp(a.fSpace(Space.XXXL), a.fSpace(Space.XXXL)) { marginEnd = a.fSpace(Space.S) })
                addView(panelTitle, lp(0, -2, 1f))
                addView(flatKey("⌄", 17f) { setTool(null) }, lp(a.fSpace(Space.XXXL), a.fSpace(Space.XXXL)))
            })
            addView(panelScroll, lp(-1, 0, 1f))
        }

        // 5. Travelling GlassLens Bottom Toolbar (6 tabs: 封面 / 页面 / 排版 / 文字 / 台面 / 导出)
        toolsRow = Glassy.row(a) { elevation = dp(a, 4f).toFloat() }
        lens = View(a).apply {
            background = GradientDrawable().apply {
                setColor(0xffffffff.toInt()); cornerRadius = 999f
                setStroke(dp(a, 1f).coerceAtLeast(1), 0x140a1428)
            }
            elevation = dp(a, 3f).toFloat()
            alpha = 0f
        }
        toolBar = FrameLayout(a).apply {
            background = FolioUi.glass(a, FolioUi.PANE, 999f)
            elevation = dp(a, 8f).toFloat()
            setPadding(a.fSpace(Space.XS), a.fSpace(Space.XS), a.fSpace(Space.XS), a.fSpace(Space.XS))
            addView(lens, LayoutParams(0, -1))
            addView(toolsRow, LayoutParams(-1, -1))
            if (sample) visibility = GONE
        }

        pagerSlot = FolioEased(a).apply {
            addView(pagerView, LayoutParams(-2, a.fSpace(Space.TAP), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = a.fSpace(Space.M)
            })
            show(pagerView)
        }
        under = FolioEased(a).apply {
            addView(strip, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                marginStart = a.fSpace(Space.L); marginEnd = a.fSpace(Space.L); bottomMargin = a.fSpace(Space.M)
            })
            show(strip)
        }

        bottomBar = Glassy.vertical(a) {
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            addView(pagerSlot, lp(-1, -2))
            addView(under, lp(-1, -2))
            addView(dragBin, lp(-1, a.fSpace(Space.X4)) {
                marginStart = a.fSpace(Space.L); marginEnd = a.fSpace(Space.L); bottomMargin = a.fSpace(Space.S)
            })
            addView(panel, lp(-1, -2) {
                marginStart = a.fSpace(Space.L); marginEnd = a.fSpace(Space.L); bottomMargin = a.fSpace(Space.M)
            })
            addView(toolBar, lp(-1, a.fSpace(Space.BAR)) {
                marginStart = a.fSpace(Space.L); marginEnd = a.fSpace(Space.L); bottomMargin = a.fSpace(Space.S)
            })
        }

        bars = FrameLayout(a).apply {
            clipChildren = false; clipToPadding = false
            addView(topBar, LayoutParams(-1, -2, Gravity.TOP))
            addView(bottomBar, LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        addView(bars, LayoutParams(-1, -1))

        val updateClear = {
            if (bars.height > 0) {
                glide((topBar.bottom + a.fSpace(Space.XS)).toFloat(), (bars.height - bottomBar.top + a.fSpace(Space.S)).toFloat())
            }
        }
        topBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateClear() }
        bottomBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateClear() }

        paintTools()
        paintStrip()
        paintPager()
        updateHistoryButtons()
        rest()
    }

    fun applySystemInsets(l: Int, t: Int, r: Int, b: Int) {
        sysLeft = l; sysTop = t; sysRight = r; sysBottom = b
        bars.setPadding(l, t, r, b)
    }

    fun handleBack(): Boolean {
        if (busyExport != null) { ui.toast("$busyExport，请稍候"); return true }
        if (tool != null && (selectedPhotoId != null || adjustCover)) {
            selectedPhotoId = null; adjustCover = false; buildPanel(); return true
        }
        if (tool != null) { setTool(null); return true }
        return false
    }

    override fun onDetachedFromWindow() { close(); super.onDetachedFromWindow() }

    private fun flatKey(mark: String, size: Float, onClick: () -> Unit) = Glassy.text(context, mark, size, FolioUi.TEXT, Glassy.semibold).apply {
        gravity = Gravity.CENTER
        background = FolioUi.fill(context, 999f, 0x0f0a1428)
        Style.pressable(this)
        setOnClickListener { Haptics.tick(this); onClick() }
    }

    // --- 3D Book Rendering & Gliding Insets ----------------------------------------------------

    private fun pages(): List<ReadingPages> =
        if (single) ReadingPages.singlePages(book.pages.size) else ReadingPages.spreads((0..book.pages.size).toList())

    private fun face(): Int {
        val list = pages()
        val p = list[current.coerceIn(0, list.lastIndex)]
        return (p.right ?: p.left) ?: 0
    }

    private fun color(s: Surface?): Surface {
        if (s != null) return s
        val c = book.coverPaper
        val lum = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
        return if (lum > 0.46f) Surface.GRAPHITE else Surface.WALNUT
    }

    private fun effectiveDeskColor(): Int = book.deskColor?.argb ?: color(book.surface).dark

    private fun state(from: ReadingPages, to: ReadingPages? = null, pr: Float = 0f, dir: Int = 1): BookRenderState {
        fun page(i: Int?) = i?.let { pageBitmaps[it] }
        val samplePage = book.pages.getOrNull((from.right ?: 1) - 1)
        val totalSheets = if (single) max(1, book.pages.size) else max(1, (book.pages.size + 1) / 2)
        return BookRenderState(
            color(book.surface), book.deskColor, book.binding, book.coverMaterial,
            samplePage?.let(book::material) ?: book.material,
            book.coverPaper, samplePage?.let(book::paper) ?: book.style.paper,
            insetTopPx, insetBottomPx, single, totalSheets,
            page(0), page(from.left), page(from.right), from.closed,
            from.leftSheets, from.rightSheets, to != null,
            page(to?.left), page(to?.right), to?.closed ?: false,
            to?.leftSheets ?: 0, to?.rightSheets ?: 0, pr, dir, .73f,
        )
    }

    private fun submit(s: BookRenderState) {
        st = s
        if (gpu) gl.submitState(s) else fallback.invalidate()
    }

    private val barsMoving get() = panel.moving || under.moving || pagerSlot.moving

    private fun glide(top: Float, bottom: Float) {
        if (top to bottom == insetGoal) return
        val first = insetGoal.first < 0f
        insetGoal = top to bottom
        insetMove?.cancel()
        if (first || barsMoving || !ValueAnimator.areAnimatorsEnabled()) {
            insetTopPx = top; insetBottomPx = bottom
            if (!busyTurn) restIfReady()
            return
        }
        val t0 = insetTopPx; val b0 = insetBottomPx
        insetMove = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FOLIO_MOTION; interpolator = FOLIO_EASE
            addUpdateListener { v ->
                val f = v.animatedValue as Float
                insetTopPx = t0 + (top - t0) * f
                insetBottomPx = b0 + (bottom - b0) * f
                if (!busyTurn) restIfReady()
            }
            start()
        }
    }

    private fun restIfReady() {
        val list = pages()
        val a = list[current.coerceIn(0, list.lastIndex)]
        if (wanted(a, null).all { pageBitmaps[it] != null }) submit(state(a))
    }

    private fun wanted(a: ReadingPages, b: ReadingPages?) = listOfNotNull(a.left, a.right, b?.left, b?.right, 0).distinct()

    private fun prepare(need: List<Int>, then: () -> Unit) {
        val missing = need.filterNot { pageBitmaps[it] != null }
        if (missing.isEmpty()) { then(); return }
        val instance = book.copyDeep(); val seq = ++prepareSeq
        ui.worker.execute {
            val art = BookArt(instance) { id, e -> store.image(id, e) }
            val values = missing.associateWith { art.render(it, if (it == 0) 824 else 768) }
            post { if (!closed && seq == prepareSeq) { pageBitmaps.putAll(values); then() } }
        }
    }

    private fun rest() {
        val a = pages()[current.coerceIn(0, pages().lastIndex)]
        prepare(wanted(a, null)) { submit(state(a)) }
    }

    private fun thumbOf(pageIndex: Int): Bitmap? {
        thumbBitmaps[pageIndex]?.let { return it }
        if (pageIndex < 0 || pageIndex > book.pages.size) return null
        if (!thumbRequested.add(pageIndex)) return null
        val epoch = thumbEpoch
        val snap = book.copyDeep()
        thumbExec.execute {
            val bmp = runCatching { BookArt(snap) { id, e -> store.image(id, e) }.render(pageIndex, 148) }.getOrNull() ?: return@execute
            main.post {
                if (closed || epoch != thumbEpoch) return@post
                thumbBitmaps[pageIndex] = bmp
                for (k in 0 until stripRow.childCount) stripRow.getChildAt(k).invalidate()
                shelf?.invalidate()
                for (t in exportTiles) t.invalidate()
            }
        }
        return null
    }

    private fun turn(d: Int) { go((current + d).coerceIn(0, pages().lastIndex)) }

    private fun goToPage(pageIdx: Int) {
        val target = pages().indexOfFirst { it.right == pageIdx || it.left == pageIdx }.coerceAtLeast(0)
        go(target)
    }

    private fun go(target: Int) {
        if (target == current || busyTurn || closed || target !in pages().indices) return
        selectionIndex = 0; selectedPhotoId = null; adjustCover = false
        val all = pages(); val from = all[current]; val to = all[target]; val dir = if (target > current) 1 else -1
        busyTurn = true
        prepare(wanted(from, to)) {
            if (closed) return@prepare
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = (220 + book.binding.settleTime * 900).toLong()
                interpolator = PathInterpolator(0.28f, 0.0f, 0.16f, 1.0f)
                addUpdateListener { submit(state(from, to, it.animatedValue as Float, dir)) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animator: Animator) {
                        if (closed) return
                        current = target; busyTurn = false; animation = null
                        submit(state(to))
                        onPageArrived()
                    }
                })
            }
            animation = anim; anim.start()
        }
    }

    private fun onPageArrived() {
        val p = face()
        if (tool == Tool.COVER && p > 0) { tool = Tool.PAGES; paintTools() }
        if (tool == Tool.LAYOUT && p == 0) { tool = Tool.COVER; paintTools() }
        paintPager()
        if (tool == Tool.PAGES) shelf?.selected = p
        else if (tool != null) buildPanel()
    }

    // --- Live Spread Strip & Pager (1:1 with original ZineStudioActivity) ----------------------

    private fun paintStrip() {
        stripRow.removeAllViews()
        val list = pages()
        for (i in list.indices) {
            stripRow.addView(SpreadView(i), lp(-2, -2) { if (i > 0) marginStart = context.fSpace(Space.S) })
        }
    }

    private inner class SpreadView(private val i: Int) : View(context) {
        private val d = resources.displayMetrics.density
        private val h = context.fSpace(Space.X5 + Space.S)
        private val pw = (h * BookArt.RATIO).toInt()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        init {
            val s = pages().getOrNull(i)
            contentDescription = when {
                s == null || s.closed -> "封面"
                single -> "第 ${s.right} 页"
                else -> "第 ${listOfNotNull(s.left, s.right).joinToString("–")} 页"
            }
            setOnClickListener { Haptics.tick(this); go(i) }
        }
        override fun onMeasure(w: Int, hs: Int) {
            val s = pages().getOrNull(i)
            setMeasuredDimension(if (s == null || s.closed || single) pw else pw * 2, h)
        }
        override fun onDraw(c: Canvas) {
            val s = pages().getOrNull(i) ?: return
            val on = i == current
            alpha = if (on) 1f else 0.62f
            fun one(n: Int?, x: Float) {
                val r = RectF(x, 0f, x + pw, h.toFloat())
                val bmp = n?.let { thumbOf(it) }
                if (bmp != null) { p.alpha = 255; c.drawBitmap(bmp, null, r, p) }
                else {
                    p.color = if (n == 0) book.coverPaper else (book.paperColor?.argb ?: book.style.paper)
                    c.drawRect(r, p)
                }
            }
            if (s.closed || single) one(s.right ?: s.left, 0f) else { one(s.left, 0f); one(s.right, pw.toFloat()) }
            if (!s.closed && !single) { p.color = 0x40000000; c.drawRect(pw - d * 0.5f, 0f, pw + d * 0.5f, h.toFloat(), p) }
            if (on) {
                p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = FolioUi.OBSIDIAN
                c.drawRect(d, d, width - d, height - d, p); p.style = Paint.Style.FILL
            }
        }
    }

    private fun paintPager() {
        val n = face()
        pagerText.text = if (n == 0) "封面" else "第 $n / ${book.pages.size} 页"
        titleView.text = book.displayTitle
        if (stripRow.childCount != pages().size) paintStrip()
        for (k in 0 until stripRow.childCount) stripRow.getChildAt(k).invalidate()
        stripRow.getChildAt(current)?.let { v ->
            strip.post { strip.smoothScrollTo((v.left + v.width / 2 - strip.width / 2).coerceAtLeast(0), 0) }
        }
    }

    private fun updateHistoryButtons() {
        undoBtn.isEnabled = snapshots.isNotEmpty(); undoBtn.alpha = if (snapshots.isNotEmpty()) 1f else 0.34f
        redoBtn.isEnabled = undone.isNotEmpty(); redoBtn.alpha = if (undone.isNotEmpty()) 1f else 0.34f
    }

    // --- Travelling GlassLens Bottom Toolbar ---------------------------------------------------

    private fun paintTools() {
        if (toolTabs.isEmpty()) {
            for (t in Tool.entries) {
                val iv = ImageView(context)
                val tv = Glassy.text(context, t.title, 10.5f, FolioUi.TEXT_2, Glassy.semibold)
                toolTabs += Triple(t, iv, tv)
                toolsRow.addView(Glassy.vertical(context) {
                    gravity = Gravity.CENTER
                    addView(iv, lp(dp(context, 20f), dp(context, 20f)))
                    addView(tv, lp(-2, -2) { topMargin = context.fSpace(Space.XS) })
                    contentDescription = t.title
                    Style.pressable(this)
                    setOnClickListener {
                        if (busyExport == null) {
                            Haptics.tick(this)
                            setTool(if (tool == t) null else t)
                        }
                    }
                }, lp(0, -1, 1f))
            }
        }
        for ((t, iv, tv) in toolTabs) {
            val on = tool == t
            val ink = if (on) FolioUi.TEXT else FolioUi.TEXT_2
            iv.setImageDrawable(Icon(t.icon, ink, if (on) 2f else 1.6f))
            tv.setTextColor(ink)
            tv.typeface = if (on) Glassy.bold else Glassy.semibold
        }
        slideLens()
    }

    private fun slideLens() = toolsRow.post {
        val n = Tool.entries.size
        val w = toolsRow.width / n
        if (w <= 0) return@post
        if (lens.layoutParams.width != w) {
            lens.layoutParams = (lens.layoutParams as LayoutParams).apply { width = w }
            lens.requestLayout()
        }
        val i = tool?.ordinal
        if (i == null) {
            lens.animate().alpha(0f).withLayer().setDuration(FOLIO_MOTION * 2 / 3).start()
            return@post
        }
        val x = (i * w).toFloat()
        if (lens.alpha == 0f) {
            lens.translationX = x
            lens.animate().alpha(1f).withLayer().setDuration(FOLIO_MOTION * 2 / 3).start()
        } else {
            lens.animate().translationX(x).alpha(1f).withLayer().setDuration(FOLIO_MOTION + 40)
                .setInterpolator(PathInterpolator(0.32f, 1.15f, 0.4f, 1f)).start()
        }
    }

    private fun paintBars() {
        pagerSlot.show(if (tool == null) pagerView else null)
        under.show(if (tool == null) strip else null)
    }

    private fun setTool(next: Tool?) {
        if (busyExport != null || sample) return
        updateDragBin(-1, false)
        if (next != Tool.COVER) adjustCover = false
        if (next != Tool.LAYOUT) selectedPhotoId = null
        if (next == Tool.COVER && face() != 0) goToPage(0)
        if (next == Tool.LAYOUT && face() == 0 && book.pages.isNotEmpty()) goToPage(1)
        tool = next
        if (next == null) panel.close() else panel.open()
        paintBars()
        paintTools()
        paintPager()
        if (next != null) buildPanel()
        (context.getSystemService(Activity.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(windowToken, 0)
    }

    // --- State Mutation & Persistence ----------------------------------------------------------

    private fun update(rebuild: Boolean = false, action: () -> Unit) {
        if (sample || closed) return
        val old = Json.of(book).toString()
        action()
        if (Json.of(book).toString() == old) return
        if (snapshots.size >= 32) snapshots.removeFirst()
        snapshots.addLast(old); undone.clear()
        commit(rebuild)
    }

    private fun commit(rebuild: Boolean = false) {
        if (!sample) {
            saveWork?.let(main::removeCallbacks)
            val task = Runnable { saveWork = null; save() }
            saveWork = task; main.postDelayed(task, 220)
        }
        setBackgroundColor(effectiveDeskColor())
        pageBitmaps.clear(); prepareSeq++
        thumbBitmaps.clear(); thumbRequested.clear(); thumbEpoch++
        current = current.coerceIn(0, pages().lastIndex)
        updateHistoryButtons()
        paintPager()
        rest()
        if (rebuild && tool != null) buildPanel()
    }

    private fun save() {
        if (sample) return
        val now = Json.of(book).toString()
        if (now != lastSaved) runCatching { store.save(book); lastSaved = now }.onFailure { ui.toast("无法保存") }
    }

    private fun restore(left: Boolean) {
        val from = if (left) snapshots else undone
        val to = if (left) undone else snapshots
        if (busyTurn || from.isEmpty()) return
        to.addLast(Json.of(book).toString())
        book = Json.book(JSONObject(from.removeLast()))
        commit(rebuild = true)
    }

    internal fun close() {
        if (closed) return
        closed = true; prepareSeq++; animation?.cancel(); animation = null
        insetMove?.cancel(); insetMove = null
        saveWork?.let(main::removeCallbacks); saveWork = null; save()
        pageBitmaps.clear(); thumbBitmaps.clear()
        thumbExec.shutdownNow()
    }

    // --- Inline Panel Builder (Matching ZineStudioActivity + New Text & 44 Templates) ----------

    private fun buildPanel() {
        val t = tool ?: return
        val prevY = panelScroll.scrollY
        panelBody.removeAllViews()
        exportTiles.clear()
        val photoMode = (t == Tool.COVER && adjustCover && book.cover != null) ||
            (t == Tool.LAYOUT && selectedPhotoId != null)
        panelBack.visibility = if (photoMode) VISIBLE else GONE

        val kind = if (t == Tool.PAGES) "$t" else "$t/$photoMode/${face()}/$editionFilter"
        if (t != Tool.PAGES) shelf = null
        if (kind != panelKind) {
            panelKind = kind
            panelBody.animate().cancel()
            panelBody.alpha = 0f
            panelBody.animate().alpha(1f).withLayer().setDuration(FOLIO_MOTION / 2).setInterpolator(FOLIO_EASE).start()
        }

        panelTitle.text = when {
            photoMode -> "调整照片"
            t == Tool.COVER -> "编辑封面"
            t == Tool.PAGES -> "管理页面"
            t == Tool.LAYOUT -> if (face() == 0) "内页排版" else "第 ${face()} 页排版"
            t == Tool.TEXT -> if (face() == 0) "封面文字" else "第 ${face()} 页文字"
            t == Tool.SURFACE -> "阅读台面"
            else -> "导出照片书"
        }

        when (t) {
            Tool.COVER -> {
                val c = book.cover
                if (adjustCover && c != null) photoControls(c, cover = true) else coverControls()
            }
            Tool.PAGES -> pagesControls()
            Tool.LAYOUT -> {
                val page = book.pages.getOrNull(face() - 1)
                val photo = page?.photos?.firstOrNull { it.id == selectedPhotoId }
                when {
                    page == null -> add(FolioUi.chip(context, "＋ 新增空白页") { addPage() })
                    photo != null -> photoControls(photo, page = page)
                    else -> pageControls(page)
                }
            }
            Tool.TEXT -> textControls()
            Tool.SURFACE -> surfaceControls()
            Tool.EXPORT -> exportControls()
        }
        panelScroll.post { panelScroll.scrollTo(0, if (kind == panelKind) prevY else 0) }
    }

    private fun add(v: View, top: Int = FolioPanelSpace.ITEM) =
        panelBody.addView(v, lp(-1, -2) { topMargin = context.fSpace(top) })

    private fun addBleed(v: View, top: Int = FolioPanelSpace.ITEM) = panelBody.addView(v, lp(-1, -2) {
        topMargin = context.fSpace(top)
        marginStart = -context.fSpace(FolioPanelSpace.INSET)
        marginEnd = -context.fSpace(FolioPanelSpace.INSET)
    })

    private fun addWrap(v: View, top: Int = FolioPanelSpace.ITEM) =
        panelBody.addView(v, lp(-2, -2) { topMargin = context.fSpace(top) })

    private fun label(s: String, top: Int = FolioPanelSpace.ITEM + FolioPanelSpace.SECTION_LEAD) =
        addWrap(FolioUi.label(context, s), top)

    private fun hint(s: String, top: Int = FolioPanelSpace.ITEM) =
        addWrap(Glassy.text(context, s, 12f, FolioUi.TEXT_2).apply { setLineSpacing(0f, 1.3f) }, top)

    private fun chips(vararg items: Pair<String, () -> Unit>, danger: String? = null) = addBleed(FolioUi.scroller(context) {
        for ((s, run) in items) {
            addView(FolioUi.chip(context, s, danger = s == danger) { run() }, lp(-2, -2) { marginEnd = context.fSpace(Space.S) })
        }
    })

    private fun options(title: String, labels: List<String>, index: Int, pick: (Int) -> Unit) {
        label(title)
        addBleed(FolioUi.scroller(context) {
            for ((i, s) in labels.withIndex()) {
                addView(FolioUi.chip(context, s, on = i == index) { pick(i) }, lp(-2, -2) { marginEnd = context.fSpace(Space.S) })
            }
        }, FolioPanelSpace.ITEM)
    }

    private fun segments(labels: List<String>, index: Int, pick: (Int) -> Unit) =
        add(OneMoreGlass.LiquidTabs(context, labels, index) { pick(it) }.let { v ->
            FrameLayout(context).apply {
                clipChildren = false; clipToPadding = false
                addView(v, LayoutParams(-1, dp(context, 38f)))
            }
        })

    private fun switchRow(title: String, checked: Boolean, onToggle: (Boolean) -> Unit) =
        add(Glassy.row(context) {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 2f), dp(context, 4f), dp(context, 2f), dp(context, 4f))
            addView(Glassy.text(context, title, 14f, FolioUi.TEXT, Glassy.semibold), lp(0, -2, 1f))
            addView(OneMoreGlass.LiquidSwitch(context, checked, onToggle), lp(-2, -2))
        }, Space.S)

    private fun colors(title: String, value: BookColor?, fallbackColor: Int, set: (BookColor?) -> Unit) {
        label(title)
        addBleed(FolioUi.colors(context, value, fallbackColor) { set(it) }, FolioPanelSpace.ITEM)
    }

    private fun slider(title: String, min: Float, max: Float, value: Float, degrees: Boolean = false, set: (Float) -> Unit) =
        add(FolioSlider(context, title, min, max, value, { if (degrees) "${it.roundToInt()}°" else "${(it * 100).roundToInt()}%" }) { set(it) }, Space.XS)

    private fun fold(key: String, title: String, body: () -> Unit) {
        val open = key in folds
        add(Glassy.row(context) {
            addView(Glassy.text(context, title, 14f, FolioUi.TEXT, Glassy.semibold), lp(0, -2, 1f))
            addView(Glassy.text(context, if (open) "收起" else "展开 ›", 12f, FolioUi.TEXT_2))
            setPadding(0, context.fSpace(Space.S), 0, context.fSpace(Space.XS))
            setOnClickListener { Haptics.tick(this); if (!folds.remove(key)) folds += key; buildPanel() }
        }, Space.M)
        if (open) body()
    }

    // --- 1. 封面 Panel (Original controls + 44 Preset Templates!) ------------------------------

    private fun coverControls() {
        val a = context
        add(FolioUi.field(a, "照片书名称", book.title) { update { book.title = it } }, Space.XS)
        add(FolioUi.field(a, "副标题或作者", book.subtitle) { update { book.subtitle = it } })
        if (book.coverLayout != CoverLayout.TEXT) {
            if (book.cover == null) chips("选择封面照片" to { ui.requestPhotos(2, false) })
            else chips(
                "更换照片" to { ui.requestPhotos(2, false) },
                "调整图片" to { adjustCover = true; buildPanel() },
                "移除" to { update(rebuild = true) { book.cover = null } },
                danger = "移除",
            )
        }

        // NEW: 44 Preset Templates right inside Cover Panel with category filter chips!
        label("预设模板 (${FolioCatalog.items.size})")
        addBleed(FolioUi.scroller(a) {
            val cats = listOf("" to "全部") + FolioCatalog.sections.toList()
            for ((k, lbl) in cats) {
                addView(FolioUi.chip(a, lbl, on = editionFilter == k) {
                    editionFilter = k; buildPanel()
                }, lp(-2, -2) { marginEnd = a.fSpace(Space.S) })
            }
        }, Space.XS)
        val filteredEditions = FolioCatalog.items.filter { editionFilter.isEmpty() || it.section == editionFilter }
        addBleed(FolioUi.scroller(a) {
            for (ed in filteredEditions) {
                addView(FolioUi.Tile(a, ed.title, book.editionID == ed.id, 66f, 88f, FolioUi.editionArt(ed)).apply {
                    setOnClickListener { Haptics.tick(this); update(rebuild = true) { book.installEdition(ed) } }
                })
            }
        }, Space.XS)

        if (store.templates.isNotEmpty()) {
            label("我的模板")
            addBleed(FolioUi.scroller(a) {
                for (t in store.templates) {
                    addView(FolioUi.chip(a, t.name, on = book.savedTemplate == t.id) {
                        update(rebuild = true) { t.apply(book) }
                    }, lp(-2, -2) { marginEnd = a.fSpace(Space.S) })
                }
            }, FolioPanelSpace.ITEM)
        }

        label("封面版式")
        segments(CoverLayout.entries.map { it.title }, book.coverLayout.ordinal) {
            update(rebuild = true) { book.coverLayout = CoverLayout.entries[it] }
        }
        label("装帧方式")
        segments(BookBinding.entries.map { it.title }, book.binding.ordinal) {
            update(rebuild = true) {
                val picked = BookBinding.entries[it]
                book.binding = picked
                if (picked == BookBinding.CLOTH && book.coverMaterial == CoverMaterial.PAPER) book.coverMaterial = CoverMaterial.CLOTH
            }
        }
        colors("封面颜色", book.coverColor, book.coverPaper) { c -> update(rebuild = true) { book.coverColor = c } }
        options("封面材质", CoverMaterial.entries.map { it.title }, book.coverMaterial.ordinal) {
            update(rebuild = true) { book.coverMaterial = CoverMaterial.entries[it] }
        }

        fold("print_marks", "印刷细节与全书配色") {
            switchRow("显示封面印记", book.showCoverMarks) { v -> update { book.showCoverMarks = v } }
            switchRow("显示页脚", book.showFooters) { v -> update { book.showFooters = v } }
            colors("内页纸色", book.paperColor, book.style.paper) { c -> update(rebuild = true) { book.paperColor = c } }
            colors("内页文字颜色", book.inkColor, book.paperColor?.contrastInk ?: book.style.ink) { c -> update(rebuild = true) { book.inkColor = c } }
        }

        label("全书纸色")
        segments(BookStyle.entries.map { it.title }, book.style.ordinal) { update { book.style = BookStyle.entries[it] } }
        options("全书纸张材质", PaperMaterial.entries.map { it.title }, book.material.ordinal) {
            update(rebuild = true) { book.material = PaperMaterial.entries[it] }
        }
        label("经典版式模板")
        addBleed(FolioUi.scroller(a) {
            for (t in BookTemplate.entries) {
                addView(FolioUi.Tile(a, t.title, book.editionID == null && book.savedTemplate == null && book.template == t, 96f, 72f, FolioUi.templateArt(t)).apply {
                    setOnClickListener { Haptics.tick(this); update(rebuild = true) { book.editionID = null; book.applyTemplate(t) } }
                })
            }
        }, FolioPanelSpace.ITEM)
    }

    // --- 2. 页面 Panel (Original FolioPageShelf with drag reorder & drag-up delete!) -----------

    private fun updateDragBin(liftedPage: Int, overBin: Boolean) {
        dragBin.animate().cancel()
        if (liftedPage <= 0) {
            if (dragBin.visibility == VISIBLE) {
                dragBin.animate().alpha(0f).translationY(dp(context, 8f).toFloat()).setDuration(180L).setInterpolator(FOLIO_EASE)
                    .withEndAction { dragBin.visibility = GONE }.start()
            }
            return
        }
        dragBin.text = if (overBin) "松手删除第 $liftedPage 页" else "拖到这里删除"
        dragBin.background = FolioUi.fill(context, 999f, if (overBin) 0xd9ff453a.toInt() else 0x55ff453a)
        if (dragBin.visibility != VISIBLE) {
            dragBin.visibility = VISIBLE; dragBin.alpha = 0f; dragBin.translationY = dp(context, 8f).toFloat()
            dragBin.animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(FOLIO_EASE).start()
        }
    }

    private fun pagesControls() {
        val a = context
        addBleed(HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER
            isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(a.fSpace(Space.M))
            clipChildren = false; clipToPadding = false
            val pad = a.fSpace(FolioPanelSpace.INSET)
            setPadding(pad, 0, pad, 0)
            addView(
                FolioPageShelf(
                    a, book.pages.size, face(), { i -> thumbOf(i) },
                    onTap = { i -> shelf?.selected = i; goToPage(i) },
                    onAdd = { addPage() },
                    onMove = { from, to -> movePageTo(from, to) },
                    onDelete = { i -> deletePage(i) },
                    onDragBin = { lifted, over -> updateDragBin(lifted, over) },
                ).also { shelf = it },
            )
        }, FolioPanelSpace.ITEM)
        chips(
            "编辑这一页" to { setTool(if (face() == 0) Tool.COVER else Tool.LAYOUT) },
            "＋ 批量添照片页" to { ui.requestPhotos(4, true) },
        )
        hint("点一页去看它；长按拖动调整顺序，拖到上方删除。")
    }

    private fun addPage() {
        update(rebuild = true) {
            val layout = if (book.editionID != null) PageLayout.EDITION else (book.template?.layout(book.pages.size) ?: PageLayout.GRID)
            book.pages += BookPage(layout = layout)
        }
        goToPage(book.pages.size)
    }

    private fun movePageTo(from: Int, to: Int) {
        if (from - 1 !in book.pages.indices) return
        update(rebuild = true) {
            val moved = book.pages.removeAt(from - 1)
            book.pages.add((to - 1).coerceIn(0, book.pages.size), moved)
        }
        goToPage(to.coerceIn(1, book.pages.size))
    }

    private fun deletePage(pageNum: Int) {
        val idx = pageNum - 1
        if (idx !in book.pages.indices) return
        if (book.pages.size <= 1) { ui.toast("至少保留一页内页"); return }
        FolioGlass.confirmSheet(context, "移除第 $pageNum 页？", "移除后该页排版会被删除，相册原图不受影响。", "移除页面", true) {
            update(rebuild = true) { book.pages.removeAt(idx) }
            goToPage(min(pageNum, book.pages.size))
        }
    }

    // --- 3. 排版 Panel (Original pageControls + inline photoControls) --------------------------

    private fun pageControls(page: BookPage) {
        val a = context
        label("照片排版", Space.XS)
        segments(PageLayout.entries.map { it.title }, page.layout.ordinal) {
            update { page.layout = PageLayout.entries[it] }
        }
        label("纸色")
        segments(listOf("跟随全书") + BookStyle.entries.map { it.title.take(2) }, page.paper?.ordinal?.plus(1) ?: 0) {
            update { page.paper = if (it == 0) null else BookStyle.entries[it - 1] }
        }
        colors("本页颜色", page.paperColor, book.paper(page)) { c -> update(rebuild = true) { page.paperColor = c } }
        options("本页材质", listOf("跟随全书") + PaperMaterial.entries.map { it.title }, page.material?.ordinal?.plus(1) ?: 0) {
            update(rebuild = true) { page.material = if (it == 0) null else PaperMaterial.entries[it - 1] }
        }
        add(FolioUi.field(a, "添加图注", page.caption, lines = 3) { update { page.caption = it } }, Space.L)
        add(Glassy.row(a) {
            addView(Glassy.text(a, "照片 ${page.photos.size} / 9", 13f, FolioUi.TEXT, Glassy.semibold), lp(0, -2, 1f))
            if (page.photos.size < 9) addView(FolioUi.chip(a, "＋ 添加照片") { ui.requestPhotos(5, true) })
        }, Space.L)
        if (page.photos.isNotEmpty()) {
            addBleed(FolioUi.scroller(a) {
                for ((i, ph) in page.photos.withIndex()) {
                    addView(ImageView(a).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 10 * resources.displayMetrics.density)
                        }
                        setImageBitmap(store.image(ph.image, 160))
                        contentDescription = "调整第 ${i + 1} 张照片"
                        Style.pressable(this)
                        setOnClickListener {
                            Haptics.tick(this)
                            selectionIndex = i
                            selectedPhotoId = ph.id
                            buildPanel()
                        }
                    }, lp(a.fSpace(Space.BUTTON), a.fSpace(Space.BUTTON)) { marginEnd = a.fSpace(Space.S) })
                }
            }, FolioPanelSpace.ITEM)
            hint("点照片调整它的裁切、边缘过渡与相框。", Space.S)
        }
    }

    private fun photoControls(photo: BookPhoto, cover: Boolean = false, page: BookPage? = null) {
        chips("手势裁切与旋转" to { cropView(photo) }, "重置裁切" to {
            update(rebuild = true) { photo.zoom = 1f; photo.x = 0f; photo.y = 0f; photo.rotation = 0f }
        })
        slider("缩放", 1f, 4f, photo.zoom) { v -> update { photo.zoom = v } }
        slider("水平位置", -1f, 1f, photo.x) { v -> update { photo.x = v } }
        slider("垂直位置", -1f, 1f, photo.y) { v -> update { photo.y = v } }
        slider("旋转", -180f, 180f, photo.rotation, degrees = true) { v -> update { photo.rotation = v } }

        options("图片边缘过渡", PhotoEdge.entries.map { it.title }, photo.edge.ordinal) {
            update(rebuild = true) { photo.edge = PhotoEdge.entries[it] }
        }
        if (photo.edge != PhotoEdge.ORIGINAL) {
            slider("过渡强度", 0.12f, 1f, photo.edgeAmount) { v -> update { photo.edgeAmount = v } }
        }

        fold("finish", "相框与不透明度") {
            segments(Finish.entries.map { it.title }, photo.finish.ordinal) { update { photo.finish = Finish.entries[it] } }
            slider("不透明度", 0.1f, 1f, photo.opacity) { v -> update { photo.opacity = v } }
        }

        if (cover) {
            chips("替换封面照片" to { ui.requestPhotos(2, false) })
        } else if (page != null) {
            val i = page.photos.indexOf(photo)
            chips(
                "替换" to { selectionIndex = i.coerceAtLeast(0); ui.requestPhotos(2, false) },
                "‹ 前移" to { if (i > 0) update(rebuild = true) { Collections.swap(page.photos, i, i - 1); selectionIndex = i - 1 } },
                "后移 ›" to { if (i in 0 until page.photos.lastIndex) update(rebuild = true) { Collections.swap(page.photos, i, i + 1); selectionIndex = i + 1 } },
                "移除照片" to { update(rebuild = true) { page.photos.remove(photo); selectedPhotoId = null } },
                danger = "移除照片",
            )
        }
    }

    // --- 4. 文字 Panel (NEW Unified LetterStudio Embedded Seamlessly!) -------------------------

    private fun textControls() {
        val act = context as? Activity ?: return
        val idx = face()
        val page = book.pages.getOrNull(idx - 1)
        val initialJson = page?.letterLayers ?: book.coverLetterLayers
        val preview = pageBitmaps[idx] ?: thumbOf(idx)
        val letterPanel = LetterSectionPanel(
            activity = act,
            initialLayersJson = initialJson,
            canvasW = 768f,
            canvasH = 768f / BookArt.RATIO,
            previewThumb = preview,
            onLayersChanged = { json ->
                update {
                    val p = book.pages.getOrNull(idx - 1)
                    if (p != null) p.letterLayers = json else book.coverLetterLayers = json
                }
            },
            onClose = { setTool(null) },
            embedded = true,
        )
        add(letterPanel, Space.XS)
    }

    // --- 5. 台面 Panel (Original surfaceControls with high-contrast default) -------------------

    private fun surfaceControls() {
        val a = context
        val activeSurface = color(book.surface)
        add(Glassy.row(a) {
            for (s in Surface.entries) {
                val on = book.deskColor == null && activeSurface == s
                addView(
                    FolioUi.Tile(a, s.title, on, 88f, 40f) { cv, r ->
                        cv.drawRect(r, Paint().apply {
                            shader = LinearGradient(r.left, r.top, r.right, r.bottom, s.light, s.dark, Shader.TileMode.CLAMP)
                        })
                    }.apply {
                        setOnClickListener { Haptics.tick(this); update(rebuild = true) { book.surface = s; book.deskColor = null } }
                    },
                    lp(0, -2, 1f),
                )
            }
        }, Space.XS)
        colors("自定义台面", book.deskColor, activeSurface.light) { c -> update(rebuild = true) { book.deskColor = c } }
        label("阅读视图")
        segments(listOf("单页近读", "双页跨页"), if (single) 0 else 1) {
            val wantSingle = it == 0
            if (wantSingle != single && !busyTurn) {
                val old = face(); single = wantSingle
                current = pages().indexOfFirst { p -> p.right == old || p.left == old }.coerceAtLeast(0)
                paintStrip(); paintPager(); rest()
            }
        }
    }

    // --- 6. 导出 Panel (Original exportControls inline with Liquid Glass CTA!) -----------------

    private fun exportCta(labelText: String, enabled: Boolean): View {
        val a = context
        val tv = Glassy.text(a, labelText, 15f, 0xffffffff.toInt(), Glassy.bold).apply { gravity = Gravity.CENTER }
        val drop = FrameLayout(a).apply {
            addView(ImageView(a).apply { setImageDrawable(Icon(Icon.Kind.SHARE, 0xffffffff.toInt(), 1.9f)) },
                LayoutParams(dp(a, 18f), dp(a, 18f), Gravity.CENTER))
        }
        return OneMoreGlass.actionButton(a, FolioUi.OBSIDIAN, pullable = false).apply {
            isClickable = enabled
            alpha = if (enabled) 1f else 0.45f
            bodyChild = tv; dropletChild = drop
            addView(tv, LayoutParams(-2, -2, Gravity.CENTER))
            addView(drop, LayoutParams(a.fSpace(Space.BUTTON), a.fSpace(Space.BUTTON), Gravity.END or Gravity.CENTER_VERTICAL))
            setOnClickListener {
                if (!enabled) return@setOnClickListener
                Haptics.confirm(this)
                mergeDroplet()
                postDelayed({ runExport() }, 140L)
            }
        }
    }

    private fun exportControls() {
        val a = context
        val all = (0..book.pages.size).toMutableSet()
        val chosen = exportPages?.also { it.retainAll(all) } ?: all.also { exportPages = it }
        segments(BookExport.Kind.entries.map { it.title }, exportKind.ordinal) {
            exportKind = BookExport.Kind.entries[it]; buildPanel()
        }
        addWrap(Glassy.text(a, exportKind.detail, 12f, FolioUi.TEXT_2), Space.S)
        if (exportKind == BookExport.Kind.JPG) switchRow("高清画质", exportHigh) { exportHigh = it }
        if (exportKind == BookExport.Kind.BOOK) {
            val photos = (listOfNotNull(book.cover?.image) + book.pages.flatMap { p -> p.photos.map { it.image } }).distinct().size
            addWrap(Glassy.text(a, "共 ${book.pages.size} 页、$photos 张照片 · 整本书一起打包", 13f, FolioUi.TEXT, Glassy.semibold), Space.L)
            panelBody.addView(exportCta(busyExport ?: "生成并分享", busyExport == null), lp(-1, a.fSpace(Space.BUTTON)) { topMargin = a.fSpace(Space.L) })
            return
        }
        add(Glassy.row(a) {
            addView(Glassy.text(a, "页面 · ${chosen.size} / ${all.size}", 13f, FolioUi.TEXT, Glassy.semibold), lp(0, -2, 1f))
            addView(FolioUi.chip(a, if (chosen.size == all.size) "全不选" else "全选") {
                if (chosen.size == all.size) chosen.clear() else chosen.addAll(all); buildPanel()
            })
        }, Space.L)
        val thumbPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        addBleed(FolioUi.scroller(a) {
            for (i in 0..book.pages.size) {
                addView(
                    FolioUi.Tile(a, if (i == 0) "封面" else "第 $i 页", i in chosen, 44f, 58.7f) { cv, r ->
                        thumbOf(i)?.let { cv.drawBitmap(it, null, r, thumbPaint) }
                    }.apply {
                        setOnClickListener { Haptics.tick(this); if (!chosen.remove(i)) chosen += i; buildPanel() }
                    }.also { exportTiles += it },
                )
            }
        }, FolioPanelSpace.ITEM)
        val ctaLabel = busyExport ?: if (exportKind == BookExport.Kind.JPG) "存进相册" else "生成并分享"
        panelBody.addView(exportCta(ctaLabel, busyExport == null && chosen.isNotEmpty()), lp(-1, a.fSpace(Space.BUTTON)) { topMargin = a.fSpace(Space.L) })
    }

    private fun runExport() {
        val chosen = exportPages?.sorted().orEmpty()
        if (busyExport != null || (chosen.isEmpty() && exportKind != BookExport.Kind.BOOK)) return
        save()
        val kind = exportKind; val high = exportHigh
        val snapshot = book.copyDeep()
        busyExport = "正在生成 ${kind.title}"; buildPanel()
        val progress: (Float) -> Unit = { f ->
            main.post {
                if (!closed) {
                    busyExport = "正在生成 ${kind.title} · ${(f * 100).roundToInt()}%"
                    if (tool == Tool.EXPORT) buildPanel()
                }
            }
        }
        ui.worker.execute {
            val result = runCatching {
                when (kind) {
                    BookExport.Kind.JPG -> BookExport.jpg(context, snapshot, chosen, high, progress)
                    BookExport.Kind.PDF -> BookExport.pdf(context, snapshot, chosen, progress).also { FolioVerify.pdf(it) }
                    BookExport.Kind.MP4 -> BookExport.mp4(context, snapshot, chosen, progress).also { FolioVerify.mp4(it) }
                    BookExport.Kind.BOOK -> BookFile.write(context, snapshot, progress).also { FolioVerify.book(it) }
                }
            }
            main.post {
                if (closed) return@post
                busyExport = null
                if (tool == Tool.EXPORT) buildPanel()
                val value = result.getOrNull()
                when {
                    result.isFailure -> ui.toast("导出失败：${result.exceptionOrNull()?.message ?: "请重试"}")
                    value is Int -> ui.toast(if (value == chosen.size) "已存进相册 · $value 页" else "已存 $value 页，${chosen.size - value} 页没存上")
                    value is File -> ui.showShare(value, when (kind) {
                        BookExport.Kind.PDF -> "application/pdf"
                        BookExport.Kind.BOOK -> BookFile.MIME
                        else -> "video/mp4"
                    })
                }
            }
        }
    }

    // --- Helpers: Save Template, Crop Gesture Sheet, Photo Callbacks ---------------------------

    private fun saveTemplate() {
        FolioGlass.inputSheet(context, "存为模板", "保存配色和图文版式，新建照片书时可以选它", book.displayTitle) { raw ->
            val name = raw.trim()
            if (name.isNotEmpty()) {
                runCatching { store.saveTemplate(name, book) }
                    .onSuccess { ui.toast("已存到我的模板"); if (tool == Tool.COVER) buildPanel() }
                    .onFailure { ui.toast("无法保存模板") }
            }
        }
    }

    private fun cropView(photo: BookPhoto) {
        var x = photo.x; var y = photo.y; var z = photo.zoom; var r = photo.rotation
        val bmp = store.image(photo.image, 780) ?: return
        val view = object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            var oldX = 0f; var oldY = 0f; var span = 0f; var angle = 0f
            override fun onDraw(c: Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                val fit = max(w / bmp.width, h / bmp.height) * z
                val bw = bmp.width * fit; val bh = bmp.height * fit
                c.drawColor(ui.paper); c.save()
                c.translate(w / 2 + x * max(0f, (bw - w) / 2), h / 2 + y * max(0f, (bh - h) / 2))
                c.rotate(r)
                c.drawBitmap(bmp, null, RectF(-bw / 2, -bh / 2, bw / 2, bh / 2), paint)
                c.restore()
                paint.color = 0xbfffffff.toInt(); paint.strokeWidth = 1f
                repeat(2) { i -> val a = (i + 1) / 3f; c.drawLine(w * a, 0f, w * a, h, paint); c.drawLine(0f, h * a, w, h * a, paint) }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (e.pointerCount > 1) {
                    val dx = e.getX(1) - e.getX(0); val dy = e.getY(1) - e.getY(0)
                    val d = hypot(dx, dy)
                    val a = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                    if (e.actionMasked == MotionEvent.ACTION_MOVE && span > 1f) {
                        z = (z * d / span).coerceIn(1f, 4f)
                        r = (r + (a - angle + 540f) % 360f - 180f).coerceIn(-180f, 180f)
                    }
                    span = d; angle = a
                } else if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                    x = (x + 2 * (e.x - oldX) / width).coerceIn(-1f, 1f)
                    y = (y + 2 * (e.y - oldY) / height).coerceIn(-1f, 1f)
                } else span = 0f
                oldX = e.x; oldY = e.y; invalidate(); return true
            }
        }.apply { contentDescription = "裁切画板" }
        val wrap = ui.col().apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, ui.dp(16).toFloat()) }
            }
            addView(view, ui.lp(-1, 310))
        }
        var closeRef: (() -> Unit)? = null
        val footer = ui.row()
        footer.addView(FolioGlass.pillBtn(context, "取消", false) { closeRef?.invoke() }, LinearLayout.LayoutParams(0, ui.dp(44), 1f).apply { marginEnd = ui.dp(10) })
        footer.addView(FolioGlass.pillBtn(context, "应用", true) {
            closeRef?.invoke()
            update(rebuild = true) { photo.x = x; photo.y = y; photo.zoom = z; photo.rotation = r }
        }, LinearLayout.LayoutParams(0, ui.dp(44), 1f))
        val (_, dismiss) = FolioGlass.sheet(context, "裁切与旋转", wrap, footer)
        closeRef = dismiss
    }

    fun replacePhoto(photo: BookPhoto) {
        update(rebuild = true) {
            if (face() == 0) {
                book.cover?.let { photo.copyStyleFrom(it) }
                book.cover = photo
            } else {
                val p = book.pages.getOrNull(face() - 1)
                if (p != null) {
                    val i = selectionIndex.coerceIn(0, max(0, p.photos.lastIndex))
                    if (p.photos.isEmpty()) p.photos.add(photo)
                    else { photo.copyStyleFrom(p.photos[i]); p.photos[i] = photo }
                }
            }
        }
    }

    fun appendPhotos(photos: List<BookPhoto>) {
        update(rebuild = true) {
            val p = face()
            book.pages.addAll(p.coerceIn(0, book.pages.size), photos.map { BookPage(layout = PageLayout.EDITION, photos = mutableListOf(it)) })
        }
    }

    fun addPhotosToCurrentPage(photos: List<BookPhoto>) {
        update(rebuild = true) {
            val p = book.pages.getOrNull(face() - 1) ?: return@update
            val cap = max(0, 9 - p.photos.size)
            if (cap > 0) p.photos.addAll(photos.take(cap))
        }
    }
}
