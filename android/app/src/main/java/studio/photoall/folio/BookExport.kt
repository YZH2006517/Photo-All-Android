package studio.photoall.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/** 导出: pages as JPEGs into the album, one PDF, or a page-turning video (the last two shared as files). */
object BookExport {
    enum class Kind(val title: String, val detail: String) {
        JPG("JPG", "逐页存进相册，900 × 1200 或 1800 × 2400"),
        PDF("PDF", "所选页面合成一个文件，可分享或打印"),
        MP4("MP4", "1080 × 1440 竖版 30fps 实体翻页视频"),
        BOOK("照片书文件", "整本书连同照片打成一个 .photobook 文件，对方用 Photo All 打开即可翻阅"),
    }

    private fun art(context: Context, book: PhotoBook): BookArt {
        val store = BookStore.of(context)
        return BookArt(book) { id, edge -> store.image(id, edge) }
    }

    private fun safeName(book: PhotoBook) = book.displayTitle.replace(Regex("[/:\\\\\\p{Cntrl}]"), "_").take(40).let { if (it.startsWith(".")) "照片书$it" else it }

    /** A fresh folder under the shared cache (the app's file provider hands these out). */
    fun shareDir(context: Context) = File(context.cacheDir, "share/zine").apply { deleteRecursively(); mkdirs() }

