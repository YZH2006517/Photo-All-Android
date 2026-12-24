package org.photoall.film.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.util.Log
import org.photoall.film.R
import org.photoall.film.gallery.PictureDeveloper
import java.util.concurrent.Executors

/**
 * Works through [ExportQueue] with the screen off or another app in front: a foreground service
 * with its progress in a notification, one picture at a time on a thread of low priority, so a
 * shot being developed by the camera (and the screen) come first.
 */
class ExportService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val notes by lazy { getSystemService(NotificationManager::class.java) }
    private val developer by lazy { PictureDeveloper(this) }
    private var used = false
    private val lock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "photoall:export").apply { setReferenceCounted(false) }
    }
    private val refresh: () -> Unit = { if (ExportQueue.running) notes.notify(NOTE, progress()) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ExportQueue.load(this)
        if (intent?.action == PAUSE) {
            ExportQueue.pause()
            if (ExportQueue.running) notes.notify(NOTE, progress()) else stopSelf(startId)
            return START_NOT_STICKY
        }
        notes.createNotificationChannel(NotificationChannel(CHANNEL, "导出队列", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "后台冲洗与导出的进度" })
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        startForeground(NOTE, progress(), type)
        notes.cancel(NOTE_DONE)
        ExportQueue.listen(refresh)
        worker.execute { drain(startId) }
        return START_NOT_STICKY
    }

    private fun drain(startId: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (true) {
            val item = ExportQueue.take() ?: break
            lock.acquire(10 * 60_000L)
            // the shutter's own develop first
            var waited = 0
            while (ExportQueue.cameraBusy && waited < 60_000) {
                if (waited == 0) ExportQueue.stage(item, "等相机先冲完")
                Thread.sleep(200); waited += 200
            }
            val start = System.nanoTime()
            used = true
            try {
                val b = item.batch
                val saved = developer.save(item.source, b.recipe, b.spec, b.quality, b.private, b.longEdge,
                    stage = { ExportQueue.stage(item, it) }, cancelled = { item.cancelled })
                ExportQueue.done(item, saved, (System.nanoTime() - start) / 1_000_000)
                saved.thumb.recycle()
            } catch (e: Throwable) {
                if (!item.cancelled) Log.e("ExportQueue", "develop ${item.source}", e)
                // a failed submission leaves the engine unusable, an exhausted memory wants it gone
                runCatching { developer.close() }
                ExportQueue.failed(item, words(e))
            }
        }
        if (lock.isHeld) lock.release()
        finished()
        stopSelf(startId) // only when nothing was sent since: then a later start has its own turn
    }

    private fun words(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            e is OutOfMemoryError -> "内存不足，关掉一些应用后再试"
            m.contains("ENOSPC") || m.contains("No space") -> "存储空间不足"
            e is SecurityException || e is java.io.FileNotFoundException || m == "读不出照片" -> "读不出原图，可能已被删除或移走"
            m.isEmpty() -> e.javaClass.simpleName
            else -> m
        }
    }

    private fun open() = PendingIntent.getActivity(this, 0,
        Intent(this, ExportQueueActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun progress(): Notification {
        val list = ExportQueue.snapshot()
        val done = ExportQueue.sessionDone + ExportQueue.sessionFailed
        val total = done + list.count { it.state == ExportQueue.State.WAITING || it.state == ExportQueue.State.RUNNING }
        val now = list.firstOrNull { it.state == ExportQueue.State.RUNNING }
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_film)
            .setContentTitle(if (ExportQueue.pausing) "冲完这张就暂停" else "正在冲洗 ${minOf(done + 1, maxOf(total, 1))} / ${maxOf(total, 1)}")
            .setContentText(listOfNotNull(now?.stage?.ifEmpty { null }, now?.batch?.spec?.summary).joinToString(" · "))
            .setProgress(maxOf(total, 1), done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(open())
            .apply {
                if (!ExportQueue.pausing) addAction(Notification.Action.Builder(null, "暂停",
                    PendingIntent.getService(this@ExportService, 1, Intent(this@ExportService, ExportService::class.java).setAction(PAUSE),
                        PendingIntent.FLAG_IMMUTABLE)).build())
            }.build()
    }

    /** What came of it, left behind when the work is over. */
    private fun finished() {
        ExportQueue.unlisten(refresh)
        val done = ExportQueue.sessionDone
        val failed = ExportQueue.sessionFailed
        val left = ExportQueue.left()
        if (done + failed == 0 && left == 0) return
        notes.notify(NOTE_DONE, Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_film)
            .setContentTitle(if (left > 0) "导出已暂停，还剩 $left 张" else "导出完成")
            .setContentText(listOfNotNull(if (done > 0) "冲好 $done 张" else null, if (failed > 0) "$failed 张没成功，点开看原因" else null)
                .joinToString("，").ifEmpty { "点开继续" })
            .setContentIntent(open()).setAutoCancel(true).build())
    }

    /** Android 15 lets this run six hours a day: what is left waits for the user. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ExportQueue.stopped("今天的后台时长用完了（系统限制 6 小时），点继续接着冲")
        finished()
        stopSelf()
    }

    override fun onDestroy() {
        ExportQueue.unlisten(refresh)
        worker.execute {
            if (used) developer.close()
            if (lock.isHeld) lock.release()
        }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "export"
        private const val NOTE = 41
        private const val NOTE_DONE = 42
        private const val PAUSE = "org.photoall.film.export.PAUSE"
    }
}
