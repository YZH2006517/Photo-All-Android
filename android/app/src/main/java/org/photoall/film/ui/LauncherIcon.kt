package org.photoall.film.ui

import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.photoall.film.camera.CameraActivity
import org.photoall.film.gallery.GalleryActivity
import org.photoall.film.home.HomeActivity

/**
 * The launcher's icon: the app's own, or 圣诞's for its week. Each is an alias of the home screen in
 * the manifest, and one of them is on.
 *
 * Turning an alias off, the system also drops the task that was opened through it. So it is done
 * only once the app has been left on a screen where nothing is lost by it ([idle]);
 * and at the end of the week by a job, whether or not the app is opened again.
 */
object LauncherIcon {
    private const val JOB = 20261231
    private val main = Handler(Looper.getMainLooper())
    private val open = LinkedHashSet<Activity>()
    private var started = 0

    private fun alias(c: Context, name: String) = ComponentName(c.packageName, "org.photoall.film.$name")

    private fun christmasOn(c: Context) =
        c.packageManager.getComponentEnabledSetting(alias(c, "IconChristmas")) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** Left with nothing half done: only the home screen, the camera or the album open. */
    private fun idle() = started == 0 && open.all { it is HomeActivity || it is CameraActivity || it is GalleryActivity }

    fun created(a: Activity) { open += a }
    fun destroyed(a: Activity) { open -= a }
    fun started() { started++; main.removeCallbacksAndMessages(null) }
    fun stopped(a: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started > 0 || a.isChangingConfigurations || christmasOn(a) == Christmas.open) return
        val app = a.applicationContext
        main.postDelayed({ if (idle()) runCatching { set(app) } }, 900)
    }

    /** The icon that the day asks for. */
    private fun set(c: Context) {
        val christmas = Christmas.open
        if (christmasOn(c) == christmas) return
        val pm = c.packageManager
        val on = alias(c, if (christmas) "IconChristmas" else "IconClassic")
        val off = alias(c, if (christmas) "IconClassic" else "IconChristmas")
        val yes = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val no = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (Build.VERSION.SDK_INT >= 33) pm.setComponentEnabledSettings(listOf(
            PackageManager.ComponentEnabledSetting(on, yes, PackageManager.DONT_KILL_APP),
            PackageManager.ComponentEnabledSetting(off, no, PackageManager.DONT_KILL_APP)))
        else {
            // the new one first: the app is never without an icon
            pm.setComponentEnabledSetting(on, yes, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(off, no, PackageManager.DONT_KILL_APP)
        }
        if (christmas) watch(c)
    }

    /** Asks to be woken when the week is over. */
    fun watch(c: Context) {
        if (!Christmas.open || !christmasOn(c)) return
        val jobs = c.getSystemService(JobScheduler::class.java) ?: return
        val wait = (Christmas.end - System.currentTimeMillis()).coerceAtLeast(0L) + 5_000L
        runCatching {
            jobs.schedule(JobInfo.Builder(JOB, ComponentName(c, Over::class.java))
                .setMinimumLatency(wait).setOverrideDeadline(wait + 30 * 60_000L).setPersisted(true).build())
        }
    }

    class Over : JobService() {
        override fun onStartJob(params: JobParameters): Boolean {
            if (Christmas.open) { watch(applicationContext); return false } // the phone's clock was set back
            Christmas.expire(applicationContext)
            // in use at midnight: it goes when the app is next left
            if (idle()) runCatching { set(applicationContext) }
            return false
        }
        override fun onStopJob(params: JobParameters) = false
    }
}
