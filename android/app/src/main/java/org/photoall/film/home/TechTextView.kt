package org.photoall.film.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Native Android 1:1 port of `TechText`:
 * - Dual offscreen glyph sprites (`fill` + hollow `dashes` via `DST_OUT` punch-out).
 * - Continuous focus sweep (`sweep = true`) + touch tracking that morphs the focused letter from
 *   solid ink to a dashed technical wireframe (`reveal = 'letter'`).
 * - Gliding CAD selection bounding box with 4 corner anchor handles, dashed displacement tether,
 *   FNV-1a procedural perimeter glitch specks (`specks = 15`), 2 orbiting 4-dot perimeter trails,
 *   and monospace dimension / signed-offset readout (`labels = true`).
 * - Interactive tap wave kick (`clickKick = true`, `KICK_DECAY = 0.62`, 55ms neighbor cascade)
 *   and drag-and-release spring physics (`SPRING = 320`, `bounce = 0.4`).
 */
class TechTextView(context: Context) : View(context) {

    var text: String = "Photo All"
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var textSizeDp: Float = 32f
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var letterSpacingRatio: Float = -0.04f
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var inkColor: Int = 0xfff4f2ec.toInt()
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var accentColor: Int = 0xffe3b341.toInt()
        set(value) { if (field != value) { field = value; wake() } }
    var alignLeft: Boolean = true
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var dashLengthDp: Float = 3.2f
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var dashGapDp: Float = 1.8f
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var strokeWidthDp: Float = 1.25f
        set(value) { if (field != value) { field = value; invalidateLayout() } }
    var specks: Int = 15
    var selection: Boolean = true
    var labels: Boolean = true
    var draggable: Boolean = true
    var bounce: Float = 0.4f
    var sweep: Boolean = true
    /** How long the lens sweeps after the word shows or is touched, s (endless by default). */
    var sweepSeconds: Float = Float.POSITIVE_INFINITY
    private var sweepLeft = sweepSeconds
    var speed: Float = 1f
    var clickKick: Boolean = true
    var guides: Boolean = false

    private val dpr = resources.displayMetrics.density
    private val logicalW get() = max(1f, width / dpr)
    private val logicalH get() = max(1f, height / dpr)

    private val glyphFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val monoFace: Typeface = Typeface.MONOSPACE

    private class Sprite(val bmp: Bitmap, val left: Float, val top: Float)
    private class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
    private class Glyph(
        val char: String,
        val index: Int,
        val x: Float,
        val box: Box,
        var ox: Float = 0f,
        var oy: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var outline: Float = 0f,
        val fill: Sprite,
        val dashes: Sprite,
    )
    private class WordLayout(
        val size: Float,
        val baseline: Float,
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
        val lineYs: FloatArray,
        val lineLabels: Array<String>,
    )
    private data class Kick(val index: Int, val atSec: Float, val velocity: Float)

    private var layoutKey = ""
    private var word: WordLayout? = null
    private val glyphs = mutableListOf<Glyph>()
    private val kicks = mutableListOf<Kick>()

    private var clock = 0f
    private var pulse = 0f
    private var placed = false
    private var dragging = -1
    private var guideAlpha = 0f

    private var pointerX = 0f
    private var pointerY = 0f
    private var pointerInside = false
    private var pressX = 0f
    private var pressY = 0f
    private var pressTimeMs = 0L
    private var pressIndex = -1
    private var grabX = 0f
    private var grabY = 0f

    private var lensX = 0f
    private var lensY = 0f
    private var frameX1 = 0f
    private var frameY1 = 0f
    private var frameX2 = 0f
    private var frameY2 = 0f
    private var frameAlpha = 0f
    private var frameIndex = -1

