package studio.photoall.platform;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Build;
import java.io.*;
import java.util.*;
import org.json.*;

/** Cross-tool state lives natively; each WebView gets an isolated, read-only image capability. */
public final class Workspace {
    private static final List<String> TOOLS=Arrays.asList("grain","frame","prism","lut","hub");
    public static final String TOOL_ENTRY="studio.tool-entry";
    public static final String FOLDER="studio.folder";
    private static final String MODE="studio.module", PROJECT="studio.project", PRIVATE="studio.private", NAME="studio.name";
    final Activity activity;
    final String tool,id;
    final String customFolder;
    final boolean privateProject,toolEntry;
    private final android.content.SharedPreferences book;
    final List<Uri> source=new ArrayList<>();
    private volatile Uri lastImage,lastLut;
    Workspace(Activity a){
       activity=a;
       Intent i=a.getIntent();
       String mode=i.getStringExtra(MODE);
       tool=TOOLS.contains(mode)?mode:"hub";
       toolEntry=!"hub".equals(tool)&&a.getIntent().getBooleanExtra(TOOL_ENTRY,false);
       String f=i.getStringExtra(FOLDER);
       customFolder=(f!=null&&!f.trim().isEmpty())?f.trim():null;
       book=a.getSharedPreferences("studio_projects_v1",0);
       String candidate=i.getStringExtra(PROJECT);
       if((candidate==null||!PhotoOutbox.key(candidate))&&i.getData()!=null)
          candidate=book.getString("original-project:"+i.getData(),null);
       id=candidate!=null&&PhotoOutbox.key(candidate)?candidate:UUID.randomUUID().toString();
       i.putExtra(PROJECT,id);
       Object value=a.getSharedPreferences("film-settings",0).getAll().get(org.photoall.film.settings.Settings.PRIVATE_PHOTOS);
       privateProject=i.getBooleanExtra(PRIVATE, false)||(value instanceof Number&&((Number)value).floatValue()>=0.5f);
       Intent in=i;
       if (in.getClipData()!=null) for(int n=0;n<Math.min(in.getClipData().getItemCount(),36);n++) add(in.getClipData().getItemAt(n).getUri());
       if(source.isEmpty())add(in.getData());
       if(!source.isEmpty()){
          if(!book.contains("p:"+id))saveProjectSource(source,false);
       }
       lastImage=uri(book.getString("image:"+id,null));
       lastLut=uri(book.getString("lut:"+id,null));
    }
    boolean supportsLargeInput(){return "grain".equals(tool);}
    boolean supportsQR(){return "lut".equals(tool);}
    static boolean known(String mode){return TOOLS.contains(mode);}
    private static Uri uri(String value){return value==null?null:Uri.parse(value);}
    private void add(Uri u){
       if(u!=null&&"content".equals(u.getScheme())&&!source.contains(u))source.add(u);
    }
    static boolean isImage(String type,String name){
       return type!=null&&type.startsWith("image/")||name!=null&&name.matches("(?i).+[.](png|jpe?g|heic|heif|avif|webp|tiff?|dng)");
    }
    String name(Uri u){
       try(Cursor c=activity.getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
          if(c!=null&&c.moveToFirst()){String s=c.getString(0);if(s!=null&&!s.trim().isEmpty())return s;}
       }catch(Exception ignored){}
       String n=u.getLastPathSegment();
       return n==null?"Photo":n;
    }
    String mime(Uri u){
       String n=name(u);
       if(n.matches("(?i).+[.]dng"))return "image/x-adobe-dng";
       if(n.matches("(?i).+[.]tiff?"))return "image/tiff";
       try{String t=activity.getContentResolver().getType(u);if(t!=null&&t.startsWith("image/"))return t;}catch(Exception ignored){}
       String m=PhotoOutbox.mime(n);
       return m!=null?m:"application/octet-stream";
    }
    static void retain(Context c, Uri u){
       if(u!=null&&"content".equals(u.getScheme()))try{c.getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
    }
    void noteSource(List<Uri> selected){
       List<Uri> next=new ArrayList<>();
       for(Uri u:selected)
          if(u!=null&&"content".equals(u.getScheme())&&isImage(mime(u),name(u))&&!next.contains(u))next.add(u);
       if(next.isEmpty())return;
       synchronized(source){if(source.equals(next))return;source.clear();source.addAll(next);}
       saveProjectSource(next,true);
    }
    private void saveProjectSource(List<Uri> next,boolean reset){
       JSONArray arr=new JSONArray();
       for(Uri u:next)arr.put(u.toString());
       JSONObject j=new JSONObject();
       try{
          j.put("origin",arr).put("private",privateProject).put("name",name(next.get(0)));
          synchronized(book){
             android.content.SharedPreferences.Editor f=book.edit().putString("p:"+id,j.toString())
                .putString("original-project:"+next.get(0),id);
             if(reset){
                // Existing files are kept; a new source starts a new logical branch.
                lastImage=null;
                f.remove("image:"+id).remove("history:"+id).remove("cursor:"+id);
             }
             f.apply();
          }
       }catch(JSONException ignored){}
    }
    private List<Uri> projectOriginals(){
       try{
          JSONObject p=new JSONObject(book.getString("p:"+id,"{}"));
          JSONArray a=p.optJSONArray("origin");
          List<Uri> out=new ArrayList<>();
          if(a!=null)for(int i=0;i<Math.min(36,a.length());i++){
             Uri u=Uri.parse(a.getString(i));if("content".equals(u.getScheme()))out.add(u);
          }
          if(!out.isEmpty())return out;
       }catch(JSONException ignored){}
       return originals();
    }
    private JSONArray history(){
       try{return new JSONArray(book.getString("history:"+id,"[]"));}
       catch(JSONException ignored){return new JSONArray();}
    }
    private int cursor(JSONArray a){return Math.max(-1,Math.min(a.length()-1,book.getInt("cursor:"+id,a.length()-1)));}
    private void setCursor(JSONArray data,int at){
       String value=data.optString(at,null);
       lastImage=uri(value);
       android.content.SharedPreferences.Editor f=book.edit().putString("history:"+id,data.toString()).putInt("cursor:"+id,at);
       if(value==null)f.remove("image:"+id);else f.putString("image:"+id,value);
       f.apply();
    }
    void push(Uri u){
       synchronized(book){
          JSONArray old=history(),next=new JSONArray();
          int at=cursor(old);
          for(int i=Math.max(0,at-22);i<=at;i++)next.put(old.optString(i));
          if(next.length()==0&&lastImage!=null&&!lastImage.equals(u))next.put(lastImage.toString());
          next.put(u.toString());
          setCursor(next,next.length()-1);
       }
    }
    void historyStep(int by){
       if(by!=1&&by!=-1)return;
       synchronized(book){
          JSONArray data=history();
          int at=cursor(data)+by;
          if(at<-1||at>=data.length())return;
          setCursor(data,at);
       }
    }
    JSONObject historyState(JSONObject out)throws JSONException{
       synchronized(book){
          JSONArray h=history();int c=cursor(h);
          return out.put("canUndo",c>=0).put("canRedo",c+1<h.length());
       }
    }
    void noteResult(Uri u,String mime,String name){
       if(u==null)return;
       if(mime!=null&&mime.startsWith("image/")){
          push(u);
          activity.runOnUiThread(()->activity.setResult(Activity.RESULT_OK,new Intent().setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
       }else if("lut".equals(tool)&&name!=null&&name.toLowerCase(Locale.ROOT).endsWith(".cube")){
          lastLut=u;
          book.edit().putString("lut:"+id,u.toString()).apply();
       }
    }
    boolean hasImage(){synchronized(source){return lastImage!=null||!source.isEmpty();}}
    boolean hasPrint(){return lastImage!=null;}
    Uri lastLut(){return lastLut;}
    List<Uri> originals(){synchronized(source){return new ArrayList<>(source);}}
    public static Intent intent(Context c,String mode,Uri uri,String label,boolean secret){
       Intent out=new Intent(c,Studio.class).putExtra(MODE,known(mode)?mode:"hub").putExtra(PRIVATE,secret);
       if(uri!=null&&"content".equals(uri.getScheme())){
          retain(c,uri);
          out.setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
       }
       if(label!=null)out.putExtra(NAME,label);
       return out;
    }
    public static Intent intentMany(Context c,String mode,List<Uri> uris,boolean secret){
       Intent out=new Intent(c,Studio.class).putExtra(MODE,known(mode)?mode:"hub").putExtra(PRIVATE,secret);
       List<Uri> clean=new ArrayList<>();
       if(uris!=null)for(Uri u:uris){
          if(u!=null&&"content".equals(u.getScheme())&&!clean.contains(u)){
             retain(c,u);
             clean.add(u);
             if(clean.size()>=36)break;
          }
       }
       if(!clean.isEmpty()){
          out.setData(clean.get(0)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
          ClipData clip=ClipData.newRawUri("Photo All",clean.get(0));
          for(int k=1;k<clean.size();k++)clip.addItem(new ClipData.Item(clean.get(k)));
          out.setClipData(clip);
       }
       return out;
    }
    String workspaceKey(){
       List<Uri> selected=originals();
       if(selected.isEmpty())return "";
       try{
          java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
          for(Uri u:selected){digest.update(u.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));digest.update((byte)0);}
          StringBuilder out=new StringBuilder(id).append('-');
          for(byte v:Arrays.copyOf(digest.digest(),8))out.append(String.format(java.util.Locale.ROOT,"%02x",v&255));
          return out.toString();
       }catch(java.security.NoSuchAlgorithmException n){return id;}
    }
    void forward(String mode,boolean usePrint){
       if(!known(mode))return;
       Intent n=intent(activity,mode,null,null,privateProject).putExtra(PROJECT,id);
       List<Uri> chosen=usePrint&&lastImage!=null?Collections.singletonList(lastImage):projectOriginals();
       if(!chosen.isEmpty()){
          n.setData(chosen.get(0)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
          ClipData clip=ClipData.newRawUri("Photo All",chosen.get(0));
          for(int k=1;k<chosen.size();k++)clip.addItem(new ClipData.Item(chosen.get(k)));
          n.setClipData(clip);
       }
       org.photoall.film.ui.PageMotion.start(activity, n);
       if(!"hub".equals(tool))activity.finish();
    }
}
