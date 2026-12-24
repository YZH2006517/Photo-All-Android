package org.photoall.film.gallery

import android.app.ApplicationExitInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import org.photoall.film.engine.Developed
import org.photoall.film.engine.DevelopOptions
import org.photoall.film.engine.Digicam
import org.photoall.film.engine.FilmEngine
import org.photoall.film.export.ExportSpec
import org.photoall.film.export.Icc
import org.photoall.film.export.Tiff
import org.photoall.film.settings.LookFamilies
import org.photoall.film.settings.LutLibrary
import org.photoall.film.settings.Settings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Everything an imported picture is developed with, settled when the button is pressed: the
 * engine's parameters as they stood ([params]) and the look around them. What waits in the
 * queue is this, so changing the camera's film afterwards changes nothing already waiting.
 */
data class LookRecipe(
    val params: Map<String, Float>,
    val filmOn: Boolean, val film: Int, val printOn: Boolean, val paper: Int,
    /** The LUT by its id (its place in the list moves with imports and deletions); null: none. */
    val lutId: String?, val strength: Float,
    val ev: Float, val temp: Float, val tint: Float, val restore: Float, val edr: Float, val meter: Boolean,
    val chromaDenoise: Float, val rawDenoise: Float,
    /** The 传奇 film's id (negative; [film] is then its base); 0: the stock as it comes. */
    val lab: Int = 0,
) {
    /** The LUT's place in the list now; 0 without one. Throws when it was deleted meanwhile. */
    val lut: Int get() = lutId?.let { id -> LutLibrary.indexOf(id).also { check(it > 0) { "这款 LUT 已经被删除" } } } ?: 0

    /**
     * 直出 with nothing on it (no film, no LUT, no exposure or colour change): the picture is
     * not developed at all — shown as it is, and kept as the very file (a JPEG copied byte for
     * byte; another format decoded at full size and saved as asked, untouched). For adding only
     * a border, or only another format.
     */
    val straight: Boolean get() = !filmOn && (lutId == null || strength <= 0f) && ev == 0f && temp == 0f && tint == 0f

    val stock: String get() = org.photoall.film.settings.FilmLab[lab]?.label
        ?: FilmEngine.filmStocks[film.coerceIn(0, FilmEngine.filmStocks.lastIndex)]
    val paperName: String get() = FilmEngine.papers[paper.coerceIn(0, FilmEngine.papers.lastIndex)]
    val text: String get() = if (straight) "直出" else LookFamilies.recipeText(filmOn, printOn, stock, paperName, runCatching { lut }.getOrDefault(0))

    fun toJson(): JSONObject = JSONObject().apply {
        put("params", JSONObject().also { o -> params.forEach { (k, v) -> o.put(k, v.toDouble()) } })
        put("filmOn", filmOn).put("film", film).put("printOn", printOn).put("paper", paper)
        put("lut", lutId ?: "").put("strength", strength.toDouble()).put("ev", ev.toDouble())
        put("temp", temp.toDouble()).put("tint", tint.toDouble()).put("restore", restore.toDouble()).put("edr", edr.toDouble())
        put("meter", meter).put("chroma", chromaDenoise.toDouble()).put("rawNr", rawDenoise.toDouble()).put("lab", lab)
    }

    companion object {
        fun of(o: JSONObject): LookRecipe {
            fun f(k: String) = o.getDouble(k).toFloat()
            val p = o.getJSONObject("params")
            return LookRecipe(p.keys().asSequence().associateWith { p.getDouble(it).toFloat() },
                o.getBoolean("filmOn"), o.getInt("film"), o.getBoolean("printOn"), o.getInt("paper"),
                o.getString("lut").ifEmpty { null }, f("strength"), f("ev"), f("temp"), f("tint"), f("restore"), f("edr"),
                o.getBoolean("meter"), f("chroma"), f("rawNr"), o.optInt("lab", 0))
        }
    }
}

/**
 * One imported picture through the engine and into the album: the same for the import screen's
 * preview and for the queue that works in the background. Not thread safe: one thread each.
 */
