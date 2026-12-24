package org.photoall.film.settings

import android.content.Context

/**
 * 暗房志传奇胶卷运行时配方支持：将 12 卷内置官方手册传奇配方（负数 ID -101..-112）的底层
 * 光谱敏感度、染料、乳剂曲线与抑制剂（[roots]）映射到引擎的 `"lab *"` 参数键（参见引擎 CustomStock）。
 *
 * 装入相机时写入基础底片、配方外观参数（[look]）与负数 [Settings.LAB]；切到其它胶卷时自动归零。
 */
object FilmLab {
    const val PREFIX = "lab:" // the stock name a legendary film's cartridge is drawn by

    class Film(
        val id: Int,
        val name: String,
        val iso: Int,
        val base: Int,
        val mix: Int,
        val amount: Float,
        val shift: FloatArray,
        val look: Map<String, Float>,
        val roots: Map<String, Float>, // see [rootKeys]; missing: as it comes
        val colour: Int, // the label's ground
        val band: Int,   // its stripe
        val ink: Int,    // its lettering
        val made: Long,
    ) {
        /** The stock name its cartridge is drawn by (CartridgeSprites, FilmLabel). */
        val stock get() = PREFIX + id

        /** Its name with its ISO, said once ("Velvia 50", not "Velvia 50 50"). */
        val label get() = if (name.contains(iso.toString())) name else "$name $iso"

        /** A root's value ([rootKeys]), as it comes when not moved. */
        fun root(key: String): Float = roots[key] ?: rootDefault(key)
    }

    @Volatile private var cleaned = false

    /**
     * A film made in an earlier build's workshop is no longer loaded (its base stock is). The films
     * themselves ("film-lab") stay on the phone untouched: an update never throws away what was made.
     */
    fun init(context: Context) {
        if (cleaned) return
        cleaned = true
        val app = context.applicationContext
        val sp = app.getSharedPreferences("film-settings", Context.MODE_PRIVATE)
        if (sp.getFloat(Settings.LAB, 0f).toInt() > 0) {
            sp.edit().putFloat(Settings.LAB, 0f).apply()
        }
    }

    operator fun get(id: Int): Film? =
        if (id < 0) org.photoall.film.archive.ArchiveCatalog.legendaryFilmById(id) else null

    /** The legendary film a stock name stands for ("lab:-101"), or null for the engine's own stocks. */
    fun of(stock: String?): Film? = when {
        stock == null || !stock.startsWith(PREFIX) -> null
        else -> get(stock.removePrefix(PREFIX).toIntOrNull() ?: 0)
    }

    /** The legendary film [values] develop with: loaded, its base still the film, film on. */
    fun active(values: SettingValues): Film? {
        val f = get(values[Settings.LAB].toInt()) ?: return null
        if (values["film"].toInt() != f.base || !values.flag(Settings.FILM_ON)) return null
        return f
    }

    /** The engine's keys for [f] (see CustomStock in the engine). */
    fun engineKeys(f: Film): Map<String, Float> {
        val k = hashMapOf(
            "lab base" to f.base.toFloat(), "lab mix" to f.mix.toFloat(), "lab amount" to f.amount,
            "lab shift r" to f.shift[0], "lab shift g" to f.shift[1], "lab shift b" to f.shift[2],
        )
        for (key in rootKeys) if (key != "contrast" && !key.startsWith("contrast ")) k["lab $key"] = f.root(key)
        // the curve's contrast: the whole film's, times each layer's own
        for (ch in listOf("r", "g", "b")) k["lab contrast $ch"] = f.root("contrast") * f.root("contrast $ch")
        return k
    }

    /**
     * A legendary film's roots (the engine's "lab *" keys, but contrast: the whole film's and each
     * layer's own, multiplied).
     */
    val rootKeys = listOf(
        "width r", "width g", "width b",
        "dye shift c", "dye shift m", "dye shift y", "dye width c", "dye width m", "dye width y", "mask",
        "contrast", "contrast r", "contrast g", "contrast b", "latitude", "toe", "shoulder", "dmax",
        "speed r", "speed g", "speed b",
        "coupler r", "coupler g", "coupler b",
        "grain", "halation",
    )

    fun rootDefault(key: String): Float = if (key.startsWith("dye shift") || key.startsWith("speed")) 0f else 1f

