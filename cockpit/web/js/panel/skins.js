/* 四套风格的名字和每个场景背后那幅画。画是算出来的 SVG，颜色全用样式里的变量，换深浅不用重画。
   只在换场景、换大小时画一次，画好了就不动。 */
'use strict';
const Skins = (function () {
  const me = {NAMES: {stone: '石墨', draft: '图纸', sand: '砂岩', paper: '纸'}, ARTS: {city: '街道', far: '远山', trail: '山地', charge: '充电', park: '停车'}};
  const r0 = v => Math.round(v), rnd = s => () => { s = s + 0x6D2B79F5 | 0; let t = Math.imul(s ^ s >>> 15, 1 | s); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; };
  const P = (c, d, x) => '<path class="' + c + '" d="' + d + '"' + (x || '') + '/>', box = (c, x, y, w, h, x2) => '<rect class="' + c + '" x="' + r0(x) + '" y="' + r0(y) + '" width="' + r0(w) + '" height="' + r0(h) + '"' + (x2 || '') + '/>', dot = (c, x, y, r) => '<circle class="' + c + '" cx="' + r0(x) + '" cy="' + r0(y) + '" r="' + r0(r) + '"/>';
  /* 一道起伏的地平线，下面填满 */
  function ridge(W, H, y, amp, seed, sharp) {
    const f = rnd(seed), q = [0, 1, 2, 3].map(i => [f() * 7, (1.1 + i * 1.7 + f()) * (sharp || 1), 1 / (1 + i * .9)]), at = x => y + amp * q.reduce((s, z) => s + Math.sin(x / W * 6.28 * z[1] * .5 + z[0]) * z[2], 0) / 2, n = 26; let d = 'M0,' + r0(at(0));
    for (let i = 1; i <= n; i++) { const a = (i - .5) / n * W, b = i / n * W; d += 'Q' + r0(a) + ',' + r0(at(a) * 2 - (at((i - 1) / n * W) + at(b)) / 2) + ' ' + r0(b) + ',' + r0(at(b)); } return d + 'V' + H + 'H0z';
  }
  /* 有棱有角的山 */
  function peaks(W, H, base, top, n, seed) { const f = rnd(seed); let d = 'M0,' + H, l = ''; const pts = []; for (let i = 0; i <= n * 2; i++) pts.push([r0(W * (i + (f() - .5) * .7) / (n * 2)), r0(i % 2 ? top + (base - top) * f() * .55 : base - (base - top) * f() * .3)]); pts[0][0] = -20; pts[n * 2][0] = W + 20; for (const p of pts) d += 'L' + p; for (let i = 1; i < n * 2; i += 2) { const a = pts[i], b = pts[i + 1], m = [r0(a[0] + (b[0] - a[0]) * .18), r0(a[1] + (H - a[1]) * .52)]; l += 'M' + a + 'L' + b + 'L' + [b[0], H] + 'L' + [r0(a[0] - (b[0] - a[0]) * .1), H] + 'L' + m + 'z'; } return [d + 'L' + (W + 20) + ',' + H + 'z', l]; }
  /* 等高线：几个小山包加起来的高度，按格子找出一样高的线，连起来 */
  function contour(W, H, n, hills) {
    const C = 46, L = Math.max(8, Math.round(C * H / W)), a = H / W, v = [];
    for (let y = 0; y <= L; y++) for (let x = 0; x <= C; x++) { const u = x / C, w = y / L; v.push(hills.reduce((s, q) => { const dx = u - q[0], dy = (w - q[1]) * a; return s + q[3] * Math.exp(-(dx * dx + dy * dy) / (q[2] * q[2] * .5)); }, 0)); }
    const top = Math.max.apply(null, v), out = [];
    for (let k = 1; k <= n; k++) {
      const z = top * k / (n + 1), join = {}, seg = [], key = p => p[0] + ',' + p[1], E = (i, j, x0, y0, x1, y1) => { const t = (z - v[i]) / (v[j] - v[i]); return [r0((x0 + (x1 - x0) * t) / C * W), r0((y0 + (y1 - y0) * t) / L * H)]; };
      for (let y = 0; y < L; y++) for (let x = 0; x < C; x++) { const i = y * (C + 1) + x, q = [i, i + 1, i + C + 2, i + C + 1], p = []; const c = [[0, 1, x, y, x + 1, y], [1, 2, x + 1, y, x + 1, y + 1], [3, 2, x, y + 1, x + 1, y + 1], [0, 3, x, y, x, y + 1]]; for (const e of c) if (v[q[e[0]]] > z !== v[q[e[1]]] > z) p.push(E(q[e[0]], q[e[1]], e[2], e[3], e[4], e[5])); for (let m = 0; m + 1 < p.length; m += 2) if (key(p[m]) !== key(p[m + 1])) { seg.push([p[m], p[m + 1]]); const s = seg.length - 1; for (const e of [0, 1]) (join[key(p[m + e])] = join[key(p[m + e])] || []).push(s); } }
      const used = {}; let d = '';
      for (let s = 0; s < seg.length; s++) { if (used[s]) continue; used[s] = 1; const l = seg[s].slice(); for (const end of [1, 0]) for (;;) { const p = end ? l[l.length - 1] : l[0], m = (join[key(p)] || []).filter(i => !used[i])[0]; if (m == null) break; used[m] = 1; const o = key(seg[m][0]) === key(p) ? seg[m][1] : seg[m][0]; if (end) l.push(o); else l.unshift(o); }
        if (l.length < 4) continue; const mid = (a, b) => [r0((a[0] + b[0]) / 2), r0((a[1] + b[1]) / 2)], loop = key(l[0]) === key(l[l.length - 1]); let q = 'M' + (loop ? mid(l[0], l[1]) : l[0]); for (let i = 1; i < l.length - 1; i++) q += 'Q' + l[i] + ' ' + mid(l[i], l[i + 1]); d += loop ? q + 'Q' + l[0] + ' ' + mid(l[0], l[1]) + 'z' : q + 'L' + l[l.length - 1]; }
      out.push(d);
    }
    return out;
  }
  /* 图纸上的格子 */
  const grid = (W, H) => { let d = ''; for (let x = 50; x < W; x += 50) d += 'M' + x + ',0V' + H; for (let y = 50; y < H; y += 50) d += 'M0,' + y + 'H' + W; return P('gr', d); };
  const lines = (c, l, each) => l.map((d, i) => P(c + (each && (i + 1) % each === 0 ? ' thick' : ''), d)).join('');

  const ART = {
    stone: {
      /* 从天上看的街区 */
      city(W, H) { const f = rnd(11); let s = '<g transform="rotate(-9 ' + W / 2 + ' ' + H / 2 + ')">', y = -260; while (y < H + 300) { const h = 130 + f() * 150; let x = -300; while (x < W + 300) { const w = 150 + f() * 330; s += box(f() > .72 ? 'g2' : 'g1', x, y, w, h); x += w + (f() > .8 ? 74 : 20); } y += h + (f() > .7 ? 74 : 20); } return s + '</g>'; },
      far(W, H) { return P('g1', peaks(W, H, H * .62, H * .2, 7, 5)[0]) + P('g2', peaks(W, H, H * .8, H * .42, 9, 21)[0]) + P('g3', ridge(W, H, H * .93, 70, 8)); },
      trail(W, H) { const a = peaks(W, H, H * .7, H * .04, 5, 31), b = peaks(W, H, H * .96, H * .36, 7, 44); return P('g1', a[0]) + P('g0', a[1]) + P('g2', b[0]) + P('g1', b[1]); },
      charge(W, H) { return box('g1', 0, H * .74, W, H * .26) + P('g2', 'M' + W * .02 + ',' + H + 'L' + W * .1 + ',' + H * .74 + 'H' + W * .47 + 'L' + W * .55 + ',' + H + 'z'); },
      /* 车位：地上两道白线往远处收 */
      park(W, H) { const y = H * .58; let s = box('g1', 0, y, W, H - y); for (let i = -4; i < 9; i++) { const a = W * (.3 + i * .09), b = W * (.3 + i * .24 - .02); s += P('g2', 'M' + r0(a) + ',' + r0(y) + 'H' + r0(a + 9) + 'L' + r0(b + 46) + ',' + H + 'H' + r0(b) + 'z'); } return s; }
    },
    draft: {
      city(W, H) { const f = rnd(3); let s = ''; for (let i = 0; i < 7; i++) { const x = W * (i + .3 + f() * .5) / 7, k = (f() - .5) * 260; s += P('gl', 'M' + r0(x) + ',0L' + r0(x + k) + ',' + H + 'M' + r0(x + 34) + ',0L' + r0(x + k + 34) + ',' + H) + P('gl dash', 'M' + r0(x + 17) + ',0L' + r0(x + k + 17) + ',' + H); } for (let i = 0; i < 3; i++) { const y = H * (i + .25 + f() * .4) / 3, k = (f() - .5) * 220; s += P('gl', 'M0,' + r0(y) + 'L' + W + ',' + r0(y + k) + 'M0,' + r0(y + 34) + 'L' + W + ',' + r0(y + k + 34)); } return s; },
      far(W, H) { return P('gl', ridge(W, H, H * .3, 150, 5)) + P('gl', ridge(W, H, H * .5, 120, 12)) + P('gl dash', ridge(W, H, H * .68, 90, 31)) + P('gl', ridge(W, H, H * .84, 70, 18)); },
      trail(W, H) { const x = W * .24, y = H * .46; let s = ''; for (let i = 1; i < 9; i++) s += dot('gl' + (i % 2 ? ' dash' : ''), x, y, i * 120); for (let a = 0; a < 360; a += 15) { const c = Math.cos(a * Math.PI / 180), d = Math.sin(a * Math.PI / 180); s += P('gl', 'M' + r0(x + c * 120) + ',' + r0(y + d * 120) + 'L' + r0(x + c * 1000) + ',' + r0(y + d * 1000)); } return s; },
      charge(W, H) { let s = ''; for (let i = 0; i < 9; i++) { const y = H * .1 + i * 34, x = W * .55 + i * 34; s += P('gl', 'M' + W + ',' + r0(y) + 'H' + r0(x) + 'V' + r0(H * .9 - i * 20) + 'H0'); } return s; },
      park(W, H) { let s = ''; for (let i = 0; i < 9; i++) { const x = W * i / 8; s += P('gl', 'M' + r0(x) + ',' + r0(H * .12) + 'V' + r0(H * .46) + 'M' + r0(x + 90) + ',' + r0(H * .56) + 'V' + r0(H * .9)); } return s + P('gl', 'M0,' + r0(H * .12) + 'H' + W + 'M0,' + r0(H * .9) + 'H' + W) + P('gl dash', 'M0,' + r0(H * .51) + 'H' + W); }
    },
    sand: {
      city(W, H) { return lines('gl', contour(W, H, 11, [[.12, .9, .2, 1], [.3, .1, .13, .6], [.56, .7, .16, .9], [.82, .2, .2, 1.1], [1.02, .95, .14, .7]]), 5) + P('g1', ridge(W, H, H * .9, 60, 3)) + P('g2', ridge(W, H, H * 1.02, 50, 9)); },
      far(W, H) { return dot('sun', W * .73, H * .44, H * .3) + P('g1', ridge(W, H, H * .56, 120, 2)) + P('g2', ridge(W, H, H * .7, 90, 14)) + P('g3', ridge(W, H, H * .84, 70, 6)) + P('g4', ridge(W, H, H * .97, 50, 19)); },
      trail(W, H) { return lines('gl', contour(W, H, 17, [[.2, .45, .2, 1.3], [.42, 1.0, .12, .6], [.66, .2, .15, .9], [.9, .75, .2, 1.2], [.02, 1.05, .12, .5]]), 5); },
      charge(W, H) { return P('g1', ridge(W, H, H * .66, 90, 23)) + P('g2', ridge(W, H, H * .8, 70, 4)) + P('g3', ridge(W, H, H * .93, 50, 17)); },
      park(W, H) { const f = rnd(4); let s = ''; for (let i = 0; i < 46; i++) s += dot('star', f() * W, f() * H * .5, 1 + f() * 2.4); return '<g class=night>' + s + '</g>' + dot('sun', W * .16, H * .36, H * .3) + P('g1', ridge(W, H, H * .58, 90, 27)) + P('g2', ridge(W, H, H * .74, 80, 33)) + P('g3', ridge(W, H, H * .9, 60, 12)); }
    },
    paper: {
      city(W, H) { return dot('sun', W * .215, H * .3, H * .25); },
      far(W, H) { return P('g1', ridge(W, H, H * .72, 100, 16)); },
      trail(W, H) { return dot('sun', W * .138, H * .35, H * .3) + lines('gl', contour(W, H, 9, [[.05, 1, .2, 1], [.5, 1.1, .22, 1.1], [.95, .9, .2, 1]]), 0); },
      charge(W, H) { return dot('sun', W * .28, H * .34, H * .3); },
      park(W, H) { return dot('sun', W * .2, H * .3, H * .25); }
    }
  };
  /* 歌没有封面时画一张，照着歌名来，同一首总是同一张。k 是宽是高的几倍 */
  me.cover = (style, text, k) => {
    let h = 7; for (const c of text) h = h * 31 + c.charCodeAt(0) | 0; const f = rnd(h), W = r0(400 * (k || 1)), H = 400; let s = '';
    if (style === 'stone') { const n = Math.max(2, Math.round(W / 200)), z = W / n; for (let y = 0; y < 2; y++) for (let x = 0; x < n; x++) { const q = Math.floor(f() * 4), X = x * z, Y = y * 200, cx = X + (q & 1 ? z : 0), cy = Y + (q & 2 ? 200 : 0), a = [X + z, X][q & 1], b = [Y + 200, Y][q >> 1]; s += box('v' + Math.floor(f() * 2), X, Y, z + 1, 201) + P('v' + (2 + Math.floor(f() * 2)), 'M' + cx + ',' + cy + 'H' + a + 'A' + z + ' 200 0 0 ' + (q === 0 || q === 3 ? 1 : 0) + ' ' + cx + ',' + b + 'z'); } }
    if (style === 'draft') { const x = W / 2; for (let i = 1; i < 9; i++) s += dot('vl' + (i % 3 ? '' : ' v2'), x, 200, i * 21); s += P('vl dash', 'M0,200H' + W + 'M' + x + ',0V400') + P('vl', 'M0,400L' + (x - 119) + ',319M' + W + ',0L' + (x + 119) + ',81') + dot('v3', x, 200, 7); }
    if (style === 'sand') s = box('v0', 0, 0, W, H) + dot('v3', W * (.3 + f() * .4), 150, 78) + P('v1', ridge(W, H, 220, 90, h)) + P('v2', ridge(W, H, 300, 70, h + 5)) + P('v4', ridge(W, H, 370, 50, h + 9));
    if (style === 'paper') { const x = W * (.36 + f() * .28), y = 160 + f() * 80; s = dot('v3', x, y, 118) + dot('vl', x + (f() - .5) * 90, y + 60 * f(), 118) + P('vl', 'M0,' + r0(y + 90) + 'H' + W); }
    return '<svg class=cvr viewBox="0 0 ' + W + ' ' + H + '" preserveAspectRatio="xMidYMid slice">' + s + '</svg>';
  };
  /* 摆着自己那台车的底：一个圆、一条地平线。K 是宽是高的几倍 */
  me.plinth = (style, k) => {
    const W = r0(400 * k), x = W / 2, S = {stone: () => box('v0', 0, 0, W, 400) + dot('v1', x, 190, 168) + box('v4', 0, 286, W, 114), draft: () => P('vl', 'M0,306H' + W + 'M0,346H' + W) + P('vl dash', 'M' + x + ',0V346M0,186H' + W), sand: () => box('v0', 0, 0, W, 400) + dot('v3', x * .72, 150, 104) + P('v1', ridge(W, 400, 226, 60, 41)) + P('v4', ridge(W, 400, 318, 24, 9)), paper: () => P('vl', 'M0,318H' + W)};
    return '<svg class="cvr pln" viewBox="0 0 ' + W + ' 400" preserveAspectRatio="xMidYMid slice">' + S[style]() + '</svg>';
  };
  me.art = (style, kind, W, H) => { W = r0(W); H = r0(H); return '<svg class=art width="' + W + '" height="' + H + '" viewBox="0 0 ' + W + ' ' + H + '" preserveAspectRatio="xMidYMax slice">' + (style === 'draft' ? grid(W, H) : '') + ART[style][kind](W, H) + '</svg>'; };
  return me;
})();
