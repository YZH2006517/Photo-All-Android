package studio.photoall.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * 照片书 (ported from PhotoZine, the iOS photo-book editor): a book is a cover and pages of photos
 * laid out by a template, kept in the app's own files (books.json, templates.json and a copy of
 * every photo at most 2600 px). Subject cut-outs (Vision on iOS) are left out: no models here.
 */

private fun rgb(r: Double, g: Double, b: Double) = Color.rgb((r * 255).roundToInt(), (g * 255).roundToInt(), (b * 255).roundToInt())

data class BookColor(val argb: Int) {
    /** Dark enough that white type reads on it. */
    val usesLightInk: Boolean get() {
        fun lin(v: Int): Double { val c = v / 255.0; return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(Color.red(argb)) + 0.7152 * lin(Color.green(argb)) + 0.0722 * lin(Color.blue(argb)) < 0.18
    }
    val contrastInk: Int get() = if (usesLightInk) Color.WHITE else Color.BLACK
    /** The desk's two ends when this is the desk's colour. */
    val desk: Pair<Int, Int> get() {
        val r = Color.red(argb) / 255f; val g = Color.green(argb) / 255f; val b = Color.blue(argb) / 255f
        return Color.rgb(r * 0.86f + 0.14f, g * 0.86f + 0.14f, b * 0.86f + 0.14f) to Color.rgb(r * 0.76f, g * 0.76f, b * 0.76f)
    }
}

enum class BookStyle(val title: String, val paper: Int, val ink: Int, val mono: Boolean) {
    IVORY("米白画册", rgb(0.97, 0.94, 0.87), rgb(0.24, 0.18, 0.12), false),
    INDIGO("蓝调笔记", rgb(0.88, 0.91, 0.98), rgb(0.16, 0.23, 0.44), true),
    MOSS("苔绿档案", rgb(0.89, 0.92, 0.83), rgb(0.16, 0.26, 0.16), false),
}

enum class BookBinding(
    val title: String,
    val rawValue: String,
    val paperThickness: Float, // mm per sheet
    val boardThickness: Float, // mm
    val flex: Float,
    val gutterStrength: Float,
    val settleTime: Float,     // seconds
) {
    CLOTH("布面精装", "cloth", 0.18f, 2.8f, 1.38f, 0.22f, 0.48f),
    LAYFLAT("厚页平摊", "layflat", 1.02f, 2.2f, 0.21f, 0.055f, 0.62f),
    BOOKLET("骑马钉小志", "booklet", 0.12f, 0.42f, 1.75f, 0.12f, 0.39f);

    val isRigidCover: Boolean get() = this != BOOKLET
    fun overhang(scale: Float): Float = scale * if (this == BOOKLET) 0.9f else 2.1f

    companion object {
        fun ofRaw(s: String?): BookBinding = when (s?.lowercase()) {
            "layflat" -> LAYFLAT
            "booklet" -> BOOKLET
            else -> CLOTH
        }
    }
}

enum class PageLayout(val title: String) {
    GRID("网格"), FEATURE("主图"), BAND("横排"), MATTED("留白"), EDITION("模板");

