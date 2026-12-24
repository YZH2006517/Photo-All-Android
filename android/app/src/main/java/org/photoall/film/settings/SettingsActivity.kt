package org.photoall.film.settings

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsets
import org.photoall.film.camera.CameraActivity
import org.photoall.film.gallery.TuneActivity

/**
 * Phone camera, viewfinder, border, recording, flash, and app settings.
 * All film engine parameters live exclusively in [TuneActivity] (reachable via the top entry card)
 * so Settings and the Tuning Bench never conflict or duplicate controls.
 */
class SettingsActivity : Activity() {
    private lateinit var store: SettingsStore
    private var panel: SettingsPanel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        org.photoall.film.ui.Style.apply(this)
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        // A new theme repaints this screen at once (the camera follows when it resumes).
        store.onChange { key -> if (key == Settings.THEME || key.isEmpty()) recreate() }
        val p = SettingsPanel(
            this,
            store,
            onBench = null,
            onClose = { finish() },
            only = { !TuneActivity.engineParam(it) },
            onTune = {
                org.photoall.film.ui.PageMotion.startForResult(this, Intent(this, TuneActivity::class.java), REQ_TUNE)
            },
            onLog = {
                org.photoall.film.ui.PageMotion.start(this, Intent(this, LogActivity::class.java))
            },
        )
        panel = p
        // RAW capture and keeping the RAW switch each other (SettingsStore): show both
        store.onChange { key -> if (key == Settings.RAW || key == Settings.KEEP_RAW) p.refresh() }
        p.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(p)
    }

    override fun onResume() {
        super.onResume()
        panel?.refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_TUNE && resultCode == TuneActivity.RESULT_SHOOT) {
            org.photoall.film.ui.PageMotion.startCamera(this, Intent(this, CameraActivity::class.java).putExtra(CameraActivity.EXTRA_RAW_FOR, CameraActivity.RAW_FOR_TUNE))
        }
    }

    companion object {
        private const val REQ_TUNE = 101
    }
}

