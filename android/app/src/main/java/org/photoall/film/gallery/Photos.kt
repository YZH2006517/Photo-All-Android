package org.photoall.film.gallery

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * The developed photos this app saved, newest first, plus the RAW copies: in the shared
 * Pictures folder (the phone's gallery shows them) or, with the private setting, in the
 * app's own folder, which only this app's gallery lists.
 */
object Photos {
    const val FOLDER = "Pictures/PhotoAll Film/"
    const val RAW_FOLDER = "Pictures/PhotoAll Film/RAW/"
    const val TIFF_FOLDER = "Pictures/PhotoAll Film/TIFF/"

    /** The app's own photo folder: not indexed by the system, removed with the app. */
    fun privateDir(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "PhotoAll").apply { mkdirs() }

    private fun privateRawDir(context: Context) = File(privateDir(context), "RAW").apply { mkdirs() }

    private fun uriOf(context: Context, file: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)

    /** Where a photo is, for its details. */
    fun location(photo: Photo) = if (photo.file != null) "仅本应用相册（不在手机相册）" else FOLDER

    /**
     * The film a photo was developed with, as the recipe saved with it says ("kodak
     * portra 400 · ..."), or the file name for older photos; "直出" without a film.
     */
    private val filmNameRegex = Regex("""^FILM_\d{8}_\d{6}(?:_\d{3})?_(.+)\.(?:jpg|png)$""")

    /** What was written about [uri] when it was saved ("" for a photo from elsewhere). */
    fun descriptionOf(context: Context, uri: Uri, name: String): String =
        recipes(context).getString(name, null) ?: runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DESCRIPTION), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: ""

    fun filmOf(photo: Photo): String {
        val first = photo.description.substringBefore(" · ").trim()
        if (first.isNotEmpty()) return if (first.startsWith("无胶片")) "直出" else first
        val fromName = filmNameRegex.find(photo.name)?.groupValues?.get(1)
        return when (fromName) {
            null -> ""
            "digital" -> "直出"
            else -> fromName.replace('-', ' ')
        }
    }

    /**
     * A grid thumbnail (long side 360), decoded from the photo itself. The system's ready-made
     * thumbnail is not used: for photos saved by this app it can come out dark or black
     * (made from an embedded preview, or before the file was complete), and stays that way.
     * JPEG decoding at a target size subsamples, so this is quick.
     */
    fun thumbnail(context: Context, photo: Photo): android.graphics.Bitmap? {
        return runCatching {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, photo.uri)) { d, info, _ ->
                val s = minOf(1f, 360f / maxOf(info.size.width, info.size.height))
                d.setTargetSize(maxOf(1, (info.size.width * s).toInt()), maxOf(1, (info.size.height * s).toInt()))
                // in memory the CPU can read: the header's glass draws the photos under it itself
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull()
    }

    /** The album's filters, shared by the grid and the viewer so both page through the same set. */
    fun filter(photos: List<Photo>, film: String?, privateOnly: Boolean) = photos.filter {
        (film == null || filmOf(it) == film) && (!privateOnly || it.file != null)
    }

    data class Photo(
        val uri: Uri,
        val name: String,
        val width: Int,
        val height: Int,
        val taken: Long,        // seconds
        val bytes: Long,
        val favorite: Boolean,
        val description: String, // film / paper / source written at save time
        val file: File? = null,  // set for a photo in the app's own folder
    )

    @Volatile private var cachedAll: List<Photo>? = null
    @Volatile private var cachedAtMs: Long = 0L

    fun invalidateListCache() {
        cachedAll = null
        cachedAtMs = 0L
    }

    fun list(context: Context, favoritesOnly: Boolean = false): List<Photo> {
        val now = android.os.SystemClock.uptimeMillis()
        if (!favoritesOnly) {
            val snap = cachedAll
            if (snap != null && now - cachedAtMs < 1800L) return snap
        }
        val hasPlatformFavorites = android.os.Build.VERSION.SDK_INT >= 30
        val projection = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT, MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.DESCRIPTION,
        ) + if (hasPlatformFavorites) arrayOf(MediaStore.Images.Media.IS_FAVORITE) else emptyArray()
        var selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND ${MediaStore.Images.Media.MIME_TYPE} IN (?,?,?,?)"
        if (favoritesOnly && hasPlatformFavorites) selection += " AND ${MediaStore.Images.Media.IS_FAVORITE} = 1"
        val photos = mutableListOf<Photo>()
        val recipes = recipes(context)
        if (!favoritesOnly || hasPlatformFavorites) context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection,
            arrayOf(FOLDER, "image/jpeg", "image/png", "image/heic", "image/webp"), "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                // Do not import unrelated PNG/QR files living in the same public directory.
                if (name.endsWith(".png", true) && listOf("FILM","Paper_","Prism_","Grain","Atelier_","Photo_","EDIT","FRAME","COLLAGE").none {name.startsWith(it,true)}) continue
                photos += Photo(
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                    name, c.getInt(2), c.getInt(3), c.getLong(4), c.getLong(5),
                    hasPlatformFavorites && c.getInt(7) == 1, c.getString(6)?.takeIf { it.isNotEmpty() } ?: recipes.getString(name, "") ?: "",
                )
            }
        }
        photos += listPrivate(context, favoritesOnly, recipes)
        val sorted = photos.sortedByDescending { it.taken }
        if (!favoritesOnly) {
            cachedAll = sorted
            cachedAtMs = android.os.SystemClock.uptimeMillis()
        }
        return sorted
    }

    private fun listPrivate(context: Context, favoritesOnly: Boolean,
                            recipes: android.content.SharedPreferences): List<Photo> {
        val favorites = privateFavorites(context).getStringSet("names", emptySet()) ?: emptySet()
        val files = privateDir(context).listFiles { f -> f.isFile && (f.extension.lowercase() in setOf("jpg","jpeg","png","heic","webp")) } ?: return emptyList()
        return files.filter { !favoritesOnly || it.name in favorites }.map { f ->
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, bounds)
            Photo(uriOf(context, f), f.name, bounds.outWidth, bounds.outHeight, f.lastModified() / 1000, f.length(),
                f.name in favorites, recipes.getString(f.name, "") ?: "", f)
        }
    }

    private fun privateFavorites(context: Context) =
        context.getSharedPreferences("private_favorites", Context.MODE_PRIVATE)

    fun saveJpeg(context: Context, bitmap: Bitmap, name: String, quality: Int, description: String = "",
                 shot: ShotInfo? = null, private: Boolean = false, folder: String = FOLDER): Uri {
        return saveEncoded(context, bitmap, Bitmap.CompressFormat.JPEG, name, quality, description, shot, private, folder)
    }

    /** A PNG into the album (lossless, 8 bits; its colour space in the file). */
    fun savePng(context: Context, bitmap: Bitmap, name: String, description: String = "", shot: ShotInfo? = null, private: Boolean = false): Uri =
        saveEncoded(context, bitmap, Bitmap.CompressFormat.PNG, name, 100, description, shot, private)

    /**
     * A finished TIFF ([file], moved out of the cache) into a folder of its own: the phone's
     * decoder reads no TIFF, so in the album it would be a grey square.
     */
    fun saveTiff(context: Context, file: File, name: String, private: Boolean = false): Uri {
        if (private) {
            val target = File(File(privateDir(context), "TIFF").apply { mkdirs() }, name)
            file.copyTo(target, overwrite = true)
            return uriOf(context, target)
        }
        val uri = insert(context, name, "image/tiff", TIFF_FOLDER)
        try {
            context.contentResolver.openOutputStream(uri).use { out ->
                checkNotNull(out) { "无法写入 TIFF" }
                file.inputStream().use { it.copyTo(out, 1 shl 20) }
            }
        } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) } // no half file left behind
            throw e
        }
        publish(context, uri)
        return uri
    }

    private fun saveEncoded(context: Context, bitmap: Bitmap, format: Bitmap.CompressFormat, name: String, quality: Int,
                            description: String, shot: ShotInfo?, private: Boolean, folder: String = FOLDER): Uri {
        // Encode, add the shooting data (EXIF) in a cache file, then copy in one write: a
        // file changed after insertion is rescanned, which clears the description.
        val temp = File.createTempFile("save", if (format == Bitmap.CompressFormat.PNG) ".png" else ".jpg", context.cacheDir)
        try {
            temp.outputStream().use { out ->
                check(bitmap.compress(format, quality, out)) { "保存失败" }
            }
            if (shot != null || description.isNotEmpty()) runCatching {
                android.media.ExifInterface(temp.path).apply {
                    shot?.writeTo(this, SOFTWARE)
                    if (description.isNotEmpty()) setAttribute(android.media.ExifInterface.TAG_USER_COMMENT, description)
                }.saveAttributes()
            }
            if (description.isNotEmpty()) recipes(context).edit().putString(name, description).apply()
            if (private) {
                val target = File(privateDir(context), name)
                temp.copyTo(target, overwrite = true)
                invalidateListCache()
                return uriOf(context, target)
            }
            val uri = insert(context, name, if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg", folder, description)
            try {
                context.contentResolver.openOutputStream(uri).use { out ->
                    checkNotNull(out) { "保存失败" }
                    temp.inputStream().use { it.copyTo(out) }
                }
            } catch (e: Throwable) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                throw e
            }
            publish(context, uri)
            invalidateListCache()
            return uri
        } finally {
            temp.delete()
        }
    }

    /**
     * A picture as it is, its bytes unchanged (a straight import: no film, nothing to develop),
     * into the album or the private folder. Its EXIF, colour profile and HDR gain map stay.
     */
    fun saveCopy(context: Context, source: Uri, name: String, mime: String, description: String = "", private: Boolean = false): Uri {
        if (description.isNotEmpty()) recipes(context).edit().putString(name, description).apply()
        val input = { checkNotNull(context.contentResolver.openInputStream(source)) { "读不出原图" } }
        if (private) {
            val target = File(privateDir(context), name)
            input().use { i -> target.outputStream().use { i.copyTo(it) } }
            invalidateListCache()
            return uriOf(context, target)
        }
        val uri = insert(context, name, mime, FOLDER, description)
        try {
            context.contentResolver.openOutputStream(uri).use { out ->
                checkNotNull(out) { "保存失败" }
                input().use { it.copyTo(out) }
            }
        } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw e
        }
        publish(context, uri)
        invalidateListCache()
        return uri
    }

    /** Copies a camera DNG into the shared RAW folder so other editors can open it. */
    /** Recipe text per saved file name (film · paper · LUT · source). */
    private fun recipes(context: Context) = context.getSharedPreferences("photo_recipes", Context.MODE_PRIVATE)

    const val SOFTWARE = "Photo All" // EXIF ASCII

    fun saveDng(context: Context, file: File, name: String, private: Boolean = false): Uri {
        if (private) {
            val target = File(privateRawDir(context), name)
            file.copyTo(target, overwrite = true)
            return uriOf(context, target)
        }
        val uri = insert(context, name, "image/x-adobe-dng", RAW_FOLDER)
        try {
            context.contentResolver.openOutputStream(uri).use { out ->
                checkNotNull(out) { "无法写入 RAW" }
                file.inputStream().use { it.copyTo(out) }
            }
        } catch (e: Throwable) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            throw e
        }
        publish(context, uri)
        return uri
    }

    /**
     * Sets the system favourite flag. The app may write its own photos directly; if the
     * system refuses (e.g. after a reinstall changed ownership) the returned request
     * asks the user instead.
     */
    fun setFavorite(context: Context, photos: List<Photo>, on: Boolean): PendingIntent? {
        invalidateListCache()
        val (mine, shared) = photos.partition { it.file != null }
        if (mine.isNotEmpty()) {
            val store = privateFavorites(context)
            val names = (store.getStringSet("names", emptySet()) ?: emptySet()).toMutableSet()
            if (on) names += mine.map { it.name } else names -= mine.map { it.name }.toSet()
            store.edit().putStringSet("names", names).apply()
        }
        if (shared.isEmpty()) return null
        return update(context, shared.map { it.uri }, MediaStore.Images.Media.IS_FAVORITE, on) {
            MediaStore.createFavoriteRequest(context.contentResolver, it, on)
        }
    }

    /** How often each photo was turned since the app started: its old thumbnails are out of date. */
    private val turns = java.util.concurrent.ConcurrentHashMap<Uri, Int>()

    /** What a picture made from [photo] is kept under: another one once it is complete, or turned. */
    fun key(photo: Photo) = "${photo.uri}#${photo.bytes}#${turns[photo.uri] ?: 0}"

    /**
     * [quarters] quarter turns clockwise, written into the photo. A JPEG or WebP gets its EXIF
     * orientation (every viewer shows it turned; the pixels are untouched), a PNG its pixels turned
     * (nothing lost), since the tag means nothing there. A photo of the app's own is written at
     * once; one the app did not take asks the system first: the PendingIntent to show.
     */
    fun rotate(context: Context, photo: Photo, quarters: Int = 1): PendingIntent? {
        val n = ((quarters % 4) + 4) % 4
        if (n == 0) return null
        fun next(o: Int) = when (o) {
            6 -> 3; 3 -> 8; 8 -> 1
            2 -> 7; 7 -> 4; 4 -> 5; 5 -> 2 // mirrored ones
            else -> 6
        }
        fun turn(exif: android.media.ExifInterface) {
            var o = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
            repeat(n) { o = next(o) }
            exif.setAttribute(android.media.ExifInterface.TAG_ORIENTATION, o.toString())
            exif.saveAttributes()
        }
        fun head(open: () -> java.io.InputStream?) = ByteArray(8).also { b -> open()?.use { java.io.DataInputStream(it).readFully(b) } }
        /** The PNG turned, complete in the cache, before the photo itself is touched. */
        fun turnedPng(open: () -> java.io.InputStream?): File {
            val done = File.createTempFile("turned", ".png", context.cacheDir)
            try {
                checkNotNull(open()) { "读不到照片" }.use { PngTurn.turn(it, done, n, context.cacheDir) }
                // an earlier version left only the tag: the pixels are right now, whatever it says
                val exif = android.media.ExifInterface(done.path)
                if (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) > 1) {
                    exif.setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "1")
                    exif.saveAttributes()
                }
                return done
            } catch (e: Throwable) { done.delete(); throw e }
        }
        val own = photo.file
        if (own != null) {
            val taken = own.lastModified() // the album sorts its own photos by it
            if (PngTurn.isPng(head { own.inputStream() })) {
                val done = turnedPng { own.inputStream() }
                try { done.copyTo(own, overwrite = true) } finally { done.delete() }
            } else turn(android.media.ExifInterface(own.path))
            own.setLastModified(taken)
        } else try {
            val resolver = context.contentResolver
            resolver.openFileDescriptor(photo.uri, "rw")!!.use { fd ->
                if (PngTurn.isPng(head { resolver.openInputStream(photo.uri) })) {
                    val done = turnedPng { resolver.openInputStream(photo.uri) }
                    try {
                        java.io.FileOutputStream(fd.fileDescriptor).let { out ->
                            done.inputStream().use { it.copyTo(out, 1 shl 20) }
                            out.channel.truncate(done.length())
                        }
                    } finally { done.delete() }
                } else turn(android.media.ExifInterface(fd.fileDescriptor))
            }
        } catch (e: SecurityException) {
            return MediaStore.createWriteRequest(context.contentResolver, listOf(photo.uri))
        }
        turns.merge(photo.uri, 1, Int::plus)
        invalidateListCache()
        return null
    }

    /**
     * Moves photos, and the RAW originals shot with them (same FILM_<time> stamp), to the
     * system recycle bin, where the system gallery can restore them for 30 days.
     */
    fun trash(context: Context, photos: List<Photo>): PendingIntent? {
        invalidateListCache()
        // The app's own photos (and their RAW) are deleted outright: no system bin knows them.
        val (mine, shared) = photos.partition { it.file != null }
        for (photo in mine) {
            photo.file?.delete()
            // Never delete the original RAW when the user only trashes a framed copy (*_frame.jpg).
            if (!photo.name.endsWith("_frame.jpg", ignoreCase = true)) {
                Regex("^FILM_\\d{8}_\\d{6}_\\d{3}").find(photo.name)?.value?.let { File(privateRawDir(context), "$it.dng").delete() }
            }
        }
        if (shared.isEmpty()) return null
        return update(context, shared.map { it.uri } + rawOriginals(context, shared), MediaStore.Images.Media.IS_TRASHED, true) {
            MediaStore.createTrashRequest(context.contentResolver, it, true)
        }
    }

    private fun rawOriginals(context: Context, photos: List<Photo>): List<Uri> {
        val names = photos.filterNot { it.name.endsWith("_frame.jpg", ignoreCase = true) }
            .mapNotNull { Regex("^FILM_\\d{8}_\\d{6}_\\d{3}").find(it.name)?.value?.plus(".dng") }
        if (names.isEmpty()) return emptyList()
        val uris = mutableListOf<Uri>()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND ${MediaStore.Images.Media.DISPLAY_NAME} IN (${names.joinToString { "?" }})",
            arrayOf(RAW_FOLDER) + names, null,
        )?.use { c -> while (c.moveToNext()) uris += ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
        return uris
    }

    private fun update(context: Context, uris: List<Uri>, column: String, on: Boolean,
                       request: (List<Uri>) -> PendingIntent): PendingIntent? {
        val refused = uris.filter { uri ->
            runCatching {
                context.contentResolver.update(uri, ContentValues().apply { put(column, if (on) 1 else 0) }, null, null)
            }.isFailure
        }
        return if (refused.isEmpty()) null else request(refused)
    }

    private fun insert(context: Context, name: String, mime: String, folder: String, description: String = ""): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
            if (description.isNotEmpty()) put(MediaStore.Images.Media.DESCRIPTION, description)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        return checkNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "无法写入相册"
        }
    }

    private fun publish(context: Context, uri: Uri) {
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    }
}