    /** Positive / reversal stocks: developed film is already positive, so paper print must stay off. */
    fun isPositive(film: Int): Boolean = film in 16..19 || film == 21

    /**
     * Calibration baseline matching iOS PACustomFilm.lookDefaults (grain amt = 1.0, size = 1.0,
     * hal amt = 1.0, balance = 1 auto-neutral) so Darkroom Archive legendary datasheets align
     * 1:1 with the official reference renders.
     */
    val calibratedLookDefaults: Map<String, Float> = mapOf(
        "film ill" to 0f, "stage clip ev" to 0f, "uv cut" to 0f, "ir cut" to 0f,
        "stage diffusion" to 0f, "stage diff amt" to 0.5f, "stage diff size" to 1.0f, "stage diff warm" to 0.0f,
        "g film" to 1f, "g fast" to 1f, "g slow" to 1f, "hl boost" to 0f, "exhaust" to 0f, "f base" to 1f,
        "cp amt" to 1f, "lang r" to 1.5f, "lang g" to 1.5f, "lang b" to 1.5f, "cp rad" to 20f,
        Settings.FORMAT to 0f, "grain amt" to 1.0f, "size" to 1.0f, "uniform" to 1f, "stage grain blur" to 0.65f,
        "hal amt" to 1f, "radius" to 65f, "hal mids" to 0f, "hal dec" to 0.5f, "hal bnc" to 3f, "scat amt" to 1.0f,
        "strength r" to 1f, "strength g" to 1f, "strength b" to 1f,
        "tune m" to 0f, "tune y" to 0f, "ev paper" to 0f, "g paper" to 1f, "preflash" to 0f, "pf ev" to -10f, "pf m" to 0f, "pf y" to 0f,
        "paper" to 3f, Settings.PRINT_ON to 1f, "g fast p" to 1f, "g slow p" to 1f, "p exh" to 0f, "p base" to 1f, "glare" to 0f,
        "p gamma r" to 1f, "p gamma g" to 1f, "p gamma b" to 1f, Settings.BALANCE to 1f,
        "scan ill" to 5000f, "stage scan sharp" to 0.7f, "stage scan radius" to 0.7f, "stage scan blur" to 0f,
        "stage black" to 0f, "stage white" to 1f, "stage white mode" to 1f, "stage gamut" to 1f,
    )

    /** Loads [f] into [store]: its base film, its look, and itself. Positive stocks force direct scan. */
    fun load(store: SettingValues, f: Film) {
        store[Settings.FILM_ON] = 1f
        store["film"] = f.base.toFloat()
        for ((k, v) in f.look) if (Settings.byKey.containsKey(k)) {
            if (k == Settings.PRINT_ON && isPositive(f.base)) store[k] = 0f else store[k] = v
        }
        if (isPositive(f.base)) store[Settings.PRINT_ON] = 0f
        store[Settings.LAB] = f.id.toFloat()
    }

    /** The stock the camera shows for [values]: the legendary film's ("lab:-101") or null for the stock's own. */
    fun stockName(values: SettingValues): String? = active(values)?.stock

    enum class Kind { Daylight, Tungsten, Slide, Mono }

    fun kind(film: Int): Kind = when (film) {
        13, 14 -> Kind.Tungsten
        in 16..19 -> Kind.Slide
        20, 21 -> Kind.Mono
        else -> Kind.Daylight
    }

    /** Engine settings a legendary film carries (its look); the rest stay the camera's own. */
    val lookKeys = listOf(
        "g film", "g fast", "g slow", "hl boost", "f base",
        "cp amt", "tune m", "tune y",
        "grain amt", "size", "uniform", "hal amt", "radius",
        "paper", Settings.PRINT_ON,
        "film ill", "stage clip ev", "uv cut", "ir cut", "stage diffusion", "stage diff amt", "stage diff size", "stage diff warm",
        "exhaust", "lang r", "lang g", "lang b", "cp rad",
        "stage grain blur", "hal mids", "hal dec", "hal bnc", "scat amt", "strength r", "strength g", "strength b", Settings.FORMAT,
        "ev paper", "g paper", "preflash", "pf ev", "pf m", "pf y",
        "g fast p", "g slow p", "p exh", "p base", "glare", "p gamma r", "p gamma g", "p gamma b", Settings.BALANCE,
        "scan ill", "stage scan sharp", "stage scan radius", "stage scan blur", "stage black", "stage white", "stage white mode", "stage gamut",
    )
}
