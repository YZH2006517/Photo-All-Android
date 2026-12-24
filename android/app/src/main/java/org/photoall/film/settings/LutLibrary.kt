package org.photoall.film.settings

import android.content.Context
import android.net.Uri
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The creative LUTs: the bundled ones (assets/luts) and the user's own.
 *
 * Bundled: first the CCD compact cameras of Marcs Digicam Emulator (MIT, converted by
 * tools/convert_digicam.py), then Editor Hub's CC0 looks (tools/convert_editorhub.py), then
 * the retro camera looks of ganjmeng/dazz-retro-camera (MIT, tools/convert_dazzretro.py) -
 * together the manifest's "leading" count - then the film emulations converted from the
 * NatronGitHub/clut HaldCLUT presets (CC BY-SA 4.0). After them the
 * user's imported 3D LUTs (.cube), kept in files/luts. Index 0 is "no LUT"; entry
 * i is luts[i - 1]. Every table is 33^3 RGB8, red fastest, sRGB in and out.
 */
object LutLibrary {
    /**
     * [hidden]: out of the lists, still there for the presets and photos that name it (the print
     * films' gamut-mapping variants, alike to the eye). [was]: the name it had before.
     */
    class Lut(val id: String, val label: String, val group: String, val user: Boolean = false,
              val hidden: Boolean = false, val was: String? = null)

    const val USER_GROUP = "我的"

    @Volatile var version = 0
        private set
    @Volatile private var builtin: List<Lut> = emptyList()
    @Volatile private var mine: List<Lut> = emptyList()
    private val luts get() = builtin + mine
    var size = 33
        private set
    /** How many bundled LUTs were put ahead of the film LUTs (indexes shift by this). */
    var leading = 0
        private set
    private val cache = LruCache<String, ByteArray>(8)

