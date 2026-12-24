package studio.photoall.platform;
import android.content.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import java.io.*;
import java.util.*;

/** Only runs on the media executor. No URI to be changed or removed is ever accepted from the page. */
final class StagedPhotos {
 final Context ctx;
 final boolean send;
 final Workspace workspace;
 final int total;
 final ArrayList<Uri> targets=new ArrayList<>();
 final ArrayList<Publish.Pending> privateBatch=new ArrayList<>();
 StagedPhotos(Context c,Workspace w,boolean s,int n){ctx=c;workspace=w;send=s;total=n;}
 Uri add(File payload,String title,String mime,int index,int n,boolean sharing)throws Exception{
   final boolean galleryTitle=title!=null && title.matches("Prism_[0-9]+_"+(index+1)+"[.](png|jpg|heic)");
   if(index!=targets.size()||total!=n||index<0||index>=n||n>512||sharing!=send||
     !PhotoOutbox.shareName(title)||!mime.equals(PhotoOutbox.mime(title))||(!send&&!galleryTitle)||
     payload.length()<1)throw new IOException("invalid batch");
   ContentResolver cr=ctx.getContentResolver();Uri uri;
   if(send){
     uri=PhotoOutbox.copy(ctx,payload,title,mime);targets.add(uri);
     if(!mime.equals(cr.getType(uri)))throw new IOException("cache media type");
   }else if(workspace.privateProject){
     Publish.Pending pending=Publish.prepare(workspace,payload,title,mime);
     privateBatch.add(pending);uri=pending.uri;targets.add(uri);
   }else{
     ContentValues v=new ContentValues();
     v.put(MediaStore.MediaColumns.DISPLAY_NAME,title);v.put(MediaStore.MediaColumns.MIME_TYPE,mime);
     v.put(MediaStore.MediaColumns.RELATIVE_PATH,"Pictures/PhotoAll Film");v.put(MediaStore.MediaColumns.IS_PENDING,1);
     uri=cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
     if(uri==null)throw new IOException("media entry");
     targets.add(uri);
     try(InputStream in=new FileInputStream(payload);OutputStream out=cr.openOutputStream(uri,"w")){
       if(out==null)throw new IOException("media stream");
       byte[] buf=new byte[131072];for(int k;(k=in.read(buf))>0;)out.write(buf,0,k);
     }
   }
   if(send||!workspace.privateProject)try(ParcelFileDescriptor fd=cr.openFileDescriptor(uri,"r")){
     if(fd==null||fd.getStatSize()!=payload.length())throw new IOException("content size");
   }
   Log.i("PhotoSuite","stage "+(index+1)+"/"+total+" "+(send?"private":"gallery")+" "+mime+" "+payload.length());
   return uri;
 }
 void commit()throws Exception{
   if(targets.size()!=total||targets.isEmpty())throw new IOException("incomplete");
   if(!send&&!workspace.privateProject){
     ArrayList<ContentProviderOperation> ops=new ArrayList<>();
     for(Uri uri:targets)ops.add(ContentProviderOperation.newUpdate(uri).withValue(MediaStore.MediaColumns.IS_PENDING,0).withExpectedCount(1).build());
     ContentProviderResult[] out=ctx.getContentResolver().applyBatch(MediaStore.AUTHORITY,ops);
     if(out==null||out.length!=total)throw new IOException("batch length");
     for(ContentProviderResult r:out)if(!Integer.valueOf(1).equals(r.count))throw new IOException("update");
   }
   if(!send&&workspace.privateProject){
     if(privateBatch.size()!=total)throw new IOException("private batch length");
     for(Publish.Pending p:privateBatch)p.commit();
   }
   Log.i("PhotoSuite","committed "+total+" "+(send?"private":"gallery"));
 }
 boolean rollback(){
   boolean ok=true;
   if(!send&&workspace.privateProject){for(Publish.Pending p:privateBatch)if(!p.rollback())ok=false;return ok;}
   for(Uri u:targets)try{
     if(send){if(!PhotoOutbox.lookup(ctx,u).delete())ok=false;}
     else if(ctx.getContentResolver().delete(u,null,null)!=1)ok=false;
   }catch(Exception e){ok=false;}
   Log.i("PhotoSuite","rollback "+targets.size()+" ok="+ok);
   return ok;
 }
}

