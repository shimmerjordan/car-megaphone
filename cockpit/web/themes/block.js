/* 方块：整个世界都是方块，车停在村口的路上。仪表全部落在 4 像素的格子上，不抹平、不渐变 */
'use strict';
(function () {
  /* 整数进、0 到 1 出的随机数，同样的数进去永远一样 */
  const R = (a, b, c) => { let h = Math.imul(a | 0, 374761393) ^ Math.imul(b | 0, 668265263) ^ Math.imul(c | 0, 974634533); h = Math.imul(h ^ h >>> 13, 1274126177); return ((h ^ h >>> 16) >>> 0) / 4294967296; };
  /* ---- 贴图：每种方块一格 16×16 个点，颜色从几种里随机挑。一排十六种 */
  const T = {}; let SKIN = null;
  function skin() {
    if (SKIN) return SKIN; const px = new Uint8Array(256 * 32 * 4); let n = 0;
    const put = (name, f) => { const id = n++; T[name] = id; for (let y = 0; y < 16; y++) for (let x = 0; x < 16; x++) { const c = parseInt(f(x, y, R(x, y, id * 7 + 3), R(x >> 1, y >> 1, id * 7 + 4)).slice(1), 16), o = ((id >> 4) * 16 + y) * 1024 + ((id & 15) * 16 + x) * 4; px[o] = c >> 16; px[o + 1] = c >> 8 & 255; px[o + 2] = c & 255; px[o + 3] = 255; } };
    const mot = p => (x, y, a, b) => p[Math.min(p.length - 1, (a * .55 + b * .45) * p.length | 0)], cap = (top, h, dark) => (x, y, a, b) => y < h ? top(x, y, a, b) : y === h ? dark : SOIL(x, y, a, b);
    const DIRT = (x, y, a, b) => ['#6f5136', '#7a5a3c', '#83613f', '#8a6846', '#956f4a'][Math.min(4, (a * .3 + b * .3 + ((y + (x >> 3)) % 6 < 2 ? .1 : .4)) * 5 | 0)], SOIL = (x, y, a, b) => R(x >> 1, y >> 1, 77) > .92 ? '#9b8f80' : DIRT(x, y, a, b), GR = {grass: ['#5f9c3c', '#6daa45', '#79b74e', '#86c359', '#6aa643'], fall: ['#a98a3a', '#b99a45', '#c4a64e', '#9c7d34', '#b08f3e']};
    for (const k in GR) { put(k, mot(GR[k])); put(k + 'S', cap(mot(GR[k]), 4, GR[k][3])); } put('dirt', SOIL); put('snow', mot(['#eaf2f8', '#f4f9fc', '#ffffff', '#e2ecf4'])); put('snowS', cap(mot(['#f4f9fc', '#ffffff']), 4, '#dfeaf2'));
    const STONE = mot(['#7c8086', '#868a90', '#8f9399', '#757980']); put('stone', (x, y, a, b) => (y % 8 === 7 && a > .25 || (x + (y >> 3) * 6) % 13 === 0 && a > .35) ? '#6a6e75' : STONE(x, y, a, b)); put('cobble', (x, y) => { const r = y >> 2, k = (x + r * 3) % 6; return y % 4 === 3 || k === 5 ? '#5f6268' : ['#8b8e94', '#7d8086', '#969a9f'][R(((x + r * 3) / 6 | 0), r, 9) * 3 | 0]; });
    const SAND = mot(['#dcc78c', '#e4d199', '#ead9a6', '#d6bf82']); put('sand', SAND); put('sandS', (x, y, a, b) => y % 5 === 4 ? '#c9b076' : SAND(x, y, a, b)); put('mud', mot(['#5b4734', '#66503b', '#503e2d', '#6f5842'])); [['clayA', '#c4703f', '#b86437'], ['clayC', '#a24c34', '#96432d']].forEach(q => put(q[0], (x, y, a, b) => a * .5 + b * .5 > .55 ? q[1] : q[2]));
    put('plankD', (x, y, a) => y % 4 === 3 || (x + (y >> 2) * 5) % 16 === 0 ? '#4b321d' : ['#6d4a2c', '#755132', '#654428'][a * 3 | 0]); put('log', (x, y) => x % 4 === 3 ? '#4e3821' : ['#6b4e30', '#745637', '#62472b'][R(x, y >> 2, 5) * 3 | 0]); put('logT', (x, y) => { const k = Math.max(Math.abs(x - 7.5), Math.abs(y - 7.5)) | 0; return k > 6 ? '#5a4128' : k % 2 ? '#9b7646' : '#b58f5b'; });
    put('leafC', (x, y, a, b) => a > .86 ? '#cf739c' : ['#e58fb4', '#efa3c3', '#f6b8d2', '#fbcbdf'][(a * .45 + b * .55) * 4 | 0]); return SKIN = px;
  }
  /* 现在几点，带小数。日出日落按北纬 38 度随季节变。f：白天走了几成；night：夜里走了几成；day：是不是白天 */
  function hour() {
    const d = new Date(Date.now() + (Live.skew || 0)), h = d.getHours() + d.getMinutes() / 60, n = (d.getMonth() + d.getDate() / 31) / 12, w = Math.cos((n - .47) * 2 * Math.PI), up = 6.15 - 1.25 * w, off = 18.35 + 1.25 * w, f = (h - up) / (off - up); return {h, f, day: f > 0 && f < 1, night: f < 0 ? (h + 24 - off) / (24 - off + up) : f > 1 ? (h - off) / (24 - off + up) : 0};
  }

  const X = 4, INK = '#17181c', WHITE = '#ffffff', GOLD = '#ffd54a', AQUA = '#6fe3ff', LIME = '#a6ff4d', RED = '#ff5a4a', DIM = '#a9adb5';
  /* ---- 字。中文和小字用点阵字图（见 tools/art/pixeltext.py），一个点放大成 2 像素；大数字自己排，5×7 个点 */
  const ADV = ['467687466664646666666666644565688777777746768787877878a887666665666665664464866665656686667476', 'cccc006cccccccccccccccccccccccc6660000000000000c0000000000000000cc557cc8ccc6cccccccccccccccccc'], NUM = {0: [14, 17, 17, 17, 17, 17, 14], 1: [4, 12, 4, 4, 4, 4, 14], 2: [14, 17, 1, 6, 8, 16, 31], 3: [14, 17, 1, 6, 1, 17, 14], 4: [2, 6, 10, 18, 31, 2, 2], 5: [31, 16, 30, 1, 1, 17, 14], 6: [6, 8, 16, 30, 17, 17, 14], 7: [31, 1, 2, 4, 4, 8, 8], 8: [14, 17, 17, 14, 17, 17, 14], 9: [14, 17, 17, 15, 1, 2, 12], '-': [0, 0, 0, 14, 0, 0, 0], P: [30, 17, 17, 30, 16, 16, 16], R: [30, 17, 17, 30, 20, 18, 17], N: [17, 25, 25, 21, 19, 19, 17], D: [28, 18, 17, 17, 17, 18, 28], M: [17, 27, 21, 21, 17, 17, 17], S: [15, 16, 16, 14, 1, 1, 30]};
  const cvs = (w, h) => { const c = document.createElement('canvas'); c.width = Math.max(1, w); c.height = Math.max(1, h); return c; }; let sheet = null, where = null, made = {}, count = 0;
  function letters(done) {
    if (sheet || letters.on) return; letters.on = 1; const m = new Image(); m.onload = () => { const c = cvs(m.width, m.height), g = c.getContext('2d'); g.drawImage(m, 0, 0); const d = g.getImageData(0, 0, m.width, m.height), p = d.data; for (let i = 0; i < p.length; i += 4) { p[i + 3] = p[i]; p[i] = p[i + 1] = p[i + 2] = 255; } g.putImageData(d, 0, 0);
      const code = new Uint8Array(94 * 2); where = {}; [161].concat(Array.from({length: 72}, (_, i) => 176 + i)).forEach((a, r) => { for (let i = 0; i < 94; i++) { code[i * 2] = a; code[i * 2 + 1] = 161 + i; } Array.from(new TextDecoder('gb18030').decode(code)).forEach((q, i) => { if (q !== '\ufffd') where[q] = [i, r + 1]; }); }); sheet = c; made = {}; done(); }; m.onerror = () => { letters.on = 0; }; m.src = letters.at;
  }
  const adv = c => { const n = c.charCodeAt(0), q = where && where[c]; return n === 32 ? 5 : n > 32 && n < 127 ? parseInt(ADV[0][n - 33], 16) : q && q[1] === 1 ? parseInt(ADV[1][q[0]], 16) || 12 : 12; }, wide = s => { let w = 0; for (const c of '' + s) w += adv(c); return w; };
  /* 一行字存成小图。点阵图里没有的字，用系统字体写小了再变成黑白点 */
  function word(s, col, k) {
    const id = s + '|' + col + '|' + k; if (made[id]) return made[id]; if (++count > 120) { made = {}; count = 1; } const w = wide(s) + 1, a = cvs(w, 14), g = a.getContext('2d'); let x = 0;
    for (const c of s) { const n = c.charCodeAt(0), q = where && where[c]; if (sheet && n > 32 && n < 127) g.drawImage(sheet, (n - 33) * 12, 0, 12, 12, x, 1, 12, 12); else if (sheet && q) g.drawImage(sheet, q[0] * 12, q[1] * 12, 12, 12, x, 0, 12, 12); else if (n !== 32) { const t = cvs(13, 13), h = t.getContext('2d'); h.font = '12px ' + F.sys; h.textBaseline = 'alphabetic'; h.fillStyle = '#fff'; h.fillText(c, 0, 10); const d = h.getImageData(0, 0, 13, 13); for (let i = 3; i < d.data.length; i += 4) d.data[i] = d.data[i] > 100 ? 255 : 0; h.putImageData(d, 0, 0); g.drawImage(t, x, 0); } x += adv(c); }
    const tint = c => { const b = cvs(w, 14), h = b.getContext('2d'); h.drawImage(a, 0, 0); h.globalCompositeOperation = 'source-in'; h.fillStyle = c; h.fillRect(0, 0, w, 14); return b; }, o = cvs((w + 1) * k, 15 * k), h = o.getContext('2d'); h.imageSmoothingEnabled = false; h.globalAlpha = .75; h.drawImage(tint('#000000'), k, k, w * k, 14 * k); h.globalAlpha = 1; h.drawImage(tint(col), 0, 0, w * k, 14 * k); o.w = wide(s) * k; return made[id] = o;
  }
  /* 写一行。y 是字的上沿；max 是最多多宽，写不下就截断加点 */
  function say(g, s, x, y, col, o) { if (s == null || s === '') return 0; s = '' + s; o = o || {}; const k = o.k || 2; if (o.max && wide(s) * k > o.max) { const lim = o.max / k - 12; let w = 0, i = 0; for (const c of s) { w += adv(c); if (w > lim) break; i += c.length; } s = s.slice(0, i) + '…'; } const c = word(s, col || WHITE, k), x0 = o.a === 'r' ? x - c.w : o.a === 'c' ? x - Math.round(c.w / 2 / k) * k : x; g.drawImage(c, x0, y); return c.w; }
  /* 大数字，一个点 k 像素，黑边半个点 */
  function digits(id, s, k, col) { return P2.spr(id, s + col, s.length * 6 * k + k, 8 * k, g => { const e = k / 2, dot = (d, c) => { g.fillStyle = c; for (let i = 0; i < s.length; i++) { const m = NUM[s[i]]; if (m) for (let y = 0; y < 7; y++) for (let x = 0; x < 5; x++) if (m[y] >> 4 - x & 1) g.fillRect(e + (i * 6 + x) * k + d[0] * e, e + y * k + d[1] * e, k, k); } }; for (const d of [[-1, 0], [1, 0], [0, -1], [0, 1], [-1, -1], [1, -1], [-1, 1], [1, 1]]) dot(d, '#101114'); dot([0, 0], col); }); }
  const lay = (g, x, y, w, h, c) => { g.fillStyle = c; g.fillRect(x, y, w, h); };
  /* 提示框：深底，四角缺一个点，里面一圈亮边 */
  function tip(g, x, y, w, h, edge) { lay(g, x + X, y, w - 2 * X, h, 'rgba(18,20,30,.86)'); lay(g, x, y + X, X, h - 2 * X, 'rgba(18,20,30,.86)'); lay(g, x + w - X, y + X, X, h - 2 * X, 'rgba(18,20,30,.86)'); g.fillStyle = edge || '#4a78c8'; g.fillRect(x + X, y + X, w - 2 * X, X); g.fillRect(x + X, y + h - 2 * X, w - 2 * X, X); g.fillRect(x + X, y + 2 * X, X, h - 4 * X); g.fillRect(x + w - 2 * X, y + 2 * X, X, h - 4 * X); }

  /* ---- 图标，16×16 个点。字母图：每个字母一种颜色；方块图：[x, y, 宽, 高, 颜色] */
  const INKS = {k: INK, r: '#e8352e', R: '#a81f1c', w: '#ffffff', o: '#ff8a1f', y: '#ffe14d', s: '#b9bfc8', S: '#7d848f', g: '#f2b63c', G: '#b57f1e', c: '#46d6f2', C: '#2490b8', l: '#7bdc3e', L: '#4a9a24', d: '#3a3d45', p: '#e9d3a0', P: '#c4a66c', b: '#6b4a2b', n: '#4a78c8'};
  const HEART = ['.kk...kk.', 'krrk.krrk', 'kwrrkrrrk', 'krrrrrrrk', 'krrrrrrRk', '.krrrrRk.', '..krrRk..', '...kRk...', '....k....'], CELL = ['...kkk...', '.kkcckkk.', '.kwccccCk', '.kwccccCk', '.kccccCCk', '.kccccCCk', '.kccccCCk', '.kcccCCCk', '.kkkkkkk.'].map(r => r.length > 9 ? r.slice(0, 9) : r);
  const FLAME = ['.......o........', '......oo........', '......ooo.......', '....o.oroo......', '....oorrooo.....', '...oorrrrooo....', '...orryrrroo....', '..oorryyrrroo...', '..orryyyyrroo...', '..orryyyyyrroo..', '..orrywwyyrroo..', '..oorywwwyrroo..', '...orrywwyrroo..', '...ooorrrrroo...', '.....oooooo.....', '................'];
  const spell = (g, m, x, y, k, f) => { for (let j = 0; j < m.length; j++) for (let i = 0; i < m[j].length; i++) { const c = m[j][i]; if (c === '.') continue; const q = f ? f(c, i, j) : INKS[c]; if (q) { g.fillStyle = q; g.fillRect(x + i * k, y + j * k, k, k); } } };
  const rects = (g, l, x, y, k) => { for (const r of l) { g.fillStyle = INKS[r[4]] || r[4]; g.fillRect(x + r[0] * k, y + r[1] * k, r[2] * k, r[3] * k); } };
  const disc = (g, x, y, k, f) => { for (let j = 0; j < 16; j++) for (let i = 0; i < 16; i++) { const c = f(Math.hypot(i - 7.5, j - 7.5), i, j); if (c) { g.fillStyle = INKS[c] || c; g.fillRect(x + i * k, y + j * k, k, k); } } };
  /* 一小块方块，斜着看：当前地貌就是驾驶模式 */
  function cube(g, top, side, x, y, k) { const px = skin(), at = (t, u, v, m) => { const o = ((t >> 4) * 16 + v) * 1024 + ((t & 15) * 16 + u) * 4; return 'rgb(' + (px[o] * m | 0) + ',' + (px[o + 1] * m | 0) + ',' + (px[o + 2] * m | 0) + ')'; }; for (let j = 0; j < 16; j++) for (let i = 0; i < 16; i++) { const a = i - 8, edge = Math.abs(i - 7.5) / 2; let c = null; if (j >= edge && j < 8 - edge) c = at(top, (i + j * 2) & 15, (j * 2 - i + 16) & 15, 1.06); else if (j >= 8 - edge && j < 16 - edge) c = at(side, i * 2 & 15, Math.min(15, (j - 8 + edge) * 2 | 0), a < 0 ? .8 : .58); if (c) { g.fillStyle = c; g.fillRect(x + i * k, y + j * k, k, k); } } }
  const faceOf = m => m === 'snow' ? ['snow', 'snowS'] : m === 'sand' ? ['sand', 'sandS'] : m === 'mud' ? ['mud', 'dirt'] : m === 'rock' || m === 'low' ? ['stone', 'cobble'] : m === 'all' ? ['clayA', 'clayC'] : m === '4h' ? ['fall', 'fallS'] : m === 'eco' ? ['leafC', 'logT'] : ['grass', 'grassS'];
  /* 九格：[图标, 角上的字, 字的颜色, 点亮没有] */
  function slots(D) {
    const low = D.tyre.reduce((a, t) => t.p == null ? a : a == null || t.p < a ? t.p : a, null), bad = D.tyre.some(t => t.bad), w = hour();
    return [
      [(g, x, y) => { const f = faceOf(D.modeId); cube(g, T[f[0]], T[f[1]], x, y, X); }, D.modeId === '4h' ? '标准' : D.modeId === 'low' ? '低速' : D.modeId === 'all' ? '全地' : D.mode ? D.mode.slice(0, 2) : '--', WHITE, 1],
      [(g, x, y) => { const f = D.four && D.four !== '2H', a = f ? 'l' : 'd'; rects(g, [[4, 3, 8, 1, f ? 'g' : 'S'], [4, 11, 8, 1, 'g'], [7, 3, 2, 9, f ? 'g' : 'S'], [6, 2, 4, 3, 's'], [6, 10, 4, 3, 's'], [1, 1, 3, 5, a], [12, 1, 3, 5, a], [1, 9, 3, 5, 'l'], [12, 9, 3, 5, 'l'], [1, 2, 3, 1, 'k'], [12, 2, 3, 1, 'k'], [1, 4, 3, 1, 'k'], [12, 4, 3, 1, 'k'], [1, 10, 3, 1, 'k'], [12, 10, 3, 1, 'k'], [1, 12, 3, 1, 'k'], [12, 12, 3, 1, 'k']], x, y, X); }, D.four || '--', D.four && D.four !== '2H' ? LIME : WHITE, !!D.four],
      [(g, x, y) => { const on = D.lockF || D.lockR; rects(g, [[5, 1, 6, 1, 's'], [4, 2, 2, on ? 4 : 2, 's'], [10, 2, 2, 4, 's'], [3, 5, 10, 6, on ? 'g' : 'S'], [3, 10, 10, 1, on ? 'G' : 'd'], [7, 7, 2, 2, 'k']], x, y, X); }, D.lockF || D.lockR ? D.locks.filter(q => q[1]).map(q => q[0][0]).join('') + '锁' : '', GOLD, D.locks.length > 0],
      [(g, x, y) => spell(g, FLAME, x, y, X, D.steerHeat ? null : c => c === 'w' ? '#8b9099' : c === 'y' ? '#757a84' : c === 'r' ? '#5c6069' : '#484b53'), '', WHITE, D.steerHeat],
      [(g, x, y) => disc(g, x, y, X, (r, i, j) => r > 7.6 ? null : r > 6.6 ? 'k' : r > 3.4 ? (i + j) % 7 === 0 || (i - j + 16) % 9 === 0 ? '#4a4d57' : 'd' : r > 1 ? D.title ? i > j ? '#ff6ea0' : '#e04c84' : 'S' : 'w'), '', WHITE, !!D.title],
      [(g, x, y) => { disc(g, x, y, X, r => r > 7.6 ? null : r > 6.4 ? 'k' : r > 5.4 ? 's' : 'd'); if (D.heading == null) return; const a = -Math.round(D.heading / 22.5) * 22.5 * RAD; for (let q = -4; q <= 4; q++) rects(g, [[Math.round(7.5 + Math.sin(a) * q - .5), Math.round(7.5 - Math.cos(a) * q - .5), 2, 2, q > 0 ? 'r' : 'w']], x, y, X); }, D.heading == null ? '' : P2.dir(D.heading), WHITE, D.heading != null],
      [(g, x, y) => disc(g, x, y, X, (r, i, j) => r > 7.6 ? null : r > 6.6 ? ((i + j * 3) % 3 ? 'k' : 'd') : r > 4.4 ? bad ? 'R' : 'k' : r > 3.4 ? 's' : (i === 7 || i === 8 || j === 7 || j === 8) ? 's' : 'S'), low == null ? '--' : low.toFixed(1), bad ? RED : WHITE, low != null],
      [(g, x, y) => { const d = w.day, a = ((d ? w.f : w.night) - .5) * 2.4; disc(g, x, y, X, (r, i, j) => { if (r > 7.6) return null; if (r > 6.4) return 'g'; if (j > 9) return d ? '#5a9a3c' : '#24452c'; const u = 7.5 + Math.sin(a) * 4, v = 9 - Math.cos(a) * 5; return Math.max(Math.abs(i - u), Math.abs(j - v)) < 1.6 ? d ? 'y' : 'w' : d ? '#6ab4f0' : '#172448'; }); }, D.clock, WHITE, 1],
      [(g, x, y) => rects(g, [[2, 2, 12, 11, 'k'], [3, 3, 10, 9, 'p'], [6, 3, 1, 9, 'P'], [10, 3, 1, 9, 'P'], [4, 9, 1, 2, 'b'], [5, 8, 1, 1, 'b'], [6, 7, 2, 1, 'b'], [8, 6, 1, 1, 'b'], [10, 4, 1, 1, 'r'], [12, 4, 1, 1, 'r'], [11, 5, 1, 1, 'r'], [10, 6, 1, 1, 'r'], [12, 6, 1, 1, 'r']], x, y, X), D.odo == null ? '--' : D.odo < 1e5 ? '' + Math.round(D.odo) : Math.floor(D.odo / 1e4) + '万', WHITE, D.odo != null]
    ];
  }
  /* 哪一格刚变过，框就跳到哪一格，上面写出新的样子 */
  const watch = {key: null, at: -9, slot: 0, text: ''}; function notice(D) {
    const now = [D.mode, D.four, [D.lockF, D.lockR].join(), D.steerHeat, D.title, null, D.tyre.some(t => t.bad)], was = watch.key; watch.key = now; if (!was) return; const i = now.findIndex((v, n) => v !== was[n] && v != null && was[n] != null); if (i < 0) return;
    const lock = [['前桥锁', D.lockF], ['后桥锁', D.lockR]].filter(q => q[1]).map(q => q[0]).join(' '), text = [D.mode && D.mode + '模式', D.four && '四驱 ' + D.four, lock, '方向盘加热 ' + (D.steerHeat ? '开' : '关'), D.title, null, D.tyre.some(t => t.bad) ? '胎压异常' : '胎压正常'][i]; if (text) { watch.at = D.t; watch.slot = i; watch.text = text; }
  }
  const BAR = 636, COL = S => S.mapped ? 1500 : 960, power = (D, S) => D.pw.on ? S.sweep || D.pw.k : 0;
  /* 十个图标，两排，半个半个地减 */
  function ten(g, m, v, x, y, dim) { for (let i = 0; i < 10; i++) { const h = Math.max(0, Math.min(2, v == null ? 0 : Math.round(v / 5) - i * 2)); g.drawImage(P2.spr('blk-' + dim + h, 'x', 36, 36, q => spell(q, m, 0, 0, X, (k, a, b) => k === 'k' ? INK : h > 1 || h === 1 && (dim === 'half' ? a < 5 : b > 4) ? INKS[k] : '#3b3e47')), x + i % 5 * 32, y + (i > 4 ? 0 : 36)); } }
  const lowOf = v => v != null && v <= 20;
  function chat(D, S) {
    const l = D.warn.slice(0, 4).map(w => ['!', w, RED]); if (D.warn.length > 4) l.push(['!', '还有 ' + (D.warn.length - 4) + ' 条', RED]); if (D.off && D.pitch != null) l.push(['^', '坡度 ' + Math.round(D.pitchF) + '°  侧倾 ' + Math.round(D.rollF) + '°', WHITE]); const n = S.nav(); if (n && n.cur) l.push(['>', '当前 ' + n.cur, WHITE]); if (n && n.left != null) l.push(['>', '剩余 ' + P2.dist(n.left) + '  ' + P2.time(n.time), WHITE]); if (D.acc.on) l.push(['=', '巡航' + (D.acc.set ? ' ' + D.acc.set + ' km/h' : '开启'), LIME]); if (D.title) l.push(['#', D.title + (D.artist ? ' - ' + D.artist : ''), AQUA]); return l.slice(0, S.mapped ? 5 : 6); /* 放不下先丢后面的，提醒在最前 */
  }
  const lines = D => [[D.clock + '  ' + D.air.replace(' °C', '°C'), WHITE]].concat(D.temps.map(q => [q.name + ' ' + q.t + (q.hot && q.v != null ? 'C' : ''), P2.heat(q, WHITE)]), D.pw.id === 'use' ? P2.facts(D).slice(1).map(f => [f.join(' ').trim(), GOLD]) : [], [[D.limit ? '限速 ' + D.limit : '', D.over ? RED : WHITE], [D.odo == null ? '' : '总里程 ' + Math.round(D.odo) + ' km', WHITE], [D.trip == null ? '' : '本次 ' + D.trip.toFixed(1) + ' km', WHITE], [D.tripT == null ? '' : '用时 ' + P2.time(D.tripT), WHITE], [D.alt == null ? '' : '海拔 ' + Math.round(D.alt) + ' m', WHITE], [D.hyb ? D.hyb : '', LIME]]).filter(q => q[0]);

  /* 一条经验条：从 x 起 n 格，一格 w 宽，零在第 z 格前面；k 从 −1 到 1，绿是出力，蓝是往电池里充 */
  const XP = [BAR, 36, 18, 5], RP = [BAR, 52, 6, 0], EL = [972, 52, 6, 2], long = (b, k) => Math.round((k >= 0 ? k * (b[2] - b[3]) : -k * b[3]) * b[1] / X) * X;
  function xp(g, b, k, c, hi) { const [x, w, n, z] = b, t = n * w, o = x + z * w, l = long(b, k), x0 = k >= 0 ? o : o - l; lay(g, x - X, 528, t + 2 * X, 24, INK); lay(g, x, 532, t, 16, '#3a3f49'); lay(g, x0, 532, l, 16, k < 0 ? '#3d9bff' : c || '#6fd52c'); lay(g, x0, 532, l, X, k < 0 ? '#9fd0ff' : hi || '#b8ff6e'); g.fillStyle = 'rgba(0,0,0,.45)'; for (let i = 1; i < n; i++) g.fillRect(x + i * w - X, 532, X, 16); if (z) lay(g, o - X, 524, X, 32, WHITE); }
  /* 点阵字图到了要重画一遍，不然一直是系统字体 */
  const inked = f => (D, S) => { const k = f(D, S); return k && k + !!sheet; };
  /* 一行写名字、数、单位，数大一号，留够 n 位的地方，位数变了别的字不挪。a 是 r 时右边对齐 */
  function note(g, x, y, l, col, n, a) { let w = l[0] === '' ? 0 : wide(l[0]) * 2 + 12; const u = wide(l[2]) * 2 + (l[2] === '' ? 0 : 8), m = Math.max(wide(l[1]), n * 6) * 3, all = Math.ceil((w + m + u + 16) / X) * X, x0 = a === 'r' ? x - all : x; lay(g, x0, y, all, 40, 'rgba(0,0,0,.36)'); say(g, l[0], x0 + 8, y + 10, WHITE); say(g, l[1], x0 + 8 + w + m, y + 2, col, {k: 3, a: 'r'}); say(g, l[2], x0 + 16 + w + m, y + 10, col); }
  /* 车速。地图开着时让到右边 */
  function speed(x, on) { return {box: [x - 160, 392, 320, 128], key: (D, S) => on(S) ? D.kmh + (D.over ? '!' : '') : '', draw(g, D) { const c = digits('blk-spd', D.kmh, 16, D.over ? RED : LIME); g.drawImage(c, x - Math.round((c.width - 16) / 8) * 4, 392); }}; }

  const th = {
    name: '方块', tip: '方块世界，经验条就是动力', color: '#7bd84a', window: {x: 640, y: 120, w: 640, h: 400}, loop: 1, wall: {pic: 'wall.webp', over: 0}, need: ['tilt', 'gps'],
    key: D => { notice(D); return P2.key(D) + '|' + [D.title, D.artist, D.heading == null ? '' : Math.round(D.heading / 22.5), D.t - watch.at < 3, watch.at, D.off ? Math.round(D.pitchF) + ',' + Math.round(D.rollF) : '', D.alt && Math.round(D.alt), !!sheet, Math.floor(hour().h * 6)].join('|'); },
    /* 顶上一排深色木板：原厂的挡位和灯是浅色的，压在天空上看不清 */
    base(g) {
      const c = cvs(256, 32), q = new ImageData(new Uint8ClampedArray(skin()), 256, 32), k = T.plankD, l = T.log; c.getContext('2d').putImageData(q, 0, 0); g.imageSmoothingEnabled = false; for (let i = 0; i < 30; i++) for (const y of [-20, 44]) { const t = y > 0 && i % 6 === 3 ? l : k; g.drawImage(c, (t & 15) * 16, (t >> 4) * 16, 16, 16, i * 64, y, 64, 64); } lay(g, 0, 0, 1920, 108, 'rgba(12,8,4,.52)'); lay(g, 0, 40, 1920, X, 'rgba(0,0,0,.35)');
      lay(g, 0, 104, 1920, 8, '#1b120a'); for (let i = 0; i < 60; i++) lay(g, i * 32 + 8, 112, 16, i % 3 ? 4 : 8, '#1b120a');
    },
    slow(g, D, S) {
      letters.at = '/web/art/block/text.png'; letters(() => 0); skin(); g.imageSmoothingEnabled = false; const list = slots(D), recent = D.t - watch.at < 3, pick = recent ? watch.slot : 0;
      /* 原厂的 READY、示廓灯、EV 亮着时，后面垫一块深色 */
      if (D.live) { const dark = 'rgba(18,20,30,.72)'; lay(g, 400, 116, 100, 28, dark); if (D.pos) lay(g, 1716, 252, 56, 32, dark); if (D.engOn === false) lay(g, 192, 552, 48, 32, dark); }
      /* 物品栏 */
      lay(g, BAR - X, 560, 656, 80, INK); list.forEach((q, i) => { const x = BAR + i * 72; lay(g, x, 564, 72, 72, '#8d929c'); lay(g, x + X, 568, 68, 68, '#565b66'); lay(g, x + X, 568, 64, 64, q[3] ? '#2c3039' : '#22252c'); });
      list.forEach((q, i) => { const x = BAR + i * 72 + X; q[0](g, x, 568); if (q[1]) { lay(g, x, 612, 64, 20, 'rgba(0,0,0,.45)'); say(g, q[1], x + 66, 608, q[2], {a: 'r'}); } }); const sx = BAR + pick * 72; g.fillStyle = WHITE; g.fillRect(sx - X, 556, 80, 8); g.fillRect(sx - X, 636, 80, 8); g.fillRect(sx - X, 556, 8, 88); g.fillRect(sx + 68, 556, 8, 88);
      /* 挡位：左边单独一格 */
      lay(g, 536, 560, 80, 80, INK); lay(g, 540, 564, 72, 72, '#8d929c'); lay(g, 544, 568, 68, 68, '#565b66'); lay(g, 544, 568, 64, 64, '#2c3039'); const G = D.gear || '-', c = digits('blk-gear', G, 8, D.revs ? RED : D.gear === 'P' ? GOLD : WHITE); g.drawImage(c, D.gearN ? 544 : 552, 572); if (D.gearN) say(g, D.gearN, 606, 604, WHITE, {a: 'r', k: 2});
      /* 油和电 */
      const fx = S.mapped ? 268 : BAR, ex = S.mapped ? 456 : 1124; for (const x of [fx, ex]) { lay(g, x - 8, 412, 176, 108, 'rgba(0,0,0,.36)'); lay(g, x - 12, 416, X, 100, 'rgba(0,0,0,.36)'); lay(g, x + 168, 416, X, 100, 'rgba(0,0,0,.36)'); } ten(g, HEART, D.fuel, fx, 448, 'half'); ten(g, CELL, D.soc, ex, 448, 'low'); say(g, P2.n(D.fuel) + '%', fx, 416, lowOf(D.fuel) ? RED : WHITE); say(g, P2.n(D.dte) + ' km', fx + 160, 416, WHITE, {a: 'r'}); say(g, P2.n(D.soc) + '%', ex, 416, lowOf(D.soc) ? RED : WHITE); say(g, P2.n(D.ev) + ' km', ex + 160, 416, WHITE, {a: 'r'});
      /* 右边单独一格：能量输出；停着时是空调 */
      lay(g, 1304, 560, 136, 80, INK); lay(g, 1308, 564, 128, 72, '#8d929c'); lay(g, 1312, 568, 124, 68, '#565b66'); lay(g, 1312, 568, 120, 64, '#2c3039');
      if (S.mapped) { const w = th.window; g.fillStyle = INK; g.fillRect(w.x - 8, w.y - 8, w.w + 16, 8); g.fillRect(w.x - 8, w.y, 8, w.h); g.fillRect(w.x + w.w, w.y, 8, w.h); g.fillStyle = '#8d929c'; g.fillRect(w.x - X, w.y - X, w.w + 8, X); g.fillRect(w.x - X, w.y, X, w.h); g.fillRect(w.x + w.w, w.y, X, w.h); }
      /* 新消息 */
      if (recent) { const w = Math.min(560, wide(watch.text) * 2 + 32), x = COL(S) - Math.round(w / 8) * 4; tip(g, x, 340, Math.ceil(w / 4) * 4, 44); say(g, watch.text, COL(S), 348, GOLD, {a: 'c', max: 540}); }
      /* 转弯：顶上的长条，越近越短。地图开着时放左边，让开边框和原厂的 READY */
      const n = S.nav(); if (n) { const w = S.mapped ? 292 : 480, x = S.mapped ? 328 : 720, y = S.mapped ? 152 : 120, back = n.icon === 'rear', t = (P2.far(n)) + (n.road ? '  ' + n.road : ''); arrow(g, n.icon, x - 60, y, back ? RED : GOLD); say(g, t, x, y + 4, WHITE, {max: w}); const k = Math.max(0, Math.min(1, (n.dist || 0) / (back ? 3 : 800))); lay(g, x - X, y + 36, w + 2 * X, 20, INK); lay(g, x, y + 40, w, 12, '#4d3a5c'); lay(g, x, y + 40, Math.round(w * k / X) * X, 12, back ? '#e8352e' : '#d65ae0'); lay(g, x, y + 40, Math.round(w * k / X) * X, X, back ? '#ff8478' : '#f09af6'); for (let i = 1; i < 10; i++) lay(g, x + Math.round(w * i / 10 / X) * X, y + 40, X, 12, 'rgba(0,0,0,.35)'); }
      /* 左边一行一行的消息 */
      const l = chat(D, S), y0 = (S.mapped ? 396 : 508) - l.length * 32; l.forEach((q, i) => { const y = y0 + i * 32, w = Math.min(S.mapped ? 336 : 344, wide(q[1]) * 2) + 16, x = S.mapped ? 268 : 180; lay(g, x, y, Math.ceil(w / 4) * 4, 32, 'rgba(0,0,0,.5)'); lay(g, x, y, X, 32, q[2]); say(g, q[1], x + 12, y + 4, q[2], {max: S.mapped ? 324 : 332}); });
      /* 右边的行车信息 */
      const r = S.mapped ? lines(D).slice(0, 2) : lines(D), R0 = 1716, y1 = S.mapped ? 288 : 492 - r.length * 32; r.forEach((q, i) => { const w = Math.ceil((wide(q[0]) * 2 + 16) / 4) * 4, y = y1 + i * 32; lay(g, R0 - w, y, w, 32, 'rgba(0,0,0,.42)'); say(g, q[0], R0 - 8, y + 4, q[1], {a: 'r'}); });
    },
    fast: [
      speed(960, S => !S.mapped), speed(1500, S => S.mapped),
      /* 经验条。混动时分成两条：左边转速，右边电功率 */
      {box: [440, 516, 1100, 44], key: inked((D, S) => D.split ? '' : [P2.pw(D), long(XP, power(D, S))].join()), draw(g, D, S) { const q = P2.pw(D); g.imageSmoothingEnabled = false; xp(g, XP, power(D, S)); note(g, 1292, 516, [q[1], q[0], D.pw.u], q[2] ? '#9fd0ff' : LIME, D.pw.id === 'rpm' ? 4 : 3); }},
      {box: [432, 516, 528, 44], key: inked(D => D.split ? D.rp.text + ',' + long(RP, D.rp.k) : ''), draw(g, D, S) { const k = Math.max(D.rp.k, S.sweep), r = k > 5 / 6; g.imageSmoothingEnabled = false; xp(g, RP, k, r ? '#e8352e' : '#f2b63c', r ? '#ff8478' : '#ffe14d'); note(g, 628, 516, ['转速', D.rp.text, 'rpm'], r ? RED : GOLD, 4, 'r'); }},
      {box: [964, 516, 524, 44], key: inked(D => D.split ? P2.el(D) + ',' + long(EL, D.el.k) : ''), draw(g, D, S) { const q = P2.el(D); g.imageSmoothingEnabled = false; xp(g, EL, S.sweep || D.el.k); note(g, 1292, 516, [q[1], q[0], 'kW'], q[2] ? '#9fd0ff' : LIME, 3); }},
      {box: [1308, 564, 128, 72], key: inked(D => (P2.facts(D)[0] || []).join()), draw(g, D) { const f = P2.facts(D)[0], w = wide(f[1]) * 3 + wide(f[2]) * 2 + 6, x = 1372 - Math.round(w / 2); g.imageSmoothingEnabled = false; say(g, f[0], 1372, 570, WHITE, {a: 'c'}); say(g, f[1], x, 594, AQUA, {k: 3}); say(g, f[2], x + wide(f[1]) * 3 + 6, 602, AQUA); }}
    ]
  };
  Theme('block', th);
  /* 转弯箭头，12×12 个点 */
  const TURN = {spot: ['............', '.....ww.....', '....wwww....', '...wwwwww...', '..www..www..', '.www....www.', '.www....www.', '..www..www..', '...wwwwww...', '....wwww....', '.....ww.....', '............'], go: ['.....ww.....', '....wwww....', '...wwwwww...', '..wwwwwwww..', '.ww.wwww.ww.', '....wwww....', '....wwww....', '....wwww....', '....wwww....', '....wwww....', '....wwww....', '............'], right: ['.......ww...', '.......www..', '..wwwwwwwww.', '.wwwwwwwwwww', '.wwwwwwwwwww', '.wwwwwwwwww.', '.www...www..', '.www...ww...', '.www........', '.www........', '.www........', '............'], slight: ['....wwwwwww.', '......wwwww.', '.....wwwwww.', '....wwwwwww.', '...wwwww.ww.', '..wwwww...w.', '..wwww......', '..www.......', '..www.......', '..www.......', '..www.......', '............'], back: ['...wwwww....', '..wwwwwww...', '.www...www..', '.www...www..', '.www...www..', '.www...www..', '.www.wwwwwww', '.www..wwwww.', '.www...www..', '.www....w...', '.www........', '............'], ring: ['....wwww....', '..wwwwwwww..', '.www....www.', '.ww......ww.', 'www......www', 'ww........ww', 'ww........ww', 'www......ww.', '.ww.....www.', '.wwww..www..', '..www..ww...', '............'], flag: ['.ww.........', '.wwwwwwwww..', '.wwwwwwwwww.', '.wwwwwwwww..', '.wwwwwwww...', '.wwwwwwwww..', '.ww.........', '.ww.........', '.ww.........', '.ww.........', '.ww.........', '............']};
  function arrow(g, icon, x, y, col) { const is = (...l) => l.indexOf(icon) >= 0, m = is(2, 3, 6, 7) ? TURN.right : is(4, 5, 65, 66) ? TURN.slight : is(8, 19, 'rear') ? TURN.back : is(11, 12, 17, 18) || icon > 20 && icon < 29 ? TURN.ring : is(10, 15) ? TURN.flag : is(1, 9, 20) ? TURN.go : TURN.spot, flip = is(2, 4, 6, 8, 65), at = (dx, dy, c) => { for (let j = 0; j < 12; j++) for (let i = 0; i < 12; i++) if (m[j][flip ? 11 - i : i] === 'w') { g.fillStyle = c; g.fillRect(x + i * X + dx, y + j * X + dy, X, X); } }; at(X, X, 'rgba(0,0,0,.7)'); at(0, 0, col); }
})();