class PictureDeveloper(context: Context) : AutoCloseable {
    private val context: Context = context.applicationContext
    private val resolver = this.context.contentResolver
    private var engine: FilmEngine? = null

    private fun engine(): FilmEngine = engine ?: FilmEngine.create(context.assets).also { engine = it }

    override fun close() { engine?.close(); engine = null }

    /**
     * [bitmap] through the recipe (a CCD camera LUT runs on the CPU after it). [space]: the file
     * wants the engine's own 16 bits, in this colour space (a CCD LUT has only 8 to give: then
     * the picture comes back in sRGB and [lastDeep] is false).
     */
    fun develop(bitmap: Bitmap, r: LookRecipe, longEdge: Int, iso: Int, dng: java.nio.ByteBuffer? = null,
                file: String? = null, space: ColorSpace.Named? = null): Pair<Bitmap, Developed> {
        val lut = r.lut
        val digicam = LutLibrary.digicam(lut)?.takeIf { r.strength > 0f }
        val deep = space.takeIf { digicam == null }
        lastDeep = deep != null
        fun prepared(): FilmEngine = engine().also { e ->
            if (digicam != null || lut == 0) e.setCreativeLut(null, LutLibrary.size, 0f)
            else e.setCreativeLut(LutLibrary.table(context, lut), LutLibrary.size, r.strength)
        }
        // A camera RAW: scene light as it was, so no scene restore; exposed as the reference
        // spektrafilm exposes (its own meter), the slider on top; the highlights held by the
        // tone compression a camera RAW kept low for. Whatever goes wrong on the way falls
        // back to the picture's way (see rawDevelop).
        // without film (直出, or a LUT alone) a RAW is the phone's own rendering of it, as the
        // album shows it (the system's decoder), not this engine's develop without film
        val raw = if (r.filmOn) dng?.let { rawDevelop(it, bitmap, r, longEdge, ::prepared, file, deep) } else null
        lastRawUsed = raw != null
        val developed = raw ?: prepared().develop(bitmap, r.params, DevelopOptions(maxLongEdge = longEdge, exposureEv = r.ev,
            seed = Random.nextInt(), displayP3 = false, deep = deep))
        val image = if (digicam == null) developed.bitmap else
            Digicam.apply(context, developed.bitmap, digicam, iso = iso, strength = r.strength, seed = Random.nextInt())
                .also { if (it !== developed.bitmap) developed.bitmap.recycle() }
        // a RAW's gain map too: worked out from the phone's own rendering of it (what it pressed
        // under white is what the scene had above), as for any picture
        Edr.attach(image, bitmap, r.edr)
        return image to developed
    }

    /** Whether the last develop left 16-bit pixels in the engine. */
    private var lastDeep = false
    /** Whether the last develop took the RAW route, and why not when it did not. */
    @Volatile var lastRawUsed = false
        private set
    @Volatile var lastRawFallback: String? = null
        private set

    /**
     * Per file, whether its RAW develop passed the check against the phone's own rendering
     * ("" passed, else why not), decided by its first develop and kept: checked again at
     * every slider move, a file near the line went back and forth between the two ways
     * (a Xiaomi 14 Ultra: an exposure slide jumped from dark to bright and noisy). Worker thread.
     */
    private val rawVerdict = HashMap<String, String>()

