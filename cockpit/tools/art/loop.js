/* 画会动的背景，给 loop.py 用，不进安装包。一张画，加一张小图（写着每一处的远近、会不会飘、灯在哪、哪里是湿地面），用着色器让它动。
   Loop(W, H) 交回 {use(主题), draw(秒)}：period 秒一个来回，头尾接得上。镜头的移动本来就是这么长一圈；别的（雾、雨、火星、闪灯）各有各的快慢，
   就在开头 blend 秒里从“接着上一圈往下演”慢慢换成“从头演”。 */
'use strict';
const FX = {};
function Loop(W, H) {
  const canvas = document.createElement('canvas'); canvas.width = W; canvas.height = H;
  const gl = canvas.getContext('webgl', {alpha: false, antialias: false, depth: false, stencil: false, preserveDrawingBuffer: true}), me = {};
  /* vP 是画面上的位置，左上角是 (0,0)。取出来的时候第一行就是最上面一行，所以这里上下是倒着画的 */
  const VS = 'attribute vec2 aQ;varying vec2 vP;void main(){vP=aQ*.5+.5;gl_Position=vec4(aQ,0.,1.);}';
  const HEAD = `precision highp float;varying vec2 vP;uniform sampler2D uPic,uMap,uGlow;uniform vec2 uPan,uZoom,uSize;uniform vec4 uC;uniform float uT,uWind,uFoc;
#define AS (uSize.x/uSize.y)
float h1(vec2 p){p=fract(p*vec2(123.34,456.21));p+=dot(p,p+45.32);return fract(p.x*p.y);}
float n2(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(h1(i),h1(i+vec2(1.,0.)),f.x),mix(h1(i+vec2(0.,1.)),h1(i+vec2(1.,1.)),f.x),f.y);}
float fog(vec2 p){return n2(p)*.55+n2(p*2.1+7.3)*.3+n2(p*4.3+1.7)*.15;}
vec3 pic(vec2 p){return texture2D(uPic,p).rgb;}
vec3 mA(vec2 p){return texture2D(uMap,vec2(p.x,clamp(p.y,.002,.998)*.5)).rgb;}
vec3 mB(vec2 p){return texture2D(uMap,vec2(p.x,.5+clamp(p.y,.002,.998)*.5)).rgb;}
float rain(vec2 p,float s,float v,float k){p.x+=p.y*v;vec2 g=vec2(p.x*s,p.y*k);float c=floor(g.x),r=h1(vec2(c,3.7));g.y-=uT*(2.2+1.4*r)*k*.62+r*19.;float q=h1(vec2(c,floor(g.y))),y=fract(g.y);return step(.55,q)*smoothstep(.16,.0,abs(fract(g.x)-.5))*smoothstep(.0,.30,y)*smoothstep(.42,.30,y);}
float lum(vec3 c){return dot(c,vec3(.3,.59,.11));}
/* 从 (x0,y0) 到 (x1,y1) 的一块，边上 e 那么宽慢慢没有 */
float box(vec2 p,vec4 b,float e){vec2 d=min(p-b.xy,b.zw-p);return smoothstep(0.,e,d.x)*smoothstep(0.,e*AS,d.y);}
/* 一团光：离 o 多远，r 是多大 */
float glow(vec2 p,vec2 o,float r){vec2 d=(p-o)*vec2(AS,1.)/r;return exp(-dot(d,d));}
/* 靠边的地方不挪，不然会露出画的边 */
float rim(vec2 p){vec2 d=min(p,1.-p);return smoothstep(0.,.03,d.x)*smoothstep(0.,.05,d.y);}
/* 云往一边飘：两份错开半拍轮着用，一份跳回去的时候看的是另一份。P 秒一轮，要能整除 period */
vec3 flow(vec2 q,vec2 d,float P){float a=fract(uT/P),b=fract(a+.5);d*=rim(q);return mix(pic(q-d*(a-.5)),pic(q-d*(b-.5)),abs(1.-2.*a));}
/* 一格一格各自明暗，n 是几格，v 是多快。回 0 到 1 */
float cell(vec2 p,vec2 n,float v){vec2 i=floor(p*n);return .5+.5*sin(uT*v*(.5+h1(i))+h1(i+5.)*6.28);}
float dots(vec2 p,float s,vec2 v,float r0){p=p*s+v;vec2 i=floor(p),f=fract(p)-.5;float r=h1(i);vec2 o=(vec2(h1(i+3.1),h1(i+7.7))-.5)*.72;return step(.62,r)*smoothstep(r0,0.,length(f-o))*(.55+.45*sin(uT*(1.3+4.*r)+r*40.));}
`;
  const TAIL = `
void main(){vec2 p=vP,z=(p-.5)*uZoom+.5,q=z;vec3 a=mA(q);q=z+uPan*(a.r-uFoc);a=mA(q);q=z+uPan*(a.r-uFoc);a=mA(q);
q+=a.g*uWind*.0042*vec2(sin(uT*1.9+q.y*17.+q.x*9.)+.5*sin(uT*3.3+q.y*31.),.45*sin(uT*1.6+q.x*23.));
vec3 b=mB(q);if(b.r>.01){float w=n2(vec2(q.x*34.,q.y*95.-uT*1.1))-.5;q+=b.r*vec2(w*.0062,w*.0030);}
gl_FragColor=vec4(fx(p,q,pic(q),a,b,texture2D(uGlow,q).rgb),1.);}`;
  const sh = (t, s) => { const x = gl.createShader(t); gl.shaderSource(x, s); gl.compileShader(x); if (!gl.getShaderParameter(x, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(x)); return x; };
  const open = u => new Promise((ok, no) => { if (!u) return ok(null); const i = new Image(); i.onload = () => ok(i); i.onerror = () => no(new Error('打不开 ' + u)); i.src = u; });
  let U = {}, d = null, cut = [1, 1];
  me.use = async function (id) {
    d = Object.assign({pan: 0, over: 0, focus: .5, wind: .5, c: [0, 0, 0, 0], period: 8, blend: 1.5}, FX[id]); const got = await Promise.all([open(d.pic), open(d.map), open(d.glow)]);
    const p = gl.createProgram(); gl.attachShader(p, sh(gl.VERTEX_SHADER, VS)); gl.attachShader(p, sh(gl.FRAGMENT_SHADER, HEAD + d.fx + TAIL)); gl.linkProgram(p); gl.useProgram(p);
    U = {}; for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const u = gl.getActiveUniform(p, i); U[u.name] = gl.getUniformLocation(p, u.name); }
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW); const at = gl.getAttribLocation(p, 'aQ'); gl.enableVertexAttribArray(at); gl.vertexAttribPointer(at, 2, gl.FLOAT, false, 0, 0);
    got.forEach((m, i) => { gl.activeTexture(gl.TEXTURE0 + i); gl.bindTexture(gl.TEXTURE_2D, gl.createTexture()); gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1); gl.pixelStorei(gl.UNPACK_COLORSPACE_CONVERSION_WEBGL, gl.NONE); if (m) gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, m); else gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, 1, 2, 0, gl.RGB, gl.UNSIGNED_BYTE, new Uint8Array(i === 1 ? [128, 0, 0, 0, 0, 0] : 6)); for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, k, v); });
    const r = got[0].width / got[0].height * H / W; cut = r > 1 ? [1 / r, 1] : [1, r]; gl.uniform1i(U.uPic, 0); if (U.uMap) gl.uniform1i(U.uMap, 1); if (U.uGlow) gl.uniform1i(U.uGlow, 2); gl.viewport(0, 0, W, H); return {period: d.period, blend: d.blend};
  };
  function pass(t) {
    const w = t / d.period * 2 * Math.PI, z = 1 - 2 * d.over, f = (n, x) => { if (U[n]) gl.uniform1f(U[n], x); }, f2 = (n, x, y) => { if (U[n]) gl.uniform2f(U[n], x, y); };
    f('uT', t + (d.from || 0)); f('uFoc', d.focus); f('uWind', d.wind); f2('uSize', W, H); f2('uPan', Math.sin(w) * d.pan, Math.sin(w * 2) * d.pan * .35); f2('uZoom', z * cut[0], z * cut[1]); if (U.uC) gl.uniform4f(U.uC, d.c[0], d.c[1], d.c[2], d.c[3]); gl.drawArrays(gl.TRIANGLES, 0, 3);
  }
  me.draw = function (t) { gl.disable(gl.BLEND); if (t >= d.blend) return pass(t); pass(t + d.period); const k = t / d.blend, a = k * k * (3 - 2 * k); gl.enable(gl.BLEND); gl.blendColor(0, 0, 0, a); gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA); pass(t); };
  const buf = new Uint8Array(W * H * 4); me.take = () => { gl.readPixels(0, 0, W, H, gl.RGBA, gl.UNSIGNED_BYTE, buf); return buf; };
  return me;
}

