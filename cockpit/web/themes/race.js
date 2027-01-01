/* 赛道：铝框面板，一排换挡灯，大挡位，胎压胎温、G 值、零百计时 */
'use strict';
(function () {
  const TX = '#f1f4f7', DM = '#7d8894', LT = '#b4c0cb', RD = '#ff3a2c', YE = '#ffd02a', GR = '#38e08a', BL = '#39b6ff', T = {f: F.tech}, K = {f: F.cond}, tr = []; let run = null, best = null, now = null;
  /* 零百计时：静止时准备，动了开始，到 100 停 */
  function timer(D) { const v = D.real; if (D.spd == null) { run = null; return; } if (v < .3) { run = -1; } else if (run === -1) { run = D.t; now = null; } else if (run > 0) { now = D.t - run; if (v >= 100) { best = best == null ? now : Math.min(best, now); run = null; } else if (now > 60) { run = null; now = null; } } }
  /* G 值的点在屏上哪里，取整到一个像素，最远到圈边 */
  const ball = D => { const x = -D.g[1] * 104, y = D.g[0] * 104, l = Math.hypot(x, y), z = l > 72 ? 72 / l : 1; return [Math.round(1430 + x * z), Math.round(468 + y * z)]; };
  /* 中间面板的三行：混动时是转速、电功率、能量输出，别的时候是主表和它旁边的两样；剩下的写到最底下那条 */
  const rows = D => { if (D.split) { const e = P2.el(D); return [['转速', D.rp.text, 'rpm', 0, D.rp.k > 5 / 6], [e[1], e[0], 'kW', e[2]], ['能量输出', D.ot.text, '%', D.ot.k < -.01]]; } const q = P2.pw(D); return [[q[1], q[0], D.pw.u, q[2]]].concat(P2.facts(D)); };
  const rest = D => D.pw.id === 'use' ? rows(D).slice(3) : [];
  /* 一排灯：混动时照转速亮，别的时候照主表亮 */
  const lit = D => D.split ? D.rp.k : D.pw.on ? D.pw.k : 0;
  const row = i => { const y = 452 + i * 39; return {box: [950, y - 18, 294, i === 1 ? 32 : 36], key: D => (rows(D)[i] || []).join(), draw(g, D) { const q = rows(D)[i], c = q[3] ? GR : q[4] ? RD : TX; P2.t(g, q[0], 956, y, 20, q[3] ? GR : LT, {a: 'l'}); P2.rich(g, (q[1] + ' ' + q[2]).trim(), 1240, y - 1, 34, c, {a: 'r', num: T, zh: T, small: 21, dm: q[3] ? GR : LT}); }}; };
  const heat = t => t == null ? DM : t < 15 ? BL : t < 60 ? GR : t < 75 ? YE : RD;
  Theme('race', {
    name: '赛道', tip: '一排功率灯、大挡位，带胎温、G 值和零百计时', color: '#ff3a2c', frame: 'frame.webp', loop: 1, scene: {x: 80, y: 140, w: 640, h: 460}, window: {x: 196, y: 168, w: 408, h: 392},
    need: ['tilt', 'steer'],
    car: {box: [216, 276, 368, 284], look: {sky: '#22345e', hor: '#b9c8ee', gnd: '#14181f', key: '#eaf1ff', keyDir: [.4, .75, .4], box: 1.3, shadow: .85}, cam: {yaw: .42, pitch: .125, fov: .366, hor: .2546}},
    base(g, D) {
      P2.t(g, '挡位', 813, 246, 18, DM, {ls: 4}); P2.t(g, 'km/h', 1236, 410, 22, DM, {f: F.tech, a: 'r'}); g.fillStyle = 'rgba(255,255,255,.08)'; g.fillRect(952, 430, 290, 1.4);
      P2.t(g, '胎压 bar · 胎温', 1326, 186, 16, DM, {a: 'l'}); P2.t(g, 'G 值', 1326, 392, 16, DM, {a: 'l'}); for (const r of [26, 52, 78]) { g.beginPath(); g.arc(1430, 468, r, 0, TAU); g.strokeStyle = 'rgba(255,255,255,' + (r > 70 ? .26 : .13) + ')'; g.lineWidth = 1.4; g.stroke(); } g.fillStyle = 'rgba(255,255,255,.12)'; g.fillRect(1352, 467.3, 156, 1.4); g.fillRect(1429.3, 390, 1.4, 156);
    },
    slow(g, D, S) {
      const q = D.gear, m = S.mapped; P2.t(g, q ? q === 'D' && D.gearN ? D.gearN : q : '-', 813, 366, 220, q === 'R' ? RD : TX, {f: F.tech, max: 200}); P2.t(g, q === 'D' && D.gearN ? 'D 挡' : q === 'P' ? '驻车' : q === 'R' ? '倒车' : q === 'N' ? '空挡' : '', 813, 486, 22, YE);
      if (D.limit) P2.limit(g, D.limit, 1206, 222, 24); P2.t(g, (D.mode || '--') + ' · ' + (D.four || '--') + ' · ' + (D.hyb || '--'), 956, 204, 20, TX, {a: 'l', max: 210});
      /* 温度都在这一块：标题右边是水温、变速箱，下面是四个胎。小电瓶在下一块的标题右边 */
      P2.temps(g, D.temps.slice(0, 2), 1700, 187, 24, {a: 'r', col: TX, dm: LT, num: T, small: 18, max: 264}); P2.temps(g, D.temps.slice(2), 1700, 391, 21, {a: 'r', col: TX, dm: LT, num: T, small: 16});
      [[1326, 208], [1518, 208], [1326, 280], [1518, 280]].forEach((p, i) => { const t = D.tyre[i], c = t.bad ? RD : heat(t.t); P2.rr(g, p[0], p[1], 182, 64, 7); g.fillStyle = 'rgba(255,255,255,.045)'; g.fill(); P2.rr(g, p[0] + 8, p[1] + 9, 20, 46, 6); g.fillStyle = c; g.fill(); P2.t(g, t.p == null ? '--' : t.p.toFixed(2), p[0] + 42, p[1] + 34, 40, t.bad ? RD : TX, {f: F.tech, a: 'l'}); P2.t(g, t.t == null ? '--' : t.t + '°', p[0] + 172, p[1] + 34, 25, c, {f: F.tech, a: 'r'}); });
      const n = S.nav(); if (n) { P2.arrow(g, n.icon, 1572, 424, 46, YE); P2.t(g, P2.far(n), 1604, 424, 27, TX, {f: F.tech, a: 'l', max: 106}); P2.t(g, n.road, 1626, 468, 22, TX, {max: 160}); } else { P2.t(g, '坡度', 1552, 420, 17, DM, {a: 'l'}); P2.t(g, '侧倾', 1552, 458, 17, DM, {a: 'l'}); P2.t(g, D.pitch == null ? '--' : Math.round(D.pitchF) + '°', 1690, 420, 27, TX, {f: F.tech, a: 'r'}); P2.t(g, D.roll == null ? '--' : Math.round(D.rollF) + '°', 1690, 458, 27, TX, {f: F.tech, a: 'r'}); }
      if (!m && D.gear && D.engOn != null) P2.t(g, D.engOn ? '发动机运转' : '电驱动', 212, 188, 17, D.engOn ? YE : GR, {a: 'l', line: ['rgba(0,0,0,.5)', 3]});
      const f = D.fuel, e = D.soc, low = v => v != null && v <= 10; g.globalAlpha = D.live ? 1 : .55; P2.icon(g, 'fuel', 300, 619, 21, low(f) ? RD : YE); P2.bar(g, 320, 612, 150, 14, f / 100, low(f) ? RD : YE, 'rgba(255,255,255,.11)', {segs: 20, gap: 2.4}); P2.t(g, P2.n(f) + '%', 506, 620, 22, TX, T); P2.t(g, P2.n(D.dte) + ' km', 580, 620, 21, DM, T); P2.t(g, P2.n(e) + '%', 1408, 620, 22, TX, T); P2.t(g, P2.n(D.ev) + ' km', 1334, 620, 21, DM, T); P2.bar(g, 1444, 612, 150, 14, e / 100, low(e) ? RD : GR, 'rgba(255,255,255,.11)', {segs: 20, gap: 2.4}); P2.icon(g, 'batt', 1614, 619, 23, low(e) ? RD : GR); g.globalAlpha = 1;
      if (D.warn.length) { P2.icon(g, 'warn', 684, 619, 21, RD); P2.t(g, D.warn.slice(0, 3).join('   '), 957, 621, 22, '#ffb8b0', {max: 500}); } else { P2.t(g, D.clock, 690, 620, 23, TX, T); P2.t(g, D.air, 782, 620, 19, DM, {max: 90}); const l = rest(D); if (l.length) { l.forEach((f, i) => P2.rich(g, f.join(' ').trim(), 850 + 410 / l.length * (i + .5), 620, 24, TX, {num: T, zh: {}, dm: LT, small: 18, max: 410 / l.length - 12})); } else { P2.t(g, '总续航 ' + P2.n(D.range) + ' km', 957, 620, 22, TX); P2.t(g, D.acc.on ? '巡航 ' + P2.n(D.acc.set) : '本次 ' + P2.n(D.trip, 1) + ' km', 1160, 620, 21, D.acc.on ? GR : LT); } }
    },
    fast: [
      {box: [599, 105, 717, 70], key: D => { const k = lit(D); return D.over ? '!' : (k < 0 ? '-' : D.pw.id === 'use' ? '=' : '+') + Math.round(Math.abs(k) * 15); }, draw(g, D) {
        /* 超速时整排都红。停着时只用一种颜色 */
        const use = D.pw.id === 'use', p = lit(D), on = Math.round(Math.abs(p) * 15); for (let i = 0; i < 15; i++) { const c = D.over ? RD : p < 0 || i < 5 && !use ? GR : use ? YE : i < 10 ? RD : BL; if (D.over || (p < 0 ? 14 - i : i) < on) g.drawImage(P2.spr('rcL' + c, 1, 70, 70, q => { q.fillStyle = P2.rg(q, 35, 35, 2, 34, [[0, '#ffffff'], [.25, c], [.42, P2.rgba(c, .35)], [1, P2.rgba(c, 0)]]); q.fillRect(0, 0, 70, 70); }), 599 + i * 46.2, 105); }
      }},
      {box: [936, 246, 320, 160], key: D => D.kmh + D.over, draw(g, D) { P2.big(g, 'rcS', D.kmh, 1096, 326, 172, D.over ? RD : '#ffffff', {f: F.tech, max: 290}); }},
      {box: [1548, 490, 116, 58], key: D => { timer(D); return [now && now.toFixed(2), best && best.toFixed(2), run > 0].join('|'); }, draw(g) { P2.t(g, '0–100', 1552, 506, 18, LT, {f: F.tech, a: 'l'}); P2.t(g, '最快', 1552, 534, 17, LT, {a: 'l'}); P2.num(g, now == null ? '--.--' : now.toFixed(2), 1660, 505, 24, run > 0 ? YE : TX, {f: F.tech, a: 'r'}); P2.num(g, best == null ? '--.--' : best.toFixed(2), 1660, 533, 24, GR, {f: F.tech, a: 'r'}); }},
      row(0), row(1), row(2),
      /* 灯让给了转速，电功率在自己那行底下有一条 */
      {box: [954, 505, 290, 10], key: D => D.split ? '' + Math.round(D.el.k * 190) : '', draw(g, D) { const k = D.el.k, z = 956 + 284 / 3, x = z + k * 284 * (k < 0 ? 1 / 3 : 2 / 3); g.fillStyle = 'rgba(255,255,255,.14)'; g.fillRect(956, 507, 284, 5); g.fillStyle = k < 0 ? GR : YE; g.fillRect(Math.min(z, x), 507, Math.abs(x - z), 5); g.fillStyle = '#fff'; g.fillRect(z - 1, 505, 2, 9); }},
      {box: [1340, 386, 172, 164], key: D => { const q = ball(D); return q[0] + ',' + q[1] + (D.gs == null); }, draw(g, D) {
        /* 后面拖着刚走过的地方，停稳了就收掉 */
        const q = ball(D); if (Math.hypot(q[0] - 1430, q[1] - 468) < 2) tr.length = 0; if (tr.length > 26) tr.shift(); tr.push(q); tr.forEach((e, i) => { g.beginPath(); g.arc(e[0], e[1], 1.4 + i * .1, 0, TAU); g.fillStyle = 'rgba(255,58,44,' + i / 50 + ')'; g.fill(); }); g.beginPath(); g.arc(q[0], q[1], 7, 0, TAU); g.fillStyle = RD; g.fill(); P2.t(g, P2.n(D.gs, 2), 1346, 534, 22, TX, {f: F.tech, a: 'l'});
      }}
    ]
  });
})();
