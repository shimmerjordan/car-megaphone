/* 充电画面：停着插上枪，仪表换成它，拔了、要走了再换回主题。什么时候换，看 live.js 的 charging。
   三种样子，主题挑一种，颜色和字体用主题自己的（下面的 LOOK）：pool 一罐电，液面就是电量；beam 一根光柱，亮到电量那么高；bay 一排电池，一格一格亮。
   写法和主题一样（base 不动的底子，slow 慢变的字，fast 常变的数），多一样 flow：垫在画面底下的几张小图，画面给它们留了洞。
   会动的只有这几张，画好以后不再动笔，每一步只挪个地方；电没在走，它们就停住。 */
'use strict';
const Charge = (function () {
  const LOOK = {
    offroad: {s: 'bay', pic: 'scene.webp', dim: .5, bg: ['#17191a', '#2a2723', '#0b0b0b'], ac: '#ffb347', a2: '#c4571a', tx: '#fff6ea', dm: '#c2b6a4', ln: '#8f8371', mt: ['#8d8a84', '#4b4a47', '#1b1b1a'], f: 'cond'},
    titan: {s: 'bay', pic: 'wall.webp', dim: .42, bg: ['#0a1626', '#1d3a56', '#060c16'], ac: '#5fe6ff', a2: '#1566c8', tx: '#eefaff', dm: '#a6c4d6', ln: '#5c93b8', mt: ['#cfe2f0', '#6d8ba6', '#223648'], f: 'tech'},
    race: {s: 'bay', pic: 'scene.webp', dim: .42, bg: ['#111214', '#23262b', '#08090a'], ac: '#3fe38c', a2: '#0d7f4c', tx: '#ffffff', dm: '#aab2bb', ln: '#6d757f', mt: ['#9aa1aa', '#3b4047', '#15171a'], f: 'tech', hot: '#ff3a2a'},
    grim: {s: 'bay', pic: 'wall.webp', dim: .46, bg: ['#180c05', '#3a1d0b', '#0a0502'], ac: '#ffbf5a', a2: '#b3401a', tx: '#ffe9bd', dm: '#cfa873', ln: '#a3743a', mt: ['#e6b25a', '#8a5a1e', '#3a210a'], f: 'rom', z: 'song'},
    block: {s: 'bay', pic: 'wall.webp', dim: .5, bg: ['#1a130b', '#3b2a18', '#0e0a06'], ac: '#86ea4e', a2: '#2e8a22', tx: '#ffffff', dm: '#c9bda8', ln: '#7c6444', mt: ['#8b8b8b', '#5d5d5d', '#2b2b2b'], f: 'tech', hard: 1},
    suit: {s: 'beam', pic: 'wall.webp', dim: .58, bg: ['#081418', '#123038', '#04090b'], ac: '#62f5d2', a2: '#0f8f86', tx: '#eafff9', dm: '#9ac6bf', ln: '#4f968d', f: 'hex'},
    rouge: {s: 'beam', pic: 'wall.webp', dim: .45, bg: ['#14070d', '#3a1020', '#080306'], ac: '#ff6a86', a2: '#b0123a', tx: '#fff2f4', dm: '#d0a3ad', ln: '#93475a', f: 'tech'},
    rider: {s: 'beam', pic: 'wall.webp', dim: .52, bg: ['#070b22', '#1b1c50', '#05060f'], ac: '#43dcff', a2: '#7a35e0', tx: '#f2f6ff', dm: '#a7b2e0', ln: '#5a63b0', f: 'tech', it: 1},
    coast: {s: 'pool', pic: 'wall.webp', dim: .45, bg: ['#2a1c40', '#7a4264', '#1b1024'], ac: '#ffb27a', a2: '#d2477a', tx: '#fff5ee', dm: '#e6bfc2', ln: '#b9788f', f: 'out'},
    jade: {s: 'pool', pic: 'scene.webp', dim: .4, bg: ['#071513', '#12332c', '#030807'], ac: '#63e0ac', a2: '#0c6a52', tx: '#fff3d0', dm: '#cdbd8c', ln: '#b98f3e', f: 'rom', z: 'song'},
    photo: {s: 'pool', pic: 'scene.webp', dim: .5, bg: ['#10161d', '#26333f', '#080b0f'], ac: '#7cd2ff', a2: '#1f6fc4', tx: '#ffffff', dm: '#b4c2ce', ln: '#6f8496', f: 'cond'},
    cat: {s: 'pool', pic: 'scene.webp', dim: .34, light: 1, ears: 1, bg: ['#fdf1ef', '#f7dbe0', '#eed7d6'], ac: '#8fe3bd', a2: '#39b98d', tx: '#5b3a5e', dm: '#93758f', ln: '#f59ab2', f: 'cute', z: 'cat', zw: 400},
    kart: {s: 'pool', pic: 'wall.webp', dim: .3, light: 1, bg: ['#9adcf7', '#dff4fb', '#8d93b8'], ac: '#54e08c', a2: '#12a870', tx: '#2a2250', dm: '#5f5a86', ln: '#2a2250', f: 'cute', z: 'cat', zw: 400, ink: 1}
  };
  const TAU = Math.PI * 2, rnd = s => () => (s = s * 16807 % 2147483647) / 2147483647, lim = (v, a, b) => Math.max(a, Math.min(b, v));
  /* 左右两块牌子、中间的罐子或者光柱、一排电池各在哪。原厂的灯在两边和顶上，这几块都让开了 */
  const PL = [262, 186, 316, 356], PR = [1342, 186, 316, 356], POOL = [800, 190, 320, 364], BEAM = [840, 186, 240, 372], BAY = {x: 336, y: 292, w: 1248, h: 176, n: 12}, PIPE = 452;

  function kit(c) {
    const f = F[c.f], zf = (c.z ? F[c.z] + ',' : '') + f, zw = c.zw || 700, line = c.light ? null : ['rgba(0,0,0,.45)', 3];
    return {
      big: (g, s, x, y, z, col, o) => P2.t(g, s, x, y, z, col || c.tx, Object.assign({f, italic: c.it}, o)),
      zh: (g, s, x, y, z, col, o) => P2.t(g, s, x, y, z, col || c.tx, Object.assign({f: zf, w: zw}, o)),
      rich: (g, s, x, y, z, col, o) => P2.rich(g, s, x, y, z, col === 0 ? 0 : col || c.tx, Object.assign({num: {f, italic: c.it}, zh: {f: zf, w: zw}, dm: c.dm}, o)), line, tx: c.tx
    };
  }
  /* 一块牌子的外形：圆角、切角或者方的 */
  const plate = (g, c, x, y, w, h, r) => c.hard ? (g.beginPath(), g.rect(x, y, w, h)) : c.s === 'pool' ? P2.rr(g, x, y, w, h, r) : P2.poly(g, [[x + r, y], [x + w, y], [x + w, y + h - r], [x + w - r, y + h], [x, y + h], [x, y + r]]);

  /* ---- 背景：主题自己的那张画（外面已经画好了），糊一点、压暗，前面的才看得清。画打不开时只有底色 */
  function back(g, c, pic) {
    const veil = c.light ? '#ffffff' : c.bg[2]; if (pic) { g.save(); g.filter = 'blur(3px)'; g.drawImage(g.canvas, 0, 0); g.restore(); } else { g.fillStyle = P2.lg(g, 0, 0, 0, 720, [c.bg[0], c.bg[1], c.bg[2]]); g.fillRect(0, 0, 1920, 720); } g.fillStyle = P2.lg(g, 0, 0, 0, 720, [P2.rgba(veil, c.dim), P2.rgba(veil, c.dim * .8), P2.rgba(veil, Math.min(.92, c.dim * 1.5))]); g.fillRect(0, 0, 1920, 720);
    /* 中间一团光，地上也有一片 */
    g.fillStyle = P2.rg(g, 960, 370, 20, 620, [P2.rgba(c.ac, c.light ? .34 : .26), P2.rgba(c.ac, .09), P2.rgba(c.ac, 0)]); g.fillRect(0, 0, 1920, 720); g.save(); g.translate(960, 566); g.scale(1, .14); g.fillStyle = P2.rg(g, 0, 0, 10, 640, [P2.rgba(c.ac, c.light ? .55 : .42), P2.rgba(c.ac, .12), P2.rgba(c.ac, 0)]); g.fillRect(-660, -660, 1320, 1320); g.restore();
    /* 两边和顶上压暗一点，原厂的灯看得清 */
    if (!c.light) { g.fillStyle = P2.lg(g, 0, 0, 0, 170, ['rgba(0,0,0,.8)', 'rgba(0,0,0,.5)', 'rgba(0,0,0,0)']); g.fillRect(0, 0, 1920, 170); for (const s of [0, 1]) { g.fillStyle = P2.lg(g, s ? 1920 : 0, 0, s ? 1560 : 360, 0, ['rgba(0,0,0,.75)', 'rgba(0,0,0,0)']); g.fillRect(s ? 1560 : 0, 0, 360, 720); } return; }
    /* 浅色的给它们垫深色的底。卡丁顶上挂一条棚子，猫是一块一块的 */
    g.fillStyle = c.ink ? c.tx : 'rgba(60,40,62,.9)'; const pads = [[182, 542, 72, 50], [1710, 234, 66, 70], [1664, 488, 74, 66]]; for (const q of c.ink ? pads : pads.concat([[394, 50, 274, 82], [926, 50, 232, 50], [1312, 92, 72, 72]])) { P2.rr(g, q[0], q[1], q[2], q[3], 20); g.fill(); } if (!c.ink) return;
    g.fillRect(0, 0, 1920, 86); g.fillStyle = 'rgba(255,255,255,.07)'; for (let x = -60; x < 1920; x += 96) { P2.poly(g, [[x, 86], [x + 48, 86], [x + 92, 0], [x + 44, 0]]); g.fill(); } for (let i = 0, x = 0; x < 1920; i++, x += 48) { g.beginPath(); g.arc(x + 24, 84, 23, 0, Math.PI); g.fillStyle = ['#ffffff', '#ff6b9a', '#ffc93c', '#3cc8f4'][i % 4]; g.fill(); g.lineWidth = 4; g.strokeStyle = c.tx; g.stroke(); } P2.rr(g, 1312, 92, 72, 72, 20); g.fillStyle = c.tx; g.fill();
  }
  function panel(g, c, r) {
    const [x, y, w, h] = r; g.save(); if (c.light) { g.shadowColor = P2.rgba(c.tx, .25); g.shadowBlur = 18; g.shadowOffsetY = 6; } plate(g, c, x, y, w, h, c.s === 'pool' ? 26 : 22); g.fillStyle = c.light ? 'rgba(255,255,255,.9)' : P2.lg(g, 0, y, 0, y + h, [P2.rgba(P2.mix(c.bg[1], '#000000', .35), .78), P2.rgba(c.bg[2], .88)]); g.fill(); g.restore();
    plate(g, c, x, y, w, h, c.s === 'pool' ? 26 : 22); g.lineWidth = c.ink ? 5 : c.light ? 4 : 1.6; g.strokeStyle = c.light ? c.ln : P2.rgba(c.ln, .75); g.stroke(); if (!c.light) { g.fillStyle = c.ac; g.fillRect(x + 26, y - 1, 74, 3); } g.fillStyle = P2.rgba(c.light ? c.ln : c.dm, c.light ? .35 : .22); for (const k of [1, 2]) g.fillRect(x + 24, y + 30 + k * (h - 30) / 3, w - 48, c.light ? 2 : 1.2);
  }
  /* 把画面挖个洞，底下会动的东西从洞里露出来 */
  const hole = (g, f) => { g.save(); g.globalCompositeOperation = 'destination-out'; g.fillStyle = '#000'; f(g); g.restore(); };
  /* 从左边牌子到中间的管子。电从这里过去 */
  function pipe(g, c, x0, x1, y) {
    const m = c.mt || [P2.mix(c.ln, '#ffffff', .35), P2.mix(c.ln, c.bg[2], .45), c.bg[2]]; g.fillStyle = P2.lg(g, 0, y - 20, 0, y + 20, [m[0], m[1], m[2]]); g.fillRect(x0, y - 18, x1 - x0, 36); for (const x of [x0, x1 - 20]) { P2.rr(g, x, y - 26, 20, 52, c.hard ? 0 : 5); g.fillStyle = P2.lg(g, 0, y - 26, 0, y + 26, [m[0], m[1], m[2]]); g.fill(); if (c.ink) { g.lineWidth = 4; g.strokeStyle = c.tx; g.stroke(); } }
    if (c.ink) { g.strokeStyle = c.tx; g.lineWidth = 4; g.beginPath(); g.moveTo(x0 + 20, y - 18); g.lineTo(x1 - 20, y - 18); g.moveTo(x0 + 20, y + 18); g.lineTo(x1 - 20, y + 18); g.stroke(); } hole(g, () => { P2.rr(g, x0 + 28, y - 8, x1 - x0 - 56, 16, c.hard ? 0 : 8); g.fill(); });
  }

  /* ---- 一罐电 */
  function pool(g, c) {
    const [x, y, w, h] = POOL, m = [P2.mix(c.ln, '#ffffff', .5), c.ln, P2.mix(c.ln, c.bg[2], .5)]; g.save(); g.translate(960, 566); g.scale(1, .17); g.beginPath(); g.arc(0, 0, 236, 0, TAU); g.fillStyle = c.light ? P2.rgba(c.tx, .2) : 'rgba(0,0,0,.55)'; g.fill(); g.restore();
    /* 盖子和罐身的边 */
    if (c.ears) for (const s of [-1, 1]) for (const k of [0, 1]) { g.beginPath(); g.moveTo(960 + s * (150 - k * 12), y + 46); g.quadraticCurveTo(960 + s * (152 - k * 13), y - 44 + k * 24, 960 + s * (140 - k * 9), y - 46 + k * 26); g.quadraticCurveTo(960 + s * (104 - k * 2), y - 30 + k * 20, 960 + s * (66 + k * 14), y + 6); g.closePath(); g.fillStyle = k ? P2.mix(c.ln, '#ffffff', .55) : c.ln; g.fill(); }
    P2.rr(g, 902, y - 30, 116, 40, 12); g.fillStyle = P2.lg(g, 902, 0, 1018, 0, [m[2], m[0], m[1], m[2]]); g.fill(); if (c.ink) { g.lineWidth = 5; g.strokeStyle = c.tx; g.stroke(); } P2.rr(g, x, y, w, h, 56); g.fillStyle = P2.lg(g, x, 0, x + w, 0, [m[2], m[0], m[1], m[0], m[2]]); g.fill(); if (c.ink) { g.lineWidth = 6; g.strokeStyle = c.tx; g.stroke(); }
    hole(g, () => { P2.rr(g, x + 14, y + 14, w - 28, h - 28, 44); g.fill(); });
    /* 玻璃：左边一道亮，右边一道细的，顶上一弯，四周暗一点 */
    g.save(); P2.rr(g, x + 14, y + 14, w - 28, h - 28, 44); g.clip(); g.strokeStyle = c.light ? P2.rgba(c.tx, .16) : 'rgba(0,0,0,.45)'; g.lineWidth = 22; g.shadowColor = c.light ? P2.rgba(c.tx, .4) : '#000'; g.shadowBlur = 22; P2.rr(g, x + 6, y + 6, w - 12, h - 12, 50); g.stroke(); g.shadowBlur = 0;
    P2.rr(g, x + 34, y + 44, 20, h - 120, 10); g.fillStyle = P2.lg(g, 0, y + 44, 0, y + h - 76, ['rgba(255,255,255,.5)', 'rgba(255,255,255,.12)', 'rgba(255,255,255,.3)']); g.fill(); P2.rr(g, x + w - 44, y + 70, 7, h - 190, 4); g.fillStyle = 'rgba(255,255,255,.26)'; g.fill(); g.restore();
    g.fillStyle = c.light ? P2.rgba(c.tx, .4) : 'rgba(255,255,255,.34)'; for (let i = 1; i < 10; i++) g.fillRect(x + w - 30, y + h - 22 - i * (h - 44) / 10, i % 5 ? 9 : 16, 2);
  }
  /* ---- 一根光柱 */
  function beam(g, c) {
    const [x, y, w, h] = BEAM, B = y + h, ring = (Y, r, q, a) => { g.save(); g.translate(960, Y); g.scale(1, .2); g.beginPath(); g.arc(0, 0, r, 0, TAU); g.restore(); g.lineWidth = q; g.strokeStyle = P2.rgba(c.ac, a); g.stroke(); };
    hole(g, () => { g.fillStyle = P2.lg(g, x, 0, x + w, 0, [[0, 'rgba(0,0,0,0)'], [.14, 'rgba(0,0,0,.9)'], [.24, '#000'], [.76, '#000'], [.86, 'rgba(0,0,0,.9)'], [1, 'rgba(0,0,0,0)']]); g.beginPath(); g.moveTo(x, y + 14); g.lineTo(x + w, y + 14); g.lineTo(x + w, B); g.save(); g.translate(960, B); g.scale(1, .2); g.arc(0, 0, w / 2, 0, Math.PI); g.restore(); g.closePath(); g.fill(); });
    /* 底座：三圈光，前面半圈压在光柱上 */
    g.save(); g.translate(960, B + 4); g.scale(1, .2); g.beginPath(); g.arc(0, 0, 268, 0, TAU); g.restore(); g.fillStyle = P2.lg(g, 0, B - 50, 0, B + 58, [P2.rgba(c.bg[2], .2), P2.rgba(c.bg[2], .9)]); g.fill(); ring(B + 4, 268, 2, .35); ring(B + 2, 214, 3, .6); g.save(); g.shadowColor = c.ac; g.shadowBlur = 20; ring(B, 150, 5, .95); g.restore();
    /* 顶上收口的环 */
    g.save(); g.translate(960, y + 12); g.scale(1, .2); g.beginPath(); g.arc(0, 0, 134, 0, TAU); g.restore(); g.fillStyle = P2.rgba(c.bg[2], .92); g.fill(); ring(y + 12, 134, 4, .8); ring(y + 6, 150, 1.6, .4);
    for (let i = 0; i <= 10; i++) { const Y = B - 14 - i * (h - 40) / 10; g.fillStyle = P2.rgba(c.ac, i % 5 ? .35 : .8); g.fillRect(822 - (i % 5 ? 12 : 22), Y - 1, i % 5 ? 12 : 22, 2); g.fillRect(1098, Y - 1, i % 5 ? 12 : 22, 2); }
  }
  /* ---- 一排电池 */
  const cellX = i => BAY.x + 22 + i * (BAY.w - 44) / BAY.n, cellW = (BAY.w - 44) / BAY.n - 10;
  function bay(g, c) {
    const {x, y, w, h, n} = BAY, m = c.mt, r = c.hard ? 0 : 14; g.fillStyle = P2.lg(g, 0, y + h, 0, 660, ['rgba(0,0,0,0)', 'rgba(0,0,0,.55)', 'rgba(0,0,0,.5)', 'rgba(0,0,0,0)']); g.fillRect(0, y + h, 1920, 660 - y - h); g.save(); g.shadowColor = 'rgba(0,0,0,.8)'; g.shadowBlur = 40; g.shadowOffsetY = 22; P2.rr(g, x, y, w, h, r); g.fillStyle = m[2]; g.fill(); g.restore();
    P2.rr(g, x, y, w, h, r); g.fillStyle = P2.lg(g, 0, y, 0, y + h, [[0, m[0]], [.06, m[1]], [.5, m[2]], [.94, m[1]], [1, m[2]]]); g.fill(); P2.rr(g, x + 10, y + 12, w - 20, h - 24, c.hard ? 0 : 8); g.fillStyle = 'rgba(0,0,0,.62)'; g.fill();
    for (let i = 0; i < n; i++) { const X = cellX(i) + 5, Y = y + 24, H = h - 48, q = c.hard ? 0 : 9; P2.rr(g, X - 3, Y - 3, cellW + 6, H + 6, q + 2); g.fillStyle = P2.lg(g, X, 0, X + cellW, 0, [m[2], m[1], m[0], m[1], m[2]]); g.fill(); hole(g, () => { P2.rr(g, X, Y + 12, cellW, H - 24, q); g.fill(); });
      /* 玻璃上的反光，上下两个极柱 */
      g.save(); P2.rr(g, X, Y + 12, cellW, H - 24, q); g.clip(); g.fillStyle = P2.lg(g, X, 0, X + cellW, 0, ['rgba(0,0,0,.5)', 'rgba(0,0,0,0)', 'rgba(255,255,255,.16)', 'rgba(0,0,0,0)', 'rgba(0,0,0,.5)']); g.fillRect(X, Y, cellW, H); g.fillStyle = 'rgba(255,255,255,.3)'; g.fillRect(X + cellW * .24, Y + 20, 4, H - 40); g.restore(); g.fillStyle = m[0]; g.fillRect(X + cellW / 2 - 14, Y + 2, 28, 5); g.fillRect(X + cellW / 2 - 14, Y + H - 7, 28, 5);
    }
    for (const X of [x + 12, x + w - 12]) for (const Y of [y + 12, y + h - 12]) { g.beginPath(); g.arc(X, Y, 6, 0, TAU); g.fillStyle = P2.rg(g, X - 2, Y - 2, 0, 7, [m[0], m[2]]); g.fill(); }
    /* 右头的极柱，左头的插座 */
    P2.rr(g, x + w, y + 50, 20, h - 100, c.hard ? 0 : 6); g.fillStyle = P2.lg(g, 0, y + 50, 0, y + h - 50, [m[0], m[1], m[2]]); g.fill();
  }

  /* 几段话排成一行，段和段之间空开。a 是 r 时右边对齐，不写就居中 */
  function line(g, K, l, x, y, z, gap, o) { const put = (s, q, col) => s.indexOf(':') > 0 ? K.big(g, s, q, y, z, col, {a: 'l', line: o.line}) : K.rich(g, s, q, y, z, col, Object.assign({}, o, {a: 'l'})), w = l.map(s => put(s, -9999, 'rgba(0,0,0,0)')), all = w.reduce((a, b) => a + b + gap, -gap); let q = o.a === 'r' ? x - all : x - all / 2; l.forEach((s, i) => { put(s, q, K.tx); q += w[i] + gap; }); }
  /* 一样一样写：名字小、数大，单位跟在后面 */
  const facts = D => { const C = D.chg, S = D.us; return {sum: S.sum === '--' ? '--' : S.sum + ' kWh', time: S.time || '--', left: C.left ? (C.about ? '约 ' : '') + C.left : '--', ev: D.ev == null ? '--' : Math.round(D.ev) + ' km', out: D.out == null ? '--' : Math.round(D.out) + ' °C'}; };
  const level = D => D.soc == null ? 0 : lim(D.soc / 100, 0, 1);

  /* add(x, y, w, h, 底色) 开一个框，框里用 pic(w, h, draw) 放小图。图只画一次，挪动、变淡都交给合成器；own 是自己带一层框，能用 clip(上边让开多少, 露到多宽) 只露出一截 */
  const frames = host => (x, y, w, h, col) => {
    const div = (p, x, y, w, h) => { const e = document.createElement('div'); e.style.cssText = 'position:absolute;overflow:hidden;left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h + 'px'; p.appendChild(e); return e; }, box = div(host, x, y, w, h); box.style.background = col;
    return {pic(a, b, draw, own) {
      const q = own ? div(box, 0, 0, w, h) : box, c = document.createElement('canvas'); c.width = Math.ceil(a); c.height = Math.ceil(b); c.style.cssText = 'position:absolute;left:0;top:0;will-change:transform'; q.appendChild(c); draw(c.getContext('2d')); const v = Soft.view(c); if (v.push) v.push(); let X = 0, Y = 0, top = 0;
      const put = () => { v.style.transform = 'translate3d(' + X.toFixed(2) + 'px,' + (Y - top).toFixed(2) + 'px,0)'; };
      return {to(x, y) { X = x; Y = y; put(); }, fade(k) { v.style.opacity = k.toFixed(2); }, clip(t, r) { top = lim(t, 0, h); q.style.top = top + 'px'; q.style.height = h - top + 'px'; if (r != null) q.style.width = lim(r, 0, w) + 'px'; put(); }};
    }};
  };

  return function (id) {
    const c = LOOK[id] || LOOK.photo, K = kit(c), wide = c.s === 'bay', big = (g, D, x, y, z, o) => { const t = D.soc == null ? '--' : '' + Math.round(D.soc), a = P2.w(g, t, z, {f: F[c.f], italic: c.it}), b = z * .46, u = P2.w(g, '%', b, {f: F[c.f]}), x0 = o && o.l ? x : x - (a + u + z * .06) / 2; K.big(g, t, x0, y, z, c.tx, Object.assign({a: 'l'}, o)); K.big(g, '%', x0 + a + z * .06, y + z * .15, b, c.tx, Object.assign({a: 'l'}, o)); return a + u + z * .06; };
    const row = (g, r, i, n, v, col) => { const y = r[1] + 30 + (i + .5) * (r[3] - 30) / 3; K.zh(g, n, r[0] + 26, y, 23, c.dm, {a: 'l'}); K.rich(g, v, r[0] + r[2] - 24, y, 35, col, {a: 'r', small: 23, max: r[2] - 60 - P2.w(g, n, 23, {f: F.sys})}); };
    const title = (g, D, x, y, z, a) => { const C = D.chg, w = P2.w(g, C.say, z, {f: (c.z ? F[c.z] + ',' : '') + F[c.f], w: c.zw || 700}), x0 = a === 'l' ? x : x - (w + z * 1.1) / 2; P2.icon(g, C.flow ? 'bolt' : 'plug', x0 + z * .42, y - 1, z * 1.05, c.light ? c.a2 : c.ac); K.zh(g, C.say, x0 + z * 1.1, y, z, c.tx, {a: 'l', line: K.line}); };
    /* 常变的三个数各占一小块，别的字不用跟着重画 */
    const kwBox = wide ? [1180, 168, 404, 84] : [PL[0] + 90, PL[1] + 34, PL[2] - 100, 100], va = (i, n, k, u) => { const h = (PL[3] - 30) / 3, y = PL[1] + 30 + (i + .5) * h; return wide ? null : {box: [PL[0] + 90, y - 30, PL[2] - 100, 60], key: D => D.chg[k], draw(g, D) { K.rich(g, D.chg[k] + (D.chg[k] === '--' ? '' : ' ' + u), PL[0] + PL[2] - 24, y, 35, c.tx, {a: 'r', small: 23}); }}; };
    return {
      id, note: 585, need: [], wall: id === 'photo' ? (D, S) => Object.assign({}, THEMES.photo.wall(D, S), {fx: null}) : {pic: c.pic, over: 0},
      base(g, D, S) {
        back(g, c, S.scene); if (wide) { bay(g, c); pipe(g, c, 236, BAY.x + 4, BAY.y + BAY.h / 2); return; } panel(g, c, PL); panel(g, c, PR); pipe(g, c, PL[0] + PL[2], c.s === 'pool' ? POOL[0] + 4 : BEAM[0] + 20, PIPE); (c.s === 'pool' ? pool : beam)(g, c);
        K.zh(g, '功率', PL[0] + 26, PL[1] + 30 + (PL[3] - 30) / 6, 23, c.dm, {a: 'l'}); K.zh(g, '电压', PL[0] + 26, PL[1] + 30 + (PL[3] - 30) / 2, 23, c.dm, {a: 'l'}); K.zh(g, '电流', PL[0] + 26, PL[1] + 30 + (PL[3] - 30) * 5 / 6, 23, c.dm, {a: 'l'});
      },
      key: D => { const C = D.chg, q = facts(D); return [C.say, C.flow, D.soc, C.left, C.name, C.volt + C.amp, q.sum, q.time, q.ev, q.out, D.clock, D.range, D.demo].join('|'); },
      slow(g, D) {
        const C = D.chg, q = facts(D), foot = [D.clock, wide || !C.left || D.out == null ? '' : '车外 ' + q.out, D.range == null ? '' : '总续航 ' + Math.round(D.range) + ' km'].filter(Boolean), ink = K.line;
        if (wide) {
          const w = big(g, D, 346, 218, 124, {l: 1, line: ink}); title(g, D, 346 + w + 34, 196, 30, 'l'); if (C.left) K.rich(g, C.name + ' ' + q.left, 346 + w + 36, 242, 30, c.tx, {a: 'l', small: 24, line: ink}); line(g, K, [C.volt === '--' ? '' : C.volt + ' V', C.amp === '--' ? '' : C.amp + ' A'].filter(Boolean), 1580, 262, 30, 24, {a: 'r', small: 22, line: ink});
          [['充进', q.sum], ['充了', q.time], ['电续航', q.ev], ['车外', q.out]].forEach((p, i) => { const x = BAY.x + BAY.w * (i + .5) / 4; K.zh(g, p[0], x, 510, 22, c.dm, {line: ink}); K.rich(g, p[1], x, 548, 38, c.tx, {small: 25, line: ink}); if (i) { g.fillStyle = P2.rgba(c.ln, .5); g.fillRect(BAY.x + BAY.w * i / 4, 502, 1.5, 58); } });
          line(g, K, foot, 960, 610, 27, 40, {small: 23, line: ink}); return;
        }
        [C.left && [C.name, q.left], ['充进', q.sum], ['充了', q.time], ['车外', q.out]].filter(Boolean).slice(0, 3).forEach((p, i) => row(g, PR, i, p[0], p[1])); title(g, D, 960, 134, 27);
        let Y = 372, Z = 450; if (c.s === 'beam') { const y = BEAM[1] + BEAM[3] - 14 - level(D) * (BEAM[3] - 40); /* 数跟着那一圈走：下面放得下就在下面，放不下在上面 */ Y = level(D) < .5 ? y - 108 : y + 70; Z = Y + 65; g.save(); g.translate(960, y); g.scale(1, .2); g.beginPath(); g.arc(0, 0, 112, 0, TAU); g.restore(); g.fillStyle = P2.rg(g, 960, y, 4, 112, [P2.rgba(P2.mix(c.ac, '#ffffff', .7), .95), P2.rgba(c.ac, .8), P2.rgba(c.a2, .85)]); g.fill(); g.save(); g.shadowColor = c.ac; g.shadowBlur = 16; g.lineWidth = 2.5; g.strokeStyle = '#ffffff'; g.stroke(); g.restore(); }
        big(g, D, 960, Y, c.s === 'pool' ? 116 : 104, {line: [c.light ? 'rgba(255,255,255,.9)' : 'rgba(0,0,0,.55)', c.light ? 10 : 8]}); if (D.ev != null) K.rich(g, '电续航 ' + Math.round(D.ev) + ' km', 960, Z, 30, c.tx, {small: 22, dm: c.tx, line: [c.light ? 'rgba(255,255,255,.9)' : 'rgba(0,0,0,.5)', 5]}); line(g, K, foot, 960, 626, 27, 40, {small: 23, line: ink});
      },
      fast: [{box: kwBox, key: D => D.chg.kw + D.chg.flow, draw(g, D) { const t = D.chg.kw; if (wide) K.rich(g, t + ' kW', 1580, 206, 78, c.tx, {a: 'r', small: 34, line: K.line}); else K.rich(g, t + ' kW', PL[0] + PL[2] - 24, PL[1] + 30 + (PL[3] - 30) / 6, 50, c.tx, {a: 'r', small: 26}); }}, va(1, '电压', 'volt', 'V'), va(2, '电流', 'amp', 'A')].filter(Boolean),
      /* 底下会动的，放进 host。回的 step(秒, D) 每一步挪一下，要不要动由外面看 */
      flow: host => (wide ? bayFlow : c.s === 'pool' ? poolFlow : beamFlow)(frames(host), c)
    };
  };

  /* 管子里的光：一段一段往右跑 */
  function pulses(add, c, x0, x1, y) {
    const w = x1 - x0, P = 92, b = add(x0, y - 10, w, 20, P2.mix(c.a2, '#000000', .72)), a = b.pic(w + P, 20, g => { for (let x = -P; x < w + P; x += P) { g.fillStyle = P2.lg(g, x, 0, x + P, 0, [[0, P2.rgba(c.ac, 0)], [.62, P2.rgba(c.ac, .9)], [.7, '#ffffff'], [.74, P2.rgba(c.ac, 0)]]); g.fillRect(x, 3, P, 14); } }); let q = 0;
    return (dt, v) => { q = (q + dt * v) % P; a.to(q - P, 0); };
  }
  /* 充得快就动得快一点 */
  function speed(D) { return 1 + Math.min(1.2, D.chg.power / 50); }
  function poolFlow(add, c) {
    const [x, y, w, h] = POOL, W = w - 28, H = h - 28, top = P2.mix(c.ac, '#ffffff', .25), b = add(x + 14, y + 14, W, H, c.light ? '#f4f6fa' : P2.mix(c.bg[2], c.a2, .16));
    /* 一道浪宽 W，重复两遍，往左挪满一遍就回到原处 */
    const wave = (amp, a, colors) => b.pic(W * 2, H + 40, g => { g.globalAlpha = a; g.beginPath(); g.moveTo(0, H + 40); for (let X = 0; X <= W * 2; X += 4) g.lineTo(X, 18 + amp * Math.sin(X / W * TAU) + amp * .4 * Math.sin(X / W * TAU * 2 + 1)); g.lineTo(W * 2, H + 40); g.closePath(); g.fillStyle = P2.lg(g, 0, 10, 0, H, colors); g.fill(); g.globalAlpha = Math.min(1, a + .2); g.strokeStyle = top; g.lineWidth = 3; g.stroke(); });
    const back = wave(9, .5, [P2.mix(c.ac, '#ffffff', .1), c.a2]), R = rnd(7), air = b.pic(W, H * 2, g => { for (let i = 0; i < 26; i++) { const X = 16 + R() * (W - 32), Y = R() * H, r = 2 + R() * R() * 7; for (const d of [0, H]) { g.beginPath(); g.arc(X, Y + d, r, 0, TAU); g.fillStyle = 'rgba(255,255,255,.16)'; g.fill(); g.lineWidth = 1.2; g.strokeStyle = 'rgba(255,255,255,.55)'; g.stroke(); } } }, 1), front = wave(7, .86, [c.ac, P2.mix(c.ac, c.a2, .55), c.a2]), go = pulses(add, c, PL[0] + PL[2] + 28, POOL[0] - 24, PIPE); let p = 0, q = 0, u = 0, was = -1;
    return (dt, D) => { const v = speed(D), Y = Math.round((1 - level(D)) * (H - 8)) - 14; p = (p + dt * 34 * v) % W; q = (q + dt * 52 * v) % W; u = (u + dt * 30 * v) % H; if (Y !== was) { was = Y; air.clip(Math.max(0, Y + 30)); } back.to(p - W, Y); front.to(-q, Y + 4); air.to(0, -u); go(dt, 150 * v); };
  }
  function beamFlow(add, c) {
    const [x, y, w, h] = BEAM, H = h + 12, b = add(x, y + 14, w, H, P2.mix(c.bg[2], c.a2, .1)), lit = b.pic(w, H, g => { g.fillStyle = P2.lg(g, 0, 0, w, 0, [[0, P2.rgba(c.a2, 0)], [.25, P2.rgba(c.a2, .75)], [.5, P2.rgba(P2.mix(c.ac, '#ffffff', .25), .9)], [.75, P2.rgba(c.a2, .75)], [1, P2.rgba(c.a2, 0)]]); g.fillRect(0, 0, w, H); }, 1);
    const lines = (n, s, k) => b.pic(w, H * 2, g => { const R = rnd(s); for (let i = 0; i < n; i++) { const X = 28 + R() * (w - 56), L = (70 + R() * 150) * k, Y = R() * H, q = (1 + R() * 2.4) * k; for (const d of [-H, 0, H]) { g.fillStyle = P2.lg(g, 0, Y + d, 0, Y + d + L, ['rgba(255,255,255,.95)', P2.rgba(c.ac, .8), P2.rgba(c.ac, 0)]); g.fillRect(X, Y + d, q, L); } } }, 1), far = lines(20, 3, .8), near = lines(12, 11, 1.3), go = pulses(add, c, PL[0] + PL[2] + 28, BEAM[0] - 8, PIPE); let p = 0, q = 0, was = -1;
    return (dt, D) => { const v = speed(D), Y = Math.round(h - 28 - level(D) * (h - 40)); p = (p + dt * 70 * v) % H; q = (q + dt * 150 * v) % H; if (Y !== was) { was = Y; for (const l of [lit, far, near]) l.clip(Y); lit.to(0, 0); } far.to(0, -p); near.to(0, -q); go(dt, 150 * v); };
  }
  function bayFlow(add, c) {
    const {x, y, w, h, n} = BAY, X = cellX(0), W = w - 44, b = add(X, y + 24, W, h - 48, P2.mix(c.bg[2], '#000000', .4)), H = h - 48, lit = b.pic(W, H, g => { g.fillStyle = P2.lg(g, 0, 0, 0, H, [P2.mix(c.ac, '#ffffff', .2), c.ac, c.a2]); g.fillRect(0, 0, W, H); for (let i = 0; i < n; i++) { const a = cellX(i) - X + 5; g.fillStyle = P2.rg(g, a + cellW / 2, H * .5, 4, cellW * .8, ['rgba(255,255,255,.5)', 'rgba(255,255,255,0)']); g.fillRect(a, 0, cellW, H); } }, 1);
    /* 一道亮光从第一格扫到正在充的那一格；正在充的那一格一明一暗 */
    const tip = b.pic(cellW + 2, H, g => { g.fillStyle = P2.lg(g, 0, 0, 0, H, ['#ffffff', c.ac]); g.fillRect(0, 0, cellW + 2, H); }), ray = b.pic(300, H, g => { g.fillStyle = P2.lg(g, 0, 0, 300, 0, ['rgba(255,255,255,0)', 'rgba(255,255,255,.75)', 'rgba(255,255,255,0)']); g.fillRect(0, 0, 300, H); }, 1), go = pulses(add, c, 264, BAY.x - 24, y + h / 2); let p = 0, t = 0, was = -1;
    return (dt, D) => { const v = speed(D), k = level(D) * n, i = Math.min(n - 1, Math.floor(k)), a = cellX(i) - X + 5, end = Math.round(a + (k >= n ? cellW : 0)); if (end !== was) { was = end; lit.clip(0, end); ray.clip(0, end); lit.to(0, 0); tip.to(a - 1, 0); p = 0; } t += dt; tip.fade(k >= n ? 0 : D.chg.flow ? .32 + .3 * Math.sin(t * 2.4) : .32); p = (p + dt * 420 * v) % (end + 520); ray.to(p - 300, 0); go(dt, 130 * v); };
  }
})();
if (typeof module !== 'undefined') module.exports = {Charge};
