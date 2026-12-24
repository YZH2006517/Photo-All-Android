package org.photoall.film.camera

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.FrameLayout

/** Largest 3:4 frame (4:3 when [landscape]) in the offered space; children fill it. */
class ViewfinderFrame(context: Context) : FrameLayout(context) {
    var landscape = false
        set(value) { field = value; requestLayout() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (aw, ah) = if (landscape) 4 to 3 else 3 to 4
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) width * ah / aw
        else MeasureSpec.getSize(heightMeasureSpec)
        val w = minOf(width, height * aw / ah)
        val h = minOf(height, width * ah / aw)
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }
}

/**
 * Drawn over the viewfinder: composition guides, the tap-to-focus mark and a line
 * of live info. Not clickable, so touches reach the viewfinder underneath.
 */
class ViewfinderOverlay(context: Context) : View(context) {
    enum class Focus { Metering, Focusing, Focused, Failed, Locked }

    /** 0 off, 1 rule of thirds, 2 golden ratio, 3 diagonals, 4 centre cross. */
    var guides = 0
        set(value) { field = value; invalidate() }
    /** Film format index (0=135 3:2, 1=半格 4:3, 2=645 4:3, 3=6×6 1:1, 4=6×7 5:4, 5=6×9 3:2). */
    var formatIndex = 0
        set(value) { if (field != value) { field = value; invalidate() } }
    var info = ""
        set(value) { if (field != value) { field = value; invalidate() } }

