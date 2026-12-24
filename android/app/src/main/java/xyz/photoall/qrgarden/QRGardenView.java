package xyz.photoall.qrgarden;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Mount directly in an Android Activity or Fragment; only the standalone Activity owns file/share routing. */
public final class QRGardenView extends FrameLayout {
    public interface ExportListener {void onPNG(byte[] png,int edge,boolean share);}
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"garden-symbol");t.setDaemon(true);return t;});
    private final Backdrop paper;
    private final FrameLayout canvas;
    private final LinearLayout header, controls, panel, themeStrip, palette, seasons;
    private final ScrollView panelScroll;
    private final HorizontalScrollView scroll;
    private final TextView heading,flip,soundButton,settings,export,clear,byteCounter;
    private final ImageView fallbackImage;
    private final EditText text;
    private final SceneSurface scene;
    private final GardenRenderer render;
    private final TextView[] cards=new TextView[13],colors=new TextView[7],seasonButtons=new TextView[4];
    private GardenSymbol symbol,placeholder=new GardenSymbol("QRBonsai",GardenSymbol.Strength.M);
    private GardenSymbol.Strength strength=GardenSymbol.Strength.M;
    private ExportListener listener;
    private boolean target=false,black=false,sound=false,force2D=false,reduced=false,closed=false,waiting=false,shareMode=false;
    private int room=0,season=0,tint=4,rev,composition,insetL,insetT,insetR,insetB,optWidth,optHeight;
    private float yaw,startX,startYaw,qaPhase=Float.NaN,qaYaw=Float.NaN;
    private boolean dragging,bench;
    private ToneGenerator tone;
    private Runnable pending;
    private String issue=null, inputValue="";
    private static final int ACTION=Gravity.CENTER;

    public QRGardenView(Context context){this(context,null);}
    public QRGardenView(Context context,ExportListener out){
        super(context);listener=out;setBackgroundColor(GardenColors.PAPER);
        setClipChildren(false);setFocusableInTouchMode(true);
        paper=new Backdrop(context);canvas=new FrameLayout(context);
        fallbackImage=new ImageView(context);fallbackImage.setScaleType(ImageView.ScaleType.FIT_CENTER);fallbackImage.setVisibility(GONE);
        render=new GardenRenderer(context.getAssets(),new GardenRenderer.Pipe(){
            public void error(){ui.post(()->{if(!closed){force2D=true;scene.setVisibility(INVISIBLE);synchronize();}});}
            public void freeze(int tag){ui.post(()->{if(!closed&&!force2D&&rev==tag)scene.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);});}
            public void trace(int stage,float phase,long ns){}
        },placeholder);
        SceneSurface surface=null;
        try {
            android.app.ActivityManager am=(android.app.ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
            if(am==null || am.getDeviceConfigurationInfo().reqGlEsVersion<0x30000) throw new IllegalStateException("No OpenGL ES 3.0");
            surface=new SceneSurface(context);surface.setRenderer(render);surface.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        }catch(RuntimeException e){force2D=true;}
        scene=surface;
        addView(paper,new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        addView(canvas);
        if(scene!=null)canvas.addView(scene,new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        canvas.addView(fallbackImage,new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT));
        canvas.setOnTouchListener(this::touch);
        canvas.setOnClickListener(v->turn());
        canvas.setFocusable(true);canvas.setContentDescription("三维场景");
        header=new LinearLayout(context);header.setOrientation(LinearLayout.HORIZONTAL);header.setGravity(Gravity.CENTER_VERTICAL);
        heading=new TextView(context);heading.setText("码庭");heading.setGravity(Gravity.CENTER_VERTICAL);heading.setTextSize(26);
        heading.setTypeface(Typeface.create("serif",Typeface.BOLD));heading.setTextColor(GardenColors.TEXT);
        heading.setCompoundDrawablePadding(dp(9));
        header.addView(heading,new LinearLayout.LayoutParams(0,dp(45),1));
        soundButton=button("",15,0,46);soundButton.setContentDescription("声音");
        soundButton.setOnClickListener(v->{sound=!sound;if(sound)play();synchronize();});
        header.addView(soundButton,new LinearLayout.LayoutParams(dp(42),dp(44)));
        settings=button("M",17,2,43);settings.setContentDescription("纠错与码色");
        settings.setOnClickListener(v->settings());header.addView(settings,new LinearLayout.LayoutParams(dp(74),dp(41)));
        addView(header);
        panelScroll=new ScrollView(context);panelScroll.setVerticalScrollBarEnabled(false);panelScroll.setFillViewport(false);
        panel=new LinearLayout(context);panel.setOrientation(LinearLayout.VERTICAL);
        panelScroll.addView(panel,new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT));
        addView(panelScroll);
        flip=button("查看二维码",13,2,100);flip.setId(View.generateViewId());
        flip.setOnClickListener(v->{if(issue!=null&&inputValue.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=2953){strength=GardenSymbol.Strength.L;enqueue();}else turn();});
        LinearLayout.LayoutParams f=new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,dp(41));f.gravity=Gravity.CENTER;f.bottomMargin=dp(9);panel.addView(flip,f);
        scroll=new HorizontalScrollView(context);scroll.setHorizontalScrollBarEnabled(false);scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        themeStrip=new LinearLayout(context);themeStrip.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(themeStrip,new HorizontalScrollView.LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.MATCH_PARENT));
        panel.addView(scroll,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(60)));
        for(int i=0;i<13;i++){
            final int j=i;TextView card=new TextView(context);cards[i]=card;card.setText(GardenColors.TITLE[i]);card.setTextSize(11);
            card.setGravity(Gravity.CENTER);card.setSingleLine(true);card.setMinHeight(dp(44));
            card.setOnClickListener(w->select(j,true));card.setCompoundDrawablePadding(dp(2));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(66),dp(53));
            params.setMarginEnd(dp(7));themeStrip.addView(card,params);
        }
        controls=new LinearLayout(context);controls.setOrientation(LinearLayout.HORIZONTAL);controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams c=new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(54));c.topMargin=dp(6);panel.addView(controls,c);
        LinearLayout field=new LinearLayout(context);field.setGravity(Gravity.CENTER_VERTICAL);field.setPadding(dp(12),0,dp(7),0);
        controls.addView(field,new LinearLayout.LayoutParams(0,LayoutParams.MATCH_PARENT,1));
        field.setBackground(shape(0xddffffff,17,0x2236554d));
        ImageView lead=new ImageView(context);lead.setImageDrawable(new Glyph(18,0xff56716a));field.addView(lead,new LinearLayout.LayoutParams(dp(20),dp(20)));
        text=new EditText(context);text.setTextColor(GardenColors.TEXT);text.setTextSize(16);text.setSingleLine();
        text.setHint("输入网址或文字");text.setHintTextColor(0xff75817a);text.setBackgroundColor(0x00000000);
        text.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        text.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_EXTRACT_UI);text.setPadding(dp(8),0,dp(4),0);
        text.setSelectAllOnFocus(false);text.setContentDescription("输入网址或文字");
        field.addView(text,new LinearLayout.LayoutParams(0,LayoutParams.MATCH_PARENT,1));
        clear=button("×",-1,0,40);clear.setContentDescription("清除文字");clear.setVisibility(GONE);
        clear.setOnClickListener(w->text.setText(""));field.addView(clear,new LinearLayout.LayoutParams(dp(36),dp(45)));
        export=button("",14,1,16);export.setContentDescription("导出二维码");export.setOnClickListener(w->exportPanel());
        LinearLayout.LayoutParams xp=new LinearLayout.LayoutParams(dp(53),LayoutParams.MATCH_PARENT);xp.setMarginStart(dp(8));controls.addView(export,xp);
        byteCounter=new TextView(context);byteCounter.setTextColor(0xff47605a);byteCounter.setTextSize(11);byteCounter.setGravity(Gravity.END);
        byteCounter.setVisibility(GONE);panel.addView(byteCounter,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(19)));
        seasons=new LinearLayout(context);seasons.setOrientation(LinearLayout.HORIZONTAL);seasons.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(seasons,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(40)));
        String[] labels={"春","夏","秋","冬"};
        for(int i=0;i<4;i++){
            int j=i;TextView item=button(labels[i],-1,2,100);seasonButtons[i]=item;
            item.setOnClickListener(w->{season=j;tint=new int[]{0,3,1,4}[j];black=false;play();synchronize();});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(32),1);lp.setMargins(dp(2),0,dp(2),0);seasons.addView(item,lp);
        }
        palette=new LinearLayout(context);palette.setGravity(Gravity.CENTER_VERTICAL);palette.setOrientation(LinearLayout.HORIZONTAL);
        panel.addView(palette,new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,dp(44)));
        for(int i=0;i<7;i++){
            int j=i;TextView swatch=new TextView(context);swatch.setGravity(Gravity.CENTER);swatch.setContentDescription(GardenColors.TINT_TITLE[i]);
            swatch.setOnClickListener(v->{tint=j;black=false;play();synchronize();});
            colors[i]=swatch; palette.addView(swatch,new LinearLayout.LayoutParams(0,dp(43),1));
        }
        text.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int c,int z){}
            public void onTextChanged(CharSequence s,int st,int b,int c){inputValue=s.toString();enqueue();}
            public void afterTextChanged(Editable e){}
        });
        text.setOnFocusChangeListener((w,focused)->{
            clear.setVisibility(focused?VISIBLE:GONE);byteCounter.setVisibility(focused?VISIBLE:GONE);
            place();synchronize();
        });
        text.setOnEditorActionListener((w,id,event)->{
            if(id==EditorInfo.IME_ACTION_DONE){hideKeyboard();return true;}return false;
        });
        reduced=Settings.Global.getFloat(context.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1)==0;
        setOnApplyWindowInsetsListener((w,in)->{
            if(android.os.Build.VERSION.SDK_INT>=30){
                android.graphics.Insets p=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                insetL=p.left;insetT=p.top;insetR=p.right;insetB=p.bottom;
                android.graphics.Insets ime=in.getInsets(WindowInsets.Type.ime());
                if(in.isVisible(WindowInsets.Type.ime()))insetB=Math.max(insetB,ime.bottom);
            }else{insetL=in.getSystemWindowInsetLeft();insetR=in.getSystemWindowInsetRight();insetT=in.getSystemWindowInsetTop();insetB=in.getSystemWindowInsetBottom();}
            post(this::place);return in;
        });
        text.setText("见字如面 · 四季常青");
        synchronize();
    }
    public void setText(String value){text.setText(value);}
    public void setTitle(String title){if(title!=null&&!title.isEmpty())heading.setText(title);}
    /** Share mode hides free-text input and turns the primary bar into a clean save/share action. */
    public void setShareMode(boolean share){
        shareMode=share;
        if(controls!=null && controls.getChildCount()>=2){
            controls.getChildAt(0).setVisibility(share?GONE:VISIBLE);
            LinearLayout.LayoutParams xp=(LinearLayout.LayoutParams)export.getLayoutParams();
            if(share){
                xp.width=0;xp.weight=1f;xp.setMarginStart(0);
                export.setText("保存 / 分享二维码");
                export.setTextSize(15f);
            }else{
                xp.width=dp(53);xp.weight=0f;xp.setMarginStart(dp(8));
                export.setText("");
                export.setTextSize(14f);
            }
            export.setLayoutParams(xp);
            byteCounter.setVisibility(GONE);
        }
        place();
        synchronize();
    }
    /** Parks the pre-warmed 3D surface invisibly in 2D QR phase behind the thermal printer. */
    public void preparePrintHandoff(){
        target=true;
        render.prepareHidden2D();
        if(scene!=null && !force2D){
            scene.queueEvent(render::prepareHidden2D);
            scene.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
            scene.requestRender();
        }
        synchronize();
    }
    /** Fades the pre-warmed 2D QR in directly on GPU, then blooms seamlessly into the 3D scene. */
    public void triggerRevealFromPrint(){
        if(closed)return;
        if(scene!=null && !force2D){
            scene.queueEvent(render::startReveal3D);
            scene.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
            scene.requestRender();
        }
        ui.postDelayed(()->{
            if(closed)return;
            target=false;
            synchronize();
        },140L);
    }
    public void addHeaderAction(View v,int wDp,int hDp){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(wDp>0?dp(wDp):LayoutParams.WRAP_CONTENT,dp(hDp));
        lp.setMarginStart(dp(6));
        header.addView(v,lp);
    }
    public void selectTheme(int n){select(n,false);}
    public String getText(){return inputValue;}
    public void setExportListener(ExportListener out){listener=out;}
    public void resume(){if(scene!=null&&!force2D)scene.onResume();}
    public void pause(){if(scene!=null&&!force2D)scene.onPause();}
    public void dispose(){closed=true;ui.removeCallbacksAndMessages(null);worker.shutdownNow();if(tone!=null)tone.release();}

    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private int accent(){return GardenColors.rgb(GardenColors.INK[tint]);}
    private boolean landscape(){return getWidth()-insetL-insetR>(getHeight()-insetT-insetB)*1.28f && getWidth()>=dp(520);}
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){super.onSizeChanged(w,h,ow,oh);post(this::place);}
    private void frame(View v,int x,int y,int w,int h){
        FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)v.getLayoutParams();
        if(p!=null&&p.leftMargin==x&&p.topMargin==y&&p.width==w&&p.height==h)return;
        p=new FrameLayout.LayoutParams(Math.max(1,w),Math.max(1,h));p.leftMargin=x;p.topMargin=y;v.setLayoutParams(p);
    }
    private void place(){
        if(controls==null || getWidth()==0 || getHeight()==0)return;
        int l=insetL+dp(20), t=insetT+dp(8), w=getWidth()-l-insetR-dp(20), h=getHeight()-t-insetB-dp(8);
        if(w<dp(160)||h<dp(150))return;
        if(landscape()){
            int right=Math.min(dp(410),(int)(w*.47)),gap=dp(13),left=w-right-gap;
            frame(header,l+left+gap,t,right,dp(48));frame(panelScroll,l+left+gap,t+dp(55),right,h-dp(55));
            int side=Math.min(left,h);frame(canvas,l+(left-side)/2,t+(h-side)/2,side,side);
        }else{
            int ph=dp(room==12?263:223)+(text.hasFocus()?dp(19):0);
            int available=h-dp(52);
            ph=Math.min(ph,Math.max(dp(155), (int)(available*.67)));
            frame(header,l,t,w,dp(48));frame(panelScroll,l,t+h-ph,w,ph);
            int free=Math.max(1,h-ph-dp(49));int side=Math.min(w,free);
            frame(canvas,l+(w-side)/2,t+dp(49)+(free-side)/2,side,side);
        }
    }
    private TextView button(String label,int icon,int mode,int radius){
        TextView b=new TextView(getContext());b.setText(label);b.setTextSize(14);b.setGravity(ACTION);b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setPadding(dp(9),0,dp(9),0);
        b.setTextColor(mode==1?0xffffffff:GardenColors.TEXT);
        if(mode!=0)b.setBackground(surface(mode==1?0xff235887:0xcfffffff,radius,0x170a281f));
        if(icon>=0)icon(b,icon,mode==1?0xffffffff:GardenColors.TEXT,20,0);
        b.setFocusable(true);return b;
    }
    private void icon(TextView view,int n,int color,int size,int where){
        Glyph d=new Glyph(n,color);d.setBounds(0,0,dp(size),dp(size));
        if(where==1)view.setCompoundDrawables(null,d,null,null);
        else{view.setCompoundDrawables(d,null,null,null);view.setCompoundDrawablePadding(view.length()>0?dp(6):0);}
    }
    private GradientDrawable shape(int fill,int r,int line){
        int a=(fill>>>24)&0xff;
        int top=a>180&&fill!=0xffffffff?((Math.min(255,a+14)<<24)|(fill&0xffffff)):fill;
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,fill});
        bg.setCornerRadius(dp(r));
        if(line!=0)bg.setStroke(dp(1),line);
        else if(a>140)bg.setStroke(dp(1),0x48ffffff);
        return bg;
    }
    private Drawable surface(int fill,int r,int line){return new RippleDrawable(ColorStateList.valueOf(0x2118352f),shape(fill,r,line),null);}
    private void bounce(View v){
        v.animate().cancel();v.setScaleX(0.94f);v.setScaleY(0.94f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(new android.view.animation.PathInterpolator(0.22f,1f,0.36f,1f)).start();
    }
    private void select(int n,boolean audible){if(n<0||n>=13)return;room=n;tint=GardenColors.ACCENT[n];black=false;yaw=0;place();if(audible){play();bounce(cards[n]);}
        synchronize();scroll.post(()->scroll.smoothScrollTo(Math.max(0,cards[n].getLeft()-(scroll.getWidth()-cards[n].getWidth())/2),0));}
    private boolean touch(View view,MotionEvent ev){
        switch(ev.getActionMasked()){
            case MotionEvent.ACTION_DOWN: startX=ev.getX();startYaw=yaw;dragging=false;view.getParent().requestDisallowInterceptTouchEvent(true);return true;
            case MotionEvent.ACTION_MOVE:
                float d=ev.getX()-startX;
                if(Math.abs(d)>dp(10))dragging=true;
                if(dragging&&!target&&!force2D){
                    yaw=(startYaw+d/Math.max(1,canvas.getWidth())*3.5f)%6.2831855f;updateRenderer();
                }return true;
            case MotionEvent.ACTION_UP:
                if(!dragging){view.performClick();}view.getParent().requestDisallowInterceptTouchEvent(false);return true;
            case MotionEvent.ACTION_CANCEL:view.getParent().requestDisallowInterceptTouchEvent(false);return true;
            default:return true;
        }
    }
    private void turn(){if(symbol==null||waiting||force2D)return;hideKeyboard();target=!target;play();synchronize();}
    private void hideKeyboard(){
        InputMethodManager im=(InputMethodManager)getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if(im!=null)im.hideSoftInputFromWindow(text.getWindowToken(),0);text.clearFocus();requestFocus();
    }
    private void play(){
        if(!sound)return;try{if(tone==null)tone=new ToneGenerator(AudioManager.STREAM_MUSIC,32);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP,65);}catch(RuntimeException ignored){}
    }
    private void enqueue(){
        waiting=true;final int n=++composition;
        if(pending!=null)ui.removeCallbacks(pending);
        final String value=inputValue;final GardenSymbol.Strength ecc=strength;
        pending=()->{
            if(closed)return;
            worker.submit(()->{
                GardenSymbol made=null;String error=null;
                try{made=new GardenSymbol(value,ecc);}catch(IllegalArgumentException e){error=e.getMessage();}
                catch(RuntimeException e){error="此内容暂时无法编码";}
                final GardenSymbol code=made;final String msg=error;
                ui.post(()->{if(closed||composition!=n)return;symbol=code;waiting=false;
                    issue=value.trim().isEmpty()?null:msg;if(code==null)target=false;synchronize();});
            });
        };
        ui.postDelayed(pending,135);synchronize();
    }
    private void synchronize(){
        if(controls==null || text==null)return;
        int ac=accent();
        if(paper.sceneRoom!=room||paper.sceneTint!=tint){paper.sceneRoom=room;paper.sceneTint=tint;paper.update();}
        heading.setCompoundDrawablePadding(dp(8));icon(heading,room,ac,29,0);
        soundButton.setContentDescription(sound?"关闭声音":"打开声音");icon(soundButton,sound?15:16,GardenColors.TEXT,21,0);
        settings.setText(strength.name());settings.setBackground(surface(0xcfffffff,100,0x0d31544b));icon(settings,17,GardenColors.TEXT,17,0);
        String id=issue!=null?issue+"  ·  "+(strength!=GardenSymbol.Strength.L&&inputValue.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=2953?"切换 L":""):
            (force2D?"二维码":target?"回到场景":"查看二维码")+(symbol!=null?"  ·  V"+symbol.version:"");
        flip.setText(id);flip.setEnabled(!waiting&&(symbol!=null||(issue!=null&&strength!=GardenSymbol.Strength.L)));
        flip.setTextColor(issue!=null?ac:GardenColors.TEXT);icon(flip,target?room:13,issue!=null?ac:GardenColors.TEXT,18,0);
        flip.setBackground(surface(0xccffffff,100,0x1736554d));
        export.setEnabled(symbol!=null&&!waiting);export.setBackground(surface(export.isEnabled()?ac:0xffb6b7b2,16,0));icon(export,14,0xffffffff,23,0);
        export.setGravity(Gravity.CENTER);export.setPadding(dp(15),0,dp(15),0);
        byteCounter.setText(inputValue.getBytes(java.nio.charset.StandardCharsets.UTF_8).length+" / "+strength.limit+" B");
        for(int i=0;i<13;i++){
            boolean selected=i==room;
            TextView item=cards[i];item.setSelected(selected);int color=selected?ac:0xff415d57;
            item.setTextColor(color);item.setPadding(0,dp(6),0,dp(3));icon(item,i,color,17,1);
            item.setBackground(surface(selected?0xdf000000|GardenColors.AMBIENT[i]:0xaaffffff,13,selected?(0x55000000|GardenColors.INK[tint]):0x1135544d));
        }
        seasons.setVisibility(room==12?VISIBLE:GONE);
        for(int i=0;i<4;i++)seasonButtons[i].setBackground(surface(i==season?0xf3ffffff:0x30ffffff,100,i==season?0x2236554d:0));
        for(int i=0;i<7;i++){colors[i].setSelected(i==tint&&!black);colors[i].setBackground(new Swatch(i==tint&&!black, GardenColors.rgb(GardenColors.SWATCH[i]),ac));}
        if(scene!=null && !force2D)scene.setAlpha(1);
        if(force2D){if(symbol!=null){fallbackImage.setImageBitmap(bitmap(symbol,black?6:tint));fallbackImage.setVisibility(VISIBLE);}else fallbackImage.setVisibility(GONE);}
        canvas.setContentDescription(target||force2D?"二维码":GardenColors.TITLE[room]+"，向两侧拖动可转动，点击查看二维码");
        updateRenderer();
    }
    private void updateRenderer(){
        if(scene==null || force2D ||closed)return;
        final int change=++rev;GardenSymbol img=symbol==null?placeholder:symbol;
        final int r=room,s=season,c=tint,ink=black?6:tint;final float y=yaw,p=qaPhase,ay=qaYaw;
        final boolean tr=target&&symbol!=null,lv=reduced,perform=bench;
        scene.queueEvent(()->render.update(img,r,s,c,ink,tr,y,lv,change,p,ay,perform));
        scene.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);scene.requestRender();
    }
    private void settings(){
        hideKeyboard();
        final LinearLayout col=new LinearLayout(getContext());col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(19),dp(4),dp(19),dp(10));
        final RadioGroup levels=new RadioGroup(getContext());levels.setOrientation(RadioGroup.VERTICAL);
        for(GardenSymbol.Strength e:GardenSymbol.Strength.values()){
            RadioButton b=new RadioButton(getContext());b.setId(View.generateViewId());b.setText(e.name()+"   ·   "+e.percent+"%");
            b.setMinHeight(dp(44)); b.setChecked(e==strength); b.setOnClickListener(v->{strength=e;enqueue();});levels.addView(b);
        }
        col.addView(levels);Switch sw=new Switch(getContext());sw.setText("纯黑白");sw.setChecked(black);sw.setMinHeight(dp(44));
        sw.setOnCheckedChangeListener((v,on)->{black=on;synchronize();});col.addView(sw);
        new AlertDialog.Builder(getContext()).setTitle("纠错与码色").setView(col).setPositiveButton("完成",null).show();
    }
    private Bitmap bitmap(GardenSymbol code,int ink){return Bitmap.createBitmap(code.colors(ink),code.side,code.side,Bitmap.Config.ARGB_8888);}
    private void exportPanel(){
        hideKeyboard();final GardenSymbol use=symbol;if(use==null||waiting)return;final int palette=black?6:tint;
        ImageView im=new ImageView(getContext());im.setImageBitmap(bitmap(use,palette));
        if(im.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)((android.graphics.drawable.BitmapDrawable)im.getDrawable()).setFilterBitmap(false);
        im.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout holder=new FrameLayout(getContext());FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(201),dp(201),Gravity.CENTER);
        holder.addView(im,lp);holder.setMinimumHeight(dp(222));
        new AlertDialog.Builder(getContext()).setTitle("PNG  ·  "+use.exportEdge+" × "+use.exportEdge).setView(holder)
            .setPositiveButton("保存文件",(dialog,which)->export(use,palette,false))
            .setNegativeButton("分享",(dialog,which)->export(use,palette,true)).setNeutralButton("关闭",null).show();
    }
    private void export(GardenSymbol source,int palette,boolean share){
        worker.submit(()->{try{byte[] bytes=source.png(palette);
            ui.post(()->{if(!closed&&listener!=null)listener.onPNG(bytes,source.exportEdge,share);});
        }catch(Exception e){ui.post(()->{if(!closed)Toast.makeText(getContext(),"无法导出",Toast.LENGTH_SHORT).show();});}});
    }
    void configureQA(android.content.Intent args){
        if(true)return;
        if(args.getBooleanExtra("dense",false)){
            StringBuilder str=new StringBuilder(2953);for(int i=0;i<2953;i++)str.append((char)(33+(i*17+i/7)%93));
            if(strength!=GardenSymbol.Strength.L||!inputValue.contentEquals(str)){strength=GardenSymbol.Strength.L;text.setText(str);}
        }else if(args.hasExtra("text")&&!inputValue.equals(args.getStringExtra("text"))){strength=GardenSymbol.Strength.M;text.setText(args.getStringExtra("text"));}
        qaPhase=args.getFloatExtra("phase",Float.NaN);qaYaw=args.getFloatExtra("yaw",Float.NaN);
        bench=args.getBooleanExtra("bench",false);select(args.getIntExtra("theme",0),false);
        if(args.getBooleanExtra("animate",false))ui.postDelayed(new Runnable(){
            int polls=0;public void run(){if(closed)return;if(symbol==null&&polls++<20){ui.postDelayed(this,100);return;}if(symbol!=null){
                turn();ui.postDelayed(()->{if(target&&!closed)turn();},2150);}
            }
        },900);
        if(args.getBooleanExtra("export",false))ui.postDelayed(()->{
            if(symbol!=null)worker.submit(()->{
                try(FileOutputStream f=new FileOutputStream(new File(getContext().getCacheDir(),"qa.png"))){f.write(symbol.png(black?6:tint));}
                catch(Exception e){android.util.Log.e("QRGardenQA","PNG",e);}
            });
        },1200);
    }

    private final class Backdrop extends View {
        final Paint brush=new Paint();int sceneRoom=-1,sceneTint=-1;
        Backdrop(Context c){super(c);}
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){update();}
        void update(){
            if(getWidth()==0 || getHeight()==0 || sceneRoom<0)return;
            int haze=sceneRoom==12?GardenColors.LIGHT[sceneTint]:GardenColors.AMBIENT[sceneRoom];
            brush.setShader(new RadialGradient(getWidth()*.60f,getHeight()*.36f,getWidth()*.74f,
                new int[]{0xb8000000|haze,0x00000000|haze},null,Shader.TileMode.CLAMP));invalidate();
        }
        @Override protected void onDraw(Canvas c){c.drawColor(GardenColors.PAPER);c.drawRect(0,0,getWidth(),getHeight(),brush);}
    }
    private final class Swatch extends Drawable {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);boolean selected;int fill,ac;
        Swatch(boolean s,int c,int a){selected=s;fill=c;ac=a;}
        public void draw(Canvas c){
            Rect r=getBounds();float x=r.exactCenterX(),y=r.exactCenterY(),rad=Math.min(dp(12),(r.width()-dp(7))/2f);
            if(rad<1)return;
            p.setColor(fill);p.setStyle(Paint.Style.FILL);c.drawCircle(x,y,rad,p);
            p.setColor(0x39ffffff);c.drawCircle(x-rad*.33f,y-rad*.35f,rad*.36f,p);
            if(selected){p.setColor(ac);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(1.6f));c.drawCircle(x,y,rad+dp(3),p);}
        }
        public void setAlpha(int a){p.setAlpha(a);}public void setColorFilter(ColorFilter cf){p.setColorFilter(cf);}
        public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private static final class SceneSurface extends GLSurfaceView {
        SceneSurface(Context c){
            super(c);setEGLContextClientVersion(3);setEGLConfigChooser((egl,display)->{
                for(int samples:new int[]{4,2,0}){
                    int[] spec={0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3025,16,
                        0x3040,0x0040,0x3032,samples==0?0:1,0x3031,samples,0x3038};
                    javax.microedition.khronos.egl.EGLConfig[] got=new javax.microedition.khronos.egl.EGLConfig[1];int[] n={0};
                    if(egl.eglChooseConfig(display,spec,got,1,n)&&n[0]>0)return got[0];
                }
                throw new IllegalStateException("No RGBA OpenGL ES 3 surface");
            });
            setPreserveEGLContextOnPause(true);getHolder().setFormat(PixelFormat.TRANSLUCENT);setZOrderOnTop(true);setFocusable(false);
        }
    }
}

