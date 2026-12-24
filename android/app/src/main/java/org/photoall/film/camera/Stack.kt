package org.photoall.film.camera

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A handful of the phone's own frames (YUV, its noise reduction on) of one shot stacked into
 * one: each aligned to the first by a whole-frame shift (coarse to fine, to a fraction of a
 * pixel), then averaged where it agrees with the first; where something moved it counts less,
 * down to nothing (no ghosts). Measured on the S23 Ultra's 3× lens (2026-12-08): eight frames
 * halved the brightness noise of one, and its colour stayed clean — the phone's JPEG for an app
 * smears the brightness and leaves blotches of colour instead.
 *
 * Frames come one at a time ([add]), so only the first, the running sums and the frame being
 * added are held. All frames the same size. Engine thread.
 */
class Stack(first: Bitmap) {
    private val w = first.width
    private val h = first.height
    private val ref = IntArray(w * h).also { first.getPixels(it, 0, w, 0, 0, w, h) }
    private val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
    private val refLuma = luma(ref)
    private val refLow = low(ref)
    private val lw = w / 4
    private val lh = h / 4
    /** Weighted sums of the frames after the first, r g b interleaved, and their weights. */
    private val acc = FloatArray(w * h * 3)
    private val wsum = FloatArray(w * h)
    private var frames = 1
    private val notes = mutableListOf<String>()

    init { first.recycle() }

    val count get() = frames

    /** One more frame of the shot: aligned, weighed, added; [frame] is recycled. */
    fun add(frame: Bitmap) {
        val t0 = System.nanoTime()
        if (frame.width != w || frame.height != h) { frame.recycle(); notes += "尺寸不符，跳过"; return }
        val px = IntArray(w * h).also { frame.getPixels(it, 0, w, 0, 0, w, h) }
        frame.recycle()
        val lo = low(px)
        val t1 = System.nanoTime()
        // the shift, coarse to fine: a sixteenth, a quarter, then the frame itself
        val r16 = shrink(refLow, lw, lh); val f16 = shrink(lo, lw, lh)
        val w16 = lw / 4; val h16 = lh / 4
        var (bx, by) = search(r16, f16, w16, h16, 0, 0, 5, 1)
        var q = search(refLow, lo, lw, lh, bx * 4, by * 4, 2, 3); bx = q.first; by = q.second
        val full = fullSearch(px, bx * 4, by * 4)
        val dx = full[0]; val dy = full[1]
        val t2 = System.nanoTime()
        // where it agrees with the first: compared at a quarter, smoothed, against the noise
        val diff = FloatArray(lw * lh)
        each(lh) { y ->
            for (x in 0 until lw) diff[y * lw + x] = abs(sample(lo, lw, lh, x + dx / 4f, y + dy / 4f) - refLow[y * lw + x])
        }
        val smooth = FloatArray(lw * lh)
        each(lh) { y ->
            for (x in 0 until lw) {
                var t = 0f; var n = 0
                for (v in max(0, y - 1)..min(lh - 1, y + 1)) for (u in max(0, x - 1)..min(lw - 1, x + 1)) { t += diff[v * lw + u]; n++ }
                smooth[y * lw + x] = t / n
            }
        }
        val hist = IntArray(1024)
        for (v in smooth) hist[(v * 8).toInt().coerceIn(0, 1023)]++
        var below = 0; var med = 0
        while (med < 1023 && below + hist[med] < smooth.size / 2) { below += hist[med]; med++ }
        val noise = max(med / 8f * 1.4826f, 0.6f)
        val sigma = 2.5f * noise + 1.5f
        val weight = FloatArray(lw * lh)
        each(lh) { y -> for (i in y * lw until (y + 1) * lw) { val d = smooth[i] / sigma; weight[i] = exp(-d * d) } }
        val kept = weight.average()
        val t3 = System.nanoTime()
        // the frame shifted onto the first (bilinear), weighed, added
        val ix = floor(dx).toInt(); val iy = floor(dy).toInt()
        val fx = dx - ix; val fy = dy - iy
        parallel { y0, y1 ->
            for (y in y0 until y1) {
                val sy = (y + iy).coerceIn(0, h - 1); val sy1 = (y + iy + 1).coerceIn(0, h - 1)
                val wy = y / 4f - 0.375f
                for (x in 0 until w) {
                    val sx = (x + ix).coerceIn(0, w - 1); val sx1 = (x + ix + 1).coerceIn(0, w - 1)
                    val a = px[sy * w + sx]; val b = px[sy * w + sx1]; val c = px[sy1 * w + sx]; val d = px[sy1 * w + sx1]
                    val k = sample(weight, lw, lh, x / 4f - 0.375f, wy)
                    if (k < 0.02f) continue
                    val i = y * w + x
                    for (ch in 0 until 3) {
                        val sh = 16 - 8 * ch
                        val top = ((a shr sh) and 255) + (((b shr sh) and 255) - ((a shr sh) and 255)) * fx
                        val bot = ((c shr sh) and 255) + (((d shr sh) and 255) - ((c shr sh) and 255)) * fx
                        acc[i * 3 + ch] += k * (top + (bot - top) * fy)
                    }
                    wsum[i] += k
                }
            }
        }
        frames++
        notes += "%+.1f,%+.1f px 取 %.0f%% %.0f ms [%.0f %.0f %.0f %.0f]".format(Locale.US, dx, dy, kept * 100, (System.nanoTime() - t0) / 1e6,
            (t1 - t0) / 1e6, (t2 - t1) / 1e6, (t3 - t2) / 1e6, (System.nanoTime() - t3) / 1e6)
    }

