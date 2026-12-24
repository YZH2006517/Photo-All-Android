package org.photoall.film.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Looks that are not film, worked out in code (no asset files).
 *
 * 录像带 ([Tape]): a picture as an NTSC VHS deck plays it back. Its settings follow the effect
 * list of ntsc-rs (MIT/Apache core; its GPL GUI not used, and no code taken): field use, tape
 * speed (SP/LP/EP luma and chroma bandwidth and chroma delay), saturation, chroma phase error
 * and noise, luma smear, ringing, VHS sharpening, chroma delay across and down, chroma
 * vertical blend, chroma loss, luma / chroma / composite noise, snow and its anisotropy, edge
 * wave (intensity, frequency, detail), head switching (height, offset, shift, mid line) and
 * tracking noise. Worked at the tape's own resolution (480 lines), then stretched back up.
 * Our own on top: picture-tube scan lines, a monochrome camera, the deck's on-screen text.
 *
 * 套色印刷 ([Print]): a photo as one or two printing inks on paper, after the rules of
 * yanliudesign/mono-color-skill (MIT): its three papers and nineteen inks, its four print
 * modes (pure one-ink, chromatic + black, complementary duotone, overprint duotone), the
 * accent plate kept to at most 30% of the area, no gradients (every tone is a screen), no
 * added yellowing; its material imperfections in its ranges: uneven ink density 6-12%,
 * dry-ink edge breakup 1-4%, halftone density drift 5-10%, registration drift 1-3 mm.
 * Screens: clean plate, medium and coarse dots, stochastic (risograph) grain, line, photocopy.
 *
 * The viewfinder shows a look's colour through [table] as a creative LUT; the photo gets the
 * whole look through [apply], after the develop.
 */
object Analog {
    sealed class Look(val id: String, val label: String, val group: String)

    // ---- 录像带 ------------------------------------------------------------------------------

    /** Distances are in pixels of a 640-wide line, line counts of a 480-line picture. */
    data class Tape(
        val key: String, val name: String,
        val lines: Int = 480,
        /** one field only (every other line), as a paused tape shows it */
        val interlace: Boolean = false,
        /** 0 broadcast (no tape), 1 SP, 2 LP, 3 EP */
        val speed: Int = 1,
        val saturation: Float = 0.85f,
        /** chroma phase error, degrees (a hue turn) */
        val phaseError: Float = 0f,
        /** chroma phase noise, per line */
        val phaseNoise: Float = 0.01f,
        val lift: Float = 0.05f, val white: Float = 0.94f,
        val lumaSmear: Float = 0.2f,
        val ringing: Float = 0.5f,
        val sharpen: Float = 0f,
        /** chroma delay beyond the tape's, across (pixels) and down (lines) */
        val chromaDelay: Float = 0f, val chromaDelayV: Int = 0,
        val chromaVertBlend: Boolean = true,
        /** the share of lines whose colour drops out */
        val chromaLoss: Float = 0f,
        val lumaNoise: Float = 0.02f, val lumaNoiseFreq: Float = 0.3f,
        val chromaNoise: Float = 0.1f, val chromaNoiseFreq: Float = 0.05f,
        val compositeNoise: Float = 0.03f,
        val snow: Float = 0.0005f, val snowAniso: Float = 0.5f,
        val edgeWave: Float = 0.5f, val edgeWaveFreq: Float = 0.05f, val edgeWaveDetail: Int = 2,
        val headSwitch: Boolean = true, val headHeight: Int = 8, val headOffset: Int = 3,
        val headShift: Float = 72f, val midLine: Boolean = true,
        val tracking: Boolean = false, val trackHeight: Int = 12, val trackIntensity: Float = 0.5f,
        val scanlines: Boolean = false, val mono: Boolean = false,
        /** the deck's on-screen text: PLAY, the speed, the date */
        val osd: Boolean = false,
    ) : Look("vhs/$key", name, "录像带")

    // ---- 套色印刷 ----------------------------------------------------------------------------

    class Ink(val name: String, val hex: Int)

    /** mono-color-skill's papers (they count as no ink). */
    val papers = listOf(Ink("中性白", 0xFAFAF7), Ink("冷灰", 0xE9E9E5), Ink("淡米", 0xF5F1E8))

