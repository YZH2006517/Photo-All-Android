package org.photoall.film.gallery

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * A PNG turned by quarter turns, its samples unchanged (8 or 16 bits, the colour profile and
 * the notes kept). Android's decoder does not follow the orientation tag in a PNG, so there the
 * pixels themselves have to turn. The whole picture lies in a scratch file, not in memory: 48
 * megapixels at 16 bits are 380 MB.
 */
internal object PngTurn {
    private val MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    fun isPng(head: ByteArray) = head.size >= 8 && MAGIC.indices.all { head[it] == MAGIC[it] }

    /** Reads [source], writes it turned clockwise [quarters] times into [target]. [scratch] is a folder. */
    fun turn(source: InputStream, target: File, quarters: Int, scratch: File) {
        val q = ((quarters % 4) + 4) % 4
        val raw = File.createTempFile("turn", ".raw", scratch)
        try {
            RandomAccessFile(raw, "rw").use { file ->
                val before = ByteArrayOutputStream() // the chunks ahead of the pixels, as they are
                val after = ByteArrayOutputStream()
                val d = DataInputStream(BufferedInputStream(source, 1 shl 16))
                val magic = ByteArray(8).also { d.readFully(it) }
                require(isPng(magic)) { "不是 PNG" }
                var w = 0; var h = 0; var pixel = 0; var row = 0
                var head = ByteArray(0)
                var rows: Rows? = null
                val inflater = Inflater()
                try {
                    while (true) {
                        val size = d.readInt()
                        require(size >= 0) { "PNG 已损坏" }
                        val type = ByteArray(4).also { d.readFully(it) }
                        val name = String(type, Charsets.US_ASCII)
                        if (name == "IDAT") {
                            if (rows == null) {
                                require(w > 0) { "PNG 已损坏" }
                                val map = file.channel.map(FileChannel.MapMode.READ_WRITE, 0, row.toLong() * h)
                                rows = Rows(map, row, pixel, h)
                            }
                            rows.take(d, size, inflater)
                            d.readInt()
                            continue
                        }
                        require(size <= 64 shl 20) { "PNG 已损坏" }
                        val body = ByteArray(size).also { d.readFully(it) }
                        d.readInt()
                        when (name) {
                            "IHDR" -> {
                                head = body
                                w = int(body, 0); h = int(body, 4)
                                val depth = body[8].toInt()
                                val channels = when (body[9].toInt()) { 0, 3 -> 1; 2 -> 3; 4 -> 2; 6 -> 4; else -> 0 }
                                require((depth == 8 || depth == 16) && channels > 0 && body[12].toInt() == 0) { "这种 PNG 编码不支持旋转" }
                                pixel = channels * depth / 8
                                row = Math.multiplyExact(w, pixel)
                                require(w > 0 && h > 0 && row.toLong() * h < Int.MAX_VALUE) { "照片太大" }
                            }
                            "acTL" -> error("动图不支持旋转")
                            "IEND" -> break
                            else -> chunk(DataOutputStream(if (rows == null) before else after), type, body)
                        }
                    }
                } finally { inflater.end() }
                val done = rows
                require(done != null && done.complete) { "PNG 不完整" }
                val pixels = done.map
                val turned = q % 2 == 1
                val outW = if (turned) h else w
                val outH = if (turned) w else h
                put(head, 0, outW); put(head, 4, outH)
                DataOutputStream(BufferedOutputStream(target.outputStream(), 1 shl 16)).use { out ->
                    out.write(MAGIC)
                    chunk(out, "IHDR".toByteArray(), head)
                    out.write(before.toByteArray())
                    val deflater = Deflater(4)
                    try {
                        val outRow = outW * pixel
                        // a band of finished rows at a time, so a column is not read across the whole file for each
                        val band = (16 shl 20).div(outRow).coerceIn(1, outH)
                        val buffer = ByteArray(outRow * band)
                        val line = ByteArray(row)
                        val filtered = ByteArray(outRow + 1)
                        val packed = ByteArray(1 shl 18)
                        fun drain() { while (true) { val n = deflater.deflate(packed); if (n <= 0) break; chunk(out, "IDAT".toByteArray(), packed, n) } }
                        var y0 = 0
                        while (y0 < outH) {
                            val n = minOf(band, outH - y0)
                            if (!turned) for (i in 0 until n) {
                                val y = y0 + i
                                pixels.position((if (q == 2) h - 1 - y else y) * row); pixels.get(line)
                                if (q == 0) System.arraycopy(line, 0, buffer, i * outRow, row)
                                else for (x in 0 until w) copy(line, (w - 1 - x) * pixel, buffer, i * outRow + x * pixel, pixel)
                            } else for (sy in 0 until h) {
                                // one clockwise: (sx, sy) goes to column h-1-sy, row sx; three: to column sy, row w-1-sx
                                pixels.position(sy * row); pixels.get(line)
                                val column = (if (q == 1) h - 1 - sy else sy) * pixel
                                for (i in 0 until n) copy(line, (if (q == 1) y0 + i else w - 1 - y0 - i) * pixel, buffer, i * outRow + column, pixel)
                            }
                            for (i in 0 until n) {
                                // each sample less the one to its left: small numbers, which pack well
                                val at = i * outRow
                                filtered[0] = 1
                                for (k in 0 until outRow) filtered[k + 1] =
                                    if (k < pixel) buffer[at + k] else (buffer[at + k] - buffer[at + k - pixel]).toByte()
                                deflater.setInput(filtered)
                                drain()
                            }
                            y0 += n
                        }
                        deflater.finish()
                        while (!deflater.finished()) drain()
                    } finally { deflater.end() }
                    out.write(after.toByteArray())
                    chunk(out, "IEND".toByteArray(), ByteArray(0))
                }
            }
        } finally { raw.delete() }
    }

