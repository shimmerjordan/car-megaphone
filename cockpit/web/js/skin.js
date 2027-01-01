/* 压在整屏背景上的三套表：armor 机甲框，ring 红圈表，arc 大弧表。自选背景也能换着用。
   base 画不变的底子，slow 画慢变的字，fast(c) 交回会动的几小块（见 stage.js）；c 是颜色。位置都避开原厂的指示灯。 */
'use strict';
const SKINS = {};
const K2 = {
  tech: (o) => Object.assign({f: F.tech}, o), orb: (o) => Object.assign({f: F.orb}, o),
  /* 切角的框，四个角各切多少：左上、右上、右下、左下 */
  cut(g, x, y, w, h, a, b, c, d) { P2.poly(g, [[x + a, y], [x + w - b, y], [x + w, y + b], [x + w, y + h - c], [x + w - c, y + h], [x + d, y + h], [x, y + h - d], [x, y + a]]); },
  /* 斜条：从 k0 到 k1（都是 0 到 1）那几格，一笔画完 */
  hatch(g, x, y, w, h, n, sk, k0, k1, col, gap) { const s = w / n, t = s * (gap == null ? .42 : gap); let any = false; g.beginPath(); for (let i = 0; i < n; i++) { const m = (i + .5) / n; if (m < k0 || m > k1) continue; const a = x + s * i; g.moveTo(a + sk, y); g.lineTo(a + s - t + sk, y); g.lineTo(a + s - t, y + h); g.lineTo(a, y + h); g.closePath(); any = true; } if (any) { g.fillStyle = col; g.fill(); } },
  /* 三道斜杠 */
  slash(g, x, y, w, h, col, n) { g.fillStyle = col; for (let i = 0; i < (n || 3); i++) { const a = x + i * w * 1.55; P2.poly(g, [[a + h * .42, y], [a + h * .42 + w, y], [a + w, y + h], [a, y + h]]); g.fill(); } },
  /* 动力表上 −60 到 150 的位置换成 0 到 1 */
  pos: p => (Math.max(-60, Math.min(150, p)) + 60) / 210,
  air: D => D.out != null ? '车外 ' + Math.round(D.out) + '°' : D.cabin != null ? '车内 ' + Math.round(D.cabin) + '°' : D.date,
  /* 开机时表走一个来回，数字不跟着走 */
  sweep: (k, S) => S.sweep > 0 ? Math.max(k, S.sweep) : k,
  /* 两条斜格：转速从左边起，过 5000 是红的；电功率的零在三分之一处，往左是在充电。h 里是 [x, y, 宽, 高, 几格, 斜多少] */
  two: {rp: (g, h, k, tx, rd) => { K2.hatch(g, h[0], h[1], h[2], h[3], h[4], h[5], 0, Math.min(k, 5 / 6), tx); if (k > 5 / 6) K2.hatch(g, h[0], h[1], h[2], h[3], h[4], h[5], 5 / 6, k, rd); }, el: (g, h, k, tx, ok) => { const z = 1 / 3, e = z + (k < 0 ? k * z : k * (1 - z)); if (Math.abs(k) > .01) K2.hatch(g, h[0], h[1], h[2], h[3], h[4], h[5], Math.min(z, e) - .002, Math.max(z, e), k < 0 ? ok : tx); }},
  /* 一格里分几栏，上面名字下面数，变得很慢。停着时是用了多少电，开着时是这次走了多远 */
  cols(x, y, w, h, c, o) { return {box: [x, y, w, h], key: D => P2.trip(D).join(), draw(g, D) { const l = P2.trip(D), n = l.length, s = w / n; l.forEach((q, i) => { const m = x + s * (i + .5); P2.t(g, q[0], m, y + 10, 17, c.dm); P2.rich(g, (q[1] + ' ' + q[2]).trim(), m, y + h - 13, 25, c.tx, Object.assign({num: {f: F.tech}, small: 17, max: s - 10}, o)); if (i) { g.fillStyle = P2.rgba(c.ac, .4); g.fillRect(x + s * i - .7, y + 8, 1.4, h - 16); } }); }}; },
  /* 左上一格：停着时是电池的电压和电流，开着时是平均车速。x0 到 x1 一行，变得勤，单独一小块 */
  side: (x0, x1, y, size, c, dm, o) => ({box: [x0 - 4, y - 18, x1 - x0 + 10, 36], key: D => K2.batt(D).join(), draw(g, D) { const q = K2.batt(D); P2.t(g, q[0], x0, y, size, dm, {a: 'l'}); P2.rich(g, q.slice(1).join(' '), x1, y, 25, c.tx, Object.assign({a: 'r', num: {f: F.tech}, zh: {f: F.tech}, small: 19}, o)); }}),
  eng: D => D.engOn ? '发动机在转' : D.engOn === false ? '电驱动' : '--',
  batt: D => D.pw.id === 'use' ? ['电池', P2.n(D.volt), 'V', P2.n(D.amp), 'A'] : ['平均车速', P2.n(D.tripV), 'km/h'],
  /* 最下面一排：电、油、挡位、总里程。f 是字体 */
  foot(g, D, c, f) {
    const o = {f, a: 'l', line: ['rgba(0,0,0,.55)', 4]}, one = (x, ic, v, km, col) => { const hot = v != null && v <= 10; P2.icon(g, ic, x, 612, 27, hot ? c.rd : c.tx, {lw: 2}); const w = P2.t(g, P2.n(v) + '%', x + 22, 612, 23, hot ? c.rd : col, o); P2.t(g, P2.n(km) + ' km', x + 32 + w, 612, 21, c.tx, Object.assign({}, o, {max: 104})); P2.rr(g, x + 22, 629, 168, 5, 2.5); g.fillStyle = 'rgba(255,255,255,.22)'; g.fill(); if (v > 0) { P2.rr(g, x + 22, 629, Math.max(5, 168 * Math.min(1, v / 100)), 5, 2.5); g.fillStyle = hot ? c.rd : col; g.fill(); } };
    g.globalAlpha = D.live ? 1 : .6; one(286, 'batt', D.soc, D.ev, c.ok); one(508, 'fuel', D.fuel, D.dte, c.fu); g.globalAlpha = 1;
    ['P', 'R', 'N', 'D'].forEach((q, i) => { const on = D.gear === q || q === 'D' && D.gear === 'M', x = 1194 + i * 50; P2.t(g, on && D.gear === 'M' ? 'M' : q, x, on ? 611 : 614, on ? 46 : 27, on ? q === 'R' ? c.rd : c.tx : 'rgba(255,255,255,.55)', {f, line: ['rgba(0,0,0,.55)', on ? 5 : 3]}); if (on && D.gearN) P2.t(g, D.gearN, x + 27, 622, 24, c.ac, {f: F.tech, line: ['rgba(0,0,0,.6)', 3]}); });
    P2.t(g, '总里程', 1412, 614, 21, c.tx, {a: 'l', line: ['rgba(0,0,0,.55)', 4]}); P2.t(g, P2.n(D.odo) + ' km', 1650, 614, 24, c.tx, {f, a: 'r', max: 166, line: ['rgba(0,0,0,.55)', 4]});
  },
  /* 上面中间：时间、温度，有导航时中间是转向。x0、x1 是时间和温度的位置 */
  head(g, D, S, c, f, x0, x1, xn) {
    const o = {f, line: ['rgba(0,0,0,.55)', 4]}; if (S.mapped) return; P2.t(g, D.clock, x0, 170, 31, c.tx, o); if (x1) P2.t(g, K2.air(D), x1, 170, 25, c.tx, {line: ['rgba(0,0,0,.55)', 4], max: 150});
    const n = S.nav(); if (n) { const x = xn || 960; P2.pill(g, x, 172, 268, 62, c.bg, P2.rgba(c.ac, .75), 2, 12); P2.arrow(g, n.icon, x - 100, 172, 44, c.ac); P2.t(g, P2.far(n), x - 66, n.road ? 159 : 172, 28, c.tx, {f: F.tech, a: 'l'}); if (n.road) P2.t(g, n.road, x - 66, 187, 20, c.tx, {a: 'l', max: 184}); }
  },
  warn(g, D, S, c, x, y) { if (!D.warn.length) return; const t = D.warn.slice(0, 3).join('   '), w = Math.min(560, P2.w(g, t, 23) + 86); P2.pill(g, x, y, w, 42, 'rgba(150,16,8,.86)', '#ffb0a4', 1.5, 8); P2.icon(g, 'warn', x - w / 2 + 28, y - 1, 24, '#fff'); P2.t(g, t, x + 14, y + 1, 23, '#fff', {max: w - 70}); },
  /* 越野时：坡度、侧倾、桥锁。车没报过桥锁就写海拔 */
  trail(g, D, S, c, x, y) { if (S.mapped || !(D.off || D.four === '4L')) return; P2.pill(g, x, y, 470, 44, c.bg, P2.rgba(c.ac, .5), 1.5, 10); P2.t(g, '坡度 ' + (D.pitch == null ? '--' : Math.round(D.pitchF) + '°'), x - 172, y + 1, 21, c.tx, {max: 100}); P2.t(g, '侧倾 ' + (D.roll == null ? '--' : Math.round(D.rollF) + '°'), x - 64, y + 1, 21, c.tx, {max: 100}); if (!D.locks.length) P2.t(g, '海拔 ' + P2.n(D.alt) + ' m', x + 124, y + 1, 21, c.tx, {max: 180}); D.locks.forEach((k, i) => { const X = x + (D.locks.length > 1 ? 66 + i * 112 : 124); P2.pill(g, X, y, 104, 30, k[1] ? P2.rgba(c.ac, .32) : 'rgba(255,255,255,.08)', k[1] ? c.ac : 'rgba(255,255,255,.3)', 1.5, 6); P2.t(g, k[0].replace('锁', k[1] ? '已锁' : '未锁'), X, y + 1, 19, k[1] ? c.tx : c.dm); }); }
};

