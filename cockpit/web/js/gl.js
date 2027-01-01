/* 很小的 WebGL1 引擎：只画一辆车和它的影子。车机的 WebView 是 66 版，这里不用更新的写法。 */
'use strict';
const M4 = {
  id: () => new Float32Array([1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]),
  mul(a, b, o) {
    o = o || new Float32Array(16);
    for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) o[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
    return o;
  },
  persp(fov, asp, n, f) { const t = 1 / Math.tan(fov / 2), m = new Float32Array(16); m[0] = t / asp; m[5] = t; m[10] = (f + n) / (n - f); m[11] = -1; m[14] = 2 * f * n / (n - f); return m; },
  look(e, c, u) {
    let z = V3.unit(V3.sub(e, c)), x = V3.unit(V3.cross(u || [0, 1, 0], z)), y = V3.cross(z, x);
    return new Float32Array([x[0], y[0], z[0], 0, x[1], y[1], z[1], 0, x[2], y[2], z[2], 0, -V3.dot(x, e), -V3.dot(y, e), -V3.dot(z, e), 1]);
  },
  move: (x, y, z) => new Float32Array([1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, x, y, z, 1]),
  scale: (x, y, z) => new Float32Array([x, 0, 0, 0, 0, y, 0, 0, 0, 0, z, 0, 0, 0, 0, 1]),
  rx(a) { const c = Math.cos(a), s = Math.sin(a); return new Float32Array([1, 0, 0, 0, 0, c, s, 0, 0, -s, c, 0, 0, 0, 0, 1]); },
  ry(a) { const c = Math.cos(a), s = Math.sin(a); return new Float32Array([c, 0, -s, 0, 0, 1, 0, 0, s, 0, c, 0, 0, 0, 0, 1]); },
  rz(a) { const c = Math.cos(a), s = Math.sin(a); return new Float32Array([c, s, 0, 0, -s, c, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]); },
  all() { let m = arguments[0]; for (let i = 1; i < arguments.length; i++) m = M4.mul(m, arguments[i]); return m; },
  at(m, p) { return [m[0] * p[0] + m[4] * p[1] + m[8] * p[2] + m[12], m[1] * p[0] + m[5] * p[1] + m[9] * p[2] + m[13], m[2] * p[0] + m[6] * p[1] + m[10] * p[2] + m[14], m[3] * p[0] + m[7] * p[1] + m[11] * p[2] + m[15]]; }
};
const V3 = {
  sub: (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]], add: (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]], mul: (a, k) => [a[0] * k, a[1] * k, a[2] * k],
  dot: (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2], cross: (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]],
  unit(a) { const l = Math.hypot(a[0], a[1], a[2]) || 1; return [a[0] / l, a[1] / l, a[2] / l]; }
};
/* '#rrggbb' → 算光用的颜色。着色器里用平方、开方来回换，比 2.2 次方省 */
const LIN = {};
function lin(c) { if (typeof c !== 'string') return c; if (LIN[c]) return LIN[c]; const s = srgb(c); return LIN[c] = [s[0] * s[0], s[1] * s[1], s[2] * s[2]]; }
const srgb = c => { const n = parseInt(c.slice(1), 16); return [(n >> 16 & 255) / 255, (n >> 8 & 255) / 255, (n & 255) / 255]; };

/* 车的着色。不逐点算光：明暗在贴图里，朝向带来的冷暖在顶点上算好，反光查一张小图（见 car3d.js 的 studio）。
   SKIN 有贴图，WRAP 贴车衣，INNER 背面涂黑，GLASS 玻璃，XRAY 透视，TOON 卡通，HOLO HUD 上的线框光，FLAT 只要一种颜色（描边、先占深度） */
