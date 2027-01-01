/* 卡丁：捏出来的玩具赛道，粗墨边、白圈、糖果色的仪表。车是三维车的卡通画法，停在发车格上 */
'use strict';
(function () {
  const INK = '#2a2250', BOX = [604, 112, 712, 468], C = {pink: '#ff5d8f', gold: '#ffd23f', sky: '#3ec8ff', orange: '#ff9638', plum: '#9b6bff', mint: '#38dca4', red: '#ff4a4a', grey: '#c9cede', steel: '#8f97b5'};
  const NUM = {f: '"Titan One"', w: 400}, HAN = {f: F.cat, w: 400}, GEAR = {P: C.plum, R: C.red, N: C.steel, D: '#2fb4f5', M: C.orange, S: C.pink}, MINT = '#2fd39a';
  const num = (g, s, x, y, z, c, o) => P2.t(g, s, x, y, z, c || '#fff', Object.assign({line: [INK, Math.max(5, z * .24)]}, NUM, o)), han = (g, s, x, y, z, c, o) => P2.t(g, s, x, y, z, c || '#fff', Object.assign({line: [INK, Math.max(5, z * .26)]}, HAN, o));
  /* 斜边的牌子 */
  const slant = (g, x, y, w, h, k) => { const r = 5; g.beginPath(); g.moveTo(x + k + r, y); g.arcTo(x + w + k, y, x + w, y + h, r); g.arcTo(x + w, y + h, x, y + h, r); g.arcTo(x, y + h, x + k, y, r); g.arcTo(x + k, y, x + w + k, y, r); g.closePath(); };
  const plate = (g, x, y, w, h, col, k) => { slant(g, x, y + 4, w, h, k == null ? 9 : k); g.fillStyle = 'rgba(30,22,70,.35)'; g.fill(); slant(g, x, y, w, h, k == null ? 9 : k); g.fillStyle = col; g.fill(); g.lineWidth = 4; g.strokeStyle = INK; g.stroke(); };
  const tag = (g, s, x, y, w, col, fg, z) => { plate(g, x - w / 2 - 4, y - 15, w, 30, col, 7); const en = /^[ -~]+$/.test(s); P2.t(g, s, x, y + 1, (z || 20) - (en ? 2 : 0), fg || '#fff', Object.assign({max: w - 12}, en ? NUM : HAN)); };

  /* ---- 道具格 */
  const TILT = [-.06, .045, -.035], AT = [[312, 206], [426, 204], [540, 206]];
  function item(D, S, i) {
    const n = S.nav(), w = D.warn.length; if (i === 0) return n ? {k: 'n' + n.icon, col: n.icon === 'rear' ? C.red : C.sky, on: 1, text: P2.far(n), f: g => P2.arrow(g, n.icon, 0, -8, 62, '#fff')} : {k: '', col: C.sky, f: g => P2.arrow(g, 9, 0, 0, 60, '#fff')};
    if (i === 1) return {k: D.title || '', col: C.plum, on: !!D.title, f: g => P2.icon(g, 'note', 0, 0, 60, '#fff', {lw: 3})};
    return w ? {k: 'w' + w, col: C.gold, on: 1, text: w > 1 ? w + ' 条' : '', f: g => { P2.poly(g, [[0, -34], [36, 26], [-36, 26]]); g.lineJoin = 'round'; g.lineWidth = 10; g.strokeStyle = C.red; g.stroke(); g.fillStyle = '#fff'; g.fill(); P2.t(g, '!', 0, 8, 46, C.red, NUM); }} : {k: D.steerHeat ? 'h' : '', col: C.orange, on: !!D.steerHeat, f: g => P2.icon(g, 'steerHeat', 0, 0, 66, '#fff', {lw: 2.6})};
  }
  function box3(i, q) {
    return P2.spr('kt-it' + i, q.k + '|' + q.on + '|' + (q.text || ''), 132, 132, g => {
      g.translate(66, 62); P2.rr(g, -50, -44, 100, 100, 24); g.fillStyle = 'rgba(30,22,70,.35)'; g.fill(); P2.rr(g, -50, -50, 100, 100, 24); g.fillStyle = '#fff'; g.fill(); g.lineWidth = 5; g.strokeStyle = INK; g.stroke(); P2.rr(g, -41, -41, 82, 82, 17); g.fillStyle = q.on ? q.col : '#7f86b8'; g.fill(); g.save(); g.clip(); g.fillStyle = 'rgba(255,255,255,' + (q.on ? .22 : .10) + ')'; for (let j = -3; j < 4; j++) P2.poly(g, [[j * 34, -50], [j * 34 + 17, -50], [j * 34 - 33, 50], [j * 34 - 50, 50]]), g.fill(); g.restore();
      g.globalAlpha = q.on ? 1 : .5; g.save(); g.translate(0, 4); g.shadowColor = 'rgba(30,22,70,.55)'; g.shadowOffsetY = 4; q.f(g); g.restore(); g.globalAlpha = 1; P2.arc(g, -24, -24, 11, 280, 360, 5, 'rgba(255,255,255,.85)', 'round'); if (q.text) num(g, q.text, 0, 44, 24, '#fff', {max: 104});
    });
  }
  /* 换了东西就弹一下 */
  function slot(a, i) {
    let k = null, at = -9; const pop = D => { const t = D.t - at; return t < 0 || t > 1.2 ? 1 : 1 - Math.pow(2, -8 * t) * Math.cos(t * 15); };
    return {box: [a[0] - 92, a[1] - 92, 184, 184], key(D, S) { const q = item(D, S, i); if (k !== q.k) { at = k == null ? -9 : D.t; k = q.k; } return [k, q.on, q.text, pop(D).toFixed(3)].join('|'); }, draw(g, D, S) { const z = pop(D); g.translate(a[0], a[1]); g.rotate(TILT[i]); g.scale(z, z); g.drawImage(box3(i, item(D, S, i)), -66, -62); }};
  }
  /* ---- 油和电：两只瓶子 */
  function bottle(kind, v) {
    const low = v != null && v <= 20, e = kind === 'e', ph = e ? 3 : 0, W = 78, H = 132;
    return P2.spr('kt-' + kind, (v == null ? '-' : Math.round(v)) + '', W, H, g => {
      const body = d => { if (e) { P2.rr(g, 8 - d, 20 - d, 62 + 2 * d, 104 + 2 * d, 15 + d); } else { g.beginPath(); g.moveTo(28 - d, 24); g.lineTo(28 - d, 34); g.bezierCurveTo(6 - d, 42, 7 - d, 50, 7 - d, 64); g.lineTo(7 - d, 108); g.quadraticCurveTo(7 - d, 124 + d, 24, 124 + d); g.lineTo(54, 124 + d); g.quadraticCurveTo(71 + d, 124 + d, 71 + d, 108); g.lineTo(71 + d, 64); g.bezierCurveTo(71 + d, 50, 72 + d, 42, 50 + d, 34); g.lineTo(50 + d, 24); g.closePath(); } };
      P2.rr(g, e ? 24 : 24, e ? 6 : 6, 30, 18, 5); g.fillStyle = e ? C.grey : C.red; g.fill(); g.lineWidth = 4.5; g.strokeStyle = INK; g.stroke(); body(0); g.fillStyle = 'rgba(255,255,255,.62)'; g.fill(); g.save(); body(0); g.clip(); const y = 122 - (v || 0) / 100 * 92, a = low ? C.red : e ? MINT : '#ff9a2e', b = low ? '#ff8a7a' : e ? '#7df0c6' : '#ffc558';
      if (v != null) { for (const [c, o, q] of [[b, -4, 2.2], [a, 3, 0]]) { g.beginPath(); g.moveTo(0, H); for (let x = 0; x <= W; x += 3) g.lineTo(x, y + o + Math.sin(x * .13 + ph / 8 * TAU + q) * 3); g.lineTo(W, H); g.closePath(); g.fillStyle = c; g.fill(); } } g.fillStyle = 'rgba(255,255,255,.5)'; P2.rr(g, 14, e ? 32 : 58, 7, e ? 52 : 34, 4); g.fill(); g.restore(); body(0); g.lineWidth = 5; g.strokeStyle = INK; g.stroke();
      g.beginPath(); g.arc(39, 90, 18, 0, TAU); g.fillStyle = '#fff'; g.fill(); g.lineWidth = 3.5; g.stroke(); P2.icon(g, e ? 'bolt' : 'fuel', e ? 39 : 40, 90, 23, a, {lw: 2.6});
    });
  }
  /* ---- 百公里用时，从停住起算，记最快的一次。没跑过就空着 */
  const lap = {t: null, best: null, demo: null}; function sprint(D) { if (lap.demo !== D.demo) { lap.demo = D.demo; lap.t = lap.best = null; } if (!D.live || D.spd == null) { lap.t = null; return; } if (D.real < .5) lap.t = 0; else if (lap.t != null) { lap.t += D.dt; if (D.real >= 100) { if (lap.t > 3 && (lap.best == null || lap.t < lap.best)) lap.best = lap.t; lap.t = null; } else if (lap.t > 60) lap.t = null; } }
  /* ---- 圆地图：外圈跟着方向转，里面的路照着下一个路口画 */
  const TURNS = {2: -90, 3: 90, 4: -45, 5: 45, 6: -135, 7: 135, 8: 180, 19: 180, 21: -90, 22: 90, 24: 180, 25: -90, 26: 90, 28: 180, 65: -25, 66: 25}, MAP = [1592, 262, 82];
  function chart(g, D, S) {
    const [x, y, r] = MAP, face = P2.spr('kt-map', 'a', 200, 206, q => { q.translate(100, 98); q.beginPath(); q.arc(0, 6, r + 11, 0, TAU); q.fillStyle = 'rgba(30,22,70,.35)'; q.fill(); q.beginPath(); q.arc(0, 0, r + 11, 0, TAU); q.fillStyle = '#fff'; q.fill(); q.lineWidth = 5; q.strokeStyle = INK; q.stroke(); q.beginPath(); q.arc(0, 0, r - 12, 0, TAU); q.fillStyle = '#7be35f'; q.fill(); q.save(); q.clip(); q.fillStyle = '#69d653'; for (let i = -3; i < 4; i += 2) q.fillRect(-r, i * 22, r * 2, 22); q.restore(); q.lineWidth = 4; q.stroke(); });
    g.drawImage(face, x - 100, y - 98); const n = S.nav(); g.save(); g.beginPath(); g.arc(x, y, r - 14, 0, TAU); g.clip(); const back = n && n.icon === 'rear', turn = n && !back ? TURNS[n.icon] : null, L0 = turn == null ? 120 : 14 + Math.min(1, n.dist / 400) * 58, y0 = y + 26, p = []; for (let q = -30; q <= L0; q += 6) p.push([x, y0 - q]);
    if (turn != null) { const e = p[p.length - 1], a = turn * RAD, u = turn === 180 ? [[18, -14], [30, 0], [30, 90]] : [[Math.sin(a) * 120, -Math.cos(a) * 120]]; u.forEach(q => p.push([e[0] - (turn === 180 ? q[0] : -q[0]), e[1] + q[1]])); } g.lineJoin = g.lineCap = 'round'; for (const [w, c] of [[23, INK], [16, '#fff'], [11, '#7f89b2']]) { P2.poly(g, p, 1); g.lineWidth = w; g.strokeStyle = c; g.stroke(); } if (turn != null) { const e = p[Math.ceil((L0 + 30) / 6) - 1] || p[p.length - 2]; g.beginPath(); g.arc(e[0], e[1], 7, 0, TAU); g.fillStyle = C.gold; g.fill(); g.lineWidth = 3; g.strokeStyle = INK; g.stroke(); } g.restore();
    const me = P2.spr('kt-me', 'a', 40, 44, q => { P2.poly(q, [[20, 4], [35, 38], [20, 30], [5, 38]]); q.lineJoin = 'round'; q.lineWidth = 6; q.strokeStyle = INK; q.stroke(); q.fillStyle = C.pink; q.fill(); }); g.drawImage(me, x - 20, y0 - 22);
    if (D.heading != null) { const ring = P2.spr('kt-ring', 'a', 200, 200, q => { q.translate(100, 100); for (let i = 0; i < 24; i++) if (i % 6) { const c = P2.xy(0, 0, r - .5, i * 15); q.beginPath(); q.arc(c[0], c[1], i % 3 ? 2 : 3.2, 0, TAU); q.fillStyle = '#b9bfe0'; q.fill(); } ['北', '东', '南', '西'].forEach((c, i) => { q.save(); q.rotate(i * Math.PI / 2); P2.t(q, c, 0, -r + 1, 20, i ? INK : C.red, HAN); q.restore(); }); }); g.save(); g.translate(x, y); g.rotate(-D.heading * RAD); g.drawImage(ring, -100, -100); g.restore(); }
  }
  /* ---- 挂上 D 挡准备走：三盏灯落下来，一盏一盏亮 */
  const go = {was: null, at: -9}; function lamps(g, D) { const t = D.t - go.at; const y = 172 - 130 * Math.pow(Math.max(0, 1 - t / .35), 2) - 130 * Math.pow(Math.max(0, (t - 3) / .4), 2), n = t > 2.1 ? 3 : t > 1.4 ? 2 : t > .7 ? 1 : 0; P2.rr(g, 846, y - 36, 228, 78, 26); g.fillStyle = '#fff'; g.fill(); g.lineWidth = 5; g.strokeStyle = INK; g.stroke(); for (let i = 0; i < 3; i++) { const on = n === 3 || i <= n; g.beginPath(); g.arc(894 + i * 66, y + 3, 25, 0, TAU); g.fillStyle = n === 3 ? MINT : on ? C.red : '#4a4378'; g.fill(); g.lineWidth = 5; g.stroke(); if (on) P2.arc(g, 894 + i * 66, y + 3, 15, 290, 350, 5, 'rgba(255,255,255,.8)', 'round'); } }

  const power = (D, S) => D.pw.on ? S.sweep || D.pw.k : 0;
  /* 动力条的名字，压在条的上沿。往电池里充时是绿的 */
  const label = (g, s, x, hot) => tag(g, s, x, 577, Math.max(58, P2.w(g, s, 19, HAN) + 22), hot ? MINT : C.pink, '#fff', 19);
  const heat = f => f < .36 ? '#35c6ff' : f < .64 ? '#ffd23f' : f < .86 ? '#ff9638' : '#ff4f8b', revs = f => f < .5 ? '#35c6ff' : f < .8 ? '#ffd23f' : '#ff4a4a', SPD = [1664, 511];
  /* 一排格子：从 x 起，一格 w 宽，共 n 格，零在第 z 格前面；k 从 −1 到 1 */
  function cells(g, x, w, n, z, k, col) {
    const on = k >= 0 ? k * (n - z) : -k * z; for (let i = 0; i < n; i++) { const p = i - z, v = p >= 0 ? k >= 0 ? on - p : 0 : k < 0 ? on + p + 1 : 0, q = x + i * w; slant(g, q, 596, w - 4, 24, 4); g.fillStyle = p < 0 ? '#3a4a78' : '#4b4188'; g.fill(); if (v > .04) { g.globalAlpha = Math.min(1, v); g.fillStyle = p < 0 ? '#35e0a6' : col(p / (n - z)); g.fill(); g.fillStyle = 'rgba(255,255,255,.45)'; g.fillRect(q + 6, 599, w - 12, 5); g.globalAlpha = 1; } }
    if (z) { g.fillStyle = '#fff'; g.fillRect(x + z * w - 2, 592, 4, 32); }
  }
  /* 条里右头的数和单位；rim 是快满时的金边 */
  const write = (g, s, x, u, col) => { P2.num(g, s, x, 610, 26, col, Object.assign({a: 'r'}, NUM)); P2.t(g, u, x + 5, 611, 17, '#d9d5f6', Object.assign({a: 'l'}, NUM)); }, rim = (g, x, w) => { P2.rr(g, x, 584, w, 48, 22); g.lineWidth = 5; g.strokeStyle = C.gold; g.stroke(); };
  /* 成绩牌：开着时是用时和里程，越野时是坡度，停着时是这次用了多少电 */
  const board = D => D.temps.map(q => [q.name, q.t, P2.heat(q, '#fff')]).concat(D.pw.id === 'use' && D.us.on ? (D.us.kind === 'charge' ? [['充进', D.us.sum + ' kWh', '#8ff0c8'], ['充了', D.us.time.replace(/ /g, ''), C.gold]] : [['用了', D.us.sum + ' kWh', C.gold], ['测了', D.us.time.replace(/ /g, ''), '#fff'], ['还能用', D.us.left.replace(/ /g, '') || '--', '#8ff0c8']]) : D.off && D.pitch != null ? [['坡度', Math.round(D.pitchF) + '°', C.gold], ['侧倾', Math.round(D.rollF) + '°', '#8ff0c8'], ['本次', P2.n(D.trip, 1) + ' km', '#fff']] : [['用时', P2.time(D.tripT).replace(/ /g, ''), C.gold]].concat(lap.best == null ? [] : [['百公里', lap.best.toFixed(1) + ' 秒', '#8ff0c8']], [['本次', P2.n(D.trip, 1) + ' km', '#fff']]), [['总里程', P2.n(D.odo) + ' km', '#fff']]);
  const th = {
    note: 550, name: '卡丁', tip: '道具格、氮气条和圈速', color: '#ff5d8f', window: {x: 612, y: 124, w: 680, h: 440}, loop: 1, wall: {pic: 'wall.webp', over: 0}, need: ['tilt', 'gps'],
    car: {box: BOX, look: {style: 'toon', outline: 2.6, outlineColor: INK, sky: '#ffffff', hor: '#fff2ea', gnd: '#c9d3ea', key: '#fffaf0', keyDir: [-.46, .77, .44], shadow: .6}, cam: {yaw: .42, pitch: .125, dist: 10, fov: 2 * Math.atan(BOX[3] / 2 / 1100), hor: (246 - BOX[1]) / BOX[3]}},
    key: (D, S) => P2.key(D) + '|' + [D.title, D.artist, D.pw.id === 'use' ? board(D).join() : '', D.off ? Math.round(D.pitchF) + ',' + Math.round(D.rollF) : '', P2.time(D.tripT), lap.best].join('|'),
    /* 顶上一道深色的棚檐：原厂的挡位和灯都是浅色的，压在白云上看不清 */
    base(g, D, S) {
      g.fillStyle = 'rgba(30,22,70,.30)'; for (let i = 0; i < 48; i++) { g.beginPath(); g.arc(20 + i * 40, 109, 20, 0, Math.PI); g.fill(); } for (let i = 0; i < 48; i++) { g.beginPath(); g.arc(20 + i * 40, 104, 18, 0, Math.PI); g.closePath(); g.fillStyle = i % 2 ? '#fff8ea' : [C.pink, C.gold, C.sky, C.mint][(i >> 1) % 4]; g.fill(); g.lineWidth = 4; g.strokeStyle = INK; g.stroke(); }
      g.fillStyle = '#2d2560'; g.fillRect(0, 0, 1920, 105); g.fillStyle = '#342b6d'; for (let i = -2; i < 50; i += 2) P2.poly(g, [[i * 40, 0], [i * 40 + 40, 0], [i * 40 + 10, 105], [i * 40 - 30, 105]]), g.fill(); g.fillStyle = INK; g.fillRect(0, 102, 1920, 5);
      if (S.mapped) { const w = th.window; g.clearRect(w.x, w.y, w.w, w.h); }
    },
    slow(g, D, S) {
      const m = S.mapped, n = S.nav(), W = D.warn; if (m) { const w = th.window; for (const [d, c] of [[15, INK], [10, '#ffffff'], [5, INK]]) { P2.rr(g, w.x - d, w.y - d, w.w + 2 * d, w.h + 2 * d, 26 + d); g.save(); g.clip(); g.fillStyle = c; g.fillRect(w.x - d, w.y - d, w.w + 2 * d, w.h + 2 * d); g.restore(); } g.save(); g.globalCompositeOperation = 'destination-out'; P2.rr(g, w.x, w.y, w.w, w.h, 26); g.fill(); g.restore(); }
      /* 原厂的 READY、示廓灯、EV 亮着时，后面垫一块深色 */
      const dark = (x, y, w, h) => { P2.rr(g, x - w / 2, y - h / 2, w, h, 9); g.fillStyle = 'rgba(42,34,80,.82)'; g.fill(); }; if (D.live) { dark(449, 129, 100, 28); if (D.pos) dark(1744, 268, 58, 32); if (D.engOn === false) dark(216, 568, 52, 30); }
      /* 道具格下面：路名、歌名。地图开着时，提醒也放这里 */
      let y = 288; const strip = (ic, s, col, fg) => { const w = Math.min(330, P2.w(g, s, 21, HAN) + 50); plate(g, 262, y - 16, w, 32, col, 8); P2.icon(g, ic, 285, y, 21, fg || '#fff', {lw: 2.6}); P2.t(g, s, 302, y + 1, 21, fg || '#fff', Object.assign({a: 'l', max: 286}, HAN)); y += 40; };
      if (W.length && m) strip('warn', W[0] + (W.length > 1 ? '  还有 ' + (W.length - 1) + ' 条' : ''), C.gold, INK); if (n && n.road) strip('flag', n.road, n.icon === 'rear' ? C.red : '#1f8fe0'); if (D.title && y < 330) strip('note', D.title + (D.artist ? '  ' + D.artist : ''), '#8354e8');
      if (W.length && !m) W.slice(0, 3).forEach((s, i) => { const t = s + (i === 2 && W.length > 3 ? '  还有 ' + (W.length - 3) + ' 条' : ''), w = Math.min(560, P2.w(g, t, 25, HAN) + 74), y = 146 + i * 44; plate(g, 960 - w / 2 - 5, y - 19, w, 38, C.gold, 10); P2.icon(g, 'warn', 960 - w / 2 + 26, y - 1, 27, C.red, {lw: 2.8}); P2.t(g, t, 960 + 14, y + 1, 25, INK, Object.assign({max: w - 70}, HAN)); });
      /* 胎压像名次牌，有问题的那只排到最前面 */
      const T = D.tyre.map((t, i) => ({t, n: ['左前', '右前', '左后', '右后'][i], c: [C.pink, C.sky, C.gold, C.mint][i]})).sort((a, b) => (b.t.bad ? 1 : 0) - (a.t.bad ? 1 : 0)); T.forEach((q, i) => { const x = 178 - i * 5 + (q.t.bad ? 14 : 0), y = 366 + i * 34; plate(g, x, y - 14, 178, 28, q.t.bad ? C.red : 'rgba(42,34,80,.86)', 7); g.save(); slant(g, x, y - 14, 178, 28, 7); g.clip(); g.fillStyle = q.t.bad ? '#fff' : q.c; g.beginPath(); g.moveTo(x, y - 14); g.lineTo(x + 66, y - 14); g.lineTo(x + 59, y + 14); g.lineTo(x, y + 14); g.fill(); g.restore(); P2.t(g, q.n, x + 34, y + 1, 19, q.t.bad ? C.red : INK, HAN); P2.t(g, P2.n(q.t.p, 1), x + 92, y + 1, 21, '#fff', NUM); P2.t(g, q.t.t == null ? '' : Math.round(q.t.t) + '°', x + 146, y + 1, 18, q.t.bad ? '#fff' : '#c9c4ee', NUM); });
      /* 两只瓶子和旁边的数 */
      g.drawImage(bottle('f', D.fuel), 264, 504); g.drawImage(bottle('e', D.soc), 442, 504);
      for (const [x, v, km] of [[352, D.fuel, D.dte], [530, D.soc, D.ev]]) { num(g, P2.n(v) + '%', x, 556, 32, v != null && v <= 20 ? '#ff8a8a' : '#fff', {a: 'l', max: 84}); num(g, P2.n(km) + ' km', x, 592, 20, '#fff', {a: 'l', max: 86}); }
      /* 动力条的壳 */
      P2.rr(g, 636, 594, 648, 44, 20); g.fillStyle = 'rgba(30,22,70,.35)'; g.fill(); P2.rr(g, 632, 584, 656, 48, 22); g.fillStyle = '#fff'; g.fill(); g.lineWidth = 5; g.strokeStyle = INK; g.stroke(); g.fillStyle = INK; for (const [x, w] of D.split ? [[640, 316], [964, 316]] : [[640, 640]]) { P2.rr(g, x, 591, w, 34, 15); g.fill(); }
      /* 右上角：时间、水温、变速箱、用时 */
      const R = 1482, B = board(D), st = B.length > 6 ? 25 : B.length > 5 ? 27 : 29; plate(g, 1318, 156, 176, 48 + B.length * st, 'rgba(42,34,80,.74)', 0); num(g, D.clock, R, 177, 29, '#fff', {a: 'r', line: null}); (/[一-龥]/.test(D.air) ? han : num)(g, D.air.replace(' °C', '°C'), 1330, 178, 19, '#cfe9ff', {a: 'l', max: 62, line: null}); B.forEach((q, i) => { const y = 183 + st + i * st, en = !/[一-龥]/.test(q[1]); (en ? num : han)(g, q[1], R, y, en ? 18 : 21, q[2], {a: 'r', max: 96, line: null}); han(g, q[0], 1330, y, 19, '#d9d5f6', {a: 'l', max: 58, line: null}); });
      /* 圆地图下面：模式、四驱、动力方式 */
      [[D.mode, C.pink, 1533, 92], [D.four, C.sky, 1610, 46], [D.hyb, MINT, 1668, 54]].forEach(q => tag(g, q[0] || '--', q[2], 384, q[3], q[1], '#fff', 19)); if (D.locks.length && (D.off || D.four === '4L' || D.lockF || D.lockR)) D.locks.forEach((q, i, l) => tag(g, q[0], 1594 + (i - (l.length - 1) / 2) * 96, 421, 78, q[1] ? C.gold : 'rgba(42,34,80,.86)', q[1] ? INK : '#fff'));
      else if (D.over) tag(g, '超速', 1594, 421, 74, C.red); else if (D.acc.on) tag(g, '巡航 ' + (D.acc.set ? P2.n(D.acc.set) : ''), 1594, 421, 112, MINT); tag(g, 'km/h', 1610, 602, 70, INK, '#fff', 19);
      /* 挡位 */
      const G = D.gear || '-'; g.beginPath(); g.arc(1318, 510, 47, 0, TAU); g.fillStyle = 'rgba(30,22,70,.35)'; g.fill(); g.beginPath(); g.arc(1318, 504, 47, 0, TAU); g.fillStyle = '#fff'; g.fill(); g.lineWidth = 5; g.strokeStyle = INK; g.stroke(); g.beginPath(); g.arc(1318, 504, 37, 0, TAU); g.fillStyle = GEAR[G] || C.steel; g.fill(); num(g, G, 1318, 507, 52); P2.arc(g, 1318, 504, 30, 300, 345, 5, 'rgba(255,255,255,.8)', 'round'); if (D.gearN) { g.beginPath(); g.arc(1354, 536, 17, 0, TAU); g.fillStyle = C.gold; g.fill(); g.lineWidth = 4; g.strokeStyle = INK; g.stroke(); P2.t(g, D.gearN, 1354, 538, 23, INK, NUM); }
    },
    fast: AT.map(slot).concat([
      /* 动力条：左边四格是往电池里充，右边十四格出力，快满时套一圈金边。混动时分成两条：转速、电功率 */
      {box: [628, 556, 664, 84], key: (D, S) => D.split ? '' : [P2.pw(D), P2.step(power(D, S), 1 / 400)].join(), draw(g, D, S) { const k = power(D, S), q = P2.pw(D); cells(g, 650, 28, 18, 4, k, heat); if (k > .85) rim(g, 632, 656); label(g, q[1], 700, q[2]); write(g, q[0], D.pw.id === 'rpm' ? 1234 : 1232, D.pw.u, q[2] ? '#7df0c6' : '#fff'); }},
      {box: [628, 556, 334, 84], key: D => D.split ? D.rp.text + ',' + P2.step(D.rp.k, 1 / 160) : '', draw(g, D, S) { const k = Math.max(D.rp.k, S.sweep); cells(g, 650, 22, 8, 0, k, revs); if (k > 5 / 6) rim(g, 632, 326); label(g, '转速', 690); write(g, D.rp.text, 908, 'rpm', '#fff'); }},
      {box: [958, 556, 334, 84], key: D => D.split ? P2.el(D) + ',' + P2.step(D.el.k, 1 / 160) : '', draw(g, D, S) { const k = S.sweep || D.el.k, q = P2.el(D); cells(g, 974, 21, 9, 3, k, heat); if (k > .85) rim(g, 962, 326); label(g, q[1], 1018, q[2]); write(g, q[0], 1232, 'kW', q[2] ? '#7df0c6' : '#fff'); }},
      {box: [1072, 558, 198, 40], key: D => (P2.facts(D)[0] || []).join(), draw(g, D) { const f = P2.facts(D)[0]; plate(g, 1084, 562, 172, 30, C.gold, 7); P2.rich(g, (f[1] + ' ' + f[2]).trim(), 1248, 578, 23, INK, {a: 'r', num: NUM, zh: NUM, small: 17}); P2.t(g, f[0], 1098, 578, 19, INK, Object.assign({a: 'l', max: 66}, HAN)); }},
      {box: [1490, 160, 204, 206], key: (D, S) => { const n = S.nav(); return 'm' + (D.heading == null ? '' : P2.step(D.heading, 1)) + (n ? '|' + n.icon + '|' + P2.step(Math.min(400, n.dist), 5) : ''); }, draw: chart},
      /* 车速：斜着的大数字，墨边外面再一圈白 */
      {box: [1302, 399, 380, 210], key: D => D.kmh + (D.over ? '!' : ''), draw(g, D) {
        const V = D.kmh, z = V.length > 2 ? 132 : 152, o = Object.assign({a: 'r'}, NUM), t = (y, c, line) => P2.t(g, V, 0, y, z, c, Object.assign({line}, o)); g.translate(SPD[0] - 12, SPD[1]); g.transform(1, -.085, -.10, 1, 0, 0); t(8, 'rgba(30,22,70,.35)', ['rgba(30,22,70,.35)', 34]); t(0, INK, [INK, 34]); t(0, '#fff', ['#fff', 20]); t(0, P2.lg(g, 0, -56, 0, 56, D.over ? ['#ff7a7a', '#ff7a7a', '#ff3b4e', '#ff3b4e'] : ['#ffd83a', '#ffd83a', '#ff9a2e', '#ff9a2e']), [INK, 7]);
      }},
      {box: [840, 0, 240, 220], key(D) { sprint(D); if (go.was === 'P' && D.gear === 'D' && D.real < 1) go.at = D.t; go.was = D.gear; const t = D.t - go.at; return t < 0 || t > 3.4 || D.warn.length ? '' : t < .36 || t > 2.99 ? t.toFixed(2) : 'n' + Math.floor(t / .7); }, draw: lamps}
    ])
  };
  Theme('kart', th);
})();