    /** The stacked picture, and a line on how each frame went. */
    fun result(): Pair<Bitmap, String> {
        val out = IntArray(w * h)
        parallel { y0, y1 ->
            for (i in y0 * w until y1 * w) {
                val p = ref[i]; val n = 1f + wsum[i]
                var o = p and 0xff000000.toInt()
                for (ch in 0 until 3) {
                    val sh = 16 - 8 * ch
                    val v = ((((p shr sh) and 255) + acc[i * 3 + ch]) / n + 0.5f).toInt().coerceIn(0, 255)
                    o = o or (v shl sh)
                }
                out[i] = o
            }
        }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        b.setPixels(out, 0, w, 0, 0, w, h)
        return b to "${frames} 帧（${notes.joinToString("；")}）"
    }

    // ---- helpers -------------------------------------------------------------------------

    private fun parallel(rows: (Int, Int) -> Unit) {
        val step = (h + threads - 1) / threads
        val latch = java.util.concurrent.CountDownLatch(threads)
        for (t in 0 until threads) {
            val y0 = t * step; val y1 = min(h, y0 + step)
            pool.execute {
                try { if (y0 < y1) rows(y0, y1) } finally { latch.countDown() }
            }
        }
        latch.await()
    }

    /** Luma at a quarter size (4×4 boxes), 0..255. */
    private fun low(px: IntArray): FloatArray {
        val lw = w / 4; val lh = h / 4
        val out = FloatArray(lw * lh)
        each(lh) { y -> for (x in 0 until lw) {
            var s = 0
            for (v in 0 until 4) {
                val row = (y * 4 + v) * w + x * 4
                for (u in 0 until 4) {
                    val p = px[row + u]
                    s += (((p shr 16) and 255) * 54 + ((p shr 8) and 255) * 183 + (p and 255) * 19) shr 8
                }
            }
            out[y * lw + x] = s / 16f
        } }
        return out
    }

    private fun shrink(a: FloatArray, aw: Int, ah: Int): FloatArray {
        val sw = aw / 4; val sh = ah / 4
        return FloatArray(sw * sh) { i ->
            val x = i % sw; val y = i / sw
            var s = 0f
            for (v in 0 until 4) for (u in 0 until 4) s += a[(y * 4 + v) * aw + x * 4 + u]
            s / 16f
        }
    }

    /** The whole shift of [f] onto [r] (aw × ah) within [cx]±[range], [cy]±[range]: least mean difference. */
    private fun search(r: FloatArray, f: FloatArray, aw: Int, ah: Int, cx: Int, cy: Int, range: Int, step: Int): Pair<Int, Int> {
        val side = 2 * range + 1
        val cost = FloatArray(side * side) { Float.MAX_VALUE }
        val m = range + abs(cx) + abs(cy) + 1
        each(side * side) { k ->
            val ox = cx - range + k % side; val oy = cy - range + k / side
            var s = 0f; var n = 0
            var y = m
            while (y < ah - m) {
                val fy = y + oy
                if (fy in 0 until ah) {
                    var x = m
                    while (x < aw - m) {
                        val fx = x + ox
                        if (fx in 0 until aw) { s += abs(r[y * aw + x] - f[fy * aw + fx]); n++ }
                        x += step
                    }
                }
                y += step
            }
            if (n > 0) cost[k] = s / n
        }
        var best = 0
        for (k in cost.indices) if (cost[k] < cost[best]) best = k
        return (cx - range + best % side) to (cy - range + best / side)
    }