    /** mono-color-skill's inks. */
    val inks = listOf(
        Ink("钴蓝", 0x2148B8), Ink("宝蓝", 0x2058D4), Ink("植物绿", 0x008A4B), Ink("薄荷绿", 0x5EB783),
        Ink("陶土橙", 0xC65F38), Ink("信号红", 0xC83232), Ink("茄紫", 0x63365F), Ink("炭灰", 0x30343A),
        Ink("粉蓝", 0x9EB8D3), Ink("牛血红", 0x8F3434), Ink("电光蓝", 0x173AE3), Ink("碳黑", 0x242321),
        Ink("暖炭", 0x302D2E), Ink("群青", 0x263E99), Ink("安全橙", 0xE55D2B), Ink("青", 0x159DDA),
        Ink("砖红", 0xB64032), Ink("橘", 0xE46C2D), Ink("石板蓝", 0x4773A5),
    )

    const val ONE_INK = 0
    const val CHROMA_BLACK = 1
    const val COMPLEMENTARY = 2
    const val OVERPRINT = 3
    val modeNames = listOf("纯单色", "彩色 + 黑", "互补双色", "叠印双色")

    const val PLATE = 0
    const val DOTS = 1
    const val COARSE = 2
    const val GRAIN = 3
    const val LINES = 4
    const val COPY = 5
    val screenNames = listOf("平版分色", "中网点", "粗网点", "孔版颗粒", "线网", "复印")

    data class Print(
        val key: String, val name: String,
        val paper: Int = 0xFAFAF7, val ink: Int, val ink2: Int? = null,
        val mode: Int = if (ink2 == null) ONE_INK else COMPLEMENTARY,
        val screen: Int = DOTS,
        val angle: Float = 45f,
        val contrast: Float = 1.1f,
        /** the accent plate held to at most 30% of the area */
        val accentLimit: Boolean = true,
        val density: Float = 0.08f, val drift: Float = 0.07f, val dryEdge: Float = 0.02f,
        /** millimetres, the picture taken as A4 on its long edge */
        val registration: Float = 1.5f,
    ) : Look("print/$key", name, "套色印刷")

    val looks: List<Look> = listOf(
        Tape("home", "家用 VHS", speed = 1, saturation = 0.8f, phaseError = 9f, lift = 0.07f, white = 0.92f),
        Tape("lp", "LP 长录", speed = 2, saturation = 0.72f, phaseError = 6f, lumaNoise = 0.03f, edgeWave = 1f,
            tracking = true, trackIntensity = 0.3f),
        Tape("dub", "翻录多代", speed = 3, saturation = 0.6f, phaseError = 12f, lift = 0.08f, white = 0.9f, ringing = 1f,
            chromaLoss = 0.02f, lumaNoise = 0.05f, chromaNoise = 0.25f, snow = 0.002f, edgeWave = 2f, tracking = true,
            trackIntensity = 0.6f, chromaDelay = 2f),
        Tape("tv", "老电视", speed = 0, saturation = 1.25f, phaseError = -8f, lift = 0.06f, white = 0.95f, ringing = 0.4f,
            lumaNoise = 0.01f, headSwitch = false, scanlines = true, interlace = true),
        Tape("cctv", "监控录像", lines = 240, speed = 3, saturation = 0f, lift = 0.07f, white = 0.9f, lumaNoise = 0.06f,
            tracking = true, trackIntensity = 0.2f, mono = true, osd = true),
        Print("cobalt", "钴蓝 · 单色", 0xFAFAF7, 0x2148B8),
        Print("terracotta", "陶土 · 单色", 0xF5F1E8, 0xC65F38),
        Print("aubergine", "茄紫 · 单色", 0xFAFAF7, 0x63365F),
        Print("cobalt-terracotta", "钴蓝 + 陶土", 0xFAFAF7, 0x2148B8, 0xC65F38),
        Print("charcoal-red", "信号红 + 炭灰", 0xE9E9E5, 0xC83232, 0x30343A, mode = CHROMA_BLACK),
        Print("ultramarine-orange", "群青 + 安全橙", 0xFAFAF7, 0x263E99, 0xE55D2B, mode = OVERPRINT, screen = GRAIN),
        Print("botanical-oxblood", "植物绿 + 牛血红", 0xF5F1E8, 0x008A4B, 0x8F3434),
        Print("cyan-brick", "青 + 砖红", 0xFAFAF7, 0x159DDA, 0xB64032, mode = OVERPRINT),
    )