/* ---------------------------------------------------------------- 机甲框 */
SKINS.armor = {
  name: '机甲框', note: 598, need: ['rpm', 'tilt'], window: {x: 622, y: 132, w: 676, h: 440}, pal: {tx: '#f3fbff', dm: '#a9cbdc', ac: '#7fe9ff', a2: '#ffab2e', ok: '#5cf0b0', fu: '#5cc8ff', rd: '#ff5442', bg: 'rgba(5,14,24,.78)'},
  L: [206, 262, 398, 206], R: [1316, 262, 398, 206], H: [[1340, 361, 348, 12, 46, 4], [1340, 436, 348, 12, 46, 4]],
  box(g, c, x, y, w, h, k) { K2.cut(g, x, y, w, h, k, k * .5, k, k * .5); g.fillStyle = P2.lg(g, x, y, x, y + h, ['rgba(4,12,22,.86)', 'rgba(9,26,42,.72)']); g.fill(); g.lineWidth = 2; g.strokeStyle = P2.rgba(c.ac, .55); g.stroke(); g.beginPath(); g.moveTo(x, y + k + 16); g.lineTo(x, y + k); g.lineTo(x + k, y); g.lineTo(x + k + 40, y); g.lineWidth = 4; g.strokeStyle = c.tx; g.stroke(); },
  base(g, D, S, c) {
    const A = this; g.fillStyle = P2.lg(g, 0, 0, 0, 200, ['rgba(2,8,16,.72)', 'rgba(2,8,16,.28)', 'rgba(2,8,16,0)']); g.fillRect(0, 0, 1920, 200); g.fillStyle = P2.lg(g, 0, 545, 0, 720, ['rgba(2,8,16,0)', 'rgba(2,8,16,.74)', 'rgba(2,8,16,.92)']); g.fillRect(0, 545, 1920, 175);
    for (const [x, y, w] of [[256, 152, 304], [226, 203, 334], [1360, 152, 304], [1360, 203, 334]]) A.box(g, c, x, y, w, 43, 11); for (const x of [252, 1316]) { K2.cut(g, x, 476, 352, 42, 0, 0, 12, 12); g.fillStyle = 'rgba(4,12,22,.82)'; g.fill(); g.lineWidth = 1.5; g.strokeStyle = P2.rgba(c.ac, .4); g.stroke(); g.fillStyle = P2.rgba(c.ac, .35); g.fillRect(x + 175, 485, 1.5, 24); }
    for (const [b, a, e] of [[A.L, '车速', 'SPEED'], [A.R, '动力', 'POWER']]) { const [x, y, w, h] = b; A.box(g, c, x, y, w, h, 20); P2.t(g, a, x + 34, y + 26, 25, c.tx, {a: 'l'}); P2.t(g, e, x + w - 74, y + 27, 22, c.ok, K2.tech({a: 'r', ls: 1})); K2.slash(g, x + w - 62, y + 13, 7, 22, c.a2, 4); g.fillStyle = P2.rgba(c.ac, .35); g.fillRect(x + 22, y + 46, w - 44, 1.5); if (b === A.L || !D.split) K2.hatch(g, x + 24, y + 162, w - 50, 20, 46, 6, 0, 1, 'rgba(150,190,210,.26)'); }
    P2.t(g, 'km/h', A.L[0] + 338, A.L[1] + 116, 30, c.ok, K2.tech()); [0, 60, 120, 180, 240].forEach((v, i) => P2.t(g, v, A.L[0] + 27 + 344 * i / 4, A.L[1] + 194, 17, i > 2 ? c.a2 : c.tx, K2.tech())); 
    /* 混动时上下两行：转速、电功率 */
    if (D.split) { A.H.forEach((h, s) => { K2.hatch(g, h[0], h[1], h[2], h[3], h[4], h[5], 0, 1, 'rgba(150,190,210,.26)'); D[s ? 'el' : 'rp'].marks.forEach((v, i) => P2.t(g, v, h[0] + 3 + 344 * i / 6, h[1] + 22, 17, s ? i < 2 ? c.ok : c.tx : i > 4 ? c.rd : c.tx, K2.tech())); P2.t(g, s ? 'kW' : 'rpm', 1642, h[1] - 18, 25, c.ok, K2.tech({a: 'l'})); }); P2.t(g, '转速', 1344, 340, 22, c.tx, {a: 'l'}); g.fillStyle = P2.rgba(c.ac, .22); g.fillRect(1338, 393, 352, 1.5); }
    else D.pw.marks.forEach((v, i) => P2.t(g, v, A.R[0] + 27 + 344 * i / 7, A.R[1] + 194, 17, D.pw.id !== 'rpm' && i < 2 ? c.ok : i > 5 ? c.a2 : c.tx, K2.tech()));
    if (!S.mapped) for (const x of [674, 1120]) { A.box(g, c, x, 149, 132, 42, 10); A.box(g, c, x, 198, 132, 42, 10); } A.box(g, c, 772, 588, 376, 50, 12);
    P2.t(g, '驾驶模式', 252, 226, 21, c.tx, {a: 'l'}); P2.t(g, '混动', 1384, 226, 21, c.tx, {a: 'l'}); [['左前', 274], ['左后', 448], ['右前', 1338], ['右后', 1512]].forEach(q => P2.t(g, q[0], q[1], 498, 20, c.dm, {a: 'l'}));
  },
  slow(g, D, S, c) {
    const v = K2.tech({a: 'r'}); P2.t(g, (D.mode || '--') + ' · ' + (D.four || '--'), 536, 226, 23, c.ac, {a: 'r', max: 180}); P2.t(g, (D.hyb || '--') + ' · ' + K2.eng(D), 1668, 226, 22, D.engOn ? c.a2 : c.ok, {a: 'r', max: 210});
    [[0, 420], [2, 594], [1, 1484], [3, 1658]].forEach(q => { const t = D.tyre[q[0]]; P2.t(g, t.p == null ? '--' : t.p.toFixed(1), q[1] - 42, 498, 26, t.bad ? c.rd : c.tx, v); P2.t(g, 'bar', q[1] - 6, 500, 16, c.ok, K2.tech({a: 'r'})); });
    if (D.temps[2]) this.box(g, c, 1120, 247, 132, 42, 10); D.temps.forEach((q, i) => P2.temps(g, [q], i ? 1186 : 740, i > 1 ? 269 : 220, 25, {col: c.tx, dm: c.tx, num: K2.tech(), small: 19, max: 112}));
    K2.head(g, D, S, c, F.orb, 740, 1186); K2.foot(g, D, c, F.orb); K2.trail(g, D, S, c, 960, 556); K2.warn(g, D, S, c, 960, D.off ? 506 : 552);
  },
  fast(c) {
    const {L, R, H} = this, z = K2.pos(0), n = k => Math.round(k * 46), val = D => D.pw.on ? D.pw.p : 0, bar = (g, b, k0, k1, col) => K2.hatch(g, b[0] + 24, b[1] + 162, 348, 20, 46, 6, k0, k1, col);
    return [
      {box: [226, 306, 366, 142], key: D => [D.kmh, D.over, n(D.spdF / 240)].join(), draw(g, D, S) { bar(g, L, 0, K2.sweep(Math.min(1, D.spdF / 240), S), D.over ? c.rd : c.tx); P2.big(g, 'arS', D.kmh, L[0] + 172, L[1] + 104, 118, D.over ? c.rd : c.tx, K2.tech({max: 220})); }},
      {box: [1336, 309, 366, 142], key: D => D.split ? '' : [P2.pw(D), n(K2.pos(val(D)))].join(), draw(g, D, S) { const p = val(D), k = K2.pos(p), q = P2.pw(D); if (S.sweep > 0) bar(g, R, 0, S.sweep, c.tx); else if (p < 0) bar(g, R, k - .005, z, c.ok); else if (p > .5) bar(g, R, z, k, p > 90 ? c.a2 : c.tx); P2.t(g, q[1], R[0] + 34, R[1] + 72, 24, q[2] ? c.ok : c.tx, {a: 'l'}); P2.num(g, q[0], R[0] + 314, R[1] + 104, 96, q[2] ? c.ok : c.tx, K2.tech({a: 'r'})); P2.t(g, D.pw.u, R[0] + 322, R[1] + 120, 28, c.ok, K2.tech({a: 'l'})); }},
      {box: [1336, 312, 366, 64], key: D => D.split ? D.rp.text + ',' + n(D.rp.k) : '', draw(g, D, S) { K2.two.rp(g, H[0], Math.max(D.rp.k, S.sweep), c.tx, c.rd); P2.num(g, D.rp.text, 1628, 340, 48, c.tx, K2.tech({a: 'r'})); }},
      {box: [1336, 394, 366, 56], key: D => D.split ? P2.el(D) + ',' + Math.round(D.el.k * 31) : '', draw(g, D, S) { const q = P2.el(D); K2.two.el(g, H[1], S.sweep > 0 ? 1.5 * S.sweep - .5 : D.el.k, c.a2, c.ok); P2.t(g, q[1], 1344, 417, 22, q[2] ? c.ok : c.tx, {a: 'l'}); P2.num(g, q[0], 1628, 416, 48, q[2] ? c.ok : c.tx, K2.tech({a: 'r'})); }},
      {box: [1378, 155, 280, 38], key: D => (P2.facts(D)[0] || []).join(), draw(g, D) { const f = P2.facts(D)[0]; P2.t(g, f[0], 1384, 175, 21, c.tx, {a: 'l'}); P2.rich(g, (f[1] + ' ' + f[2]).trim(), 1644, 175, 30, c.tx, {a: 'r', num: K2.tech(), zh: K2.tech(), small: 21}); }},
      K2.side(280, 536, 175, 21, c, c.tx), K2.cols(790, 590, 340, 46, c)
    ];
  }
};

