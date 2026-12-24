#version 300 es
precision highp float;
precision highp int;
uniform highp sampler2D code;
uniform highp sampler2D terrain;
struct U { vec4 frame, bright, deep, size, room, event; };
uniform U u;
struct V { vec4 p,color,motion; };
struct O { vec4 position; vec4 color; vec2 uv; float kind; };
out vec4 voColor; out vec2 voUV; flat out float voKind;
layout(location=0) in vec3 aPosition;
layout(location=1) in float aKind;
layout(location=2) in vec4 aColor;
layout(location=3) in vec4 aMotion;
float trayTuck(float k) { return smoothstep(.52,.81,k); }
vec4 cameraPose(vec3 p,U u) {
    float k=u.frame.y,t=u.frame.x;
    int room=int(u.room.w);
    float arrival=smoothstep(0.,.30,u.event.x);
    float orbit=(.74+u.frame.z+.025*sin(t*.24)+(.16-.16*arrival))*(1.-smoothstep(.01,.78,k));
    orbit-=.12*sin(3.1415926*smoothstep(.27,.98,k));
    float basePitch=(room==1 || room==2 || room==7 || room==9) ? .70 : .585;
    float pitch=mix(basePitch+.017*sin(t*.33),1.5707963,smoothstep(.015,.96,k));
    float sx=sin(orbit),cx=cos(orbit),sp=sin(pitch),cp=cos(pitch);
    float x=p.x*cx-p.z*sx;
    float z=p.x*sx+p.z*cx;
    float y=p.y*cp-z*sp;
    float depth=p.y*sp+z*cp;
    float shortSide=min(u.size.x,u.size.y);
    float projected=mix(1.21,2.*u.size.z/shortSide,smoothstep(.07,.97,k));
    const float centers[13]=float[13](.27,.124,.155,.15,.248,.244,.205,.121,.213,.208,.26,.229,.255);
    float offset=centers[room]*(1.-smoothstep(.08,.92,k));
    // Fit the actual tray side AND the displaced front lip, not just its flat footprint.
    float footprint=max(.50,.52*mix(1.,.957,trayTuck(k)));
    if(room==5) footprint=max(footprint,.60-.115*smoothstep(.17,.61,k));
    float rim=footprint*(abs(cx)+abs(sx));
    float front=rim*abs(sp)+offset+(.096+.013*trayTuck(k))*abs(cp);
    float bound=max(rim,front);
    if(room==12 && k<.75) {
        // Measured height/radius envelope of the garden canopy and high wind path.
        float crown=max(max(.807*abs(cp)+.505*abs(sp),1.008*abs(cp)+.411*abs(sp)),
                        1.085*abs(cp)+.262*abs(sp));
        float petals=max(.73*abs(cp)+.61*abs(sp),.978*abs(cp)+.47*abs(sp));
        float upper=mix(max(crown,petals),.49*abs(sp),smoothstep(.27,.72,k))-offset;
        float flank=mix(.61,.49,smoothstep(.27,.68,k));
        bound=max(bound,max(upper,flank));
    }
    if(k<1.) projected=min(projected,.972/bound);
    vec2 xy=vec2(x,y-offset)*projected;
    xy.x*=min(1.,u.size.y/u.size.x);
    xy.y*=min(1.,u.size.x/u.size.y);
    xy+=vec2(-1.,1.)*mod(u.size.xy-u.size.zz,2.)/u.size.xy*smoothstep(.96,1.,k);
    return vec4(xy,.62-depth*.30,1.);
}
bool locator(uvec2 cell,float side,float margin){
    vec2 x=vec2(cell)-margin;
    float last=side-2.*margin-7.;
    if(any(lessThan(x,vec2(0.))) || any(greaterThanEqual(x,vec2(side-2.*margin))))return false;
    return x.x<7. && (x.y<7. || x.y>=last) || x.x>=last && x.y<7.;
}