    /** The picture's rows as they come out of the IDATs, their filters undone. */
    private class Rows(val map: java.nio.MappedByteBuffer, val row: Int, val pixel: Int, val height: Int) {
        private var line = ByteArray(row + 1)
        private var last = ByteArray(row + 1)
        private var got = 0
        private var y = 0
        private val input = ByteArray(1 shl 16)
        val complete get() = y == height

        fun take(d: DataInputStream, size: Int, inflater: Inflater) {
            var left = size
            while (left > 0) {
                val n = minOf(left, input.size)
                d.readFully(input, 0, n); left -= n
                inflater.setInput(input, 0, n)
                while (y < height) {
                    val k = inflater.inflate(line, got, line.size - got)
                    if (k == 0) break
                    got += k
                    if (got == line.size) finish()
                }
            }
        }

        private fun finish() {
            val a = line; val b = last; val p = pixel
            when (a[0].toInt()) {
                0 -> {}
                1 -> for (i in p + 1..row) a[i] = (a[i] + a[i - p]).toByte()
                2 -> for (i in 1..row) a[i] = (a[i] + b[i]).toByte()
                3 -> for (i in 1..row) a[i] = (a[i] + (((if (i > p) a[i - p].toInt() and 255 else 0) + (b[i].toInt() and 255)) shr 1)).toByte()
                4 -> for (i in 1..row) {
                    val l = if (i > p) a[i - p].toInt() and 255 else 0
                    val u = b[i].toInt() and 255
                    val c = if (i > p) b[i - p].toInt() and 255 else 0
                    val e = l + u - c
                    val dl = Math.abs(e - l); val du = Math.abs(e - u); val dc = Math.abs(e - c)
                    a[i] = (a[i] + (if (dl <= du && dl <= dc) l else if (du <= dc) u else c)).toByte()
                }
                else -> error("PNG 已损坏")
            }
            map.position(y * row); map.put(a, 1, row)
            line = b; last = a
            got = 0; y++
        }
    }

    private fun copy(from: ByteArray, a: Int, to: ByteArray, b: Int, n: Int) { for (k in 0 until n) to[b + k] = from[a + k] }
    private fun int(b: ByteArray, at: Int) = java.nio.ByteBuffer.wrap(b).getInt(at)
    private fun put(b: ByteArray, at: Int, v: Int) { java.nio.ByteBuffer.wrap(b).putInt(at, v) }

    private fun chunk(out: DataOutputStream, type: ByteArray, body: ByteArray, size: Int = body.size) {
        val crc = CRC32().apply { update(type); update(body, 0, size) }
        out.writeInt(size); out.write(type); out.write(body, 0, size); out.writeInt(crc.value.toInt())
    }
}
