package org.photoall.film.archive

import android.content.res.AssetManager
import android.graphics.Color
import org.photoall.film.engine.FilmEngine
import org.photoall.film.settings.FilmLab
import org.photoall.film.ui.FilmLabel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 暗房志 (Darkroom Archive) — Complete 34-stock catalog (12 datasheet-calibrated legendary
 * recipes + 22 built-in spectral stocks), craft essays, manual topics, and real filmsim.lut
 * 36-wavelength spectral reader (1:1 with Photo-All-iPhone-Google FilmArchiveView.swift).
 */
object ArchiveTheme {
    const val BG_OBSIDIAN = 0xff090807.toInt()
    const val SURFACE = 0xff131110.toInt()
    const val SURFACE_HI = 0xff1b1816.toInt()
    const val INK_IVORY = 0xfff4efe6.toInt()
    const val INK_MUTED = 0xff9c9488.toInt()
    const val INK_FAINT = 0xff5e5850.toInt()
    const val SAFE_RED = 0xffe84a27.toInt()
    const val AMBER_GOLD = 0xffe6a82e.toInt()
    const val CYAN_LAB = 0xff35c2b0.toInt()
    const val HAIRLINE = 0x17ffffff

    fun withAlpha(rgb: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return (rgb and 0x00ffffff) or (a shl 24)
    }

    fun hexColor(hex6: String): Int = (0xff000000L or hex6.toLong(16)).toInt()
}

data class LegendarySpec(
    val baseStockIndex: Int,
    val shortLabName: String,
    val shift: FloatArray,
    val roots: Map<String, Float>,
    val look: Map<String, Float>,
)

data class FilmDossier(
    val id: String,
    val code: String,
    val maker: String,
    val canisterTitle: String,
    val displayName: String,
    val isoNumber: Int,
    val isoLabel: String,
    val process: String,
    val family: String,
    val era: String,
    val baseHex: String,
    val bandHex: String,
    val inkHex: String,
    val accentColor: Int,
    val tagline: String,
    val history: String,
    val shootingGuide: String,
    val pairingNote: String,
    val scenes: List<String>,
    val specs: List<Pair<String, String>>,
    val datasheetSource: String,
    val paletteColors: IntArray,
    val radarScores: FloatArray,
    val latMin: Float,
    val latMax: Float,
    val hdGamma: Float,
    val hdShoulderSoft: Float,
    val builtInIndex: Int = -1,
    val builtInRaw: String? = null,
    val legendary: LegendarySpec? = null,
) {
    val isLegendary: Boolean get() = legendary != null
    val isSlide: Boolean get() = family == "反转" || process.contains("E-6") || process.contains("K-14") || process.contains("正片")
    val baseStockIndex: Int get() = legendary?.baseStockIndex ?: builtInIndex.coerceAtLeast(0)

    /** Unique sprite & 3D inspector key registered into FilmLabel. */
    val spriteKey: String get() = if (isLegendary) "archive:$id" else (builtInRaw ?: "kodak portra 400")

    val spectralShift: FloatArray get() = legendary?.shift ?: floatArrayOf(0f, 0f, 0f)
    val spectralWidth: FloatArray get() {
        val r = legendary?.roots ?: return floatArrayOf(1f, 1f, 1f)
        return floatArrayOf(r["width r"] ?: 1f, r["width g"] ?: 1f, r["width b"] ?: 1f)
    }
    val dyeShift: FloatArray get() {
        val r = legendary?.roots ?: return floatArrayOf(0f, 0f, 0f)
        return floatArrayOf(r["dye shift c"] ?: 0f, r["dye shift m"] ?: 0f, r["dye shift y"] ?: 0f)
    }
    val dyeWidth: FloatArray get() {
        val r = legendary?.roots ?: return floatArrayOf(1f, 1f, 1f)
        return floatArrayOf(r["dye width c"] ?: 1f, r["dye width m"] ?: 1f, r["dye width y"] ?: 1f)
    }
    val dyeMask: Float get() = legendary?.roots?.get("mask") ?: if (isSlide || family == "黑白") 0f else 1f

    /** Converts a legendary datasheet into a FilmLab.Film aligned with iOS calibratedLookDefaults. */
    fun toCustomFilm(id: Int = 0): FilmLab.Film? {
        val leg = legendary ?: return null
        val fullLook = HashMap(FilmLab.calibratedLookDefaults)
        for ((k, v) in leg.look) fullLook[k] = v
        if (FilmLab.isPositive(leg.baseStockIndex)) fullLook["app.printon"] = 0f
        return FilmLab.Film(
            id = id,
            name = leg.shortLabName,
            iso = isoNumber,
            base = leg.baseStockIndex,
            mix = -1,
            amount = 0f,
            shift = leg.shift.copyOf(),
            look = fullLook,
            roots = HashMap(leg.roots),
            colour = ArchiveTheme.hexColor(baseHex),
            band = ArchiveTheme.hexColor(bandHex),
            ink = ArchiveTheme.hexColor(inkHex),
            made = System.currentTimeMillis(),
        )
    }
}

object ArchiveCatalog {
    private fun rgb(hex: Long): Int = (0xff000000L or (hex and 0xffffffL)).toInt()

    /** Registers all 12 legendary cartridge labels with FilmLabel for 3D PBR sprites & 360° viewer. */
    fun ensureLabelsRegistered() {
        for (d in legendaryDossiers) {
            FilmLabel.register(
                d.spriteKey,
                FilmLabel.Look(
                    base = ArchiveTheme.hexColor(d.baseHex),
                    band = ArchiveTheme.hexColor(d.bandHex),
                    ink = ArchiveTheme.hexColor(d.inkHex),
                    maker = d.maker,
                    title = d.canisterTitle,
                    iso = d.isoNumber.toString(),
                )
            )
        }
    }

