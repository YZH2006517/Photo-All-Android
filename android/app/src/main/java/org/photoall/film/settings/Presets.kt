package org.photoall.film.settings

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shooting presets: chosen parts of the look and the exposure, kept under a name, put back in
 * one tap (or by sliding onto it from a long press on the tools capsule). A preset holds only
 * the parts ticked when it was saved, and putting it back changes only those. Never in a
 * preset: the device, screen and storage settings (theme, haptics, RAW and its keeping, size
 * and quality, the viewfinder's own display, guides, focus, flash mode, the reel, the retired
 * HDR+). Kept as JSON in their own preferences.
 */
object Presets {
    private const val PREFS = "presets"
    private const val KEY = "list"
    private const val LAST_PARTS = "last_parts"

    /** What a preset never touches. */
    private val EXCLUDED = setOf(
        Settings.THEME, Settings.HAPTICS, Settings.FRAME_AUTO,
        Settings.RAW, Settings.KEEP_RAW, Settings.FRONT_MIRROR, Settings.JPEG_LUT, Settings.PRIVATE_PHOTOS, Settings.LONG_EDGE, Settings.JPEG_QUALITY,
        Settings.FINDER_EV, Settings.FINDER_LUT, Settings.FINDER_SOFT, Settings.FINDER_SAT, Settings.FINDER_GRAIN,
        Settings.REEL_ON, Settings.REEL_BEFORE, Settings.REEL_AFTER,
        Settings.FLASH, Settings.FLICKER, Settings.GUIDES, Settings.HISTOGRAM, Settings.PEAKING,
        Settings.FOCUS, Settings.FOCUS_DISTANCE,
    )

    /** The parts a preset may hold, in the order they are offered. */
    enum class Part(val label: String) { FILM("胶片"), PAPER("相纸"), LUT("LUT 与强度"), DEVELOP("冲洗参数"), EXPOSURE("曝光与测光"), DENOISE("降噪"), FRAME("边框") }

    private val PART_KEYS: Map<Part, Set<String>> = mapOf(
        Part.FILM to setOf(Settings.FILM_ON, "film", Settings.LAB),
        Part.PAPER to setOf(Settings.PRINT_ON, "paper"),
        Part.LUT to setOf(Settings.LUT, Settings.LUT_ON, Settings.LUT_STRENGTH),
        Part.EXPOSURE to setOf(Settings.MANUAL, Settings.ISO, Settings.SHUTTER, Settings.WHITE_BALANCE, Settings.METERING,
            Settings.RAW_EV, Settings.FILM_ISO, Settings.SOFT_3A, Settings.HIGHLIGHT,
            Settings.FLASH_UNDER, Settings.FLASH_FILL, Settings.FLASH_WHITE),
        Part.DENOISE to setOf(Settings.CHROMA_NR, Settings.RAW_DENOISE),
        Part.FRAME to setOf(Settings.FRAME, Settings.FRAME_TEXT, Settings.FRAME_DATE, Settings.FRAME_INFO, Settings.FRAME_DEVICE, Settings.FRAME_RECIPE),
    )

    /** Every key a preset may keep. */
    val keys: List<String> by lazy { Settings.all.map { it.key }.filter { it !in EXCLUDED } }

    /** The part a key belongs to: the development parameters are everything not named. */
    fun partOf(key: String): Part = PART_KEYS.entries.firstOrNull { key in it.value }?.key ?: Part.DEVELOP

    /**
     * A preset: its values and stable string IDs for film stock / photo paper / LUT (immune to
     * catalog reordering or bundled LUT additions).
     */
    class Preset(
        val name: String,
        val created: Long,
        val values: Map<String, Float>,
        val filmId: String? = null,
        val paperId: String? = null,
        val lutId: String? = null,
        val lutLabel: String? = null,
        val lutUser: Boolean = false,
    ) {
        /** The parts this preset holds. */
        val parts: Set<Part> get() = values.keys.map { partOf(it) }.toSet()
    }

