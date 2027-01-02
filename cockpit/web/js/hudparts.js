/* 组件在 HUD 上的画法。玻璃上小字和暗字都看不清，所以不跟仪表共用：
   汉字最小 16，数字最小 18，单位和字母最小 16，颜色都用亮的；放不下就少写几样。
   没有数的那一项不画，整块都没有就整块空着，不写“--”，也不写“没有……”。
   每个组件 {has(D, p, S) 有没有东西可画, draw(g, w, h, D, L, p, S), key 数变了才重画，不写就用 parts.js 里那个}，这里没有的用 parts.js 里的画法。 */
'use strict';
(function () {
  const {T, Z, fit, zfit, glow, sty, zf, num, fields, EYE, lean, SIDE, BACK, carTop, laneArrow, WHEN, bare, only} = Parts.kit, FIELD = Parts.FIELD, A = Parts.all;
  const on = (k, has, draw, key) => { A[k].glass = {has, draw, key}; }, yes = () => true, cl = (v, a, b) => Math.max(a, Math.min(b, v));
  const han = s => /[\u4e00-\u9fff]/.test(s), known = s => s != null && s !== '' && s !== '--';
  /* 写一段字，有汉字就换成样式里的中文字体；wide 是它有多宽。量字很慢，量过的记下来；字体晚到时 P2.flush() 会清掉 */
  const say = (g, L, s, x, y, z, col, o) => (han(s) ? Z : T)(g, L, s, x, y, z, col, o);
  function wide(g, L, s, z) {
    const zh = han(s), o = zh ? {f: zf(L), w: L.zw || 700} : {f: L.f === F.rom && /[a-z]/.test(s) ? F.song : L.f, w: L.w, italic: L.it}, k = [s, z, o.f, o.w, o.italic].join(); let m = P2.box.wide; if (!m || m.size > 900) m = P2.box.wide = new Map();
    let w = m.get(k); if (w == null) m.set(k, w = P2.w(g, s, z, o)); return w;
  }
  const unit = z => Math.max(16, Math.round(z * .56));
  /* 一直在变的数，每位留一样宽，靠右写，变的时候别的位不左右晃。x 不给就只量 */
  function even(g, L, s, z, x, y, col) {
    const l = [...s].map(c => wide(g, L, c >= '0' && c <= '9' ? '0' : c, z)), sum = l.reduce((a, b) => a + b, 0); if (x == null) return sum;
    g.save(); P2.font(g, z, {f: L.f, w: L.w, italic: L.it}); g.textAlign = 'center'; g.textBaseline = 'alphabetic'; g.fillStyle = col; let q = x - sum; l.forEach((w, i) => { g.fillText(s[i], q + w / 2, y); q += w; }); g.restore(); return sum;
  }
  const figure = s => /^[\d.]+$/.test(s), long = (g, L, s, z) => (figure(s) ? even : wide)(g, L, s, z);
  /* 一行字，段是 [字, 大小, 颜色, 前面空多少]，底边对齐。a 是靠哪边。返回总宽，y 不给就只量 */
  function line(g, L, l, x, y, a) {
    l = l.filter(q => q && known(q[0])); const ws = l.map(q => wide(g, L, q[0], q[1]) + (q[3] || 0)), sum = ws.reduce((p, q) => p + q, 0); if (y == null) return sum; let at = a === 'r' ? x - sum : a === 'c' ? x - sum / 2 : x;
    l.forEach((q, i) => { say(g, L, q[0], at + (q[3] || 0), y, q[1], q[2] || L.tx, {a: 'l', base: 'alphabetic'}); at += ws[i]; }); return sum;
  }
  /* 数和单位：度和百分号跟数一样大，别的单位小一号 */
  const val = (v, u, z, col) => !known(v) ? [] : !u ? [[v, z, col]] : /^[°%]/.test(u) ? [[v + u, z, col]] : [[v, z, col], [u, unit(z), col, z * .14]];
  /* 从后面往前丢，直到放得下 */
  const trim = (l, ok) => { l = l.filter(Boolean); while (l.length > 1 && !ok(l)) l.pop(); return l; };

  /* ---------------------------------------------------------------- 驾驶 */
  /* 一排格子，从 a 亮到 b（0–1）。z 是零点的位置，没有就不写。零点落在两格之间，只要不是零就至少亮一格 */
  function cells(g, L, x, y, w, h, a, b, col, z) {
    const m = Math.max(7, Math.round(w / 9)), n = z && [0, -1, 1, -2, 2, -3, 3].map(d => m + d).find(n => Math.abs(n * z - Math.round(n * z)) < .01) || m, sk = L.it || L.box === 'skew' ? h * .5 : 0, W = w - sk, row = (a, b, col) => K2.hatch(g, x, y, W, h, n, sk, a, b, col, .5), one = .51 / n;
    row(0, 1, L.off); if (b - a > .004) { if (z && a < z) row(Math.min(a, z - one), b, col); else row(a, Math.max(b, a + one), col); } if (z) { g.fillStyle = L.tx; g.fillRect(x + W * z + sk / 2 - 1, y - 2, 2, h + 4); }
  }
  const green = L => L.ok === L.ac || L.ok === L.tx ? '#4fe3a4' : L.ok, minus = s => /^-.*[1-9]/.test(s), plain = s => ('' + s).replace(/^-(?=\d)/, '');
  /* 三个数。行车：转速、输出、电功率；停在 P 挡：现在、空调、这次用了；充电：充电、充进、电量。没有数的那一格空着。
     混动时发动机停了还是三格；纯电没有转速，就排两格。推算的转速不写，只写车上来的。
     往回充不写负号，用绿色，写“回收”；输出那格写了，电功率就不再写一遍。车还在往前使劲、发动机顺便给电池充，写“充电”。刚开始充的半秒还没有词，只是绿的。
     n 名字，v 数，u 单位，c 颜色，w 照几位数留宽，go 放不下时先丢大的。只写一行时名字写 s，照 p 留宽；t 是很窄时的短名字；cut 是挤不下时先不写它的名字 */
  const one = (n, v, u, c, w, go, o) => { const q = Object.assign({n, v, u, c, w, go, s: n}, o); if (q.p == null) q.p = q.s; if (q.t == null) q.t = q.s; return q; };
  function trio(D, L) {
    const u = D.us, r = D.rp, o = D.ot, e = D.el, ok = green(L), tx = L.tx;
    /* 刚停下的一两秒，记的还是这次行驶的电，先不写 */
    if (WHEN.park(D)) return u.kind === 'charge' ? [one('充电', u.now, 'kW', ok, '8.8', 0, {cut: 1}), one('充进', u.sum, 'kWh', ok, '8.88', 2, {t: '充'}), one('电量', num(D.soc), '%', tx, '88', 1)]
      : [one(u.in ? '充电' : '现在', u.now, 'kW', u.in ? ok : tx, '8.8', 0, {cut: !u.in}), one('空调', u.ac, 'kW', tx, '8.8', 2), one('用了', u.kind === 'drive' ? null : u.sum, 'kWh', tx, '8.88', 1, {t: '用'})];
    const real = r.on, spin = real && r.text !== '0', three = D.split || (D.hyb === '纯电' ? spin : real), back = minus(o.text), into = !!e.word || minus(e.text), t = back ? '' : e.word;
    const l = [one(back ? '回收' : '输出', plain(o.text), '%', back ? ok : tx, '88', three ? 2 : 1), one(t || '电', plain(e.text), 'kW', into ? ok : tx, '88', 0, three ? {s: t, p: '', t: t && '充'} : {p: '电', t: t ? '充' : '电'})];
    return three ? [one('转速', real ? r.text : null, 'rpm', tx, '8888', 1, {s: ''})].concat(l) : l;
  }
  /* 一格照留的宽有多宽：名字、数、单位 */
  const room = (g, L, q, z, name) => { const b = /^[°%]/.test(q.u), k = b ? z : unit(z), d = long(g, L, q.w, z), u = z * (b ? L.it ? .06 : 0 : L.it ? .2 : .14) + wide(g, L, q.u, k); return {d, u, k, sum: (name ? wide(g, L, name, 16) + 5 : 0) + d + u}; };
  /* 写一格，x 是单位的右边。数贴着单位往左长，名字再往左，所以数在变时单位和名字都不动。临时才写的“回收”“充电”紧挨着数，免得看成前一格的 */
  const digits = (g, L, q, z, d) => { const a = long(g, L, q.v, z); return q.s === q.p ? Math.max(d, a) : a; };
  function cell(g, L, q, x, y, z, name) {
    if (!known(q.v)) return; const r = room(g, L, q, z), o = {a: 'r', base: 'alphabetic'}; say(g, L, q.u, x, y, r.k, q.c, o); if (figure(q.v)) even(g, L, q.v, z, x - r.u, y, q.c); else say(g, L, q.v, x - r.u, y, z, q.c, o); if (name) Z(g, L, name, x - r.u - digits(g, L, q, z, r.d) - 5, y, 16, q.c, o);
  }
  /* 放不下先缩小字，到 18 还放不下就少写一个名字（flat，只写一行时），再放不下就少写一格。丢掉的那格写着“回收”，就写到电功率那里 */
  function squeeze(l, z, ok, flat) {
    while (!ok(l, z) && (z > 18 || l.length > 1)) { const c = flat && l.find(q => q.cut && q.p); if (z > 18) z = Math.max(18, z - 1); else if (c) c.s = c.p = c.t = ''; else { const q = l.reduce((a, b) => b.go > a.go ? b : a); l = l.filter(p => p !== q); if (q.n === '回收') l.forEach(p => { if (p.u === 'kW' && p.c === q.c) { p.n = p.s = q.n; p.t = '充'; } }); } } return [l, z];
  }
  /* 挤在一列里，一个数一行，单位都靠右对齐。宽的名字在最左边，窄的名字挨着数，放不下就换短的、不写 */
  function column(g, w, h, L, l) {
    const rh = h / l.length, flat = w >= 108, k = flat ? cl(rh * .56, 16, 20) : 16, nw = s => s ? wide(g, L, s, k) + 5 : 0, len = (q, z) => room(g, L, q, z).sum, most = z => Math.max(...l.map(q => nw(flat ? q.n : q.p) + len(q, z))); let z = cl(rh * .8, 18, 26); while (z > 18 && most(z) > w) z = Math.max(18, z - 1);
    const it = L.it ? z * .16 : 0, x = flat ? w - 2 - it : Math.min(w - it, (w + most(z)) / 2); l.forEach((q, i) => { if (!known(q.v)) return; const y = rh * (i + .5), r = room(g, L, q, z), free = x - r.u - digits(g, L, q, z, r.d), s = (flat ? [q.n, q.s, q.t] : [q.s, q.t]).find(s => nw(s) <= free) || ''; if (flat && s) Z(g, L, s, 2, y + 1, k, q.c, {a: 'l'}); cell(g, L, q, x, y + z * .35, z, flat ? '' : s); });
  }
  /* 横着排：高的名字写在数的上面，矮的只有一行。每格要多宽给多宽，照留的宽算，所以数变了、发动机停了、写上“回收”，别的格子都不挪 */
  function across(g, w, h, L, l) {
    const up = h >= 40, H = up ? h - 19 : h, size = (q, z) => up ? Math.max(room(g, L, q, z).sum, wide(g, L, q.n, 16)) : room(g, L, q, z, q.p).sum, gap = (l, z) => (w - l.reduce((p, q) => p + size(q, z), 0)) / l.length; let z;
    [l, z] = squeeze(l, up ? cl(H, 18, 34) : cl(H * .88, 18, 26), (l, z) => gap(l, z) >= (z === 18 ? 12 : up ? 18 : 26), !up); const free = gap(l, z), y = h - H / 2 + z * .35; let x = -free / 2;
    l.forEach((q, i) => {
      const a = size(q, z); x += free + a; if (!known(q.v)) return;
      /* 临时写的名字占前面的空，离前一格至少 10 */
      if (!up) { const r = room(g, L, q, z), left = (i ? free - 10 : free / 2) + r.d - digits(g, L, q, z, r.d); return cell(g, L, q, x, y, z, q.s === q.p ? q.s : [q.s, q.t].find(s => wide(g, L, s, 16) + 5 <= left) || ''); }
      Z(g, L, q.n, x - a / 2, 9, 16, q.c); cell(g, L, q, x - (a - room(g, L, q, z).sum) / 2, y, z);
    });
  }
  /* 横条。混动是两条，各占一半，位置固定：左边转速，右边电功率，零点左边是往回充。别的时候一条占满，照自动选的那块表画 */
  function bars(g, L, D, y, w, h) {
    const r = D.rp, e = D.el, M = D.pw, W = (w - 14) / 2, run = (w, k, hot) => cells(g, L, 0, y, w, h, 0, k, k > hot ? L.bad : L.ac), both = (x, w, z, k, back) => cells(g, L, x, y, w, h, Math.min(z, k), Math.max(z, k), back ? green(L) : L.ac, z);
    if (D.split) { if (r.on) run(W, r.k, .83); if (e.on) both(w - W, W, e.z, e.z + e.k * (e.k < 0 ? e.z : 1 - e.z), e.k < 0); return; }
    if (M.on) { if (M.id === 'rpm') run(w, M.k, .8); else both(0, w, K2.pos(0), K2.pos(M.p), M.p < 0); }
  }
  const q40 = v => Math.round(v * 40);
  on('power', D => trio(D, {}).some(q => known(q.v)), function (g, w, h, D, L, p, S) {
    const s = sty(this, p), use = WHEN.park(D), l = trio(D, L); if (s !== 'bar' && s !== 'num' && !use) return this.draw(g, w, h, D, L, p, S); if (w < 200 && h >= 60) return column(g, w, h, L, l);
    /* 停车时不画横条，地方还留着，免得数上下挪 */
    const bh = s === 'bar' && h >= 25 ? cl(h * .17, 4, 11) : 0; across(g, w, bh ? h - bh - 3 : h, L, l); if (bh && !use) bars(g, L, D, h - bh, w, bh);
  }, D => { const u = D.us, r = D.rp, o = D.ot, e = D.el; return WHEN.park(D) ? [u.kind, u.in, u.now, u.ac, u.sum, num(D.soc)].join() : [r.on && r.text, q40(r.k), o.text, e.text, e.word, q40(e.k), D.hyb, D.split || D.pw.id + q40(D.pw.p / 210)].join(); });
  on('speed', D => D.spd != null, function (g, w, h, D, L, p, S) { this.draw(g, w, h, D, L, p, S); });
  /* 用电（parts.js 里有了这个组件才用得上）：停着、充电、行车各写自己的几样，要紧的在前，放不下的不写 */
  const spent = (D, L) => { const u = D.us, t = (n, v, o) => one(n, v, '', L.tx, '', 9, o), e = (n, v, go, c) => one(n, v, 'kWh', c || L.tx, '8.88', go); return (WHEN.park(D) ? trio(D, L).concat(u.kind === 'charge' ? t('充了', u.time) : [t('测了', u.time), t('还能用', u.left, {t: '还能'})]) : [e('用了', u.sum, 1), e('百公里', u.per, 2), e('回收', u.back, 3, green(L))]).filter(q => known(q.v)); };
  if (A.use) on('use', D => spent(D, {}).length > 0, (g, w, h, D, L) => { const l = spent(D, L); if (h < 60) across(g, w, h, L, l.slice(0, 3)); else column(g, w, h, L, l.slice(0, Math.floor(h / 22))); }, D => spent(D, {}).map(q => q.n + q.v).join());
  on('gear', D => !!D.gear, function (g, w, h, D, L, p, S) {
    const s = sty(this, p), t = D.gear + (D.gearN || ''), c = D.gear === 'R' ? L.bad : L.ac, l = [D.mode, [D.four, D.hyb].filter(Boolean).join(' ')].filter(Boolean), big = (x, W, H) => { const z = fit(g, L, 'D8', L.it ? W * .84 : W, H); T(g, L, t, x - (L.it ? z * .05 : 0), H / 2 + H * .03, z, c, glow(L, c, 10)); }; if (s === 'row') return this.draw(g, w, h, D, L, p, S); if (s === 'big' || !l.length) return big(w / 2, w * .94, h * .98);
    /* 先保挡位，模式和四驱放得下才写 */
    if (w > h * 1.6) { const n = Math.min(l.length, Math.max(1, Math.floor(h / 20))), z = Math.max(18, Math.min(h / n * .62, w * .14)); big(w * .22, w * .42, h); l.slice(0, n).forEach((q, i) => Z(g, L, q, w * .47, h / 2 + (i - (n - 1) / 2) * z * 1.3, z, L.tx, {a: 'l', max: w * .53})); return; }
    const z = Math.max(18, Math.min(h * .17, w * .2)); let n = l.length; while (n && h - n * z * 1.2 < Math.max(30, h * .42)) n--; const H = h - n * z * 1.2; big(w / 2, w * .9, H); for (let i = 0; i < n; i++) Z(g, L, l[i], w / 2, H + z * 1.2 * (i + .55), z, L.tx, {max: w});
  });
  /* 转速、油门的横条：数在右边，名字放得下才写 */
  const meter = (has, o) => [has, function (g, w, h, D, L, p, S) {
    if (sty(this, p) !== 'bar') return this.draw(g, w, h, D, L, p, S); const q = o(D, L), two = h >= 34, z = two ? cl(h * .6, 18, 34) : Math.max(18, h * .86), m = room(g, L, q, z).sum, bh = two ? Math.max(5, h * .22) : h * .5, bw = two ? w : w - m - 8;
    cells(g, L, 0, two ? h - bh : (h - bh) / 2, bw, bh, 0, q.k, q.k > .86 ? L.bad : L.ac); cell(g, L, q, w, (two ? h - bh - 3 : h) / 2 + z * .35, z); if (two && w - m > 60) Z(g, L, q.n, 0, (h - bh - 3) / 2, 16, L.tx, {a: 'l', max: w - m - 8});
  }];
  on('rpm', ...meter(D => D.rp.on, (D, L) => one('转速', D.rp.text, 'rpm', L.tx, '8888', 0, {k: D.rp.k})));
  on('pedal', ...meter(D => D.pedal != null, (D, L) => one('油门', num(D.pedalF), '%', L.tx, '888', 0, {k: D.pedalF / 100})));

  /* ---------------------------------------------------------------- 导航 */
  on('nav', (D, p, S) => S.nav(), function (g, w, h, D, L, p, S) {
    const n = S.nav(), s = sty(this, p), near = n.dist < 100 ? L.a2 : L.ac, dist = P2.far(n), road = (n.exit && n.exit.n ? n.exit.n + ' ' : '') + (n.road || ''), arrow = (x, y, a) => P2.arrow(g, n.icon, x, y, a, near, Object.assign({n: n.round}, glow(L, near, 8))), q = p.then && n.then;
    if (q) { const a = Math.max(22, Math.min(w, h) * .2); P2.arrow(g, q.i, w - a / 2, a / 2, a, L.tx); Z(g, L, '再', w - a - 10, a / 2, 16, L.tx); }
    if (s === 'line' || h < 46) { const a = h * .94, z = cl(h * .7, 18, 34), x = a * 1.12; arrow(a / 2, h / 2, a); const dw = T(g, L, dist, x, h / 2 + 1, z, L.tx, {a: 'l', max: w - x}), m = w - x - dw - 10; if (road && m > 44) Z(g, L, road, x + dw + 10, h / 2 + 1, Math.max(16, z * .8), L.tx, {a: 'l', max: m}); return; }
    if (w > h * 1.3) {
      const low = w < 130, a = low ? h - 20 : Math.min(h, w * .42) * .96, x = a * 1.1, m = w - x - (L.it ? 4 : 0); arrow(a / 2, low ? a / 2 : h / 2, a); /* 字号照全是 8 的算，距离在变时字不忽大忽小 */ const z = Math.max(18, Math.min(low ? a * .6 : h * .44, fit(g, L, dist.replace(/\d/g, '8'), m, 99)));
      if (low) { T(g, L, dist, x, a / 2, z, L.tx, {a: 'l', max: m}); Z(g, L, road, w / 2, h - 9, 16, L.tx, {max: w}); } else { T(g, L, dist, x, road ? h * .28 : h / 2, z, L.tx, {a: 'l', max: m}); if (road) Z(g, L, road, x, h * .74, Math.max(16, Math.min(h * .32, zfit(g, L, road, m, 99))), L.tx, {a: 'l', max: m}); } return;
    }
    const b = Math.max(18, Math.min(h * .2, w * .3)), c = road ? Math.max(16, Math.min(b * .76, zfit(g, L, road, w, 99))) : 0, left = [[P2.dist(n.left), 18], [P2.time(n.time), 18, null, 8]], e = n.left != null && n.time != null && line(g, L, left) <= w && h - b * 1.1 - c * 1.25 - 24 > w * .6 ? 24 : 0, a = Math.min(w * .84, h - b * 1.1 - c * 1.25 - e), y = (h - a - b * 1.1 - c * 1.25 - e) / 2 + a;
    arrow(w / 2, y - a / 2, a); T(g, L, dist, w / 2, y + b * .6, b, L.tx, {max: w}); if (road) Z(g, L, road, w / 2, y + b * 1.1 + c * .62, c, L.tx, {max: w}); if (e) line(g, L, left, w / 2, y + b * 1.1 + c * 1.25 + 19, 'c');
  });
  /* 该走的车道用亮色，别的用白色：白天看不出底色，只能靠箭头自己的颜色分 */
  on('lane', A.lane.has, (g, w, h, D, L) => {
    const l = D.nav.lanes, n = l.length, s = Math.min(w / n, h * 1.1), x0 = (w - s * n) / 2, a = Math.min(s * .86, h * .82); l.forEach((q, i) => {
      const x = x0 + s * (i + .5); if (q.ok) { P2.rr(g, x - s * .44, 1, s * .88, h - 2, s * .12); g.fillStyle = P2.rgba(L.ac, .2); g.fill(); g.strokeStyle = L.ac; g.lineWidth = 1.5; g.stroke(); }
      if (!q.h || a > 40) laneArrow(g, q.d, x, h * .52, a, q.ok && !q.h ? L.ac : L.tx); if (q.h) laneArrow(g, q.h, x, h * .52, a, L.ac, q.d);
    });
  });
  on('eta', D => D.nav.eta, (g, w, h, D, L) => {
    if (bare(D.nav)) return only(g, w, h, L, D.nav.eta);
    const n = D.nav, l = trim([n.left != null && n.time != null && [[P2.dist(n.left), 18], [P2.time(n.time), 18, null, 8]], n.lamps != null && [['还有 ' + n.lamps + ' 个红绿灯', 18]]], l => h - l.length * 23 > 24 && l.every(q => line(g, L, q) <= w)).filter(q => h > 46 && line(g, L, q) <= w), H = h - l.length * 23; T(g, L, n.eta, w / 2, H / 2, fit(g, L, '88:88', w * .94, H * .94), L.tx, glow(L, L.ac, 8)); l.forEach((q, i) => line(g, L, q, w / 2, H + 23 * i + 18, 'c'));
  });
  const two = (g, L, x, w, h, a, b, col) => { const z = Math.max(18, h * .5), k = Math.max(16, h * .34), up = b && h >= z * .8 + k; T(g, L, a, x, up ? h * .3 : h / 2, z, col || L.tx, {a: 'l', max: w - x}); if (up) Z(g, L, b, x, h * .77, k, L.tx, {a: 'l', max: w - x}); };
  on('eye', A.eye.has, (g, w, h, D, L) => { const n = D.nav, q = n.section || n.eye, v = q.v || D.limit, r = h * .44, hot = v && (n.section ? q.a > v : D.spd > v); if (v) P2.limit(g, v, r * 1.05, h / 2, r, {bg: hot ? '#c01818' : '#000', fg: '#fff'}); two(g, L, v ? r * 2.3 : 0, w, h, n.section ? '均速 ' + q.a : P2.dist(q.d), n.section ? '还有 ' + P2.dist(q.d) : EYE[q.k] || '拍照', hot ? L.bad : L.tx); });
  on('sapa', D => D.nav.sapa, (g, w, h, D, L) => { const q = D.nav.sapa, a = Math.min(h * .8, w * .26); P2.rr(g, 0, (h - a) / 2, a, a, a * .18); g.fillStyle = P2.rgba(L.ok, .3); g.fill(); P2.t(g, 'P', a / 2, h / 2 + a * .04, a * .72, '#fff', {f: F.cond}); two(g, L, a * 1.25, w, h, P2.dist(q.d), q.n); });

  /* ---------------------------------------------------------------- 音乐 */
  const song = D => D.title ? '♪ ' + D.title + (D.artist ? ' - ' + D.artist : '') : '';
  on('lyric', D => D.lyric && (D.lyric.now || D.lyric.next) || D.title, function (g, w, h, D, L, p, S) {
    const q = D.lyric, a = p.left ? 'l' : 'c', x = p.left ? 0 : w / 2; if (!q || !q.now && !q.next) { Z(g, L, song(D), x, h / 2, cl(h * .5, 18, 26), L.tx, {a, max: w}); return; } if (sty(this, p) === 'roll' && h > 90) return this.draw(g, w, h, D, L, p, S);
    /* 唱到哪，亮到哪。放得下两行才写下一句 */
    const next = sty(this, p) !== 'one' && q.next && h >= 38, z = Math.max(16, Math.min(h * (next ? .5 : .84), zfit(g, L, q.now || '…', w, 99))), y = next ? h * .27 : h / 2, t = q.now || '…', wd = P2.w(g, t, z, {f: zf(L), w: L.zw || 700}), x0 = p.left ? 0 : (w - wd) / 2; Z(g, L, t, x, y, z, q.k >= 0 ? L.tx : L.ac, {a, max: w}); if (q.k > 0) { g.save(); g.beginPath(); g.rect(x0 - 2, y - z, wd * q.k + 2, z * 2); g.clip(); Z(g, L, t, x, y, z, L.ac, {a, max: w}); g.restore(); }
    if (next) Z(g, L, q.next, x, h * .78, Math.max(16, Math.min(h * .34, zfit(g, L, q.next, w, 99))), L.tx, {a, max: w});
  });
  on('music', D => !!D.title, function (g, w, h, D, L, p) {
    const m = D.music, one = sty(this, p) === 'line' || h < 42; if (one) { const a = Math.min(h * .8, 24), z = cl(h * .72, 16, 26), x = a * 1.2, n = Z(g, L, D.title, x, h / 2 + 1, z, L.tx, {a: 'l', max: w - x}); P2.icon(g, 'note', a / 2, h / 2, a, L.ac); if (D.artist && w - x - n - 12 > wide(g, L, D.artist, z)) Z(g, L, D.artist, x + n + 12, h / 2 + 1, z, L.ac, {a: 'l'}); return; }
    const k = m.dur > 0 && m.pos != null ? cl(m.pos / m.dur, 0, 1) : null, z = Math.max(18, Math.min(h * .36, zfit(g, L, D.title, w, 30))), b = D.artist ? 16 : 0, y = (h - z * 1.2 - (b ? b * 1.35 : 0) - (k == null ? 0 : 10)) / 2; Z(g, L, D.title, w / 2, y + z * .6, z, L.tx, {max: w}); if (b) Z(g, L, D.artist, w / 2, y + z * 1.2 + b * .68, b, L.ac, {max: w}); if (k != null) P2.bar(g, w * .1, h - y - 5, w * .8, 4, k, L.ac, L.off, {r: 2});
  });

  /* ---------------------------------------------------------------- 车 */
  on('energy', D => D.fuel != null || D.soc != null, function (g, w, h, D, L, p) {
    const R = [['fuel', D.fuel, D.dte, D.fuel <= 10 ? L.bad : L.ac], ['batt', D.soc, D.ev, D.soc <= 10 ? L.bad : L.ok]].filter(q => q[1] != null), n = R.length; let s = p.s ? sty(this, p) : w < h * 1.1 ? 'cols' : 'bars';
    /* 圆环里的数要够大，横着竖着挑大的那种，还不够就不画圆环 */
    if (s === 'rings') { const a = Math.min(h / (2.12 * n), w * .48), b = Math.min(h * .48, w / (2.12 * n)), v = a > b, r = Math.max(a, b); if (r >= 25) { R.forEach((q, i) => { const k = (i + .5) / n, x = v ? w / 2 : w * k, y = v ? h * k : h / 2; P2.arc(g, x, y, r * .88, 0, 360, r * .17, L.off); if (q[1] > 0) P2.arc(g, x, y, r * .88, 0, 3.6 * q[1], r * .17, q[3], 'round'); P2.icon(g, q[0], x, y - r * .42, r * .42, q[3]); T(g, L, num(q[1]), x, y + r * .22, r * .74, L.tx, {max: r * 1.25}); }); return; } s = w < h * 1.1 ? 'cols' : 'num'; }
    if (s === 'cols') { const cw = w / n, z = cl(Math.min(cw * .52, h * .2), 18, 30), a = Math.max(15, z * .8), top = a * 1.2, bot = h - z * 1.05, c = Math.max(4, Math.min(10, Math.floor((bot - top) / 7))), st = (bot - top) / c; R.forEach((q, i) => { const x = cw * (i + .5); P2.icon(g, q[0], x, a * .55, a, q[3]); for (let k = 0; k < c; k++) { g.fillStyle = (k + .5) / c <= q[1] / 100 ? q[3] : L.off; g.fillRect(x - cw * .25, bot - st * (k + 1) + st * .2, cw * .5, st * .66); } T(g, L, num(q[1]), x, h - z * .48, z, L.tx, {max: cw}); }); return; }
    const rh = h / n, a = cl(rh * .56, 14, 26), x = a * 1.35, bar = s === 'bars' && rh >= 28, H = rh - (bar ? Math.max(5, rh * .2) + 3 : 0), pc = (q, z) => [[num(q[1]) + '%', z]], far = (q, z) => q[2] == null ? [] : val(num(q[2]), 'km', cl(z * .86, 18, 26)), one = z => R.every(q => x + line(g, L, pc(q, z)) + 8 + line(g, L, far(q, z)) <= w); let z = cl(Math.min(H * .8, w * .24), 18, 40); const under = H >= 44 && !one(20); if (!under && one(18)) while (!one(z)) z = Math.max(18, z - 1); const side = !under && one(z);
    R.forEach((q, i) => { const y = rh * i, sub = under && q[2] != null, yc = y + (sub ? z * .5 : H / 2); P2.icon(g, q[0], a * .55, yc, a, q[3]); line(g, L, pc(q, z), x, yc + z * .35, 'l'); if (side) line(g, L, far(q, z), w, yc + z * .35, 'r'); if (sub) line(g, L, val(num(q[2]), 'km', 18), x, y + H - 2, 'l'); if (bar) P2.bar(g, x, y + H, w - x, rh - H - 3, q[1] / 100, q[3], L.off, {segs: cl(Math.floor((w - x) / 7), 8, 24), gap: 1.5}); });
  });
  /* 四个轮子：中间画不画车看宽不宽，数够大才行。没有数的那个轮子空着 */
  function quad(g, w, h, L, car, l) {
    const s = Math.min(h * .96, w * .6), side = w / 2 - s * .33, pic = car && side >= 26, z = cl(Math.min(h * .24, (pic ? side : w * .4) / (wide(g, L, '2.4', 100) / 100)), 18, 34), low = l.some(q => q[1]) && h / 2 >= z + 21; if (pic) carTop(g, w / 2, h / 2, s, L);
    l.forEach((q, i) => { const r = i % 2, d = r ? 1 : -1, v = i < 2 ? -1 : 1, yw = h / 2 + v * s * .24, y = h / 2 + v * Math.min(h * .25, Math.max(s * .24, (low ? z + 22 : z) * .56)), x = pic ? w / 2 + d * s * .33 : w * (r ? .75 : .25), o = pic ? {a: r ? 'l' : 'r', max: side} : {max: w * .46}; if (pic && known(q[0])) { P2.rr(g, w / 2 + d * s * .235 - s * .035, yw - s * .1, s * .07, s * .2, s * .03); g.fillStyle = q[2] ? L.bad : L.ac; g.fill(); } if (known(q[0])) T(g, L, q[0], x, y - (low ? 10 : 0), z, q[2] ? L.bad : L.tx, o); if (low && q[1]) T(g, L, q[1], x, y + z * .5 + 1, 18, q[3] ? L.bad : L.tx, o); });
  }
  on('tyre', D => D.tyre.some(t => t.p != null), function (g, w, h, D, L, p) { quad(g, w, h, L, sty(this, p) === 'car', D.tyre.map(t => [t.p == null ? '' : t.p.toFixed(1), p.temp && t.t != null ? t.t + '°' : '', t.bad, t.hot])); });
  on('wheels', D => D.wheel.some(v => v != null), function (g, w, h, D, L, p) { quad(g, w, h, L, sty(this, p) === 'car', D.wheel.map(v => [v == null ? '' : num(v)])); });
  /* 水温、变速箱油温、小电瓶：没报的那样不写，竖着放不下就少写最后一样 */
  const heat = (D, L) => D.temps.filter(q => q.v != null).map((q, i) => one(q.name, q.t.replace(/[^\d.].*/, ''), q.t.replace(/^[\d.]+ ?/, ''), P2.heat(q, L.tx), q.hot ? '88' : '12.8', i, {t: q.s}));
  on('temp', D => D.temps.some(q => q.v != null), (g, w, h, D, L) => { const l = heat(D, L), n = Math.min(l.length, Math.floor(h / 22)); if (w < 200 && n > 1) column(g, w, h, L, l.slice(0, n)); else across(g, w, h, L, l); });
  /* 桥锁：车报过哪把就写哪把，锁上的是实心。LW 是一把占多宽 */
  const LW = 64, locks = (g, L, D, x, y, r) => D.locks.forEach((q, i, l) => { const X = x + (i - (l.length - 1) / 2) * LW; P2.rr(g, X - LW / 2 + 3, y - r, LW - 6, r * 2, r * .5); if (q[1]) { g.fillStyle = L.ac; g.fill(); } g.lineWidth = 1.5; g.strokeStyle = q[1] ? L.ac : L.dm; g.stroke(); Z(g, L, q[0], X, y + 1, 16, q[1] ? '#141008' : L.tx, {line: null}); });
  on('offroad', D => D.pitch != null || D.lockF || D.lockR, function (g, w, h, D, L, p, S) {
    const s = sty(this, p), ok = D.pitch != null, tx = v => (Math.round(v) > 0 ? '+' : '') + Math.round(v) + '°', col = v => Math.abs(v) > 25 ? L.bad : Math.abs(v) > 15 ? L.a2 : L.tx, l = ok ? [['坡度', D.pitchF, SIDE, [-29, 27]], ['侧倾', D.rollF, BACK, [-17, 17]]] : [], lock = D.locks.length && (p.locks || s === 'num'), r = 11.5; if (s === 'ball') return ok ? this.draw(g, w, h, D, L, p, S) : 0;
    if (!ok) return lock ? locks(g, L, D, w / 2, h / 2, r) : 0;
    if (s === 'num' && w > h * 4) { const lw = LW * D.locks.length, cw = (w - lw - 6) / 2, z = cl(Math.min(h * .72, cw * .34), 18, 32); l.forEach((q, i) => { line(g, L, [[q[0], 16], [tx(q[1]), z, col(q[1]), 6]], cw * (i + .5), h / 2 + z * .35, 'c'); }); locks(g, L, D, w - lw / 2, h / 2, r); return; }
    const H = lock ? h - r * 2 - 5 : h, z = cl(Math.min(H * .4, w * .2), 18, 40); l.forEach((q, i) => { const x = w * (i ? .75 : .25); if (s === 'num') { const k = cl(H * .2, 16, 22), y = (H - k - z) / 2; Z(g, L, q[0], x, y + k * .5, k, L.tx); T(g, L, tx(q[1]), x, y + k * 1.1 + z * .5, z, col(q[1])); return; } const a = Math.min(w * .44, (H - z) * 1.5); g.fillStyle = L.off; g.fillRect(x - a / 2, (H - z) * .48 + a * .21, a, 1.5); lean(g, q[2], q[3], x, (H - z) * .48, a, i ? q[1] : -q[1], L, col(q[1]) === L.tx ? L.ac : col(q[1]), i); T(g, L, tx(q[1]), x, H - z * .5, z, col(q[1])); }); if (lock) locks(g, L, D, w / 2, h - r - 1, r);
  });
  on('compass', D => D.heading != null, function (g, w, h, D, L, p) {
    const s = sty(this, p), v = D.heading, alt = D.alt != null && h >= 52 ? '海拔 ' + num(D.alt) + ' m' : ''; if (s === 'text') { const t = P2.dir(v) + ' ' + Math.round(v) + '°', k = alt ? cl(Math.min(h * .28, zfit(g, L, alt, w, 99)), 18, 26) : 0, H = h - k * 1.2, z = fit(g, L, '东北 888°', w * .98, Math.min(44, H * .9)), y = (h - z - k * 1.2) / 2; T(g, L, t, w / 2, y + z / 2, z, L.tx); if (alt) Z(g, L, alt, w / 2, y + z + k * .75, k, L.tx, {max: w}); return; }
    if (s === 'rose') { const r = Math.min(w, h) * .47, x = w / 2, y = h / 2, k = r * .27; g.beginPath(); g.arc(x, y, r, 0, TAU); g.strokeStyle = L.dm; g.lineWidth = 1.6; g.stroke(); P2.ticks(g, x, y, r * .86, r * .95, -v, 360 - v, 36, 1.4, L.dm); ['北', '东', '南', '西'].forEach((t, i) => { if (i && k < 16) return; const q = P2.xy(x, y, r * .68, i * 90 - v); Z(g, L, t, q[0], q[1], Math.max(16, k), i ? L.tx : L.a2); }); P2.poly(g, [[x, y - r * 1.02], [x - r * .09, y - r * .8], [x + r * .09, y - r * .8]]); g.fillStyle = L.ac; g.fill(); if (r * .4 >= 18) T(g, L, Math.round(v) + '°', x, y + 1, r * .4, L.tx); return; }
    const k = w / 120, a = Math.max(16, Math.min(h * .42, w * .07)), t = a * 1.12, q0 = h - t; for (let q = Math.floor((v - 64) / 5) * 5; q <= v + 64; q += 5) { const x = w / 2 + (q - v) * k, m = q % 45 === 0; g.globalAlpha = Math.max(0, Math.min(1, 2.6 - 2.6 * Math.pow((x - w / 2) / (w / 2), 2))); g.fillStyle = L.tx; g.fillRect(x - .8, t, 1.6, q0 * (m ? .5 : .28)); if (!m) continue; /* 字快到边上就淡掉，不切一半，也不留暗影 */ const n = P2.dir((q + 360) % 360), e = cl((Math.min(x, w - x) - wide(g, L, n, a) / 2) / 12, 0, 1); if (e > .4) { g.globalAlpha = e; Z(g, L, n, x, a * .55, a, L.tx); } } g.globalAlpha = 1; P2.poly(g, [[w / 2, t + q0 * .5], [w / 2 - q0 * .3, h], [w / 2 + q0 * .3, h]]); g.fillStyle = L.ac; g.fill();
  });
  /* 球画在上面，数写在下面，不叠在一起；矮了就只画球 */
  on('gball', D => D.gs != null, (g, w, h, D, L) => {
    const G = D.gs, low = h >= 76, z = cl(h * .2, 18, 26), H = low ? h - z * 1.05 : h, r = Math.min(w, H) * .47, x = w / 2, y = H / 2; g.lineWidth = 1.5; for (const k of [1, .62, .28]) { g.beginPath(); g.arc(x, y, r * k, 0, TAU); g.strokeStyle = k === 1 ? L.dm : L.off; g.stroke(); } g.fillStyle = L.off; g.fillRect(x - r, y - .7, r * 2, 1.4); g.fillRect(x - .7, y - r, 1.4, r * 2); const a = D.g[1] / .6, b = D.g[0] / .6, m = Math.max(1, Math.sqrt(a * a + b * b)), X = x - a / m * r * .86, Y = y + b / m * r * .86; g.beginPath(); g.moveTo(x, y); g.lineTo(X, Y); g.strokeStyle = P2.rgba(L.ac, .5); g.lineWidth = r * .07; g.stroke(); g.beginPath(); g.arc(X, Y, Math.max(4, r * .14), 0, TAU); g.fillStyle = L.ac; g.fill(); if (low) { const q = one('', G.toFixed(2), 'G', L.tx, '8.88'); cell(g, L, q, x + room(g, L, q, z).sum / 2, h - 2, z); }
  });
  /* 只写开着的 */
  on('heat', D => D.steerHeat || D.acOn || D.acRearOn, (g, w, h, D, L) => { const a = D.steerHeat ? Math.min(h * .9, 26) : 0, z = cl(h * .7, 16, 24), l = trim([D.acOn && '空调 ' + (D.acAuto ? '自动' : D.acFan > 0 ? D.acFan + ' 挡' : '开'), D.acRearOn && '后排 ' + (D.acRearFan > 0 ? D.acRearFan + ' 挡' : '开')], l => wide(g, L, l.join('  '), z) <= w - a * 1.3); if (a) P2.icon(g, 'steerHeat', a / 2, h / 2, a, '#ff9a2e'); Z(g, L, l.join('  '), a * 1.3, h / 2 + 1, z, L.tx, {a: 'l', max: w - a * 1.3}); });

  /* ---------------------------------------------------------------- 信息 */
  on('clock', yes, function (g, w, h, D, L, p, S) { const s = sty(this, p), d = s === 'date' && h >= 46; if (s === 'hand') return this.draw(g, w, h, D, L, p, S); const k = d ? cl(h * .26, 16, 24) : 0, H = h - k * 1.2; T(g, L, D.clock, w / 2, H * .53, fit(g, L, '88:88', w * .96, H * .98), L.tx, glow(L, L.ac, 8)); if (d) Z(g, L, D.date, w / 2, h - k * .6, k, L.tx, {max: w}); });
  on('status', (D, p, S) => !p.hush || WHEN.alert(D, S), (g, w, h, D, L, p, S) => {
    const n = S.nav(), z = Math.max(18, Math.min(h * .72, w * .07)), join = (l, m) => trim(l, l => wide(g, L, l.join('   '), z) <= m).join('   '); if (D.warn.length) { const t = join(D.warn.slice(0, 3), w - h), x = (w - Math.min(w - h, wide(g, L, t, z)) - h * .9) / 2; P2.icon(g, 'warn', x + h * .36, h / 2 - 1, h * .76, L.bad); Z(g, L, t, x + h * .9, h / 2 + 1, z, L.bad, {a: 'l', max: w - h}); return; }
    const e = n && n.eye && n.eye.d < 1000 ? n.eye : null, hi = D.temps.filter(q => q.hot && q.lv === 'warn')[0], wt = D.water != null && '水温 ' + D.temps[0].t; Z(g, L, join(e ? ['前面 ' + P2.dist(e.d) + ' ' + (EYE[e.k] || '拍照') + (e.v ? ' 限 ' + e.v : '')] : hi ? [hi.name + '偏高 ' + hi.t] : D.nav.eta ? [D.nav.eta + ' 到', D.nav.lamps && '还有 ' + D.nav.lamps + ' 个红绿灯', wt] : [D.range != null && '续航 ' + num(D.range) + ' km', wt, D.out != null && '车外 ' + Math.round(D.out) + '°'], w), w / 2, h / 2 + 1, z, e ? L.a2 : hi ? P2.heat(hi) : L.tx, {max: w});
  });
  /* 够宽就名字在左、数在右，一行一个；窄的名字在上、数在下。先挑有数的，放不下的不写 */
  on('data', (D, p) => fields(p).some(k => known(FIELD[k][2](D))), function (g, w, h, D, L, p) {
    const l = fields(p).map(k => [FIELD[k][0], FIELD[k][2](D), FIELD[k][1], Parts.tint(D, k, L.tx)]).filter(q => known(q[1])), c = Math.max(1, Math.floor(w / 130)), cw = w / c, flat = cw >= 108, n = Math.min(l.length, c * Math.max(1, Math.floor(h / (flat ? 23 : 37)))), rh = h / Math.ceil(n / c);
    if (sty(this, p) === 'line') { const z = cl(h * .72, 18, 30), t = trim(l.map(q => q[1] + (q[2] ? ' ' + q[2] : '')), l => wide(g, L, l.join('    '), z) <= w).join('    '); say(g, L, t, w / 2, h / 2 + 1, z, L.tx, {max: w}); return; }
    l.slice(0, n).forEach((q, i) => { const x = cw * (i % c), y = rh * Math.floor(i / c); if (flat) { const k = cl(rh * .5, 16, 22), m = Z(g, L, q[0], x + 2, y + rh / 2, k, L.tx, {a: 'l'}); let z = cl(rh * .74, 18, 32); while (z > 18 && line(g, L, val(q[1], q[2], z)) > cw - m - 12) z--; line(g, L, val(q[1], q[2], z, q[3]), x + cw - 2, y + rh / 2 + z * .35, 'r'); return; } const k = cl(rh * .36, 16, 20); let z = cl(rh - k * 1.1, 18, 30); while (z > 18 && line(g, L, val(q[1], q[2], z)) > cw) z--; const y0 = y + (rh - k * 1.1 - z * .95) / 2; Z(g, L, q[0], x + cw / 2, y0 + k * .5, k, L.tx, {max: cw}); line(g, L, val(q[1], q[2], z, q[3]), x + cw / 2, y0 + k * 1.1 + z * .85, 'c'); });
  });
})();