    /**
     * Rounded picture corners: the GL surface cannot be clipped, so the corners are painted
     * over in [cornerColor] (the well around it). 0 = square.
     */
    /** What lies round the picture (the screen's ground, or the well in landscape): a style's frame fills its corners with it. */
    var frameAround = 0xff0b0b0d.toInt()
    /** 旁轴: the lens in use (35 mm equivalent), the metered time (auto), the meter's offset (manual). */
    var rfFocal = 50
        set(v) { if (field != v) { field = v; invalidate() } }
    var rfSeconds: Double? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var rfMeter: Float? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var cornerRadius = 0f
        set(value) { field = value; invalidate() }
    var cornerColor = 0xff0b0b0d.toInt()
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cornerPath = android.graphics.Path().apply { fillType = android.graphics.Path.FillType.EVEN_ODD }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipRect = android.graphics.RectF()
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11.5f * resources.displayMetrics.density
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
    }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xffa8a39b.toInt()
        textSize = 9f * resources.displayMetrics.density
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        letterSpacing = 0.06f
    }

    /** Live histogram (bottom-left); null hides it. */
    var histogram: PreviewMeter.Histogram? = null
        set(value) { field = value; invalidate() }
    private val histogramPainter by lazy { HistogramPainter(density) } // after density is set

    private val density = resources.displayMetrics.density
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66ffffff
        strokeWidth = density
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12 * density
        setShadowLayer(2 * density, 0f, 0f, Color.BLACK)
    }

    private var focusX = 0f
    private var focusY = 0f
    private var focus: Focus? = null
    private var ringScale = 1f
    private var ringAlpha = 0f
    private var animator: ValueAnimator? = null
    private val hide = Runnable { fade() }

    /** Shows the focus mark at view coordinates; [Focus.Locked] stays until cleared. */
    fun showFocus(x: Float, y: Float, state: Focus) {
        val moved = x != focusX || y != focusY || focus == null
        focusX = x
        focusY = y
        focus = state
        removeCallbacks(hide)
        animator?.cancel()
        ringAlpha = 1f
        if (state == Focus.Focusing && moved) {
            // Contract onto the point, like a lens hunting.
            animator = ValueAnimator.ofFloat(1.3f, 1f).setDuration(220).apply {
                addUpdateListener { ringScale = it.animatedValue as Float; invalidate() }
                start()
            }
        } else ringScale = 1f
        if (state != Focus.Locked && state != Focus.Focusing) postDelayed(hide, 1500)
        invalidate()
    }

    fun hideFocus() {
        removeCallbacks(hide)
        animator?.cancel()
        focus = null
        invalidate()
    }

    private fun fade() {
        animator = ValueAnimator.ofFloat(1f, 0f).setDuration(300).apply {
            addUpdateListener {
                ringAlpha = it.animatedValue as Float
                if (ringAlpha == 0f) focus = null
                invalidate()
            }
            start()
        }
    }

    /** 旁轴 through the eyepiece: nothing but the finder (no guides, readout or histogram). */
    var eyepiece = false
        set(v) { field = v; if (!v) eyeBody = null; invalidate() }
    private var eyeBody: android.graphics.drawable.Drawable? = null

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xd4070709.toInt()
        style = Paint.Style.FILL
    }
    private val cropFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x7affffff
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val cropTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xd9ffffff.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val cropTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xb8ffffff.toInt()
        textSize = 9.5f * density
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        letterSpacing = 0.08f
        setShadowLayer(2f * density, 0f, 0f, Color.BLACK)
    }
    private val cropRect = android.graphics.RectF()

    /** Computes the active film-format frame centered inside the viewfinder. */
    private fun computeCropRect(w: Float, h: Float): android.graphics.RectF {
        val spec = org.photoall.film.settings.Settings.formatSpec(formatIndex)
        val isPortrait = h >= w
        val targetAspect = if (isPortrait) spec.shortMm / spec.longMm else spec.longMm / spec.shortMm
        val viewAspect = w / h.coerceAtLeast(1f)
        val cw: Float
        val ch: Float
        if (viewAspect > targetAspect) {
            ch = h
            cw = (h * targetAspect).coerceIn(1f, w)
        } else {
            cw = w
            ch = (w / targetAspect).coerceIn(1f, h)
        }
        val left = (w - cw) * 0.5f
        val top = (h - ch) * 0.5f
        cropRect.set(left, top, left + cw, top + ch)
        return cropRect
    }

    private val inWindow = IntArray(2)

    /** 圣诞: how far in from the viewfinder's sides, and top, the picture begins: what lies on it keeps off the film's lamps. */
    val filmX: Float get() = if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CHRISTMAS && width > 0) computeCropRect(width.toFloat(), height.toFloat()).left else 0f
    private val filmY: Float get() = if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CHRISTMAS && width > 0) computeCropRect(width.toFloat(), height.toFloat()).top else 0f

    private fun drawFormatMask(canvas: Canvas, w: Float, h: Float, r: android.graphics.RectF) {
        if (org.photoall.film.ui.Skin.kind == org.photoall.film.ui.Skin.CHRISTMAS) {
            // the film round the picture: its own mask, frame and edge print
            getLocationInWindow(inWindow)
            org.photoall.film.ui.Christmas.drawGate(canvas, r, w, h, inWindow[0].toFloat(), inWindow[1].toFloat(), density, formatIndex <= 1)
            return
        }
        val hasMask = r.left > 1.5f || r.top > 1.5f || (w - r.right) > 1.5f || (h - r.bottom) > 1.5f
        if (hasMask) {
            if (r.top > 0.5f) canvas.drawRect(0f, 0f, w, r.top, maskPaint)
            if (r.bottom < h - 0.5f) canvas.drawRect(0f, r.bottom, w, h, maskPaint)
            if (r.left > 0.5f) canvas.drawRect(0f, r.top, r.left, r.bottom, maskPaint)
            if (r.right < w - 0.5f) canvas.drawRect(r.right, r.top, w, r.bottom, maskPaint)
            canvas.drawRect(r, cropFramePaint)
            // Precision corner L-ticks on the optical frame
            val tick = 10f * density
            canvas.drawLine(r.left, r.top, r.left + tick, r.top, cropTickPaint)
            canvas.drawLine(r.left, r.top, r.left, r.top + tick, cropTickPaint)
            canvas.drawLine(r.right, r.top, r.right - tick, r.top, cropTickPaint)
            canvas.drawLine(r.right, r.top, r.right, r.top + tick, cropTickPaint)
            canvas.drawLine(r.left, r.bottom, r.left + tick, r.bottom, cropTickPaint)
            canvas.drawLine(r.left, r.bottom, r.left, r.bottom - tick, cropTickPaint)
            canvas.drawLine(r.right, r.bottom, r.right - tick, r.bottom, cropTickPaint)
            canvas.drawLine(r.right, r.bottom, r.right, r.bottom - tick, cropTickPaint)
        }
        val spec = org.photoall.film.settings.Settings.formatSpec(formatIndex)
        val tag = "${spec.shortName} · ${spec.ratioLabel} · ${spec.exposures}EXP"
        val tw = cropTagPaint.measureText(tag)
        val tx = (r.right - tw - 8f * density).coerceAtLeast(8f * density)
        val ty = (r.bottom - 8f * density).coerceAtLeast(18f * density)
        canvas.drawText(tag, tx, ty, cropTagPaint)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (eyepiece && org.photoall.film.ui.Skin.rangefinder) {
            // the body round the eyepiece: the same vulcanite as the screen round the picture, in its frame
            val root = rootView
            val at = IntArray(2); getLocationInWindow(at)
            org.photoall.film.camera.Rangefinder.body = eyeBody ?: org.photoall.film.ui.Skin.Backdrop(density, w > h).also { eyeBody = it }
            org.photoall.film.camera.Rangefinder.bodyOrigin = floatArrayOf(at[0].toFloat(), at[1].toFloat())
            org.photoall.film.camera.Rangefinder.bodySize = floatArrayOf(root.width.toFloat(), root.height.toFloat())
            org.photoall.film.camera.Rangefinder.eye = true
            org.photoall.film.camera.Rangefinder.draw(canvas, w, h, density, rfFocal, rfSeconds, rfMeter)
            org.photoall.film.camera.Rangefinder.eye = false
            // the exposure, as the viewfinder shows it in the other themes: under the eyepiece,
            // upright on the screen whichever way the finder is turned
            if (info.isNotEmpty()) {
                val rot = h > w
                val rw = if (rot) h else w; val rh = if (rot) w else h
                val ow = rw * 0.86f
                val oh = minOf(rh * 0.84f, ow / 1.38f)
                val rimBottom = h / 2 + (if (rot) ow else oh) / 2
                val top = if (rimBottom + 34 * density < h) rimBottom + 10 * density else rimBottom - 36 * density
                drawReadout(canvas, centerX = w / 2, topY = top)
            }
            return
        }
        val active = computeCropRect(w, h)
        when (guides) {
            1 -> gridIn(canvas, active, 1f / 3, 2f / 3)
            2 -> gridIn(canvas, active, 0.382f, 0.618f)
            3 -> {
                gridIn(canvas, active, 1f / 3, 2f / 3)
                canvas.drawLine(active.left, active.top, active.right, active.bottom, guidePaint)
                canvas.drawLine(active.right, active.top, active.left, active.bottom, guidePaint)
            }
            4 -> {
                val arm = 14 * density
                val cx = active.centerX(); val cy = active.centerY()
                canvas.drawLine(cx - arm, cy, cx + arm, cy, guidePaint)
                canvas.drawLine(cx, cy - arm, cx, cy + arm, guidePaint)
            }
        }
        val rangefinder = org.photoall.film.ui.Skin.rangefinder
        drawFormatMask(canvas, w, h, active)
        // 旁轴: the optical finder; its red display takes the readout's place
        if (rangefinder) org.photoall.film.camera.Rangefinder.draw(canvas, w, h, density, rfFocal, rfSeconds, rfMeter)
        if (!rangefinder && info.isNotEmpty() && readoutAlpha > 0.01f) faded(canvas, readoutAlpha) { drawReadout(canvas) }
        histogram?.let { h -> if (histogramAlpha > 0.01f) faded(canvas, histogramAlpha) { drawHistogram(canvas, h) } }

        val state = focus ?: return
        ringPaint.color = when (state) {
            Focus.Metering, Focus.Focusing -> Color.WHITE
            Focus.Focused, Focus.Locked -> org.photoall.film.ui.Style.ACCENT
            Focus.Failed -> 0xffff5040.toInt()
        }
        ringPaint.alpha = (ringAlpha * 255).toInt()
        val half = (if (state == Focus.Metering) 22 else 34) * density * ringScale
        if (state == Focus.Metering) {
            // Exposure point only (manual focus): a plain small circle.
            canvas.drawCircle(focusX, focusY, half, ringPaint)
        } else {
            // Corner brackets of a square, the usual AF-frame shape.
            val arm = half * 0.45f
            for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                val cx = focusX + sx * half
                val cy = focusY + sy * half
                canvas.drawLine(cx, cy, cx - sx * arm, cy, ringPaint)
                canvas.drawLine(cx, cy, cx, cy - sy * arm, ringPaint)
            }
            canvas.drawCircle(focusX, focusY, 1.5f * density, ringPaint)
        }
        if (state == Focus.Locked || state == Focus.Failed) {
            val label = if (state == Focus.Locked) "AF-L" else "未合焦"
            textPaint.alpha = ringPaint.alpha
            canvas.drawText(label, focusX - textPaint.measureText(label) / 2, focusY + half + 16 * density, textPaint)
            textPaint.alpha = 255
        }
    }

    /**
     * Luma filled, R/G/B as lines; square-root scale so shadows and highlights stay
     * visible beside a tall midtone peak. Edge bins are drawn as-is: a spike at the
     * right means clipped highlights.
     */
    /**
     * The live readout as a glass pill: each part's name small and grey ("ISO", "胶片 ISO"),
     * its value in bold figures; "手动" as an amber tag.
     */
    private val chipGlass by lazy { org.photoall.film.ui.GlassKey(density) }

    private fun drawReadout(canvas: Canvas, centerX: Float = -1f, topY: Float = -1f) {
        val parts = info.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
        val pad = 8 * density
        val gap = 10 * density
        // measure
        var width = pad
        val layout = parts.map { part ->
            val split = part.indexOfFirst { it.isDigit() }
            val key = if (split > 0 && !part.startsWith("1/")) part.substring(0, split).trim() else if (part == "手动") part else ""
            val value = if (key == part) "" else part.substring(key.length).trim()
            Triple(key, value, part == "手动")
        }
        for ((i, p) in layout.withIndex()) {
            if (i > 0) width += gap
            if (p.first.isNotEmpty()) width += keyPaint.measureText(p.first) + if (p.second.isNotEmpty()) 3 * density else 0f
            width += valuePaint.measureText(p.second)
        }
        width += pad
        val left = if (centerX >= 0f) centerX - width / 2 else 10 * density + filmX
        val top = if (topY >= 0f) topY else 10 * density + filmY
        chipRect.set(left, top, left + width, top + 22 * density)
        // clear glass on the picture (see GlassKey): a little more shade than a key, its figures small
        chipGlass.draw(canvas, chipRect, 11 * density, shade = 0x40000000)
        chipPaint.style = Paint.Style.FILL
        var x = left + pad
        val base = top + 15.5f * density
        for ((i, p) in layout.withIndex()) {
            if (i > 0) {
                chipPaint.color = 0x55ffffff
                canvas.drawCircle(x + gap / 2, top + 11 * density, 1.2f * density, chipPaint)
                x += gap
            }
            if (p.first.isNotEmpty()) {
                keyPaint.color = if (p.third) org.photoall.film.ui.Style.ACCENT else 0xffa8a39b.toInt()
                canvas.drawText(p.first, x, base - 0.5f * density, keyPaint)
                x += keyPaint.measureText(p.first) + if (p.second.isNotEmpty()) 3 * density else 0f
            }
            canvas.drawText(p.second, x, base, valuePaint)
            x += valuePaint.measureText(p.second)
        }
    }

    /**
     * Frosted glass over the picture while the screen turns: a blurred still of it
     * ([frost], centre-cropped), or with none the plain well colour (an empty slot).
     */
    var frost: android.graphics.Bitmap? = null
        set(value) { field = value; invalidate() }
    var frostAlpha = 0f
        set(value) { field = value; invalidate() }
    /**
     * The still turned about the vertical axis, in degrees (the front / back switch): the
     * well shows round it, opaque, so the camera changing underneath is never seen.
     */
    var flipDegrees = 0f
        set(value) { field = value; invalidate() }
    private val flipCamera = android.graphics.Camera()
    private val flipMatrix = android.graphics.Matrix()
    private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frostSrc = android.graphics.Rect()
    private val frostDst = android.graphics.RectF()

    private fun drawFrost(canvas: Canvas) {
        if (frostAlpha <= 0f) return
        val a = (frostAlpha * 255).toInt().coerceIn(0, 255)
        val f = frost
        if (f == null || f.isRecycled) {
            frostPaint.color = cornerColor
            frostPaint.alpha = a
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), frostPaint)
            return
        }
        // centre-crop the still into the frame
        val viewAspect = width.toFloat() / height.coerceAtLeast(1)
        val bw = f.width.toFloat()
        val bh = f.height.toFloat()
        if (bw / bh > viewAspect) {
            val cw = bh * viewAspect
            frostSrc.set(((bw - cw) / 2).toInt(), 0, ((bw + cw) / 2).toInt(), f.height)
        } else {
            val ch = bw / viewAspect
            frostSrc.set(0, ((bh - ch) / 2).toInt(), f.width, ((bh + ch) / 2).toInt())
        }
        frostDst.set(0f, 0f, width.toFloat(), height.toFloat())
        if (flipDegrees != 0f) {
            frostPaint.color = 0xff0b0b0d.toInt()
            frostPaint.alpha = a
            canvas.drawRect(frostDst, frostPaint)
            val cx = width / 2f
            val cy = height / 2f
            flipCamera.save()
            flipCamera.setLocation(0f, 0f, -14f)
            flipCamera.rotateY(flipDegrees)
            flipCamera.getMatrix(flipMatrix)
            flipCamera.restore()
            flipMatrix.preTranslate(-cx, -cy)
            flipMatrix.postTranslate(cx, cy)
            canvas.save()
            canvas.concat(flipMatrix)
        }
        frostPaint.color = Color.WHITE
        frostPaint.alpha = a
        canvas.drawBitmap(f, frostSrc, frostDst, frostPaint)
        if (flipDegrees != 0f) {
            // the side turning away goes darker, as a card does in the light
            val shade = kotlin.math.abs(kotlin.math.sin(Math.toRadians(flipDegrees.toDouble()))).toFloat()
            frostPaint.color = Color.BLACK
            frostPaint.alpha = (shade * 0.45f * a).toInt()
            canvas.drawRect(frostDst, frostPaint)
            canvas.restore()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        drawFrost(canvas)
        if (eyepiece && org.photoall.film.ui.Skin.rangefinder) return // the body runs on round the eyepiece, no edge
        if (org.photoall.film.ui.Skin.active) {
            // the style's own frame round the picture, in place of the plain corners
            org.photoall.film.ui.Skin.drawFinderFrame(canvas, width.toFloat(), height.toFloat(), density, frameAround)
            return
        }
        if (cornerRadius <= 0f) return
        cornerPath.reset()
        cornerPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), android.graphics.Path.Direction.CW)
        cornerPath.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), cornerRadius, cornerRadius, android.graphics.Path.Direction.CW)
        cornerPaint.color = cornerColor
        canvas.drawPath(cornerPath, cornerPaint)
    }

    /** Where the readout pill is drawn (empty when there is none). */
    fun readoutRect(): android.graphics.RectF =
        if (info.isNotEmpty() && chipRect.width() > 0f) android.graphics.RectF(chipRect) else android.graphics.RectF()

    /** Where the histogram is drawn (empty when it is off). */
    fun histogramRect(): android.graphics.RectF =
        if (histogram != null) android.graphics.RectF(width - 130 * density - filmX, 10 * density + filmY, width - 10 * density - filmX, 66 * density + filmY)
        else android.graphics.RectF()

    /** The readout and the histogram give way (fade) while a strip lies over them. */
    var readoutAlpha = 1f
        set(v) { field = v; invalidate() }
    var histogramAlpha = 1f
        set(v) { field = v; invalidate() }

    private inline fun faded(canvas: Canvas, alpha: Float, draw: () -> Unit) {
        if (alpha >= 0.99f) return draw()
        val save = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (alpha * 255).toInt())
        draw()
        canvas.restoreToCount(save)
    }

    private fun drawHistogram(canvas: Canvas, h: PreviewMeter.Histogram) {
        val ht = 56 * density
        // top right: the bottom edge holds the lens buttons
        histogramPainter.draw(canvas, h, width - 130 * density - filmX, 10 * density + filmY, 120 * density, ht)
    }

    private fun gridIn(canvas: Canvas, r: android.graphics.RectF, a: Float, b: Float) {
        val rw = r.width(); val rh = r.height()
        for (f in floatArrayOf(a, b)) {
            canvas.drawLine(r.left + rw * f, r.top, r.left + rw * f, r.bottom, guidePaint)
            canvas.drawLine(r.left, r.top + rh * f, r.right, r.top + rh * f, guidePaint)
        }
    }
}