    fun frames(count: Int, area: RectF, gap: Float): List<RectF> {
        if (count <= 0) return emptyList()
        return when (this) {
            GRID, MATTED, EDITION -> {
                val columns = if (count == 1) 1 else if (count <= 4) 2 else 3
                val rows = (count + columns - 1) / columns
                val h = (area.height() - (rows - 1) * gap) / rows
                (0 until rows).flatMap { row ->
                    val items = min(columns, count - row * columns)
                    val w = (area.width() - (items - 1) * gap) / items
                    (0 until items).map { col -> RectF(area.left + col * (w + gap), area.top + row * (h + gap), area.left + col * (w + gap) + w, area.top + row * (h + gap) + h) }
                }
            }
            FEATURE -> {
                if (count <= 1) return listOf(RectF(area))
                val main = RectF(area.left, area.top, area.right, area.top + area.height() * 0.61f)
                listOf(main) + GRID.frames(count - 1, RectF(area.left, main.bottom + gap, area.right, area.bottom), gap)
            }
            BAND -> {
                val rows = min(3, count)
                val h = (area.height() - (rows - 1) * gap) / rows
                (0 until rows).flatMap { row ->
                    val items = count / rows + if (row < count % rows) 1 else 0
                    val w = (area.width() - (items - 1) * gap) / items
                    (0 until items).map { col -> RectF(area.left + col * (w + gap), area.top + row * (h + gap), area.left + col * (w + gap) + w, area.top + row * (h + gap) + h) }
                }
            }
        }
    }
}

enum class BookTemplate(val title: String, val detail: String, val style: BookStyle, private val coverArgb: Int?, private val coverInkArgb: Int?, val rhythm: IntArray) {
    GALLERY("留白画册", "单图留白 · 少量文字", BookStyle.IVORY, null, null, intArrayOf(1)),
    STREET("城市日记", "跨页节奏 · 大小图混排", BookStyle.INDIGO, rgb(0.20, 0.25, 0.39), rgb(0.99, 0.96, 0.88), intArrayOf(1, 3, 2)),
    FIELD("自然笔记", "主图与细节 · 章节式编排", BookStyle.MOSS, rgb(0.35, 0.40, 0.27), rgb(0.99, 0.96, 0.88), intArrayOf(3, 2, 1)),
    POSTCARD("旅途明信片", "横幅双图 · 旅行图注", BookStyle.IVORY, rgb(0.72, 0.38, 0.27), rgb(0.99, 0.96, 0.88), intArrayOf(2, 1)),
    CONTACT("胶片索引", "密集网格 · 连续影像", BookStyle.INDIGO, rgb(0.81, 0.74, 0.57), null, intArrayOf(6, 4));

    val cover: Int get() = coverArgb ?: style.paper
    val coverInk: Int get() = coverInkArgb ?: style.ink

