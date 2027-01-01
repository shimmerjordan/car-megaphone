/* 夜骑：雨夜的霓虹街。背景动起来时，车越快雨越斜、光带越长；开车灯，摩托的灯也亮；踩油门，霓虹更亮 */
'use strict';
Theme('rider', Object.assign(skinned('arc'), {
  name: '夜骑', tip: '雨夜的霓虹街', color: '#25d8ff',
  wall: {
    pic: 'wall.webp', map: 'map.webp', glow: 'glow.webp', pan: .018, over: .028, focus: .5, eye: [.525, .575],
    set() { return [this.eye[0], this.eye[1], 0, 0]; },
    fx: `vec3 fx(vec2 p,vec2 q,vec3 c,vec3 a,vec3 b,vec3 g){vec2 s=p*AS;float v=uA.x,pw=max(uA.y,0.),back=1.-b.b;
float id=floor(q.x*9.)+floor(q.y*5.)*13.,fl=.86+.14*sin(uT*(1.5+3.*h1(vec2(id,2.)))+id)-.6*step(.982,h1(vec2(floor(uT*9.),id)));
c*=1.-b.g*(1.-fl)*.6;c+=c*b.g*(.35*fl+.5*pw)+mix(vec3(.10,.55,1.),vec3(1.,.15,.62),smoothstep(.3,.7,n2(q*vec2(7.,4.)+3.)))*g.g*(.10+.10*fl+.22*pw);
float hl=.18+.95*uB.z;c+=vec3(.80,.95,1.)*(a.b*hl*1.2+g.r*hl*.75);
vec2 d=(p-uC.xy)*AS;float r=length(d),an=atan(d.y,d.x)*18.,w=floor(an),h=h1(vec2(w,5.)),z=fract(log(r+.02)*.55-uT*(.10+v*1.5)*(.6+.8*h)+h*7.);
float st=step(.60,h)*smoothstep(.5,.0,abs(fract(an)-.5))*smoothstep(.0,.05,z)*smoothstep(.10+.30*v,.05,z)*smoothstep(.16,.5,r);
c+=mix(vec3(.25,.75,1.),vec3(1.,.30,.70),step(.8,h))*st*back*smoothstep(.02,.35,v)*.85;
float sl=.08+v*.55,k=rain(s,58.,sl,1.7)*.5*back+rain(s+3.1,95.,sl*1.05,2.6)*.35*back+rain(s+7.7,30.,sl*.92,1.05)*.42;c+=vec3(.55,.74,.95)*k*.40;
float m=fog(vec2(s.x*1.2-uT*(.05+v*.25),s.y*2.4));c+=vec3(.14,.20,.42)*m*m*.55*back*smoothstep(.2,.9,p.y);
return c;}`
  }
}));
