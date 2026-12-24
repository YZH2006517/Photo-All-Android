package org.photoall.film.engine

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The engine's spatial finishing, on the CPU, for a picture already in sRGB (a lens's JPEG under
 * the distilled LUT, a photo in the editor): what a LUT cannot carry.
 *
 * - [diffuse]: a diffusion filter in front of the lens, the engine's own (film_engine.cpp
 *   diffuse(): the same four presets, the same near and far blurs as shares of the frame, the
 *   same mix), in linear light.
 * - [halation]: light through the film reflected off its base back into the red (then green)
 *   layer: a red-orange glow round the bright parts, its radius in microns on the frame.
 * - [grain]: film grain, finest in the shadows and the highlights, its size the engine's.
 * - [soften]: a phone's own sharpening taken back (its halos), as a scanner without one.
 * - [chroma]: a phone JPEG's colour noise (a dim scene, a high ISO) smoothed away before a film
 *   look's contrast and colour would make blotches of it; the brightness, the detail, untouched.
 *
 * All work on ARGB pixels in place ([Pixels]: a bitmap or an array), a row at a time, in rows
 * across the cores: no copy of a whole picture.
 */
object Finish {
    /** A picture's rows, read and written one at a time (from any thread, a row each). */
    interface Pixels {
        val w: Int
        val h: Int
        fun get(y: Int, row: IntArray)
        fun set(y: Int, row: IntArray)
    }

    class Of(private val px: IntArray, override val w: Int, override val h: Int) : Pixels {
        override fun get(y: Int, row: IntArray) = System.arraycopy(px, y * w, row, 0, w)
        override fun set(y: Int, row: IntArray) = System.arraycopy(row, 0, px, y * w, w)
    }

    class OfBitmap(private val b: android.graphics.Bitmap) : Pixels {
        override val w = b.width
        override val h = b.height
        override fun get(y: Int, row: IntArray) = synchronized(b) { b.getPixels(row, 0, w, 0, y, w, 1) }
        override fun set(y: Int, row: IntArray) = synchronized(b) { b.setPixels(row, 0, w, 0, y, w, 1) }
    }

    /** The engine's diffusion presets (index as its 「扩散滤镜」 choice; 0 none). */
    class Preset(val name: String, val threshold: Float, val nearFrac: Float, val farFrac: Float,
                 val nearW: Float, val loss: Float, val gain: Float, val warm: Float)

    val presets = arrayOf(
        null,
        Preset("柔焦（Pro-Mist）", 0f, 0.004f, 0.016f, 0.42f, 0.52f, 0.52f, 0f),
        Preset("黑柔（Black Pro-Mist）", 0f, 0.0025f, 0.009f, 0.55f, 0.32f, 0.32f, 0f),
        Preset("微光（Glimmerglass）", 0.9f, 0.003f, 0.012f, 0.75f, 0.04f, 0.6f, 0f),
        Preset("泛光（Cinebloom）", 0f, 0.003f, 0.016f, 0.2f, 0.5f, 0.5f, 0.35f),
    )

    private val toLin = FloatArray(256) { i -> (i / 255f).let { if (it <= 0.04045f) it / 12.92f else ((it + 0.055f) / 1.055f).pow(2.4f) } }
    private const val ENC = 4096
    private val toSrgb = IntArray(ENC + 1) { i ->
        val l = i / ENC.toFloat()
        ((if (l <= 0.0031308f) l * 12.92f else 1.055f * l.pow(1f / 2.4f) - 0.055f) * 255f + 0.5f).toInt().coerceIn(0, 255)
    }
    private fun enc(l: Float) = toSrgb[(l * ENC).toInt().coerceIn(0, ENC)]

    private fun rows(h: Int, job: (Int, Int) -> Unit) {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        if (threads == 1 || h < 64) { job(0, h); return }
        val per = (h + threads - 1) / threads
        (0 until threads).map { t ->
            Thread { val a = t * per; val b = min(h, a + per); if (a < b) job(a, b) }.also { it.start() }
        }.forEach { it.join() }
    }

