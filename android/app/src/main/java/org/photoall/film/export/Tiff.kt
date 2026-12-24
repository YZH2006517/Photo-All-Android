package org.photoall.film.export

import android.graphics.Bitmap
import android.graphics.ColorSpace
import org.photoall.film.gallery.ShotInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * A plain RGB TIFF (TIFF 6.0, little endian, uncompressed, in strips), with the shooting data and
 * an ICC profile: what every editor on a computer opens. Only the head is made here; the pixels
 * follow it, 16-bit ones straight from the engine ([org.photoall.film.engine.FilmEngine.appendDeep]),
 * 8-bit ones from a bitmap ([write8]).
 */
object Tiff {
    private const val ROWS = 64

    fun bytes(width: Int, height: Int, bits: Int): Long = width.toLong() * height * 3 * (bits / 8) + 16_384

    private class Tag(val id: Int, val type: Int, val count: Int, val data: ByteArray)

    private fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    private fun short(id: Int, vararg v: Int) = Tag(id, 3, v.size, le(v.size * 2) { v.forEach { putShort(it.toShort()) } })
    private fun long(id: Int, vararg v: Int) = Tag(id, 4, v.size, le(v.size * 4) { v.forEach { putInt(it) } })
    private fun rational(id: Int, num: Long, den: Long) = Tag(id, 5, 1, le(8) { putInt(num.toInt()); putInt(den.toInt()) })
    private fun ascii(id: Int, s: String): Tag {
        val b = s.map { if (it.code in 32..126) it.code.toByte() else '?'.code.toByte() }.toByteArray() + 0
        return Tag(id, 2, b.size, b)
    }

    /** An IFD placed at [at]: its entries, then the values that do not fit in them. */
    private fun ifd(at: Int, tags: List<Tag>): ByteArray {
        val sorted = tags.sortedBy { it.id }
        var extra = at + 2 + sorted.size * 12 + 4
        val head = ByteArrayOutputStream()
        val tail = ByteArrayOutputStream()
        head.write(le(2) { putShort(sorted.size.toShort()) })
        for (t in sorted) {
            head.write(le(8) { putShort(t.id.toShort()); putShort(t.type.toShort()); putInt(t.count) })
            if (t.data.size <= 4) head.write(t.data.copyOf(4))
            else {
                head.write(le(4) { putInt(extra) })
                tail.write(t.data)
                extra += t.data.size
                if (t.data.size % 2 != 0) { tail.write(0); extra++ } // values start on even offsets
            }
        }
        head.write(ByteArray(4)) // no further IFD
        return head.toByteArray() + tail.toByteArray()
    }

    fun head(width: Int, height: Int, bits: Int, icc: ByteArray, srgb: Boolean, shot: ShotInfo?, software: String): ByteArray {
        val rowBytes = width * 3 * (bits / 8)
        val strips = (height + ROWS - 1) / ROWS
        val date = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(shot?.takenMs ?: System.currentTimeMillis()))
        val exif = buildList {
            shot?.exposureNs?.let { ns ->
                // 1/250 as it is written on a camera, long exposures in milliseconds
                if (ns < 300_000_000L) add(rational(0x829A, 1, (1e9 / ns).roundToLong().coerceAtLeast(1)))
                else add(rational(0x829A, ns / 1_000_000L, 1000))
            }
            shot?.fNumber?.let { add(rational(0x829D, (it * 100).roundToLong(), 100)) }
            shot?.iso?.let { add(short(0x8827, it.coerceAtMost(65535))) }
            add(Tag(0x9000, 7, 4, "0231".toByteArray()))
            add(ascii(0x9003, date))
            shot?.focalMm?.let { add(rational(0x920A, (it * 1000).roundToLong(), 1000)) }
            add(short(0xA001, if (srgb) 1 else 0xffff))
            shot?.focal35?.let { add(short(0xA405, it)) }
        }
        fun main(offsets: IntArray, exifAt: Int) = buildList {
            add(long(256, width)); add(long(257, height))
            add(short(258, bits, bits, bits)); add(short(259, 1)); add(short(262, 2))
            shot?.make?.let { add(ascii(271, it)) }
            shot?.model?.let { add(ascii(272, it)) }
            add(Tag(273, 4, strips, le(strips * 4) { offsets.forEach { putInt(it) } }))
            add(short(274, 1)); add(short(277, 3)); add(long(278, ROWS))
            add(long(279, *IntArray(strips) { i -> minOf(ROWS, height - i * ROWS) * rowBytes }))
            add(rational(282, 300, 1)); add(rational(283, 300, 1)); add(short(284, 1)); add(short(296, 2))
            add(ascii(305, software)); add(ascii(306, date))
            add(long(0x8769, exifAt))
            add(Tag(0x8773, 7, icc.size, icc))
        }
        // the layout does not depend on the offsets' values: measured first, then filled in
        val mainSize = ifd(8, main(IntArray(strips), 0)).size
        val exifAt = 8 + mainSize
        val exifBytes = ifd(exifAt, exif)
        val pixels = (exifAt + exifBytes.size + 15) / 16 * 16
        val offsets = IntArray(strips) { i -> pixels + i * ROWS * rowBytes }
        val out = ByteArray(pixels)
        le(8) { put('I'.code.toByte()); put('I'.code.toByte()); putShort(42); putInt(8) }.copyInto(out)
        ifd(8, main(offsets, exifAt)).copyInto(out, 8)
        exifBytes.copyInto(out, exifAt)
        return out
    }

    /** [bitmap] whole, 8 bits a channel (a picture that never had more). */
    fun write8(file: File, bitmap: Bitmap, space: ColorSpace.Named, shot: ShotInfo?, software: String) {
        file.outputStream().buffered(1 shl 20).use { out ->
            out.write(head(bitmap.width, bitmap.height, 8, Icc.profile(space), space == ColorSpace.Named.SRGB, shot, software))
            // the bitmap's own numbers (getPixels would turn them into sRGB)
            val stride = bitmap.rowBytes
            val all = ByteBuffer.allocateDirect(stride * bitmap.height).also { bitmap.copyPixelsToBuffer(it) }
            val line = ByteArray(stride)
            val rgb = ByteArray(bitmap.width * 3)
            for (y in 0 until bitmap.height) {
                all.position(y * stride); all.get(line)
                for (x in 0 until bitmap.width) {
                    rgb[x * 3] = line[x * 4]; rgb[x * 3 + 1] = line[x * 4 + 1]; rgb[x * 3 + 2] = line[x * 4 + 2]
                }
                out.write(rgb)
            }
        }
    }
}

