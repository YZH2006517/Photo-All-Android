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
layout(location=4) in uint aCell;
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
    uint pair=aCell;
    uvec2 cell=uvec2(pair & 65535u,pair>>16);
    float n=float(textureSize(code,0).x),k=u.frame.y;
    vec2 uv=(vec2(cell)+.5)/n;
    bool eye=locator(cell,n,u.size.w);
    float terrainHeight=textureLod(terrain,uv,0.).r;
    // Every prism occupies an actual dark module. Height comes from this scene's floor-plan height field.
    float rise=smoothstep(eye ? .15:.19,eye ? .42:.51,k);
    float sink=1.-smoothstep(.52,.96,k);
    float maximum=eye ? .023 : (.028+.255*terrainHeight);
    float height=maximum*rise*sink*(n>100. ? .71:1.);
    vec2 footprint=uv-.5;
    const uint corners[30]=uint[30](
        4u,7u,6u,4u,6u,5u, 0u,1u,5u,0u,5u,4u, 1u,2u,6u,1u,6u,5u,
        2u,3u,7u,2u,7u,6u, 3u,0u,4u,3u,4u,7u
    );
    uint corner=corners[gl_VertexID];
    vec2 signs=vec2((corner==0u || corner==3u || corner==4u || corner==7u) ? -1.:1.,
                        (corner==0u || corner==1u || corner==4u || corner==5u) ? -1.:1.);
    vec2 xz=footprint+signs*.469/n;
    float y=(corner>=4u ? height:.0013);
    vec3 ink=texelFetch(code,ivec2(cell),0).rgb;
    vec3 dyed=eye ? min(vec3(1.),ink*1.29+vec3(.03,.04,.02)) : mix(u.deep.rgb,u.bright.rgb,.33+terrainHeight*.23);
    vec3 pigment=mix(dyed,ink,smoothstep(.48,.93,k));
    const float shade[5]=float[5](1.05,.73,.64,.86,.94);
    O o;o.position=cameraPose(vec3(xz.x,y,xz.y),u);
    o.color=vec4(pigment*shade[gl_VertexID/6],1.);
    o.uv=uv;o.kind=10.;return o;
}

void main() {
    O o=evalVertex();
    gl_Position=o.position;
    voColor=o.color;voUV=o.uv;voKind=o.kind;
}