    val legendaryDossiers: List<FilmDossier> = listOf(
        // DS-01: Kodak Portra 400NC
        FilmDossier(
            id = "kodak-portra-400nc", code = "DS-01", maker = "KODAK", canisterTitle = "PORTRA NC",
            displayName = "Kodak Portra 400NC", isoNumber = 400, isoLabel = "ISO 400", process = "C-41",
            family = "彩负", era = "1998–2010 · 已停产",
            baseHex = "e9dfc8", bandHex = "c49a52", inkHex = "1e1a14", accentColor = rgb(0xD9B06A),
            tagline = "柯达人像彩负 · 低反差、自然色（NC）",
            history = "Kodak Professional Portra 系列的 400 度 NC（Natural Color）版，与色彩更浓的 VC 版同时推出，2010 年由新 Portra 400 接替。柯达 E-190 手册的三层特性曲线平行，绿层反差约 0.55，图中直线段超过 9 档且未见肩部。",
            shootingGuide = "按 ISO 400 测光。手册强调宽容度宽、对欠曝留有余量。",
            pairingNote = "App 默认印放在 Kodak Portra Endura 相纸上。",
            scenes = listOf("人像", "婚礼", "日常", "阴天外景"),
            specs = listOf("感光度" to "ISO 400（日光）", "冲洗流程" to "C-41", "手册反差" to "绿层约 0.55", "存续年代" to "1998–2010（已停产）"),
            datasheetSource = "Kodak E-190（1998 年版，后由 E-4040 取代）",
            paletteColors = intArrayOf(rgb(0x2C2926), rgb(0x7A8388), rgb(0xE6C3B0), rgb(0x8BA085), rgb(0xF5F0E6)),
            radarScores = floatArrayOf(0.84f, 0.90f, 0.56f, 0.56f, 0.28f, 0.82f),
            latMin = -2.0f, latMax = 3.0f, hdGamma = 1.00f, hdShoulderSoft = 1.30f,
            legendary = LegendarySpec(
                baseStockIndex = 3, shortLabName = "Portra400NC",
                shift = floatArrayOf(-2f, 1f, 2f),
                roots = mapOf("contrast" to 1.40f, "contrast b" to 1.06f, "latitude" to 1.24f, "toe" to 1.16f, "shoulder" to 0.98f, "dmax" to 0.97f, "speed r" to -0.35f, "speed g" to -0.35f, "speed b" to -0.35f),
                look = mapOf("app.printon" to 1f, "paper" to 3f, "g film" to 0.89f, "cp amt" to 0.68f, "grain amt" to 0.88f, "size" to 0.92f, "uniform" to 0.92f, "hal amt" to 0.85f),
            ),
        ),
        // DS-02: Fujifilm Natura 1600
        FilmDossier(
            id = "fuji-natura-1600", code = "DS-02", maker = "FUJIFILM", canisterTitle = "NATURA",
            displayName = "Fujifilm Natura 1600", isoNumber = 1600, isoLabel = "ISO 1600", process = "C-41",
            family = "彩负", era = "日本市场 · 2017 年停产",
            baseHex = "1d3c4a", bandHex = "78c4b4", inkHex = "f4f2ec", accentColor = rgb(0x52C2B0),
            tagline = "ISO 1600 日光型彩负 · 带第 4 感色层",
            history = "富士在日本市场销售的 ISO 1600 日光型彩色负片，2017 年宣布停产。富士手册写明它带有第 4 感色层（青色感色层），用于改善人工光下的色彩还原；三层特性曲线平行，绿层反差约 0.74，直线段超过 7 档，到图表边缘仍未见肩部。",
            shootingGuide = "按 ISO 1600 测光，适合室内与弱光下不打闪拍摄。手册给出的钨丝灯用法：按 ISO 400 并加 LBB-12 滤镜。",
            pairingNote = "App 默认印放在 Fujifilm Crystal Archive Type II 相纸上。",
            scenes = listOf("室内", "弱光", "黄昏", "日常"),
            specs = listOf("感光度" to "ISO 1600（日光）", "感色层" to "含第 4 感色层", "钨丝灯" to "ISO 400 + LBB-12", "冲洗流程" to "C-41（CN-16）"),
            datasheetSource = "富士 NATURA 1600 製品情報（013AR313B，日文）",
            paletteColors = intArrayOf(rgb(0x1C282B), rgb(0x3D6A73), rgb(0xE2AA8A), rgb(0x3B9E68), rgb(0xF3EDE2)),
            radarScores = floatArrayOf(0.60f, 0.86f, 0.76f, 0.66f, 0.42f, 0.72f),
            latMin = -2.0f, latMax = 3.0f, hdGamma = 1.02f, hdShoulderSoft = 1.18f,
            legendary = LegendarySpec(
                baseStockIndex = 9, shortLabName = "Natura1600",
                shift = floatArrayOf(-3f, 3f, 2f),
                roots = mapOf("contrast" to 1.07f, "contrast r" to 0.90f, "contrast b" to 1.15f, "latitude" to 1.04f, "toe" to 1.10f, "shoulder" to 1.18f, "dmax" to 1.02f, "speed r" to -0.35f, "speed g" to -0.35f, "speed b" to -0.35f),
                look = mapOf("app.printon" to 1f, "paper" to 5f, "g film" to 1.00f, "hl boost" to 0.35f, "grain amt" to 1.48f, "size" to 1.24f, "uniform" to 0.84f, "hal amt" to 1.15f, "radius" to 64f, "f base" to 1.00f),
            ),
        ),
        // DS-03: Fujichrome Velvia 50
        FilmDossier(
            id = "fuji-velvia-50", code = "DS-03", maker = "FUJIFILM", canisterTitle = "VELVIA 50",
            displayName = "Fujichrome Velvia 50", isoNumber = 50, isoLabel = "ISO 50", process = "E-6",
            family = "反转", era = "2007 至今 · 初代 Velvia 1990 年推出",
            baseHex = "1b5b36", bandHex = "c92a42", inkHex = "f6efe3", accentColor = rgb(0x35B56B),
            tagline = "ISO 50 日光型反转片 · 高饱和、高反差",
            history = "富士 Fujichrome Velvia 50 专业反转片（RVP 50），2007 年以新配方推出，接替 1990 年的初代 Velvia。手册特性曲线的 R/G/B 三条几乎重合（中灰中性），反差约 2.2，可用曝光范围远窄于负片。",
            shootingGuide = "按 ISO 50 测光，以高光为准，过曝会失去高光细节。手册注明曝光 4 秒以上需相反则补偿；钨丝灯下按 ISO 16 并加 LBB-12 滤镜。",
            pairingNote = "反转片直接扫描成正片，不经过相纸。",
            scenes = listOf("风光", "日出日落", "自然", "静物"),
            specs = listOf("感光度" to "ISO 50（日光）", "冲洗流程" to "E-6（CR-56）", "相反则" to "4 秒以上需补偿", "手册反差" to "约 2.2"),
            datasheetSource = "富士 Velvia 50 製品情報（日文）",
            paletteColors = intArrayOf(rgb(0x102820), rgb(0x1E6B42), rgb(0xD66238), rgb(0x269E58), rgb(0xF5D06B)),
            radarScores = floatArrayOf(0.95f, 0.34f, 0.99f, 0.90f, 0.28f, 0.98f),
            latMin = -1.4f, latMax = 0.9f, hdGamma = 2.18f, hdShoulderSoft = 0.40f,
            legendary = LegendarySpec(
                baseStockIndex = 19, shortLabName = "Velvia 50",
                shift = floatArrayOf(6f, -6f, 4f),
                roots = mapOf("contrast" to 1.03f, "latitude" to 1.09f, "toe" to 1.15f, "shoulder" to 1.15f, "dmax" to 0.97f),
                look = mapOf("g film" to 0.90f, "app.printon" to 0f, "cp amt" to 1.04f, "grain amt" to 0.52f, "size" to 0.72f, "stage scan sharp" to 0.48f),
            ),
        ),
        // DS-04: CineStill 800Tungsten
        FilmDossier(
            id = "cinestill-800t", code = "DS-04", maker = "CINESTILL", canisterTitle = "800T",
            displayName = "CineStill 800Tungsten", isoNumber = 800, isoLabel = "ISO 800", process = "C-41",
            family = "电影", era = "2013 至今",
            baseHex = "192a4a", bandHex = "e84a27", inkHex = "f6efe3", accentColor = rgb(0xF05232),
            tagline = "去除 Remjet 的 Vision3 500T · 可走 C-41",
            history = "CineStill 将柯达 Vision3 500T（5219）电影负片背面的 Remjet 防光晕层去除，使其可以按 C-41 冲洗。没有这层后，强光会在片基背面反射回乳剂，在灯和高光周围形成红橙色光晕。按 3200K 钨丝灯平衡，日光下不加滤镜偏蓝。",
            shootingGuide = "按 EI 800 测光，适合钨丝灯、夜景与人工照明；日光下可加 85 号琥珀滤镜校色。",
            pairingNote = "App 默认印放在 Kodak Portra Endura 相纸上并自动中性滤色；RAW 中已饱和的光源按「过曝光源补偿」+2 档计入光晕。",
            scenes = listOf("夜景", "钨丝灯室内", "霓虹灯", "城市街头"),
            specs = listOf("推荐 EI" to "800", "色温平衡" to "3200K 钨丝灯", "防光晕层" to "已去除 Remjet", "冲洗流程" to "C-41"),
            datasheetSource = "Kodak Vision3 500T 5219 / 7219 技术数据（H-1-5219）",
            paletteColors = intArrayOf(rgb(0x0E1B2B), rgb(0x224E63), rgb(0xC9987E), rgb(0x3A8A88), rgb(0xF2542D)),
            radarScores = floatArrayOf(0.68f, 0.88f, 0.80f, 0.66f, 0.98f, 0.78f),
            latMin = -2.0f, latMax = 3.2f, hdGamma = 1.00f, hdShoulderSoft = 1.14f,
            legendary = LegendarySpec(
                baseStockIndex = 14, shortLabName = "Cine 800T",
                shift = floatArrayOf(2f, 0f, -4f),
                roots = mapOf("contrast" to 0.98f, "contrast b" to 1.01f, "latitude" to 1.01f, "toe" to 1.02f, "dmax" to 0.96f, "speed r" to -0.30f, "speed g" to -0.30f, "speed b" to -0.30f, "halation" to 2.40f),
                look = mapOf("app.printon" to 1f, "paper" to 3f, "app.balance" to 1f, "tune y" to 0.02f, "stage clip ev" to 2f, "g film" to 1.01f, "hal amt" to 3.50f, "radius" to 138f, "hal mids" to 0.14f, "hal dec" to 0.30f, "hal bnc" to 5f, "grain amt" to 1.16f, "size" to 1.08f, "scat amt" to 1.00f),
            ),
        ),
        // DS-05: CineStill 400Dynamic
        FilmDossier(
            id = "cinestill-400d", code = "DS-05", maker = "CINESTILL", canisterTitle = "400D",
            displayName = "CineStill 400Dynamic", isoNumber = 400, isoLabel = "ISO 400", process = "C-41",
            family = "电影", era = "2022 至今",
            baseHex = "d98c2b", bandHex = "23405e", inkHex = "161616", accentColor = rgb(0xE6A03C),
            tagline = "CineStill 日光型彩负 · ISO 400",
            history = "CineStill 推出的日光平衡（5500K）彩色负片，C-41 冲洗，与 800T 一样不带 Remjet 层，强光周围会出现光晕。厂商未公开完整特性曲线，App 以 Kodak Vision3 250D 的手册数据作为底片模拟。",
            shootingGuide = "按 EI 400 测光，适合日光与电子闪光灯。",
            pairingNote = "App 默认印放在 Kodak Portra Endura 相纸上。",
            scenes = listOf("日光", "人像", "旅行", "街头"),
            specs = listOf("推荐 EI" to "400", "色温平衡" to "5500K 日光", "防光晕层" to "无 Remjet", "冲洗流程" to "C-41"),
            datasheetSource = "厂商未公开曲线；底片模拟依据 Kodak Vision3 250D 技术数据（H-1-5207）",
            paletteColors = intArrayOf(rgb(0x26221C), rgb(0x4A6375), rgb(0xDFA882), rgb(0x6F8C58), rgb(0xF5CE87)),
            radarScores = floatArrayOf(0.80f, 0.90f, 0.72f, 0.60f, 0.76f, 0.80f),
            latMin = -2.0f, latMax = 3.3f, hdGamma = 0.98f, hdShoulderSoft = 1.20f,
            legendary = LegendarySpec(
                baseStockIndex = 12, shortLabName = "Cine 400D",
                shift = floatArrayOf(4f, -2f, -3f),
                roots = mapOf("contrast" to 0.98f, "contrast r" to 0.99f, "contrast b" to 1.02f, "latitude" to 0.94f, "shoulder" to 0.94f, "dmax" to 0.96f, "speed r" to -0.25f, "speed g" to -0.25f, "speed b" to -0.25f, "halation" to 1.65f),
                look = mapOf("app.printon" to 1f, "paper" to 3f, "hal amt" to 2.25f, "radius" to 96f, "hal mids" to 0.24f, "hal dec" to 0.40f, "hal bnc" to 4f, "tune y" to 0.05f, "tune m" to 0.01f, "grain amt" to 0.92f, "size" to 0.94f),
            ),
        ),
        // DS-06: Ilford HP5 Plus 400
        FilmDossier(
            id = "ilford-hp5-plus", code = "DS-06", maker = "ILFORD", canisterTitle = "HP5 PLUS",
            displayName = "Ilford HP5 Plus 400", isoNumber = 400, isoLabel = "ISO 400", process = "B&W",
            family = "黑白", era = "1989 至今",
            baseHex = "1c1c1e", bandHex = "d8d4cc", inkHex = "f4f2ec", accentColor = rgb(0xC8C2B8),
            tagline = "Ilford ISO 400 全色黑白负片",
            history = "Ilford（现 HARMAN technology）的 400 度全色黑白负片。手册中 ILFOTEC HC 标准显影的反差约 0.65，特性曲线直线段很长；手册给出 EI 400 到 EI 3200 的显影时间。",
            shootingGuide = "按 EI 400 测光；需要更高速度时按 EI 800–3200 拍摄并延长显影（App 中用推拉档）。曝光超过 1/2 秒按 Ta = Tm^1.31 补偿。",
            pairingNote = "App 默认印放在 Kodak 2302 黑白拷贝片上。",
            scenes = listOf("街头", "纪实", "人像", "弱光"),
            specs = listOf("感光度" to "ISO 400", "可用 EI" to "400–3200", "相反则" to "超过 1/2 秒：Ta = Tm^1.31", "片基" to "135：0.125 mm 醋酸"),
            datasheetSource = "Ilford HP5 Plus Technical Information（2018-11）",
            paletteColors = intArrayOf(rgb(0x141414), rgb(0x454545), rgb(0x828282), rgb(0xB8B8B8), rgb(0xEBE9E4)),
            radarScores = floatArrayOf(0.64f, 0.92f, 0.10f, 0.62f, 0.24f, 0.74f),
            latMin = -2.2f, latMax = 3.4f, hdGamma = 1.02f, hdShoulderSoft = 1.16f,
            legendary = LegendarySpec(
                baseStockIndex = 20, shortLabName = "HP5 Plus",
                shift = floatArrayOf(0f, 0f, 0f),
                roots = mapOf("contrast" to 0.90f, "latitude" to 1.07f, "toe" to 0.95f, "shoulder" to 1.18f, "dmax" to 1.35f, "speed r" to -0.49f, "speed g" to -0.49f, "speed b" to -0.49f),
                look = mapOf("app.printon" to 1f, "paper" to 8f, "g film" to 0.88f, "grain amt" to 1.28f, "size" to 1.15f, "uniform" to 0.80f, "stage grain blur" to 0.48f),
            ),
        ),
        // DS-07: Ilford Delta 3200 Pro
        FilmDossier(
            id = "ilford-delta-3200", code = "DS-07", maker = "ILFORD", canisterTitle = "DELTA 3200",
            displayName = "Ilford Delta 3200 Pro", isoNumber = 3200, isoLabel = "EI 3200", process = "B&W",
            family = "黑白", era = "1998 至今",
            baseHex = "141416", bandHex = "7a7a82", inkHex = "f4f2ec", accentColor = rgb(0x9B9EA8),
            tagline = "Ilford 高感黑白负片 · ISO 1000，按 EI 3200 拍",
            history = "Ilford Delta 3200 Professional 的 ISO 感光度为 1000，厂商推荐按 EI 3200 曝光并延长显影（DD-X 1+4 显影 9½ 分钟，反差约 0.6）。因此暗部比按 ISO 1000 曝光少约 1.7 档，阴影细节更早消失。特性曲线没有直线段：趾部之后斜率最高，往高光方向逐渐降低。颗粒明显。",
            shootingGuide = "按 EI 3200 测光；手册推荐 EI 1600–6400，最高可到 EI 25000（需先试拍）。曝光超过 1 秒需相反则补偿。",
            pairingNote = "App 默认印放在 Kodak 2302 黑白拷贝片上。",
            scenes = listOf("弱光", "室内", "演出", "夜景"),
            specs = listOf("ISO 感光度" to "1000", "推荐 EI" to "3200（1600–6400）", "手册反差" to "DD-X 9½ 分钟约 0.6", "片基" to "135：0.125 mm 醋酸"),
            datasheetSource = "Ilford Delta 3200 Professional Technical Information（2025-06）",
            paletteColors = intArrayOf(rgb(0x0D0D0F), rgb(0x36363A), rgb(0x737378), rgb(0xACADB2), rgb(0xE2E2E4)),
            radarScores = floatArrayOf(0.28f, 0.66f, 0.10f, 0.78f, 0.30f, 0.58f),
            latMin = -1.4f, latMax = 2.6f, hdGamma = 1.06f, hdShoulderSoft = 1.30f,
            legendary = LegendarySpec(
                baseStockIndex = 20, shortLabName = "Delta 3200",
                shift = floatArrayOf(0f, 0f, 0f),
                roots = mapOf("contrast" to 1.15f, "latitude" to 1.03f, "toe" to 0.74f, "shoulder" to 1.70f, "dmax" to 1.05f, "speed r" to -0.47f, "speed g" to -0.47f, "speed b" to -0.47f),
                look = mapOf("app.printon" to 1f, "paper" to 8f, "g film" to 0.79f, "ev paper" to 0.15f, "grain amt" to 2.15f, "size" to 1.52f, "uniform" to 0.72f, "stage grain blur" to 0.45f),
            ),
        ),
        // DS-08: Fujifilm Acros 100 II
        FilmDossier(
            id = "fuji-acros-100-ii", code = "DS-08", maker = "FUJIFILM", canisterTitle = "ACROS II",
            displayName = "Fujifilm Acros 100 II", isoNumber = 100, isoLabel = "ISO 100", process = "B&W",
            family = "黑白", era = "2019 至今",
            baseHex = "181c1a", bandHex = "2f8f5b", inkHex = "f2f0ea", accentColor = rgb(0x3BB273),
            tagline = "富士 ISO 100 正全色黑白负片",
            history = "富士 Neopan 100 Acros II，2019 年推出，接替停产的 Neopan 100 Acros。富士手册 AF3-0258E 的光谱感度在 450–640 nm 大致持平，650 nm 以后迅速下降，比一般全色片更早截止红光（富士称正全色）。D-76 冲 7¼ 分钟时平均梯度约 0.58，中灰往上 4 档仍未见肩部；rms 颗粒度 7，120 秒以内无需相反则补偿。",
            shootingGuide = "按 ISO 100 测光，D-76 20°C 冲 7¼ 分钟；Microfine 10 分钟。长时间曝光 120 秒内不用补偿。",
            pairingNote = "App 默认印放在 Kodak 2302 黑白拷贝片上。",
            scenes = listOf("建筑", "风光", "长时间曝光", "静物"),
            specs = listOf("感光度" to "ISO 100", "颗粒度" to "rms 7", "相反则" to "120 秒以内无需补偿", "手册反差" to "D-76 7¼ 分钟约 0.58"),
            datasheetSource = "Fujifilm AF3-0258E（Acros II 135）",
            paletteColors = intArrayOf(rgb(0x090A0A), rgb(0x2B2E2D), rgb(0x6E7270), rgb(0xB5B9B6), rgb(0xF2F3F0)),
            radarScores = floatArrayOf(0.98f, 0.76f, 0.10f, 0.78f, 0.16f, 0.99f),
            latMin = -1.6f, latMax = 2.5f, hdGamma = 1.08f, hdShoulderSoft = 1.00f,
            legendary = LegendarySpec(
                baseStockIndex = 20, shortLabName = "Acros 100",
                shift = floatArrayOf(10f, 12f, 9f),
                roots = mapOf("latitude" to 1.20f, "toe" to 1.12f, "shoulder" to 0.85f, "dmax" to 1.14f, "speed r" to -0.35f, "speed g" to -0.35f, "speed b" to -0.35f),
                look = mapOf("app.printon" to 1f, "paper" to 8f, "g film" to 1.0f, "grain amt" to 0.36f, "size" to 0.62f, "uniform" to 1.0f, "stage scan sharp" to 0.50f),
            ),
        ),
        // DS-09: Kodak Tri-X 400 (负片)
        FilmDossier(
            id = "kodak-trix-400tx", code = "DS-09", maker = "KODAK", canisterTitle = "400TX",
            displayName = "Kodak Tri-X 400 (负片)", isoNumber = 400, isoLabel = "ISO 400", process = "B&W",
            family = "黑白", era = "1954 至今",
            baseHex = "1e1c1a", bandHex = "e8b028", inkHex = "f4efe4", accentColor = rgb(0xE6AE2E),
            tagline = "柯达 ISO 400 全色黑白负片",
            history = "柯达 Tri-X 400（400TX）高速全色黑白负片，与内置的 Tri-X 反转片不同。F-4017 手册的推荐显影以反差指数 CI 0.56 为目标，略低于 HP5 Plus 的约 0.65；特性曲线趾部较长，暗部比 HP5 更早变平。手册给出的漫射 RMS 颗粒度为 17。",
            shootingGuide = "按 ISO 400 测光；手册称宽容度宽，可在更高 EI 拍摄并延长显影，代价是暗部细节减少、颗粒变粗。",
            pairingNote = "App 默认印放在 Kodak 2302 黑白拷贝片上。",
            scenes = listOf("街头", "纪实", "人像", "新闻"),
            specs = listOf("感光度" to "ISO 400", "RMS 颗粒度" to "17", "手册反差" to "CI 0.56", "参考手册" to "Kodak F-4017"),
            datasheetSource = "Kodak F-4017（Tri-X 320 / 400）",
            paletteColors = intArrayOf(rgb(0x0A0A09), rgb(0x2F2E2C), rgb(0x767470), rgb(0xB9B7B2), rgb(0xF0EEE9)),
            radarScores = floatArrayOf(0.56f, 0.84f, 0.10f, 0.66f, 0.26f, 0.82f),
            latMin = -2.0f, latMax = 3.2f, hdGamma = 0.94f, hdShoulderSoft = 1.06f,
            legendary = LegendarySpec(
                baseStockIndex = 20, shortLabName = "Tri-X 400",
                shift = floatArrayOf(6f, 0f, -4f),
                roots = mapOf("contrast" to 0.94f, "latitude" to 1.10f, "toe" to 1.10f, "shoulder" to 1.17f, "dmax" to 1.17f, "speed r" to -0.41f, "speed g" to -0.41f, "speed b" to -0.41f),
                look = mapOf("g film" to 0.90f, "app.printon" to 1f, "paper" to 8f, "grain amt" to 1.50f, "size" to 1.24f, "uniform" to 0.78f, "stage scan sharp" to 0.42f),
            ),
        ),
        // DS-10: Agfa Vista Plus 200
        FilmDossier(
            id = "agfa-vista-200", code = "DS-10", maker = "AGFA", canisterTitle = "VISTA 200",
            displayName = "Agfa Vista Plus 200", isoNumber = 200, isoLabel = "ISO 200", process = "C-41",
            family = "彩负", era = "已停产",
            baseHex = "c4232c", bandHex = "f5f2ea", inkHex = "f7f4ec", accentColor = rgb(0xD9323B),
            tagline = "AgfaPhoto 民用 ISO 200 彩负",
            history = "以 AgfaPhoto 品牌授权销售的日光型 ISO 200 彩色负片，手册由 Lupus Imaging 发布；多方资料认为由富士代工，厂商未确认。手册特性曲线是普通民用负片：三层平行，绿层反差约 0.63，直线段超过 7 档，并标注宽容度宽。现已停产。",
            shootingGuide = "按 ISO 200 测光，适合日光下日常拍摄。",
            pairingNote = "App 默认印放在 Fujifilm Crystal Archive Type II 相纸上。",
            scenes = listOf("日常", "旅行", "街头", "日光"),
            specs = listOf("感光度" to "ISO 200（日光）", "冲洗流程" to "C-41（CN-16）", "手册反差" to "绿层约 0.63", "宽容度" to "手册标注：宽"),
            datasheetSource = "AgfaPhoto Vista plus 200 Product Information",
            paletteColors = intArrayOf(rgb(0x1C2B2D), rgb(0x456869), rgb(0xE69578), rgb(0xD9363E), rgb(0xF7E4C8)),
            radarScores = floatArrayOf(0.74f, 0.80f, 0.88f, 0.74f, 0.34f, 0.78f),
            latMin = -1.8f, latMax = 2.7f, hdGamma = 1.08f, hdShoulderSoft = 1.00f,
            legendary = LegendarySpec(
                baseStockIndex = 8, shortLabName = "Vista 200",
                shift = floatArrayOf(6f, -2f, -4f),
                roots = mapOf("contrast" to 1.10f, "contrast r" to 0.95f, "contrast b" to 1.10f, "latitude" to 1.22f, "toe" to 1.11f, "shoulder" to 1.19f, "dmax" to 1.05f, "speed r" to -0.49f, "speed g" to -0.49f, "speed b" to -0.49f, "coupler r" to 1.08f),
                look = mapOf("g film" to 1.02f, "app.printon" to 1f, "paper" to 5f, "cp amt" to 1.05f, "grain amt" to 1.14f, "size" to 1.06f),
            ),
        ),
        // DS-11: Harman Phoenix 200
        FilmDossier(
            id = "harman-phoenix-200", code = "DS-11", maker = "HARMAN", canisterTitle = "PHOENIX",
            displayName = "Harman Phoenix 200", isoNumber = 200, isoLabel = "ISO 200", process = "C-41",
            family = "彩负", era = "2023 至今",
            baseHex = "d94e1f", bandHex = "1e1612", inkHex = "f7f1e6", accentColor = rgb(0xEE5E2B),
            tagline = "HARMAN 首款彩负 · 高反差、无橙色遮罩",
            history = "HARMAN 在英国 Mobberley 工厂生产的首款彩色负片，厂商称其为试验性胶卷，可能出现涂布瑕疵。手册说明：没有橙色遮罩染料，片基防光晕很弱，强光与反光周围会出现明显光晕；底片反差远高于常规彩负（三层曲线斜率约 1.4–1.55，常规彩负约 0.5–0.75），宽容度较窄，红层最大密度最低；不建议迫冲。",
            shootingGuide = "ISO 200；手册称实际在 EI 100–200 效果较好，多数用户用 EI 160，建议先包围曝光。",
            pairingNote = "App 默认印放在 Kodak Ektacolor Edge 相纸上。",
            scenes = listOf("日光", "街头", "实验", "夜景"),
            specs = listOf("感光度" to "ISO 200（推荐 EI 100–200）", "橙色遮罩" to "无", "防光晕" to "很弱", "迫冲" to "不建议"),
            datasheetSource = "HARMAN Phoenix 200 Technical Information（2024-09）",
            paletteColors = intArrayOf(rgb(0x26140F), rgb(0x6E321D), rgb(0xE68550), rgb(0xE84B23), rgb(0xF7D59C)),
            radarScores = floatArrayOf(0.46f, 0.40f, 0.90f, 0.98f, 0.92f, 0.70f),
            latMin = -0.8f, latMax = 1.2f, hdGamma = 1.60f, hdShoulderSoft = 0.74f,
            legendary = LegendarySpec(
                baseStockIndex = 0, shortLabName = "Phoenix200",
                shift = floatArrayOf(8f, -4f, -8f),
                roots = mapOf("mask" to 0.65f, "contrast" to 1.08f, "contrast r" to 1.15f, "contrast b" to 1.12f, "latitude" to 0.86f, "toe" to 1.60f, "shoulder" to 1.07f, "dmax" to 1.08f, "speed r" to 0.30f, "speed g" to 0.30f, "speed b" to 0.30f, "halation" to 2.25f),
                look = mapOf("app.printon" to 1f, "paper" to 4f, "g film" to 1.70f, "hal amt" to 2.95f, "radius" to 110f, "hal mids" to 0.30f, "hal dec" to 0.36f, "hal bnc" to 4f, "grain amt" to 1.65f, "size" to 1.30f, "uniform" to 0.75f),
            ),
        ),
    )