    // Reusable paints (zero GC allocation per frame)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val tetherPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        pathEffect = DashPathEffect(floatArrayOf(3f, 4f), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = monoFace
        textSize = 9.5f
        textAlign = Paint.Align.LEFT
    }
    private val dstRect = RectF()
    private val tmpBounds = Rect()

    private var running = false
    private var hostVisible = true
    private var lastMs = 0L
    private var lastTickNs = 0L
    /** A finger on the word or a letter in the air: full rate; the lone sweep: 60 fps is enough. */
    private fun handled() = pointerInside || dragging >= 0 || kicks.isNotEmpty()
    private val frameCb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            // on a 120 Hz screen every frame redraws the whole glass page; the slow sweep looks
            // the same at half the rate, so it skips every other frame
            if (!handled() && frameTimeNanos - lastTickNs < 14_000_000L) {
                Choreographer.getInstance().postFrameCallback(this)
                return
            }
            lastTickNs = frameTimeNanos
            running = false
            if (android.os.Build.VERSION.SDK_INT >= 35)
                requestedFrameRate = if (handled()) View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT else 60f
            tick()
        }
    }

    init {
        isClickable = true
        setWillNotDraw(false)
    }

    fun onHostResume() {
        hostVisible = true
        sweepLeft = sweepSeconds
        wake()
    }

    fun onHostPause() {
        hostVisible = false
        stop()
    }

    fun release() {
        hostVisible = false
        stop()
        recycleGlyphs()
    }

    private fun invalidateLayout() {
        layoutKey = ""
        wake()
    }

    private fun wake() {
        if (running || !hostVisible || !isAttachedToWindow) return
        running = true
        lastMs = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(frameCb)
    }

    private fun stop() {
        if (running) {
            Choreographer.getInstance().removeFrameCallback(frameCb)
            running = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        hostVisible = true
        wake()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateLayout()
    }

    private fun recycleGlyphs() {
        for (g in glyphs) {
            if (!g.fill.bmp.isRecycled) g.fill.bmp.recycle()
            if (!g.dashes.bmp.isRecycled) g.dashes.bmp.recycle()
        }
        glyphs.clear()
    }

    private fun makeGlyphPaint(sizeDp: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = glyphFace
        textSize = sizeDp
        letterSpacing = letterSpacingRatio
        textAlign = Paint.Align.LEFT
    }

    private fun buildSprite(sizeDp: Float, baseline: Float, char: String, gx: Float, box: Box, dashed: Boolean): Sprite {
        val pad = ceil(strokeWidthDp * 2f + 4f)
        val left = box.x1 - pad
        val top = box.y1 - pad
        val w = (box.x2 - box.x1 + pad * 2f).coerceAtLeast(2f)
        val h = (box.y2 - box.y1 + pad * 2f).coerceAtLeast(2f)
        val pw = max(1, ceil(w * dpr).toInt())
        val ph = max(1, ceil(h * dpr).toInt())
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(dpr, dpr)
        c.translate(-left, -top)

        val p = makeGlyphPaint(sizeDp)
        if (dashed) {
            p.style = Paint.Style.STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.strokeCap = Paint.Cap.BUTT
            p.strokeWidth = strokeWidthDp * 2f
            p.color = inkColor
            p.pathEffect = DashPathEffect(floatArrayOf(max(1f, dashLengthDp), max(1f, dashGapDp)), 0f)
            c.drawText(char, gx, baseline, p)

            p.pathEffect = null
            p.style = Paint.Style.FILL
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            p.color = 0xff000000.toInt()
            c.drawText(char, gx, baseline, p)
            p.xfermode = null
        } else {
            p.style = Paint.Style.FILL
            p.color = inkColor
            c.drawText(char, gx, baseline, p)
        }
        return Sprite(bmp, left, top)
    }

    private fun ensureLayout(): WordLayout {
        val w = logicalW
        val h = logicalH
        val key = "$text|$textSizeDp|$letterSpacingRatio|$inkColor|$alignLeft|$dashLengthDp|$dashGapDp|$strokeWidthDp|$w|$h|$dpr"
        if (key == layoutKey && word != null) return word!!
        layoutKey = key

        val probe = makeGlyphPaint(textSizeDp)
        probe.getTextBounds(text, 0, text.length, tmpBounds)
        val rawW = max(1f, probe.measureText(text))
        val rawH = max(1f, tmpBounds.height().toFloat())
        val fit = min(1f, min((w * 0.94f) / rawW, (h * 0.58f) / rawH))
        val size = max(10f, textSizeDp * fit)

        probe.textSize = size
        probe.getTextBounds(text, 0, text.length, tmpBounds)
        val totalW = max(1f, probe.measureText(text))
        val ascent = -tmpBounds.top.toFloat().coerceAtMost(-size * 0.65f)
        val descent = tmpBounds.bottom.toFloat().coerceAtLeast(size * 0.08f)
        val inkH = ascent + descent

        val startX = if (alignLeft) 2f else (w - totalW) * 0.5f
        // Center ink vertically inside the header row so it aligns with adjacent 42dp icon buttons
        val baseline = ((h + ascent - descent) * 0.5f).coerceAtLeast(ascent + 10f)

        val xHBounds = Rect().also { probe.getTextBounds("x", 0, 1, it) }
        val capBounds = Rect().also { probe.getTextBounds("H", 0, 1, it) }
        val descBounds = Rect().also { probe.getTextBounds("p", 0, 1, it) }
        val xHeight = baseline + xHBounds.top
        val capHeight = baseline + capBounds.top
        val descender = baseline + descBounds.bottom
        val top = baseline - ascent
        val bottom = baseline + descent

        val wl = WordLayout(
            size = size,
            baseline = baseline,
            left = startX,
            right = startX + totalW,
            top = top,
            bottom = bottom,
            lineYs = floatArrayOf(baseline, xHeight, capHeight, descender),
            lineLabels = arrayOf("baseline", "x-height", "cap height", "descender"),
        )
        word = wl

        val prev = glyphs.toList()
        glyphs.clear()
        val sb = StringBuilder()
        for (i in text.indices) {
            val ch = text[i].toString()
            sb.append(ch)
            if (ch.isBlank()) continue
            val ownW = probe.measureText(ch)
            val prefixW = probe.measureText(sb.toString())
            val gx = startX + prefixW - ownW
            probe.getTextBounds(ch, 0, 1, tmpBounds)
            val bx1 = gx + tmpBounds.left
            val by1 = baseline + tmpBounds.top
            val bx2 = gx + max(tmpBounds.right.toFloat(), ownW * 0.85f)
            val by2 = baseline + max(tmpBounds.bottom.toFloat(), 1f)
            val box = Box(bx1, by1, bx2, by2)
            val kept = prev.getOrNull(glyphs.size)?.takeIf { it.char == ch && it.index == i }
            glyphs += Glyph(
                char = ch,
                index = i,
                x = gx,
                box = box,
                ox = kept?.ox ?: 0f,
                oy = kept?.oy ?: 0f,
                vx = kept?.vx ?: 0f,
                vy = kept?.vy ?: 0f,
                outline = kept?.outline ?: 0f,
                fill = buildSprite(size, baseline, ch, gx, box, dashed = false),
                dashes = buildSprite(size, baseline, ch, gx, box, dashed = true),
            )
        }
        for (old in prev) {
            if (!old.fill.bmp.isRecycled) old.fill.bmp.recycle()
            if (!old.dashes.bmp.isRecycled) old.dashes.bmp.recycle()
        }
        if (dragging >= glyphs.size) dragging = -1
        if (frameIndex >= glyphs.size) frameIndex = -1
        return wl
    }

    private fun glyphAt(x: Float, y: Float): Int {
        val wl = word ?: return -1
        if (y < wl.top - 22f || y > wl.bottom + 22f) return -1
        var best = -1
        var bestDist = Float.POSITIVE_INFINITY
        for (i in glyphs.indices) {
            val g = glyphs[i]
            val x1 = g.box.x1 + g.ox
            val x2 = g.box.x2 + g.ox
            val dist = if (x < x1) x1 - x else if (x > x2) x - x2 else 0f
            if (dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return if (bestDist < 24f) best else -1
    }

    private fun kick(index: Int) {
        val strength = (word?.size ?: 32f) * 11f
        kicks += Kick(index, pulse, strength)
        for (dist in 1 until glyphs.size) {
            val velocity = strength * KICK_DECAY.pow(dist)
            if (velocity < 20f) break
            val leftIdx = index - dist
            val rightIdx = index + dist
            if (leftIdx >= 0) kicks += Kick(leftIdx, pulse + dist * 0.055f, velocity)
            if (rightIdx < glyphs.size) kicks += Kick(rightIdx, pulse + dist * 0.055f, velocity)
        }
        wake()
    }

    private fun tick() {
        if (!hostVisible || width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        val dt = min(0.05f, max(0.001f, (now - lastMs) / 1000f))
        lastMs = now

        val wl = ensureLayout()
        val damping = 2f * sqrt(SPRING) * (1f - bounce.coerceIn(0f, 1f) * 0.96f)

        val sweeping = sweep && sweepLeft > 0f && !pointerInside && dragging < 0
        if (sweeping) { clock += dt * speed; sweepLeft -= dt }
        pulse += dt

        var targetX = pointerX
        var targetY = pointerY
        if (sweeping) {
            targetX = wl.left + (wl.right - wl.left) * (0.5f - 0.5f * cos(clock * 0.45f))
            targetY = wl.top + (wl.bottom - wl.top) * (0.45f + 0.1f * sin(clock * 0.8f))
        }
        val active = pointerInside || sweeping || dragging >= 0
        if (active && !placed) {
            lensX = targetX
            lensY = targetY
        }
        if (active) {
            val lag = if (pointerInside) 0.05f else 0.22f
            lensX = approach(lensX, targetX, dt, lag)
            lensY = approach(lensY, targetY, dt, lag)
        }
        placed = active

        for (k in kicks.lastIndex downTo 0) {
            if (kicks[k].atSec > pulse) continue
            glyphs.getOrNull(kicks[k].index)?.let { it.vy -= kicks[k].velocity }
            kicks.removeAt(k)
        }

        var moving = false
        for (i in glyphs.indices) {
            val g = glyphs[i]
            if (i == dragging) {
                g.ox = approach(g.ox, pointerX - grabX, dt, 0.03f)
                g.oy = approach(g.oy, pointerY - grabY, dt, 0.03f)
                g.vx = 0f
                g.vy = 0f
                moving = true
                continue
            }
            if (abs(g.ox) < 0.05f && abs(g.oy) < 0.05f && hypot(g.vx, g.vy) < 0.5f) {
                g.ox = 0f; g.oy = 0f; g.vx = 0f; g.vy = 0f
                continue
            }
            g.vx += (-SPRING * g.ox - damping * g.vx) * dt
            g.vy += (-SPRING * g.oy - damping * g.vy) * dt
            g.ox += g.vx * dt
            g.oy += g.vy * dt
            moving = true
        }

        val focus = if (dragging >= 0) dragging else if (active) glyphAt(lensX, lensY) else -1
        if (focus >= 0 && selection) {
            val g = glyphs[focus]
            val bx1 = g.box.x1 + g.ox - 4f
            val by1 = g.box.y1 + g.oy - 4f
            val bx2 = g.box.x2 + g.ox + 4f
            val by2 = g.box.y2 + g.oy + 4f
            if (frameIndex < 0 || frameAlpha < 0.02f) {
                frameX1 = bx1; frameY1 = by1; frameX2 = bx2; frameY2 = by2
            }
            val glide = if (focus == dragging) 0.02f else 0.08f
            frameX1 = approach(frameX1, bx1, dt, glide)
            frameY1 = approach(frameY1, by1, dt, glide)
            frameX2 = approach(frameX2, bx2, dt, glide)
            frameY2 = approach(frameY2, by2, dt, glide)
            frameIndex = focus
        }
        frameAlpha = approach(frameAlpha, if (focus >= 0 && selection) 1f else 0f, dt, 0.10f)

        for (i in glyphs.indices) {
            val g = glyphs[i]
            val target = if (i == focus && i != dragging) 1f else 0f
            g.outline = approach(g.outline, target, dt, 0.09f)
            if (abs(g.outline - target) > 0.002f) moving = true else g.outline = target
        }

        guideAlpha = approach(guideAlpha, if (guides && focus >= 0) 1f else 0f, dt, 0.14f)

        invalidate()

        val settling = moving || kicks.isNotEmpty() ||
            (guideAlpha > 0.005f && guideAlpha < 0.995f) ||
            (frameAlpha > 0.01f && frameAlpha < 0.99f)
        if ((active || settling) && hostVisible) wake()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val wl = word ?: ensureLayout()
        canvas.save()
        canvas.scale(dpr, dpr)

        // Ghost dashed home outlines while a letter is pulled away
        for (g in glyphs) {
            val moved = hypot(g.ox, g.oy)
            if (moved > 1f) {
                blitSprite(canvas, g.dashes, 0f, 0f, min(1f, moved / 24f) * 0.55f)
            }
        }

        // Optional typographic metric guides
        if (guideAlpha > 0.005f) {
            drawMetricLines(canvas, wl, guideAlpha * 0.55f)
        }

        // Glyphs: smooth crossfade between solid fill and dashed outline
        for (g in glyphs) {
            if (g.outline < 0.999f) {
                blitSprite(canvas, g.fill, g.ox, g.oy, 1f - g.outline)
            }
            if (g.outline > 0.001f) {
                blitSprite(canvas, g.dashes, g.ox, g.oy, g.outline)
            }
        }

        // CAD selection frame, corner handles, glitch specks, orbiting trails & micro-label
        drawSelectionFrame(canvas)

        canvas.restore()
    }

    private fun blitSprite(canvas: Canvas, sprite: Sprite, dx: Float, dy: Float, alpha: Float) {
        if (alpha <= 0.001f || sprite.bmp.isRecycled) return
        bmpPaint.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        val l = sprite.left + dx
        val t = sprite.top + dy
        dstRect.set(l, t, l + sprite.bmp.width / dpr, t + sprite.bmp.height / dpr)
        canvas.drawBitmap(sprite.bmp, null, dstRect, bmpPaint)
    }

    private fun drawMetricLines(canvas: Canvas, wl: WordLayout, alpha: Float) {
        val pad = max(8f, wl.size * 0.12f)
        val x1 = wl.left - pad
        val x2 = wl.right + pad
        strokePaint.color = accentColor
        fillPaint.color = accentColor
        for (y in wl.lineYs) {
            strokePaint.alpha = (alpha * 0.4f * 255f).roundToInt()
            canvas.drawLine(x1, y, x2, y, strokePaint)
            fillPaint.alpha = (alpha * 0.9f * 255f).roundToInt()
            canvas.drawRect(x1 - 1f, y - 1f, x1 + 2f, y + 2f, fillPaint)
            canvas.drawRect(x2 - 1f, y - 1f, x2 + 2f, y + 2f, fillPaint)
        }
    }

    private fun perimeterPoint(distance: Float, w: Float, h: Float, out: FloatArray) {
        val perim = 2f * (w + h)
        var d = ((distance % perim) + perim) % perim
        when {
            d < w -> { out[0] = frameX1 + d; out[1] = frameY1; out[2] = 0f; out[3] = -1f }
            d < w + h -> { d -= w; out[0] = frameX2; out[1] = frameY1 + d; out[2] = 1f; out[3] = 0f }
            d < 2f * w + h -> { d -= w + h; out[0] = frameX2 - d; out[1] = frameY2; out[2] = 0f; out[3] = 1f }
            else -> { d -= 2f * w + h; out[0] = frameX1; out[1] = frameY2 - d; out[2] = -1f; out[3] = 0f }
        }
    }

    private val perimOut = FloatArray(4)

    private fun drawSelectionFrame(canvas: Canvas) {
        val g = glyphs.getOrNull(frameIndex) ?: return
        if (frameAlpha < 0.01f) return
        val a = frameAlpha
        val x1 = frameX1
        val y1 = frameY1
        val x2 = frameX2
        val y2 = frameY2

        fillPaint.color = accentColor
        strokePaint.color = accentColor
        tetherPaint.color = accentColor

        val moved = hypot(g.ox, g.oy)
        if (moved > 1f) {
            val hx = (g.box.x1 + g.box.x2) * 0.5f
            val hy = (g.box.y1 + g.box.y2) * 0.5f
            tetherPaint.alpha = (0.45f * a * 255f).roundToInt()
            canvas.drawLine(hx, hy, hx + g.ox, hy + g.oy, tetherPaint)
            fillPaint.alpha = (0.70f * a * 255f).roundToInt()
            canvas.drawRect(hx - 1.5f, hy - 1.5f, hx + 1.5f, hy + 1.5f, fillPaint)
        }

        // Bounding box outline
        strokePaint.alpha = (0.55f * a * 255f).roundToInt()
        canvas.drawRect(x1, y1, x2, y2, strokePaint)

        // 4 corner anchor handles
        fillPaint.alpha = (0.95f * a * 255f).roundToInt()
        val hs = 1.8f
        canvas.drawRect(x1 - hs, y1 - hs, x1 + hs, y1 + hs, fillPaint)
        canvas.drawRect(x2 - hs, y1 - hs, x2 + hs, y1 + hs, fillPaint)
        canvas.drawRect(x2 - hs, y2 - hs, x2 + hs, y2 + hs, fillPaint)
        canvas.drawRect(x1 - hs, y2 - hs, x1 + hs, y2 + hs, fillPaint)

        // Perimeter glitch specks + 2 orbiting scanner trails
        val w = x2 - x1
        val h = y2 - y1
        if (specks > 0 && w >= 2f && h >= 2f) {
            val perimeter = 2f * (w + h)
            val seed = frameIndex + 1
            val grid = 2.5f
            for (k in 0 until specks) {
                val period = 0.5f + noise(seed, k, 11) * 1.2f
                val t = pulse / period + noise(seed, k, 17)
                val cycle = floor(t).toInt()
                val life = t - cycle
                if (life > 0.7f) continue
                perimeterPoint(noise(seed, k, cycle) * perimeter, w, h, perimOut)
                val px = perimOut[0]; val py = perimOut[1]; val nx = perimOut[2]; val ny = perimOut[3]
                val pick = noise(seed, k, cycle, 2)
                val size = when {
                    pick < 0.46f -> 1.5f
                    pick < 0.70f -> 2.2f
                    pick < 0.84f -> 3.4f
                    pick < 0.94f -> 5.0f
                    else -> 6.5f
                }
                val large = size >= 5f
                val outDist = (if (large) 5.5f else 2.5f) + floor(noise(seed, k, cycle, 1) * 4f) * grid
                val sx = x1 + round((px + nx * outDist - x1) / grid) * grid
                val sy = y1 + round((py + ny * outDist - y1) / grid) * grid
                val tone = noise(seed, k, cycle, 3)
                val blink = if (life < 0.06f || (life > 0.32f && life < 0.36f)) 0.35f else 1f
                val spAlpha = a * (if (large) 0.30f + 0.40f * tone else 0.30f + 0.58f * tone) * blink
                val half = size * 0.5f
                if (tone < 0.26f || (large && tone < 0.78f)) {
                    strokePaint.alpha = (spAlpha * 255f).roundToInt()
                    canvas.drawRect(sx - half, sy - half, sx + half, sy + half, strokePaint)
                    if (large && tone > 0.5f) {
                        fillPaint.alpha = (spAlpha * 255f).roundToInt()
                        canvas.drawRect(sx - 0.8f, sy - 0.8f, sx + 0.8f, sy + 0.8f, fillPaint)
                    }
                } else {
                    fillPaint.alpha = (spAlpha * 255f).roundToInt()
                    canvas.drawRect(sx - half, sy - half, sx + half, sy + half, fillPaint)
                }
            }

            val trailAlphas = floatArrayOf(0.95f, 0.55f, 0.32f, 0.16f)
            for (j in 0..1) {
                val head = (pulse * 0.42f * speed + j * 0.5f) * perimeter
                for (i in 0..3) {
                    perimeterPoint(head - i * 4.5f, w, h, perimOut)
                    val s = if (i == 0) 2.2f else 1.5f
                    fillPaint.alpha = (a * trailAlphas[i] * 255f).roundToInt()
                    canvas.drawRect(perimOut[0] - s * 0.5f, perimOut[1] - s * 0.5f, perimOut[0] + s * 0.5f, perimOut[1] + s * 0.5f, fillPaint)
                }
            }
        }

        // Monospace CAD micro-label above box
        if (labels) {
            labelPaint.color = accentColor
            labelPaint.alpha = (0.72f * a * 255f).roundToInt()
            val lbl = if (moved > 1f) {
                "${signed(g.ox.roundToInt())}, ${signed((-g.oy).roundToInt())}"
            } else {
                "${g.char} ${(g.box.x2 - g.box.x1).roundToInt()}×${(g.box.y2 - g.box.y1).roundToInt()}"
            }
            canvas.drawText(lbl, x1, max(9f, y1 - 4f), labelPaint)
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val x = ev.x / dpr
        val y = ev.y / dpr
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sweepLeft = sweepSeconds
                pointerX = x; pointerY = y; pointerInside = true
                val idx = glyphAt(x, y)
                pressX = x; pressY = y; pressTimeMs = SystemClock.uptimeMillis(); pressIndex = idx
                if (draggable && idx >= 0) {
                    dragging = idx
                    grabX = x - glyphs[idx].ox
                    grabY = y - glyphs[idx].oy
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                wake()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                pointerX = x; pointerY = y; pointerInside = true
                wake()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val wasClick = ev.actionMasked == MotionEvent.ACTION_UP &&
                    pressIndex >= 0 && clickKick &&
                    (SystemClock.uptimeMillis() - pressTimeMs) < 450L &&
                    hypot(x - pressX, y - pressY) < 8f
                dragging = -1
                pointerInside = false
                if (wasClick) kick(pressIndex)
                pressIndex = -1
                wake()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    companion object {
        private const val SPRING = 320f
        private const val KICK_DECAY = 0.62f

        private fun approach(current: Float, target: Float, dt: Float, seconds: Float): Float =
            current + (target - current) * (1f - exp((-dt / seconds).toDouble()).toFloat())

        private fun noise(vararg values: Int): Float {
            var h = 0x811c9dc5.toInt()
            for (v in values) {
                h = (h xor v) * 16777619
                h = h xor (h ushr 13)
                h *= 0x5bd1e995
                h = h xor (h ushr 15)
            }
            return (h.toLong() and 0xffffffffL) / 4294967296f
        }

        private fun signed(v: Int): String = when {
            v > 0 -> "+$v"
            v < 0 -> "−${-v}"
            else -> "0"
        }
    }
}
