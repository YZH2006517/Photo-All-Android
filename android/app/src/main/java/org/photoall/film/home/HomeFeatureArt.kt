package org.photoall.film.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import org.photoall.film.ui.CartridgeSprites
import studio.photoall.folio.BookStore
import studio.photoall.folio.PhotoBook
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Miniature physical bound photo book(s) for the Home "照片书" feature tile,
 * mirroring iOS `PAHomeBookArt`:
 * - Cloth spine highlight + pressed hinge crease
 * - Warm paper page-block peeking out along the fore-edge
 * - Cover photo inset (or serif book title when no cover photo)
 * - Two books fan out at 9° when the shelf holds 2+ books; falls back to the latest photo on ivory stock when empty.
 */
class HomeBookArtView(
    context: Context,
    private val artHeightDp: Float = 56f,
) : View(context) {
    private val d = resources.displayMetrics.density
    private var artH = artHeightDp * d
    // The parent measures the face on each transition frame. Draw the artwork
    // at that resolution, never magnify a cached thumbnail of the compact tile.
    internal fun sizeForTile(px: Float) {
        if (artH == px) return
        artH = px
        forceLayout()
        invalidate()
    }
    private val bookW get() = artH * 0.78f
    private val padR = 8f * d
    private val padB = 7f * d
    private val padT = 3f * d
    private val padL = 2f * d

    private val main = Handler(Looper.getMainLooper())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serifBold }

    private data class BookSpec(
        val id: String,
        val paperArgb: Int,
        val inkArgb: Int,
        val coverImageId: String?,
        val title: String?,
    )

    private var specs: List<BookSpec> = emptyList()
    private var fallbackUri: Uri? = null
    private var loadKey: String = ""
    private val bitmaps = HashMap<String, Bitmap>()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun update(books: List<PhotoBook>, latestPhoto: Uri?) {
        val nextSpecs = books.take(2).map { b ->
            BookSpec(
                id = b.id,
                paperArgb = b.coverPaper,
                inkArgb = b.coverInk,
                coverImageId = b.cover?.image,
                title = if (b.cover == null) b.displayTitle else null,
            )
        }
        val key = nextSpecs.joinToString("|") { "${it.id}:${it.coverImageId}:${it.paperArgb}:${it.title}" } +
            "#" + (if (nextSpecs.isEmpty()) latestPhoto?.toString().orEmpty() else "")
        val countChanged = (specs.size > 1) != (nextSpecs.size > 1)
        specs = nextSpecs
        fallbackUri = latestPhoto
        if (countChanged) requestLayout()
        if (key == loadKey) {
            invalidate()
            return
        }
        loadKey = key
        val edge = (max(artH, d * 54f) * 2.5f).roundToInt().coerceIn(96, 360)
        val appCtx = context.applicationContext
        val uriToLoad = if (nextSpecs.isEmpty()) latestPhoto else null
        thread(name = "home-book-art") {
            val loaded = HashMap<String, Bitmap>()
            val store = runCatching { BookStore.of(appCtx) }.getOrNull()
            for (s in nextSpecs) {
                val imgId = s.coverImageId ?: continue
                store?.image(imgId, edge)?.let { loaded[s.id] = it }
            }
            if (uriToLoad != null) {
                decodeUriThumb(appCtx, uriToLoad, edge)?.let { loaded["fallback"] = it }
            }
            main.post {
                if (loadKey != key) return@post
                bitmaps.clear()
                bitmaps.putAll(loaded)
                invalidate()
            }
        }
        invalidate()
    }

    private fun decodeUriThumb(ctx: Context, uri: Uri, edge: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
        ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.getOrNull()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (bookW * (if (specs.size > 1) 1.45f else 1.0f) + padL + padR).roundToInt()
        val h = (artH + padT + padB).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(padL, padT)
        if (specs.size > 1) {
            val back = specs[1]
            canvas.save()
            canvas.translate(bookW * 0.32f, 0f)
            canvas.rotate(9f, 0f, artH)
            drawBook(canvas, back.paperArgb, bitmaps[back.id], back.title, back.inkArgb, alphaScale = 0.92f)
            canvas.restore()
        }
        val front = specs.firstOrNull()
        if (front != null) {
            drawBook(canvas, front.paperArgb, bitmaps[front.id], front.title, front.inkArgb, alphaScale = 1f)
        } else {
            drawBook(canvas, 0xffede6d8.toInt(), bitmaps["fallback"], null, Color.BLACK, alphaScale = 1f)
        }
        canvas.restore()
    }

    private fun drawBook(c: Canvas, paperArgb: Int, img: Bitmap?, title: String?, inkArgb: Int, alphaScale: Float) {
        val w = bookW
        val h = artH
        val r = 2.5f * d
        val spine = max(4f * d, w * 0.11f)
        val saveCount = if (alphaScale < 0.99f) {
            c.saveLayerAlpha(-6f * d, -6f * d, w + 10f * d, h + 10f * d, (alphaScale * 255).roundToInt())
        } else c.save()

        // Drop shadow under whole book
        shadowPaint.color = 0x59000000
        shadowPaint.setShadowLayer(5f * d, 1f * d, 4f * d, 0x59000000)
        c.drawRoundRect(0f, 0f, w, h, r, r, shadowPaint)
        shadowPaint.clearShadowLayer()

        // Warm page-block peeking out along the right fore-edge & bottom
        paint.shader = LinearGradient(0f, 0f, 0f, h - 3f * d, 0xfff4efe4.toInt(), 0xffd9d1c1.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(2.5f * d, 1.5f * d, w + 2.5f * d, h - 1.5f * d, 2f * d, 2f * d, paint)
        paint.shader = null

        // Cover body clipped to rounded rect
        clipPath.reset()
        clipPath.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(clipPath)

        paint.color = paperArgb
        c.drawRect(0f, 0f, w, h, paint)

        // Cover photo inset (or centered serif title when photo is absent)
        if (img != null && !img.isRecycled && img.width > 0 && img.height > 0) {
            val iw = (w - spine) * 0.80f
            val ih = h * 0.62f
            val cx = w * 0.5f + spine * 0.5f
            val cy = h * 0.5f - h * 0.06f
            dstRect.set(cx - iw * 0.5f, cy - ih * 0.5f, cx + iw * 0.5f, cy + ih * 0.5f)
            shadowPaint.color = 0x2e000000
            shadowPaint.setShadowLayer(1.2f * d, 0f, 0.5f * d, 0x2e000000)
            c.drawRect(dstRect, shadowPaint)
            shadowPaint.clearShadowLayer()
            centerCropRect(img.width, img.height, iw / ih, srcRect)
            paint.color = Color.WHITE
            c.drawBitmap(img, srcRect, dstRect, paint)
        } else if (!title.isNullOrBlank()) {
            val maxW = (w - spine - 6f * d).roundToInt().coerceAtLeast(8)
            titlePaint.color = (inkArgb and 0x00ffffff) or (0xd9 shl 24)
            titlePaint.textSize = max(6f * d, h * 0.12f)
            val layout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint, maxW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(3)
                .setIncludePad(false)
                .build()
            c.save()
            c.translate(spine + (w - spine - maxW) * 0.5f, (h - layout.height) * 0.5f)
            layout.draw(c)
            c.restore()
        }

        // Spine gloss gradient + pressed hinge crease
        paint.shader = LinearGradient(
            0f, 0f, spine, 0f,
            intArrayOf(0x47000000, 0x38ffffff, 0x0d000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, spine, h, paint)
        paint.shader = null
        paint.color = 0x38000000
        c.drawRect(spine, 0f, spine + 0.6f * d, h, paint)

        // Subtle studio diagonal sheen over the whole cover
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0x24ffffff, 0x00000000, 0x1f000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        c.restore()
        c.restoreToCount(saveCount)
    }

    private fun centerCropRect(bw: Int, bh: Int, targetAspect: Float, out: Rect) {
        val srcAspect = bw.toFloat() / bh.toFloat()
        if (srcAspect > targetAspect) {
            val cropW = (bh * targetAspect).roundToInt().coerceIn(1, bw)
            val x0 = (bw - cropW) / 2
            out.set(x0, 0, x0 + cropW, bh)
        } else {
            val cropH = (bw / targetAspect).roundToInt().coerceIn(1, bh)
            val y0 = (bh - cropH) / 2
            out.set(0, y0, bw, y0 + cropH)
        }
    }
}

/**
 * Miniature physical magazine stack for the Home "暗房志" feature tile,
 * mirroring iOS `PAHomeMagazineArt`:
 * - Back issue fanned at 9°: warm cream stock, black serif masthead, indigo cover block
 * - Front issue: safelight-red gradient, ivory serif masthead + thin rule + "FILM ISSUE",
 *   and a tilted 3D Portra 400 film canister rendered via `CartridgeSprites`.
 */
class HomeMagazineArtView(
    context: Context,
    private val artHeightDp: Float = 56f,
) : View(context) {
    private val d = resources.displayMetrics.density
    private var artH = artHeightDp * d
    // The parent measures the face on each transition frame. Draw the artwork
    // at that resolution, never magnify a cached thumbnail of the compact tile.
    internal fun sizeForTile(px: Float) {
        if (artH == px) return
        artH = px
        forceLayout()
        invalidate()
    }
    private val magW get() = artH * 0.76f
    private val padR = 8f * d
    private val padB = 7f * d
    private val padT = 3f * d
    private val padL = 2f * d

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val mastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (magW * 1.45f + padL + padR).roundToInt()
        val h = (artH + padT + padB).roundToInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = magW
        val h = artH
        val r = 2f * d

        canvas.save()
        canvas.translate(padL, padT)

        // 1. Back earlier issue fanned at 9°
        canvas.save()
        canvas.translate(w * 0.32f, 0f)
        canvas.rotate(9f, 0f, h)
        shadowPaint.color = 0x4d000000
        shadowPaint.setShadowLayer(3f * d, 0f, 2f * d, 0x4d000000)
        canvas.drawRoundRect(0f, 0f, w, h, r, r, shadowPaint)
        shadowPaint.clearShadowLayer()

        clipPath.reset()
        clipPath.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        paint.shader = LinearGradient(0f, 0f, 0f, h, 0xfff1e9da.toInt(), 0xffd8cdb8.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        mastPaint.color = 0xff1c1a17.toInt()
        mastPaint.textSize = max(7f * d, h * 0.19f)
        val backTop = h * 0.07f
        val mastBase = backTop - mastPaint.ascent()
        canvas.drawText("暗房志", w * 0.5f, mastBase, mastPaint)

        val blockW = w * 0.62f
        val blockH = h * 0.42f
        val blockTop = mastBase + mastPaint.descent() + h * 0.05f
        paint.color = 0xd92b5f8a.toInt()
        canvas.drawRoundRect((w - blockW) * 0.5f, blockTop, (w + blockW) * 0.5f, blockTop + blockH, 1f * d, 1f * d, paint)
        canvas.restore()
        canvas.restore()

        // 2. Front current issue (safelight red + 3D Portra 400 canister)
        shadowPaint.color = 0x66000000
        shadowPaint.setShadowLayer(5f * d, 1f * d, 4f * d, 0x66000000)
        canvas.drawRoundRect(0f, 0f, w, h, r, r, shadowPaint)
        shadowPaint.clearShadowLayer()

        clipPath.reset()
        clipPath.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        paint.shader = LinearGradient(0f, 0f, 0f, h, 0xffe5482a.toInt(), 0xffa3220f.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // 3D Portra 400 film canister cover star (tilted -10°)
        canvas.save()
        val canCx = w * 0.58f
        val canBaseY = h * 0.99f
        val canH = h * 0.56f
        canvas.rotate(-10f, canCx, canBaseY - canH * 0.5f)
        CartridgeSprites.draw(
            canvas, canCx, canBaseY, canH, "kodak portra 400",
            yaw = 0.22f, leader = 0.34f, shadow = 0.45f, sizeFor = canH * 2f,
        ) { postInvalidateOnAnimation() }
        canvas.restore()

        // Masthead: 暗房志 + thin rule + FILM ISSUE
        mastPaint.color = 0xfffbf4e8.toInt()
        mastPaint.textSize = max(7f * d, h * 0.19f)
        val topY = h * 0.07f
        val baseY = topY - mastPaint.ascent()
        canvas.drawText("暗房志", w * 0.5f, baseY, mastPaint)

        val ruleY = baseY + mastPaint.descent() + 0.5f * d
        paint.color = 0xb3fbf4e8.toInt()
        canvas.drawRect(3f * d, ruleY, w - 3f * d, ruleY + 0.6f * d, paint)

        subPaint.color = 0xd9fbf4e8.toInt()
        subPaint.textSize = max(3.5f * d, h * 0.075f)
        canvas.drawText("FILM ISSUE", w * 0.5f, ruleY + 1.5f * d - subPaint.ascent(), subPaint)

        // Studio diagonal paper sheen
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0x2effffff, 0x00000000, 0x26000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        canvas.restore()
        canvas.restore()
    }
}