    private fun prettyStockName(raw: String): String {
        val clean = raw.replace(Regex("""\s*\((positive|b/w|b/w,\s*positive)\)""", RegexOption.IGNORE_CASE), "").trim()
        return clean.split(' ').joinToString(" ") { w ->
            when (w.lowercase()) {
                "xtra" -> "X-TRA"
                "50d", "250d", "200t", "500t", "200d", "400h", "100f" -> w.uppercase()
                "double-x" -> "Double-X"
                "tri-x" -> "Tri-X"
                else -> w.replaceFirstChar { it.uppercase() }
            }
        }
    }

    @Volatile private var cachedBuiltInStocksSize = -1
    @Volatile private var cachedBuiltInList: List<FilmDossier> = emptyList()

    fun builtInDossiers(): List<FilmDossier> {
        val stocks = FilmEngine.filmStocks
        if (cachedBuiltInStocksSize == stocks.size && cachedBuiltInList.isNotEmpty()) return cachedBuiltInList
        return stocks.mapIndexed { idx, raw -> builtInDossier(idx, raw) }.also {
            cachedBuiltInList = it
            cachedBuiltInStocksSize = stocks.size
        }
    }

    fun findById(id: String): FilmDossier? {
        legendaryDossiers.firstOrNull { it.id == id }?.let { return it }
        return builtInDossiers().firstOrNull { it.id == id }
    }

