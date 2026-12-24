package studio.photoall.letter;

import android.content.Context;
import android.graphics.*;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

final class Data {
    static JSONObject object(String s) { try { return new JSONObject(s); } catch(JSONException e){throw new IllegalArgumentException(e);} }
    static JSONObject copy(JSONObject x){return object(x.toString());}
    static void t(JSONObject j,String k,Object v){try {j.put(k,v);}catch(JSONException e){throw new IllegalArgumentException(e);}}
    static JSONObject obj(JSONObject j,String k){JSONObject v=j.optJSONObject(k);return v==null?new JSONObject():v;}
    static float f(JSONObject j,String k,float def){return(float)j.optDouble(k,def);}
    static float cap(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    static String s(JSONObject j,String k,String def){return j.optString(k,def);}
    static int rgb(JSONObject j,String k,int fallback){return 0xff000000|(j.optInt(k,fallback)&0xffffff);}
    static ArrayList<JSONObject> list(JSONArray x){ArrayList<JSONObject> a=new ArrayList<>();if(x!=null)for(int i=0;i<x.length();i++)if(x.optJSONObject(i)!=null)a.add(x.optJSONObject(i));return a;}
    static byte[] read(InputStream i,long max)throws IOException {try(InputStream in=i; ByteArrayOutputStream b=new ByteArrayOutputStream()){byte[] block=new byte[32768];int n;long count=0;while((n=in.read(block))!=-1){if((count+=n)>max)throw new IOException("文件过大");b.write(block,0,n);}return b.toByteArray();}}
    static byte[] asset(Context c,String k,long max)throws IOException{return read(c.getAssets().open(k),max);}
    static String assetText(Context c,String k)throws IOException{return new String(asset(c,k,6_000_000),StandardCharsets.UTF_8);}
    static void write(File f,byte[] b)throws IOException{AtomicFile a=new AtomicFile(f);FileOutputStream o=a.startWrite();try{o.write(b);a.finishWrite(o);}catch(IOException e){a.failWrite(o);throw e;}}
    static byte[] encode(JSONObject j){return j.toString().getBytes(StandardCharsets.UTF_8);}
    static JSONObject merge(JSONObject base,JSONObject more){JSONObject out=copy(base);Iterator<String> it=more.keys();while(it.hasNext()){String k=it.next();t(out,k,more.opt(k));}return out;}
    static JSONObject layer(String text,JSONObject style){
        JSONObject l=new JSONObject();t(l,"id",UUID.randomUUID().toString());t(l,"text",text);t(l,"style",copy(style));t(l,"x",.5);t(l,"y",.5);
        t(l,"rotation",0);t(l,"width",.92);t(l,"opacity",1);t(l,"hidden",false);t(l,"locked",false);t(l,"blend","normal");return l;
    }
    static final class Presets {
        final ArrayList<JSONObject> styles,layouts; final JSONObject defaults;final JSONArray cover;
        Presets(Context c)throws IOException{JSONObject root=object(assetText(c,"design/presets.json"));styles=list(root.optJSONArray("styles"));layouts=list(root.optJSONArray("layouts"));defaults=obj(root,"defaults");cover=root.optJSONArray("cover");if(styles.size()!=288||layouts.size()!=96)throw new IOException("样式库不完整");}
        static JSONArray instantiate(JSONObject preset,float actualW,float actualH,Renderer r) {
            float unit=Math.min(actualW,actualH)/1000f, w=actualW/unit,h=actualH/unit;
            JSONArray pack=new JSONArray();for(JSONObject a:list(preset.optJSONArray("captions"))){
                JSONObject st=copy(obj(a,"style"));String align=s(a,"alignment","center");
                if(s(st,"flow","horizontal").equals("horizontal"))t(st,"alignment",align);
                JSONObject l=layer(s(a,"text",""),st);t(l,"rotation",f(a,"rotation",0));
                RectF ruler=r.ruler(l);float fit=Math.min(1,f(a,"limit",880)/Math.max(1,Math.max(ruler.width(),ruler.height())));
                t(obj(l,"style"),"size",f(st,"size",95)*fit);
                RectF box=r.rotated(l,w,h);float dx=box.width()/2,dy=box.height()/2;
                float x=f(a,"x",0)+(align.equals("left")?dx:align.equals("right")?w-dx:w/2);
                float y=h*f(a,"vertical",.5f)+f(a,"y",0);
                t(l,"x",cap(x,Math.min(w*.5f,dx+18),Math.max(w*.5f,w-dx-18))/w);
                t(l,"y",cap(y,Math.min(h*.5f,dy+18),Math.max(h*.5f,h-dy-18))/h);pack.put(l);
            }
            for(JSONObject a:list(preset.optJSONArray("tiles"))){
                JSONObject st=copy(obj(a,"style"));JSONObject l=layer(s(a,"text",""),st);t(l,"rotation",f(a,"rotation",0));
                float x=f(a,"x",0)*w/24,y=f(a,"y",0)*h/24,zw=f(a,"width",12)*w/24,zh=f(a,"height",12)*h/24;
                RectF r0=r.ruler(l);Matrix tr=new Matrix();tr.setRotate(f(l,"rotation",0));tr.mapRect(r0);
                float fit=Math.min(1,Math.min((zw-34)/Math.max(1,r0.width()),(zh-34)/Math.max(1,r0.height())));
                t(obj(l,"style"),"size",Math.max(8,f(st,"size",95)*fit));RectF ink=r.rotated(l,w,h);
                String align=s(st,"alignment","center");float cx=align.equals("left")?x+17+ink.width()/2:align.equals("right")?x+zw-17-ink.width()/2:x+zw/2;
                t(l,"x",cap(cx/w,0,1));t(l,"y",cap((y+zh/2)/h,0,1));pack.put(l);
            }return pack;
        }
    }
    static final class Photo {
        final byte[] bytes;final int width,height;final Bitmap preview;
        Photo(byte[] bytes)throws IOException {
             this.bytes=bytes;int[] dim=new int[2];
             preview=ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),(d,info,source)->{
                 dim[0]=info.getSize().getWidth(); dim[1]=info.getSize().getHeight();
                 int edge=Math.max(dim[0],dim[1]); if(edge>100000)throw new IllegalArgumentException("尺寸太大");
                 d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                 float scale=Math.min(1,1680f/edge);d.setTargetSize(Math.max(1,Math.round(dim[0]*scale)),Math.max(1,Math.round(dim[1]*scale)));
             });width=dim[0];height=dim[1];if(width<=0||height<=0)throw new IOException("不是有效的图片");
        }
        Bitmap decodeExport(boolean overlay)throws IOException{
             double ratio=Math.min(1,Math.min(12288d/Math.max(width,height),Math.sqrt(24_000_000d/((double)width*height))));
             int w=Math.max(1,(int)(width*ratio)),h=Math.max(1,(int)(height*ratio));
             if(overlay)return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
             return ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),(d,info,source)->{
                 d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE); d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));d.setTargetSize(w,h);
             });
        }
    }
    static final class Project {
        final Photo photo;final JSONArray layers;
        Project(Photo p,JSONArray l){photo=p;layers=l;}
        byte[] pack()throws IOException{
             ByteArrayOutputStream raw=new ByteArrayOutputStream();
             writeTo(raw);
             return raw.toByteArray();
        }
        void writeTo(OutputStream raw)throws IOException{
             try(ZipOutputStream z=new ZipOutputStream(new FilterOutputStream(raw) {
                 @Override public void close() throws IOException {flush();}
             })){
                 JSONObject state=new JSONObject();t(state,"version",1);t(state,"layers",layers);
                 z.putNextEntry(new ZipEntry("document.json"));z.write(encode(state));z.closeEntry();
                 z.putNextEntry(new ZipEntry("original"));z.write(photo.bytes);z.closeEntry();
             }
        }
        static Project read(byte[] packed)throws IOException{
             byte[] doc=null,photo=null;
             try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(packed))){
                 ZipEntry e;int parts=0;while((e=z.getNextEntry())!=null){
                     if(++parts>2)throw new IOException("格式不支持");
                     boolean attr=e.getName().equals("document.json"), orig=e.getName().equals("original");
                     if(!attr&&!orig||attr&&doc!=null||orig&&photo!=null)throw new IOException("格式不支持");
                     ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] block=new byte[32768];int n;long max=attr?1_500_000:120_000_000;
                     while((n=z.read(block))!=-1){if(b.size()+n>max)throw new IOException("文件过大");b.write(block,0,n);}
                     if(attr)doc=b.toByteArray();else photo=b.toByteArray();z.closeEntry();
                 }
             }
             if(doc==null||photo==null)throw new IOException("工程不完整");
             JSONObject d=object(new String(doc,StandardCharsets.UTF_8)); JSONArray l=d.optJSONArray("layers");
             if(d.optInt("version")!=1||l==null||l.length()>40||list(l).size()!=l.length())throw new IOException("版本不兼容");
             for(JSONObject x:list(l)){JSONObject s=obj(x,"style");if(x.optString("text").length()>1300||s.optString("fontName").length()>512||!Double.isFinite(s.optDouble("size",95)))throw new IOException("工程内容无效");}
             return new Project(new Photo(photo),l);
        }
    }
}
