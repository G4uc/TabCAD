#include "Export.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <unordered_map>

// One HTML file that shows the part in any browser and never asks a network for anything.
namespace tabcad {
namespace {
using Corner = std::array<std::uint16_t, 6>; // where it is, in 65535ths of the longest side, and its normal
struct CornerHash {
    size_t operator()(const Corner& c) const {
        std::uint64_t h = 1469598103934665603ull;
        for (const auto v : c) h = (h ^ v) * 1099511628211ull;
        return size_t(h ^ h >> 29);
    }
};
template <class T> std::string base64(const std::vector<T>& v) {
    static const char* const kDigits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    const auto* b = reinterpret_cast<const unsigned char*>(v.data());
    const size_t n = v.size() * sizeof(T);
    std::string out((n + 2) / 3 * 4, '=');
    for (size_t i = 0, o = 0; i < n; i += 3, o += 4) {
        const std::uint32_t x = std::uint32_t(b[i]) << 16 | (i + 1 < n ? std::uint32_t(b[i + 1]) << 8 : 0) | (i + 2 < n ? b[i + 2] : 0);
        out[o] = kDigits[x >> 18];
        out[o + 1] = kDigits[x >> 12 & 63];
        if (i + 1 < n) out[o + 2] = kDigits[x >> 6 & 63];
        if (i + 2 < n) out[o + 3] = kDigits[x & 63];
    }
    return out;
}

const char* const kHead = R"html(<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:">
<title>TabCAD</title>
<style>
:root{--back1:#eef1f4;--back2:#c9d0d8;--panel:#fffffff0;--line:#c5ccd4;--text:#1f2a35;--dim:#5b6875;--accent:#0a7fc2;color-scheme:light dark}
@media(prefers-color-scheme:dark){:root{--back1:#333a42;--back2:#191d22;--panel:#262c33f0;--line:#46505b;--text:#eef2f6;--dim:#a4b0bc;--accent:#4db4ee}}
*{box-sizing:border-box}html,body{margin:0;height:100%;overflow:hidden;overscroll-behavior:none;-webkit-user-select:none;user-select:none;-webkit-tap-highlight-color:transparent}
body{font:14px/1.4 system-ui,"Segoe UI",Roboto,sans-serif;color:var(--text);background:linear-gradient(var(--back1),var(--back2))}
canvas{position:fixed;inset:0;width:100%;height:100%;touch-action:none;outline:none;cursor:grab}canvas:active{cursor:grabbing}
header{position:fixed;left:16px;top:12px;right:16px;pointer-events:none}h1{font-size:18px;font-weight:600;margin:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
p{margin:2px 0 0;color:var(--dim)}
nav{position:fixed;left:0;right:0;margin:auto;width:fit-content;bottom:max(14px,env(safe-area-inset-bottom));display:flex;gap:2px;padding:4px;background:var(--panel);border:1px solid var(--line);border-radius:10px;max-width:calc(100% - 16px);flex-wrap:wrap;justify-content:center}
#cut{position:fixed;left:0;right:0;margin:auto;display:none;align-items:center;gap:2px;padding:4px 12px 4px 4px;background:var(--panel);border:1px solid var(--line);border-radius:10px;width:min(440px,calc(100% - 16px))}#cut button{min-width:40px}#cut input{flex:1;min-width:60px;accent-color:var(--accent);height:44px}#cut output{min-width:64px;text-align:right;font-variant-numeric:tabular-nums}
button{font:inherit;color:inherit;background:none;border:0;border-radius:7px;min-height:44px;padding:0 12px;cursor:pointer;white-space:nowrap}
button:hover{background:color-mix(in srgb,var(--accent) 14%,transparent)}button:focus-visible{outline:2px solid var(--accent)}button[aria-pressed=true]{color:var(--accent);font-weight:600}
#no{position:fixed;inset:0;display:none;place-items:center;text-align:center;padding:24px}
@media(max-width:480px){button{padding:0 5px;font-size:13px}}
</style></head><body><canvas id="view" tabindex="0"></canvas><header><h1 id="name"></h1><p id="size"></p></header><div id="cut"></div><nav id="bar"></nav><div id="no"></div>
<script>
)html";

const char* const kTail = R"html(
(()=>{'use strict';
const $=i=>document.getElementById(i),words={en:['Fit','Front','Top','Right','Edges','Wireframe','Section','Other side','This browser cannot show 3D.','3D view of the part. Drag to turn it, two fingers or the right button to move it.'],sk:['Celé','Spredu','Zhora','Sprava','Hrany','Drôtový model','Rez','Druhá strana','Tento prehliadač nevie zobraziť 3D.','3D pohľad na diel. Ťahaním sa otáča, dvoma prstami alebo pravým tlačidlom sa posúva.'],cs:['Celé','Zepředu','Shora','Zprava','Hrany','Drátový model','Řez','Druhá strana','Tento prohlížeč neumí zobrazit 3D.','3D pohled na díl. Tažením se otáčí, dvěma prsty nebo pravým tlačítkem se posouvá.'],de:['Alles','Vorne','Oben','Rechts','Kanten','Drahtmodell','Schnitt','Andere Seite','Dieser Browser kann kein 3D anzeigen.','3D-Ansicht des Teils. Ziehen dreht es, zwei Finger oder die rechte Taste verschieben es.'],fr:['Tout','Face','Dessus','Droite','Arêtes','Filaire','Coupe','Autre côté','Ce navigateur ne peut pas afficher la 3D.','Vue 3D de la pièce. Glisser pour la tourner, deux doigts ou le bouton droit pour la déplacer.']};
const lang=(navigator.languages||[navigator.language||'en']).map(l=>l.slice(0,2).toLowerCase()).find(l=>words[l])||'en',W=words[lang];document.documentElement.lang=lang;
let name='';try{name=decodeURIComponent(location.pathname.split('/').pop()).replace(/\.html?$/i,'')}catch(e){}
if(name){document.title=name;$('name').textContent=name}
$('size').textContent=M.size.map(v=>v.toLocaleString(lang,{maximumFractionDigits:2})).join(' × ')+' mm';
const view=$('view');view.setAttribute('aria-label',W[9]);
const gl=view.getContext('webgl',{antialias:true,stencil:true,alpha:true,premultipliedAlpha:true});
if(!gl||!gl.getExtension('OES_element_index_uint')){$('no').textContent=W[8];$('no').style.display='grid';return}
const bytes=t=>{const s=atob(t),b=new Uint8Array(s.length);for(let i=0;i<s.length;i++)b[i]=s.charCodeAt(i);return b};
const program=(v,f)=>{const p=gl.createProgram();for(const[k,s]of[[gl.VERTEX_SHADER,v],[gl.FRAGMENT_SHADER,f]]){const o=gl.createShader(k);gl.shaderSource(o,s);gl.compileShader(o);gl.attachShader(p,o)}gl.bindAttribLocation(p,0,'p');gl.bindAttribLocation(p,1,'n');gl.linkProgram(p);const u={};for(const k of['m','r','color','stuff','cut'])u[k]=gl.getUniformLocation(p,k);return{p,u}};
const solid=program('attribute vec3 p,n;uniform mat4 m;uniform mat3 r;uniform vec4 cut;varying vec3 a;varying float off;void main(){a=r*n;off=dot(cut.xyz,p)-cut.w;gl_Position=m*vec4(p,1.);}',
'precision highp float;varying vec3 a;varying float off;uniform vec3 color;uniform vec2 stuff;void main(){if(off>0.)discard;vec3 n=normalize(a);if(n.z<0.)n=-n;vec3 l=normalize(vec3(-.45,.7,.75));float d=max(dot(n,l),0.),e=max(dot(n,normalize(vec3(.8,-.1,.5))),0.),s=pow(max(dot(n,normalize(l+vec3(0,0,1))),0.),mix(90.,8.,stuff.y));vec3 c=pow(color,vec3(2.2)),h=mix(vec3(.05),c,stuff.x);float g=.5+.5*n.y;vec3 o=c*(mix(.24,.42,g)+.62*d+.16*e)*(1.-.35*stuff.x)+h*s*mix(1.1,.25,stuff.y)+h*stuff.x*.35*g;gl_FragColor=vec4(pow(o,vec3(1./2.2)),1.);}');
const lines=program('attribute vec3 p;uniform mat4 m;uniform vec4 cut;varying float off;void main(){off=dot(cut.xyz,p)-cut.w;gl_Position=m*vec4(p,1.);gl_Position.z-=.0006*gl_Position.w;}','precision highp float;varying float off;uniform vec3 color;void main(){if(off>0.)discard;gl_FragColor=vec4(color,1.);}');
const buffer=(k,d)=>{const b=gl.createBuffer();gl.bindBuffer(k,b);gl.bufferData(k,d,gl.STATIC_DRAW);return b};
const corners=buffer(gl.ARRAY_BUFFER,bytes(M.corners)),index=buffer(gl.ELEMENT_ARRAY_BUFFER,bytes(M.index)),edgeBytes=bytes(M.edges),edges=buffer(gl.ARRAY_BUFFER,edgeBytes),edgeCount=edgeBytes.length/6;
M.corners=M.index=M.edges='';
const half=M.size.map(v=>v/2),R=Math.max(Math.hypot(...half),1e-6),F=1/Math.tan(Math.PI/12);
let yaw=-Math.PI/4,pitch=.55,dist=1,at=[0,0,0],showEdges=true,wire=false,axis=-1,part=.5,flip=false,asked=false;const sheet=gl.createBuffer();
const dark=matchMedia('(prefers-color-scheme:dark)');
const draw=()=>{if(!asked){asked=true;requestAnimationFrame(paint)}};
const axes=()=>{const cy=Math.cos(yaw),sy=Math.sin(yaw),cp=Math.cos(pitch),sp=Math.sin(pitch);return[[-sy,cy,0],[-sp*cy,-sp*sy,cp],[cp*cy,cp*sy,sp]]};
const aspect=()=>Math.max(view.clientWidth,1)/Math.max(view.clientHeight,1);
function paint(){asked=false;const q=Math.min(devicePixelRatio||1,2.5),w=Math.max(Math.round(view.clientWidth*q),1),h=Math.max(Math.round(view.clientHeight*q),1);if(view.width!==w||view.height!==h){view.width=w;view.height=h}
gl.viewport(0,0,w,h);gl.clearColor(0,0,0,0);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);gl.enable(gl.DEPTH_TEST);
const[r,u,d]=axes(),k=M.step,o=half.map((v,i)=>-v-at[i]),dot=v=>v[0]*o[0]+v[1]*o[1]+v[2]*o[2],reach=Math.hypot(...at)+R,near=Math.max(dist-reach,dist*.01,R*1e-3),far=dist+reach,A=-(far+near)/(far-near),B=-2*far*near/(far-near),fx=F/aspect(),z=dot(d)-dist;
const m=new Float32Array(16);for(let i=0;i<3;i++){m[i*4]=fx*r[i]*k;m[i*4+1]=F*u[i]*k;m[i*4+2]=A*d[i]*k;m[i*4+3]=-d[i]*k}m[12]=fx*dot(r);m[13]=F*dot(u);m[14]=A*z+B;m[15]=-z;
gl.useProgram(solid.p);gl.uniformMatrix4fv(solid.u.m,false,m);gl.uniformMatrix3fv(solid.u.r,false,[r[0],u[0],d[0],r[1],u[1],d[1],r[2],u[2],d[2]]);
gl.bindBuffer(gl.ARRAY_BUFFER,corners);gl.enableVertexAttribArray(0);gl.enableVertexAttribArray(1);gl.vertexAttribPointer(0,3,gl.UNSIGNED_SHORT,false,12,0);gl.vertexAttribPointer(1,3,gl.SHORT,true,12,6);gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,index);
const cut=[0,0,0,1];if(axis>=0){const g=flip?-1:1;cut[axis]=g;cut[3]=g*part*M.size[axis]/k}gl.uniform4fv(solid.u.cut,cut);
const body=b=>gl.drawElements(gl.TRIANGLES,b.count,gl.UNSIGNED_INT,b.first*4);
if(!wire)for(const b of M.bodies){gl.uniform3fv(solid.u.color,b.color);gl.uniform2f(solid.u.stuff,b.metal,b.rough);body(b)}
if(axis>=0&&!wire){const e=M.size.map(v=>v/k),i=(axis+1)%3,j=(axis+2)%3,q=[];for(const[x,y]of[[0,0],[1,0],[0,1],[1,1]]){const p=[0,0,0];p[axis]=part*e[axis];p[i]=x*e[i];p[j]=y*e[j];q.push(...p)}gl.bindBuffer(gl.ARRAY_BUFFER,sheet);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(q),gl.DYNAMIC_DRAW);
gl.enable(gl.STENCIL_TEST);gl.useProgram(lines.p);gl.uniformMatrix4fv(lines.u.m,false,m);gl.uniform4f(lines.u.cut,0,0,0,1);
for(const b of M.bodies){gl.clear(gl.STENCIL_BUFFER_BIT);gl.useProgram(solid.p);gl.enableVertexAttribArray(1);gl.bindBuffer(gl.ARRAY_BUFFER,corners);gl.vertexAttribPointer(0,3,gl.UNSIGNED_SHORT,false,12,0);gl.disable(gl.DEPTH_TEST);gl.colorMask(false,false,false,false);gl.stencilFunc(gl.ALWAYS,0,255);gl.stencilOpSeparate(gl.BACK,gl.KEEP,gl.KEEP,gl.INCR_WRAP);gl.stencilOpSeparate(gl.FRONT,gl.KEEP,gl.KEEP,gl.DECR_WRAP);body(b);
gl.enable(gl.DEPTH_TEST);gl.colorMask(true,true,true,true);gl.stencilFunc(gl.NOTEQUAL,0,255);gl.stencilOp(gl.KEEP,gl.KEEP,gl.KEEP);gl.useProgram(lines.p);gl.uniform3fv(lines.u.color,b.color.map(v=>v*.6+.32));gl.disableVertexAttribArray(1);gl.bindBuffer(gl.ARRAY_BUFFER,sheet);gl.vertexAttribPointer(0,3,gl.FLOAT,false,12,0);gl.drawArrays(gl.TRIANGLE_STRIP,0,4)}gl.disable(gl.STENCIL_TEST)}
if((showEdges||wire)&&edgeCount){gl.useProgram(lines.p);gl.uniformMatrix4fv(lines.u.m,false,m);gl.uniform4fv(lines.u.cut,cut);gl.uniform3fv(lines.u.color,!dark.matches?[.13,.17,.21]:wire?[.8,.85,.9]:[.05,.06,.08]);gl.disableVertexAttribArray(1);gl.bindBuffer(gl.ARRAY_BUFFER,edges);gl.vertexAttribPointer(0,3,gl.UNSIGNED_SHORT,false,6,0);gl.drawArrays(gl.LINES,0,edgeCount)}}
let fit=1;const room=()=>R*Math.hypot(F,1)*1.08*Math.max(1,1/aspect()),whole=()=>{at=[0,0,0];dist=fit=room();draw()};
const turn=(y,p)=>{yaw=y;pitch=p;whole()};
const zoom=(f,x,y)=>{const next=Math.min(Math.max(dist*f,R*.02),R*60),g=(1-next/dist)*dist/F/(view.clientHeight/2),[r,u]=axes(),a=(x-view.clientWidth/2)*g,b=(view.clientHeight/2-y)*g;for(let i=0;i<3;i++)at[i]+=r[i]*a+u[i]*b;dist=next;hold();draw()};
const move=(x,y)=>{const g=dist/F/(view.clientHeight/2),[r,u]=axes();for(let i=0;i<3;i++)at[i]+=-r[i]*x*g+u[i]*y*g;hold();draw()};
const hold=()=>{const l=Math.hypot(...at);if(l>R*3)at=at.map(v=>v*R*3/l)};
const spin=(x,y)=>{yaw-=x*.008;pitch=Math.min(Math.max(pitch+y*.008,-Math.PI/2),Math.PI/2);draw()};
const fingers=new Map();let pans=false;
view.addEventListener('pointerdown',e=>{try{view.setPointerCapture(e.pointerId)}catch(x){}fingers.set(e.pointerId,[e.clientX,e.clientY]);if(fingers.size===1)pans=e.button===2||e.button===1||e.shiftKey;if(e.button===1)e.preventDefault()});
view.addEventListener('pointermove',e=>{const old=fingers.get(e.pointerId);if(!old)return;const now=[e.clientX,e.clientY];if(fingers.size===1){(pans?move:spin)(now[0]-old[0],now[1]-old[1])}else if(fingers.size===2){const other=[...fingers].find(f=>f[0]!==e.pointerId)[1],l=(a,b)=>Math.hypot(a[0]-b[0],a[1]-b[1]);move((now[0]-old[0])/2,(now[1]-old[1])/2);const a=l(old,other),b=l(now,other);if(a>8&&b>8)zoom(a/b,(now[0]+other[0])/2,(now[1]+other[1])/2)}fingers.set(e.pointerId,now)});
for(const k of['pointerup','pointercancel'])view.addEventListener(k,e=>fingers.delete(e.pointerId));
view.addEventListener('contextmenu',e=>e.preventDefault());view.addEventListener('dblclick',whole);
view.addEventListener('wheel',e=>{e.preventDefault();zoom(Math.exp(Math.max(-100,Math.min(100,e.deltaY*(e.deltaMode===1?30:1)))*.0016),e.clientX,e.clientY)},{passive:false});
view.addEventListener('keydown',e=>{const k={ArrowLeft:()=>spin(20,0),ArrowRight:()=>spin(-20,0),ArrowUp:()=>spin(0,20),ArrowDown:()=>spin(0,-20),'+':()=>zoom(.8,view.clientWidth/2,view.clientHeight/2),'-':()=>zoom(1.25,view.clientWidth/2,view.clientHeight/2),f:whole}[e.key];if(k){e.preventDefault();k()}});
view.addEventListener('webglcontextlost',e=>e.preventDefault());view.addEventListener('webglcontextrestored',()=>location.reload());
const button=(t,f)=>{const b=document.createElement('button');b.type='button';b.textContent=t;b.onclick=()=>f(b);$('bar').append(b);return b};
button(W[0],whole);button(W[1],()=>turn(-Math.PI/2,0));button(W[2],()=>turn(-Math.PI/2,Math.PI/2));button(W[3],()=>turn(0,0));
const lit=(b,on)=>b.setAttribute('aria-pressed',on);
if(edgeCount){lit(button(W[4],b=>{showEdges=!showEdges;lit(b,showEdges);draw()}),true);lit(button(W[5],b=>{wire=!wire;lit(b,wire);draw()}),false)}
const cuts=$('cut'),nav=$('bar'),above=()=>{const low=innerHeight<480&&innerWidth>600;cuts.style.bottom=low?'auto':innerHeight-nav.getBoundingClientRect().top+8+'px';cuts.style.top=low?'10px':'auto';cuts.style.margin=low?'0 10px 0 auto':'auto'},
place=()=>{along.forEach((b,i)=>lit(b,i===axis));where.textContent=axis<0?'':(part*M.size[axis]).toLocaleString(lang,{maximumFractionDigits:1})+' mm';draw()};
const small=(t,f,label)=>{const b=document.createElement('button');b.type='button';b.textContent=t;if(label){b.title=label;b.setAttribute('aria-label',label)}b.onclick=()=>{f(b);place()};cuts.append(b);return b};
const along=['X','Y','Z'].map((t,i)=>small(t,()=>{axis=i;flip=axes()[2][i]<0}));
const slide=document.createElement('input');slide.type='range';slide.min=0;slide.max=1000;slide.value=500;slide.setAttribute('aria-label',W[6]);slide.oninput=()=>{part=slide.value/1000;place()};cuts.append(slide);
const where=document.createElement('output');cuts.append(where);small('⇄',()=>{flip=!flip},W[7]);
lit(button(W[6],b=>{axis=axis<0?1:-1;flip=axis>0&&axes()[2][1]<0;cuts.style.display=axis<0?'none':'flex';lit(b,axis>=0);above();place()}),false);
addEventListener('resize',()=>{const f=room();dist*=f/fit;fit=f;above();draw()});dark.addEventListener('change',draw);whole()})();
</script></body></html>
)html";
} // namespace

