package org.photoall.film.ui

/**
 * A QR Code (byte mode), after Project Nayuki's QR Code generator library (MIT License,
 * Copyright (c) Project Nayuki, https://www.nayuki.io/page/qr-code-generator-library): the
 * smallest version that holds the data at the given error correction, the mask with the
 * lowest penalty.
 */
class QrCode private constructor(val size: Int, private val modules: Array<BooleanArray>) {

    /** Dark at column [x], row [y] (outside: light). */
    operator fun get(x: Int, y: Int) = x in 0 until size && y in 0 until size && modules[y][x]

    /** Drawn black on white, [scale] px a module, with the 4-module quiet zone. */
    fun bitmap(scale: Int, dark: Int = 0xff000000.toInt(), light: Int = 0xffffffff.toInt()): android.graphics.Bitmap {
        val border = 4
        val side = size + border * 2
        val tinyPx = IntArray(side * side) { light }
        for (y in 0 until size) {
            val row = modules[y]
            val rowOff = (y + border) * side + border
            for (x in 0 until size) if (row[x]) tinyPx[rowOff + x] = dark
        }
        val tiny = android.graphics.Bitmap.createBitmap(tinyPx, side, side, android.graphics.Bitmap.Config.ARGB_8888)
        if (scale <= 1) return tiny
        val n = side * scale
        val scaled = android.graphics.Bitmap.createScaledBitmap(tiny, n, n, false)
        if (scaled !== tiny) tiny.recycle()
        return scaled
    }

    enum class Ecc(val formatBits: Int) { L(1), M(0), Q(3), H(2) }

