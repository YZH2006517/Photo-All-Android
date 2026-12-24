package studio.photoall.folio

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Which pages lie open, with physical sheet counts for left/right page-block thickness. */
class ReadingPages(
    val left: Int?,
    val right: Int?,
    val closed: Boolean = false,
    val leftSheets: Int = 0,
    val rightSheets: Int = 1,
) {
    companion object {
        fun spreads(indices: List<Int>): List<ReadingPages> {
            if (indices.isEmpty()) return emptyList()
            if (indices.first() != 0) {
                val totalSheets = (indices.size + 1) / 2
                return (indices.indices step 2).map { i ->
                    val ls = i / 2
                    ReadingPages(indices[i], indices.getOrNull(i + 1), false, ls, max(0, totalSheets - ls))
                }
            }
            val faces = indices.drop(1)
            val sheets = max(1, (faces.size + 1) / 2)
            val cover = ReadingPages(null, 0, closed = true, leftSheets = 0, rightSheets = sheets)
            val first = faces.firstOrNull() ?: return listOf(cover)
            val out = mutableListOf(cover, ReadingPages(null, first, closed = false, leftSheets = 0, rightSheets = sheets))
            var idx = 1
            while (idx < faces.size) {
                val ls = (idx + 1) / 2
                out += ReadingPages(faces[idx], faces.getOrNull(idx + 1), false, ls, max(0, sheets - ls))
                idx += 2
            }
            return out
        }

        fun singlePages(pageCount: Int): List<ReadingPages> = (0..pageCount).map { i ->
            if (i == 0) ReadingPages(null, 0, closed = true, leftSheets = 0, rightSheets = max(1, pageCount))
            else ReadingPages(if (i >= 2) i - 1 else null, i, closed = false, leftSheets = i - 1, rightSheets = max(1, pageCount - i + 1))
        }
    }
}

/** An open spread's drawn pages along with sheet thickness counts. */
class ReadingSpread(
    val left: Bitmap?,
    val right: Bitmap?,
    val closed: Boolean = false,
    val leftSheets: Int = 0,
    val rightSheets: Int = 1,
)

/**
 * Physical BookEngine scene renderer (1:1 port of iOS PhotoZine `BookScene.swift`):
 * - 180×240 mm physical scale with three bindings (`BookBinding.CLOTH`, `LAYFLAT`, `BOOKLET`)
 * - 0.5× cached desk surface bitmap (`deskBitmap`)
 * - Layered rendering (`drawRestingBook` / `drawUnderBook`) for zero-CPU GPU curl compositing
 * - Dual-layer analytical soft shadows, curved bottom text-block edge lines, single-page fore-edge,
 *   saddle-stitch metal staples, hardcover board overhang & pressed hinge crease
 * - Complete CPU fallback (`draw`) using arc-length `PageCurl.strips` for MP4 export & non-GLES3 fallback.
 */
