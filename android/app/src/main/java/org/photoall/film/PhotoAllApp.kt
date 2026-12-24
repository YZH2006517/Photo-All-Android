package org.photoall.film

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController

/** Only to catch crashes from the first moment, in every screen. */
class PhotoAllApp : Application() {
    private companion object { const val CLASSIC_ONCE = "classic_default_1" }

    override fun onCreate() {
        super.onCreate()
        // the GPU probe's process (engine/GpuProbe): only there to compile, nothing to set up
        if (getProcessName().endsWith(org.photoall.film.engine.GpuProbe.PROCESS_SUFFIX)) return
        CrashReport.install(this)
        org.photoall.film.settings.FilmLab.init(this)
        // 经典 is the default style: a new install starts in it, and so does the first start of
        // this version over an older one (once; the user can change it after, it stays as chosen)
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        if (!ui.getBoolean(CLASSIC_ONCE, false)) {
            org.photoall.film.settings.SettingsStore(this)[org.photoall.film.settings.Settings.THEME] =
                org.photoall.film.settings.Settings.CLASSIC_THEME.toFloat()
            ui.edit().putBoolean(CLASSIC_ONCE, true).apply()
        }
        org.photoall.film.ui.Christmas.arrive(this)
        org.photoall.film.engine.GpuProbe.app = this
        org.photoall.film.ui.Christmas.app = this
        org.photoall.film.ui.LauncherIcon.watch(this)
        resetQuirksAfterSystemUpdate()
        // the latest photo's colours for 经典's ground, read now: every screen opens on them
        org.photoall.film.ui.Style.loadAmbient(this)
        // no status bar in any screen of the app: it comes back only on a swipe from the top
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                hideStatusBar(activity)
                // 圣诞 ran out while the app was in the background (the camera looks for itself)
                if (org.photoall.film.ui.Christmas.expire(activity) && (activity is org.photoall.film.gallery.GalleryActivity ||
                    activity is org.photoall.film.gallery.LightboxActivity || activity is org.photoall.film.settings.SettingsActivity)) activity.recreate()
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                org.photoall.film.ui.PageMotion.attach(activity)
                org.photoall.film.ui.LauncherIcon.created(activity)
            }
            // 经典: the screen's panes on QWEA0's liquid glass (after the screen is built)
            override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
                hideStatusBar(activity)
                org.photoall.film.ui.LiquidKeys.install(activity)
            }
            override fun onActivityStarted(activity: Activity) = org.photoall.film.ui.LauncherIcon.started()
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) = org.photoall.film.ui.LauncherIcon.stopped(activity)
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) = org.photoall.film.ui.LauncherIcon.destroyed(activity)
        })
    }

    /**
     * What this phone needed (`camera_quirks`) was learnt on one system build; an update may
     * have fixed the camera driver, so after one it is all tried again: cleared here, before
     * any screen reads it, and said on the camera screen (CameraActivity). The first start
     * only notes the build (nothing to compare with). The GPU's own memory is keyed by the
     * build already. An import in progress (`import_raw_inflight`) is kept: it still says the
     * last one died.
     */
    private fun resetQuirksAfterSystemUpdate() {
        val q = getSharedPreferences("camera_quirks", MODE_PRIVATE)
        val build = android.os.Build.FINGERPRINT
        val seen = q.getString("system_build", null)
        if (seen == build) return
        val keep = setOf("system_build", "stall_reset_v39", "import_raw_inflight", "quirks_reset_notice")
        val learnt = q.all.keys.filter { it !in keep }
        q.edit().apply {
            if (seen != null && learnt.isNotEmpty()) {
                learnt.forEach { remove(it) }
                putBoolean("quirks_reset_notice", true)
            }
            putString("system_build", build)
        }.commit()
    }

    private fun hideStatusBar(activity: Activity) {
        val window = activity.window ?: return
        val apply: () -> Unit = {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        apply()
        window.decorView.post(apply)
    }
}