const GLSL = {
  head: 'precision highp float;\n',
  carV: `attribute vec3 aP; attribute float aA; attribute vec3 aN;
uniform mat4 uVP, uM; uniform vec3 uEye, uKey; uniform vec2 uGrow; uniform float uTwo;
#ifdef SKIN
attribute vec2 aT; varying vec2 vT;
#endif
#ifdef WRAP
uniform vec3 uPv; varying vec3 vC, vO;
#endif
#if defined(HOLO)
varying vec3 vN, vV; varying vec2 vF;
#elif defined(TOON)
varying vec3 vS;
#elif !defined(FLAT)
uniform vec3 uSky, uHor, uGnd, uKeyC; varying vec3 vL, vR; varying vec2 vF;
#endif
void main(){
  vec4 w = uM * vec4(aP * 3.2767, 1.); gl_Position = uVP * w; gl_Position.xy += uGrow * gl_Position.w;
#ifdef SKIN
  vT = aT;
#endif
#ifdef WRAP
  vC = aP * 3.2767 + uPv; vO = aN;
#endif
#ifndef FLAT
  vec3 n = normalize(mat3(uM[0].xyz, uM[1].xyz, uM[2].xyz) * aN), e = uEye - w.xyz, v = normalize(e); float nv = dot(n, v), ao = aA * aA * (1.6 - .6 * aA);
  if (nv < 0. && uTwo > .5) { n = -n; nv = -nv; }
#if defined(HOLO)
  vN = n; vV = e; vF = vec2(w.y, ao);
#elif defined(TOON)
  vS = vec3((dot(n, uKey) * .5 + .5) * mix(.55, 1., ao), dot(n, normalize(uKey + v)), nv);
#else
  /* 反射方向不归一：平的面上它是匀着变的，插值不会歪 */
  vL = mix(uGnd, mix(uHor, uSky, .55), n.y * .5 + .5) * ao + uKeyC * max(dot(n, uKey), 0.) * .85 * mix(.35, 1., ao); vR = reflect(-e, n); vF = vec2(nv, ao);
#endif
#endif
}`,
  carF: `uniform vec3 uBase, uEmit, uXc; uniform vec4 uMat; uniform float uAlpha, uX;
#ifdef SKIN
varying vec2 vT; uniform sampler2D uTex; uniform float uLit, uDeep;
#endif
#ifdef WRAP
/* 车衣的展开图。按车漆朝哪边，取左、右、上、前、后五块里的一块，位置和 wrap.js 里一样。uWa：半宽、1/宽、1/高、顶；uWb：最前、1/长 */
varying vec3 vC, vO; uniform sampler2D uWrap; uniform vec4 uWa, uWb;
vec3 wrapAt(vec3 p){
  vec3 q = vec3((vC.x + uWa.x) * uWa.y, clamp((uWa.w - vC.y) * uWa.z, 0., 1.), clamp((vC.z - uWb.x) * uWb.y, 0., 1.)), o = normalize(vO), a = abs(o);
  /* 翼子板的肩部朝上也算侧面，不然机盖那一面的图会漏到两边 */
  float k = .26 * smoothstep(.72, .90, abs(vC.x) / uWa.x), t = smoothstep(.50 + k, .64 + k, o.y), z = (1. - t) * smoothstep(-.07, .07, a.z - a.x * 1.2);
  vec4 s = texture2D(uWrap, o.x < 0. ? vec2(q.z, q.y * .28) : vec2(1. - q.z, .28 + q.y * .28)), u = texture2D(uWrap, vec2(q.z, .56 + q.x * .28)), e = texture2D(uWrap, o.z < 0. ? vec2((1. - q.x) * .5, .84 + q.y * .16) : vec2(.5 + q.x * .5, .84 + q.y * .16));
  vec4 c = mix(mix(s, e, z), u, t); return p * (1. - c.a) + c.rgb; }
#endif
#if defined(HOLO)
varying vec3 vN, vV; varying vec2 vF; uniform vec3 uKey;
#elif defined(TOON)
varying vec3 vS; uniform vec3 uHor;
#elif !defined(FLAT)
varying vec3 vL, vR; varying vec2 vF; uniform sampler2D uEnv; uniform vec3 uKeyC;
#endif
void main(){
#ifdef FLAT
  gl_FragColor = vec4(uBase, 1.);
#else
  vec3 b = uBase, emi = uEmit; float metal = uMat.x, coat = uMat.y, shade = 1., a = uAlpha;
#ifdef WRAP
  b = wrapAt(b);
#endif
#ifdef SKIN
  /* 贴图里纯绿的地方是车漆，绿的深浅就是明暗，换成选的颜色。反光只给车漆，亮的金属给一点 */
  vec3 tx = texture2D(uTex, vT).rgb; float hi = max(tx.r, tx.b), pm = clamp((tx.g - hi) * 4.5 - .45, 0., 1.); shade = mix(1., tx.g, pm);
#ifdef TOON
  float sg = mix(.60, 1., smoothstep(.36, .50, tx.g));
#else
  float sg = mix(uDeep, 1., tx.g);
#endif
  b = mix(vec3(tx.r, min(tx.g, hi), tx.b), b * sg, pm); coat = max(pm, clamp(hi * 1.6 - .7, 0., .5)); emi *= mix(1., clamp(max(hi, tx.g) * 1.9 - .25, .04, 1.), uLit);
#endif
#ifdef INNER
  if (!gl_FrontFacing) { b = vec3(.11, .115, .12); coat = 0.; emi = vec3(0.); }
#endif
  b *= b;
#if defined(HOLO)
  vec3 n = normalize(vN), v = normalize(vV); float nv = abs(dot(n, v)), f = pow(1. - nv, 1.6), e = 0.;
#ifdef DERIV
  vec3 dn = fwidth(n); e = smoothstep(.10, .55, dn.x + dn.y + dn.z);
#endif
  float scan = .90 + .10 * sin(vF.x * 120.), lm = mix(.38, 1., smoothstep(0., .45, dot(b, vec3(.33))));
  float sh = (.07 + .34 * clamp(dot(n, uKey), 0., 1.) + .12 * clamp(n.y, 0., 1.)) * lm * mix(.45, 1., vF.y) + .85 * f * f + e * .22;
  a *= clamp(uX * (.72 + .28 * f) + e * .3 + dot(emi, vec3(.5)), 0., 1.);
  gl_FragColor = vec4((mix(uXc, vec3(1.), .35 * f * f) * sh * scan * 1.25 + emi) * a, a);
#elif defined(TOON)
  vec3 c = b * (.60 + .22 * smoothstep(.40, .43, vS.x) + .18 * smoothstep(.66, .69, vS.x)) * (uHor * .35 + .75) + coat * smoothstep(.955, .965, vS.y) * .55 + uHor * .22 * smoothstep(.62, .70, 1. - vS.z) + emi;
  gl_FragColor = vec4(sqrt(clamp(c, 0., 1.)) * a, a);
#else
  vec3 r = normalize(vR); vec4 e = texture2D(uEnv, clamp(r.xz / (1.02 + r.y) * .36 + .5, .01, .99), uMat.z); e.rgb *= e.rgb * 2.; float f = 1. - clamp(vF.x, 0., 1.), f2 = f * f, fr = f2 * f2 * f;
#ifdef GLASS
  float g = .05 + .95 * fr; a = clamp(a + g, 0., 1.); vec3 c = e.rgb * g * 1.15 + b * (1. - .65 * f) + uKeyC * e.a;
#else
  vec3 c = b * (1. - metal) * vL + (e.rgb * (mix(vec3(.04), b, metal) * (1. + .6 * metal) + coat * (.055 + .945 * fr)) + uKeyC * e.a * (coat * .9 + metal * .5)) * mix(.25, 1., vF.y * shade) + emi;
#endif
#ifdef XRAY
  a = mix(a, .03 + .42 * f2, uX); c = mix(c, uXc * (.25 + f2), uX);
#endif
  c *= .92; gl_FragColor = vec4(sqrt(clamp(c * (2.51 * c + .03) / (c * (2.43 * c + .59) + .14), 0., 1.)) * a, a);
#endif
#endif
}`,
  /* 车底下那块影子 */
  padV: 'attribute vec2 aQ; uniform mat4 uVP; uniform vec2 uSz; varying vec2 vT; void main(){ vT = aQ * .5 + .5; gl_Position = uVP * vec4(aQ.x * uSz.x, 0., aQ.y * uSz.y, 1.); }',
  padF: 'varying vec2 vT; uniform sampler2D uTex; uniform float uA; void main(){ gl_FragColor = vec4(0., 0., 0., texture2D(uTex, vT).a * uA); }'
};

