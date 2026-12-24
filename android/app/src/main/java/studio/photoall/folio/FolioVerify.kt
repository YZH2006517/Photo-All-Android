
package studio.photoall.folio
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject

internal object FolioVerify {
 fun pdf(f:File) {ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY).use { fd->
   PdfRenderer(fd).use{p->require(p.pageCount>0);p.openPage(0).use{page->
     android.util.Log.i("Folio","verified PDF pages=${p.pageCount}, pagePt=${page.width}x${page.height}, bytes=${f.length()}")
   }}
 }}
 fun mp4(f:File) {MediaMetadataRetriever().use{m->m.setDataSource(f.path)
   val w=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
   val h=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
   val d=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
   require(w=="1080"&&h=="1440"&&(d?.toIntOrNull()?:0)>0)
   android.util.Log.i("Folio","verified MP4 ${w}x$h durationMs=$d bytes=${f.length()}")
 }}
 fun book(f:File) {ZipFile(f).use{z->
   require(z.getEntry("photobook.json")!=null)
   val obj=JSONObject(z.getInputStream(z.getEntry("book.json")).bufferedReader().use{it.readText()})
   require(obj.getJSONArray("pages").length()>0)
   android.util.Log.i("Folio","verified archive pages=${obj.getJSONArray("pages").length()} entries=${z.size()} bytes=${f.length()}")
 }}
}

