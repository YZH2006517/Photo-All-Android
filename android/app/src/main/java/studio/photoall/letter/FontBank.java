package studio.photoall.letter;

import android.content.Context;
import android.graphics.*;
import android.graphics.fonts.*;
import android.util.LruCache;
import org.json.*;
import java.net.*;
import java.io.*;
import java.security.*;
import java.util.*;

final class FontBank {
    record Face(String key,String name,String alias,boolean hasItalic,int[] weights){}
    static final int[] NORMAL={400}; static final int[] ALL={100,200,300,400,500,600,700,800,900};
    static final List<Face> SYSTEM=List.of(
      new Face("System","系统 · Roboto","sans-serif",true,ALL),
      new Face("RobotoCondensed","Roboto Condensed","sans-serif-condensed",true,new int[]{300,400,600,700}),
      new Face("NotoSerif","Noto Serif","serif",true,new int[]{400,700}),
      new Face("DroidMono","等宽 · Droid Sans Mono","monospace",false,NORMAL),
      new Face("DancingSystem","Dancing Script","cursive",false,new int[]{400,700}),
      new Face("ComingSoon","Coming Soon","casual",false,NORMAL),
      new Face("NotoCJK","Noto Sans CJK · 中文","sans-serif",false,new int[]{400,700}),
      new Face("NotoCJKSerif","Noto Serif CJK · 中文","serif",false,new int[]{400,700}),
      new Face("LSBrushLite-Regular","墨锋 · 常用字","serif",false,NORMAL),
      new Face("LSPosterLite-Oblique","斜格 · 常用字","sans-serif",false,NORMAL)
    );
    final Context c;
    final File installed,local;
    final ArrayList<JSONObject> rows;
    final Map<String,JSONObject> indexed=new HashMap<>();
    final LruCache<String,Typeface> cache=new LruCache<>(48);
    final Map<String,Face> faces=new HashMap<>();
    FontBank(Context c)throws Exception{
         this.c=c;installed=new File(c.getFilesDir(),"fonts");local=new File(c.getCacheDir(),"fonts");installed.mkdirs();local.mkdirs();
         rows=Data.list(new JSONArray(Data.assetText(c,"fonts/store/index.json")));
         for(JSONObject e:rows){indexed.put(e.optString("postScript"),e);indexed.put(e.optString("id"),e);}
         for(Face f:SYSTEM)faces.put(f.key,f);
    }
    private static boolean id(String x){return x.matches("[A-Za-z0-9-]{1,70}");}
    private static String ext(JSONObject e){return e.optString("download").endsWith(".otf")?".otf":".ttf";}
    File find(JSONObject e){
         if(e.optBoolean("bundled"))return new File(local,e.optString("id")+".ttf");
         return new File(installed,e.optString("id")+ext(e));
    }
    boolean available(JSONObject e){return e.optBoolean("bundled")||find(e).isFile();}
    static boolean latin(JSONObject e){return e.optString("language").equals("latin");}
    void remove(JSONObject e){if(!e.optBoolean("bundled")){find(e).delete();cache.evictAll();}}
    static Set<String> imports=new HashSet<>();
    List<String> imported(){File[] fs=installed.listFiles((p,n)->n.startsWith("localfont-")&&(n.endsWith(".ttf")||n.endsWith(".otf")||n.endsWith(".ttc")));ArrayList<String> a=new ArrayList<>();if(fs!=null)for(File f:fs)a.add(f.getName());return a;}
    private String hash(byte[] raw)throws Exception{byte[] bs=MessageDigest.getInstance("SHA-256").digest(raw);StringBuilder s=new StringBuilder(64);char[] x="0123456789abcdef".toCharArray();for(byte b:bs){s.append(x[(b&255)>>4]); s.append(x[b&15]);}return s.toString();}
    String importFont(byte[] data,String label)throws Exception{
       if(data.length<20||data.length>25_000_000)throw new IOException("字体无效");
       String sig=new String(data,0,4,java.nio.charset.StandardCharsets.US_ASCII);
       String ext=sig.equals("OTTO")?".otf":sig.equals("ttcf")?".ttc":".ttf";
       if(!sig.equals("OTTO")&&!sig.equals("ttcf")&&!(data[0]==0&&data[1]==1&&data[2]==0&&data[3]==0))throw new IOException("仅支持字体文件");
       String key="localfont-"+hash(data).substring(0,16)+ext;
       File p=new File(installed,key);
       if(!p.isFile()){
          Data.write(p,data);
          try {new Font.Builder(p).build();}catch(Exception e){p.delete();throw new IOException("字体无效",e);}
       }
       c.getSharedPreferences("fontLabels",0).edit().putString(key,label.length()>80?label.substring(0,80):label).apply();return key;
    }
    String label(String name){JSONObject e=indexed.get(name);if(e!=null)return e.optString("title");Face f=faces.get(name);return f!=null?f.name:c.getSharedPreferences("fontLabels",0).getString(name,name);}
    int[] weights(String name){
       JSONObject e=indexed.get(name);
       if(e!=null){if(!available(e))return NORMAL;JSONArray a=e.optJSONArray("weights");if(a==null||a.length()==0)return NORMAL;int[] n=new int[a.length()];for(int i=0;i<n.length;i++)n[i]=a.optInt(i,400);return n;}
       Face face=faces.get(name);
       if(face==null&&!name.startsWith("localfont-"))face=faces.get(alternative(name));
       return face==null?NORMAL:face.weights;
    }
    boolean italic(String name){Face x=faces.get(name);return x!=null&&x.hasItalic;}
    int defaultWeight(String name){JSONObject e=indexed.get(name);return e==null?400:e.optInt("defaultWeight",400);}
    static String alternative(String name){
       String s=name.toLowerCase(Locale.ROOT);
       if(s.contains("hiramin")||s.contains("songti")||s.contains("mincho"))return "NotoCJKSerif";
       if(s.contains("pingfang")||s.contains("hirakaku")||s.contains("heiti"))return "NotoCJK";
       if(s.contains("didot")||s.contains("baskerville")||s.contains("bodoni")||s.contains("georgia")||s.contains("times")||s.contains("typewriter")||s.contains("palatino"))return "NotoSerif";
       if(s.contains("mono")||s.contains("courier")||s.contains("menlo"))return "DroidMono";
       if(s.contains("condensed"))return "RobotoCondensed";
       if(s.contains("script")||s.contains("hand")||s.contains("marker")||s.contains("chalk")||s.contains("noteworthy")||s.contains("brush"))return "DancingSystem";
       if(s.contains("futura")||s.contains("avenir")||s.contains("helvetica"))return "System";
       return "System";
    }
    private static int inferWeight(String family){String s=family.toLowerCase(Locale.ROOT);if(s.contains("heavy")||s.contains("black")||s.contains("w9"))return 900;if(s.contains("demi")||s.contains("semi")||s.contains("w6"))return 600;if(s.contains("bold")||s.contains("w7"))return 700;if(s.contains("light"))return 300;if(s.contains("medium"))return 500;return 400;}
    private Typeface fileFace(File p,JSONObject e,int weight)throws Exception{
       Font.Builder b=new Font.Builder(p);if(e!=null&&weights(e.optString("postScript")).length>1)b.setFontVariationSettings("'wght' "+weight);
       Font font=b.build(); return new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build()).setSystemFallback("sans-serif").setStyle(font.getStyle()).build();
    }
    synchronized Typeface face(JSONObject style){
       String name=style.optString("fontName","System-Bold");
       int weight=style.optInt("androidWeight",indexed.containsKey(name)?defaultWeight(name):inferWeight(name));
       boolean ital=style.optBoolean("androidItalic",name.toLowerCase(Locale.ROOT).matches(".*(italic|oblique|bookita).*"));
       String cacheKey=name+"/"+weight+"/"+ital;Typeface old=cache.get(cacheKey);if(old!=null)return old;
       Typeface tf=null;JSONObject e=indexed.get(name);Face nativeFace=faces.get(name);
       try{
          File source=null;
          if(e!=null&&available(e)){
              source=find(e);
              if(e.optBoolean("bundled")&&!source.isFile()){
                  byte[] raw=Data.asset(c,"fonts/offline/"+e.optString("id")+".ttf",6_000_000);
                  if(!hash(raw).equalsIgnoreCase(e.optString("sha256")))throw new IOException("校验失败");
                  Data.write(source,raw);
              }
          }else if(name.equals("LSBrushLite-Regular")||name.equals("LSPosterLite-Oblique")){
              source=new File(local,name+".ttf");if(!source.isFile())Data.write(source,Data.asset(c,"fonts/offline/"+name+".ttf",6_000_000));
          }else if(name.startsWith("localfont-")&&name.matches("[a-z0-9-]+\\.(ttf|otf|ttc)")){File z=new File(installed,name);if(z.isFile()) source=z;}
          if(source!=null)tf=fileFace(source,e,weight);
       }catch(Exception ignored){}
       if(tf==null){
          if(nativeFace==null)nativeFace=faces.get(alternative(name));
          int snapped=nativeFace.weights[0];for(int w:nativeFace.weights)if(Math.abs(weight-w)<Math.abs(weight-snapped))snapped=w;
          tf=Typeface.create(Typeface.create(nativeFace.alias,Typeface.NORMAL),snapped,ital&&nativeFace.hasItalic);
       }
       cache.put(cacheKey,tf);return tf;
    }
    static boolean github(JSONObject e){return e.optString("download").startsWith("https://raw.githubusercontent.com/")||e.optString("download").startsWith("https://github.com/");}
    static boolean permitted(URL u){
       if(!u.getProtocol().equals("https")||u.getUserInfo()!=null||u.getPort()!=-1||u.getQuery()!=null||u.getRef()!=null)return false;
       String p=u.getPath(); if(!p.matches(".*\\.(ttf|otf)"))return false;
       return switch(u.getHost()){
          case "raw.githubusercontent.com" -> p.matches("^/[^/]+/[^/]+/[0-9a-f]{40}/.+");
          case "github.com" -> p.matches("^/[^/]+/[^/]+/releases/download/[^/]+/[^/]+$");
          case "sources.debian.org" -> p.matches("^/data/main/f/(fonts-kouzan-mouhitsu/20170411-2/(kouzan-mouhitsu|kouzan-mouhitsu-gyosho|KouzanBrushFontSousyo)|fonts-arphic-gkai00mp/2\\.11-16/gkai00mp|fonts-arphic-gbsn00lp/2\\.11-16/gbsn00lp|fonts-ipaexfont/00401-5/ipaex(g|m))\\.ttf$");
          default -> false;
       };
    }
    void download(JSONObject e)throws Exception{
       String id=e.optString("id");int bytes=e.optInt("size");URL source=new URI(e.optString("download")).toURL();
       if(!id(id)||e.optBoolean("bundled")||!permitted(source)||bytes<1||bytes>64_000_000)throw new IOException("字体来源无效");
       URL request=source;
       for(int redirects=0;redirects<=3;redirects++){
           HttpURLConnection conn=(HttpURLConnection)request.openConnection(Proxy.NO_PROXY);conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(20_000);conn.setReadTimeout(35_000);
           conn.setRequestProperty("Accept-Encoding","identity");conn.setRequestProperty("User-Agent","LetterStudio Font Library");
           try{
              int code=conn.getResponseCode();if(code>=300&&code<400){
                 URL next=new URL(request,conn.getHeaderField("Location"));
                 if(!source.getHost().equals("github.com")||!next.getProtocol().equals("https")||next.getUserInfo()!=null||next.getPort()!=-1||
                      !(next.getHost().equals("release-assets.githubusercontent.com")||next.getHost().equals("objects.githubusercontent.com")))throw new IOException("字体来源无效");
                 request=next;continue;
              }
              if(code==429)throw new IOException("来源限流，稍后重试");
              if(code!=200)throw new IOException("下载失败，可重试");
              byte[] data=Data.read(conn.getInputStream(),bytes);
              if(data.length!=bytes||!hash(data).equals(e.optString("sha256")))throw new IOException("字体校验失败，可重试");
              File f=find(e);Data.write(f,data);
              try{new Font.Builder(f).build();}catch(Exception bad){f.delete();throw new IOException("字体不能注册",bad);}
              cache.evictAll();return;
           }finally{conn.disconnect();}
       }throw new IOException("下载失败，可重试");
    }
}
