package studio.photoall.folio

import studio.photoall.letter.LetterEngine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Paper grain: a grey noise with fibres, laid over paper and desk in soft light. */
object BookMaterial {
    /** Paper grain: strictly zero-mean (128 ± delta) grey noise with fibres, never washing out blacks. */
    val grain: Bitmap by lazy {
        val w = 160
        var seed = 6047L
        val px = IntArray(w * w) { i ->
            seed = 2862933555777941757L * seed + 3037000493L
            val noise = (((seed ushr 32) and 0xff).toInt() - 128) / 3
            val fibres = (if (i % 4 == 0) 5 else -2) + (if (i / w % 3 == 0) 4 else -2)
            val v = (128 + noise + fibres).coerceIn(0, 255)
            Color.rgb(v, v, v)
        }
        Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888)
    }

    /** Woven threads, strictly zero-mean centered at 128 so dark cloth stays deep and saturated. */
    val weave: Bitmap by lazy {
        val w = 64
        var seed = 9173L
        val px = IntArray(w * w) { i ->
            val x = i % w; val y = i / w
            seed = 2862933555777941757L * seed + 3037000493L
            val noise = ((seed ushr 33) and 0x1f).toInt() - 16
            val over = ((x / 4 + y / 4) % 2 == 0)
            val thread = if (over) y % 4 else x % 4
            val v = (if (thread == 0) 94 else if (thread == 3) 114 else 148) + noise
            Color.rgb(v.coerceIn(0, 255), v.coerceIn(0, 255), v.coerceIn(0, 255))
        }
        Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888)
    }

    /** Fine calfskin grain: ultra-soft zero-mean micro-variation (never spotty or blotchy on dark leather). */
    val pebble: Bitmap by lazy {
        val w = 128
        var seed = 31337L
        fun next(): Float { seed = 2862933555777941757L * seed + 3037000493L; return ((seed ushr 40) and 0xffff).toInt() / 65535f }
        val pts = Array(110) { floatArrayOf(next() * w, next() * w) }
        val px = IntArray(w * w) { i ->
            val x = (i % w).toFloat(); val y = (i / w).toFloat()
            var best = Float.MAX_VALUE
            for (q in pts) {
                var dx = abs(x - q[0]); var dy = abs(y - q[1])
                if (dx > w / 2) dx = w - dx; if (dy > w / 2) dy = w - dy
                best = min(best, dx * dx + dy * dy)
            }
            val v = (135f - kotlin.math.sqrt(best) * 1.6f).coerceIn(118f, 136f).toInt()
            Color.rgb(v, v, v)
        }
        Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888)
    }

    /** Long fibres laid every way (宣纸, kraft). */
    val fibre: Bitmap by lazy {
        val w = 256
        val out = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.rgb(128, 128, 128))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        var seed = 4242L
        fun next(): Float { seed = 2862933555777941757L * seed + 3037000493L; return ((seed ushr 40) and 0xffff).toInt() / 65535f }
        repeat(170) {
            val x = next() * w; val y = next() * w; val len = 18 + next() * 70; val a = next() * 6.283f
            p.strokeWidth = 0.6f + next() * 1.3f
            p.color = if (next() > 0.5f) Color.argb(110, 230, 230, 230) else Color.argb(90, 40, 40, 40)
            val path = Path().apply { moveTo(x, y); quadTo(x + cos(a) * len * 0.5f + (next() - 0.5f) * 14, y + sin(a) * len * 0.5f + (next() - 0.5f) * 14, x + cos(a) * len, y + sin(a) * len) }
            for (dx in intArrayOf(-w, 0, w)) for (dy in intArrayOf(-w, 0, w)) { c.save(); c.translate(dx.toFloat(), dy.toFloat()); c.drawPath(path, p); c.restore() }
        }
        out
    }

    private val paint = Paint()
    private val shaders = HashMap<Bitmap, BitmapShader>()
    private val local = Matrix()

    /** [tile] over [rect] in soft light at [strength], one tile [tileW]×[tileH] px. */
    @Synchronized
    fun texture(c: Canvas, rect: RectF, strength: Float, tileW: Float, tileH: Float, tile: Bitmap = grain, mode: BlendMode = BlendMode.SOFT_LIGHT) {
        val shader = shaders.getOrPut(tile) { BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
        local.setScale(tileW / tile.width, tileH / tile.height); local.postTranslate(rect.left, rect.top)
        shader.setLocalMatrix(local)
        paint.shader = shader
        paint.alpha = (strength.coerceIn(0f, 1f) * 255).toInt()
        paint.blendMode = mode
        c.drawRect(rect, paint)
        paint.shader = null
    }

    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** A coat's light: a soft band across from the top left, and a fainter one after it. */
    @Synchronized
    fun sheen(c: Canvas, rect: RectF, strength: Float) {
        val a = (strength * 255).toInt().coerceIn(0, 255)
        sheenPaint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0, Color.argb(a, 255, 255, 255), 0, Color.argb(a / 3, 255, 255, 255), 0), floatArrayOf(0.18f, 0.32f, 0.5f, 0.62f, 0.76f), Shader.TileMode.CLAMP)
        c.drawRect(rect, sheenPaint)
        sheenPaint.shader = null
    }

    /** The paper's own surface, under what is printed on it (subtle for exports; GPU shader adds microrelief). */
    @Synchronized
    fun under(c: Canvas, rect: RectF, m: PaperMaterial, g: Float) = when (m) {
        PaperMaterial.MATTE -> texture(c, rect, 0.14f, 160 * g, 160 * g)
        PaperMaterial.GLOSS -> texture(c, rect, 0.05f, 160 * g, 160 * g)
        PaperMaterial.COTTON -> texture(c, rect, 0.22f, 260 * g, 260 * g)
    }

    /** What the paper does to what is printed on it: kept clean so GPU PBR shader handles sheen & fiber relief. */
    @Synchronized
    fun over(c: Canvas, rect: RectF, m: PaperMaterial, g: Float) = when (m) {
        PaperMaterial.MATTE -> {}
        PaperMaterial.GLOSS -> {}
        PaperMaterial.COTTON -> {}
    }

    /** A cover's covering under its print — subtle zero-mean relief only; full PBR lighting runs in GPU shader. */
    @Synchronized
    fun under(c: Canvas, rect: RectF, m: CoverMaterial, g: Float) = when (m) {
        CoverMaterial.PAPER -> texture(c, rect, 0.06f, 160 * g, 160 * g, grain, BlendMode.OVERLAY)
        CoverMaterial.CLOTH -> texture(c, rect, 0.10f, 16 * g, 16 * g, weave, BlendMode.OVERLAY)
    }

    /** Over-print pass for covers: never paints a milky haze; specular & linen sheen run in the GPU shader. */
    @Synchronized
    fun over(c: Canvas, rect: RectF, m: CoverMaterial, g: Float) = when (m) {
        CoverMaterial.PAPER -> {}
        CoverMaterial.CLOTH -> {}
    }
}

