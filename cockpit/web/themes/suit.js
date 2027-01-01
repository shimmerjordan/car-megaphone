/* 机甲舱：坐在大机器人的驾驶舱里往外看。四周是一块块拼起来的全景屏，屏里是傍晚架在半空的路和亮着灯的楼。
   中间一把俯仰梯，照真的坡度和侧倾动；有提醒时换成红牌 */
'use strict';
(function () {
  const MT = '#dcfff4', M2 = 'rgba(196,255,236,.78)', M3 = 'rgba(196,255,236,.30)', AM = '#ffb640', RD = '#ff4a3a', BL = '#74d2ff', GN = '#7dffb8', K = 'rgba(3,9,16,.86)', H = {f: F.hex}, T = {line: [K, 4]}, L = o => Object.assign({}, T, o), N = o => Object.assign({}, H, T, o);
  /* 全景屏的接缝：竖的在 195、640、1280、1725，横的两条是弧线。中间那块正好是地图窗 */
  const arch = (x, k) => 290 + k * Math.sqrt(1 + Math.pow((x - 960) / 880, 2)), pane = (g, a, b, d) => { g.beginPath(); for (let i = 0; i < 18; i++) { const j = i < 9 ? i : 17 - i, x = a + (b - a) * j / 8; g[i ? 'lineTo' : 'moveTo'](x, i < 9 ? arch(x, -160) + d : arch(x, 280) - d); } g.closePath(); };
  Theme('suit', {
    name: '机甲舱', tip: '全景驾驶舱，带坡度和侧倾', color: '#7fe8d0', window: {x: 640, y: 130, w: 640, h: 440},
    need: ['tilt', 'gps'], loop: 1, wall: {pic: 'wall.webp', over: 0},
    key: D => P2.key(D) + '|' + D.title + '|' + D.nav.cur + '|' + JSON.stringify(D.doors) + '|' + P2.flash('suit', D.warn.join(), D.t) + '|' + other(D),
    /* 左右两块屏压暗一点，字才看得清；往下淡掉，不盖住操纵杆 */
    base(g, D, S) {
      for (const q of [[199, 636], [1721, 1284]]) { const c = P2.spr('suB' + q[0], 1, 460, 620, c => { c.translate(-Math.min(q[0], q[1]) + 4, 0); pane(c, q[0], q[1], 4); c.fillStyle = P2.lg(c, q[0], 0, q[1], 0, ['rgba(3,8,20,.62)', [.7, 'rgba(3,8,20,.60)'], 'rgba(3,8,20,.46)']); c.fill(); pane(c, q[0] + (q[1] > q[0] ? 9 : -9), q[1] + (q[1] > q[0] ? -9 : 9), 13); c.strokeStyle = 'rgba(196,255,236,.26)'; c.lineWidth = 1.5; c.stroke(); c.globalCompositeOperation = 'destination-in'; c.fillStyle = P2.lg(c, 0, 0, 0, 620, ['#000', [.75, '#000'], [.84, 'rgba(0,0,0,0)'], 'rgba(0,0,0,0)']); c.fillRect(0, 0, 2000, 620); }); g.drawImage(c, Math.min(q[0], q[1]) - 4, 0); }
      g.fillStyle = M3; g.fillRect(402, 238, 202, 1.5); g.fillRect(1304, 238, 280, 1.5);
    },
    slow(g, D, S) {
      const n = S.nav(), m = S.mapped, w = D.warn, e = D.soc, f = D.fuel, low = v => v != null && v <= 10, on = P2.flash('suit', w.join(), D.t);
      /* 左屏：里程、自己的车、挡位灯 */
      P2.t(g, '总里程', 402, 188, 18, M2, L({a: 'l'})); P2.t(g, P2.n(D.odo) + ' km', 604, 188, 23, MT, N({a: 'r', max: 134})); P2.t(g, '本次', 402, 218, 18, M2, L({a: 'l'})); P2.t(g, P2.n(D.trip, 1) + ' km', 604, 218, 23, MT, N({a: 'r', max: 134}));
      P2.t(g, D.acc.on ? '巡航 ' + P2.n(D.acc.set) : '车速', 402, 257, 18, D.acc.on ? BL : M2, L({a: 'l'})); P2.t(g, 'km/h', 604, 257, 19, M2, N({a: 'r'})); suv(g, 286, 352, D);
      ['P', 'R', 'N', 'D', 'M'].forEach((q, i) => { const x = 402 + i * 41, h = q === D.gear, c = q === 'R' ? RD : AM; P2.poly(g, [[x + 5, 416], [x + 38, 416], [x + 33, 454], [x, 454]]); g.fillStyle = h ? c : 'rgba(6,20,26,.62)'; g.fill(); g.strokeStyle = h ? c : M3; g.lineWidth = 1.4; g.stroke(); P2.t(g, q + (h && D.gearN ? D.gearN : ''), x + 19, 436, 26, h ? '#1c1000' : M2, H); });
      /* 右屏：钟、电和油两排弹夹、模式 */
      const cw = P2.t(g, D.clock, 1304, 204, 46, MT, N({a: 'l'})); P2.t(g, D.air, 1304 + cw + 18, 208, 24, M2, N({a: 'l', max: 110}));
      [['电', e, D.ev, '#7dffb8', 420], ['油', f, D.dte, '#ffc65c', 452]].forEach(q => { const b = low(q[1]) ? RD : q[3]; P2.t(g, q[0], 1304, q[4], 21, b, L({a: 'l'})); P2.bar(g, 1332, q[4] - 9, 106, 17, (q[1] || 0) / 100, b, 'rgba(196,255,236,.16)', {segs: 14, gap: 2.4, skew: 5}); P2.t(g, P2.n(q[1]) + '%', 1502, q[4], 22, low(q[1]) ? RD : MT, N({a: 'r', max: 56})); P2.t(g, P2.n(q[2]) + ' km', 1584, q[4], 20, M2, N({a: 'r', max: 78})); });
      D.temps.map(q => [q.name, q.v, P2.heat(q, 0), q.t]).concat([['模式', D.mode], ['驱动', D.four], ['动力', D.hyb]]).forEach((q, i) => { const y = 278 + i * 36; g.fillStyle = 'rgba(6,20,26,.55)'; g.fillRect(1598, y - 15, 112, 30); g.fillStyle = q[2] || (q[1] == null ? M3 : BL); g.fillRect(1598, y - 15, 3, 30); const v = q[3] || q[1] || '--', k = v.length > 5 ? 2 : 0; P2.t(g, q[0], 1607, y, 17 - k, q[2] || M2, {a: 'l'}); P2.t(g, v, 1705, y, 20 - k, q[2] || MT, N({a: 'r', max: k ? 48 : 58, line: null})); });
      /* 仪表罩上的横屏：先提醒，再怎么走 */
      const Y = 617, box = c => { g.fillStyle = c; g.fillRect(699, 598, 522, 38); }; if (w.length && m) { box(on ? RD : 'rgba(255,74,58,.28)'); P2.icon(g, 'warn', 724, Y, 28, on ? '#fff' : RD); P2.t(g, w.slice(0, 3).join('  '), 966, Y, 26, '#fff', {max: 450}); }
      else if (n) { P2.arrow(g, n.icon, 724, Y, 36, AM); const x = 752 + P2.t(g, P2.far(n), 752, Y, 31, AM, Object.assign({a: 'l', max: 130}, H)) + 14; P2.t(g, n.road, x, Y, 25, MT, {a: 'l', max: 1060 - x}); if (n.icon !== 'rear') { P2.t(g, other(D) ? D.title : D.nav.left != null ? '剩余 ' + P2.dist(D.nav.left) : D.nav.cur, 1212, Y, 20, M2, {a: 'r', max: 136}); } }
      else if (!rest(D, S)) { P2.t(g, '总续航 ' + P2.n(D.range) + ' km', 712, Y, 26, MT, {a: 'l', max: 250}); if (D.title) { P2.icon(g, 'note', 1000, Y, 22, M2); P2.t(g, D.title, 1212, Y, 21, M2, {a: 'r', max: 190}); } }
      if (m) return;
      /* 提醒：中间一块红牌 */
      w.slice(0, 3).forEach((q, i) => { const y = 214 + i * 44; P2.poly(g, [[838, y - 19], [1094, y - 19], [1082, y + 19], [826, y + 19]]); g.fillStyle = on ? 'rgba(255,52,38,.92)' : 'rgba(120,16,12,.88)'; g.fill(); g.strokeStyle = '#ff8a7c'; g.lineWidth = 1.6; g.stroke(); P2.icon(g, 'warn', 854, y, 26, '#fff'); P2.t(g, q, 972, y + 1, 26, '#fff', {max: 200}); });
    },
    fast: [
      /* 朝哪边开 */
      {box: [770, 138, 380, 52], key: (D, S) => S.mapped || D.heading == null ? '' : P2.step(D.heading, .25) + '°', draw(g, D) { P2.poly(g, [[784, 140], [1136, 140], [1120, 188], [800, 188]]); g.fillStyle = 'rgba(3,8,20,.62)'; g.fill(); g.strokeStyle = M3; g.lineWidth = 1.5; g.stroke(); P2.compass(g, D, 960, 163, 300, MT, AM, N({size: 20, line: null})); }},
      {box: [715, 140, 490, 310], key: (D, S) => S.mapped || D.warn.length ? '' : D.tilt ? P2.step(D.pitchF, .25) + '|' + P2.step(D.rollF, .5) : '+', draw: ladder},
      {box: [380, 262, 248, 140], key: D => D.kmh + (D.over ? '!' : ''), draw(g, D) { P2.t(g, D.kmh, 504, 334, 126, D.over ? RD : MT, N({max: 212, line: [K, 8]})); }},
      {box: [1296, 252, 296, 120], key: D => D.split ? '' : [P2.pw(D), P2.step(D.pw.on ? D.pw.k : 0, 1 / 200)].join(), draw: push},
      {box: [1296, 244, 296, 56], key: D => D.split ? D.rp.text + ',' + P2.step(D.rp.k, 1 / 280) : '', draw: (g, D, S) => line(g, 265, [D.rp.text, '转速'], 'rpm', 0, Math.max(D.rp.k, S.sweep), D.rp.k > 5 / 6)},
      {box: [1296, 300, 296, 58], key: D => D.split ? P2.el(D) + ',' + P2.step(D.el.k, 1 / 190) : '', draw: (g, D, S) => line(g, 321, P2.el(D), 'kW', 1 / 3, S.sweep || D.el.k, D.el.k > .9)},
      {box: [1296, 366, 296, 34], key: D => (P2.facts(D)[0] || []).join(), draw(g, D) { const f = P2.facts(D)[0]; P2.t(g, f[0], 1304, 384, 20, MT, L({a: 'l'})); P2.rich(g, (f[1] + ' ' + f[2]).trim(), 1584, 383, 30, MT, {a: 'r', num: H, zh: H, line: [K, 5], small: 20}); }},
      P2.strip({box: [699, 598, 522, 38], col: MT, size: 25, small: 18, num: H, zh: {}, on: (D, S) => rest(D, S)}),
      {box: [699, 598, 522, 38], key: (D, S) => S.boot < 1 ? 'b' + S.boot.toFixed(2) : '', draw(g, D, S) { g.fillStyle = '#04100f'; g.fillRect(699, 598, 522, 38); g.fillStyle = 'rgba(125,255,216,.34)'; g.fillRect(699, 598, 522 * S.boot, 38); P2.t(g, '自检 ' + Math.round(S.boot * 100) + '%', 960, 617, 25, MT); }}
    ]
  });
  /* 又有导航又有歌时，同一个位置六秒换一次；停着不换 */
  const other = D => D.nav.on && D.title && D.real > 1 ? Math.floor(D.t / 6) % 2 : 0;
  /* 停着又没有导航时，横屏上写电用到哪去了 */
  const rest = (D, S) => D.pw.id === 'use' && D.us.on && !S.nav() && !(S.mapped && D.warn.length);
  /* 推力：一格一格的条，从零往右推，往左是在充电。z 是零在几成的地方 */
  function gauge(g, y, h, z, k, hot) {
    const X = 1304, W = 280, o = X + W * z, x = o + (k < 0 ? k * W * z : k * W * (1 - z)); g.fillStyle = 'rgba(4,14,20,.66)'; g.fillRect(X, y, W, h + 4); g.fillStyle = k < 0 ? GN : hot ? RD : AM; g.fillRect(Math.min(o, x), y + 2, Math.abs(x - o), h); g.fillStyle = '#fff'; g.fillRect(x - 2, y - 2, 4, h + 8); g.fillStyle = 'rgba(3,9,16,.8)'; for (let i = 1; i < 20; i++) g.fillRect(X + W * i / 20 - 1, y + 2, 2, h); if (z) { g.fillStyle = MT; g.fillRect(o - 1, y - 3, 2, h + 10); }
  }
  /* 混动时两行，一行一条：名字、数、单位，下面是条 */
  function line(g, y, q, u, z, k, hot) { const c = q[2] ? GN : MT; P2.t(g, q[1], 1304, y, 20, c, L({a: 'l'})); P2.num(g, q[0], 1530, y - 1, 37, c, N({a: 'r', line: [K, 5]})); P2.t(g, u, 1538, y + 3, 22, c, N({a: 'l'})); gauge(g, y + 21, 9, z, k, hot); }
  function push(g, D, S) {
    const p = D.pw, q = P2.pw(D), c = q[2] ? GN : MT; P2.t(g, q[1], 1304, 281, 22, c, L({a: 'l', max: 110})); P2.num(g, q[0], 1530, 300, p.id === 'rpm' ? 54 : 64, c, N({a: 'r', line: [K, 6]})); P2.t(g, p.u, 1538, 313, 24, c, N({a: 'l'})); gauge(g, 342, 18, .3, S.sweep > 0 ? S.sweep : p.on ? p.k : 0, p.k > .8);
  }
  /* 俯仰梯：中间一把细尺，跟着真的坡度和侧倾动 */
  function ladder(g, D) {
    const ln = f => { for (const q of [[K, 4.5], ['rgba(220,255,244,.80)', 1.8]]) { g.strokeStyle = q[0]; g.lineWidth = q[1]; g.beginPath(); f(); g.stroke(); } };
    g.save(); g.translate(960, 290); ln(() => { g.moveTo(-14, 0); g.lineTo(-5, 0); g.moveTo(5, 0); g.lineTo(14, 0); g.moveTo(0, -14); g.lineTo(0, -5); g.moveTo(0, 5); g.lineTo(0, 14); });
    if (D.tilt) { g.rotate(-D.rollF * RAD); const y0 = D.pitchF * 9; ln(() => { for (let a = -10; a <= 10; a += 10) { const y = y0 - a * 9, w = a ? 34 : 74; if (y < -110 || y > 130) continue; for (const s of [-1, 1]) { g.moveTo(s * 92, y + (a > 0 ? 7 : a < 0 ? -7 : 0)); g.lineTo(s * 92, y); g.lineTo(s * (92 + w), y); } } }); P2.t(g, (D.pitch > 0 ? '+' : '') + Math.round(D.pitchF || 0) + '°', 196, y0, 21, MT, N({max: 60})); }
    g.restore();
  }
  /* 自己这辆车，从上往下看：胎压、开着的门、桥锁 */
  function suv(g, x, y, D) {
    const o = D.doors, off = D.lockF || D.lockR || D.four === '4L'; g.save(); g.translate(x, y); g.lineJoin = 'round'; D.tyre.forEach((q, i) => { const s = i % 2 ? 1 : -1, v = i < 2 ? -42 : 42; P2.rr(g, s * 33 - 5, v - 13, 10, 26, 3); g.fillStyle = q.bad ? RD : M2; g.fill(); P2.t(g, q.p == null ? '--' : q.p.toFixed(1), s * 45, v, 23, q.bad ? RD : MT, N({a: s > 0 ? 'l' : 'r'})); });
    P2.poly(g, [[-22, -78], [22, -78], [29, -68], [31, -30], [31, 58], [27, 72], [-27, 72], [-31, 58], [-31, -30], [-29, -68]]); g.fillStyle = 'rgba(10,30,36,.80)'; g.fill(); g.strokeStyle = M2; g.lineWidth = 2; g.stroke(); g.strokeStyle = M3; g.lineWidth = 1.5; g.beginPath(); g.moveTo(-16, -72); g.lineTo(-14, -40); g.moveTo(16, -72); g.lineTo(14, -40); g.moveTo(-23, -14); g.lineTo(-23, 50); g.moveTo(23, -14); g.lineTo(23, 50); g.stroke(); P2.poly(g, [[-25, -38], [25, -38], [21, -18], [-21, -18]]); g.fillStyle = 'rgba(125,255,216,.26)'; g.fill(); P2.poly(g, [[-21, 54], [21, 54], [24, 64], [-24, 64]]); g.fill();
    P2.rr(g, -15, 73, 30, 11, 4); g.fillStyle = o.tail ? RD : 'rgba(125,255,216,.30)'; g.fill(); if (o.hood) { P2.poly(g, [[-21, -76], [21, -76], [25, -42], [-25, -42]]); g.fillStyle = 'rgba(255,74,58,.75)'; g.fill(); } if (o.tail) { P2.poly(g, [[-26, 70], [26, 70], [30, 92], [-30, 92]]); g.strokeStyle = RD; g.lineWidth = 3; g.stroke(); }
    [['doorFL', -1, -16], ['doorFR', 1, -16], ['doorRL', -1, 18], ['doorRR', 1, 18]].forEach(q => { if (!o[q[0]]) return; g.strokeStyle = RD; g.lineWidth = 5; g.lineCap = 'round'; g.beginPath(); g.moveTo(q[1] * 31, q[2]); g.lineTo(q[1] * 54, q[2] + 20); g.stroke(); });
    if (off || D.off) [[-42, D.lockF], [42, D.lockR]].forEach(q => { if (q[1] == null) return; g.beginPath(); g.arc(0, q[0], 7, 0, TAU); g.fillStyle = q[1] ? AM : 'rgba(3,9,16,.8)'; g.fill(); g.strokeStyle = q[1] ? AM : M2; g.lineWidth = 1.8; g.stroke(); }); g.restore();
  }
})();
