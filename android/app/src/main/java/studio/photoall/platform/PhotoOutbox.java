package studio.photoall.platform;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

/** The only shareable private files are named outbox copies minted here. No write grants. */
public final class PhotoOutbox extends ContentProvider {
 static final String BASE="outbox-v1";
 static String authority(Context c){return c.getPackageName()+".outbox";}
 static String mime(String name){
   if(name.endsWith(".png"))return "image/png";
   if(name.endsWith(".jpg")||name.endsWith(".jpeg"))return "image/jpeg";
   if(name.endsWith(".heic"))return "image/heic";
   if(name.endsWith(".tiff")||name.endsWith(".tif"))return "image/tiff";
   if(name.endsWith(".webp"))return "image/webp";
   if(name.endsWith(".cube")||name.endsWith(".3dl"))return "application/octet-stream";
   if(name.endsWith(".json"))return "application/json";
   if(name.endsWith(".csv"))return "text/csv";
   if(name.endsWith(".lutpack")||name.endsWith(".zip"))return "application/zip";
   return null;
 }
 static boolean shareName(String name){
   if(name==null||name.length()<3||name.length()>160||name.startsWith(".")||name.endsWith(".")||name.contains("/")||name.contains("\\"))return false;
   for(int i=0;i<name.length();i++)if(Character.isISOControl(name.charAt(i)))return false;
   return mime(name)!=null;
 }
 static File base(Context ctx){return new File(ctx.getCacheDir(),BASE);}
 static Uri copy(Context ctx,File input,String title,String type)throws IOException{
   if(!shareName(title)||!type.equals(mime(title)))throw new IOException("outbox media");
   File root=base(ctx);
   if(!root.isDirectory()&&!root.mkdirs())throw new IOException("cache unavailable");
   String key=UUID.randomUUID().toString();
   File f=new File(root,key);
   if(!f.createNewFile())throw new IOException("ticket not unique");
   try{
     try(FileInputStream in=new FileInputStream(input);FileOutputStream out=new FileOutputStream(f)){
       byte[] buf=new byte[131072];for(int n;(n=in.read(buf))>0;)out.write(buf,0,n);
     }
     if(input.length()<=0||f.length()!=input.length())throw new IOException("cache length");
     return new Uri.Builder().scheme("content").authority(authority(ctx)).appendPath(key).appendPath(title).build();
   }catch(IOException|RuntimeException e){f.delete();throw e;}
 }
 static File lookup(Context ctx,Uri uri)throws FileNotFoundException{
   List<String> p=uri.getPathSegments();
   if(!"content".equals(uri.getScheme())||!authority(ctx).equals(uri.getAuthority())||uri.getEncodedQuery()!=null||
      uri.getEncodedFragment()!=null||p.size()!=2||!key(p.get(0))||!shareName(p.get(1))||
      !("/"+p.get(0)+"/"+Uri.encode(p.get(1))).equals(uri.getEncodedPath()))throw new FileNotFoundException();
   File f=new File(base(ctx),p.get(0));
   if(!f.isFile())throw new FileNotFoundException();
   return f;
 }
 static boolean key(String id){return id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");}
 static void expire(Context ctx){
   File[] files=base(ctx).listFiles();
   if(files==null)return;
   long cutoff=System.currentTimeMillis()-48L*3600*1000;
   for(File f:files)if(f.isFile()&&key(f.getName())&&f.lastModified()>0&&f.lastModified()<cutoff)f.delete();
 }
 @Override public boolean onCreate(){return true;}
 @Override public String getType(Uri uri){
   try{lookup(getContext(),uri);return mime(uri.getLastPathSegment());}catch(FileNotFoundException bad){return null;}
 }
 @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
   if(!"r".equals(mode))throw new FileNotFoundException("read only");
   return ParcelFileDescriptor.open(lookup(getContext(),uri),ParcelFileDescriptor.MODE_READ_ONLY);
 }
 @Override public Cursor query(Uri uri,String[] cols,String where,String[] args,String order){
   try{
     File f=lookup(getContext(),uri);if(cols==null)cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
     MatrixCursor c=new MatrixCursor(cols,1);
     MatrixCursor.RowBuilder row=c.newRow();
     for(String col:cols){
       if(OpenableColumns.DISPLAY_NAME.equals(col))row.add(uri.getLastPathSegment());
       else if(OpenableColumns.SIZE.equals(col))row.add(f.length());
       else if("mime_type".equals(col))row.add(mime(uri.getLastPathSegment()));
       else row.add(null);
     }
     return c;
   }catch(FileNotFoundException bad){return null;}
 }
 @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
 @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
 @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
}

