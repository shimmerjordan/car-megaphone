/* 自选背景：自己的一张图，或者图片视频轮着放，上面压一套表。表的样式在 skin.js 里挑，圆表写在这里 */
'use strict';
(function () {
  const L = [383, 356], R = [1531, 356], A0 = -135, A1 = 135, T1 = P2.rpA(1), T2 = P2.elA(1), AC = '#7cd4ff', TX = '#ffffff', DM = 'rgba(255,255,255,.86)', GR = '#6fe3a4', RD = '#ff6a58';
  const spd = v => A0 + Math.min(200, v) / 200 * 270, green = c => c ? GR : TX, glass = (g, x, y, r) => { g.beginPath(); g.arc(x, y, r, 0, TAU); g.fillStyle = 'rgba(8,12,18,.62)'; g.fill(); g.strokeStyle = 'rgba(255,255,255,.35)'; g.lineWidth = 2; g.stroke(); };
  SKINS.dial = {
    name: '圆表', window: {x: 612, y: 128, w: 690, h: 452}, pal: {},
    base(g, D) {
      g.fillStyle = P2.lg(g, 0, 0, 0, 150, ['rgba(0,0,0,.75)', 'rgba(0,0,0,.45)', 'rgba(0,0,0,0)']); g.fillRect(0, 0, 1920, 150); g.fillStyle = P2.lg(g, 0, 560, 0, 720, ['rgba(0,0,0,0)', 'rgba(0,0,0,.6)', 'rgba(0,0,0,.8)']); g.fillRect(0, 560, 1920, 160); for (const [x, y, r] of [[216, 568, 28], [1348, 128, 30], [1744, 268, 24], [1701, 521, 28]]) { g.beginPath(); g.arc(x, y, r, 0, TAU); g.fillStyle = 'rgba(0,0,0,.6)'; g.fill(); }
      glass(g, L[0], L[1], 200); glass(g, R[0], R[1], 200); for (const [c, n, k, b, a, e] of (D.split ? [[L, 30, 5, 6, A0, T1], [L, 30, 5, 6, A1, T2]] : [[L, 35, 5, 7, A0, A1]]).concat([[R, 40, 4, 10, A0, A1]])) { P2.arc(g, c[0], c[1], 184, a, e, 12, 'rgba(255,255,255,.14)', 'round'); P2.ticks(g, c[0], c[1], 164, 171, a, e, n, 1.4, 'rgba(255,255,255,.45)', k); P2.ticks(g, c[0], c[1], 160, 171, a, e, b, 3, TX); }
      if (D.split) { P2.arc(g, L[0], L[1], 184, P2.rpA(5 / 6), T1, 12, 'rgba(255,106,88,.5)', 'round'); P2.t(g, '转速 rpm', 329, 405, 18, DM); g.fillStyle = 'rgba(255,255,255,.35)'; g.fillRect(382, 360, 1.5, 52); }
      P2.marks(g, D, L[0], L[1], 142, 21, [TX, GR, D.split ? RD : TX]); P2.nums(g, R[0], R[1], 142, A0, A1, [0, 20, 40, 60, 80, 100, 120, 140, 160, 180, 200], 21, TX); P2.t(g, 'km/h', 1531, 510, 18, DM);
    },
    slow(g, D, S) {
      const o = {line: ['rgba(0,0,0,.5)', 4]}, q = D.gear; P2.t(g, q ? q + (D.gearN || '') : '--', 383, 308, 62, TX, {max: 150}); P2.t(g, [D.mode, D.four, D.hyb].filter(Boolean).join(' · ') || '--', 383, 510, 18, DM, {max: 150}); if (D.limit) P2.limit(g, D.limit, 1531, 274, 22); P2.t(g, P2.n(D.odo) + ' km', 1531, 402, 19, DM, {max: 150}); P2.t(g, '本次 ' + P2.n(D.trip, 1), 1531, 428, 17, DM);
      const n = S.nav(); if (n && !S.mapped) { P2.pill(g, 957, 164, 460, 56, 'rgba(8,12,18,.62)', 'rgba(255,255,255,.35)', 2, 16); P2.arrow(g, n.icon, 764, 163, 40, AC); P2.t(g, P2.far(n), 794, 164, 32, TX, {a: 'l'}); P2.t(g, n.road, 912, 165, 25, TX, {a: 'l', max: 260}); }
      g.globalAlpha = D.live ? 1 : .6; const low = v => v != null && v <= 10; P2.icon(g, 'fuel', 300, 617, 24, low(D.fuel) ? RD : TX); P2.bar(g, 322, 610, 140, 13, D.fuel / 100, low(D.fuel) ? RD : TX, 'rgba(255,255,255,.22)', {r: 6}); P2.t(g, P2.n(D.fuel) + '%', 500, 617, 21, TX, o); P2.t(g, P2.n(D.dte) + ' km', 574, 617, 21, TX, o); P2.icon(g, 'batt', 1322, 617, 26, low(D.soc) ? RD : GR); P2.bar(g, 1346, 610, 140, 13, D.soc / 100, low(D.soc) ? RD : GR, 'rgba(255,255,255,.22)', {r: 6}); P2.t(g, P2.n(D.soc) + '%', 1524, 617, 21, TX, o); P2.t(g, P2.n(D.ev) + ' km', 1598, 617, 21, TX, o); g.globalAlpha = 1;
      if (D.warn.length) { P2.pill(g, 957, 618, 560, 38, 'rgba(160,20,10,.75)', null, 0, 10); P2.t(g, D.warn.slice(0, 3).join('   '), 957, 619, 23, TX, {max: 530}); } else P2.t(g, D.clock + '　　' + D.air + '　　总续航 ' + P2.n(D.range) + ' km', 957, 618, 23, TX, o); P2.tyres(g, D, 957, 552, {col: '#ffffff', size: 19, h: 30, line: 'rgba(255,255,255,.7)', bad: RD}); D.temps.forEach((q, i) => P2.temps(g, [q], i ? 1046 : 868, 552, 26, {a: i ? 'l' : 'r', col: TX, dm: DM, small: 20, line: o.line}));
    },
    fast() {
      return P2.dial({x: 383, y: 356, r: 194, lit: (g, a, b, q) => P2.arc(g, L[0], L[1], 184, a, b, 12, q.neg ? GR : q.hot && q.id === 'rp' ? RD : AC, 'round'),
        one(g, D, q) { P2.rich(g, q[0] + ' ' + D.pw.u, 383, 374, 46, green(q[2]), {small: 25}); P2.t(g, q[1], 383, 408, 19, q[2] ? GR : DM); },
        rp(g, D) { P2.num(g, D.rp.text, 329, 376, 40, TX); }, el(g, D, q) { P2.num(g, q[0], 439, 376, 40, green(q[2]), {tab: 2}); P2.t(g, q[1] + ' kW', 439, 405, 18, q[2] ? GR : DM); },
        more: [[290, 424, 186, 36], (g, f) => P2.rich(g, f.join(' '), 383, 441, 27, TX, {dm: DM, max: 180, tab: '-88'})]
      }).concat([
        P2.strip({box: [672, 478, 570, 42], col: TX, dm: DM, size: 26, on: (D, S) => !S.mapped, bg(g) { P2.pill(g, 957, 499, 566, 40, 'rgba(8,12,18,.66)', 'rgba(255,255,255,.35)', 2, 14); }}),
        {box: [1337, 162, 388, 388], key: D => [D.kmh, D.over, P2.step(spd(D.spdF), .25)].join(), draw(g, D) { const v = D.spdF; if (v > .5) P2.arc(g, R[0], R[1], 184, A0, spd(v), 12, D.over ? RD : AC, 'round'); P2.big(g, 'phS', D.kmh, 1531, 340, 86, D.over ? RD : '#ffffff', {max: 170}); }}
      ]);
    }
  };
  const skin = S => SKINS[S.set.photoSkin] || SKINS.dial, FX = {none: 0, dust: 1, rain: 2, snow: 3};
  Theme('photo', {
    name: '自选背景', tip: '用自己的图片、短视频做背景，在中控屏上选', color: '#7cd4ff', photo: 1, window: (D, S) => skin(S).window,
    wall: (D, S) => ({at: S.set.photo ? '' : 'web/art/photo/', pic: S.set.photo ? 'photo?v=' + S.set.photo : 'scene.webp', fx: Wall.PLAIN, pan: .034, over: .03, focus: 0, set: () => [S.set.photoFx in FX ? FX[S.set.photoFx] : 1, 0, 0, 0]}),
    base(g, D, S) { const k = skin(S); k.base(g, D, S, k.pal); }, slow(g, D, S) { const k = skin(S); k.slow(g, D, S, k.pal); }, fast: (D, S) => { const k = skin(S); return k.fast(k.pal); }
  });
})();
