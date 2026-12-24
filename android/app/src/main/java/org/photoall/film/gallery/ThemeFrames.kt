package org.photoall.film.gallery

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import org.photoall.film.ui.CartridgeSprites
import java.io.ByteArrayOutputStream

/**
 * The camera themes' papers (教堂, 飞鸟, 晴空, 图纸, 暗盒) for the web border editor: they are
 * drawn here, not in the page, so the editor shows a small picture of each on the user's own
 * photo and opens [FrameActivity] with the one picked.
 */
object ThemeFrames {
    private const val THUMB = 420

    private class Subject(val uri: Uri, val photo: Bitmap, val data: FrameDesigner.Data)
    private var last: Subject? = null

    private fun border(name: String?) = FrameDesign.Border.entries.firstOrNull { it.theme != null && it.name == name }

    /** The border page on [uri] with theme [name] put on, null when there is no such theme. */
    @JvmStatic
    fun open(context: Context, uri: Uri, photoName: String, name: String, private: Boolean, folder: String?): Intent? {
        val theme = border(name) ?: return null
        val description = Photos.descriptionOf(context, uri, photoName)
        return Intent(context, FrameActivity::class.java)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(FrameActivity.URI, uri)
            .putExtra(FrameActivity.NAME, photoName)
            .putExtra(FrameActivity.FRAME, number(context, uri))
            .putExtra(FrameActivity.FILM, Photos.filmOf(photo(uri, photoName, description)))
            .putExtra(FrameActivity.TAKEN, ShotInfo.read(context, uri)?.takenMs ?: System.currentTimeMillis())
            .putExtra(FrameActivity.PRIVATE, private)
            .putExtra(FrameActivity.DESCRIPTION, description)
            .putExtra(FrameActivity.THEME, theme.name)
            .putExtra(FrameActivity.FOLDER, folder)
    }

    /** Theme [name] on [uri], small, as a JPEG. One at a time: they share the decoded photo. */
    @JvmStatic
    @Synchronized
    fun thumb(context: Context, uri: Uri, photoName: String, name: String): ByteArray? {
        val theme = border(name) ?: return null
        val on = last?.takeIf { it.uri == uri } ?: read(context, uri, photoName).also { last = it }
        // the 3D cartridge is not waited for: its flat drawing stands in
        CartridgeSprites.onScreen.set { }
        val sheet = try {
            FrameDesigner.render(on.photo, FrameDesign().apply { theme(theme) }, on.data, maxLong = THUMB)
        } finally {
            CartridgeSprites.onScreen.remove()
        }
        return ByteArrayOutputStream().use { out ->
            sheet.compress(Bitmap.CompressFormat.JPEG, 86, out)
            sheet.recycle()
            out.toByteArray()
        }
    }

    /** What the cartridge of [uri]'s film says, and its colours (the default film for a photo without one). */
    @JvmStatic
    fun label(context: Context, uri: Uri, photoName: String): String {
        val film = Photos.filmOf(photo(uri, photoName, Photos.descriptionOf(context, uri, photoName)))
        return CartridgeSprites.label(film.takeIf { it.isNotBlank() && it != "直出" } ?: "kodak portra 400")
    }

    @JvmStatic
    @Synchronized
    fun forget() { last = null }

    private fun read(context: Context, uri: Uri, photoName: String): Subject {
        val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            val s = minOf(1f, THUMB.toFloat() / maxOf(info.size.width, info.size.height))
            d.setTargetSize(maxOf(1, (info.size.width * s).toInt()), maxOf(1, (info.size.height * s).toInt()))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val shot = ShotInfo.read(context, uri)
        val description = Photos.descriptionOf(context, uri, photoName)
        return Subject(uri, small, FrameDesigner.data(context, shot, description,
            Photos.filmOf(photo(uri, photoName, description)), number(context, uri), shot?.takenMs ?: System.currentTimeMillis()))
    }

    /** Its number in the album, as the contact sheet counts (1 for a photo from elsewhere). */
    private fun number(context: Context, uri: Uri): Int {
        val album = Photos.list(context)
        val at = album.indexOfFirst { it.uri == uri }
        return if (at < 0) 1 else album.size - at
    }

    private fun photo(uri: Uri, name: String, description: String) =
        Photos.Photo(uri, name, 0, 0, 0L, 0L, false, description)
}