O evalVertex(){
    V pt=V(vec4(aPosition*1.5,aKind),aColor*vec4(1.5,1.5,1.5,3.),aMotion*vec4(1.5,1.5,1.5,1.));
    float t=u.frame.x, k=u.frame.y;
    float s=pt.motion.w;
    float b=pt.color.w;
    vec3 p=pt.p.xyz, c=pt.color.xyz;
    float kind=pt.p.w;
    int room=int(u.room.w);
    float arrival=smoothstep(0.,.30,u.event.x);
    vec4 m=pt.motion;
    vec2 uv = p.xz+0.5;
    if(kind>=8.) {
        vec2 normalized=p.xz+.5;
        float height=m.y;
        float f=smoothstep(.03,.82,k);
        if(room==0){ 
            f=smoothstep(.043+.20*height+.15*normalized.x,.84+.09*normalized.y,k);
            c*=1.+.07*sin(u.frame.x*2.3+height*8.)*(1.-f);
        } else if(room==1) {
            // The plate and the pickup have their own pivots; the walnut deck must not orbit the spindle.
            vec2 pivot=kind==11. ? vec2(.325,-.302) : vec2(-.097,.03);
            float a=kind==9. ? (.10*sin(t*.8)+1.77*f) : (kind==11. ? -.25*f : 0.);
            vec2 q=p.xz-pivot;
            p.xz=pivot+vec2(q.x*cos(a)-q.y*sin(a),q.x*sin(a)+q.y*cos(a));
            f=smoothstep(.18+.12*length(q),.82,k);
        } else if(room==2) {
            float a=(kind==9. ? (sin(t*1.5)*.062+f*.24) : 0.);
            vec2 q=p.xz;
            p.xz=vec2(q.x*cos(a)-q.y*sin(a),q.x*sin(a)+q.y*cos(a));
            f=smoothstep(.055+.34*s,.86,k);
        } else if(room==3) {
            if(kind==9.)p.x+=.049*f-.007*sin(t*1.8+normalized.x)*sin(f*3.14);
            f=smoothstep(.04+clamp(normalized.x,0.,1.)*.37,.86,k);
        } else if(room==4) {
            float a=(kind==9. ? t*.25+f*3.7 : 0.);
            vec2 q=p.xz-vec2(-.104,-.022);
            p.xz=vec2(q.x*cos(a)-q.y*sin(a),q.x*sin(a)+q.y*cos(a))+vec2(-.104,-.022);
            f=smoothstep(.07+.33*height,.85,k);
        } else if(room==5) {
            f=smoothstep(.02+.43*fract(s*163.51),.88,k);
            p.y+=sin(f*3.14159)*.026;
            p.xz+=sin(f*3.14159)*(m.xz+.03)*.04;
        } else if(room==6) {
            f=smoothstep(.04+.44*length(p.xz+vec2(.139)),.85,k);
            if(kind==9.) {
                p.y+=.013*sin(t*4.+s*26.);
                c*=1.+.12*sin(t*2.8+normalized.x*9.);
            }
        } else if(room==7) {
            float angle=atan(p.z,p.x)+3.14159;
            if(kind==9.) {
                float a=t*.88;
                p.xz=vec2(p.x*cos(a)-p.z*sin(a),p.x*sin(a)+p.z*cos(a));
            }
            f=smoothstep(.032+angle*.068,.90,k);
        } else if(room==8) {
            float a=(kind==9. ? t*.17+1.19*f : .05*f);
            p.xz=vec2(p.x*cos(a)-p.z*sin(a),p.x*sin(a)+p.z*cos(a));
            f=smoothstep(.09+.65*height,.89,k);
            p.y+=.035*sin(f*3.14159);
        } else if(room==9) {
            f=smoothstep(.03+.32*max(0.,normalized.y),.86,k);
            if(kind==9.)p.y+=.006*sin(t*3.4+p.z*29.0+p.x*5.0)*(1.-f);
        } else if(room==10) {
            float strike=sin(clamp(f*2.,0.,1.)*3.14159);
            if(kind==8. && p.y>.25 && p.y<.37)p.y-=strike*.108;
            f=smoothstep(.19+.27*s,.9,k);
        } else if(room==11) {
            f=smoothstep(.12+.30*normalized.y,.88,k);
            if(kind==9.){p.y+=sin(f*3.14159)*.031;}
        }
        p.y*=arrival;
        // Outer ice facets stay three-dimensional, then slide in before the paper rises.
        if(room==5) p.xz-=sign(p.xz)*max(abs(p.xz)-.465,0.)*smoothstep(.12,.59,k);

        if(k>0.) {
            // Collapse in this object's projected footprint. There is no scene-wide random destination.
            float n=float(textureSize(code,0).x);
            vec2 plan=clamp(uv, .0001, .9999);
            uvec2 cell=uvec2(floor(plan*n));
            vec3 ink=texelFetch(code,ivec2(cell),0).rgb;
            vec2 nearest=(vec2(cell)+.5)/n-.5;
            float fold=max(f*smoothstep(.12,.63,k),smoothstep(.35,.76,k));
            p.y=mix(p.y,-.055,fold);
            if(ink.r<.82) {
                p.xz=mix(p.xz,nearest,.24*fold);
                c=mix(c,ink,.72*smoothstep(.30,.87,k));
            }
        }
    } else if (kind==0.) {
        float tuck=trayTuck(k);
        p.xz*=mix(1.,.957,tuck);
        p.y-=.013*tuck;
    } else if (kind==1.) {
        float hold=1.-smoothstep(.26,.698,k);
        p.y=p.y*hold-.047*(1.-hold);
    } else if (kind==2. || kind==4. || kind==5.) {
        float height=clamp(m.y*.97,0.,1.);
        float sky=clamp(.32*height + .68*b + .16*(.45-m.x),0.,1.);
        c*=mix(u.deep.rgb,u.bright.rgb,sky);
        c+=.06*height*height;
        if (u.frame.w==3.) c=mix(c,vec3(.93,.97,.99),smoothstep(.46,.85,sky)*.82);
        if (kind==5.) {
            vec3 offset=p-m.xyz;
            float storm=u.frame.w==2. ? 3.8:1.;
            float f=fract(m.y-t*(.094+.08*s)*storm);
            p.y=f;
            p.x+=sin(t*1.43+21.*s)*.069;
            p.z+=cos(t*.8+12.*s)*.04;
            p+=offset*(.3+sin(s*28.+t*4.5)*.45);
            c=mix(c,vec3(1.),.22);
            if (u.frame.w==2.) {
                p.y+=offset.y*2.7;
                p.xz-=offset.xz*.75;
                c=mix(vec3(.68,.62,.48),vec3(.98,.91,.82),s);
            } else if(u.frame.w==1.) {
                p.y=m.y+sin(t*1.5+11.*s)*.05;
                p.xz-=offset.xz*.53;
                c=mix(c,vec3(.9,.86,.28),.45+.4*cos(t*3.8+s*6.));
            } else if(u.frame.w==3.) {
                c=mix(vec3(.68,.80,.91),vec3(1.),s);
            }
            p.xz*=mix(1.,.60,smoothstep(.47,.91,p.y));
            p.xz*=min(1.,.607/max(.0001,length(p.xz)));
            float landing=smoothstep(.20,.67,k);
            p.xz=mix(p.xz,m.xz*.80,landing);
            p.y=mix(p.y,-.08,landing);
            float centerY=u.frame.w==1. ? p.y : f;
            if (centerY<.042 || centerY>.97) p.y=-.04;
        } else if (kind==2.) {
            float sway=sin(t*1.43+3.*m.z+2.*m.y)*.013 + sin(5.*m.x+t*1.9)*.008;
            p.x+=sway*height;
            p.y+=cos(5.*m.x+t*1.26)*.007*height;
        }

        if(k>0.) {
            float n=float(textureSize(code,0).x);
            uvec2 cell=uvec2(floor(clamp(uv,.0001,.9999)*n));
            vec3 ink=texelFetch(code,ivec2(cell),0).rgb;
            vec2 nearest=(vec2(cell)+.5)/n-.5;
            float f=smoothstep(.19+.065*(1.-height),.655+.016*height,k);
            p.y=mix(p.y,-.055,f);
            if (ink.r<.82) {
                p.xz=mix(p.xz,nearest,.22*f);
                c=mix(c,ink,.77*smoothstep(.33,.84,k));
            }
        }
    }
    O o;
    o.position=cameraPose(p,u);
    o.color=vec4(c,1.);
    o.uv=uv;o.kind=kind;
    return o;
}


void main() {
    O o=evalVertex();
    gl_Position=o.position;
    voColor=o.color;voUV=o.uv;voKind=o.kind;
}
