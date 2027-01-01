/* 海岸：傍晚的海滨大道，车停在晚霞里。左下是小地图，右上的星级是超速 */
'use strict';
(function () {
  const WH = '#ffffff', GN = '#9af08c', BL = '#6fbcff', YE = '#ffd84a', PK = '#ff7cc6', RD = '#ff4b4b', OR = '#ffab4a', K = 'rgba(10,6,20,.92)';
  const I = {f: F.out, italic: true, line: [K, 7]}, T = {line: [K, 5]}, L = o => Object.assign({}, T, o), N = o => Object.assign({}, I, o);
  const M = {x: 252, y: 398, w: 306, h: 184, cx: 405, cy: 540}, X0 = 1336, PW = 316;
  const WAY = {2: '左转', 3: '右转', 4: '靠左前方', 5: '靠右前方', 6: '左后方转弯', 7: '右后方转弯', 8: '掉头', 19: '掉头', 9: '直行', 1: '沿路走', 10: '到途经点', 11: '进环岛', 12: '出环岛', 13: '到服务区', 14: '到收费站', 15: '到目的地', 16: '进隧道', 17: '进环岛', 18: '出环岛', 20: '直行', 21: '环岛左转', 22: '环岛右转', 23: '环岛直行', 24: '环岛掉头', 25: '环岛左转', 26: '环岛右转', 27: '环岛直行', 28: '环岛掉头', 65: '靠左走', 66: '靠右走'};
  /* 小地图上的黄线往哪边拐，斜着拐的是 SOFT */
  const LEFT = [2, 4, 6, 8, 21, 25, 65], RIGHT = [3, 5, 7, 19, 22, 26, 66], SOFT = [4, 5, 65, 66];
  /* 前方 z 米在小地图上往上多少像素：近处疏、远处密，两百米外的路口也放得下 */
  const up = z => z >= 0 ? 132 * (1 - Math.exp(-z / 48)) : Math.max(-36, z * 2.4), stars = D => !D.over ? 0 : Math.min(5, 1 + Math.floor((D.spd - D.limit) / 10));
  /* 一句话里几种颜色，居中，太长就整句压窄 */
  function say(g, parts, x, y, size, max) { const w = parts.map(p => P2.w(g, p[0], size, T)), all = w.reduce((a, b) => a + b, 0), k = Math.min(1, max / all); g.save(); g.translate(x - all * k / 2, y); g.scale(k, 1); let q = 0; parts.forEach((p, i) => { P2.t(g, p[0], q, 0, size, p[1], L({a: 'l', line: [K, 7]})); q += w[i]; }); g.restore(); }
  /* 停着又没别的要说时，底下那句说电用到哪去了。变得勤，单独一块 */
  const rest = (D, S) => D.pw.id === 'use' && D.us.on && !D.warn.length && D.gear !== 'R' && !S.nav();
  /* 一行：左边名字右边数，底下一条；z 是零在几成的地方，k 是 −1 到 1 */
  function row(g, y, q, u, z, k, col) {
    const t = q[2] ? GN : WH; P2.t(g, q[1], X0, y, 21, q[2] ? GN : '#ffe9f4', L({a: 'l'})); P2.rich(g, q[0] + ' ' + u, X0 + PW, y - 1, 31, t, {a: 'r', num: I, zh: T, line: [K, 6], small: 20});
    g.fillStyle = K; g.fillRect(X0 - 3, y + 14, PW + 6, 15); g.fillStyle = 'rgba(255,255,255,.18)'; g.fillRect(X0, y + 17, PW, 9); const x = X0 + PW * z, w = (k < 0 ? z : 1 - z) * PW * k; g.fillStyle = k < 0 ? GN : col; g.fillRect(Math.min(x, x + w), y + 17, Math.abs(w), 9); if (z) { g.fillStyle = WH; g.fillRect(x - 1.5, y + 13, 3, 17); }
  }
  const cut = (s, n) => s && s.length > n ? s.slice(0, n - 1) + '…' : s || '';
  Theme('coast', {
    name: '海岸', tip: '日落海滨大道，小地图加星级', color: '#ff8a5c', window: {x: 640, y: 130, w: 640, h: 440},
    need: ['gps'],
    car: {box: [652, 150, 616, 534], look: {sky: '#6a4a9a', hor: '#ffb48a', gnd: '#2a1a30', key: '#ffc79a', keyDir: [-.5, .42, -.62], box: 1.1, exposure: 1.15, shadow: .92}, cam: {yaw: .56, pitch: .11, dist: 13.5, fov: .4, hor: .2622}},
    loop: 1, wall: {pic: 'wall.webp', over: 0},
    /* 字底下压一层很淡的暗，天多亮都看得清 */
    base(g) { const p = (x0, x1, y0, h, a) => { const q = P2.lg(g, x0, 0, x1, 0, ['rgba(16,8,34,0)', [.45, 'rgba(16,8,34,' + a * .72 + ')'], 'rgba(16,8,34,' + a + ')']); g.fillStyle = q; g.fillRect(Math.min(x0, x1), y0, Math.abs(x1 - x0), h); }; p(1180, 1920, 0, 720, .58); p(720, 0, 0, 720, .34); },
    key: D => P2.key(D) + '|' + D.title + '|' + D.artist + '|' + D.nav.cur,
    slow(g, D, S) {
      const q = D.gear, n = S.nav(), w = D.warn;
      /* 小地图下面两条：绿的是电，蓝的是油 */
      const e = D.soc, f = D.fuel, hw = M.w / 2 - 3; g.fillStyle = K; g.fillRect(M.x - 3, M.y + M.h + 4, M.w + 6, 15); P2.bar(g, M.x, M.y + M.h + 7, hw, 9, e / 100, e != null && e <= 10 ? RD : '#66c56a', 'rgba(102,197,106,.28)'); P2.bar(g, M.x + hw + 6, M.y + M.h + 7, hw, 9, f / 100, f != null && f <= 10 ? RD : '#4f9fe6', 'rgba(79,159,230,.28)');
      P2.t(g, P2.n(e) + '%', M.x + 2, 620, 21, e != null && e <= 10 ? RD : GN, L({a: 'l'})); P2.t(g, P2.n(D.ev) + ' km', M.x + hw - 2, 620, 21, WH, L({a: 'r'})); P2.t(g, P2.n(f) + '%', M.x + hw + 10, 620, 21, f != null && f <= 10 ? RD : BL, L({a: 'l'})); P2.t(g, P2.n(D.dte) + ' km', M.x + M.w - 2, 620, 21, WH, L({a: 'r'}));
      /* 小地图上面：下一个路口；越野时是桥锁 */
      if (n) { P2.rr(g, M.x, M.y - 62, M.w, 56, 8); g.fillStyle = 'rgba(12,10,26,.72)'; g.fill(); P2.arrow(g, n.icon, M.x + 34, M.y - 34, 42, YE); P2.t(g, P2.far(n), M.x + 66, M.y - 46, 24, YE, N({a: 'l', line: null})); P2.t(g, n.road, M.x + 66, M.y - 20, 20, WH, {a: 'l', max: M.w - 78}); }
      else if (D.off || D.four === '4L') D.locks.forEach((k, i) => { P2.rr(g, M.x + i * 104, M.y - 42, 98, 34, 6); g.fillStyle = k[1] ? YE : 'rgba(12,10,26,.72)'; g.fill(); P2.t(g, k[0], M.x + 49 + i * 104, M.y - 24, 20, k[1] ? '#231500' : '#d9cfe6'); });
      /* 右上：钟、绿色的总里程 */
      P2.t(g, D.clock, 1682, 204, 44, WH, N({a: 'r', max: 200})); P2.t(g, (D.odo == null ? '-------' : ('0000000' + Math.round(D.odo)).slice(-7)) + ' km', 1708, 250, 36, GN, N({a: 'r', max: 270})); P2.t(g, '本次 ' + P2.n(D.trip, 1), 1708, 288, 21, WH, L({a: 'r'})); P2.t(g, D.air, 1572, 288, 21, '#ffd9c2', L({a: 'r'})); P2.temps(g, D.temps, 1708, 316, 23, {a: 'r', col: WH, dm: '#ffd9c2', small: 20, line: T.line});
      /* 右下：现在的路、挡位、模式。中间夹着方向盘加热的小牌子，开着时上下让开一点 */
      if (D.nav.cur) P2.t(g, D.nav.cur, 1654, D.split ? 348 : 396, 24, '#ffe2c4', L({a: 'r', max: 300})); P2.t(g, q ? q + (D.gearN || '') : '--', 1336, D.steerHeat ? 545 : 552, 62, q === 'R' ? RD : YE, N({a: 'l', max: 92})); P2.t(g, (D.mode || '--') + ' · ' + (D.four || '--') + ' · ' + (D.hyb || '--'), 1336, D.steerHeat ? 615 : 610, 21, WH, L({a: 'l', max: 196})); P2.t(g, 'km/h', 1652, 612, 24, WH, N({a: 'r', line: [K, 5]}));
      radio(g, D);
      /* 底下一句话：提醒最先，其次怎么走 */
      const Y = 618; if (w.length) { P2.icon(g, 'warn', 960 - Math.min(330, P2.w(g, w.slice(0, 3).join('，'), 27, T) / 2) - 26, Y - 1, 28, YE); say(g, [[w.slice(0, 3).join('，'), YE]], 960, Y, 27, 640); }
      else if (q === 'R') say(g, n && n.icon === 'rear' ? [['倒车，后方 ', WH], [n.dist.toFixed(1) + ' m', n.dist < .5 ? RD : YE]] : [['倒车', WH]], 960, Y, 27, 640);
      else if (n) say(g, [[P2.far(n) + '后', WH], [WAY[n.icon] || '看地图', YE], [n.road ? '，进入 ' : '', WH], [cut(n.road, 14), '#8fe0ff']], 960, Y, 27, 660);
      else if (D.acc.on) say(g, [['巡航 ', WH], [P2.n(D.acc.set) + ' km/h', GN]], 960, Y, 27, 640); else if (D.range != null && !rest(D, S)) say(g, [['总续航 ', WH], [P2.n(D.range) + ' km', GN]], 960, Y, 27, 640);
    },
    fast: [
      {box: [M.x - 1, M.y - 1, M.w + 2, M.h + 2], key: (D, S) => { const n = way(D, S); return 'm' + (D.heading == null ? '' : P2.step(D.heading, .5)) + (n ? '|' + n.icon + '|' + P2.step(Math.min(n.dist, 260), 2) : ''); }, draw: map},
      /* 动力：转速一条，电功率一条，左边绿的是往电池里充；纯电和停着时只有一条 */
      {box: [X0 - 6, 364, PW + 12, 48], key: D => D.split ? D.rp.text + ',' + P2.step(D.rp.k, 1 / 320) : '', draw: (g, D, S) => row(g, 382, [D.rp.text, '转速'], 'rpm', 0, Math.max(D.rp.k, S.sweep), D.rp.k > 5 / 6 ? RD : OR)},
      {box: [X0 - 6, 414, PW + 12, 48], key: D => (D.split ? P2.el(D) + ',' + P2.step(D.el.k, 1 / 200) : P2.pw(D) + ',' + P2.step(D.pw.on ? D.pw.k : 0, 1 / 220)), draw(g, D, S) { const s = D.split, k = S.sweep > 0 ? S.sweep : s ? D.el.k : D.pw.on ? D.pw.k : 0; row(g, 432, s ? P2.el(D) : P2.pw(D), s ? 'kW' : D.pw.u, 1 / 3, k, k > .7 ? PK : OR); }},
      {box: [X0 - 6, 468, PW + 12, 32], key: D => (P2.facts(D)[0] || []).join(), draw(g, D) { const f = P2.facts(D)[0]; P2.t(g, f[0], X0, 485, 21, '#ffe9f4', L({a: 'l'})); P2.rich(g, (f[1] + ' ' + f[2]).trim(), X0 + PW, 484, 27, WH, {a: 'r', num: I, zh: T, line: [K, 6], small: 20}); }},
      {box: [620, 596, 680, 44], key: (D, S) => rest(D, S) ? P2.facts(D).slice(1).join() : '', draw(g, D) { const l = []; P2.facts(D).slice(1).forEach((f, i) => l.push([(i ? '，' : '') + f[0] + ' ', WH], [(f[1] + ' ' + f[2]).trim(), YE])); say(g, l, 960, 618, 27, 660); }},
      {box: [1436, 490, 252, 122], key: D => D.kmh + (D.over ? '!' : ''), draw(g, D) { P2.t(g, D.kmh, 1562, 552, 104, D.over ? RD : WH, N({max: 190, line: [K, 11]})); }},
      {box: [1420, 128, 230, 48], key: D => { const n = stars(D); return n + (P2.flash('coast', n ? 'over' : '', D.t) ? '*' : ''); }, draw(g, D) { const n = stars(D), hot = P2.flash('coast', n ? 'over' : '', D.t); for (let i = 0; i < 5; i++) star(g, 1444 + i * 45, 152, i < n, hot); }}
    ]
  });
  const way = (D, S) => D.nav.on && S.set.clusterNav !== 'off' ? D.nav : null;
  function star(g, x, y, on, hot) {
    g.beginPath(); for (let i = 0; i < 10; i++) { const r = i % 2 ? 7.6 : 18, a = i * Math.PI / 5; g.lineTo(x + r * Math.sin(a), y + 1 - r * Math.cos(a)); } g.closePath(); g.lineJoin = 'round'; g.strokeStyle = K; g.lineWidth = 6; g.stroke(); g.fillStyle = on ? hot ? YE : WH : 'rgba(18,14,34,.55)'; g.fill(); g.strokeStyle = on ? '#fff' : 'rgba(255,255,255,.62)'; g.lineWidth = 1.8; g.stroke();
  }
  /* 小地图：我们在下面朝上，街区和“北”跟着车头转；黄线照导航走 */
  function map(g, D, S) {
    const n = way(D, S), h = (D.heading || 0) * RAD, line = (w, c) => { g.strokeStyle = c; g.lineWidth = w; g.stroke(); };
    g.save(); g.beginPath(); g.rect(M.x, M.y, M.w, M.h); g.fillStyle = 'rgba(20,18,38,.78)'; g.fill(); g.clip();
    g.save(); g.translate(M.cx, M.cy); g.rotate(-h); g.beginPath(); for (let a = -333; a < 340; a += 74) { g.moveTo(a, -330); g.lineTo(a, 330); g.moveTo(-330, a); g.lineTo(330, a); } line(9, 'rgba(150,140,190,.20)'); g.restore();
    const x = M.cx - 8, y0 = M.y + M.h + 4, y1 = M.y - 4, road = q => { g.beginPath(); g.moveTo(q, y0); g.lineTo(q, y1); }; g.lineCap = 'butt'; g.lineJoin = 'round'; road(x); line(74, '#0c0a1a'); line(68, '#6d6788'); road(x - 1); line(1.6, 'rgba(255,216,74,.55)');
    if (n) { const to = Math.min(n.dist, 260), t = n.icon, sd = LEFT.indexOf(t) >= 0 ? -1 : RIGHT.indexOf(t) >= 0 ? 1 : 0, y = M.cy - up(to); g.beginPath(); g.moveTo(M.cx, M.cy); g.lineTo(M.cx, y); if (n.dist < 260 && sd) g.lineTo(M.cx + sd * 260, y - (SOFT.indexOf(t) >= 0 ? 150 : 0)); line(12, 'rgba(0,0,0,.55)'); line(7, YE); }
    P2.poly(g, [[M.cx, M.cy - 18], [M.cx + 14, M.cy + 16], [M.cx, M.cy + 8], [M.cx - 14, M.cy + 16]]); line(6, K); g.fillStyle = WH; g.fill(); g.restore();
    g.strokeStyle = 'rgba(255,255,255,.42)'; g.lineWidth = 2; g.strokeRect(M.x + 1, M.y + 1, M.w - 2, M.h - 2);
    if (D.heading != null) { const u = -Math.sin(h), v = -Math.cos(h), hw = M.w / 2 - 15, k = Math.min(hw / Math.max(.001, Math.abs(u)), (v < 0 ? M.cy - M.y - 15 : M.y + M.h - M.cy - 15) / Math.max(.001, Math.abs(v))); const x = M.cx + u * k, y = M.cy + v * k; g.beginPath(); g.arc(x, y, 12, 0, TAU); g.fillStyle = '#0c0a1a'; g.fill(); P2.t(g, '北', x, y + 1, 17, WH); }
  }
  /* 左上：正在放的歌 */
  function radio(g, D) {
    if (!D.title) return; const x = 250, y = 176; g.fillStyle = P2.lg(g, x, 0, x + 380, 0, ['rgba(12,10,26,.72)', 'rgba(12,10,26,.5)', 'rgba(12,10,26,0)']); g.fillRect(x, y, 380, 62); g.fillStyle = PK; g.fillRect(x, y, 5, 62); [17, 30, 22, 11].forEach((h, i) => g.fillRect(x + 15 + i * 8, y + 46 - h, 5, h));
    P2.t(g, cut(D.title, 26), x + 54, y + 22, 25, WH, L({a: 'l', max: 326})); P2.t(g, cut(D.artist, 26), x + 54, y + 47, 18, '#ffb4dc', {a: 'l', max: 320});
  }
})();
