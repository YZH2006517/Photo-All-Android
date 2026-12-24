package org.photoall.film.archive

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.photoall.film.engine.DevelopOptions
import org.photoall.film.engine.FilmEngine
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.OneMoreGlass
import org.photoall.film.ui.Style
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Two repeatable, interactive Darkroom Tools completely isolated inside [org.photoall.film.archive]:
 * 1. 双卷对比台 (Real Vulkan FilmEngine A/B split-screen on user's own photo, a full-screen
 *    Liquid Glass studio: GlassCard / GlassTabs / GlassButton / GlassActionButton from OneMoreGlass)
 * 2. 胶片盲盒 (3-reel mechanical roulette + active quest)
 */
object ArchiveTools {

    private fun headerRow(context: Context, tag: String, accent: Int, onClose: () -> Unit): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = tag; textSize = 11f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(accent); letterSpacing = 0.08f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x1affffff) }
                addView(ImageView(context).apply { setImageDrawable(Icon(Icon.Kind.CROSS, ArchiveTheme.INK_IVORY, 2f)) },
                    FrameLayout.LayoutParams(dp(16f), dp(16f), Gravity.CENTER))
                isClickable = true; Style.pressable(this)
                setOnClickListener { onClose() }
            }, LinearLayout.LayoutParams(dp(32f), dp(32f)))
        }
    }

    private fun chipGroup(
        context: Context,
        labels: List<String>,
        accent: Int,
        initial: Int,
        onPick: (Int) -> Unit,
    ): Pair<View, (Int) -> Unit> {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        val row = LinearLayout(context)
        val views = mutableListOf<TextView>()
        fun paint(sel: Int) {
            views.forEachIndexed { i, tv ->
                val on = i == sel
                tv.setTextColor(if (on) ArchiveTheme.BG_OBSIDIAN else ArchiveTheme.INK_MUTED)
                tv.typeface = Typeface.create("sans-serif", if (on) Typeface.BOLD else Typeface.NORMAL)
                tv.background = GradientDrawable().apply {
                    setColor(if (on) accent else 0x16ffffff)
                    cornerRadius = 999f * d
                }
            }
        }
        labels.forEachIndexed { i, text ->
            val tv = TextView(context).apply {
                this.text = text; textSize = 12f; gravity = Gravity.CENTER
                setPadding(dp(12f), 0, dp(12f), 0)
                isClickable = true; Style.pressable(this)
                setOnClickListener { Haptics.tick(this); paint(i); onPick(i) }
            }
            views += tv
            row.addView(tv, LinearLayout.LayoutParams(-2, dp(30f)).apply { if (i > 0) marginStart = dp(6f) })
        }
        paint(initial)
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row)
        }
        return scroll to ::paint
    }

    // ============================================================================================
    // TOOL 1: 双卷对比台 (Real Vulkan FilmEngine A/B Split-Screen on User's Own Photo)
    // ============================================================================================

    /** One side of 双卷对比台: a film, its paper (null 随胶卷, -1 直扫, else a paper index) and exposure. */
    private class CompareSide(var film: Int, var paper: Int? = null, var ev: Float = 0f) {
        fun key(src: Bitmap) = "${System.identityHashCode(src)}|$film|$paper|$ev"
    }

    /** The paper a side was compared with, onto the camera after its film was loaded. */
    fun applyComparePaper(store: org.photoall.film.settings.SettingsStore, paper: Int?) {
        when {
            paper == null -> Unit
            paper < 0 -> store[org.photoall.film.settings.Settings.PRINT_ON] = 0f
            else -> {
                store[org.photoall.film.settings.Settings.PRINT_ON] = 1f
                store["paper"] = paper.toFloat()
            }
        }
    }

    fun showDualCompare(
        activity: Activity,
        requestPickPhoto: ((Uri) -> Unit) -> Unit,
        onLoadAndShoot: (FilmDossier, Int?) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        // the spacing system (ui/Space): every gap below is one of its steps
        val G = org.photoall.film.ui.Space
        fun sp(step: Int) = dp(step.toFloat())
        fun lp(w: Int, h: Int, weight: Float = 0f, build: LinearLayout.LayoutParams.() -> Unit = {}) =
            LinearLayout.LayoutParams(w, h, weight).apply(build)
        val ink = 0xff0b0b0c.toInt()
        val ink2 = 0xff5a5a62.toInt()
        val obsidian = 0xff171717.toInt()
        lateinit var dialog: Dialog
        val main = Handler(Looper.getMainLooper())
        val worker = Executors.newSingleThreadExecutor()
        var engine: FilmEngine? = null
        var closed = false
        val jobGen = AtomicInteger(0)

        val dossiers = listOfNotNull(
            ArchiveCatalog.findBest("portra 400"),
            ArchiveCatalog.findBest("gold 200"),
            ArchiveCatalog.findBest("cinestill-800t"),
            ArchiveCatalog.findBest("fuji-velvia-50"),
            ArchiveCatalog.findBest("ilford-hp5-plus"),
            ArchiveCatalog.findBest("kodak-trix-400tx"),
            ArchiveCatalog.findBest("kodak-portra-400nc"),
            ArchiveCatalog.findBest("fuji-natura-1600"),
            ArchiveCatalog.findBest("harman-phoenix-200"),
            ArchiveCatalog.findBest("fuji-acros-100-ii"),
            ArchiveCatalog.findBest("ektar"),
            ArchiveCatalog.findBest("c200"),
        ).distinctBy { it.id }
        val papers = runCatching { FilmEngine.papers }.getOrDefault(emptyList())
        val paperNames = papers.map { org.photoall.film.settings.LookFamilies.paperName(it) }
        // paper chips: 随胶卷, 直扫, then every paper
        val paperLabels = listOf("随胶卷", "直扫") + paperNames
        fun paperOfChip(i: Int): Int? = when (i) { 0 -> null; 1 -> -1; else -> i - 2 }
        fun chipOfPaper(p: Int?): Int = when { p == null -> 0; p < 0 -> 1; else -> p + 2 }

        val sides = arrayOf(CompareSide(0), CompareSide(2.coerceAtMost(dossiers.lastIndex)))
        var editing = 0
        var srcBmp: Bitmap = makeSampleSceneBitmap()
        val shown = arrayOfNulls<Bitmap>(2)
        val shownKey = arrayOfNulls<String>(2)
        var splitFrac = 0.5f

        // the gallery-white studio the glass refracts (OneMoreGlass), the one before it put back on close
        val previousBackdrop = OneMoreGlass.currentStageBackdrop()
        var stageBmp: Bitmap? = null

        fun tag(s: CompareSide): String {
            val film = dossiers[s.film].canisterTitle
            val paper = when (val p = s.paper) { null -> ""; -1 -> " · 直扫"; else -> " · ${paperNames.getOrElse(p) { "" }}" }
            val ev = if (s.ev == 0f) "" else " · %+.1f".format(s.ev)
            return film + ev + paper // EV before the paper: a long paper name is the part cut
        }

        val statusTv = TextView(activity).apply {
            text = "正在冲洗对比图…"; textSize = 12f; setTextColor(ink2)
            gravity = Gravity.CENTER
        }

        // ---- the split picture: A left, B right, a handle to drag between them -------------------
        val splitView = object : View(activity) {
            private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
            private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xf2ffffff.toInt(); strokeWidth = 2f * d }
            private val lineShade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000; strokeWidth = 4f * d }
            private val knobShade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2e000000 }
            private val knobP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xf7ffffff.toInt() }
            private val arrowP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink; style = Paint.Style.STROKE; strokeWidth = 1.8f * d
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }
            private val badgeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xe6ffffff.toInt() }
            private val markP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = obsidian }
            private val markTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 10.5f * d; typeface = Typeface.create(Typeface.DEFAULT, 700, false); color = 0xffffffff.toInt()
                textAlign = Paint.Align.CENTER
            }
            private val txtP = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 11.5f * d; typeface = Typeface.create(Typeface.DEFAULT, 600, false); color = ink
                textAlign = Paint.Align.LEFT
            }
            private val dst = Rect(); private val srcR = Rect()
            private val arrow = Path()
            private var lastSnapped = false

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        var f = (ev.x / width.coerceAtLeast(1)).coerceIn(0.06f, 0.94f)
                        val nearMid = abs(f - 0.5f) < 0.025f
                        if (nearMid) {
                            f = 0.5f
                            if (!lastSnapped) { Haptics.tick(this); lastSnapped = true }
                        } else lastSnapped = false
                        splitFrac = f
                        invalidate()
                        return true
                    }
                }
                return super.onTouchEvent(ev)
            }

            override fun onDraw(c: Canvas) {
                val wf = width; val hf = height
                if (wf <= 4 || hf <= 4) return
                fun drawFit(bmp: Bitmap, clipLeft: Int, clipRight: Int) {
                    val scale = max(wf.toFloat() / bmp.width, hf.toFloat() / bmp.height)
                    val dw = (bmp.width * scale).roundToInt()
                    val dh = (bmp.height * scale).roundToInt()
                    val ox = (wf - dw) / 2; val oy = (hf - dh) / 2
                    srcR.set(0, 0, bmp.width, bmp.height)
                    dst.set(ox, oy, ox + dw, oy + dh)
                    c.save()
                    c.clipRect(clipLeft, 0, clipRight, hf)
                    c.drawBitmap(bmp, srcR, dst, bmpP)
                    c.restore()
                }
                val sx = (wf * splitFrac).roundToInt()
                drawFit(shown[0] ?: srcBmp, 0, sx)
                drawFit(shown[1] ?: srcBmp, sx, wf)

                val x = sx.toFloat()
                c.drawLine(x, 0f, x, hf.toFloat(), lineShade)
                c.drawLine(x, 0f, x, hf.toFloat(), lineP)
                val cy = hf * 0.5f
                val r = 17f * d
                c.drawCircle(x, cy + 1.5f * d, r + 1f * d, knobShade)
                c.drawCircle(x, cy, r, knobP)
                arrow.reset()
                val a = 4f * d
                arrow.moveTo(x - 3f * d, cy - a); arrow.lineTo(x - 3f * d - a, cy); arrow.lineTo(x - 3f * d, cy + a)
                arrow.moveTo(x + 3f * d, cy - a); arrow.lineTo(x + 3f * d + a, cy); arrow.lineTo(x + 3f * d, cy + a)
                c.drawPath(arrow, arrowP)

                // a badge per side: its letter in a dark dot, then film · paper · EV (cut to half the width)
                fun drawBadge(letter: String, text: String, leftAligned: Boolean) {
                    val bh = 26f * d
                    val dot = bh - 6f * d
                    val room = wf * 0.5f - 16f * d - dot - 18f * d
                    val shownText = android.text.TextUtils.ellipsize(text, txtP, room, android.text.TextUtils.TruncateAt.END).toString()
                    val bw = 3f * d + dot + 7f * d + txtP.measureText(shownText) + 11f * d
                    val bx = if (leftAligned) G.M * d else wf - bw - G.M * d
                    val by = G.M * d
                    c.drawRoundRect(bx, by, bx + bw, by + bh, bh / 2, bh / 2, badgeP)
                    val dcx = bx + 3f * d + dot / 2; val dcy = by + bh / 2
                    c.drawCircle(dcx, dcy, dot / 2, markP)
                    val mf = markTxt.fontMetrics
                    c.drawText(letter, dcx, dcy - (mf.ascent + mf.descent) / 2, markTxt)
                    val fm = txtP.fontMetrics
                    c.drawText(shownText, bx + 3f * d + dot + 7f * d, dcy - (fm.ascent + fm.descent) / 2, txtP)
                }
                drawBadge("A", tag(sides[0]), true)
                drawBadge("B", tag(sides[1]), false)
            }
        }.apply {
            background = GradientDrawable().apply { setColor(0xff1a1a1c.toInt()); cornerRadius = 22f * d }
            clipToOutline = true
        }

        // ---- chips: a GlassButton each, the chosen one tinted obsidian, straight on the studio --------
        fun chipRow(labels: List<String>, selected: () -> Int, onPick: (Int) -> Unit): Pair<View, () -> Unit> {
            val row = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false
                setPadding(sp(G.GUTTER), sp(G.XS), sp(G.GUTTER), sp(G.S))
            }
            val scroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                clipChildren = false; clipToPadding = false
                addView(row)
            }
            fun fill() {
                row.removeAllViews()
                val sel = selected()
                labels.forEachIndexed { i, text ->
                    val on = i == sel
                    val chip = (if (on) OneMoreGlass.tintedPill(activity, obsidian, pullable = false)
                        else OneMoreGlass.clearPill(activity, pill = true, tintAlpha = 0.10f, pullable = false)).apply {
                        isClickable = true; contentDescription = text
                        addView(TextView(activity).apply {
                            this.text = text; textSize = 13.5f; gravity = Gravity.CENTER; maxLines = 1
                            typeface = Typeface.create(Typeface.DEFAULT, if (on) 700 else 600, false)
                            setTextColor(if (on) 0xffffffff.toInt() else ink)
                            setPadding(sp(G.L), 0, sp(G.L), 0)
                        }, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
                        setOnClickListener { if (i != selected()) { Haptics.tick(this); onPick(i) } }
                    }
                    row.addView(chip, lp(-2, sp(G.X4)) { if (i > 0) marginStart = sp(G.S) })
                }
                row.post {
                    val v = row.getChildAt(sel) ?: return@post
                    val target = (v.left - (scroll.width - v.width) / 2).coerceAtLeast(0)
                    scroll.smoothScrollTo(target, 0)
                }
            }
            fill()
            return scroll to ::fill
        }

        val shootA = TextView(activity)
        val shootB = TextView(activity)

        fun renderPair() {
            val gen = jobGen.incrementAndGet()
            val src = srcBmp
            val todo = (0..1).filter { shownKey[it] != sides[it].key(src) }
            shootA.text = "用 A 拍"
            shootB.text = "用 B 拍"
            splitView.invalidate()
            if (todo.isEmpty()) return
            statusTv.text = "正在冲洗…"
            val jobs = todo.map { i ->
                val s = sides[i]
                Triple(i, s.key(src), ArchiveGlass.engineParamsFor(dossiers[s.film], overrideEvFilm = s.ev, overridePaper = s.paper))
            }
            worker.execute {
                if (closed || gen != jobGen.get()) return@execute
                val res = runCatching {
                    val e = engine ?: FilmEngine.create(activity.assets).also { engine = it }
                    jobs.mapNotNull { (i, key, params) ->
                        if (closed || gen != jobGen.get()) return@runCatching null
                        Triple(i, key, e.develop(src, params, DevelopOptions(maxLongEdge = 1080, seed = 7, displayP3 = false)).bitmap)
                    }
                }
                main.post {
                    if (closed || gen != jobGen.get()) return@post
                    res.onSuccess { done ->
                        if (done != null) {
                            for ((i, key, bmp) in done) { shown[i] = bmp; shownKey[i] = key }
                            statusTv.text = "拖动中间的把手对比"
                            splitView.invalidate()
                        }
                    }.onFailure { err ->
                        statusTv.text = "冲洗引擎暂不可用，先显示原图：${err.message ?: "请稍后重试"}"
                        Toast.makeText(activity, "胶片预览引擎启动失败，已改为显示原图", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        fun label(s: String) = TextView(activity).apply {
            text = s; textSize = 12f; setTextColor(ink2)
            typeface = Typeface.create(Typeface.DEFAULT, 600, false)
            setPadding(sp(G.GUTTER), 0, sp(G.GUTTER), 0)
        }

        // ---- the screen ----------------------------------------------------------------------------
        val top = FrameLayout(activity).apply {
            clipChildren = false; clipToPadding = false
            setPadding(sp(G.GUTTER), sp(G.S), sp(G.GUTTER), sp(G.S))
            addView(org.photoall.film.zine.ZineUi.iconKey(activity, Icon.Kind.BACK, "返回") { dialog.dismiss() },
                FrameLayout.LayoutParams(sp(G.TAP), sp(G.TAP), Gravity.START or Gravity.CENTER_VERTICAL))
            addView(TextView(activity).apply {
                text = "双卷对比台"; textSize = 17f; setTextColor(ink)
                typeface = Typeface.create(Typeface.DEFAULT, 700, false)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(org.photoall.film.zine.ZineUi.glassPill(activity, "换照片") {
                requestPickPhoto { uri ->
                    decodeDownsampled(activity, uri, 1080)?.let { bmp ->
                        srcBmp = bmp
                        renderPair()
                    } ?: Toast.makeText(activity, "读不出这张照片", Toast.LENGTH_SHORT).show()
                }
            }, FrameLayout.LayoutParams(-2, sp(G.TAP), Gravity.END or Gravity.CENTER_VERTICAL))
        }

        val refills = mutableListOf<() -> Unit>()
        val (filmRow, filmFill) = chipRow(dossiers.map { it.canisterTitle }, { sides[editing].film }) {
            sides[editing].film = it; refills.forEach { r -> r() }; renderPair()
        }
        val (paperRow, paperFill) = chipRow(paperLabels, { chipOfPaper(sides[editing].paper) }) {
            sides[editing].paper = paperOfChip(it); refills.forEach { r -> r() }; renderPair()
        }
        val evSlider = OneMoreGlass.LiquidSlider(activity, "曝光", -2f, 2f, sides[editing].ev,
            format = { if (it == 0f) "±0 档" else "%+.1f 档".format(it) }) { v ->
            if (v != sides[editing].ev) { sides[editing].ev = v; Haptics.tick(statusTv); renderPair() }
        }.apply { step = 0.5f }
        refills += filmFill; refills += paperFill; refills += { evSlider.setValue(sides[editing].ev) }

        // GlassCard holding the picture, so it sits on the studio like the rest
        val pictureCard = OneMoreGlass.card(activity, radiusDp = 28f, tintAlpha = 0.72f, interactive = false).apply {
            setPadding(sp(G.S), sp(G.S), sp(G.S), sp(G.S))
            addView(splitView, FrameLayout.LayoutParams(-1, -1))
        }

        // GlassTabs (Travel): which side the rows below set; 「同另一边」 copies the other side over
        val sideTabs = OneMoreGlass.LiquidTabs(activity, listOf("A · 左边", "B · 右边"), editing) {
            editing = it
            Haptics.tick(statusTv)
            refills.forEach { r -> r() }
        }
        val tabRow = FrameLayout(activity).apply {
            clipChildren = false; clipToPadding = false
            addView(sideTabs, FrameLayout.LayoutParams(sp(G.TAP) * 5 + sp(G.M), sp(G.X4), Gravity.CENTER))
        }

        fun shootKey(text: TextView, primary: Boolean, onShoot: () -> Unit): View {
            text.apply {
                textSize = 15f; gravity = Gravity.CENTER; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = Typeface.create(Typeface.DEFAULT, if (primary) 700 else 600, false)
                setTextColor(if (primary) 0xffffffff.toInt() else ink)
            }
            if (!primary) return OneMoreGlass.clearPill(activity, pill = true, tintAlpha = 0.10f, pullable = true).apply {
                isClickable = true
                addView(text, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener { Haptics.confirm(this); onShoot() }
            }
            // GlassActionButton (Merge): obsidian pill + camera droplet. The words are centred on the
            // pill's body (the view less the droplet and its gap), so they never run under the droplet.
            val h = sp(G.BUTTON)
            val half = ((h + h * 0.24f) / 2f).roundToInt()
            val drop = FrameLayout(activity).apply {
                addView(ImageView(activity).apply { setImageDrawable(Icon(Icon.Kind.CAMERA, 0xffffffff.toInt(), 1.9f)) },
                    FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
            }
            return OneMoreGlass.actionButton(activity, obsidian, pullable = false).apply {
                isClickable = true
                bodyChild = text; dropletChild = drop
                addView(text, FrameLayout.LayoutParams(-1, -1).apply { leftMargin = half; rightMargin = half })
                addView(drop, FrameLayout.LayoutParams(h, h, Gravity.END or Gravity.CENTER_VERTICAL))
                setOnClickListener { Haptics.confirm(this); mergeDroplet(); postDelayed({ onShoot() }, 160L) }
            }
        }
        val shootRow = LinearLayout(activity).apply {
            clipChildren = false; clipToPadding = false
            setPadding(sp(G.GUTTER), sp(G.L), sp(G.GUTTER), sp(G.M))
            addView(shootKey(shootA, primary = true) {
                dialog.dismiss(); onLoadAndShoot(dossiers[sides[0].film], sides[0].paper)
            }, lp(0, sp(G.BUTTON), 1.2f))
            addView(shootKey(shootB, primary = false) {
                dialog.dismiss(); onLoadAndShoot(dossiers[sides[1].film], sides[1].paper)
            }, lp(0, sp(G.BUTTON), 1f) { marginStart = sp(G.M) })
        }

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
            addView(top, lp(-1, -2))
            addView(pictureCard, lp(-1, 0, 1f) { leftMargin = sp(G.GUTTER); rightMargin = sp(G.GUTTER); topMargin = sp(G.S) })
            addView(statusTv, lp(-1, -2) { topMargin = sp(G.S); bottomMargin = sp(G.L); leftMargin = sp(G.GUTTER); rightMargin = sp(G.GUTTER) })
            addView(tabRow, lp(-1, -2))
            addView(evSlider, lp(-1, -2) { leftMargin = sp(G.GUTTER); rightMargin = sp(G.GUTTER); topMargin = sp(G.M); bottomMargin = sp(G.S) })
            addView(label("胶卷").apply { setPadding(sp(G.GUTTER), 0, sp(G.GUTTER), 0) }, lp(-1, -2) { topMargin = sp(G.S) })
            addView(filmRow, lp(-1, -2))
            addView(label("相纸").apply { setPadding(sp(G.GUTTER), 0, sp(G.GUTTER), 0) }, lp(-1, -2) { topMargin = sp(G.XS) })
            addView(paperRow, lp(-1, -2))
            addView(shootRow, lp(-1, -2))
        }
        val stageView = object : View(activity) {
            private val bp = Paint(Paint.FILTER_BITMAP_FLAG)
            private val dstR = Rect()
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (w <= 0 || h <= 0) return
                val bmp = OneMoreGlass.renderGalleryStage(w, h, d,
                    intArrayOf(0xffffd6a5.toInt(), 0xffbae6fd.toInt(), 0xffe9d5ff.toInt()))
                stageBmp = bmp
                OneMoreGlass.setStageBackdrop(this, bmp)
                invalidate()
            }
            override fun onDraw(c: Canvas) {
                val bmp = stageBmp
                if (bmp != null && !bmp.isRecycled) { dstR.set(0, 0, width, height); c.drawBitmap(bmp, null, dstR, bp) }
                else c.drawColor(0xfff5f5f8.toInt())
            }
        }
        val root = FrameLayout(activity).apply {
            addView(stageView, FrameLayout.LayoutParams(-1, -1))
            addView(body, FrameLayout.LayoutParams(-1, -1))
            setOnApplyWindowInsetsListener { _, insets ->
                val b = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                body.setPadding(b.left, b.top, b.right, b.bottom)
                insets
            }
        }

        dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar).apply {
            setContentView(root)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xfff5f5f8.toInt()))
                setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                setDecorFitsSystemWindows(false)
                statusBarColor = android.graphics.Color.TRANSPARENT
                navigationBarColor = android.graphics.Color.TRANSPARENT
                attributes = attributes.apply { windowAnimations = org.photoall.film.R.style.FilmDialogPage }
            }
            setOnDismissListener {
                closed = true
                jobGen.incrementAndGet()
                OneMoreGlass.clearStageBackdrop(root)
                runCatching {
                    if (!worker.isShutdown) {
                        worker.execute {
                            runCatching { engine?.close() }
                            engine = null
                        }
                    }
                    worker.shutdown()
                }
            }
        }
        dialog.show()
        dialog.window?.decorView?.post {
            val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            dialog.window?.insetsController?.setSystemBarsAppearance(light, light)
        }
        // Signature A/B split-compare entrance choreography (GPU-only, 0 idle cost)
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            top.alpha = 0f; top.translationY = -dp(14f).toFloat()
            top.animate().alpha(1f).translationY(0f).setDuration(220L)
                .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()

            pictureCard.alpha = 0f; pictureCard.scaleX = 0.93f; pictureCard.scaleY = 0.93f
            pictureCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(30L).setDuration(280L)
                .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()

            val deck = listOf(tabRow, evSlider, filmRow, paperRow, shootRow)
            deck.forEachIndexed { idx, v ->
                v.alpha = 0f; v.translationY = dp(18f).toFloat()
                v.animate().alpha(1f).translationY(0f)
                    .setStartDelay(70L + idx * 28L).setDuration(240L)
                    .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()
            }
        }
        renderPair()
    }

    // ============================================================================================
    // TOOL 2: 胶片盲盒 (Bottom-Up Dot-Matrix Thermal Printer: Film + Paper + Format + Process)
    // ============================================================================================

    data class BlindBoxCombo(
        val dossier: FilmDossier,
        val printOn: Boolean,
        val paperIndex: Int,
        val paperName: String,
        val formatIndex: Int,
        val formatName: String,
        val push: Float,
        val diffusion: Int,
        val opticName: String,
    )

    fun showFilmRoulette(
        activity: Activity,
        onAcceptAndShoot: (BlindBoxCombo, ArchiveProgress.ActiveQuest) -> Unit,
        onOpenLightbox: () -> Unit,
        confirmLabel: String = "撕下装机 · 去拍",
    ) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).roundToInt()
        lateinit var dialog: Dialog

        val pool = ArchiveCatalog.legendaryDossiers + listOfNotNull(
            ArchiveCatalog.findBest("gold 200"),
            ArchiveCatalog.findBest("portra 400"),
            ArchiveCatalog.findBest("ektar"),
            ArchiveCatalog.findBest("vision3 500t"),
            ArchiveCatalog.findBest("vision3 250d"),
            ArchiveCatalog.findBest("double-x"),
            ArchiveCatalog.findBest("ektachrome"),
        )
        val formats = listOf(
            0 to "135 (3:2 · 36张)",
            1 to "半格 (4:3 · 72张)",
            2 to "6×4.5 (4:3 · 16张)",
            3 to "6×6 方画幅 (1:1 · 12张)",
            4 to "6×7 (5:4 · 10张)",
            5 to "6×9 (3:2 · 8张)",
        )
        val optics = listOf(
            Triple(0f, 0, "标准冲洗 · 无滤镜"),
            Triple(1f, 0, "迫冲 +1 档显影"),
            Triple(0f, 1, "柔焦 Pro-Mist"),
            Triple(0f, 2, "黑柔 Black Mist"),
            Triple(0f, 3, "微光 Glimmer"),
        )

        val allPapers = runCatching { FilmEngine.papers }.getOrDefault(emptyList())
        val colorPaperIndices = allPapers.indices.filter { idx ->
            val n = allPapers[idx].lowercase()
            !n.contains("2302") && !n.contains("b/w")
        }.ifEmpty { listOf(3) }
        val bwPaperIndex = allPapers.indexOfFirst { it.contains("2302") }.takeIf { it >= 0 } ?: 8

        fun rollCombo(): BlindBoxCombo {
            val dossier = pool[Random.nextInt(pool.size)]
            val isSlide = dossier.isSlide || org.photoall.film.settings.FilmLab.isPositive(dossier.baseStockIndex)
            val isBw = dossier.family == "黑白"
            val (printOn, pIdx, pName) = when {
                isSlide -> Triple(false, 3, "直接扫描 (反转正片)")
                isBw -> Triple(true, bwPaperIndex, allPapers.getOrNull(bwPaperIndex)?.let {
                    org.photoall.film.settings.LookFamilies.paperName(it)
                } ?: "Kodak 2302 黑白")
                else -> {
                    val idx = colorPaperIndices[Random.nextInt(colorPaperIndices.size)]
                    val name = allPapers.getOrNull(idx)?.let {
                        org.photoall.film.settings.LookFamilies.paperName(it)
                    } ?: "Portra Endura"
                    Triple(true, idx, name)
                }
            }
            val (fmtIdx, fmtName) = formats[Random.nextInt(formats.size)]
            val (push, diff, opticLabel) = optics[Random.nextInt(optics.size)]
            return BlindBoxCombo(dossier, printOn, pIdx, pName, fmtIdx, fmtName, push, diff, opticLabel)
        }

        var orderNo = Random.nextInt(1, 900)
        var combo = rollCombo()
        val printer = ThermalReceiptPrinterView(activity)
        lateinit var contentRoot: LinearLayout

        fun acceptCurrent() {
            val summary = "${combo.paperName} · ${combo.formatName}"
            val q = ArchiveProgress.ActiveQuest(combo.dossier.id, combo.dossier.displayName, summary, 0)
            // Blind box does NOT auto-save persistently by default (user can tap「保存预设」on the viewfinder if they want to keep it!)
            ArchiveProgress.saveQuest(activity, null)
            contentRoot.animate()
                .translationY(dp(24f).toFloat())
                .alpha(0f)
                .setDuration(240L)
                .setInterpolator(ArchiveGlass.EASE_EMPHASIZED)
                .withEndAction {
                    if (dialog.isShowing) dialog.dismiss()
                    onAcceptAndShoot(combo, q)
                }
                .start()
        }

        fun printFreshTicket() {
            orderNo = (orderNo % 999) + 1
            combo = rollCombo()
            printer.printDotMatrixTicket(
                ThermalReceiptPrinterView.TicketData(
                    orderNo = orderNo,
                    filmName = combo.dossier.displayName,
                    filmMeta = "${combo.dossier.isoLabel} · ${combo.dossier.process}",
                    paperName = combo.paperName,
                    formatName = combo.formatName,
                    opticName = combo.opticName,
                    palette = combo.dossier.paletteColors,
                ),
            )
        }

        printer.setOnTornListener { acceptCurrent() }

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(24f), dp(20f), dp(24f))
        }
        contentRoot = content
        val header = headerRow(activity, "胶片盲盒", ArchiveTheme.SAFE_RED) { dialog.dismiss() }
        content.addView(header)
        // Clear any legacy saved blind-box quest banner so opening 胶片盲盒 always starts fresh
        ArchiveProgress.saveQuest(activity, null)

        // Bottom-Up 3D PBR Industrial Thermal Receipt Printer
        content.addView(printer, LinearLayout.LayoutParams(-1, dp(408f)).apply { topMargin = dp(4f); bottomMargin = dp(8f) })

        val actionBar = LinearLayout(activity).apply {
            addView(TextView(activity).apply {
                text = "再打一张"; textSize = 14f; gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ArchiveTheme.INK_IVORY)
                background = GradientDrawable().apply {
                    setColor(0x1cffffff); cornerRadius = 999f * d; setStroke(dp(1f), 0x36ffffff)
                }
                isClickable = true; Style.pressable(this)
                setOnClickListener {
                    if (!printer.isPrinting) { Haptics.tick(this); printFreshTicket() }
                }
            }, LinearLayout.LayoutParams(0, dp(46f), 0.9f))
            addView(TextView(activity).apply {
                text = confirmLabel; textSize = 14f; gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(ArchiveTheme.BG_OBSIDIAN)
                background = GradientDrawable().apply { setColor(ArchiveTheme.SAFE_RED); cornerRadius = 999f * d }
                isClickable = true; Style.pressable(this)
                setOnClickListener {
                    if (printer.isPrinting || printer.isTorn) return@setOnClickListener
                    printer.triggerTearOff()
                }
            }, LinearLayout.LayoutParams(0, dp(46f), 1.35f).apply { marginStart = dp(10f) })
        }
        content.addView(actionBar, LinearLayout.LayoutParams(-1, -2))

        dialog = ArchiveGlass.showGlassSheet(activity, content)
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            header.alpha = 0f; header.translationY = -dp(8f).toFloat()
            header.animate().alpha(1f).translationY(0f).setStartDelay(40L).setDuration(220L)
                .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()
            printer.alpha = 0f; printer.translationY = dp(18f).toFloat(); printer.scaleX = 0.965f; printer.scaleY = 0.965f
            printer.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(55L).setDuration(270L)
                .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()
            actionBar.alpha = 0f; actionBar.translationY = dp(16f).toFloat()
            actionBar.animate().alpha(1f).translationY(0f).setStartDelay(110L).setDuration(240L)
                .setInterpolator(ArchiveGlass.EASE_EMPHASIZED).withLayer().start()
        }
        printer.postDelayed({ if (dialog.isShowing) printFreshTicket() }, 180L)
    }

    private fun decodeDownsampled(context: Context, uri: Uri, maxEdge: Int): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val w = opts.outWidth; val h = opts.outHeight
        if (w <= 0 || h <= 0) return@runCatching null
        var sample = 1
        while (max(w / sample, h / sample) > maxEdge * 2) sample *= 2
        val dec = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, dec) }
            ?: return@runCatching null
        val scale = min(1f, maxEdge.toFloat() / max(raw.width, raw.height))
        if (scale < 0.99f) {
            Bitmap.createScaledBitmap(raw, (raw.width * scale).roundToInt().coerceAtLeast(1), (raw.height * scale).roundToInt().coerceAtLeast(1), true)
                .also { if (it !== raw) raw.recycle() }
        } else raw
    }.getOrNull()

    private fun makeSampleSceneBitmap(): Bitmap {
        val w = 640; val h = 420
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h * 0.62f,
            intArrayOf(0xff234e80.toInt(), 0xff5a8eb8.toInt(), 0xffebaa76.toInt()),
            floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h * 0.62f, p)
        p.shader = LinearGradient(0f, h * 0.58f, 0f, h.toFloat(),
            intArrayOf(0xff2b2623.toInt(), 0xff161413.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.58f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = 0xff2d4a3a.toInt()
        val hill = Path().apply {
            moveTo(0f, h * 0.62f); quadTo(w * 0.25f, h * 0.44f, w * 0.52f, h * 0.60f)
            quadTo(w * 0.78f, h * 0.48f, w.toFloat(), h * 0.61f); lineTo(w.toFloat(), h * 0.68f); lineTo(0f, h * 0.68f); close()
        }
        c.drawPath(hill, p)
        p.color = 0xffb85a42.toInt()
        c.drawRect(36f, h * 0.30f, 196f, h * 0.76f, p)
        p.shader = RadialGradient(w * 0.46f, h * 0.52f, 88f,
            intArrayOf(0xfff5d4ba.toInt(), 0xffd99d7c.toInt(), 0xff5c3a2b.toInt()),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(w * 0.48f, h * 0.56f, 76f, p)
        p.shader = RadialGradient(w * 0.80f, h * 0.34f, 92f,
            intArrayOf(0xffffffff.toInt(), 0xffffe8b8.toInt(), 0x00ff8a3d),
            floatArrayOf(0f, 0.24f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(w * 0.80f, h * 0.34f, 92f, p)
        p.shader = null
        p.color = 0xffffffff.toInt()
        c.drawCircle(w * 0.80f, h * 0.34f, 18f, p)
        val swatches = intArrayOf(0xff141414.toInt(), 0xff5c5c5c.toInt(), 0xff9e9e9e.toInt(), 0xffe6e6e6.toInt(),
            0xffc4362e.toInt(), 0xff3b8c4e.toInt(), 0xff2c5fa8.toInt(), 0xffe8ba38.toInt())
        val sw = (w - 80f) / swatches.size
        swatches.forEachIndexed { i, col ->
            p.color = col
            c.drawRoundRect(40f + i * sw + 3f, h - 42f, 40f + (i + 1) * sw - 3f, h - 18f, 6f, 6f, p)
        }
        return bmp
    }
}
