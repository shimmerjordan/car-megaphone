/* 出击：白蓝机甲站在机库里，背后是强光。背景动起来时，踩得越深，眼睛、推进器和背光越亮，火星越多；回收能量时变绿 */
'use strict';
Theme('titan', Object.assign(skinned('armor'), {
  name: '出击', tip: '机甲站在机库里，背后是强光', color: '#7fe9ff',
  wall: {
    pic: 'wall.webp', map: 'map.webp', glow: 'glow.webp', pan: .0125, over: .024, focus: .42, k: 0,
    /* x：刚挂上挡、刚踩下去的那一下；y：发动机在转 */
    set(D, t, dt) { const p = Math.max(0, D.pw.on ? D.pw.k : 0); this.f = this.f == null ? p : this.f + (p - this.f) * (1 - Math.exp(-dt / 1.2)); this.k = Math.max(p - this.f, this.k * Math.exp(-dt / .5)); return [Math.min(1, this.k * 2.2), D.engOn ? 1 : 0, 0, 0]; },
    fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*AS;float pw=max(uA.y,0.),re=smoothstep(.0,.25,-uA.y),beat=.5+.5*sin(uT*.8);
vec3 hot=mix(vec3(.30,.86,1.),vec3(.35,1.,.62),re);
c*=.90+.05*beat+.10*pw;
float far=1.-b.b;
float f=fog(vec2(s.x*1.5-uT*.045,s.y*2.1+uT*.10));c+=vec3(.42,.58,.76)*f*f*.55*far*(.35+.65*smoothstep(.15,1.,p.y));
c+=vec3(.55,.78,1.)*g.b*(.02+.10*beat+.34*pw+.45*uC.x);
float sw=fract(q.x*.55+q.y*.20-uT*.085);c+=c*smoothstep(.055,.0,abs(sw-.5))*1.1*b.b;
float eye=.55+.25*sin(uT*1.7)+.75*pw+.8*uC.x+.5*uB.z;c+=hot*(a.b*eye+g.r*eye*.42);
float jet=(.25+1.35*max(pw,re)+.6*uC.x)*(.82+.18*sin(uT*31.+q.y*60.));c+=hot*(b.g*jet+g.g*jet*.55);
vec2 e=vec2(s.x*1.0,s.y);float up=uT*(.22+.7*pw);
float k=dots(e,7.,vec2(sin(uT*.4)*.3,up*1.5),.055)+dots(e+4.1,12.,vec2(-uT*.12,up*2.6),.07)*.7+dots(e+9.7,19.,vec2(uT*.2,up*4.),.10)*.45*step(.05,pw);
c+=mix(vec3(1.,.62,.26),hot,re)*k*(.35+.9*pw)*smoothstep(.05,.55,p.y);
return c;}`
  }
}));
