package org.photoall.film.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import org.photoall.film.gallery.LookRecipe
import org.photoall.film.gallery.PictureDeveloper
import java.io.File

/**
 * Pictures waiting to be developed in the background, and what became of them: worked through
 * one at a time by [ExportService], kept on disk so that nothing is lost when the app is killed.
 * A picture it was killed in the middle of is marked 中断 and only goes again when the user says
 * so (one that takes the app down would otherwise do it at every start).
 *
 * Changed on any thread (under its lock); listeners are told on the main thread.
 */
object ExportQueue {
    enum class State { WAITING, RUNNING, DONE, FAILED, INTERRUPTED }

    /** The look and the file wanted, shared by the pictures sent together. */
    class Batch(val id: Long, val recipe: LookRecipe, val spec: ExportSpec, val quality: Int, val private: Boolean, val longEdge: Int) {
        val title: String by lazy { recipe.text }
    }

    class Item(val id: Long, val source: Uri, val batch: Batch) {
        @Volatile var state = State.WAITING
        /** While running: what is being done. */
        @Volatile var stage = ""
        /** Why it failed, or what was done differently from what was asked. */
        @Volatile var note = ""
        @Volatile var result: Uri? = null
        /** The file the album can show (a TIFF's JPEG, or the result itself). */
        @Volatile var shown: Uri? = null
        @Volatile var name = ""
        @Volatile var size = ""
        @Volatile var bytes = 0L
        @Volatile var tookMs = 0L
        @Volatile internal var cancelled = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val items = mutableListOf<Item>()
    private val listeners = mutableSetOf<() -> Unit>()
    /** Sources being taken in: not yet on the list, but already needed (see [release]). */
    private val arriving = mutableListOf<Uri>()
    private lateinit var app: Context
    private var loaded = false
    private var nextId = 1L

    /** The service is at work (or about to be). */
    @Volatile var running = false
        private set
    /** Asked to stop after the picture in hand. */
    @Volatile var pausing = false
        private set
    /** The camera is developing a shot: the queue lets it through first. */
    @Volatile var cameraBusy = false
    /** Pictures finished since the queue last started, for the notification's count. */
    @Volatile var sessionDone = 0
        private set
    @Volatile var sessionFailed = 0
        private set

    @Synchronized fun load(context: Context) {
        if (loaded) return
        app = context.applicationContext
        loaded = true
        if (!file().exists()) return
        runCatching {
            val root = JSONObject(String(AtomicFile(file()).readFully()))
            nextId = root.getLong("next")
            val batches = HashMap<Long, Batch>()
            val bs = root.getJSONArray("batches")
            for (i in 0 until bs.length()) bs.getJSONObject(i).let { b ->
                batches[b.getLong("id")] = Batch(b.getLong("id"), LookRecipe.of(b.getJSONObject("recipe")), ExportSpec.of(b.getJSONObject("spec")),
                    b.getInt("quality"), b.getBoolean("private"), b.getInt("edge"))
            }
            val list = root.getJSONArray("items")
            for (i in 0 until list.length()) list.getJSONObject(i).let { o ->
                val batch = batches[o.getLong("batch")] ?: return@let
                items += Item(o.getLong("id"), Uri.parse(o.getString("source")), batch).apply {
                    state = State.valueOf(o.getString("state"))
                    note = o.optString("note"); name = o.optString("name"); size = o.optString("size")
                    bytes = o.optLong("bytes"); tookMs = o.optLong("took")
                    result = o.optString("result").ifEmpty { null }?.let(Uri::parse)
                    shown = o.optString("shown").ifEmpty { null }?.let(Uri::parse)
                    if (state == State.RUNNING) { state = State.INTERRUPTED; note = "冲到一半时 App 被关掉了" }
                }
            }
        }.onFailure { Log.w("ExportQueue", "load", it) }
    }

    private fun file() = File(app.filesDir, "export_queue.json")
    private fun thumbs() = File(app.filesDir, "export_thumbs").apply { mkdirs() }
    private fun copies() = File(app.filesDir, "export_sources").apply { mkdirs() }
    fun thumb(item: Item) = File(thumbs(), "${item.id}.jpg")

    @Synchronized private fun save() {
        val root = JSONObject().put("next", nextId)
        root.put("batches", JSONArray().also { a ->
            items.map { it.batch }.distinctBy { it.id }.forEach { b ->
                a.put(JSONObject().put("id", b.id).put("recipe", b.recipe.toJson()).put("spec", b.spec.toJson())
                    .put("quality", b.quality).put("private", b.private).put("edge", b.longEdge))
            }
        })
        root.put("items", JSONArray().also { a ->
            items.forEach { i ->
                a.put(JSONObject().put("id", i.id).put("source", i.source.toString()).put("batch", i.batch.id).put("state", i.state.name)
                    .put("note", i.note).put("name", i.name).put("size", i.size).put("bytes", i.bytes).put("took", i.tookMs)
                    .put("result", i.result?.toString() ?: "").put("shown", i.shown?.toString() ?: ""))
            }
        })
        val f = AtomicFile(file())
        val out = f.startWrite()
        try { out.write(root.toString().toByteArray()); f.finishWrite(out) } catch (e: Throwable) { f.failWrite(out); throw e }
    }

    private fun changed(keep: Boolean = true) {
        if (keep) runCatching { save() }.onFailure { Log.w("ExportQueue", "save", it) }
        main.post { synchronized(listeners) { listeners.toList() }.forEach { it() } }
    }

    fun listen(l: () -> Unit) { synchronized(listeners) { listeners += l } }
    fun unlisten(l: () -> Unit) { synchronized(listeners) { listeners -= l } }

