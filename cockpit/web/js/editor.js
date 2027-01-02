/* 拼画面：在真的预览上加组件、拖、改大小、排先后。改了就存，车上的屏马上跟着变；“放弃”回到打开时的样子。
   平时画面是只读的，点“编辑”才进来，占满整个屏；车开动就自己收起。 */
'use strict';
const Editor = (function () {
  const HUDS = PAGE === 'hud', W = HUDS ? 480 : 1920, H = HUDS ? 240 : 720, KEY = PAGE + 'Layout', MOST = 24;
  /* 一次走几格；最小多大 */
  const step = HUDS ? 1 : 2, MINW = HUDS ? 16 : 40, MINH = HUDS ? 10 : 24;
  const COLORS = ['', '#4fc3ff', '#5fe6ff', '#4fe3a4', '#ffd24a', '#ff9a2e', '#ff4a36', '#ff9fb6', '#b48cff', '#ffffff'];
  Object.assign(ICON, {
    undo: 'M9.200 3.200L10.900 4.900 7.300 8.500H14.500a6.700 6.700 0 0 1 0 13.400H6v-2.400h8.500a4.300 4.300 0 0 0 0-8.600H7.300l3.600 3.600-1.700 1.700L2.700 9.700z',
    redo: 'M14.800 3.200L13.100 4.900l3.600 3.600H9.500a6.700 6.700 0 0 0 0 13.400H18v-2.400H9.500a4.300 4.300 0 0 1 0-8.600h7.200l-3.600 3.600 1.700 1.700 6.500-6.500z',
    up: 'M12 3l8.200 8.200-1.700 1.700-5.300-5.300V21h-2.400V7.600l-5.300 5.300-1.700-1.700z', down: 'M12 21l-8.200-8.200 1.700-1.700 5.300 5.300V3h2.400v13.400l5.300-5.300 1.700 1.700z',
    eye: 'M12 5c5 0 8.800 3.300 10.800 7-2 3.700-5.800 7-10.800 7S3.200 15.700 1.200 12C3.200 8.300 7 5 12 5zm0 2.400c-3.500 0-6.300 2-8 4.600 1.700 2.600 4.500 4.600 8 4.600s6.300-2 8-4.600c-1.700-2.600-4.500-4.600-8-4.600zM12 9a3 3 0 1 1 0 6 3 3 0 0 1 0-6z',
    shut: 'M3.700 2.300l18 18-1.700 1.700-3.500-3.500A11.800 11.800 0 0 1 12 19C7 19 3.200 15.700 1.200 12a14 14 0 0 1 4-4.700L2 4zM12 5c5 0 8.800 3.300 10.800 7a15 15 0 0 1-2.600 3.400l-1.700-1.700a12 12 0 0 0 1.500-1.700c-1.700-2.600-4.500-4.600-8-4.600a8.500 8.500 0 0 0-1.400.1L8.600 5.500A11 11 0 0 1 12 5z',
    lock: 'M12 1.500a5.300 5.300 0 0 1 5.300 5.300V9.500H20V22H4V9.500h2.700V6.800A5.300 5.300 0 0 1 12 1.500zm0 2.400a2.900 2.900 0 0 0-2.900 2.900v2.700h5.800V6.800A2.900 2.900 0 0 0 12 3.900z',
    open: 'M12 1.500a5.300 5.300 0 0 1 5.200 4.200l-2.300.5A2.900 2.900 0 0 0 9.100 6.800v2.700H20V22H4V9.500h2.700V6.800A5.300 5.300 0 0 1 12 1.500zM6.400 11.900v7.700h11.200v-7.700z'
  });
  const me = {on: false}, copy = o => JSON.parse(JSON.stringify(o)), $e = s => el.querySelector(s);
  /* L 正在拼的这一份，sel 选中第几个，was 打开时的样子 */
  let el = null, hit, v, L, sel = -1, undo = [], redo = [], was = null, saveT = 0, dirty = false, marks = true, grab = null, guides = [], holdT = 0, tiled = null;
  const part = q => Parts.all[q.k] || {name: q.k, styles: [['', '']], cat: ''}, cur = () => L.items[sel], SEATS = {left: '左', right: '右', front: '前', rear: '后'};
  const name = q => { const d = part(q), n = L.items.filter(x => x.k === q.k); return d.name + (q.p && q.k === 'cam' ? ' ' + (SEATS[q.p.seat] || '') : n.length > 1 ? ' ' + (n.indexOf(q) + 1) : ''); };

  // ------------------------------------------------------------------ 开、关、存

  me.open = function () {
    if (me.on) return;
    const s = S.set, l = Templates.now(PAGE, Object.assign({}, s, {hudAim: false}));
    me.on = true; was = {[PAGE]: s[PAGE], [KEY]: s[KEY] || null};
    L = l ? copy(l) : {name: '', base: '', bg: 'theme', skin: 'clean', c: '', items: []};
    me.kept = l && saved().some(q => q.name === l.name) ? l.name : ''; L.name = '';
    sel = -1; undo = []; redo = []; dirty = false; marks = true;
    if (Mega) Mega.full(true);
    el = document.createElement('div'); el.id = 'ed';
    el.innerHTML = '<header><i class=bay></i>' + btn('完成', 'done', '', 'hi') + '<h1>编辑' + NAME + '</h1><p class=cut></p>' + btn('', 'undo', '', 'ic', true, 'undo') + btn('', 'redo', '', 'ic', true, 'redo') + btn('换模板', 'swap') + btn('存成模板', 'keep') + btn('放弃', 'drop')
      + '</header><main><div class=edl><div class=eds></div><div class=eda></div></div><div class=edr></div></main>';
    document.body.appendChild(el);
    v = View(PAGE, {demo: 'drive'}); $e('.eds').appendChild(v.el);
    hit = document.createElement('div'); hit.className = 'hit'; v.el.appendChild(hit); bind();
    v.ready = tiles; size(); show();
    el.addEventListener('click', click); addEventListener('resize', size); addEventListener('keydown', key);
    draw();
  };
  me.close = function () {
    /* 存的时候会重画一遍，车在动的话又会来关一次：已经在关了就不再关 */
    if (!me.on || !el) return; const box = el; el = null;
    save(true); clearInterval(holdT); removeEventListener('resize', size); removeEventListener('keydown', key);
    v.end(); document.body.removeChild(box); me.on = false;
    if (Mega) Mega.full(false);
    draw(); needs();
  };
  me.back = () => { if (Sheet.back()) return true; if (sel >= 0) choose1(-1); else me.close(); return true; };
  me.tick = () => { if (!me.on) return; if (moving()) { say('车动了，编辑先收起，改动已经存好'); me.close(); } else if (!busy && !grab) panel(); };
  me.frame = now => v.tick(now, D);
  me.state = () => ({L, sel, undo: undo.length});
  function size() { if (!el) return; const e = $e('.eds'), r = unit(); v.size(Math.floor(Math.min(e.clientWidth - .5 * r, (e.clientHeight - .6 * r) * W / H))); boxes(); }
  const push = () => v.set(copy(Object.assign({}, S.set, {[PAGE]: 'own', [KEY]: L, hudX: 0, hudY: 0, hudZoom: 1, hudAim: false})));
  /* 改之前先记一份，好撤销。拖动和滑条一路只记一次 */
  const note = () => { undo.push(JSON.stringify([L, sel])); if (undo.length > 60) undo.shift(); redo = []; };
  const turn = (a, b) => { if (!a.length) return; b.push(JSON.stringify([L, sel])); const q = JSON.parse(a.pop()); L = q[0]; sel = Math.min(q[1], L.items.length - 1); changed(); };
  function changed(quiet) { dirty = true; push(); boxes(); if (!quiet) panel(); clearTimeout(saveT); saveT = setTimeout(save, 350); head(); }
  function save(now) { clearTimeout(saveT); if (!dirty) return; dirty = false; web({[PAGE]: 'own', [KEY]: copy(L)}); if (now !== true) head(); }

  // ------------------------------------------------------------------ 画面上的框

  const px = n => n * v.k, HAND = [[0, 0], [.5, 0], [1, 0], [0, .5], [1, .5], [0, 1], [.5, 1], [1, 1]], box = (x, y, a, b) => 'left:' + px(x) + 'px;top:' + px(y) + 'px;width:' + px(a) + 'px;height:' + px(b) + 'px';
  const oem = () => Factory.zones(PAGE, S.set), cross = (q, r) => q.x < r[0] + r[2] - 1 && r[0] < q.x + q.w - 1 && q.y < r[1] + r[3] - 1 && r[1] < q.y + q.h - 1;
  function boxes() {
    if (!el) return; let h = '';
    if (marks) for (const r of oem()) h += '<div class=oem style="' + box(r[0], r[1], r[2], r[3]) + '">' + (px(r[2]) > r[4].length * 24 ? r[4] : '') + '</div>';
    L.items.forEach((q, i) => {
      const on = i === sel; if (q.hide && !on) return;
      h += '<div class="bx' + (on ? ' cur' : '') + (q.hide ? ' off' : '') + (q.y * v.k < 40 ? ' low' : '') + '" style="' + box(q.x, q.y, q.w, q.h) + '">'
        + (on ? '<b>' + esc(name(q)) + '　' + q.w + '×' + q.h + '</b>' + (q.lock ? '' : HAND.map(k => '<i style="left:' + k[0] * 100 + '%;top:' + k[1] * 100 + '%"></i>').join('')) : '') + '</div>';
    });
    for (const g of guides) h += '<div class="gl ' + g[0] + '" style="' + (g[0] === 'x' ? 'left' : 'top') + ':' + px(g[1]) + 'px"></div>';
    hit.innerHTML = h;
  }
  function bind() {
    const pt = e => { const r = hit.getBoundingClientRect(); return [(e.clientX - r.left) / v.k, (e.clientY - r.top) / v.k]; }, inside = (q, p) => p[0] >= q.x && p[0] <= q.x + q.w && p[1] >= q.y && p[1] <= q.y + q.h;
    hit.addEventListener('pointerdown', e => {
      if (grab) return; const p = pt(e), q = cur(), reach = .5 * unit() / v.k; hit.setPointerCapture(e.pointerId); grab = {id: e.pointerId, p, moved: false, how: null};
      /* 离哪个角、哪条边近就拉哪个；框太小时，中间也要留得住拖的地方 */
      if (q && !q.lock) {
        let best = reach; const deep = p[0] > q.x + reach * .7 && p[0] < q.x + q.w - reach * .7 && p[1] > q.y + reach * .7 && p[1] < q.y + q.h - reach * .7;
        for (const k of HAND) { const d = Math.hypot(p[0] - q.x - q.w * k[0], p[1] - q.y - q.h * k[1]); if (d < best && (d < reach * .6 || !deep)) { best = d; grab.how = k; } }
      }
      /* 按在选中的上面就拖它，哪怕它被别的盖着；不然拖最上面的那个 */
      let i = grab.how || q && inside(q, p) ? sel : -1;
      if (i < 0) for (let j = L.items.length - 1; j >= 0; j--) if (!L.items[j].hide && !L.items[j].lock && inside(L.items[j], p)) { i = j; break; }
      grab.i = i; const o = L.items[i]; if (o) grab.o = {x: o.x, y: o.y, w: o.w, h: o.h};
    });
    hit.addEventListener('pointermove', e => {
      if (!grab || grab.id !== e.pointerId) return;
      const p = pt(e), dx = p[0] - grab.p[0], dy = p[1] - grab.p[1], q = L.items[grab.i];
      if (!grab.moved) { if (Math.hypot(dx, dy) * v.k < 8) return; grab.moved = true; if (q && !q.lock) { sel = grab.i; note(); panel(); } }
      if (!q || q.lock) return;
      const o = grab.o, k = grab.how, lim = (n, a, b) => Math.max(a, Math.min(b, n)); guides = [];
      if (!k) { q.x = lim(snap('x', o.x + dx, q, [0, .5, 1]), 0, W - q.w); q.y = lim(snap('y', o.y + dy, q, [0, .5, 1]), 0, H - q.h); }
      else {
        if (k[0] === 0) { const x = lim(snap('x', o.x + dx, q), 0, o.x + o.w - MINW); q.w = o.x + o.w - x; q.x = x; }
        if (k[0] === 1) q.w = lim(snap('x', o.x + o.w + dx, q) - o.x, MINW, W - o.x);
        if (k[1] === 0) { const y = lim(snap('y', o.y + dy, q), 0, o.y + o.h - MINH); q.h = o.y + o.h - y; q.y = y; }
        if (k[1] === 1) q.h = lim(snap('y', o.y + o.h + dy, q) - o.y, MINH, H - o.y);
      }
      push(); boxes(); dirty = true;
    });
    const end = e => {
      if (!grab || grab.id !== e.pointerId) return; const g = grab; grab = null; guides = [];
      if (g.moved) { if (L.items[g.i]) changed(); else boxes(); return; }
      if (e.type === 'pointercancel') return;
      /* 点一下：选最上面的；再点同一处，换成它底下的那个 */
      const all = []; for (let j = L.items.length - 1; j >= 0; j--) if (!L.items[j].hide && inside(L.items[j], g.p)) all.push(j);
      const n = all.indexOf(sel); choose1(all.length ? all[n < 0 ? 0 : (n + 1) % all.length] : -1);
    };
    hit.addEventListener('pointerup', end); hit.addEventListener('pointercancel', end);
  }
  function choose1(i) { sel = i; boxes(); panel(); }
  /* 吸附：屏的边和中线、原厂两块表之间的空当、别的组件的边和中线。ks 是自己的哪几条线去对，不写就是正在拉的这条边 */
  function lines(d, q) { const a = d === 'x' ? 'w' : 'h', N = d === 'x' ? W : H, l = [0, N / 2, N]; if (!HUDS) l.push.apply(l, d === 'x' ? [612, 957, 1302] : [128, 580]); for (const o of L.items) if (o !== q && !o.hide) l.push(o[d], o[d] + o[a] / 2, o[d] + o[a]); return l; }
  const near = n => Math.round(n / step) * step;
  function snap(d, n, q, ks) {
    const a = ks ? q[d === 'x' ? 'w' : 'h'] : 0; let best = 9 / v.k, r = near(n), g = null;
    for (const s of lines(d, q)) for (const k of ks || [0]) { const e = Math.abs(n + a * k - s); if (e < best) { best = e; r = Math.round(s - a * k); g = s; } }
    if (g != null) guides.push([d, g]); return r;
  }

  // ------------------------------------------------------------------ 能加的组件：用真的样子画成小图

  const CATS = ['驾驶', '导航', '影音', '车', '信息'];
  function tiles() {
    if (!el) return; const win = v.win(), z = HUDS ? 'h' : 'c';
    $e('.eda').innerHTML = CATS.map(c => '<u>' + c + '</u>' + Parts.ids.filter(k => Parts.all[k].cat === c).map(k => '<button class=tl data-do=add data-v=' + k + '><canvas width=284 height=148></canvas><span>' + Parts.all[k].name + '</span></button>').join('')).join('');
    tiled = () => {
      if (!el) return;
      el.querySelectorAll('.tl').forEach(b => { const d = Parts.all[b.dataset.v], c = b.firstChild; if (d.live) { const g = c.getContext('2d'); g.clearRect(0, 0, 284, 148); P2.icon(g, {media: 'note', cam: 'door', car3d: 'wheel'}[d.id] || 'road', 142, 74, 92, '#7f95a8'); } else win.tile(c, {k: d.id, x: 0, y: 0, w: d.size[z][0], h: d.size[z][1], p: {}}, L.skin, L.c); });
    };
    tiled(); setTimeout(tiled, 700);
  }
  const retile = () => { if (tiled) setTimeout(tiled, 60); };
  /* 新组件放在最空的地方：仪表先看两块原厂表之间，HUD 躲开原厂的字 */
  function room(a, b) {
    const area = HUDS ? [26, 4, 414, 222] : L.bg === 'none' ? [612, 128, 690, 452] : [130, 120, 1660, 510], keep = HUDS ? oem() : [], n = 9; let best = null;
    a = Math.min(a, area[2]); b = Math.min(b, area[3]);
    for (let i = 0; i <= n; i++) for (let j = 0; j <= n; j++) {
      const x = near(area[0] + (area[2] - a) * i / n), y = near(area[1] + (area[3] - b) * j / n); let cost = (Math.abs(i / n - .5) + Math.abs(j / n - .5)) * a * b * .02;
      const lap = (r, k) => { const p = Math.min(x + a, r[0] + r[2]) - Math.max(x, r[0]), q = Math.min(y + b, r[1] + r[3]) - Math.max(y, r[1]); if (p > 0 && q > 0) cost += p * q * k; };
      for (const r of keep) lap(r, 6);
      for (const q of L.items) if (!q.hide) lap([q.x, q.y, q.w, q.h], part(q).live ? .3 : 1);
      if (!best || cost < best[2]) best = [x, y, cost];
    }
    return {x: best[0], y: best[1], w: a, h: b};
  }

  // ------------------------------------------------------------------ 右边

  const pickd = (k, val, l) => seg(k, val, l, 'pick');
  /* 几选几：on 是选中的那些 */
  const some = (k, on, l, n) => '<div class="pick c' + n + '">' + l.map(q => '<button data-do=pick data-k="' + k + '" data-v="' + q[0] + '"' + (on.indexOf(q[0]) >= 0 ? ' class=cur' : '') + '>' + q[1] + '</button>').join('') + '</div>';
  const tint = (k, val) => '<div class=inks>' + COLORS.map(c => '<button data-do=pick data-k="' + k + '" data-v="' + c + '"' + ((val || '') === c ? ' class=cur' : '') + '><i style="background:' + (c || 'linear-gradient(135deg,#4fc3ff 50%,#ff9a2e 50%)') + '"></i></button>').join('') + '</div>';
  const tog = (k, on) => sw(k, on, 'tog'), keysOf = l => '<div class=keys4>' + l.map(q => btn(q[0], q[1], q[2], '', q[3])).join('') + '</div>';
  LVL.edA = {text: n => n + '%', go: (n, done) => glide('a', n, done)};
  LVL.edF = {text: n => n > 0 ? n + '%' : '不淡', go: (n, done) => glide('f', n, done)};
  function whole() {
    const n = L.items.length, ic = (d, i, k, on, off) => '<button class="btn ic' + (on ? ' hi' : '') + '" data-do=' + d + ' data-v=' + i + (off ? ' disabled' : '') + '>' + svg(k) + '</button>';
    return '<h2>组件<small>' + n + ' / ' + MOST + '</small></h2>' + (n ? L.items.map((q, i) => '<div class="lay' + (q.hide ? ' off' : '') + '"><button class="nm cut" data-do=sel data-v=' + i + '>' + esc(name(q)) + '</button>' + ic('lup', i, 'up', 0, i === n - 1) + ic('ldown', i, 'down', 0, !i) + ic('llock', i, q.lock ? 'lock' : 'open', q.lock) + ic('lhide', i, q.hide ? 'shut' : 'eye', q.hide) + '</div>').reverse().join('') : '<p class=para>点左下面的组件，加进来</p>')
      + '<h2>整个画面</h2>' + (HUDS ? '' : opt('底下是', pickd('bg', L.bg, [['none', '原厂画面'], ['theme', '整套主题'], ['scene', '主题背景'], ['black', '黑色']])))
      + opt('字和线的样式', some('skin', [L.skin || 'clean'], Object.keys(STYLES).map(k => [k, STYLES[k].name]), 3)) + opt('主色', tint('c', L.c)) + row('标出原厂的字', HUDS ? '框里会和原厂的字叠在一起' : '框里会被原厂的灯盖住', tog('marks', marks)) + (n ? row('全部清空', '', btn('清空', 'clear')) : '');
  }
  /* 这个组件还缺什么：没选图片、没允许读歌名、没装对高德 */
  function lack(k) {
    const n = (S.media || []).length, mu = source('音乐'), g = S.song || {}, am = source('高德');
    if (k === 'media') return row('图片和视频', n ? n + ' 个，轮着放' : '还没有', btn(n ? '管理' : '添加', 'media', '', n ? '' : 'hi'));
    if ((k === 'music' || k === 'lyric') && mu && mu.action) return row('还没有允许读取歌名', '', btn('去允许', 'mend', '音乐', 'hi'));
    if (k === 'lyric') return row('联网找歌词', '播放器不给歌词时，按歌名到 lrclib.net 找', sw('', g.online, 'lrcOn'));
    if (k === 'cam' && !((S.cams || {}).list || []).some(q => q.seat)) return row('还没有摄像头画面', '先在“影像”里打开', '');
    return Parts.all[k].cat === '导航' ? row(k === 'eta' ? '用哪个高德导航都有' : '要用高德地图车机版导航', am ? am.state : '') : '';
  }
  function single(q) {
    const d = part(q), p = q.p || {}, n = L.items.length, hits = oem().filter(r => cross(q, r)).map(r => r[4]), st = p.s || d.styles[0][0];
    return '<h2>' + esc(name(q)) + btn('看全部', 'sel', '-1') + '</h2>' + (hits.length ? '<p class="para no">' + (HUDS ? '和原厂的' : '会被原厂的') + hits.join('、') + (HUDS ? '叠在一起了' : '盖住一部分') + '</p>' : '') + lack(q.k)
      + (d.styles.length > 1 ? opt('样式', d.styles.length > 4 ? some('p.s', [st], d.styles, 3) : pickd('p.s', st, d.styles)) : '')
      + (d.seats ? opt('看哪边', pickd('p.seat', p.seat || 'left', Object.keys(SEATS).map(k => [k, SEATS[k]]))) : '') + (d.text ? row('写什么', p.t || d.text, btn('改', 'text')) : '')
      + (d.fields ? opt('显示哪些', some('p.d', Parts.fields(p), Object.keys(Parts.FIELD).map(k => [k, Parts.FIELD[k][0]]), 4)) : '') + Object.keys(d.opts || {}).map(k => row(d.opts[k], '', tog('p.' + k, p[k]))).join('')
      + '<div class="opt lvls">' + lvl('edA', '不透明', 5, 100, 5, q.a == null ? 100 : q.a) + (d.bare ? '' : lvl('edF', '边缘淡化', 0, 50, 1, q.f || 0)) + '</div>' + (!d.bare && q.f > 0 ? opt('淡哪几边', pickd('fs', q.fs || '', [['', '四边'], ['lr', '左右'], ['tb', '上下']])) : '')
      + (d.bare ? '' : opt('底板', pickd('p.b', p.b || '', [['', '没有'], ['glass', '半透明'], ['solid', '不透明'], ['line', '只有框']]))) + (d.live ? '' : opt('颜色', tint('p.c', p.c)))
      + opt('先后', keysOf([['往上', 'lup', sel, sel === n - 1], ['往下', 'ldown', sel, !sel], ['最上面', 'top', '', sel === n - 1], ['最底下', 'bottom', '', !sel]]))
      + opt('位置和大小', '<div class=stp>' + [['x', '横'], ['y', '竖'], ['w', '宽'], ['h', '高']].map(k => '<div><button data-step=' + k[0] + ' data-n=-1>−</button><span>' + k[1] + '</span><b class=n>' + q[k[0]] + '</b><button data-step=' + k[0] + ' data-n=1>+</button></div>').join('') + '</div>')
      + keysOf([['居中', 'mid'], [q.lock ? '解开' : '锁住', 'llock', sel], ['复制', 'copy', '', n >= MOST || d.one], ['删除', 'del']]);
  }
  function panel() { if (!el || busy) return; const e = $e('.edr'), same = panel.sel === sel; panel.sel = sel; put(e, cur() ? single(cur()) : whole()); if (!same) e.scrollTop = 0; }
  function head() {
    if (!el) return;
    $e('[data-do=undo]').disabled = !undo.length; $e('[data-do=redo]').disabled = !redo.length; $e('[data-do=drop]').disabled = !undo.length && !redo.length;
    $e('header p').textContent = !undo.length ? '数字是演示用的' : dirty ? '正在存…' : '已存好' + (out().state === 'on' ? '，车上的' + NAME + '已经换成这样' : '');
  }
  function show() { push(); boxes(); panel(); head(); }

  // ------------------------------------------------------------------ 点了什么

  function set(k, val) {
    const q = cur();
    if (k === 'bg' || k === 'skin' || k === 'c') { L[k] = val; if (k !== 'bg') retile(); return; }
    if (k.slice(0, 2) !== 'p.') { if (val === '') delete q[k]; else q[k] = val; return; }
    const p = q.p = q.p || {}; k = k.slice(2);
    if (k === 'd') { const l = Parts.fields(p).slice(), i = l.indexOf(val); if (i >= 0) { if (l.length > 1) l.splice(i, 1); } else if (l.length < 12) l.push(val); p.d = l; }
    else if (val === '' || val === false) delete p[k]; else p[k] = val;
  }
  const move = (i, j) => { const q = L.items.splice(i, 1)[0]; L.items.splice(j, 0, q); if (sel === i) sel = j; else if (sel >= 0) { if (i < sel && j >= sel) sel--; else if (i > sel && j <= sel) sel++; } };
  /* 先记一份，改完再画 */
  const edit = f => (val, e) => { note(); f(val, e); changed(); }, flip = k => edit(i => { const q = L.items[+i]; if (q[k]) delete q[k]; else q[k] = true; });
  function use(l) { note(); L = Object.assign(copy(l), {name: ''}); sel = -1; me.kept = ''; Sheet.close('swap'); changed(); retile(); }
  const ON = {
    done: () => me.close(), undo: () => turn(undo, redo), redo: () => turn(redo, undo), sel: i => choose1(+i),
    drop: () => ask('放弃这次的改动？', '回到打开编辑时的样子。', [['放弃', () => { dirty = false; clearTimeout(saveT); web(was); me.close(); }, 'hi']], '接着改'),
    clear: () => ask('清空所有组件？', '', [['清空', edit(() => { L.items = []; sel = -1; }), 'hi']]),
    swap: () => Sheet.open({id: 'swap', title: '换模板', size: 'wide', html: () => '<div class="looks' + (HUDS ? ' hud' : '') + '">' + Templates.list(PAGE).map(t => card('one', t.id, t.name, tplPic(PAGE, t.id), L.base === t.id)).join('') + saved().map(q => card('own', q.id, q.name, mini(PAGE, q.layout))).join('') + '</div>',
      on: {one: id => use(Templates.get(PAGE, id, S.set)), own: id => { const q = saved().filter(x => x.id === id)[0]; if (q) { use(Templates.known(q.layout)); me.kept = q.name; } }}}),
    keep: () => Sheet.type('存成模板', me.kept, '起个名字，12 个字以内', n => { if (!n) return say('要有名字'); save(true); call({act: 'layoutSave', screen: PAGE, name: n, layout: L}).then(r => { S.layouts = r.layouts; me.kept = n; say('已存成“' + n + '”，在“我的”里'); }, e => say(e.error)); }),
    add(k) {
      const d = Parts.all[k], z = d.size[HUDS ? 'h' : 'c'], i = L.items.findIndex(q => q.k === k);
      if (d.one && i >= 0) { choose1(i); return say(d.name + '只能放一个'); }
      if (L.items.length >= MOST) return say('最多 ' + MOST + ' 个组件');
      note(); const q = Object.assign({k}, room(z[0], z[1]), {a: 100, f: 0});
      if (d.opts && d.opts.hush && k !== 'status') q.p = {};
      if (d.seats) q.p = {seat: L.items.some(x => x.k === 'cam' && (x.p || {}).seat !== 'right') ? 'right' : 'left'};
      if (k === 'plate') { L.items.unshift(q); sel = 0; } else { L.items.push(q); sel = L.items.length - 1; }
      changed();
    },
    lup: edit(i => move(+i, +i + 1)), ldown: edit(i => move(+i, +i - 1)), top: edit(() => move(sel, L.items.length - 1)), bottom: edit(() => move(sel, 0)), llock: flip('lock'), lhide: flip('hide'),
    mid: edit(() => { const q = cur(); q.x = Math.round((W - q.w) / 2); }), del: edit(() => { L.items.splice(sel, 1); sel = -1; }),
    copy: edit(() => { const q = copy(cur()); q.x = Math.min(W - q.w, q.x + 10 * step); q.y = Math.min(H - q.h, q.y + 10 * step); delete q.lock; L.items.splice(sel + 1, 0, q); sel++; }),
    text: () => Sheet.type('写什么', (cur().p || {}).t || '', '最多 60 个字', edit(t => set('p.t', t))),
    tog: k => { if (k === 'marks') { marks = !marks; boxes(); panel(); } else edit(() => set(k, !(cur().p || {})[k.slice(2)]))(); },
    pick: edit((val, e) => set(e.dataset.k, val)), lrcOn: () => run({act: 'lrc', on: !(S.song || {}).online})
  };
  /* 点完这里会重画，原来的按钮已经不在页面上，不能再往外传 */
  function click(e) { e.stopPropagation(); const b = e.target.closest('[data-do]'); if (!b || b.disabled) return; const f = ON[b.dataset.do] || DO[b.dataset.do]; if (f) f(b.dataset.v || '', b); }
  function glide(k, n, done) { const q = cur(); if (!q) return; if (!glide.on) { glide.on = true; note(); } q[k] = n; if (done) glide.on = false; changed(!done); }
  /* 按住加减号会一直走 */
  function nudge(k, n) { const q = cur(); if (!q) return; const lo = k === 'w' ? MINW : k === 'h' ? MINH : 0, hi = k === 'x' ? W - q.w : k === 'y' ? H - q.h : k === 'w' ? W - q.x : H - q.y; q[k] = Math.max(lo, Math.min(hi, q[k] + n * step)); changed(); }
  document.addEventListener('pointerdown', e => {
    const b = me.on && e.target.closest && e.target.closest('[data-step]'); if (!b || !cur()) return;
    e.preventDefault(); note(); const k = b.dataset.step, n = +b.dataset.n; let c = 0; nudge(k, n); clearInterval(holdT);
    holdT = setInterval(() => { if (++c > 6) nudge(k, n * (c > 30 ? 5 : 1)); }, 60);
  });
  for (const t of ['pointerup', 'pointercancel']) document.addEventListener(t, () => clearInterval(holdT));
  /* 在电脑上试的时候用键盘 */
  function key(e) {
    if (/INPUT|TEXTAREA/.test(e.target.tagName) || Sheet.is()) return;
    const m = {ArrowLeft: ['x', -1], ArrowRight: ['x', 1], ArrowUp: ['y', -1], ArrowDown: ['y', 1]}[e.key], ctl = e.ctrlKey || e.metaKey;
    if (m && cur()) { note(); nudge(m[0], m[1] * (e.shiftKey ? 10 : 1)); e.preventDefault(); } else if (e.key === 'Delete' && cur()) ON.del(); else if (ctl && e.key === 'z') turn(undo, redo); else if (ctl && e.key === 'y') turn(redo, undo);
  }
  return me;
})();
