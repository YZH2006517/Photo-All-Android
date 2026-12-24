package studio.photoall.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A book to hand on: one `.photobook` file (a zip) with the book and its photos, which Photo All
 * on another phone opens onto its shelf.
 *
 *     photobook.json   {"format": "photoall-book", "version": 1, "app": …}
 *     book.json        the book as it is stored
 *     images/<id>.jpg  each photo it uses, at most 2048 px
 */
object BookFile {
    const val EXT = "photobook"
    const val MIME = "application/x-photoall-book"
    private const val FORMAT = "photoall-book"
    private const val VERSION = 1
    private const val EDGE = 2048
    /** What a stranger's file may hold at most. */
    private const val MOST_ENTRY = 40L * 1024 * 1024
    private const val MOST_ALL = 900L * 1024 * 1024
    private const val MOST_IMAGES = 2000
    private val ID = Regex("[A-Za-z0-9-]{1,64}")

    private fun images(b: PhotoBook) = (listOfNotNull(b.cover?.image) + b.pages.flatMap { p -> p.photos.map { it.image } }).distinct()

    /** The book as a file in the share cache; [progress] 0..1. */
    fun write(context: Context, book: PhotoBook, progress: (Float) -> Unit): File {
        val store = BookStore.of(context)
        val name = book.displayTitle.replace(Regex("[/:\\\\\\p{Cntrl}*?\"<>|]"), "_").take(40).ifBlank { "照片书" }
        val out = File(BookExport.shareDir(context), "$name.$EXT")
        val list = images(book)
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun put(path: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(path)); z.write(bytes); z.closeEntry() }
            put("photobook.json", JSONObject().put("format", FORMAT).put("version", VERSION).put("app", "Photo All").put("title", book.displayTitle).toString().toByteArray())
            put("book.json", Json.of(book).toString().toByteArray())
            for ((k, id) in list.withIndex()) {
                val f = store.file(id)
                if (f.exists()) {
                    z.putNextEntry(ZipEntry("images/$id.jpg"))
                    // small enough to send, sharp enough for a full page
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, bounds)
                    if (max(bounds.outWidth, bounds.outHeight) <= EDGE) f.inputStream().use { it.copyTo(z) }
                    else {
                        var sample = 1
                        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= EDGE) sample *= 2
                        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                        if (b != null) {
                            val k = EDGE.toFloat() / max(b.width, b.height)
                            val s = if (k < 1f) Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true) else b
                            s.compress(Bitmap.CompressFormat.JPEG, 88, z)
                            if (s !== b) s.recycle(); b.recycle()
                        }
                    }
                    z.closeEntry()
                }
                progress((k + 1f) / max(1, list.size))
            }
        }
        return out
    }

    class NotABook(message: String) : Exception(message)

    /**
     * The book in [input] put on the shelf as a new book (its own id, so opening the same file
     * twice gives two books); its photos copied in. Throws [NotABook] when it isn't one.
     */
    fun read(context: Context, input: InputStream): PhotoBook {
        val store = BookStore.of(context)
        var head: JSONObject? = null
        var bookJson: JSONObject? = null
        val files=linkedMapOf<String, File>()
        val committed=mutableListOf<File>()
        val stage=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"folio-import-").toFile()
        var total=0L; var count=0
        try {
            ZipInputStream(input.buffered()).use { z ->
                val chunk=ByteArray(64*1024)
                while(true) {
                    val e=z.nextEntry?:break
                    if(++count>MOST_IMAGES+2)throw NotABook("文件项目过多")
                    val name=e.name
                    val id=name.removePrefix("images/").removeSuffix(".jpg")
                    val isPhoto=!e.isDirectory&&name=="images/$id.jpg"&&ID.matches(id)
                    val isMeta=!e.isDirectory&&(name=="photobook.json"||name=="book.json")
                    if(isPhoto&&files.containsKey(id))throw NotABook("照片名称重复")
                    var written=0L
                    fun copy(to:java.io.OutputStream?) {
                        var n:Int
                        while(z.read(chunk).also{n=it}>0) {
                            written+=n;total+=n
                            if(written>(if(isMeta)8L*1024*1024 else MOST_ENTRY)||total>MOST_ALL)throw NotABook("文件太大")
                            to?.write(chunk,0,n)
                        }
                    }
                    when {
                        isMeta -> {
                            val buf=java.io.ByteArrayOutputStream()
                            copy(buf)
                            if(name=="book.json"){
                                if(bookJson!=null)throw NotABook("照片书信息重复")
                                bookJson=JSONObject(buf.toString("UTF-8"))
                            }else {
                                if(head!=null)throw NotABook("照片书格式信息重复")
                                head=JSONObject(buf.toString("UTF-8"))
                            }
                        }
                        isPhoto -> {
                            val temp=File(stage,id+".jpg")
                            temp.outputStream().buffered().use { copy(it) }
                            val probe=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                            BitmapFactory.decodeFile(temp.path,probe)
                            if(probe.outWidth<=0||probe.outHeight<=0||probe.outWidth.toLong()*probe.outHeight>36_000_000L)throw NotABook("图片尺寸无效")
                            files[id]=temp
                        }
                        else -> copy(null)
                    }
                }
            }
            if(head?.optString("format")!=FORMAT)throw NotABook("不是照片书文件")
            if(head!!.optInt("version",0)!=VERSION)throw NotABook("不支持这份照片书版本")
            val meta=bookJson?:throw NotABook("照片书文件里没有书")
            meta.put("id",UUID.randomUUID().toString())
            val book=Json.book(meta);val ids=images(book)
            val map=HashMap<String,String>()
            for(id in ids) {
                val temp=files[id]?:continue
                val normal=UUID.randomUUID().toString();val output=store.file(normal)
                java.nio.file.Files.move(temp.toPath(),output.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                committed+=output;map[id]=normal
            }
            book.cover=book.cover?.takeIf{it.image in map}?.also{it.image=map.getValue(it.image)}
            for(p in book.pages) {
                p.photos.removeAll{it.image !in map}
                p.photos.forEach{it.image=map.getValue(it.image)}
            }
            book.savedTemplate=null;store.save(book);return book
        }catch(e:Exception){
            committed.forEach{it.delete()}
            if(e is NotABook)throw e
            throw NotABook("照片书文件已损坏")
        }finally{stage.deleteRecursively()}
    }
}