function Gl(canvas, opt) {
  const o = Object.assign({ alpha: true, premultipliedAlpha: true, antialias: true, depth: true, stencil: true, powerPreference: 'high-performance' }, opt || {});
  const gl = canvas.getContext('webgl', o) || canvas.getContext('experimental-webgl', o);
  if (!gl) return null;
  const deriv = !!gl.getExtension('OES_standard_derivatives');
  /* 兼容画法和没有显卡的机器要把像素取出来再放回去，这一来一回要求“颜色不比不透明度大”，光晕这类只加亮的正好相反，颜色会乱。这时把不透明度补够 */
  const who = gl.getExtension('WEBGL_debug_renderer_info'), slow = !!who && /swiftshader|llvmpipe|software/i.test(gl.getParameter(who.UNMASKED_RENDERER_WEBGL) || '');
  const keep = slow || typeof Soft !== 'undefined' && Soft.three, full = 'void main(){ main0(); vec4 q = gl_FragColor; gl_FragColor = vec4(q.rgb, max(q.a, max(q.r, max(q.g, q.b)))); }';
  const progs = {};
  function prog(name, vs, fs, defs) {
    if (progs[name]) return progs[name];
    if (keep) fs = fs.replace('void main()', 'void main0()') + '\n' + full;
    const ext = deriv ? '#extension GL_OES_standard_derivatives : enable\n#define DERIV\n' : '', d = (defs || []).map(x => '#define ' + x + '\n').join('');
    const mk = (t, src) => { const s = gl.createShader(t); gl.shaderSource(s, src); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS) && !gl.isContextLost()) throw new Error(name + ' ' + gl.getShaderInfoLog(s)); return s; };
    const p = gl.createProgram(); gl.attachShader(p, mk(gl.VERTEX_SHADER, d + GLSL.head + vs)); gl.attachShader(p, mk(gl.FRAGMENT_SHADER, ext + d + GLSL.head + fs));
    gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS) && !gl.isContextLost()) throw new Error(name + ' ' + gl.getProgramInfoLog(p));
    const u = {}, a = {};
    for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const q = gl.getActiveUniform(p, i), k = q.name.replace(/\[0\]$/, ''); u[k] = gl.getUniformLocation(p, q.name); }
    for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_ATTRIBUTES); i < n; i++) { const q = gl.getActiveAttrib(p, i); a[q.name] = gl.getAttribLocation(p, q.name); }
    return progs[name] = { p, u, a };
  }
  function buf(target, data) { const b = gl.createBuffer(); gl.bindBuffer(target, b); gl.bufferData(target, data, gl.STATIC_DRAW); return b; }
  const quad = buf(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]));
  return { gl, prog, buf, quad, deriv, canvas, keep };
}