    /** Each page as a JPEG in the album; returns how many were saved. */
    fun jpg(context: Context, book: PhotoBook, indices: List<Int>, high: Boolean, progress: (Float) -> Unit): Int {
        val a = art(context, book)
        val w = if (high) 1800 else 900
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        var saved = 0
        for ((n, i) in indices.withIndex()) {
            if (Thread.interrupted()) break
            val bmp = a.render(i, w)
            val ok = runCatching {
                val values=android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,"FOLIO_${stamp}_%03d.jpg".format(i))
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Folio")
                    put(android.provider.MediaStore.Images.Media.IS_PENDING,1)
                }
                val cr=context.contentResolver
                val uri=checkNotNull(cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values))
                try {
                    check(cr.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG,94,it) }==true)
                    values.clear();values.put(android.provider.MediaStore.Images.Media.IS_PENDING,0);cr.update(uri,values,null,null)
                }catch(e:Exception){cr.delete(uri,null,null);throw e}
            }.isSuccess
            bmp.recycle()
            if (ok) saved++
            progress((n + 1f) / indices.size)
        }
        return saved
    }

    /** One PDF, 540 × 720 pt pages, each a JPEG of the page at 1800 px (240 dpi). */
    fun pdf(context: Context, book: PhotoBook, indices: List<Int>, progress: (Float) -> Unit): File {
        val out = File(shareDir(context), safeName(book) + ".pdf")
        val a = art(context, book)
        out.outputStream().buffered().use { s ->
            val pdf = PdfWriter(s)
            for ((n, i) in indices.withIndex()) {
                if (Thread.interrupted()) throw InterruptedException()
                val bmp = a.render(i, 1800)
                val jpeg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 86, it) }.toByteArray()
                pdf.page(jpeg, bmp.width, bmp.height)
                bmp.recycle()
                progress((n + 1f) / indices.size)
            }
            pdf.finish()
        }
        return out
    }

    /** A minimal PDF: a page per JPEG (DCT, so it stays small), drawn over the whole page. */
    private class PdfWriter(private val s: OutputStream) {
        private var at = 0L
        private val offsets = mutableListOf<Long>()
        private val pages = mutableListOf<Int>()
        private fun put(b: ByteArray) { s.write(b); at += b.size }
        private fun put(t: String) = put(t.toByteArray(Charsets.ISO_8859_1))
        private fun begin(): Int { offsets += at; val n = offsets.size; put("$n 0 obj\n"); return n }

        init {
            put("%PDF-1.4\n%âãÏÓ\n")
            offsets += 0L; offsets += 0L // 1: catalog, 2: pages (written last)
        }

        fun page(jpeg: ByteArray, w: Int, h: Int) {
            val img = begin()
            put("<< /Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n")
            put(jpeg); put("\nendstream\nendobj\n")
            val body = "q 510.23622 0 0 680.31496 0 0 cm /Im0 Do Q".toByteArray(Charsets.ISO_8859_1)
            val content = begin()
            put("<< /Length ${body.size} >>\nstream\n"); put(body); put("\nendstream\nendobj\n")
            val page = begin()
            put("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 510.23622 680.31496] /Resources << /XObject << /Im0 $img 0 R >> >> /Contents $content 0 R >>\nendobj\n")
            pages += page
        }

        fun finish() {
            offsets[0] = at; put("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            offsets[1] = at; put("2 0 obj\n<< /Type /Pages /Kids [${pages.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>\nendobj\n")
            val xref = at
            val sb = StringBuilder("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
            for (o in offsets) sb.append(String.format("%010d 00000 n \n", o))
            sb.append("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
            put(sb.toString())
            s.flush()
        }
    }

    /** The chosen pages read as a physical book: 1080×1440 30fps H.264 10 Mbps (BookEngine). */
    fun mp4(context: Context, book: PhotoBook, indices: List<Int>, progress: (Float) -> Unit): File {
        val out = File(shareDir(context), safeName(book) + ".mp4")
        val W = 1080; val H = 1440; val fps = 30
        val perSpread = 44
        val turn = ((0.12f + book.binding.settleTime) * fps).toInt().coerceIn(10, 26)
        val a = art(context, book)
        val spreads = ReadingPages.spreads(indices)
        fun img(i: Int?) = i?.let { a.render(it, 860) }
        fun load(r: ReadingPages) = ReadingSpread(img(r.left), img(r.right), r.closed, r.leftSheets, r.rightSheets)

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        val info = MediaCodec.BufferInfo()
        val frame = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val px = IntArray(W * H)
        val surface = book.surface ?: Surface.LIMESTONE

        fun drain(end: Boolean) {
            while (true) {
                val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                    i >= 0 -> {
                        val buf = codec.getOutputBuffer(i)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && track >= 0) { buf.position(info.offset); buf.limit(info.offset + info.size); muxer.writeSampleData(track, buf, info) }
                        codec.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        var n = 0L
        fun queue(last: Boolean) {
            while (true) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i < 0) { drain(false); continue }
                val t = n * 1_000_000L / fps
                if (last) { codec.queueInputBuffer(i, 0, 0, t, MediaCodec.BUFFER_FLAG_END_OF_STREAM); return }
                val image = codec.getInputImage(i)!!
                frame.getPixels(px, 0, W, 0, 0, W, H)
                toYuv(px, W, H, image)
                codec.queueInputBuffer(i, 0, W * H * 3 / 2, t, 0)
                n++
                drain(false)
                return
            }
        }

        try {
            var current = load(spreads[0])
            for ((k, _) in spreads.withIndex()) {
                if (Thread.interrupted()) throw InterruptedException()
                val next = spreads.getOrNull(k + 1)?.let { load(it) }
                for (f in 0 until perSpread) {
                    if (next != null && f >= perSpread - turn) {
                        val step = (f - (perSpread - turn) + 1f) / (turn + 1)
                        BookScene.draw(
                            canvas, W.toFloat(), H.toFloat(), current, next,
                            step * step * (3 - 2 * step), 1, surface, book.deskColor,
                            binding = book.binding, coverColor = book.coverPaper,
                            paperColor = book.style.paper, coverMaterial = book.coverMaterial,
                        )
                    } else if (f == 0) { // held: drawn once, the frame keeps it
                        BookScene.draw(
                            canvas, W.toFloat(), H.toFloat(), current, surface = surface, desk = book.deskColor,
                            binding = book.binding, coverColor = book.coverPaper,
                            paperColor = book.style.paper, coverMaterial = book.coverMaterial,
                        )
                    }
                    queue(false)
                }
                current.left?.recycle(); current.right?.recycle()
                if (next != null) current = next
                progress((k + 1f) / spreads.size)
            }
            current.left?.recycle(); current.right?.recycle()
            queue(true)
            drain(true)
        } catch (e: Throwable) {
            runCatching { codec.stop() }; codec.release(); runCatching { if (track >= 0) muxer.stop() }; muxer.release(); frame.recycle()
            out.delete()
            throw e
        }
        codec.stop(); codec.release()
        muxer.stop(); muxer.release()
        frame.recycle()
        return out
    }

    /** ARGB into the encoder's YUV 4:2:0 image, whatever its planes' layout (BT.601, limited range). */
    private fun toYuv(px: IntArray, w: Int, h: Int, image: android.media.Image) {
        val planes = image.planes
        val y = planes[0]; val u = planes[1]; val v = planes[2]
        val yb = y.buffer; val ub = u.buffer; val vb = v.buffer
        for (j in 0 until h) {
            val row = j * w
            var yo = j * y.rowStride
            for (i in 0 until w) {
                val c = px[row + i]
                val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
                yb.put(yo, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte())
                yo += y.pixelStride
            }
        }
        for (j in 0 until h / 2) {
            var uo = j * u.rowStride; var vo = j * v.rowStride
            for (i in 0 until w / 2) {
                val c = px[(j * 2) * w + i * 2]
                val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
                ub.put(uo, (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                vb.put(vo, (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
                uo += u.pixelStride; vo += v.pixelStride
            }
        }
    }
}
