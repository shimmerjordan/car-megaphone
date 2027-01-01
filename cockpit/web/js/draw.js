/* 画表盘用的零件：文字、弧、刻度、指针、图标、转向箭头、限速牌。所有主题共用。 */
'use strict';
const TAU = Math.PI * 2, RAD = Math.PI / 180;
const F = {tech: 'Rajdhani', orb: 'Orbitron', cond: '"Barlow Condensed"', cute: '"Baloo 2"', rom: 'Cinzel', out: 'Kanit', crt: 'VT323', hex: '"Chakra Petch"', cat: '"ZCOOL KuaiLe"', song: '"Noto Serif SC"', brush: '"Ma Shan Zheng"', sys: '"Noto Sans SC","Noto Sans CJK SC","Microsoft YaHei",sans-serif'};
const P2 = {
  /* 角度：0 朝上，顺时针，单位度 */
  xy: (cx, cy, r, a) => [cx + r * Math.sin(a * RAD), cy - r * Math.cos(a * RAD)],
  font(g, size, o) { o = o || {}; g.font = (o.italic ? 'italic ' : '') + (o.w || 700) + ' ' + size + 'px ' + (o.f || F.cond) + ',' + F.sys; },
  /* 写字。o: a 对齐 l/c/r，f 字体，w 粗细，max 最大宽度（超了就缩），ls 字距，glow [颜色, 大小]，line [颜色, 粗]，base 基线 */
  t(g, s, x, y, size, col, o) {
    if (s == null || s === '') return 0; s = '' + s; o = o || {}; P2.font(g, size, o); g.textAlign = 'left'; g.textBaseline = o.base || 'middle'; const ls = o.ls || 0; let w = 0;
    if (ls) { for (const c of s) w += g.measureText(c).width + ls; w -= ls; } else w = g.measureText(s).width; let k = 1; if (o.max && w > o.max) { k = o.max / w; if (k < .55 && s.length > 4) { const n = Math.max(2, Math.floor(s.length * k / .62) - 1); return P2.t(g, s.slice(0, n) + '…', x, y, size, col, o); } }
    const a = o.a || 'c', x0 = a === 'l' ? x : a === 'r' ? x - w * k : x - w * k / 2; const put = f => { if (!ls) { g[f](s, 0, 0); return; } let q = 0; for (const c of s) { g[f](c, q, 0); q += g.measureText(c).width + ls; } };
    g.save(); g.translate(x0, y); if (k !== 1) g.scale(k, 1); if (o.glow) { g.shadowColor = o.glow[0]; g.shadowBlur = o.glow[1]; } if (o.line) { g.strokeStyle = o.line[0]; g.lineWidth = o.line[1]; g.lineJoin = 'round'; put('strokeText'); g.shadowBlur = 0; } g.fillStyle = col; put('fillText'); g.restore(); return w * k;
  },
  w(g, s, size, o) { P2.font(g, size, o); return g.measureText(s).width; },
  /* 会变的数：每位一样宽，变了也不左右晃。tab 是平常几位：按这么宽居中、右边对齐，多出来的位和负号往左伸；不写就整个居中。o 里 a 是 l、r 时照常对齐。交回宽度 */
  num(g, s, x, y, size, col, o) {
    o = o || {}; P2.font(g, size, o); const wide = c => g.measureText(c).width, e = Math.max(wide('0'), wide('4'), wide('8')), l = [...'' + s].map(c => [c, c >= '0' && c <= '9' ? e : wide(c) * (c === '-' ? 1.15 : 1)]), w = l.reduce((a, q) => a + q[1], 0); if (!col) return w;
    g.save(); g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillStyle = col; if (o.glow) { g.shadowColor = o.glow[0]; g.shadowBlur = o.glow[1]; } let q = o.a === 'l' ? x : o.a === 'r' ? x - w : o.tab ? x + o.tab * e / 2 - w : x - w / 2;
    const at = l.map(c => (q += c[1]) - c[1] / 2); if (o.line) { g.strokeStyle = o.line[0]; g.lineWidth = o.line[1]; g.lineJoin = 'round'; l.forEach((c, i) => g.strokeText(c[0], at[i], y)); g.shadowBlur = 0; } l.forEach((c, i) => g.fillText(c[0], at[i], y)); g.restore(); return w;
  },
  /* 一行字里数大、汉字和单位小，用空格隔开写：'能量输出 28 %'。o：a 对齐，num zh 两种字体，dm 小字的颜色，small 小字多大，tab 数最少占多宽（写个样子，比如 '-88'），max 最宽。交回宽度 */
  rich(g, s, x, y, size, col, o) {
    o = o || {}; const m = o.small || Math.max(17, Math.round(size * .7)), gap = Math.round(size * .2), line = o.line && {line: o.line}, l = ('' + s).split(' ').filter(Boolean).map(t => { const n = /^[-\d.]+$/.test(t); return [t, n, n ? Math.max(P2.num(g, t, 0, 0, size, 0, o.num), o.tab ? P2.num(g, o.tab, 0, 0, size, 0, o.num) : 0) : P2.w(g, t, m, o.zh)]; }), w = l.reduce((a, q) => a + q[2] + gap, -gap), k = o.max && w > o.max ? o.max / w : 1; if (!col) return w * k;
    g.save(); g.translate(o.a === 'l' ? x : o.a === 'r' ? x - w * k : x - w * k / 2, y); g.scale(k, 1); let q = 0; l.forEach(c => { q += c[2]; c[1] ? P2.num(g, c[0], q, 0, size, col, Object.assign({}, o.num, line, {a: 'r'})) : P2.t(g, c[0], q, (size - m) * .27, m, o.dm || col, Object.assign({}, o.zh, line, {a: 'r'})); q += gap; }); g.restore(); return w * k;
  },
  rr(g, x, y, w, h, r) { r = Math.min(r, w / 2, h / 2); g.beginPath(); g.moveTo(x + r, y); g.arcTo(x + w, y, x + w, y + h, r); g.arcTo(x + w, y + h, x, y + h, r); g.arcTo(x, y + h, x, y, r); g.arcTo(x, y, x + w, y, r); g.closePath(); },
  poly(g, p, open) { g.beginPath(); p.forEach((q, i) => i ? g.lineTo(q[0], q[1]) : g.moveTo(q[0], q[1])); if (!open) g.closePath(); },
  arc(g, cx, cy, r, a0, a1, w, col, cap) { if (a1 < a0) { const t = a0; a0 = a1; a1 = t; } g.beginPath(); g.arc(cx, cy, r, (a0 - 90) * RAD, (a1 - 90) * RAD); g.lineWidth = w; g.lineCap = cap || 'butt'; g.strokeStyle = col; g.stroke(); },
  /* 一圈小格，a1 比 a0 小就反着排。fill(i, 0..1) 返回颜色 */
  segs(g, cx, cy, r0, r1, a0, a1, n, gap, fill) { const s = (a1 - a0) / n; for (let i = 0; i < n; i++) { const c = fill(i, (i + .5) / n); if (!c) continue; const p = a0 + s * (s < 0 ? i + 1 : i), b = p + gap / 2, e = p + Math.abs(s) - gap / 2; g.beginPath(); g.arc(cx, cy, r1, (b - 90) * RAD, (e - 90) * RAD); g.arc(cx, cy, r0, (e - 90) * RAD, (b - 90) * RAD, true); g.closePath(); g.fillStyle = c; g.fill(); } },
  ticks(g, cx, cy, r0, r1, a0, a1, n, w, col, skip) { g.strokeStyle = col; g.lineWidth = w; g.lineCap = 'butt'; g.beginPath(); for (let i = 0; i <= n; i++) { if (skip && i % skip === 0) continue; const a = a0 + (a1 - a0) * i / n, p = P2.xy(cx, cy, r0, a), q = P2.xy(cx, cy, r1, a); g.moveTo(p[0], p[1]); g.lineTo(q[0], q[1]); } g.stroke(); },
  nums(g, cx, cy, r, a0, a1, list, size, col, o) { list.forEach((s, i) => { const p = P2.xy(cx, cy, r, a0 + (a1 - a0) * i / (list.length - 1)); P2.t(g, s, p[0], p[1], size, typeof col === 'function' ? col(i, s) : col, o); }); },
  turn(g, cx, cy, a, f) { g.save(); g.translate(cx, cy); g.rotate(a * RAD); f(g); g.restore(); },
  lg(g, x0, y0, x1, y1, st) { const q = g.createLinearGradient(x0, y0, x1, y1); st.forEach((c, i) => Array.isArray(c) ? q.addColorStop(c[0], c[1]) : q.addColorStop(i / (st.length - 1), c)); return q; },
  rg(g, x, y, r0, r1, st) { const q = g.createRadialGradient(x, y, r0, x, y, r1); st.forEach((c, i) => Array.isArray(c) ? q.addColorStop(c[0], c[1]) : q.addColorStop(i / (st.length - 1), c)); return q; },
  rgba(c, a) { const n = parseInt(c.slice(1), 16); return 'rgba(' + (n >> 16 & 255) + ',' + (n >> 8 & 255) + ',' + (n & 255) + ',' + a + ')'; },
  mix(a, b, t) { const p = parseInt(a.slice(1), 16), q = parseInt(b.slice(1), 16), f = s => Math.round((p >> s & 255) + ((q >> s & 255) - (p >> s & 255)) * t); return '#' + (1 << 24 | f(16) << 16 | f(8) << 8 | f(0)).toString(16).slice(1); },
  /* 横条。segs>0 时分格；skew 是斜切 */
  bar(g, x, y, w, h, k, col, bg, o) {
    o = o || {}; k = k == null ? 0 : Math.max(0, Math.min(1, k)); const n = o.segs || 0, sk = o.skew || 0, r = o.r || 0;
    if (!n) { P2.rr(g, x, y, w, h, r); g.fillStyle = bg; g.fill(); if (k > 0) { g.save(); P2.rr(g, x, y, w, h, r); g.clip(); g.fillStyle = col; if (o.rtl) g.fillRect(x + w * (1 - k), y, w * k, h); else g.fillRect(x, y, w * k, h); g.restore(); } return; }
    const gp = o.gap || 3, s = (w + gp) / n; for (let i = 0; i < n; i++) { const j = o.rtl ? n - 1 - i : i, x0 = x + s * j; g.beginPath(); g.moveTo(x0 + sk, y); g.lineTo(x0 + s - gp + sk, y); g.lineTo(x0 + s - gp, y + h); g.lineTo(x0, y + h); g.closePath(); g.fillStyle = (i + .5) / n <= k ? (typeof col === 'function' ? col(i / n) : col) : bg; g.fill(); }
  },
  /* ---- 图标，画在以 (x,y) 为中心、边长 s 的方格里 */
  icon(g, n, x, y, s, col, o) {
    o = o || {}; g.save(); g.translate(x, y); g.scale(s / 24, s / 24); g.translate(-12, -12); g.strokeStyle = g.fillStyle = col; g.lineWidth = o.lw || 1.9; g.lineCap = g.lineJoin = 'round'; if (o.glow) { g.shadowColor = o.glow[0]; g.shadowBlur = o.glow[1]; }
    const L = (...p) => { g.beginPath(); for (let i = 0; i < p.length; i += 2) i ? g.lineTo(p[i], p[i + 1]) : g.moveTo(p[i], p[i + 1]); g.stroke(); }, C = (a, b, r, f) => { g.beginPath(); g.arc(a, b, r, 0, TAU); f ? g.fill() : g.stroke(); }, R = (a, b, w, h, r, f) => { P2.rr(g, a, b, w, h, r); f ? g.fill() : g.stroke(); };
    switch (n) {
      case 'fuel': R(4, 3, 10, 18, 1.6); L(6.5, 6.5, 11.5, 6.5); L(6.5, 10, 11.5, 10); L(2.5, 21, 15.5, 21); g.beginPath(); g.moveTo(14, 11); g.lineTo(16, 11); g.arc(16, 13, 2, -Math.PI / 2, 0); g.lineTo(18, 17); g.arc(19.5, 17, 1.5, Math.PI, 0, true); g.lineTo(21, 9); g.lineTo(17.5, 5.5); g.stroke(); break;
      case 'batt': R(2, 6, 18, 12, 2); R(21, 10, 1.6, 4, .6, 1); g.beginPath(); g.moveTo(12, 7.5); g.lineTo(7.5, 12.8); g.lineTo(11, 12.8); g.lineTo(10, 16.5); g.lineTo(14.5, 11.2); g.lineTo(11, 11.2); g.closePath(); g.fill(); break;
      case 'bolt': g.beginPath(); g.moveTo(13.5, 2); g.lineTo(5, 13.5); g.lineTo(11, 13.5); g.lineTo(9.5, 22); g.lineTo(19, 9.8); g.lineTo(12.6, 9.8); g.closePath(); g.fill(); break;
      case 'temp': g.beginPath(); g.arc(12, 17, 4, -.9, Math.PI + .9); g.lineTo(9.5, 5); g.arc(12, 5, 2.5, Math.PI, 0); g.closePath(); g.stroke(); C(12, 17, 1.7, 1); L(12, 9, 12, 16); break;
      case 'tyre': g.beginPath(); g.arc(12, 11, 8, .78, Math.PI - .78, true); g.stroke(); L(6.3, 16.7, 6.3, 20, 17.7, 20, 17.7, 16.7); L(12, 7, 12, 12.5); C(12, 15.5, .9, 1); break;
      case 'road': L(8, 3, 4, 21); L(16, 3, 20, 21); L(12, 4, 12, 7); L(12, 10.5, 12, 13.5); L(12, 17, 12, 20); break;
      case 'door': g.beginPath(); g.moveTo(5, 20); g.lineTo(5, 11); g.lineTo(11, 4); g.lineTo(19, 4); g.lineTo(19, 20); g.closePath(); g.stroke(); L(5, 11, 19, 11); L(14, 14, 16.5, 14); break;
      case 'belt': C(12, 5.4, 2.6); g.beginPath(); g.moveTo(6, 20); g.quadraticCurveTo(6, 10, 12, 10); g.quadraticCurveTo(18, 10, 18, 20); g.stroke(); L(8.5, 11.5, 16.5, 20); break;
      case 'wheel': C(12, 12, 9); C(12, 12, 2.4); L(3.2, 11, 9.7, 12); L(20.8, 11, 14.3, 12); L(12, 14.5, 12, 21); break;
      case 'steerHeat': C(12, 14, 7.2); C(12, 14, 1.8); L(5.2, 13.2, 10.2, 14); L(18.8, 13.2, 13.8, 14); L(12, 15.8, 12, 21); for (const wx of [7.5, 12, 16.5]) { g.beginPath(); g.moveTo(wx, 6.2); g.quadraticCurveTo(wx - 1.4, 4.4, wx, 2.6); g.stroke(); } break;
      case 'clock': C(12, 12, 9); L(12, 7, 12, 12, 15.6, 14); break;
      case 'flag': L(6, 21, 6, 3.5); g.beginPath(); g.moveTo(6, 4); g.lineTo(19, 4); g.lineTo(16, 8.5); g.lineTo(19, 13); g.lineTo(6, 13); g.closePath(); g.fill(); break;
      case 'mount': g.beginPath(); g.moveTo(2, 20); g.lineTo(9, 7); g.lineTo(13, 14); g.lineTo(15.5, 10.5); g.lineTo(22, 20); g.closePath(); g.stroke(); break;
      case 'note': C(7, 18, 2.8, 1); C(18, 16, 2.8, 1); L(9.6, 18, 9.6, 5.5, 20.6, 3.5, 20.6, 16); break;
      case 'warn': g.beginPath(); g.moveTo(12, 3); g.lineTo(22, 20.5); g.lineTo(2, 20.5); g.closePath(); g.stroke(); L(12, 9.5, 12, 14.5); C(12, 17.4, .9, 1); break;
      case 'paw': g.beginPath(); g.ellipse(12, 16, 5.4, 4.4, 0, 0, TAU); g.fill(); [[5, 10.5, 2, 2.7, -.4], [9.4, 6.4, 2, 2.9, -.1], [14.6, 6.4, 2, 2.9, .1], [19, 10.5, 2, 2.7, .4]].forEach(q => { g.beginPath(); g.ellipse(q[0], q[1], q[2], q[3], q[4], 0, TAU); g.fill(); }); break;
      case 'heart': g.beginPath(); g.moveTo(12, 20.5); g.bezierCurveTo(-3, 11, 4, 1, 12, 7.6); g.bezierCurveTo(20, 1, 27, 11, 12, 20.5); g.closePath(); g.fill(); break;
      case 'star': g.beginPath(); for (let i = 0; i < 10; i++) { const r = i % 2 ? 4.6 : 10.5, a = i * Math.PI / 5; g.lineTo(12 + r * Math.sin(a), 12.6 - r * Math.cos(a)); } g.closePath(); g.lineWidth = 1.6; g.fill(); g.stroke(); break;
      case 'fish': g.beginPath(); g.moveTo(2, 12); g.quadraticCurveTo(9, 3, 16.5, 11); g.lineTo(22, 6.5); g.lineTo(22, 17.5); g.lineTo(16.5, 13); g.quadraticCurveTo(9, 21, 2, 12); g.closePath(); g.fill(); break;
      case 'plug': L(9, 3, 9, 8); L(15, 3, 15, 8); g.beginPath(); g.moveTo(6, 8); g.lineTo(18, 8); g.lineTo(18, 11); g.arc(12, 11, 6, 0, Math.PI); g.closePath(); g.stroke(); L(12, 17, 12, 21); break;
      case 'lock': R(5, 10.5, 14, 10, 2); g.beginPath(); g.moveTo(8, 10.5); g.lineTo(8, 7.5); g.arc(12, 7.5, 4, Math.PI, 0); g.lineTo(16, 10.5); g.stroke(); break;
      case 'gauge': g.beginPath(); g.arc(12, 13.5, 9, .85 * Math.PI, 2.15 * Math.PI); g.stroke(); L(12, 13.5, 16.5, 8.5); C(12, 13.5, 1.6, 1); break;
      case 'leaf': g.beginPath(); g.moveTo(4, 20); g.bezierCurveTo(2, 8, 10, 3, 21, 3); g.bezierCurveTo(21, 14, 15, 20, 6, 18); g.stroke(); L(4, 20, 14, 10); break;
      case 'eng': g.beginPath(); g.moveTo(5, 9); g.lineTo(8, 9); g.lineTo(10, 6.5); g.lineTo(15, 6.5); g.lineTo(17, 9); g.lineTo(19, 9); g.lineTo(19, 17); g.lineTo(16, 17); g.lineTo(14, 19); g.lineTo(8, 19); g.lineTo(5, 16); g.closePath(); g.stroke(); L(2, 10, 2, 16); L(2, 13, 5, 13); L(22, 10, 22, 16); L(10, 3.5, 15, 3.5); L(12.5, 3.5, 12.5, 6.5); break;
    }
    g.restore();
  },
  /* 转向箭头，编号用高德的 */
  arrow(g, icon, x, y, s, col, o) {
    o = o || {}; g.save(); g.translate(x, y); g.scale(s / 48, s / 48); g.strokeStyle = g.fillStyle = col; g.lineWidth = o.lw || 7; g.lineCap = 'butt'; g.lineJoin = 'round'; if (o.glow) { g.shadowColor = o.glow[0]; g.shadowBlur = o.glow[1]; }
    const head = (a, b, r) => { g.save(); g.translate(a, b); g.rotate(r * RAD); g.beginPath(); g.moveTo(0, -13); g.lineTo(12, 5); g.lineTo(-12, 5); g.closePath(); g.fill(); g.restore(); }, path = f => { g.beginPath(); f(); g.stroke(); };
    /* 高德的编号先归成几种：环岛分四个出口方向，65、66 是靠左靠右，不认识的画个圆点，不冒充直行 */
    let k = icon; if (k === 'rear') { path(() => { g.moveTo(0, -22); g.lineTo(0, 2); }); head(0, 4, 180); g.lineWidth = 5; path(() => { g.moveTo(-19, 20); g.quadraticCurveTo(0, 26, 19, 20); }); g.restore(); return; }
    const flip = k === 2 || k === 4 || k === 6 || k === 65 ? -1 : 1, ring = {11: 60, 12: 60, 17: -60, 18: -60, 21: -90, 22: 90, 23: 0, 24: 180, 25: -90, 26: 90, 27: 0, 28: 180}[k];
    if (k === 2 || k === 3) { g.scale(flip, 1); path(() => { g.moveTo(-9, 21); g.lineTo(-9, -1); g.quadraticCurveTo(-9, -9, -1, -9); g.lineTo(9, -9); }); head(12, -9, 90); }
    else if (k === 4 || k === 5) { g.scale(flip, 1); path(() => { g.moveTo(-6, 21); g.lineTo(-6, 5); g.lineTo(6, -9); }); head(8, -11, 40); } else if (k === 6 || k === 7) { g.scale(flip, 1); path(() => { g.moveTo(-8, 21); g.lineTo(-8, -13); g.lineTo(8, 5); }); head(9, 7, 138); }
    else if (k === 65 || k === 66) { g.scale(flip, 1); path(() => { g.moveTo(-4, 21); g.lineTo(-4, 8); g.quadraticCurveTo(-4, 1, 3, -2); g.quadraticCurveTo(8, -4, 8, -9); }); head(8, -12, 0); g.globalAlpha *= .45; path(() => { g.moveTo(-13, 21); g.lineTo(-13, -16); }); }
    else if (k === 8 || k === 19) { g.scale(k === 19 ? -1 : 1, 1); path(() => { g.moveTo(10, 21); g.lineTo(10, -4); g.arc(0, -4, 10, 0, Math.PI, true); g.lineTo(-10, 6); }); head(-10, 9, 180); }
    else if (ring != null) { const cw = k === 17 || k === 18 || k >= 25 ? -1 : 1; g.lineWidth = 5; g.save(); g.globalAlpha *= .45; path(() => { g.arc(0, -3, 11, 0, TAU); }); g.restore(); path(() => { const e = (ring - 90) * RAD; g.arc(0, -3, 11, .5 * Math.PI, e + (cw > 0 && e > .5 * Math.PI ? -TAU : 0), cw > 0); }); path(() => { g.moveTo(0, 8); g.lineTo(0, 22); const x = Math.sin(ring * RAD), y = -Math.cos(ring * RAD); g.moveTo(x * 11, -3 + y * 11); g.lineTo(x * 15, -3 + y * 15); }); const x = Math.sin(ring * RAD) * 16, y = -3 - Math.cos(ring * RAD) * 16; g.save(); g.translate(x, y); g.scale(.78, .78); head(0, 0, ring); g.restore(); if (o.n) P2.t(g, o.n, 0, -2, 14, col); }
    else if (k === 15) P2.icon(g, 'flag', 0, 0, 42, col, {lw: 2}); else if (k === 14) { path(() => { g.moveTo(-18, 18); g.lineTo(-18, -12); g.lineTo(18, -12); g.lineTo(18, 18); }); P2.t(g, '¥', 0, 5, 26, col); } else if (k === 16) { path(() => { g.arc(0, 4, 17, Math.PI, 0); g.lineTo(17, 18); g.moveTo(-17, 4); g.lineTo(-17, 18); }); } else if (k === 13) P2.t(g, 'P', 0, 0, 40, col);
    else if (k === 9 || k === 20 || k === 1) { path(() => { g.moveTo(0, 21); g.lineTo(0, -8); }); head(0, -10, 0); } else { path(() => { g.arc(0, 0, 13, 0, TAU); }); g.beginPath(); g.arc(0, 0, 5, 0, TAU); g.fill(); }
    g.restore();
  },
  limit(g, v, x, y, r, o) { o = o || {}; g.beginPath(); g.arc(x, y, r, 0, TAU); g.fillStyle = o.bg || '#fff'; g.fill(); g.lineWidth = r * .24; g.strokeStyle = o.ring || '#d8232a'; g.beginPath(); g.arc(x, y, r * .86, 0, TAU); g.stroke(); P2.t(g, v, x, y + r * .06, r * (v > 99 ? .92 : 1.12), o.fg || '#15181c', {f: F.cond}); },
  dist: m => m == null ? '--' : m >= 10000 ? Math.round(m / 1000) + ' km' : m >= 1000 ? (m / 1000).toFixed(1) + ' km' : m >= 100 ? Math.round(m / 10) * 10 + ' m' : Math.round(m) + ' m',
  /* 转向提示里的距离。倒车时是车后面还有多远，带一位小数 */
  far: n => n.icon === 'rear' ? n.dist.toFixed(1) + ' m' : P2.dist(n.dist),
  time: s => s == null ? '--' : s >= 3600 ? Math.floor(s / 3600) + ' 小时 ' + Math.floor(s % 3600 / 60) + ' 分' : Math.max(1, Math.round(s / 60)) + ' 分钟',
  n: (v, d) => v == null || isNaN(v) ? '--' : v.toFixed(d || 0),
  dir: h => h == null ? '--' : ['北', '东北', '东', '东南', '南', '西南', '西', '西北'][Math.round(h / 45) % 8],
  /* 横着的罗盘带 */
  compass(g, D, x, y, w, col, hot, o) { o = o || {}; const h = D.heading; if (h == null) return; g.save(); g.beginPath(); g.rect(x - w / 2, y - 30, w, 60); g.clip(); const k = w / 110; for (let a = Math.floor((h - 60) / 5) * 5; a <= h + 60; a += 5) { const q = x + (a - h) * k, big = a % 45 === 0, al = Math.max(0, 1 - Math.pow(Math.abs(q - x) / (w / 2), 2)); g.globalAlpha = al; g.fillStyle = col; g.fillRect(q - .7, y + (big ? 2 : 6), 1.4, big ? 10 : 6); if (big) P2.t(g, P2.dir((a + 360) % 360), q, y - 8, o.size || 15, col, o); } g.restore(); g.fillStyle = hot; g.beginPath(); g.moveTo(x, y + 13); g.lineTo(x + 5, y + 21); g.lineTo(x - 5, y + 21); g.closePath(); g.fill(); },
  /* 水温这类数的颜色：平常用主题自己的，没热起来发蓝，偏高黄，过热红。浅色底上用第二套，深一点 */
  HEAT: [{cold: '#7fcdff', warn: '#ffcb3d', bad: '#ff5d4a'}, {cold: '#1c72c4', warn: '#a86200', bad: '#cf2318'}], heat: (q, col, paper) => P2.HEAT[paper ? 1 : 0][q.lv] || col,
  /* 几样写成一行，名字小、数大。o：a 对齐，col 数的颜色，dm 名字的颜色，num zh 两种字体，small 名字多大，gap 两样隔多远，line 描边，max 最宽，paper 浅色底。交回宽度，没给 col 就只量 */
  temps(g, l, x, y, size, o) {
    const z = o.small || Math.round(size * .78), e = Math.round(size * .26), gap = o.gap == null ? size * .8 : o.gap, ln = o.line && {line: o.line}, ws = l.map(q => [P2.w(g, q.name, z, o.zh), P2.num(g, q.t, 0, 0, size, 0, o.num)]), w = ws.reduce((a, b) => a + b[0] + e + b[1] + gap, -gap), k = o.max && w > o.max ? o.max / w : 1; if (!o.col) return w * k;
    g.save(); g.translate(o.a === 'l' ? x : o.a === 'r' ? x - w * k : x - w * k / 2, y); g.scale(k, 1); let at = 0; l.forEach((q, i) => { const c = P2.heat(q, 0, o.paper); P2.t(g, q.name, at, (size - z) * .2, z, c || o.dm || o.col, Object.assign({}, o.zh, ln, {a: 'l'})); at += ws[i][0] + e; P2.num(g, q.t, at, 0, size, c || o.col, Object.assign({}, o.num, ln, {a: 'l'})); at += ws[i][1] + gap; }); g.restore(); return w * k;
  },
  /* 慢变的数，变了才重画文字层 */
  key: D => [D.demo, D.temps.map(q => q.t + q.lv).join(), D.gear, D.gearN, D.mode, D.hyb, D.four, D.soc, D.fuel, D.ev, D.dte, D.odo, D.trip && D.trip.toFixed(1), D.air, D.clock, D.revs ? D.rear : '', D.limit, D.over, D.nav.icon, P2.dist(D.nav.dist), D.nav.road, D.warn.join(), D.lockF, D.four, D.lockR, D.acc.on, D.acc.set, D.live, D.engOn, D.steerHeat, D.tripFuel, D.epb, D.tyre.map(t => (t.p || 0).toFixed(1) + t.t).join()].join('|'),
  /* 转向灯箭头，d = -1 左，1 右 */
  sig(g, x, y, s, d, col, glow) { g.save(); g.translate(x, y); g.scale(d * s / 40, s / 40); P2.poly(g, [[20, 0], [1, -17], [1, -7.5], [-18, -7.5], [-18, 7.5], [1, 7.5], [1, 17]]); g.fillStyle = col; if (glow !== 0) { g.shadowColor = col; g.shadowBlur = glow || 14; } g.fill(); g.restore(); },
  pill(g, x, y, w, h, bg, line, lw, r) { P2.rr(g, x - w / 2, y - h / 2, w, h, r == null ? h / 2 : r); if (bg) { g.fillStyle = bg; g.fill(); } if (line) { g.strokeStyle = line; g.lineWidth = lw || 1.5; g.stroke(); } },
  /* 画一次存成小图，以后每帧只贴图：指针、带光晕的大数字都这样，省时间 */
  spr(id, k, w, h, f) { let c = P2.box[id]; if (!c) { c = P2.box[id] = document.createElement('canvas'); c.k = null; } if (c.k !== k) { c.width = Math.ceil(w); c.height = Math.ceil(h); c.k = k; const g = c.getContext('2d'); f(g); } return c; },
  box: {}, flush() { P2.box = {}; },
  big(g, id, s, x, y, size, col, o) { const w = (o && o.max || size * 2.2) + 70, h = size * 1.35 + 50, c = P2.spr(id, s + col, w, h, q => P2.t(q, s, w / 2, h / 2, size, col, Object.assign({}, o, {a: 'c'}))); g.drawImage(c, Math.round(x - c.width / 2), Math.round(y - c.height / 2)); },
  /* 指针：f 在一张小图上画一根朝上的针，圆心在 (w/2, len+20) */
  needle(g, id, cx, cy, a, len, w, k, f) { const c = P2.spr(id, k, w, len + 40, q => { q.translate(w / 2, len + 20); f(q); }); g.save(); g.translate(cx, cy); g.rotate(a * RAD); g.drawImage(c, -w / 2, -len - 20); g.restore(); },
  /* 取整：差不到一格的不算变 */
  step: (v, s) => Math.round(v / s) * s,
  /* 新来的提醒闪四秒，之后一直亮着。id 是谁在问，k 是提醒的内容，空的是没有 */
  flash(id, k, t) { const f = P2.seen[id] || (P2.seen[id] = {}); if (f.k !== k) { f.k = k; f.t = t; } return !!k && (t - f.t > 4 || (t - f.t) * 5 % 2 < 1); }, seen: {},
  /* ---- 动力表。混动时一圈分成两半：左边转速，右边电功率，都从下往上长，中间留一条缝。这三个把数换成角度；marks 写刻度上的数，col 是 [平常, 回收, 过高] */
  rpA: k => -135 + 128 * k, elA: k => 135 - 128 * (1 + (k < 0 ? k : 2 * k)) / 3, pwA: p => -135 + 270 * (p + 60) / 210,
  marks(g, D, x, y, r, size, col, o) {
    if (!D.split) { P2.nums(g, x, y, r, -135, 135, D.pw.marks, size, i => D.pw.id !== 'rpm' && i < 2 ? col[1] : i > 5 ? col[2] : col[0], o); return; }
    P2.nums(g, x, y, r, -135, P2.rpA(1), D.rp.marks, size, i => i > 4 ? col[2] : col[0], o); P2.nums(g, x, y, r, 135, P2.elA(1), D.el.marks, size, i => i < 2 ? col[1] : col[0], o);
  },
  /* 圆表上会动的几块，坐标都是整块屏的。o：x y 圆心，r 画到多远；lit(g, a, b, q) 点亮 a 到 b 度，pin(g, a, q) 画指针，q 是 {id, neg 在往电池里充, hot 过高}；
     one rp el 写中间的数：整圈时一个，分两半时左右各一个；one 和 el 多给一个 P2.pw、P2.el 的结果。more 是 [框, 画法]，写主表旁边最要紧的一样 */
  dial(o) {
    const {x, y, r} = o, at = a => P2.step(a, .25), put = (g, id, z, a, neg, hot) => { const q = {id, neg, hot}; if (Math.abs(a - z) > .4) o.lit(g, Math.min(a, z), Math.max(a, z), q); if (o.pin) o.pin(g, a, q); }, box = [x - r, y - r, 2 * r, 2 * r];
    return [
      {box, key: D => D.split ? '' : P2.pw(D) + ',' + at(P2.pwA(D.pw.p)), draw(g, D, S) { const p = S.sweep > 0 ? 210 * S.sweep - 60 : D.pw.p; put(g, 'pw', P2.pwA(0), P2.pwA(p), p < 0, p > 120); o.one(g, D, P2.pw(D)); }},
      {box: [x - r, y - r, r + 12, 2 * r], key: D => D.split ? D.rp.text + ',' + at(P2.rpA(D.rp.k)) : '', draw(g, D, S) { const k = Math.max(D.rp.k, S.sweep); put(g, 'rp', -135, P2.rpA(k), false, k > 5 / 6); o.rp(g, D); }},
      {box: [x - 12, y - r, r + 12, 2 * r], key: D => D.split ? P2.el(D) + ',' + at(P2.elA(D.el.k)) : '', draw(g, D, S) { const k = S.sweep > 0 ? 1.5 * S.sweep - .5 : D.el.k; put(g, 'el', P2.elA(0), P2.elA(k), k < 0, false); o.el(g, D, P2.el(D)); }}
    ].concat(o.more ? {box: o.more[0], key: D => { const f = P2.facts(D)[0]; return f ? f.join() : ''; }, draw(g, D) { o.more[1](g, P2.facts(D)[0], D); }} : []);
  },
  /* 电功率、主表怎么写：[数, 名字, 在往电池里充]。有“回收”“充电”这个词就不写负号 */
  el(D) { const E = D.el, w = E.word; return [w ? E.text.replace('-', '') : E.text, w || '电功率', !!w || E.k < -.01]; },
  pw: D => D.pw.id === 'power' ? P2.el(D) : [D.pw.text, D.pw.name, D.pw.k < -.01],
  /* 主表以外还要写的：[名字, 数, 单位]，要紧的在前。停着时说电用到哪去了 */
  facts(D) {
    const U = D.us, id = D.pw.id, l = [], rp = D.rp.on && D.engOn ? ['转速', D.rp.text, 'rpm'] : null, e = P2.el(D), el = [e[1], e[0], 'kW'], ot = ['能量输出', D.ot.text, '%'];
    if (D.split) return [ot]; if (id === 'use') { if (U.on) l.push(...U.kind === 'charge' ? [['充进', U.sum, 'kWh'], ['充了', U.time, ''], ['电量', P2.n(D.soc), '%']] : [['空调', U.ac, 'kW'], [U.name, U.sum, 'kWh'], ['测了', U.time, '']]); if (U.left) l.push(['还能用', U.left, '']); } else l.push(...id === 'rpm' ? [el, ot] : [id === 'power' ? ot : el]);
    if (rp && id !== 'rpm') l.push(rp); return l;
  },
  /* 空地方写的几样，变得很慢。停着时是这次用了多少电、多久、还能用多久；开着时是这次走了多远、百公里用多少 */
  trip(D) {
    if (D.pw.id === 'use') return P2.facts(D).slice(1); const l = D.split ? [] : P2.facts(D).slice(1), U = D.us; if (D.trip != null) l.push(['本次', P2.n(D.trip, 1), 'km']); if (U.kind === 'drive' && U.per) l.push(['百公里', U.per, 'kWh']); if (D.tripFuel != null) l.push(['百公里', D.tripFuel.toFixed(1), 'L']); return l.length ? l.slice(0, 3) : [['本次', '--', 'km']];
  },
  /* 停着时的一条：这次停车用了多少、测了多久、还能用多久，几格平分。o：box 框，bg(g, n) 画底子，n 是几格；size 数多大，其余同 rich；on(D, S) 什么时候显示，不写就是一直 */
  strip(o) {
    const [x, y, w, h] = o.box, list = D => P2.facts(D).slice(o.from == null ? 1 : o.from); return {box: o.box, key: (D, S) => D.pw.id === 'use' && (!o.on || o.on(D, S)) ? list(D).join() : '', draw(g, D) { const l = list(D), c = w / l.length; if (!l.length) return; if (o.bg) o.bg(g, l.length); l.forEach((q, i) => P2.rich(g, q.join(' '), x + c * (i + .5), y + h / 2 + 1, o.size || 25, o.col, Object.assign({max: c - 16}, o))); }};
  },
  /* 坡度、侧倾：窗口两边的弧形刻度，左右各一小块，主题放进 fast 里。on(D, S)：什么时候显示 */
  tilts(o, on) {
    const cx = o.x, cy = o.y, r = o.r, h = Math.ceil(r * .49 + 14), x0 = Math.floor((r - 16) * .87) - 2, w = Math.ceil(Math.max(r + 17, o.dx + 42)) - x0;
    return [-1, 1].map(s => ({box: [s < 0 ? cx - x0 - w : cx + x0, cy - h, w, 2 * h], key: (D, S) => on(D, S) ? (s < 0 ? D.pitch : D.roll) == null ? '--' : P2.step(s < 0 ? D.pitchF : D.rollF, .5) + '°' : '', draw(g, D) {
      const c = o.col, v = s < 0 ? D.pitchF : D.rollF, x = cx + s * o.dx; g.lineWidth = 2; g.strokeStyle = P2.rgba(c, .5); g.beginPath(); for (let i = -4; i <= 4; i++) { const b = 90 * s + i * 7, u = P2.xy(cx, cy, r, b), q = P2.xy(cx, cy, r + (i % 2 ? 8 : 15), b); g.moveTo(u[0], u[1]); g.lineTo(q[0], q[1]); } g.stroke();
      P2.turn(g, cx, cy, 90 * s + Math.max(-40, Math.min(40, v)) * .7, () => { g.fillStyle = o.hot; P2.poly(g, [[0, -r + 2], [-7, -r + 15], [7, -r + 15]]); g.fill(); }); P2.t(g, s < 0 ? '坡度' : '侧倾', x, cy - 22, o.small || 16, P2.rgba(c, .8), o); P2.t(g, (s < 0 ? D.pitch : D.roll) == null ? '--' : (Math.round(v) > 0 ? '+' : '') + Math.round(v) + '°', x, cy + 4, o.size || 30, c, o);
    }}));
  },
  /* 罗盘带也是会动的一小块 */
  belt: (x, y, w, col, hot, o, on) => ({box: [x - w / 2, y - 30, w, 60], key: (D, S) => D.heading == null || !on(D, S) ? '' : P2.step(D.heading, .25) + '°', draw(g, D) { P2.compass(g, D, x, y, w, col, hot, o); }}),
  /* 机械里程表那样的滚轮数字 */
  drum(g, v, x, y, n, w, h, o) {
    const x0 = x - n * w / 2, f = v == null ? 0 : Math.max(0, v); g.save(); P2.rr(g, x0 - 3, y - h / 2 - 3, n * w + 6, h + 6, 4); g.fillStyle = o.edge || '#050505'; g.fill(); g.beginPath(); g.rect(x0, y - h / 2, n * w, h); g.clip();
    for (let i = 0; i < n; i++) { const p = Math.pow(10, n - 1 - i), q = f / p, d = Math.floor(q) % 10, lo = f % p / p, k = i === n - 1 ? (o.roll ? q - Math.floor(q) : 0) : o.roll && lo > 1 - 1 / p ? (lo - (1 - 1 / p)) * p : 0, xx = x0 + i * w; g.fillStyle = P2.lg(g, 0, y - h / 2, 0, y + h / 2, o.bg || ['#0c0c0c', '#2b2b2b', '#0c0c0c']); g.fillRect(xx + .6, y - h / 2, w - 1.2, h); if (v == null) { P2.t(g, '-', xx + w / 2, y, h * .7, o.col, o); continue; } P2.t(g, d, xx + w / 2, y + 1 - k * h, h * .82, o.col, o); if (k > 0) P2.t(g, (d + 1) % 10, xx + w / 2, y + 1 + (1 - k) * h, h * .82, o.col, o); } g.restore();
  },
  /* 四个胎：车在中间，压力在两边 */
  tyres(g, D, x, y, o) { const c = o.col, W = o.w || 74, H = o.h || 40; P2.rr(g, x - 15, y - H * .92, 30, H * 1.84, 11); g.strokeStyle = o.line || P2.rgba(c, .5); g.lineWidth = 2; g.stroke(); g.beginPath(); g.moveTo(x - 10, y - H * .35); g.quadraticCurveTo(x, y - H * .5, x + 10, y - H * .35); g.moveTo(x - 10, y + H * .45); g.lineTo(x + 10, y + H * .45); g.stroke();
    D.tyre.forEach((q, i) => { const s = i % 2 ? 1 : -1, yy = y + (i < 2 ? -1 : 1) * H * .55, k = q.bad ? o.bad || '#ff5a4a' : c; P2.rr(g, x + s * 18 - 4, yy - 10, 8, 20, 3); g.fillStyle = q.bad ? k : o.wheel || P2.rgba(c, .7); g.fill(); P2.t(g, q.p == null ? '--' : q.p.toFixed(1), x + s * 29, yy - (o.temp ? 6 : 0), o.size || 21, k, {a: s > 0 ? 'l' : 'r', f: o.f, w: o.fw}); if (o.temp) P2.t(g, q.t == null ? '' : q.t + '°', x + s * 29, yy + 12, (o.size || 21) * .68, o.dim || P2.rgba(c, .6), {a: s > 0 ? 'l' : 'r', f: o.f}); }); }
};