object BookScene {
    private val defaultPaper = Color.rgb(0.956f, 0.937f, 0.890f)
    private val defaultBoard = Color.rgb(0.25f, 0.28f, 0.23f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val flat = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val meshPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val quad = Path()

    private fun rgb(r: Float, g: Float, b: Float, a: Float = 1f) = Color.argb(a, r, g, b)

    /** Mixes [color] toward monochrome gray [gray] (0..1) by [amount]. */
    fun mixed(color: Int, gray: Float, amount: Float): Int {
        val g = (gray * 255f)
        val r = Color.red(color) + (g - Color.red(color)) * amount
        val gr = Color.green(color) + (g - Color.green(color)) * amount
        val b = Color.blue(color) + (g - Color.blue(color)) * amount
        return Color.rgb(r.toInt().coerceIn(0, 255), gr.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
    }

    /** Hardcover board color derived from cover paper (22% deeper toward charcoal). */
    fun boardOf(cover: Int): Int = mixed(cover, 0.09f, 0.22f)

    /** Endpaper color inside the front/back hardcover board. */
    fun endpaperOf(cover: Int): Int = mixed(cover, 0.96f, 0.86f)

    fun pageFrame(w: Float, h: Float, closed: Boolean = false): RectF {
        val width = max(0f, min(w * if (closed) 0.66f else 0.446f, h * 0.55f))
        val height = width / BookArt.RATIO
        val x = (w - if (closed) width else 0f) * 0.5f
        val y = (h - height) * 0.5f - width * 0.024f
        return RectF(x, y, x + width, y + height)
    }

    fun frame(w: Float, h: Float, top: Float, bottom: Float, closed: Boolean = false, single: Boolean = false): RectF {
        val room = max(1f, h - top - bottom)
        if (!single) return pageFrame(w, room, closed).apply { offset(0f, top) }
        val width = max(1f, min(w * 0.80f, room * 0.90f * BookArt.RATIO))
        val height = width / BookArt.RATIO
        val x = (w - width) * 0.5f + w * 0.02f
        val y = top + (room - height) * 0.5f - height * 0.015f
        return RectF(x, y, x + width, y + height)
    }

    fun interpolatedRight(
        w: Float, h: Float, top: Float, bottom: Float,
        fromClosed: Boolean, toClosed: Boolean?, progress: Float, single: Boolean,
    ): RectF {
        val start = frame(w, h, top, bottom, fromClosed, single)
        if (toClosed == null || fromClosed == toClosed) return start
        val end = frame(w, h, top, bottom, toClosed, single)
        val p0 = progress.coerceIn(0f, 1f)
        val m = p0 * p0 * (3f - 2f * p0)
        val x = start.left + (end.left - start.left) * m
        val y = start.top + (end.top - start.top) * m
        val rw = start.width() + (end.width() - start.width()) * m
        val rh = start.height() + (end.height() - start.height()) * m
        return RectF(x, y, x + rw, y + rh)
    }

    // ---- Layer 1: Cached 0.5× desk surface bitmap -----------------------------------------------

    private var deskImage: Bitmap? = null
    private var deskKey = ""
    private val deskPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun deskBitmap(w: Float, h: Float, surface: Surface, desk: BookColor?): Bitmap {
        val colors = desk?.desk ?: (surface.light to surface.dark)
        val walnut = surface == Surface.WALNUT && desk == null
        val key = "${w.toInt()}x${h.toInt()}:${colors.first}:${colors.second}:$walnut"
        deskImage?.takeIf { key == deskKey && !it.isRecycled }?.let { return it }
        val k = 0.5f
        val img = Bitmap.createBitmap(max(1, (w * k).toInt()), max(1, (h * k).toInt()), Bitmap.Config.ARGB_8888)
        val dc = Canvas(img)
        dc.scale(k, k)
        val bounds = RectF(0f, 0f, w, h)
        gradient(dc, bounds, w * 0.16f, 0f, w, h, intArrayOf(colors.first, colors.second))
        val scale = max(0.75f, min(w / 440f, 2.2f))
        if (walnut) BookMaterial.texture(dc, bounds, 0.24f, 84 * scale, 33 * scale)
        else BookMaterial.texture(dc, bounds, 0.20f, w * 0.36f, w * 0.35f)
        deskImage = img
        deskKey = key
        return img
    }

    // ---- Layer 2A: Resting book (transparent canvas, no desk) -----------------------------------

    fun drawRestingBook(
        c: Canvas, w: Float, h: Float, spread: ReadingSpread,
        bottomInset: Float, topInset: Float, single: Boolean,
        binding: BookBinding = BookBinding.CLOTH,
        coverColor: Int = defaultBoard,
        paperColor: Int = defaultPaper,
        coverMaterial: CoverMaterial = CoverMaterial.CLOTH,
    ) {
        if (w <= 1f || h <= 1f) return
        val right = frame(w, h, topInset, bottomInset, spread.closed, single)
        val left = RectF(right).apply { offset(-right.width(), 0f) }
        drawBinding(c, left, right, spread.closed, spread.leftSheets, spread.rightSheets, binding, coverColor, paperColor, coverMaterial, 1f)
        if (single && !spread.closed && spread.rightSheets > 0) sideForeEdge(c, right, spread.rightSheets, paperColor)
        if (!spread.closed) drawLeaf(c, spread.left, left, false, false, binding, coverColor, paperColor, spread.left == null)
        drawLeaf(c, spread.right, right, true, spread.closed, binding, coverColor, paperColor, false)
        if (binding == BookBinding.BOOKLET && !spread.closed) drawStaples(c, right)
    }

    // ---- Layer 2B: Under-book drawn ONCE at turn start for GPU curl layer -----------------------

    fun drawUnderBook(
        c: Canvas, w: Float, h: Float, from: ReadingSpread, to: ReadingSpread,
        direction: Int, bottomInset: Float, topInset: Float, single: Boolean,
        binding: BookBinding = BookBinding.CLOTH,
        coverColor: Int = defaultBoard,
        paperColor: Int = defaultPaper,
        coverMaterial: CoverMaterial = CoverMaterial.CLOTH,
    ) {
        if (w <= 1f || h <= 1f) return
        val movesCover = from.closed || to.closed
        val right = frame(w, h, topInset, bottomInset, from.closed && to.closed, single)
        val left = RectF(right).apply { offset(-right.width(), 0f) }
        val ls = if (direction > 0) from.leftSheets else to.leftSheets
        val rs = if (direction > 0) to.rightSheets else from.rightSheets
        drawBinding(c, left, right, false, ls, rs, binding, coverColor, paperColor, coverMaterial, if (movesCover) 0.92f else 1f)
        if (single && rs > 0) sideForeEdge(c, right, rs, paperColor)
        if (direction > 0) {
            if (!from.closed) drawLeaf(c, from.left, left, false, false, binding, coverColor, paperColor, from.left == null)
            drawLeaf(c, to.right, right, true, false, binding, coverColor, paperColor, to.right == null)
        } else {
            drawLeaf(c, from.right, right, true, false, binding, coverColor, paperColor, from.right == null)
            if (!to.closed) drawLeaf(c, to.left, left, false, false, binding, coverColor, paperColor, to.left == null)
        }
        if (binding == BookBinding.BOOKLET && !movesCover) drawStaples(c, right)
    }

    // ---- Full scene draw (CPU fallback & MP4 export) --------------------------------------------

    fun draw(
        c: Canvas, w: Float, h: Float, from: ReadingSpread, to: ReadingSpread? = null,
        progress: Float = 0f, direction: Int = 1, surface: Surface, desk: BookColor? = null,
        bottomInset: Float = 0f, topInset: Float = 0f, single: Boolean = false,
        binding: BookBinding = BookBinding.CLOTH,
        coverColor: Int = defaultBoard,
        paperColor: Int = defaultPaper,
        coverMaterial: CoverMaterial = CoverMaterial.CLOTH,
        grab: Float = 0.73f,
    ) {
        if (w <= 1f || h <= 1f) return
        c.drawBitmap(deskBitmap(w, h, surface, desk), null, RectF(0f, 0f, w, h), deskPaint)

        val t = progress.coerceIn(0f, 1f)
        if (t <= 0.0001f || to == null) {
            drawRestingBook(c, w, h, from, bottomInset, topInset, single, binding, coverColor, paperColor, coverMaterial)
            return
        }
        if (t >= 0.9999f) {
            drawRestingBook(c, w, h, to, bottomInset, topInset, single, binding, coverColor, paperColor, coverMaterial)
            return
        }

        val right = interpolatedRight(w, h, topInset, bottomInset, from.closed, to.closed, t, single)
        val left = RectF(right).apply { offset(-right.width(), 0f) }
        val movesCover = from.closed || to.closed
        val openness = if (from.closed) t else 1f - t
        val contact = ((openness - 0.88f) / 0.12f).coerceIn(0f, 1f)
        val leftAlpha = if (movesCover) contact * contact * (3f - 2f * contact) else 1f
        val ls = if (direction > 0) from.leftSheets else to.leftSheets
        val rs = if (direction > 0) to.rightSheets else from.rightSheets
        drawBinding(c, left, right, false, ls, rs, binding, coverColor, paperColor, coverMaterial, leftAlpha)
        if (single && rs > 0) sideForeEdge(c, right, rs, paperColor)
        if (direction > 0) {
            if (!from.closed) drawLeaf(c, from.left, left, false, false, binding, coverColor, paperColor, from.left == null)
            drawLeaf(c, to.right, right, true, false, binding, coverColor, paperColor, to.right == null)
        } else {
            drawLeaf(c, from.right, right, true, false, binding, coverColor, paperColor, from.right == null)
            if (!to.closed) drawLeaf(c, to.left, left, false, false, binding, coverColor, paperColor, to.left == null)
        }
        if (binding == BookBinding.BOOKLET && !movesCover) drawStaples(c, right)

        // CPU fallback arc-length curl
        val lift = sin(PI * t).toFloat()
        val rigid = movesCover && binding.isRigidCover
        val strips = PageCurl.strips(right, t, direction, grab, binding.flex, rigid)
        turningShadow(c, right, lift, direction, movesCover)
        val frontBmp = if (direction > 0) from.right else from.left
        val backBmp = if (direction > 0) to.left else to.right
        drawCpuCurl(c, strips, direction, frontBmp, backBmp, coverColor, paperColor, movesCover)
    }

    // ---- Physical BookEngine drawing primitives -------------------------------------------------

    private fun drawSoftShadow(c: Canvas, r: RectF, radius: Float, corner: Float, dx: Float, dy: Float, alpha: Float, layers: Int) {
        val blur = radius.coerceIn(1.5f, 84f)
        shadowPaint.color = rgb(0.08f, 0.07f, 0.06f, alpha.coerceIn(0f, 1f))
        shadowPaint.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        c.drawRoundRect(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy, corner, corner, shadowPaint)
        shadowPaint.maskFilter = null
    }

    private fun drawBinding(
        c: Canvas, left: RectF, right: RectF, closed: Boolean,
        leftSheets: Int, rightSheets: Int,
        binding: BookBinding, coverColor: Int, paperColor: Int, coverMaterial: CoverMaterial,
        leftRevealAlpha: Float,
    ) {
        val scale = right.width() / 180f
        val overhang = binding.overhang(scale)
        val board = max(scale * binding.boardThickness, 0.5f)
        val baseDepth = max(0.7f, right.width() * 0.006f)
        val leftDepth = min(right.width() * 0.07f, scale * binding.paperThickness * leftSheets) + baseDepth
        val rightDepth = min(right.width() * 0.07f, scale * binding.paperThickness * rightSheets) + baseDepth
        val maxDepth = if (closed) rightDepth else max(leftDepth, rightDepth)

        fun boardOutline(minX: Float, depth: Float): RectF =
            RectF(minX - overhang, right.top - overhang, right.right + overhang, right.bottom + overhang + depth + board)

        val boardCol = boardOf(coverColor)
        val fullCover = boardOutline(if (closed) right.left else left.left, maxDepth)

        // Dual-layer soft ambient + contact shadows
        drawSoftShadow(c, fullCover, right.width() * 0.082f, overhang, board * 2.6f, board * 3.2f, 0.36f, 5)
        drawSoftShadow(c, fullCover, max(2f, board * 1.4f), overhang, 0.3f, board * 0.9f, 0.30f, 2)

        // Draw hardcover board with subtle left reveal alpha during cover open/close
        fun paintBoard(rect: RectF, alpha: Float) {
            if (alpha <= 0.01f) return
            val path = Path().apply { addRoundRect(rect, overhang, overhang, Path.Direction.CW) }
            val saved = if (alpha < 0.99f) c.saveLayerAlpha(rect.left - 2, rect.top - 2, rect.right + 2, rect.bottom + 2, (alpha * 255).toInt()) else c.save()
            p.color = boardCol
            c.drawPath(path, p)
            c.clipPath(path)
            gradient(c, rect, rect.left, rect.top, rect.right, rect.bottom, intArrayOf(mixed(boardCol, 1f, 0.14f), boardCol, mixed(boardCol, 0f, 0.24f)))
            BookMaterial.under(c, rect, coverMaterial, right.width() / 440f)
            // Board rim specular highlight
            edgePaint.strokeWidth = max(0.35f, board * 0.17f)
            edgePaint.color = rgb(1f, 0.98f, 0.95f, 0.24f)
            val half = edgePaint.strokeWidth * 0.5f
            c.drawRoundRect(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half, overhang, overhang, edgePaint)
            c.restoreToCount(saved)
        }

        if (closed) {
            paintBoard(fullCover, 1f)
            textBlock(c, right, rightDepth, rightSheets, paperColor)
        } else {
            if (leftRevealAlpha < 0.99f) {
                paintBoard(boardOutline(right.left, rightDepth), 1f)
                c.save()
                c.clipRect(0f, 0f, right.left, c.height.toFloat())
                paintBoard(fullCover, leftRevealAlpha)
                c.restore()
            } else {
                paintBoard(fullCover, 1f)
            }
            if (leftSheets > 0) textBlock(c, left, leftDepth, leftSheets, paperColor)
            if (rightSheets > 0) textBlock(c, right, rightDepth, rightSheets, paperColor)
        }
    }

    /** Curved bottom page-block stack with individual sheet lines (BookEngine `textBlock`). */
    private fun textBlock(c: Canvas, face: RectF, depth: Float, sheets: Int, paperColor: Int) {
        if (depth <= 0.4f) return
        val rect = RectF(face.left, face.bottom - 0.25f, face.right, face.bottom + depth)
        gradient(c, rect, rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(mixed(paperColor, 0.96f, 0.45f), mixed(paperColor, 0.38f, 0.32f)))
        val lines = min(max(1, sheets), (depth * 1.4f).toInt()).coerceAtLeast(1)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 0.38f * max(1f, face.width() / 320f)
        for (i in 0 until lines) {
            val y = rect.top + (i + 1f) / (lines + 1f) * depth
            p.color = rgb(0.30f, 0.25f, 0.20f, if (i % 3 == 0) 0.24f else 0.12f)
            val lp = Path().apply {
                moveTo(rect.left + 1f, y)
                quadTo(rect.centerX(), y + 0.75f, rect.right - 1f, y + 0.30f)
            }
            c.drawPath(lp, p)
        }
        p.style = Paint.Style.FILL
    }

    /** Stepped right fore-edge visible in single-page close-reading mode. */
    private fun sideForeEdge(c: Canvas, right: RectF, rightSheets: Int, paperColor: Int) {
        val count = min(7, rightSheets)
        if (count <= 0) return
        val step = right.width() * 0.0036f
        for (k in count downTo 1) {
            val r = RectF(right.right + (k - 1) * step, right.top + k * step * 0.3f, right.right + k * step, right.bottom + k * step * 0.22f)
            p.color = if (k % 2 == 0) mixed(paperColor, 0.72f, 0.28f) else mixed(paperColor, 0.96f, 0.32f)
            c.drawRect(r, p)
        }
    }

    private fun drawLeaf(
        c: Canvas, image: Bitmap?, rect: RectF, rightHand: Boolean, cover: Boolean,
        binding: BookBinding, coverColor: Int, paperColor: Int, endpaper: Boolean,
    ) {
        val radius = rect.width() * if (cover) 0.011f else 0.004f
        c.save()
        c.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        if (image != null && !image.isRecycled) {
            c.drawBitmap(image, null, rect, p)
        } else {
            p.color = if (endpaper) endpaperOf(coverColor) else paperColor
            c.drawRect(rect, p)
            BookMaterial.texture(c, rect, 0.24f, 72f, 68f)
        }
        drawGutter(c, rect, rightHand, cover, binding)
        c.restore()
        // Crisp bright paper rim
        edgePaint.strokeWidth = max(0.45f, rect.width() * 0.004f)
        edgePaint.color = rgb(1f, 0.99f, 0.94f, if (cover) 0.36f else 0.62f)
        c.drawLine(rect.left, rect.top, rect.right, rect.top, edgePaint)
    }

    private fun drawGutter(c: Canvas, rect: RectF, rightHand: Boolean, cover: Boolean, binding: BookBinding) {
        val inner = if (rightHand) rect.left else rect.right
        val bandFrac = if (cover) 0.086f else if (binding == BookBinding.LAYFLAT) 0.064f else 0.16f
        val step = rect.width() * bandFrac * if (rightHand) 1f else -1f
        val op = if (cover) 0.37f else binding.gutterStrength
        gradient(c, rect, inner, rect.top, inner + step, rect.top,
            intArrayOf(rgb(0.14f, 0.12f, 0.10f, op), rgb(0.14f, 0.12f, 0.10f, op * 0.30f), 0),
            floatArrayOf(0f, 0.32f, 1f))
        if (cover) {
            val hingeX = inner + step * 0.37f
            val hw = abs(step) * 0.24f
            gradient(c, rect, hingeX - hw, rect.top, hingeX + hw, rect.top,
                intArrayOf(0, rgb(0.08f, 0.07f, 0.07f, 0.19f), rgb(1f, 0.98f, 0.94f, 0.18f), 0),
                floatArrayOf(0f, 0.42f, 0.58f, 1f))
            gradient(c, rect, rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(rgb(1f, 1f, 1f, 0.06f), 0, rgb(0f, 0f, 0f, 0.07f)))
        }
    }

    /** Two metallic saddle-stitch staples along the spine for `BookBinding.BOOKLET`. */
    private fun drawStaples(c: Canvas, right: RectF) {
        val x = right.left
        val size = right.width() * 0.021f
        val darkP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = rgb(0.33f, 0.32f, 0.30f, 0.70f)
            strokeWidth = max(0.8f, size * 0.25f); strokeCap = Paint.Cap.ROUND
        }
        val lightP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = rgb(0.90f, 0.89f, 0.86f, 0.75f)
            strokeWidth = max(0.44f, size * 0.11f); strokeCap = Paint.Cap.ROUND
        }
        for (fy in floatArrayOf(0.24f, 0.76f)) {
            val cy = right.top + right.height() * fy
            c.drawLine(x, cy - size, x, cy + size, darkP)
            c.drawLine(x + 0.25f * max(1f, right.width() / 240f), cy - size * 0.86f, x + 0.25f * max(1f, right.width() / 240f), cy + size * 0.86f, lightP)
        }
    }