    /** Finds a dossier by exact id, shortLabName, or case-insensitive name match. */
    fun findBest(query: String): FilmDossier? {
        val q = query.trim().lowercase()
        legendaryDossiers.firstOrNull { it.id == q || it.legendary?.shortLabName?.lowercase() == q }?.let { return it }
        val builtIn = builtInDossiers()
        builtIn.firstOrNull { it.id.lowercase() == q || (it.builtInRaw?.lowercase()?.contains(q) == true) }?.let { return it }
        legendaryDossiers.firstOrNull { q in it.displayName.lowercase() }?.let { return it }
        return builtIn.firstOrNull { q in it.displayName.lowercase() }
    }

    fun allDossiers(): List<FilmDossier> = legendaryDossiers + builtInDossiers()

    private val legendaryFilmCache = java.util.concurrent.ConcurrentHashMap<Int, FilmLab.Film>()

    /** Stable negative ID (-101 .. -112) for an Archive legendary film. */
    fun legendaryId(dossier: FilmDossier): Int {
        val idx = legendaryDossiers.indexOfFirst { it.id == dossier.id }
        return if (idx >= 0) -(101 + idx) else 0
    }

    /** Returns an ephemeral negative-ID FilmLab.Film for any legendary dossier. */
    fun legendaryFilmFor(dossier: FilmDossier): FilmLab.Film? {
        val negId = legendaryId(dossier)
        if (negId >= 0) return null
        return legendaryFilmById(negId)
    }