    /**
     * A phone's own RAW through the engine, guarded the way the camera's RAW had to be on
     * phones we do not have (docs/COMPATIBILITY.md): sealed for good after the app died in
     * one; refused when too large for the memory left; any engine error, and a result that
     * is plainly wrong next to the phone's own rendering of the same file (blown out, black,
     * a strong colour cast: a DNG this reader misread), fall back to the picture's way.
     * Each fallback is noted for the diagnostics and said once.
     */
    private fun rawDevelop(buffer: java.nio.ByteBuffer, reference: Bitmap, r: LookRecipe, longEdge: Int,
                           prepared: () -> FilmEngine, file: String?, deep: ColorSpace.Named?): Developed? {
        val quirks = context.getSharedPreferences("camera_quirks", Context.MODE_PRIVATE)
        fun fallback(reason: String, e: Throwable? = null): Developed? {
            lastRawFallback = reason
            org.photoall.film.CrashReport.note(context, "导入 RAW 改按图片冲洗：$reason", e ?: IllegalStateException(reason))
            return null
        }
        lastRawFallback = null
        // decided already for this file: the picture's way again, said and noted the first time
        file?.let { rawVerdict[it] }?.takeIf { it.isNotEmpty() }?.let { why -> lastRawFallback = why; return null }
        settleSeal(context)
        if (quirks.getBoolean("import_raw_sealed", false)) return fallback("上次按 RAW 冲洗时应用退出了，这台手机已停用 RAW 导入（更新应用后会再试）")
        val bytes = buffer.capacity().toLong()
        if (bytes > 200_000_000L) return fallback("文件太大（${bytes / 1_048_576} MB）")
        val memory = android.app.ActivityManager.MemoryInfo().also {
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it)
        }
        if (memory.availMem < bytes * 6 + 300_000_000L) return fallback("可用内存不足（${memory.availMem / 1_048_576} MB）")
        rawWork.incrementAndGet()
        quirks.edit().putBoolean("import_raw_inflight", true).commit()
        org.photoall.film.CrashReport.stage(context, "导入 RAW 冲洗（${bytes / 1_048_576} MB）")
        val developed = try {
            buffer.rewind()
            // 测光 off: the RAW at its own exposure (and the file's baseline), not metered to mid-grey
            prepared().developDng(listOf(buffer), r.params + ("stage restore" to 0f), DevelopOptions(maxLongEdge = longEdge,
                matchKey = if (r.meter) org.photoall.film.engine.REFERENCE_EXPOSURE else 0f,
                exposureEv = r.ev, seed = Random.nextInt(), displayP3 = false, localTone = 0.0f,
                chromaDenoise = r.chromaDenoise, rawDenoise = r.rawDenoise, deep = deep))
        } catch (e: Throwable) {
            // a failed submission leaves the engine unusable: the picture's way gets a new one
            if (e.message?.contains("DNG") != true) { runCatching { engine?.close() }; engine = null }
            // a linear DNG (Samsung Expert RAW, Apple ProRAW): told in plain words, not as a failure
            val msg = e.message.orEmpty()
            // a format the engine cannot read stays so: decided once per file, not tried again
            // (and the engine rebuilt) at every slider move
            if (msg.contains("not supported") && file != null) rawVerdict[file] = when {
                msg.contains("X-Trans") -> "富士 X-Trans 的 RAF 引擎暂不能按 RAW 冲洗，已用它内置的成片冲洗，EDR 照常可调"
                else -> "引擎读不了这张 RAW：$msg"
            }
            file?.let { rawVerdict[it] }?.let { return fallback(it, e) }
            if (msg.contains("linear DNG")) return fallback(if (msg.contains("52546"))
                "这是线性 DNG（如三星 Expert RAW，JPEG XL 压缩），引擎暂不能按 RAW 冲洗；已用它内置的全尺寸成片冲洗，效果不受影响"
                else "这是线性 DNG（如三星 Expert RAW、苹果 ProRAW），引擎暂不能按 RAW 冲洗；已用它内置的全尺寸成片冲洗，效果不受影响", e)
            return fallback("引擎读不了这张 RAW：${e.message}", e)
        } finally {
            if (rawWork.decrementAndGet() == 0) quirks.edit().remove("import_raw_inflight").commit()
        }
        if (file != null && rawVerdict[file] == "") return developed
        val why = misread(developed.bitmap, reference)
        if (file != null) rawVerdict[file] = why ?: ""
        if (why != null) {
            developed.bitmap.recycle()
            return fallback(why)
        }
        return developed
    }

    /** A RAW develop plainly wrong next to the phone's own rendering, or null. */
    private fun misread(out: Bitmap, reference: Bitmap): String? {
        fun stats(b: Bitmap): FloatArray {
            val small = Bitmap.createScaledBitmap(if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b, 48, 48, true)
            val px = IntArray(48 * 48).also { small.getPixels(it, 0, 48, 0, 0, 48, 48) }
            var r = 0.0; var g = 0.0; var bl = 0.0; var white = 0
            for (c in px) {
                val cr = Color.red(c) / 255.0; val cg = Color.green(c) / 255.0; val cb = Color.blue(c) / 255.0
                r += cr; g += cg; bl += cb
                if (cr > 0.97 && cg > 0.97 && cb > 0.97) white++
            }
            val n = px.size.toDouble()
            return floatArrayOf((r / n).toFloat(), (g / n).toFloat(), (bl / n).toFloat(), (white / n).toFloat())
        }
        val a = stats(out)
        val b = stats(reference)
        val luma = 0.2126f * a[0] + 0.7152f * a[1] + 0.0722f * a[2]
        if (a[3] > 0.5f && a[3] > b[3] + 0.3f) return "成片大面积过曝（${(a[3] * 100).toInt()}%）"
        if (luma < 0.02f) return "成片几乎全黑"
        fun cast(x: Float, y: Float) = kotlin.math.abs(kotlin.math.ln((x + 0.01f) / (y + 0.01f)))
        val limit = kotlin.math.ln(2.2f)
        if (cast(a[0] / (a[1] + 0.01f), b[0] / (b[1] + 0.01f)) > limit ||
            cast(a[2] / (a[1] + 0.01f), b[2] / (b[1] + 0.01f)) > limit) return "成片严重偏色"
        return null
    }

    /** What one picture became. */
    class Saved(
        /** The file asked for, and (a TIFF's companion, or the file itself) the one the album can show. */
        val uri: Uri, val shown: Uri?, val shownName: String?, val name: String,
        val width: Int, val height: Int, val bits: Int, val bytes: Long, val description: String, val film: String,
        val shot: ShotInfo?, val thumb: Bitmap,
        /** What was done differently from what was asked, in words for the user. */
        val notes: List<String>,
    )

    class Cancelled : Exception("已取消")

    /**
     * One picture, full size, into the album with its recipe and a log. [stage] is told what is
     * being done; [cancelled] is asked between steps (nothing is saved once it says yes).
     */
    fun save(uri: Uri, r: LookRecipe, spec: ExportSpec, quality: Int, private: Boolean, longEdge: Int,
             stage: (String) -> Unit = {}, cancelled: () -> Boolean = { false }): Saved {
        fun step(name: String) { if (cancelled()) throw Cancelled(); stage(name) }
        val start = System.nanoTime()
        val notes = mutableListOf<String>()
        step("读取原图")
        val shot = ShotInfo.read(context, uri)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val log = ShotLog()
        log.put("拍摄", "来源", "导入的照片")
        val text = r.text + " · 导入"
        val film = if (r.filmOn) r.stock else ""
        val stem = "FILM_${stamp}_" + if (r.straight) "straight" else (if (r.filmOn) r.stock.lowercase(Locale.US) else "digital").replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "film" }
        val name = "$stem.${spec.format.extension}"
        val tiff = spec.format == ExportSpec.Format.TIFF

        val image: Bitmap
        var deep = false
        var turned = 0
        if (r.straight) {
            val mime = resolver.getType(uri) ?: ""
            if (mime == "image/jpeg" && spec.format == ExportSpec.Format.JPEG && spec.space == ExportSpec.Space.SRGB) {
                // 直出 with nothing on it: the very file
                step("写入相册")
                val saved = Photos.saveCopy(context, uri, name, "image/jpeg", text, private)
                val small = thumbnail(uri, THUMB) ?: error("读不出照片")
                val size = sizeOf(uri) ?: (small.width to small.height)
                log.put("拍摄", "冲洗方式", "直出：原文件原样存入，未经任何处理")
                log.put("胶片配方", "配方", "直出（不用胶卷、LUT、相纸）")
                log.put("冲洗结果", "文件", name)
                log.save(context, name)
                return Saved(saved, saved, name, name, size.first, size.second, 8, length(saved), text, "", shot, small, notes)
            }
            lastDecodeEmbedded = false
            // straight into the space asked for: what the original had outside sRGB stays
            image = decode(uri, IMPORT_MAX_EDGE, spec.space.named) ?: error("读不出照片")
            log.put("拍摄", "冲洗方式", if (lastDecodeEmbedded) "直出：系统读不出这个 RAW，存的是文件里相机内嵌的 JPEG（原格式 ${mime.ifEmpty { "未知" }}）"
                else "直出：原图像素原样存为 ${spec.format.label}（原格式 ${mime.ifEmpty { "未知" }}）")
            log.put("胶片配方", "配方", "直出（不用胶卷、LUT、相纸）")
            if (tiff) notes += "直出不经过引擎，TIFF 按 8 位存"
        } else {
            // an import comes out at the original's own size (up to the engine's 原尺寸, 8192), not
            // at the camera's 冲洗尺寸 (4096 by default, a 12 MP result); that setting is only the
            // step-down when the memory left would not hold the original, and the step-down is told
            val (edge, reduced) = importEdge(uri, longEdge, spec.deep)
            reduced?.let { notes += it }
            val bitmap = decode(uri, edge) ?: error("读不出照片")
            step("冲洗")
            val dng = RawSource.read(resolver, uri)
            val (made, developed) = develop(bitmap, if (spec.edr || tiff && spec.withJpeg) r else r.copy(edr = 0f),
                maxOf(bitmap.width, bitmap.height), shot?.iso ?: 200, dng, uri.toString(), if (spec.deep) spec.space.named else null)
            if (made !== bitmap) bitmap.recycle()
            deep = lastDeep
            turned = developed.turned
            image = made
            if (tiff && !deep) notes += "CCD 相机 LUT 只有 8 位，TIFF 按 8 位存"
            val fallback = lastRawFallback.takeIf { r.filmOn && dng != null && !lastRawUsed }
            fallback?.let { notes += "按普通照片冲洗：$it" }
            log.put("拍摄", "冲洗方式", if (lastRawUsed) "按 RAW" else fallback?.let { "按图片（$it）" } ?: "按图片")
            log.put("拍摄", "原图尺寸", "按原图尺寸冲洗，长边上限 $edge${reduced?.let { "；$it" } ?: ""}")
            log.put("胶片配方", "配方", r.text)
            log.put("胶片配方", "曝光", "%+.2f EV".format(Locale.US, r.ev))
            if (r.lutId != null) log.put("胶片配方", "LUT 强度", "%.0f%%".format(Locale.US, r.strength * 100))
            log.put("胶片配方", "微调", "色温 %+.0f · 色调 %+.0f · 场景还原 %.0f%% · EDR %s".format(Locale.US,
                r.temp * 100, r.tint * 100, r.restore * 100, if (Edr.supported && image.hasGainmap()) "+%.1f 档".format(Locale.US, r.edr) else "关"))
            log.putEngine(developed.info)
            log.put("冲洗结果", "GPU 时间", "%.1f ms".format(Locale.US, developed.gpuMs))
        }

        step("写入 ${spec.format.label}")
        val bytes: Long
        val main: Uri
        var shown: Uri? = null
        var shownName: String? = null
        if (tiff) {
            val want = Tiff.bytes(image.width, image.height, if (deep) 16 else 8)
            // written in the cache, then moved over: twice its size for a moment
            val free = context.cacheDir.usableSpace
            check(free > want * 2 + 100_000_000L) { "存储空间不足：这张 TIFF 要 ${want / 1_000_000} MB，手机只剩 ${free / 1_000_000} MB" }
            val temp = File.createTempFile("save", ".tif", context.cacheDir)
            try {
                if (deep) {
                    temp.writeBytes(Tiff.head(image.width, image.height, 16, Icc.profile(spec.space.named),
                        spec.space == ExportSpec.Space.SRGB, shot, Photos.SOFTWARE))
                    engine().appendDeep(temp, turned)
                    engine().dropResult()
                } else {
                    val laid = inSpace(image, spec.space.named)
                    Tiff.write8(temp, laid, spec.space.named, shot, Photos.SOFTWARE)
                    if (laid !== image) laid.recycle()
                }
                if (cancelled()) throw Cancelled()
                main = Photos.saveTiff(context, temp, name, private)
                bytes = temp.length()
            } finally { temp.delete() }
            if (spec.withJpeg) {
                stage("写入 JPEG")
                shownName = "$stem.jpg"
                val plain = inSpace(image, ColorSpace.Named.SRGB)
                if (plain !== image && Edr.supported) plain.gainmap = image.gainmap
                shown = Photos.saveJpeg(context, plain, shownName, quality, text, shot, private)
                if (plain !== image) plain.recycle()
            }
        } else {
            val laid = inSpace(image, spec.space.named)
            if (deep) engine().dropResult()
            main = if (spec.format == ExportSpec.Format.PNG) {
                if (Edr.supported) laid.gainmap = null
                Photos.savePng(context, laid, name, text, shot, private)
            } else Photos.saveJpeg(context, laid, name, quality, text, shot, private)
            if (laid !== image) laid.recycle()
            shown = main
            shownName = name
            bytes = length(main)
        }
        val s = THUMB.toFloat() / maxOf(image.width, image.height)
        val thumb = inSpace(Bitmap.createScaledBitmap(image, maxOf(1, (image.width * s).roundToInt()),
            maxOf(1, (image.height * s).roundToInt()), true), ColorSpace.Named.SRGB)
        log.put("冲洗结果", "文件", name)
        log.put("冲洗结果", "格式", "${spec.format.name} · ${spec.space.label} · ${if (tiff && deep) 16 else 8} 位")
        log.put("冲洗结果", "成片尺寸", "${image.width}x${image.height}")
        log.put("冲洗结果", "冲洗用时", "%.2f 秒".format(Locale.US, (System.nanoTime() - start) / 1e9))
        log.save(context, shownName ?: name)
        val out = Saved(main, shown, shownName, name, image.width, image.height, if (tiff && deep) 16 else 8, bytes, text, film, shot, thumb, notes)
        image.recycle()
        return out
    }

    /** [b] in [space], its colours kept (itself when it is already). */
    private fun inSpace(b: Bitmap, space: ColorSpace.Named): Bitmap {
        val want = ColorSpace.get(space)
        if ((b.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)) == want) return b
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888, false, want)
        android.graphics.Canvas(out).drawBitmap(b, 0f, 0f, null)
        return out
    }

    private fun length(uri: Uri): Long = runCatching {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
    }.getOrDefault(0L)

    private fun sizeOf(uri: Uri): Pair<Int, Int>? = runCatching {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }.getOrNull() ?: runCatching {
        // HEIC / DNG the bounds reader may not know: the decoder's header
        var wh: Pair<Int, Int>? = null
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, info, _ ->
            wh = info.size.width to info.size.height
            d.setTargetSize(1, 1)
        }.recycle()
        wh
    }.getOrNull()

    /** The picture's megapixels as it would be exported; 0 when its size cannot be read. */
    fun megapixels(uri: Uri): Float {
        val (w, h) = sizeOf(uri) ?: return 0f
        val k = minOf(1f, IMPORT_MAX_EDGE.toFloat() / maxOf(w, h))
        return w * k * (h * k) / 1e6f
    }

    /**
     * The long edge an import develops at: the original's (at most [IMPORT_MAX_EDGE], the
     * engine's 原尺寸). When the memory left would not hold that develop, the camera's
     * 冲洗尺寸 [fallback] instead, with the words saying so (null when not reduced).
     */
    private fun importEdge(uri: Uri, fallback: Int, deep: Boolean): Pair<Int, String?> {
        val size = sizeOf(uri) ?: return IMPORT_MAX_EDGE to null
        val long = maxOf(size.first, size.second)
        val edge = minOf(long, IMPORT_MAX_EDGE)
        val k = edge.toDouble() / long
        val pixels = (size.first * k) * (size.second * k)
        // the decoded picture, the engine's copies and the result: ~6 RGBA copies, plus headroom;
        // 16 bits add the engine's wide result and its own copy of it
        val need = (pixels * (if (deep) 40 else 24)).toLong() + 300_000_000L
        val memory = android.app.ActivityManager.MemoryInfo().also {
            context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it)
        }
        if (edge > fallback && memory.availMem < need)
            return fallback to "内存不足，这张按长边 $fallback 冲洗（原图长边 $long）"
        return edge to null
    }

    /** Whether the last [decode] had to use the JPEG embedded in a RAW (the system can't read it). */
    @Volatile var lastDecodeEmbedded = false
        private set

    /**
     * At most [edge] px on the long side, upright, 8-bit sRGB in memory the engine can read
     * ([space]: in that space instead). A camera RAW the system can't decode: the JPEG the
     * camera embedded in it instead.
     */
    fun decode(uri: Uri, edge: Int, space: ColorSpace.Named = ColorSpace.Named.SRGB): Bitmap? =
        decodeSystem(uri, edge, space)?.also { lastDecodeEmbedded = false }
            ?: RawSource.embeddedPreview(resolver, uri, edge)?.also { lastDecodeEmbedded = true }

    /** A small one for a list; leaves [lastDecodeEmbedded] alone, so any thread may ask. */
    fun thumbnail(uri: Uri, edge: Int): Bitmap? =
        decodeSystem(uri, edge, ColorSpace.Named.SRGB)?.let { upright(uri, it) } ?: RawSource.embeddedPreview(resolver, uri, edge)

    /** A RAW file's own preview comes as the sensor lay; a JPEG's is turned already (its shape no longer the stored one). */
    private fun upright(uri: Uri, b: Bitmap): Bitmap = runCatching {
        val exif = resolver.openInputStream(uri)?.use { android.media.ExifInterface(it) } ?: return b
        val turn = when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90; 8 -> 270; else -> 0 }
        val w = exif.getAttributeInt(android.media.ExifInterface.TAG_IMAGE_WIDTH, 0)
        val h = exif.getAttributeInt(android.media.ExifInterface.TAG_IMAGE_LENGTH, 0)
        if (turn % 180 == 0 || w == 0 || h == 0 || w == h || (w > h) != (b.width > b.height)) return b
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn.toFloat()) }, true)
    }.getOrDefault(b)

    private fun decodeSystem(uri: Uri, edge: Int, space: ColorSpace.Named): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val s = minOf(1f, edge.toFloat() / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize(maxOf(1, (info.size.width * s).roundToInt()), maxOf(1, (info.size.height * s).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(space))
        }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }.getOrNull()

    companion object {
        /** An import's largest long edge: the engine's 原尺寸 (the camera's largest 冲洗尺寸). */
        val IMPORT_MAX_EDGE = Settings.longEdges.last()
        private const val THUMB = 320

        /** RAW develops under way in this process (the preview's and the queue's may overlap). */
        private val rawWork = AtomicInteger()
        private var sealSettled = false

        /**
         * Once per process: a RAW develop the last process died in seals RAW imports, but only
         * for the build it happened on: an update may well have fixed it, so the next build
         * tries once more (and seals again if it goes down too). A develop cut short by the user
         * (the app swiped away, stopped or updated while the queue worked) says nothing about
         * the phone and seals nothing.
         */
        @Synchronized private fun settleSeal(context: Context) {
            if (sealSettled) return
            sealSettled = true
            val quirks = context.getSharedPreferences("camera_quirks", Context.MODE_PRIVATE)
            val build = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
            if (quirks.getBoolean("import_raw_inflight", false)) {
                if (killedFromOutside(context)) quirks.edit().remove("import_raw_inflight").commit()
                else quirks.edit().remove("import_raw_inflight").putBoolean("import_raw_sealed", true)
                    .putLong("import_raw_sealed_build", build).commit()
            }
            if (quirks.getBoolean("import_raw_sealed", false) && quirks.getLong("import_raw_sealed_build", -1L) != build)
                quirks.edit().remove("import_raw_sealed").remove("import_raw_sealed_build").commit()
        }

        private fun killedFromOutside(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 30) return false
            val last = runCatching {
                context.getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(context.packageName, 0, 6).firstOrNull { it.processName == context.packageName }
            }.getOrNull() ?: return false
            return when (last.reason) {
                ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_PERMISSION_CHANGE, ApplicationExitInfo.REASON_OTHER,
                15, 16 -> true // package state changed, package updated
                ApplicationExitInfo.REASON_SIGNALED -> last.status == 9 // SIGKILL: not a fault of the app's
                else -> false
            }
        }
    }
}
