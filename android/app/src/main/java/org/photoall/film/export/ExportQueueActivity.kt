package org.photoall.film.export

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.photoall.film.gallery.Photos
import org.photoall.film.gallery.PictureDeveloper
import org.photoall.film.gallery.ViewerActivity
import org.photoall.film.settings.LookFamilies
import org.photoall.film.settings.LutLibrary
import org.photoall.film.settings.SettingsSheets
import org.photoall.film.ui.CanisterView
import org.photoall.film.ui.Haptics
import org.photoall.film.ui.Icon
import org.photoall.film.ui.Space
import org.photoall.film.ui.Style
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** 导出队列: how far the background developing is, and every picture sent to it. */
class ExportQueueActivity : Activity() {
    private fun dp(v: Int) = Style.dp(this, v.toFloat())
    private lateinit var summary: View
    private lateinit var headline: TextView
    private lateinit var detail: TextView
    private lateinit var bar: Bar
    private lateinit var main: TextView
    private lateinit var clear: TextView
    private lateinit var actions: View
    private lateinit var empty: View
    private lateinit var list: ListView
    private var items: List<ExportQueue.Item> = emptyList()
    private var tetherJobs: List<org.photoall.tether.develop.DevelopQueue.Job> = emptyList()
    private val loader = Executors.newSingleThreadExecutor()
    private val reader by lazy { PictureDeveloper(this) }
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val refresh: () -> Unit = { sync() }

    override fun onCreate(savedInstanceState: Bundle?) {
        Style.apply(this)
        super.onCreate(savedInstanceState)
        ExportQueue.load(this)
        LutLibrary.load(this)
        build()
        sync()
        askNotes()
    }

    override fun onStart() {
        super.onStart()
        ExportQueue.listen(refresh)
        org.photoall.tether.develop.DevelopQueue.addListener(refresh)
        sync()
    }
    override fun onStop() {
        ExportQueue.unlisten(refresh)
        org.photoall.tether.develop.DevelopQueue.removeListener(refresh)
        super.onStop()
    }
    override fun onDestroy() { loader.shutdownNow(); super.onDestroy() }

