/* 国风：玉盘鎏金、水墨远山，挡位用毛笔字 */
'use strict';
(function () {
  const L = [383, 356], R = [1531, 356], A0 = -135, A1 = 135, T1 = P2.rpA(1), T2 = P2.elA(1), GD = '#e8c46a', GL = '#fff0c2', LG = '#a8f0cc', IV = '#f3ead2', DM = '#a9b8a6', RD = '#d8452f', S7 = {f: F.song, w: 700}, B = {f: F.brush, w: 400}, C = {f: F.rom};
  const spd = v => A0 + Math.min(200, v) / 200 * 270, green = c => c ? LG : '#fff6dc', locks = D => D.off || D.four === '4L', SG = {f: F.song}, WORD = {P: '驻', R: '退', N: '空', D: '行', M: '手'};
  const needle = (g, id, c, a) => P2.needle(g, id, c[0], c[1], a, 180, 60, 'n', q => { q.shadowColor = 'rgba(0,0,0,.6)'; q.shadowBlur = 9; q.shadowOffsetX = 4; q.shadowOffsetY = 5; q.fillStyle = P2.lg(q, -6, 0, 6, 0, ['#8a5f1e', '#fff3c4', '#b9852e']); q.beginPath(); q.moveTo(0, -178); q.lineTo(4.5, -150); q.quadraticCurveTo(11, -140, 4, -130); q.lineTo(5, -114); q.lineTo(-5, -114); q.lineTo(-4, -130); q.quadraticCurveTo(-11, -140, -4.5, -150); q.closePath(); q.fill(); q.shadowColor = 'transparent'; q.fillStyle = RD; q.beginPath(); q.arc(0, -140, 3.4, 0, TAU); q.fill(); });
  const seal = (g, t, x, y) => { P2.rr(g, x - 13, y - 13, 26, 26, 4); g.fillStyle = '#b5301f'; g.fill(); g.strokeStyle = 'rgba(255,220,190,.7)'; g.lineWidth = 1; P2.rr(g, x - 10.5, y - 10.5, 21, 21, 2.5); g.stroke(); P2.t(g, t, x, y + .5, 17, '#ffe9d2', S7); };
  /* 竖着挂的小牌，水温、变速箱油温各一块 */
  const plaque = (g, q, x) => { const n = q.name.length, y = 226, [v, u] = q.t.split(' '), h = u ? 15 : 0; P2.rr(g, x - 24, y, 48, 50 + n * 20 + h, 5); g.fillStyle = 'rgba(10,22,26,.74)'; g.fill(); g.strokeStyle = P2.heat(q, GD); g.lineWidth = 1.4; g.stroke(); P2.rr(g, x - 20.5, y + 3.5, 41, 43 + n * 20 + h, 3); g.strokeStyle = 'rgba(232,196,106,.35)'; g.lineWidth = 1; g.stroke(); for (let i = 0; i < n; i++) P2.t(g, q.name[i], x, y + 20 + i * 20, 17, P2.heat(q, IV), S7); P2.t(g, v, x + (u ? 0 : 2), y + 30 + n * 20, 21, P2.heat(q, GL), Object.assign({max: 36}, C)); if (u) P2.t(g, u, x, y + 47 + n * 20, 15, P2.heat(q, GL), C); };
  Theme('jade', {
    name: '国风', tip: '玉盘鎏金、水墨远山，挡位用毛笔字', color: '#3f9c78', frame: 'frame.webp', loop: 1, scene: {x: 457, y: 120, w: 1000, h: 470}, window: {x: 606, y: 138, w: 702, h: 430},
    need: ['tilt', 'gps'],
    car: {box: [733, 262, 448, 306], look: {sky: '#54708c', hor: '#c9d6d6', gnd: '#2a3a3e', key: '#fff2d2', keyDir: [.45, .6, .5], box: .8, shadow: .9}, cam: {yaw: .42, pitch: .105, fov: .323, hor: .3536}},
    base(g, D) {
      for (const [c, n, k, a, e] of (D.split ? [[L, 30, 5, A0, T1], [L, 30, 5, A1, T2]] : [[L, 35, 5, A0, A1]]).concat([[R, 40, 4, A0, A1]])) { P2.ticks(g, c[0], c[1], 170, 178, a, e, n, 1.4, 'rgba(255,240,194,.55)', k); P2.arc(g, c[0], c[1], 180, a, e, 1.4, 'rgba(255,240,194,.6)'); P2.ticks(g, c[0], c[1], 165, 180, a, e, n / k, 2.6, GL); }
      const o = {f: F.rom, glow: ['rgba(0,30,20,.9)', 5]}; P2.marks(g, D, L[0], L[1], 145, 20, [GL, '#b9f0cf', '#ffb39a'], o); P2.nums(g, R[0], R[1], 145, A0, A1, [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200], 20, i => i > 5 ? '#ffb39a' : GL, o);
      P2.t(g, '公里每时', 1531, 492, 17, GL, S7); g.fillStyle = 'rgba(5,24,20,.55)'; for (const c of [L, R]) { g.beginPath(); g.arc(c[0], c[1], 106, 0, TAU); g.fill(); }
      if (D.split) { P2.t(g, '转速 rpm', 332, 396, 17, IV, SG); g.fillStyle = 'rgba(232,196,106,.6)'; g.fillRect(382, 352, 1.4, 50); }
    },
    slow(g, D, S) {
      const m = S.mapped, q = D.gear; P2.t(g, q ? WORD[q] || q : '--', 378, 304, 66, q === 'R' ? '#ffb39a' : IV, B); P2.t(g, q ? q + (D.gearN || '') : '', 432, 290, 25, GD, C); P2.t(g, [D.mode, D.four, D.hyb].filter(Boolean).join(' · ') || '--', 383, 492, 17, GL, {f: F.song, max: 110});
      if (D.limit) P2.limit(g, D.limit, 1531, 281, 19); P2.t(g, '总程 ' + P2.n(D.odo), 1531, 402, 16, IV, {f: F.song, max: 150}); P2.t(g, '此行 ' + P2.n(D.trip, 1), 1531, 425, 15, '#9fdcbc', {f: F.song, max: 130});
      const n = S.nav(); if (!m) { if (n) { g.fillStyle = P2.lg(g, 646, 0, 1268, 0, ['rgba(10,22,26,0)', [.2, 'rgba(10,22,26,.74)'], [.8, 'rgba(10,22,26,.74)'], 'rgba(10,22,26,0)']); g.fillRect(646, 150, 622, 50); g.fillStyle = P2.lg(g, 646, 0, 1268, 0, ['rgba(232,196,106,0)', GD, 'rgba(232,196,106,0)']); g.fillRect(646, 200, 622, 1.4); g.fillRect(646, 149, 622, 1.4); P2.arrow(g, n.icon, 802, 174, 36, GD); P2.t(g, P2.far(n), 830, 175, 27, IV, {f: F.song, a: 'l'}); P2.t(g, n.road, 944, 175, 25, IV, {f: F.song, a: 'l', max: 230}); }
        const o = {f: F.song, w: 700}; if (locks(D)) { D.locks.forEach((k, i) => { const x = 680 + i * 86; P2.rr(g, x - 38, 516, 76, 32, 5); g.fillStyle = k[1] ? '#b5301f' : 'rgba(10,22,26,.6)'; g.fill(); g.strokeStyle = GD; g.lineWidth = 1.4; g.stroke(); P2.t(g, k[0], x, 533, 19, IV, o); }); P2.t(g, '海拔 ' + P2.n(D.alt), 1280, 532, 18, IV, {f: F.song, a: 'r'}); } else P2.tyres(g, D, 1222, 508, {col: '#f3ead2', size: 17, h: 32, f: F.rom, line: 'rgba(243,234,210,.55)'}); }
      D.temps.forEach((q, i) => plaque(g, q, [652, 1262, 706][i]));
      g.globalAlpha = D.live ? 1 : .6; const f = D.fuel, e = D.soc, bar = (x, k, c) => { P2.bar(g, x, 613, 128, 9, k, P2.lg(g, x, 0, x + 128, 0, c), 'rgba(255,240,194,.16)', {r: 4}); g.strokeStyle = 'rgba(232,196,106,.6)'; g.lineWidth = 1; P2.rr(g, x - 1.5, 611.5, 131, 12, 5); g.stroke(); };
      seal(g, '油', 312, 618); bar(338, f / 100, f != null && f <= 10 ? [RD, '#ff8a6a'] : ['#8a5f1e', '#ffe29a']); P2.t(g, P2.n(f) + '%', 506, 619, 18, IV, C); P2.t(g, P2.n(D.dte) + ' km', 582, 619, 18, IV, {f: F.rom, max: 84}); seal(g, '电', 1300, 618); bar(1326, e / 100, e != null && e <= 10 ? [RD, '#ff8a6a'] : ['#1f7a5a', '#a8f0cc']); P2.t(g, P2.n(e) + '%', 1494, 619, 18, IV, C); P2.t(g, P2.n(D.ev) + ' km', 1570, 619, 18, IV, {f: F.rom, max: 84}); g.globalAlpha = 1;
      if (D.warn.length) P2.t(g, '注意  ' + D.warn.slice(0, 3).join('  '), 957, 619, 20, '#ffc2a8', {f: F.song, max: 520}); else { P2.t(g, D.clock, 720, 619, 20, IV, C); P2.t(g, '余程 ' + P2.n(D.range) + ' 公里', 880, 619, 19, IV, S7); P2.t(g, D.acc.on ? '巡航 ' + P2.n(D.acc.set) : P2.dir(D.heading) + '向', 1050, 619, 18, GD, S7); P2.t(g, D.air, 1180, 619, 18, DM, S7); }
    },
    fast: P2.dial({x: 383, y: 356, r: 196, lit: (g, a, b, q) => P2.arc(g, L[0], L[1], 183, a, b, 5, q.neg ? LG : q.hot && q.id === 'rp' ? '#ff7a5a' : '#ffd98a'), pin: (g, a) => needle(g, 'jdN', L, a),
      one(g, D, q) { P2.rich(g, q[0] + ' ' + D.pw.u, 383, 367, 35, green(q[2]), {num: C, zh: SG, small: 23}); P2.t(g, q[1], 383, 397, 18, q[2] ? LG : IV, SG); },
      rp(g, D) { P2.num(g, D.rp.text, 332, 369, 30, '#fff6dc', C); }, el(g, D, q) { P2.num(g, q[0], 435, 369, 30, green(q[2]), {f: F.rom, tab: 2}); P2.t(g, q[1] + ' kW', 435, 396, 17, q[2] ? LG : IV, {f: F.song, max: 80}); },
      more: [[313, 408, 140, 34], (g, f) => P2.rich(g, f.join(' '), 383, 424, 24, GL, {num: C, zh: SG, dm: IV, max: 130, tab: '-88'})]
    }).concat([
      P2.strip({box: [642, 522, 492, 40], col: GL, dm: IV, size: 24, num: C, zh: SG, on: (D, S) => !S.mapped && !locks(D), bg(g) { const q = (a, b) => P2.lg(g, 642, 0, 1134, 0, [b, [.1, a], [.9, a], b]); g.fillStyle = q('rgba(10,22,26,.78)', 'rgba(10,22,26,0)'); g.fillRect(642, 523, 492, 38); g.fillStyle = q(GD, 'rgba(232,196,106,0)'); g.fillRect(642, 522, 492, 1.4); g.fillRect(642, 560, 492, 1.4); }}),
      {box: [1335, 160, 392, 392], key: D => [D.kmh, D.over, P2.step(spd(D.spdF), .25)].join(), draw(g, D) { const v = D.spdF; if (v > .5) P2.arc(g, R[0], R[1], 183, A0, spd(v), 5, D.over ? '#ff7a5a' : '#ffd98a'); needle(g, 'jdN', R, spd(v)); P2.big(g, 'jdS', D.kmh, 1531, 346, 72, D.over ? '#ff9a80' : '#fff6dc', {f: F.rom, max: 160, glow: ['rgba(255,220,140,.45)', 14]}); }}
    ], P2.tilts({x: 957, y: 356, r: 196, dx: 250, col: '#f3ead2', hot: GD, f: F.song, size: 26}, (D, S) => !S.mapped && S.view === 'trail'))
  });
})();
