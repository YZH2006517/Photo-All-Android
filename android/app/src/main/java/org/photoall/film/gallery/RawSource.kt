package org.photoall.film.gallery

import android.content.ContentResolver
import android.net.Uri

/**
 * A picked file's bytes when it is a RAW the engine may read: a DNG, or a camera's own RAW
 * (the engine reads those through LibRaw): TIFF-based ones (NEF, CR2, ARW, PEF ...), Olympus
 * ORF, Panasonic RW2, Fujifilm RAF and Canon CR3, told by their first bytes. Null otherwise.
 */
object RawSource {
    fun read(resolver: ContentResolver, uri: Uri): java.nio.ByteBuffer? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(16)
            var got = 0
            while (got < head.size) { val n = input.read(head, got, head.size - got); if (n <= 0) break; got += n }
            if (got < 16) return@use null
            fun at(i: Int, s: String) = s.indices.all { head[i + it] == s[it].code.toByte() }
            val ii = at(0, "II"); val mm = at(0, "MM")
            val tiff = (ii && head[2] == 42.toByte() && head[3] == 0.toByte()) || (mm && head[2] == 0.toByte() && head[3] == 42.toByte())
            val orf = (ii && (at(2, "RO") || at(2, "RS"))) || (mm && at(2, "OR"))
            val rw2 = ii && head[2] == 'U'.code.toByte() && head[3] == 0.toByte()
            val raf = at(0, "FUJIFILM")
            val cr3 = at(4, "ftypcrx ")
            if (!(tiff || orf || rw2 || raf || cr3)) return@use null
            val rest = input.readBytes()
            if (rest.size + head.size > 400_000_000) return@use null
            java.nio.ByteBuffer.allocateDirect(rest.size + head.size).apply { put(head); put(rest); flip() }
        }
    }.getOrNull()

    /**
     * The camera's own rendering kept inside a RAW: the largest JPEG embedded in the file,
     * upright (the RAW's EXIF orientation) and at most [edge] px on the long side. For a RAW
     * the phone's decoder can't show (most NEF / CR3 / ARW on Android): the preview, the
     * reference the engine's RAW develop is checked against, and 直出. Null when it has none.
     */
    fun embeddedPreview(resolver: ContentResolver, uri: Uri, edge: Int): android.graphics.Bitmap? = runCatching {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf); if (n <= 0) break
                out.write(buf, 0, n)
                if (out.size() > 200_000_000) return@use null
            }
            out.toByteArray()
        } ?: return@runCatching null
        // every JPEG start (FF D8 FF); the largest that decodes is the full-size preview
        var best = -1; var bestPixels = 0L; var bestW = 0; var bestH = 0; var tried = 0
        var i = 0
        while (i < bytes.size - 3 && tried < 64) {
            if (bytes[i] == 0xFF.toByte() && bytes[i + 1] == 0xD8.toByte() && bytes[i + 2] == 0xFF.toByte()) {
                tried++
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, i, bytes.size - i, o)
                val px = o.outWidth.toLong() * o.outHeight
                if (o.outWidth > 0 && px > bestPixels) { best = i; bestPixels = px; bestW = o.outWidth; bestH = o.outHeight }
            }
            i++
        }
        if (best < 0) return@runCatching null
        var sample = 1
        while (maxOf(bestW, bestH) / (sample * 2) >= edge) sample *= 2
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, best, bytes.size - best,
            android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
            }) ?: return@runCatching null
        val turn = runCatching {
            resolver.openInputStream(uri)?.use { android.media.ExifInterface(it) }
                ?.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        }.getOrNull()
        val degrees = when (turn) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val s = minOf(1f, edge.toFloat() / maxOf(decoded.width, decoded.height))
        if (degrees == 0f && s >= 1f) return@runCatching decoded
        val m = android.graphics.Matrix().apply { postScale(s, s); postRotate(degrees) }
        android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
            .also { if (it !== decoded) decoded.recycle() }
    }.getOrNull()
}