/**
 * A page of the book drawn flat ([index] 0: the cover), [w] wide, 4:3 tall — the same drawing on
 * screen, in the reader and in every export. [image] gives a stored photo near a size.
 */
class BookArt(private val book: PhotoBook, private val image: (String, Int) -> Bitmap?) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** Photos are drawn whole (their opacity is the layer's). */
    private val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** What can be taken in hand on a page: a photo or a line of words. */
    enum class Kind { COVER_PHOTO, TITLE, SUBTITLE, CAPTION, PHOTO, TEXT }
    data class Target(val kind: Kind, val id: String? = null)

    /**
     * A piece as laid out: [rect] its place before its [placement] (the turn and size go about its
     * centre), [bounds] what of it shows (a line of words is narrower than its column).
     */
    class Item(val target: Target, val rect: RectF, val bounds: RectF, val placement: Placement) {
        /** Page coordinates of the piece's own: moved, turned and sized as drawn. */
        fun matrix(w: Float, h: Float) = Matrix().apply {
            setScale(placement.scale, placement.scale, rect.centerX(), rect.centerY())
            postRotate(placement.rotation, rect.centerX(), rect.centerY())
            postTranslate(placement.x * w * 0.8f, placement.y * h * 0.8f)
        }
    }

    private var items: MutableList<Item>? = null

    /** The pieces of page [index] laid [w]×[h], bottom first (drawn nothing, no photo read). */
    fun items(index: Int, w: Float, h: Float): List<Item> {
        val out = ArrayList<Item>()
        items = out
        try {
            val pic = android.graphics.Picture()
            draw(pic.beginRecording(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)), index, w, h)
            pic.endRecording()
        } finally { items = null }
        return out
    }

    fun render(index: Int, w: Int): Bitmap {
        val h = (w / RATIO).toInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw(Canvas(out), index, w.toFloat(), h.toFloat())
        return out
    }

    fun draw(c: Canvas, index: Int, w: Float, h: Float) {
        val page = if (index == 0) null else book.pages.getOrNull(index - 1)
        val style = page?.paper ?: book.style
        val margin = w * 0.074f
        c.save()
        c.clipRect(0f, 0f, w, h)
        c.drawColor(if (page != null) book.paper(page) else book.coverPaper)
        val g = w / 440f
        val all = RectF(0f, 0f, w, h)
        if (page != null) BookMaterial.under(c, all, book.material(page), g) else BookMaterial.under(c, all, book.coverMaterial, g)
        val photoEdge = (w * if ((page?.photos?.size ?: 1) > 4) 0.6f else 1.1f).toInt()
        if (page != null) content(c, page, index, w, h, margin, style, photoEdge) else cover(c, w, h, margin, style, photoEdge)
        // words set freely lie over everything else
        if (page != null) {
            boxes(c, page.texts, w, h, margin, page.paper ?: book.style, book.ink(page))
            LetterEngine.render(c, page.letterLayers, w, h)
        } else {
            boxes(c, book.coverTexts, w, h, margin, style, book.coverInk)
            LetterEngine.render(c, book.coverLetterLayers, w, h)
        }
        if (items == null) {
            if (page != null) BookMaterial.over(c, all, book.material(page), g) else BookMaterial.over(c, all, book.coverMaterial, g)
        }
        c.restore()
    }

    // --- cover -------------------------------------------------------------------------------

    private fun cover(c: Canvas, w: Float, h: Float, margin: Float, style: BookStyle, edge: Int) {
        val ink = book.coverInk
        val placement = book.cover?.placement ?: Placement()
        when (book.coverLayout) {
            CoverLayout.TEXT -> {
                // words alone: the title large in the middle between two fine rules
                val rule = max(0.4f, w * 0.004f)
                p.color = (ink and 0x00ffffff) or (0x8c shl 24)
                c.drawRect(margin, margin, w - margin, margin + rule, p)
                c.drawRect(margin, h - margin - rule, w - margin, h - margin, p)
                val th = coverTitle(null, margin, 0f, w - 2 * margin, w, h, style, ink, 0.14f)
                coverTitle(c, margin, (h - th) / 2 - h * 0.03f, w - 2 * margin, w, h, style, ink, 0.14f)
                return
            }
            CoverLayout.FULL -> {
                // one photo over the whole cover, clean crisp dark foot scrim only for readable white title
                placed(c, placement, w, h, RectF(0f, 0f, w, h), COVER) { r -> coverPhoto(c, r, style, ink, edge) }
                val top = h * 0.62f
                p.shader = LinearGradient(0f, top, 0f, h, intArrayOf(0, 0x28000000, 0x88000000.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
                c.drawRect(0f, top, w, h, p); p.shader = null
                val th = coverTitle(null, margin, 0f, w - 2 * margin, w, h, style, Color.WHITE)
                coverTitle(c, margin, h - margin - th, w - 2 * margin, w, h, style, Color.WHITE)
                return
            }
            CoverLayout.TEMPLATE -> {}
        }
        val edition=book.edition
        if(edition!=null) {
            val (gate,label)=edition.plate(w,h)
            if(items==null && book.showCoverMarks) {
                FolioPlate.print(c,edition,gate,w,h)
                if((book.coverArtRevision?:1)>=2) FolioPlate.pressDetail(c,edition,gate,label,w,h)
            }
            val photo=book.cover
            placed(c,placement,w,h,gate,COVER){r->
                c.save();c.clipPath(FolioPlate.aperture(edition.die,r))
                if(photo!=null)tile(c,photo,r,style,edge)
                else {p.color=(ink and 0xffffff) or 0x0e000000;c.drawRect(r,p)}
                c.restore()
                if(items==null && book.showCoverMarks&&(photo==null||photo.edge==PhotoEdge.ORIGINAL||photo.edge==PhotoEdge.ROUNDED))FolioPlate.apertureLines(c,edition,r,w,ink)
            }
            val long=book.displayTitle.length>10
            val sub=book.subtitle.takeIf{it.isNotEmpty()}?.let{layout(it,book.subtitleStyle,w*.028f,false,style,ink,label.width(),1)}
            val gap=sub?.let{it.height+h*.012f}?:0f
            var size=w*(if(long).076f else .105f)
            var main=layout(book.displayTitle,book.titleStyle,size,false,style,ink,label.width(),if(long)2 else 1)
            while(main.height+gap>label.height()&&size>w*.026f){size*=.86f;main=layout(book.displayTitle,book.titleStyle,size,false,style,ink,label.width(),if(long)2 else 1)}
            val y=label.centerY()-(main.height+gap)*.5f
            text(c,main,book.titleStyle,ink,label.left,y,w,h,Target(Kind.TITLE))
            if(sub!=null)text(c,sub,book.subtitleStyle,ink,label.left,y+main.height+h*.012f,w,h,Target(Kind.SUBTITLE))
            if(items==null && book.showCoverMarks) {
                val folio=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=w*.017f;typeface=Typeface.MONOSPACE;color=(ink and 0xffffff) or 0xc1000000.toInt();textAlign=Paint.Align.RIGHT}
                c.drawText("%02d".format(edition.number),w*.914f,h*.943f-(folio.ascent()+folio.descent())*.5f,folio)
            }
            return
        }
        when (book.template ?: BookTemplate.GALLERY) {
            BookTemplate.GALLERY -> {
                var y = margin
                val rule = max(0.4f, w * 0.006f)
                p.color = ink; c.drawRect(margin, y, w - margin, y + rule, p)
                y += rule + w * 0.028f
                y += coverTitle(c, margin, y, w - 2 * margin, w, h, style, ink) + w * 0.028f
                placed(c, placement, w, h, RectF(margin, y, w - margin, y + h * 0.55f), COVER) { r -> coverPhoto(c, r, style, ink, edge) }
            }
            BookTemplate.STREET -> {
                placed(c, placement, w, h, RectF(0f, 0f, w, h * 0.83f), COVER) { r -> coverPhoto(c, r, style, ink, edge) }
                val top = h * 0.58f
                val paper = book.coverPaper
                p.shader = LinearGradient(0f, top, 0f, h, intArrayOf(paper and 0x00ffffff, (paper and 0x00ffffff) or (0xeb shl 24), paper), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                c.drawRect(0f, top, w, h, p); p.shader = null
                val th = coverTitle(null, margin, 0f, w - 2 * margin, w, h, style, ink)
                coverTitle(c, margin, h - margin - th, w - 2 * margin, w, h, style, ink)
            }
            BookTemplate.FIELD -> {
                val iw = w * 0.52f; val ih = iw * 0.97f; val pad = w * 0.015f
                val th = coverTitle(null, margin, 0f, w - 2 * margin, w, h, style, ink)
                val total = ih + 2 * pad + h * 0.075f + th
                val top = (h - total) / 2
                val frame = RectF((w - iw) / 2 - pad, top, (w + iw) / 2 + pad, top + ih + 2 * pad)
                placed(c, placement, w, h, frame, COVER) { r ->
                    p.color = ink; p.setShadowLayer(w * 0.018f, 0f, w * 0.016f, 0x52000000)
                    c.drawRect(r, p); p.clearShadowLayer()
                    coverPhoto(c, RectF(r.left + pad, r.top + pad, r.right - pad, r.bottom - pad), style, ink, edge)
                }
                coverTitle(c, margin, frame.bottom + h * 0.075f, w - 2 * margin, w, h, style, ink)
            }
            BookTemplate.POSTCARD -> {
                val pad = w * 0.014f
                val frame = RectF(margin - pad, margin - pad, w - margin + pad, margin + h * 0.52f + pad)
                placed(c, placement, w, h, frame, COVER) { r ->
                    c.save(); c.rotate(-3f, r.centerX(), r.centerY())
                    p.color = rgbF(0.97f, 0.93f, 0.83f); p.setShadowLayer(w * 0.02f, 0f, w * 0.016f, 0x42000000)
                    c.drawRect(r, p); p.clearShadowLayer()
                    coverPhoto(c, RectF(r.left + pad, r.top + pad, r.right - pad, r.bottom - pad), style, ink, edge)
                    c.restore()
                }
                coverTitle(c, margin, frame.bottom + h * 0.055f, w - 2 * margin, w, h, style, ink)
            }
            BookTemplate.CONTACT -> {
                val th = coverTitle(c, margin, margin, w - 2 * margin, w, h, style, ink)
                val y = margin + th + h * 0.042f
                val width = w - 2 * margin
                placed(c, placement, w, h, RectF(margin, y, w - margin, y + h * 0.48f), COVER) { r ->
                    coverPhoto(c, r, style, ink, edge)
                    sprockets(c, r.left, r.top, width, ink, top = true)
                    sprockets(c, r.left, r.bottom, width, ink, top = false)
                }
            }
        }
    }

    /** The title and subtitle stacked at ([x], [y]) [width] wide; returns their height (draws nothing when [c] is null). */
    private fun coverTitle(c: Canvas?, x: Float, y: Float, width: Float, w: Float, h: Float, style: BookStyle, ink: Int, size: Float = 0.105f): Float {
        val title = layout(book.displayTitle, book.titleStyle, w * size, true, style, ink, width, if (size > 0.12f) 3 else 2)
        var height = title.height.toFloat()
        val sub = if (book.subtitle.isNotEmpty()) layout(book.subtitle, book.subtitleStyle, w * 0.038f, false, style, ink, width, 1) else null
        if (c != null) {
            text(c, title, book.titleStyle, ink, x, y, w, h, Target(Kind.TITLE))
            if (sub != null) text(c, sub, book.subtitleStyle, ink, x, y + height + w * 0.015f, w, h, Target(Kind.SUBTITLE))
        }
        if (sub != null) height += w * 0.015f + sub.height
        return height
    }

    private fun coverPhoto(c: Canvas, r: RectF, style: BookStyle, tint: Int, edge: Int) {
        val photo = book.cover
        if (photo != null) { tile(c, photo, r, style, edge); return }
        p.color = (tint and 0x00ffffff) or (0x21 shl 24); c.drawRect(r, p)
        // an empty frame's mark: a picture with a mountain
        val s = min(r.width(), r.height()) * 0.19f
        val cx = r.centerX(); val cy = r.centerY()
        p.style = Paint.Style.STROKE; p.strokeWidth = max(1f, s * 0.05f); p.color = (tint and 0x00ffffff) or (0xc7 shl 24)
        p.strokeJoin = Paint.Join.ROUND
        c.drawRoundRect(RectF(cx - s, cy - s * 0.75f, cx + s, cy + s * 0.75f), s * 0.12f, s * 0.12f, p)
        c.drawPath(Path().apply { moveTo(cx - s * 0.8f, cy + s * 0.55f); lineTo(cx - s * 0.2f, cy - s * 0.1f); lineTo(cx + s * 0.15f, cy + s * 0.25f)
            lineTo(cx + s * 0.4f, cy + s * 0.02f); lineTo(cx + s * 0.8f, cy + s * 0.55f) }, p)
        c.drawCircle(cx + s * 0.45f, cy - s * 0.38f, s * 0.12f, p)
        p.style = Paint.Style.FILL
    }

    private fun sprockets(c: Canvas, x: Float, y: Float, width: Float, ink: Int, top: Boolean) {
        val pad = width * 0.014f
        val hh = width * 0.016f + 2 * pad
        val band = if (top) RectF(x, y, x + width, y + hh) else RectF(x, y - hh, x + width, y)
        p.color = ink; c.drawRect(band, p)
        val holeW = width * 0.041f; val gap = width * 0.044f
        val total = 10 * holeW + 9 * gap
        var hx = x + (width - total) / 2
        p.color = 0xb3ffffff.toInt()
        repeat(10) {
            c.drawRoundRect(RectF(hx, band.top + pad, hx + holeW, band.bottom - pad), width * 0.004f, width * 0.004f, p)
            hx += holeW + gap
        }
    }

    // --- pages -------------------------------------------------------------------------------

    private fun content(c: Canvas, page: BookPage, number: Int, w: Float, h: Float, margin: Float, style: BookStyle, edge: Int) {
        val area = RectF(margin, margin, w - margin, margin + h * .79f)
        val edition=book.edition
        val recipe=page.autoLeaf ?: edition?.leaf(number-1) ?: "window"
        val rawFrames = if (page.layout==PageLayout.EDITION) LeafRecipe.boxes(recipe,page.photos.size,number%2==1,
            page.caption.isNotBlank()).map { RectF(it.left*w,it.top*h,it.right*w,it.bottom*h) }
          else page.layout.frames(page.photos.size, area, w * 0.017f)
        val frames = if (page.layout == PageLayout.MATTED) {
            page.photos.zip(rawFrames).map { (ph, cell) ->
                val img = image(ph.image, min(edge, 320))
                if (img == null || img.width <= 0 || img.height <= 0) cell
                else {
                    val aspect = img.width.toFloat() / img.height.toFloat()
                    val cellAspect = cell.width() / max(1f, cell.height())
                    if (aspect >= cellAspect) {
                        val fh = cell.width() / aspect
                        RectF(cell.left, cell.centerY() - fh * 0.5f, cell.right, cell.centerY() + fh * 0.5f)
                    } else {
                        val fw = cell.height() * aspect
                        RectF(cell.centerX() - fw * 0.5f, cell.top, cell.centerX() + fw * 0.5f, cell.bottom)
                    }
                }
            }
        } else rawFrames
        val ink=book.ink(page)
        val signature=page.layout==PageLayout.EDITION&&page.photos.size==LeafRecipe.capacity(recipe)
        for((photo,frame) in page.photos.zip(frames)) placed(c,photo.placement,w,h,frame,Target(Kind.PHOTO,photo.id)){r->
          if(signature&&(recipe=="letter"||recipe=="memento")){
             val backing=RectF(r).apply{inset(-w*.019f,-w*.019f)}
             p.color=Color.WHITE;p.setShadowLayer(w*.013f,w*.002f,-w*.004f,0x33000000);c.drawRect(backing,p);p.clearShadowLayer()
          }
          c.save()
          if(signature&&recipe=="roundel")c.clipPath(FolioPlate.aperture("oval",r))
          tile(c,photo,r,style,edge)
          c.restore()
          if(signature&&recipe=="scroll"&&photo.edge!=PhotoEdge.SOFT&&photo.edge!=PhotoEdge.WASH){
             p.style=Paint.Style.STROKE;p.color=(ink and 0xffffff) or 0x8c000000.toInt();p.strokeWidth=w*.0018f
             c.drawRect(RectF(r).apply{inset(-w*.013f,-w*.013f)},p);p.style=Paint.Style.FILL
          }
        }
        if(recipe=="bleed"&&page.layout==PageLayout.EDITION&&page.caption.isEmpty()&&frames.isNotEmpty())return
        if(page.caption.isNotEmpty()){
            val cap=layout(page.caption,page.captionStyle,w*.034f,false,style,ink,w-2*margin,2)
            text(c,cap,page.captionStyle,ink,margin,h*.876f,w,h,Target(Kind.CAPTION))
        }
        if(!book.showFooters||items!=null)return
        val num=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=ink;typeface=Typeface.MONOSPACE;textSize=w*.026f}
        val right=number%2==1;val sec=edition?.section ?: "gallery"
        val digits="%02d".format(number)
        if(sec=="east"){
          val x=w*(if(right).91f else .09f);num.typeface=FolioCatalog.serif;num.textSize=w*.031f;num.textAlign=Paint.Align.CENTER
          c.drawText(digits,x,h*.94f-num.ascent(),num);p.color=0xffaa3528.toInt();c.drawRect(x-w*.007f,h*.928f,x+w*.007f,h*.932f,p);return
        }
        val y=h*.96f
        val x=if(right)w-margin-num.measureText(digits) else margin
        c.drawText(digits,x,y-(num.ascent()+num.descent())/2,num)
        p.color=(ink and 0xffffff) or 0x96000000.toInt()
        if(sec=="earth"||sec=="quiet"){
           val line=if(right)x-w*.087f else x+w*.064f
           c.drawRect(line,y,line+w*.064f,y+w*.0017f,p)
        }else{
           num.typeface=Typeface.DEFAULT;num.textSize=w*.020f;num.color=(ink and 0xffffff)or 0xcc000000.toInt()
           val title=book.displayTitle.take(26)
           c.drawText(title,if(right)margin else w-margin-num.measureText(title),y-(num.ascent()+num.descent())/2,num)
           if(sec=="urban"||sec=="graphic")c.drawRect(margin,h*.935f,w-margin,h*.935f+w*.002f,p)
        }
    }

    /** A photo in its frame [r]: cropped by its zoom, offset and turn; finished square, round or white-edged. */
    private fun tile(c: Canvas, photo: BookPhoto, r: RectF, style: BookStyle, edge: Int) {
        val layer = if (photo.opacity < 0.999f) c.saveLayerAlpha(r.left - 2, r.top - 2, r.right + 2, r.bottom + 2, (photo.opacity * 255).toInt()) else c.save()
        val minEdge=min(r.width(),r.height())
        val radius = if(photo.edge==PhotoEdge.ROUNDED) minEdge*(.018f+.16f*photo.edgeAmount)
            else if (photo.finish == Finish.ROUNDED) minEdge*.08f else 0f
        val gradient=photo.edge==PhotoEdge.SOFT||photo.edge==PhotoEdge.WASH
        val edgeLayer=if(gradient)c.saveLayer(r,null) else null
        if (radius > 0) c.clipPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }) else c.clipRect(r)
        p.color = (style.ink and 0x00ffffff) or (0x1a shl 24); c.drawRect(r, p)
        val img = image(photo.image, edge)
        if (img != null) {
            val sw = Math.toRadians(abs(photo.rotation).toDouble())
            val rw = (r.width() * abs(cos(sw)) + r.height() * abs(sin(sw))).toFloat()
            val rh = (r.width() * abs(sin(sw)) + r.height() * abs(cos(sw))).toFloat()
            val fit = max(rw / img.width, rh / img.height)
            val iw = img.width * fit * photo.zoom; val ih = img.height * fit * photo.zoom
            val ox = photo.x * max(0f, (iw - rw) / 2); val oy = photo.y * max(0f, (ih - rh) / 2)
            c.save()
            c.translate(r.centerX(), r.centerY())
            c.rotate(photo.rotation)
            c.drawBitmap(img, null, RectF(ox - iw / 2, oy - ih / 2, ox + iw / 2, oy + ih / 2), photoPaint)
            c.restore()
        }
        if (photo.finish == Finish.WHITE_BORDER) {
            val sw = min(r.width(), r.height()) * 0.035f
            p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = Color.WHITE
            c.drawRect(r.left + sw / 2, r.top + sw / 2, r.right - sw / 2, r.bottom - sw / 2, p)
            p.style = Paint.Style.FILL
        }
        if(edgeLayer!=null) {
            val amount=minEdge*(if(photo.edge==PhotoEdge.WASH) .035f+.105f*photo.edgeAmount else .008f+.095f*photo.edgeAmount)
            val fades=arrayOf(floatArrayOf(r.left,r.top,r.left+amount,r.top),floatArrayOf(r.right,r.top,r.right-amount,r.top),
                 floatArrayOf(r.left,r.top,r.left,r.top+amount),floatArrayOf(r.left,r.bottom,r.left,r.bottom-amount))
            val blend=Paint(Paint.ANTI_ALIAS_FLAG).apply{blendMode=BlendMode.DST_IN}
            for(v in fades) {
                blend.shader=LinearGradient(v[0],v[1],v[2],v[3],intArrayOf(0,0x62000000,Color.BLACK),floatArrayOf(0f,.36f,1f),Shader.TileMode.CLAMP)
                c.drawRect(r,blend)
            }
            if(photo.edge==PhotoEdge.WASH) {
                val dot=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=0x61000000;blendMode=BlendMode.DST_OUT}
                repeat(44){i->val phase=i*2.399961f;val t=(sin(phase)+1f)*.5f;val d=amount*(.14f+.25f*(i%6)/5)
                    val x=when(i%4){0->r.left+d;1->r.right-d;else->r.left+t*r.width()}
                    val y=when(i%4){2->r.top+d;3->r.bottom-d;else->r.top+t*r.height()}
                    c.drawCircle(x,y,max(.4f,d*.29f),dot)}
            }
            c.restoreToCount(edgeLayer)
        }
        if(photo.edge==PhotoEdge.PRESSED) {
            val d=max(.7f,minEdge*(.004f+.009f*photo.edgeAmount))
            val bevel=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeWidth=d}
            bevel.color=0x6c251b14;c.drawLine(r.left,r.top+d/2,r.right,r.top+d/2,bevel)
            c.drawLine(r.left+d/2,r.top,r.left+d/2,r.bottom,bevel)
            bevel.color=0xa8fff3d5.toInt();c.drawLine(r.left,r.bottom-d/2,r.right,r.bottom-d/2,bevel)
            c.drawLine(r.right-d/2,r.top,r.right-d/2,r.bottom,bevel)
        }
        c.restoreToCount(layer)
    }

    // --- words -------------------------------------------------------------------------------

    /** Words set freely: centred on the page's middle before their placement moves them. */
    private fun boxes(c: Canvas, list: List<TextBox>, w: Float, h: Float, margin: Float, style: BookStyle, ink: Int) {
        for (b in list) {
            if (b.text.isBlank()) continue
            val l = layout(b.text, b.style, w * 0.06f, false, style, ink, w - 2 * margin, 12)
            text(c, l, b.style, ink, margin, h * 0.44f - l.height / 2f, w, h, Target(Kind.TEXT, b.id))
        }
    }

    /** Light or dark words, whichever reads on [under]. */
    private fun contrast(under: Int): Int {
        val lum = 0.299f * Color.red(under) + 0.587f * Color.green(under) + 0.114f * Color.blue(under)
        return if (lum > 150f) 0xff1d1b18.toInt() else 0xfffaf7f0.toInt()
    }

    private fun layout(s: String, t: TextStyle, size: Float, heavy: Boolean, style: BookStyle, ink: Int, width: Float, lines: Int): StaticLayout {
        val family = (t.font ?: if (style.mono) TextFont.MONO else TextFont.SERIF).family
        val weight = t.weight?.value ?: if (t.bold) 700 else if (heavy) 600 else 400
        val face = Typeface.create(if(family=="serif")FolioCatalog.serif else Typeface.create(family, Typeface.NORMAL), weight, t.italic)
        val color = t.color?.argb ?: when (t.back) {
            TextBack.NONE -> ink
            TextBack.PAPER -> 0xff2b2622.toInt()
            TextBack.INK -> contrast(ink)
        }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color; typeface = face; letterSpacing = t.tracking
            isLinearText = true
        }
        val align = when (t.align) { TextAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL; TextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER; TextAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE }
        val w = max(1, width.toInt())
        // shrink (to half) until it fits its lines, as the original's minimum scale
        var k = 1f
        while (true) {
            tp.textSize = size * t.size.coerceIn(0.3f, 4f) * k
            val l = StaticLayout.Builder.obtain(s, 0, s.length, tp, w).setAlignment(align).setIncludePad(false).setMaxLines(lines)
                .setLineSpacing(0f, t.leading.coerceIn(0.7f, 2.5f))
                .setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            val fits = l.lineCount <= lines && (0 until l.lineCount).none { l.getEllipsisCount(it) > 0 }
            if (fits || k <= 0.48f) return l
            k -= 0.06f
        }
    }

    private fun text(c: Canvas, l: StaticLayout, t: TextStyle, ink: Int, x: Float, y: Float, w: Float, h: Float, target: Target) {
        // in hand by its words, not its whole column
        var left = Float.MAX_VALUE; var right = 0f
        for (i in 0 until l.lineCount) { left = min(left, l.getLineLeft(i)); right = max(right, l.getLineRight(i)) }
        val pad = if (t.back == TextBack.NONE) 0f else l.paint.textSize * 0.5f
        val words = if (l.lineCount == 0) null else RectF(x + left - pad, y - pad * 0.7f, x + right + pad, y + l.height + pad * 0.7f)
        placed(c, t.placement, w, h, RectF(x, y, x + l.width, y + l.height), target, words) { r ->
            if (words != null && t.back != TextBack.NONE) {
                val back = RectF(words).apply { offset(r.left - x, r.top - y) }
                val radius = if (t.back == TextBack.INK) l.paint.textSize * 0.18f else l.paint.textSize * 0.08f
                if (t.back == TextBack.PAPER) { p.color = 0xfffbf8f1.toInt(); p.setShadowLayer(l.paint.textSize * 0.3f, 0f, l.paint.textSize * 0.12f, 0x38000000) }
                else p.color = t.color?.let { contrast(it.argb) } ?: ink
                c.drawRoundRect(back, radius, radius, p); p.clearShadowLayer()
            }
            c.save(); c.translate(r.left, r.top); l.draw(c); c.restore()
        }
    }

    /** Draws [body] in [r] moved, turned and sized by [pl] (about the piece's centre, offsets a share of the page). */
    private inline fun placed(c: Canvas, pl: Placement, w: Float, h: Float, r: RectF, target: Target, bounds: RectF? = null, body: (RectF) -> Unit) {
        items?.let { it += Item(target, RectF(r), RectF(bounds ?: r), pl); return }
        if (pl.isDefault) { body(r); return }
        c.save()
        c.translate(pl.x * w * 0.8f, pl.y * h * 0.8f)
        c.rotate(pl.rotation, r.centerX(), r.centerY())
        c.scale(pl.scale, pl.scale, r.centerX(), r.centerY())
        body(r)
        c.restore()
    }

    companion object {
        private val COVER = Target(Kind.COVER_PHOTO)
        /** Width over height of a page. */
        const val RATIO = 0.75f
        fun rgbF(r: Float, g: Float, b: Float) = Color.rgb(r, g, b)
    }
}