/* ---------------------------------------------------------------- 红圈表 */
SKINS.ring = {
  name: '红圈表', note: 598, need: ['rpm', 'tilt'], window: {x: 612, y: 132, w: 696, h: 440}, pal: {tx: '#ffffff', dm: 'rgba(255,255,255,.72)', ac: '#ff3b5c', a2: '#ff8a9c', ok: '#35e0a0', fu: '#58c4ff', rd: '#ff3a3a', bg: 'rgba(14,8,16,.80)'},
  C: [[383, 392], [1531, 392]], A0: -135, A1: 135, Z: K => K.split ? [[P2.elA(0), 135, '53,224,160']] : K.pw.id === 'rpm' ? [] : [[-135, P2.pwA(0), '53,224,160']],
  tag(g, c, x, y) { P2.poly(g, [[x + 13, y], [x + 138, y], [x + 125, y + 31], [x, y + 31]]); g.fillStyle = 'rgba(14,8,16,.82)'; g.fill(); g.fillStyle = c.ac; g.fillRect(x + 13, y - 1, 44, 2); },
  base(g, D, S, c) {
    const A = this; g.fillStyle = P2.lg(g, 0, 0, 0, 200, ['rgba(8,2,8,.74)', 'rgba(8,2,8,.30)', 'rgba(8,2,8,0)']); g.fillRect(0, 0, 1920, 200); g.fillStyle = P2.lg(g, 0, 555, 0, 720, ['rgba(8,2,8,0)', 'rgba(8,2,8,.78)', 'rgba(8,2,8,.94)']); g.fillRect(0, 555, 1920, 165);
    /* 两块斜的小牌子，时间和车外温度下面再各一条，写水温、变速箱 */
    for (const x of [672, 1118]) A.tag(g, c, x, 194);
    for (const x of [262, 1344]) { P2.poly(g, [[x + 22, 150], [x + 318, 150], [x + 296, 216], [x, 216]]); g.fillStyle = P2.lg(g, x, 0, x + 318, 0, ['rgba(12,6,14,.88)', 'rgba(38,10,24,.72)']); g.fill(); K2.slash(g, x + 2, 153, 9, 26, c.ac); g.fillStyle = c.ac; g.fillRect(x + 50, 183, 252, 2); }
    A.C.forEach((q, s) => { const [x, y] = q; g.beginPath(); g.arc(x, y, 168, 0, TAU); g.fillStyle = P2.rg(g, x, y - 20, 20, 170, ['rgba(26,12,22,.90)', 'rgba(12,6,14,.88)']); g.fill(); g.lineWidth = 3.5; g.strokeStyle = 'rgba(255,255,255,.92)'; g.stroke();
      for (const [a, e, n, k] of !s ? [[A.A0, A.A1, 48, 6]] : D.split ? [[A.A0, P2.rpA(1), 30, 5], [A.A1, P2.elA(1), 30, 5]] : [[A.A0, A.A1, 35, 5]]) { P2.arc(g, x, y, 156, a, e, 12, 'rgba(255,59,92,.24)'); P2.ticks(g, x, y, 138, 148, a, e, n, 1.6, 'rgba(255,255,255,.7)', k); P2.ticks(g, x, y, 132, 148, a, e, n / k, 3, '#fff'); }
      if (s) { A.Z(D).forEach(z => P2.arc(g, x, y, 156, z[0], z[1], 12, 'rgba(' + z[2] + ',.34)')); P2.marks(g, D, x, y, 112, 20, [c.tx, c.ok, c.ac], K2.tech()); if (D.split) { P2.t(g, '转速 rpm', x - 49, y + 14, 17, c.tx); g.fillStyle = 'rgba(255,255,255,.4)'; g.fillRect(x - 1, y - 38, 1.5, 62); } }
      else { P2.nums(g, x, y, 112, A.A0, A.A1, [0, 30, 60, 90, 120, 150, 180, 210, 240], 20, i => i > 5 ? c.ac : c.tx, K2.tech()); }
      if (!s) { P2.t(g, '车速', x, y - 56, 20, c.tx); P2.t(g, 'km/h', x, y + 56, 22, c.tx, K2.tech()); } K2.slash(g, x - 27, y + 80, 10, 15, c.ac); P2.t(g, s ? 'POWER' : 'SPEED', x, y + 112, 17, c.tx, K2.tech({ls: 1})); });
    P2.poly(g, [[790, 588], [1140, 588], [1124, 638], [774, 638]]); g.fillStyle = 'rgba(14,8,16,.86)'; g.fill(); g.fillStyle = c.ac; g.fillRect(790, 587, 120, 3);
  },
  slow(g, D, S, c) {
    const L = {a: 'l'}, v = {a: 'r', f: F.tech}; P2.t(g, '驾驶模式', 324, 167, 20, c.dm, L); P2.t(g, (D.mode || '--') + ' · ' + (D.four || '--'), 552, 167, 22, c.tx, {a: 'r', max: 140});
    P2.t(g, '本次行程', 1406, 167, 20, c.dm, L); P2.t(g, P2.n(D.trip, 1) + ' km', 1634, 167, 23, c.tx, v); P2.t(g, '混动', 1388, 201, 20, c.dm, L); P2.t(g, (D.hyb || '--') + ' · ' + K2.eng(D), 1630, 201, 20, D.engOn ? c.a2 : c.ok, {a: 'r', max: 180});
    if (D.temps[2]) this.tag(g, c, 656, 229); D.temps.forEach((q, i) => P2.temps(g, [q], [741, 1187, 725][i], i > 1 ? 246 : 211, 23, {col: c.tx, dm: c.dm, num: K2.tech(), small: 18, max: 108}));
    K2.head(g, D, S, c, F.orb, 740, 1186); K2.foot(g, D, c, F.orb); const off = D.off || D.four === '4L', y = off ? 496 : 544; if (!S.mapped) { P2.poly(g, [[790, y], [1140, y], [1128, y + 36], [778, y + 36]]); g.fillStyle = 'rgba(14,8,16,.80)'; g.fill(); ['左前', '右前', '左后', '右后'].forEach((n, i) => { const t = D.tyre[i], x = 800 + i * 84; P2.t(g, n, x, y + 19, 17, c.dm, {a: 'l'}); P2.t(g, t.p == null ? '--' : t.p.toFixed(1), x + 40, y + 19, 21, t.bad ? c.rd : c.tx, {a: 'l', f: F.tech}); }); } K2.trail(g, D, S, c, 960, 556); K2.warn(g, D, S, c, 960, off ? 462 : 512);
  },
  fast(c) {
    const {C, A0} = this, [X, Y] = C[1], dg = x => A0 + 270 * x, pin = (g, q, a) => P2.needle(g, 'rgN', q[0], q[1], a, 166, 40, c.ac, x => { x.shadowColor = '#ff3b5c'; x.shadowBlur = 10; x.fillStyle = '#fff'; P2.poly(x, [[0, -128], [-9, -164], [9, -164]]); x.fill(); });
    return [
      {box: [203, 212, 360, 360], key: D => [D.kmh, D.over, P2.step(dg(Math.min(1, D.spdF / 240)), .25)].join(), draw(g, D, S) { const k = K2.sweep(Math.min(1, D.spdF / 240), S), [x, y] = C[0]; if (k > .003) P2.arc(g, x, y, 156, A0, dg(k), 12, D.over ? '#ffd0c8' : c.ac); pin(g, C[0], dg(k)); P2.big(g, 'rgS', D.kmh, x, y + 4, 88, D.over ? '#ff8a7a' : c.tx, K2.tech({max: 170})); }},
      K2.side(306, 548, 201, 20, c, c.dm), K2.cols(794, 590, 330, 46, c)
    ].concat(P2.dial({x: X, y: Y, r: 176, lit: (g, a, b, q) => P2.arc(g, X, Y, 156, a, b, 12, q.neg ? c.ok : q.hot && q.id === 'rp' ? '#ffd0c8' : c.ac), pin: (g, a) => pin(g, C[1], a),
      one(g, D, q) { P2.t(g, q[1], X, Y - 50, 21, q[2] ? c.ok : c.tx); P2.rich(g, q[0] + ' ' + D.pw.u, X, Y - 2, 68, q[2] ? c.ok : c.tx, {num: K2.tech(), zh: K2.tech(), small: 28, max: 176}); },
      rp(g, D) { P2.num(g, D.rp.text, X - 49, Y - 16, 40, c.tx, K2.tech()); }, el(g, D, q) { P2.num(g, q[0], X + 47, Y - 16, 40, q[2] ? c.ok : c.tx, K2.tech({tab: 2})); P2.t(g, q[1] + ' kW', X + 47, Y + 14, 17, q[2] ? c.ok : c.tx); },
      more: [[X - 84, Y + 34, 168, 36], (g, f) => P2.rich(g, f.join(' '), X, Y + 52, 29, c.tx, {num: K2.tech(), small: 19, max: 160, tab: '-88'})]
    }));
  }
};

