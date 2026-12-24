#version 300 es
precision highp float;
precision highp int;
uniform highp sampler2D code;
uniform highp sampler2D terrain;
struct U { vec4 frame, bright, deep, size, room, event; };
uniform U u;
struct V { vec4 p,color,motion; };
struct O { vec4 position; vec4 color; vec2 uv; float kind; };
in vec4 voColor; in vec2 voUV; flat in float voKind;
out vec4 finalColor;
bool locator(uvec2 cell,float side,float margin){
    vec2 x=vec2(cell)-margin;
    float last=side-2.*margin-7.;
    if(any(lessThan(x,vec2(0.))) || any(greaterThanEqual(x,vec2(side-2.*margin))))return false;
    return x.x<7. && (x.y<7. || x.y>=last) || x.x>=last && x.y<7.;
}


vec4 shade(O o){
    float k=u.frame.y;
    if (o.kind==6.) {
        float fall=length((o.uv-vec2(.54,.52))*vec2(1.16,1.1));
        float opacity=.25*(1.-smoothstep(.33,.79,fall))*(1.-smoothstep(.28,.94,k));
        if (opacity<.003) discard;
        return vec4(.22,.17,.1,opacity);
    }
    if (o.kind==0. && k>=.81 || (o.kind==8. || o.kind==9. || o.kind==11.) && k>.92) discard;
    if(o.kind==3.) {

        vec3 ink=texture(code,o.uv).rgb;
        if(k>=.96) return vec4(ink,1.);
        float n=float(min(uint(textureSize(code,0).x),49u));
        vec2 f=fract(o.uv*n);
        vec2 g=floor(o.uv*n);
        float grain=fract(sin(dot(g,vec2(31.371,15.71)))*485.53);
        float crack=smoothstep(.009,.055,min(min(f.x,1.-f.x),min(f.y,1.-f.y)));
        int room=int(u.room.w);
        vec3 ground=u.room.xyz;
        vec3 glaze=room==12 ? mix(vec3(.78,.74,.65),vec3(.95,.93,.836),.4+grain*.6) :
                                    ground * (.79+.24*grain);
        if(room==7) {
            vec2 d=o.uv-.5;
            float sweep=pow(max(0.,dot(normalize(d+1e-5),vec2(cos(u.frame.x*.88),sin(u.frame.x*.88)))),9.);
            glaze+=vec3(.016,.18,.154)*sweep*(1.-smoothstep(.26,.55,length(d)));
        } else if(room==11 && o.uv.y>.43) {
            float wave=.5+.5*sin(o.uv.x*47.+o.uv.y*63.+u.frame.x*2.0);
            glaze+=vec3(.04,.10,.12)*wave*.60;
        } else if(room==6) {
            float heat=pow(max(.0,1.-distance(o.uv,vec2(.38,.39))*3.),3.);
            glaze+=vec3(.73,.17,.025)*heat;
        } else if(room==5) {
            float ridge=abs(sin(18.*(o.uv.x+.56*o.uv.y)));
            glaze+=vec3(.072,.109,.13)*ridge;
        }
        glaze*=.83+.17*crack;
        glaze=mix(glaze,ink,room==12 ? .21:.055);
        vec2 delta=o.uv-vec2(.51,.50);
        float ao = exp(-dot(delta,delta)*13.)*.29+exp(-dot(delta,delta)*105.)*.21;
        vec2 l=o.uv-vec2(.84,.79);
        ao+=exp(-dot(l,l)*116.)*.27;
        glaze*=1.-ao;
        float size=float(textureSize(code,0).x);
        uvec2 cell=uvec2(floor(clamp(o.uv,.0001,.9999)*size));
        bool eye=locator(cell,size,u.size.w);
        bool paper=any(lessThan(vec2(cell),vec2(u.size.w))) || any(greaterThanEqual(vec2(cell),vec2(size-u.size.w)));
        float show=paper ? smoothstep(.36,.76,k) : smoothstep(eye ? .12:.29,eye ? .73:.94,k);
        return vec4(mix(glaze,ink,show),1.);
    }
    if(o.kind==0.) return vec4(o.color.rgb,1.-smoothstep(.62,.81,k));
    return o.color;
}

void main(){
    vec4 outCol=shade(O(vec4(0.0),voColor,voUV,voKind));
    float vis=u.event.y>=0.0 ? u.event.y : 1.0;
    if(vis<0.002) discard;
    finalColor=vec4(outCol.rgb, outCol.a*vis);
}