    private val byId = looks.associateBy { it.id }
    fun look(id: String?): Look? = id?.let { byId[it] }

    // ---- shared ---------------------------------------------------------------------------

    private fun c(v: Int, shift: Int) = ((v shr shift) and 0xff) / 255f
    private fun q8(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 144665
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xffffff) / 16777215f
    }

    /** Smooth value noise along a line, -1..1. */
    private fun vnoise(x: Float, row: Int, seed: Int): Float {
        val i = floor(x).toInt(); val f = x - i; val t = f * f * (3 - 2 * f)
        return (hash(i, row, seed) * (1 - t) + hash(i + 1, row, seed) * t) * 2f - 1f
    }

    /** Fractal sum of [vnoise], -1..1. */
    private fun fbm(x: Float, row: Int, seed: Int, octaves: Int): Float {
        var s = 0f; var a = 1f; var f = 1f; var n = 0f
        for (o in 0 until max(1, octaves)) { s += a * vnoise(x * f, row, seed + o * 31); n += a; a *= 0.5f; f *= 2f }
        return s / n
    }

    /** Smooth value noise over the picture, 0..1, in cells of [cell] pixels. */
    private fun noise2(x: Int, y: Int, cell: Int, seed: Int): Float {
        val gx = x / cell; val gy = y / cell
        val fx = (x % cell).toFloat() / cell; val fy = (y % cell).toFloat() / cell
        return (hash(gx, gy, seed) * (1 - fx) + hash(gx + 1, gy, seed) * fx) * (1 - fy) +
            (hash(gx, gy + 1, seed) * (1 - fx) + hash(gx + 1, gy + 1, seed) * fx) * fy
    }

    /** [src] (developed, sRGB) with the whole look, mixed with it by [strength]; a new bitmap. */
    fun apply(src: Bitmap, look: Look, strength: Float, seed: Int, time: Long = System.currentTimeMillis()): Bitmap {
        val done = when (look) { is Tape -> tape(src, look, seed, time); is Print -> print(src, look, seed) }
        if (strength >= 0.999f) return done
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(done, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (strength.coerceIn(0f, 1f) * 255).roundToInt() })
        done.recycle()
        return out
    }

    /** A look's colour as an n^3 RGB8 table, red fastest (the creative LUT's layout). */
    fun table(look: Look, n: Int = 33): ByteArray {
        val out = ByteArray(n * n * n * 3)
        val px = FloatArray(3); val cov = FloatArray(2)
        val inks = (look as? Print)?.let { Inks(it) }
        var at = 0
        for (bi in 0 until n) for (gi in 0 until n) for (ri in 0 until n) {
            val r = ri / (n - 1f); val g = gi / (n - 1f); val b = bi / (n - 1f)
            when (look) {
                is Tape -> tapeColour(look, r, g, b, 0f, px)
                is Print -> { inks!!.split(r, g, b, cov); inks.colour(cov[0], cov[1], px) }
            }
            for (k in 0..2) out[at++] = (px[k].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
        }
        return out
    }

    // ---- 录像带, worked -----------------------------------------------------------------------

    /** A tape's colour through YIQ: levels, saturation, the chroma's phase turned by [turn] more. */
    private fun tapeColour(t: Tape, r: Float, g: Float, b: Float, turn: Float, out: FloatArray) {
        var y = 0.299f * r + 0.587f * g + 0.114f * b
        var i = 0.596f * r - 0.274f * g - 0.322f * b
        var q = 0.211f * r - 0.523f * g + 0.312f * b
        y = t.lift + (t.white - t.lift) * y
        val a = t.phaseError * (PI / 180).toFloat() + turn; val ca = cos(a); val sa = sin(a)
        val i2 = (i * ca - q * sa) * t.saturation; val q2 = (i * sa + q * ca) * t.saturation
        i = i2; q = q2
        if (t.mono) { i = -0.025f; q = -0.035f; y = (y - 0.5f) * 1.15f + 0.5f }
        out[0] = y + 0.956f * i + 0.621f * q
        out[1] = y - 0.272f * i - 0.647f * q
        out[2] = y - 1.106f * i + 1.703f * q
    }

    // tape speeds: luma and chroma bandwidth as a blur radius on a 640 line, and chroma delay
    // (2.4 / 1.9 / 1.4 MHz luma, 320 / 300 / 280 kHz chroma, delay 4 / 5 / 6; broadcast 4.2 MHz / 1.3 MHz)
    private val lumaRadius = floatArrayOf(0.7f, 1.27f, 1.6f, 2.17f)
    private val chromaRadius = floatArrayOf(2.3f, 9.5f, 10.1f, 10.9f)
    private val speedDelay = floatArrayOf(0f, 4f, 5f, 6f)

    /** Box blur along each row, radius [r], in place. */
    private fun rowBox(a: FloatArray, w: Int, h: Int, r: Int) {
        if (r <= 0) return
        val line = FloatArray(w)
        for (y in 0 until h) {
            val o = y * w
            var s = 0f
            for (x in -r..r) s += a[o + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                line[x] = s / (2 * r + 1)
                s += a[o + (x + r + 1).coerceAtMost(w - 1)] - a[o + (x - r).coerceAtLeast(0)]
            }
            System.arraycopy(line, 0, a, o, w)
        }
    }

    /** A low-pass along the rows of about [r] pixels (two box passes, near a Gaussian). */
    private fun lowpass(a: FloatArray, w: Int, h: Int, r: Float) {
        if (r < 0.4f) return
        if (r < 1f) { // a three-tap filter for a fraction of a pixel
            val k = r * 0.33f
            val line = FloatArray(w)
            for (y in 0 until h) {
                val o = y * w
                for (x in 0 until w) line[x] = a[o + x] * (1 - 2 * k) + (a[o + max(0, x - 1)] + a[o + min(w - 1, x + 1)]) * k
                System.arraycopy(line, 0, a, o, w)
            }
            return
        }
        val rr = max(1, (r / 1.2f).roundToInt())
        rowBox(a, w, h, rr); rowBox(a, w, h, rr)
    }

    private fun tape(src: Bitmap, t: Tape, seed: Int, time: Long): Bitmap {
        val full = min(src.height, t.lines)
        val h = if (t.interlace) max(1, full / 2) else full
        val w = max(1, (src.width.toFloat() * full / src.height).roundToInt())
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h); small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== src) small.recycle()
        val n = w * h
        val s = w / 640f // pixels of a 640 line
        val ls = full / 480f // lines of a 480 picture
        val yy = FloatArray(n); val ii = FloatArray(n); val qq = FloatArray(n)
        val rgb = FloatArray(3)
        for (k in 0 until n) {
            val p = px[k]
            tapeColour(t, c(p, 16), c(p, 8), c(p, 0), 0f, rgb)
            yy[k] = 0.299f * rgb[0] + 0.587f * rgb[1] + 0.114f * rgb[2]
            ii[k] = 0.596f * rgb[0] - 0.274f * rgb[1] - 0.322f * rgb[2]
            qq[k] = 0.211f * rgb[0] - 0.523f * rgb[1] + 0.312f * rgb[2]
        }
        val sp = t.speed.coerceIn(0, 3)
        // luma: the tape's bandwidth, smear to the right, ringing, the deck's sharpening
        lowpass(yy, w, h, lumaRadius[sp] * s)
        if (t.lumaSmear > 0f) {
            val a = (t.lumaSmear * 0.75f).coerceIn(0f, 0.9f)
            for (y in 0 until h) { val o = y * w; for (x in 1 until w) yy[o + x] = yy[o + x] * (1 - a) + yy[o + x - 1] * a }
        }
        if (t.ringing > 0f || t.sharpen > 0f) {
            val wide = yy.copyOf(); lowpass(wide, w, h, max(1.5f, 3f * s))
            val k = t.ringing * 0.6f + t.sharpen
            for (i in 0 until n) yy[i] += k * (yy[i] - wide[i])
        }
        // chroma: far narrower, mixed with the line before, late across and down; lines that lose it
        val cr = chromaRadius[sp] * s
        lowpass(ii, w, h, cr); lowpass(qq, w, h, cr)
        if (t.chromaVertBlend) for (y in h - 1 downTo 1) for (x in 0 until w) {
            val k = y * w + x; ii[k] = (ii[k] + ii[k - w]) * 0.5f; qq[k] = (qq[k] + qq[k - w]) * 0.5f
        }
        val shift = ((speedDelay[sp] + t.chromaDelay) * s).roundToInt()
        val down = (t.chromaDelayV * ls).roundToInt().coerceIn(0, h - 1)
        // the bottom: head switching (its lines thrown sideways) and the tracking noise above it
        val headH = if (t.headSwitch) max(1, (t.headHeight * ls).roundToInt()) else 0
        val headTop = h - headH - (if (t.headSwitch) (t.headOffset * ls).roundToInt() else 0)
        val trackH = if (t.tracking) max(1, (t.trackHeight * ls).roundToInt()) else 0
        val trackEnd = if (t.headSwitch) headTop else h
        val trackTop = trackEnd - trackH
        val rnd = java.util.Random(seed.toLong())
        val lineI = FloatArray(w); val lineQ = FloatArray(w); val row = FloatArray(w)
        for (y in 0 until h) {
            // where this line lands: the edge wave, then the bottom's troubles
            var off = t.edgeWave * s * fbm(y * t.edgeWaveFreq / ls, 0, seed + 1, t.edgeWaveDetail) * 2f
            val inHead = t.headSwitch && y >= headTop
            if (inHead) {
                val p = (y - headTop + 1f) / max(1, h - headTop)
                off += t.headShift * s * p * p + (hash(5, y, seed) - 0.5f) * 3f * s
            }
            val inTrack = t.tracking && y in trackTop until trackEnd
            val trackP = if (inTrack) (y - trackTop + 1f) / trackH else 0f
            if (inTrack) off += t.trackIntensity * 15f * s * fbm(y * 0.5f, 1, seed + 2, 2) * trackP
            // the chroma's phase on this line, and whether it keeps its colour at all
            val turn = t.phaseNoise * (hash(2, y, seed) * 2f - 1f) * PI.toFloat()
            val ct = cos(turn); val st = sin(turn)
            val lost = t.chromaLoss > 0f && hash(3, y, seed) < t.chromaLoss
            val cy = (y - down).coerceAtLeast(0)
            for (x in 0 until w) {
                val cx = (x - shift).coerceIn(0, w - 1)
                val ci = ii[cy * w + cx]; val cq = qq[cy * w + cx]
                lineI[x] = if (lost) 0f else ci * ct - cq * st
                lineQ[x] = if (lost) 0f else ci * st + cq * ct
            }
            val o = y * w
            // the mid line: where the heads switch, one line of noise from part way across
            val midFrom = w * (0.95f + (hash(6, y, seed) - 0.5f) * 0.06f) - w * 0.9f * hash(7, y, seed)
            for (x in 0 until w) {
                val sx = (x - off).roundToInt().coerceIn(0, w - 1)
                var ly = yy[o + sx]
                ly += t.lumaNoise * 2f * fbm(x / s * t.lumaNoiseFreq, y, seed + 3, 2)
                ly += t.compositeNoise * (hash(x, y, seed + 4) - 0.5f) * 2f
                if (inTrack) ly += (hash(x, y, seed + 5) - 0.5f) * t.trackIntensity * 0.5f * trackP
                if (inHead && y == headTop && t.midLine && x > midFrom) ly = hash(x, y, seed + 8)
                row[x] = ly
            }
            // snow: short bright streaks along the line
            val snowRate = t.snow + if (inTrack) 0.025f * t.trackIntensity * trackP else 0f
            if (snowRate > 0f) {
                val mean = snowRate * w * (0.5f + rnd.nextFloat())
                val count = mean.toInt() + if (rnd.nextFloat() < mean - mean.toInt()) 1 else 0
                repeat(count) {
                    val x0 = rnd.nextInt(w); val len = max(1, ((1 + t.snowAniso * 24f * rnd.nextFloat()) * s).roundToInt())
                    val amp = 0.4f + 0.6f * rnd.nextFloat()
                    for (k in 0 until len) { val x = x0 + k; if (x < w) row[x] += amp * (1f - k.toFloat() / len) }
                }
            }
            for (x in 0 until w) {
                val sx = (x - off).roundToInt().coerceIn(0, w - 1)
                val cn = t.chromaNoise
                val li = lineI[sx] + cn * 0.3f * fbm(x / s * t.chromaNoiseFreq, y, seed + 9, 2)
                val lq = lineQ[sx] + cn * 0.3f * fbm(x / s * t.chromaNoiseFreq, y, seed + 10, 2)
                val ly = row[x]
                val r = ly + 0.956f * li + 0.621f * lq
                val g = ly - 0.272f * li - 0.647f * lq
                val b = ly - 1.106f * li + 1.703f * lq
                px[o + x] = (0xff shl 24) or (q8(r) shl 16) or (q8(g) shl 8) or q8(b)
            }
        }
        val tapeImg = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        // one field: each line twice, as the deck shows a paused frame
        val lined = if (t.interlace) Bitmap.createScaledBitmap(tapeImg, w, full, false).also { if (it !== tapeImg) tapeImg.recycle() } else tapeImg
        val up = Bitmap.createScaledBitmap(lined, src.width, src.height, true)
        if (up !== lined) lined.recycle()
        val out = if (up.isMutable) up else up.copy(Bitmap.Config.ARGB_8888, true).also { up.recycle() }
        val cv = Canvas(out)
        if (t.scanlines) {
            val p = Paint().apply { color = 0x2a000000 }
            val step = src.height.toFloat() / full
            var y = step * 0.5f
            while (y < src.height) { cv.drawRect(0f, y, src.width.toFloat(), y + step * 0.38f, p); y += step }
        }
        if (t.osd) osd(cv, src.width, src.height, t, time)
        return out
    }

    /** The deck's text over the picture: PLAY at the top, the speed, the date and time below. */
    private fun osd(cv: Canvas, w: Int, h: Int, t: Tape, time: Long) {
        val size = min(w, h) / 16f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textSize = size; color = 0xffffffff.toInt()
            setShadowLayer(size * 0.12f, size * 0.06f, size * 0.06f, 0xcc000000.toInt())
        }
        val m = size * 0.9f
        cv.drawText("PLAY ▶", m, m + size, p)
        val speed = arrayOf("", "SP", "LP", "EP")[t.speed.coerceIn(0, 3)]
        if (speed.isNotEmpty()) cv.drawText(speed, w - m - p.measureText(speed), m + size, p)
        val d = java.text.SimpleDateFormat("MMM.dd yyyy", java.util.Locale.US).format(java.util.Date(time)).uppercase()
        val clock = java.text.SimpleDateFormat("a hh:mm", java.util.Locale.US).format(java.util.Date(time))
        cv.drawText(clock, m, h - m - size * 1.25f, p)
        cv.drawText(d, m, h - m, p)
    }

    // ---- 套色印刷, worked ---------------------------------------------------------------------

    /** How a print's inks absorb against its paper, and how a colour is split into them. */
    class Inks(val p: Print) {
        val paper = floatArrayOf(c(p.paper, 16), c(p.paper, 8), c(p.paper, 0))
        private fun density(ink: Int) = FloatArray(3) { k -> -ln(max(c(ink, 16 - 8 * k), 0.02f) / paper[k]) }
        val two = p.ink2 != null && p.mode != ONE_INK
        val d1 = density(p.ink)
        val d2 = if (two) density(p.ink2!!) else FloatArray(3)
        private fun lum(v: Int) = 0.2126f * c(v, 16) + 0.7152f * c(v, 8) + 0.0722f * c(v, 0)
        private val l1 = lum(p.ink)
        private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
        private val m11 = dot(d1, d1)
        private val m22 = max(1e-4f, dot(d2, d2))
        private val m12 = dot(d1, d2)
        private val det = m11 * m22 - m12 * m12
        private fun hue(r: Float, g: Float, b: Float) = atan2(sqrt(3f) * (g - b), 2 * r - g - b)
        // the accent's hue, for the complementary mode's selection
        private val accentHue = p.ink2?.let { hue(c(it, 16), c(it, 8), c(it, 0)) } ?: 0f

        /** How much ink a tone takes by lightness alone: a touch of contrast, pinholes left in solids. */
        private fun byLight(l: Float, inkL: Float): Float {
            val k0 = ((1f - l) / (1f - inkL)).coerceIn(0f, 1f)
            val k = ((k0 - 0.5f) * p.contrast + 0.5f).coerceIn(0f, 1f)
            return (k * k * (3f - 2f * k) * 0.35f + k * 0.65f) * 0.95f
        }

        /** The coverages (0..1) of the two inks that print colour r, g, b. */
        fun split(r: Float, g: Float, b: Float, out: FloatArray) {
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            if (!two) { out[0] = byLight(l, l1); out[1] = 0f; return }
            when (p.mode) {
                CHROMA_BLACK -> {
                    // the colour plate carries the picture; black only its deepest shadows
                    out[0] = byLight(l, l1)
                    val dark = ((0.22f - l) / 0.22f).coerceIn(0f, 1f)
                    out[1] = dark * dark * 0.85f
                }
                COMPLEMENTARY -> {
                    // the dominant plate by lightness; the accent where the photo has the accent's
                    // colour (vivid and near its hue), for that object alone
                    val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
                    val sat = if (mx > 0.02f) (mx - mn) / mx else 0f
                    var dh = abs(hue(r, g, b) - accentHue); if (dh > PI) dh = (2 * PI - dh).toFloat()
                    val near = (1f - dh / 0.9f).coerceIn(0f, 1f)
                    val a0 = near * ((sat - 0.18f) / 0.5f).coerceIn(0f, 1f)
                    val a = a0 * a0 * (3 - 2 * a0)
                    out[1] = a * 0.9f
                    out[0] = byLight(l, l1) * (1f - 0.7f * a)
                }
                else -> {
                    // overprint: the least-squares split of the colour's absorbance into the two
                    val e0 = -ln(max(r, 0.01f) / paper[0]) * p.contrast
                    val e1 = -ln(max(g, 0.01f) / paper[1]) * p.contrast
                    val e2 = -ln(max(b, 0.01f) / paper[2]) * p.contrast
                    val b1 = d1[0] * e0 + d1[1] * e1 + d1[2] * e2
                    val b2 = d2[0] * e0 + d2[1] * e1 + d2[2] * e2
                    var a1 = if (det > 1e-5f) (m22 * b1 - m12 * b2) / det else b1 / m11
                    var a2 = if (det > 1e-5f) (m11 * b2 - m12 * b1) / det else 0f
                    if (a1 < 0f) { a1 = 0f; a2 = b2 / m22 } else if (a2 < 0f) { a2 = 0f; a1 = b1 / m11 }
                    out[0] = a1.coerceIn(0f, 0.95f); out[1] = a2.coerceIn(0f, 0.95f)
                }
            }
        }

        /** Paper under the inks at coverages a1, a2. */
        fun colour(a1: Float, a2: Float, out: FloatArray) {
            for (k in 0..2) out[k] = paper[k] * exp(-(a1 * d1[k] + a2 * d2[k]))
        }
    }

    private val COS = FloatArray(1024) { cos(it / 1024.0 * 2 * PI).toFloat() }
    private fun cosT(turns: Float): Float = COS[((turns - floor(turns)) * 1024).toInt() and 1023]

    private fun print(src: Bitmap, p: Print, seed: Int): Bitmap {
        val w = src.width; val h = src.height
        val inks = Inks(p)
        val long = max(w, h)
        val cell = when (p.screen) { COARSE -> long / 110f; LINES -> long / 150f; else -> long / 260f }.coerceAtLeast(3f)
        val f = 1f / cell
        val fine = 1f / max(3f, long / 380f)
        val a1 = p.angle * (PI / 180).toFloat(); val a2 = (p.angle + 30f) * (PI / 180).toFloat()
        val c1 = cos(a1); val s1 = sin(a1); val c2 = cos(a2); val s2 = sin(a2)
        val aa = 1.6f * f * PI.toFloat() * 0.5f
        val grain = max(1, (long / 1400f).roundToInt())
        val wobCell = max(24, long / 18); val driftCell = max(32, long / 12); val tonerCell = max(4, long / 300)
        // registration drift: millimetres of an A4 print, in a direction of the seed's
        val mm = long / 297f
        val dir = hash(1, 2, seed) * 2 * PI.toFloat()
        val dx = (p.registration * mm * cos(dir)).roundToInt(); val dy = (p.registration * mm * sin(dir)).roundToInt()
        // the accent held to 30% of the area: its weak parts given up first
        var cut = 0f
        if (inks.two && p.accentLimit) {
            val sm = Bitmap.createScaledBitmap(src, 128, max(1, 128 * h / w), true)
            val spx = IntArray(sm.width * sm.height); sm.getPixels(spx, 0, sm.width, 0, 0, sm.width, sm.height)
            if (sm !== src) sm.recycle()
            val cv = FloatArray(2)
            val a = FloatArray(spx.size) { i -> inks.split(c(spx[i], 16), c(spx[i], 8), c(spx[i], 0), cv); cv[1] }
            a.sort()
            val q = a[(a.size * 0.70f).toInt().coerceAtMost(a.size - 1)]
            if (q > 0.15f) cut = q - 0.15f
        }
        // one plate's ink at a point: its coverage there through the screen
        fun ink(cov0: Float, x: Int, y: Int, c: Float, s: Float, plate: Int): Float {
            // halftone density drift: the coverage itself wanders a little over the sheet
            val cov = (cov0 + p.drift * (noise2(x, y, driftCell, seed + 20 + plate) - 0.5f) * 2f).coerceIn(0f, 1f)
            return when (p.screen) {
                PLATE -> {
                    // clean plates: solid, a flat 50% tint (a fine screen), or paper; no tone between
                    val solid = ((cov - 0.68f) * 24f + 0.5f).coerceIn(0f, 1f)
                    val u = (x * c + y * s) * fine; val v = (-x * s + y * c) * fine
                    val spot = 0.5f + 0.25f * (cosT(u) + cosT(v))
                    val tint = ((spot - 0.5f) / (aa * cell * fine) + 0.5f).coerceIn(0f, 1f) * ((cov - 0.34f) * 24f + 0.5f).coerceIn(0f, 1f)
                    max(solid, tint)
                }
                GRAIN -> if (cov > hash(x / grain, y / grain, seed + 30 + plate)) 1f else 0f
                COPY -> {
                    val k = ((cov - 0.42f) * 4f + 0.5f).coerceIn(0f, 1f)
                    val toner = hash(x / grain, y / grain, seed + 40 + plate) * 0.5f + noise2(x, y, tonerCell, seed + 41) * 0.5f
                    if (k > toner * 0.9f + 0.05f) 1f else 0f
                }
                LINES -> {
                    val spot = 0.5f + 0.5f * cosT((x * c + y * s) * f)
                    ((cov - (1f - spot)) / (aa * 2f) + 0.5f).coerceIn(0f, 1f)
                }
                else -> {
                    val u = (x * c + y * s) * f; val v = (-x * s + y * c) * f
                    val spot = 0.5f + 0.25f * (cosT(u) + cosT(v))
                    ((cov - (1f - spot)) / aa + 0.5f).coerceIn(0f, 1f)
                }
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val band = 192
        val margin = abs(dy) + 1
        val rows = IntArray(w * (band + 2 * margin))
        val res = IntArray(w * band)
        val cov = FloatArray(2); val cov2 = FloatArray(2); val col = FloatArray(3)
        var y0 = 0
        while (y0 < h) {
            val bh = min(band, h - y0)
            val top = max(0, y0 - margin); val bottom = min(h, y0 + bh + margin)
            src.getPixels(rows, 0, w, 0, top, w, bottom - top)
            for (by in 0 until bh) {
                val y = y0 + by
                for (x in 0 until w) {
                    val px = rows[(y - top) * w + x]
                    inks.split(c(px, 16), c(px, 8), c(px, 0), cov)
                    // uneven ink density over the sheet, and dry-ink breakup in the solids
                    var m1 = ink(cov[0], x, y, c1, s1, 0) * (1f - p.density * noise2(x, y, wobCell, seed))
                    if (cov[0] > 0.6f && hash(x / 2, y / 2, seed + 50) < p.dryEdge * 2f) m1 *= 0.15f
                    var m2 = 0f
                    if (inks.two) {
                        val sy = (y + dy).coerceIn(top, bottom - 1); val sx = (x + dx).coerceIn(0, w - 1)
                        val px2 = rows[(sy - top) * w + sx]
                        inks.split(c(px2, 16), c(px2, 8), c(px2, 0), cov2)
                        val a = if (cut > 0f) ((cov2[1] - cut) / (1f - cut)).coerceAtLeast(0f) else cov2[1]
                        m2 = ink(a, x, y, c2, s2, 1) * (1f - p.density * noise2(x, y, wobCell, seed + 7))
                        if (a > 0.6f && hash(x / 2, y / 2, seed + 51) < p.dryEdge * 2f) m2 *= 0.15f
                    }
                    inks.colour(m1, m2, col)
                    val paperGrain = 1f + (hash(x, y, seed + 5) - 0.5f) * 0.04f
                    res[by * w + x] = (0xff shl 24) or (q8(col[0] * paperGrain) shl 16) or (q8(col[1] * paperGrain) shl 8) or q8(col[2] * paperGrain)
                }
            }
            out.setPixels(res, 0, w, 0, y0, w, bh)
            y0 += bh
        }
        return out
    }
}