    @Synchronized
    fun load(context: Context) {
        if (builtin.isNotEmpty()) return
        val json = JSONObject(context.assets.open("luts/manifest.json").bufferedReader().use { it.readText() })
        size = json.optInt("size", 33)
        leading = json.optInt("leading", json.optInt("camera", 0))
        val array = json.getJSONArray("luts")
        builtin = List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Lut(o.getString("id"), o.getString("label"), o.getString("group"), hidden = o.optBoolean("hidden"), was = o.optString("was").ifEmpty { null })
        }
        mine = readMine(context)
        migrate(context)
    }

    /**
     * Entries put ahead of others shift every index after them: the LUT chosen before follows.
     * "leading" is the shift the stored choice already has from the CCD and retro LUTs (one
     * build had 22, marked by order 2); "tail" how many made-in-code looks (录像带, 套色印刷;
     * now in the album's editor instead) sat ahead of the user's own LUTs in a test build.
     */
    private fun migrate(context: Context) {
        val prefs = context.getSharedPreferences("luts", Context.MODE_PRIVATE)
        val store = SettingsStore(context)
        val tail = 0
        val applied = prefs.getInt("leading", if (prefs.getInt("order", 1) >= 2) 22 else 0)
        if (applied != leading) {
            val chosen = store[Settings.LUT].toInt()
            if (chosen > applied) store[Settings.LUT] = (chosen - applied + leading).toFloat()
            else if (chosen > 0) { store[Settings.LUT] = 0f; store[Settings.LUT_ON] = 0f }
        }
        val tailWas = prefs.getInt("tail", 0)
        if (tailWas != tail) {
            val chosen = store[Settings.LUT].toInt()
            if (chosen > builtin.size - tail + tailWas) store[Settings.LUT] = (chosen - tailWas + tail).toFloat()
            // one of those looks itself: gone, so no LUT
            else if (chosen > builtin.size - tail) { store[Settings.LUT] = 0f; store[Settings.LUT_ON] = 0f }
        }
        prefs.edit().putInt("leading", leading).putInt("tail", tail).putInt("order", 3).apply()
        // Reconcile active LUT by stable string ID so future bundled LUT additions/reorders never shift user LUTs
        store.reconcileLutId()
    }

    val count: Int get() = luts.size + 1

    /**
     * The indexes offered in the lists, in order (0, no LUT, not among them): all but the hidden
     * ones; of those, one the user keeps in 收藏 or has on now ([chosen]) stays.
     */
    fun listed(context: Context, chosen: Int = 0): List<Int> {
        val kept = favouritePrefs(context).getStringSet("ids", emptySet())!!
        return luts.indices.filter { i -> val l = luts[i]; !l.hidden || i + 1 == chosen || l.id in kept }.map { it + 1 }
    }

    /** Every name a LUT has or had (a photo's saved recipe says the one of its day). */
    fun knownNames(): Set<String> = luts.flatMap { listOfNotNull(it.label, it.was) }.toSet()

    /** Display name for a selection index (0 = none). */
    fun name(index: Int): String = luts.getOrNull(index - 1)?.label ?: "无 LUT"
    fun group(index: Int): String = luts.getOrNull(index - 1)?.group ?: ""
    fun isUser(index: Int): Boolean = luts.getOrNull(index - 1)?.user == true

    /** The family shown first in the LUT sheet: the LUTs the user keeps at hand. */
    const val FAVOURITES = "收藏"

    private fun favouritePrefs(context: Context) = context.getSharedPreferences("lut_favourites", Context.MODE_PRIVATE)

    /** Whether the LUT at [index] is kept in 收藏 (by its id, so imports and deletions don't shift it). */
    fun isFavourite(context: Context, index: Int): Boolean {
        val id = luts.getOrNull(index - 1)?.id ?: return false
        return favouritePrefs(context).getStringSet("ids", emptySet())!!.contains(id)
    }

    /** Into 收藏, or out of it if it was there; the new state. */
    fun toggleFavourite(context: Context, index: Int): Boolean {
        val id = luts.getOrNull(index - 1)?.id ?: return false
        val prefs = favouritePrefs(context)
        val ids = prefs.getStringSet("ids", emptySet())!!.toMutableSet()
        val now = ids.add(id) || run { ids.remove(id); false }
        prefs.edit().putStringSet("ids", ids).apply()
        return now
    }

    /** The CCD camera behind a selection index ("compact2004"), or null for any other LUT. */
    fun digicam(index: Int): String? = luts.getOrNull(index - 1)?.id?.takeIf { it.startsWith("digicam/") }?.removePrefix("digicam/")

    /** The id of the entry at a selection index ("vhs/home"), or null for none. */
    fun id(index: Int): String? = luts.getOrNull(index - 1)?.id

    /** The index of the entry with this id (0 if there is none). */
    fun indexOf(id: String): Int = luts.indexOfFirst { it.id == id } + 1

    /** Every selectable entry as "group · label" (index 0 first). */
    fun entries(): List<String> = listOf("无 LUT") + luts.map { "${it.group} · ${it.label}" }

    /** The table for a selection index, or null for none. */
    fun table(context: Context, index: Int): ByteArray? {
        val lut = luts.getOrNull(index - 1) ?: return null
        cache.get(lut.id)?.let { return it }
        val bytes = if (lut.user) File(dir(context), "${lut.id}.rgb").readBytes()
            else runCatching { unpack(context.assets.open("luts/${lut.id}.rgbz").use { it.readBytes() }) }
                .getOrElse { context.assets.open("luts/${lut.id}.rgb").use { it.readBytes() } }
        cache.put(lut.id, bytes)
        return bytes
    }

    /**
     * A packed LUT (tools/pack_luts.py: "LZ" 1 N, then the raw-deflated differences along red,
     * then along green) back to its N^3 RGB bytes, exactly as they were.
     */
    private fun unpack(data: ByteArray): ByteArray {
        require(data.size > 4 && data[0] == 'L'.code.toByte() && data[1] == 'Z'.code.toByte() && data[2] == 1.toByte())
        val n = data[3].toInt() and 0xff
        val row = n * 3
        val out = ByteArray(n * n * n * 3)
        val inflater = java.util.zip.Inflater(true)
        try {
            inflater.setInput(data, 4, data.size - 4)
            var at = 0
            while (at < out.size) {
                val got = inflater.inflate(out, at, out.size - at)
                if (got == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) break
                at += got
            }
            require(at == out.size)
        } finally { inflater.end() }
        // along green: each row plus the one before it; then along red: each texel plus the one before
        for (plane in 0 until n) {
            val p0 = plane * n * row
            for (g in 1 until n) {
                val r0 = p0 + g * row
                for (k in 0 until row) out[r0 + k] = (out[r0 + k] + out[r0 - row + k]).toByte()
            }
            for (g in 0 until n) {
                val r0 = p0 + g * row
                for (k in 3 until row) out[r0 + k] = (out[r0 + k] + out[r0 + k - 3]).toByte()
            }
        }
        return out
    }

    // ---- the user's own -----------------------------------------------------------------------

    private fun dir(context: Context) = File(context.filesDir, "luts").apply { mkdirs() }

    private fun readMine(context: Context): List<Lut> = runCatching {
        val a = JSONArray(File(dir(context), "mine.json").readText())
        List(a.length()) { i -> a.getJSONObject(i).let { Lut(it.getString("id"), it.getString("label"), USER_GROUP, user = true) } }
    }.getOrDefault(emptyList())

    private fun writeMine(context: Context) {
        val a = JSONArray()
        for (l in mine) a.put(JSONObject().put("id", l.id).put("label", l.label))
        File(dir(context), "mine.json").writeText(a.toString())
    }

    /**
     * What a LUT expects as input. Camera LUTs are mostly made for a log recording: the
     * photo (sRGB, its linear light taken as the scene's, grey at 0.18) is then turned into
     * that camera's gamut and log curve first, and the LUT's Rec.709 (BT.1886) output back
     * into sRGB.
     */
    enum class Input(val label: String, val hint: Regex?) {
        DISPLAY("普通照片（Rec.709 / sRGB）", null),
        VLOG("松下 V-Log / V-Gamut", Regex("(?i)v[-_ ]?log")),
        SLOG3("索尼 S-Log3 / S-Gamut3.Cine", Regex("(?i)s[-_ ]?log ?3")),
        FLOG2("富士 F-Log2 / F-Gamut", Regex("(?i)f[-_ ]?log ?2(?!c)")),
        NLOG("尼康 N-Log / BT.2020", Regex("(?i)n[-_ ]?log")),
        LOGC3("ARRI LogC3 / Wide Gamut 3", Regex("(?i)log ?c ?3|logc(?!4)|alexa")),
        ;

        companion object {
            /** A guess from the file's name and title (V-Log LUTs usually say so). */
            fun guess(name: String): Input = entries.firstOrNull { it.hint?.containsMatchIn(name) == true } ?: DISPLAY
        }
    }

    private fun srgbToLinear(v: Float) = if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    private fun linearToSrgb(v: Float): Float {
        val x = v.coerceIn(0f, 1f)
        return if (x <= 0.0031308f) x * 12.92f else (1.055 * Math.pow(x.toDouble(), 1 / 2.4) - 0.055).toFloat()
    }

    /** Linear Rec.709 / sRGB primaries to [primaries] (xy of R, G, B; D65 white), as a 3x3 row-major matrix. */
    private fun fromRec709(primaries: FloatArray): FloatArray {
        fun toXyz(p: FloatArray): DoubleArray {
            val xr = p[0].toDouble(); val yr = p[1].toDouble(); val xg = p[2].toDouble(); val yg = p[3].toDouble()
            val xb = p[4].toDouble(); val yb = p[5].toDouble()
            val m = doubleArrayOf(xr / yr, xg / yg, xb / yb, 1.0, 1.0, 1.0, (1 - xr - yr) / yr, (1 - xg - yg) / yg, (1 - xb - yb) / yb)
            val w = doubleArrayOf(0.3127 / 0.3290, 1.0, (1 - 0.3127 - 0.3290) / 0.3290)
            val s = solve(m, w)
            return DoubleArray(9) { i -> m[i] * s[i % 3] }
        }
        val a = toXyz(floatArrayOf(0.64f, 0.33f, 0.30f, 0.60f, 0.15f, 0.06f))
        val b = invert(toXyz(primaries))
        return FloatArray(9) { i -> (0..2).sumOf { k -> b[i / 3 * 3 + k] * a[k * 3 + i % 3] }.toFloat() }
    }

    private fun invert(m: DoubleArray): DoubleArray {
        val d = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
        return doubleArrayOf(
            (m[4] * m[8] - m[5] * m[7]) / d, (m[2] * m[7] - m[1] * m[8]) / d, (m[1] * m[5] - m[2] * m[4]) / d,
            (m[5] * m[6] - m[3] * m[8]) / d, (m[0] * m[8] - m[2] * m[6]) / d, (m[2] * m[3] - m[0] * m[5]) / d,
            (m[3] * m[7] - m[4] * m[6]) / d, (m[1] * m[6] - m[0] * m[7]) / d, (m[0] * m[4] - m[1] * m[3]) / d)
    }

    private fun solve(m: DoubleArray, v: DoubleArray): DoubleArray {
        val i = invert(m)
        return DoubleArray(3) { r -> i[r * 3] * v[0] + i[r * 3 + 1] * v[1] + i[r * 3 + 2] * v[2] }
    }

    /** The photo's colour [rgb] (sRGB-encoded) as the camera's log signal for [input]. */
    private fun encodeFor(input: Input, rgb: FloatArray, matrix: FloatArray?): FloatArray {
        if (input == Input.DISPLAY) return rgb
        val lin = FloatArray(3) { srgbToLinear(rgb[it]) }
        val g = FloatArray(3) { r -> matrix!![r * 3] * lin[0] + matrix[r * 3 + 1] * lin[1] + matrix[r * 3 + 2] * lin[2] }
        return FloatArray(3) { k ->
            val x = g[k].toDouble()
            when (input) {
                Input.VLOG -> if (x < 0.01) 5.6 * x + 0.125 else 0.241514 * Math.log10(x + 0.00873) + 0.598206
                Input.SLOG3 -> if (x >= 0.01125) (420 + Math.log10((x + 0.01) / 0.19) * 261.5) / 1023
                    else (x * (171.2102946929 - 95) / 0.01125 + 95) / 1023
                Input.FLOG2 -> if (x >= 0.000889) 0.245281 * Math.log10(5.555556 * x + 0.064829) + 0.384316
                    else 8.799461 * x + 0.092864
                Input.NLOG -> if (x < 0.328) 650 * Math.cbrt(maxOf(x + 0.0075, 0.0)) / 1023 else (150 * Math.log(x) + 619) / 1023
                Input.LOGC3 -> if (x > 0.010591) 0.247190 * Math.log10(5.555556 * x + 0.052272) + 0.385537
                    else 5.367655 * x + 0.092809
                Input.DISPLAY -> x
            }.toFloat()
        }
    }

    private fun primariesOf(input: Input) = when (input) {
        Input.VLOG -> floatArrayOf(0.730f, 0.280f, 0.165f, 0.840f, 0.100f, -0.030f)
        Input.SLOG3 -> floatArrayOf(0.766f, 0.275f, 0.225f, 0.800f, 0.089f, -0.087f)
        Input.FLOG2, Input.NLOG -> floatArrayOf(0.708f, 0.292f, 0.170f, 0.797f, 0.131f, 0.046f) // BT.2020
        Input.LOGC3 -> floatArrayOf(0.6840f, 0.3130f, 0.2210f, 0.8480f, 0.0861f, -0.1020f)
        Input.DISPLAY -> null
    }

    /**
     * Reads a 3D LUT in Adobe / Resolve .cube form (any size, DOMAIN_MIN / MAX or
     * LUT_3D_INPUT_RANGE honoured), resamples it to 33^3 (through [input]'s log encoding
     * for a camera LUT) and adds it to the user's LUTs. Returns its selection index. Call
     * off the main thread.
     */
    /** A text file's bytes: UTF-8 (a BOM dropped) when they are valid UTF-8, else GB18030 (GBK, GB2312). */
    private fun decodeText(bytes: ByteArray): String {
        val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        val body = java.nio.ByteBuffer.wrap(bytes, start, bytes.size - start)
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(body).toString()
        }.getOrElse { String(bytes, start, bytes.size - start, java.nio.charset.Charset.forName("GB18030")) }
    }

    fun hasUserLuts(): Boolean = mine.isNotEmpty()

    @Synchronized
    fun reloadMine(context: Context) {
        if (builtin.isEmpty()) load(context)
        else mine = readMine(context)
    }

    fun importCube(context: Context, uri: Uri, fallbackName: String, input: Input = Input.DISPLAY): Int {
        // a .cube from a Chinese tool often writes its TITLE in GBK: read as UTF-8 only if it is
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        return importCubeBytes(context, bytes, fallbackName, input)
    }

    fun importCubeBytes(context: Context, bytes: ByteArray, fallbackName: String, input: Input = Input.DISPLAY, replaceSameName: Boolean = false): Int =
        importCubeText(context, decodeText(bytes), fallbackName, input, replaceSameName)

    @Synchronized
    fun importCubeText(context: Context, cubeText: String, fallbackName: String, input: Input = Input.DISPLAY, replaceSameName: Boolean = false): Int {
        load(context)
        var n = 0
        var title: String? = null
        val lo = floatArrayOf(0f, 0f, 0f)
        val hi = floatArrayOf(1f, 1f, 1f)
        var values = FloatArray(0)
        var at = 0
        cubeText.lineSequence().let { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val first = line[0]
                if (first.isLetter()) {
                    val parts = line.split(Regex("\\s+"))
                    when (parts[0].uppercase()) {
                        "TITLE" -> title = line.substringAfter("TITLE").trim().trim('"').ifBlank { null }
                        "LUT_3D_SIZE" -> { n = parts[1].toInt(); values = FloatArray(n * n * n * 3) }
                        "LUT_1D_SIZE" -> error("这是 1D LUT，只支持 3D LUT")
                        "DOMAIN_MIN" -> for (k in 0..2) lo[k] = parts[k + 1].toFloat()
                        "DOMAIN_MAX" -> for (k in 0..2) hi[k] = parts[k + 1].toFloat()
                        "LUT_3D_INPUT_RANGE" -> { lo.fill(parts[1].toFloat()); hi.fill(parts[2].toFloat()) }
                    }
                    continue
                }
                if (n == 0) error("缺少 LUT_3D_SIZE")
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 3 || at + 3 > values.size) continue
                for (k in 0..2) values[at++] = parts[k].toFloat()
            }
        }
        if (n < 2 || at != values.size) error("文件不完整（${at / 3} / ${n * n * n} 个点）")
        val out = ByteArray(33 * 33 * 33 * 3)
        var o = 0
        fun cell(r: Int, g: Int, b: Int, k: Int) = values[((b * n + g) * n + r) * 3 + k]
        val matrix = primariesOf(input)?.let { fromRec709(it) }
        for (bi in 0 until 33) for (gi in 0 until 33) for (ri in 0 until 33) {
            val signal = encodeFor(input, floatArrayOf(ri / 32f, gi / 32f, bi / 32f), matrix)
            val pos = FloatArray(3) { k ->
                ((signal[k] - lo[k]) / (hi[k] - lo[k]) * (n - 1)).coerceIn(0f, (n - 1).toFloat())
            }
            val i0 = IntArray(3) { minOf(pos[it].toInt(), n - 2) }
            val f = FloatArray(3) { pos[it] - i0[it] }
            for (k in 0..2) {
                var v = 0f
                for (dr in 0..1) for (dg in 0..1) for (db in 0..1) {
                    val w = (if (dr == 1) f[0] else 1 - f[0]) * (if (dg == 1) f[1] else 1 - f[1]) * (if (db == 1) f[2] else 1 - f[2])
                    v += w * cell(i0[0] + dr, i0[1] + dg, i0[2] + db, k)
                }
                // a log LUT's output is Rec.709 for a BT.1886 (2.4) display: into sRGB
                if (input != Input.DISPLAY) v = linearToSrgb(Math.pow(v.coerceIn(0f, 1f).toDouble(), 2.4).toFloat())
                out[o++] = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            }
        }
        // a title that still will not read (an encoding we don't know): the file's own name
        val label = (title?.takeIf { t -> t.none { it == '\uFFFD' || (it.isISOControl()) } }
            ?: fallbackName.substringBeforeLast('.')).trim().ifBlank { "我的 LUT" }.take(40)
        val existing = if (replaceSameName) mine.firstOrNull { it.label == label } else null
        if (existing != null) {
            File(dir(context), "${existing.id}.rgb").writeBytes(out)
            cache.remove(existing.id)
            version++
            return indexOf(existing.id)
        }
        var seq = System.currentTimeMillis()
        while (mine.any { it.id == "user_$seq" }) seq++
        val id = "user_$seq"
        File(dir(context), "$id.rgb").writeBytes(out)
        mine = mine + Lut(id, label, USER_GROUP, user = true)
        writeMine(context)
        version++
        return count - 1
    }

    /** Gives one of the user's LUTs a new name (its file, place and 收藏 stay); false when it can't. */
    fun rename(context: Context, index: Int, label: String): Boolean {
        val lut = luts.getOrNull(index - 1)?.takeIf { it.user } ?: return false
        val name = label.trim().take(40)
        if (name.isEmpty()) return false
        mine = mine.map { if (it.id == lut.id) Lut(it.id, name, USER_GROUP, user = true) else it }
        writeMine(context)
        version++
        return true
    }

    /** Removes one of the user's LUTs; reconciles active LUT selection by stable ID. */
    fun delete(context: Context, index: Int) {
        val lut = luts.getOrNull(index - 1)?.takeIf { it.user } ?: return
        File(dir(context), "${lut.id}.rgb").delete()
        cache.remove(lut.id)
        mine = mine.filter { it.id != lut.id }
        writeMine(context)
        version++
        SettingsStore(context).reconcileLutId()
    }
}