    /**
     * The diffusion filter [kind] (1..4, as [presets]) at [amount] (0..1), its blurs [size] times
     * the preset's, [warm] added to its own (-1 cool .. +1 warm), over [px] ([w]×[h]).
     */
    fun diffuse(px: Pixels, kind: Int, amount: Float, size: Float = 1f, warm: Float = 0f) {
        val w = px.w; val h = px.h
        val p = presets.getOrNull(kind) ?: return
        if (amount <= 0f || w < 2 || h < 2) return
        val long = max(w, h)
        // the blurs on a smaller picture (they are wide: at least 0.25 % of the frame)
        val f = max(1, long / 640)
        val sw = (w + f - 1) / f; val sh = (h + f - 1) / f
        val r = FloatArray(sw * sh); val g = FloatArray(sw * sh); val b = FloatArray(sw * sh)
        // what spreads: all the light, or the highlights from a soft threshold (diffpick.comp)
        rows(sh) { y0, y1 ->
            val row = IntArray(w)
            val sr = FloatArray(sw); val sg = FloatArray(sw); val sb = FloatArray(sw); val cnt = IntArray(sw)
            for (sy in y0 until y1) {
                sr.fill(0f); sg.fill(0f); sb.fill(0f); cnt.fill(0)
                for (yy in sy * f until min(h, sy * f + f)) {
                    px.get(yy, row)
                    for (x in 0 until w) {
                        val c = row[x]; val sx = x / f
                        sr[sx] += toLin[(c shr 16) and 255]; sg[sx] += toLin[(c shr 8) and 255]; sb[sx] += toLin[c and 255]; cnt[sx]++
                    }
                }
                for (sx in 0 until sw) {
                val ar = sr[sx] / cnt[sx]; val ag = sg[sx] / cnt[sx]; val ab = sb[sx] / cnt[sx]
                var k = 1f
                if (p.threshold > 0f) {
                    val lum = 0.2627f * ar + 0.678f * ag + 0.0593f * ab
                    val lo = p.threshold / 2f; val hi = p.threshold * 2f
                    val t = ((lum - lo) / (hi - lo)).coerceIn(0f, 1f); k = t * t * (3 - 2 * t)
                }
                val i = sy * sw + sx
                r[i] = ar * k; g[i] = ag * k; b[i] = ab * k
                }
            }
        }
        val nearS = p.nearFrac * size * long / f
        val farS = p.farFrac * size * long / f
        val near = arrayOf(r.copyOf(), g.copyOf(), b.copyOf()).onEach { gauss(it, sw, sh, nearS) }
        val far = arrayOf(r, g, b).onEach { gauss(it, sw, sh, farS) }
        val wm = (p.warm + warm).coerceIn(-1f, 1f)
        val tint = floatArrayOf(1f + 0.18f * wm, 1f, 1f - 0.22f * wm)
        val keep = 1f - p.loss * amount
        val add = p.gain * amount
        // laid back over the scene (diffuse.comp)
        rows(h) { y0, y1 ->
            val row = IntArray(w)
            for (y in y0 until y1) {
                px.get(y, row)
                val fy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, (sh - 1).toFloat())
                val iy = min(fy.toInt(), sh - 2).coerceAtLeast(0); val ty = fy - iy
                val iy1 = min(iy + 1, sh - 1)
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                    val ix = min(fx.toInt(), sw - 2).coerceAtLeast(0); val tx = fx - ix
                    val ix1 = min(ix + 1, sw - 1)
                    val i00 = iy * sw + ix; val i10 = iy * sw + ix1; val i01 = iy1 * sw + ix; val i11 = iy1 * sw + ix1
                    val c = row[x]
                    var o = c and 0xff000000.toInt()
                    for (ch in 0 until 3) {
                        fun bl(a: FloatArray) = (a[i00] * (1 - tx) + a[i10] * tx) * (1 - ty) + (a[i01] * (1 - tx) + a[i11] * tx) * ty
                        val glow = (bl(far[ch]) * (1 - p.nearW) + bl(near[ch]) * p.nearW) * tint[ch]
                        val lin = toLin[(c shr (16 - 8 * ch)) and 255] * keep + glow * add
                        o = o or (enc(lin) shl (16 - 8 * ch))
                    }
                    row[x] = o
                }
                px.set(y, row)
            }
        }
    }

    /**
     * Halation at [amount] (the engine's 「光晕强度」, 1 usual): the bright parts (a soft knee from
     * mid-grey up, in linear light) spread [radiusUm] microns on a [frameMm] mm frame, [bounces]
     * times wider each bounce and [decay] as strong, red most (the layer nearest the base), green a
     * little, blue hardly; [rgb] the engine's per-channel strengths.
     */
    fun halation(px: Pixels, amount: Float, radiusUm: Float, frameMm: Float, bounces: Int, decay: Float, rgb: FloatArray) {
        val w = px.w; val h = px.h
        if (amount <= 0f || w < 2 || h < 2) return
        val long = max(w, h)
        val f = max(1, long / 1600)
        val sw = (w + f - 1) / f; val sh = (h + f - 1) / f
        val pick = FloatArray(sw * sh)
        rows(sh) { y0, y1 ->
            val row = IntArray(w)
            val acc = FloatArray(sw); val cnt = IntArray(sw)
            for (by in y0 until y1) {
                acc.fill(0f); cnt.fill(0)
                for (yy in by * f until min(h, by * f + f)) {
                    px.get(yy, row)
                    for (x in 0 until w) {
                        val c = row[x]
                        val l = 0.2126f * toLin[(c shr 16) and 255] + 0.7152f * toLin[(c shr 8) and 255] + 0.0722f * toLin[c and 255]
                        // what is bright enough to reach the base: a soft knee from 0.35 to 1
                        val t = ((l - 0.35f) / 0.65f).coerceIn(0f, 1f)
                        acc[x / f] += l * t * t; cnt[x / f]++
                    }
                }
                for (bx in 0 until sw) pick[by * sw + bx] = acc[bx] / cnt[bx]
            }
        }
        val umToPx = long / (frameMm.coerceAtLeast(1f) * 1000f) / f
        val glow = FloatArray(sw * sh)
        var weight = 0f
        var wk = 1f
        for (k in 0 until bounces.coerceIn(1, 6)) {
            val b = pick.copyOf()
            gauss(b, sw, sh, radiusUm * umToPx * sqrt(k + 1f))
            for (i in glow.indices) glow[i] += b[i] * wk
            weight += wk; wk *= decay.coerceIn(0f, 1f)
        }
        for (i in glow.indices) glow[i] /= weight
        // red most, a little green, hardly blue (the engine's match: 0.3 of the amount)
        val gain = 0.3f * amount * 1.6f
        val tint = floatArrayOf(1f * rgb[0], 0.32f * rgb[1], 0.06f * rgb[2])
        rows(h) { y0, y1 ->
            val row = IntArray(w)
            for (y in y0 until y1) {
                px.get(y, row)
                val fy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, (sh - 1).toFloat())
                val iy = min(fy.toInt(), max(0, sh - 2)); val ty = fy - iy
                val iy1 = min(iy + 1, sh - 1)
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                    val ix = min(fx.toInt(), max(0, sw - 2)); val tx = fx - ix
                    val ix1 = min(ix + 1, sw - 1)
                    val g = (glow[iy * sw + ix] * (1 - tx) + glow[iy * sw + ix1] * tx) * (1 - ty) +
                        (glow[iy1 * sw + ix] * (1 - tx) + glow[iy1 * sw + ix1] * tx) * ty
                    if (g <= 1e-5f) continue
                    val c = row[x]
                    var o = c and 0xff000000.toInt()
                    for (ch in 0 until 3) {
                        val lin = toLin[(c shr (16 - 8 * ch)) and 255] + g * gain * tint[ch]
                        o = o or (enc(lin) shl (16 - 8 * ch))
                    }
                    row[x] = o
                }
                px.set(y, row)
            }
        }
    }

    /**
     * Film grain at [amount] (the engine's 「颗粒强度」: 1 its full strength) and [size] (its
     * 「颗粒大小」, 0.5 usual), for a picture whose long edge is [w]/[h]'s; the same [seed], the
     * same grain.
     */
    fun grain(px: Pixels, amount: Float, size: Float, seed: Int = 1) {
        val w = px.w; val h = px.h
        if (amount <= 0f || w < 1 || h < 1) return
        val long = max(w, h)
        // a grain's cell: its size on a 2400 px frame, about 1.6 px at size 0.5, scaled to this one
        val cell = (3.2f * size.coerceIn(0.05f, 3f) * long / 2400f).coerceAtLeast(0.6f)
        val gw = ceil(w / cell).toInt() + 2; val gh = ceil(h / cell).toInt() + 2
        val noise = FloatArray(gw * gh)
        for (i in noise.indices) noise[i] = gaussianish(i * 0x9E3779B1.toInt() xor seed * 0x85EBCA6B.toInt())
        // fine grain over a whole picture reads finer when the cell is below a pixel: gentler
        val strength = 0.055f * amount * min(1f, sqrt(cell))
        rows(h) { y0, y1 ->
            val row = IntArray(w)
            for (y in y0 until y1) {
                px.get(y, row)
                val fy = y / cell; val iy = fy.toInt(); val ty = fy - iy
                for (x in 0 until w) {
                    val fx = x / cell; val ix = fx.toInt(); val tx = fx - ix
                    val i = iy * gw + ix
                    val n = (noise[i] * (1 - tx) + noise[i + 1] * tx) * (1 - ty) + (noise[i + gw] * (1 - tx) + noise[i + gw + 1] * tx) * ty
                    val c = row[x]
                    val cr = (c shr 16) and 255; val cg = (c shr 8) and 255; val cb = c and 255
                    val l = (0.299f * cr + 0.587f * cg + 0.114f * cb) / 255f
                    // strongest in the mid-tones, as on a print
                    val d = n * strength * 255f * (0.35f + 2.6f * l * (1 - l))
                    row[x] = (c and 0xff000000.toInt()) or
                        ((cr + d).toInt().coerceIn(0, 255) shl 16) or ((cg + d).toInt().coerceIn(0, 255) shl 8) or (cb + d).toInt().coerceIn(0, 255)
                }
                px.set(y, row)
            }
        }
    }

    /** A phone's sharpening halos taken back by [amount] (0..1): blended toward a one-pixel blur. */
    fun soften(px: Pixels, amount: Float) {
        val w = px.w; val h = px.h
        if (amount <= 0f || w < 3 || h < 3) return
        val k = amount.coerceIn(0f, 1f)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8).let { if (h < 64) 1 else it }
        val per = (h + threads - 1) / threads
        // the row under each band, as it was (the next band's thread rewrites it)
        val below = (0 until threads).map { t -> val y = min(h - 1, (t + 1) * per); IntArray(w).also { px.get(y, it) } }
        val above = (0 until threads).map { t -> val y = max(0, t * per - 1); IntArray(w).also { px.get(y, it) } }
        (0 until threads).map { t ->
            Thread {
                val y0 = t * per; val y1 = min(h, y0 + per)
                if (y0 >= y1) return@Thread
                var up = above[t].copyOf(); var mid = IntArray(w).also { px.get(y0, it) }; var down = IntArray(w)
                val out = IntArray(w)
                for (y in y0 until y1) {
                    when {
                        y + 1 >= h -> mid.copyInto(down)
                        y + 1 >= y1 -> below[t].copyInto(down)
                        else -> px.get(y + 1, down)
                    }
                    if (y == 0) mid.copyInto(up)
                    for (x in 0 until w) {
                        val xa = max(0, x - 1); val xc = min(w - 1, x + 1)
                        var o = mid[x] and 0xff000000.toInt()
                        var sh = 16
                        while (sh >= 0) {
                            fun v(r: IntArray, i: Int) = (r[i] shr sh) and 255
                            val blur = (v(up, xa) + 2 * v(up, x) + v(up, xc) + 2 * v(mid, xa) + 4 * v(mid, x) + 2 * v(mid, xc) +
                                v(down, xa) + 2 * v(down, x) + v(down, xc)) / 16f
                            val c = v(mid, x)
                            o = o or (((c + (blur - c) * k) + 0.5f).toInt().coerceIn(0, 255) shl sh)
                            sh -= 8
                        }
                        out[x] = o
                    }
                    px.set(y, out)
                    val t0 = up; up = mid; mid = down; down = t0
                }
            }.also { it.start() }
        }.forEach { it.join() }
    }

    /**
     * Colour noise smoothed by [amount] (0..1): the colour (Cb, Cr) averaged over a neighbourhood
     * about 1 % of the frame across, the brightness left as it is; where the brightness changes
     * sharply (an edge) the pixel keeps more of its own colour, so colours do not bleed over edges.
     */
    fun chroma(px: Pixels, amount: Float) {
        val w = px.w; val h = px.h
        val k = amount.coerceIn(0f, 1f)
        if (k <= 0f || w < 8 || h < 8) return
        val long = max(w, h)
        val f = max(1, long / 2000)
        val sw = (w + f - 1) / f; val sh = (h + f - 1) / f
        val sy = FloatArray(sw * sh); val su = FloatArray(sw * sh); val sv = FloatArray(sw * sh)
        rows(sh) { y0, y1 ->
            val row = IntArray(w)
            val ay = FloatArray(sw); val au = FloatArray(sw); val av = FloatArray(sw); val n = IntArray(sw)
            for (by in y0 until y1) {
                ay.fill(0f); au.fill(0f); av.fill(0f); n.fill(0)
                for (yy in by * f until min(h, by * f + f)) {
                    px.get(yy, row)
                    for (x in 0 until w) {
                        val c = row[x]
                        val r = ((c shr 16) and 255).toFloat(); val g = ((c shr 8) and 255).toFloat(); val b = (c and 255).toFloat()
                        val bx = x / f
                        ay[bx] += 0.299f * r + 0.587f * g + 0.114f * b
                        au[bx] += -0.168736f * r - 0.331264f * g + 0.5f * b
                        av[bx] += 0.5f * r - 0.418688f * g - 0.081312f * b
                        n[bx]++
                    }
                }
                for (bx in 0 until sw) {
                    val i = by * sw + bx
                    sy[i] = ay[bx] / n[bx]; su[i] = au[bx] / n[bx]; sv[i] = av[bx] / n[bx]
                }
            }
        }
        // the colour over about a third of a percent of the frame (sigma 0.15 % of the long edge)
        val sigma = 0.0015f * long / f
        gauss(su, sw, sh, sigma); gauss(sv, sw, sh, sigma)
        rows(h) { y0, y1 ->
            val row = IntArray(w)
            for (y in y0 until y1) {
                px.get(y, row)
                val fy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, (sh - 1).toFloat())
                val iy = min(fy.toInt(), sh - 2).coerceAtLeast(0); val ty = fy - iy
                val iy1 = min(iy + 1, sh - 1)
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                    val ix = min(fx.toInt(), sw - 2).coerceAtLeast(0); val tx = fx - ix
                    val ix1 = min(ix + 1, sw - 1)
                    val i00 = iy * sw + ix; val i10 = iy * sw + ix1; val i01 = iy1 * sw + ix; val i11 = iy1 * sw + ix1
                    fun bl(a: FloatArray) = (a[i00] * (1 - tx) + a[i10] * tx) * (1 - ty) + (a[i01] * (1 - tx) + a[i11] * tx) * ty
                    val c = row[x]
                    val r = ((c shr 16) and 255).toFloat(); val g = ((c shr 8) and 255).toFloat(); val b = (c and 255).toFloat()
                    val yy = 0.299f * r + 0.587f * g + 0.114f * b
                    val u = -0.168736f * r - 0.331264f * g + 0.5f * b
                    val v = 0.5f * r - 0.418688f * g - 0.081312f * b
                    // an edge: this pixel's brightness far from its neighbourhood's
                    val dy = (yy - bl(sy)) / 8f
                    val kk = k / (1f + dy * dy)
                    val uu = u + (bl(su) - u) * kk
                    val vv = v + (bl(sv) - v) * kk
                    val nr = yy + 1.402f * vv
                    val ng = yy - 0.344136f * uu - 0.714136f * vv
                    val nb = yy + 1.772f * uu
                    row[x] = (c and 0xff000000.toInt()) or ((nr + 0.5f).toInt().coerceIn(0, 255) shl 16) or
                        ((ng + 0.5f).toInt().coerceIn(0, 255) shl 8) or (nb + 0.5f).toInt().coerceIn(0, 255)
                }
                px.set(y, row)
            }
        }
    }

    /** About normal, mean 0, from a hash of [i]. */
    private fun gaussianish(i: Int): Float {
        var x = i
        var s = 0f
        repeat(3) {
            x = x xor (x ushr 16); x *= 0x7feb352d; x = x xor (x ushr 15); x *= -0x7b5d3a75; x = x xor (x ushr 16)
            s += (x ushr 8) / 16777216f
        }
        return (s - 1.5f) * 2f // sum of three uniforms: variance 1/4, so ×2 → 1
    }

    /** A Gaussian of [sigma] px over [a] ([w]×[h]): three box blurs each way. */
    private fun gauss(a: FloatArray, w: Int, h: Int, sigma: Float) {
        if (sigma < 0.34f) return
        val n = 3
        val ideal = sqrt(12f * sigma * sigma / n + 1f)
        var wl = ideal.toInt(); if (wl % 2 == 0) wl--
        val wu = wl + 2
        val m = ((12f * sigma * sigma - n * wl * wl - 4 * n * wl - 3 * n) / (-4f * wl - 4)).let { kotlin.math.round(it).toInt() }
        val tmp = FloatArray(a.size)
        for (i in 0 until n) {
            val rad = ((if (i < m) wl else wu) - 1) / 2
            if (rad <= 0) continue
            box(a, tmp, w, h, rad, true); box(tmp, a, w, h, rad, false)
        }
    }

    private fun box(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int, across: Boolean) {
        val lines = if (across) h else w
        val len = if (across) w else h
        val step = if (across) 1 else w
        val inv = 1f / (2 * r + 1)
        for (line in 0 until lines) {
            val base = if (across) line * w else line
            fun at(k: Int) = src[base + k.coerceIn(0, len - 1) * step]
            var sum = 0f
            for (k in -r..r) sum += at(k)
            for (k in 0 until len) {
                dst[base + k * step] = sum * inv
                sum += at(k + r + 1) - at(k - r)
            }
        }
    }
}