    private fun turningShadow(c: Canvas, right: RectF, lift: Float, direction: Int, masked: Boolean) {
        val spine = right.left
        val radius = right.width() * (0.10f + 0.65f * lift)
        val shadow = RectF(if (direction > 0) spine else spine - radius, right.top, 0f, right.bottom).also { it.right = it.left + radius }
        val a = lift * if (masked) 0.22f else 0.34f
        gradient(c, shadow, spine, right.centerY(), spine + direction * radius, right.centerY(), intArrayOf(rgb(0.11f, 0.09f, 0.08f, a), 0))
    }

    private val polyMat = Matrix()
    private val srcPts = FloatArray(8)
    private val dstPts = FloatArray(8)

    private fun drawCpuCurl(
        c: Canvas, strips: List<PageCurl.Strip>, direction: Int,
        front: Bitmap?, back: Bitmap?, coverColor: Int, paperColor: Int, movesCover: Boolean,
    ) {
        val fallbackFront = if (movesCover && direction > 0) coverColor else endpaperOf(coverColor)
        val fallbackBack = if (movesCover && direction < 0) coverColor else paperColor
        for (s in strips) {
            val bmp = if (s.front) front else back
            quad.reset()
            quad.moveTo(s.topLeft.x, s.topLeft.y)
            quad.lineTo(s.topRight.x, s.topRight.y)
            quad.lineTo(s.bottomRight.x, s.bottomRight.y)
            quad.lineTo(s.bottomLeft.x, s.bottomLeft.y)
            quad.close()
            if (bmp != null && !bmp.isRecycled) {
                val mirrored = (direction < 0) == s.front
                val u0 = (if (mirrored) 1f - s.u else s.u) * bmp.width
                val u1 = (if (mirrored) 1f - s.end else s.end) * bmp.width
                val bh = bmp.height.toFloat()
                srcPts[0] = u0; srcPts[1] = 0f; srcPts[2] = u1; srcPts[3] = 0f
                srcPts[4] = u1; srcPts[5] = bh; srcPts[6] = u0; srcPts[7] = bh
                dstPts[0] = s.topLeft.x; dstPts[1] = s.topLeft.y; dstPts[2] = s.topRight.x; dstPts[3] = s.topRight.y
                dstPts[4] = s.bottomRight.x; dstPts[5] = s.bottomRight.y; dstPts[6] = s.bottomLeft.x; dstPts[7] = s.bottomLeft.y
                if (polyMat.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) {
                    c.save(); c.clipPath(quad); c.drawBitmap(bmp, polyMat, meshPaint); c.restore()
                }
            } else {
                flat.color = if (s.front) fallbackFront else fallbackBack
                c.drawPath(quad, flat)
            }
            if (s.shade > 0.005f) {
                flat.color = rgb(0.23f, 0.20f, 0.16f, s.shade.coerceIn(0f, 0.45f))
                c.drawPath(quad, flat)
            }
        }
    }

    private fun gradient(c: Canvas, r: RectF, x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray? = null) {
        p.shader = LinearGradient(x0, y0, x1, y1, colors, stops, Shader.TileMode.CLAMP)
        c.drawRect(r, p)
        p.shader = null
    }
}
