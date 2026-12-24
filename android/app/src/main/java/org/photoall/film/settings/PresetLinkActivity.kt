package org.photoall.film.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * A preset shared as a QR code: the phone's camera (or any scanner) opens its link
 * (photoall://preset/…) here. What it holds is shown first; kept in the list, or kept and
 * put on at once. Nothing is changed without the user's tap.
 */
class PresetLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        org.photoall.film.ui.Style.apply(this)
        super.onCreate(savedInstanceState)
        val link = intent?.dataString.orEmpty().trim()
        LutLibrary.load(this)
        val preset = Presets.fromLink(link)
        if (preset == null) {
            Toast.makeText(this, org.photoall.film.R.string.preset_invalid_qr, Toast.LENGTH_LONG).show()
            finish(); return
        }
        val parts = Presets.Part.values().filter { it in preset.parts }.joinToString(" · ") { it.label }
        val missingLutHint = if (preset.lutId != null && LutLibrary.indexOf(preset.lutId) == 0) {
            val lName = preset.lutLabel ?: preset.lutId
            if (preset.lutUser) getString(org.photoall.film.R.string.preset_missing_user_lut, lName)
            else getString(org.photoall.film.R.string.preset_missing_builtin_lut, lName)
        } else ""
        AlertDialog.Builder(this)
            .setTitle(getString(org.photoall.film.R.string.preset_import_title, preset.name))
            .setMessage(getString(org.photoall.film.R.string.preset_import_body, parts) + missingLutHint)
            .setNegativeButton(org.photoall.film.R.string.common_cancel) { _, _ -> finish() }
            .setNeutralButton(org.photoall.film.R.string.preset_import_only) { _, _ -> keep(preset, false) }
            .setPositiveButton(org.photoall.film.R.string.preset_import_apply) { _, _ -> keep(preset, true) }
            .setOnCancelListener { finish() }
            .show()
    }

    companion object {
        /** Opened from inside the app (its scanner): only kept, it goes back there. */
        const val EXTRA_STAY = "stay"
    }

    private fun keep(preset: Presets.Preset, apply: Boolean) {
        val name = Presets.addShared(this, preset)
        if (apply) Presets.apply(preset, SettingsStore(this))
        val extraNote = Presets.lutNote.orEmpty()
        val msg = getString(if (apply) org.photoall.film.R.string.preset_imported_applied else org.photoall.film.R.string.preset_imported_only, name) +
            (if (extraNote.isNotEmpty()) "\n$extraNote" else "")
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        // Scanned from inside Camera presets: return directly when not immediately applying.
        if (!apply && intent.getBooleanExtra(EXTRA_STAY, false)) { finish(); return }
        startActivity(Intent(this, org.photoall.film.camera.CameraActivity::class.java)
            .apply { if (!apply) putExtra(org.photoall.film.camera.CameraActivity.EXTRA_OPEN_PRESETS, true) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