    fun layout(index: Int): PageLayout = when (this) {
        GALLERY, CONTACT -> PageLayout.GRID
        STREET -> if (index % 3 == 0) PageLayout.GRID else PageLayout.FEATURE
        FIELD -> PageLayout.FEATURE
        POSTCARD -> PageLayout.BAND
    }
}

/** The desk the book lies open on. */
enum class Surface(val title: String, val light: Int, val dark: Int) {
    LIMESTONE("灰砂", rgb(0.88, 0.85, 0.80), rgb(0.66, 0.61, 0.54)),
    WALNUT("暖木", rgb(0.70, 0.54, 0.38), rgb(0.43, 0.29, 0.19)),
    GRAPHITE("炭灰", rgb(0.39, 0.43, 0.43), rgb(0.20, 0.23, 0.24)),
}

/** Moves, sizes and turns a piece on the page (offsets are a share of the page, ±0.8 at the ends). */
data class Placement(var scale: Float = 1f, var x: Float = 0f, var y: Float = 0f, var rotation: Float = 0f) {
    val isDefault get() = this == Placement()
}

enum class TextAlign(val title: String) { LEFT("左对齐"), CENTER("居中"), RIGHT("右对齐") }

/** A typeface family: Chinese falls to the phone's 宋体 for the serif ones and 黑体 for the others. */
enum class TextFont(val title: String, val family: String) {
    SERIF("宋体", "serif"), SANS("黑体", "sans-serif"), ROUND("圆润", "sans-serif-medium"), MONO("等宽", "monospace"), HAND("手写", "cursive")
}

enum class TextWeight(val title: String, val value: Int) { LIGHT("细", 300), REGULAR("常规", 400), MEDIUM("中粗", 500), BOLD("粗", 700) }

/** What lies under words: nothing, a slip of paper, or a block of their colour's opposite. */
enum class TextBack(val title: String) { NONE("无"), PAPER("纸签"), INK("色块") }

/**
 * How words look and lie: [font] null follows the book's paper (等宽 for 胶片, else 宋体), [size]
 * times the place's own size, [weight] null the place's own, [tracking] em between letters,
 * [leading] times the line height.
 */
data class TextStyle(
    var placement: Placement = Placement(), var color: BookColor? = null, var align: TextAlign = TextAlign.LEFT, var bold: Boolean = false,
    var font: TextFont? = null, var size: Float = 1f, var weight: TextWeight? = null, var italic: Boolean = false,
    var tracking: Float = 0f, var leading: Float = 1f, var back: TextBack = TextBack.NONE,
)

/** Words set anywhere on a page or the cover. */
data class TextBox(var text: String = "", var style: TextStyle = TextStyle(align = TextAlign.CENTER), val id: String = UUID.randomUUID().toString())

enum class PhotoEdge(val title:String) { ORIGINAL("原样"), ROUNDED("圆边"), SOFT("柔边"), PRESSED("压印"), WASH("晕染") }

enum class Finish(val title: String) { SQUARE("直角"), ROUNDED("圆角"), WHITE_BORDER("白边") }

/** A photo in a frame: [image] the stored copy; zoom/x/y/rotation crop it inside the frame, [placement] moves the frame. */
data class BookPhoto(
    var image: String = UUID.randomUUID().toString(),
    var zoom: Float = 1f, var x: Float = 0f, var y: Float = 0f, var rotation: Float = 0f,
    var placement: Placement = Placement(), var finish: Finish = Finish.SQUARE, var opacity: Float = 1f,
    val id: String = UUID.randomUUID().toString(),
) {
    var edge:PhotoEdge=PhotoEdge.ORIGINAL
    var edgeAmount:Float=.56f
    fun copyStyleFrom(o: BookPhoto) { zoom = o.zoom; x = o.x; y = o.y; rotation = o.rotation; placement = o.placement.copy(); finish = o.finish; opacity = o.opacity; edge=o.edge;edgeAmount=o.edgeAmount }
}

data class BookPage(
    var caption: String = "",
    var layout: PageLayout = PageLayout.GRID,
    var paper: BookStyle? = null,
    var paperColor: BookColor? = null,
    var captionStyle: TextStyle = TextStyle(),
    val photos: MutableList<BookPhoto> = mutableListOf(),
    val id: String = UUID.randomUUID().toString(),
) {
    /** Words set freely on the page, over its photos and caption. */
    var autoLeaf:String?=null
    val texts: MutableList<TextBox> = mutableListOf()
    var letterLayers: String = "[]"
    /** This page's paper (null: the book's). */
    var material: PaperMaterial? = null
}

/** What the inner pages are printed on (aligned with PhotoBookSimple `BookPaperStock`). */
enum class PaperMaterial(
    val title: String,
    val thicknessMm: Float,
    val flexibility: Float,
) {
    MATTE("胶版纸", 0.19f, 0.96f),
    GLOSS("缎面相纸", 0.27f, 0.68f),
    COTTON("厚卡哑光", 1.02f, 0.16f);

    companion object {
        /** Backwards-compatible reader: legacy KRAFT / RICE / LINEN fold into MATTE. */
        fun parse(raw: String?): PaperMaterial? = when (raw?.trim()?.uppercase()) {
            "MATTE", "KRAFT", "RICE", "LINEN" -> MATTE
            "GLOSS" -> GLOSS
            "COTTON" -> COTTON
            else -> null
        }
    }
}

/** What the cover's boards are covered with (aligned with PhotoBookSimple `BookCoverStock`). */
enum class CoverMaterial(val title: String) {
    CLOTH("亚麻布面"),
    PAPER("哑光纸板");