    /** [n] jobs over the threads. */
    private fun each(n: Int, job: (Int) -> Unit) {
        if (n <= 0) return
        val workers = min(threads, n)
        val next = java.util.concurrent.atomic.AtomicInteger()
        val latch = java.util.concurrent.CountDownLatch(workers)
        repeat(workers) {
            pool.execute {
                try {
                    while (true) {
                        val k = next.getAndIncrement()
                        if (k >= n) break
                        job(k)
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
    }

    /** Luma, 0..255, a byte a pixel. */
    private fun luma(px: IntArray): ByteArray {
        val out = ByteArray(px.size)
        parallel { y0, y1 ->
            for (i in y0 * w until y1 * w) {
                val p = px[i]
                out[i] = ((((p shr 16) and 255) * 54 + ((p shr 8) and 255) * 183 + (p and 255) * 19) shr 8).toByte()
            }
        }
        return out
    }

    /** At the frame's own size: ±2 px round ([cx], [cy]), then a parabola through the best for a fraction. */
    private fun fullSearch(px: IntArray, cx: Int, cy: Int): FloatArray {
        val r = 2
        val side = 2 * r + 1
        val costs = FloatArray(side * side)
        val m = 8 + abs(cx) + abs(cy) + r
        each(side * side) { k ->
            val ox = k % side - r; val oy = k / side - r
            var s = 0L; var n = 0
            var y = max(m, h / 10)
            while (y < min(h - m, h - h / 10)) {
                val ro = y * w; val fo = (y + cy + oy) * w + cx + ox
                var x = max(m, w / 10)
                while (x < min(w - m, w - w / 10)) {
                    val p = px[fo + x]
                    val l = (((p shr 16) and 255) * 54 + ((p shr 8) and 255) * 183 + (p and 255) * 19) shr 8
                    s += abs((refLuma[ro + x].toInt() and 255) - l); n++
                    x += 6
                }
                y += 6
            }
            costs[k] = if (n > 0) s.toFloat() / n else Float.MAX_VALUE
        }
        val cost = Array(side) { i -> FloatArray(side) { j -> costs[i * side + j] } }
        var bi = r; var bj = r
        for (i in 0..2 * r) for (j in 0..2 * r) if (cost[i][j] < cost[bi][bj]) { bi = i; bj = j }
        fun para(a: Float, b: Float, c: Float): Float { val d = a - 2 * b + c; return if (d > 1e-4f) (0.5f * (a - c) / d).coerceIn(-0.5f, 0.5f) else 0f }
        val sx = if (bj in 1 until 2 * r) para(cost[bi][bj - 1], cost[bi][bj], cost[bi][bj + 1]) else 0f
        val sy = if (bi in 1 until 2 * r) para(cost[bi - 1][bj], cost[bi][bj], cost[bi + 1][bj]) else 0f
        return floatArrayOf(cx + bj - r + sx, cy + bi - r + sy)
    }

    private fun sample(a: FloatArray, aw: Int, ah: Int, x: Float, y: Float): Float {
        val xc = x.coerceIn(0f, aw - 1f); val yc = y.coerceIn(0f, ah - 1f)
        val x0 = xc.toInt(); val y0 = yc.toInt()
        val x1 = min(x0 + 1, aw - 1); val y1 = min(y0 + 1, ah - 1)
        val tx = xc - x0; val ty = yc - y0
        val top = a[y0 * aw + x0] + (a[y0 * aw + x1] - a[y0 * aw + x0]) * tx
        val bot = a[y1 * aw + x0] + (a[y1 * aw + x1] - a[y1 * aw + x0]) * tx
        return top + (bot - top) * ty
    }

    private companion object {
        private val pool = java.util.concurrent.Executors.newFixedThreadPool(
            Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        ) { r -> Thread(r, "film-stack").apply { isDaemon = true } }
    }
}