    /** Resolves a negative legendary ID (-101 .. -112) into its FilmLab.Film definition. */
    fun legendaryFilmById(id: Int): FilmLab.Film? {
        if (id > -101) return null
        legendaryFilmCache[id]?.let { return it }
        val idx = -id - 101
        val dossier = legendaryDossiers.getOrNull(idx) ?: return null
        val film = dossier.toCustomFilm(id = id) ?: return null
        legendaryFilmCache[id] = film
        return film
    }

    private fun makeBuiltIn(
        index: Int, raw: String, code: String, maker: String, title: String, name: String,
        isoN: Int, isoL: String, process: String, family: String, era: String,
        baseHex: String, bandHex: String, inkHex: String, accentHex: Long,
        tagline: String, history: String, guide: String, pairing: String,
        scenes: List<String>, specs: List<Pair<String, String>>, source: String,
        palette: LongArray, radar: FloatArray, latMin: Float, latMax: Float, gamma: Float, shoulder: Float,
    ) = FilmDossier(
        id = "builtin:$raw", code = code, maker = maker, canisterTitle = title, displayName = name,
        isoNumber = isoN, isoLabel = isoL, process = process, family = family, era = era,
        baseHex = baseHex, bandHex = bandHex, inkHex = inkHex, accentColor = rgb(accentHex),
        tagline = tagline, history = history, shootingGuide = guide, pairingNote = pairing,
        scenes = scenes, specs = specs, datasheetSource = source,
        paletteColors = IntArray(palette.size) { rgb(palette[it]) },
        radarScores = radar, latMin = latMin, latMax = latMax, hdGamma = gamma, hdShoulderSoft = shoulder,
        builtInIndex = index, builtInRaw = raw,
    )