    /** The progress is in a notification once this screen is left: asked for once. */
    private fun askNotes() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("import_tune", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notes", false)) return
        prefs.edit().putBoolean("asked_notes", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun words(size: Float, colour: Int) = TextView(this).apply { textSize = size; setTextColor(colour) }

    private fun key(label: String, onClick: (View) -> Unit) = words(15f, Style.TEXT).apply {
        text = label; typeface = Style.medium; gravity = Gravity.CENTER
        Style.pressable(this)
        setOnClickListener { Haptics.tick(it); onClick(it) }
    }

    private fun build() {
        headline = words(26f, Style.TEXT).apply { typeface = Style.medium; Style.numeric(this) }
        detail = words(13.5f, Style.TEXT_2).apply { setLineSpacing(0f, 1.25f) }
        bar = Bar()
        main = key("") { press() }
        clear = key("清除已完成") {
            ExportQueue.clearDone()
            org.photoall.tether.develop.DevelopQueue.clearFinished()
        }
        actions = LinearLayout(this).apply {
            addView(main, LinearLayout.LayoutParams(0, dp(Space.TAP), 1f))
            addView(clear, LinearLayout.LayoutParams(0, dp(Space.TAP), 1f).apply { marginStart = dp(Space.S) })
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.XS), dp(Space.XS), dp(Space.GUTTER), 0)
            addView(ImageView(this@ExportQueueActivity).apply {
                contentDescription = "返回"
                setImageDrawable(Icon(Icon.Kind.BACK, Style.TEXT))
                setPadding(dp(13), dp(13), dp(13), dp(13))
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(words(17f, Style.TEXT).apply { text = "导出队列"; typeface = Style.medium })
        }
        summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.GUTTER), dp(Space.S), dp(Space.GUTTER), dp(Space.L))
            addView(headline)
            addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Space.XS) })
            addView(bar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(Space.M) })
            addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Space.L) })
        }
        list = ListView(this).apply {
            divider = null
            dividerHeight = dp(Space.S)
            selector = android.graphics.drawable.ColorDrawable(0)
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            adapter = rows
        }
        empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(words(17f, Style.TEXT).apply { text = "队列是空的"; typeface = Style.medium; gravity = Gravity.CENTER })
            addView(words(14f, Style.TEXT_2).apply {
                text = "在「导入冲洗」里选好照片和胶卷，按冲洗就会排到这里。\n切到别的应用或锁屏，也会继续冲。"
                gravity = Gravity.CENTER; setLineSpacing(0f, 1.3f)
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(Space.S) })
            setPadding(dp(Space.XXXL), 0, dp(Space.XXXL), dp(Space.X5))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Style.ground()
            addView(header)
            addView(summary)
            addView(FrameLayout(this@ExportQueueActivity).apply {
                addView(list, FrameLayout.LayoutParams(-1, -1))
                addView(empty, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, 0)
                list.setPadding(dp(Space.GUTTER), 0, dp(Space.GUTTER), bars.bottom + dp(Space.XXL))
                insets
            }
        })
    }

    private fun count(s: ExportQueue.State) = items.count { it.state == s }

    private fun sync() {
        if (isFinishing) return
        // what is under way and what wants the user first; the finished after it, the latest on top
        val all = ExportQueue.snapshot()
        items = listOf(ExportQueue.State.RUNNING, ExportQueue.State.FAILED, ExportQueue.State.INTERRUPTED, ExportQueue.State.WAITING)
            .flatMap { s -> all.filter { it.state == s } } + all.filter { it.state == ExportQueue.State.DONE }.sortedByDescending { it.name.substringAfter('_') }
        val dq = org.photoall.tether.develop.DevelopQueue
        tetherJobs = dq.jobs.toList().sortedWith(compareBy(
            { when (it.status) {
                org.photoall.tether.develop.DevelopQueue.Status.DEVELOPING -> 0
                org.photoall.tether.develop.DevelopQueue.Status.DOWNLOADING -> 1
                org.photoall.tether.develop.DevelopQueue.Status.WAITING -> 2
                org.photoall.tether.develop.DevelopQueue.Status.WAITING_RECONNECT -> 3
                org.photoall.tether.develop.DevelopQueue.Status.FAILED -> 4
                org.photoall.tether.develop.DevelopQueue.Status.DONE -> 5
            } },
            { -it.created },
        ))
        val tWaiting = tetherJobs.count { it.status == org.photoall.tether.develop.DevelopQueue.Status.WAITING || it.status == org.photoall.tether.develop.DevelopQueue.Status.WAITING_RECONNECT }
        val tRunning = tetherJobs.count { it.status == org.photoall.tether.develop.DevelopQueue.Status.DOWNLOADING || it.status == org.photoall.tether.develop.DevelopQueue.Status.DEVELOPING }
        val tFailed = tetherJobs.count { it.status == org.photoall.tether.develop.DevelopQueue.Status.FAILED }
        val tDone = tetherJobs.count { it.status == org.photoall.tether.develop.DevelopQueue.Status.DONE }
        val waiting = count(ExportQueue.State.WAITING) + tWaiting
        val running = count(ExportQueue.State.RUNNING) + tRunning
        val cut = count(ExportQueue.State.INTERRUPTED)
        val failed = count(ExportQueue.State.FAILED) + tFailed
        val done = count(ExportQueue.State.DONE) + tDone
        val total = items.size + tetherJobs.size
        val left = waiting + cut + running
        empty.visibility = if (total == 0) View.VISIBLE else View.GONE
        summary.visibility = if (total == 0) View.GONE else View.VISIBLE
        headline.text = when {
            ExportQueue.pausing -> "冲完这张就暂停"
            ExportQueue.running || tRunning > 0 -> "还有 $left 张"
            left > 0 -> "已暂停，剩 $left 张"
            failed > 0 -> "$failed 张没成功"
            else -> "全部冲好了"
        }
        detail.text = when {
            tRunning > 0 -> "联机相机优先冲洗中（队列暂停时也照样冲）"
            ExportQueue.running -> listOfNotNull(remaining(left), "切到别的应用或锁屏也会继续").joinToString(" · ")
            cut > 0 -> "有 $cut 张冲到一半被打断，继续后会重新冲"
            left > 0 -> "按继续接着冲"
            failed > 0 -> "原因写在下面" + if (done > 0) "；另外 $done 张已存进相册" else ""
            else -> "$done 张已存进相册"
        }
        bar.set(if (total == 0) 0f else (done + failed).toFloat() / total)
        bar.visibility = if (left > 0) View.VISIBLE else View.GONE
        val label = when {
            ExportQueue.running && !ExportQueue.pausing -> "暂停"
            left > 0 -> "继续"
            failed > 0 -> "全部重试"
            else -> null
        }
        main.visibility = if (label == null) View.GONE else View.VISIBLE
        main.text = label ?: ""
        val lit = !ExportQueue.running && tRunning == 0
        main.setTextColor(if (lit) Style.ON_ACCENT else Style.TEXT)
        main.background = pill(if (lit) Style.ACCENT else Style.SURFACE, !lit)
        clear.visibility = if (done > 0) View.VISIBLE else View.GONE
        clear.background = pill(Style.SURFACE, true)
        clear.layoutParams = (clear.layoutParams as LinearLayout.LayoutParams).apply { marginStart = if (label == null) 0 else dp(Space.S) }
        actions.visibility = if (label == null && done == 0) View.GONE else View.VISIBLE
        rows.notifyDataSetChanged()
    }

    private fun pill(fill: Int, rim: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat(); setColor(fill); if (rim) setStroke(dp(1), Style.HAIRLINE)
    }

    private fun remaining(left: Int): String? {
        val took = items.filter { it.state == ExportQueue.State.DONE && it.tookMs > 0 }.take(5).map { it.tookMs }
        if (took.isEmpty()) return null
        val s = took.average() * left / 1000
        return if (s < 60) "约 ${maxOf(1, (s / 5).roundToInt()) * 5} 秒" else "约 ${(s / 60).roundToInt()} 分钟"
    }

    private fun press() {
        val dq = org.photoall.tether.develop.DevelopQueue
        when {
            ExportQueue.running && !ExportQueue.pausing -> {
                ExportQueue.pause()
                dq.pause()
            }
            items.any { it.state == ExportQueue.State.WAITING || it.state == ExportQueue.State.INTERRUPTED } || dq.paused -> {
                dq.resume()
                if (items.any { it.state == ExportQueue.State.WAITING || it.state == ExportQueue.State.INTERRUPTED }) ExportQueue.start(this)
            }
            else -> {
                if (items.any { it.state == ExportQueue.State.FAILED || it.state == ExportQueue.State.INTERRUPTED }) ExportQueue.retry(this, items)
                tetherJobs.filter { it.status == org.photoall.tether.develop.DevelopQueue.Status.FAILED }.forEach { dq.retry(this, it) }
            }
        }
        sync()
    }

    // ---- the list --------------------------------------------------------------------------

    private class Row(val box: LinearLayout, val thumb: ImageView, val title: TextView, val line: TextView, val note: TextView,
                      val act: TextView) { var shown = "" }

    private val rows = object : BaseAdapter() {
        override fun getCount() = tetherJobs.size + items.size
        override fun getItem(i: Int): Any = if (i < tetherJobs.size) tetherJobs[i] else items[i - tetherJobs.size]
        override fun getItemId(i: Int) = if (i < tetherJobs.size) -tetherJobs[i].id else items[i - tetherJobs.size].id
        override fun hasStableIds() = true
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old?.tag as? Row ?: make()
            if (i < tetherJobs.size) fillTether(row, tetherJobs[i]) else fill(row, items[i - tetherJobs.size])
            return row.box
        }
    }

    private fun fillTether(row: Row, job: org.photoall.tether.develop.DevelopQueue.Job) {
        val dq = org.photoall.tether.develop.DevelopQueue
        row.title.text = "联机 · ${job.title} · ${job.recipe.summary()}"
        val pct = if (job.status == org.photoall.tether.develop.DevelopQueue.Status.DOWNLOADING && job.progress > 0f) " ${(job.progress * 100).toInt()}%" else ""
        row.line.text = "${job.status.text}$pct\n${job.detail}"
        row.line.setTextColor(
            if (job.status == org.photoall.tether.develop.DevelopQueue.Status.DEVELOPING ||
                job.status == org.photoall.tether.develop.DevelopQueue.Status.DOWNLOADING) Style.TEXT else Style.TEXT_2
        )
        val err = job.error.orEmpty()
        row.note.text = err
        row.note.visibility = if (err.isEmpty()) View.GONE else View.VISIBLE
        row.act.text = when (job.status) {
            org.photoall.tether.develop.DevelopQueue.Status.DONE -> "查看"
            org.photoall.tether.develop.DevelopQueue.Status.FAILED,
            org.photoall.tether.develop.DevelopQueue.Status.WAITING_RECONNECT -> "重试"
            else -> "进行中"
        }
        row.act.visibility = View.VISIBLE
        row.act.setOnClickListener {
            Haptics.tick(it)
            when (job.status) {
                org.photoall.tether.develop.DevelopQueue.Status.DONE -> job.result?.let { e -> ViewerActivity.openTether(this, e.id, e.kind) }
                org.photoall.tether.develop.DevelopQueue.Status.FAILED,
                org.photoall.tether.develop.DevelopQueue.Status.WAITING_RECONNECT -> dq.retry(this, job)
                else -> {}
            }
        }
        row.box.setOnClickListener {
            if (job.status == org.photoall.tether.develop.DevelopQueue.Status.DONE) job.result?.let { e -> ViewerActivity.openTether(this, e.id, e.kind) }
        }
        row.box.setOnLongClickListener(null)
        row.shown = "tether_${job.id}"
        row.thumb.setImageBitmap(job.thumb)
    }

    private fun fill(row: Row, item: ExportQueue.Item) {
        val r = item.batch.recipe
        row.title.text = if (r.straight) "直出" else LookFamilies.recipeText(r.filmOn, r.printOn, CanisterView.displayName(r.stock),
            LookFamilies.paperName(r.paperName), runCatching { r.lut }.getOrDefault(0))
        val spec = item.batch.spec
        // the format, then what is happening to it
        row.line.text = spec.summary + "\n" + when (item.state) {
            ExportQueue.State.WAITING -> "等待中"
            ExportQueue.State.RUNNING -> "${item.stage}…"
            ExportQueue.State.DONE -> "${item.size} · ${megabytes(item.bytes)}"
            ExportQueue.State.FAILED -> "没成功"
            ExportQueue.State.INTERRUPTED -> "被打断"
        }
        row.line.setTextColor(if (item.state == ExportQueue.State.RUNNING) Style.TEXT else Style.TEXT_2)
        row.note.text = item.note
        row.note.visibility = if (item.note.isEmpty()) View.GONE else View.VISIBLE
        row.act.text = when (item.state) {
            ExportQueue.State.DONE -> "分享"
            ExportQueue.State.FAILED, ExportQueue.State.INTERRUPTED -> "重试"
            else -> "移除"
        }
        row.act.visibility = if (item.cancelled) View.INVISIBLE else View.VISIBLE
        row.act.setOnClickListener {
            Haptics.tick(it)
            when (item.state) {
                ExportQueue.State.DONE -> share(item)
                ExportQueue.State.FAILED, ExportQueue.State.INTERRUPTED -> ExportQueue.retry(this, listOf(item))
                else -> ExportQueue.remove(item)
            }
        }
        row.box.setOnClickListener { if (item.state == ExportQueue.State.DONE) open(item) }
        row.box.setOnLongClickListener { more(item); true }
        show(row, item)
    }

    private fun make(): Row {
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Style.SURFACE_2) }
            clipToOutline = true
        }
        val title = words(15f, Style.TEXT).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; typeface = Style.medium }
        val line = words(12.5f, Style.TEXT_2).apply { maxLines = 3; setLineSpacing(0f, 1.15f); Style.numeric(this) }
        val note = words(12.5f, Style.TEXT_2).apply { maxLines = 4; setLineSpacing(0f, 1.2f) }
        val act = words(13.5f, Style.TEXT).apply {
            gravity = Gravity.CENTER; typeface = Style.medium
            setPadding(dp(Space.M), 0, dp(Space.M), 0)
            Style.pressable(this)
        }
        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Space.S), dp(Space.S), dp(Space.XS), dp(Space.S))
            background = Style.listRow(this@ExportQueueActivity, Style.SURFACE, 16f)
            addView(thumb, LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(LinearLayout(this@ExportQueueActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Space.XXS) })
                addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Space.XXS) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(Space.M) })
            addView(act, LinearLayout.LayoutParams(-2, dp(Space.TAP)))
        }
        return Row(box, thumb, title, line, note, act).also { box.tag = it }
    }

    private fun megabytes(b: Long) = if (b < 10_000_000) "%.1f MB".format(b / 1e6) else "${b / 1_000_000} MB"

    /** The result once there is one, the original until then. */
    private fun show(row: Row, item: ExportQueue.Item) {
        val done = item.state == ExportQueue.State.DONE
        val key = "${item.id}:$done"
        if (row.shown == key) return
        row.shown = key
        val have = thumbs[key]
        row.thumb.setImageBitmap(have ?: thumbs["${item.id}:false"])
        if (have != null) return
        runCatching {
            loader.execute {
                val b = runCatching { if (done) BitmapFactory.decodeFile(ExportQueue.thumb(item).path) else reader.thumbnail(item.source, 200) }.getOrNull()
                runOnUiThread {
                    if (b != null) thumbs.put(key, b)
                    if (row.shown == key && b != null) row.thumb.setImageBitmap(b)
                }
            }
        }
    }

    // ---- what a finished one can do -----------------------------------------------------------

    private fun open(item: ExportQueue.Item) {
        val uri = item.shown ?: return openElsewhere(item)
        loader.execute {
            val index = Photos.list(this).indexOfFirst { it.uri.lastPathSegment == uri.lastPathSegment }
            runOnUiThread {
                if (index >= 0) org.photoall.film.ui.PageMotion.start(this, Intent(this, ViewerActivity::class.java).putExtra(ViewerActivity.INDEX, index))
                else say("相册里已经没有这张了")
            }
        }
    }

    private fun openElsewhere(item: ExportQueue.Item) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(item.result, item.batch.spec.format.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) {
            say("手机上没有能打开 TIFF 的应用，分享到电脑上看吧")
        }
    }

    private fun share(item: ExportQueue.Item) {
        fun send(uri: Uri?, mime: String) {
            uri ?: return
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri("", uri) }, "分享照片"))
        }
        val spec = item.batch.spec
        if (spec.format == ExportSpec.Format.TIFF && item.shown != null)
            SettingsSheets.showChoiceSheet(this, "分享哪一份", listOf("JPEG（聊天和社交应用）", "TIFF（传到电脑）"), -1) { i ->
                if (i == 0) send(item.shown, "image/jpeg") else send(item.result, spec.format.mime)
            }
        else send(item.result, spec.format.mime)
    }

    private fun more(item: ExportQueue.Item) {
        if (item.cancelled) return
        val done = item.state == ExportQueue.State.DONE
        SettingsSheets.showConfirmSheet(this, if (done) "从列表移除" else "不冲这张了",
            if (done) "只是从队列里拿掉，相册里的成片还在。" else "原图不受影响。", "移除", onConfirm = { ExportQueue.remove(item) })
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    /** A thin line of progress, sliding to where it is. */
    private inner class Bar : View(this) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var at = -1f
        private var goal = -1f
        private var anim: android.animation.ValueAnimator? = null
        fun set(v: Float) {
            if (v == goal) return
            contentDescription = "进度 ${(v * 100).roundToInt()}%"
            goal = v
            anim?.cancel()
            if (at < 0f) { at = v; invalidate(); return }
            anim = android.animation.ValueAnimator.ofFloat(at, v).apply {
                duration = 360; interpolator = android.view.animation.DecelerateInterpolator(1.6f)
                addUpdateListener { at = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val r = height / 2f
            paint.color = Style.SURFACE_2
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
            if (at <= 0f) return
            paint.color = Style.ACCENT
            c.drawRoundRect(0f, 0f, maxOf(height.toFloat(), width * at), height.toFloat(), r, r, paint)
        }
    }
}
