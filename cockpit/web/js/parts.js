/* 自绘画面用的组件。每个组件一个 draw(g, w, h, D, L, p, S)，左上角是 (0,0)，多大都要排得下。
   key() 返回的字串变了才重画，所以会动的数要先取整。L 是样式（颜色、字体），p 是这个组件自己的选项。
   need 是取起来费事的数里用到哪几个：rpm pedal throttle torque steer tilt gps，还有 slow（水温、变速箱油温、机盖，哪个画面都取），车机只取现在用得到的。pw 是画了动力表。
   {name 名字, cat 分类, size {c: 仪表上的默认大小, h: HUD 上的}, styles [[编号, 名字]], opts 额外的选项, live 由别处画的（图片视频、摄像头、三维车）} */
'use strict';
const STYLES = {
  clean: {name: '清晰', tx: '#f2f8fd', ac: '#4fc3ff', a2: '#ffb04a', ok: '#4fe3a4', bad: '#ff5a4a', f: F.cond},
  mono: {name: '极简', tx: '#ffffff', ac: '#ffffff', a2: '#ffd24a', ok: '#ffffff', bad: '#ff5a4a', f: F.tech},
  tech: {name: '科技', tx: '#e9fbff', ac: '#5fe6ff', a2: '#ffab2e', ok: '#5cf0b0', bad: '#ff5442', f: F.tech, box: 'cut', glow: 1},
  race: {name: '赛道', tx: '#ffffff', ac: '#ff4a36', a2: '#ffd24a', ok: '#4dffa6', bad: '#ff3a2a', f: F.cond, it: 1, box: 'skew'},
  trail: {name: '越野', tx: '#fff3e0', ac: '#ffa53d', a2: '#ff6a3a', ok: '#a8e36a', bad: '#ff4d3d', f: F.cond, box: 'cut'},
  jade: {name: '国风', tx: '#fff0c2', ac: '#ffcf6a', a2: '#ff8a5a', ok: '#8fe8b8', bad: '#ff6a4a', f: F.rom, z: F.song, box: 'fret'},
  cat: {name: '萌猫', tx: '#ffeef2', ac: '#ff9fb6', a2: '#ffd08a', ok: '#8ff0c4', bad: '#ff6f6f', f: F.cute, z: F.cat, zw: 400, box: 'round'},
  pixel: {name: '像素', tx: '#ffffff', ac: '#7ee04a', a2: '#ffd34a', ok: '#7ee04a', bad: '#ff5a4a', f: F.tech, box: 'step'}
};
/* 换个主色时，暗一点的字和底色跟着算 */
function lookOf(id, col, hud, card) {
  const b = STYLES[id] || STYLES.clean, L = Object.assign({}, b); if (col) { L.ac = col; if (id === 'mono') L.ok = col; }
  L.hud = hud; L.card = card; L.dm = P2.rgba(L.tx, hud ? .9 : card ? .74 : .88); L.off = P2.rgba(L.tx, hud ? .2 : .17); L.w = 700; L.edge = hud || card === 'solid' ? 0 : card ? .06 : .11; return L;
}
const Parts = (function () {
  /* 选项 rest（这时让位）和 only（只在这时画）能写的情况，写几个用空格隔开：nav 有导航，dir 有方向数据，lane 有车道，alert 有提醒或者前面有电子眼，warn 有提醒，park 停着看用电 */
  const WHEN = {nav: (D, S) => !!S.nav(), dir: D => D.heading != null, lane: D => !!(D.nav.lanes && D.nav.lanes.length), alert: (D, S) => { const n = S.nav(); return D.warn.length > 0 || !!(n && n.eye && n.eye.d < 1000); }, warn: D => D.warn.length > 0, park: D => D.pw.id === 'use'};
  const when = (t, D, S) => t.split(' ').some(k => WHEN[k] && WHEN[k](D, S)), away = (p, D, S) => !!(p.rest && when(p.rest, D, S) || p.only && !when(p.only, D, S));
  const all = {}, ids = [], def = (id, d) => { const key = d.key; if (key) d.key = (D, p, S) => away(p, D, S) ? '让' : (S && S.which === 'hud' && d.glass && d.glass.key || key).call(d, D, p, S); d.id = id; d.size = d.size || {c: [300, 200], h: [90, 60]}; d.styles = d.styles || [['', '默认']]; all[id] = d; ids.push(id); };
  const num = v => v == null || isNaN(v) ? '--' : '' + Math.round(v), cl = (v, a, b) => Math.max(a, Math.min(b, v)), GEARS = ['P', 'R', 'N', 'D', 'M'];
  /* 写数字和字母；写中文用 Z，带样式里的中文字体。盖在画面上时描一圈暗边；没有底板的，小字也至少描这么宽，不然亮的地方看不清 */
  const ink = (L, z) => L.edge ? {line: ['rgba(0,0,0,.62)', L.edge > .1 ? Math.max(Math.min(6, z * .2), z * L.edge) : Math.max(1.5, z * L.edge)]} : null;
  const T = (g, L, s, x, y, size, col, o) => P2.t(g, s, x, y, size, col, Object.assign({f: L.f === F.rom && /[a-z\u4e00-\u9fff]/.test(s) ? F.song : L.f, w: L.w, italic: L.it}, ink(L, size), o));
  const zf = L => L.z ? L.z + ',' + L.f : L.f, Z = (g, L, s, x, y, size, col, o) => T(g, L, s, x, y, size, col, Object.assign({f: zf(L), w: L.zw || 700, italic: 0}, o));
  /* 一直在变的数，每位一样宽；R 是一行字，数大、名字和单位小，用空格隔开写 */
  const N = (g, L, s, x, y, z, col, o) => P2.num(g, s, x, y, z, col, Object.assign({f: L.f, w: L.w, italic: L.it}, ink(L, z), o));
  const R = (g, L, s, x, y, z, col, o) => P2.rich(g, s, x, y, z, col, Object.assign({num: {f: L.f, w: L.w, italic: L.it}, zh: {f: zf(L), w: L.zw || 700}, dm: L.dm}, ink(L, z), o));
  /* HUD 上的字再小也要看得清：汉字最小 11，数字最小 10 */
  const sm = (L, a, n) => L.hud ? Math.max(a, n || 11) : a;
  /* 一行字最大能写多大 */
  const fit = (g, L, s, w, h, o) => Math.max(8, Math.min(h, w / (P2.w(g, s, 100, Object.assign({f: L.f === F.rom && /[a-z\u4e00-\u9fff]/.test(s) ? F.song : L.f, w: L.w, italic: L.it}, o)) / 100)));
  const zfit = (g, L, s, w, h) => fit(g, L, s, w, h, {f: zf(L), w: L.zw || 700, italic: 0});
  const glow = (L, c, k) => L.glow ? {glow: [c, k]} : null, sty = (d, p) => { const a = d.styles; for (const s of a) if (s[0] === p.s) return p.s; return a[0][0]; };

  /* split：左右两个数，离中间 d，很小的表就从中间往两边写，三位数也不挨着。label：数下面的名字和单位，最小 16，窄了只写单位。big4：四位数最大能写多大，最小 18 */
  const split = (g, L, o, i, x, d, y, z, r) => { const tight = r < 70; N(g, L, o.text, x + (i ? 1 : -1) * (tight ? 5 : d), y, z, o.col, Object.assign(tight ? {a: i ? 'l' : 'r'} : {tab: i ? 2 : 0}, glow(L, L.ac, 8))); };
  const label = (g, L, o, x, y, z, max) => { z = Math.max(16, z); Z(g, L, !o.name || max < z * 3.8 ? o.unit : o.name + ' ' + o.unit, x, y, z, !o.col || o.col === L.tx ? L.dm : o.col, {max}); }, big4 = (g, L, w, h) => Math.max(18, fit(g, L, '8888', w, h));
  /* ---------------------------------------------------------------- 几种通用的表 */
  /* 圆表的一圈刻度和指针，从 a0 度起转 a 度，a 是负的就反着转。o: k 现在在几成，z 零点在几成，text 数，unit 单位，name 名字，marks 刻度字，sub 大格之间几小格，hot 从几成开始是红区 */
  function ring(g, x, y, r, L, o, S, a0, a) {
    const at = k => a0 + a * k, k = cl(K2.sweep(o.k, S), 0, 1), z = o.z || 0, n = o.marks.length - 1, t = Math.max(3, r * .055), hot = o.hot == null ? 2 : o.hot;
    P2.arc(g, x, y, r - t / 2, at(0), at(1), t, L.off); if (hot < 1) P2.arc(g, x, y, r - t / 2, at(hot), at(1), t, P2.rgba(L.bad, .4)); if (z > 0) P2.arc(g, x, y, r - t / 2, at(0), at(z), t, P2.rgba(L.ok, .32));
    if (Math.abs(k - z) > .002) { const c = k < z ? L.ok : k > hot ? L.bad : L.ac; if (L.glow) { g.save(); g.shadowColor = c; g.shadowBlur = t * 1.4; } P2.arc(g, x, y, r - t / 2, at(Math.min(k, z)), at(Math.max(k, z)), t, c); if (L.glow) g.restore(); }
    P2.ticks(g, x, y, r - t * 2.1, r - t * 1.35, a0, a0 + a, n * o.sub, Math.max(1, r * .008), L.dm, o.sub); P2.ticks(g, x, y, r - t * 2.9, r - t * 1.35, a0, a0 + a, n, Math.max(1.5, r * .016), L.tx);
    if (r > 90) P2.nums(g, x, y, r - t * 4.9, a0, a0 + a, o.marks, r * .125, i => i / n > hot + .001 ? L.bad : i / n < z - .001 ? L.ok : L.tx, {f: L.f, line: L.edge ? ['rgba(0,0,0,.6)', r * .016] : null});
    P2.turn(g, x, y, at(k), () => { g.beginPath(); g.moveTo(-r * .026, r * .11); g.lineTo(-r * .009, -r + t * 2.4); g.lineTo(r * .009, -r + t * 2.4); g.lineTo(r * .026, r * .11); g.closePath(); if (L.glow) { g.shadowColor = L.ac; g.shadowBlur = r * .08; } g.fillStyle = L.ac; g.fill(); });
  }
  const hub = (g, x, y, r, L) => { g.beginPath(); g.arc(x, y, r * .085, 0, TAU); g.fillStyle = L.hud ? '#000' : '#10151b'; g.fill(); g.lineWidth = Math.max(1.5, r * .022); g.strokeStyle = L.ac; g.stroke(); };
  function dial(g, w, h, L, o, S) {
    const r = Math.min(w, h * 1.08) * .485, x = w / 2, y = h / 2 + r * .035, big = r > 90; ring(g, x, y, r, L, o, S, -132, 264); hub(g, x, y, r, L);
    T(g, L, o.text, x, y + r * .47, Math.min(r * .4, fit(g, L, o.text, r * .9, r * .4)), o.col || L.tx, glow(L, L.ac, 8)); if (o.unit) Z(g, L, o.name && big ? o.name + ' ' + o.unit : o.unit, x, y + r * .76, sm(L, r * .13, 16), L.dm, {max: r * .95});
  }
  function band(g, x, y, r, L, o, S, a0, a) {
    const at = k => a0 + a * k, k = cl(K2.sweep(o.k, S), 0, 1), z = o.z || 0, t = Math.max(4, r * .105), n = Math.round(Math.max(24, r / 4.5) * Math.abs(a) / 252), hot = o.hot == null ? 2 : o.hot, lo = Math.min(k, z), hi = Math.max(k, z);
    P2.segs(g, x, y, r - t, r, a0, a0 + a, n, 1.5, (i, m) => m > lo && m <= hi && hi - lo > .004 ? (k < z ? L.ok : m > hot ? L.bad : L.ac) : m > hot ? P2.rgba(L.bad, .3) : z && m < z ? P2.rgba(L.ok, .26) : L.off);
    if (z) { const a = P2.xy(x, y, r - t * 1.35, at(z)), b = P2.xy(x, y, r + 1, at(z)); g.beginPath(); g.moveTo(a[0], a[1]); g.lineTo(b[0], b[1]); g.lineWidth = Math.max(1.5, r * .018); g.strokeStyle = L.tx; g.stroke(); }
  }
  /* 弧条加大数字 */
  function arc(g, w, h, L, o, S) {
    const r = Math.min(w, h * 1.12) * .48, x = w / 2, y = h / 2 + r * .07; band(g, x, y, r, L, o, S, -126, 252);
    T(g, L, o.text, x, y + r * .02, fit(g, L, o.text.length < 3 ? '888' : o.text, r * 1.36, r * .86), o.col || L.tx, glow(L, L.ac, 10)); if (L.hud) { if (o.unit) label(g, L, o, x, y + r * .7, r * .15, r * 1.4); return; } if (o.unit) T(g, L, o.unit, x, y + r * .52, r * .17, L.dm, {max: r}); if (o.name) Z(g, L, o.name, x, y + r * .8, Math.max(9, r * .145), L.dm, {max: r * 1.1});
  }
  /* 横条：上面名字和数，下面一排格子 */
  function bar(g, w, h, L, o, S) {
    const k = cl(K2.sweep(o.k, S), 0, 1), z = o.z || 0, hot = o.hot == null ? 2 : o.hot, two = h >= (L.hud ? 27 : 56), side = !two && w > h * 5 && h >= 14, tail = side ? P2.w(g, (o.wide || '888') + (o.unit === '%' ? '%' : ''), h * .74, {f: L.f, w: L.w, italic: L.it}) + 4 : 0, w1 = w; w -= tail; const bh = two ? Math.max(4, h * .26) : h * .5, by = two ? h - bh - h * .06 : (h - bh) / 2, n = Math.max(10, Math.min(46, Math.round(w / (bh * .62 + 3)))), gap = Math.max(1, w / n * .24), s = (w + gap) / n, sk = L.it || L.box === 'skew' ? bh * .4 : 0, ww = w - sk, st = (ww + gap) / n, lo = Math.min(k, z), hi = Math.max(k, z);
    for (let i = 0; i < n; i++) { const m = (i + .5) / n, on = m > lo && m <= hi && hi - lo > .006, x = i * st; g.beginPath(); g.moveTo(x + sk, by); g.lineTo(x + st - gap + sk, by); g.lineTo(x + st - gap, by + bh); g.lineTo(x, by + bh); g.closePath(); g.fillStyle = on ? (k < z ? L.ok : m > hot ? L.bad : L.ac) : m > hot ? P2.rgba(L.bad, .3) : L.off; g.fill(); }
    if (z) { g.fillStyle = L.tx; g.fillRect(ww * z - 1, by - bh * .22, Math.max(1.5, w * .006), bh * 1.44); }
    if (side) T(g, L, o.text + (o.unit === '%' && o.text !== '--' ? '%' : ''), w1, h / 2 + h * .04, h * .74, o.col || L.tx, {a: 'r'});
    if (two) { const th = by - h * .02, a = fit(g, L, (o.wide || '').length > 3 ? o.wide : '888', w * .5, th * .92), us = Math.min(sm(L, a * .42, 10), w * .09), it = L.it ? us * .2 : 0, uw = o.unit && w > h * 1.5 ? T(g, L, o.unit, w - it, th * .5 + a * .2, us, L.dm, {a: 'r', max: w * .18}) + a * .12 + it : 0, tw = T(g, L, o.text, w - uw, th / 2 + 1, a, o.col || L.tx, Object.assign({a: 'r', max: w * .6}, glow(L, L.ac, 6))) + uw; if (o.name) Z(g, L, o.name, 0, th * .54, sm(L, Math.min(th * .46, w * .1)), L.dm, {a: 'l', max: Math.max(10, w - tw - a * .3)}); }
  }
  /* 只有数字：横的单位在右边，很扁时写成一行，竖的名字和单位在下面 */
  function big(g, w, h, L, o) {
    const s = o.wide || '888'; if (!o.unit) { T(g, L, o.text, w / 2, h / 2 + h * .03, fit(g, L, s, w * .96, h * .98), o.col || L.tx, glow(L, L.ac, 10)); return; }
    if (o.name && h < 62 && w > h * 2.2) { R(g, L, o.name + ' ' + o.text + ' ' + o.unit, w / 2, h / 2 + 1, Math.min(h * .84, 44), o.col || L.tx, {max: w, tab: s}); return; }
    if (w > h * 1.7) { const a = fit(g, L, s, w * .74, h * .98), nw = P2.w(g, o.text, a, {f: L.f, w: L.w, italic: L.it}), gap = a * (L.it ? .18 : .1), uw = Math.min(w * .24, P2.w(g, o.unit, a * .3, {f: L.f, w: L.w})), x = (w - nw - uw - gap) / 2; T(g, L, o.text, x, h / 2 + h * .03, a, o.col || L.tx, Object.assign({a: 'l'}, glow(L, L.ac, 10))); T(g, L, o.unit, x + nw + gap, h / 2 + a * .24, a * .3, L.dm, {a: 'l', max: w * .24}); if (o.name) Z(g, L, o.name, x + nw + gap, h / 2 - a * .2, a * .22, L.dm, {a: 'l', max: w - x - nw - gap}); return; }
    const a = fit(g, L, s, w * .96, h * .74), y = h * .42; T(g, L, o.text, w / 2, y, a, o.col || L.tx, glow(L, L.ac, 10)); if (o.name) label(g, L, o, w / 2, Math.min(h - 10, y + a * .68), a * .24, w * .94); else T(g, L, o.unit, w / 2, Math.min(h - a * .12, y + a * .62), Math.max(9, a * .22), L.dm, {max: w * .9});
  }
  /* 混动时转速和电功率一起画，各占各的位置：转速在左边或者上面，发动机停了也不换。l 是这两样，最后的 more 是放得下才写的一行 */
  const both = (D, L) => { const e = P2.el(D), k = D.el.k; return [{text: D.rp.text, unit: 'rpm', name: '转速', k: D.rp.k, hot: 5 / 6, marks: D.rp.marks, sub: 5, wide: '8888', col: L.tx}, {text: e[0], unit: 'kW', name: e[1], k: (k < 0 ? 1 + k : 1 + 2 * k) / 3, z: 1 / 3, marks: D.el.marks, sub: 3, wide: '888', col: e[2] ? L.ok : L.tx}]; };
  const duo = {
    bar(g, w, h, L, l, S) { const up = h >= (L.hud ? 54 : 112) || w < h * 2.4, s = up ? h * .06 : w * .04, W = up ? w : (w - s) / 2, H = up ? (h - s) / 2 : h; l.forEach((o, i) => { g.save(); g.translate(up ? 0 : i * (W + s), up ? i * (H + s) : 0); bar(g, W, H, L, o, S); g.restore(); }); },
    num(g, w, h, L, l) {
      const up = w < h * 1.3, W = up ? w : w / 2, H = up ? h / 2 : h, one = H < 62 && W > H * 2.2, z = big4(g, L, W * (L.it ? .76 : .84), H * .62); l.forEach((o, i) => { const x = up ? w / 2 : W * (i + .5), y = up ? H * i : 0; if (one) { R(g, L, o.name + ' ' + o.text + ' ' + o.unit, x, y + H / 2 + 1, Math.min(H * .84, 44), o.col, {max: W * .94, tab: o.wide, dm: o.col === L.tx ? L.dm : o.col}); return; }
        N(g, L, o.text, x, y + H * .38, z, o.col, glow(L, L.ac, 8)); label(g, L, o, x, y + H * .84, Math.min(H * .22, W * .13), W * .94); }); g.fillStyle = L.off; if (up) g.fillRect(w * .2, h / 2 - 1, w * .6, 1.5); else g.fillRect(w / 2 - 1, h * .16, 1.5, h * .68);
    },
    arc(g, w, h, L, l, S, more) {
      const r = Math.min(w, h * 1.12) * .48, x = w / 2, y = h / 2 + r * .07, z = big4(g, L, r * .56, r * .5); l.forEach((o, i) => { const q = x + (i ? .38 : -.38) * r; band(g, x, y, r, L, o, S, i ? 126 : -126, i ? -119 : 119); split(g, L, o, i, x, r * .38, y + r * .02, z, r); label(g, L, o, q, y + r * .02 + z * .5 + r * .1, r * .125, r * .66); });
      g.fillStyle = L.off; g.fillRect(x - .75, y - z * .5, 1.5, z + r * .14); if (more && r > 110) R(g, L, more, x, y + r * .68, r * .19, L.tx, {small: Math.max(16, r * .125), max: r * 1.3});
    },
    dial(g, w, h, L, l, S, more) {
      const r = Math.min(w, h * 1.08) * .485, x = w / 2, y = h / 2 + r * .035, z = big4(g, L, r * .4, r * .3); l.forEach((o, i) => ring(g, x, y, r, L, o, S, i ? 132 : -132, i ? -124 : 124)); hub(g, x, y, r, L);
      l.forEach((o, i) => { const q = x + (i ? .25 : -.25) * r; split(g, L, o, i, x, r * .25, y + r * .4, z, r); if (r > 60) label(g, L, o, q, y + r * .4 + z * .5 + r * .09, r * .11, r * .47); }); if (more && r > 130) R(g, L, more, x, y + r * .85, r * .16, L.tx, {small: Math.max(16, r * .115), max: r * .9});
    }
  };
  const METERS = [['num', '数字'], ['arc', '弧条'], ['dial', '指针表'], ['bar', '横条']], how = {num: big, arc, dial, bar};

  /* ---------------------------------------------------------------- 驾驶 */
  def('speed', {name: '车速', cat: '驾驶', size: {c: [360, 300], h: [84, 66]}, styles: METERS, opts: {limit: '带限速牌'},
    key: (D, p, S) => [D.kmh, D.over, p.limit ? D.limit : 0, p.s && p.s !== 'num' ? Math.round(D.spdF * 2) : 0, (S.sweep || 0).toFixed(2)].join(),
    draw(g, w, h, D, L, p, S) {
      const s = sty(this, p), o = {text: D.kmh, unit: 'km/h', k: D.spdF / 200, col: D.over ? L.bad : L.tx, marks: [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200], sub: 4, hot: .6}; how[s](g, w, h, L, o, S);
      if (p.limit && D.limit) { const r = Math.min(w, h) * .115; P2.limit(g, D.limit, w - r * 1.1, r * 1.1, r, L.hud ? {bg: '#000', fg: '#fff'} : null); }
    }});
  def('power', {pw: 1, name: '动力', cat: '驾驶', size: {c: [360, 300], h: [380, 29]}, styles: [['bar', '横条'], ['arc', '弧条'], ['dial', '指针表'], ['num', '数字']],
    key: (D, p, S) => (D.split ? [D.rp.text, P2.el(D), Math.round(D.rp.k * 180), Math.round(D.el.k * 180)] : [D.pw.id, P2.pw(D), Math.round(D.pw.p * 2)]).concat(P2.facts(D)[0], (S.sweep || 0).toFixed(2)).join(),
    draw(g, w, h, D, L, p, S) {
      const s = sty(this, p), M = D.pw, q = P2.pw(D), rpm = M.id === 'rpm', z = rpm ? 0 : K2.pos(0), f = (P2.facts(D)[0] || []).join(' '), low = f && !L.hud && h >= 170 && (s === 'bar' || s === 'num') ? Math.min(h * .17, 48) : 0; if (low) R(g, L, f, w / 2, h - low * .42, low * .7, L.tx, {max: w}); h -= low;
      if (D.split) duo[s](g, w, h, L, both(D, L), S, f); else how[s](g, w, h, L, {text: q[0], unit: M.u, name: q[1], k: M.on ? rpm ? M.k : K2.pos(M.p) : z, z, marks: rpm ? M.marks.slice(2) : M.marks, sub: 5, hot: rpm ? .8 : .86, wide: rpm ? '8888' : '888', col: q[2] ? L.ok : L.tx}, S);
    }});
  def('rpm', {need: ['rpm'], name: '转速', cat: '驾驶', size: {c: [360, 110], h: [110, 34]}, styles: [['bar', '横条'], ['num', '数字'], ['arc', '弧条'], ['dial', '指针表']],
    key: (D, p, S) => [D.rp.name, D.rp.text, Math.round(D.rp.k * 180), (S.sweep || 0).toFixed(2)].join(),
    draw(g, w, h, D, L, p, S) { how[sty(this, p)](g, w, h, L, {text: D.rp.text, unit: 'rpm', name: D.rp.name, k: D.rp.k, marks: D.rp.marks, sub: 5, hot: 5 / 6, wide: '8888'}, S); }});
  def('pedal', {need: ['pedal'], name: '油门', cat: '驾驶', size: {c: [360, 110], h: [110, 34]}, styles: [['bar', '横条'], ['num', '数字'], ['arc', '弧条'], ['dial', '指针表']],
    key: (D, p, S) => [D.pedal == null ? '' : Math.round(D.pedalF), (S.sweep || 0).toFixed(2)].join(),
    draw(g, w, h, D, L, p, S) { how[sty(this, p)](g, w, h, L, {text: D.pedal == null ? '--' : num(D.pedalF), unit: '%', name: '油门', k: D.pedalF / 100, marks: [0, 20, 40, 60, 80, 100], sub: 4, hot: .9, wide: '100'}, S); }});
  def('gear', {name: '挡位', cat: '驾驶', size: {c: [220, 170], h: [76, 60]}, styles: [['mode', '挡位和模式'], ['big', '只要挡位'], ['row', '一排']],
    key: D => [D.gear, D.gearN, D.mode, D.four, D.hyb].join(),
    draw(g, w, h, D, L, p) {
      const s = sty(this, p), t = D.gear ? D.gear + (D.gearN || '') : '--', c = D.gear === 'R' ? L.bad : L.ac;
      if (s === 'row') { const n = 4, a = Math.min(h * .8, w / n * .9); for (let i = 0; i < n; i++) { const q = GEARS[i], on = D.gear === q || q === 'D' && D.gear === 'M', x = w * (i + .5) / n; T(g, L, on ? t : q, x, h / 2 + a * .04, on ? a : a * .62, on ? c : L.dm, Object.assign({max: w / n}, on ? glow(L, c, 8) : null)); } return; }
      if (s === 'big' || h < (L.hud ? 30 : 60)) { T(g, L, t, w / 2, h / 2 + h * .03, fit(g, L, 'D8', w * .94, h * .98), c, glow(L, c, 10)); return; }
      const m = D.mode || '--', q = [D.four, D.hyb].filter(Boolean).join(' · ') || '--';
      if (w > h * 1.7) { const a = fit(g, L, 'D8', w * .4, h * .95), x = w * .22; T(g, L, t, x, h / 2 + a * .03, a, c, glow(L, c, 10)); Z(g, L, m, w * .46, h * .33, Math.min(h * .32, w * .13), L.tx, {a: 'l', max: w * .53}); Z(g, L, q, w * .46, h * .7, Math.min(h * .22, w * .095), L.dm, {a: 'l', max: w * .53}); return; }
      const b = sm(L, Math.min(h * .19, w * .2), 12.5), e = sm(L, b * .74, 11.5), a = fit(g, L, 'D8', w * .9, L.hud ? h - b - e - 4 : h * .62); T(g, L, t, w / 2, L.hud ? a * .5 : h * .33, a, c, glow(L, c, 10)); Z(g, L, m, w / 2, L.hud ? h - e * 1.2 - b * .5 : h * .73, b, L.tx, {max: w}); Z(g, L, q, w / 2, L.hud ? h - e * .62 : h * .91, e, L.dm, {max: w});
    }});
  def('limit', {name: '限速', cat: '驾驶', size: {c: [130, 130], h: [48, 48]}, key: D => [D.limit, D.over, P2.dist(D.nav.cam)].join(),
    draw(g, w, h, D, L) {
      if (!D.limit) return; const c = D.nav.cam != null && D.nav.cam < 2000 && h > 40, r = Math.min(w * .48, (c ? h * .78 : h) * .48); P2.limit(g, D.limit, w / 2, r * 1.04, r, L.hud ? {bg: D.over ? '#c01818' : '#000', fg: '#fff'} : D.over ? {bg: '#ffd9d4', fg: '#c01212'} : null);
      if (c) Z(g, L, '拍照 ' + P2.dist(D.nav.cam), w / 2, h * .91, Math.min(h * .15, w * .17), L.tx, {max: w});
    }});
  /* ---------------------------------------------------------------- 导航 */
  const idle = (g, w, h, L, t) => L.hud ? 0 : Z(g, L, t, w / 2, h / 2, Math.min(h * .3, w * .12, L.hud ? 15 : 24), L.dm, {max: w * .94});
  def('nav', {need: ['gps'], name: '转向提示', cat: '导航', has: (D, p, S) => S.nav(), size: {c: [430, 130], h: [86, 128]}, styles: [['card', '卡片'], ['line', '一行'], ['big', '大箭头']], opts: {hush: '没导航时不显示', then: '带再下一个转向'},
    key: (D, p, S) => { const n = S.nav(); return n ? [n.icon, P2.far(n), n.road, P2.dist(n.left), P2.time(n.time), n.round, p.then && n.then && n.then.i, n.exit && n.exit.n, Math.round(Math.min(1, n.dist / 400) * 60)].join() : 'x' + D.limit + P2.dir(D.heading) + D.nav.eta; },
    draw(g, w, h, D, L, p, S) {
      const n = S.nav(), s = sty(this, p), road = n && (n.exit && n.exit.n ? n.exit.n + ' ' : '') + (n.road || '') || ''; if (!n) { if (!p.hush) idle(g, w, h, L, D.nav.eta ? D.nav.eta + ' 到' : D.heading == null ? '没有导航' : '往' + P2.dir(D.heading)); return; }
      const near = n.dist < 100 ? L.a2 : L.ac, eta = n.left != null ? '剩 ' + P2.dist(n.left) + '  ' + P2.time(n.time) : '', q = p.then && n.then, turn = (x, y, a, o) => P2.arrow(g, n.icon, x, y, a, near, Object.assign({n: n.round}, o));
      if (q && s !== 'line') { const a = Math.min(w, h) * .24; P2.arrow(g, q.i, w - a * .6, a * .6, a, L.dm); Z(g, L, '再', w - a * 1.5, a * .6, a * .6, L.dm); }
      if (s === 'line') { const a = h * .86; turn(a * .5, h / 2, a); const dw = T(g, L, P2.far(n), a * 1.1, h / 2 + 1, Math.min(h * .72, w * .14), L.tx, {a: 'l'}); Z(g, L, road, a * 1.1 + dw + h * .3, h / 2 + 1, Math.min(h * .56, w * .1), L.dm, {a: 'l', max: Math.max(10, w - a * 1.1 - dw - h * .3)}); return; }
      if (s === 'big' || w < h * 1.55) { if (L.hud && h < 90) { if (w > h * 1.2) { const a = Math.min(h * .84, w * .42), x = a * 1.1; turn(a * .5, h / 2, a); T(g, L, P2.far(n), x, h * .3, Math.min(h * .42, 20), L.tx, {a: 'l', max: w - x}); Z(g, L, road, x, h * .74, Math.max(11.5, h * .24), L.tx, {a: 'l', max: w - x}); } else { turn(w / 2, h * .32, h * .6); T(g, L, P2.far(n), w / 2, h * .82, h * .32, L.tx, {max: w}); } return; }
        const a = Math.min(w * .8, h * .46), y = a * .52; turn(w / 2, y, a, glow(L, near, 8)); const b = Math.min(h * .2, w * .27); T(g, L, P2.far(n), w / 2, a + b * .62, b, L.tx, {max: w}); Z(g, L, road, w / 2, a + b * 1.6, b * .72, L.tx, {max: w}); if (eta && h - a > b * 2.9) Z(g, L, eta, w / 2, a + b * 2.45, sm(L, b * .5, 12), L.dm, {max: w}); return; }
      const a = h * .82, x = a * 1.16, r = eta && h > (L.hud ? 44 : 80); turn(a * .5, h / 2, a, glow(L, near, 8)); T(g, L, P2.far(n), x, h * (r ? .2 : .29), h * (r ? .38 : .46), L.tx, {a: 'l', max: w - x}); Z(g, L, road, x, h * (r ? .55 : .74), h * (r ? .25 : .34), L.tx, {a: 'l', max: w - x}); if (r) Z(g, L, eta, x, h * .85, h * .18, L.dm, {a: 'l', max: w - x});
      if (n.dist < 400) { g.fillStyle = L.off; g.fillRect(x, h - 3, w - x, 3); g.fillStyle = near; g.fillRect(x, h - 3, (w - x) * (1 - n.dist / 400), 3); }
    }});
  const LAMP = {red: '#ff4438', yellow: '#ffc53a', green: '#3fe27f'};
  def('light', {name: '红绿灯', cat: '导航', has: D => D.light, size: {c: [200, 100], h: [84, 40]}, styles: [['one', '一个灯加秒数'], ['three', '三个灯加秒数'], ['ring', '圆圈倒数'], ['all', '几个方向']], opts: {hush: '没有红绿灯时不显示'},
    key: (D, p) => { const q = D.light; return q ? (p.s === 'all' && D.lights || [q]).map(q => [q.c, q.s, q.dir, q.wait].join()).join(';') : 'x'; },
    draw(g, w, h, D, L, p) {
      const q = D.light, s = sty(this, p); if (!q) { if (!p.hush) idle(g, w, h, L, '前方没有红绿灯'); return; } const c = LAMP[q.c] || L.dm, t = q.s == null ? '' : '' + q.s;
      const lamp = (x, y, r, on, k) => { g.beginPath(); g.arc(x, y, r, 0, TAU); g.fillStyle = on ? k : P2.rgba(k, .16); if (on) { g.save(); g.shadowColor = k; g.shadowBlur = r * .35; g.fill(); g.restore(); if (q.dir != null && r > 9) P2.arrow(g, q.dir, x, y, r * 1.35, L.hud ? '#000' : '#10151b'); } else g.fill(); };
      if (s === 'all') { const l = D.lights || [q], n = l.length, u = Math.min(w / n, h * 1.5), x0 = (w - u * n) / 2; l.forEach((e, i) => { const k = LAMP[e.c], x = x0 + u * (i + .5), f = h * .4; P2.arrow(g, e.dir || 9, x, h * .3, h * .5, k); T(g, L, e.s == null ? '' : '' + e.s, x, h * .78, f, k, {max: u * .9}); }); return; }
      if (s === 'ring') { const r = Math.min(w, h) * .47; P2.arc(g, w / 2, h / 2, r * .9, 0, 360, r * .16, P2.rgba(c, .25)); P2.arc(g, w / 2, h / 2, r * .9, 0, q.s == null ? 360 : 360 * Math.min(1, q.s / 60), r * .16, c, 'round'); T(g, L, t || '灯', w / 2, h / 2 + r * .05, r * 1.05, c, {max: r * 1.4}); return; }
      if (s === 'three') { const v = w < h * 1.5, r = v ? Math.min(h / 7.4, w * .16) : Math.min(h * .3, w / 11), x0 = v ? r * 1.5 : r * 1.35, y0 = v ? h / 2 : h / 2; P2.pill(g, v ? x0 : x0 + r * 2.4, y0, v ? r * 2.7 : r * 7.6, v ? r * 7.6 : r * 2.7, L.hud ? null : 'rgba(8,11,15,.8)', L.dm, 1.4, r * .8); ['red', 'yellow', 'green'].forEach((k, i) => lamp(v ? x0 : x0 + i * r * 2.4, v ? y0 + (i - 1) * r * 2.4 : y0, r, q.c === k, LAMP[k])); const x = v ? r * 3.3 : r * 8.2; T(g, L, t, x + (w - x) / 2, h / 2 + 1, fit(g, L, '88', (w - x) * .94, h * .9), c, glow(L, c, 8)); return; }
      const r = Math.min(h * .4, w * .2); lamp(r * 1.2, h / 2, r, true, c); T(g, L, t, r * 2.4 + (w - r * 2.4) / 2, h / 2 + h * .03, fit(g, L, '88', (w - r * 2.5) * .94, h * .98), c, glow(L, c, 8));
    }});
  /* 车道箭头：s 直行 l 左 r 右 u 掉头，可以连着写。只画其中一支时，all 是整个图标，照它摆位置 */
  function laneArrow(g, d, x, y, s, col, all) {
    if (!d) return; if (d.indexOf('v') >= 0) { g.save(); g.translate(2 * x, 0); g.scale(-1, 1); laneArrow(g, 'u', x, y, s, col); g.restore(); d = d.replace('v', ''); if (!d) return; } g.save(); g.translate(x, y); g.scale(s / 40, s / 40); g.strokeStyle = g.fillStyle = col; g.lineWidth = 5; g.lineJoin = 'round'; const head = (a, b, r) => { g.save(); g.translate(a, b); g.rotate(r * RAD); P2.poly(g, [[0, -9], [8, 4], [-8, 4]]); g.fill(); g.restore(); }, c = d.length, many = c > 1, up = (all || d).indexOf('s') >= 0; g.beginPath(); g.moveTo(0, 19); g.lineTo(0, d.indexOf('s') >= 0 ? -9 : up ? 13 : many ? 2 : 4); g.stroke(); if (d.indexOf('s') >= 0) head(0, -10, 0);
    for (const [k, f] of [['l', -1], ['r', 1]]) if (d.indexOf(k) >= 0) { const b = up ? 4 : -6; g.beginPath(); g.moveTo(0, b + 9); g.quadraticCurveTo(0, b, f * 8, b); g.lineTo(f * 9, b); g.stroke(); head(f * 11, b, 90 * f); } if (d.indexOf('u') >= 0) { g.beginPath(); g.moveTo(0, 4); g.arc(-6, 0, 6, 0, Math.PI, true); g.lineTo(-12, 6); g.stroke(); head(-12, 8, 180); } g.restore();
  }
  def('lane', {name: '车道', cat: '导航', has: D => D.nav.lanes && D.nav.lanes.length, size: {c: [360, 90], h: [150, 36]}, opts: {hush: '没有车道信息时不显示'}, key: D => (D.nav.lanes || []).map(q => q.d + (q.ok ? 1 : 0) + (q.h || '')).join() || 'x',
    draw(g, w, h, D, L, p) { const l = D.nav.lanes; if (!l || !l.length) { if (!p.hush) idle(g, w, h, L, '没有车道信息'); return; } const n = l.length, s = Math.min(w / n, h * 1.1), x0 = (w - s * n) / 2; l.forEach((q, i) => { const x = x0 + s * (i + .5); if (q.ok) { P2.rr(g, x - s * .44, 0, s * .88, h, s * .12); g.fillStyle = P2.rgba(L.ac, L.hud ? .26 : .3); g.fill(); } const a = Math.min(s * .86, h * .82); if (!q.h || a > 40) laneArrow(g, q.d, x, h * .52, a, q.ok && !q.h ? L.tx : L.dm); if (q.h) laneArrow(g, q.h, x, h * .52, a, L.tx, q.d); if (i) { g.fillStyle = L.off; g.fillRect(x0 + s * i - .7, h * .12, 1.4, h * .76); } }); }});
  /* 路况条：从车的位置往前。灰的是走过的 */
  const JAM = {0: '#4a90d9', 1: '#2fc36b', 2: '#f5c02c', 3: '#f0453a', 4: '#9c1f1a', 5: '#1e9e55', 10: '#5b6670'};
  def('tmc', {name: '路况条', cat: '导航', has: D => D.nav.tmc, size: {c: [600, 60], h: [212, 24]}, styles: [['bar', '一条'], ['info', '带剩余和到达']], opts: {hush: '没导航时不显示'}, key: D => { const n = D.nav; return n.tmc ? JSON.stringify(n.tmc) + P2.dist(n.left) + n.eta : 'x'; },
    draw(g, w, h, D, L, p) {
      const l = D.nav.tmc; if (!l) { if (!p.hush) idle(g, w, h, L, '没有路况'); return; } const info = sty(this, p) === 'info' && h > (L.hud ? 20 : 44), th = info ? h * .3 : Math.min(h * .7, w * .06), y = info ? h * .12 : (h - th) / 2, sum = l.reduce((a, q) => a + q[1], 0) || 1, v = h > w; let at = 0, me = 0; g.save(); if (v) { g.translate(0, h); g.rotate(-Math.PI / 2); } const W = v ? h : w, H = v ? w : h, Y = v ? (H - Math.min(H * .7, W * .06)) / 2 : y, TH = v ? Math.min(H * .7, W * .06) : th; g.save(); P2.rr(g, 0, Y, W, TH, TH / 2); g.clip(); l.forEach(q => { const a = W * q[1] / sum; g.fillStyle = JAM[q[0]] || JAM[0]; g.fillRect(at, Y, a + 1, TH); at += a; if (q[0] === 10) me = at; }); g.restore();
      g.beginPath(); g.arc(cl(me, TH * .7, W - TH * .7), Y + TH / 2, TH * .72, 0, TAU); g.fillStyle = L.tx; g.fill(); g.lineWidth = Math.max(1.5, TH * .2); g.strokeStyle = L.hud ? '#000' : '#10151b'; g.stroke(); g.restore();
      if (info && !v) { const f = h * .36; Z(g, L, '剩 ' + P2.dist(D.nav.left) + '  ' + P2.time(D.nav.time), 0, h * .74, f, L.tx, {a: 'l', max: w * .66}); if (D.nav.eta) Z(g, L, D.nav.eta + ' 到', w, h * .74, f, L.ac, {a: 'r', max: w * .32}); }
    }});
  /* 只知道几点到，没有路程和时间：带上“到”字，免得当成钟 */
  const bare = n => n.left == null && n.time == null, only = (g, w, h, L, t) => { t += ' 到'; Z(g, L, t, w / 2, h / 2, zfit(g, L, t, w * .94, h * .6), L.tx, glow(L, L.ac, 8)); };
  def('eta', {name: '到达时间', cat: '导航', has: D => D.nav.eta, size: {c: [300, 110], h: [84, 60]}, opts: {hush: '没导航时不显示'}, key: D => [D.nav.eta, P2.dist(D.nav.left), P2.time(D.nav.time), D.nav.lamps].join(),
    draw(g, w, h, D, L, p) { const n = D.nav; if (!n.eta) { if (!p.hush) idle(g, w, h, L, '没有导航'); return; } if (bare(n)) return only(g, w, h, L, n.eta); const a = fit(g, L, '88:88', w * .92, h * .56); T(g, L, n.eta, w / 2, h * .3, a, L.tx, glow(L, L.ac, 8)); Z(g, L, P2.dist(n.left) + '  ' + P2.time(n.time), w / 2, h * .7, Math.min(h * .2, w * .12), L.tx, {max: w}); if (n.lamps != null && h > (L.hud ? 50 : 90)) Z(g, L, '还有 ' + n.lamps + ' 个红绿灯', w / 2, h * .9, Math.min(h * .14, w * .085), L.dm, {max: w}); }});
  /* 电子眼的种类，编号是高德的 */
  const EYE = {0: '测速', 1: '监控', 2: '闯红灯拍照', 3: '违章拍照', 4: '公交车道', 5: '应急车道', 6: '非机动车道', 11: 'ETC', 12: '压线拍照', 13: '礼让行人', 14: '违章拍照', 15: '红绿灯', 16: '公交车道', 17: '应急车道', 18: '安全带', 19: '打电话', 20: '非机动车道', 21: '禁停', 22: '灯光', 23: '违章拍照', 24: '禁止鸣笛', 25: '逆行', 27: '限行', 28: '车距', 29: '多人车道'};
  def('eye', {name: '电子眼', cat: '导航', has: D => D.nav.section || D.nav.eye && D.nav.eye.d <= 3000, size: {c: [330, 110], h: [120, 40]}, opts: {hush: '前面没有时不显示'}, key: D => JSON.stringify([D.nav.eye && [P2.dist(D.nav.eye.d), D.nav.eye.k, D.nav.eye.v], D.nav.section && [P2.dist(D.nav.section.d), D.nav.section.a, D.nav.section.v], D.over]),
    draw(g, w, h, D, L, p) {
      const n = D.nav, q = n.section || n.eye; if (!q || !n.section && q.d > 3000) { if (!p.hush) idle(g, w, h, L, '前面没有电子眼'); return; } const v = q.v || D.limit, r = h * .44, x = v ? r * 2.3 : 0, hot = v && (n.section ? q.a > v : D.spd > v); if (v) P2.limit(g, v, r * 1.05, h / 2, r, L.hud ? {bg: hot ? '#c01818' : '#000', fg: '#fff'} : null);
      T(g, L, n.section ? '均速 ' + q.a : P2.dist(q.d), x, h * .32, h * .46, hot ? L.bad : L.tx, {a: 'l', max: w - x}); Z(g, L, n.section ? '区间还有 ' + P2.dist(q.d) : EYE[q.k] || '拍照', x, h * .76, h * .28, L.dm, {a: 'l', max: w - x});
    }});
  def('sapa', {name: '服务区', cat: '导航', has: D => D.nav.sapa, size: {c: [330, 80], h: [120, 34]}, opts: {hush: '前面没有时不显示'}, key: D => D.nav.sapa ? P2.dist(D.nav.sapa.d) + D.nav.sapa.n : 'x',
    draw(g, w, h, D, L, p) { const q = D.nav.sapa; if (!q) { if (!p.hush) idle(g, w, h, L, '前面没有服务区'); return; } const a = Math.min(h * .8, w * .26); P2.rr(g, 0, (h - a) / 2, a, a, a * .18); g.fillStyle = L.hud ? P2.rgba(L.ok, .25) : '#1c7a4a'; g.fill(); P2.t(g, 'P', a / 2, h / 2 + a * .04, a * .72, '#fff', {f: F.cond}); T(g, L, P2.dist(q.d), a * 1.25, h * .32, h * .42, L.tx, {a: 'l', max: w - a * 1.3}); Z(g, L, q.n || '服务区', a * 1.25, h * .76, h * .28, L.dm, {a: 'l', max: w - a * 1.3}); }});

  /* ---------------------------------------------------------------- 音乐、画面 */
  const mm = s => s == null || !(s >= 0) ? '--:--' : Math.floor(s / 60) + ':' + ('0' + Math.floor(s % 60)).slice(-2);
  def('lyric', {name: '歌词', cat: '影音', size: {c: [900, 120], h: [330, 34]}, styles: [['two', '这句和下句'], ['one', '只要这句'], ['roll', '滚动几句']], opts: {left: '靠左写'},
    key: D => { const q = D.lyric; return q ? [q.i, q.now, q.next, Math.round(q.k * 40)].join('|') : 'x' + D.title; },
    draw(g, w, h, D, L, p) {
      const q = D.lyric, s = sty(this, p), a = p.left ? 'l' : 'c', x = p.left ? 0 : w / 2; if (!q || !q.now && !q.next) { Z(g, L, D.title ? '♪ ' + D.title + (D.artist ? ' - ' + D.artist : '') : '没有在放歌', x, h / 2, Math.min(h * .5, w * .06), L.dm, {a, max: w}); return; }
      /* 唱到哪，亮到哪 */
      const sung = (t, y, z) => { const size = Math.min(z, zfit(g, L, t || ' ', w, z)), wd = P2.w(g, t, size, {f: L.z || L.f, w: L.zw || 700}), x0 = p.left ? 0 : (w - wd) / 2; Z(g, L, t, x, y, size, q.k >= 0 ? L.tx : L.ac, {a}); if (q.k > 0) { g.save(); g.beginPath(); g.rect(x0 - 2, y - size, wd * q.k + 2, size * 2); g.clip(); Z(g, L, t, x, y, size, L.ac, {a}); g.restore(); } };
      if (s === 'one' || h < (L.hud ? 30 : 54)) { sung(q.now || '…', h / 2, h * .8); return; }
      if (s === 'two') { sung(q.now || '…', h * .33, h * .5); Z(g, L, q.next, x, h * .8, Math.min(h * .3, zfit(g, L, q.next || ' ', w, h * .3)), L.dm, {a}); return; }
      const n = Math.max(3, Math.min(7, Math.round(h / (L.hud ? 20 : 46))) | 1), m = n >> 1, u = h / n; for (let i = -m; i <= m; i++) { const t = i ? q.all && q.all[q.i + i] || '' : q.now; if (!i) sung(t || '…', h / 2, u * .84); else { g.globalAlpha = 1 - Math.abs(i) / (m + 1.4); Z(g, L, t, x, h / 2 + i * u, Math.min(u * .62, zfit(g, L, t || ' ', w, u * .62)), L.tx, {a}); g.globalAlpha = 1; } }
    }});
  def('music', {name: '正在播放', cat: '影音', size: {c: [430, 120], h: [150, 40]}, styles: [['card', '卡片'], ['line', '一行']], key: D => [D.title, D.artist, D.music.play, D.music.pos == null ? '' : Math.floor(D.music.pos), D.music.dur, !!D.music.pic && D.music.pic.id].join('|'),
    draw(g, w, h, D, L, p) {
      const m = D.music, t = D.title || '没有在放歌', s = sty(this, p); if (s === 'line' || h < (L.hud ? 30 : 60)) { const a = h * .7; P2.icon(g, 'note', a * .6, h / 2, a, L.ac); Z(g, L, t + (D.artist ? '  ' + D.artist : ''), a * 1.35, h / 2 + 1, Math.min(h * .62, w * .09), L.tx, {a: 'l', max: w - a * 1.4}); return; }
      const a = Math.min(h, w * .36), x = a * 1.14, k = m.dur > 0 && m.pos != null ? cl(m.pos / m.dur, 0, 1) : null; P2.rr(g, 0, (h - a) / 2, a, a, a * .12); if (m.pic && m.pic.el) { g.save(); g.clip(); g.drawImage(m.pic.el, 0, (h - a) / 2, a, a); g.restore(); } else { g.fillStyle = P2.rgba(L.ac, .2); g.fill(); g.strokeStyle = P2.rgba(L.ac, .7); g.lineWidth = 1.5; g.stroke(); P2.icon(g, 'note', a / 2, h / 2, a * .56, L.ac); }
      Z(g, L, t, x, h * .24, h * .29, L.tx, {a: 'l', max: w - x}); Z(g, L, D.artist || '', x, h * .54, h * .2, L.dm, {a: 'l', max: w - x}); if (k != null) { P2.bar(g, x, h * .74, w - x, Math.max(3, h * .045), k, L.ac, L.off, {r: 3}); T(g, L, mm(m.pos), x, h * .91, h * .14, L.dm, {a: 'l'}); T(g, L, mm(m.dur), w, h * .91, h * .14, L.dm, {a: 'r'}); }
    }});
  def('media', {name: '图片视频', cat: '影音', live: 1, size: {c: [640, 360], h: [150, 90]}});
  def('cam', {name: '摄像头', cat: '影音', live: 1, size: {c: [480, 300], h: [150, 94]}, seats: 1});

  /* ---------------------------------------------------------------- 车 */
  def('car3d', {name: '3D 车', cat: '车', live: 1, one: 1, size: {c: [600, 400], h: [180, 130]}});
  def('energy', {name: '油量电量', cat: '车', size: {c: [330, 150], h: [76, 106]}, styles: [['bars', '横条'], ['cols', '竖条'], ['rings', '圆环'], ['num', '数字']],
    key: D => [Math.round(D.fuel), Math.round(D.soc), Math.round(D.dte), Math.round(D.ev)].join(),
    draw(g, w, h, D, L, p) {
      let s = p.s ? sty(this, p) : w < h * 1.1 ? 'cols' : 'bars'; const R = [['fuel', '油', D.fuel, D.dte, D.fuel != null && D.fuel <= 10 ? L.bad : L.ac], ['batt', '电', D.soc, D.ev, D.soc != null && D.soc <= 10 ? L.bad : L.ok]];
      if (s === 'cols') { const cw = w / 2, a = Math.min(cw * .46, h * .15), f = Math.min(cw * .5, h * .15), kf = sm(L, f * .62, 10.5), km = h > f * 5.4, top = a * 1.25, bot = h - f * 1.15 - (km ? kf * 1.1 : 0), n = Math.max(5, Math.min(12, Math.floor((bot - top) / Math.max(4, h * .055)))), st = (bot - top) / n; R.forEach((q, i) => { const x = cw * (i + .5); P2.icon(g, q[0], x, a * .55, a, q[4]); for (let k = 0; k < n; k++) { g.fillStyle = (k + .5) / n <= q[2] / 100 ? q[4] : L.off; g.fillRect(x - cw * .23, bot - st * (k + 1) + st * .16, cw * .46, st * .68); } T(g, L, num(q[2]), x, bot + f * .6, f, L.tx, {max: cw}); if (km) T(g, L, num(q[3]) + (L.hud ? 'km' : ' km'), x, h - kf * .5, kf, L.dm, {max: cw * .96}); }); return; }
      if (s === 'rings') { const v = w < h * 1.4, r = Math.min(v ? h / 4.3 : h * .46, v ? w * .44 : w / 4.3); R.forEach((q, i) => { const x = v ? w / 2 : w * (i ? .75 : .25), y = v ? h * (i ? .75 : .25) : h / 2; P2.arc(g, x, y, r * .88, 0, 360, r * .17, L.off); if (q[2] > 0) P2.arc(g, x, y, r * .88, 0, 3.6 * q[2], r * .17, q[4], 'round'); P2.icon(g, q[0], x, y - r * .4, r * .4, q[4]); T(g, L, num(q[2]), x, y + r * (L.hud ? .24 : .08), r * (L.hud ? .72 : .56), L.tx, {max: r * 1.2}); if (!L.hud || r > 44) T(g, L, num(q[3]) + ' km', x, y + r * .5, r * .23, L.dm, {max: r * 1.1}); }); return; }
      const rh = h / 2; R.forEach((q, i) => { const y = rh * (i + .5), a = Math.min(rh * .56, w * .11), f = Math.min(rh * .52, w * .105), x = a * 1.35; P2.icon(g, q[0], a * .55, y, a, q[4]);
        if (s === 'num') { const nw = T(g, L, num(q[2]) + '%', x, y + 1, f * 1.3, L.tx, {a: 'l', max: w * .42}); T(g, L, num(q[3]) + ' km', w, y + 1, f, L.dm, {a: 'r', max: w - x - nw - 6}); return; }
        T(g, L, num(q[2]) + '%', x, y - rh * .16, f, L.tx, {a: 'l', max: w * .34}); T(g, L, num(q[3]) + ' km', w, y - rh * .15, f * .84, L.dm, {a: 'r', max: w * .44}); P2.bar(g, x, y + rh * .16, w - x, Math.max(3, rh * .17), q[2] / 100, q[4], L.off, {segs: cl(Math.floor((w - x) / (L.hud ? 7 : 14)), 8, 24), gap: L.hud ? 1.5 : 3}); });
    }});
  /* 用电，每样是 [名字, 数, 单位, 在细条里的颜色]，最要紧的在前。停着时是现在用多少，开着时是这次行驶用了多少 */
  const used = (D, all) => {
    const U = D.us, e = v => v || '--', run = D.rp.on && D.engOn; if (D.pw.id !== 'use') return [['这次行驶', U.kind === 'drive' ? U.sum : '--', 'kWh'], ['百公里', e(U.per), 'kWh'], ['回收', e(U.back), 'kWh', 'ok'], ['空调', e(U.ac), 'kW']];
    return [[P2.pw(D)[1], D.pw.text, 'kW']].concat((U.kind === 'charge' ? [['充进', U.sum, 'kWh'], ['充了', U.time, ''], ['电量', num(D.soc), '%', 'ok']] : [['空调', e(U.ac), 'kW', 'ac'], all && ['低压电器', U.low, 'kW', 'a2'], [U.name || '这次停车', e(U.sum), 'kWh'], ['测了', U.time, ''], ['还能用', U.left, ''], run && ['转速', D.rp.text, 'rpm']]).filter(q => q && q[1]));
  };
  /* 水温、变速箱油温，车报了小电瓶就再加一样。条上的细线是偏高的地方 */
  def('temp', {need: ['slow'], name: '水温油温', cat: '车', size: {c: [330, 110], h: [86, 52]}, styles: [['bars', '横条'], ['num', '数字'], ['arc', '弧条'], ['line', '一行']], key: D => D.temps.map(q => q.t + q.lv).join(),
    draw(g, w, h, D, L, p, S) {
      const s = sty(this, p), l = D.temps, n = l.length, c = q => P2.heat(q, L.tx), dm = q => P2.heat(q, L.dm), tall = h > w * .9;
      if (s === 'line') { const o = Object.assign({dm: L.dm, num: {f: L.f, w: L.w, italic: L.it}, zh: {f: zf(L), w: L.zw || 700}}, ink(L, h * .6)), z = Math.min(h * .66, 100 * w / P2.temps(g, l, 0, 0, 100, o)); P2.temps(g, l, w / 2, h / 2 + 1, z, Object.assign({col: L.tx}, o)); return; }
      if (s === 'bars') {
        const rh = h / n, z = Math.min(rh * .7, w * .14), k = sm(L, Math.min(rh * .46, w * .085)), x = Math.max(...l.map(q => P2.w(g, q.name, k, {f: zf(L), w: L.zw || 700}))) + k * .5, W = w - x - Math.max(...l.map(q => P2.w(g, q.hot ? '118°' : q.t, z, {f: L.f, w: L.w, italic: L.it}))) - z * (L.it ? .42 : .25), bh = Math.max(4, rh * .17);
        l.forEach((q, i) => { const y = rh * (i + .5); Z(g, L, q.name, 0, y, k, dm(q), {a: 'l'}); T(g, L, q.t, w - (L.it ? z * .16 : 0), y, z, c(q), {a: 'r'}); if (W < 24) return; P2.rr(g, x, y - bh / 2, W, bh, bh / 2); g.fillStyle = L.off; g.fill(); if (q.hot) { g.fillStyle = P2.HEAT[0].warn; g.fillRect(x + W * .75, y - bh, 1.5, bh * 2); } if (q.v != null) { P2.rr(g, x, y - bh / 2, Math.max(bh, W * q.k), bh, bh / 2); g.fillStyle = P2.heat(q, L.ac); g.fill(); } }); return;
      }
      const cw = tall ? w : w / n, ch = tall ? h / n : h; l.forEach((q, i) => { g.save(); g.translate(tall ? 0 : cw * i, tall ? ch * i : 0); if (s === 'arc') arc(g, cw, ch, L, {text: q.t, name: q.name, k: q.k, hot: q.hot ? .88 : 2, col: c(q)}, S); else { const z = Math.min(ch * .6, cw * .3), k = sm(L, Math.min(ch * .27, cw * .19)); Z(g, L, q.name, cw / 2, ch * .2, k, dm(q), {max: cw * .96}); T(g, L, q.t, cw / 2, ch * .66, z, c(q), {max: cw * .96}); } g.restore(); });
    }});
  def('use', {name: '用电', cat: '车', size: {c: [440, 200], h: [140, 88]}, styles: [['card', '卡片'], ['line', '一行'], ['num', '数字']], key: D => used(D, 1).join() + D.pw.id,
    draw(g, w, h, D, L, p) {
      const s = sty(this, p), flat = s === 'line' || h < 90, l = used(D, !flat), [name, text, unit] = l[0], U = D.us, still = D.pw.id === 'use', c = still && U.in ? L.ok : L.tx, join = q => q.slice(0, 3).filter(Boolean).join(' '); if (s === 'num') { big(g, w, h, L, {text, unit, name, wide: '8.88', col: c}); return; }
      /* 一行：字先缩到能写下三样，再不够就少写 */
      if (flat) { let z = Math.min(h * .76, 40), n, ws, sum; for (;; z -= 2) { ws = l.slice(0, 4).map(q => R(g, L, join(q), 0, 0, z, 0)); for (n = ws.length; n > 1; n--) { sum = ws.slice(0, n).reduce((a, b) => a + b, 0); if (sum + z * .8 * (n - 1) <= w) break; } if (n > 2 || z <= 24) break; } const gap = Math.max(0, w - ws.slice(0, n).reduce((a, b) => a + b, 0)) / n; let x = gap / 2; for (let i = 0; i < n; i++) { R(g, L, join(l[i]), x, h / 2 + 1, z, i ? L.tx : c, {a: 'l', max: w}); x += ws[i] + gap; } return; }
      /* 横的左右分开，竖的上下分开：大数一边，别的几样一行一个 */
      const wide = w > h * 1.5, W = wide ? w * .42 : w, H = wide ? h : h * .46, z = Math.min(H * .5, W / (N(g, L, '8.88', 0, 0, 100, 0) / 100 + P2.w(g, unit, 36, {f: L.f, w: L.w}) / 100 + .1)); Z(g, L, name, 0, H * .14, Math.max(17, Math.min(H * .16, 30)), c === L.tx ? L.dm : c, {a: 'l', max: W}); const nw = N(g, L, text, 0, H * .53, z, c, Object.assign({a: 'l'}, glow(L, L.ac, 8))); T(g, L, unit, nw + z * .1, H * .53 + z * .22, z * .36, L.dm, {a: 'l'});
      /* 细条：停着时是空调和低压电器各占多少，充电时是电量，开着时是回收了几成。右边名字前面的小方块是同样的颜色 */
      const f = parseFloat, sum = still ? f(U.now) : f(U.sum) + f(U.back), part = !still ? {ok: f(U.back) / sum} : U.in ? {ok: (D.soc || 0) / 100} : {ac: f(U.ac) / sum, a2: f(U.low) / sum}, has = q => q[3] && part[q[3]] > 0, bw = W * .94, bh = Math.max(5, H * .05), by = H * .9; let at = 0; if (l.some(has)) { g.fillStyle = L.off; g.fillRect(0, by, bw, bh); } l.filter(has).forEach(q => { const a = Math.min(bw - at, bw * part[q[3]]); g.fillStyle = L[q[3]]; g.fillRect(at, by, a, bh); at += a + 2; });
      const x0 = wide ? w * .49 : 0, room = wide ? h : h - H, m = l.slice(1, 1 + Math.min(5, Math.floor(room / 31))), rh = room / m.length, a = Math.min(rh * .66, (w - x0) * .13, 34), b = Math.max(17, a * .76), dot = b * .42; if (wide) { g.fillStyle = L.off; g.fillRect(w * .455, h * .08, 1.5, h * .84); }
      m.forEach((q, i) => { const y = (wide ? 0 : H) + rh * (i + .5) + 1; if (has(q)) { g.fillStyle = L[q[3]]; g.fillRect(x0, y - dot / 2, dot, dot); } const v = R(g, L, (q[1] + ' ' + q[2]).trim(), w, y, a, L.tx, {a: 'r', max: (w - x0) * .6}); Z(g, L, q[0], x0 + dot * 1.6, y, b, L.dm, {a: 'l', max: w - x0 - dot * 1.6 - v - 8}); });
    }});
  /* 从上往下看的车 */
  function carTop(g, x, y, s, L) { g.save(); g.translate(x, y); g.scale(s / 100, s / 100); g.lineWidth = 2; g.strokeStyle = L.dm; P2.rr(g, -23, -50, 46, 98, 11); g.fillStyle = P2.rgba(L.tx, .07); g.fill(); g.stroke(); g.beginPath(); g.moveTo(-18, -20); g.quadraticCurveTo(0, -28, 18, -20); g.lineTo(15, -9); g.quadraticCurveTo(0, -14, -15, -9); g.closePath(); g.moveTo(-15, 32); g.lineTo(15, 32); g.lineTo(17, 40); g.lineTo(-17, 40); g.closePath(); g.fillStyle = P2.rgba(L.tx, .2); g.fill(); g.stroke(); g.beginPath(); g.moveTo(-17, -36); g.lineTo(-17, -22); g.moveTo(17, -36); g.lineTo(17, -22); g.moveTo(-8, 50); g.lineTo(8, 50); g.lineWidth = 3; g.stroke(); g.restore(); }
  def('tyre', {name: '胎压', cat: '车', size: {c: [320, 220], h: [96, 90]}, styles: [['car', '车和四轮'], ['grid', '只要数字']], opts: {temp: '带胎温'}, key: D => D.tyre.map(t => (t.p || 0).toFixed(1) + t.t + t.bad).join(),
    draw(g, w, h, D, L, p) {
      const car = sty(this, p) === 'car' && w > h * .7, s = Math.min(h * .96, w * .62); if (car) carTop(g, w / 2, h / 2, s, L); const hot = p.temp && h > 60; D.tyre.forEach((t, i) => { const r = i % 2, y = h * (i < 2 ? .27 : .74), c = t.bad ? L.bad : L.tx, a = Math.min(h * .2, w * (car ? .13 : .2)), x = car ? w / 2 + (r ? 1 : -1) * s * .33 : w * (r ? .75 : .25); if (car) { P2.rr(g, w / 2 + (r ? 1 : -1) * s * .235 - s * .035, y - s * .1, s * .07, s * .2, s * .03); g.fillStyle = t.bad ? L.bad : L.ac; g.fill(); } const o = car ? {a: r ? 'l' : 'r', max: w / 2 - s * .33} : {max: w * .45}; T(g, L, t.p == null ? '--' : t.p.toFixed(1), x, y - (hot ? a * .3 : 0), a * 1.15, c, o); if (hot) T(g, L, t.t == null ? '--°' : t.t + '°', x, y + a * .62, a * .62, t.hot ? L.bad : L.dm, o); });
    }});
  def('wheels', {name: '四轮轮速', cat: '车', size: {c: [320, 220], h: [96, 90]}, styles: [['car', '车和四轮'], ['grid', '只要数字']], key: D => D.wheel.map(num).join(),
    draw(g, w, h, D, L, p) {
      const car = sty(this, p) === 'car' && w > h * .7, s = Math.min(h * .96, w * .62), unit = h > (L.hud ? 60 : 110); if (car) carTop(g, w / 2, h / 2, s, L);
      D.wheel.forEach((v, i) => { const r = i % 2, d = r ? 1 : -1, y = h * (i < 2 ? .27 : .74), a = Math.min(h * .2, w * (car ? .13 : .2)), x = car ? w / 2 + d * s * .33 : w * (r ? .75 : .25), o = car ? {a: r ? 'l' : 'r', max: w / 2 - s * .33} : {max: w * .45}; if (car) { P2.rr(g, w / 2 + d * s * .235 - s * .035, y - s * .1, s * .07, s * .2, s * .03); g.fillStyle = v == null ? L.dm : L.ac; g.fill(); } T(g, L, num(v), x, y, a * 1.2, L.tx, o); });
      if (unit) T(g, L, 'km/h', w / 2, h / 2, sm(L, h * .075, 11), L.dm);
    }});
  /* 车的侧影和背影，用来看坡度、侧倾 */
  const SIDE = [[-48, 10], [-48, -2], [-45, -8], [-24, -11], [-15, -25], [36, -26], [42, -9], [43, 10]], BACK = [[-22, 10], [-23, -4], [-19, -25], [19, -25], [23, -4], [22, 10]];
  function lean(g, pts, wheels, x, y, s, a, L, col, spare) { P2.turn(g, x, y, a, () => { g.scale(s / 100, s / 100); P2.poly(g, pts); g.lineJoin = 'round'; g.fillStyle = P2.rgba(col, .14); g.fill(); g.lineWidth = 2.6; g.strokeStyle = col; g.stroke(); for (const q of wheels) { if (spare) { P2.rr(g, q - 5, 4, 10, 18, 3); g.fillStyle = col; g.fill(); } else { g.beginPath(); g.arc(q, 11, 10, 0, TAU); g.fillStyle = L.hud ? '#000' : '#141a20'; g.fill(); g.stroke(); } } if (spare) { g.beginPath(); g.arc(0, -4, 10, 0, TAU); g.stroke(); } }); }
  def('offroad', {need: ['tilt'], name: '坡度侧倾', cat: '车', size: {c: [460, 200], h: [160, 70]}, styles: [['car', '车身影子'], ['num', '数字和桥锁'], ['ball', '水平仪']], opts: {locks: '带桥锁'},
    key: D => [D.pitch == null, Math.round(D.pitchF * 2), Math.round(D.rollF * 2), D.lockF, D.lockR].join(),
    draw(g, w, h, D, L, p) {
      const s = sty(this, p), ok = D.pitch != null, tx = v => ok ? (Math.round(v) > 0 ? '+' : '') + Math.round(v) + '°' : '--', warn = v => Math.abs(v) > 25 ? L.bad : Math.abs(v) > 15 ? L.a2 : L.ac, n = D.locks.length, lk = (x0, y, r) => D.locks.forEach((q, i) => { const x = x0 + (i - (n - 1) / 2) * r * 5.2; P2.rr(g, x - r * 2.35, y - r, r * 4.7, r * 2, r * .5); if (q[1]) { g.fillStyle = L.ac; g.fill(); } g.lineWidth = 1.6; g.strokeStyle = q[1] ? L.ac : L.dm; g.stroke(); Z(g, L, q[0], x, y + 1, r * 1.3, q[1] ? '#141008' : L.dm, {line: null}); });
      if (s === 'ball') { const r = Math.min(w, h) * .46, x = w / 2, y = h / 2; g.save(); g.beginPath(); g.arc(x, y, r, 0, TAU); g.clip(); g.translate(x, y); g.rotate(-D.rollF * RAD); const o = cl(D.pitchF, -40, 40) / 40 * r; g.fillStyle = P2.rgba(L.ac, .3); g.fillRect(-r * 2, o, r * 4, r * 3); g.fillStyle = L.tx; g.fillRect(-r * 2, o - 1, r * 4, 2); for (let i = -3; i <= 3; i++) if (i) g.fillRect(-r * .22, o + i * r * .25 - .7, r * .44, 1.4); g.restore(); g.beginPath(); g.arc(x, y, r, 0, TAU); g.lineWidth = 2; g.strokeStyle = L.dm; g.stroke(); g.strokeStyle = L.a2; g.lineWidth = Math.max(2, r * .04); g.beginPath(); g.moveTo(x - r * .6, y); g.lineTo(x - r * .2, y); g.lineTo(x, y + r * .16); g.lineTo(x + r * .2, y); g.lineTo(x + r * .6, y); g.stroke(); T(g, L, tx(D.pitchF), x, y - r * .62, r * .26, L.tx); T(g, L, tx(D.rollF), x, y + r * .62, r * .26, L.tx); return; }
      const lock = n && (p.locks || s === 'num'), H = lock ? h * .72 : h; if (s === 'num' && w > h * 4) { const f = Math.min(h * .6, w * .085), z = sm(L, f * .62, 12), r = Math.min(h * .3, w * .33 / 5.2 / Math.max(1, n)); let x = 0; [['坡度', D.pitchF], ['侧倾', D.rollF]].forEach(q => { const a = Z(g, L, q[0], x, h / 2 + 1, z, L.dm, {a: 'l'}); T(g, L, tx(q[1]), x + a + 4, h / 2 + 1, f, ok ? warn(q[1]) === L.ac ? L.tx : warn(q[1]) : L.dm, {a: 'l', max: w * .33 - a - 6}); x += w * .335; }); lk(w * .835, h / 2, r); return; }
      if (s === 'num') { [['坡度', D.pitchF, .25], ['侧倾', D.rollF, .75]].forEach(q => { Z(g, L, q[0], w * q[2], H * .16, Math.min(H * .24, w * .09), L.dm); T(g, L, tx(q[1]), w * q[2], H * .62, Math.min(H * .62, w * .22), ok ? warn(q[1]) === L.ac ? L.tx : warn(q[1]) : L.dm); }); }
      else { const a = Math.min(w * .44, H * 1.45); [['坡度', D.pitchF, .26, SIDE, [-29, 27], 0], ['侧倾', D.rollF, .75, BACK, [-17, 17], 1]].forEach(q => { const x = w * q[2], y = H * .4; g.fillStyle = L.off; g.fillRect(x - a * .5, y + a * .21, a, 1.5); lean(g, q[3], q[4], x, y, a, q[5] ? q[1] : -q[1], L, ok ? warn(q[1]) : L.dm, q[5]); Z(g, L, q[0] + ' ', x, H * .88, Math.min(H * .15, w * .05), L.dm, {a: 'r'}); T(g, L, tx(q[1]), x, H * .88, Math.min(H * .22, w * .075), L.tx, {a: 'l'}); }); }
      if (lock) lk(w / 2, h * .87, Math.min(h * .1, w * .06));
    }});
  def('compass', {need: ['gps'], name: '方向', cat: '车', size: {c: [420, 80], h: [150, 34]}, styles: [['tape', '刻度带'], ['rose', '罗盘'], ['text', '文字']], key: D => [Math.round(D.heading), Math.round(D.alt)].join(),
    draw(g, w, h, D, L, p) {
      const s = sty(this, p), v = D.heading; if (v == null) { idle(g, w, h, L, '没有方向数据'); return; }
      if (s === 'text') { T(g, L, P2.dir(v) + ' ' + Math.round(v) + '°', w / 2, h * (h > 60 ? .36 : .5), fit(g, L, '东北 888°', w * .96, h * (h > 60 ? .5 : .84)), L.tx); if (h > 60) T(g, L, '海拔 ' + num(D.alt) + ' m', w / 2, h * .8, Math.min(h * .24, w * .1), L.dm, {max: w}); return; }
      if (s === 'rose') { const r = Math.min(w, h) * .47, x = w / 2, y = h / 2; g.beginPath(); g.arc(x, y, r, 0, TAU); g.strokeStyle = L.dm; g.lineWidth = 1.6; g.stroke(); P2.ticks(g, x, y, r * .86, r * .95, -v, 360 - v, 36, 1.4, L.dm); ['北', '东', '南', '西'].forEach((t, i) => { const q = P2.xy(x, y, r * .68, i * 90 - v); Z(g, L, t, q[0], q[1], r * .27, i ? L.tx : L.a2); }); P2.poly(g, [[x, y - r * 1.02], [x - r * .09, y - r * .8], [x + r * .09, y - r * .8]]); g.fillStyle = L.ac; g.fill(); T(g, L, Math.round(v) + '°', x, y + 1, r * .36, L.tx); return; }
      const k = w / 120, a = sm(L, Math.min(h * .4, w * .06), 12); for (let q = Math.floor((v - 64) / 5) * 5; q <= v + 64; q += 5) { const x = w / 2 + (q - v) * k, m = q % 45 === 0; g.globalAlpha = Math.max(0, 1 - Math.pow(Math.abs(x - w / 2) / (w / 2), 2)); g.fillStyle = L.tx; g.fillRect(x - .8, h * (m ? .5 : .6), 1.6, h * (m ? .22 : .12)); if (m) Z(g, L, P2.dir((q + 360) % 360), x, h * .25, a, q % 90 ? L.dm : L.tx); } g.globalAlpha = 1; P2.poly(g, [[w / 2, h * .76], [w / 2 - h * .11, h * .97], [w / 2 + h * .11, h * .97]]); g.fillStyle = L.ac; g.fill();
    }});
  def('gball', {need: ['steer'], name: 'G 值', cat: '车', size: {c: [200, 200], h: [70, 70]}, key: D => [D.g[0].toFixed(2), D.g[1].toFixed(2), D.gs == null].join(),
    draw(g, w, h, D, L) { const r = Math.min(w, h) * .47, x = w / 2, y = h / 2; g.lineWidth = 1.5; for (const k of [1, .62, .28]) { g.beginPath(); g.arc(x, y, r * k, 0, TAU); g.strokeStyle = k === 1 ? L.dm : L.off; g.stroke(); } g.fillStyle = L.off; g.fillRect(x - r, y - .7, r * 2, 1.4); g.fillRect(x - .7, y - r, 1.4, r * 2); const a = D.g[1] / .6, b = D.g[0] / .6, m = Math.max(1, Math.sqrt(a * a + b * b)), X = x - a / m * r * .86, Y = y + b / m * r * .86; g.beginPath(); g.moveTo(x, y); g.lineTo(X, Y); g.strokeStyle = P2.rgba(L.ac, .5); g.lineWidth = r * .05; g.stroke(); g.beginPath(); g.arc(X, Y, r * .13, 0, TAU); g.fillStyle = L.ac; g.fill(); T(g, L, P2.n(D.gs, 2) + ' G', x, y + r * (L.hud ? .74 : .8), sm(L, r * .24, 11), L.tx, L.hud ? {line: ['#000', 3]} : null); }});
  def('heat', {name: '空调和加热', cat: '车', size: {c: [330, 70], h: [92, 24]}, key: D => [D.steerHeat, D.acOn, D.acFan, D.acAuto, D.acRearOn, D.acRearFan].join(),
    draw(g, w, h, D, L, p) {
      const a = Math.min(h * .82, w * .16), ac = D.acOn ? '空调 ' + (D.acAuto ? '自动' : D.acFan > 0 ? D.acFan + ' 挡' : '开') : D.acOn == null ? '空调 --' : '空调 关', r = D.acRearOn ? '后排 ' + (D.acRearFan > 0 ? D.acRearFan + ' 挡' : '开') : ''; P2.icon(g, 'steerHeat', a * .55, h / 2, a, D.steerHeat ? '#ff9a2e' : L.dm);
      const f = sm(L, Math.min(h * .5, w * .1)), x = a * 1.3; if (h > (L.hud ? 34 : 64) && (r || w < h * 3)) { Z(g, L, '方向盘加热 ' + (D.steerHeat ? '开' : D.steerHeat == null ? '--' : '关'), x, h * .28, f * .9, D.steerHeat ? '#ffd29a' : L.dm, {a: 'l', max: w - x}); Z(g, L, ac + (r ? '  ' + r : ''), x, h * .72, f * .9, D.acOn ? L.tx : L.dm, {a: 'l', max: w - x}); } else Z(g, L, ac + (r ? '  ' + r : ''), x, h / 2 + 1, f * 1.1, D.acOn ? L.tx : L.dm, {a: 'l', max: w - x});
    }});

  /* ---------------------------------------------------------------- 信息 */
  def('clock', {name: '时间', cat: '信息', size: {c: [260, 110], h: [80, 34]}, styles: [['big', '数字'], ['date', '带日期'], ['hand', '指针钟']], key: D => D.clock + D.date,
    draw(g, w, h, D, L, p) {
      const s = sty(this, p); if (s === 'hand') { const r = Math.min(w, h) * .47, x = w / 2, y = h / 2, t = D.clock.split(':'), m = +t[1] * 6, a = (+t[0] % 12) * 30 + m / 12; g.beginPath(); g.arc(x, y, r, 0, TAU); g.lineWidth = Math.max(1.5, r * .03); g.strokeStyle = L.dm; g.stroke(); P2.ticks(g, x, y, r * .82, r * .92, 0, 360, 12, Math.max(1.5, r * .03), L.tx); for (const q of [[a, .5, .07, L.tx], [m, .76, .045, L.ac]]) P2.turn(g, x, y, q[0], () => { P2.rr(g, -r * q[2] / 2, -r * q[1], r * q[2], r * (q[1] + .08), r * .03); g.fillStyle = q[3]; g.fill(); }); return; }
      const d = s === 'date' && h > (L.hud ? 28 : 50); T(g, L, D.clock, w / 2, h * (d ? .37 : .53), fit(g, L, '88:88', w * .96, h * (d ? .66 : .98)), L.tx, glow(L, L.ac, 8)); if (d) Z(g, L, D.date + (D.out != null ? '  ' + Math.round(D.out) + '°' : ''), w / 2, h * .84, Math.min(h * .24, w * .12), L.dm, {max: w});
    }});
  def('status', {name: '提醒', cat: '信息', has: D => D.warn.length, size: {c: [676, 70], h: [330, 26]}, opts: {hush: '没事时不显示'},
    key: (D, p, S) => { const n = S.nav(); return [D.warn.join(), D.mode, D.four, D.hyb, num(D.range), num(D.out), D.temps[0].t, D.temps.map(q => q.lv).join(), D.nav.eta, D.nav.lamps, D.nav.eye && D.nav.eye.d < 1000 ? P2.dist(D.nav.eye.d) : ''].join('|'); },
    draw(g, w, h, D, L, p, S) {
      const n = S.nav(), f = Math.min(h * .62, w * .055); if (D.warn.length) { const t = D.warn.slice(0, 3).join('   '), z = Math.min(f, zfit(g, L, t, w - h, f)), tw = P2.w(g, t, z, {f: L.z || L.f}), x = (w - tw - h * .8) / 2; P2.icon(g, 'warn', x + h * .36, h / 2 - 1, h * .66, L.bad); Z(g, L, t, x + h * .84, h / 2 + 1, z, L.bad, {a: 'l', max: w - x - h * .8}); return; } if (p.hush) return;
      const e = n && n.eye && n.eye.d < 1000 ? n.eye : null, hi = D.temps.filter(q => q.hot && q.lv === 'warn')[0], wt = D.water != null ? '   水温 ' + D.temps[0].t : ''; Z(g, L, e ? '前面 ' + P2.dist(e.d) + ' ' + (EYE[e.k] || '拍照') + (e.v ? ' 限 ' + e.v : '') : hi ? hi.name + '偏高 ' + hi.t : D.nav.eta ? D.nav.eta + ' 到' + (D.nav.lamps ? '   还有 ' + D.nav.lamps + ' 个红绿灯' : '') + wt : '续航 ' + num(D.range) + ' km' + wt + (D.out != null ? '   车外 ' + Math.round(D.out) + '°' : ''), w / 2, h / 2 + 1, f, e ? L.a2 : hi ? P2.heat(hi) : L.dm, {max: w});
    }});
  /* 能挑的数据：名字、单位、怎么取 */
  const FIELD = {range: ['总续航', 'km', D => num(D.range)], dte: ['油续航', 'km', D => num(D.dte)], ev: ['电续航', 'km', D => num(D.ev)], fuel: ['油量', '%', D => num(D.fuel)], soc: ['电量', '%', D => num(D.soc)], odo: ['总里程', 'km', D => num(D.odo)], trip: ['本次行程', 'km', D => P2.n(D.trip, 1)], tripT: ['本次用时', '', D => P2.time(D.tripT)], tfuel: ['本次油耗', 'L/100km', D => P2.n(D.tripFuel, 1)], tv: ['本次均速', 'km/h', D => num(D.tripV)],
    clock: ['时间', '', D => D.clock], out: ['车外', '°C', D => num(D.out)], cabin: ['车内', '°C', D => num(D.cabin)], water: ['水温', '°C', D => num(D.water)], goil: ['变速箱油温', '°C', D => num(D.gearOil)], alt: ['海拔', 'm', D => num(D.alt)], dir: ['方向', '', D => P2.dir(D.heading)], air: ['气温', '', D => D.air], mode: ['驾驶模式', '', D => D.mode || '--'], four: ['四驱', '', D => D.four || '--'], hyb: ['混动', '', D => D.hyb || '--'],
    kw: ['电功率', 'kW', D => D.el.text], out2: ['能量输出', '%', D => D.ot.text], ac: ['空调', 'kW', D => D.us.ac || '--'], used: ['这次用电', 'kWh', D => D.us.kind === 'charge' ? '--' : D.us.sum || '--'], per: ['百公里电耗', 'kWh', D => D.us.per || '--'], rpm: ['转速', 'rpm', D => D.rp.text], pedal: ['油门', '%', D => num(D.pedal)], thr: ['节气门', '%', D => num(D.throttle)], nm: ['发动机扭矩', 'N·m', D => num(D.torque)], volt: ['电压', 'V', D => num(D.volt)], v12: ['小电瓶', 'V', D => P2.n(D.volt12, 1)], amp: ['电流', 'A', D => num(D.amp)], kwh: ['剩余电', 'kWh', D => P2.n(D.kwh, 1)], favg: ['长期油耗', 'L/100km', D => P2.n(D.fuelAvg, 1)], fnow: ['眼下油耗', 'L/100km', D => D.fuelNow == null || D.fuelIdle ? '--' : P2.n(D.fuelNow, 1)], savg: ['长期均速', 'km/h', D => num(D.speedAvg)], eta: ['到达', '', D => D.nav.eta || '--'], left: ['剩余路程', '', D => P2.dist(D.nav.left)], steer: ['方向盘', '°', D => num(D.steer)], pitch: ['坡度', '°', D => D.pitch == null ? '--' : num(D.pitchF)], roll: ['侧倾', '°', D => D.roll == null ? '--' : num(D.rollF)], acc: ['巡航', 'km/h', D => D.acc.on ? num(D.acc.set) : D.acc.on == null ? '--' : '关'], eng: ['发动机', '', D => D.engOn == null ? '--' : D.engOn ? '在转' : '停'], win: ['车窗', '', D => D.wins == null ? '--' : !D.wins.length ? '关着' : D.wins.length > 3 ? '都开着' : D.wins.join(' ') + ' 开'], roof: ['天窗', '', D => D.roof == null ? '--' : D.roof ? '开着' : '关着']};
  const COST = {rpm: 'rpm', pedal: 'pedal', thr: 'throttle', nm: 'torque', water: 'slow', goil: 'slow', steer: 'steer', pitch: 'tilt', roll: 'tilt', alt: 'gps', dir: 'gps'};
  /* 水温、油温偏高时，这一格的字也跟着变色 */
  const HOT = {water: 0, goil: 1, v12: 2}, tint = (D, k, col) => { const q = D.temps[HOT[k]]; return q ? P2.heat(q, col) : col; };
  const fields = p => { const l = (Array.isArray(p.d) ? p.d : []).filter(k => FIELD[k]); return l.length ? l : ['range', 'trip', 'out', 'clock']; };
  def('data', {need: p => fields(p).map(k => COST[k]).filter(Boolean), name: '数据', cat: '信息', size: {c: [420, 150], h: [84, 120]}, styles: [['grid', '名字和数'], ['line', '一行']], fields: 1, key: (D, p) => fields(p).map(k => FIELD[k][2](D) + tint(D, k, '')).join('|'),
    draw(g, w, h, D, L, p) {
      const l = fields(p), n = l.length; if (sty(this, p) === 'line') { const t = l.map(k => FIELD[k][2](D) + (FIELD[k][1] ? ' ' + FIELD[k][1] : '')).join('    '); Z(g, L, t, w / 2, h / 2 + 1, Math.min(h * .7, zfit(g, L, t, w, h * .7)), L.tx, {max: w}); return; }
      let c = 1, best = 0; for (let i = 1; i <= n; i++) { const r = Math.ceil(n / i), k = Math.min(w / i / 2.3, h / r); if (k > best) { best = k; c = i; } } const r = Math.ceil(n / c), cw = w / c, ch = h / r; l.forEach((k, i) => { const q = FIELD[k], x = cw * (i % c + .5), y = ch * Math.floor(i / c), v = q[2](D), b = sm(L, Math.min(ch * .24, cw * .16)), a = L.hud ? Math.min(ch - b - 1, cw * .3, 22) : Math.min(ch * .5, cw * .3); Z(g, L, q[0], x, L.hud ? y + b * .55 : y + ch * .24, b, L.dm, {max: cw * .94}); const u = q[1] && v !== '--' ? P2.w(g, q[1], a * .5, {f: L.f}) + a * .14 : 0, m = cw * .94 - u, vw = Math.min(m, P2.w(g, v, a, {f: L.f, w: L.w, italic: L.it})), x0 = x - (vw + u) / 2; const y1 = L.hud ? y + b + a * .55 : y + ch * .65; T(g, L, v, x0, y1, a, tint(D, k, L.tx), {a: 'l', max: m}); if (u) T(g, L, q[1], x0 + vw + a * .14, y1 + ch * .05, a * .5, L.dm, {a: 'l'}); if (i % c && cw > 50) { g.fillStyle = L.off; g.fillRect(cw * (i % c), y + ch * .18, 1.2, ch * .64); } });
    }});
  def('text', {name: '文字', cat: '信息', size: {c: [360, 80], h: [120, 28]}, styles: [['', '跟着样式'], ['song', '宋体'], ['brush', '毛笔'], ['cat', '圆体'], ['tech', '科技']], text: '写点什么', key: (D, p) => p.t || '', draw(g, w, h, D, L, p) { const t = p.t || '写点什么', f = {song: F.song, brush: F.brush, cat: F.cat, tech: F.tech}[p.s] || L.z || L.f, o = {f, w: p.s === 'brush' || p.s === 'cat' ? 400 : 700, italic: 0}; T(g, L, t, w / 2, h / 2 + 1, fit(g, L, t, w * .98, h * .82, o), p.dim ? L.dm : L.tx, Object.assign(o, glow(L, L.ac, 8))); }, opts: {dim: '淡一点'}});
  def('plate', {name: '底板线条', cat: '信息', size: {c: [500, 200], h: [150, 60]}, styles: [['panel', '底板'], ['frame', '边框'], ['line', '一条线'], ['down', '往下变暗'], ['up', '往上变暗']], key: () => '', bare: 1,
    draw(g, w, h, D, L, p) { const s = sty(this, p); if (s === 'line') { const v = h > w; g.fillStyle = P2.lg(g, 0, 0, v ? 0 : w, v ? h : 0, [P2.rgba(L.ac, 0), L.ac, P2.rgba(L.ac, 0)]); if (v) g.fillRect(w / 2 - 1.5, 0, 3, h); else g.fillRect(0, h / 2 - 1.5, w, 3); return; } if (s === 'down' || s === 'up') { g.fillStyle = P2.lg(g, 0, s === 'down' ? 0 : h, 0, s === 'down' ? h : 0, ['rgba(4,7,11,0)', 'rgba(4,7,11,.9)']); g.fillRect(0, 0, w, h); return; } card(g, w, h, L, s === 'frame' ? 'line' : 'solid'); }});

  /* ---------------------------------------------------------------- 组件自己的底 */
  function path(g, L, x, y, w, h) {
    const m = Math.min(w, h), k = L.box; if (k === 'cut') { const c = Math.min(m * .16, 22); K2.cut(g, x, y, w, h, c, c * .4, c, c * .4); } else if (k === 'skew') { const c = Math.min(m * .22, 26); P2.poly(g, [[x + c, y], [x + w, y], [x + w - c, y + h], [x, y + h]]); }
    else if (k === 'step') { const c = Math.max(3, Math.round(Math.min(m * .06, 10))); P2.poly(g, [[x + c, y], [x + w - c, y], [x + w - c, y + c], [x + w, y + c], [x + w, y + h - c], [x + w - c, y + h - c], [x + w - c, y + h], [x + c, y + h], [x + c, y + h - c], [x, y + h - c], [x, y + c], [x + c, y + c]]); }
    else if (k === 'fret') { const c = Math.min(m * .1, 14); g.beginPath(); g.moveTo(x + c, y); g.lineTo(x + w - c, y); g.quadraticCurveTo(x + w - c, y + c, x + w, y + c); g.lineTo(x + w, y + h - c); g.quadraticCurveTo(x + w - c, y + h - c, x + w - c, y + h); g.lineTo(x + c, y + h); g.quadraticCurveTo(x + c, y + h - c, x, y + h - c); g.lineTo(x, y + c); g.quadraticCurveTo(x + c, y + c, x + c, y); g.closePath(); }
    else P2.rr(g, x, y, w, h, k === 'round' ? Math.min(m * .28, 34) : Math.min(m * .1, 16));
  }
  function card(g, w, h, L, kind) {
    const lw = L.hud ? 1.3 : 2; path(g, L, lw / 2, lw / 2, w - lw, h - lw); if (kind !== 'line') { g.fillStyle = kind === 'solid' ? P2.lg(g, 0, 0, 0, h, ['#18202a', '#0c1116']) : P2.lg(g, 0, 0, 0, h, ['rgba(20,28,38,.66)', 'rgba(8,12,18,.62)']); g.fill(); }
    g.lineWidth = lw; g.strokeStyle = kind === 'line' ? P2.rgba(L.ac, .8) : P2.rgba(L.ac, .38); g.stroke();
  }
  /* 有底的组件，内容往里缩一点 */
  const pad = (w, h) => Math.max(4, Math.min(w, h) * .09);
  /* 画一个组件。画布已经清空，原点在组件左上角 */
  function draw(g, it, D, skin, col, S) {
    const d = all[it.k], hud = S.which === 'hud'; if (!d) return; const p = it.p || {}; const e = hud && d.glass, has = e ? e.has : (hud || p.hush) && d.has; if (away(p, D, S) || has && !has.call(d, D, p, S)) return; const b = d.bare ? '' : p.b || '', L = lookOf(skin, p.c || col, hud, b), n = b ? pad(it.w, it.h) : 0; g.save(); if (b) { g.save(); card(g, it.w, it.h, L, b); g.restore(); }
    /* 斜的框，左上和右下都缺一块，字往里让 */ const m = b && !hud && L.box === 'skew' ? n + Math.min(it.w * .1, it.h * .1, 13) : n; if (d.draw) { g.translate(m, n); (e ? e.draw : d.draw).call(d, g, it.w - m * 2, it.h - n * 2, D, L, p, S); } g.restore(); return L;
  }
  return {all, ids, FIELD, tint, draw, card, path, look: lookOf, T, Z, fields, kit: {T, Z, fit, zfit, glow, sty, zf, num, fields, EYE, lean, SIDE, BACK, carTop, laneArrow, WHEN, bare, only}};
})();
