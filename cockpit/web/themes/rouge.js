/* 红夜：红灯长廊，湿地面，一辆坦克 400，旁边站着一位长发的人。
   背景动起来时：踩刹车，画里的尾灯跟着亮；打转向灯，那一侧跟着闪；开车灯，尾灯常亮。车往前走，两边的灯管一根接一根亮过去，跟着真实车速 */
'use strict';
Theme('rouge', Object.assign(skinned('ring'), {
  name: '红夜', tip: '红灯长廊，湿地面映着灯光', color: '#ff3b5c',
  wall: {
    pic: 'wall.webp', map: 'map.webp', glow: 'glow.webp', pan: .0125, over: .024, focus: .55,
    /* x：左右两个尾灯的分界；y：长廊尽头在哪 */
    set() { return [.365, .475, 0, 0]; },
    fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*AS;float v=uA.x,back=1.-b.b,left=step(q.x,uC.x),turn=left*uB.x+(1.-left)*uB.y;
float n=h1(vec2(floor(uT*13.),4.)),bad=step(.965,h1(vec2(floor(uT*.9),9.)))*step(.45,n),on=.94+.06*sin(uT*2.3)-.5*bad;
float z=log(abs(q.x-uC.y)+.03)*1.5,w=fract(z-uRun*.030-uT*.10),run=smoothstep(.55,.95,w)*smoothstep(1.,.97,w)*(.35+.65*smoothstep(.02,.4,v));
c*=1.-g.g*(1.-on)*.7;c*=1.+run*(.8*b.g+.6*b.r+.25*back);c+=vec3(1.,.12,.17)*(b.g*(.10+.30*run)*on+g.g*(.05+.18*run)*on);
float sw=fract(q.x*.8+q.y*.25-uRun*.030-uT*.05);c+=c*b.b*smoothstep(.09,.0,abs(sw-.5))*.75;
float lamp=.10+.42*uB.z+1.15*uA.z;c+=vec3(1.,.10,.07)*(a.b*lamp*1.2+g.r*lamp*.62);c+=vec3(1.,.48,.08)*(a.b*turn*1.0+g.r*turn*.42);
c+=vec3(.95,.93,1.)*g.r*uB.w*.35;
float f=fog(vec2(s.x*1.3-uT*.06,s.y*3.+uT*.015)),low=smoothstep(.45,1.,p.y);c+=mix(vec3(.55,.05,.10),vec3(.8,.22,.18),uA.z)*f*f*(.60*low+.16)*(.30+.70*back);
float k=dots(s,6.,vec2(uT*.06,uT*.05),.040)+dots(s+3.7,11.,vec2(-uT*.09,uT*.08),.055)*.7;c+=vec3(1.,.42,.40)*k*.36;
return c;}`
  }
}));