    private fun buildPreset(name: String, created: Long, values: Map<String, Float>): Preset {
        val filmIdx = values["film"]?.toInt()
        val paperIdx = values["paper"]?.toInt()
        val lutIdx = values[Settings.LUT]?.toInt() ?: 0
        val lutActive = (values[Settings.LUT_ON] ?: 0f) >= 0.5f && lutIdx > 0
        return Preset(
            name = name,
            created = created,
            values = values,
            filmId = filmIdx?.let { org.photoall.film.engine.FilmEngine.filmStocks.getOrNull(it) },
            paperId = paperIdx?.let { org.photoall.film.engine.FilmEngine.papers.getOrNull(it) },
            lutId = if (lutIdx > 0) LutLibrary.id(lutIdx) else null,
            lutLabel = if (lutActive || lutIdx > 0) LutLibrary.name(lutIdx) else null,
            lutUser = lutIdx > 0 && LutLibrary.isUser(lutIdx),
        )
    }

    fun list(context: Context): List<Preset> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, null) ?: return emptyList()
        val items = runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val v = o.optJSONObject("values") ?: return@mapNotNull null
                val values = HashMap<String, Float>()
                for (k in v.keys()) values[k] = v.optDouble(k).toFloat()
                // kept before the made film's id counted as the film's: without the film, not its
                if ("film" !in values) values.remove(Settings.LAB)
                Preset(
                    name = o.optString("name", "预设"),
                    created = o.optLong("created"),
                    values = values,
                    filmId = o.optString("filmId").ifEmpty { null },
                    paperId = o.optString("paperId").ifEmpty { null },
                    lutId = o.optString("lutId").ifEmpty { null },
                    lutLabel = o.optString("lutLabel").ifEmpty { null },
                    lutUser = o.optBoolean("lutUser", false),
                )
            }
        }.getOrDefault(emptyList())
        if (!sp.getBoolean("migrated_scatter_ref_scale_v1", false)) {
            sp.edit().putBoolean("migrated_scatter_ref_scale_v1", true).apply()
            var changed = false
            val migrated = items.map { p ->
                val old = p.values["scat amt"] ?: return@map p
                changed = true
                val next = HashMap(p.values)
                next["scat amt"] = (old * 5f).coerceIn(0f, 1f)
                Preset(p.name, p.created, next, p.filmId, p.paperId, p.lutId, p.lutLabel, p.lutUser)
            }
            if (changed) {
                write(context, migrated)
                return migrated
            }
        }
        return items
    }

    private fun write(context: Context, presets: List<Preset>) {
        val array = JSONArray()
        for (p in presets) array.put(JSONObject().apply {
            put("name", p.name); put("created", p.created)
            put("values", JSONObject().apply { for ((k, v) in p.values) put(k, v.toDouble()) })
            p.filmId?.let { put("filmId", it) }
            p.paperId?.let { put("paperId", it) }
            p.lutId?.let { put("lutId", it) }
            p.lutLabel?.let { put("lutLabel", it) }
            if (p.lutUser) put("lutUser", true)
        })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    /** The parts ticked the last time a preset was saved (all of them the first time). */
    fun lastParts(context: Context): Set<Part> {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(LAST_PARTS, null)
            ?: return Part.values().toSet()
        return Part.values().filter { it.name in saved }.toSet().ifEmpty { Part.values().toSet() }
    }

    /** The settings as they are now, in [parts]. */
    fun capture(store: SettingValues, parts: Set<Part> = Part.values().toSet()): Map<String, Float> =
        keys.filter { partOf(it) in parts }.associateWith { store[it] }

    fun add(context: Context, name: String, store: SettingValues, parts: Set<Part>, remember: Boolean = true) {
        if (remember) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(LAST_PARTS, parts.map { it.name }.toSet()).apply()
        write(context, list(context) + buildPreset(name, System.currentTimeMillis(), capture(store, parts)))
    }

    /** The preset's own parts, taken again from the settings now. */
    fun update(context: Context, index: Int, store: SettingValues) = write(context, list(context).mapIndexed { i, p ->
        if (i == index) buildPreset(p.name, p.created, capture(store, p.parts)) else p
    })

    fun rename(context: Context, index: Int, name: String) = write(context, list(context).mapIndexed { i, p ->
        if (i == index) Preset(name, p.created, p.values, p.filmId, p.paperId, p.lutId, p.lutLabel, p.lutUser) else p
    })

    fun delete(context: Context, index: Int) = write(context, list(context).filterIndexed { i, _ -> i != index })

    /**
     * Puts the preset's values back: only those that differ, and only keys still known (a
     * preset from an older version may hold one that is gone). Values out of a setting's range
     * (a LUT since removed) are clamped. Returns how many changed.
     */
    fun apply(preset: Preset, store: SettingValues): Int {
        var changed = 0
        lutNote = null
        // Resolve stable string IDs (filmId / paperId / lutId) before applying numeric indices
        // so catalog reordering or missing cross-device custom LUTs never silently pick the wrong look.
        val resolved = HashMap(preset.values)
        preset.filmId?.let { id ->
            val idx = org.photoall.film.engine.FilmEngine.filmStocks.indexOf(id)
            if (idx >= 0) resolved["film"] = idx.toFloat()
        }
        preset.paperId?.let { id ->
            val idx = org.photoall.film.engine.FilmEngine.papers.indexOf(id)
            if (idx >= 0) resolved["paper"] = idx.toFloat()
        }
        if (preset.lutId != null) {
            val idx = LutLibrary.indexOf(preset.lutId)
            if (idx > 0) {
                resolved[Settings.LUT] = idx.toFloat()
            } else {
                // Missing custom/removed LUT: skip safely instead of binding to a wrong LUT at the old index
                resolved[Settings.LUT] = 0f
                resolved[Settings.LUT_ON] = 0f
                lutNote = if (preset.lutUser)
                    "预设使用了自制 LUT「${preset.lutLabel ?: "未知"}」，本机未安装，已跳过 LUT"
                else
                    "预设中的 LUT「${preset.lutLabel ?: preset.lutId}」本机不存在，已跳过 LUT"
            }
        }
        // If the preset carries an Archive legendary film (negative LAB id) without full develop params,
        // load its calibrated base look first so individual overrides still layer cleanly on top.
        val legId = resolved[Settings.LAB]?.toInt() ?: 0
        if (legId < 0) {
            val legFilm = FilmLab[legId]
            if (legFilm == null) resolved[Settings.LAB] = 0f
            else if (Part.DEVELOP !in preset.parts && FilmLab.active(store)?.id != legFilm.id) {
                Recipe.loadFilm(store, legFilm); changed++
            }
        } else if (legId > 0) {
            resolved[Settings.LAB] = 0f
        }
        for ((k, v) in resolved.entries.sortedBy { it.key == Settings.LAB }) {
            if (k !in keys) continue
            val setting = Settings.byKey[k] ?: continue
            val value = when (setting) {
                is Setting.Slider -> v.coerceIn(setting.min, setting.max)
                is Setting.Choice -> v.coerceIn(0f, (setting.options.size - 1).toFloat())
                else -> v
            }
            if (store[k] != value) { store[k] = value; changed++ }
        }
        return changed
    }

    /** Said after [apply] when its referenced LUT (e.g. a shared user-created LUT) is absent on this device. */
    @Volatile var lutNote: String? = null

    /** What an engine preset holds: the development parameters and the denoise (the 调参台's). */
    val ENGINE_PARTS = setOf(Part.DEVELOP, Part.DENOISE)

    /** The engine presets (those holding only engine parameters), with their places in the list. */
    fun engine(context: Context) = list(context).withIndex().filter { (_, p) -> p.parts.isNotEmpty() && ENGINE_PARTS.containsAll(p.parts) }

    private fun engineKeys() = keys.filter { partOf(it) in ENGINE_PARTS }

    /** The engine parameters all at their defaults. */
    fun engineDefault(store: SettingValues) = engineKeys().all { k -> Settings.byKey[k]?.let { store[k] == it.default } ?: true }

    /** Every engine parameter back to its default; how many changed. */
    fun resetEngine(store: SettingValues): Int {
        var changed = 0
        for (k in engineKeys()) {
            val d = Settings.byKey[k]?.default ?: continue
            if (store[k] != d) { store[k] = d; changed++ }
        }
        return changed
    }

    private const val ENGINE_ACTIVE = "engine_active"

    /** Marks the engine chip last tapped: 0 for 默认, else the preset's `created`. */
    fun setEngineActive(context: Context, id: Long) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(ENGINE_ACTIVE, id).apply()

    /**
     * The one engine chip that is lit (single choice): the one last tapped while the settings
     * are still its, else the first whose values match (默认 first); -1 when none matches. Two
     * presets with the same values (one saved without changes equals 默认) no longer light
     * together.
     */
    fun engineSelected(context: Context, store: SettingValues): Long {
        val engine = engine(context).map { it.value }
        fun holds(id: Long) = if (id == 0L) engineDefault(store) else engine.any { it.created == id && matches(it, store) }
        val active = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(ENGINE_ACTIVE, -1L)
        if (active >= 0 && holds(active)) return active
        if (engineDefault(store)) return 0L
        return engine.firstOrNull { matches(it, store) }?.created ?: -1L
    }

    // ===== 分享：二维码里的链接 =====================================================================

    /** The link a shared preset travels as (in its QR code; the phone's camera opens it in the app). */
    const val LINK_PREFIX = "photoall://preset/1/"

    /**
     * [preset] as a link: its name, the parts it holds and only the values off their defaults
     * (the rest are the defaults on the way back), deflated, in URL-safe Base64.
     */
    fun toLink(preset: Preset): String {
        val o = JSONObject()
        o.put("n", preset.name)
        o.put("p", JSONArray().apply { for (p in preset.parts) put(p.name) })
        // Embed stable string IDs so shared presets stay accurate across versions/devices and detect missing custom LUTs
        val fId = preset.filmId ?: preset.values["film"]?.toInt()?.let { org.photoall.film.engine.FilmEngine.filmStocks.getOrNull(it) }
        val pId = preset.paperId ?: preset.values["paper"]?.toInt()?.let { org.photoall.film.engine.FilmEngine.papers.getOrNull(it) }
        val lIdx = preset.values[Settings.LUT]?.toInt() ?: 0
        val lId = preset.lutId ?: if (lIdx > 0) LutLibrary.id(lIdx) else null
        val lUser = preset.lutUser || (lIdx > 0 && LutLibrary.isUser(lIdx))
        val lLabel = preset.lutLabel ?: if (lIdx > 0) LutLibrary.name(lIdx) else null
        if (Part.FILM in preset.parts && !fId.isNullOrEmpty()) o.put("fi", fId)
        if (Part.PAPER in preset.parts && !pId.isNullOrEmpty()) o.put("pi", pId)
        if (Part.LUT in preset.parts && !lId.isNullOrEmpty()) {
            o.put("li", lId)
            if (lUser) {
                o.put("lu", 1)
                if (!lLabel.isNullOrEmpty()) o.put("ll", lLabel.take(40))
            }
        }
        o.put("v", JSONObject().apply {
            for ((k, v) in preset.values) {
                val d = Settings.byKey[k]?.default
                if (d == null || d != v) {
                    val out = if (k == "scat amt") v.coerceAtLeast(0f) / 5f else v
                    put(k, if (out == out.toInt().toFloat()) out.toInt() else out.toDouble())
                }
            }
        })
        val raw = o.toString().toByteArray(Charsets.UTF_8)
        val deflater = java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION, true)
        deflater.setInput(raw); deflater.finish()
        val buf = ByteArray(raw.size + 64)
        val n = deflater.deflate(buf); deflater.end()
        return LINK_PREFIX + android.util.Base64.encodeToString(buf.copyOf(n),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    }

    /** A link (or text holding one) back to a preset; null when it is not one of ours or is damaged. */
    fun fromLink(text: String): Preset? = runCatching {
        val at = text.indexOf(LINK_PREFIX)
        if (at < 0) return null
        val code = text.substring(at + LINK_PREFIX.length).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        val packed = android.util.Base64.decode(code, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        val inflater = java.util.zip.Inflater(true)
        inflater.setInput(packed)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buf, 0, n)
            require(out.size() < 256_000)
        }
        inflater.end()
        val o = JSONObject(out.toString("UTF-8"))
        val parts = o.optJSONArray("p")?.let { a -> (0 until a.length()).mapNotNull { i -> Part.values().firstOrNull { it.name == a.optString(i) } } }?.toSet()
            ?: return null
        val v = o.optJSONObject("v") ?: JSONObject()
        val values = HashMap<String, Float>()
        // every key of its parts: the link's value, else the default
        for (k in keys) if (partOf(k) in parts) {
            val d = Settings.byKey[k]?.default ?: continue
            values[k] = if (v.has(k)) {
                val rawVal = v.optDouble(k, d.toDouble()).toFloat()
                if (k == "scat amt") (rawVal * 5f).coerceIn(0f, 1f) else rawVal
            } else d
        }
        if (values.isEmpty()) return null
        val fi = o.optString("fi").ifEmpty { null }
        val pi = o.optString("pi").ifEmpty { null }
        val li = o.optString("li").ifEmpty { null }
        val lu = o.optInt("lu", 0) == 1
        val ll = o.optString("ll").ifEmpty { null }
        fi?.let { id ->
            val idx = org.photoall.film.engine.FilmEngine.filmStocks.indexOf(id)
            if (idx >= 0) values["film"] = idx.toFloat()
        }
        pi?.let { id ->
            val idx = org.photoall.film.engine.FilmEngine.papers.indexOf(id)
            if (idx >= 0) values["paper"] = idx.toFloat()
        }
        if (li != null) {
            val idx = LutLibrary.indexOf(li)
            if (idx > 0) {
                values[Settings.LUT] = idx.toFloat()
            } else {
                // Never bind a shared preset with an absent LUT to whatever happens to sit at the old index
                values[Settings.LUT] = 0f
                values[Settings.LUT_ON] = 0f
            }
        }
        Preset(
            name = o.optString("n", "分享的预设").take(24).ifBlank { "分享的预设" },
            created = System.currentTimeMillis(),
            values = values,
            filmId = fi,
            paperId = pi,
            lutId = li,
            lutLabel = ll,
            lutUser = lu,
        )
    }.getOrNull()

    /** A shared preset kept in the list, under its name (with a number when the name is taken); the name it got. */
    fun addShared(context: Context, preset: Preset): String {
        val names = list(context).map { it.name }.toSet()
        var name = preset.name
        if (name in names) { var n = 2; while ("${preset.name} $n" in names) n++; name = "${preset.name} $n" }
        write(context, list(context) + Preset(
            name, System.currentTimeMillis(), preset.values,
            preset.filmId, preset.paperId, preset.lutId, preset.lutLabel, preset.lutUser,
        ))
        return name
    }

    /** Whether the settings now are this preset's (in the parts it holds). */
    fun matches(preset: Preset, store: SettingValues) =
        preset.values.all { (k, v) ->
            k !in keys || Settings.byKey[k] == null || when {
                k == "film" && preset.filmId != null -> org.photoall.film.engine.FilmEngine.filmStocks.getOrNull(store[k].toInt()) == preset.filmId
                k == "paper" && preset.paperId != null -> org.photoall.film.engine.FilmEngine.papers.getOrNull(store[k].toInt()) == preset.paperId
                k == Settings.LUT && preset.lutId != null -> LutLibrary.id(store[k].toInt()) == preset.lutId
                else -> store[k] == v
            }
        }
}
