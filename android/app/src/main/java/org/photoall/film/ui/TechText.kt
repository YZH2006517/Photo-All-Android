package org.photoall.film.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A word drawn as a type specimen that moves: a port, to a native View, of React Bits'
 * `TechText` (its "metrics" intro, letter reveal, selection frame with specks, and the spring
 * kick). Guide lines for baseline, x-height, cap height and descender grow across; each letter
 * comes in as a dashed outline that fills band by band; then a lens sweeps the word, a frame with
 * corner squares and blinking specks rides the letter under it, which turns to its dashed
 * outline. [kick] throws a wave of jumps out from one letter.
 */
class TechText(context: Context) : View(context) {
    private val d = resources.displayMetrics.density

    var text = "Photo All"; set(v) { field = v; layoutKey = "" ; invalidate() }
    var ink = 0xff0b0b0c.toInt()
    var accent = 0xff0b0b0c.toInt()
    var typeface: Typeface = Typeface.create(Typeface.DEFAULT, 700, false)
    /** Largest type size, px; shrunk to fit. */
    var fontSize = 64f * d
    var letterSpacing = -0.05f
    var strokeWidth = 1.2f * d
    var dash = floatArrayOf(4f * d, 2f * d)
    var labels = true
    var bounce = 0.4f
    var speed = 1f

    private class Glyph(val ch: String, val x: Float, val box: RectF, val path: Path) {
        var ox = 0f; var oy = 0f; var vx = 0f; var vy = 0f
        var outline = 0f
    }
    private class Line(val y: Float, val label: String)
    private class Band(val y0: Float, val y1: Float, val up: Boolean, val order: Int)

    private val textP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val dotP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val tmp = Rect()

    private var layoutKey = ""
    private var glyphs = emptyList<Glyph>()
    private var lines = emptyList<Line>()
    private var bands = emptyList<Band>()
    private var size = 0f
    private var left = 0f; private var right = 0f; private var top = 0f; private var bottom = 0f

    // modes
    private var introT = -1f          // seconds into the intro, -1 none
    private var introDur = 1.6f
    private var sweeping = false
    private var clock = 0f
    private var pulse = 0f
    private var lensX = 0f; private var lensY = 0f; private var placed = false
    private var guideAlpha = 0f
    private val kicks = mutableListOf<FloatArray>() // index, at, velocity
    private val frame = RectF(); private var frameAlpha = 0f; private var frameIndex = -1
    private var last = 0L
    private var running = false
    /** Hidden before the intro starts. */
    private var shownAtAll = false

    /** Plays the "metrics" intro: lines grow, letters outline then fill. Then the lens sweeps. */
    fun playIntro(seconds: Float = 1.6f, sweepAfter: Boolean = true) {
        introDur = seconds; introT = 0f; sweeping = sweepAfter; shownAtAll = true; wake()
    }

    /** The word, plain and still (no intro). */
    fun showStill() { introT = -1f; shownAtAll = true; wake() }

    /** The lens sweeps the word on its own (or stops). */
    fun sweep(on: Boolean, faster: Float = 1f) { sweeping = on; speed = faster; wake() }

    /** A jump at one letter that runs out to the others. */
    fun kick(index: Int = glyphs.size / 2) {
        if (glyphs.isEmpty()) return
        val strength = size * 11f
        kicks += floatArrayOf(index.toFloat(), pulse, strength)
        for (k in 1 until glyphs.size) {
            val v = strength * 0.62f.pow(k)
            if (v < 30f) break
            for (j in intArrayOf(index - k, index + k)) if (j in glyphs.indices) kicks += floatArrayOf(j.toFloat(), pulse + k * 0.055f, v)
        }
        wake()
    }

    private fun wake() {
        if (!running) { running = true; last = 0L }
        postInvalidateOnAnimation()
    }

