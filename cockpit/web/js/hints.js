/* 使用引导里会动的图，和常见问题旁边的小图。全是自己画的 SVG，没有照片，字用页面自己的。tips.js 用到时才读进来。
   Hints.play(host, name, tall)  在 host 里一遍遍地放一段，tall 是竖着的手机。返回停下来的函数
   Hints.small(name)             常见问题旁边那一小张，返回一段 SVG
   每一段有两个函数：html(tall) 画出来，move(t, q, tall) 按第几秒摆好。带 data-i 的才会动，q 按这个名字找它们 */
'use strict';
const Hints = (function () {
  const INK = '#eef1f3', DIM = '#8f9aa3', PANEL = '#1a1f24', KEY = '#2e363d';
  let N = 'h0', n = 0;

  /* ------------------------------------------------------------ 画图用的 */

  const ref = k => 'url(#' + N + k + ')';
  const G = (i, s, tr, a) => '<g' + (i ? ' data-i="' + i + '"' : '') + (tr ? ' transform="' + tr + '"' : '') + (a ? ' ' + a : '') + '>' + s + '</g>';
  const box = (x, y, w, h, r, fill, a) => '<rect x="' + x + '" y="' + y + '" width="' + w + '" height="' + h + '" rx="' + r + '" fill="' + fill + '" ' + (a || '') + '/>';
  const dot = (x, y, r, fill, a) => '<circle cx="' + x + '" cy="' + y + '" r="' + r + '" fill="' + fill + '" ' + (a || '') + '/>';
  const area = (d, fill, a) => '<path d="' + d + '" fill="' + fill + '" ' + (a || '') + '/>';
  const line = (d, c, w, a) => '<path d="' + d + '" fill="none" stroke="' + c + '" stroke-width="' + w + '" stroke-linecap="round" stroke-linejoin="round" ' + (a || '') + '/>';
  const T = (x, y, z, s, fill, a) => '<text x="' + x + '" y="' + y + '" font-size="' + z + '" fill="' + fill + '" ' + (a || '') + '>' + s + '</text>', MID = 'text-anchor="middle"', NUM = 'class="t-n"', NM = NUM + ' ' + MID;
  const fade = (k, l) => '<linearGradient id="' + N + k + '" x1="0" y1="0" x2="0" y2="1">' + l.map(s => '<stop offset="' + s[0] + '" stop-color="' + s[1] + '" stop-opacity="' + (s[2] == null ? 1 : s[2]) + '"/>').join('') + '</linearGradient>';
  const glow = (k, c, a) => '<radialGradient id="' + N + k + '"><stop offset="0" stop-color="' + c + '" stop-opacity="' + a + '"/><stop offset="1" stop-color="' + c + '" stop-opacity="0"/></radialGradient>';
  const clip = (k, s) => '<clipPath id="' + N + k + '">' + s + '</clipPath>';
  /* 强调色跟着页面走 */
  const pill = (x, y, w, h, r) => '<rect class="t-fa" x="' + x + '" y="' + y + '" width="' + w + '" height="' + h + '" rx="' + r + '"/>';
  const key = (i, x, y, w, h, t, z, hot) => G(i, (hot ? pill(0, 0, w, h, h * .24) : box(0, 0, w, h, h * .24, KEY)) + '<text x="' + w / 2 + '" y="' + (h / 2 + z * .36) + '" font-size="' + z + '" ' + MID + (hot ? ' class="t-fk t-b"' : ' fill="' + INK + '"') + '>' + t + '</text>', 'translate(' + x + ' ' + y + ')');
  const tick = (x, y, r) => dot(x, y, r, '#5fd08e') + line('M' + (x - r * .42) + ' ' + (y + r * .02) + 'l' + r * .3 + ' ' + r * .32 + 'l' + r * .56 + ' ' + -r * .62, '#0c1f14', r * .2);

  /* 食指在原点的一只手。i 是名字，点下去那一圈叫 i + 'o' */
  const hand = i => G(i + 'o', '<circle r="30" fill="none" stroke="#fff" stroke-width="5"/>', '', 'opacity="0"') + G(i, G('', box(-15, 6, 30, 100, 15, '#000') + area('M-15 80V120Q-15 172 28 172H58Q96 172 96 126V88Q90 60 60 70H15z', ref('wrist0')), 'translate(7 9)', 'opacity=".3"')
    + area('M-13 92L-34 70Q-50 58 -56 72Q-60 82 -48 94L-14 134z', '#dfe4e8') + area('M-15 80V120Q-15 172 28 172H58Q96 172 96 126V88z', ref('wrist')) + box(65, 70, 30, 60, 14, '#f4f6f7') + box(40, 60, 29, 66, 14, '#f4f6f7') + box(13, 54, 30, 70, 15, '#f4f6f7') + box(-15, -2, 30, 116, 15, '#f4f6f7') + line('M15.500 66V104M41.500 72V106M67.500 80V108', '#b4bdc4', 2.500), '', 'opacity="0"');

  /* ------------------------------------------------------------ 仪表里的画面，都是 600×225 */

  const LOOK = {
    stock: ['#dfe5e9', '#59646d', '原厂画面'], sand: ['#ff9a2e', '#ffd9a8', '越野'], night: ['#ff3b5c', '#ffc2cc', '红夜'], steel: ['#7fe9ff', '#d5f7ff', '出击']
  };
  const defs = () => fade('sky1', [[0, '#1c0f08'], [.4, '#6b3110'], [.62, '#e08a35'], [.66, '#7a3a12'], [1, '#1b0c04']]) + fade('sky2', [[0, '#10040a'], [.6, '#3d0815'], [.64, '#6d0f22'], [1, '#14040a']]) + fade('sky3', [[0, '#0b2a38'], [.55, '#14506a'], [1, '#050d13']]) + glow('sun', '#ffd08a', .95) + glow('red', '#ff3b5c', .8) + glow('ice', '#9ff0ff', .8)
    + fade('road', [[0, '#141b21'], [1, '#232c33']]) + fade('dusk', [[0, '#0f1c26'], [.55, '#223d4d'], [.85, '#586c6d'], [1, '#c08d60']]) + fade('wood', [[0, '#262e34'], [.12, '#1a2025'], [1, '#12161a']]) + clip('scr', '<rect width="600" height="225" rx="14"/>') + fade('wrist', [[0, '#f4f6f7'], [.5, '#f4f6f7'], [1, '#f4f6f7', 0]]) + fade('wrist0', [[0, '#000'], [.4, '#000'], [1, '#000', 0]]);
  /* 越野车的侧面，130×74 */
  const suv = (x, y, z, c) => G('', line('M5 58V38Q5 32 11 31L24 28L36 9Q39 5 45 5H104Q109 5 110 10L114 29Q121 31 121 38V58H111M79 58H49M17 58H5M40 28H112M72 7V28M124 22V44', c, 4.5) + '<circle cx="33" cy="58" r="13" fill="none" stroke="' + c + '" stroke-width="4.500"/><circle cx="95" cy="58" r="13" fill="none" stroke="' + c + '" stroke-width="4.500"/>', 'translate(' + x + ' ' + y + ') scale(' + z + ')');
  /* 四分之三圈的表。左边车速满 160，右边油量满 100，图里油量不动 */
  const FUEL = 64;
  const arc = (r, k) => (2 * Math.PI * r * .75 * k).toFixed(1) + ' 9999';
  const dial = (id, x, y, r, c, w, v, u, plain) => '<circle cx="' + x + '" cy="' + y + '" r="' + r + '" fill="#000" fill-opacity="' + (plain ? 0 : .45) + '"/>' + '<circle cx="' + x + '" cy="' + y + '" r="' + r + '" fill="none" stroke="' + (plain ? '#2a3238' : '#fff') + '" stroke-opacity="' + (plain ? 1 : .16) + '" stroke-width="' + w + '" stroke-linecap="round" stroke-dasharray="' + arc(r, 1) + '" transform="rotate(135 ' + x + ' ' + y + ')"/>'
    + '<circle data-i="' + id + '" cx="' + x + '" cy="' + y + '" r="' + r + '" fill="none" stroke="' + c + '" stroke-width="' + w + '" stroke-linecap="round" stroke-dasharray="' + arc(r, v / (u === 'km/h' ? 160 : 100)) + '" transform="rotate(135 ' + x + ' ' + y + ')"/>' + '<text data-i="' + id + 'n" x="' + x + '" y="' + (y + r * .24) + '" font-size="' + r * .86 + '" fill="#fff" ' + NM + '>' + v + '</text>' + T(x, y + r * .62, r * .24, u, plain ? DIM : '#fff', MID + (plain ? '' : ' fill-opacity=".7"'));
  function look(k, id) {
    const c = LOOK[k][0], plain = k === 'stock'; let s = '';
    if (plain) s = box(0, 0, 600, 225, 0, '#0c1013') + line('M250 190H350M262 204H338', '#2f383f', 5) + suv(246, 92, .84, '#56636c') + T(300, 70, 36, 'D', INK, NM);
    if (k === 'sand') s = box(0, 0, 600, 225, 0, ref('sky1')) + dot(300, 128, 78, ref('sun')) + dot(300, 128, 25, '#ffdfae') + area('M0 146Q90 114 190 138T380 130T600 144V225H0z', '#5b2c10') + area('M0 172Q140 138 300 166T600 158V225H0z', '#32170a') + area('M0 202Q200 178 360 198T600 190V225H0z', '#170a04');
    if (k === 'night') { s = box(0, 0, 600, 225, 0, ref('sky2')); [[196, 58, 34], [236, 30, 28], [268, 66, 26], [306, 44, 30], [340, 20, 36], [380, 62, 30]].forEach((b, i) => { s += box(b[0], b[1], b[2], 144 - b[1], 0, '#1a0610') + line('M' + (b[0] + 8) + ' ' + (b[1] + 14) + 'V' + (124 - i * 5 % 23), i % 2 ? '#ff3b5c' : '#ff8fa1', 3, 'opacity=".75"') + line('M' + (b[0] + 8) + ' 152V' + (176 + i * 7 % 26), '#ff3b5c', 4, 'opacity=".28"'); });
      s += dot(300, 150, 64, ref('red')) + box(262, 128, 76, 22, 8, '#23070f') + box(266, 134, 22, 6, 3, '#ff5a73') + box(312, 134, 22, 6, 3, '#ff5a73'); }
    if (k === 'steel') { s = box(0, 0, 600, 225, 0, ref('sky3')) + dot(300, 64, 150, ref('ice')); [[-250, -150], [-120, -60], [-26, 26], [60, 120], [150, 250]].forEach(b => { s += area('M300 40L' + (300 + b[0]) + ' 225H' + (300 + b[1]) + 'z', '#c9f6ff', 'opacity=".1"'); });
      s += area('M226 140L250 108H282L290 122H310L318 108H350L374 140V172H346L334 152L326 225H274L266 152L254 172H226z', '#06151f') + area('M284 104L290 76L300 68L310 76L316 104L306 116H294z', '#0b2230') + line('M291 92H297M303 92H309', '#c9f6ff', 4) + dot(300, 160, 20, ref('ice')) + dot(300, 160, 6, '#dffbff') + line('M238 142H258M342 142H362', '#7fe9ff', 4) + line('M206 40H236L252 58H348L364 40H394', '#7fe9ff', 3, 'opacity=".6"'); }
    return s + dial(id + 'a', 118, 116, 78, c, plain ? 5 : 9, '62', 'km/h', plain) + dial(id + 'b', 482, 116, 78, c, plain ? 5 : 9, '' + FUEL, '油量 %', plain) + (plain ? '' : T(300, 34, 26, '14:26', '#fff', NM + ' fill-opacity=".85"'));
  }
  /* 仪表外框和里面的几层画面。ks 从底下往上排，id 是前缀 */
  const cluster = (id, x, y, w, ks) => { const z = w / 600; return G(id, box(-9, -9, 618, 243, 22, '#2a3239') + box(-3, -3, 606, 231, 17, '#05080a') + G('', ks.map((k, i) => clip(id + k, '<rect data-i="' + id + k + 'c" width="' + (i ? 0 : 600) + '" height="225"/>') + G(id + k, look(k, id + k), '', i ? 'clip-path="' + ref(id + k) + '"' : '')).join('') + '<rect data-i="' + id + 'e" x="-20" y="0" width="5" height="225" fill="#fff" opacity="0"/>', '', 'clip-path="' + ref('scr') + '"'), 'translate(' + x + ' ' + y + ') scale(' + z + ')'); };

  /* ------------------------------------------------------------ 动起来用的 */

  const lim = v => v < 0 ? 0 : v > 1 ? 1 : v, at = (t, a, b) => lim((t - a) / (b - a)), soft = x => x < .5 ? 4 * x * x * x : 1 - Math.pow(2 - 2 * x, 3) / 2, mix = (a, b, x) => a + (b - a) * x, go = (t, a, b) => soft(at(t, a, b));
  /* 进来、停一会、出去 */
  const show = (t, a, b, c, d) => Math.min(at(t, a, b), 1 - at(t, c, d));
  /* 沿着 [[秒, x, y], …] 走，两点之间先慢后快再慢 */
  const along = (l, t) => { let i = 0; while (i < l.length - 2 && t >= l[i + 1][0]) i++; const a = l[i], b = l[i + 1], x = go(t, a[0], b[0]); return [mix(a[1], b[1], x), mix(a[2], b[2], x)]; };
  const r1 = v => Math.round(v * 10) / 10;
  function finder(root) {
    const el = {}, had = {}; root.querySelectorAll('[data-i]').forEach(e => { el[e.getAttribute('data-i')] = e; });
    const q = (i, a, v) => { const e = el[i], k = i + ' ' + a; if (!e || had[k] === v) return; had[k] = v; if (a === 'text') e.textContent = v; else e.setAttribute(a, v); };
    q.op = (i, v) => q(i, 'opacity', Math.round(v * 100) / 100);
    q.to = (i, x, y, z) => q(i, 'transform', 'translate(' + r1(x) + ' ' + r1(y) + ')' + (z == null || z === 1 ? '' : ' scale(' + Math.round(z * 1000) / 1000 + ')'));
    /* 手：走到哪，哪几秒点下去，按住不放的 [从, 到] */
    q.hand = (i, t, path, taps, hold, big, from, till) => { const p = along(path, t); let press = 0; taps.forEach(a => { press = Math.max(press, 1 - Math.abs(at(t, a - .16, a + .16) * 2 - 1)); }); (hold || []).forEach(h => { press = Math.max(press, show(t, h[0] - .15, h[0], h[1], h[1] + .15)); });
      q.to(i, p[0], p[1], big * (1 - .1 * press)); q.op(i, show(t, from, from + .3, till, till + .3)); let k = 0, w = null; taps.concat((hold || []).map(h => h[0])).forEach(a => { const x = at(t, a, a + .5); if (t >= a && x < 1) { k = x; w = a; } }); const s = w == null ? p : along(path, w); q.to(i + 'o', s[0], s[1], big * (.4 + 1.3 * k)); q.op(i + 'o', w == null ? 0 : .9 * (1 - k)); };
    /* 表上的数 */
    q.gauge = (i, v, u) => { q(i + 'a', 'stroke-dasharray', arc(78, v / 160)); q(i + 'an', 'text', '' + Math.round(v)); if (u != null) { q(i + 'b', 'stroke-dasharray', arc(78, u / 100)); q(i + 'bn', 'text', '' + Math.round(u)); } };
    /* 新画面 l = [[哪一套, 从, 到], …] 一层层从左往右盖上来，边上有一道光 */
    q.wipe = (id, t, l) => { let lit = 0; l.forEach(w => { const x = go(t, w[1], w[2]); q(id + w[0] + 'c', 'width', r1(600 * x)); if (x > 0 && x < 1) { lit = .8; q(id + 'e', 'x', r1(600 * x - 3)); } }); q(id + 'e', 'opacity', lit); };
    return q;
  }
  const speedy = t => 62 + 7 * Math.sin(t * .8) + 2 * Math.sin(t * 2.3);

  /* ------------------------------------------------------------ 坐在车里看出去 */

  /* 自己这条车道两边的虚线，近大远小。V 是路的尽头 */
  const DASH = [0, 1, 2, 3, 4, 5];
  const street = (V, w, h) => box(0, 0, w, h, 0, ref('dusk')) + area('M0 ' + (V[1] + 4) + 'L' + w * .12 + ' ' + (V[1] - 34) + 'L' + w * .24 + ' ' + (V[1] - 8) + 'L' + w * .37 + ' ' + (V[1] - 46) + 'L' + w * .52 + ' ' + (V[1] - 10) + 'L' + w * .7 + ' ' + (V[1] - 40) + 'L' + w * .86 + ' ' + (V[1] - 12) + 'L' + w + ' ' + (V[1] - 30) + 'V' + (V[1] + 6) + 'H0z', '#1d2b34') + box(0, V[1], w, h - V[1], 0, '#1b2226') + area('M' + (V[0] - 7) + ' ' + V[1] + 'H' + (V[0] + 7) + 'L' + (V[0] + (h - V[1]) * 4.6) + ' ' + h + 'H' + (V[0] - (h - V[1]) * 4.6) + 'z', ref('road'))
    + line('M' + (V[0] - 7) + ' ' + V[1] + 'L' + (V[0] - (h - V[1]) * 4.4) + ' ' + h + 'M' + (V[0] + 7) + ' ' + V[1] + 'L' + (V[0] + (h - V[1]) * 4.4) + ' ' + h, '#7d8a92', 3) + DASH.map(i => '<path data-i="dash' + i + '" fill="#dfe5e9"/>').join('');
  const drive = (q, V, h, d, L) => DASH.forEach(i => { const z = (i + d % 1) / DASH.length, a = Math.pow(z, 2.4), b = Math.pow(z + .075, 2.4), H = h - V[1], y1 = r1(V[1] + H * a), y2 = r1(V[1] + H * b), w = x => 1 + x * 9;
    q('dash' + i, 'd', [-L, L].map(s => { const x1 = V[0] + s * H * a, x2 = V[0] + s * H * b; return 'M' + r1(x1 - w(a)) + ' ' + y1 + 'H' + r1(x1 + w(a)) + 'L' + r1(x2 + w(b)) + ' ' + y2 + 'H' + r1(x2 - w(b)) + 'z'; }).join('')); });
  /* 浮在前挡风上的 HUD，280×150 */
  const hud = (x, y, z) => G('hud', G('hudA', T(0, 88, 104, '62', INK, NM + ' data-i="hs"') + T(0, 124, 24, 'km/h', DIM, MID)) + G('hudB', '<text class="t-fa t-n" data-i="ht" x="-46" y="92" font-size="112" text-anchor="middle">62</text>' + T(-46, 126, 24, 'km/h', '#fff', MID + ' fill-opacity=".7"') + '<g class="t-sa" fill="none" stroke-width="11" stroke-linecap="round" stroke-linejoin="round"><path d="M56 96V52Q56 34 74 34H106M90 14L110 34L90 54"/></g>' + T(82, 126, 24, '200 米', '#fff', MID), '', 'opacity="0"'), 'translate(' + x + ' ' + y + ') scale(' + z + ')');
  /* 中控屏，520×186。里面是选主题的页面 */
  const CARD = ['sand', 'night', 'steel'];
  const centre = (x, y, z) => G('ce', box(-9, -9, 538, 204, 18, '#2a3239') + box(0, 0, 520, 186, 11, '#0f1215') + G('cp', box(14, 14, 150, 158, 10, PANEL) + suv(30, 54, .92, '#62707a') + CARD.map((k, i) => G('', box(0, 0, 106, 60, 8, PANEL) + '<svg x="4" y="4" width="98" height="37" viewBox="0 0 600 225">' + look(k, 'x' + i) + '</svg>' + box(8, 47, 40, 6, 3, '#4c5760') + '<rect data-i="cs' + i + '" class="t-sa" x="0" y="0" width="106" height="60" rx="8" fill="none" stroke-width="4" opacity="0"/>', 'translate(' + (178 + i * 112) + ' 14)')).join('') + box(178, 88, 218, 38, 9, PANEL) + box(178, 134, 218, 38, 9, PANEL) + box(190, 103, 90, 7, 3, '#4c5760') + box(190, 149, 120, 7, 3, '#4c5760') + pill(408, 88, 98, 84, 12)), 'translate(' + x + ' ' + y + ') scale(' + z + ')');
  /* 车里：前挡风、台面、三块屏。竖着时只留两块 */
  const CAB = {wide: {V: [470, 160], h: 330, w: 1516, L: 2.75}, tall: {V: [320, 116], h: 262, w: 640, L: 2.8}};
  function cabin(tall, ks, page) {
    const c = CAB[tall ? 'tall' : 'wide'], w = c.w, h = c.h, name = (x, y, s) => T(x, y, 26, s, DIM, MID);
    return clip('win', '<path d="' + (tall ? 'M20 262L58 34Q320 4 582 34L620 262z' : 'M40 330L130 44Q758 -8 1386 44L1476 330z') + '"/>') + clip('room', box(0, 0, w, tall ? 640 : 670, 28, '#fff')) + G('', box(0, 0, w, 670, 0, '#090c0f') + G('', street(c.V, w, h) + (tall ? hud(320, 58, 1) : hud(470, 86, 1.24)), '', 'clip-path="' + ref('win') + '"')
      + (tall ? area('M0 252Q320 226 640 252V640H0z', ref('wood')) + (page ? centre(34, 348, 1.1) + name(320, 604, '中控') : cluster('cl', 40, 318, 560, ks) + name(320, 576, '仪表'))
        : area('M0 318Q470 282 940 314T1516 318V670H0z', ref('wood')) + area('M86 620L112 392Q120 344 168 344H772Q820 344 828 392L854 620z', '#0d1114') + cluster('cl', 150, 372, 640, ks) + name(470, 652, '仪表') + centre(908, 392, 1.02) + name(1174, 624, '中控') + name(470, 306, 'HUD')), '', 'clip-path="' + ref('room') + '"');
  }

  /* ------------------------------------------------------------ 六段引导 */

  const PLAY = {
    /* 原厂画面 → 三套主题 → 原厂画面 */
    show: {len: 12, html: tall => cabin(tall, ['stock', 'sand', 'night', 'steel']) + G('chip', box(-92, -26, 184, 52, 26, '#000', 'fill-opacity=".72"') + T(0, 10, 28, '原厂画面', INK, MID + ' data-i="chipt"'), tall ? 'translate(320 498)' : 'translate(470 572)'),
      move(t, q, tall) {
        const v = speedy(t), on = t > 2.4 && t < 11.2, k = t < 2.4 || t >= 11.2 ? 'stock' : t < 5.4 ? 'sand' : t < 8.4 ? 'night' : 'steel';
        ['stock', 'sand', 'night', 'steel'].forEach(x => q.gauge('cl' + x, v, FUEL)); q.wipe('cl', t, [['sand', 2, 2.9], ['night', 5, 5.9], ['steel', 8, 8.9]]);
        /* 最后一下子全收掉，露出底下的原厂画面 */
        const off = go(t, 10.9, 11.6); ['sand', 'night', 'steel'].forEach(x => q.op('cl' + x, 1 - off));
        q('chipt', 'text', LOOK[k][2]); q.op('hudA', on ? 1 - at(t, 2.4, 2.8) : at(t, 11.2, 11.6) || +(t < 2.4)); q.op('hudB', on ? show(t, 2.4, 2.9, 10.9, 11.2) : 0); ['hs', 'ht'].forEach(x => q(x, 'text', '' + Math.round(v))); const c = CAB[tall ? 'tall' : 'wide']; drive(q, c.V, c.h, t * 1.7, c.L);
        CARD.forEach((x, i) => q.op('cs' + i, k === x ? 1 : 0));
      }},

    /* 选主题 → 投到仪表 → 正常，保留 */
    put: {len: 10, html: tall => {
      const P = tall ? {c: [30, 26, 580], s: [30, 312, 580, 314], card: [168, 24, 18, 20]} : {c: [40, 14, 580], s: [500, 266, 976, 316], card: [290, 80, 24, 27]}, s = P.s, w = P.card[0], z = tall ? 25 : 28;
      return cluster('cl', P.c[0], P.c[1], P.c[2], ['stock', 'night']) + G('ok', tick(0, 0, 34), 'translate(' + (P.c[0] + P.c[2] - 4) + ' ' + (P.c[1] + 4) + ')', 'opacity="0"')
        + G('', box(-10, -10, s[2] + 20, s[3] + 20, 24, '#2a3239') + box(0, 0, s[2], s[3], 15, '#0f1215') + (tall ? '' : pill(24, 18, 104, 48, 12) + '<text class="t-fk t-b" x="76" y="51" font-size="26" text-anchor="middle">仪表</text>' + ['HUD', '车辆', '影像', '设置'].map((x, i) => T(200 + i * 124, 51, 26, x, DIM, MID)).join(''))
          + CARD.map((k, i) => { const h = w * .375; return G('', box(0, 0, w, h + 44, 14, PANEL) + '<svg x="5" y="5" width="' + (w - 10) + '" height="' + (w - 10) * .375 + '" viewBox="0 0 600 225">' + look(k, 'x' + i) + '</svg>' + T(w / 2, h + 32, 25, LOOK[k][2], INK, MID) + '<rect data-i="cs' + i + '" class="t-sa" width="' + w + '" height="' + (h + 44) + '" rx="14" fill="none" stroke-width="5" opacity="0"/>', 'translate(' + (P.card[2] + i * (w + P.card[3])) + ' ' + P.card[1] + ')'); }).join('')
          + G('b3', tall ? T(18, 270, z, '正在显示', '#5fd08e') + key('', 382, 226, 180, 68, '收回', z) : T(24, 281, z, '正在显示', '#5fd08e') + key('', 742, 240, 210, 62, '收回', z), '', 'opacity="0"')
          + (tall ? G('b1', key('', 18, 226, 544, 68, '投到仪表', z, true)) + G('b2', T(18, 270, z, '画面正常吗？', INK) + key('', 252, 226, 310, 68, '正常，保留', z, true) + '<text class="t-fk t-n" data-i="sec" x="534" y="270" font-size="32" text-anchor="end">15</text>', '', 'opacity="0"')
            : G('b1', key('', 742, 240, 210, 62, '投到仪表', z, true)) + G('b2', T(400, 281, z, '画面正常吗？', INK) + key('', 612, 240, 340, 62, '正常，保留', z, true) + '<text class="t-fk t-n" data-i="sec" x="924" y="282" font-size="34" text-anchor="end">15</text>', '', 'opacity="0"')), 'translate(' + s[0] + ' ' + s[1] + ')')
        + G('fly', '<svg width="600" height="225" viewBox="0 0 600 225">' + look('night', 'f') + '</svg>', '', 'opacity="0"') + hand('h');
    }, move(t, q, tall) {
      const A = tall ? {c: [320, 398], b: [340, 594], k: [450, 594], f: [30 + 18 + 188 + 5, 312 + 24 + 5, 158 / 600], to: [30, 26, 580 / 600], o: [600, 660], z: .74} : {c: [980, 422], b: [1346, 561], k: [1290, 561], f: [500 + 24 + 317 + 5, 266 + 80 + 5, 280 / 600], to: [40, 14, 580 / 600], o: [1500, 640], z: .74};
      const x = go(t, 2.7, 3.5), up = tall ? 0 : 120 * Math.sin(Math.PI * x);
      q.hand('h', t, [[0, A.o[0], A.o[1]], [.9, A.c[0], A.c[1]], [1.6, A.c[0], A.c[1]], [2.3, A.b[0], A.b[1]], [4.9, A.b[0], A.b[1]], [5.6, A.k[0], A.k[1]], [7, A.k[0], A.k[1]]], [1.1, 2.5, 5.9], null, A.z, .1, 6.5);
      CARD.forEach((k, i) => { q.op('cs' + i, i === 1 && t > 1.1 ? 1 : 0); q.gauge('x' + i, 62, FUEL); }); q.gauge('f', 62, FUEL);
      q.to('fly', mix(A.f[0], A.to[0], x), mix(A.f[1], A.to[1], x) - up, mix(A.f[2], A.to[2], x)); q.op('fly', show(t, 2.6, 2.7, 3.5, 3.7)); q('clnightc', 'width', t >= 3.5 ? 600 : 0); q.gauge('clstock', 0, 0); q.gauge('clnight', speedy(t), FUEL);
      q.op('b1', 1 - at(t, 2.6, 2.8)); q.op('b2', show(t, 3.5, 3.7, 6.1, 6.4)); q('sec', 'text', '' + Math.max(1, 15 - Math.max(0, Math.floor(t - 3.6)))); q.op('ok', at(t, 6, 6.2)); q.op('b3', at(t, 6.3, 6.5));
    }},

    /* 拖一块、拉大，再点“换模板”换一种 */
    edit: {len: 11, html: tall => {
      const C = tall ? [20, 16, 600, 420] : [108, 14, 1300, 500], w = C[2], h = C[3], g = []; for (let x = 1; x < 12; x++) for (let y = 1; y < 6; y++) g.push('M' + r1(w * x / 12) + ' ' + r1(h * y / 6) + 'h.1');
      const tile = (i, a, s) => G(i, G('', s) + '', 'translate(0 0)', a), by = tall ? 480 : 556;
      return box(C[0] - 10, C[1] - 10, w + 20, h + 20, 26, '#2a3239') + G('', box(0, 0, w, h, 17, '#0b0f12') + line(g.join(''), '#38424a', 5) + '<path data-i="mid" class="t-sa" d="M' + w / 2 + ' 0V' + h + '" stroke-width="3" stroke-dasharray="14 12" opacity="0"/>'
        + tile('clock', '', T(0, 0, 76, '14:26', INK, NM)) + tile('sp', '', dial('sp0', 0, 0, 78, '#7fe9ff', 9, '62', 'km/h')) + tile('gear', '', box(-46, -50, 92, 100, 18, '#1d242a') + T(0, 24, 70, 'D', '#7fe9ff', NM))
        + G('map', '<svg data-i="mapv" width="380" height="230" viewBox="0 0 380 230" preserveAspectRatio="xMidYMid slice">' + chart() + '</svg><rect data-i="mape" class="t-sa" width="380" height="230" rx="16" fill="none" stroke-width="5" opacity="0"/>' + G('grip', '<circle class="t-fa" r="15"/><circle r="6" fill="#0b0f12"/>', '', 'opacity="0"')), 'translate(' + C[0] + ' ' + C[1] + ')')
        + key('kt', tall ? 20 : 108, by, tall ? 190 : 260, 84, '换模板', 32) + key('kf', tall ? 430 : 1148, by, tall ? 190 : 260, 84, '完成', 32, true)
        + G('pop', box(0, 0, 628, 176, 22, '#222a30') + [0, 1, 2].map(i => G('', box(0, 0, 188, 144, 12, '#0b0f12') + [[[14, 18, 60, 60], [84, 18, 90, 60], [14, 92, 160, 34]], [[14, 18, 84, 108], [110, 18, 64, 50], [110, 80, 64, 46]], [[14, 18, 160, 74], [14, 104, 74, 24], [100, 104, 74, 24]]][i].map((b, j) => box(b[0], b[1], b[2], b[3], 7, j ? '#38424a' : '#7fe9ff', j ? '' : 'opacity=".8"')).join('') + '<rect data-i="ps' + i + '" class="t-sa" width="188" height="144" rx="12" fill="none" stroke-width="5" opacity="0"/>', 'translate(' + (16 + i * 204) + ' 16)')).join(''), '', 'opacity="0"') + hand('h');
    }, move(t, q, tall) {
      /* 每样东西在 [开头, 换了模板以后] 的中心和大小；地图是左上角、宽、高 */
      const L = tall ? {C: [20, 16], m0: [326, 34, 236, 150], m1: [182, 34, 236, 150], m2: [182, 34, 320, 226], m3: [282, 60, 290, 300], sp: [[100, 130, .94], [142, 150, 1.28]], ck: [[120, 330, .8], [142, 356, .9]], gr: [[330, 330, .9], [232, 330, 0]], t: [115, 550], p: [6, 296], ps: [320, 390]} : {C: [108, 14], m0: [850, 60, 380, 230], m1: [460, 60, 380, 230], m2: [460, 60, 470, 300], m3: [560, 60, 680, 380], sp: [[190, 200, 1.25], [280, 220, 1.7]], ck: [[190, 430, 1], [280, 452, 1]], gr: [[1100, 420, 1], [470, 440, 0]], t: [238, 626], p: [108, 366], ps: [422, 456]};
      const a = go(t, 1.3, 2.5), b = go(t, 3.4, 4.3), c = go(t, 7, 7.9), m = [0, 1, 2, 3].map(i => mix(mix(mix(L.m0[i], L.m1[i], a), L.m2[i], b), L.m3[i], c)), X = L.C[0], Y = L.C[1], e = [X + L.m1[0] + L.m1[2], Y + L.m1[1] + L.m1[3]];
      q.to('map', m[0], m[1]); q('mapv', 'width', r1(m[2])); q('mapv', 'height', r1(m[3])); q('mape', 'width', r1(m[2])); q('mape', 'height', r1(m[3])); q.to('grip', m[2], m[3]); const sel = show(t, 1.1, 1.2, 5, 5.2); q.op('mape', sel); q.op('grip', sel); q.op('mid', show(t, 2.2, 2.4, 2.8, 3));
      [['sp', L.sp], ['clock', L.ck], ['gear', L.gr]].forEach(k => { const f = k[1][0], g = k[1][1]; q.to(k[0], mix(f[0], g[0], c), mix(f[1], g[1], c), Math.max(.001, mix(f[2], g[2], c))); }); q('sp0', 'stroke-dasharray', arc(78, speedy(t) / 160)); q('sp0n', 'text', '' + Math.round(speedy(t)));
      q.to('pop', L.p[0], L.p[1] + 16 * (1 - go(t, 5.5, 5.8))); q.op('pop', show(t, 5.5, 5.7, 7.1, 7.4)); q.op('ps1', t > 6.7 ? 1 : 0);
      const s = [X + L.m0[0] + L.m0[2] / 2, Y + L.m0[1] + L.m0[3] / 2], d = L.m1[0] - L.m0[0], big = [X + L.m2[0] + L.m2[2], Y + L.m2[1] + L.m2[3]];
      q.hand('h', t, [[0, s[0] + 120, s[1] + 300], [1, s[0], s[1]], [1.3, s[0], s[1]], [2.5, s[0] + d, s[1]], [2.8, s[0] + d, s[1]], [3.3, e[0], e[1]], [3.4, e[0], e[1]], [4.3, big[0], big[1]], [4.6, big[0], big[1]], [5.2, L.t[0], L.t[1]], [6, L.t[0], L.t[1]], [6.5, L.ps[0], L.ps[1]], [8, L.ps[0], L.ps[1]]], [5.4, 6.7], [[1.15, 2.6], [3.35, 4.4]], tall ? .85 : 1, .1, 7.3);
    }},

    /* 三样东西各自要允许什么 */
    map: {len: 9, html: tall => [['地图画面', '点右下角“立即开始”'], ['歌词', '允许“读取通知”'], ['红绿灯', '用高德 9.5 公版导航']].map((c, i) => {
      const P = tall ? {w: 640, h: 200, x: 0, y: i * 220, p: [14, 14, 250, 172], t: [286, 50, 29], d: [622, 49, 21], k: [284, 70, .81]} : {w: 480, h: 660, x: i * 518, y: 5, p: [22, 22, 436, 280], t: [240, 362, 40], d: [240, 408, 28], k: [32, 446, 1]}, p = P.p;
      return G('', box(0, 0, P.w, P.h, 28, PANEL) + clip('pc' + i, box(0, 0, p[2], p[3], 18, '#fff')) + G('', G('', G('', PIC[i](p[2], p[3]))), 'translate(' + p[0] + ' ' + p[1] + ')', 'clip-path="' + ref('pc' + i) + '"') + T(P.t[0], P.t[1], P.t[2], c[0], INK, 'class="t-b"' + (tall ? '' : ' ' + MID)) + T(P.d[0], P.d[1], P.d[2], c[1], DIM, tall ? 'text-anchor="end"' : MID) + G('', ASK[i](), 'translate(' + P.k[0] + ' ' + P.k[1] + ') scale(' + P.k[2] + ')'), 'translate(' + P.x + ' ' + P.y + ')');
    }).join('') + hand('h') + hand('j'), move(t, q, tall) {
      q.to('mroll', 0, t * 46 % 230); [0, 1, 2, 3].forEach(i => q.to('ly' + i, 0, -58 * go(t % 3, 2.2, 2.7))); const sung = r1(230 * at(t % 3, 0, 2.2)); q('lyw', 'width', sung); q('lyx', 'x', 170 + sung); q('disc', 'transform', 'rotate(' + r1(t * 40 % 360) + ')');
      const s = Math.max(0, 9 - Math.floor(t * 1.5)), red = t < 6; q('sec', 'text', red ? '' + Math.max(1, s) : '26'); q('sec', 'fill', red ? '#ff6a58' : '#5fd08e'); q.op('lr', red ? 1 : .14); q.op('lg', red ? .14 : 1);
      const A = tall ? [284 + 330 * .81, 70 + 124 * .81, .52] : [32 + 330, 5 + 446 + 124, .74], B = tall ? [284 + 372 * .81, 220 + 70 + 62 * .81, .52] : [518 + 32 + 372, 5 + 446 + 62, .74], on = go(t, 5.3, 5.6);
      q.hand('h', t, [[0, A[0] + 60, A[1] + 90], [1.6, A[0], A[1]], [3.4, A[0], A[1]]], [2], null, A[2], .6, 2.8); q.op('go2', t > 2 && t < 8.6 ? 1 : 0); q.hand('j', t, [[3.6, B[0] + 60, B[1] + 90], [4.9, B[0], B[1]], [7, B[0], B[1]]], [5.3], null, B[2], 3.8, 6.2); q.to('knob', 34 + 40 * on, 32); q.op('swon', on);
    }},

    /* 输配对码 → 换主题 → 断开时先记着，连上再发 */
    pair: {len: 13, html: tall => {
      const P = tall ? {p: [14, 10, .94], s: [326, 60, 300], w: [476, 330]} : {p: [120, 20, 1.02], s: [800, 128, 620], w: [606, 250]}, z = P.s[2] / 520, pad = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', ''];
      return G('', box(-10, -10, 300, 620, 46, '#39434b') + box(0, 0, 280, 600, 38, '#0f1215') + G('pa', T(140, 84, 32, '配对码', INK, MID + ' class="t-b"') + [0, 1, 2, 3, 4, 5].map(i => box(17 + i * 42, 112, 36, 54, 9, KEY) + '<text class="t-n" data-i="d' + i + '" x="' + (35 + i * 42) + '" y="153" font-size="40" fill="' + INK + '" text-anchor="middle"></text>').join('') + pad.map((k, i) => k ? G('', '<rect data-i="k' + k + '" width="76" height="70" rx="16" fill="' + PANEL + '"/>' + T(38, 48, 38, k, INK, NM), 'translate(' + (18 + i % 3 * 84) + ' ' + (226 + Math.floor(i / 3) * 82) + ')') : '').join(''))
        + G('pb', T(24, 66, 30, '主题', INK, 'class="t-b"') + CARD.map((k, i) => G('', box(0, 0, 248, 142, 14, PANEL) + '<svg x="6" y="6" width="236" height="88.500" viewBox="0 0 600 225">' + look(k, 'x' + i) + '</svg>' + T(16, 126, 24, LOOK[k][2], INK) + '<rect data-i="cs' + i + '" class="t-sa" width="248" height="142" rx="14" fill="none" stroke-width="5" opacity="0"/>', 'translate(16 ' + (92 + i * 156) + ')')).join('') + G('wait', box(0, 0, 134, 38, 19, '#ffc53d') + T(67, 27, 23, '连上再发', '#14100c', MID + ' class="t-b"'), 'translate(122 354)', 'opacity="0"'), '', 'opacity="0"'), 'translate(' + P.p[0] + ' ' + P.p[1] + ') scale(' + P.p[2] + ')')
        + G('', box(-9, -9, 538, 213, 18, '#2a3239') + box(0, 0, 520, 195, 11, '#0f1215') + G('sa', T(260, 52, 30, '配对码', DIM, MID) + T(260, 142, 92, '472 916', INK, NM)) + G('sb', '<svg width="520" height="195" viewBox="0 0 600 225" preserveAspectRatio="none">' + look('night', 'sn') + '</svg>', '', 'opacity="0"') + G('sc', '<svg width="520" height="195" viewBox="0 0 600 225" preserveAspectRatio="none">' + look('steel', 'st') + '</svg>', '', 'opacity="0"') + G('ok', tick(0, 0, 32), 'translate(516 4)', 'opacity="0"'), 'translate(' + P.s[0] + ' ' + P.s[1] + ') scale(' + z + ')') + T(P.s[0] + P.s[2] / 2, P.s[1] + 195 * z + (tall ? 38 : 48), 26, '车机', DIM, MID)
        + G('wifi', '<circle class="t-fa" cy="46" r="11"/>' + [34, 66, 98].map((r, i) => '<path data-i="w' + i + '" class="t-sa" d="M' + -r * .74 + ' ' + (46 - r * .68) + 'A' + r + ' ' + r + ' 0 0 1 ' + r * .74 + ' ' + (46 - r * .68) + '" fill="none" stroke-width="13" stroke-linecap="round"/>').join('') + G('no', line('M-58 -46L58 62', '#0f1215', 24) + line('M-58 -46L58 62', '#ff6a58', 11), '', 'opacity="0"') + '<text data-i="wt" y="' + (tall ? 104 : 112) + '" font-size="26" fill="' + DIM + '" text-anchor="middle">同一个 Wi-Fi</text>', 'translate(' + P.w[0] + ' ' + P.w[1] + ')')
        + G('fly', '<svg width="600" height="225" viewBox="0 0 600 225">' + look('night', 'f') + '</svg>', '', 'opacity="0"') + G('fly2', '<svg width="600" height="225" viewBox="0 0 600 225">' + look('steel', 'g') + '</svg>', '', 'opacity="0"') + hand('h');
    }, move(t, q, tall) {
      const D = '472916', S = D.split(''), p = tall ? [14, 10, .94] : [120, 20, 1.02], s = tall ? [326, 60, 300] : [800, 128, 620], T0 = i => 1 + i * .42, keyAt = d => { const i = d === '0' ? 10 : +d - 1; return [p[0] + p[2] * (56 + i % 3 * 84), p[1] + p[2] * (266 + Math.floor(i / 3) * 82)]; }, card = i => [p[0] + p[2] * 140, p[1] + p[2] * (160 + i * 156)], off = t > 6.4 && t < 9.4;
      S.forEach((d, i) => q('d' + i, 'text', t >= T0(i) ? d : '')); '1234567890'.split('').forEach(d => { let on = false; S.forEach((x, i) => { if (x === d && t >= T0(i) && t < T0(i) + .22) on = true; }); q('k' + d, 'fill', on ? '#59656e' : PANEL); });
      const b = at(t, 3.9, 4.2); q.op('pa', 1 - b); q.op('pb', b); q.op('ok', show(t, 3.4, 3.6, 4.7, 5)); q.op('sa', 1 - at(t, 5.6, 5.8)); q.op('sb', at(t, 5.6, 5.8)); q.op('sc', at(t, 10.6, 10.8));
      const wave = i => off ? .16 : .35 + .65 * Math.max(0, Math.sin((t * 1.6 - i * .22) * Math.PI)); [0, 1, 2].forEach(i => q.op('w' + i, wave(i))); q.op('no', off ? 1 : 0); q('wt', 'text', off ? '没连车机' : '同一个 Wi-Fi 或热点');
      q.op('cs1', t > 5 && t < 7.3 ? 1 : 0); q.op('cs2', t >= 7.3 ? 1 : 0); q.op('wait', show(t, 7.4, 7.6, 9.6, 9.8)); q.op('cs0', 0);
      const fly = (id, i, a) => { const x = go(t, a, a + .8), f = [p[0] + p[2] * 22, p[1] + p[2] * (98 + i * 156), p[2] * 236 / 600]; q.to(id, mix(f[0], s[0], x), mix(f[1], s[1], x) - 60 * Math.sin(Math.PI * x), mix(f[2], s[2] / 600, x)); q.op(id, show(t, a, a + .1, a + .8, a + 1)); }; fly('fly', 1, 4.9); fly('fly2', 2, 9.9);
      const path = [[0, p[0] + p[2] * 200, p[1] + p[2] * 560]].concat(S.map((d, i) => [T0(i) - .04].concat(keyAt(d))), [[3.9].concat(keyAt('6')), [4.6].concat(card(1)), [6.6].concat(card(1)), [7.1].concat(card(2)), [9].concat(card(2))]); q.hand('h', t, path, S.map((d, i) => T0(i)).concat([4.8, 7.3]), null, tall ? .66 : .74, .3, 7.9);
      ['x0', 'x1', 'x2', 'sn', 'st', 'f', 'g'].forEach(k => q.gauge(k, 62, FUEL));
    }},

    /* 开着车：手伸过来不行；停好挂 P 挡：可以 */
    park: {len: 11, html: tall => cabin(tall, ['stock', 'sand', 'night'], tall) + G('lever', box(-104, -34, 208, 68, 34, '#000', 'fill-opacity=".72"') + '<rect data-i="gb" x="-94" y="-24" width="48" height="48" rx="12" fill="#5fd08e"/><text data-i="gt" class="t-n" x="-70" y="16" font-size="42" fill="#0f1215" text-anchor="middle">D</text><text data-i="gs" x="26" y="10" font-size="27" fill="' + INK + '" text-anchor="middle">行驶中</text>', tall ? 'translate(320 306)' : 'translate(1174 336)')
      + hand('h') + G('ban', '<circle r="58" fill="none" stroke="#ff6a58" stroke-width="13"/>' + line('M-41 -41L41 41', '#ff6a58', 13), '', 'opacity="0"'), move(t, q, tall) {
      const c = CAB[tall ? 'tall' : 'wide'], slow = go(t, 4, 5.4), v = speedy(t) * (1 - slow), p = t >= 5.7, w = tall ? [34, 348, 1.1] : [908, 392, 1.02], k = [w[0] + w[2] * (178 + 112 + 53), w[1] + w[2] * 40], far = [k[0] + (tall ? 60 : 160), k[1] + 210], near = [k[0] + 26, k[1] + 34];
      /* 走过的路：匀速，再慢慢停 */
      const s = Math.min(t, 4) + (t > 4 ? 1.4 * (at(t, 4, 5.4) - .5 * Math.pow(at(t, 4, 5.4), 2)) : 0); drive(q, c.V, c.h, s * 1.7, c.L);
      ['clstock', 'clsand', 'clnight'].forEach(x => q.gauge(x, v, FUEL)); q.wipe('cl', t, [['sand', -1, 0], ['night', 7.9, 8.7]]); q('hs', 'text', '' + Math.round(v)); q('ht', 'text', '' + Math.round(v)); q.op('hudA', 0); q.op('hudB', 1);
      q('gt', 'text', p ? 'P' : 'D'); q('gb', 'fill', p ? '#7cd4ff' : '#5fd08e'); q('gs', 'text', p ? '停好了' : '行驶中'); q.op('cp', p ? mix(.35, 1, at(t, 5.7, 6)) : .35); CARD.forEach((x, i) => q.op('cs' + i, i === (t > 7.7 ? 1 : 0) ? 1 : 0));
      const ban = show(t, 1.7, 1.9, 3, 3.3); q.to('ban', near[0], near[1], 1 + .12 * Math.sin(at(t, 1.7, 2.3) * Math.PI)); q.op('ban', ban);
      if (t < 5) q.hand('h', t, [[.4, far[0], far[1]], [1.6, near[0], near[1]], [2.9, near[0], near[1]], [3.8, far[0], far[1]]], [], null, .82, .5, 3.2); else q.hand('h', t, [[6.2, far[0], far[1]], [7.2, k[0], k[1]], [9.4, k[0], k[1]]], [7.6], null, .82, 6.3, 8.6);
    }}
  };

  /* 一小块地图：路、河、走的线 */
  function chart() { return box(0, 0, 380, 230, 0, '#13222b') + area('M-10 180Q90 150 150 190T400 170V240H-10z', '#173a4c') + line('M60 -10V240M190 -10V240M310 -10V240M-10 52H390M-10 128H390', '#2b4250', 13) + line('M-10 210L130 90M240 240L390 100', '#223742', 10) + '<path class="t-sa" d="M190 240V128H310V-10" fill="none" stroke-width="13" stroke-linejoin="round"/>' + G('', '<circle r="21" fill="#fff"/><path class="t-fa" d="M0 -13L11 11L0 5L-11 11z"/>', 'translate(190 168)'); }
  const PIC = [
    /* 地图往下走，箭头不动 */
    (w, h) => { const one = y => line('M-40 ' + y + 'H' + (w + 40) + 'M' + w * .14 + ' ' + (y - 115) + 'v230M' + w * .84 + ' ' + (y - 115) + 'v230', '#2b4250', 14) + area('M' + w * .2 + ' ' + (y + 34) + 'h' + w * .17 + 'v50h-' + w * .17 + 'zM' + w * .62 + ' ' + (y - 74) + 'h' + w * .14 + 'v46h-' + w * .14 + 'z', '#1c3240') + '<path class="t-sa" d="M' + w * .5 + ' ' + (y + 116) + 'v-232" fill="none" stroke-width="17"/>'; return box(0, 0, w, h, 0, '#13222b') + G('mroll', [-200, 30, 260].map(one).join('')) + G('', '<circle r="30" fill="#fff"/><path class="t-fa" d="M0 -19L16 16L0 8L-16 16z"/>', 'translate(' + w / 2 + ' ' + h * .66 + ')'); },
    /* 唱片在转，这一句慢慢变色 */
    (w, h) => { const z = w / 436, one = (i, s, c, b) => T(170, 76 + i * 58, 32, s, c, b || ''); return box(0, 0, w, h, 0, '#1c1620') + G('', G('', G('disc', dot(0, 0, 62, '#0a0a0d') + '<circle r="44" fill="none" stroke="#26262d" stroke-width="3"/><circle r="52" fill="none" stroke="#26262d" stroke-width="3"/><path d="M-56 -20A60 60 0 0 1 -20 -56" stroke="#fff" stroke-opacity=".35" stroke-width="7" fill="none" stroke-linecap="round"/><circle class="t-fa" r="21"/>' + dot(0, 0, 5, '#0a0a0d')), 'translate(82 134)')
      + clip('lyc', '<rect data-i="lyw" x="170" y="100" width="0" height="50"/>') + clip('lyn', '<rect data-i="lyx" x="170" y="100" width="300" height="50"/>') + G('ly0', one(0, '上一句', '#6b6472') + one(2, '下一句', '#a79fb0') + one(3, '再下一句', '#6b6472')) + one(1, '正在唱的这一句', '#fff', 'class="t-b" clip-path="' + ref('lyn') + '"') + '<text class="t-fa t-b" x="170" y="134" font-size="32" clip-path="' + ref('lyc') + '">正在唱的这一句</text>', 'scale(' + z + ')' + (h / z > 290 ? ' translate(0 10)' : '')); },
    /* 前面右转，红灯还有几秒 */
    (w, h) => { const z = w / 436; return box(0, 0, w, h, 0, '#141b21') + G('', '<g fill="none" stroke="#7cd4ff" stroke-width="17" stroke-linecap="round" stroke-linejoin="round"><path d="M62 172V118Q62 92 88 92H138M112 64L142 92L112 120"/></g>' + T(100, 224, 32, '200 米', INK, MID) + box(212, 52, 176, 76, 38, '#05080a') + '<circle data-i="lr" cx="256" cy="90" r="25" fill="#ff6a58"/><circle data-i="lg" cx="344" cy="90" r="25" fill="#5fd08e" opacity=".14"/>' + '<text class="t-n" data-i="sec" x="300" y="226" font-size="96" fill="#ff6a58" text-anchor="middle">9</text>', 'scale(' + z + ')'); }
  ];
  /* 系统的弹窗、开关，只画个样子。416 宽 */
  const popup = () => box(0, 0, 416, 142, 18, '#39424a') + box(26, 28, 270, 14, 7, '#75818a') + box(27, 56, 24, 24, 5, 'none', 'stroke="#8f9aa3" stroke-width="3"') + line('M32 68l6 6 10-13', '#fff', 4) + T(62, 76, 24, '不再显示', '#c3cbd1') + T(196, 114, 28, '取消', DIM, MID) + '<rect data-i="go2" class="t-fa" x="250" y="76" width="150" height="54" rx="12" opacity="0"/>' + '<text class="t-b" x="325" y="114" font-size="30" fill="#fff" text-anchor="middle">立即开始</text>';
  const allow = on => box(0, 0, 416, 112, 18, '#39424a') + pill(22, 28, 56, 56, 14) + '<path d="M38 66V50l12-8 12 8v16z" fill="#1a1207"/>' + T(96, 66, 30, '座舱工坊', INK) + G('', box(0, 0, 100, 60, 30, '#56616a') + '<rect data-i="swon" class="t-fa" width="100" height="60" rx="30" opacity="' + (on ? 1 : 0) + '"/>' + '<g data-i="knob" transform="translate(' + (on ? 70 : 30) + ' 30)"><circle r="23" fill="#fff"/></g>', 'translate(296 26)');
  const ASK = [popup, () => G('', allow()), () => G('', box(0, 0, 416, 96, 18, '#22292f') + dot(52, 48, 22, 'none', 'stroke="#5fd08e" stroke-width="5"') + line('M42 49l8 8 14-17', '#5fd08e', 5) + T(92, 58, 30, '不用设置', INK))];

  /* ------------------------------------------------------------ 常见问题旁边的小图，560×260 */

  const still = (s, z, x, y) => G('', s, 'translate(' + x + ' ' + y + ') scale(' + z + ')');
  const point = (x, y, z) => still('<circle r="30" fill="none" stroke="#fff" stroke-width="5" opacity=".8"/>' + hand('h').replace(/^<g data-i="ho"[\s\S]*?<\/g>/, '').replace('opacity="0"', ''), z, x, y);
  const SMALL = {
    keep: () => cluster('cl', 30, 26, 270, ['night']) + T(30, 176, 25, '画面正常吗？', INK) + key('', 262, 142, 268, 58, '正常，保留', 27, true) + T(30, 232, 23, '15 秒内点', DIM) + point(486, 184, .44),
    drag: () => box(26, 24, 508, 212, 18, '#2a3239') + box(34, 32, 492, 196, 12, '#0b0f12') + still(dial('', 0, 0, 78, '#7fe9ff', 9, '62', 'km/h'), .82, 116, 134) + box(214, 62, 132, 92, 10, 'none', 'stroke="#56616a" stroke-width="3" stroke-dasharray="9 8"') + line('M296 116H352M338 102l16 14-16 14', '#8f9aa3', 5) + '<svg x="372" y="62" width="132" height="92" viewBox="0 0 380 230" preserveAspectRatio="xMidYMid slice">' + chart() + '</svg><rect class="t-sa" x="372" y="62" width="132" height="92" rx="4" fill="none" stroke-width="5"/>' + point(438, 126, .5),
    start: () => still(popup().replace('opacity="0"', ''), 1.1, 50, 24) + point(420, 164, .5),
    allow: () => T(40, 62, 27, '读取通知', DIM) + still(allow(true), 1.14, 40, 88) + point(466, 146, .5),
    code: () => box(24, 58, 330, 134, 16, '#2a3239') + box(32, 66, 314, 118, 10, '#0f1215') + T(189, 104, 24, '配对码', DIM, MID) + T(189, 164, 62, '472 916', INK, NM) + line('M374 126H414M400 112l15 14-15 14', '#8f9aa3', 5) + box(432, 20, 106, 220, 20, '#39434b') + box(439, 27, 92, 206, 14, '#0f1215') + ['4', '7', '2', '9', '1', '6'].map((d, i) => box(447 + i % 3 * 27, 74 + Math.floor(i / 3) * 40, 23, 34, 5, KEY) + T(458.5 + i % 3 * 27, 100 + Math.floor(i / 3) * 40, 26, d, INK, NM)).join('') + pill(447, 178, 76, 32, 8) + line('M476 194l7 7 12-14', '#1a1207', 4),
    /* 左后方：右边是自己的车身，后面来了一辆车 */
    turn: () => box(71, 23, 418, 172, 18, '#2a3239') + box(80, 32, 400, 154, 11, '#0c1013') + still(dial('', 0, 0, 78, INK, 5, '38', 'km/h', true), .66, 410, 110) + suv(272, 114, .58, '#56636c') + area('M296 50l-22 17 22 17v-10h26v-14h-26z', '#5fd08e')
      + clip('side', box(90, 42, 172, 134, 9, '#fff')) + G('', box(90, 42, 172, 52, 0, ref('dusk')) + box(90, 92, 172, 84, 0, '#262f36') + area('M168 92H172L128 176H104zM182 92H186L222 176H206z', '#dfe5e9') + G('', box(-24, -4, 48, 24, 7, '#0e1418') + area('M-17 -4L-11 -18H11L17 -4z', '#1c262d') + box(-21, 3, 12, 6, 3, '#ffe2a8') + box(9, 3, 12, 6, 3, '#ffe2a8'), 'translate(136 112)') + area('M262 42V176H214L230 92Q234 58 250 42z', '#4a555e') + area('M262 60V100H238Q240 74 252 60z', '#161c21'), '', 'clip-path="' + ref('side') + '"')
      + '<rect class="t-sa" x="90" y="42" width="172" height="134" rx="9" fill="none" stroke-width="5"/>' + T(280, 232, 24, '打左转向灯，弹出左边', DIM, MID)
  };

  /* ------------------------------------------------------------ 交给 tips.js */

  const svg = (w, h, s) => '<svg class="t-hint" viewBox="0 0 ' + w + ' ' + h + '" xmlns="http://www.w3.org/2000/svg"><defs>' + defs() + '</defs>' + s + '</svg>';
  return {
    small(k) { N = 'h' + ++n; return SMALL[k] ? svg(560, 260, SMALL[k]()) : ''; },
    play(host, k, tall) {
      const m = PLAY[k]; if (!m) return () => 0; N = 'h' + ++n; host.innerHTML = svg(tall ? 640 : 1516, tall ? 640 : 670, m.html(tall)); const q = finder(host), from = performance.now(); let id = 0;
      const step = () => { m.move((performance.now() - from) / 1000 % m.len, q, tall); id = requestAnimationFrame(step); }; step(); return () => cancelAnimationFrame(id);
    }
  };
})();
