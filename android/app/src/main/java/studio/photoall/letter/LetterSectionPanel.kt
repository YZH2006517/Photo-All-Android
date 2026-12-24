package studio.photoall.letter

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.LruCache
import android.view.*
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.OneMoreGlass
import studio.photoall.folio.FolioGlass
import java.io.IOException
import java.util.*
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared native LetterStudio rendering & preset engine.
 * Used as an embedded text section (not a standalone app) inside Folio Photo Book.
 */
object LetterEngine {
    @Volatile private var appCtx: Context? = null
    @Volatile private var fonts: FontBank? = null
    @Volatile private var presets: Data.Presets? = null
    @Volatile private var renderer: Renderer? = null

    @JvmStatic
    fun init(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
    }

    @Synchronized
    internal fun ensure(context: Context? = null): Triple<FontBank, Data.Presets, Renderer>? {
        val ctx = (context?.applicationContext ?: appCtx) ?: return null
        appCtx = ctx
        val f = fonts ?: runCatching { FontBank(ctx) }.getOrNull()?.also { fonts = it } ?: return null
        val p = presets ?: runCatching { Data.Presets(ctx) }.getOrNull()?.also { presets = it } ?: return null
        val r = renderer ?: Renderer(f).also { renderer = it }
        return Triple(f, p, r)
    }

    /** Renders LetterStudio JSON layers onto any native Canvas (live Folio 3D pages + PDF/JPG/MP4 export). */
    @JvmStatic
    fun render(canvas: Canvas, layersJson: String?, w: Float, h: Float, context: Context? = null) {
        if (layersJson.isNullOrBlank() || layersJson == "[]") return
        val (_, _, r) = ensure(context) ?: return
        val arr = runCatching { JSONArray(layersJson) }.getOrNull() ?: return
        if (arr.length() == 0) return
        r.render(canvas, null, arr, w, h, false, false, false)
    }
}

/**
 * Unified Liquid Glass LetterStudio text-editor section embedded inside Folio Photo Book.
 * Provides full access to all 288 styles, 96 multi-layer templates, offline fonts,
 * typography (horizontal/vertical/arc, tracking, leading, case, size, rotation),
 * color/gradient/background, effects (stroke, shadow, blur, 3D depth, decoration, blend),
 * and layer management — styled with Liquid Glass surfaces.
 */
