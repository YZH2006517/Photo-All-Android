package xyz.photoall.qrgarden;

import android.content.res.AssetManager;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;
import static android.opengl.GLES30.*;

final class GardenRenderer implements GLSurfaceView.Renderer {
    interface Pipe {void error(); void freeze(int revision); void trace(int stage,float phase,long ns);}
    private final Pipe host;
    private final AssetManager assets;
    final LinkedHashMap<Integer,Mesh> meshes=new LinkedHashMap<>(5,.75f,true);
    private Program body,relief;
    private int columnsVAO,columnVBO,codeTexture,columnCount,width=1,height=1;
    private boolean broken;
    private int room,season,tint=4,drawTint=4,revision;
    private float spin,lastT,time,progress,velocity,age=1,revealAlpha=1f;
    private final float[] hi=new float[3],lo=new float[3],camera=new float[4];
    private boolean target,limited,ready,revealWaiting,revealFading;
    private long tickNs;
    private GardenSymbol model,columnModel,pixelModel;
    private int pixelTint=-1,settled;
    float debugPhase=Float.NaN,debugYaw=Float.NaN;
    boolean debugBenchmark=false;
    private long benchStart;
    private final float[] bench=new float[120];private int benchCount=0;private int stage=-1;
    private final int[] scratch=new int[1];