    @Synchronized fun snapshot(): List<Item> = items.toList()

    /** Still to do: waiting, under way, or cut off. */
    @Synchronized fun left(): Int = items.count { it.state == State.WAITING || it.state == State.RUNNING || it.state == State.INTERRUPTED }

    /**
     * Pictures to develop, in the order given. Worker thread: each has to stay readable after the
     * screen that picked it is gone, so its permission is kept, or (a source that grants none)
     * the file copied into the app. Returns how many could not be taken at all.
     */
    fun add(context: Context, sources: List<Uri>, recipe: LookRecipe, spec: ExportSpec, quality: Int, private: Boolean, longEdge: Int): Int {
        load(context)
        val batch = synchronized(this) { arriving += sources; Batch(nextId++, recipe, spec, quality, private, longEdge) }
        var lost = 0
        val fresh = sources.mapNotNull { uri ->
            val id = synchronized(this) { nextId++ }
            val kept = runCatching {
                app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                uri
            }.recoverCatching {
                // its ending kept: what kind of file it is goes by it
                val ending = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(app.contentResolver.getType(uri))
                val copy = File(copies(), if (ending == null) "$id" else "$id.$ending")
                checkNotNull(app.contentResolver.openInputStream(uri)).use { i -> copy.outputStream().use { i.copyTo(it) } }
                FileProvider.getUriForFile(app, "${app.packageName}.files", copy)
            }.onFailure { Log.w("ExportQueue", "source $uri", it); lost++ }.getOrNull()
            kept?.let { Item(id, it, batch) }
        }
        synchronized(this) { items += fresh; sources.forEach { arriving.remove(it) } }
        changed()
        return lost
    }

    /** Sets the service to work on what is left; from a screen in front (the system refuses it otherwise). */
    fun start(context: Context) {
        load(context)
        pausing = false
        val work = synchronized(this) {
            // one cut off goes again, after those that have not had their turn
            val cut = items.filter { it.state == State.INTERRUPTED }
            if (cut.isNotEmpty()) {
                items.removeAll(cut)
                cut.forEach { it.state = State.WAITING; it.note = "" }
                items.addAll(cut)
            }
            val any = items.any { it.state == State.WAITING }
            if (any && !running) { sessionDone = 0; sessionFailed = 0; running = true }
            any
        }
        changed()
        if (work) runCatching { context.startForegroundService(Intent(context, ExportService::class.java)) }
            .onFailure { running = false; Log.w("ExportQueue", "start", it); changed(false) }
    }

    fun pause() { if (running) { pausing = true; changed(false) } }

    /** The service's: the next one, marked as under way; null when there is none, or it was asked to stop. */
    internal fun take(): Item? {
        val next = synchronized(this) {
            val n = if (pausing || !running) null else items.firstOrNull { it.state == State.WAITING }
            if (n == null) { running = false; pausing = false }
            else { n.state = State.RUNNING; n.stage = "准备"; n.note = "" }
            n
        }
        changed()
        return next
    }

    /** The system ended the service early. */
    internal fun stopped(why: String) {
        synchronized(this) {
            if (!running) return
            running = false; pausing = false
            items.filter { it.state == State.RUNNING }.forEach { it.state = State.INTERRUPTED; it.note = why }
        }
        changed()
    }

    internal fun stage(item: Item, what: String) { if (!item.cancelled) { item.stage = what; changed(false) } }

    internal fun done(item: Item, saved: PictureDeveloper.Saved, ms: Long) {
        runCatching { thumb(item).outputStream().use { saved.thumb.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        item.result = saved.uri; item.shown = saved.shown; item.name = saved.name
        item.size = "${saved.width}×${saved.height}" + if (item.batch.spec.format == ExportSpec.Format.TIFF) " · ${saved.bits} 位" else ""; item.bytes = saved.bytes; item.tookMs = ms
        item.note = saved.notes.joinToString("；")
        item.state = State.DONE
        sessionDone++
        release(item)
        changed()
    }

    internal fun failed(item: Item, why: String) {
        if (item.cancelled) forget(listOf(item))
        else { item.note = why; item.state = State.FAILED; sessionFailed++ }
        changed()
    }

    /** Failed ones again, from the end of the line. */
    fun retry(context: Context, which: List<Item>) {
        synchronized(this) {
            val again = which.filter { it.state == State.FAILED || it.state == State.INTERRUPTED }
            items.removeAll(again)
            again.forEach { it.state = State.WAITING; it.note = "" }
            items.addAll(again)
        }
        start(context)
    }

    /** Off the list (its finished file stays in the album); one under way is dropped before it is saved. */
    fun remove(item: Item) {
        if (item.state == State.RUNNING) { item.cancelled = true; item.stage = "正在取消"; return changed(false) }
        forget(listOf(item))
        changed()
    }

    fun clearDone() { forget(snapshot().filter { it.state == State.DONE }); changed() }

    private fun forget(which: List<Item>) {
        synchronized(this) { items.removeAll(which) }
        which.forEach { release(it); thumb(it).delete() }
    }

    /** Its source let go: the permission, or the copy made of it. */
    private fun release(item: Item) {
        copies().listFiles()?.filter { it.name.substringBefore('.') == item.id.toString() }?.forEach { it.delete() }
        // one picture sent twice has one permission: kept while the other still needs it
        synchronized(this) {
            if (item.source in arriving || items.any { it !== item && it.source == item.source && it.state != State.DONE }) return
            runCatching { app.contentResolver.releasePersistableUriPermission(item.source, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}