    private fun builtInDossier(index: Int, raw: String): FilmDossier {
        val s = raw.lowercase()
        val code = String.format("STK-%02d", index + 1)
        val name = prettyStockName(raw)
        return when {
            "gold 200" in s -> makeBuiltIn(index, raw, code, "KODAK", "GOLD", name, 200, "ISO 200", "C-41", "彩负", "1988 起",
                "e9b323", "c8372d", "1c1a1a", 0xE9B323, "柯达民用 ISO 200 彩负",
                "柯达的通用型日光彩色负片，C-41 冲洗。柯达将其定位为色彩饱和、颗粒细、锐度高的日常用卷。",
                "按 ISO 200 测光，适合日光下日常拍摄。",
                "同厂相纸：Kodak Portra Endura。",
                listOf("日常", "旅行", "日光"),
                listOf("感光度" to "ISO 200", "色温平衡" to "日光", "冲洗流程" to "C-41", "手册" to "Kodak E-7022"),
                "Kodak E-7022 技术资料（2023.06）",
                longArrayOf(0x2A2319, 0x4E7C8A, 0xE2AA7E, 0x8CA04B, 0xF7DF94),
                floatArrayOf(0.72f, 0.86f, 0.80f, 0.72f, 0.34f, 0.78f), -2.0f, 3.0f, 1.08f, 1.10f)
            "ultramax" in s -> makeBuiltIn(index, raw, code, "KODAK", "ULTRAMAX", name, 400, "ISO 400", "C-41", "彩负", "在产",
                "3e4fa0", "e9b323", "f6efe3", 0x5B7CFA, "柯达民用 ISO 400 彩负",
                "柯达的通用型 ISO 400 日光彩色负片，C-41 冲洗，面向日常与弱光拍摄。",
                "按 ISO 400 测光。",
                "同厂相纸：Kodak Portra Endura。",
                listOf("日常", "阴天", "室内"),
                listOf("感光度" to "ISO 400", "色温平衡" to "日光", "冲洗流程" to "C-41", "手册" to "Kodak E-7023"),
                "Kodak E-7023 技术资料",
                longArrayOf(0x1E2133, 0x3C5E99, 0xDC987D, 0x5A8F56, 0xF5D26E),
                floatArrayOf(0.64f, 0.80f, 0.86f, 0.78f, 0.36f, 0.74f), -1.8f, 2.6f, 1.16f, 1.00f)
            "ektar" in s -> makeBuiltIn(index, raw, code, "KODAK", "EKTAR", name, 100, "ISO 100", "C-41", "彩负", "2008 起",
                "b8322a", "141210", "f6efe3", 0xD94136, "柯达 ISO 100 高饱和彩负",
                "柯达专业 ISO 100 日光彩色负片，2008 年推出。柯达称其为颗粒最细的彩色负片，色彩饱和度高；宽容度比 Portra 系列窄。",
                "按 ISO 100 测光，曝光宜准确。",
                "同厂相纸：Kodak Portra Endura。",
                listOf("风光", "建筑", "静物"),
                listOf("感光度" to "ISO 100", "色温平衡" to "日光", "冲洗流程" to "C-41", "推出年份" to "2008"),
                "Kodak E-4046 技术资料（2025.01）",
                longArrayOf(0x191F2B, 0x1F5D99, 0xD96C5B, 0x2F8A4E, 0xF5D98B),
                floatArrayOf(0.98f, 0.70f, 0.95f, 0.86f, 0.28f, 0.96f), -1.4f, 2.2f, 1.32f, 0.86f)
            "portra 160" in s -> makeBuiltIn(index, raw, code, "KODAK", "PORTRA", name, 160, "ISO 160", "C-41", "彩负", "2011 起",
                "efe7d4", "e9c27a", "1c1a1a", 0xE6C282, "柯达人像彩负 · ISO 160",
                "柯达 Professional Portra 160，2011 年推出，面向人像与婚礼，低反差。",
                "按 ISO 160 测光；负片宽容度宽，可适当过曝。",
                "同厂相纸：Kodak Portra Endura。",
                listOf("人像", "婚礼", "影棚"),
                listOf("感光度" to "ISO 160", "色温平衡" to "日光", "冲洗流程" to "C-41", "推出年份" to "2011"),
                "Kodak E-4051 技术资料（2025.01）",
                longArrayOf(0x2B2825, 0x6E787E, 0xE8BEA6, 0x7A9674, 0xF7F1E5),
                floatArrayOf(0.92f, 0.92f, 0.62f, 0.52f, 0.28f, 0.88f), -2.0f, 3.4f, 0.90f, 1.26f)
            "portra 400" in s -> makeBuiltIn(index, raw, code, "KODAK", "PORTRA", name, 400, "ISO 400", "C-41", "彩负", "2010 起 · App 参考基准",
                "efe7d4", "e0a030", "1c1a1a", 0xE6A835, "柯达人像彩负 · ISO 400",
                "柯达 Professional Portra 400，2010 年推出，接替 Portra 400NC / 400VC。柯达称其为颗粒最细的高感光度彩色负片。App 以它作为参考基准胶卷。",
                "按 ISO 400 测光；负片对过曝容忍度高，避免大幅欠曝。",
                "同厂相纸：Kodak Portra Endura。",
                listOf("人像", "街头", "旅行", "婚礼"),
                listOf("感光度" to "ISO 400", "色温平衡" to "日光", "冲洗流程" to "C-41", "推出年份" to "2010"),
                "Kodak E-4050 技术资料（2025.01）",
                longArrayOf(0x292521, 0x677A84, 0xE5B698, 0x779468, 0xF7EFE0),
                floatArrayOf(0.84f, 0.96f, 0.68f, 0.58f, 0.30f, 0.84f), -2.0f, 3.8f, 0.94f, 1.30f)
            "portra 800" in s -> {
                val push = if ("push 2" in s) 2 else if ("push 1" in s) 1 else 0
                val isoN = if (push == 2) 3200 else if (push == 1) 1600 else 800
                val isoL = if (push == 2) "EI 3200 (+2)" else if (push == 1) "EI 1600 (+1)" else "ISO 800"
                makeBuiltIn(index, raw, code, "KODAK", "PORTRA", name, isoN, isoL, "C-41", "彩负",
                    if (push == 0) "在产" else "迫冲 +$push 档显影",
                    "efe7d4", "d9762b", "1c1a1a", 0xE07E34,
                    if (push == 0) "柯达人像彩负 · ISO 800" else "Portra 800 迫冲 +$push 档",
                    "柯达 Professional Portra 800，高感光度日光彩色负片；柯达支持迫冲 1–2 档（EI 1600 / 3200），迫冲后反差与颗粒增加。",
                    if (push == 0) "按 ISO 800 测光，适合弱光。" else "按 $isoL 测光，冲洗时延长显影。",
                    "同厂相纸：Kodak Portra Endura。",
                    listOf("弱光", "室内", "夜景", "人像"),
                    listOf("感光度" to isoL, "色温平衡" to "日光", "冲洗流程" to "C-41", "迫冲" to "支持 +1 / +2 档"),
                    "Kodak E-4040 技术资料（2025.01）",
                    longArrayOf(0x241D1B, 0x526478, 0xDE9D7C, 0x69885A, 0xF5D29A),
                    floatArrayOf(max(0.42f, 0.70f - push * 0.14f), 0.88f - push * 0.08f, 0.78f + push * 0.06f, 0.66f + push * 0.12f, 0.44f + push * 0.10f, 0.74f),
                    -2.2f, 3.0f - push * 0.4f, 1.06f + push * 0.16f, 1.12f)
            }
            "c200" in s -> makeBuiltIn(index, raw, code, "FUJIFILM", "C200", name, 200, "ISO 200", "C-41", "彩负", "富士民用彩负",
                "2e7d4f", "f4f1ea", "f6efe3", 0x39A86B, "富士民用 ISO 200 彩负",
                "富士 Fujicolor C200 日光型彩色负片，C-41 冲洗，面向日常拍摄。",
                "按 ISO 200 测光。",
                "同厂相纸：Fujifilm Crystal Archive Type II。",
                listOf("日常", "旅行", "日光"),
                listOf("感光度" to "ISO 200", "色温平衡" to "日光", "冲洗流程" to "C-41"),
                "Fujifilm FUJICOLOR C200 产品资料",
                longArrayOf(0x1C2B26, 0x4A8C7D, 0xE6C2B0, 0x45A86E, 0xEEF4EE),
                floatArrayOf(0.80f, 0.82f, 0.72f, 0.62f, 0.28f, 0.82f), -1.8f, 2.8f, 1.02f, 1.10f)
            "xtra 400" in s -> makeBuiltIn(index, raw, code, "FUJIFILM", "X-TRA", name, 400, "ISO 400", "C-41", "彩负", "已停产",
                "2e7d4f", "c8372d", "f6efe3", 0x2FA36A, "富士 ISO 400 彩负 · 带第 4 感色层",
                "富士 Superia X-TRA 400 日光型彩色负片，带第 4 感色层，用于改善荧光灯等人工光下的色彩还原。",
                "按 ISO 400 测光。",
                "同厂相纸：Fujifilm Crystal Archive Type II。",
                listOf("日常", "阴天", "混合光室内"),
                listOf("感光度" to "ISO 400", "感色层" to "含第 4 感色层", "冲洗流程" to "C-41", "状态" to "已停产"),
                "Fujifilm AF3-151E 产品资料",
                longArrayOf(0x162925, 0x2C786C, 0xD9A292, 0x309E6B, 0xE8F0E6),
                floatArrayOf(0.70f, 0.80f, 0.80f, 0.74f, 0.34f, 0.76f), -1.8f, 2.7f, 1.14f, 1.02f)
            "400h" in s -> makeBuiltIn(index, raw, code, "FUJIFILM", "PRO 400H", name, 400, "ISO 400", "C-41", "彩负", "2021 年宣布停产",
                "dde8da", "2e8a7a", "14302a", 0x56B8A6, "富士专业 ISO 400 彩负 · 带第 4 感色层",
                "富士 Pro 400H 专业彩色负片，带第 4 感色层，面向人像与婚礼；2021 年宣布停产。",
                "按 ISO 400 测光。",
                "同厂相纸：Fujifilm Crystal Archive Type II。",
                listOf("人像", "婚礼", "日光"),
                listOf("感光度" to "ISO 400", "感色层" to "含第 4 感色层", "冲洗流程" to "C-41", "状态" to "2021 年宣布停产"),
                "Fujifilm PRO 400H 技术资料",
                longArrayOf(0x243330, 0x6DA69C, 0xEDCABC, 0x7EC4AE, 0xF5F7F2),
                floatArrayOf(0.84f, 0.94f, 0.60f, 0.48f, 0.28f, 0.84f), -2.0f, 3.6f, 0.86f, 1.32f)
            "vision3 50d" in s -> makeBuiltIn(index, raw, code, "KODAK", "VISION3 50D", name, 50, "EI 50", "ECN-2", "电影", "5203 / 7203",
                "1c1b19", "d89b22", "f4efe4", 0xE6A82E, "柯达日光电影负片 · EI 50",
                "柯达 Vision3 50D（5203 / 7203）日光平衡电影负片，ECN-2 冲洗。柯达称其为颗粒最细的电影负片。",
                "按 EI 50 测光。",
                "电影工作流使用 Kodak 2383 拷贝片。",
                listOf("日光", "风光", "电影"),
                listOf("片号" to "5203 / 7203", "色温平衡" to "日光", "冲洗流程" to "ECN-2"),
                "Kodak VISION3 50D 产品手册",
                longArrayOf(0x1A1B1C, 0x45667A, 0xDEAE8C, 0x5B8554, 0xF7EEDB),
                floatArrayOf(0.99f, 0.96f, 0.72f, 0.64f, 0.22f, 0.98f), -2.2f, 4.0f, 0.96f, 1.34f)
            "vision3 250d" in s -> makeBuiltIn(index, raw, code, "KODAK", "VISION3 250D", name, 250, "EI 250", "ECN-2", "电影", "5207 / 7207",
                "1c1b19", "d89b22", "f4efe4", 0xE29E2B, "柯达日光电影负片 · EI 250",
                "柯达 Vision3 250D（5207 / 7207）中速日光平衡电影负片，ECN-2 冲洗。手册称其带有 2 档扩展高光宽容度。",
                "按 EI 250 测光。",
                "电影工作流使用 Kodak 2383 拷贝片。",
                listOf("日光", "人像", "电影"),
                listOf("片号" to "5207 / 7207", "色温平衡" to "日光", "冲洗流程" to "ECN-2", "手册" to "H-1-5207"),
                "Kodak VISION3 250D 技术资料",
                longArrayOf(0x1B1C1E, 0x486475, 0xDFA986, 0x5F8756, 0xF5E7CE),
                floatArrayOf(0.88f, 0.96f, 0.74f, 0.66f, 0.28f, 0.88f), -2.2f, 3.8f, 0.98f, 1.32f)
            "vision3 200t" in s -> makeBuiltIn(index, raw, code, "KODAK", "VISION3 200T", name, 200, "EI 200", "ECN-2", "电影", "5213 / 7213",
                "1c1b19", "3c78b8", "f4efe4", 0x4C92E0, "柯达灯光电影负片 · EI 200",
                "柯达 Vision3 200T（5213 / 7213）3200K 钨丝灯平衡电影负片，ECN-2 冲洗；日光下不加滤镜偏蓝。",
                "按 EI 200 测光；日光下可加 85 号滤镜校色。",
                "电影工作流使用 Kodak 2383 拷贝片。",
                listOf("室内灯光", "夜景", "电影"),
                listOf("片号" to "5213 / 7213", "色温平衡" to "钨丝灯 3200K", "冲洗流程" to "ECN-2"),
                "Kodak VISION3 200T 产品手册",
                longArrayOf(0x121B26, 0x2F5E82, 0xD4A288, 0x467E78, 0xE6ECF2),
                floatArrayOf(0.90f, 0.94f, 0.72f, 0.68f, 0.34f, 0.88f), -2.2f, 3.6f, 1.00f, 1.28f)
            "vision3 500t" in s -> makeBuiltIn(index, raw, code, "KODAK", "VISION3 500T", name, 500, "EI 500", "ECN-2", "电影", "5219 / 7219",
                "1c1b19", "2d66a8", "f4efe4", 0x3D82D6, "柯达灯光电影负片 · EI 500",
                "柯达 Vision3 500T（5219 / 7219）高感 3200K 钨丝灯平衡电影负片，ECN-2 冲洗。手册称其带有 2 档扩展高光宽容度。背面有 Remjet 防光晕层，CineStill 800T 即去除此层的版本。",
                "按 EI 500 测光，适合钨丝灯与弱光；日光下可加 85 号滤镜校色。",
                "电影工作流使用 Kodak 2383 拷贝片。",
                listOf("夜景", "弱光", "室内灯光", "电影"),
                listOf("片号" to "5219 / 7219", "色温平衡" to "钨丝灯 3200K", "冲洗流程" to "ECN-2", "手册" to "H-1-5219"),
                "Kodak VISION3 500T 产品手册",
                longArrayOf(0x101824, 0x285478, 0xCE997E, 0x3E7D78, 0xF0A268),
                floatArrayOf(0.74f, 0.94f, 0.78f, 0.70f, 0.48f, 0.80f), -2.4f, 3.6f, 1.04f, 1.24f)
            "verita" in s -> makeBuiltIn(index, raw, code, "KODAK", "VERITA 200D", name, 200, "EI 200", "ECN-2", "电影", "5206 / 7206",
                "241a18", "d65032", "f4efe4", 0xE85A38, "柯达日光电影负片 · EI 200",
                "柯达 Verita 200D（5206 / 7206）日光平衡电影负片，ECN-2 冲洗。",
                "按 EI 200 测光。",
                "电影工作流使用 Kodak 2383 拷贝片。",
                listOf("日光", "人像", "电影"),
                listOf("片号" to "5206 / 7206", "色温平衡" to "日光", "冲洗流程" to "ECN-2"),
                "Kodak VERITA 200D 产品手册（2026.04）",
                longArrayOf(0x181214, 0x4E3442, 0xDC926E, 0x4E7D4E, 0xF2C26B),
                floatArrayOf(0.84f, 0.78f, 0.88f, 0.84f, 0.36f, 0.86f), -1.6f, 2.6f, 1.24f, 0.96f)
            "kodachrome" in s -> makeBuiltIn(index, raw, code, "KODAK", "KODACHROME", name, 64, "ISO 64", "K-14", "反转", "1974–2009 · 已停产",
                "d89b22", "a82820", "141210", 0xD9452B, "柯达 ISO 64 反转片 · K-14 冲洗",
                "柯达 Kodachrome 64 日光型彩色反转片（专业版 PKR），采用 K-14 冲洗：成色剂不在乳剂里，冲洗时逐层加入。柯达 E-55 手册的 R/G/B 特性曲线基本平行，中段反差约 2.0，最大密度约 3.3–3.5，扩散 rms 颗粒度 10；手册注明供 5000K 光源下观看。2009 年停产，K-14 冲洗于 2010 年底终止。",
                "按 ISO 64 测光，以高光为准。手册：钨丝灯（3200K）加 80A 滤镜按 EI 16，摄影灯（3400K）加 80B 按 EI 20；曝光 1/10 秒需加 1/3 档并加 CC05R，1 秒以上不建议；不建议迫冲。",
                "反转片直接扫描成正片，不经过相纸。",
                listOf("纪实", "旅行", "日光"),
                listOf("感光度" to "ISO 64（日光）", "冲洗流程" to "K-14", "颗粒度" to "rms 10", "手册反差" to "约 2.0"),
                "Kodak E-55（2009.06；柯达官网已下架，取自第三方存档）",
                longArrayOf(0x171412, 0x26486E, 0xC98863, 0xA82E26, 0xE8C268),
                floatArrayOf(0.94f, 0.42f, 0.86f, 0.88f, 0.24f, 0.94f), -1.3f, 1.1f, 1.98f, 0.46f)
            "ektachrome" in s -> makeBuiltIn(index, raw, code, "KODAK", "EKTACHROME", name, 100, "ISO 100", "E-6", "反转", "2018 复产",
                "1d5c96", "e9b323", "f6efe3", 0x3B8AE0, "柯达 ISO 100 反转片 · E-6",
                "柯达 Ektachrome E100 日光型彩色反转片，E-6 冲洗，2018 年重新推出。",
                "按 ISO 100 测光，以高光为准。",
                "反转片直接扫描成正片，不经过相纸。",
                listOf("风光", "建筑", "产品"),
                listOf("感光度" to "ISO 100", "冲洗流程" to "E-6", "复产年份" to "2018", "色温平衡" to "日光"),
                "Kodak E-4000 技术资料",
                longArrayOf(0x13202E, 0x286DA8, 0xDEB5A2, 0x3E8A78, 0xF2F7FA),
                floatArrayOf(0.94f, 0.46f, 0.82f, 0.80f, 0.22f, 0.94f), -1.4f, 1.2f, 1.86f, 0.50f)
            "provia" in s -> makeBuiltIn(index, raw, code, "FUJIFILM", "PROVIA", name, 100, "ISO 100", "E-6", "反转", "富士专业反转片",
                "2e5d8e", "f4f1ea", "f6efe3", 0x4A90D9, "富士 ISO 100 反转片 · E-6",
                "富士 Provia 100F 专业日光型彩色反转片，E-6 冲洗，色彩还原偏中性。",
                "按 ISO 100 测光，以高光为准。",
                "反转片直接扫描成正片，不经过相纸。",
                listOf("风光", "人像", "产品"),
                listOf("感光度" to "ISO 100", "冲洗流程" to "E-6", "色温平衡" to "日光"),
                "Fujifilm PROVIA 100F 产品资料",
                longArrayOf(0x18212B, 0x3A6C99, 0xE2B29A, 0x429466, 0xF5F5F0),
                floatArrayOf(0.95f, 0.48f, 0.84f, 0.78f, 0.22f, 0.95f), -1.4f, 1.2f, 1.82f, 0.52f)
            "velvia" in s -> makeBuiltIn(index, raw, code, "FUJIFILM", "VELVIA", name, 100, "ISO 100", "E-6", "反转", "RVP 100",
                "246b3e", "c43a4e", "f6efe3", 0x38B86C, "富士 ISO 100 高饱和反转片",
                "富士 Velvia 100（RVP 100）日光型彩色反转片，E-6 冲洗，色彩饱和度高。",
                "按 ISO 100 测光，以高光为准。",
                "反转片直接扫描成正片，不经过相纸。",
                listOf("风光", "自然", "日出日落"),
                listOf("感光度" to "ISO 100", "冲洗流程" to "E-6", "代号" to "RVP 100", "色温平衡" to "日光"),
                "Fujifilm Velvia 100 产品资料",
                longArrayOf(0x12261E, 0x227A4B, 0xD96A42, 0x28A65E, 0xF7CF66),
                floatArrayOf(0.94f, 0.38f, 0.98f, 0.90f, 0.24f, 0.95f), -1.3f, 1.0f, 2.15f, 0.40f)
            "double-x" in s -> makeBuiltIn(index, raw, code, "KODAK", "DOUBLE-X", name, 250, "EI 250", "B&W", "黑白", "5222 / 7222 · 1959 起",
                "242426", "e9b323", "f4f2ec", 0xD8D2C5, "柯达黑白电影负片 · EI 250",
                "柯达 Double-X（5222 / 7222）全色黑白电影负片，1959 年推出至今；日光 EI 250，钨丝灯 EI 200。",
                "按 EI 250（日光）测光。",
                "电影工作流使用 Kodak 2302 黑白拷贝片。",
                listOf("街头", "人像", "电影"),
                listOf("片号" to "5222 / 7222", "曝光指数" to "日光 250 / 钨丝 200", "冲洗流程" to "黑白负片", "推出年份" to "1959"),
                "Kodak H-1-5222 技术资料（2022.03）",
                longArrayOf(0x0C0C0C, 0x3A3A3A, 0x7A7A7A, 0xBABABA, 0xEFEFEF),
                floatArrayOf(0.72f, 0.86f, 0.10f, 0.78f, 0.26f, 0.82f), -2.0f, 3.0f, 1.14f, 1.06f)
            else -> makeBuiltIn(index, raw, code, "KODAK", "TRI-X", name, 200, "EI 200", "B&W 正片", "黑白", "7266",
                "242426", "e9b323", "f4f2ec", 0xE6B038, "柯达黑白反转电影胶片 · EI 200",
                "柯达 Tri-X 反转片 7266，全色黑白反转电影胶片，冲洗后直接得到正像。与暗房志传奇里的 Tri-X 400 负片是不同产品。",
                "按 EI 200（日光）测光，以高光为准。",
                "反转片直接扫描成正片，不经过相纸。",
                listOf("街头", "人像", "纪实"),
                listOf("片号" to "7266", "曝光指数" to "EI 200（日光）", "类型" to "全色黑白反转", "冲洗流程" to "黑白反转"),
                "Kodak TRI-X 7266 技术资料",
                longArrayOf(0x080808, 0x262626, 0x6E6E6E, 0xB8B8B8, 0xF5F5F5),
                floatArrayOf(0.54f, 0.50f, 0.10f, 0.92f, 0.28f, 0.84f), -1.3f, 1.2f, 1.92f, 0.48f)
        }
    }

}

