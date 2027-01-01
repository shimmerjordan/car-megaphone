/* 越野：铸铝表圈、戈壁黄昏。带坡度、侧倾、桥锁 */
'use strict';
(function () {
  const L = [383, 356], R = [1531, 356], A0 = -135, A1 = 135, Z = P2.pwA(0), T1 = P2.rpA(1), T2 = P2.elA(1), OR = '#ff9a2e', GR = '#4fd08a', RD = '#ff4b36', TX = '#eef2f4', LT = '#cfd8de', DM = '#8f9aa3';
  const spd = v => A0 + Math.min(200, v) / 200 * 270;
  const needle = (g, id, c, a, col) => P2.needle(g, id, c[0], c[1], a, 178, 60, col, q => { q.shadowColor = col; q.shadowBlur = 16; q.fillStyle = col; P2.poly(q, [[-2.2, -176], [2.2, -176], [4.6, -121], [-4.6, -121]]); q.fill(); q.fill(); q.shadowBlur = 0; q.fillStyle = '#fff'; P2.poly(q, [[-.8, -174], [.8, -174], [1.3, -126], [-1.3, -126]]); q.fill(); });
  /* 动力表的格子：点亮从 a 到 b 度的那些。col 是 [平常, 充电, 过高] */
  const ring = (g, a, b, q, col) => { const [p, e, n, h] = q.id === 'rp' ? [A0, T1, 24, 5 / 6] : q.id === 'el' ? [T2, A1, 24, 2] : q.neg ? [A0, Z, 14, 2] : [Z, A1, 34, .8]; P2.segs(g, L[0], L[1], 172, 181, p, e, n, .8, (i, k) => { const m = p + (e - p) * k; return m < a || m > b ? 0 : q.neg || q.id === 'el' && m > P2.elA(0) ? col[1] : k > h ? col[2] : col[0]; }); };
  const locks = D => D.off || D.four === '4H' || D.four === '4L';
  const WIN = [[700, 122], [1214, 122], [1312, 214], [1312, 470], [1232, 572], [682, 572], [602, 470], [602, 214]];
  Theme('offroad', {
    name: '越野', tip: '铸铝表圈、戈壁黄昏，带坡度和桥锁', color: '#ff9a2e', frame: 'frame.webp', loop: 1, scene: {x: 507, y: 60, w: 900, h: 560}, window: {x: 602, y: 122, w: 712, h: 450},
    need: ['tilt', 'gps'],
    car: {box: [766, 270, 384, 302], look: {sky: '#7b88a8', hor: '#e9cfae', gnd: '#6b4a34', key: '#ffe0bd', keyDir: [-.75, .45, .35], box: .8}, cam: {yaw: .42, pitch: .15, away: 3.4, fov: .291, hor: .1805}},
    base(g, D) {
      for (const q of D.split ? [{id: 'rp'}, {id: 'el'}] : [{id: 'pw', neg: true}, {id: 'pw'}]) ring(g, A0, A1, q, ['#4b3417', '#1d4b39', '#5a231b']); P2.segs(g, R[0], R[1], 172, 181, A0, A1, 50, .8, (i, k) => k > .6 ? '#5a231b' : '#4b3417');
      for (const [a, b, n] of D.split ? [[A0, T1, 6], [A1, T2, 6]] : [[A0, A1, 7]]) { P2.ticks(g, L[0], L[1], 158, 169, a, b, n * 5, 1.4, 'rgba(255,255,255,.35)', 5); P2.ticks(g, L[0], L[1], 153, 169, a, b, n, 3, TX); } P2.ticks(g, R[0], R[1], 158, 169, A0, A1, 40, 1.4, 'rgba(255,255,255,.35)', 4); P2.ticks(g, R[0], R[1], 153, 169, A0, A1, 10, 3, TX);
      P2.marks(g, D, L[0], L[1], 139, 21, [TX, GR, RD]); P2.nums(g, R[0], R[1], 139, A0, A1, [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200], 21, i => i > 5 ? '#ff8a72' : TX);
      P2.t(g, D.split ? '充电' : D.pw.back, D.split ? 468 : 298, 490, 17, GR); if (D.split) { P2.t(g, '转速 rpm', 331, 401, 17, LT); g.fillStyle = 'rgba(255,255,255,.28)'; g.fillRect(382, 358, 1.5, 50); }
    },
    slow(g, D, S) {
      const dim = D.live ? 1 : .55, m = S.mapped;
      P2.t(g, D.gear ? D.gear + (D.gearN || '') : '--', 383, 317, 58, TX, {max: 150}); P2.t(g, [D.mode, D.four, D.hyb].filter(Boolean).join(' · ') || '--', 383, 504, 18, D.off ? OR : LT, {max: 124}); if (D.engOn) P2.icon(g, 'eng', 383, 270, 23, OR); else if (D.engOn === false) P2.icon(g, 'bolt', 383, 270, 21, GR);
      P2.t(g, 'km/h', 1531, 385, 18, DM); P2.t(g, P2.n(D.odo) + ' km', 1531, 411, 18, TX, {max: 150}); P2.t(g, '本次 ' + P2.n(D.trip, 1), 1531, 432, 15, DM, {max: 130}); P2.temps(g, D.temps.slice(0, 2), 1531, 499, 22, {col: TX, dm: LT, small: 17, max: 190}); P2.temps(g, D.temps.slice(2), 1531, 522, 19, {col: TX, dm: LT, small: 16}); if (D.limit) P2.limit(g, D.limit, 1531, 276, 21);
      /* 窗口上沿：导航 */
      const n = S.nav(); g.save(); P2.poly(g, WIN); g.clip(); if (n && !m) { g.fillStyle = P2.lg(g, 0, 122, 0, 208, ['rgba(8,11,14,.82)', 'rgba(8,11,14,.6)', 'rgba(8,11,14,0)']); g.fillRect(602, 122, 712, 86); P2.arrow(g, n.icon, 806, 157, 42, OR); P2.t(g, P2.far(n), 840, 157, 32, TX, {a: 'l'}); P2.t(g, n.road, 952, 158, 25, TX, {a: 'l', max: 230}); }
      /* 窗口下沿：桥锁和模式，或者胎压 */
      if (!m) { g.fillStyle = P2.lg(g, 0, 490, 0, 572, ['rgba(8,11,14,0)', 'rgba(8,11,14,.55)']); g.fillRect(602, 490, 712, 82); } g.restore();
      const on = (x, t, v) => { P2.rr(g, x, 524, 104, 34, 8); g.fillStyle = 'rgba(9,13,16,.74)'; g.fill(); g.strokeStyle = v ? OR : 'rgba(255,255,255,.18)'; g.lineWidth = 1.4; g.stroke(); P2.t(g, t, x + 34, 542, 17, v ? OR : DM); P2.t(g, v ? '锁止' : '放开', x + 76, 542, 17, v ? OR : TX); };
      if (!m) { if (locks(D)) { D.locks.forEach((q, i) => on(730 + i * 112, q[0].slice(0, 2), q[1])); P2.rr(g, 1066, 524, 118, 34, 8); g.fillStyle = 'rgba(9,13,16,.74)'; g.fill(); P2.t(g, (D.mode || '--') + ' ' + (D.four || ''), 1125, 542, 18, GR, {max: 108}); } else P2.tyres(g, D, 1206, 512, {col: '#ffffff', size: 18, h: 34, line: 'rgba(255,255,255,.55)'}); }
      /* 下面三格 */
      const f = D.fuel, e = D.soc; g.globalAlpha = dim; P2.icon(g, 'fuel', 338, 617, 24, f != null && f <= 10 ? RD : OR); P2.bar(g, 358, 610, 150, 14, f / 100, f != null && f <= 10 ? RD : OR, 'rgba(255,255,255,.12)', {segs: 15, gap: 3, skew: 4}); P2.t(g, P2.n(f) + '%', 548, 617, 20, TX); P2.t(g, P2.n(D.dte) + ' km', 598, 617, 20, TX, {max: 62});
      P2.icon(g, 'batt', 1308, 617, 26, e != null && e <= 10 ? RD : GR); P2.bar(g, 1330, 610, 150, 14, e / 100, e != null && e <= 10 ? RD : GR, 'rgba(255,255,255,.12)', {segs: 15, gap: 3, skew: 4}); P2.t(g, P2.n(e) + '%', 1512, 617, 20, TX); P2.t(g, P2.n(D.ev) + ' km', 1562, 617, 20, TX, {max: 62}); g.globalAlpha = 1;
      if (D.warn.length) { P2.icon(g, 'warn', 700, 619, 22, RD); P2.t(g, D.warn.slice(0, 3).join('   '), 957, 620, 22, '#ffd9d2', {max: 470}); }
      else { P2.t(g, D.clock, 726, 620, 23, TX); P2.t(g, D.air, 806, 620, 19, DM, {max: 86}); P2.t(g, '总续航 ' + P2.n(D.range) + ' km', 957, 620, 22, TX); P2.t(g, D.acc.on ? '巡航 ' + P2.n(D.acc.set) : '海拔 ' + P2.n(D.alt) + ' m', 1150, 620, 20, D.acc.on ? GR : DM); }
    },
    fast: P2.dial({x: 383, y: 356, r: 190, lit: (g, a, b, q) => ring(g, a, b, q, [OR, GR, RD]), pin: (g, a, q) => needle(g, 'of' + q.id, L, a, q.neg ? GR : OR),
      one(g, D, q) { P2.rich(g, q[0] + ' ' + D.pw.u, 383, 372, 42, q[2] ? GR : TX, {small: 23}); P2.t(g, q[1], 383, 403, 18, q[2] ? GR : LT); },
      rp(g, D) { P2.num(g, D.rp.text, 331, 374, 36, TX); }, el(g, D, q) { P2.num(g, q[0], 438, 374, 36, q[2] ? GR : TX, {tab: 2}); P2.t(g, q[1] + ' kW', 438, 401, 17, q[2] ? GR : LT); },
      more: [[304, 416, 158, 34], (g, f) => P2.rich(g, f.join(' '), 383, 432, 25, TX, {dm: LT, max: 150, tab: '-88'})]
    }).concat([
      P2.strip({box: [672, 522, 474, 38], col: TX, dm: LT, size: 24, on: (D, S) => !S.mapped && !locks(D), bg(g) { P2.rr(g, 673, 523, 472, 36, 8); g.fillStyle = 'rgba(9,13,16,.78)'; g.fill(); g.strokeStyle = 'rgba(255,255,255,.2)'; g.lineWidth = 1.4; g.stroke(); }}),
      {box: [1341, 166, 380, 380], key: D => [D.kmh, D.over, P2.step(spd(D.spdF), .25)].join(), draw(g, D) { const v = D.spdF; P2.segs(g, R[0], R[1], 172, 181, A0, A1, 50, .8, (i, k) => k * 200 <= v ? k > .6 ? RD : OR : 0); needle(g, 'ofR', R, spd(v), D.over ? RD : OR); P2.big(g, 'ofS', D.kmh, 1531, 340, 78, D.over ? '#ff6a52' : '#ffffff', {max: 150}); }},
      P2.belt(957, 158, 340, '#ffffff', OR, {size: 17}, (D, S) => !S.mapped && !S.nav())
    ], P2.tilts({x: 957, y: 340, r: 205, dx: 252, col: '#ffffff', hot: OR}, (D, S) => !S.mapped && S.view !== 'drive'))
  });
})();
