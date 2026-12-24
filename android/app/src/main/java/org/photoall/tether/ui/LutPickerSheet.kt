package org.photoall.tether.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.AnimationSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.LayoutAnimationController
import android.view.animation.PathInterpolator
import android.view.animation.TranslateAnimation
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.photoall.film.ui.OneMoreGlass
import org.photoall.tether.develop.Preview
import org.photoall.tether.engine.LutCatalog
import org.photoall.tether.engine.LutImport
import org.photoall.tether.engine.Recipe
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Full-height Photo All Liquid Glass LUT picker & manager sheet (replaces the standalone Tether
 * LutActivity; shares both Photo All's LUT-editor creations and Tether's imported LUTs).
 */
object LutPickerSheet {
    private const val FAVOURITES = "\u0001fav"
    private const val RECENT = "\u0001recent"
    private const val ALL = "\u0001all"
    private const val NONE = "\u0001none"
    private val ease = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    fun show(activity: AdaptiveActivity, onChanged: () -> Unit = {}) {
        LutCatalog.load(activity)
        LutCatalog.refreshExternal(activity)

        var recipe = Recipe.load(activity)
        var base: Bitmap? = null
        var small: Bitmap? = null
        var shown: List<LutCatalog.Lut?> = emptyList()
        var group = recipe.lut?.let { LutCatalog.find(it)?.group } ?: ALL
        var query = ""
        var alive = true
        val token = AtomicInteger()
        val worker = Executors.newSingleThreadExecutor()
        val thumbWorker = Executors.newFixedThreadPool(2)
        val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
        }
        val wide = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val d = activity.resources.displayMetrics.density
        val scrim = FrameLayout(activity).apply {
            setBackgroundColor(0x520B0B0C)
            alpha = 0f
            isClickable = true
        }
        val root = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(Ui.BG)
                val r = 24f * d
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            elevation = 16f * d
            isClickable = true
            translationY = activity.resources.displayMetrics.heightPixels.toFloat()
        }

        lateinit var preview: ImageView
        lateinit var previewBack: ImageView
        lateinit var previewName: TextView
        lateinit var previewHint: TextView
        lateinit var spinner: RingProgress
        lateinit var strengthValue: TextView
        lateinit var chips: LinearLayout
        lateinit var chipScroll: HorizontalScrollView
        lateinit var grid: GridView
        lateinit var emptyNote: TextView
        lateinit var search: EditText
        lateinit var importing: LinearLayout
        lateinit var importRing: RingProgress
        lateinit var importText: TextView
        var cardImageHeight = 0

        lateinit var adapter: BaseAdapter
        lateinit var refreshChips: () -> Unit
        lateinit var refilter: (Boolean) -> Unit
        lateinit var renderPreview: (Boolean, Boolean) -> Unit

        val catalogListener: () -> Unit = {
            if (alive) activity.runOnUiThread {
                if (alive) { refreshChips(); refilter(false) }
            }
        }
        LutCatalog.addListener(catalogListener)

        fun hideKeyboard() {
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(search.windowToken, 0)
            search.clearFocus()
        }

        fun dismiss() {
            if (!alive) return
            alive = false
            hideKeyboard()
            LutCatalog.removeListener(catalogListener)
            worker.shutdownNow()
            thumbWorker.shutdownNow()
            scrim.animate().alpha(0f).setDuration(190).start()
            root.animate().translationY(root.height.coerceAtLeast(activity.resources.displayMetrics.heightPixels).toFloat())
                .setDuration(220).setInterpolator(ease)
                .withEndAction {
                    activity.removeOverlay(scrim)
                    onChanged()
                }.start()
        }

        fun pct(v: Float) = "%.0f%%".format(v * 100)

        fun scaled(b: Bitmap, long: Int): Bitmap {
            val k = long.toFloat() / maxOf(b.width, b.height)
            return if (k >= 1f) b.copy(Bitmap.Config.ARGB_8888, false)
            else Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
        }

        fun chart(): Bitmap {
            val w = 1200; val h = 800
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.drawColor(0xFF2A2A2A.toInt())
            val patches = intArrayOf(
                0x735244, 0xc29682, 0x627a9d, 0x576c43, 0x8580b1, 0x67bdaa,
                0xd67e2c, 0x505ba6, 0xc15a63, 0x5e3c6c, 0x9dbc40, 0xe0a32e,
                0x383d96, 0x469449, 0xaf363c, 0xe7c71f, 0xbb5695, 0x0885a1,
                0xf3f3f2, 0xc8c8c8, 0xa0a0a0, 0x7a7a79, 0x555555, 0x343434)
            val cw = 170f; val ch = 140f; val gap = 22f
            val x0 = (w - 6 * cw - 5 * gap) / 2; val y0 = 60f
            for (i in patches.indices) {
                p.color = 0xFF000000.toInt() or patches[i]
                val x = x0 + (i % 6) * (cw + gap); val y = y0 + (i / 6) * (ch + gap)
                c.drawRoundRect(x, y, x + cw, y + ch, 14f, 14f, p)
            }
            p.shader = LinearGradient(x0, 0f, w - x0, 0f, Color.BLACK, Color.WHITE, Shader.TileMode.CLAMP)
            c.drawRoundRect(x0, 712f, w - x0, 740f, 10f, 10f, p)
            p.shader = LinearGradient(x0, 0f, w - x0, 0f, intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED),
                null, Shader.TileMode.CLAMP)
            c.drawRoundRect(x0, 752f, w - x0, 780f, 10f, 10f, p)
            return bmp
        }

        renderPreview = { fast, first ->
            val b = base
            if (b != null && alive) {
                val id = recipe.lut
                previewName.text = id?.let { LutCatalog.label(it) } ?: "无 LUT"
                val t = token.incrementAndGet()
                val strength = recipe.lutStrength
                worker.execute {
                    if (!alive || t != token.get()) return@execute
                    val table = id?.let { LutCatalog.table(activity, it) }
                    val src = if (fast) scaled(b, 640) else scaled(b, 1400)
                    val out = if (table == null) src else {
                        val px = IntArray(src.width * src.height)
                        src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
                        LutImport.apply(table, LutCatalog.size, px, strength)
                        Bitmap.createBitmap(px, src.width, src.height, Bitmap.Config.ARGB_8888)
                    }
                    activity.runOnUiThread {
                        if (!alive || t != token.get()) return@runOnUiThread
                        if (fast || first) {
                            preview.setImageBitmap(out)
                            if (first) preview.develop(1100)
                            return@runOnUiThread
                        }
                        previewBack.setImageDrawable(preview.drawable)
                        preview.alpha = 0f
                        preview.setImageBitmap(out)
                        preview.animate().alpha(1f).setDuration(240).start()
                    }
                }
            }
        }

        fun compare(on: Boolean) {
            val b = base ?: return
            if (on) {
                previewBack.setImageDrawable(preview.drawable)
                preview.setImageBitmap(scaled(b, 1400))
                previewHint.text = "原图"
                Haptic.tick(preview)
            } else {
                previewHint.text = "按住看原图"
                renderPreview(false, false)
            }
        }

        fun choose(lut: LutCatalog.Lut?) {
            if (lut?.id == recipe.lut && (lut == null || recipe.lutOn)) return
            recipe = recipe.copy(lut = lut?.id, lutOn = lut != null || recipe.lutOn)
            Recipe.save(activity, recipe)
            lut?.let { LutCatalog.used(activity, it.id) }
            adapter.notifyDataSetChanged()
            renderPreview(false, false)
            Haptic.tick(preview)
        }

        fun displayName(uri: Uri): String? = runCatching {
            activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()

        fun importAll(uris: List<Uri>) {
            importing.visibility = View.VISIBLE
            importing.alpha = 0f; importing.translationY = activity.dp(30).toFloat()
            importing.animate().alpha(1f).translationY(0f).setDuration(360).setInterpolator(Ease.spring).start()
            importRing.indeterminate = true
            importText.text = "导入中…"
            Executors.newSingleThreadExecutor().execute {
                val done = mutableListOf<LutCatalog.Lut>()
                val failed = mutableListOf<LutImport.Failure>()
                uris.forEachIndexed { k, uri ->
                    val name = displayName(uri) ?: "LUT"
                    activity.runOnUiThread { if (alive) importText.text = "导入中 ${k + 1} / ${uris.size}  $name" }
                    if (!LutImport.accepts(name)) { failed += LutImport.Failure(name, "不是 LUT 文件（支持 .cube .3dl Hald .zip）"); return@forEachIndexed }
                    val grp = if (LutImport.extension(name) == "zip") name.substringBeforeLast('.') else LutCatalog.MY_GROUP
                    runCatching {
                        activity.contentResolver.openInputStream(uri)?.use { input ->
                            LutImport.read(name, input, { done += LutCatalog.add(activity, it, grp) }, { failed += it })
                        } ?: throw IllegalStateException("打不开")
                    }.onFailure { failed += LutImport.Failure(name, it.message ?: "读取失败") }
                }
                activity.runOnUiThread {
                    if (!alive) return@runOnUiThread
                    importing.animate().alpha(0f).translationY(activity.dp(30).toFloat()).setDuration(220)
                        .withEndAction { importing.visibility = View.GONE }.start()
                    LutCatalog.announce()
                    if (done.isNotEmpty()) {
                        Haptic.success(preview)
                        Hud.show(activity, Glyph.CHECK_CIRCLE, "导入 ${done.size} 个", Ui.GREEN)
                        group = done.first().group
                        query = ""; search.setText("")
                        refreshChips()
                        refilter(true)
                        choose(done.first())
                    }
                    if (failed.isNotEmpty()) {
                        OneMoreGlass.showAlertDialog(
                            activity,
                            title = "${failed.size} 个未导入",
                            message = failed.take(20).joinToString("\n") { "${it.name}：${it.reason}" },
                            confirmLabel = "好",
                            onConfirm = {},
                        )
                    }
                }
            }
        }

        fun pickFiles() {
            hideKeyboard()
            activity.pickDocuments(multiple = true) { uris -> if (alive && uris.isNotEmpty()) importAll(uris) }
        }

        fun field(text: String) = EditText(activity).apply {
            setText(text); setSelection(text.length); isSingleLine = true
            setPadding(activity.dp(20), activity.dp(12), activity.dp(20), activity.dp(12))
        }

        fun manage(lut: LutCatalog.Lut) {
            val fav = LutCatalog.isFavourite(activity, lut.id)
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            actions += (if (fav) "取消收藏" else "收藏") to {
                val on = LutCatalog.toggleFavourite(activity, lut.id)
                Hud.show(activity, if (on) Glyph.STAR_FILL else Glyph.STAR, if (on) "已收藏" else "已取消收藏", Ui.ACCENT)
            }
            if (lut.user) {
                actions += "重命名" to {
                    val input = field(lut.label)
                    AlertDialog.Builder(activity).setTitle("重命名").setView(input)
                        .setPositiveButton("好") { _, _ ->
                            LutCatalog.rename(activity, lut.id, input.text.toString())
                            if (lut.id == recipe.lut) renderPreview(false, false)
                        }.setNegativeButton("取消", null).show()
                }
                actions += "移到分组…" to {
                    val groups = (LutCatalog.userGroups() + LutCatalog.MY_GROUP).distinct().filter { it != lut.group }
                    AlertDialog.Builder(activity).setTitle("移到分组").setItems((groups + "新分组…").toTypedArray()) { _, i ->
                        if (i < groups.size) { LutCatalog.move(activity, lut.id, groups[i]); Hud.show(activity, Glyph.FOLDER_PLUS, groups[i]) }
                        else {
                            val input = field("")
                            AlertDialog.Builder(activity).setTitle("新分组").setView(input)
                                .setPositiveButton("好") { _, _ ->
                                    val g = input.text.toString().trim()
                                    if (g.isNotEmpty()) { LutCatalog.move(activity, lut.id, g); Hud.show(activity, Glyph.FOLDER_PLUS, g) }
                                }.setNegativeButton("取消", null).show()
                        }
                    }.show()
                }
                actions += "删除" to {
                    OneMoreGlass.showAlertDialog(
                        activity,
                        title = "删除“${lut.label}”？",
                        message = "导入的 LUT 文件将从手机删除。",
                        confirmLabel = "删除",
                        destructive = true,
                        cancelLabel = "取消",
                        onConfirm = {
                            if (recipe.lut == lut.id) { recipe = recipe.copy(lut = null); Recipe.save(activity, recipe); renderPreview(false, false) }
                            LutCatalog.delete(activity, listOf(lut.id))
                            Haptic.confirm(preview)
                            Hud.show(activity, Glyph.TRASH, "已删除")
                        },
                    )
                }
            }
            val info = if (lut.user) "导入的 ${lut.format.uppercase()} · 原 ${lut.sourceSize}³ → ${LutCatalog.size}³" else lut.group
            AlertDialog.Builder(activity).setTitle(lut.label)
                .setItems((actions.map { it.first } + info).toTypedArray()) { _, i -> actions.getOrNull(i)?.second?.invoke() }
                .show()
        }

        // Card view & adapter
        class Card : LinearLayout(activity) {
            val image = object : ImageView(activity) {
                override fun onMeasure(w: Int, h: Int) {
                    val width = MeasureSpec.getSize(w)
                    setMeasuredDimension(width, if (cardImageHeight > 0) cardImageHeight else width * 3 / 4)
                }
            }.apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val box = FrameLayout(activity).apply { background = rounded(Ui.SURFACE2, activity.dp(14).toFloat()); clipToOutline = true }
            val ring = View(activity)
            val check = IconView(activity, Glyph.CHECK, Ui.ON_ACCENT, 12).apply {
                background = rounded(Ui.ACCENT, activity.dp(10).toFloat()); setPadding(activity.dp(3), activity.dp(3), activity.dp(3), activity.dp(3))
            }
            val star = IconView(activity, Glyph.STAR_FILL, Color.WHITE, 13)
            val noneMark = IconView(activity, Glyph.CLOSE, Ui.SUB, 26)
            val name = activity.label("", Ui.FOOTNOTE, Ui.TEXT, bold = true).single()
            var key: String? = null

            init {
                orientation = VERTICAL
                box.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                box.addView(noneMark, FrameLayout.LayoutParams(activity.dp(26), activity.dp(26), Gravity.CENTER))
                box.addView(ring, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                box.addView(star, FrameLayout.LayoutParams(activity.dp(13), activity.dp(13), Gravity.TOP or Gravity.START).apply { setMargins(activity.dp(7), activity.dp(7), 0, 0) })
                box.addView(check, FrameLayout.LayoutParams(activity.dp(20), activity.dp(20), Gravity.TOP or Gravity.END).apply { setMargins(0, activity.dp(6), activity.dp(6), 0) })
                addView(box, matchWrap())
                addView(name, matchWrap().apply { topMargin = activity.dp(6) })
            }

            fun bind(lut: LutCatalog.Lut?, chosen: Boolean, fav: Boolean) {
                val k = lut?.id ?: NONE
                val fresh = key != k
                key = k
                name.text = lut?.label ?: "无 LUT"
                name.setTextColor(if (chosen) Ui.ACCENT else Ui.TEXT)
                ring.background = if (chosen) rounded(Color.TRANSPARENT, activity.dp(14).toFloat(), activity.dp(3), Ui.ACCENT) else null
                check.visibility = if (chosen) View.VISIBLE else View.GONE
                star.visibility = if (fav) View.VISIBLE else View.GONE
                noneMark.visibility = if (lut == null) View.VISIBLE else View.GONE
                if (lut == null) { image.setImageBitmap(small); image.alpha = 0.35f; return }
                image.alpha = 1f
                val cached = thumbs.get(k)
                if (cached != null) { image.setImageBitmap(cached); return }
                if (fresh) image.setImageDrawable(null)
                val src = small ?: return
                thumbWorker.execute {
                    if (!alive) return@execute
                    val table = LutCatalog.table(activity, lut.id) ?: return@execute
                    val px = IntArray(src.width * src.height)
                    src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
                    LutImport.apply(table, LutCatalog.size, px, 1f)
                    val out = Bitmap.createBitmap(px, src.width, src.height, Bitmap.Config.ARGB_8888)
                    thumbs.put(lut.id, out)
                    activity.runOnUiThread {
                        if (!alive || key != lut.id) return@runOnUiThread
                        image.setImageBitmap(out)
                        image.develop(600)
                    }
                }
            }

            fun chosenPop() {
                check.pop(0.4f)
                box.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).withEndAction {
                    box.animate().scaleX(1f).scaleY(1f).setDuration(360).setInterpolator(Ease.bouncy).start()
                }.start()
            }
        }

        adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int): Any? = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val card = convertView as? Card ?: Card()
                val lut = shown[position]
                val chosen = if (lut == null) recipe.lut == null || !recipe.lutOn else lut.id == recipe.lut && recipe.lutOn
                card.bind(lut, chosen, lut != null && LutCatalog.isFavourite(activity, lut.id))
                return card
            }
        }

        refreshChips = {
            chips.removeAllViews()
            val keys = listOf(FAVOURITES, RECENT, ALL) + LutCatalog.userGroups() + LutCatalog.groups().filter { it !in LutCatalog.userGroups() }
            if (group !in keys) group = ALL
            keys.forEach { key ->
                val (text, glyph) = when (key) {
                    FAVOURITES -> "收藏" to Glyph.STAR
                    RECENT -> "最近" to Glyph.TIMER
                    ALL -> "全部" to null
                    else -> key to (if (key in LutCatalog.userGroups()) Glyph.FOLDER_PLUS else null)
                }
                val chip = Chip(activity, text, glyph = glyph).apply { on = key == group }
                chip.onClick = {
                    if (group != key) {
                        group = key
                        for (i in 0 until chips.childCount) (chips.getChildAt(i) as Chip).on = chips.getChildAt(i) === chip
                        chip.pop(0.86f)
                        chipScroll.smoothScrollTo((chip.left - (chipScroll.width - chip.width) / 2).coerceAtLeast(0), 0)
                        refilter(true)
                    }
                }
                chips.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = activity.dp(8) })
            }
            chipScroll.post {
                val i = keys.indexOf(group)
                chips.getChildAt(i)?.let { chipScroll.scrollTo((it.left - (chipScroll.width - it.width) / 2).coerceAtLeast(0), 0) }
            }
        }

        refilter = { animate ->
            val fav = LutCatalog.favourites(activity)
            val q = query.lowercase()
            val list: List<LutCatalog.Lut?> = if (q.isNotEmpty()) {
                LutCatalog.listed.filter { it.label.lowercase().contains(q) || it.group.lowercase().contains(q) }
            } else when (group) {
                FAVOURITES -> LutCatalog.all.filter { it.id in fav }
                RECENT -> LutCatalog.recent(activity).mapNotNull { LutCatalog.find(it) }
                ALL -> listOf<LutCatalog.Lut?>(null) + LutCatalog.listed
                else -> LutCatalog.listed.filter { it.group == group }
            }
            shown = list
            emptyNote.text = when {
                q.isNotEmpty() -> "没有找到“$query”"
                group == FAVOURITES -> "还没有收藏\n长按任意 LUT 收藏它"
                group == RECENT -> "还没有用过 LUT"
                else -> "这个分组是空的"
            }
            emptyNote.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            adapter.notifyDataSetChanged()
            if (animate) { grid.setSelection(0); grid.scheduleLayoutAnimation() }
        }

        // Top bar
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.iconButton(Glyph.CHEVRON_LEFT, Ui.TEXT, 38, filled = true, description = "返回") { dismiss() })
            addView(activity.label("风格 LUT", Ui.TITLE, Ui.TEXT, bold = true).single(),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = activity.dp(10) })
            addView(activity.button("导入", primary = true, glyph = Glyph.PLUS) { pickFiles() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val frame = FrameLayout(activity).apply { background = rounded(Ui.SURFACE2, activity.dp(20).toFloat()); clipToOutline = true }
        previewBack = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        preview = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(previewBack, frameMatch())
        frame.addView(preview, frameMatch())
        previewName = activity.label("", Ui.HEADLINE, Color.WHITE, bold = true).single()
        val caption = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(14), activity.dp(26), activity.dp(14), activity.dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x99000000.toInt(), 0x00000000))
            addView(previewName)
        }
        frame.addView(caption, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        previewHint = activity.label("按住看原图", Ui.CAPTION, Color.WHITE, bold = true).apply {
            background = rounded(0x66000000, activity.dp(10).toFloat())
            setPadding(activity.dp(9), activity.dp(4), activity.dp(9), activity.dp(4))
        }
        frame.addView(previewHint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END).apply { setMargins(0, activity.dp(10), activity.dp(10), 0) })
        spinner = RingProgress(activity).apply { indeterminate = true }
        frame.addView(spinner, FrameLayout.LayoutParams(activity.dp(30), activity.dp(30), Gravity.CENTER))
        frame.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { compare(true); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { compare(false); true }
                else -> true
            }
        }

        strengthValue = activity.label(pct(recipe.lutStrength), Ui.SUBHEAD, Ui.ACCENT, bold = true).apply { typeface = Ui.mono }
        val slider = IosSlider(activity, 0f, 1f, recipe.lutStrength, 0.05f, 0.8f).apply {
            onDrag = { v -> strengthValue.text = pct(v); recipe = recipe.copy(lutStrength = v); renderPreview(true, false) }
            onRelease = { v -> recipe = recipe.copy(lutStrength = v); Recipe.save(activity, recipe); renderPreview(false, false) }
        }
        val strength = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(IconView(activity, Glyph.SLIDERS, Ui.SUB, 18), LinearLayout.LayoutParams(activity.dp(18), activity.dp(18)).apply { marginEnd = activity.dp(4) })
            addView(slider, LinearLayout.LayoutParams(0, activity.dp(36), 1f))
            addView(strengthValue, LinearLayout.LayoutParams(activity.dp(48), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = activity.dp(4) })
            addView(activity.button("无", glyph = Glyph.CLOSE) { choose(null) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        search = EditText(activity).apply {
            hint = "搜索 LUT"
            setHintTextColor(Ui.DIM)
            setTextColor(Ui.TEXT)
            textSize = Ui.BODY
            isSingleLine = true
            background = null
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim().orEmpty(); refilter(false) }
            })
        }
        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.SURFACE2, activity.dp(14).toFloat())
            setPadding(activity.dp(12), 0, activity.dp(6), 0)
            addView(IconView(activity, Glyph.SEARCH, Ui.SUB, 17), LinearLayout.LayoutParams(activity.dp(17), activity.dp(17)).apply { marginEnd = activity.dp(6) })
            addView(search, LinearLayout.LayoutParams(0, activity.dp(40), 1f))
            addView(activity.iconButton(Glyph.CLOSE, Ui.SUB, 28, filled = false, description = "清除") { search.setText(""); hideKeyboard() },
                LinearLayout.LayoutParams(activity.dp(28), activity.dp(28)))
        }
        chips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, activity.dp(2), 0, activity.dp(2)) }
        chipScroll = activity.hScroll(chips)

        grid = GridView(activity).apply {
            this.adapter = adapter
            verticalSpacing = activity.dp(12)
            horizontalSpacing = activity.dp(10)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = android.graphics.drawable.ColorDrawable(0)
            clipToPadding = false
            setPadding(0, activity.dp(4), 0, activity.dp(32))
            isVerticalScrollBarEnabled = false
            layoutAnimation = LayoutAnimationController(AnimationSet(true).apply {
                addAnimation(AlphaAnimation(0f, 1f))
                addAnimation(TranslateAnimation(0f, 0f, activity.dp(22).toFloat(), 0f))
                duration = 320
                interpolator = DecelerateInterpolator(2f)
            }, 0.06f)
            setOnItemClickListener { _, view, i, _ -> Haptic.select(view); choose(shown.getOrNull(i)); (view as? Card)?.chosenPop() }
            setOnItemLongClickListener { _, view, i, _ -> shown.getOrNull(i)?.let { Haptic.confirm(view); manage(it) }; true }
            addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ ->
                if (r - l != or_ - ol) numColumns = (v.width / activity.dp(104)).coerceIn(3, 7)
            }
        }
        emptyNote = activity.label("", Ui.SUBHEAD, Ui.SUB).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        val gridBox = FrameLayout(activity).apply {
            addView(grid, frameMatch())
            addView(emptyNote, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply { topMargin = activity.dp(40) })
        }

        importRing = RingProgress(activity).apply { thickness = activity.dp(3).toFloat() }
        importText = activity.label("", Ui.SUBHEAD, Ui.TEXT, bold = true)
        importing = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.HUD, activity.dp(22).toFloat(), 1, Ui.LINE)
            elevation = activity.dp(10).toFloat()
            setPadding(activity.dp(16), activity.dp(12), activity.dp(20), activity.dp(12))
            addView(importRing, LinearLayout.LayoutParams(activity.dp(28), activity.dp(28)).apply { marginEnd = activity.dp(12) })
            addView(importText)
            visibility = View.GONE
        }

        if (!wide) {
            val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.dp(16), activity.dp(8), activity.dp(16), 0) }
            col.addView(bar, matchWrap())
            val h = (activity.resources.displayMetrics.heightPixels * 0.28f).toInt().coerceIn(activity.dp(160), activity.dp(280))
            col.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply { topMargin = activity.dp(8) })
            col.addView(strength, matchWrap().apply { topMargin = activity.dp(8) })
            col.addView(searchBox, matchWrap().apply { topMargin = activity.dp(6) })
            col.addView(chipScroll, matchWrap().apply { topMargin = activity.dp(10) })
            col.addView(gridBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = activity.dp(10) })
            root.addView(col, frameMatch())
        } else {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(activity.dp(16), activity.dp(8), activity.dp(16), 0) }
            val left = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, activity.dp(14)) }
            left.addView(bar, matchWrap())
            left.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = activity.dp(8) })
            left.addView(strength, matchWrap().apply { topMargin = activity.dp(8) })
            val right = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            right.addView(searchBox, matchWrap().apply { topMargin = activity.dp(4) })
            right.addView(chipScroll, matchWrap().apply { topMargin = activity.dp(8) })
            right.addView(gridBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = activity.dp(8) })
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.25f).apply { marginStart = activity.dp(16) })
            root.addView(row, frameMatch())
        }
        root.addView(importing, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = activity.dp(28) })

        activity.padForSystemBars(root)
        scrim.addView(root, frameMatch())
        activity.pushOverlay(scrim) { dismiss(); true }
        scrim.animate().alpha(1f).setDuration(200).start()
        root.animate().translationY(0f).setDuration(280).setInterpolator(ease).start()

        refreshChips()
        refilter(true)
        spinner.visibility = View.VISIBLE
        Preview.render(activity, recipe.copy(lutOn = false)) { bmp, _ ->
            if (!alive) return@render
            val b = bmp ?: chart()
            base = b
            val w = activity.dp(220)
            small = Bitmap.createScaledBitmap(b, w, (w.toFloat() * b.height / b.width).toInt().coerceAtLeast(1), true)
            spinner.visibility = View.GONE
            thumbs.evictAll()
            adapter.notifyDataSetChanged()
            renderPreview(false, true)
        }
    }
}
