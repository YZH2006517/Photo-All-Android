package org.photoall.film.zine

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** Takes a .photobook file from another app and hands only that file to the shelf to import. */
class ZineOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) startActivity(Intent(this, ZineActivity::class.java).setAction(ZineActivity.ACTION_IMPORT).setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
