/* 中控面板的零件。规矩只有一条：值没变就什么都不碰，网页就一帧都不用重画。 */
'use strict';
const K = (function () {
  const me = {};
  /* 图标都写在 panel.html 里，24×24，和鸣野界面里的是一套画法：实心、直角 */
  me.icon = (n, c) => '<svg class="ic' + (c ? ' ' + c : '') + '"><use href="#i-' + n + '"/></svg>';
  /* 每种模块用哪个图标 */
  me.OF = {nav: 'nav', speed: 'rev', power: 'bolt', energy: 'fuel', road: 'road', trip: 'mode', curve: 'curve', temp: 'temp', tyre: 'tyre', body: 'car', tilt: 'tilt', head: 'head', mode: 'mode', charge: 'plug', fill: 'curve', used: 'bolt', cam: 'eye', song: 'song', lyric: 'lyric', clock: 'clock', photo: 'pic', say: 'horn', talk: 'mic', rev: 'sound', apps: 'apps', heat: 'wheel'};
  const esc = me.esc = s => String(s == null ? '' : s).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]));

  /* 一个会变的元素。写字、换样子、挪位置，都先看看和上次是不是一样 */
  const part = k => Math.round(Math.max(0, Math.min(1, k || 0)) * 200) / 2;
  class Ref {
    constructor(e) { this.e = e; this.c = {}; }
    set(v) { v = v == null ? '' : '' + v; if (v !== this.v) { this.on('na', v === '--'); this.v = v; if (!this.n) { this.e.textContent = ''; this.e.appendChild(this.n = document.createTextNode(v)); } else this.n.nodeValue = v; } return this; }
    /* 写不下就小一点：w 是有多宽，a 是最大的字，b 是最小的 */
    fit(v, w, a, b) { v = v == null ? '' : '' + v; if (v !== this.v) this.set(v).css('font-size', Math.max(b, Math.min(a, w / (me.em(v) + .1))).toFixed(2) + 'rem'); return this; }
    html(v) { if (v !== this.h) { this.h = v; this.e.innerHTML = v; } return this; }
    /* 数字照常写，夹着的字小一号 */
    mix(v) { v = v == null ? '' : '' + v; if (v !== this.v) { this.on('na', v === '--'); this.v = v; this.n = null; this.e.innerHTML = v.split(/([\d.:]+)/).map((s, i) => i % 2 ? s : s.trim() ? '<small>' + esc(s.trim()) + '</small>' : '').join(''); } return this; }
    on(k, yes) { yes = !!yes; if (this.c[k] !== yes) { this.c[k] = yes; if (yes) this.e.classList.add(k); else this.e.classList.remove(k); } return this; }
    show(yes) { return this.on('no', !yes); }
    mv(v) { if (v !== this.m) { this.m = v; this.e.style.transform = v; } return this; }
    /* 条：k 是几成。分成 200 份，抖一点点不重画 */
    bar(k) { return this.mv('translateX(' + (part(k) - 100) + '%)'); }
    up(k) { return this.mv('translateY(' + (100 - part(k)) + '%)'); }
    along(k) { return this.mv('translateX(' + part(k) + '%)'); }
    attr(k, v) { if (this['$' + k] !== v) { this['$' + k] = v; this.e.setAttribute(k, v); } return this; }
    css(k, v) { if (this['_' + k] !== v) { this['_' + k] = v; this.e.style.setProperty(k, v); } return this; }
  }
  me.Ref = Ref;
  /* 一段字大约有多宽，一个汉字算 1 */
  me.em = s => { let w = 0; for (const c of String(s)) w += c > '⺀' ? 1 : c === ' ' ? .28 : /[.:°\-1]/.test(c) ? .36 : .58; return w; };
  /* 放一段网页进去，把带 data-r 的都取出来 */
  me.fill = (e, html) => { e.innerHTML = html; const r = {}; for (const x of e.querySelectorAll('[data-r]')) r[x.dataset.r] = new Ref(x); return r; };

  /* ---- 字怎么写 */
  me.n = (v, d) => v == null || v !== v ? '--' : (d ? v.toFixed(d) : '' + Math.round(v)).replace(/^-(0(\.0+)?)$/, '$1');
  /* 多远：不到一公里写到十米，十公里以内带一位小数 */
  me.far = m => m == null ? ['--', '公里'] : m < 1000 ? ['' + (m < 100 ? Math.round(m) : Math.round(m / 10) * 10), '米'] : [(m < 99950 ? (m / 1000).toFixed(1) : '' + Math.round(m / 1000)), '公里'];
  me.span = s => { if (s == null) return '--'; const m = Math.max(0, Math.round(s / 60)); return m < 60 ? m + ' 分' : Math.floor(m / 60) + ' 小时' + (m % 60 ? ' ' + m % 60 + ' 分' : ''); };
  me.ms = s => s == null ? '--' : Math.floor(s / 60) + ':' + ('0' + Math.floor(s % 60)).slice(-2);
  me.WIND = h => h == null ? '--' : ['北', '东北', '东', '东南', '南', '西南', '西', '西北'][Math.round(h / 45) % 8];

  /* 一个数：小字、大字、单位 */
  me.one = (name, ref, unit, cls) => '<div class="one' + (cls ? ' ' + cls : '') + '"><div class=lb>' + name + '</div><div class=vl><b class=nu data-r=' + ref + '>--</b>' + (unit ? '<i class=un>' + unit + '</i>' : '') + '</div></div>';
  me.bar = (ref, cls) => '<div class="bar' + (cls ? ' ' + cls : '') + '"><i data-r=' + ref + '></i></div>';

  /* ---- 路口的图。路是从下往上开，r 是要走的路，s 是别的路，h 是箭头 [x, y, 朝哪边]。编号是高德的 */
  const R = (r, s, h, ring) => ({r, s, h, ring}), flip = q => { const f = d => d && d.replace(/(-?[\d.]+),(-?[\d.]+)/g, (a, x, y) => 200 - x + ',' + y).replace(/A([\d.]+) ([\d.]+) 0 (\d) (\d)/g, (a, x, y, l, s) => 'A' + x + ' ' + y + ' 0 ' + l + ' ' + (1 - s)); return {r: f(q.r), s: f(q.s), h: [200 - q.h[0], q.h[1], -q.h[2]], ring: q.ring}; };
  const O = 'M-14,100 L50,100 M150,100 L214,100 M100,50 L100,-14', T = {
    go: R('M100,214 L100,30', 'M-14,104 L214,104 M100,60 L100,-14', [100, 16, 0]), left: R('M100,214 L100,118 Q100,100 82,100 L30,100', 'M100,120 L100,-14 M-14,100 L214,100', [16, 100, -90]),
    slant: R('M100,214 L100,138 Q100,126 91,117 L40,62', 'M100,126 L100,-14 M70,94 L-22,-6', [30, 51, -43]), sharp: R('M100,214 L100,88 Q100,66 84,80 L38,126', 'M100,76 L100,-14 M100,76 L214,76 M60,104 L-16,180', [27, 137, -135]),
    back: R('M132,214 L132,86 A34 34 0 0 0 64,86 L64,140', 'M132,80 L132,-14 M64,120 L64,214', [64, 156, 180]), fork: R('M100,214 L100,138 Q100,120 86,106 Q66,86 66,62 L66,30', 'M100,138 Q100,120 114,106 Q134,86 134,62 L134,-14 M66,60 L66,-14', [66, 15, 0]),
    ring: R('M100,214 L100,150', O, [100, 142, 0], 1), ringR: R('M100,214 L100,150 A50 50 0 0 0 150,100 L170,100', O, [184, 100, 90], 1),
    ringGo: R('M100,214 L100,150 A50 50 0 0 0 100,50 L100,30', O, [100, 16, 0], 1), ringL: R('M100,214 L100,150 A50 50 0 1 0 50,100 L30,100', O, [16, 100, -90], 1), ringB: R('M108,214 L108,149 A50 50 0 1 0 78,145 L78,170', O, [78, 186, 180], 1)
  };
  for (const k of ['left', 'slant', 'sharp', 'back', 'fork']) T[k + '2'] = flip(T[k]);
  const CODE = {2: 'left', 3: 'left2', 4: 'slant', 5: 'slant2', 6: 'sharp', 7: 'sharp2', 8: 'back', 19: 'back2', 11: 'ring', 12: 'ring', 21: 'ringL', 22: 'ringR', 23: 'ringGo', 24: 'ringB', 65: 'fork', 66: 'fork2'};
  me.SIGN = {10: '途经点', 13: '服务区', 14: '收费站', 15: '目的地', 16: '隧道'};
  me.TURN = {2: '左转', 3: '右转', 4: '左前方', 5: '右前方', 6: '左后方', 7: '右后方', 8: '左掉头', 19: '右掉头', 11: '进环岛', 12: '出环岛', 21: '环岛左转', 22: '环岛右转', 23: '环岛直行', 24: '环岛掉头', 65: '靠左', 66: '靠右', 10: '途经点', 13: '服务区', 14: '收费站', 15: '目的地', 16: '隧道'};
  [[17, 11], [18, 12], [25, 21], [26, 22], [27, 23], [28, 24]].forEach(q => { CODE[q[0]] = CODE[q[1]]; me.TURN[q[0]] = me.TURN[q[1]]; });
  /* 大的画整个路口；小的只画箭头 */
  me.turn = (icon, big) => {
    const q = T[CODE[icon] || 'go'], a = '<g transform="translate(' + q.h[0] + ',' + q.h[1] + ') rotate(' + q.h[2] + ')"><path class=ah d="M0,-20 L31,24 L0,14 L-31,24z"/></g>', p = c => '<path class=' + c + ' d="' + q.r + '"/>', s = c => '<path class="' + c + ' sd" d="' + q.s + '"/>', o = c => q.ring ? '<circle class=' + c + ' cx=100 cy=100 r=50 />' : '';
    return '<svg class="jn' + (big ? ' big' : '') + '" viewBox="-8 -8 216 216">' + (big ? s('r0') + o('r0') + p('r0') + s('r1') + o('r1') + p('r1') + s('r2') + o('r2') + p('r2') : o('ro')) + p('ar') + a + '</svg>';
  };
  /* 一条往远处去的直路，没在导航时放着 */
  me.road = () => { let s = ''; for (let i = 0; i < 6; i++) { const y = k => 210 - 204 * (1 - Math.pow(.62, k)) / (1 - Math.pow(.62, 6)), a = y(i + .12), b = y(i + .62), w = v => 1 + 4.4 * (v + 8) / 216; s += 'M' + [100 - w(a), a].map(Math.round) + 'L' + [100 + w(a), a].map(Math.round) + 'L' + [100 + w(b), b].map(Math.round) + 'L' + [100 - w(b), b].map(Math.round) + 'z'; } return '<svg class="jn big str" viewBox="-8 -8 216 216"><path class=rf d="M6,208L78,-8H122L194,208z"/><path class=re d="M6,208L78,-8M194,208L122,-8"/><path class=rm d="' + s + '"/></svg>'; };
  /* 车道：d 是能往哪走（l s r 连写），ok 是该走的，h 是现在该往哪 */
  const LANE = {l: 'M12 21V12H6', s: 'M12 21V5', r: 'M12 21V12h6'}, HEAD = {l: 'M1.500 12L8 7.500v9z', s: 'M12 1l4.500 6.500h-9z', r: 'M22.500 12L16 7.500v9z'};
  me.lane = q => { const d = String(q.d || 's').split('').filter(c => LANE[c]), f = c => !!q.ok && (!q.h || q.h === c || d.length === 1); return '<svg class="ln' + (q.ok ? ' ok' : '') + '" viewBox="0 0 24 24">' + (d.length ? d : ['s']).sort((a, b) => f(a) - f(b)).map(c => '<path class="' + (f(c) ? 'y' : '') + '" d="' + LANE[c] + '"/><path class="hd' + (f(c) ? ' y' : '') + '" d="' + HEAD[c] + '"/>').join('') + '</svg>'; };

  /* ---- 找人办事。没有回音的当作没有这个动作 */
  const waits = {}; let n = 0;
  window.got = (id, r) => { const w = waits[id]; if (!w) return; delete waits[id]; clearTimeout(w.late); w.ok(r || {error: '没有回音'}); };
  me.call = o => new Promise(ok => { if (window.Bridge && Bridge.ask) { const id = ++n; waits[id] = {ok, late: setTimeout(() => window.got(id, {error: '没有回音'}), 15000)}; Bridge.ask(id, JSON.stringify(o)); } else fetch('/call', {method: 'POST', body: JSON.stringify(o)}).then(r => r.json()).then(r => ok(r || {error: '没有回音'})).catch(() => ok({error: '要在车机上用'})); });
  /* 鸣野的功能。单独打开这一页时没有 */
  me.mega = () => { try { return parent !== window && parent.Mega || null; } catch (e) { return null; } };
  return me;
})();