    companion object {
        /** Backwards-compatible reader: legacy LEATHER -> CLOTH, GLOSS -> PAPER. */
        fun parse(raw: String?): CoverMaterial? = when (raw?.trim()?.uppercase()) {
            "CLOTH", "LEATHER" -> CLOTH
            "PAPER", "GLOSS" -> PAPER
            else -> null
        }
    }
}

/** How the cover is laid: as its template, words alone, or one photo over all of it. */
enum class CoverLayout(val title: String) { TEMPLATE("跟随模板"), TEXT("纯文字"), FULL("满版照片") }

data class PhotoBook(
    var title: String = "未命名照片书",
    var subtitle: String = "",
    var style: BookStyle = BookStyle.IVORY,
    var cover: BookPhoto? = null,
    var template: BookTemplate? = null,
    var savedTemplate: String? = null,
    var surface: Surface? = null,
    var coverColor: BookColor? = null,
    var paperColor: BookColor? = null,
    var inkColor: BookColor? = null,
    var deskColor: BookColor? = null,
    var titleStyle: TextStyle = TextStyle(),
    var subtitleStyle: TextStyle = TextStyle(),
    val pages: MutableList<BookPage> = mutableListOf(),
    var edited: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
) {
    var editionID:String?=null
    val edition:FolioEdition? get()=FolioCatalog.get(editionID)
    var coverArtRevision:Int?=null
    var showCoverMarks=true
    var showFooters=true
    var coverLayout: CoverLayout = CoverLayout.TEMPLATE
    /** Words set freely on the cover. */
    val coverTexts: MutableList<TextBox> = mutableListOf()
    var coverLetterLayers: String = "[]"
    /** The inner pages' paper (a page may have its own) and the cover's covering. */
    var material: PaperMaterial = PaperMaterial.MATTE
    var coverMaterial: CoverMaterial = CoverMaterial.CLOTH
    /** Physical bookbinding style (PhotoZine BookEngine: 布面精装 / 厚页平摊 / 骑马钉小志). */
    var binding: BookBinding = BookBinding.CLOTH
    fun material(p: BookPage) = p.material ?: material
    val displayTitle get() = title.trim().ifEmpty { "未命名照片书" }
    val coverPaper get() = coverColor?.argb ?: edition?.colors?.get(0) ?: template?.cover ?: style.paper
    val coverInk get() = coverColor?.contrastInk ?: edition?.colors?.get(1) ?: template?.coverInk ?: style.ink
    fun paper(p: BookPage) = p.paperColor?.argb ?: p.paper?.paper ?: paperColor?.argb ?: edition?.paper ?: style.paper
    fun ink(p: BookPage): Int {
        inkColor?.let { return it.argb }
        (p.paperColor ?: if (p.paper == null) paperColor else null)?.let { return it.contrastInk }
        return (p.paper ?: style).ink
    }

    fun applyTemplate(t: BookTemplate) {
        template = t; savedTemplate = null; style = t.style
        for ((i, p) in pages.withIndex()) p.layout = t.layout(i)
    }

    fun installEdition(t:FolioEdition,reflow:Boolean=true) {
        editionID=t.id;template=null;savedTemplate=null;coverArtRevision=2
        if(reflow) pages.forEach{it.layout=PageLayout.EDITION;it.autoLeaf=null}
        binding=t.binding;coverMaterial=if(binding==BookBinding.CLOTH)CoverMaterial.CLOTH else CoverMaterial.PAPER
        titleStyle.font=runCatching{TextFont.valueOf(t.font.uppercase())}.getOrDefault(TextFont.SERIF)
        titleStyle.align=runCatching{TextAlign.valueOf(t.align.uppercase())}.getOrDefault(TextAlign.CENTER)
        titleStyle.tracking=t.tracking
    }

    /** A deep copy (through the stored form). */
    fun copyDeep(): PhotoBook = Json.book(Json.of(this))

    companion object {
        /** 一键成册: the photos dealt onto pages by the template's rhythm. */
        fun assembled(title: String, template: BookTemplate, photos: List<BookPhoto>, binding: BookBinding = BookBinding.CLOTH): PhotoBook {
            val pages = mutableListOf<BookPage>()
            var at = 0
            while (at < photos.size) {
                val end = min(at + template.rhythm[pages.size % template.rhythm.size], photos.size)
                pages += BookPage(layout = template.layout(pages.size), photos = photos.subList(at, end).toMutableList())
                at = end
            }
            if (pages.isEmpty()) pages += BookPage(layout = template.layout(0))
            return PhotoBook(title = title, style = template.style, cover = photos.firstOrNull()?.let { BookPhoto(image = it.image) }, template = template, pages = pages).also {
                it.binding = binding
                it.coverMaterial = if (binding == BookBinding.CLOTH) CoverMaterial.CLOTH else CoverMaterial.PAPER
            }
        }
    }
}

/** 我的模板: a book's colours and layouts kept without its photos, to start the next book with. */
class SavedTemplate(val id: String, val name: String, private val skeleton: PhotoBook) {
    val pageCount get() = max(1, skeleton.pages.size)

    /** Its cover, titled with its name, for the chooser. */
    val preview: PhotoBook get() = skeleton.copyDeep().also { it.title = name; it.subtitle = ""; it.cover = null; it.pages.clear() }