/**
 * Reads the real 36-wavelength (380..730 nm, 10 nm step) spectral sensitivity and dye density
 * tables straight from `assets/filmsim/filmsim.lut`, matching `PALabSpectra` and `build_custom`.
 */
object LabSpectra {
    @Volatile private var rows: Array<Array<Array<FloatArray>>>? = null
    @Volatile private var rawLutBytes: ByteArray? = null

    private fun lutBytes(assets: AssetManager): ByteArray? {
        rawLutBytes?.let { return it }
        return synchronized(this) {
            rawLutBytes?.let { return@synchronized it }
            runCatching {
                val bytes = assets.open("filmsim/filmsim.lut").use { it.readBytes() }
                if (bytes.size > 32 && bytes[6].toInt() == 4 && bytes[7].toInt() == 1) bytes else null
            }.getOrNull()?.also { rawLutBytes = it }
        }
    }

    private fun load(assets: AssetManager): Array<Array<Array<FloatArray>>>? {
        rows?.let { return it }
        return synchronized(this) {
            rows?.let { return@synchronized it }
            runCatching {
                val bytes = lutBytes(assets) ?: return@runCatching null
                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val wd = buf.getInt(8)
                check(wd > 0)
                val n = FilmEngine.filmStocks.size
                Array(n) { s ->
                    Array(2) { row ->
                        Array(if (row == 0) 3 else 4) { ch ->
                            FloatArray(36) { tid ->
                                val off = 16 + (((s * 3 + row) * wd + tid * 2) * 4 + ch) * 4
                                if (off + 4 > bytes.size) 0f else {
                                    val v = buf.getFloat(off)
                                    if (!v.isFinite()) 0f else if (row == 0) 10f.pow(v) else v
                                }
                            }
                        }
                    }
                }
            }.getOrNull()?.also { rows = it }
        }
    }