/* ---- 各个主题怎么动。c 是画里的颜色，a、b 是小图的上半张和下半张，g 是光晕 */
const own = (id, o) => { FX[id] = Object.assign({pic: '/web/art/' + id + '/wall.webp', map: '/tools/art/loop/' + id + '-map.webp', glow: '/tools/art/loop/' + id + '-glow.webp'}, o); };
/* 机库：背后的强光一明一暗，眼睛和推进器跟着，火星往上飘，机身上慢慢扫过一道光 */
own('titan', {pan: .0125, over: .024, focus: .42, fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float beat=.5+.5*sin(uT*.8);vec3 hot=vec3(.30,.86,1.);
c*=.92+.06*beat;float far=1.-b.b,f=fog(vec2(s.x*1.5-uT*.045,s.y*2.1+uT*.10));c+=vec3(.42,.58,.76)*f*f*.5*far*(.35+.65*smoothstep(.15,1.,p.y));
c+=vec3(.55,.78,1.)*g.b*(.06+.16*beat);float sw=fract(q.x*.55+q.y*.20-uT*.085);c+=c*smoothstep(.055,.0,abs(sw-.5))*1.1*b.b;
float eye=.75+.3*sin(uT*1.7);c+=hot*(a.b*eye+g.r*eye*.42);float jet=(.5+.25*beat)*(.9+.1*sin(uT*9.+q.y*40.));c+=hot*(b.g*jet+g.g*jet*.55);
float k=dots(s,7.,vec2(sin(uT*.4)*.3,uT*.5),.055)+dots(s+4.1,12.,vec2(-uT*.12,uT*.9),.07)*.7;c+=vec3(1.,.62,.26)*k*.6*smoothstep(.05,.55,p.y);return c;}`});
/* 红灯长廊：两边的灯管一根接一根亮过去，湿地面晃着光，尾灯微微亮，雾在地上飘 */
own('rouge', {pan: .0125, over: .024, focus: .55, c: [.365, .475, 0, 0], fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float back=1.-b.b,on=.94+.06*sin(uT*2.3);
float z=log(abs(q.x-uC.y)+.03)*1.5,w=fract(z-uT*.28),run=smoothstep(.45,.95,w)*smoothstep(1.,.96,w)*.8;
c*=1.+run*(.8*b.g+.6*b.r+.25*back);c+=vec3(1.,.12,.17)*(b.g*(.10+.30*run)*on+g.g*(.05+.18*run)*on);
float sw=fract(q.x*.8+q.y*.25-uT*.10);c+=c*b.b*smoothstep(.09,.0,abs(sw-.5))*.6;
float lamp=.42+.10*sin(uT*1.1);c+=vec3(1.,.10,.07)*(a.b*lamp*1.2+g.r*lamp*.62);
float f=fog(vec2(s.x*1.3-uT*.06,s.y*3.+uT*.015)),low=smoothstep(.45,1.,p.y);c+=vec3(.58,.07,.11)*f*f*(.60*low+.16)*(.30+.70*back);
float k=dots(s,6.,vec2(uT*.06,uT*.05),.040)+dots(s+3.7,11.,vec2(-uT*.09,uT*.08),.055)*.7;c+=vec3(1.,.42,.40)*k*.36;return c;}`});
/* 雨夜的霓虹街：雨一直下，招牌一明一暗，有几块偶尔闪一下，地上的倒影在晃 */
own('rider', {pan: .018, over: .028, focus: .5, fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float back=1.-b.b;
float id=floor(q.x*9.)+floor(q.y*5.)*13.,fl=.86+.14*sin(uT*(1.5+3.*h1(vec2(id,2.)))+id)-.6*step(.985,h1(vec2(floor(uT*7.),id)));
c*=1.-b.g*(1.-fl)*.6;c+=c*b.g*(.35*fl+.1)+mix(vec3(.10,.55,1.),vec3(1.,.15,.62),smoothstep(.3,.7,n2(q*vec2(7.,4.)+3.)))*g.g*(.12+.10*fl);
c+=vec3(.80,.95,1.)*(a.b*.9+g.r*.5);
float k=rain(s,58.,.14,1.7)*.5*back+rain(s+3.1,95.,.147,2.6)*.35*back+rain(s+7.7,30.,.13,1.05)*.42;c+=vec3(.55,.74,.95)*k*.34;
float m=fog(vec2(s.x*1.2-uT*.09,s.y*2.4));c+=vec3(.14,.20,.42)*m*m*.55*back*smoothstep(.2,.9,p.y);return c;}`});
/* 下面这些没有小图，哪里动直接按位置和颜色来定 */
const plain = (id, o) => { FX[id] = Object.assign({pic: '/web/art/' + id + '/wall.webp'}, o); }, scene = (id, w, h, o) => { FX[id] = Object.assign({pic: '/web/art/' + id + '/scene.webp', size: [w, h]}, o); };
/* 海边大道：晚霞在飘，海面闪着光，椰树叶子轻轻晃，楼上的窗一明一暗 */
plain('coast', {fx: `float palm(vec2 p){return max(max(max(glow(p,vec2(.27,.05),.17),glow(p,vec2(.355,.15),.14)),max(glow(p,vec2(.40,.28),.08),glow(p,vec2(.63,.17),.13))),max(glow(p,vec2(.70,.08),.16),glow(p,vec2(.02,.0),.15)));}
vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float m=palm(p);vec2 u=q+m*vec2(.0030*sin(uT*1.571+q.y*26.+q.x*14.),.0022*sin(uT*.785+q.x*40.));c=pic(u);
vec3 k=flow(u,vec2(.011,.0015),4.);c=mix(c,k,smoothstep(.40,.34,p.y)*smoothstep(.66,.55,p.x)*smoothstep(.36,.5,lum(c))*smoothstep(.36,.5,lum(k)));
float sea=box(p,vec4(-.1,.405,.30,.60),.012)*step(p.y,.575-p.x*.33)*smoothstep(.45,.3,lum(c)),w=n2(vec2(s.x*42.+sin(uT*.8+p.y*90.)*.6,p.y*260.-uT*1.3));c+=vec3(1.,.55,.50)*sea*(smoothstep(.70,.92,w)*.42+smoothstep(.72,.95,n2(vec2(s.x*90.,p.y*420.+uT*1.7)))*glow(p,vec2(.27,.43),.16)*.9);
c+=vec3(1.,.50,.36)*glow(p,vec2(.285,.385),.22)*(.10+.07*sin(uT*.785));float win=smoothstep(.70,.74,p.x)*smoothstep(.60,.56,p.y)*smoothstep(.55,.75,lum(c));c*=1.+win*(cell(p-vec2(.0,.02),vec2(26.,11.),1.3)-.5)*.34;
c+=vec3(1.,.72,.62)*(dots(s,5.,vec2(uT*.10,uT*.05),.035)+dots(s+3.3,9.,vec2(uT*.16,-uT*.04),.05)*.6)*.4*smoothstep(.95,.5,p.y);return c;}`});
/* 驾驶舱外的城市：楼里的灯一格一格亮灭，路边的光带往远处跑，天上的光柱在走，台面上的灯在闪 */
plain('suit', {fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){float l=lum(c),sat=max(c.r,max(c.g,c.b))-min(c.r,min(c.g,c.b));
float nb=.25*(lum(pic(q+vec2(.0047,.004)))+lum(pic(q-vec2(.0047,.004)))+lum(pic(q+vec2(.002,-.0125)))+lum(pic(q-vec2(.002,-.0125)))),city=min(1.,box(p,vec4(-.1,.12,.022,.64),.004)+box(p,vec4(.20,.16,.328,.61),.004)+box(p,vec4(.338,.22,.408,.60),.004)+box(p,vec4(.436,.26,.475,.42),.004)+box(p,vec4(.612,.50,.768,.66),.004)+box(p,vec4(.770,.24,.872,.62),.004)+box(p,vec4(.874,.37,.895,.63),.004)+box(p,vec4(.902,.30,1.1,.63),.004))*smoothstep(.02,.08,l-nb)*smoothstep(.36,.20,sat);c*=1.+city*(cell(p,vec2(120.,45.),1.1)-.62)*.85;
float cy=smoothstep(.06,.22,min(c.g,c.b)-c.r),r=length((p-vec2(.53,.42))*vec2(AS,1.)),run=smoothstep(.62,.98,fract(log(r+.02)*1.1+uT*.25))*smoothstep(1.,.985,fract(log(r+.02)*1.1+uT*.25));c*=1.+cy*(run*1.1-.12)*step(p.y,.80);
float ray=exp(-pow((p.x-.6155)*260.,2.))*box(p,vec4(.5,.06,.7,.40),.02);c+=vec3(1.,.80,.62)*ray*(.25+.9*pow(.5+.5*sin(p.y*26.+uT*3.927),6.));
c+=vec3(.80,.86,1.)*(glow(p,vec2(.152,.165),.12)*(.12+.07*sin(uT*1.571))+glow(p,vec2(.862,.19),.12)*(.12+.07*sin(uT*1.571+2.)))+vec3(1.,.72,.42)*glow(p,vec2(.588,.36),.09)*(.16+.08*sin(uT*2.356));
float pan=max(box(p,vec4(.195,.84,.285,.98),.004),box(p,vec4(.715,.84,.805,.98),.004))*smoothstep(.02,.12,c.g-c.r);c*=1.+pan*(step(.45,h1(vec2(floor(p.y*90.),floor(uT*2.+h1(vec2(floor(p.y*90.),1.))*4.))))*1.1-.5);
float key=max(box(p,vec4(.335,.83,.362,.90),.003),box(p,vec4(.64,.83,.666,.90),.003));c*=1.+key*.45*sin(uT*1.571-p.y*50.);c*=1.+glow(p,vec2(.235,.69),.05)*.7*pow(.5+.5*sin(uT*3.1416),4.)+glow(p,vec2(.762,.69),.05)*.7*pow(.5+.5*sin(uT*3.1416+1.6),4.);
vec3 k=flow(q,vec2(.008,0.),4.);c=mix(c,k,smoothstep(.115,.07,p.y)*(1.-box(p,vec4(.34,-.1,.67,.10),.01)));return c;}`});
/* 烛光圣堂：蜡烛在跳，彩窗上光走过去，窗外的火光翻着，火星往上飘 */
plain('grim', {fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float id=floor(p.x*77.),row=max(box(p,vec4(.335,.655,.445,.725),.004),box(p,vec4(.555,.655,.662,.725),.004)),up=smoothstep(.715,.665,p.y);
float fl=.5+.28*sin(uT*7.07+id*2.3)+.22*sin(uT*11.78+id*4.1);vec3 f=pic(q+row*up*vec2(.0022*sin(uT*5.5+id*1.7+p.y*60.),.0045*(fl-.4)));c=mix(c,f,row);c*=1.+row*smoothstep(.5,.8,lum(c))*(fl-.5)*.5;
float sky=max(box(p,vec4(.338,.235,.404,.655),.004),max(box(p,vec4(.415,.285,.585,.655),.004),box(p,vec4(.596,.235,.662,.655),.004)));vec3 k=flow(q,vec2(.006,-.010),4.);c=mix(c,k,sky*smoothstep(.20,.34,lum(c))*smoothstep(.20,.34,lum(k)));
float fire=fog(vec2(s.x*6.-uT*.1,s.y*7.+uT*.55));c+=vec3(1.,.42,.10)*sky*smoothstep(.30,.64,p.y)*fire*fire*.50;c+=vec3(1.,.50,.14)*(glow(p,vec2(.40,.69),.20)+glow(p,vec2(.60,.69),.20))*(.06+.05*sin(uT*3.927)+.03*sin(uT*8.64));
float win=max(box(p,vec4(.338,.10,.404,.225),.004),max(box(p,vec4(.415,.06,.585,.275),.004),box(p,vec4(.596,.10,.662,.225),.004)));c*=1.+win*(.65*pow(.5+.5*sin((p.x*1.1+p.y*.7)*16.-uT*1.571),3.)+.10*cell(p,vec2(150.,56.),2.2));
c*=1.+(1.-max(sky,win))*smoothstep(.18,.45,c.r-c.b)*smoothstep(.10,.25,abs(p.x-.5))*.22*sin(uT*1.571+p.x*9.);
c+=vec3(1.,.52,.16)*(dots(s,6.,vec2(sin(uT*.785)*.25,uT*.5),.05)+dots(s+4.1,11.,vec2(-uT*.12,uT*.9),.065)*.75)*.85;return c;}`});
/* 卡丁赛场：彩旗在飘，看台上的人在欢呼，太阳的光在转，彩纸往下落 */
plain('kart', {fx: `vec2 flag(vec2 p,vec4 b,float n){float x=clamp((p.x-b.x)/(b.z-b.x),0.,1.),h=(b.w-b.y)*.26*x,m=step(b.x,p.x)*smoothstep(b.z+.005,b.z+.001,p.x)*smoothstep(b.y+h-.022,b.y+h-.012,p.y)*smoothstep(b.w-h+.022,b.w-h+.012,p.y)*x,w=x*n-uT*4.712;return m*vec2(sin(w),cos(w));}
float vivid(vec3 c){return smoothstep(.54,.62,max(c.r,max(c.g,c.b))-min(c.r,min(c.g,c.b)));}
vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.),f=flag(p,vec4(.016,.05,.140,.24),7.)*1.5+flag(p,vec4(.236,.17,.298,.285),6.)+flag(p,vec4(.319,.23,.364,.325),6.)*.7+flag(p,vec4(.364,.26,.396,.32),6.)*.5+flag(p,vec4(.764,.18,.830,.285),6.)+flag(p,vec4(.978,.06,1.05,.245),5.)*1.5+flag(p,vec4(.64,.25,.672,.31),6.)*.5+flag(p,vec4(.613,.27,.64,.325),6.)*.4;
float cr=max(box(p,vec4(.645,.20,.832,.42),.01),max(box(p,vec4(.302,.25,.372,.37),.01),box(p,vec4(.374,.31,.45,.40),.01))),n=p.x>.6?84.:110.,i=floor(p.x*n)+floor(p.y*18.)*7.;cr*=smoothstep(.12,.3,max(c.r,max(c.g,c.b))-min(c.r,min(c.g,c.b)))*(1.-min(1.,length(f)*9.));
vec3 v=pic(q+vec2(0.,f.x*.0085));c=pic(q+vec2(0.,cr*.0055*max(0.,sin(uT*6.283+h1(vec2(i,3.))*6.28))));c=mix(c,v,step(.001,length(f))*max(max(vivid(c),vivid(v)),max(smoothstep(.34,.24,lum(c)),smoothstep(.34,.24,lum(v)))));c*=1.-f.y*.18*vivid(c);
vec2 d=(p-vec2(.453,.14))*vec2(AS,1.);float sky=smoothstep(.02,.22,c.b-c.r)*smoothstep(.36,.16,p.y)*step(.35,c.g);c+=vec3(1.,.96,.72)*sky*smoothstep(.0,.9,sin(atan(d.y,d.x)*12.+uT*.785))*smoothstep(.75,.08,length(d))*.20;
vec3 k=flow(q,vec2(.007,0.),4.);float cl=smoothstep(.72,.86,min(c.r,min(c.g,c.b)))*box(p,vec4(.22,.08,.52,.27),.02)*step(.6,min(k.r,k.b));c=mix(c,k,cl*.9);
for(int j=0;j<3;j++){float z=7.+float(j)*4.;vec2 u=s*z+vec2(sin(uT*1.571+float(j)*2.)*.35,-uT*(.5+.25*float(j)))+float(j)*3.7,e=floor(u),o=fract(u)-.5;float h=h1(e);o-=(vec2(h1(e+3.1),h1(e+7.7))-.5)*.7;float t=uT*(2.+3.*h)+h*40.;o*=mat2(cos(t),sin(t),-sin(t),cos(t));float q0=step(.80,h)*smoothstep(.055,.04,abs(o.x))*smoothstep(.10,.085,abs(o.y)*(1.+1.2*abs(sin(t*1.3))));vec3 col=h<.85?vec3(1.,.36,.55):h<.90?vec3(1.,.80,.20):h<.95?vec3(.25,.72,1.):vec3(.45,.85,.35);c=mix(c,col,q0*.9*smoothstep(.75,.55,p.y));}
return c;}`});
/* 方块世界：草叶一格一格地摆，灯笼和太阳一明一暗，绿色的小方块往上飘 */
plain('block', {fx: `float sq(vec2 p,float s,vec2 v,float r){vec2 u=p*s+v,i=floor(u),f=fract(u)-.5;float h=h1(i);vec2 o=floor((vec2(h1(i+3.1),h1(i+7.7))-.5)*.7*16.)/16.,d=abs(f-o);return step(.72,h)*step(max(d.x,d.y),r)*step(.25,fract(uT*(.18+.2*h)+h*9.));}
vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.),px=vec2(1./480.,1./180.);float green=step(c.r*1.12,c.g)*step(c.b*1.25,c.g);
float side=p.x<.5?step(p.y,.335+(.45-p.x)*1.04):step(p.y,.335+(p.x-.55)*1.04),grass=step(.33,p.y)*side,leaf=step(p.y,.24);float w=floor(sin(uT*1.571+floor(p.x*40.)*.9+floor(p.y*12.)*.7)*1.49+.5);
vec2 u=q;u.x+=px.x*w*grass*step(fract(p.y*15.),.55);u.x+=px.x*floor(sin(uT*.785+floor(p.y*22.)*.8)*1.2+.5)*leaf*green;vec3 k=pic(u);float g2=step(k.r*1.10,k.g)*step(k.b*1.2,k.g);c=mix(c,k,max(grass,leaf*green)*g2*green);
c*=1.+grass*green*(cell(p,vec2(96.,36.),1.2)-.5)*.14;c+=vec3(1.,.78,.36)*(glow(p,vec2(.895,.11),.13)*(.20+.09*sin(uT*2.356))+glow(p,vec2(.299,.205),.08)*(.18+.09*sin(uT*2.356+2.))+glow(p,vec2(.629,.235),.06)*(.16+.08*sin(uT*2.356+4.)))+vec3(1.,.95,.70)*glow(p,vec2(.606,.06),.22)*(.14+.08*sin(uT*.785));
float o1=sq(s,7.,vec2(.0,uT*.375),.028),o2=sq(s+4.3,11.,vec2(.3,uT*.75),.040);float y=.5+.5*sin(uT*3.1+p.x*40.);c=mix(c,mix(vec3(.55,.95,.20),vec3(.95,1.,.35),y),(o1+o2*.8)*smoothstep(.98,.7,p.y)*.9);return c;}`});
/* 萌猫：云左右晃，树软软地抖，小猫摇尾巴，粉色的小泡泡往上飘 */
scene('cat', 1280, 602, {fx: `float tail(vec2 p,vec2 o){return glow(p,o,.030);}
vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float sky=smoothstep(.31,.25,p.y),w=uT*.785,tr=box(p,vec4(-.1,.31,.36,.78),.05)+box(p,vec4(.54,.34,1.1,.56),.03)+box(p,vec4(.43,.40,.52,.55),.02);
vec2 u=q+rim(p)*(vec2(.0085*sin(w+p.x*3.),.006*sin(w*2.+p.x*5.))*sky+tr*vec2(.0026*sin(uT*1.571+p.x*9.+p.y*6.),.0032*sin(uT*1.571+p.x*13.)));
float tl=tail(p,vec2(.163,.70))-tail(p,vec2(.271,.665))+tail(p,vec2(.561,.577))-tail(p,vec2(.962,.65));u.x+=.0085*tl*sin(uT*3.1416);c=pic(u);
c+=vec3(1.,.97,.90)*sky*.05*sin(w);float k=dots(s,4.,vec2(sin(w)*.2,uT*.25),.11)+dots(s+2.7,6.5,vec2(-sin(w)*.25,uT*.5),.12)*.8+dots(s+6.1,10.,vec2(.1,uT*.625),.14)*.6;c=mix(c,mix(vec3(1.,.74,.84),vec3(1.),.5+.5*sin(p.x*30.+p.y*17.)),clamp(k,0.,1.)*.75);return c;}`});
/* 水墨远山：雾在山间走，月亮边上有薄云过去，水面晃着，几点流萤 */
scene('jade', 1280, 602, {fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float road=smoothstep(-.012,-.002,p.y-.894+p.x*.405)*step(p.x,.93+.085*(p.y-.62)),water=smoothstep(.60,.66,p.y)*(1.-road)*(1.-box(p,vec4(.268,.5,.325,.72),.012))*rim(p);
vec2 u=q+water*vec2(.0035*sin(p.y*150.-uT*2.356)+.002*sin(p.y*70.+uT*1.571),0.);float bird=box(p,vec4(.28,.18,.47,.27),.02);u+=bird*vec2(.010*sin(uT*.785),.004*sin(uT*1.571)+.0035*sin(uT*9.42+floor(p.x*28.)*1.9)*step(.0,1.));c=pic(u);
float band=smoothstep(.40,.54,p.y)*smoothstep(.70,.58,p.y)*(1.-road*.7),f=fog(vec2(s.x*2.2-uT*.11,s.y*9.+sin(uT*.3)*.3));c=mix(c,vec3(.66,.75,.77),band*smoothstep(.34,.86,f)*.52)*(1.-band*.10);
float moon=glow(p,vec2(.70,.24),.36);c+=vec3(.95,.86,.62)*moon*(.03+.035*sin(uT*.785));float veil=fog(vec2(s.x*1.3-uT*.075,s.y*6.+3.));c=mix(c,vec3(.20,.27,.33),smoothstep(.52,.82,veil)*box(p,vec4(.3,.13,1.1,.36),.06)*.42);
float fl=dots(s,5.,vec2(sin(uT*.785)*.35,cos(uT*.785)*.22),.035)+dots(s+3.9,8.,vec2(cos(uT*.785)*.4,sin(uT*1.571)*.15),.045)*.8;c+=vec3(1.,.84,.38)*fl*smoothstep(.42,.60,p.y)*1.1;return c;}`});
/* 戈壁黄昏：云和尘柱慢慢飘，沙贴着地面吹，远处一层浮尘，高处几颗星在闪 */
scene('offroad', 1152, 716, {fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);vec3 k=flow(q,vec2(.010,-.005),4.);c=mix(c,k,smoothstep(.39,.33,p.y));
float haze=smoothstep(.40,.50,p.y)*smoothstep(.72,.55,p.y),f=fog(vec2(s.x*2.4-uT*.16,s.y*7.));c=mix(c,vec3(.90,.70,.47),haze*smoothstep(.36,.84,f)*.50);
float y=max(.0,p.y-.56),sd=n2(vec2(s.x*(7.-y*6.)-uT*1.6,pow(y+.05,.6)*95.))*smoothstep(.35,.75,n2(vec2(s.x*2.2-uT*.9,p.y*11.+4.)));c+=vec3(.95,.70,.44)*smoothstep(.0,.16,y)*smoothstep(.25,.90,sd)*.19;
c+=vec3(1.,.62,.30)*glow(p,vec2(.29,.47),.24)*(.08+.06*sin(uT*.785));vec2 i=floor(s*46.);float st=step(.955,h1(i))*smoothstep(.16,.0,length(fract(s*46.)-.5))*(.35+.65*sin(uT*(1.+2.*h1(i+2.))+h1(i+9.)*6.28));c+=vec3(.80,.86,1.)*max(0.,st)*smoothstep(.24,.05,p.y);
c+=vec3(1.,.74,.44)*(dots(s,6.,vec2(-uT*.45,sin(uT*.785)*.2),.04)+dots(s+5.,10.,vec2(-uT*.8,.1),.05)*.7)*smoothstep(.40,.60,p.y)*.55;return c;}`});
/* 夜里的赛道：大灯微微晃，灯下飘着水汽，看台上有人拍照，灯牌往前走 */
scene('race', 896, 644, {fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);float bd=box(p,vec4(.372,.552,.470,.598),.002);c=mix(c,pic(vec2(.372+mod(q.x-.372-uT*.015,.0297)+.0005,q.y)),bd);
float L=glow(p,vec2(.86,.17),.17)+glow(p,vec2(.765,.27),.12)*.9+glow(p,vec2(.705,.32),.10)*.8+glow(p,vec2(.665,.36),.08)*.7;float f=fog(vec2(s.x*3.-uT*.10,s.y*4.+uT*.06));c+=vec3(.55,.72,1.)*L*(.02+.035*sin(uT*.785)+.16*(f-.48));
c+=vec3(.16,.30,.72)*smoothstep(.62,.30,p.y)*(f*f*.55-.10)*step(.0,1.);vec2 i=floor(p*vec2(110.,80.));float t=uT*.5+h1(i)*16.,fl=step(.93,h1(i+floor(t)*3.))*smoothstep(.18,.0,fract(t))*smoothstep(.42,.05,length(fract(p*vec2(110.,80.))-.5));c+=vec3(.90,.95,1.)*fl*box(p,vec4(-.1,.45,.33,.58),.02)*1.3;
c+=vec3(.70,.84,1.)*(dots(s,8.,vec2(uT*.12,-uT*.375),.035)+dots(s+3.,14.,vec2(uT*.2,-uT*.625),.05)*.7)*(.15+L*1.2)*smoothstep(.62,.45,p.y);return c;}`});
/* 自选背景自带的那张：海面闪着光，晚霞在飘，几点金色的小光 */
scene('photo', 1920, 720, {over: .03, fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*vec2(AS,1.);vec3 k=flow(q,vec2(.009,0.),4.);c=mix(c,k,smoothstep(.40,.30,q.y)*(1.-box(q,vec4(-.1,.22,.36,.9),.03)));
float sea=smoothstep(.0,.03,q.y-.527)*smoothstep(.02,.10,c.b-c.r*.72),w=n2(vec2(s.x*34.+sin(uT*.785+q.y*70.)*.5,q.y*210.-uT*1.1)),sun=exp(-pow((q.x-.795)*9.,2.));c+=vec3(1.,.80,.56)*sea*(smoothstep(.66,.92,w)*.22+smoothstep(.60,.90,n2(vec2(s.x*70.,q.y*330.+uT*1.5)))*sun*.55);
c+=vec3(1.,.82,.50)*glow(q,vec2(.795,.40),.26)*(.06+.05*sin(uT*.785));c+=vec3(1.,.86,.62)*(dots(s,5.,vec2(uT*.06,uT*.125),.05)+dots(s+2.7,9.,vec2(-uT*.1,uT*.19),.07)*.7)*.55;return c;}`});
