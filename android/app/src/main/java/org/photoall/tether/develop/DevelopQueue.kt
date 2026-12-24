package org.photoall.tether.develop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.photoall.film.gallery.FrameDesign
import org.photoall.film.gallery.FrameDesigner
import org.photoall.film.gallery.ShotInfo
import org.photoall.tether.camera.CameraHub
import org.photoall.tether.camera.CameraItem
import org.photoall.tether.camera.TetherService
import org.photoall.tether.engine.Brightness
import org.photoall.tether.engine.FilmEngine
import org.photoall.tether.engine.Films
import org.photoall.tether.engine.RawFile
import org.photoall.tether.engine.Recipe
import org.photoall.tether.ptp.ObjectInfo
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Tethered transfer & develop queue:
 * 1) Incoming camera shots emit an instant small film preview from the camera's thumbnail
 *    while the full RAW transfers in parallel.
 * 2) Full-size GPU develop runs on a priority single-thread executor: camera shots always
 *    jump ahead of batch/local/redevelop jobs and bypass [paused].
 * 3) Recent originals are cached locally so switching film can redevelop immediately without
 *    re-transferring from the camera.
 * 4) If the camera disconnects mid-transfer, pending camera jobs stay in [Status.WAITING_RECONNECT]
 *    and resume automatically when the cable is plugged back in.
 */
object DevelopQueue {
    private const val REVEAL_EDGE = 1440
    private const val INSTANT_PREVIEW_EDGE = 960

    enum class Status(val text: String) {
        WAITING("排队"),
        WAITING_RECONNECT("待重连"),
        DOWNLOADING("传输"),
        DEVELOPING("冲洗"),
        DONE("完成"),
        FAILED("失败"),
    }

    sealed class Source {
        class Camera(val item: CameraItem) : Source()
        class Local(val uri: Uri, val name: String) : Source()
        class Original(val entry: Library.Entry) : Source()
        class PrintEntry(val entry: Library.Entry, val evDelta: Float = 0f) : Source()
    }

    data class LivePreview(
        val jobId: Long,
        val title: String,
        val bitmap: Bitmap,
        val summary: String,
        val time: Long = System.currentTimeMillis(),
    )

    class Job(
        val id: Long,
        val title: String,
        val source: Source,
        val develop: Boolean,
        val auto: Boolean,
        val recipe: Recipe,
        val rollId: String = "",
        val rollNumber: Int = 0,
        val shotEv: Float = 0f,
    ) {
        @Volatile var status = Status.WAITING
        @Volatile var progress = 0f
        @Volatile var detail = ""
        @Volatile var error: String? = null
        @Volatile var result: Library.Entry? = null
        @Volatile var thumb: Bitmap? = null
        @Volatile var fileName: String? = null
        @Volatile var bytes = 0L
        @Volatile var totalBytes = 0L
        @Volatile var transferStarted = 0L
        @Volatile var transferEnded = 0L
        @Volatile var transferNote: String? = null
        @Volatile var developStarted = 0L
        @Volatile var developEnded = 0L
        @Volatile var created = System.currentTimeMillis()
        @Volatile var plan: List<String> = listOf("传输", "解码 RAW", "冲洗", "存储")
        @Volatile var step = 0
        @Volatile var stepStarted = System.currentTimeMillis()

        val isCamera: Boolean get() = source is Source.Camera
        val finished: Boolean get() = status == Status.DONE || status == Status.FAILED

        fun at(name: String) {
            val i = plan.indexOf(name)
            if (i >= 0) { step = i; stepStarted = System.currentTimeMillis() }
        }
    }

    private class PriorityTask(
        val priority: Int,
        val seq: Long,
        private val task: Runnable,
    ) : Runnable, Comparable<PriorityTask> {
        override fun run() = task.run()
        override fun compareTo(other: PriorityTask): Int {
            val p = priority.compareTo(other.priority)
            return if (p != 0) p else seq.compareTo(other.seq)
        }
    }

