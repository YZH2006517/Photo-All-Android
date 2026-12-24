package org.photoall.film.ui

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.ActivityOptionsCompat
import org.photoall.film.R

/**
 * Unified 100%-opaque parallax push/pop transitions for every module in Photo All.
 *
 * Uses ActivityOptions.makeCustomAnimation at startActivity() time (so Samsung One UI &
 * Android 14+ start our exact transition on Frame 0 before the new window attaches) AND
 * Activity.overrideActivityTransition on API 34+ so Back / finish() matches seamlessly.
 */
object PageMotion {
    private val skipNames = setOf(
        "HomeActivity",
        "CameraActivity",
        "WhatsNewActivity",
        "PresetLinkActivity",
        "ZineOpenActivity",
    )

    @JvmStatic
    fun openBundle(context: Context): Bundle =
        ActivityOptions.makeCustomAnimation(context, R.anim.page_open_enter, R.anim.page_open_exit).toBundle()

    @JvmStatic
    fun openCompat(context: Context): ActivityOptionsCompat =
        ActivityOptionsCompat.makeCustomAnimation(context, R.anim.page_open_enter, R.anim.page_open_exit)

    @JvmStatic
    fun studioBundle(context: Context): Bundle =
        ActivityOptions.makeCustomAnimation(context, R.anim.studio_open_enter, R.anim.module_recede_exit).toBundle()

    @JvmStatic
    fun riseBundle(context: Context): Bundle =
        ActivityOptions.makeCustomAnimation(context, R.anim.module_rise_enter, R.anim.module_recede_exit).toBundle()

    @JvmStatic
    fun riseCompat(context: Context): ActivityOptionsCompat =
        ActivityOptionsCompat.makeCustomAnimation(context, R.anim.module_rise_enter, R.anim.module_recede_exit)

    private var lastComponent: String? = null
    private var lastLaunchAt: Long = 0L

    private fun allowLaunch(intent: Intent): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        val key = (intent.component?.className ?: intent.action ?: "") + ":" + (intent.getStringExtra("tool") ?: "")
        if (key == lastComponent && now - lastLaunchAt < 340L) return false
        lastComponent = key
        lastLaunchAt = now
        return true
    }

    @JvmStatic
    fun start(activity: Activity, intent: Intent) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!allowLaunch(intent)) return
        activity.startActivity(intent, openBundle(activity))
        applyOpen(activity)
    }

    /** Instant optical zoom-fade open for Web Studio editors (修图 / LUT / 边框 / 拼图). */
    @JvmStatic
    fun startStudio(activity: Activity, intent: Intent) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!allowLaunch(intent)) return
        activity.startActivity(intent, studioBundle(activity))
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.studio_open_enter, R.anim.module_recede_exit)
        }
    }

    /** Gallery lift-up open for 照片书 / 联机模式 / 调参台 / 导入冲洗 / 观片台. */
    @JvmStatic
    fun startRise(activity: Activity, intent: Intent) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!allowLaunch(intent)) return
        activity.startActivity(intent, riseBundle(activity))
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.module_rise_enter, R.anim.module_recede_exit)
        }
    }

    @JvmStatic
    fun startForResult(activity: Activity, intent: Intent, requestCode: Int) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!allowLaunch(intent)) return
        @Suppress("DEPRECATION")
        activity.startActivityForResult(intent, requestCode, openBundle(activity))
        applyOpen(activity)
    }

    @JvmStatic
    fun startCamera(activity: Activity, intent: Intent) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!allowLaunch(intent)) return
        val opts = ActivityOptions.makeCustomAnimation(
            activity,
            R.anim.camera_open_enter,
            R.anim.camera_open_exit,
        ).toBundle()
        activity.startActivity(intent, opts)
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.camera_open_enter, R.anim.camera_open_exit)
        }
    }

    /** Registers matching open & close transitions on API 34+ for every module Activity. */
    fun attach(activity: Activity) {
        val simple = activity.javaClass.simpleName
        if (simple == "CameraActivity") {
            // Keep Camera's custom morph/fade-in when opening, but play crisp parallax pop on close.
            if (Build.VERSION.SDK_INT >= 34) {
                activity.overrideActivityTransition(
                    Activity.OVERRIDE_TRANSITION_CLOSE,
                    R.anim.page_close_enter,
                    R.anim.page_close_exit,
                )
            }
            return
        }
        if (simple in skipNames) return
        if (Build.VERSION.SDK_INT >= 34) {
            // Respect the caller's open animation (parallax push OR card-to-fullscreen morph),
            // and always register a crisp parallax pop on Back / finish().
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_CLOSE,
                R.anim.page_close_enter,
                R.anim.page_close_exit,
            )
        }
    }

    /** Explicit pre-API-34 open transition after startActivity(). */
    fun applyOpen(activity: Activity) {
        if (Build.VERSION.SDK_INT < 34) {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(R.anim.page_open_enter, R.anim.page_open_exit)
        }
    }
}