    companion object {
        fun encode(text: String, ecc: Ecc = Ecc.M) = encode(text.toByteArray(Charsets.UTF_8), ecc)

        /** [data] in byte mode; throws when even version 40 cannot hold it. */
        fun encode(data: ByteArray, ecc: Ecc = Ecc.M): QrCode {
            var version = 1
            while (true) {
                val used = 4 + (if (version < 10) 8 else 16) + data.size * 8
                if (used <= dataCodewords(version, ecc) * 8) break
                require(version < 40) { "数据太长，二维码装不下" }
                version++
            }
            val bits = Bits()
            bits.add(4, 4) // byte mode
            bits.add(data.size, if (version < 10) 8 else 16)
            for (b in data) bits.add(b.toInt() and 0xff, 8)
            val capacity = dataCodewords(version, ecc) * 8
            bits.add(0, minOf(4, capacity - bits.size))
            bits.add(0, (8 - bits.size % 8) % 8)
            var pad = 0xEC
            while (bits.size < capacity) { bits.add(pad, 8); pad = pad xor (0xEC xor 0x11) }
            val codewords = ByteArray(bits.size / 8)
            for (i in 0 until bits.size) if (bits[i]) codewords[i ushr 3] = (codewords[i ushr 3].toInt() or (1 shl (7 - (i and 7)))).toByte()
            return Builder(version, ecc).build(codewords)
        }

        private val ECC_PER_BLOCK = arrayOf(
            intArrayOf(-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
            intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
            intArrayOf(-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
            intArrayOf(-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        )
        private val BLOCKS = arrayOf(
            intArrayOf(-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25),
            intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
            intArrayOf(-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68),
            intArrayOf(-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81),
        )

        private fun rawModules(v: Int): Int {
            var r = (16 * v + 128) * v + 64
            if (v >= 2) {
                val n = v / 7 + 2
                r -= (25 * n - 10) * n - 55
                if (v >= 7) r -= 36
            }
            return r
        }

        private fun dataCodewords(v: Int, e: Ecc) = rawModules(v) / 8 - ECC_PER_BLOCK[e.ordinal][v] * BLOCKS[e.ordinal][v]

        private val GF_EXP = IntArray(512)
        private val GF_LOG = IntArray(256)

        init {
            var v = 1
            for (i in 0 until 255) {
                GF_EXP[i] = v
                GF_EXP[i + 255] = v
                GF_LOG[v] = i
                v = v shl 1
                if (v >= 256) v = v xor 0x11D
            }
        }

        private fun gfMul(x: Int, y: Int): Int {
            if (x == 0 || y == 0) return 0
            return GF_EXP[GF_LOG[x] + GF_LOG[y]]
        }

        private fun rsDivisor(degree: Int): IntArray {
            val r = IntArray(degree); r[degree - 1] = 1
            var root = 1
            repeat(degree) {
                for (j in r.indices) {
                    r[j] = gfMul(r[j], root)
                    if (j + 1 < r.size) r[j] = r[j] xor r[j + 1]
                }
                root = gfMul(root, 2)
            }
            return r
        }

        private fun rsRemainder(data: ByteArray, div: IntArray): IntArray {
            val r = IntArray(div.size)
            for (b in data) {
                val f = (b.toInt() and 0xff) xor r[0]
                System.arraycopy(r, 1, r, 0, r.size - 1); r[r.size - 1] = 0
                for (i in r.indices) r[i] = r[i] xor gfMul(div[i], f)
            }
            return r
        }
    }

    private class Bits {
        private var data = BooleanArray(256)
        var size = 0; private set
        operator fun get(i: Int) = data[i]
        fun add(value: Int, n: Int) {
            for (i in n - 1 downTo 0) {
                if (size == data.size) data = data.copyOf(size * 2)
                data[size++] = ((value ushr i) and 1) != 0
            }
        }
    }

    private class Builder(val version: Int, val ecc: Ecc) {
        val size = version * 4 + 17
        val m = Array(size) { BooleanArray(size) }
        val fn = Array(size) { BooleanArray(size) }

        fun set(x: Int, y: Int, dark: Boolean) { m[y][x] = dark; fn[y][x] = true }

        fun build(data: ByteArray): QrCode {
            functionPatterns()
            codewords(interleave(data))
            var best = 0; var bestPenalty = Int.MAX_VALUE
            for (mask in 0 until 8) {
                applyMask(mask); formatBits(mask)
                val p = penalty()
                if (p < bestPenalty) { bestPenalty = p; best = mask }
                applyMask(mask) // undo
            }
            applyMask(best); formatBits(best)
            return QrCode(size, m)
        }

        fun functionPatterns() {
            for (i in 0 until size) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
            finder(3, 3); finder(size - 4, 3); finder(3, size - 4)
            val a = alignments(); val n = a.size
            for (i in 0 until n) for (j in 0 until n) {
                if ((i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0)) continue
                alignment(a[i], a[j])
            }
            formatBits(0)
            versionBits()
        }

        fun finder(x: Int, y: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                val xx = x + dx; val yy = y + dy
                if (xx in 0 until size && yy in 0 until size) set(xx, yy, d != 2 && d != 4)
            }
        }

        fun alignment(x: Int, y: Int) {
            for (dy in -2..2) for (dx in -2..2) set(x + dx, y + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }

        fun alignments(): IntArray {
            if (version == 1) return IntArray(0)
            val n = version / 7 + 2
            val step = (version * 8 + n * 3 + 5) / (n * 4 - 4) * 2
            val r = IntArray(n); r[0] = 6
            var pos = size - 7
            for (i in n - 1 downTo 1) { r[i] = pos; pos -= step }
            return r
        }

        fun formatBits(mask: Int) {
            val data = (ecc.formatBits shl 3) or mask
            var rem = data
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val bits = ((data shl 10) or rem) xor 0x5412
            fun bit(i: Int) = ((bits ushr i) and 1) != 0
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
            for (i in 9 until 15) set(14 - i, 8, bit(i))
            for (i in 0 until 8) set(size - 1 - i, 8, bit(i))
            for (i in 8 until 15) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true)
        }

        fun versionBits() {
            if (version < 7) return
            var rem = version
            repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
            val bits = (version.toLong() shl 12) or rem.toLong()
            for (i in 0 until 18) {
                val bit = ((bits ushr i) and 1L) != 0L
                val a = size - 11 + i % 3; val b = i / 3
                set(a, b, bit); set(b, a, bit)
            }
        }

        fun interleave(data: ByteArray): ByteArray {
            val blocks = BLOCKS[ecc.ordinal][version]
            val eccLen = ECC_PER_BLOCK[ecc.ordinal][version]
            val raw = rawModules(version) / 8
            val shortBlocks = blocks - raw % blocks
            val shortLen = raw / blocks
            val div = rsDivisor(eccLen)
            val out = ArrayList<ByteArray>()
            var k = 0
            for (i in 0 until blocks) {
                val dat = data.copyOfRange(k, k + shortLen - eccLen + (if (i < shortBlocks) 0 else 1))
                k += dat.size
                val block = dat.copyOf(shortLen + 1)
                val e = rsRemainder(dat, div)
                for (j in e.indices) block[block.size - eccLen + j] = e[j].toByte()
                out += block
            }
            val result = ByteArray(raw)
            var n = 0
            for (i in 0 until out[0].size) for (j in out.indices) {
                if (i != shortLen - eccLen || j >= shortBlocks) result[n++] = out[j][i]
            }
            return result
        }

        fun codewords(data: ByteArray) {
            var i = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (vert in 0 until size) for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!fn[y][x] && i < data.size * 8) {
                        m[y][x] = ((data[i ushr 3].toInt() ushr (7 - (i and 7))) and 1) != 0
                        i++
                    }
                }
                right -= 2
            }
        }

        fun applyMask(mask: Int) {
            for (y in 0 until size) for (x in 0 until size) {
                if (fn[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (x / 3 + y / 2) % 2 == 0
                    5 -> x * y % 2 + x * y % 3 == 0
                    6 -> (x * y % 2 + x * y % 3) % 2 == 0
                    else -> ((x + y) % 2 + x * y % 3) % 2 == 0
                }
                if (invert) m[y][x] = !m[y][x]
            }
        }

        /** Runs of one colour, 2x2 blocks and the dark share (the finder-like rule left out). */
        fun penalty(): Int {
            var p = 0
            for (y in 0 until size) {
                var run = 1
                for (x in 1 until size) {
                    if (m[y][x] == m[y][x - 1]) { run++; if (run == 5) p += 3 else if (run > 5) p++ } else run = 1
                }
            }
            for (x in 0 until size) {
                var run = 1
                for (y in 1 until size) {
                    if (m[y][x] == m[y - 1][x]) { run++; if (run == 5) p += 3 else if (run > 5) p++ } else run = 1
                }
            }
            for (y in 0 until size - 1) for (x in 0 until size - 1) {
                val c = m[y][x]
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) p += 3
            }
            var dark = 0
            for (row in m) for (b in row) if (b) dark++
            val total = size * size
            val k = (kotlin.math.abs(dark * 20 - total * 10) + total - 1) / total - 1
            p += maxOf(0, k) * 10
            return p
        }
    }
}