    val jobs = CopyOnWriteArrayList<Job>()
    @Volatile var developedThisSession = 0
        private set
    @Volatile var paused: Boolean = false
        private set
    @Volatile var livePreview: LivePreview? = null
        private set

    private val pauseLock = Object()
    private val seqGen = AtomicLong(0L)
    private val listeners = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val transfer = Executors.newSingleThreadExecutor { Thread(it, "tether-transfer") }
    private val previewPool = Executors.newSingleThreadExecutor { Thread(it, "tether-instant-preview") }
    private val developer = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        PriorityBlockingQueue(),
    ) { Thread(it, "tether-develop") }
    private var lastPost = 0L

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private fun changed(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPost < 120) return
        lastPost = now
        main.post { listeners.toList().forEach { it() } }
    }

    val active: Int get() = jobs.count { !it.finished && it.status != Status.WAITING_RECONNECT }
    val pendingCount: Int get() = jobs.count { !it.finished }
    val failedCount: Int get() = jobs.count { it.status == Status.FAILED }

    fun pause() {
        paused = true
        changed()
    }

    fun resume() {
        paused = false
        synchronized(pauseLock) { pauseLock.notifyAll() }
        changed()
    }

    private fun waitIfPaused(job: Job) {
        // Camera shots ALWAYS bypass queue pause (iOS spec §5.3)
        if (job.isCamera) return
        synchronized(pauseLock) {
            while (paused) {
                job.detail = "队列已暂停"
                changed(force = false)
                runCatching { pauseLock.wait(500L) }
            }
        }
    }

    private fun submitDevelop(job: Job, block: () -> Unit) {
        val prio = if (job.isCamera) 0 else 1
        developer.execute(PriorityTask(prio, seqGen.incrementAndGet(), Runnable {
            waitIfPaused(job)
            block()
        }))
    }

    // ---- adding --------------------------------------------------------------------------------

    /** A shot on the camera: copied to the phone, and developed when [develop]. */
    fun addCamera(context: Context, item: CameraItem, develop: Boolean, auto: Boolean = false) {
        val app = context.applicationContext
        if (jobs.any { !it.finished && (it.source as? Source.Camera)?.item?.key == item.key && it.develop == develop }) return
        val recipe = Recipe.load(app)
        val job = Job(
            id = Library.nextId(),
            title = item.name,
            source = Source.Camera(item),
            develop = develop,
            auto = auto,
            recipe = recipe,
        )
        CameraHub.cachedThumb(item.primary)?.let { job.thumb = it }
        jobs += job
        changed()
        TetherService.update(app)
        if (develop) emitInstantPreview(app, job, item)
        transfer.execute { fetch(app, job) }
    }

    /** Develops the camera's tiny embedded thumbnail immediately so the user sees film color right away (§5.2). */
    private fun emitInstantPreview(app: Context, job: Job, item: CameraItem) {
        val srcInfo = item.jpeg ?: item.raw ?: return
        fun renderThumb(thumb: Bitmap) {
            previewPool.execute {
                runCatching {
                    if (job.finished) return@execute
                    job.thumb = thumb
                    val engine = FilmEngine.get(app)
                    val small = engine.developBitmap(
                        thumb, job.recipe, INSTANT_PREVIEW_EDGE,
                        Random.nextInt(1, Int.MAX_VALUE), app, Prefs.displayP3(app),
                    )
                    if (!job.finished) {
                        livePreview = LivePreview(job.id, job.title, small.bitmap, job.recipe.summary())
                        changed()
                    } else {
                        small.bitmap.recycle()
                    }
                }
            }
        }
        val cached = CameraHub.cachedThumb(srcInfo)
        if (cached != null) renderThumb(cached)
        else CameraHub.loadThumb(srcInfo) { bmp -> if (bmp != null) renderThumb(bmp) }
    }

    /** A raw or JPEG file chosen on the phone. */
    fun addLocal(context: Context, uri: Uri, name: String) {
        val app = context.applicationContext
        val job = Job(
            id = Library.nextId(),
            title = name.substringBeforeLast('.'),
            source = Source.Local(uri, name),
            develop = true,
            auto = false,
            recipe = Recipe.load(app),
        )
        jobs += job
        changed()
        transfer.execute {
            try {
                job.status = Status.DOWNLOADING
                job.detail = "读取文件"
                changed()
                val file = Library.copyToCache(app, uri, safe(name))
                submitDevelop(job) { develop(app, job, file, null, null) }
            } catch (e: Throwable) {
                fail(job, e)
            }
        }
    }

    /** Develops an original on the phone again with the current recipe. */
    fun redevelop(context: Context, original: Library.Entry) {
        val app = context.applicationContext
        val job = Job(
            id = Library.nextId(),
            title = original.name.substringBeforeLast('.'),
            source = Source.Original(original),
            develop = true,
            auto = false,
            recipe = Recipe.load(app),
        )
        jobs += job
        changed()
        transfer.execute {
            try {
                job.status = Status.DOWNLOADING
                job.detail = "读取原片"
                changed()
                val file = Library.copyToCache(app, Uri.parse(original.uri), safe(original.name))
                submitDevelop(job) { develop(app, job, file, original.cameraKey, original) }
            } catch (e: Throwable) {
                fail(job, e)
            }
        }
    }

    /**
     * Redevelops a single print using the cached local original (or saved MediaStore original),
     * optionally overriding the recipe or applying a per-shot [evDelta] without mutating global Recipe (§7 / §8).
     */
    fun redevelopPrint(
        context: Context,
        entry: Library.Entry,
        recipeOverride: Recipe? = null,
        evDelta: Float = 0f,
    ) {
        val app = context.applicationContext
        val baseRecipe = recipeOverride ?: Recipe.load(app)
        val effectiveRecipe = if (evDelta != 0f) baseRecipe.copy(ev = (baseRecipe.ev + evDelta).coerceIn(-3f, 3f)) else baseRecipe
        val job = Job(
            id = Library.nextId(),
            title = entry.name.substringBeforeLast('_').ifEmpty { entry.name.substringBeforeLast('.') },
            source = Source.PrintEntry(entry, evDelta),
            develop = true,
            auto = false,
            recipe = effectiveRecipe,
            shotEv = entry.shotEv + evDelta,
        )
        jobs += job
        changed()
        transfer.execute {
            try {
                job.status = Status.DOWNLOADING
                job.detail = "读取本地原片"
                changed()
                val origEntry = entry.original?.let { Library.byUri(it) }
                    ?: entry.cameraKey?.let { Library.originalOf(it) }
                val workDir = File(app.cacheDir, "work").apply { mkdirs() }
                val file: File = when {
                    origEntry != null && runCatching {
                        Library.copyToCache(app, Uri.parse(origEntry.uri), safe(origEntry.name))
                    }.isSuccess -> Library.copyToCache(app, Uri.parse(origEntry.uri), safe(origEntry.name))
                    Library.cachedRecentOriginal(app, entry.cameraKey) != null -> {
                        val c = Library.cachedRecentOriginal(app, entry.cameraKey)!!
                        File(workDir, safe(c.name)).also { c.copyTo(it, overwrite = true) }
                    }
                    Library.cachedRecentOriginal(app, "entry_${entry.id}") != null -> {
                        val c = Library.cachedRecentOriginal(app, "entry_${entry.id}")!!
                        File(workDir, safe(c.name)).also { c.copyTo(it, overwrite = true) }
                    }
                    else -> Library.copyToCache(app, Uri.parse(entry.uri), safe(entry.name))
                }
                submitDevelop(job) { develop(app, job, file, entry.cameraKey, origEntry) }
            } catch (e: Throwable) {
                fail(job, e)
            }
        }
    }

    /** Retries a failed or waiting-reconnect job (§11 / §12). */
    fun retry(context: Context, job: Job) {
        val app = context.applicationContext
        if (!job.finished && job.status != Status.WAITING_RECONNECT) return
        job.status = Status.WAITING
        job.error = null
        job.progress = 0f
        job.detail = "重新排队"
        changed()
        when (val src = job.source) {
            is Source.Camera -> transfer.execute { fetch(app, job) }
            is Source.Local -> transfer.execute {
                try {
                    job.status = Status.DOWNLOADING
                    job.detail = "读取文件"
                    changed()
                    val file = Library.copyToCache(app, src.uri, safe(src.name))
                    submitDevelop(job) { develop(app, job, file, null, null) }
                } catch (e: Throwable) { fail(job, e) }
            }
            is Source.Original -> transfer.execute {
                try {
                    job.status = Status.DOWNLOADING
                    job.detail = "读取原片"
                    changed()
                    val file = Library.copyToCache(app, Uri.parse(src.entry.uri), safe(src.entry.name))
                    submitDevelop(job) { develop(app, job, file, src.entry.cameraKey, src.entry) }
                } catch (e: Throwable) { fail(job, e) }
            }
            is Source.PrintEntry -> {
                jobs.remove(job)
                redevelopPrint(app, src.entry, recipeOverride = job.recipe, evDelta = 0f)
            }
        }
    }

    /** Resumes all camera jobs that paused when the USB cable was disconnected (§12). */
    fun resumePendingCameraJobs(context: Context) {
        val app = context.applicationContext
        jobs.filter { it.status == Status.WAITING_RECONNECT && it.source is Source.Camera }.forEach { job ->
            job.status = Status.WAITING
            job.detail = "重连成功，继续传输"
            changed()
            transfer.execute { fetch(app, job) }
        }
    }

    fun clearFinished() {
        jobs.removeAll { it.finished }
        changed()
    }

    // ---- transfer ------------------------------------------------------------------------------

    private fun fetch(app: Context, job: Job) {
        val item = (job.source as Source.Camera).item
        try {
            val info: ObjectInfo = item.raw ?: item.jpeg ?: throw IllegalStateException("没有可冲洗的照片文件（${item.badge}）")
            job.status = Status.DOWNLOADING
            job.plan = listOf("传输") + (if (info.isRaw) listOf("解码 RAW") else emptyList()) + listOf("冲洗", "存储")
            job.at("传输")
            job.fileName = info.filename
            job.totalBytes = info.size
            job.transferStarted = System.currentTimeMillis()
            changed()
            val existing = Library.originalOf(item.key)
            val file = File(File(app.cacheDir, "work").apply { mkdirs() }, safe(info.filename))
            val cached = CameraHub.cachedOriginal(info) ?: Library.cachedRecentOriginal(app, item.key)
            if (existing != null && runCatching { Library.copyToCache(app, Uri.parse(existing.uri), file.name) }.isSuccess) {
                job.detail = "原片已在手机上"
                job.transferNote = job.detail
            } else if (cached != null && runCatching { cached.copyTo(file, overwrite = true) }.isSuccess) {
                job.detail = "原片已传到手机"
                job.transferNote = job.detail
                if (Prefs.keepOriginal(app) || !job.develop) saveOriginal(app, job, file, info)
            } else {
                val started = System.currentTimeMillis()
                file.outputStream().buffered(1 shl 20).use { out ->
                    CameraHub.download(info, out) { got, total ->
                        job.bytes = got
                        if (total > 0) job.totalBytes = total
                        job.progress = if (total > 0) got.toFloat() / total else 0f
                        job.detail = "%.1f / %.1f MB".format(got / 1048576.0, total / 1048576.0)
                        changed(force = false)
                    }
                }
                val seconds = (System.currentTimeMillis() - started) / 1000.0
                CameraHub.lastSpeed = file.length() / 1048576.0 / seconds.coerceAtLeast(0.01)
                CameraHub.note("传输 ${info.filename}：%.1f MB，%.1f 秒（%.1f MB/s）".format(
                    file.length() / 1048576.0, seconds, file.length() / 1048576.0 / seconds.coerceAtLeast(0.01)))
                Library.cacheRecentOriginal(app, item.key, file)
                if (Prefs.keepOriginal(app) || !job.develop) saveOriginal(app, job, file, info)
            }
            job.progress = 1f
            job.bytes = job.totalBytes
            job.transferEnded = System.currentTimeMillis()
            if (!job.develop) {
                file.delete()
                job.status = Status.DONE
                job.detail = "原片已存到手机"
                changed()
                return
            }
            submitDevelop(job) { develop(app, job, file, item.key, Library.originalOf(item.key)) { pairedJpeg(app, item) } }
        } catch (e: Throwable) {
            if (CameraHub.state != CameraHub.State.CONNECTED) {
                job.status = Status.WAITING_RECONNECT
                job.detail = "相机已断开 · 接上线会继续"
                job.error = null
                CameraHub.note("${job.title} 暂停等待重连")
                changed()
            } else {
                fail(job, e)
            }
        }
    }

    private fun saveOriginal(app: Context, job: Job, file: File, info: ObjectInfo) {
        if (Library.originalOf(info.key) != null) return
        job.detail = "存原片"
        changed()
        val uri = Library.saveOriginal(app, file, info.filename)
        val entry = Library.Entry(
            Library.nextId(), Library.ORIGINAL, uri.toString(), info.filename, Library.mimeOf(info.extension),
            info.key, null, System.currentTimeMillis(), info.captureTime, info.imageWidth, info.imageHeight,
            null, emptyMap(), "",
            rollId = job.rollId, rollNumber = job.rollNumber,
        )
        Library.add(app, entry)
        job.result = entry
        CameraHub.cachedThumb(info)?.let { bmp ->
            runCatching { CameraHub.diskThumb(info.key).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        }
    }

    // ---- develop -------------------------------------------------------------------------------

    private fun pairedJpeg(app: Context, item: CameraItem): File? {
        val jpeg = item.jpeg ?: CameraHub.items.firstOrNull { it.key == item.key }?.jpeg ?: return null
        val file = File(File(app.cacheDir, "work").apply { mkdirs() }, safe(jpeg.filename))
        val cached = CameraHub.cachedOriginal(jpeg)
        if (cached != null) cached.copyTo(file, overwrite = true)
        else file.outputStream().buffered(1 shl 20).use { out -> CameraHub.download(jpeg, out) { _, _ -> } }
        return file
    }

    private fun develop(
        app: Context,
        job: Job,
        file: File,
        cameraKey: String?,
        original: Library.Entry?,
        jpegFallback: (() -> File?)? = null,
    ) {
        var fallbackFile: File? = null
        org.photoall.film.export.ExportQueue.cameraBusy = true
        try {
            job.status = Status.DEVELOPING
            job.progress = 0f
            job.developStarted = System.currentTimeMillis()
            if (job.fileName == null) job.fileName = file.name
            job.detail = "启动 GPU"
            changed()
            val engine = FilmEngine.get(app)
            val recipe = job.recipe
            val longEdge = Prefs.longEdge(app)
            val seed = Random.nextInt(1, Int.MAX_VALUE)
            val ext = file.extension.uppercase(Locale.ROOT)
            val started = System.currentTimeMillis()
            var done: org.photoall.tether.engine.Developed? = null
            var meta: Map<String, String> = emptyMap()
            var source = file
            var rawProblem: String? = null
            var fallbackWhat = "JPEG"
            var orientationFrom: File? = null
            var reveal: List<Reveal.Frame> = emptyList()
            if (ext in ObjectInfo.RAW_EXTENSIONS) {
                job.detail = "解码 RAW"
                job.at("解码 RAW")
                changed()
                val key = RawFile.embeddedJpeg(file.path)?.let { Brightness.key(it) } ?: 0f
                val raw = try {
                    RawFile.open(file.path, longEdge)
                } catch (e: Exception) {
                    var jpeg: File? = null
                    if (jpegFallback != null) {
                        job.detail = "RAW 解不了，取同一张的 JPEG"
                        changed()
                        jpeg = runCatching { jpegFallback() }
                            .onFailure { CameraHub.note("${job.title}：取同一张的 JPEG 失败：${it.message}") }
                            .getOrNull()
                    }
                    if (jpeg == null) {
                        jpeg = embeddedFallback(app, file)
                        if (jpeg != null) {
                            orientationFrom = file
                            fallbackWhat = "RAW 内嵌 JPEG"
                        }
                    }
                    if (jpeg == null) throw e
                    rawProblem = e.message ?: e.toString()
                    CameraHub.note("${job.title}：$rawProblem；改用 ${if (orientationFrom != null) "RAW 内嵌的 JPEG" else jpeg.name} 冲洗")
                    fallbackFile = jpeg
                    source = jpeg
                    null
                }
                if (raw != null) {
                    raw.use {
                        meta = it.meta
                        if (Reveal.wanted) {
                            val steps = Reveal.plan(recipe)
                            job.plan = job.plan.takeWhile { s -> s != "冲洗" } + steps + listOf("全尺寸冲洗", "存储")
                            reveal = runCatching {
                                Reveal.render(engine, it, recipe, key, seed, app, REVEAL_EDGE, Prefs.displayP3(app), job.id) { step ->
                                    job.detail = step
                                    job.at(step)
                                    changed(force = false)
                                }
                            }.onFailure { e -> CameraHub.note("${job.title}：显影动画未生成：${e.message}") }.getOrDefault(emptyList())
                        } else job.plan = job.plan.map { s -> if (s == "冲洗") "全尺寸冲洗" else s }
                        job.detail = "全尺寸冲洗"
                        job.at("全尺寸冲洗")
                        changed()
                        done = try {
                            engine.developRaw(it, recipe, longEdge, key, seed, app, Prefs.displayP3(app), tiffFor(app, job, recipe, meta))
                        } catch (oom: Throwable) {
                            val msg = oom.message.orEmpty()
                            val isMem = oom is OutOfMemoryError || "OUT_OF_DEVICE_MEMORY" in msg || "OUT_OF_HOST_MEMORY" in msg || "内存不足" in msg
                            if (isMem && longEdge > 6000) {
                                System.gc()
                                CameraHub.note("${job.title}：全尺寸显存紧张，自动回退 6000px 冲洗")
                                job.detail = "显存紧张，改用 6000px 冲洗"
                                changed()
                                engine.developRaw(it, recipe, 6000, key, seed, app, Prefs.displayP3(app), tiffFor(app, job, recipe, meta))
                            } else throw oom
                        }
                    }
                    // Preserve original in local cache before Preview.offer moves `file`
                    Library.cacheRecentOriginal(app, cameraKey ?: "job_${job.id}", file)
                    Preview.offer(app, file)
                }
            }
            if (done == null) {
                job.detail = "冲洗 JPEG"
                job.at("冲洗")
                changed()
                val bitmap = decodeJpeg(source, longEdge, orientationFrom) ?: throw IllegalStateException("无法读取 ${source.name}")
                meta = jpegMeta(orientationFrom ?: source)
                done = engine.developBitmap(bitmap, recipe, longEdge, seed, app, Prefs.displayP3(app), tiffFor(app, job, recipe, meta))
                bitmap.recycle()
            }
            val developed = done!!
            job.detail = "存储"
            job.at("存储")
            changed()
            val name = "${job.title}_${safe(Films.short(recipe.film)).replace(" ", "")}.jpg".takeIf { recipe.filmOn }
                ?: "${job.title}_print.jpg"
            val summary = recipe.summary()
            val exif = Library.exifFor(meta, summary)
            val uri = Library.saveJpeg(app, developed.bitmap, name, Prefs.jpegQuality(app), exif)
            val tiff = tiffFile(app, job)
            if (Prefs.lossless(app) && !tiff.exists()) CameraHub.note("${job.title}：无损 TIFF 没生成")
            if (tiff.exists()) {
                job.detail = "存储无损 TIFF"
                changed()
                runCatching { Library.saveFile(app, tiff, name.substringBeforeLast('.') + ".tif", "image/tiff") }
                    .onSuccess { meta = meta + ("lossless" to it.toString()) }
                    .onFailure { CameraHub.note("${job.title}：无损 TIFF 没存上：${it.message}") }
                tiff.delete()
            }
            val entryId = Library.nextId()
            val cacheKey = cameraKey ?: "entry_$entryId"
            if (file.exists()) Library.cacheRecentOriginal(app, cacheKey, file)
            val takenMs = meta["time"]?.toLongOrNull()?.times(1000) ?: System.currentTimeMillis()
            val entry = Library.Entry(
                id = entryId,
                kind = Library.PRINT,
                uri = uri.toString(),
                name = name,
                mime = "image/jpeg",
                cameraKey = cameraKey,
                original = original?.uri,
                time = System.currentTimeMillis(),
                shotTime = takenMs,
                width = developed.bitmap.width,
                height = developed.bitmap.height,
                recipe = recipe.toJson(),
                meta = meta,
                note = developed.note + (rawProblem?.let { "冲洗结果\t来源\t$fallbackWhat（RAW 解不了：$it）\n" } ?: "") +
                    "冲洗结果\t总用时\t%.1f 秒\n".format((System.currentTimeMillis() - started) / 1000.0),
                rollId = job.rollId,
                rollNumber = job.rollNumber,
                shotEv = job.shotEv,
                isFramed = false,
            )
            Reveal.offer(uri.toString(), reveal)
            if (source == file && ext in ObjectInfo.RAW_EXTENSIONS) Preview.latestPrint = uri.toString()
            Library.add(app, entry)

            // §5.4 Auto-frame: if enabled, save an extra framed print into Pictures/PhotoAll Tether
            if (Prefs.autoFrame(app)) {
                runCatching {
                    val design = FrameDesign.load(app)
                    if (!design.empty) {
                        job.detail = "自动加边框"
                        changed(force = false)
                        val shotInfo = ShotInfo.read(app, uri)
                        val filmKey = FilmEngine.filmStocks.getOrNull(recipe.film) ?: ""
                        val data = FrameDesigner.data(app, shotInfo, summary, filmKey, (Library.prints().size + 1).coerceAtLeast(1), takenMs)
                        val framed = FrameDesigner.render(developed.bitmap, design, data, maxLong = 8192)
                        val framedName = name.substringBeforeLast('.') + "_frame.jpg"
                        val framedUri = Library.saveJpeg(app, framed, framedName, Prefs.jpegQuality(app), exif)
                        val framedEntry = Library.Entry(
                            id = Library.nextId(),
                            kind = Library.PRINT,
                            uri = framedUri.toString(),
                            name = framedName,
                            mime = "image/jpeg",
                            cameraKey = cameraKey,
                            original = original?.uri,
                            time = System.currentTimeMillis() + 1L,
                            shotTime = takenMs,
                            width = framed.width,
                            height = framed.height,
                            recipe = recipe.toJson(),
                            meta = meta,
                            note = entry.note + "边框\t自动加边框\t已生成\n",
                            rollId = job.rollId,
                            rollNumber = job.rollNumber,
                            shotEv = job.shotEv,
                            isFramed = true,
                        )
                        framed.recycle()
                        Library.add(app, framedEntry)
                    }
                }.onFailure { e -> CameraHub.note("${job.title}：自动加边框跳过：${e.message}") }
            }

            if (livePreview?.jobId == job.id) livePreview = null
            job.thumb = Bitmap.createScaledBitmap(developed.bitmap, 240, (240 * developed.bitmap.height / developed.bitmap.width.coerceAtLeast(1)).coerceAtLeast(1), true)
            developed.bitmap.recycle()
            job.result = entry
            job.developEnded = System.currentTimeMillis()
            job.status = Status.DONE
            job.progress = 1f
            job.detail = "%.1f 秒 · %s".format((System.currentTimeMillis() - started) / 1000.0, summary) +
                (if (rawProblem != null) " · 用 $fallbackWhat 冲洗（RAW 不支持）" else "")
            developedThisSession++
            CameraHub.note("冲洗 ${job.title}：${job.detail}")
            changed()
            TetherService.update(app)
        } catch (e: Throwable) {
            if (livePreview?.jobId == job.id) livePreview = null
            fail(job, e)
        } finally {
            org.photoall.film.export.ExportQueue.cameraBusy = false
            if (file.exists() && file.parentFile?.name == "work") file.delete()
            fallbackFile?.takeIf { it.exists() && it.parentFile?.name == "work" }?.delete()
        }
    }

    private fun embeddedFallback(app: Context, raw: File): File? {
        val bytes = RawFile.embeddedJpeg(raw.path) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (maxOf(bounds.outWidth, bounds.outHeight) < 1500) return null
        return File(File(app.cacheDir, "work").apply { mkdirs() }, raw.nameWithoutExtension + "_embedded.jpg")
            .apply { writeBytes(bytes) }
    }

    private fun tiffFile(app: Context, job: Job) = File(File(app.cacheDir, "work").apply { mkdirs() }, "lossless_${job.id}.tif")

    private fun tiffFor(app: Context, job: Job, recipe: Recipe, meta: Map<String, String>): org.photoall.tether.engine.TiffRequest? {
        if (!Prefs.lossless(app)) return null
        val time = meta["time"]?.toLongOrNull()?.takeIf { it > 0 }?.let {
            java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(java.util.Date(it * 1000))
        } ?: ""
        return org.photoall.tether.engine.TiffRequest(
            tiffFile(app, job).path, meta["make"] ?: "", meta["model"] ?: "",
            "Photo All 联机 · " + recipe.summary(), time,
        )
    }

    private fun decodeJpeg(file: File, longEdge: Int, orientationFrom: File? = null): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longEdge) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        fun orientation(f: File) = runCatching {
            android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
        }.getOrDefault(1)
        val own = orientation(file)
        val degrees = when (if (own == 1 && orientationFrom != null) orientation(orientationFrom) else own) {
            6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
        }
        if (degrees == 0f) return bitmap
        val turned = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            android.graphics.Matrix().apply { postRotate(degrees) }, true,
        )
        bitmap.recycle()
        return turned
    }

    private fun jpegMeta(file: File): Map<String, String> = runCatching {
        val e = android.media.ExifInterface(file.path)
        buildMap {
            e.getAttribute(android.media.ExifInterface.TAG_MAKE)?.let { put("make", it) }
            e.getAttribute(android.media.ExifInterface.TAG_MODEL)?.let { put("model", it) }
            e.getAttribute("LensModel")?.let { put("lens", it) }
            e.getAttribute(android.media.ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { put("iso", it) }
            e.getAttribute(android.media.ExifInterface.TAG_EXPOSURE_TIME)?.let { put("shutter", it) }
            e.getAttribute(android.media.ExifInterface.TAG_F_NUMBER)?.let { put("aperture", it) }
            e.getAttributeDouble(android.media.ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { put("focal", it.toString()) }
            e.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL)?.let { text ->
                runCatching { java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(text)?.time }
                    .getOrNull()?.let { put("time", (it / 1000).toString()) }
            }
        }
    }.getOrDefault(emptyMap())

    private fun fail(job: Job, e: Throwable) {
        job.status = Status.FAILED
        job.error = e.message ?: e.toString()
        job.detail = job.error ?: ""
        CameraHub.note("${job.title} 失败：${job.error}")
        val what = when (val src = job.source) {
            is Source.Camera -> "相机文件 " + src.item.files.joinToString { "${it.filename}（${it.size} 字节，句柄 0x%08X）".format(it.handle) }
            is Source.Local -> "手机文件 ${src.name}"
            is Source.Original -> "原片 ${src.entry.name}"
            is Source.PrintEntry -> "重冲成片 ${src.entry.name}"
        }
        org.photoall.tether.ErrorLog.record(
            "${if (job.develop) "冲洗" else "导入"} ${job.title} 失败", e,
            "${what}\n配方：${job.recipe.summary()}\n" + (if (job.source is Source.Camera) CameraHub.usbTrace() else ""),
        )
        changed()
    }

    private fun safe(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
}