/** ICC profiles (v2, matrix and curves) for the spaces a file leaves in, worked out from their primaries. */
object Icc {
    private val made = HashMap<ColorSpace.Named, ByteArray>()

    fun profile(space: ColorSpace.Named): ByteArray = synchronized(made) { made.getOrPut(space) { build(space) } }

    private fun build(space: ColorSpace.Named): ByteArray {
        val name = when (space) {
            ColorSpace.Named.ADOBE_RGB -> "Adobe RGB (1998) compatible"
            ColorSpace.Named.DISPLAY_P3 -> "Display P3"
            else -> "sRGB"
        }
        // the primaries seen from D50, the profile connection space's white
        val m = (ColorSpace.adapt(ColorSpace.get(space), ColorSpace.ILLUMINANT_D50) as ColorSpace.Rgb).transform
        fun be(size: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN).apply(fill).array()
        fun ByteBuffer.s15(v: Float) { putInt((v * 65536f).roundToInt()) }
        fun ByteBuffer.sig(s: String) { put(s.toByteArray(Charsets.US_ASCII)) }
        fun xyz(x: Float, y: Float, z: Float) = be(20) { sig("XYZ "); putInt(0); s15(x); s15(y); s15(z) }
        val text = name.toByteArray(Charsets.US_ASCII) + 0
        val desc = be(12 + text.size + 4 + 4 + 2 + 1 + 67) { sig("desc"); putInt(0); putInt(text.size); put(text) }
        val copy = "No copyright, use freely".toByteArray(Charsets.US_ASCII) + 0
        val curve = if (space == ColorSpace.Named.ADOBE_RGB)
            be(14) { sig("curv"); putInt(0); putInt(1); putShort(0x0233) } // 563 / 256
        else be(12 + 1024 * 2) {
            sig("curv"); putInt(0); putInt(1024)
            for (i in 0 until 1024) {
                val v = i / 1023.0
                val l = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
                putShort((l * 65535).roundToInt().toShort())
            }
        }
        val tags = listOf(
            "desc" to desc,
            "cprt" to be(8 + copy.size) { sig("text"); putInt(0); put(copy) },
            "wtpt" to xyz(0.9642f, 1f, 0.8249f),
            "rXYZ" to xyz(m[0], m[1], m[2]), "gXYZ" to xyz(m[3], m[4], m[5]), "bXYZ" to xyz(m[6], m[7], m[8]),
            "rTRC" to curve, "gTRC" to curve, "bTRC" to curve)
        // one curve, shared by the three channels
        val table = 128 + 4 + tags.size * 12
        val body = ByteArrayOutputStream()
        val at = HashMap<ByteArray, Int>()
        for ((_, data) in tags) if (data !in at) {
            at[data] = table + body.size()
            body.write(data)
            while (body.size() % 4 != 0) body.write(0)
        }
        val size = table + body.size()
        return be(size) {
            putInt(size); putInt(0); putInt(0x02400000); sig("mntr"); sig("RGB "); sig("XYZ ")
            listOf(2026, 1, 1, 0, 0, 0).forEach { putShort(it.toShort()) }
            sig("acsp"); position(64); putInt(0); s15(0.9642f); s15(1f); s15(0.8249f)
            position(128)
            putInt(tags.size)
            for ((id, data) in tags) { sig(id); putInt(at.getValue(data)); putInt(data.size) }
            put(body.toByteArray())
        }
    }
}
