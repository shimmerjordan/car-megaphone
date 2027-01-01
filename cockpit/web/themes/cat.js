/* 萌猫：软陶表盘，左边的猫脸往打方向的那边看，动力越大脸越红 */
'use strict';
(function () {
  const L = [383, 356], R = [1531, 356], A0 = -135, A1 = 135, T1 = P2.rpA(1), T2 = P2.elA(1), PK = '#ff7f9f', MT = '#3fb98d', PL = '#5a3550', LT = '#7b5470', CR = '#fff6ee', DM = '#a5859c', RD = '#e8434f', B = {f: F.cute}, K = {f: F.cat, w: 400};
  const spd = v => A0 + Math.min(200, v) / 200 * 270, green = (c, n) => c ? '#2c9a76' : n || PL, locks = D => D.off || D.four === '4L';
  const row = (g, n, x, y, k, on, off) => { for (let i = 0; i < 10; i++) P2.icon(g, n, x + i * 17.5, y, 17, (i + .5) / 10 <= k ? on : off); };
  /* 表情：看哪边、脸多红、眼睛什么样 */
  const mood = D => { const hot = D.pw.on ? Math.max(0, Math.min(1, D.pw.p / 110)) : 0; return {gx: Math.round(Math.max(-1, Math.min(1, -D.steerF / 120)) * 9), gy: D.revs ? -5 : D.braking && D.real > 2 ? 3 : 0, hot: P2.step(hot, .1), eye: !D.live ? 'zz' : D.g[0] < -.22 ? '><' : hot > .8 ? '**' : '..'}; };
  function face(g, q) {
    const x = L[0], y = 306, {gx, gy, hot, eye} = q;
    g.fillStyle = 'rgba(255,127,159,' + (.28 + hot * .5) + ')'; for (const s of [-1, 1]) { g.beginPath(); g.ellipse(x + s * 62, y + 26, 17, 10, 0, 0, TAU); g.fill(); }
    g.strokeStyle = g.fillStyle = PL; g.lineWidth = 5; g.lineCap = g.lineJoin = 'round';
    for (const s of [-1, 1]) { const ex = x + s * 38 + gx, ey = y - 6 + gy;
      if (eye === 'zz') { g.beginPath(); g.arc(ex, ey - 3, 13, .18 * Math.PI, .82 * Math.PI); g.stroke(); } else if (eye === '><') { g.beginPath(); g.moveTo(ex - s * -10, ey - 11); g.lineTo(ex - s * 9, ey); g.lineTo(ex - s * -10, ey + 11); g.stroke(); } else if (eye === '**') P2.icon(g, 'star', ex, ey, 38, '#ffb52e');
      else { g.beginPath(); g.ellipse(ex, ey, 14.5, 18, 0, 0, TAU); g.fill(); g.fillStyle = '#fff'; g.beginPath(); g.arc(ex - 4 + gx * .2, ey - 7, 5.4, 0, TAU); g.arc(ex + 5, ey + 6, 2.6, 0, TAU); g.fill(); g.fillStyle = PL; } }
    g.fillStyle = PK; g.beginPath(); g.ellipse(x + gx * .6, y + 18, 6, 4.4, 0, 0, TAU); g.fill(); g.lineWidth = 3.6; g.beginPath(); g.arc(x + gx * .6 - 7.5, y + 24, 7.5, .05 * Math.PI, .9 * Math.PI); g.stroke(); g.beginPath(); g.arc(x + gx * .6 + 7.5, y + 24, 7.5, .1 * Math.PI, .95 * Math.PI); g.stroke();
    g.lineWidth = 2.6; g.strokeStyle = 'rgba(90,53,80,.55)'; for (const s of [-1, 1]) for (let i = -1; i < 2; i++) { g.beginPath(); g.moveTo(x + s * 80, y + 16 + i * 9); g.lineTo(x + s * 100, y + 14 + i * 13); g.stroke(); }
    if (eye === 'zz') { P2.t(g, 'z', x + 62, y - 33, 20, DM, B); P2.t(g, 'Z', x + 78, y - 49, 26, DM, B); }
  }
  /* 弧的头上那个白圆钮 */
  const knob = (g, o, b, id, n, k) => { const q = P2.xy(o[0], o[1], 173, b), s = P2.spr(id, k, 60, 60, h => { h.shadowColor = 'rgba(90,53,80,.45)'; h.shadowBlur = 8; h.shadowOffsetY = 3; h.beginPath(); h.arc(30, 28, 19, 0, TAU); h.fillStyle = '#fff'; h.fill(); h.shadowColor = 'transparent'; P2.icon(h, n, 30, 28.5, 25, k); }); g.drawImage(s, q[0] - 30, q[1] - 28); };
  Theme('cat', {
    name: '萌猫', tip: '软陶表盘，猫脸会看路，动力越大脸越红', color: '#ff9fb6', frame: 'frame.webp', loop: 1, scene: {x: 457, y: 142, w: 1000, h: 470}, window: {x: 598, y: 160, w: 718, h: 400},
    need: ['tilt', 'steer', 'gps'],
    car: {box: [741, 274, 432, 286], look: {style: 'toon', outline: 2.4, outlineColor: '#6b3f5c', sky: '#ffffff', hor: '#fff4ee', gnd: '#e4d3df', key: '#fff6e6', keyDir: [-.5, .7, .45], shadow: .55}, cam: {yaw: .42, pitch: .125, fov: .317, hor: .3007}},
    base(g, D) {
      for (const [c, n, k, a, e] of (D.split ? [[L, 18, 3, A0, T1], [L, 18, 3, A1, T2]] : [[L, 21, 3, A0, A1]]).concat([[R, 20, 2, A0, A1]])) { P2.arc(g, c[0], c[1], 173, a, e, 13, '#f6dfe4', 'round'); for (let i = 0; i <= n; i++) if (i % k) { const p = P2.xy(c[0], c[1], 158, a + (e - a) * i / n); g.beginPath(); g.arc(p[0], p[1], 2.4, 0, TAU); g.fillStyle = '#d9b8c8'; g.fill(); } }
      if (D.split) { P2.t(g, '转速 rpm', 333, 413, 18, LT, K); g.fillStyle = 'rgba(90,53,80,.3)'; g.fillRect(382, 372, 2, 48); }
      P2.marks(g, D, L[0], L[1], 147, 21, [PL, MT, PK], B); P2.nums(g, R[0], R[1], 147, A0, A1, [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200], 21, i => i > 5 ? PK : PL, B);
    },
    slow(g, D, S) {
      const m = S.mapped, dim = D.live ? 1 : .6, pill = (x, y, w, t, bg, fg) => { P2.pill(g, x, y, w, 36, bg, '#ffffff', 3); P2.t(g, t, x, y + 1, 20, fg || '#fff', Object.assign({max: w - 18}, K)); };
      P2.pill(g, 383, 502, 92, 46, PK, '#fff', 4); P2.t(g, D.gear ? D.gear + (D.gearN || '') : '--', 383, 505, 34, '#fff', B);
      P2.t(g, 'km/h', 1531, 402, 20, DM, B); P2.t(g, P2.n(D.odo) + ' km', 1531, 430, 17, DM, {f: F.cute, max: 130}); if (D.limit) P2.limit(g, D.limit, 1531, 279, 20); P2.pill(g, 1531, 502, 120, 38, D.over ? RD : MT, '#fff', 4); P2.t(g, D.over ? '超速啦' : D.acc.on ? '巡航 ' + P2.n(D.acc.set) : D.clock, 1531, 503, 21, '#fff', K);
      const n = S.nav(); if (n && !m) { P2.pill(g, 957, 194, 430, 52, 'rgba(255,255,255,.94)', PK, 3.5); P2.arrow(g, n.icon, 776, 193, 36, PK); P2.t(g, P2.far(n), 802, 196, 28, PL, {f: F.cute, a: 'l'}); P2.t(g, n.road, 912, 195, 24, PL, {f: F.cat, w: 400, a: 'l', max: 236}); }
      else if (!m) { P2.pill(g, 957, 192, 300, 42, 'rgba(255,255,255,.9)', PK, 3); P2.t(g, D.clock + '   ' + D.air + '   ' + P2.dir(D.heading), 957, 194, 21, PL, K); }
      if (!m) { if (locks(D)) { D.locks.forEach((q, i) => pill(676 + i * 92, 526, 84, q[0], q[1] ? PK : 'rgba(90,53,80,.42)')); pill(1212, 526, 150, (D.mode || '--') + ' ' + (D.four || ''), MT); } else { pill(676, 526, 100, D.mode || '--', PK); pill(772, 526, 76, D.four || '--', '#9a86d6'); pill(1234, 526, 104, D.hyb || '--', MT); } }
      D.temps.forEach((q, i) => { const x = i ? 1226 : 686, y = i > 1 ? 442 : 482; P2.pill(g, x, y, 120, 36, 'rgba(255,255,255,.94)', P2.heat(q, '#ffb3c6', 1), 3); P2.temps(g, [q], x, y + 2, 22, {col: PL, dm: LT, num: B, zh: K, small: 18, paper: 1, max: 104}); });
      g.globalAlpha = dim; const f = D.fuel, e = D.soc; P2.icon(g, 'fuel', 296, 617, 22, '#ffc48a'); row(g, 'paw', 323, 617, f / 100, f != null && f <= 10 ? '#ff5c66' : '#ffc48a', 'rgba(255,255,255,.16)'); P2.t(g, P2.n(f) + '%', 528, 619, 20, CR, B); P2.t(g, P2.n(D.dte) + ' km', 594, 619, 19, CR, {f: F.cute, max: 72});
      P2.icon(g, 'batt', 1300, 617, 24, '#8fe3c0'); row(g, 'heart', 1328, 617, e / 100, e != null && e <= 10 ? '#ff5c66' : '#8fe3c0', 'rgba(255,255,255,.16)'); P2.t(g, P2.n(e) + '%', 1533, 619, 20, CR, B); P2.t(g, P2.n(D.ev) + ' km', 1598, 619, 19, CR, {f: F.cute, max: 72}); g.globalAlpha = 1;
      if (D.warn.length) { P2.icon(g, 'warn', 700, 616, 22, '#ff8f9c'); P2.t(g, D.warn.slice(0, 3).join('  '), 957, 618, 21, '#ffd3da', {f: F.cat, w: 400, max: 470}); } else { P2.t(g, '还能跑 ' + P2.n(D.range) + ' km', 800, 618, 21, CR, K); P2.t(g, '这趟 ' + P2.n(D.trip, 1) + ' km', 1000, 618, 20, '#e6cbd9', K); const w = D.tyre.map(q => q.p).filter(q => q); P2.t(g, '胎压 ' + (w.length ? Math.min(...w).toFixed(1) + '–' + Math.max(...w).toFixed(1) : '--'), 1158, 618, 20, '#e6cbd9', {f: F.cat, w: 400, max: 150}); }
    },
    fast: P2.dial({x: 383, y: 356, r: 205, lit: (g, a, b, q) => P2.arc(g, L[0], L[1], 173, a, b, 13, q.neg ? MT : q.hot && q.id === 'rp' ? RD : q.id === 'rp' ? '#ffab5c' : PK, 'round'), pin: (g, a, q) => knob(g, L, a, 'ct' + q.id, q.id === 'rp' ? 'heart' : 'paw', q.neg ? MT : q.id === 'rp' ? '#ff9a3c' : PK),
      one(g, D, q) { P2.rich(g, q[0] + ' ' + D.pw.u, 383, 386, 36, green(q[2]), {num: B, zh: B, small: 23}); P2.t(g, q[1], 383, 415, 19, green(q[2], LT), K); },
      rp(g, D) { P2.num(g, D.rp.text, 333, 389, 31, PL, B); }, el(g, D, q) { P2.num(g, q[0], 435, 389, 31, green(q[2]), {f: F.cute, tab: 2}); P2.t(g, q[1] + ' kW', 435, 413, 18, green(q[2], LT), {f: F.cat, w: 400, max: 80}); },
      more: [[323, 426, 120, 32], (g, f) => P2.rich(g, f.join(' '), 383, 442, 23, PL, {num: B, zh: K, dm: LT, small: 18, max: 112, tab: '-88'})]
    }).concat([
      {box: [262, 232, 242, 128], key: D => JSON.stringify(mood(D)), draw: (g, D) => face(g, mood(D))},
      P2.strip({box: [738, 226, 438, 40], from: 1, col: PL, dm: LT, size: 23, small: 19, num: B, zh: K, on: (D, S) => !S.mapped && !locks(D), bg(g) { P2.pill(g, 957, 246, 434, 36, 'rgba(255,255,255,.94)', PK, 3); }}),
      {box: [1326, 151, 410, 410], key: D => [D.kmh, D.over, P2.step(spd(D.spdF), .25)].join(), draw(g, D) { const v = D.spdF, c = D.over ? RD : PK; if (v > .5) P2.arc(g, R[0], R[1], 173, A0, spd(v), 13, c, 'round'); knob(g, R, spd(v), 'ctR', 'heart', c); P2.big(g, 'ctS', D.kmh, 1531, 350, 84, D.over ? RD : PL, {f: F.cute, max: 170}); }}
    ], P2.tilts({x: 957, y: 370, r: 200, dx: 262, col: '#5a3550', hot: PK, f: F.cute}, (D, S) => !S.mapped && S.view === 'trail'))
  });
})();
