package org.photoall.film.zine

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import org.photoall.film.ui.PageMotion
import org.photoall.film.ui.Style
import studio.photoall.folio.FolioFiles
import studio.photoall.folio.FolioWorkspace
import java.io.File
import kotlin.math.min

/**
 * Integrated Photo Book entry hosting the new Folio-Android engine with Liquid Glass UI
 * and unified LetterStudio text section.
 */
class ZineActivity : Activity(), FolioWorkspace.Host {
    companion object {
        const val EXTRA_PHOTOS = "org.photoall.film.zine.EXTRA_PHOTOS"
        const val ACTION_IMPORT = "org.photoall.film.zine.ACTION_IMPORT"
    }

    private lateinit var work: FolioWorkspace

    override fun onCreate(savedInstanceState: Bundle?) {
        Style.apply(this, darkGlass = false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)
        work = FolioWorkspace(this, this)
        setContentView(work)
        window.decorView.setBackgroundColor(Color.rgb(245, 246, 250))
        window.decorView.post {
            if (Build.VERSION.SDK_INT >= 30) {
                val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(flags, flags)
            }
        }
        work.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30) {
                val a = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                work.setSystemInsets(a.left, a.top, a.right, a.bottom)
            } else {
                @Suppress("DEPRECATION")
                work.setSystemInsets(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            }
            i
        }
        work.requestApplyInsets()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (!work.back()) finish()
            }
        }
        if (savedInstanceState != null) {
            work.restore(savedInstanceState.getString("book"), savedInstanceState.getBoolean("shelf"))
        } else {
            handleLaunchIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            handleLaunchIntent(intent)
        }
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == ACTION_IMPORT) {
            val uri = intent.data ?: return
            work.receive(3, listOf(uri))
            return
        }
        @Suppress("DEPRECATION")
        val photos = intent.getParcelableArrayListExtra<Uri>(EXTRA_PHOTOS)
        if (!photos.isNullOrEmpty()) {
            work.beginAuto()
            work.receive(1, photos.take(200))
        }
    }

    override fun pick(request: Int, archive: Boolean, multiple: Boolean) {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (archive) "*/*" else "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(pick, request + 110)
    }

    override fun share(file: File, type: String) {
        val uri = FolioFiles.uri(this, file)
        val out = Intent(Intent.ACTION_SEND)
            .setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .apply {
                clipData = ClipData.newUri(contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        startActivity(Intent.createChooser(out, null))
    }

    override fun closeHost() {
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val sources = data.clipData?.let { cd ->
            List(min(200, cd.itemCount)) { cd.getItemAt(it).uri }.filterNotNull()
        } ?: listOfNotNull(data.data)
        work.receive(requestCode - 110, sources.distinct())
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!work.back()) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        work.remember(outState)
    }

    override fun onDestroy() {
        work.dispose()
        super.onDestroy()
    }
}
