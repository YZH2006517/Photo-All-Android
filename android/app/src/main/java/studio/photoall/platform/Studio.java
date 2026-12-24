package studio.photoall.platform;

import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.provider.*;
import android.util.*;
import android.view.*;
import android.webkit.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import org.json.*;

/** No Internet permission. The WebView is an offline rendering surface, not a browser. */
public final class Studio extends Activity {
  private String BASE;
  private EditorInsetFrame root;
  private Workspace workspace;
  private final Map<String,Uri> linked=new HashMap<>();
  /** Every photo handed to the page, by the path it came under: the theme papers are drawn natively. */
  private final Map<String,Uri> handed=new HashMap<>();
  private Uri handed(String key){synchronized(handed){return handed.get(key);}}
  private WebResourceResponse themeSheet(Uri request){
    Uri photo=handed(request.getQueryParameter("photo"));
    if(photo!=null&&"frame".equals(workspace.tool))try{
      byte[] jpeg=org.photoall.film.gallery.ThemeFrames.thumb(this,photo,workspace.name(photo),request.getLastPathSegment());
      if(jpeg!=null)return new WebResourceResponse("image/jpeg",null,200,"OK",Collections.singletonMap("Cache-Control","no-store"),new ByteArrayInputStream(jpeg));
    }catch(Exception|OutOfMemoryError failed){Log.i("PhotoSuite","Theme sheet failed: "+failed.getClass().getSimpleName());}
    return new WebResourceResponse("text/plain","UTF-8",404,"Not found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
  }
  private WebResourceResponse link(String path){
    Uri uri;
    synchronized(linked){uri=linked.remove(path);}
    if(uri!=null)try{
      InputStream stream=getContentResolver().openInputStream(uri);
      if(stream!=null)return new WebResourceResponse(workspace.mime(uri),null,200,"OK",Collections.singletonMap("Cache-Control","no-store"),stream);
    }catch(Exception inaccessible){Log.i("PhotoSuite","Workspace source is unavailable");}
    return new WebResourceResponse("text/plain","UTF-8",404,"Not found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
  }
  private int typeZoom(){
    final float scale=getResources().getConfiguration().fontScale;
    return Math.round(Math.min(1.50f,Math.max(.85f,scale))*100);
  }
  @Override public void onConfigurationChanged(android.content.res.Configuration config){
    super.onConfigurationChanged(config);
    if(page!=null)page.getSettings().setTextZoom(typeZoom());
  }
  WebView page;
  BridgeFiles bridgeFiles;
  final Host host=new Host();
  final List<String> selectable=new ArrayList<>();
  final Map<String,Uri> picked=new HashMap<>();
  long pickTime;
  WebResourceResponse takeUserSelection(String path){
    Uri file;
    synchronized(picked){file=picked.remove(path);}
    if(file!=null&&SystemClock.elapsedRealtime()-pickTime<120000L){
      try{
        InputStream stream=getContentResolver().openInputStream(file);
        if(stream!=null)return new WebResourceResponse("application/octet-stream",null,200,"OK",Collections.singletonMap("Cache-Control","no-store"),stream);
      }catch(Exception unavailable){}
    }
    return new WebResourceResponse("text/plain","UTF-8",404,"Not found",new HashMap<>(),new ByteArrayInputStream(new byte[0]));
  }
  final Map<String,File> decodes=new HashMap<>();

  // A port is a short-lived, unguessable capability for one previously supplied
  // JPEG. No bridge method accepts a local path or a new content URI.
  static final class Port {
    final File source;
    final BitmapRegionDecoder reader;
    final int width,height;
    Port(File f,BitmapRegionDecoder br){
      source=f;reader=br;width=br.getWidth();height=br.getHeight();
    }
    void close(){reader.recycle();source.delete();}
  }
  final Map<String,Port> ports=new HashMap<>();
  WebResourceResponse bandRequest(String path){
    String[] args=path.split("/");
    if(args.length==5)synchronized(ports){
      Port p=ports.get(args[2]);
      Bitmap b=null;
      if(p!=null)try{
        int y=Integer.parseInt(args[3]),h=Integer.parseInt(args[4]),w=p.width;
        if(y<0||h>768||h<=0||y>p.height-h||(long)h*w>4600000)throw new IOException();
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        options.inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB);
        options.inScaled=false;options.inSampleSize=1;
        b=p.reader.decodeRegion(new Rect(0,y,w,y+h),options);
        if(b==null||b.getWidth()!=w||b.getHeight()!=h)throw new IOException();
        byte[] bytes=new byte[w*h*3];int[] row=new int[w];int pos=0;
        for(int k=0;k<h;k++){
          b.getPixels(row,0,w,0,k,w,1);
          for(int v:row){bytes[pos++]=(byte)(v>>16);bytes[pos++]=(byte)(v>>8);bytes[pos++]=(byte)v;}
        }
        return new WebResourceResponse("application/octet-stream",null,200,"OK",Collections.singletonMap("Cache-Control","no-store"),new ByteArrayInputStream(bytes));
      }catch(Exception|OutOfMemoryError fail){Log.i("PhotoSuite","Band decode failed");}
      finally{if(b!=null)b.recycle();}
    }
    return new WebResourceResponse("text/plain","UTF-8",404,"No valid band",new HashMap<>(),new ByteArrayInputStream(new byte[0]));
  }
  final HashMap<String,StagedPhotos> batches=new HashMap<>();
  volatile boolean closing;
  WebResourceResponse takePreview(String path){
    File input;
    synchronized(decodes){input=decodes.remove(path);}
    if(input!=null){
      try{
        FileInputStream bytes=new FileInputStream(input);
        return new WebResourceResponse("image/png",null,200,"OK",Collections.singletonMap("Cache-Control","no-store"),bytes);
      }catch(IOException ignored){}finally{input.delete();}
    }
    return new WebResourceResponse("text/plain","UTF-8",404,"Not found",new HashMap<>(),new ByteArrayInputStream(new byte[0]));
  }
  PermissionRequest cameraGrant;
  boolean isOrigin(Uri u){return u!=null&&"https".equals(u.getScheme())&&Uri.parse(BASE).getAuthority().equals(u.getAuthority());}
  ValueCallback<Uri[]> picker;
  private volatile long albumUntil;
  private volatile int albumLimit=1;
  private volatile long sourceIntent=0;
  private boolean sourceChooser;
  private List<Uri> sourceCandidate=Collections.emptyList();
  final List<Uri> exports=new ArrayList<>();
  final java.util.concurrent.ExecutorService media=Executors.newSingleThreadExecutor();
  final String log="PhotoSuite";
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    workspace=new Workspace(this);
    BASE="https://"+workspace.tool+".studio.photoall.local/";
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
    try{bridgeFiles=BridgeFiles.open(getCacheDir());}
    catch(IOException unavailable){Log.w(log,"Media scratch unavailable");}
    page=StudioWebPool.acquire(this);
    root=new EditorInsetFrame(this,page,workspace.tool);
    setContentView(root);
    WebSettings s=page.getSettings();s.setDomStorageEnabled(true);s.setJavaScriptEnabled(true);
    s.setAllowContentAccess(true);s.setSupportMultipleWindows(false);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setAllowFileAccess(false);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);s.setBlockNetworkLoads(true);s.setTextZoom(typeZoom());
    page.setWebChromeClient(new WebChromeClient(){
      @Override public void onPermissionRequest(PermissionRequest request){
        String[] targets=request.getResources();
        if(!workspace.supportsQR() ||
           !isOrigin(request.getOrigin()) || targets.length!=1 ||
           !PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(targets[0]) ||
           cameraGrant!=null){request.deny();return;}
        if(checkSelfPermission(android.Manifest.permission.CAMERA)==android.content.pm.PackageManager.PERMISSION_GRANTED){
          request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});return;
        }
        cameraGrant=request;
        requestPermissions(new String[]{android.Manifest.permission.CAMERA},71);
      }
      @Override public void onPermissionRequestCanceled(PermissionRequest request){if(cameraGrant==request)cameraGrant=null;}
      @Override public boolean onConsoleMessage(ConsoleMessage m){
        Log.i(log,m.messageLevel()+" "+m.message().substring(0,Math.min(360,m.message().length()))+" #"+m.lineNumber());return true;
      }
      @Override public boolean onShowFileChooser(WebView view,ValueCallback<Uri[]> found,FileChooserParams cfg){
        if(picker!=null)picker.onReceiveValue(null);picker=found;
        sourceChooser=sourceIntent>SystemClock.elapsedRealtime();sourceIntent=0;
        synchronized(picked){sourceCandidate=Collections.emptyList();}
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        String[] kinds=cfg.getAcceptTypes();if(kinds.length==1&&kinds[0].equals("image/*"))pick.setType("image/*");
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,cfg.getMode()==FileChooserParams.MODE_OPEN_MULTIPLE);
        boolean prefer=albumUntil>SystemClock.elapsedRealtime();albumUntil=0;
        if(prefer && "image/*".equals(pick.getType())){
          // the app's own photo page, not the system's picker
          int most=cfg.getMode()==FileChooserParams.MODE_OPEN_MULTIPLE?albumLimit:1;
          try {
            startActivityForResult(org.photoall.film.collage.PhotoPickerActivity.forTool(Studio.this,"选择照片",most),25);Log.i(log,"Atelier album request");return true;
          } catch(ActivityNotFoundException | SecurityException absent){Log.i(log,"Atelier album unavailable; using Files");}
        }
        try{startActivityForResult(pick,25);Log.i(log,"Atelier media document request");}catch(ActivityNotFoundException x){picker.onReceiveValue(null);picker=null;}
        return true;
      }
    });
    page.setWebViewClient(new WebViewClient(){
      @Override public void onPageCommitVisible(WebView v,String url){root.committed();}
      @Override public void onPageFinished(WebView v,String url){root.committed();}
      @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){return true;}
      @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest req){
        Uri u=req.getUrl();String path=u.getPath();
        if(isOrigin(u)&&path!=null&&path.startsWith("/")&&!path.contains("..")&&!path.contains("\\")){
          if(path.startsWith("/workspace-photo/"))return link(path);
          if(path.startsWith("/theme-sheet/"))return themeSheet(u);
          if(path.equals("/luts.json")||path.equals("/lut-table")){
            // the app's LUT library, for the editor's presets
            byte[] data=path.equals("/luts.json")?org.photoall.film.settings.StudioLuts.listJson(Studio.this):org.photoall.film.settings.StudioLuts.table(Studio.this,u.getQueryParameter("id"));
            if(data!=null)return new WebResourceResponse(path.equals("/luts.json")?"application/json":"application/octet-stream",path.equals("/luts.json")?"UTF-8":null,200,"OK",Collections.singletonMap("Cache-Control","no-store"),new ByteArrayInputStream(data));
            return new WebResourceResponse("text/plain","UTF-8",404,"Not found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
          }
          if(path.startsWith("/image-band/"))return bandRequest(path);
          if(path.startsWith("/picked-document/"))return takeUserSelection(path);
          if(path.startsWith("/heif-preview/"))return takePreview(path);
          if(path.startsWith("/letter-assets/")){
            String sub=path.substring("/letter-assets/".length());
            String lExt=sub.contains(".")?sub.substring(sub.lastIndexOf('.')+1).toLowerCase(Locale.ROOT):"";
            String lType=lExt.equals("json")?"application/json":lExt.equals("ttf")?"font/ttf":lExt.equals("otf")?"font/otf":lExt.equals("png")?"image/png":"application/octet-stream";
            try{return new WebResourceResponse(lType,lExt.equals("json")?"UTF-8":null,getAssets().open(sub));}catch(IOException ignored){}
          }
          String rel=path.substring(1);
          if(rel.isEmpty())rel="index.html";
          String ext=rel.substring(rel.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
          String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
          if(ext.equals("js"))type="application/javascript";if(ext.equals("json"))type="application/json";if(ext.equals("css"))type="text/css";
          if(type==null)type="application/octet-stream";
          String assetPath="suite/"+workspace.tool+"/"+rel;
          if(ext.equals("html")||ext.equals("js")||ext.equals("css")){
            byte[] cached=StudioWebPool.readHotAsset(Studio.this,assetPath);
            if(cached!=null){
              if("index.html".equals(rel)&&root!=null){
                String html=new String(cached,StandardCharsets.UTF_8);
                String css=root.initialSafeCss();
                String boot="<script>setTimeout(function(){document.documentElement.classList.add('pa-enter');},260);setTimeout(function(){document.documentElement.classList.add('pa-photo');},780);</script>";
                if(!css.isEmpty())html=html.replace("</head>","<style id=\"init-safe\">"+css+"</style>"+boot+"</head>");
                else html=html.replace("</head>",boot+"</head>");
                cached=html.getBytes(StandardCharsets.UTF_8);
              }
              return new WebResourceResponse(type,"UTF-8",new ByteArrayInputStream(cached));
            }
          }
          try {return new WebResourceResponse(type,(type.startsWith("text/")||ext.equals("js")||ext.equals("json"))?"UTF-8":null,getAssets().open(assetPath));}catch(IOException ignored){}
          // Shared deduplicated fonts & sample images live once at assets/ or assets/fonts/edge/
          if(!rel.contains("/")){
            try {return new WebResourceResponse(type,null,getAssets().open(rel));}catch(IOException ignored){}
            try {return new WebResourceResponse(type,null,getAssets().open("fonts/edge/"+rel));}catch(IOException ignored){}
          }
        }
        return new WebResourceResponse("text/plain","utf-8",404,"Not found",new HashMap<>(),new ByteArrayInputStream(new byte[0]));
      }
    });
    page.addJavascriptInterface(host,"LocalMedia");
    page.loadUrl(BASE+"index.html"+("yes".equals(getIntent().getStringExtra("qaWebglDisabled"))?"?fallback=yes":""));
    if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::goBack);
  }
  @Override public void onRequestPermissionsResult(int code,String[] rights,int[] grants){
    super.onRequestPermissionsResult(code,rights,grants);
    if(code==71&&cameraGrant!=null){
      PermissionRequest target=cameraGrant;cameraGrant=null;
      if(grants.length==1&&grants[0]==android.content.pm.PackageManager.PERMISSION_GRANTED&&isOrigin(target.getOrigin()))target.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
      else target.deny();
    }
  }
  @Override public void onBackPressed(){goBack();}
  void goBack(){
    if(closing||isFinishing()||isDestroyed()||page==null){finish();return;}
    try{
      page.evaluateJavascript("Boolean(window.workspaceBack?.() || window.photoBack?.())",r->{
        if(!closing&&!isFinishing()&&!isDestroyed()&&!"true".equals(r))finish();
      });
    }catch(Throwable ignored){finish();}
  }
  private void runMedia(Runnable task){
    if(closing||media.isShutdown())return;
    try{media.execute(task);}catch(java.util.concurrent.RejectedExecutionException ignored){}
  }
  @Override public void onActivityResult(int request,int result,Intent data){
    super.onActivityResult(request,result,data);
    if(request==26&&result==RESULT_OK&&data!=null&&data.getData()!=null)workspace.noteResult(data.getData(),"image/jpeg",null);
    if(request!=25 || picker==null)return;
    ArrayList<Uri> found=new ArrayList<>();if(result==RESULT_OK&&data!=null){
      ClipData d=data.getClipData();
      if(d!=null)for(int j=0;j<Math.min(d.getItemCount(),48);j++)found.add(d.getItemAt(j).getUri());
      else found.addAll(org.photoall.film.collage.PhotoPickerActivity.picked(data));
    }
    found.removeIf(u -> u==null||!"content".equals(u.getScheme()));
    if(sourceChooser){
      for(Uri uri:found)Workspace.retain(this,uri);
      synchronized(picked){sourceCandidate=new ArrayList<>(found);}
    }
    sourceChooser=false;
    synchronized(picked){
      selectable.clear();picked.clear();pickTime=SystemClock.elapsedRealtime();
      for(Uri uri:found){
        String key="/picked-document/"+UUID.randomUUID();
        selectable.add(key);picked.put(key,uri);
        synchronized(handed){handed.put(key,uri);}
      }
    }
    picker.onReceiveValue(found.isEmpty()?null:found.toArray(new Uri[0]));picker=null;
  }
  @Override public void onDestroy(){
    closing=true;
    synchronized(ports){for(Port port:ports.values())port.close();ports.clear();}
    synchronized(picked){picked.clear();selectable.clear();sourceCandidate=Collections.emptyList();}
    synchronized(linked){linked.clear();}
    synchronized(handed){handed.clear();}
    if("frame".equals(workspace.tool))org.photoall.film.gallery.ThemeFrames.forget();
    synchronized(decodes){for(File item:decodes.values())item.delete();decodes.clear();}
    if(cameraGrant!=null){cameraGrant.deny();cameraGrant=null;}
    if(picker!=null)picker.onReceiveValue(null);
    host.closeWrites();
    if(!media.isShutdown()){
      try{
        media.execute(()->{
          for(StagedPhotos run:batches.values())run.rollback();batches.clear();
          if(bridgeFiles!=null)try{bridgeFiles.close();}catch(IOException forgotten){Log.w(log,"Media scratch cleanup deferred");}
        });
      }catch(java.util.concurrent.RejectedExecutionException ignored){}
      media.shutdown();
    }
    WebView w=page; page=null;
    if(w!=null){
      try{
        w.stopLoading();
        w.loadUrl("about:blank");
        w.clearHistory();
        w.removeJavascriptInterface("LocalMedia");
        if(w.getParent() instanceof ViewGroup)((ViewGroup)w.getParent()).removeView(w);
        if(w.getContext() instanceof android.content.MutableContextWrapper){
          ((android.content.MutableContextWrapper)w.getContext()).setBaseContext(getApplicationContext());
        }
        w.destroy();
      }catch(Throwable ignored){}
    }
    root=null;
    StudioWebPool.scheduleRewarm(getApplicationContext());
    super.onDestroy();
  }
  void ack(int id,boolean ok,String out){
    runOnUiThread(()->{
      if(!closing&&!isDestroyed()&&page!=null){
        try{page.evaluateJavascript("window.finished("+id+","+ok+","+JSONObject.quote(out)+")",null);}catch(Throwable ignored){}
      }
    });
  }
  public final class Host {
    final HashMap<Integer,FileOutputStream> writes=new HashMap<>();
    File part(int id){return bridgeFiles.file(id,"part");}
    synchronized void closeWrites(){
      for(int id:new ArrayList<>(writes.keySet()))abort(id);
    }
    // No content is exchanged: the LUT's full-size preview may appear
    // long after WebView.onPageFinished on a cold start or a slow device.
    @JavascriptInterface public void previewReady(){
      runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()&&root!=null)root.previewReady();});
    }
    @JavascriptInterface public void preferAlbum(){
      preferAlbumMany(1);
    }
    @JavascriptInterface public void prepareWorkspaceSource(){sourceIntent=SystemClock.elapsedRealtime()+4000;}
    @JavascriptInterface public void commitWorkspaceSource(){
      List<Uri> chosen;
      synchronized(picked){chosen=sourceCandidate;sourceCandidate=Collections.emptyList();}
      if(!chosen.isEmpty())workspace.noteSource(chosen);
    }
    @JavascriptInterface public String workspacePhoto(){
      JSONArray response=new JSONArray();
      synchronized(linked){
        linked.clear();
        List<Uri> sources=workspace.originals();
        if(workspace.tool.equals("grain")||workspace.tool.equals("lut"))
          sources=sources.subList(0,Math.min(1,sources.size()));
        for(Uri u:sources)try{
          String key="/workspace-photo/"+UUID.randomUUID();
          linked.put(key,u);
          synchronized(handed){handed.put(key,u);}
          response.put(new JSONObject().put("path",key).put("name",workspace.name(u)).put("type",workspace.mime(u)));
        }catch(JSONException ignored){}
      }
      return response.toString();
    }
    @JavascriptInterface public String workspaceKey(){return workspace.workspaceKey();}
    @JavascriptInterface public String workspaceState(){
      JSONObject out=new JSONObject();
      try{out.put("mode",workspace.tool).put("entry",workspace.toolEntry).put("photo",workspace.hasImage()).put("print",workspace.hasPrint())
        .put("lut",workspace.lastLut()!=null).put("private",workspace.privateProject);workspace.historyState(out);}
      catch(JSONException ignored){}
      return out.toString();
    }
    @JavascriptInterface public void historyStep(int delta){workspace.historyStep(delta);}
    @JavascriptInterface public void openStudio(String tool,boolean usePrint){
      if(!Workspace.known(tool))return;
      runOnUiThread(()->{if(!isFinishing())workspace.forward(tool,usePrint);});
    }
    /** The label of the cartridge one of the page's photos was shot on, for the 3D model. */
    @JavascriptInterface public String cartridgeLabel(String photo){
      Uri u=handed(photo);
      if(u==null||!"frame".equals(workspace.tool))return "";
      try{return org.photoall.film.gallery.ThemeFrames.label(Studio.this,u,workspace.name(u));}catch(Exception unknown){return "";}
    }
    /** The border page on one of the page's own photos, with a camera theme's paper put on. */
    @JavascriptInterface public boolean openThemeFrame(String photo,String theme){
      Uri u=handed(photo);
      if(u==null||!"frame".equals(workspace.tool))return false;
      Intent page=org.photoall.film.gallery.ThemeFrames.open(Studio.this,u,workspace.name(u),theme,workspace.privateProject,workspace.customFolder);
      if(page==null)return false;
      runOnUiThread(()->{if(!closing&&!isFinishing())startActivityForResult(page,26);});
      return true;
    }
    @JavascriptInterface public void returnHome(){runOnUiThread(Studio.this::finish);}
    @JavascriptInterface public void activateCameraLut(){
      if(!"lut".equals(workspace.tool))return;
      Uri u=workspace.lastLut();if(u==null)return;
      runMedia(()->{
        final boolean valid=org.photoall.film.settings.StudioLuts.enable(Studio.this,u);
        runOnUiThread(()->android.widget.Toast.makeText(Studio.this,valid?"已导入到拍摄页「我的」LUT":"相机不支持此 LUT，原文件保留",android.widget.Toast.LENGTH_SHORT).show());
      });
    }
    @JavascriptInterface public void importCameraLut(final String title,final String cubeText,final boolean openCamera){
      if(!"lut".equals(workspace.tool)||cubeText==null||cubeText.isEmpty())return;
      runMedia(()->{
        final String saved=org.photoall.film.settings.StudioLuts.importFromAtelier(Studio.this,title!=null?title:"",cubeText);
        runOnUiThread(()->{
          if(saved!=null){
            android.widget.Toast.makeText(Studio.this,"已存入拍摄页「我的」LUT："+saved,android.widget.Toast.LENGTH_SHORT).show();
            if(openCamera&&!isFinishing()){
              Intent cam=new Intent(Studio.this,org.photoall.film.camera.CameraActivity.class);
              cam.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
              org.photoall.film.ui.PageMotion.startCamera(Studio.this,cam);
              Studio.this.finish();
            }
          }else{
            android.widget.Toast.makeText(Studio.this,"导入拍摄页 LUT 失败",android.widget.Toast.LENGTH_SHORT).show();
          }
        });
      });
    }
    @JavascriptInterface public void preferAlbumMany(int limit){
      albumLimit=Math.max(1,Math.min(36,limit));albumUntil=SystemClock.elapsedRealtime()+4000L;
    }
    @JavascriptInterface public synchronized boolean start(int id){
      if(closing||bridgeFiles==null||id<1||writes.size()>=4||writes.containsKey(id))return false;
      try{writes.put(id,new FileOutputStream(part(id)));return true;}catch(IOException e){return false;}
    }
    @JavascriptInterface public synchronized boolean append(int id,String chunk){
      FileOutputStream o=writes.get(id);if(o==null||chunk.length()>1048576)return false;
      try{if(o.getChannel().size()>300L*1024*1024)throw new IOException();o.write(android.util.Base64.decode(chunk,android.util.Base64.DEFAULT));return true;}catch(Exception e){abort(id);return false;}
    }
    @JavascriptInterface public synchronized void abort(int id){
      FileOutputStream s=writes.remove(id);if(s!=null)try{s.close();}catch(IOException ignored){}finally{part(id).delete();}
    }
    @JavascriptInterface public String pickedFile(int index){
      synchronized(picked){
        if(index<0||index>=selectable.size())return "";
        return selectable.get(index);
      }
    }
    @JavascriptInterface public void releaseSelection(){synchronized(picked){selectable.clear();picked.clear();}}

    @JavascriptInterface public synchronized String openBands(int id){
      FileOutputStream pending=writes.remove(id);
      if(pending==null)return "";
      File f=part(id);BitmapRegionDecoder decoder=null;boolean accepted=false;
      try{
        pending.close();
        if(!workspace.supportsLargeInput()||f.length()<16||f.length()>96L*1024*1024)throw new IOException("source");
        try(DataInputStream input=new DataInputStream(new FileInputStream(f))){
          if(input.readUnsignedShort()!=0xffd8)throw new IOException("not JPEG");
        }
        android.media.ExifInterface ex=new android.media.ExifInterface(f.getPath());
        int orientation=ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,0);
        if(orientation!=0&&orientation!=1)throw new IOException("orientation");
        decoder=BitmapRegionDecoder.newInstance(f.getPath(),false);
        Port p=new Port(f,decoder);
        if(Math.max(p.width,p.height)>16384||p.width<1||p.height<1||(long)p.width*p.height>65000000L)throw new IOException("dimensions");
        String key=UUID.randomUUID().toString();
        String msg=new JSONObject().put("key",key).put("w",p.width).put("h",p.height).toString();
        synchronized(ports){
          if(closing||!ports.isEmpty())throw new IOException("busy");
          ports.put(key,p);accepted=true;
        }
        Log.i("PhotoSuite","region decoder 1:1 sRGB "+p.width+"x"+p.height);
        return msg;
      }catch(Exception|OutOfMemoryError fail){Log.i("PhotoSuite","Band open failed: "+fail.getClass().getSimpleName()+((fail instanceof IOException&&Arrays.asList("orientation","busy","source","not JPEG","dimensions").contains(fail.getMessage()))?" "+fail.getMessage():""));return "";}
      finally{if(!accepted){if(decoder!=null)decoder.recycle();f.delete();}}
    }
    @JavascriptInterface public void closeBands(String key){
      synchronized(ports){Port p=ports.remove(key);if(p!=null)p.close();}
    }
    @JavascriptInterface public synchronized void decodeHeif(int id){ decodeHeifImpl(id,false); }
    @JavascriptInterface public synchronized void decodeHeifManaged(int id){ decodeHeifImpl(id,true); }
    private void decodeHeifImpl(int id,boolean managed){
      FileOutputStream pending=writes.remove(id);
      if(pending==null){ack(id,false,"没有待解码的数据");return;}
      File input=part(id);
      try{pending.close();}catch(IOException err){input.delete();ack(id,false,"无法读取原图");return;}
      runMedia(()->{
        File view=null;Bitmap bitmap=null;
        try{
          if(input.length()<12||input.length()>100663296L)throw new IOException("size");
          boolean jpeg,dng;
          try(DataInputStream in=new DataInputStream(new FileInputStream(input))){
            int first=in.readInt();
            jpeg=workspace.supportsLargeInput()&&(first>>>16)==0xffd8;
            dng=workspace.supportsLargeInput()&&(first==0x49492a00||first==0x4d4d002a);
            if(!jpeg&&!dng&&in.readInt()!=0x66747970)throw new IOException("brand");
          }
          ImageDecoder.Source src=ImageDecoder.createSource(input);
          final ColorSpace srgb=ColorSpace.get(ColorSpace.Named.SRGB), p3=ColorSpace.get(ColorSpace.Named.DISPLAY_P3);
          final ColorSpace[] sourceSpace={null};
          bitmap=ImageDecoder.decodeBitmap(src,(decoder,info,source)->{
            int w=info.getSize().getWidth(),h=info.getSize().getHeight();
            if(w<1||h<1||(long)w*h>(jpeg?220000000L:24000000L)||w>(jpeg?24576:32768)||h>(jpeg?24576:32768))throw new IllegalArgumentException("limits");
            String mime=info.getMimeType();
            if(jpeg){
              if(!"image/jpeg".equals(mime))throw new IllegalArgumentException("not JPEG");
              boolean oversized=(long)w*h>65000000L||Math.max(w,h)>16384;
              if(oversized){
                // High-clarity safe cap for 65MP-220MP JPEGs: <=20MP & <=5120px long edge (avoids OOM without blurry 1200px export)
                double scale=Math.min(5120.0/Math.max(w,h),Math.sqrt(20000000.0/((double)w*h)));
                int tw=Math.max(1,(int)Math.round(w*scale));
                int th=Math.max(1,(int)Math.round(h*scale));
                decoder.setTargetSize(tw,th);
              }else{
                int sample=1;while(Math.max(w,h)>sample*1200)sample*=2;
                if(sample>1)decoder.setTargetSampleSize(sample);
              }
            }else if(dng){
              Log.i(log,"System RAW MIME "+mime+" "+w+"x"+h);
              if(!"image/x-adobe-dng".equals(mime)&&!"image/x-raw".equals(mime)&&!"image/dng".equals(mime)&&!"image/raw".equals(mime))throw new IllegalArgumentException("not raw");
            }else if(!"image/heif".equals(mime)&&!"image/heic".equals(mime)&&!"image/avif".equals(mime))throw new IllegalArgumentException("not HEIF");
            sourceSpace[0]=info.getColorSpace();
            boolean keepP3=managed&&!dng&&p3.equals(sourceSpace[0]);
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetColorSpace(keepP3?p3:srgb);
          });
          if(managed&&!dng){
            if(p3.equals(sourceSpace[0])&&!p3.equals(bitmap.getColorSpace()))throw new IOException("P3 preview discarded");
            Log.i(log,"Atelier managed "+sourceSpace[0]+" -> "+bitmap.getColorSpace());
          }
          view=bridgeFiles.preview();
          try(OutputStream png=new BufferedOutputStream(new FileOutputStream(view))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,png))throw new IOException("PNG");}
          String path="/heif-preview/"+UUID.randomUUID()+".png";
          synchronized(decodes){
            if(closing||decodes.size()>=8)throw new IOException("queue");
            decodes.put(path,view);view=null;
          }
          Log.i(log,(jpeg?"JPEG scaled preview sRGB ":dng?"System DNG decoded sRGB ":"HEIF preview sRGB ")+bitmap.getWidth()+"x"+bitmap.getHeight());
          ack(id,true,path);
        }catch(Exception|OutOfMemoryError ex){
          Log.w(log,"Native preview: "+ex.getClass().getSimpleName());ack(id,false,"设备解码预览失败或原片尺寸超限");
        }finally{input.delete();if(view!=null)view.delete();if(bitmap!=null)bitmap.recycle();}
      });
    }
    @JavascriptInterface public void openQrGarden(String title,String text){
      runOnUiThread(()->{
        if(!closing&&!isFinishing())org.photoall.film.ui.QrGardenDialog.show(Studio.this,title!=null&&!title.isEmpty()?title:"配方二维码",text!=null?text:"",2,text,null,null,"LUT 配方码 · 用 Photo All 扫码导入");
      });
    }
    @JavascriptInterface public void finish(int id,String name,String mime,int quality){
      finishPhoto(id,name,mime,quality,"",0,0,false);
    }
    @JavascriptInterface public void resolveBatch(int id,String token,boolean commit){
      if(token==null||!PhotoOutbox.key(token)||closing){ack(id,false,"会话已过期");return;}
      runMedia(()->{
        StagedPhotos run=batches.remove(token);
        if(run==null){ack(id,!commit,commit?"没有待输出文件":"");return;}
        if(!commit){
          boolean ok=run.rollback();ack(id,ok,ok?"":"清理未完成，请检查相册");return;
        }
        try{
          if(closing)throw new IOException("closing");
          run.commit();synchronized(exports){exports.addAll(run.targets);}
          if(!run.send&&!run.targets.isEmpty())workspace.noteResult(run.targets.get(0),"image/png","");
          ack(id,true,"");
        }catch(Exception bad){
          boolean ok=run.rollback();
          Log.w(log,"commit failed "+bad.getClass().getSimpleName());
          ack(id,false,ok?"导出失败，未保存":"清理未完成，请检查相册");
        }
      });
    }
    @JavascriptInterface public synchronized void finishPhoto(int id,String name,String mime,int quality,
        String token,int index,int count,boolean send){
      FileOutputStream o=writes.remove(id);
      if(o==null){ack(id,false,"没有待写入的文件");return;}
      try{o.close();}catch(IOException e){part(id).delete();ack(id,false,"写入失败");return;}
      final File file=part(id);
      if(name==null||mime==null||!name.matches("[^\\x00-\\x1F/\\\\]{1,160}")||name.startsWith(".")||!mime.matches("(image/(png|jpeg|webp|heic|tiff)|application/(zip|octet-stream|json|pdf)|text/(plain|csv))")){file.delete();ack(id,false,"文件类型或名称无效");return;}
      runMedia(()->{
        ContentResolver cr=getContentResolver();Uri uri=null;
        File encoded=bridgeFiles.file(id,"heic");
        try{
          if(mime.equals("image/heic")){
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(file.getPath(),opts);
            if(opts.outWidth<1||opts.outHeight<1||opts.outWidth*(long)opts.outHeight>36000000L)throw new IOException("HEIC frame size");
            Bitmap picture=BitmapFactory.decodeFile(file.getPath());
            if(picture==null)throw new IOException("HEIC source");
            androidx.heifwriter.HeifWriter writer=null;
            try{
              writer=new androidx.heifwriter.HeifWriter.Builder(encoded.getPath(),picture.getWidth(),picture.getHeight(),androidx.heifwriter.HeifWriter.INPUT_MODE_BITMAP).setGridEnabled(true).setQuality(Math.min(100,Math.max(1,quality))).setMaxImages(1).build();
              writer.start();writer.addBitmap(picture);writer.stop(25000);
            }finally{picture.recycle();if(writer!=null)writer.close();}
            BitmapFactory.Options check=new BitmapFactory.Options();check.inJustDecodeBounds=true;BitmapFactory.decodeFile(encoded.getPath(),check);
            if(check.outWidth!=opts.outWidth||check.outHeight!=opts.outHeight||encoded.length()<128)throw new IOException("HEIC size verification failed");
          }
          File payload=mime.equals("image/heic")?encoded:file;
          if(token!=null&&!token.isEmpty()){
            if(!PhotoOutbox.key(token)||closing)throw new IOException("invalid delivery");
            StagedPhotos run=batches.get(token);
            if(run==null){
              if(index!=0||batches.size()>=3)throw new IOException("expired");
              if(send)PhotoOutbox.expire(Studio.this);
              run=new StagedPhotos(Studio.this,workspace,send,count);batches.put(token,run);
            }
            Uri staged=run.add(payload,name,mime,index,count,send);
            ack(id,true,staged.toString());return;
          }
          uri=Publish.save(workspace,payload,name,mime);
          synchronized(exports){exports.add(uri);}
          workspace.noteResult(uri,mime,name);
          Log.i(log,"export ok "+mime+" "+payload.length());ack(id,true,uri.toString());
        }catch(Exception err){
          if(uri!=null)try{cr.delete(uri,null,null);}catch(Exception ignore){}
          Log.w(log,"encode/output failed: "+err.getClass().getSimpleName());ack(id,false,mime.equals("image/heic")?"HEIC 编码不可用，请改用 JPEG 或 PNG":"未能写入，请检查可用空间");
        }finally{file.delete();if(encoded.isFile())encoded.delete();}
      });
    }
    @JavascriptInterface public void share(String json){
      final ArrayList<Uri> selected=new ArrayList<>();
      try{JSONArray a=new JSONArray(json);synchronized(exports){for(int k=0;k<a.length();k++){Uri u=Uri.parse(a.getString(k));if(exports.contains(u))selected.add(u);}}}catch(Exception e){return;}
      if(selected.isEmpty())return;
      runOnUiThread(()->{
        Intent intent=new Intent(selected.size()==1?Intent.ACTION_SEND:Intent.ACTION_SEND_MULTIPLE);
        if(selected.size()==1)intent.putExtra(Intent.EXTRA_STREAM,selected.get(0));else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM,selected);
        intent.setType(selected.size()==1?getContentResolver().getType(selected.get(0)):"image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData list=ClipData.newUri(getContentResolver(),"Photo All",selected.get(0));
        for(int i=1;i<selected.size();i++)list.addItem(new ClipData.Item(selected.get(i)));
        intent.setClipData(list);
        try{startActivity(Intent.createChooser(intent,"分享"));}catch(ActivityNotFoundException e){Log.w(log,"No chooser");}
      });
    }
  }
}