    GardenRenderer(AssetManager as,Pipe host,GardenSymbol placeholder){
        this.assets=as;this.host=host;this.model=placeholder;
        setColor(hi,GardenColors.LIGHT[tint]);setColor(lo,GardenColors.DEEP[tint]);
    }
    void prepareHidden2D(){
        progress=1f;target=true;velocity=0f;age=0f;
        revealAlpha=0f;revealWaiting=true;revealFading=false;settled=0;
    }
    void startReveal3D(){
        revealWaiting=false;revealFading=true;age=0f;settled=0;
    }
    void update(GardenSymbol symbol,int room,int season,int tint,int ink,boolean target,float yaw,
                boolean reduced,int rev,float phase,float qaYaw,boolean perf){
        if(this.room!=room){age=0;benchCount=0;benchStart=0;}
        if(this.target!=target){stage=-1;}
        this.model=symbol;this.room=room;this.season=season;this.tint=tint;this.drawTint=ink;this.target=target;
        this.spin=yaw;this.limited=reduced;this.revision=rev;this.debugPhase=phase;this.debugYaw=qaYaw;
        this.debugBenchmark=perf;settled=0;
    }
    @Override public void onSurfaceCreated(GL10 ignored,EGLConfig cfg){
        try{
            meshes.clear();pixelModel=null;columnModel=null;broken=false;ready=false;tickNs=0;
            glClearColor(0f,0f,0f,0f);glEnable(GL_DEPTH_TEST);glDepthFunc(GL_LEQUAL);
            glEnable(GL_BLEND);glBlendFuncSeparate(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA);
            String fragment=new String(read(assets,"tree.frag"),StandardCharsets.UTF_8);
            body=new Program(new String(read(assets,"tree.vert"),StandardCharsets.UTF_8),fragment);
            relief=new Program(new String(read(assets,"relief.vert"),StandardCharsets.UTF_8),fragment);
            codeTexture=name(0);columnVBO=name(1);columnsVAO=name(2);
            glBindVertexArray(columnsVAO);
            glBindBuffer(GL_ARRAY_BUFFER,columnVBO);
            glEnableVertexAttribArray(4);glVertexAttribIPointer(4,1,GL_UNSIGNED_INT,4,0);glVertexAttribDivisor(4,1);
            glBindVertexArray(0);
            if(false) Log.i("QRGardenQA","GPU "+glGetString(GL_RENDERER)+" "+glGetString(GL_VERSION));
            ready=true;
        }catch(Exception e){fail(e);}
    }
    @Override public void onSurfaceChanged(GL10 ignored,int w,int h){width=w;height=h;glViewport(0,0,w,h);}
    private void fail(Exception e){Log.e("QRGarden","OpenGL fallback",e);broken=true;host.error();}
    @Override public void onDrawFrame(GL10 ignored){
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        if(broken||!ready||model==null)return;
        try {
            long now=System.nanoTime();float elapsed=tickNs==0?1f/60:Math.min((now-tickNs)/1e9f,.08f);tickNs=now;
            time+=elapsed;age=Math.min(age+elapsed,3);
            if(revealWaiting){
                revealAlpha=0f;progress=1f;velocity=0f;
            }else{
                if(revealFading){
                    revealAlpha=Math.min(1f,revealAlpha+elapsed/0.32f);
                    if(revealAlpha>=1f)revealFading=false;
                }
                if(limited){progress=target?1:0;velocity=0;}
                else{
                    float speed=target?1/1.27f:-1/.78f;
                    velocity+=(speed-velocity)*(1-(float)Math.exp(-34*elapsed));
                    progress=Math.max(0,Math.min(1,progress+elapsed*velocity));
                    if((target&&progress==1)||(!target&&progress==0))velocity=0;
                }
            }
            float phase=pacing(progress);
            float t=limited?0:time,yaw=spin,arrive=limited?1:age;
            if(false&&!Float.isNaN(debugPhase)){
                phase=debugPhase;t=1.83f;arrive=1;yaw=Float.isNaN(debugYaw)?0.19f:debugYaw;
            } else if(false&&debugBenchmark) phase=(float)Math.abs(Math.sin(time*2));
            float blend=limited||!Float.isNaN(debugPhase)?1:Math.min(1,elapsed*9);
            blend(hi,GardenColors.LIGHT[tint],blend);blend(lo,GardenColors.DEEP[tint],blend);
            Mesh m=meshes.get(room);
            if(m==null){
                m=new Mesh(read(assets,"mesh-"+room+".qgm"));meshes.put(room,m);
                if(meshes.size()>3){Map.Entry<Integer,Mesh> first=meshes.entrySet().iterator().next();
                    first.getValue().drop();meshes.remove(first.getKey());}
            }
            if(model!=pixelModel||drawTint!=pixelTint) uploadCode();
            if(model!=columnModel) uploadColumns();
            float unit=Math.max(1, (int)(Math.min(width,height)*(model.quiet>4?.96f:.91f)/model.side));
            float edge=unit*model.side;
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,codeTexture);
            glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,m.heightTexture);
            glBindVertexArray(m.vao);
            send(body,t,phase,yaw,edge,arrive);
            glDrawElements(GL_TRIANGLES,phase==1?6:m.count,m.type,phase==1?m.codeIndex*m.elem:0);
            if(phase>.15f&&phase<.962f&&columnCount>0){
                glBindVertexArray(columnsVAO);send(relief,t,phase,yaw,edge,arrive);
                glDrawArraysInstanced(GL_TRIANGLES,0,30,columnCount);
            }
            glBindVertexArray(0);
            if(false && debugBenchmark) record(elapsed,now);
            if(false && stage!=1&&phase==1){stage=1;host.trace(1,phase,now);}
            if(false && stage!=0&&phase==0){stage=0;host.trace(0,phase,now);}
            if(!revealWaiting&&!revealFading&&!debugBenchmark&&Float.isNaN(debugPhase)&&((target&&phase==1)||(limited&&!target))){
                if(++settled==3)host.freeze(revision);
            }else settled=0;
        }catch(Exception e){fail(e);}
    }
    private void send(Program p,float t,float phase,float yaw,float edge,float age){
        glUseProgram(p.id);
        glUniform4f(p.frame,t,phase,yaw,season);
        glUniform4f(p.bright,hi[0],hi[1],hi[2],0);glUniform4f(p.deep,lo[0],lo[1],lo[2],0);
        glUniform4f(p.size,width,height,edge,model.quiet);
        int c=GardenColors.GROUND[room];glUniform4f(p.room,GardenColors.c(c,16),GardenColors.c(c,8),GardenColors.c(c,0),room);
        float inv=1f-revealAlpha;
        float easedVis=revealWaiting?0f:(1f-inv*inv*inv);
        glUniform4f(p.event,age,easedVis,0,0);
    }
    private void uploadCode(){
        pixelModel=model;pixelTint=drawTint;
        int[] rgb=model.colors(drawTint);
        ByteBuffer b=ByteBuffer.allocateDirect(rgb.length*4);
        for(int c:rgb){b.put((byte)(c>>>16));b.put((byte)(c>>>8));b.put((byte)c);b.put((byte)0xff);}
        b.flip();glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,codeTexture);
        configureTexture(GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,model.side,model.side,0,GL_RGBA,GL_UNSIGNED_BYTE,b);
    }
    private void uploadColumns(){
        columnModel=model;int[] shape=model.columns();columnCount=shape.length;
        ByteBuffer b=ByteBuffer.allocateDirect(shape.length*4).order(ByteOrder.nativeOrder());
        b.asIntBuffer().put(shape);
        glBindBuffer(GL_ARRAY_BUFFER,columnVBO);glBufferData(GL_ARRAY_BUFFER,b.capacity(),b,GL_STATIC_DRAW);
    }
    private void record(float elapsed,long now){
        if(benchStart==0)benchStart=now;
        if(now-benchStart<300_000_000L||benchCount>=bench.length)return;
        bench[benchCount++]=elapsed*1000;
        if(benchCount==bench.length){
            float[] v=bench.clone();Arrays.sort(v);
            float total=0;for(float f:bench)total+=f;
            Log.i("QRGardenQA","frameStats theme="+room+" width="+width+" height="+height+" n="+bench.length+
                " avgMs="+total/bench.length+" p95Ms="+v[(int)(.95*v.length)-1]+" p99Ms="+v[(int)(.99*v.length)-1]);
        }
    }
    private int name(int kind){
        if(kind==0)glGenTextures(1,scratch,0);else if(kind==1)glGenBuffers(1,scratch,0);else glGenVertexArrays(1,scratch,0);
        return scratch[0];
    }
    private static void setColor(float[] dest,int color){for(int i=0;i<3;i++)dest[i]=GardenColors.c(color,16-i*8);}
    private static void blend(float[] q,int color,float f){for(int i=0;i<3;i++)q[i]+=(GardenColors.c(color,16-i*8)-q[i])*f;}
    private static final float[] KEYS={0,.25f,.50f,.67f,.845f,1},VALUES={0,.32f,.60f,.648f,.88f,1},SLOPES={0,1.42f,.39f,.23f,1.12f,0};
    static float pacing(float progress){
        if(progress<=0)return 0;if(progress>=1)return 1;
        int i=1;while(progress>KEYS[i])i++;
        float d=KEYS[i]-KEYS[i-1],x=(progress-KEYS[i-1])/d,x2=x*x,x3=x2*x;
        float p=(2*x3-3*x2+1)*VALUES[i-1]+(x3-2*x2+x)*d*SLOPES[i-1]+(-2*x3+3*x2)*VALUES[i]+(x3-x2)*d*SLOPES[i];
        return Math.max(VALUES[i-1],Math.min(VALUES[i],p));
    }
    static byte[] read(AssetManager assets,String name)throws IOException{
        try(InputStream in=assets.open(name);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[16384];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
            return out.toByteArray();
        }
    }
    static void configureTexture(int filter){
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,filter);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,filter);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    }
    private static final class Program {
        final int id,frame,bright,deep,size,room,event;
        Program(String source,String fragment){
            int v=compile(GL_VERTEX_SHADER,source),f=compile(GL_FRAGMENT_SHADER,fragment);
            id=glCreateProgram();glAttachShader(id,v);glAttachShader(id,f);glLinkProgram(id);
            int[] ok={0};glGetProgramiv(id,GL_LINK_STATUS,ok,0);
            if(ok[0]!=GL_TRUE)throw new IllegalStateException(glGetProgramInfoLog(id));
            glDeleteShader(v);glDeleteShader(f);glUseProgram(id);
            glUniform1i(glGetUniformLocation(id,"code"),0);glUniform1i(glGetUniformLocation(id,"terrain"),1);
            frame=glGetUniformLocation(id,"u.frame");bright=glGetUniformLocation(id,"u.bright");deep=glGetUniformLocation(id,"u.deep");size=glGetUniformLocation(id,"u.size");
            room=glGetUniformLocation(id,"u.room");event=glGetUniformLocation(id,"u.event");
        }
        static int compile(int type,String s){
            int sh=glCreateShader(type);glShaderSource(sh,s);glCompileShader(sh);
            int[] ok={0};glGetShaderiv(sh,GL_COMPILE_STATUS,ok,0);
            if(ok[0]!=GL_TRUE)throw new IllegalStateException((type==GL_VERTEX_SHADER?"Vertex: ":"Fragment: ")+glGetShaderInfoLog(sh));return sh;
        }
    }
    private final class Mesh {
        final int count,codeIndex,type,elem,vao,vbo,ibo,heightTexture;
        Mesh(byte[] data)throws IOException{
            ByteBuffer f=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            if(data.length<1044||f.getInt()!=0x51524732)throw new IOException("mesh header");
            int entries=f.getInt();count=f.getInt();codeIndex=f.getInt();elem=f.getInt();type=elem==4?GL_UNSIGNED_INT:GL_UNSIGNED_SHORT;
            if(entries<1||count<6||codeIndex<0||codeIndex+6>count||(elem!=2&&elem!=4)||
                1044L+entries*20L+count*(long)elem!=data.length)throw new IOException("mesh bounds");
            int bytes=entries*20,ix=1044+bytes;
            ByteBuffer v=buffer(data,1044,bytes),i=buffer(data,ix,count*elem),h=buffer(data,20,1024);
            heightTexture=name(0);glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,heightTexture);configureTexture(GL_LINEAR);
            glTexImage2D(GL_TEXTURE_2D,0,GL_R8,32,32,0,GL_RED,GL_UNSIGNED_BYTE,h);
            vao=name(2);vbo=name(1);ibo=name(1);glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER,vbo);glBufferData(GL_ARRAY_BUFFER,bytes,v,GL_STATIC_DRAW);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,ibo);glBufferData(GL_ELEMENT_ARRAY_BUFFER,count*elem,i,GL_STATIC_DRAW);
            int[] width={3,1,4,4}, format={GL_SHORT,GL_SHORT,GL_UNSIGNED_BYTE,GL_SHORT},offs={0,6,8,12};
            for(int a=0;a<4;a++){glEnableVertexAttribArray(a);glVertexAttribPointer(a,width[a],format[a],a!=1,20,offs[a]);}
            glBindVertexArray(0);
        }
        void drop(){glDeleteBuffers(2,new int[]{vbo,ibo},0);glDeleteVertexArrays(1,new int[]{vao},0);
            glDeleteTextures(1,new int[]{heightTexture},0);}
    }
    private static ByteBuffer buffer(byte[] o,int start,int len){
        ByteBuffer b=ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder());b.put(o,start,len);b.flip();return b;
    }
}