/* ---------------------------------------------------------------- 大弧表 */
SKINS.arc = {
  name: '大弧表', need: ['rpm', 'tilt'], window: {x: 1024, y: 150, w: 646, h: 420}, pal: {tx: '#f4fbff', dm: '#9db4d8', ac: '#25d8ff', a2: '#ff4f9a', a3: '#e8f03c', ok: '#5dff9a', fu: '#ffd84a', rd: '#ff4a5e', bg: 'rgba(6,8,26,.82)', tag: '#8dff3a'},
  N: 96, B: [266, 602], P: [[222, 524], [238, 346], [470, 296], [1000, 274]], pts: null,
  /* 弧上第 t 处的点和朝外的方向 */
  on(t) { const P = this.P, u = 1 - t, b = [u * u * u, 3 * u * u * t, 3 * u * t * t, t * t * t], d = [-3 * u * u, 3 * u * u - 6 * u * t, 6 * u * t - 3 * t * t, 3 * t * t]; let x = 0, y = 0, a = 0, e = 0; for (let i = 0; i < 4; i++) { x += b[i] * P[i][0]; y += b[i] * P[i][1]; a += d[i] * P[i][0]; e += d[i] * P[i][1]; } const l = Math.sqrt(a * a + e * e); return [x, y, e / l, -a / l]; },
  /* 按弧长等分，格子才一样宽 */
  walk() { if (this.pts) return this.pts; const M = 400, s = [0], q = []; let o = this.on(0); for (let i = 1; i <= M; i++) { const n = this.on(i / M); s.push(s[i - 1] + Math.sqrt((n[0] - o[0]) * (n[0] - o[0]) + (n[1] - o[1]) * (n[1] - o[1]))); o = n; } const cut = k => { const w = k * s[M]; let i = 1; while (i < M && s[i] < w) i++; return this.on((i - 1 + (w - s[i - 1]) / (s[i] - s[i - 1] || 1)) / M); }; for (let i = 0; i <= this.N * 2; i++) q.push(cut(i / this.N / 2)); return this.pts = q; },
  spot(k) { const q = this.walk(), i = Math.max(0, Math.min(this.N * 2, Math.round(k * this.N * 2))); return q[i]; },
  band(g, k0, k1, w0, w1, col) { const q = this.walk(); let any = false; g.beginPath(); for (let i = 0; i < this.N; i++) { const m = (i + .5) / this.N; if (m < k0 || m > k1) continue; const a = q[i * 2], b = q[i * 2 + 1]; g.moveTo(a[0] + a[2] * w0, a[1] + a[3] * w0); g.lineTo(a[0] + a[2] * w1, a[1] + a[3] * w1); g.lineTo(b[0] + b[2] * w1, b[1] + b[3] * w1); g.lineTo(b[0] + b[2] * w0, b[1] + b[3] * w0); g.closePath(); any = true; } if (any) { g.fillStyle = col; g.fill(); } },
  base(g, D, S, c) {
    const A = this; g.fillStyle = P2.lg(g, 0, 0, 1240, 0, ['rgba(5,6,24,.90)', [.45, 'rgba(5,6,24,.72)'], [.78, 'rgba(5,6,24,.34)'], 'rgba(5,6,24,0)']); g.fillRect(0, 0, 1240, 720); g.fillStyle = P2.lg(g, 0, 0, 0, 190, ['rgba(4,4,18,.78)', 'rgba(4,4,18,.26)', 'rgba(4,4,18,0)']); g.fillRect(0, 0, 1920, 190); g.fillStyle = P2.lg(g, 0, 550, 0, 720, ['rgba(4,4,18,0)', 'rgba(4,4,18,.76)', 'rgba(4,4,18,.94)']); g.fillRect(0, 550, 1920, 170);
    const E = D.split, M = E ? D.el.marks : D.pw.marks, z = A.zero(D), h = E ? 5 / 6 : K2.pos(90); A.band(g, 0, z, -22, 16, 'rgba(60,140,255,.42)'); A.band(g, z, h, -22, 16, 'rgba(90,150,230,.28)'); A.band(g, h, 1, -22, 16, 'rgba(255,79,154,.36)'); const q = A.walk(); g.beginPath(); q.forEach((a, i) => { const x = a[0] + a[2] * 21, y = a[1] + a[3] * 21; i ? g.lineTo(x, y) : g.moveTo(x, y); }); g.lineWidth = 3; g.strokeStyle = P2.lg(g, 222, 0, 1000, 0, [c.ac, '#8fd8ff', c.a2]); g.stroke();
    M.forEach((v, i) => { const a = A.spot(i / (M.length - 1)), x = a[0] + a[2] * 46, y = a[1] + a[3] * 46; P2.t(g, v, x, y, 28, D.pw.id !== 'rpm' && i < 2 ? c.ac : i > 5 ? c.a2 : c.tx, K2.tech({italic: 1})); });
    P2.poly(g, [[284, 150], [664, 150], [646, 188], [262, 188]]); g.fillStyle = P2.lg(g, 262, 0, 664, 0, [c.tag, [.8, '#c8ff3a'], '#ff4fa8']); g.fill(); g.fillStyle = 'rgba(5,6,24,.9)'; for (const x of [618, 632]) { P2.poly(g, [[x + 16, 150], [x + 20, 150], [x + 2, 188], [x - 2, 188]]); g.fill(); }
    for (const [x, k] of [[A.B[0], c.a2], [A.B[1], c.ac]]) { P2.poly(g, [[x + 14, 500], [x + 312, 500], [x + 298, 566], [x, 566]]); g.fillStyle = 'rgba(8,12,38,.78)'; g.fill(); g.fillStyle = k; g.fillRect(x + 14, 499, 96, 3); if (D.pw.id !== 'use') K2.hatch(g, x + 16, 553, 278, 7, 48, 2, 0, 1, 'rgba(150,180,255,.24)'); }
    P2.t(g, 'km/h', 690, 446, 38, c.ac, K2.tech({italic: 1, a: 'l'})); P2.poly(g, [[704, 330], [962, 330], [946, 374], [688, 374]]); g.fillStyle = 'rgba(8,12,38,.78)'; g.fill(); g.lineWidth = 2; g.strokeStyle = P2.rgba(c.ac, .7); g.stroke(); P2.icon(g, 'bolt', 722, 352, 25, c.ac);
  },
  slow(g, D, S, c) {
    P2.t(g, [D.mode || '--', D.four || '--', D.hyb || '--', K2.air(D)].join(' / '), 296, 170, 24, '#0b1410', {a: 'l', italic: 1, max: 316});
    /* 功率牌下面一条：水温、变速箱 */
    const o = {a: 'l', dm: c.dm, num: K2.tech({italic: 1}), small: 19}, tw = P2.temps(g, D.temps, 0, 0, 25, o) + 30; P2.poly(g, [[704, 384], [704 + tw, 384], [692 + tw, 418], [692, 418]]); g.fillStyle = 'rgba(8,12,38,.78)'; g.fill(); g.lineWidth = 1.5; g.strokeStyle = P2.rgba(c.ac, .35); g.stroke(); P2.temps(g, D.temps, 712, 402, 25, Object.assign({col: c.tx}, o));
    K2.head(g, D, S, c, F.orb, 738, 0, 962); K2.foot(g, D, c, F.orb); if (!S.mapped) { P2.pill(g, 1160, 536, 252, 62, 'rgba(6,8,26,.70)', P2.rgba(c.ac, .35), 1.5, 10); const w = K2.tech({a: 'r'}); [[0, 1146, 522], [1, 1268, 522], [2, 1146, 550], [3, 1268, 550]].forEach(q => { const t = D.tyre[q[0]]; P2.t(g, ['左前', '右前', '左后', '右后'][q[0]], q[1] - 92, q[2], 19, c.dm, {a: 'l'}); P2.t(g, t.p == null ? '--' : t.p.toFixed(1), q[1], q[2], 22, t.bad ? c.rd : c.tx, w); }); }
    K2.trail(g, D, S, c, 1240, 478); K2.warn(g, D, S, c, 1330, D.off ? 426 : 478);
  },
  /* 弧上零在哪，现在指到哪。混动时弧是电功率 */
  zero: D => D.split ? 1 / 3 : K2.pos(0), at: D => { const k = D.el.k; return D.split ? (k < 0 ? 1 + k : 1 + 2 * k) / 3 : K2.pos(D.pw.on ? D.pw.p : 0); },
  /* 下面两个格子：开着时左边转速、右边能量输出，底下是斜格；停着时写电用到哪去了，两行 */
  pair(D) {
    const rp = [D.rp.name, D.rp.text, 'rpm', D.rp.k, D.rp.k > 5 / 6], f = P2.facts(D), ot = ['能量输出', D.ot.text, '%', Math.abs(D.ot.k), false, D.ot.k < -.01], el = P2.el(D), e = [el[1], el[0], 'kW', Math.abs(D.el.k), false, el[2]];
    if (D.pw.id !== 'use') return [D.pw.id === 'rpm' ? e : rp, D.pw.id === 'output' && !D.split ? e : ot]; const U = D.us, run = D.rp.on && D.engOn;
    return U.kind === 'charge' ? [[...f[0], [f[1]]], [...f[2], []]] : [['空调', U.ac, 'kW', [run ? rp.slice(0, 3) : ['低压电器', U.low, 'kW']]], ['这次停车', U.sum, 'kWh', f.filter(q => q[0] === '停了' || q[0] === '还能用')]];
  },
  fast(c) {
    const A = this, at = A.at, cell = s => ({box: [A.B[s] + 4, 504, 306, 60], key: D => { const q = A.pair(D)[s]; return q.slice(0, 3) + '|' + (typeof q[3] === 'number' ? Math.round(q[3] * 48) : q[3].join()); }, draw(g, D, S) {
      const q = A.pair(D)[s], x = A.B[s], rest = typeof q[3] !== 'number', n = K2.tech({italic: 1}), put = (l, y, z, col) => { P2.t(g, l[0], x + 28, y, z, c.tx, {a: 'l'}); P2.rich(g, (l[1] + ' ' + l[2]).trim(), x + 290, y + 1, z + 12, col, {a: 'r', num: n, zh: K2.tech(), small: 20}); };
      put(q, rest ? 521 : 526, 21, q[5] ? c.ok : c.tx); if (rest) { const l = q[3].filter(v => v[1] !== ''); if (l.length > 1) P2.rich(g, l.map(v => v.join(' ')).join(' '), x + 290, 549, 23, c.tx, {a: 'r', num: n, small: 18, max: 264}); else if (l.length) P2.rich(g, l[0].join(' '), x + 290, 549, 23, c.tx, {a: 'r', num: n, small: 18}); return; }
      const k = K2.sweep(q[3], S); if (k > .01) K2.hatch(g, x + 16, 553, 278, 7, 48, 2, 0, k, q[5] ? c.ok : q[4] ? c.rd : s ? c.ac : c.a2); }});
    return [
      {box: [186, 240, 824, 300], key: D => '' + Math.round(at(D) * this.N * 2), draw(g, D, S) { const k = S.sweep > 0 ? S.sweep : at(D), z = A.zero(D), h = D.split ? 5 / 6 : K2.pos(90); if (k < z - .004) A.band(g, k, z, -22, 16, c.ok); else if (k > z + .004) { A.band(g, z, Math.min(k, h), -22, 16, c.a3); if (k > h) A.band(g, h, k, -22, 16, c.a2); } const a = A.spot(k); g.beginPath(); g.moveTo(a[0] - a[2] * 28, a[1] - a[3] * 28); g.lineTo(a[0] + a[2] * 24, a[1] + a[3] * 24); g.lineWidth = 5; g.strokeStyle = '#fff'; g.stroke(); }},
      {box: [350, 318, 360, 180], key: D => D.kmh + D.over, draw(g, D) { P2.big(g, 'acS', D.kmh, 530, 408, 196, D.over ? c.rd : c.tx, K2.tech({max: 330, italic: 1})); }},
      {box: [736, 332, 208, 40], key: D => '' + (D.split ? P2.el(D) : P2.pw(D)), draw(g, D) { const q = D.split ? P2.el(D) : P2.pw(D), t = q[2] ? c.ok : c.tx; P2.t(g, q[1], 740, 353, 21, t, {a: 'l'}); P2.rich(g, q[0] + ' ' + (D.split ? 'kW' : D.pw.u), 936, 353, 36, t, {a: 'r', num: K2.tech({italic: 1}), zh: K2.tech(), dm: c.ac, small: 21}); }},
      cell(0), cell(1)
    ];
  }
};
/* 主题里用：把一套表和颜色拼成主题要的几个函数 */
const skinned = (id, col) => { const k = SKINS[id], c = Object.assign({}, k.pal, col || {}); return {window: k.window, need: k.need, note: k.note, base: (g, D, S) => k.base(g, D, S, c), slow: (g, D, S) => k.slow(g, D, S, c), fast: k.fast(c)}; };
