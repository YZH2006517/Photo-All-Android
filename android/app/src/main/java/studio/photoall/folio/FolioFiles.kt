
package studio.photoall.folio
import android.content.*
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

class FolioFiles:ContentProvider(){
 override fun onCreate() = true
 private fun file(uri:Uri):File {
    val path=uri.pathSegments
    require(path.size==1&&path.first().length<=110)
    val context=checkNotNull(context)
    val root=File(context.cacheDir,"share/zine").canonicalFile
    val f=File(root,path.first()).canonicalFile
    require(f.parentFile==root&&f.isFile)
    return f
 }
 override fun getType(uri:Uri):String=when(file(uri).extension.lowercase()){
  "photobook"->BookFile.MIME
  "zip"->"application/zip"
  else ->MimeTypeMap.getSingleton().getMimeTypeFromExtension(file(uri).extension)?:"application/octet-stream"
 }
 override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{require(mode=="r");return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY)}
 override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,order:String?):Cursor{
   val f=file(uri)
   val cols=p?.toList()?.filter{it==OpenableColumns.DISPLAY_NAME||it==OpenableColumns.SIZE}?.toTypedArray()?:arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
   return MatrixCursor(cols).apply{addRow(cols.map{if(it==OpenableColumns.DISPLAY_NAME)f.name else f.length()}.toTypedArray())}
 }
 override fun insert(u:Uri,v:ContentValues?)=null
 override fun delete(u:Uri,s:String?,args:Array<out String>?)=0
 override fun update(u:Uri,v:ContentValues?,s:String?,args:Array<out String>?)=0
 companion object {
    fun uri(c:Context,f:File):Uri=Uri.Builder().scheme("content").authority(c.packageName+".folioShare").appendPath(f.name).build()
 }
}