    fun assemble(title: String, photos: List<BookPhoto>): PhotoBook {
        val book = skeleton.copyDeep().also { it.title = title; it.subtitle = ""; it.savedTemplate = id; it.pages.clear() }
        book.cover = photos.firstOrNull()?.let { p -> BookPhoto(image = p.image).also { c -> skeleton.cover?.let { c.copyStyleFrom(it) } } }
        val patterns = skeleton.pages.ifEmpty { listOf(BookPage(layout = skeleton.template?.layout(0) ?: PageLayout.GRID)) }
            .map { p -> p to max(p.photos.size, 0) }.let { list -> if (list.all { it.second == 0 }) list.map { it.first to 1 } else list }
        val repeats = patterns.filter { it.second > 0 }
        var at = 0
        fun page(pattern: Pair<BookPage, Int>): BookPage {
            val end = min(photos.size, at + pattern.second)
            val p = BookPage(photos = photos.subList(at, end).map { BookPhoto(image = it.image) }.toMutableList())
            at = end
            styleLike(p, pattern.first)
            return p
        }
        for (pattern in patterns) book.pages += page(pattern)
        var n = 0
        while (at < photos.size) { book.pages += page(repeats[n % repeats.size]); n++ }
        return book
    }

    /** Puts this template's look on [book], keeping its photos and words. */
    fun apply(book: PhotoBook) {
        book.template = skeleton.template; book.savedTemplate = id; book.style = skeleton.style; book.surface = skeleton.surface
        book.binding = skeleton.binding; book.coverLayout = skeleton.coverLayout; book.material = skeleton.material; book.coverMaterial = skeleton.coverMaterial
        book.coverColor = skeleton.coverColor; book.paperColor = skeleton.paperColor; book.inkColor = skeleton.inkColor; book.deskColor = skeleton.deskColor
        book.titleStyle = skeleton.titleStyle.copy(placement = skeleton.titleStyle.placement.copy())
        book.subtitleStyle = skeleton.subtitleStyle.copy(placement = skeleton.subtitleStyle.placement.copy())
        skeleton.cover?.let { s -> book.cover?.copyStyleFrom(s) }
        if (skeleton.pages.isEmpty()) return
        for ((i, p) in book.pages.withIndex()) styleLike(p, skeleton.pages[i % skeleton.pages.size])
    }

    private fun styleLike(p: BookPage, pattern: BookPage) {
        p.layout = pattern.layout; p.paper = pattern.paper; p.paperColor = pattern.paperColor; p.material = pattern.material
        p.captionStyle = pattern.captionStyle.copy(placement = pattern.captionStyle.placement.copy())
        for (i in 0 until min(p.photos.size, pattern.photos.size)) p.photos[i].copyStyleFrom(pattern.photos[i])
        // the template's own words come along (a page's set titles, its notes)
        for (t in pattern.texts) p.texts += t.copy(style = t.style.copy(placement = t.style.placement.copy()), id = UUID.randomUUID().toString())
    }

    companion object {
        fun of(name: String, book: PhotoBook) = SavedTemplate(UUID.randomUUID().toString(), name, book.copyDeep().also { it.title = ""; it.subtitle = "" })
        fun toJson(t: SavedTemplate) = JSONObject().put("id", t.id).put("name", t.name).put("book", Json.of(t.skeleton))
        fun fromJson(o: JSONObject) = SavedTemplate(o.getString("id"), o.getString("name"), Json.book(o.getJSONObject("book")))
    }
}

/** The stored form (JSON). */
object Json {
    private fun color(c: BookColor?): Any = c?.argb ?: JSONObject.NULL
    private fun color(o: JSONObject, k: String): BookColor? = if (o.has(k) && !o.isNull(k)) BookColor(o.getInt(k)) else null
    private inline fun <reified E : Enum<E>> enumOf(o: JSONObject, k: String): E? =
        if (o.has(k) && !o.isNull(k)) runCatching { enumValueOf<E>(o.getString(k).replace(Regex("([a-z])([A-Z])"),"$1_$2").uppercase()) }.getOrNull() else null

    private fun of(p: Placement) = JSONObject().put("s", p.scale.toDouble()).put("x", p.x.toDouble()).put("y", p.y.toDouble()).put("r", p.rotation.toDouble())
    private fun placement(o: JSONObject?) = if (o == null) Placement() else
        Placement(o.optDouble("s", 1.0).toFloat(), o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat(), o.optDouble("r", 0.0).toFloat())

