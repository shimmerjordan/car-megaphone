/* 黑堂：战争机器里的一座圣堂，烛火前面是黄铜仪表。左边辉光管报车速，右边荧光屏报动力；提醒写在羊皮纸条上，贴在窗前，停着时用了多少电也写一条 */
'use strict';
(function () {
  const L = {x: 395, y: 372}, R = {x: 1525, y: 372}, A0 = -138, A1 = 138, B0 = -135, B1 = 135, T1 = P2.rpA(1), T2 = P2.elA(1), INK = '#241509', RD = '#a01c10', GR = '#6dffa4', LB = '#8fe8b0', LM = '#d8ff5e', DIM = 'rgba(109,255,164,.62)', AM = '#ffb23a', C = {f: F.crt, w: 400}, CR = o => Object.assign({}, C, o), IV = {f: F.rom, w: 700};
  /* 辉光管里的数字，自己画的笔画，56×100 一格 */
  const DIG = {0: 'M28 4C47 4 52 26 52 50S47 96 28 96 4 74 4 50 9 4 28 4Z', 1: 'M13 21L31 5V96', 2: 'M6 27C6 12 15 4 28 4S51 13 51 27C51 46 28 62 5 95H52', 3: 'M6 13C12 7 20 4 28 4 42 4 50 13 50 26S40 47 25 48C42 48 52 57 52 72S42 96 27 96C17 96 9 92 4 84', 4: 'M40 96V5L4 68H54', 5: 'M48 5H13L9 46C14 40 21 37 29 37 43 37 52 49 52 66S43 96 27 96C17 96 9 92 4 84', 6: 'M46 11C41 6 36 4 30 4 13 4 4 26 4 56 4 80 13 96 29 96S52 84 52 68 43 41 30 41C18 41 8 50 5 62', 7: 'M4 5H52C36 34 25 62 21 96', 8: 'M28 48C16 46 7 38 7 25S15 4 28 4 49 13 49 25 40 46 28 48C14 50 4 59 4 73S14 96 28 96 52 87 52 73 42 50 28 48Z', 9: 'M10 89C15 94 20 96 26 96 43 96 52 74 52 45 52 20 43 4 27 4S4 16 4 32 13 59 26 59C38 59 48 50 51 38', '-': 'M10 50H46'};
  const pos = P2.pwA, sp = v => A0 + (A1 - A0) * Math.min(1, v / 240);
  let lever = -1;
  /* 又有导航又有歌时，同一个位置六秒换一次；停着不换 */
  const other = (D, n) => n && D.title && D.real > 1 ? Math.floor(D.t / 6) % 2 : 0;
  Theme('grim', {
    note: 572, name: '黑堂', tip: '黄铜仪表和烛光圣堂', color: '#e0912f', window: {x: 640, y: 130, w: 640, h: 440}, frame: 'frame.webp',
    loop: 1, wall: {pic: 'wall.webp', over: 0},
    key: (D, S) => P2.key(D) + '|' + D.title + '|' + D.artist + '|' + D.nav.cur + '|' + P2.flash('grim', D.warn.join(), D.t) + '|' + other(D, S.nav()),
    /* 刻度、字都是刻在象牙盘上的，画一次 */
    base(g, D) {
      /* 炉火照在铜上 */
      g.globalCompositeOperation = 'lighter'; for (const x of [395, 1525]) { g.fillStyle = P2.rg(g, x, 660, 4, 158, ['rgba(255,110,24,.24)', 'rgba(255,70,10,.08)', 'rgba(255,60,0,0)']); g.fillRect(x - 200, 500, 400, 220); } g.globalCompositeOperation = 'source-over';
      for (const [c, n, k, a, e] of [[L, 48, 4, A0, A1]].concat(D.split ? [[R, 30, 5, B0, T1], [R, 30, 5, B1, T2]] : [[R, 42, 6, B0, B1]])) { P2.ticks(g, c.x, c.y, 175, 185, a, e, n, 1.6, 'rgba(36,21,9,.78)'); P2.arc(g, c.x, c.y, 185, a, e, 1.6, 'rgba(36,21,9,.7)'); P2.ticks(g, c.x, c.y, 169, 185, a, e, n / k, 3.4, INK); }
      P2.t(g, 'km/h', L.x, L.y + 157, 23, INK, IV); P2.nums(g, L.x, L.y, 152, A0, A1, [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200, 220, 240].map(v => v % 40 ? '' : v), 23, INK, IV); P2.arc(g, L.x, L.y, 181, sp(120), A1, 8, 'rgba(160,28,16,.55)');
      for (const [a, e, c] of D.split ? [[B1, P2.elA(0), '24,120,104'], [P2.rpA(5 / 6), T1, '160,28,16']] : D.pw.id === 'rpm' ? [[pos(120), B1, '160,28,16']] : [[B0, pos(0), '24,120,104'], [pos(90), B1, '160,28,16']]) P2.arc(g, R.x, R.y, 181, a, e, 8, 'rgba(' + c + ',.45)');
      P2.marks(g, D, R.x, R.y, 152, 22, [INK, '#0d5a4c', RD], IV); P2.t(g, '动力', R.x, R.y + 157, 20, INK);
      for (const x of [331, 395, 459]) { g.save(); g.translate(x - 21, 326); g.scale(.75, .92); g.lineWidth = 2.2; g.strokeStyle = 'rgba(255,170,90,.085)'; for (const d of ['8', '0', '4', '7']) g.stroke(new Path2D(DIG[d])); g.restore(); }
      /* 荧光屏 */
      g.save(); g.beginPath(); g.arc(R.x, R.y, 111, 0, TAU); g.clip(); g.fillStyle = P2.rg(g, R.x, R.y, 10, 130, ['rgba(24,120,66,.60)', 'rgba(8,56,30,.45)', 'rgba(2,20,10,.5)']); g.fillRect(R.x - 112, R.y - 112, 224, 224); g.strokeStyle = 'rgba(109,255,164,.20)'; g.lineWidth = 1.3; for (const r of [98, 72]) { g.beginPath(); g.arc(R.x, R.y, r, 0, TAU); g.stroke(); } P2.ticks(g, R.x, R.y, 92, 98, 0, 360, 60, 1.3, 'rgba(109,255,164,.34)'); P2.ticks(g, R.x, R.y, 84, 98, 0, 360, 12, 1.8, 'rgba(109,255,164,.45)'); g.fillStyle = 'rgba(0,10,4,.20)'; for (let y = -112; y < 112; y += 3) g.fillRect(R.x - 112, R.y + y, 224, 1); g.restore(); if (D.split) { P2.t(g, '转速 rpm', R.x - 51, R.y + 9, 17, LB); g.fillStyle = 'rgba(109,255,164,.4)'; g.fillRect(R.x - 1, R.y - 50, 1.5, 68); }
      ['P', 'R', 'N', 'D', 'M'].forEach((s, i) => P2.t(g, s, 619, 264 + i * 54.5, 26, 'rgba(36,21,9,.86)', IV)); ['2H', '4H', '4L'].forEach((s, i) => P2.t(g, s, 1301, 262 + i * 46, 22, 'rgba(36,21,9,.86)'));
      P2.icon(g, 'batt', 272, 612, 23, '#e8c98a'); P2.icon(g, 'fuel', 1648, 612, 23, '#e8c98a');
    },
    slow(g, D, S) {
      const n = S.nav(), e = D.soc, f = D.fuel, low = v => v != null && v <= 10, w = D.warn;
      if (D.limit) { const p = P2.xy(L.x, L.y, 177, sp(D.limit)); g.beginPath(); g.arc(p[0], p[1], 8, 0, TAU); g.fillStyle = '#b01c12'; g.fill(); g.strokeStyle = 'rgba(255,190,170,.6)'; g.lineWidth = 1.5; g.stroke(); }
      P2.drum(g, D.odo, L.x, 457, 6, 17, 20, {col: '#efe0bd', edge: '#120a05', f: F.cond});
      /* 液柱：左边电，右边油 */
      const tube = (x, k, c, r) => { const W = 172, q = Math.max(0, Math.min(1, (k || 0) / 100)) * W; if (q > 2) { P2.rr(g, r ? x + W - q : x, 603, q, 18, 8); g.fillStyle = P2.lg(g, 0, 603, 0, 621, [P2.mix(c, '#000000', .35), c, P2.mix(c, '#ffffff', .45), c, P2.mix(c, '#000000', .45)]); g.shadowColor = c; g.shadowBlur = 12; g.fill(); g.shadowBlur = 0; } g.fillStyle = 'rgba(255,255,255,.16)'; g.fillRect(x, 605, W, 2); g.fillStyle = 'rgba(0,0,0,.4)'; for (let i = 1; i < 4; i++) g.fillRect(x + W * i / 4 - .7, 603, 1.4, 18); };
      tube(326, e, low(e) ? '#ff3a26' : '#34e6a0'); tube(1422, f, low(f) ? '#ff3a26' : '#ff9a2c', 1); P2.t(g, P2.n(e) + '%', 587, 602, 22, low(e) ? RD : INK); P2.t(g, P2.n(D.ev) + ' km', 587, 621, 18, INK); 
      /* 方向盘加热的小牌子盖住油量牌的上半截，开着时两行并成一行 */
      if (D.steerHeat) P2.t(g, P2.n(f) + '%  ' + P2.n(D.dte) + ' km', 1333, 618, 19, low(f) ? RD : INK, {max: 122}); else { P2.t(g, P2.n(f) + '%', 1333, 602, 22, low(f) ? RD : INK); P2.t(g, P2.n(D.dte) + ' km', 1333, 621, 18, INK); }
      /* 四驱，下面是车报过的桥锁，两个字竖着写 */
      const on = (y, h) => { P2.rr(g, 1285, y - h / 2, 32, h, 4); g.fillStyle = '#1a0d05'; g.fill(); g.strokeStyle = AM; g.lineWidth = 1.6; g.stroke(); }; const i4 = ['2H', '4H', '4L'].indexOf(D.four); if (i4 >= 0) { on(262 + i4 * 46, 32); P2.t(g, D.four, 1301, 263 + i4 * 46, 23, AM, {glow: ['#ff7a10', 10]}); } D.locks.forEach((q, i) => { const y = 430 + i * 54; if (q[1]) on(y, 50); [q[0][0], '锁'].forEach((c, j) => P2.t(g, c, 1301, y - 10 + j * 22, 19, q[1] ? AM : 'rgba(36,21,9,.86)', q[1] ? {glow: ['#ff7a10', 10]} : null)); });
      /* 底下的荧光屏：左边怎么走（没有就写歌），右边模式和钟 */
      const Y = 611, bad = S.mapped && w.length; let x = 702; if (bad) { g.fillStyle = P2.flash('grim', w.join(), D.t) ? GR : '#38c878'; g.fillRect(692, 594, 316, 34); P2.t(g, w.slice(0, 3).join(' '), 850, Y, 23, '#03180b', {max: 304}); }
      else if (n) { P2.arrow(g, n.icon, x + 16, Y, 34, GR, {glow: [GR, 8]}); x += 42; x += P2.t(g, P2.far(n), x, Y, 34, GR, CR({a: 'l', glow: [GR, 8], max: 116})) + 12; P2.t(g, n.road, x, Y, 22, GR, {a: 'l', max: 1012 - x}); }
      else if (D.title) { P2.icon(g, 'note', x + 10, Y, 24, GR); P2.t(g, D.title, x + 32, 601, 21, GR, {a: 'l', max: 276, glow: [GR, 6]}); P2.t(g, D.artist, x + 32, 623, 17, DIM, {a: 'l', max: 276}); }
      else P2.t(g, '总续航 ' + P2.n(D.range) + ' km', x, Y, 23, GR, {a: 'l', max: 300, glow: [GR, 6]});
      P2.t(g, D.clock, 1222, Y, 40, GR, CR({a: 'r', glow: [GR, 8], max: 92})); if (other(D, n)) { P2.t(g, D.title, 1120, 601, 19, GR, {a: 'r', max: 200}); P2.t(g, D.artist, 1120, 623, 17, DIM, {a: 'r', max: 200}); } else { P2.t(g, (D.mode || '--') + ' ' + (D.hyb || '--'), 1120, 601, 21, GR, {a: 'r', max: 200}); P2.t(g, '本次 ' + P2.n(D.trip, 1) + '  ' + D.air, 1120, 623, 17, DIM, {a: 'r', max: 210}); }
      g.fillStyle = 'rgba(0,14,6,.30)'; for (let y = 588; y < 634; y += 3) g.fillRect(687, y, 546, 1);
      thermo(g, D.temps[0], 1177); thermo(g, D.temps[1], 1239); if (D.temps[2]) tab(g, D.temps[2]);
      if (!S.mapped) w.slice(0, 3).forEach((q, k) => paper(g, q, 684 + k * 74, 122, [-.018, .014, -.006][k]));
    },
    fast: [
      {box: [203, 180, 384, 384], key: D => D.kmh + (D.over ? '!' : '') + P2.step(sp(D.spdF), .25), draw(g, D, S) { tubes(g, D.kmh.length > 2 ? D.kmh.slice(-3) : (' ' + D.kmh).slice(-3).padStart(3), D.over); pin(g, L, S.sweep > 0 ? A0 + (A1 - A0) * S.sweep : sp(D.spdF)); }},
      /* 挡杆：黑铁牌滑到那一格，字是亮的 */
      {box: [589, 227, 60, 292], key: D => { const i = 'PRNDM'.indexOf(D.gear || '?'); if (i < 0) { lever = -1; return ''; } lever = lever < 0 || Math.abs(lever - i) < .02 ? i : i + (lever - i) * Math.exp(-D.dt / .09); return D.gear + D.gearN + lever.toFixed(2); }, draw(g, D) {
        g.translate(589, 227 + lever * 54.5); P2.rr(g, 9, 10, 42, 54, 6); g.fillStyle = P2.lg(g, 0, 10, 0, 64, ['#3a2414', '#140a05', '#2a190d']); g.fill(); g.strokeStyle = '#d99a3c'; g.lineWidth = 2; g.stroke(); const m = D.gear === 'R' ? '#ff5a3a' : '#ffbe50'; P2.t(g, D.gear, D.gearN ? 24 : 30, 38, 34, m, {f: F.cond, glow: [m, 12]}); if (D.gearN) P2.t(g, D.gearN, 41, 45, 21, m);
      }},
      P2.strip({box: [700, 524, 520, 40], col: INK, dm: INK, size: 25, small: 18, on: (D, S) => !S.mapped, bg(g) { g.drawImage(P2.spr('grS', 1, 520, 40, sheet), 700, 524); }})
    ].concat(P2.dial({x: R.x, y: R.y, r: 190, lit: (g, a, b, q) => P2.arc(g, R.x, R.y, 181, a, b, 8, q.neg ? '#12806a' : q.hot ? RD : 'rgba(36,21,9,.62)'), pin: (g, a) => pin(g, R, a),
      one(g, D, q) { P2.rich(g, q[0] + ' ' + D.pw.u, R.x, R.y - 22, 72, q[2] ? LM : GR, {num: C, zh: C, small: 34}); P2.t(g, q[1], R.x, R.y + 18, 19, q[2] ? LM : LB); },
      rp(g, D) { P2.num(g, D.rp.text, R.x - 51, R.y - 24, 56, GR, C); }, el(g, D, q) { P2.num(g, q[0], R.x + 51, R.y - 24, 56, q[2] ? LM : GR, CR({tab: 2})); P2.t(g, q[1] + ' kW', R.x + 51, R.y + 9, 17, q[2] ? LM : LB); },
      more: [[R.x - 84, R.y + 32, 168, 36], (g, f) => P2.rich(g, f.join(' '), R.x, R.y + 50, 34, GR, {num: C, zh: {}, dm: LB, small: 18, max: 158, tab: '-88'})]
    }))
  });
  /* 辉光管。光晕费时间，每个数字存一张小图 */
  function tubes(g, s, hot) {
    const c = hot ? '#ff4028' : '#ff7e22', d = hot ? '#ffd0c0' : '#ffe9c4'; for (let i = 0; i < 3; i++) if (s[i] !== ' ') g.drawImage(P2.spr('grN' + s[i] + (hot ? 'h' : ''), 1, 84, 144, q => { q.translate(21, 26); q.scale(.75, .92); q.lineCap = q.lineJoin = 'round'; const p = new Path2D(DIG[s[i]]); q.shadowColor = c; q.shadowBlur = 24; q.strokeStyle = c; q.lineWidth = 11; q.stroke(p); q.stroke(p); q.shadowBlur = 0; q.strokeStyle = d; q.lineWidth = 5.4; q.stroke(p); }), 289 + i * 64, 300);
  }
  /* 短指针，走在象牙圈上 */
  const pin = (g, c, a) => P2.needle(g, 'grP', c.x, c.y, a, 184, 40, 1, q => {
    P2.poly(q, [[-6, -120], [6, -120], [2, -181], [-2, -181]]); q.fillStyle = 'rgba(0,0,0,.38)'; q.save(); q.translate(4, 4); q.fill(); q.restore(); q.fillStyle = '#160c07'; q.fill(); P2.poly(q, [[-3.2, -146], [3.2, -146], [1.4, -181], [-1.4, -181]]); q.fillStyle = '#d0260f'; q.fill();
  });
  /* 右边小窗前挂的温度计：象牙牌、铜边，液柱照温度高低 */
  function thermo(g, q, x) {
    g.drawImage(P2.spr('grT' + q.name, 1, 76, 196, c => {
      c.translate(38, 8); c.shadowColor = 'rgba(0,0,0,.65)'; c.shadowBlur = 8; c.shadowOffsetY = 3; P2.rr(c, -29, 0, 58, 176, 7); c.fillStyle = P2.lg(c, -29, 0, 29, 176, ['#e9d5a4', '#d8bd84', '#b98f50']); c.fill(); c.shadowColor = 'transparent'; c.lineWidth = 3; c.strokeStyle = P2.lg(c, 0, 0, 0, 176, ['#f2c46a', '#8a5a1e', '#d99a3c']); c.stroke(); P2.t(c, q.name, 0, 17, 17, INK, {max: 50});
      c.strokeStyle = 'rgba(36,21,9,.75)'; c.lineWidth = 1.4; c.beginPath(); for (let i = 0; i <= 8; i++) { const y = 36 + i * 11; c.moveTo(-9, y); c.lineTo(i % 4 ? -14 : -19, y); c.moveTo(9, y); c.lineTo(i % 4 ? 14 : 19, y); } c.stroke(); c.fillStyle = '#2a160a'; P2.rr(c, -6, 31, 12, 100, 6); c.fill(); c.beginPath(); c.arc(0, 133, 10, 0, TAU); c.fill();
    }), x - 38, 238);
    const c = P2.heat(q, '#c8441c'), h = q.v == null ? 0 : 6 + 88 * q.k; g.save(); g.translate(x, 246); if (q.v != null) { g.shadowColor = c; g.shadowBlur = q.lv ? 10 : 4; g.fillStyle = c; g.beginPath(); g.arc(0, 133, 7, 0, TAU); g.fill(); P2.rr(g, -3, 130 - h, 6, h, 3); g.fill(); g.shadowBlur = 0; g.fillStyle = 'rgba(255,255,255,.45)'; g.fillRect(-2, 132 - h, 1.5, Math.max(0, h - 4)); } P2.t(g, q.t, 2, 160, 24, P2.heat(q, INK, 1), IV); g.restore();
  }
  /* 温度计上头的小牌：小电瓶，车报了才有 */
  function tab(g, q) {
    g.drawImage(P2.spr('grV', 1, 136, 42, c => { c.translate(6, 5); c.shadowColor = 'rgba(0,0,0,.65)'; c.shadowBlur = 7; c.shadowOffsetY = 2; P2.rr(c, 0, 0, 124, 28, 6); c.fillStyle = P2.lg(c, 0, 0, 124, 0, ['#e9d5a4', '#d8bd84', '#b98f50']); c.fill(); c.shadowColor = 'transparent'; c.lineWidth = 2.4; c.strokeStyle = P2.lg(c, 0, 0, 0, 28, ['#f2c46a', '#8a5a1e', '#d99a3c']); c.stroke(); }), 1140, 203);
    P2.temps(g, [q], 1208, 223, 20, {col: INK, dm: INK, num: IV, small: 16, paper: 1, max: 112});
  }
  /* 横着的羊皮纸条，毛边 */
  function sheet(q) {
    const r = i => { const v = Math.sin(i * 91.7) * 437.5; return v - Math.floor(v); }; q.beginPath(); for (let i = 0; i <= 40; i++) q.lineTo(6 + 508 * i / 40, 3 + r(i) * 2.4); for (let i = 1; i < 6; i++) q.lineTo(514 + (r(i + 50) - .5) * 8, 3 + 34 * i / 6); for (let i = 40; i >= 0; i--) q.lineTo(6 + 508 * i / 40, 37 - r(i + 60) * 2.4); for (let i = 5; i > 0; i--) q.lineTo(6 + (r(i + 110) - .5) * 8, 3 + 34 * i / 6); q.closePath();
    q.fillStyle = P2.lg(q, 0, 0, 520, 0, ['#c9a866', '#e6d09c', '#e9d5a4', '#dfc68e', '#b98f50']); q.fill(); q.strokeStyle = 'rgba(92,52,16,.6)'; q.lineWidth = 1.4; q.stroke();
  }
  /* 羊皮纸条，火漆封口，竖着写提醒 */
  function paper(g, s, x, y, a) {
    const n = Math.min(11, s.length), h = 74 + n * 29, c = P2.spr('grO' + s, 1, 90, h + 20, q => {
      const r = i => { const v = Math.sin(i * 91.7 + s.length * 7) * 437.5; return v - Math.floor(v); }; q.translate(45, 6); q.beginPath(); q.moveTo(-27, 22); q.lineTo(27, 22); for (let i = 0; i <= 12; i++) q.lineTo(27 + (r(i) - .6) * 4, 22 + (h - 34) * i / 12); for (let i = 0; i <= 7; i++) q.lineTo(27 - 54 * i / 7, h - 12 + (r(i + 20) - .3) * 14); for (let i = 12; i >= 0; i--) q.lineTo(-27 + (r(i + 40) - .4) * 4, 22 + (h - 34) * i / 12); q.closePath();
      q.shadowColor = 'rgba(0,0,0,.7)'; q.shadowBlur = 9; q.shadowOffsetY = 4; q.fillStyle = P2.lg(q, -27, 0, 27, h, ['#e9d5a4', '#dcc28a', '#c9a866', '#a87d42']); q.fill(); q.shadowColor = 'transparent'; q.strokeStyle = 'rgba(92,52,16,.55)'; q.lineWidth = 1.6; q.stroke();
      for (let i = 0; i < n; i++) P2.t(q, s[i], 0, 66 + i * 29, 27, '#7c0f08', {f: F.song});
      q.fillStyle = P2.rg(q, -5, 16, 2, 26, ['#ff6a4e', '#c01e10', '#6a0a06']); q.beginPath(); for (let i = 0; i <= 18; i++) { const b = i / 18 * TAU, u = 20 + 3 * Math.sin(b * 5 + 1) + 1.6 * Math.sin(b * 8); q.lineTo(u * Math.cos(b), 22 + u * Math.sin(b)); } q.closePath(); q.fill(); q.strokeStyle = 'rgba(60,4,2,.65)'; q.lineWidth = 2; q.beginPath(); q.arc(0, 22, 12.5, 0, TAU); q.stroke(); P2.t(q, '!', 0, 23, 21, '#ffd9c6');
    });
    g.save(); g.translate(x, y); g.rotate(a); g.drawImage(c, -45, -6); g.restore();
  }
})();
