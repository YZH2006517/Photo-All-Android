package studio.photoall.letter;

import android.graphics.*;
import android.text.*;
import android.util.LruCache;
import org.json.*;
import java.text.BreakIterator;
import java.util.*;
import static studio.photoall.letter.Data.*;

final class Renderer {
    final FontBank fonts;
    final LruCache<String,Plan> plans=new LruCache<>(100);
    Renderer(FontBank fonts){this.fonts=fonts;}
    static final class Plan{
        final TextPaint paint;final ArrayList<String> lines;final ArrayList<Float> widths;final float bodyW,bodyH,panelW,panelH,step,rise,arc;final boolean vertical;
        Plan(TextPaint p,ArrayList<String> lines,ArrayList<Float> widths,float bw,float bh,float boxW,float boxH,float step,boolean vertical,float arc,float rise){
            paint=p;this.lines=lines;this.widths=widths;bodyW=bw;bodyH=bh;panelW=boxW;panelH=boxH;this.step=step;this.vertical=vertical;this.arc=arc;this.rise=rise;
        }
    }
    static final class Stack{
        final Bitmap bitmap;
        final JSONArray layers;
        Stack(Bitmap bitmap,JSONArray layers){this.bitmap=bitmap;this.layers=layers;}
    }
    static ArrayList<String> graphemes(String s){
        if(android.os.Build.VERSION.SDK_INT>=24){
            android.icu.text.BreakIterator b=android.icu.text.BreakIterator.getCharacterInstance(); b.setText(s);
            ArrayList<String> chars=new ArrayList<>();int start=b.first();for(int e=b.next();e!=android.icu.text.BreakIterator.DONE;start=e,e=b.next())chars.add(s.substring(start,e));return chars;
        }
        return new ArrayList<>(Arrays.asList(s.split("")));
    }
    Plan plan(JSONObject layer,float w,float h){
        JSONObject s=obj(layer,"style");
        String key=layer.optString("text")+"|"+s+"|"+Math.round(w*20)+"|"+Math.round(h*20)+"|"+f(layer,"width",.92f);
        Plan p=plans.get(key);if(p!=null)return p;
        String display=layer.optString("text");String c=s.optString("letterCase","");
        if(c.equals("uppercase"))display=display.toUpperCase(Locale.ROOT);
        if(c.equals("lowercase"))display=display.toLowerCase(Locale.ROOT);
        if(c.equals("title")){
          BreakIterator b=BreakIterator.getWordInstance(Locale.ROOT);b.setText(display);StringBuilder out=new StringBuilder();int i=b.first();
          for(int j=b.next();j!=BreakIterator.DONE;i=j,j=b.next()){String a=display.substring(i,j);if(!a.isEmpty())out.append(a.substring(0,a.offsetByCodePoints(0,1)).toUpperCase(Locale.ROOT)).append(a.substring(a.offsetByCodePoints(0,1)));}display=out.toString();
        }
        TextPaint tp=new TextPaint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG|Paint.DITHER_FLAG|Paint.DEV_KERN_TEXT_FLAG);
        tp.setTypeface(fonts.face(s));tp.setTextLocale(Locale.SIMPLIFIED_CHINESE);
        float size=Math.max(1,Math.min(w,h)*cap(f(s,"size",95),8,600)/1000);
        tp.setTextSize(size);tp.setTextScaleX(cap(f(s,"stretch",1),.4f,2));tp.setTextSkewX(-cap(f(s,"slant",0),-.5f,.5f));
        if(android.os.Build.VERSION.SDK_INT>=36)tp.setLetterSpacing(cap(f(s,"tracking",0),-.15f,1));
        float step=size*(1+cap(f(s,"lineSpacing",.08f),-.3f,1.8f));
        boolean vertical=s.optString("flow").equals("vertical");float arc=s.optString("flow").equals("arc")?cap(f(s,"arc",0),-307,307):0;
        ArrayList<String> lines=new ArrayList<>();ArrayList<Float> widths=new ArrayList<>();float bw=size*.22f, bh=size*.9f,rise=0;
        if(vertical){
            int rows=Math.max(1,(int)(h*cap(f(layer,"width",.92f),.08f,1)/step));
            ArrayList<String> glyphs=graphemes(display.replace("\n"," "));
            for(String g:glyphs){lines.add(g); widths.add(tp.measureText(g));}
            int columns=Math.max(1,(lines.size()+rows-1)/rows);
            bw=size+(columns-1)*step; bh=Math.max(1,Math.min(rows,lines.size()))*step;
        }else{
            int width=Math.max(1,(int)(w*cap(f(layer,"width",.92f),.08f,1)));
            StaticLayout layout=StaticLayout.Builder.obtain(display,0,display.length(),tp,width).setIncludePad(false)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR).setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE).setMaxLines(64).build();
            for(int i=0;i<layout.getLineCount();i++){
                String line=display.substring(layout.getLineStart(i),layout.getLineEnd(i)).stripTrailing();lines.add(line);
                float advance=tp.measureText(line); widths.add(advance);bw=Math.max(bw,advance);
            }
            if(arc!=0){double theta=Math.toRadians(Math.abs(arc));float r=Math.max(size*.62f,(float)(bw/theta));rise=(float)(r*(1-Math.cos(theta/2)));} 
            bh=Math.max(1,lines.size())*step+rise; 
        }
        boolean panel=f(s,"backgroundOpacity",0)>0||!s.optString("decoration","none").equals("none");
        float padX=(f(s,"stroke",0)+(panel?Math.max(.10f,f(s,"paddingX",.22f)):0))*size;
        float padY=(f(s,"stroke",0)+(panel?Math.max(.075f,f(s,"paddingY",.1f)):0))*size;
        p=new Plan(tp,lines,widths,bw,bh,bw+2*padX,bh+2*padY,step,vertical,arc,rise);plans.put(key,p);return p;
    }
    RectF bounds(JSONObject l,float w,float h){Plan p=plan(l,w,h);return new RectF(-p.panelW/2,-p.panelH/2,p.panelW/2,p.panelH/2);}
    RectF rotated(JSONObject l,float w,float h){RectF q=bounds(l,w,h);Matrix m=new Matrix();m.setRotate(f(l,"rotation",0));m.mapRect(q);return q;}
    RectF ruler(JSONObject l){boolean v=obj(l,"style").optString("flow").equals("vertical");return bounds(l,v?1000:4000,v?4000:1000);}
    private static int alpha(int argb,float a){return((int)(255*cap(a,0,1))<<24)|(argb&0xffffff);}
    private static BlendMode blend(String s){return switch(s){case "multiply"->BlendMode.MULTIPLY;case "screen"->BlendMode.SCREEN;case "overlay"->BlendMode.OVERLAY;case "softLight"->BlendMode.SOFT_LIGHT;case "difference"->BlendMode.DIFFERENCE;default->BlendMode.SRC_OVER;};}
    static void photo(Canvas c,Bitmap image,RectF target,boolean cover){
        if(image==null)return;
        RectF r=target;
        if(cover){float s=Math.max(target.width()/image.getWidth(),target.height()/image.getHeight());
        float w=image.getWidth()*s,h=image.getHeight()*s;r=new RectF(target.centerX()-w/2,target.centerY()-h/2,target.centerX()+w/2,target.centerY()+h/2);}
        Paint p=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);c.drawBitmap(image,null,r,p);
    }
    void render(Canvas c,Bitmap image,JSONArray layers,float w,float h,boolean fitted,boolean dim,boolean specimen){
        int state=c.save();try{
            c.clipRect(0,0,w,h);if(image!=null)photo(c,image,new RectF(0,0,w,h),fitted);
            if(dim)c.drawColor(0x60000000);
            if(layers!=null)for(int i=0;i<layers.length();i++){JSONObject l=layers.optJSONObject(i);if(l!=null)paint(c,l,w,h,specimen);}
        }finally{c.restoreToCount(state);}
    }
    void paint(Canvas c,JSONObject layer,float w,float h,boolean specimen){
        if(layer.optBoolean("hidden")||layer.optString("text").isEmpty()||f(layer,"opacity",1)<=0)return;
        JSONObject s=obj(layer,"style");Plan q=plan(layer,w,h);
        int state=c.save();try{
            c.translate(f(layer,"x",.5f)*w,f(layer,"y",.5f)*h);c.rotate(f(layer,"rotation",0));
            if(specimen){float z=cap(Math.min(w*.78f/q.panelW,h*(q.vertical?.72f:.56f)/q.panelH),.55f,3.2f);c.scale(z,z);}
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            float op=f(layer,"opacity",1);BlendMode mode=blend(layer.optString("blend"));
            int isolated=-1;if(op<.999f||mode!=BlendMode.SRC_OVER){
                 p.setAlpha(Math.round(255*cap(op,0,1)));p.setBlendMode(mode);
                 float pad=2*q.paint.getTextSize();isolated=c.saveLayer(-q.panelW/2-pad,-q.panelH/2-pad,q.panelW/2+pad,q.panelH/2+pad,p);
                 p.setBlendMode(BlendMode.SRC_OVER);p.setAlpha(255);
            }
            RectF box=new RectF(-q.panelW/2,-q.panelH/2,q.panelW/2,q.panelH/2); float z=q.paint.getTextSize();
            float bg=f(s,"backgroundOpacity",0);
            if(bg>0){p.setColor(alpha(rgb(s,"background",0),bg));float r=z*f(s,"radius",.1f);c.drawRoundRect(box,r,r,p);}
            TextPaint t=new TextPaint(q.paint);
            float depth=z*f(s,"depth",0), shadow=f(s,"shadowOpacity",0);
            if(depth>.1f){t.setColor(rgb(s,"depthColor",0x222222));int n=Math.min(14,Math.max(3,(int)depth));for(int i=n;i>=1;i--){float off=depth*i/n;mark(c,q,t,s,off,off);}}
            if(shadow>0){int rgba=alpha(rgb(s,"shadowColor",0),shadow);t.setColor(rgba);
               t.setShadowLayer(Math.max(.4f,z*f(s,"shadowBlur",.10f)),0,0,rgba);mark(c,q,t,s,z*f(s,"shadowX",0),z*f(s,"shadowY",.05f));t.clearShadowLayer();}
            float stroke=z*f(s,"stroke",0);
            if(stroke>.02f){t.setStyle(Paint.Style.STROKE);t.setStrokeJoin(Paint.Join.ROUND);t.setStrokeWidth(stroke*2);t.setColor(rgb(s,"strokeColor",0x111111));mark(c,q,t,s,0,0);}
            float fill=f(s,"fillOpacity",1);
            if(fill>0){t.setStyle(Paint.Style.FILL);int a=alpha(rgb(s,"color",0xffffff),fill);t.setColor(a);
                 if(s.has("gradient")&&!s.isNull("gradient")){
                    double theta=Math.toRadians(f(s,"gradientAngle",90));float dx=(float)Math.cos(theta)*q.bodyW/2,dy=(float)Math.sin(theta)*q.bodyH/2;
                    if(dx!=0||dy!=0)t.setShader(new LinearGradient(-dx,-dy,dx,dy,a,alpha(rgb(s,"gradient",0xffffff),fill),Shader.TileMode.CLAMP));
                 }
                 mark(c,q,t,s,0,0); t.setShader(null);
            }
            rules(c,s,box,p,z);
            if(isolated!=-1)c.restoreToCount(isolated);
        }finally{c.restoreToCount(state);}
    }
    private void mark(Canvas c,Plan q,TextPaint t,JSONObject s,float ox,float oy){
        Paint.FontMetrics fm=t.getFontMetrics();float middle=-(fm.ascent+fm.descent)/2;
        if(q.vertical){
          int rows=Math.max(1,Math.round(q.bodyH/q.step));
          for(int j=0;j<q.lines.size();j++){String g=q.lines.get(j);float x=q.bodyW/2-t.getTextSize()/2-j/rows*q.step-q.widths.get(j)/2;
          c.drawText(g,x+ox,-q.bodyH/2+q.step*(j%rows+.5f)+middle+oy,t);}return;
        }
        String align=s.optString("alignment","center");
        for(int i=0;i<q.lines.size();i++){
            String line=q.lines.get(i);if(line.isEmpty())continue;
            float advance=q.widths.get(i);float x=switch(align){case "left"->-q.bodyW/2;case "right"->q.bodyW/2-advance;default->-advance/2;};
            float y=(i-(q.lines.size()-1)/2f)*q.step+middle+oy;
            if(Math.abs(q.arc)<.001){c.drawText(line,x+ox,y,t);continue;}
            double rad=Math.toRadians(Math.abs(q.arc));float radius=Math.max(t.getTextSize()*.62f,(float)(advance/rad));
            float cx=ox+x+advance/2,cy=y+(q.arc>0?radius-q.rise/2:-radius+q.rise/2); RectF r=new RectF(cx-radius,cy-radius,cx+radius,cy+radius);
            Path path=new Path();float spread=(float)Math.toDegrees(advance/radius);
            path.arcTo(r,q.arc>0?270-spread/2:90+spread/2,q.arc>0?spread:-spread,true);
            c.drawTextOnPath(line,path,0,0,t);
        }
    }
    private static void rules(Canvas c,JSONObject s,RectF box,Paint p,float size){
        p.setColor(rgb(s,"accent",0xffffff));p.setStrokeWidth(Math.max(.6f,size*.035f));p.setStyle(Paint.Style.STROKE);
        switch(s.optString("decoration","none")){
          case "underline" -> c.drawLine(box.left,box.bottom,box.right,box.bottom,p);
          case "doubleLine" -> {c.drawLine(box.left,box.bottom,box.right,box.bottom,p);c.drawLine(box.left,box.bottom-size*.11f,box.right,box.bottom-size*.11f,p);}
          case "frame" -> c.drawRoundRect(box,size*.08f,size*.08f,p);
          case "brackets" -> {float d=size*.19f;for(int sign:new int[]{-1,1}){float x=sign*box.width()/2;c.drawLine(x,box.top,x,box.bottom,p);
             c.drawLine(x,box.top,x-sign*d,box.top,p);c.drawLine(x,box.bottom,x-sign*d,box.bottom,p);}}
          case "strike" -> c.drawLine(box.left,box.centerY(),box.right,box.centerY(),p);
          case "sideBar" -> {p.setStrokeWidth(Math.max(1,size*.10f));c.drawLine(box.left,box.top,box.left,box.bottom,p);}
        }
    }
}
