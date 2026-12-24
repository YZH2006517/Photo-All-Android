package org.photoall.film.settings

import android.content.Context
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the camera develops with, as a transparent layered pipeline:
 *
 *  01. 胶卷基底 (Base Film — mutually exclusive 3-way source):
 *      • 内置胶卷 (22 built-in stocks)
 *      • 暗房志传奇 (12 legendary stocks, ephemeral negative IDs -101..-112)
 *      • 直出 (FILM_ON = 0)
 *  02. 快捷来源快照 (Preset or Blind-Box origin, cleared when switching film directly)
 *  03. 相机直选 (Paper/Scan · Format crop & roll length · Creative LUT · Exposure)
 *  04. 调参台覆写 (Tune Bench engine overrides — highest priority over the base film's defaults)
 *  05. 引擎最终生效汇总 (Actual effective recipe sent to GPU & capture crop)
 */
object Recipe {
    /** The 调参台's keys: every engine parameter (film and paper are chosen on the camera). */
    fun tuneKeys(): List<String> = Settings.all.filter { org.photoall.film.gallery.TuneActivity.engineParam(it) }.map { it.key }

    /** What the film brings for [key]: a made/legendary film's look, else the parameter's default. */
    fun base(values: SettingValues, key: String): Float =
        FilmLab.active(values)?.look?.get(key) ?: Settings.byKey[key]?.default ?: 0f

    private fun same(a: Float, b: Float) = abs(a - b) <= 1e-4f * maxOf(1f, abs(a), abs(b))

    /** The 调参台's changes now: the keys whose value is not the film's. */
    fun changes(values: SettingValues): List<String> = tuneKeys().filter { !same(values[it], base(values, it)) }

    /** Every change taken away (back to the film's own); how many there were. */
    fun clearChanges(values: SettingValues): Int {
        val keys = changes(values)
        for (k in keys) values[k] = base(values, k)
        return keys.size
    }

    /**
     * Loads made/legendary film [f], the 调参台's changes kept over it (the film's own values under them
     * are its); how many changes were kept.
     */
    fun loadFilm(values: SettingValues, f: FilmLab.Film): Int = switchFilm(values) { FilmLab.load(values, f) }

    /**
     * The film changed by [change] (a stock, a made/legendary film, film off): the 调参台's changes kept,
     * everything else of theirs the new film's own (a made film's look does not stay behind on
     * a stock). How many changes were kept.
     */
    fun switchFilm(values: SettingValues, change: () -> Unit): Int {
        val kept = changes(values).associateWith { values[it] }
        change()
        for (k in tuneKeys()) {
            val v = kept[k] ?: base(values, k)
            if (!same(values[k], v)) values[k] = v
        }
        return kept.size
    }

    /** "调参台还有 n 项改动在生效" after a film went in over them, or null when there are none. */
    fun keptNote(kept: Int) = if (kept > 0) "调参台还有 $kept 项改动在生效（在调参台可恢复胶卷原值）" else null

    // ---- provenance markers: which 预设 or 盲盒 the current setup came from -----------------------

    private const val PREFS = "recipe"
    private const val FROM = "from"
    private const val BLIND_LABEL = "blind_label"
    private const val BLIND_COUNT = "blind_count"
    private const val SNAP_JSON = "blind_snapshot_json"
    private const val SNAP_FROM = "blind_snapshot_from"

    /** Saves a complete snapshot of all settings & preset provenance before entering a blind-box session. */
    fun saveBlindBoxSnapshot(context: Context, values: SettingValues) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!sp.getString(SNAP_JSON, null).isNullOrEmpty()) return
        val obj = org.json.JSONObject()
        for (s in Settings.all) {
            obj.put(s.key, values[s.key].toDouble())
        }
        sp.edit()
            .putString(SNAP_JSON, obj.toString())
            .putLong(SNAP_FROM, sp.getLong(FROM, 0L))
            .apply()
    }

    fun hasBlindBoxSnapshot(context: Context): Boolean =
        !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SNAP_JSON, null).isNullOrEmpty()

    /** Restores every setting & preset origin back to the exact state saved before entering blind-box mode. */
    fun restoreBlindBoxSnapshot(context: Context, store: SettingValues): Boolean {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(SNAP_JSON, null)?.takeIf { it.isNotEmpty() } ?: return false
        val savedFrom = sp.getLong(SNAP_FROM, 0L)
        runCatching {
            val obj = org.json.JSONObject(raw)
            val map = LinkedHashMap<String, Float>(Settings.all.size)
            for (s in Settings.all) {
                if (obj.has(s.key)) {
                    map[s.key] = obj.optDouble(s.key, s.default.toDouble()).toFloat()
                }
            }
            if (store is SettingsStore) {
                store.restoreAll(map)
            } else {
                map["film"]?.let { store["film"] = it }
                map[Settings.LAB]?.let { store[Settings.LAB] = it }
                for ((k, v) in map) {
                    if (k != "film" && k != Settings.LAB && !same(store[k], v)) store[k] = v
                }
            }
        }
        sp.edit()
            .remove(SNAP_JSON)
            .remove(SNAP_FROM)
            .remove(BLIND_LABEL)
            .remove(BLIND_COUNT)
            .apply {
                if (savedFrom != 0L) putLong(FROM, savedFrom) else remove(FROM)
            }
            .apply()
        return true
    }

    fun clearBlindBoxSnapshot(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(SNAP_JSON)
            .remove(SNAP_FROM)
            .apply()
    }

    /** The settings were just made a preset's (applied, or saved from them). */
    fun setFrom(context: Context, created: Long) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(FROM, created).remove(BLIND_LABEL).remove(BLIND_COUNT).apply()

    fun clearFrom(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(FROM).apply()

    /** The settings were just applied from 胶片盲盒. */
    fun setBlindBox(context: Context, label: String, overrideCount: Int) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(BLIND_LABEL, label).putInt(BLIND_COUNT, overrideCount).remove(FROM).apply()

    fun clearBlindBox(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(BLIND_LABEL).remove(BLIND_COUNT).apply()

    fun blindBox(context: Context): Pair<String, Int>? {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lbl = sp.getString(BLIND_LABEL, null)?.takeIf { it.isNotBlank() } ?: return null
        return lbl to sp.getInt(BLIND_COUNT, 0)
    }

    /** The preset the settings last came from (if still kept), and whether they are still all its. */
    fun from(context: Context, values: SettingValues): Pair<Presets.Preset, Boolean>? {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(FROM, 0L)
        if (id == 0L) return null
        val p = Presets.list(context).firstOrNull { it.created == id } ?: return null
        return p to Presets.matches(p, values)
    }

    /** The film's name as shown: a made/legendary film's (with its ISO), a stock's, or 直出. */
    fun filmName(values: SettingValues): String {
        if (!values.flag(Settings.FILM_ON)) return "直出"
        FilmLab.active(values)?.let { return if (it.name.contains(it.iso.toString())) it.name else "${it.name} ${it.iso}" }
        val stock = org.photoall.film.engine.FilmEngine.filmStocks.getOrNull(values["film"].toInt()) ?: return "胶片"
        return org.photoall.film.ui.CanisterView.displayName(stock)
    }

    /** One line of what develops now: "胶卷 · 调参台改了 n 项 · 来自预设「X」（已修改）". */
    fun status(context: Context, values: SettingValues): String {
        val n = changes(values).size
        val parts = mutableListOf(filmName(values), if (n > 0) "调参台改了 $n 项" else "调参台未改动")
        blindBox(context)?.let { (lbl, _) -> parts += "来自盲盒（$lbl）" }
        from(context, values)?.let { (p, still) -> parts += "来自预设「${p.name}」" + if (still) "" else "（已修改）" }
        return parts.joinToString(" · ")
    }

    // ---- "一条线" Effective Parameter Pipeline Inspector ------------------------------------------

    data class PipelineNode(
        val step: String,
        val title: String,
        val detail: String,
        val badge: String,
        val active: Boolean,
        val count: Int = 0,
    )

    /** Human-readable concise label for an overridden engine parameter key + current value. */
    fun formatOverride(key: String, value: Float): String = when (key) {
        Settings.FORMAT -> "画幅 ${Settings.formatSpec(value.roundToInt()).shortName}"
        Settings.PUSH -> "推拉冲 ${if (value > 0f) "+${value.roundToInt()}" else "${value.roundToInt()}"}档"
        Settings.BALANCE -> if (value.roundToInt() == 0) "保留原色偏" else if (value.roundToInt() == 1) "自动中性" else "手动校色"
        "stage diffusion" -> listOf("无柔光镜", "Pro-Mist", "Black Mist", "Glimmer", "Cinebloom").getOrElse(value.roundToInt()) { "柔光镜" }
        "stage clip ev" -> "过曝补偿 +%.1f".format(java.util.Locale.US, value)
        "ev film" -> "底片曝光 %+.1f".format(java.util.Locale.US, value)
        "g film" -> "底片反差 %.2f".format(java.util.Locale.US, value)
        "grain amt" -> "颗粒 %.2f".format(java.util.Locale.US, value)
        "size" -> "颗粒大小 %.2f".format(java.util.Locale.US, value)
        "hal amt" -> "光晕 %.2f".format(java.util.Locale.US, value)
        "radius" -> "光晕半径 ${value.roundToInt()}"
        "cp amt" -> "耦合剂 %.2f".format(java.util.Locale.US, value)
        "ev paper" -> "相纸曝光 %+.1f".format(java.util.Locale.US, value)
        "g paper" -> "相纸反差 %.2f".format(java.util.Locale.US, value)
        "tune m" -> "校色品红 %+.2f".format(java.util.Locale.US, value)
        "tune y" -> "校色黄 %+.2f".format(java.util.Locale.US, value)
        Settings.CHROMA_NR -> "彩噪降噪 %.0f%%".format(java.util.Locale.US, value * 100f)
        Settings.RAW_DENOISE -> "RAW降噪 %.0f%%".format(java.util.Locale.US, value * 100f)
        else -> Settings.byKey[key]?.label?.substringBefore("（")?.take(6) ?: key
    }

    /**
     * Builds the ordered 5-node effective pipeline ("一条线") from lowest base layer to final GPU
     * output, showing exactly which module owns each active setting and how many options it changed.
     */
    fun inspect(context: Context, values: SettingValues): List<PipelineNode> {
        val filmOn = values.flag(Settings.FILM_ON)
        val activeLab = FilmLab.active(values)
        val fmt = Settings.formatSpec(values[Settings.FORMAT].roundToInt())
        val printOn = values.flag(Settings.PRINT_ON)
        val paperIdx = values["paper"].roundToInt().coerceIn(0, org.photoall.film.engine.FilmEngine.papers.lastIndex)
        val paperLabel = if (!filmOn) "直出不经相纸"
        else if (printOn) LookFamilies.paperName(org.photoall.film.engine.FilmEngine.papers[paperIdx])
        else "直接扫描"

        val lutOn = values.flag(Settings.LUT_ON) && values[Settings.LUT].roundToInt() > 0
        val lutIdx = values[Settings.LUT].roundToInt().coerceIn(0, LutLibrary.count - 1)
        val lutStr = (values[Settings.LUT_STRENGTH] * 100f).roundToInt()
        val lutLabel = if (lutOn) "${LutLibrary.name(lutIdx)} $lutStr%" else "无 LUT"

        // 01. Base Film Layer
        val nodeBase = when {
            !filmOn -> PipelineNode("01 胶卷基底", "直出（无胶片）", "手机原片直出，不经过胶片乳剂模拟", "直出", false, 0)
            activeLab != null && activeLab.id < 0 -> {
                val rootCnt = activeLab.roots.count { (k, v) -> !same(v, FilmLab.rootDefault(k)) }
                PipelineNode(
                    "01 胶卷基底",
                    "暗房志传奇 · ${activeLab.name} ${activeLab.iso}",
                    "传奇原厂曲线（$rootCnt 项乳剂定制）",
                    "传奇生效", true, rootCnt,
                )
            }
            else -> PipelineNode(
                "01 胶卷基底",
                "内置卷库 · ${filmName(values)}",
                "物理光谱预设卷（原厂默认乳剂曲线）",
                "内置生效", true, 0,
            )
        }

        // 02. Quick Origin (Preset or Blind-Box)
        val presetInfo = from(context, values)
        val blindInfo = blindBox(context)
        val nodeOrigin = when {
            presetInfo != null -> {
                val (p, still) = presetInfo
                PipelineNode(
                    "02 预设 / 盲盒",
                    "预设「${p.name}」",
                    if (still) "完全按预设 ${p.values.size} 项参数运行中" else "基于该预设，后续有手动微调",
                    if (still) "生效中" else "已微调", true, p.values.size,
                )
            }
            blindInfo != null -> {
                val (lbl, cnt) = blindInfo
                PipelineNode(
                    "02 预设 / 盲盒",
                    "胶片盲盒组合",
                    "$lbl（自动写入相纸 / 画幅 / 工艺）",
                    "盲盒 $cnt 项", true, cnt,
                )
            }
            else -> PipelineNode(
                "02 预设 / 盲盒",
                "未使用预设或盲盒",
                "当前由你手动选卷与调参组合",
                "未启用", false, 0,
            )
        }

        // 03. Direct Camera Controls (Paper, Format, LUT, Manual)
        val manualOn = values.flag(Settings.MANUAL)
        val directParts = mutableListOf(
            "相纸：$paperLabel",
            "画幅：${fmt.shortName} ${fmt.ratioLabel} (${fmt.exposures}张)",
            "LUT：$lutLabel",
        )
        if (manualOn) directParts += "手动曝光"
        val directChanged = (if (fmt.index != 0) 1 else 0) + (if (lutOn) 1 else 0) + (if (manualOn) 1 else 0)
        val nodeDirect = PipelineNode(
            "03 相机直选",
            "${fmt.shortName} ${fmt.ratioLabel} · $paperLabel",
            directParts.joinToString("  ·  "),
            if (directChanged > 0) "自选 $directChanged 项" else "标准默认",
            true, directChanged,
        )

        // 04. Tune Bench Overrides (Highest Priority)
        val changedKeys = changes(values)
        val nodeTune = if (changedKeys.isEmpty()) {
            PipelineNode(
                "04 调参台覆写",
                "完全使用底卷原值",
                "调参台未改动任何引擎参数",
                "0 项改动", false, 0,
            )
        } else {
            val preview = changedKeys.take(4).joinToString("、") { k -> formatOverride(k, values[k]) }
            val more = if (changedKeys.size > 4) " 等 ${changedKeys.size} 项" else ""
            PipelineNode(
                "04 调参台覆写（最高优先）",
                "覆盖底卷 $preview$more",
                "换卷时会自动保留这些覆写，点下方「恢复胶卷原值」一键清零",
                "改了 ${changedKeys.size} 项", true, changedKeys.size,
            )
        }

        // 05. Final Engine Output Summary
        val finalDetail = buildString {
            append(filmName(values))
            append(" → ")
            append(paperLabel)
            append(" → ")
            append("${fmt.shortName}(${fmt.exposures}张)")
            if (lutOn) append(" → $lutLabel")
            if (changedKeys.isNotEmpty()) append(" → +${changedKeys.size}项调参")
        }
        val nodeFinal = PipelineNode(
            "05 引擎最终生效",
            "按以上链路实时送入 GPU 冲洗与裁切",
            finalDetail,
            "最终生效", true, changedKeys.size,
        )

        return listOf(nodeBase, nodeOrigin, nodeDirect, nodeTune, nodeFinal)
    }
}