std::string pageBytes(const Mesh& mesh) {
    if (mesh.triangles.empty()) return {};
    double size[3], longest = 0;
    for (int k = 0; k < 3; ++k) longest = std::max(longest, size[k] = double(mesh.max[k]) - double(mesh.min[k]));
    if (!(longest > 0)) return {};
    const double step = longest / 65535;
    const auto place = [&](const float* p, std::uint16_t* to) { for (int k = 0; k < 3; ++k) to[k] = std::uint16_t(std::clamp(std::lround((double(p[k]) - double(mesh.min[k])) / step), 0l, 65535l)); };

    std::vector<std::uint16_t> corners;
    std::vector<std::uint32_t> index;
    index.reserve(mesh.triangles.size());
    std::unordered_map<Corner, std::uint32_t, CornerHash> known;
    known.reserve(mesh.triangles.size() / 2);
    auto bodies = mesh.bodies;
    if (bodies.empty()) { MeshBody all; all.count = int(mesh.triangles.size()); bodies.push_back(all); } // a file with nothing but triangles
    std::string list;
    char text[200];
    for (const auto& b : bodies) {
        const size_t from = index.size(), end = std::min(size_t(b.first) + size_t(b.count), mesh.triangles.size());
        for (size_t i = size_t(b.first); i + 2 < end; i += 3) {
            std::uint32_t t[3];
            for (size_t k = 0; k < 3; ++k) {
                Corner c;
                place(mesh.triangles[i + k].p, c.data());
                for (size_t n = 0; n < 3; ++n) c[n + 3] = std::uint16_t(std::int16_t(std::lround(std::clamp(double(mesh.triangles[i + k].n[n]), -1.0, 1.0) * 127) * 258)); // so coarse that neighbours agree
                const auto [at, fresh] = known.try_emplace(c, std::uint32_t(corners.size() / 6));
                if (fresh) corners.insert(corners.end(), c.begin(), c.end());
                t[k] = at->second;
            }
            if (t[0] != t[1] && t[1] != t[2] && t[2] != t[0]) index.insert(index.end(), t, t + 3);
        }
        const Substance& s = substance(b.paint.material);
        std::snprintf(text, sizeof text, "%s{first:%zu,count:%zu,color:[%d/255,%d/255,%d/255],metal:%d,rough:%d/100}", list.empty() ? "" : ",", from, index.size() - from,
            int(std::lround(b.paint.color[0] * 255)), int(std::lround(b.paint.color[1] * 255)), int(std::lround(b.paint.color[2] * 255)), s.metal > 0.5f ? 1 : 0, int(std::lround(s.rough * 100)));
        list += text;
    }
    std::vector<std::uint16_t> edges;
    edges.reserve(mesh.segments.size() * 6);
    for (const auto& s : mesh.segments) {
        std::uint16_t e[6];
        place(s.a, e);
        place(s.b, e + 3);
        if (std::memcmp(e, e + 3, 6) != 0) edges.insert(edges.end(), e, e + 6);
    }
    // Whole numbers, because a comma may stand in others: micrometres, and a millionth of them for the step.
    std::snprintf(text, sizeof text, "const M={size:[%lld/1e3,%lld/1e3,%lld/1e3],step:%lld/1e12,bodies:[", std::llround(size[0] * 1e3), std::llround(size[1] * 1e3), std::llround(size[2] * 1e3), std::llround(step * 1e12));
    std::string page = kHead;
    page += text + list + "],corners:'" + base64(corners) + "',index:'" + base64(index) + "',edges:'" + base64(edges) + "'};";
    return page + kTail;
}

} // namespace tabcad