    /**
     * Real characteristic curves (density above base, R/G/B) at the given stops from mid grey,
     * computed from row 2 (`base * 3 + 2`) of `filmsim.lut` with recipe roots applied identically
     * to `film_engine.cpp` and iOS `PALabSpectra.densityCurves`.
     */
    fun densityCurves(assets: AssetManager, base: Int, roots: Map<String, Float>, stops: FloatArray): Array<FloatArray>? {
        val bytes = lutBytes(assets) ?: return null
        if (base < 0 || base >= FilmEngine.filmStocks.size) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val wd = buf.getInt(8)
        if (wd <= 0) return null
        fun tex(x: Int, ch: Int): Float {
            val off = 16 + (((base * 3 + 2) * wd + x) * 4 + ch) * 4
            if (off + 4 > bytes.size) return 0f
            val v = buf.getFloat(off)
            return if (v.isFinite()) v else 0f
        }
        fun r(k: String): Float = roots[k] ?: 1f
        val positive = tex(12, 3) > 0.5f
        val sgn = if (positive) -1f else 1f
        val gAll = r("contrast")
        val chKeys = arrayOf("r", "g", "b")
        return Array(3) { ch ->
            val cen = FloatArray(3) { tex(4 * it, ch) }
            val amp = FloatArray(3) { tex(4 * it + 1, ch) }
            val sig = FloatArray(3) { 1f / max(tex(4 * it + 2, ch), 1e-4f) }
            val order = (0 until 3).sortedBy { cen[it] }
            val g = (gAll * r("contrast ${chKeys[ch]}")).coerceIn(0.4f, 2.5f)
            for (l in 0 until 3) {
                cen[l] /= g
                sig[l] /= g
            }
            val mid = (cen[0] + cen[1] + cen[2]) / 3f
            val lat = r("latitude")
            for (l in 0 until 3) cen[l] = mid + (cen[l] - mid) * lat
            sig[order[0]] *= r("toe")
            sig[order[2]] *= r("shoulder")
            val dmax = r("dmax")
            val sp = roots["speed ${chKeys[ch]}"] ?: 0f
            for (l in 0 until 3) {
                amp[l] *= dmax
                cen[l] -= sp
            }
            FloatArray(stops.size) { i ->
                val x = stops[i] * 0.30103f
                var d = 0f
                for (l in 0 until 3) {
                    val z = (sgn * (x - cen[l]) / max(sig[l], 1e-3f)).coerceIn(-10f, 10f)
                    d += amp[l] / (1f + 2f.pow(-z * (0.10294312f * z * z + 2.30220556f)))
                }
                d
            }
        }
    }

    private fun warp(v: FloatArray, shift: Float, stretch: Float): FloatArray {
        if (shift == 0f && stretch == 1f) return v.copyOf()
        var peak = 0
        for (i in v.indices) if (v[i] > v[peak]) peak = i
        val st = max(0.1f, stretch)
        return FloatArray(v.size) { x ->
            val s = peak + ((x - peak) - shift / 10f) / st
            val k = floor(s).toInt()
            val f = s - k
            val l0 = if (k in v.indices) v[k] else 0f
            val l1 = if (k + 1 in v.indices) v[k + 1] else 0f
            l0 + (l1 - l0) * f
        }
    }

    fun sensitivity(assets: AssetManager, base: Int, shift: FloatArray, width: FloatArray): Array<FloatArray> {
        val a = load(assets)?.getOrNull(base)?.get(0)
        if (a != null) {
            return Array(3) { ch ->
                val lin = a[ch]
                val moved = warp(lin, shift.getOrElse(ch) { 0f }, width.getOrElse(ch) { 1f })
                val total = lin.sum()
                val now = moved.sum()
                val g = if (now > 0f && total > 0f) total / now else 1f
                FloatArray(36) { i -> moved[i] * g }
            }
        }
        val peaks = floatArrayOf(635f, 545f, 450f)
        val sigmas = floatArrayOf(28f, 26f, 22f)
        return Array(3) { ch ->
            FloatArray(36) { i ->
                val nm = 380f + i * 10f
                val d = (nm - (peaks[ch] + shift.getOrElse(ch) { 0f })) / (sigmas[ch] * max(0.2f, width.getOrElse(ch) { 1f }))
                exp(-0.5f * d * d)
            }
        }
    }

    fun dyes(assets: AssetManager, base: Int, shift: FloatArray, width: FloatArray, mask: Float): Array<FloatArray> {
        val d = load(assets)?.getOrNull(base)?.get(1)
        if (d != null) {
            return Array(4) { ch ->
                if (ch < 3) warp(d[ch], shift.getOrElse(ch) { 0f }, width.getOrElse(ch) { 1f })
                else FloatArray(36) { d[3][it] * mask }
            }
        }
        val peaks = floatArrayOf(650f, 540f, 440f)
        val sigmas = floatArrayOf(36f, 32f, 28f)
        return Array(4) { ch ->
            if (ch < 3) FloatArray(36) { i ->
                val nm = 380f + i * 10f
                val x = (nm - (peaks[ch] + shift.getOrElse(ch) { 0f })) / (sigmas[ch] * max(0.2f, width.getOrElse(ch) { 1f }))
                exp(-0.5f * x * x)
            } else FloatArray(36) { i ->
                val nm = 380f + i * 10f
                val x = (nm - 445f) / 55f
                0.35f * mask * exp(-0.5f * x * x)
            }
        }
    }

    fun wavelengthColor(nm: Float): Int {
        val (r, g, b) = when {
            nm < 440f -> Triple((440f - nm) / 60f, 0f, 1f)
            nm < 490f -> Triple(0f, (nm - 440f) / 50f, 1f)
            nm < 510f -> Triple(0f, 1f, (510f - nm) / 20f)
            nm < 580f -> Triple((nm - 510f) / 70f, 1f, 0f)
            nm < 645f -> Triple(1f, (645f - nm) / 65f, 0f)
            else -> Triple(1f, 0f, 0f)
        }
        return Color.rgb(
            (r.coerceIn(0f, 1f) * 255f).toInt(),
            (g.coerceIn(0f, 1f) * 255f).toInt(),
            (b.coerceIn(0f, 1f) * 255f).toInt(),
        )
    }
}
