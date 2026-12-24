package studio.photoall.platform;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import androidx.core.content.FileProvider;
import java.io.*;

/** Byte-preserving output. Commit only after the entire original encoding is on disk. */
final class Publish {
    static Uri save(Workspace w,File source,String title,String mime)throws IOException{
       final Context c=w.activity;
       if(source.length()<1L)throw new IOException("empty encoding");
       boolean image=mime.startsWith("image/");
       if(w.privateProject){
          Pending pending=prepare(w,source,title,mime);
          try {pending.commit();return pending.uri;}
          catch(IOException|RuntimeException bad){pending.rollback();throw bad;}
       }
       String baseImg=w.customFolder!=null?w.customFolder:"Pictures/PhotoAll Film";
       String path=image?("image/tiff".equals(mime)?(baseImg+"/TIFF"):baseImg):"Download/PhotoAll Film";
       Uri collection=image?MediaStore.Images.Media.EXTERNAL_CONTENT_URI:MediaStore.Downloads.EXTERNAL_CONTENT_URI;
       ContentResolver cr=c.getContentResolver();ContentValues v=new ContentValues();
       v.put(MediaStore.MediaColumns.DISPLAY_NAME,title);v.put(MediaStore.MediaColumns.MIME_TYPE,mime);
       v.put(MediaStore.MediaColumns.RELATIVE_PATH,path);v.put(MediaStore.MediaColumns.IS_PENDING,1);
       Uri u=cr.insert(collection,v);
       if(u==null)throw new IOException("output entry");
       boolean ready=false;
       try{
          try(OutputStream out=cr.openOutputStream(u,"w")){pump(source,out);}
          try(android.os.ParcelFileDescriptor fd=cr.openFileDescriptor(u,"r")){
             if(fd==null||fd.getStatSize()!=source.length())throw new IOException("encoded length");
          }
          v.clear();v.put(MediaStore.MediaColumns.IS_PENDING,0);
          if(cr.update(u,v,null,null)!=1)throw new IOException("publish count");
          ready=true;return u;
       }finally{if(!ready)try{cr.delete(u,null,null);}catch(Exception ignored){}}
    }
    static final class Pending {
       final File part,target;
       final Uri uri;
       boolean committed=false;
       Pending(File p,File t,Uri u){part=p;target=t;uri=u;}
       void commit()throws IOException{
          if(target.exists()||!part.renameTo(target))throw new IOException("private publish");
          committed=true;
       }
       boolean rollback(){boolean ok=!part.exists()||part.delete();return (!committed||!target.exists()||target.delete())&&ok;}
    }
    static Pending prepare(Workspace w,File source,String title,String mime)throws IOException{
       Context c=w.activity;
       File dir=new File(c.getExternalFilesDir(Environment.DIRECTORY_PICTURES),"PhotoAll");
       if("image/tiff".equals(mime))dir=new File(dir,"TIFF");
       else if(!mime.startsWith("image/"))dir=new File(dir,"Projects");
       if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("private directory");
       File tmp=File.createTempFile(".pending-",".part",dir),target=new File(dir,title);
       boolean kept=false;
       try{
          if(target.exists())throw new IOException("output exists");
          try(FileOutputStream out=new FileOutputStream(tmp)){pump(source,out);out.getFD().sync();}
          if(tmp.length()!=source.length())throw new IOException("private output size");
          Uri u=FileProvider.getUriForFile(c,c.getPackageName()+".files",target);
          kept=true;
          return new Pending(tmp,target,u);
       }finally{if(!kept)tmp.delete();}
    }
    static void pump(File source,OutputStream dest)throws IOException{
       if(dest==null)throw new IOException("output stream");
       try(FileInputStream f=new FileInputStream(source)){
          byte[] b=new byte[131072];for(int n;(n=f.read(b))>0;)dest.write(b,0,n);
       }
    }
}