    private fun of(t: TextStyle) = JSONObject().put("p", of(t.placement)).put("c", color(t.color)).put("a", t.align.name).put("b", t.bold)
        .put("font", t.font?.name ?: JSONObject.NULL).put("size", t.size.toDouble()).put("w", t.weight?.name ?: JSONObject.NULL)
        .put("i", t.italic).put("tr", t.tracking.toDouble()).put("ld", t.leading.toDouble()).put("bk", t.back.name)
    private fun text(o: JSONObject?, align: TextAlign = TextAlign.LEFT) = if (o == null) TextStyle(align = align) else
        TextStyle(placement(o.optJSONObject("p")), color(o, "c"), enumOf<TextAlign>(o, "a") ?: align, o.optBoolean("b"),
            enumOf<TextFont>(o, "font"), o.optDouble("size", 1.0).toFloat(),
            // 粗体 of before is the bold weight now
            enumOf<TextWeight>(o, "w") ?: if (o.optBoolean("b")) TextWeight.BOLD else null,
            o.optBoolean("i"), o.optDouble("tr", 0.0).toFloat(), o.optDouble("ld", 1.0).toFloat(), enumOf<TextBack>(o, "bk") ?: TextBack.NONE)

    private fun of(b: TextBox) = JSONObject().put("id", b.id).put("t", b.text).put("s", of(b.style))
    private fun box(o: JSONObject) = TextBox(o.optString("t"), text(o.optJSONObject("s"), TextAlign.CENTER), o.optString("id").ifEmpty { UUID.randomUUID().toString() })
    private fun boxes(a: JSONArray?) = List(a?.length() ?: 0) { box(a!!.getJSONObject(it)) }
    private fun of(list: List<TextBox>) = JSONArray().also { a -> list.forEach { a.put(of(it)) } }

    private fun of(p: BookPhoto) = JSONObject().put("id", p.id).put("img", p.image).put("z", p.zoom.toDouble()).put("x", p.x.toDouble()).put("y", p.y.toDouble())
        .put("r", p.rotation.toDouble()).put("p", of(p.placement)).put("f", p.finish.name).put("o", p.opacity.toDouble()).put("edge",p.edge.name.lowercase()).put("edgeAmount",p.edgeAmount.toDouble())
    private fun photo(o: JSONObject) = BookPhoto(o.getString("img"), o.optDouble("z", 1.0).toFloat(), o.optDouble("x", 0.0).toFloat(), o.optDouble("y", 0.0).toFloat(),
        o.optDouble("r", 0.0).toFloat(), placement(o.optJSONObject("p")), enumOf<Finish>(o, "f") ?: Finish.SQUARE, o.optDouble("o", 1.0).toFloat(), o.optString("id").ifEmpty { UUID.randomUUID().toString() }).also { it.edge=enumOf<PhotoEdge>(o,"edge") ?: PhotoEdge.ORIGINAL; it.edgeAmount=o.optDouble("edgeAmount",.56).toFloat().takeIf(Float::isFinite)?.coerceIn(.12f,1f) ?:.56f }

    fun of(p: BookPage) = JSONObject().put("id", p.id).put("caption", p.caption).put("layout", p.layout.name).put("paper", p.paper?.name ?: JSONObject.NULL)
        .put("paperColor", color(p.paperColor)).put("captionStyle", of(p.captionStyle)).put("photos", JSONArray().also { a -> p.photos.forEach { a.put(of(it)) } })
        .put("texts", of(p.texts)).put("letterLayers", p.letterLayers).put("material", p.material?.name ?: JSONObject.NULL).put("autoLeaf",p.autoLeaf ?: JSONObject.NULL)
    private fun page(o: JSONObject) = BookPage(o.optString("caption"), enumOf<PageLayout>(o, "layout") ?: PageLayout.GRID, enumOf<BookStyle>(o, "paper"), color(o, "paperColor"),
        text(o.optJSONObject("captionStyle")), o.optJSONArray("photos").let { a -> MutableList(a?.length() ?: 0) { photo(a!!.getJSONObject(it)) } },
        o.optString("id").ifEmpty { UUID.randomUUID().toString() }).also {
        it.texts += boxes(o.optJSONArray("texts"))
        it.letterLayers = o.optString("letterLayers", "[]").ifBlank { "[]" }
        it.autoLeaf=o.optString("autoLeaf","").ifEmpty{null}?.takeIf{it in LeafRecipe.all}
        it.material = if (o.has("material") && !o.isNull("material")) PaperMaterial.parse(o.optString("material")) else null
    }