class LetterSectionPanel(
    private val activity: Activity,
    initialLayersJson: String,
    private val canvasW: Float,
    private val canvasH: Float,
    private val previewThumb: Bitmap?,
    private val onLayersChanged: (String) -> Unit,
    private val onClose: () -> Unit,
    private val embedded: Boolean = false,
) : LinearLayout(activity) {

    private val triple = LetterEngine.ensure(activity)
    private val fonts = triple?.first
    private val presets = triple?.second
    private val renderer = triple?.third

    private var layers: JSONArray = runCatching { JSONArray(initialLayersJson) }.getOrElse { JSONArray() }
    private var selected: Int = layers.length() - 1
    private var currentTab: String = if (layers.length() > 0) "样式" else "套版"
    private var currentGroup: String = "全部"
    private var writing: Boolean = false
    private var savedStyle: JSONObject? = null

    private val thumbs = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(k: String, b: Bitmap) = b.allocationByteCount
    }

    private val ink = Color.rgb(18, 22, 30)
    private val muted = Color.rgb(104, 110, 122)
    private val accent = Color.rgb(217, 119, 6)
    private val accentBg = Color.argb(34, 217, 119, 6)
    private val ease = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private val contentHost = LinearLayout(activity).apply { orientation = VERTICAL }
    private val tabStrip = LinearLayout(activity).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val tabViews = LinkedHashMap<String, TextView>()

    init {
        orientation = VERTICAL
        if (embedded) {
            setPadding(0, 0, 0, 0)
        } else {
            setPadding(dp(12), dp(8), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(0xf4ffffff.toInt())
                cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f)
                setStroke(dp(1), 0x1a0a1428)
            }
            elevation = dp(12).toFloat()
        }

        // Top action row
        val head = row().apply { setPadding(0, dp(2), 0, dp(8)) }
        if (embedded) {
            head.addView(pillBtn("＋ 新增", true) { openWrite(false) }.apply {
                (layoutParams as? MarginLayoutParams)?.marginEnd = dp(6)
            })
            val editBtn = pillBtn(activeLayer()?.optString("text")?.replace("\n", " ")?.take(12)?.ifBlank { "点击输入文字" } ?: "点击新增文字或选套版", false) {
                openWrite(activeLayer() != null)
            }.apply {
                tag = "activeTitle"
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
            }
            head.addView(editBtn, LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) })
            head.addView(pillBtn("图层 (${layers.length()})", false) { openLayers() }.also {
                it.tag = "layerCount"
            })
        } else {
            head.addView(label("文字编辑器", 15, ink, true), LayoutParams(0, dp(36), 1f))
            head.addView(pillBtn("＋ 新增", false) { openWrite(false) }.apply {
                (layoutParams as? MarginLayoutParams)?.marginEnd = dp(6)
            })
            head.addView(pillBtn("图层 (${layers.length()})", false) { openLayers() }.also {
                it.tag = "layerCount"
            })
            head.addView(pillBtn("完成", true) { onClose() })
        }
        addView(head, LayoutParams(-1, -2))

        // Segmented sub-tab bar
        val tabBarContainer: View = if (embedded) {
            tabStrip.setPadding(dp(3), dp(3), dp(3), dp(3))
            tabStrip.background = GradientDrawable().apply {
                setColor(0x0f0a1428)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0x120a1428)
            }
            tabStrip
        } else {
            val tabGlass = OneMoreGlass.clearPill(activity, pill = true, tintAlpha = 0.08f, pullable = false)
            tabStrip.setPadding(dp(4), dp(3), dp(4), dp(3))
            tabGlass.addView(tabStrip, FrameLayout.LayoutParams(-1, dp(40)))
            tabGlass
        }
        val tabs = listOf("套版", "样式", "字体", "排版", "颜色", "效果")
        for (name in tabs) {
            val tv = label(name, 12, muted, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(32)
                setOnClickListener {
                    Haptics.tick(this)
                    selectTab(name)
                }
            }
            tabViews[name] = tv
            tabStrip.addView(tv, LayoutParams(0, dp(32), 1f))
        }

        if (embedded) {
            addView(tabBarContainer, LayoutParams(-1, dp(38)).apply { bottomMargin = dp(8) })
            addView(contentHost, LayoutParams(-1, -2))
        } else {
            addView(contentHost, LayoutParams(-1, -2))
            addView(tabBarContainer, LayoutParams(-1, dp(40)).apply { topMargin = dp(6) })
        }

        renderPanel()
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun row() = LinearLayout(activity).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun col() = LinearLayout(activity).apply { orientation = VERTICAL }
    private fun label(s: String, sp: Int, color: Int, bold: Boolean = false) = TextView(activity).apply {
        text = s; textSize = sp.toFloat(); setTextColor(color); gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun pillBg(active: Boolean): RippleDrawable {
        val bg = GradientDrawable().apply {
            setColor(if (active) ink else 0x1012161e)
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), if (active) 0x22ffffff else 0x1412161e)
        }
        return RippleDrawable(ColorStateList.valueOf(if (active) 0x44ffffff else 0x16000000), bg, null)
    }

    private fun pillBtn(s: String, active: Boolean, onClick: () -> Unit): TextView =
        label(s, 12, if (active) Color.WHITE else ink, true).apply {
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(dp(11), 0, dp(11), 0)
            background = pillBg(active)
            layoutParams = LinearLayout.LayoutParams(-2, dp(32)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
            setOnClickListener { Haptics.tick(this); onClick() }
        }

    private fun scroller(child: View) = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(child, FrameLayout.LayoutParams(-2, -2))
    }

    private fun activeLayer(): JSONObject? =
        if (selected in 0 until layers.length()) layers.optJSONObject(selected) else null

    private fun activeStyle(): JSONObject = activeLayer()?.let { Data.obj(it, "style") } ?: JSONObject()

    private fun ensureSelected() {
        if (activeLayer() != null) return
        for (i in layers.length() - 1 downTo 0) {
            val l = layers.optJSONObject(i)
            if (l != null && !l.optBoolean("hidden") && !l.optBoolean("locked")) {
                selected = i
                break
            }
        }
    }

    private fun commit() {
        findViewWithTag<TextView>("layerCount")?.text = "图层 (${layers.length()})"
        findViewWithTag<TextView>("activeTitle")?.text = activeLayer()?.optString("text")?.replace("\n", " ")?.take(12)?.ifBlank { "点击输入文字" } ?: "点击新增文字或选套版"
        onLayersChanged(layers.toString())
    }

    private fun selectTab(tab: String) {
        if (writing) closeWrite()
        if (tab == "字体") {
            ensureSelected()
            openFontBrowser()
            return
        }
        if (tab != "套版") ensureSelected()
        currentTab = tab
        currentGroup = "全部"
        renderPanel(animate = true)
    }

    private fun adjustStyle(key: String, value: Any) {
        ensureSelected()
        val l = activeLayer() ?: return
        if (l.optBoolean("locked")) return
        Data.t(Data.obj(l, "style"), key, value)
        commit()
        renderPanel()
    }

    private fun adjustLayer(key: String, value: Any) {
        ensureSelected()
        val l = activeLayer() ?: return
        Data.t(l, key, value)
        commit()
        renderPanel()
    }

    private fun applyPreset(entry: JSONObject, isLayout: Boolean) {
        val r = renderer ?: return
        if (isLayout) {
            val next = Data.Presets.instantiate(entry, max(100f, canvasW), max(100f, canvasH), r)
            val merged = JSONArray()
            for (l in Data.list(layers)) if (l.optBoolean("locked")) merged.put(l)
            for (l in Data.list(next)) if (merged.length() < 40) merged.put(l)
            layers = merged
            selected = layers.length() - 1
        } else {
            ensureSelected()
            val cur = activeLayer()
            if (cur == null) {
                layers.put(Data.layer(entry.optString("sample", "字样"), Data.obj(entry, "style")))
                selected = layers.length() - 1
            } else if (!cur.optBoolean("locked")) {
                Data.t(cur, "style", Data.copy(Data.obj(entry, "style")))
            }
        }
        commit()
        renderPanel()
    }

    private fun groups(isLayout: Boolean): List<String> {
        val p = presets ?: return listOf("全部")
        val set = LinkedHashSet<String>()
        set.add("全部")
        for (e in if (isLayout) p.layouts else p.styles) {
            val cat = e.optString("category")
            if (cat.isNotEmpty()) set.add(cat)
        }
        return set.toList()
    }

    private fun filteredItems(isLayout: Boolean, cat: String, q: String = ""): List<JSONObject> {
        val p = presets ?: return emptyList()
        val src = if (isLayout) p.layouts else p.styles
        val lq = q.lowercase(Locale.ROOT)
        return src.filter {
            (cat == "全部" || it.optString("category") == cat) &&
                (lq.isEmpty() || it.optString("name").lowercase(Locale.ROOT).contains(lq) ||
                    it.optString("sample").lowercase(Locale.ROOT).contains(lq))
        }
    }

    private fun renderPanel(animate: Boolean = false) {
        if (writing) return
        contentHost.removeAllViews()
        for ((k, tv) in tabViews) {
            val on = k == currentTab
            tv.setTextColor(if (on) accent else muted)
            tv.background = if (on) GradientDrawable().apply {
                setColor(accentBg); cornerRadius = dp(17).toFloat()
            } else null
        }

        val isLayout = currentTab == "套版"
        val isStyle = currentTab == "样式"
        if (isLayout || isStyle) {
            val catRow = row()
            for (cat in groups(isLayout)) {
                catRow.addView(pillBtn(cat, cat == currentGroup) {
                    currentGroup = cat
                    renderPanel()
                })
            }
            val bar = row()
            bar.addView(scroller(catRow), LayoutParams(0, -2, 1f))
            bar.addView(pillBtn("全部 ▸", false) { openGallery(isLayout) })
            contentHost.addView(bar, LayoutParams(-1, -2))

            val strip = row().apply { setPadding(0, dp(4), 0, dp(4)) }
            val items = filteredItems(isLayout, currentGroup)
            for (item in items.take(14)) {
                strip.addView(presetTile(item, isLayout, false))
            }
            contentHost.addView(scroller(strip), LayoutParams(-1, -2))
        } else {
            val opts = when (currentTab) {
                "排版" -> listOf("编辑内容", "排列", "排向", "大小", "弯曲", "字距", "行距", "旋转", "宽度", "横向位置", "纵向位置", "大小写")
                "颜色" -> listOf("字色", "渐变", "清除渐变", "填充透明", "背景色", "背景透明")
                else -> listOf("描边", "描边色", "阴影", "阴影色", "模糊", "立体", "装饰", "混合", "透明度")
            }
            val r = row().apply { setPadding(0, dp(6), 0, dp(6)) }
            for (name in opts) r.addView(pillBtn(name, false) { triggerControl(name) })
            contentHost.addView(scroller(r), LayoutParams(-1, -2))
        }

        if (animate) {
            contentHost.alpha = 0f
            contentHost.translationY = dp(8).toFloat()
            contentHost.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(ease).start()
        }
    }

    private fun presetTile(entry: JSONObject, isLayout: Boolean, large: Boolean): View {
        val box = col().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(0x0b12161e); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x1212161e)
            }
            isClickable = true
            setOnClickListener { Haptics.tick(this); applyPreset(entry, isLayout) }
        }
        val preview = object : View(activity) {
            override fun onMeasure(wSpec: Int, hSpec: Int) {
                val w = MeasureSpec.getSize(wSpec)
                setMeasuredDimension(w, (w * 0.66f).roundToInt())
            }
            override fun onDraw(c: Canvas) {
                val bmp = renderThumb(entry, isLayout, large, width) ?: return
                c.drawBitmap(bmp, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }.apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(8).toFloat()) }
            }
        }
        box.addView(preview, LayoutParams(-1, -2))
        box.addView(label(entry.optString("name"), if (large) 12 else 10, ink, large).apply {
            setSingleLine(true); gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(2), dp(3), dp(2), 0)
        }, LayoutParams(-1, dp(if (large) 22 else 18)))
        box.layoutParams = if (large) LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        else LayoutParams(dp(84), -2).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        return box
    }

    private fun renderThumb(entry: JSONObject, isLayout: Boolean, large: Boolean, w0: Int): Bitmap? {
        val r = renderer ?: return null
        val w = w0.coerceIn(1, 480)
        val h = (w * 0.66f).roundToInt().coerceAtLeast(1)
        val key = "${entry.optString("id")}|$w|$large"
        thumbs.get(key)?.let { return it }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xff1e222a.toInt())
        val v = if (isLayout) Data.Presets.instantiate(entry, w.toFloat(), h.toFloat(), r)
        else JSONArray().put(Data.layer(entry.optString("sample", "字样"), Data.obj(entry, "style")))
        r.render(c, previewThumb, v, w.toFloat(), h.toFloat(), true, true, large && !isLayout)
        thumbs.put(key, bmp)
        return bmp
    }

    private fun openWrite(edit: Boolean) {
        if (edit) ensureSelected()
        if (edit && activeLayer() == null) return
        writing = true
        contentHost.removeAllViews()
        val box = col().apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val top = row()
        top.addView(pillBtn("取消", false) { closeWrite() })
        top.addView(label(if (edit) "编辑文字" else "新增文字", 14, ink, true).apply { gravity = Gravity.CENTER }, LayoutParams(0, dp(34), 1f))
        val input = EditText(activity).apply {
            hint = "输入文字内容…"
            setTextColor(ink); setHintTextColor(muted); textSize = 15f
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            filters = arrayOf(InputFilter.LengthFilter(500))
            background = GradientDrawable().apply {
                setColor(0x0c12161e); cornerRadius = dp(14).toFloat(); setStroke(dp(1), 0x1812161e)
            }
            if (edit) setText(activeLayer()?.optString("text").orEmpty())
        }
        top.addView(pillBtn("确定", true) {
            val txt = input.text.toString()
            if (txt.trim().isEmpty()) return@pillBtn
            val defs = presets?.defaults ?: JSONObject()
            if (edit && activeLayer() != null) {
                Data.t(activeLayer()!!, "text", txt)
            } else if (layers.length() < 40) {
                layers.put(Data.layer(txt, defs))
                selected = layers.length() - 1
            }
            currentTab = "样式"
            closeWrite()
            commit()
        })
        box.addView(top)
        box.addView(input, LayoutParams(-1, dp(88)).apply { topMargin = dp(6) })
        contentHost.addView(box)
        input.requestFocus()
    }

    private fun closeWrite() {
        writing = false
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(windowToken, 0)
        renderPanel(animate = true)
    }

    private fun triggerControl(name: String) {
        if (name == "编辑内容") { openWrite(true); return }
        ensureSelected()
        if (activeLayer() == null) { openWrite(false); return }
        when (name) {
            "排列" -> pickList(name, arrayOf("左对齐", "居中", "右对齐")) { adjustStyle("alignment", arrayOf("left", "center", "right")[it]) }
            "排向" -> pickList(name, arrayOf("横排", "竖排", "弧形")) { adjustStyle("flow", arrayOf("horizontal", "vertical", "arc")[it]) }
            "大小写" -> pickList(name, arrayOf("原字", "大写", "小写", "首字大写")) { adjustStyle("letterCase", arrayOf("", "uppercase", "lowercase", "title")[it]) }
            "混合" -> pickList(name, arrayOf("正常", "正片叠底", "滤色", "叠加", "柔光", "差值")) { adjustLayer("blend", arrayOf("normal", "multiply", "screen", "overlay", "softLight", "difference")[it]) }
            "装饰" -> pickList(name, arrayOf("无", "下划线", "双线", "矩形", "括号", "删除线", "边线")) { adjustStyle("decoration", arrayOf("none", "underline", "doubleLine", "frame", "brackets", "strike", "sideBar")[it]) }
            "字色" -> pickColor(name, "color")
            "渐变" -> pickColor(name, "gradient")
            "清除渐变" -> adjustStyle("gradient", JSONObject.NULL)
            "描边色" -> pickColor(name, "strokeColor")
            "阴影色" -> pickColor(name, "shadowColor")
            "背景色" -> pickColor(name, "background")
            "大小" -> pickSlider(name, "size", 12f, 480f, false)
            "弯曲" -> pickSlider(name, "arc", -270f, 270f, false)
            "字距" -> pickSlider(name, "tracking", -0.15f, 1f, false)
            "行距" -> pickSlider(name, "lineSpacing", -0.3f, 1.8f, false)
            "宽度" -> pickSlider(name, "width", 0.08f, 1f, true)
            "旋转" -> pickSlider(name, "rotation", -180f, 180f, true)
            "横向位置" -> pickSlider(name, "x", 0.05f, 0.95f, true)
            "纵向位置" -> pickSlider(name, "y", 0.05f, 0.95f, true)
            "描边" -> pickSlider(name, "stroke", 0f, 0.22f, false)
            "阴影" -> pickSlider(name, "shadowOpacity", 0f, 1f, false)
            "模糊" -> pickSlider(name, "shadowBlur", 0f, 0.8f, false)
            "立体" -> pickSlider(name, "depth", 0f, 0.50f, false)
            "填充透明" -> pickSlider(name, "fillOpacity", 0f, 1f, false)
            "背景透明" -> pickSlider(name, "backgroundOpacity", 0f, 1f, false)
            "透明度" -> pickSlider(name, "opacity", 0f, 1f, true)
        }
    }

    private fun pickList(title: String, items: Array<String>, onPick: (Int) -> Unit) {
        FolioGlass.menuSheet(activity, title, items.toList(), onPick = onPick)
    }

    private fun pickSlider(title: String, key: String, lo: Float, hi: Float, isLayer: Boolean) {
        val target = if (isLayer) activeLayer() else activeStyle()
        target ?: return
        val before = layers.toString()
        val cur = Data.f(target, key, if (key == "x" || key == "y") 0.5f else 0f)
        FolioGlass.sliderSheet(
            activity,
            title,
            listOf(FolioGlass.SliderSpec(title, lo, hi, cur)),
            onLive = { vals ->
                val f = vals[0]
                Data.t(target, key, f)
                if (key == "arc") Data.t(target, "flow", if (kotlin.math.abs(f) < 0.01f) "horizontal" else "arc")
                commit()
            },
            onCancel = { layers = JSONArray(before); commit() },
            onApply = { vals ->
                val f = vals[0]
                Data.t(target, key, f)
                if (key == "arc") Data.t(target, "flow", if (kotlin.math.abs(f) < 0.01f) "horizontal" else "arc")
                commit()
            }
        )
    }

    private fun pickColor(title: String, key: String) {
        val st = activeStyle()
        val p = col().apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val hex = FolioGlass.inputBox(activity, "RRGGBB", String.format(Locale.ROOT, "%06X", st.optInt(key, 0xffffff) and 0xffffff))
        p.addView(hex, LayoutParams(-1, dp(46)).apply { bottomMargin = dp(12) })
        val palette = intArrayOf(0xffffff, 0xf5efe6, 0x16181e, 0xd97706, 0xdc2626, 0x2563eb, 0x059669, 0x7c3aed, 0xec4899, 0xd6fa71)
        val row1 = row().apply { setPadding(0, dp(4), 0, dp(6)) }
        for (c in palette) {
            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c or 0xff000000.toInt())
                    setStroke(dp(1), 0x33000000)
                }
                setOnClickListener { Haptics.tick(this); hex.setText(String.format(Locale.ROOT, "%06X", c)) }
            }
            row1.addView(dot, LayoutParams(dp(30), dp(30)).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        p.addView(scroller(row1))
        var closeRef: (() -> Unit)? = null
        val footer = row()
        footer.addView(FolioGlass.pillBtn(activity, "取消", false) { closeRef?.invoke() }, LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(10) })
        footer.addView(FolioGlass.pillBtn(activity, "应用", true) {
            val clean = hex.text.toString().replace("#", "").trim()
            if (clean.matches(Regex("[0-9a-fA-F]{6}"))) {
                val col = clean.toInt(16)
                adjustStyle(key, col)
                if (key == "background" && Data.f(activeStyle(), "backgroundOpacity", 0f) == 0f) {
                    adjustStyle("backgroundOpacity", 0.85)
                }
                closeRef?.invoke()
            } else {
                hex.error = "请输入 6 位色值"
            }
        }, LayoutParams(0, dp(44), 1f))
        val (_, dismiss) = FolioGlass.sheet(activity, title, p, footer)
        closeRef = dismiss
    }

    private fun openLayers() {
        if (layers.length() == 0) { openWrite(false); return }
        val names = Array(layers.length()) { i ->
            val idx = layers.length() - 1 - i
            val l = layers.optJSONObject(idx)
            val txt = l?.optString("text", "").orEmpty().replace("\n", " ").ifEmpty { "文字 ${idx + 1}" }
            txt + (if (l?.optBoolean("locked") == true) " · 锁定" else "") + (if (l?.optBoolean("hidden") == true) " · 隐藏" else "")
        }
        pickList("文字图层", names) { pos ->
            selected = layers.length() - 1 - pos
            pickList(names[pos], arrayOf("编辑文字", "复制图层", "上移", "下移", "显示/隐藏", "锁定/解锁", "复制样式", "粘贴样式", "删除图层")) { act ->
                val l = activeLayer() ?: return@pickList
                when (act) {
                    0 -> openWrite(true)
                    1 -> if (layers.length() < 40) {
                        val copy = Data.copy(l)
                        Data.t(copy, "id", UUID.randomUUID().toString())
                        Data.t(copy, "x", Data.cap(Data.f(copy, "x", 0.5f) + 0.04f, 0.05f, 0.95f))
                        Data.t(copy, "y", Data.cap(Data.f(copy, "y", 0.5f) + 0.04f, 0.05f, 0.95f))
                        layers.put(copy); selected = layers.length() - 1; commit()
                    }
                    2 -> if (selected + 1 < layers.length()) {
                        val other = layers.optJSONObject(selected + 1)
                        layers.put(selected + 1, l); layers.put(selected, other); selected++; commit()
                    }
                    3 -> if (selected > 0) {
                        val other = layers.optJSONObject(selected - 1)
                        layers.put(selected - 1, l); layers.put(selected, other); selected--; commit()
                    }
                    4 -> { Data.t(l, "hidden", !l.optBoolean("hidden")); commit() }
                    5 -> { Data.t(l, "locked", !l.optBoolean("locked")); commit() }
                    6 -> { savedStyle = Data.copy(Data.obj(l, "style")); Toast.makeText(activity, "已复制样式", Toast.LENGTH_SHORT).show() }
                    7 -> savedStyle?.let { Data.t(l, "style", Data.copy(it)); commit() }
                    8 -> if (!l.optBoolean("locked")) { layers.remove(selected); selected = min(selected, layers.length() - 1); commit() }
                }
            }
        }
    }

    private fun openGallery(isLayout: Boolean) {
        val d = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        val scrim = FrameLayout(activity).apply { setBackgroundColor(0x520a0d14); alpha = 0f }
        val body = col().apply {
            setPadding(dp(16), dp(12), dp(16), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xfafdfdfe.toInt(), 0xf4f4f6fa.toInt())).apply {
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), 0x26ffffff)
            }
            elevation = dp(16).toFloat()
            translationY = dp(160).toFloat()
            alpha = 0f
        }
        fun dismissSmooth() {
            scrim.animate().alpha(0f).setDuration(200).setInterpolator(ease).start()
            body.animate().alpha(0f).translationY(dp(120).toFloat()).setDuration(220).setInterpolator(ease)
                .withEndAction { runCatching { d.dismiss() } }.start()
        }
        scrim.setOnClickListener { dismissSmooth() }
        body.isClickable = true
        val grip = View(activity).apply { background = FolioGlass.rounded(activity, 0x2812161e, 3f) }
        body.addView(grip, LayoutParams(dp(38), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10) })
        val top = row()
        top.addView(label(if (isLayout) "全部套版 (96)" else "全部样式 (288)", 19, ink, true), LayoutParams(0, dp(40), 1f))
        top.addView(FolioGlass.pillBtn(activity, "关闭", false, heightDp = 34f) { dismissSmooth() })
        body.addView(top)
        val search = FolioGlass.inputBox(activity, "搜索样式或关键词…")
        body.addView(search, LayoutParams(-1, dp(42)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        var activeCat = "全部"
        val catRow = row()
        body.addView(scroller(catRow), LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val entries = ArrayList<JSONObject>()
        val list = ListView(activity).apply { dividerHeight = 0; isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
        val adapter = object : BaseAdapter() {
            override fun getCount() = (entries.size + 1) / 2
            override fun getItem(p: Int) = entries[p * 2]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val r = (old as? LinearLayout) ?: row()
                r.removeAllViews()
                val a = presetTile(entries[i * 2], isLayout, true).apply {
                    setOnClickListener { Haptics.tick(this); applyPreset(entries[i * 2], isLayout); dismissSmooth() }
                }
                r.addView(a)
                if (i * 2 + 1 < entries.size) {
                    val b = presetTile(entries[i * 2 + 1], isLayout, true).apply {
                        setOnClickListener { Haptics.tick(this); applyPreset(entries[i * 2 + 1], isLayout); dismissSmooth() }
                    }
                    r.addView(b)
                } else r.addView(View(activity), LayoutParams(0, 1, 1f))
                return r
            }
        }
        list.adapter = adapter
        fun reload(q: String) {
            catRow.removeAllViews()
            for (cat in groups(isLayout)) {
                catRow.addView(pillBtn(cat, cat == activeCat) { activeCat = cat; reload(search.text.toString()) })
            }
            entries.clear(); entries.addAll(filteredItems(isLayout, activeCat, q)); adapter.notifyDataSetChanged()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { reload(s?.toString().orEmpty()) }
            override fun afterTextChanged(e: Editable?) {}
        })
        body.addView(list, LayoutParams(-1, 0, 1f))
        reload("")
        val sheetH = (resources.displayMetrics.heightPixels * 0.86f).roundToInt()
        scrim.addView(body, FrameLayout.LayoutParams(-1, sheetH, Gravity.BOTTOM))
        d.setContentView(scrim)
        d.setOnCancelListener { dismissSmooth() }
        d.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            statusBarColor = Color.TRANSPARENT; navigationBarColor = Color.TRANSPARENT
            if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false)
        }
        d.show()
        scrim.animate().alpha(1f).setDuration(240).setInterpolator(ease).start()
        body.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(ease).start()
    }

    private fun openFontBrowser() {
        val fb = fonts ?: return
        val names = ArrayList<Pair<String, String>>()
        for (f in FontBank.SYSTEM) names.add(f.key to f.name)
        for (row in fb.rows) {
            if (fb.available(row)) names.add(row.optString("postScript") to "${row.optString("title")} · ${row.optString("category")}")
        }
        val labels = names.map { it.second }.toTypedArray()
        pickList("选择字体 (${labels.size})", labels) { i ->
            ensureSelected()
            if (activeLayer() == null) { openWrite(false); return@pickList }
            adjustStyle("fontName", names[i].first)
        }
    }
}