    private fun approach(c: Float, t: Float, dt: Float, s: Float) = c + (t - c) * (1f - exp(-dt / s))
    private fun smooth(e0: Float, e1: Float, v: Float): Float { val t = ((v - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    private fun noise(vararg vs: Int): Float {
        var h = -2128831035
        for (v in vs) { h = (h xor v) * 16777619; h = h xor (h ushr 13); h *= 0x5bd1e995; h = h xor (h ushr 15) }
        return (h.toLong() and 0xffffffffL) / 4294967296f
    }

    private fun ensureLayout() {
        val key = "$text|$width|$height|$fontSize"
        if (key == layoutKey || width == 0) return
        layoutKey = key
        textP.typeface = typeface; textP.letterSpacing = letterSpacing
        textP.textSize = fontSize
        textP.getTextBounds(text, 0, text.length, tmp)
        val fit = min(1f, min(width * 0.9f / max(1, tmp.width()), height * 0.6f / max(1, tmp.height())))
        size = fontSize * fit
        textP.textSize = size
        textP.getTextBounds(text, 0, text.length, tmp)
        val inkW = tmp.width().toFloat(); val inkH = tmp.height().toFloat()
        val x0 = (width - inkW) / 2f - tmp.left
        val baseline = (height - inkH) / 2f - tmp.top
        fun topOf(s: String): Float { textP.getTextBounds(s, 0, 1, tmp); return baseline + tmp.top }
        val xH = topOf("x"); val capH = topOf("H")
        textP.getTextBounds("p", 0, 1, tmp); val desc = baseline + tmp.bottom
        textP.getTextBounds(text, 0, text.length, tmp)
        top = baseline + tmp.top; bottom = baseline + tmp.bottom
        left = x0 + tmp.left; right = x0 + tmp.right
        lines = listOf(Line(baseline, "baseline"), Line(xH, "x-height"), Line(capH, "cap height"), Line(desc, "descender"))
        val inkTop = min(top, capH) - 2; val inkBottom = max(bottom, baseline) + 2
        bands = listOf(Band(xH, baseline, true, 0), Band(capH, xH, true, 1), Band(inkTop, capH, true, 2), Band(baseline, inkBottom, false, 1))
            .filter { it.y1 - it.y0 > 0.5f }
        val out = mutableListOf<Glyph>()
        for (i in text.indices) {
            val ch = text.substring(i, i + 1)
            if (ch.isBlank()) continue
            val gx = x0 + textP.measureText(text, 0, i + 1) - textP.measureText(ch)
            val p = Path(); textP.getTextPath(ch, 0, 1, gx, baseline, p)
            val b = RectF(); p.computeBounds(b, true)
            out += Glyph(ch, gx, b, p)
        }
        glyphs = out
    }

    override fun onDraw(canvas: Canvas) {
        ensureLayout()
        if (!shownAtAll || glyphs.isEmpty()) { running = false; return }
        val now = System.nanoTime()
        val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
        last = now
        pulse += dt

        val introducing = introT >= 0f
        var progress = 1f
        if (introducing) {
            introT += dt
            progress = ((introT - 0.15f) / introDur).coerceIn(0f, 1f)
            if (progress >= 1f) introT = -1f
        }
        val intro = introT >= 0f
        val active = !intro && sweeping
        if (active) clock += dt * speed
        val tx = left + (right - left) * (0.5f - 0.5f * cos(clock * 0.45f * 2.2f))
        val ty = top + (bottom - top) * (0.45f + 0.1f * sin(clock * 0.8f))
        if (active && !placed) { lensX = tx; lensY = ty }
        if (active) { lensX = approach(lensX, tx, dt, 0.12f); lensY = approach(lensY, ty, dt, 0.12f) }
        placed = active

        // kicks and springs
        val it = kicks.iterator()
        while (it.hasNext()) { val k = it.next(); if (k[1] > pulse) continue; glyphs.getOrNull(k[0].toInt())?.let { g -> g.vy -= k[2] }; it.remove() }
        val spring = 320f
        val damping = 2f * kotlin.math.sqrt(spring) * (1f - bounce.coerceIn(0f, 1f) * 0.96f)
        var moving = false
        for (g in glyphs) {
            if (kotlin.math.abs(g.ox) < 0.05f && kotlin.math.abs(g.oy) < 0.05f && hypot(g.vx, g.vy) < 0.5f) { g.ox = 0f; g.oy = 0f; g.vx = 0f; g.vy = 0f; continue }
            g.vx += (-spring * g.ox - damping * g.vx) * dt; g.vy += (-spring * g.oy - damping * g.vy) * dt
            g.ox += g.vx * dt; g.oy += g.vy * dt; moving = true
        }

        // focus: the letter under the lens
        var focus = -1
        if (active) {
            var best = Float.MAX_VALUE
            glyphs.forEachIndexed { i, g ->
                val dd = if (lensX < g.box.left) g.box.left - lensX else if (lensX > g.box.right) lensX - g.box.right else 0f
                if (dd < best) { best = dd; focus = i }
            }
        }
        if (focus >= 0) {
            val g = glyphs[focus]; val pad = 4f * d
            val bx1 = g.box.left + g.ox - pad; val by1 = g.box.top + g.oy - pad
            val bx2 = g.box.right + g.ox + pad; val by2 = g.box.bottom + g.oy + pad
            if (frameIndex < 0 || frameAlpha < 0.02f) frame.set(bx1, by1, bx2, by2)
            frame.set(approach(frame.left, bx1, dt, 0.08f), approach(frame.top, by1, dt, 0.08f),
                approach(frame.right, bx2, dt, 0.08f), approach(frame.bottom, by2, dt, 0.08f))
            frameIndex = focus
        }
        frameAlpha = approach(frameAlpha, if (focus >= 0) 1f else 0f, dt, 0.1f)
        glyphs.forEachIndexed { i, g ->
            val target = if (i == focus) 1f else 0f
            g.outline = approach(g.outline, target, dt, 0.09f)
            if (kotlin.math.abs(g.outline - target) > 0.002f) moving = true else g.outline = target
        }
        guideAlpha = approach(guideAlpha, if (active) 1f else 0f, dt, 0.14f)

        fillP.color = ink
        dashP.color = ink; dashP.strokeWidth = strokeWidth * 2f; dashP.pathEffect = DashPathEffect(dash, 0f)

        if (intro) drawLines(canvas, 1f - smooth(0.84f, 1f, progress)) { k -> smooth(0.02f + 0.04f * k, 0.2f + 0.04f * k, progress) }
        else if (guideAlpha > 0.005f) drawLines(canvas, guideAlpha * 0.5f) { 1f }

        glyphs.forEachIndexed { i, g ->
            if (intro) {
                val lead = if (glyphs.size > 1) i / (glyphs.size - 1f) else 0f
                if (progress < 0.72f + 0.28f * lead) { drawFilling(canvas, g, lead, progress); return@forEachIndexed }
            }
            canvas.save(); canvas.translate(g.ox, g.oy)
            if (g.outline < 0.999f) { fillP.alpha = ((1f - g.outline) * 255).toInt(); canvas.drawPath(g.path, fillP) }
            if (g.outline > 0.001f) drawDashes(canvas, g, g.outline)
            canvas.restore()
            // a trail where a lifted letter sat
            val moved = hypot(g.ox, g.oy)
            if (moved > 1f) drawDashes(canvas, g, min(1f, moved / (24f * d)) * 0.55f)
        }
        fillP.alpha = 255
        drawFrame(canvas)

        val settling = moving || intro || kicks.isNotEmpty() || active || (frameAlpha > 0.01f && frameAlpha < 0.99f) ||
            (guideAlpha > 0.005f && guideAlpha < 0.995f)
        if (settling && isAttachedToWindow) postInvalidateOnAnimation() else running = false
    }

    private fun drawDashes(c: Canvas, g: Glyph, a: Float) {
        c.save()
        c.clipOutPath(g.path)
        dashP.alpha = (a * 255).toInt().coerceIn(0, 255)
        c.drawPath(g.path, dashP)
        c.restore()
    }

    private fun drawFilling(c: Canvas, g: Glyph, lead: Float, progress: Float) {
        val fill = ((progress - 0.24f - 0.28f * lead) / 0.48f).coerceIn(0f, 1f)
        val rects = mutableListOf<RectF>()
        for (b in bands) {
            val amt = smooth(0.3f * b.order, 0.3f * b.order + 0.4f, fill)
            if (amt <= 0f) continue
            val span = (b.y1 - b.y0) * amt
            val y0 = if (b.up) b.y1 - span else b.y0; val y1 = if (b.up) b.y1 else b.y0 + span
            if (y1 > y0) rects += RectF(g.box.left - 4 * d, y0, g.box.right + 4 * d, y1)
        }
        val outline = smooth(0.08f + 0.2f * lead, 0.22f + 0.2f * lead, progress)
        if (outline > 0.001f) {
            c.save(); for (r in rects) c.clipOutRect(r)
            drawDashes(c, g, outline)
            c.restore()
        }
        for (r in rects) { c.save(); c.clipRect(r); fillP.alpha = 255; c.drawPath(g.path, fillP); c.restore() }
    }

    private inline fun drawLines(c: Canvas, alpha: Float, growth: (Int) -> Float) {
        val pad = max(8f * d, size * 0.12f)
        val x1 = left - pad; val x2 = right + pad
        lineP.color = accent; dotP.color = accent; labelP.color = accent
        labelP.textSize = 7.5f * d
        val room = width - x2 > x1
        lines.forEachIndexed { k, l ->
            val grow = growth(k)
            if (grow <= 0.001f) return@forEachIndexed
            val end = x1 + (x2 - x1) * grow
            lineP.alpha = (alpha * 0.4f * 255).toInt()
            c.drawLine(x1, l.y, end, l.y, lineP)
            dotP.alpha = (alpha * 0.9f * 255).toInt()
            c.drawRect(x1 - 1.2f * d, l.y - 1.2f * d, x1 + 1.2f * d, l.y + 1.2f * d, dotP)
            c.drawRect(end - 1.2f * d, l.y - 1.2f * d, end + 1.2f * d, l.y + 1.2f * d, dotP)
            if (labels && room) {
                labelP.alpha = (alpha * 0.62f * smooth(0.7f, 1f, grow) * 255).toInt()
                labelP.textAlign = Paint.Align.LEFT
                c.drawText(l.label, x2 + 5f * d, l.y + labelP.textSize * 0.35f, labelP)
            }
        }
    }

    private fun perimeter(dist: Float, w: Float, h: Float): FloatArray {
        val p = 2 * (w + h)
        var q = ((dist % p) + p) % p
        if (q < w) return floatArrayOf(frame.left + q, frame.top, 0f, -1f); q -= w
        if (q < h) return floatArrayOf(frame.right, frame.top + q, 1f, 0f); q -= h
        if (q < w) return floatArrayOf(frame.right - q, frame.bottom, 0f, 1f); q -= w
        return floatArrayOf(frame.left, frame.bottom - q, -1f, 0f)
    }

    private fun drawFrame(c: Canvas) {
        val g = glyphs.getOrNull(frameIndex) ?: return
        if (frameAlpha < 0.01f) return
        val a = frameAlpha
        lineP.color = accent; dotP.color = accent
        lineP.alpha = (0.5f * a * 255).toInt()
        c.drawRect(frame, lineP)
        dotP.alpha = (0.95f * a * 255).toInt()
        val s = 2.2f * d
        for ((x, y) in listOf(frame.left to frame.top, frame.right to frame.top, frame.right to frame.bottom, frame.left to frame.bottom))
            c.drawRect(x - s, y - s, x + s, y + s, dotP)
        // specks
        val w = frame.width(); val h = frame.height()
        if (w > 2 && h > 2) {
            val per = 2 * (w + h); val seed = frameIndex + 1; val grid = 2f * d
            for (k in 0 until 15) {
                val period = 0.5f + noise(seed, k, 11) * 1.2f
                val t = pulse / period + noise(seed, k, 17)
                val cycle = kotlin.math.floor(t).toInt(); val life = t - cycle
                if (life > 0.7f) continue
                val pt = perimeter(noise(seed, k, cycle) * per, w, h)
                val pick = noise(seed, k, cycle, 2)
                val sz = (if (pick < 0.46f) 2f else if (pick < 0.7f) 3f else if (pick < 0.84f) 5f else 7f) * d * 0.6f
                val large = sz >= 4f * d
                val out = ((if (large) 6f else 3f) + (noise(seed, k, cycle, 1) * 5).toInt() * 2f) * d
                val x = frame.left + ((pt[0] + pt[2] * out - frame.left) / grid).roundToInt() * grid
                val y = frame.top + ((pt[1] + pt[3] * out - frame.top) / grid).roundToInt() * grid
                val tone = noise(seed, k, cycle, 3)
                val blink = if (life < 0.06f || (life > 0.32f && life < 0.36f)) 0.35f else 1f
                val al = a * (if (large) 0.3f + 0.4f * tone else 0.3f + 0.6f * tone) * blink
                if (tone < 0.26f || (large && tone < 0.78f)) { lineP.alpha = (al * 255).toInt(); c.drawRect(x - sz / 2, y - sz / 2, x + sz / 2, y + sz / 2, lineP) }
                else { dotP.alpha = (al * 255).toInt(); c.drawRect(x - sz / 2, y - sz / 2, x + sz / 2, y + sz / 2, dotP) }
            }
            for (j in 0 until 2) {
                val head = (pulse * 0.42f * speed + j * 0.5f) * per
                for (i in 0 until 4) {
                    val pt = perimeter(head - i * 4f * d, w, h)
                    val sz = (if (i == 0) 1.6f else 1.1f) * d
                    dotP.alpha = (a * floatArrayOf(0.95f, 0.55f, 0.32f, 0.16f)[i] * 255).toInt()
                    c.drawRect(pt[0] - sz, pt[1] - sz, pt[0] + sz, pt[1] + sz, dotP)
                }
            }
        }
        // the label above the frame
        if (labels) {
            labelP.color = accent; labelP.textSize = 7.5f * d; labelP.textAlign = Paint.Align.LEFT
            labelP.alpha = (0.62f * a * 255).toInt()
            val moved = hypot(g.ox, g.oy)
            val label = if (moved > 1f) "${(g.ox / d).roundToInt()}, ${(-g.oy / d).roundToInt()}"
            else "${g.ch}  ${(g.box.width() / d).roundToInt()} × ${(g.box.height() / d).roundToInt()}"
            c.drawText(label, frame.left, frame.top - 4f * d, labelP)
        }
    }

    @Suppress("unused") private val tau = (2 * PI).toFloat()
}