    /** Everything but the pages (what the cover and every page's colours hang on). */
    fun head(b: PhotoBook) = JSONObject().put("id", b.id).put("title", b.title).put("subtitle", b.subtitle).put("style", b.style.name)
        .put("cover", b.cover?.let { of(it) } ?: JSONObject.NULL).put("template", b.editionID ?: b.template?.name ?: JSONObject.NULL).put("coverArtRevision",b.coverArtRevision ?: JSONObject.NULL).put("showCoverMarks",b.showCoverMarks).put("showFooters",b.showFooters)
        .put("savedTemplate", b.savedTemplate ?: JSONObject.NULL).put("surface", b.surface?.name ?: JSONObject.NULL)
        .put("coverColor", color(b.coverColor)).put("paperColor", color(b.paperColor)).put("inkColor", color(b.inkColor)).put("deskColor", color(b.deskColor))
        .put("titleStyle", of(b.titleStyle)).put("subtitleStyle", of(b.subtitleStyle)).put("edited", b.edited)
        .put("coverLayout", b.coverLayout.name).put("coverTexts", of(b.coverTexts)).put("coverLetterLayers", b.coverLetterLayers)
        .put("material", b.material.name).put("coverMaterial", b.coverMaterial.name)
        .put("binding", b.binding.rawValue)

    fun of(b: PhotoBook): JSONObject = head(b).put("pages", JSONArray().also { a -> b.pages.forEach { a.put(of(it)) } })

    fun book(o: JSONObject) = PhotoBook(o.optString("title", "未命名照片书"), o.optString("subtitle"), enumOf<BookStyle>(o, "style") ?: BookStyle.IVORY,
        o.optJSONObject("cover")?.let { photo(it) }, enumOf<BookTemplate>(o, "template"), if (o.isNull("savedTemplate")) null else o.optString("savedTemplate", "").ifEmpty { null },
        if (o.has("surface") && !o.isNull("surface")) runCatching { Surface.valueOf(o.getString("surface").uppercase()) }.getOrNull() else null,
        color(o, "coverColor"), color(o, "paperColor"), color(o, "inkColor"), color(o, "deskColor"),
        text(o.optJSONObject("titleStyle")), text(o.optJSONObject("subtitleStyle")),
        o.optJSONArray("pages").let { a -> MutableList(a?.length() ?: 0) { page(a!!.getJSONObject(it)) } },
        o.optLong("edited", System.currentTimeMillis()), o.optString("id").ifEmpty { UUID.randomUUID().toString() })
        .also {
            it.editionID=FolioCatalog.get(o.optString("template",""))?.id
            it.coverArtRevision=if(o.isNull("coverArtRevision"))null else o.optInt("coverArtRevision")
            it.showCoverMarks=o.optBoolean("showCoverMarks",true);it.showFooters=o.optBoolean("showFooters",true)
            it.coverLayout = enumOf<CoverLayout>(o, "coverLayout") ?: CoverLayout.TEMPLATE
            it.coverTexts += boxes(o.optJSONArray("coverTexts"))
            it.coverLetterLayers = o.optString("coverLetterLayers", "[]").ifBlank { "[]" }
            it.material = (if (o.has("material") && !o.isNull("material")) PaperMaterial.parse(o.optString("material")) else null) ?: PaperMaterial.MATTE
            it.binding = BookBinding.ofRaw(if (o.has("binding") && !o.isNull("binding")) o.optString("binding") else null)
            it.coverMaterial = (if (o.has("coverMaterial") && !o.isNull("coverMaterial")) CoverMaterial.parse(o.optString("coverMaterial")) else null)
                ?: if (it.binding == BookBinding.CLOTH) CoverMaterial.CLOTH else CoverMaterial.PAPER
        }
}

/** The bookshelf on disk: books, templates and the photo copies. */
class BookStore private constructor(context: Context) {
    private val assets=context.assets
    private val root = File(context.filesDir, "zine").apply { mkdirs() }
    private val images = File(root, "images").apply { mkdirs() }
    private val index = File(root, "books.json")
    private val templateIndex = File(root, "templates.json")
    private val resolver = context.contentResolver
    private val thumbs = object : LruCache<String, Bitmap>(48 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }

    var books: List<PhotoBook> = emptyList(); private set
    var templates: List<SavedTemplate> = emptyList(); private set
    /** Set when books.json could not be read (then nothing is written over it). */
    var loadError: String? = null; private set

    init {
        FolioCatalog.init(context)
        runCatching { if (index.exists()) JSONArray(index.readText()).let { a -> books = List(a.length()) { Json.book(a.getJSONObject(it)) } } }
            .onFailure { loadError = "无法读取本地书库" }
        runCatching { if (templateIndex.exists()) JSONArray(templateIndex.readText()).let { a -> templates = List(a.length()) { SavedTemplate.fromJson(a.getJSONObject(it)) } } }
    }

    @Synchronized fun save(book: PhotoBook) {
        check(loadError == null)
        val latest = book.copyDeep().also { it.edited = System.currentTimeMillis() }
        val revised = listOf(latest) + books.filter { it.id != book.id }
        write(index, JSONArray().also { a -> revised.forEach { a.put(Json.of(it)) } })
        books = revised
    }

    @Synchronized fun remove(id: String) {
        check(loadError == null)
        val revised = books.filter { it.id != id }
        write(index, JSONArray().also { a -> revised.forEach { a.put(Json.of(it)) } })
        books = revised
        // the copies no book uses any more
        val used = revised.flatMap { b -> listOfNotNull(b.cover?.image) + b.pages.flatMap { p -> p.photos.map { it.image } } }.toSet()
        images.listFiles()?.forEach { f -> if (f.nameWithoutExtension !in used && System.currentTimeMillis() - f.lastModified() > 60_000) f.delete() }
    }

    @Synchronized fun saveTemplate(name: String, book: PhotoBook) {
        val revised = listOf(SavedTemplate.of(name, book)) + templates
        write(templateIndex, JSONArray().also { a -> revised.forEach { a.put(SavedTemplate.toJson(it)) } })
        templates = revised
    }

    private fun write(f: File, a: JSONArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(a.toString())
        java.nio.file.Files.move(tmp.toPath(),f.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    fun file(image: String) = File(images, "$image.jpg")

    /** A copy of the photo at [uri] (at most 2600 px, JPEG); null when it can't be read. */
    fun import(uri: Uri): BookPhoto? = runCatching {
        val bmp = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(resolver, uri)) { d, info, _ ->
            val k = min(1f, 2600f / max(info.size.width, info.size.height))
            d.setTargetSize(max(1, (info.size.width * k).roundToInt()), max(1, (info.size.height * k).roundToInt()))
            d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
        }
        val photo = BookPhoto()
        file(photo.image).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        photo
    }.getOrNull()

    fun sample(name:String):BookPhoto {
        require(FolioCatalog.items.any{it.image==name})
        val file=file("asset-"+name)
        if(!file.exists())assets.open("$name.jpg").use{a->file.outputStream().use{a.copyTo(it)}}
        return BookPhoto(image="asset-"+name)
    }

    /** The stored copy, at most [edge] px on its long side (small ones kept for the screen). */
    fun image(image: String, edge: Int = 560): Bitmap? {
        val cached = edge <= 560
        if (cached) thumbs.get("$image@$edge")?.let { return it }
        if(image.startsWith("sample_")) {
            val name=image.removePrefix("sample_")
            if(FolioCatalog.items.none{it.image==name})return null
            val bmp=runCatching {android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(assets,"$name.jpg")){d,i,_->
                val k=min(1f,edge.toFloat()/max(i.size.width,i.size.height));d.setTargetSize(max(1,(i.size.width*k).roundToInt()),max(1,(i.size.height*k).roundToInt()));d.allocator=android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }}.getOrNull()
            if(cached&&bmp!=null)thumbs.put("$image@$edge",bmp)
            return bmp
        }
        if(!Regex("[A-Za-z0-9-]{1,64}").matches(image))return null
        val f = file(image)
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val k = edge.toFloat() / max(b.width, b.height)
        val out = if (k < 1f) Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true).also { if (it !== b) b.recycle() } else b
        if (cached) thumbs.put("$image@$edge", out)
        return out
    }

    companion object {
        @Volatile private var one: BookStore? = null
        fun of(c: Context): BookStore = one ?: synchronized(this) { one ?: BookStore(c.applicationContext).also { one = it } }
    }
}
