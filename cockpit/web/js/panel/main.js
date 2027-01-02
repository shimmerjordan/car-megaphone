/* 中控面板：一页一个场景，左右滑着换，或者点最下面的页名。这里管翻页、节拍、最下面一条、摄像头的洞、存取；拼的部分在 edit.js。
   省着来：只有看着的那一页在更新，别的页不显示；数没变不碰网页；看不见就整个停下。
   调试用的参数：demo=drive|trail|park|charge 演示数据，at=固定在第几秒，fix={信号}，style、scene、dark、rem=一个 rem 多少像素。 */
'use strict';
const Panel = (function () {
  const me = {}, {abs, min} = Math, now = () => performance.now(), $ = s => document.querySelector(s), Q = new URLSearchParams(location.search), q = (k, d) => Q.get(k) == null ? d : Q.get(k), root = document.documentElement, ed = () => document.body.classList.contains('ed');
  const PAD = .3, GAP = .2, FOOT = .94, INNER = {stone: .28, draft: .24, sand: .18, paper: .1}, KEY = 'panel.set';
  /* 这几种自己铺到边，不留里边距 */
  const BLEED = {nav: 1, curve: 1, charge: 1, photo: 1, cam: 1, say: 1, talk: 1, rev: 1, apps: 1, heat: 1};
  let cfg, W = 25, H = 9.8, U = 1, V = 1, rem = 100, dark = q('dark', '1') !== '0', cur = null, pages = {}, held = false, timer = 0, slowAt = -1e9, D = Live.D, busy = 0;
  me.get = () => cfg; me.page = () => cur; me.rem = () => rem; me.bad = t => { if (window.Bridge && Bridge.bad) Bridge.bad(t); else console.log(t); };

  /* ---- 大小。嵌在鸣野里时跟它用同一个 rem */
  function measure() { let px = +q('rem', 0); try { if (!px && parent !== window) px = parseFloat(parent.document.documentElement.style.fontSize); } catch (e) { px = 0; } if (!(px > 0)) px = min(innerWidth / 27.36, innerHeight / 9.8); root.style.fontSize = px + 'px'; rem = px; W = innerWidth / px; H = innerHeight / px; U = (W - 2 * PAD - (Grid.COLS - 1) * GAP) / Grid.COLS; V = (H - PAD - FOOT - (Grid.ROWS - 1) * GAP) / Grid.ROWS; }
  me.cell = () => ({U, V, PAD, GAP}); me.rect = o => ({x: PAD + o.x * (U + GAP), y: PAD + o.y * (V + GAP), w: o.w * U + (o.w - 1) * GAP, h: o.h * V + (o.h - 1) * GAP});
  const put = me.put = (e, o) => { const s = me.rect(o); for (const [k, v] of [['left', s.x], ['top', s.y], ['width', s.w], ['height', s.h]]) e.style[k] = v.toFixed(3) + 'rem'; return s; };
  const night = me.night = () => cfg.tone === 'auto' ? dark : cfg.tone === 'dark', carSet = () => cfg.style === 'stone' ? 'g' : cfg.style === 'sand' ? 's' : night() ? 'w' : 'k';
  function dress() { document.body.className = `st-${cfg.style}${night() ? ' dark' : ' light'}${ed() ? ' ed' : ''}`; }

  /* ---- 一页 */
  me.make = function (o, up) {
    const e = document.createElement('div'); e.className = 'mod m-' + o.k; const s = put(e, o), bare = BLEED[o.k] || o.h < 2 || o.k === 'energy' && s.h > 3.6 && s.h > s.w * .8 || o.k === 'song' && s.h > 4.4 && s.h > s.w * .85, p = bare ? 0 : INNER[cfg.style]; if (!bare) e.style.padding = p + 'rem'; up.appendChild(e);
    const m = {k: o.k, e, q: new K.Ref(e), w: s.w - p * 2, h: s.h - p * 2, c: o.w, r: o.h, p: o.p || {}, style: cfg.style, set: carSet()};
    try { m.i = Mods[o.k](m) || {}; } catch (x) { m.i = {}; e.textContent = '这一块画不出来'; me.bad(`面板 ${o.k}：${x.stack || x}`); } return m;
  };
  function build(id) {
    const s = cfg.scenes.filter(x => x.id === id)[0], e = document.createElement('div'); e.className = 'page a-' + s.art; e.style.display = 'none'; e.innerHTML = '<div class=bg><div class=hole></div></div><div class=mods></div>'; e.querySelector('.hole').innerHTML = Skins.art(cfg.style, s.art, W * 100, H * 100); $('#stage').appendChild(e);
    const p = {id, s, e, bg: e.querySelector('.bg'), hole: new K.Ref(e.querySelector('.hole')), up: e.querySelector('.mods')}; p.l = s.items.map(o => me.make(o, p.up)); me.tally(p); return pages[id] = p;
  }
  /* 这一页有哪些模块：有车速、动力的刷新快一点；最下面一条不重复写 */
  me.tally = p => { p.has = {}; p.s.items.forEach(o => { p.has[o.k] = 1; }); p.fast = p.has.speed || p.has.power; const e = p.up.querySelector('.empty'), none = !p.s.items.length; if (e && !none) e.remove(); if (none && !e) p.up.insertAdjacentHTML('beforeend', '<div class=empty>这一页还是空的<br>长按这里，再点「加一块」</div>'); };
  const drop = id => { const p = pages[id]; if (!p) return; delete pages[id]; p.l.forEach(m => { if (m.i.off) m.i.off(); }); p.e.remove(); };
  const at = d => { const i = cfg.scenes.findIndex(s => s.id === cur.id) + d; return cfg.scenes[i] ? cfg.scenes[i].id : ''; }, need = id => pages[id] || build(id);
  /* 等手上没事了，先把别的页画好，换的时候马上就有。不超过六页的全备着，多了只备左右两页 */
  let warm = 0; function near() { clearTimeout(warm); warm = setTimeout(() => { if (held || document.hidden) return; if (busy) return near(); const l = [cur.id, at(1), at(-1)].concat(cfg.scenes.length > 6 ? [] : cfg.scenes.map(s => s.id)); for (const id in pages) if (l.indexOf(id) < 0) drop(id); const next = l.filter(id => id && !pages[id])[0]; if (next) { build(next); warm = setTimeout(near, 300); } }, 900); }
  const draw = (p, slow) => { for (const m of p.l) try { if (m.i.f) m.i.f(D); if (slow && m.i.s) m.i.s(D); } catch (x) { m.i = {off: m.i.off}; me.bad(`面板 ${m.k}：${x.stack || x}`); } };
  me.draw = () => draw(cur, true);

  /* 换到哪一页。slide 是从哪边滑进来，空的是淡入 */
  me.show = function (id, slide, mine) {
    if (!cfg.scenes.some(s => s.id === id)) return; if (mine) me.hand(id); if (cur && cur.id === id && !slide) return;
    const old = cur, p = need(id); Eyes.off(); cur = p; cfg.at = id; draw(p, true); p.e.style.display = ''; foot();
    if (!old || old === p) { settle(); return; } busy = 1; const way = slide || 0; move(p, way * W); if (!way) p.e.style.opacity = 0; p.e.offsetWidth;
    go(old, -way * W, way ? 1 : 0); go(p, 0, 1); clearTimeout(me.land); me.land = setTimeout(settle, 300);
  };
  /* 点页名：往哪边去就往哪边滑 */
  me.to = id => { const i = x => cfg.scenes.findIndex(s => s.id === x); if (busy) settle(); if (id !== cur.id) me.show(id, i(id) > i(cur.id) ? 1 : -1, true); };
  const move = (p, x) => { p.e.style.transition = 'none'; p.e.style.transform = `translate3d(${x}rem,0,0)`; }, go = (p, x, o) => { p.e.style.transition = 'transform .26s cubic-bezier(.2,.7,.3,1),opacity .22s linear'; p.e.style.transform = `translate3d(${x}rem,0,0)`; p.e.style.opacity = o; };
  function settle() { clearTimeout(me.land); busy = 0; for (const id in pages) { const p = pages[id]; p.e.style.transition = p.e.style.transform = p.e.style.opacity = ''; p.e.style.display = p === cur ? '' : 'none'; } near(); Eyes.on(); }
  /* 风格、大小、内容变了，全部重画 */
  me.again = function () { Eyes.off(); halt(); const id = cfg.scenes.some(s => s.id === cfg.at) ? cfg.at : cfg.scenes[0].id; Object.keys(pages).forEach(drop); cur = null; dress(); me.show(id); };

  /* ---- 摄像头。停稳了才要画面；有画面的那一格，把背景挖空 */
  const Eyes = me.eyes = (function () {
    let plan = [], sent = '[]', late = 0; const can = () => window.Bridge && Bridge.eyes, tell = s => { if (s !== sent && can()) { sent = s; Bridge.eyes(s); } };
    function holes() { if (!cur) return; const l = plan.filter(x => x.ok); if (!l.length) { cur.hole.css('clip-path', 'none'); return; } cur.hole.css('clip-path', `polygon(evenodd,0 0,100% 0,100% 100%,0 100%,0 0,${l.map(x => { const a = x.x + 'px', b = x.y + 'px', c = x.x + x.w + 'px', d = x.y + x.h + 'px'; return [a + ' ' + b, c + ' ' + b, c + ' ' + d, a + ' ' + d, a + ' ' + b, '0 0'].join(); }).join()})`); }
    function open() { if (!can() || held || busy || document.hidden || ed()) return; plan = []; for (const m of cur.l) if (m.i.eyes) m.i.eyes.forEach((y, i) => { if (plan.length > 3) { m.i.said(i, '最多同时看四路'); return; } const r = y.e.getBoundingClientRect(); plan.push({slot: 'abcd'[plan.length], m, i, seat: y.seat, x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height), ok: false}); }); tell(JSON.stringify(plan.map(x => ({slot: x.slot, seat: x.seat, view: '', x: x.x, y: x.y, w: x.w, h: x.h})))); }
    return {
      off() { clearTimeout(late); if (!plan.length && sent === '[]') return; tell('[]'); plan.forEach(x => { if (x.ok) x.m.i.said(x.i, '正在打开'); }); plan = []; holes(); },
      /* 再等一下才要：接着又划走了就不用开 */
      on() { clearTimeout(late); late = setTimeout(open, 200); },
      said(slot, t) { const x = plan.filter(a => a.slot === slot)[0]; if (!x) return; x.ok = !t; x.m.i.said(x.i, t); holes(); }
    };
  })();
  window.eyeSaid = (slot, t) => Eyes.said(slot, t || '');

  /* ---- 节拍：有车速、动力的一秒二十次，别的十次，停着没事时五次 */
  const state = {now: '', want: '', at: 0}; let told = '';
  function tick() {
    timer = 0; if (held || document.hidden) return; const t = now(), slow = t - slowAt >= 480;
    /* 哪里出了错也接着走：停在这里，屏上会一直留着那一刻的车速 */
    try {
      D = Live.frame(); if (slow) { slowAt = t; Hist.tick(D); foot(); auto(t / 1000); if (moving() && ed()) { Edit.end(); me.close(); me.say('车动了，已经存好'); } }
      if (cur && !busy && !ed()) draw(cur, slow);
    } catch (x) { const s = `面板的节拍：${x.stack || x}`; if (s !== told) me.bad(told = s); }
    timer = setTimeout(tick, D.park && !D.turnL && !D.turnR ? 200 : cur && cur.fast ? 50 : 100);
  }
  const wake = () => { if (!timer && !held && !document.hidden) { slowAt = -1e9; tick(); } };
  const back = () => { if (sized) size(); wake(); if (cur) { Eyes.on(); near(); } for (const id in pages) pages[id].l.forEach(m => { if (m.i.back) m.i.back(); }); };
  /* 车在走，或者没挂 P。开着的时候数断了、只有挡位断了，都照断以前的算，不当作停好了；演示的不记 */
  let went = false, geared = false; const moving = me.moving = () => { if (D.gear != null) geared = !D.park; const go = D.live && (D.real > 3 || geared); if (D.demo) return go; if (D.spd != null || D.gear != null) went = go; return went; };
  /* 人挑了这一页。开着车挑的，下次开车还回到这里 */
  me.hand = id => { const k = cfg.state = Auto.hand(state, Auto.read(D)); cfg.at = id; if (!k || k === 'road') cfg.last = id; me.save(); };
  function auto(t) {
    if (busy || sheetOn() || G.id != null || ed()) return; const k = Auto.step(state, Auto.read(D), t); if (!k) return; cfg.state = k; const id = cfg.auto ? Auto.pick(cfg, k) : ''; if (id && id !== cur.id) me.show(id); me.save();
  }
  /* 换到别的页去了，鸣野把这一页先留着：什么都停下，换回来接着动。@return 能留 */
  window.panelHold = on => { held = !!on; if (!held) { back(); return true; } letGo(); halt(); if (busy) settle(); if (ed()) Edit.end(); if (sheetOn()) me.close(); Eyes.off(); clearTimeout(timer); timer = 0; Hist.save(); return true; };
  /* 马上要换回来了，先去要新的数：露出来时就有，不会先闪一下横杠 */
  window.warm = () => Live.pull();
  document.addEventListener('visibilitychange', () => { if (document.hidden) { letGo(); halt(); Eyes.off(); Hist.save(); } else back(); });
  addEventListener('pagehide', () => { Eyes.off(); Hist.save(); flush(); });

  /* ---- 最下面一条，换页它不动：左边是车上的数和不对的地方，中间换页，右边切歌、铺满整个屏。这一页里已经有的不再写一遍 */
  const F = {}; document.querySelectorAll('#foot [id]').forEach(e => { F[e.id] = new K.Ref(e); });
  function foot() {
    if (!cfg || !cur) return; const l = cfg.scenes, has = cur.has, w = D.warn, q = D.temps[0], hot = D.temps.some(x => x.hot && x.lv === 'bad'); document.body.classList.toggle('faded', !D.live);
    /* 页多、名字长，一排写不下：只写现在这一页，点它看全部 */
    const few = l.reduce((n, s) => n + K.em(s.name) * .38 + .62, 0) > W * .42; F.tabs.on('few', few).html(few ? `<button data-do=home>${l.map(s => `<i${s === cur.s ? ' class=on' : ''}></i>`).join('')}<span>${K.esc(cur.s.name)}</span></button>` : l.map(s => `<button data-do="to:${s.id}"><span>${K.esc(s.name)}</span></button>`).join('')); if (!few) [].forEach.call(F.tabs.e.children, (b, i) => b.classList.toggle('on', l[i] === cur.s));
    F.demo.set(D.demo ? '演示数据' : D.live ? '' : '没有收到车上的数据'); F.time.show(!has.clock && !D.demo).set(D.clock); F.cool.show(D.live && !has.temp && !hot).on('warn', q.lv === 'warn'); F.coolv.set(q.t); F.warn.set(w.slice(0, 3).join('　')).show(w.length).on('bad', hot || w.length && /靠边|安全带/.test(w[0]));
    const no = !D.live || w.length || has.energy; F.soc.show(!no && !has.charge && D.soc != null); F.socv.set(K.n(D.soc) + '%'); F.fuel.show(!no && D.fuel != null); F.fuelv.set(K.n(D.fuel) + '%'); F.mini.show(!has.song && !Mods.mute(D)).on('playing', D.music.play); F.song.set(D.title || '');
  }
  let tt = 0; me.say = t => { const e = $('#toast'); e.textContent = t; e.className = 'on'; clearTimeout(tt); tt = setTimeout(() => { e.className = ''; }, 2600); };
  const fullNow = () => { const g = K.mega(); return g ? g.isFull() : !!document.fullscreenElement; }, fullIcon = () => { $('#full').innerHTML = K.icon(fullNow() ? 'less' : 'full'); };
  const toggle = () => { const g = K.mega(); if (g) g.full(!g.isFull()); else if (document.fullscreenElement) document.exitFullscreen(); else if (root.requestFullscreen) root.requestFullscreen().catch(() => {}); setTimeout(fullIcon, 60); };
  window.megaChanged = () => { fullIcon(); for (const id in pages) pages[id].l.forEach(m => { if (m.i.mega) m.i.mega(); }); };
  const redo = () => { if (ed()) Edit.end(); me.again(); }; window.setDark = b => { dark = !!b; if (cfg && cfg.tone === 'auto') redo(); };

  /* ---- 手指：滑动换页，长按进编辑，点一下办事。不用浏览器的 click：手指挪开一毫米它就不算了
     G.mode：wait 刚按下，slip 挪开了一点，swipe 在翻页，hold 按着喊话，lift knob 在拼，dead 不管了 */
  const G = me.G = {id: null, x: 0, y: 0, mode: '', press: null}, slack = () => min(innerWidth, innerHeight) / 60, own = t => { const e = t.closest('.mod'); return e && cur ? cur.l.filter(m => m.e === e)[0] : null; };
  const stage = $('#stage'); let long = 0, side = null;
  /* 手指一按下就交给 #stage 管，它一直都在。不交的话，归按着的那个字、那张图管：它中途一换（数变了、切了歌、换了深浅色），后面的移动和松手就都收不到，喊话停不下来，面板也再点不动 */
  const grip = e => { try { stage.setPointerCapture(e.pointerId); } catch (x) { /* 手指已经抬了 */ } };
  /* 手指正在做的事到此为止，抬起来重新按才算。按着喊话的不停，等它松手 */
  const halt = () => { clearTimeout(long); side = null; if (G.id != null && G.mode !== 'hold') G.mode = 'dead'; }; me.halt = halt;
  stage.addEventListener('pointerdown', e => {
    if (!e.isPrimary) return; if (G.id != null) up({type: 'pointercancel', pointerId: G.id, clientX: G.nx, clientY: G.ny}); if (busy) settle(); grip(e); G.id = e.pointerId; G.x = G.nx = e.clientX; G.y = G.ny = e.clientY; G.t = now(); G.mode = 'wait'; G.on = e.target;
    if (ed()) { Edit.down(e); return; } const h = e.target.closest('[data-hold]'), m = h && own(h); if (m) { G.mode = 'hold'; G.press = m; m.i.hold(true); return; }
    /* 开着车按键按久了，照样算点了一下 */
    long = setTimeout(() => { const go = moving(); if (G.mode !== 'wait' || go && G.on.closest('button')) return; G.mode = 'dead'; if (go) me.say('停好车再编辑'); else Edit.begin(G.on); }, 480);
  });
  addEventListener('pointermove', e => {
    if (e.pointerId !== G.id) return; G.nx = e.clientX; G.ny = e.clientY; if (Edit.move(e)) return; const dx = e.clientX - G.x, dy = e.clientY - G.y;
    if (G.mode === 'wait' && abs(dx) + abs(dy) > slack()) { clearTimeout(long); G.mode = abs(dx) > abs(dy) * 1.2 && !ed() ? 'swipe' : 'slip'; if (G.mode === 'swipe') { Eyes.off(); busy = 1; side = null; G.x = e.clientX; } }
    if (G.mode !== 'swipe') return; const d = (e.clientX - G.x) / rem, id = at(d < 0 ? 1 : -1), p = id ? need(id) : null; if (p !== side) { if (side) side.e.style.display = 'none'; side = p; if (p) { draw(p, true); p.e.style.display = ''; } } move(cur, p ? d : d * .28); if (p) move(p, d + (d < 0 ? W : -W));
  });
  function up(e) {
    if (e.pointerId !== G.id) return; clearTimeout(long); G.id = null; const mode = G.mode, ok = e.type === 'pointerup'; G.mode = '';
    if (mode === 'hold') { const p = G.press; G.press = null; p.i.hold(false); return; }
    if (Edit.up()) return;
    if (ok && (mode === 'wait' || mode === 'slip')) { const t = document.elementFromPoint(e.clientX, e.clientY), b = G.on.closest('button'); if (t && t.closest('button') === b && (b || mode === 'wait')) setTimeout(tap, 0, t); }
    if (mode !== 'swipe') return;
    const d = (e.clientX - G.x) / rem, v = d / Math.max(30, now() - G.t) * 1000, yes = side && ok && (abs(d) > W * .22 || abs(v) > 6 && abs(d) > .5), s = d < 0 ? 1 : -1; if (yes) { const old = cur; cur = side; me.hand(cur.id); foot(); go(old, -s * W, 1); go(cur, 0, 1); } else { go(cur, 0, 1); if (side) go(side, s * W, 1); } side = null; clearTimeout(me.land); me.land = setTimeout(settle, 290);
  }
  addEventListener('pointerup', up); addEventListener('pointercancel', up); document.addEventListener('contextmenu', e => e.preventDefault());
  /* 按着喊话时这一页没了，也要当作松手 */
  const letGo = () => { if (G.press) { G.press.i.hold(false); G.press = G.id = null; G.mode = ''; } }; addEventListener('blur', letGo);
  /* data-do 里写着「做什么:对谁」 */
  const run = (l, b) => { const v = b.dataset.do, k = v.split(':')[0]; if (l[k]) l[k](v.slice(k.length + 1), b); };
  /* 等这一下的事件走完再办，不然浏览器补的 click 会点到刚换上来的东西 */
  const tap = t => { if (ed()) return Edit.tap(t); const b = t.closest('[data-do]'), m = own(t); if (!m || !m.i.do) return; if (b) run(m.i.do, b); else if (m.i.tap) m.i.do[m.i.tap](); };
  stage.addEventListener('touchend', e => e.preventDefault(), {passive: false});
  /* 没有手指的点击：语音助手、辅助功能点的，detail 是 0 */
  stage.addEventListener('click', e => { if (!e.detail) tap(e.target); });
  /* 条上的按钮也一样：按着挪开一点还算，滑出去了才不算 */
  me.taps = (e, on) => {
    let b = null; const of = t => t && t.closest('[data-do]'), go = v => { if (v && !v.disabled) setTimeout(run, 0, on, v); };
    e.addEventListener('pointerdown', x => { if (x.isPrimary) b = of(x.target); }); e.addEventListener('pointerup', x => { if (!x.isPrimary) return; const v = b; b = null; if (v === of(document.elementFromPoint(x.clientX, x.clientY))) go(v); }); e.addEventListener('pointercancel', x => { if (x.isPrimary) b = null; }); e.addEventListener('touchend', x => x.preventDefault(), {passive: false}); e.addEventListener('click', x => { if (!x.detail) go(of(x.target)); });
  };
  /* 同一个地方很快连点两下，第一下已经换了画面（开关弹层、进出编辑、挪了格子），第二下不算：它会点到刚换上来的东西。隔了多久按手指的时间算，页面正忙、轮到得晚也不差 */
  let flip = 0, twice = false; const was = {t: -1e9, x: 0, y: 0}; me.turned = () => { flip = now(); };
  addEventListener('pointerdown', e => { twice = e.timeStamp - was.t < 350 && (twice || flip > was.t) && abs(e.clientX - was.x) + abs(e.clientY - was.y) < rem * .8; if (twice) e.stopPropagation(); }, true);
  addEventListener('pointerup', e => { was.t = e.timeStamp; was.x = e.clientX; was.y = e.clientY; }, true); addEventListener('click', e => { if (twice && e.detail) e.stopPropagation(); }, true);
  me.taps($('#foot'), {to: me.to, home: () => Edit.home(), music: Mods.music, full: toggle});

  /* ---- 弹层 */
  const mask = $('#mask'), sheetOn = () => mask.classList.contains('on'); let acts = {};
  me.sheet = function (title, html, on, cls) { if (!sheetOn() || $('#sheet h2').textContent !== title) me.turned(); acts = Object.assign({close: me.close}, on); $('#sheet').className = cls || ''; $('#sheet').innerHTML = `<header><h2>${K.esc(title)}</h2><button data-do=close class=x>${K.icon('x')}</button></header><div class=body>${html}</div>`; mask.classList.add('on'); };
  me.close = () => { if (!sheetOn()) return; me.turned(); mask.classList.remove('on'); $('#sheet').innerHTML = ''; acts = {}; if (sized) sizing(900); };
  mask.addEventListener('click', e => { if (e.target === mask) return me.close(); const b = e.target.closest('[data-do]'); if (b && !b.disabled) run(acts, b); });
  window.goBack = () => { if (sheetOn()) { me.close(); return true; } if (ed()) { Edit.end(); return true; } return false; };

  /* ---- 存取。车机上一份，网页自己也留一份，开得快 */
  let st = 0, last = ''; const OWE = 'panel.owe', keep = (k, v) => { try { localStorage.setItem(k, v); } catch (e) { /* 存不下就只存车机上 */ } };
  /* OWE 记着车机还没收下这一份，收下了划掉：下次打开好知道哪一份是新的 */
  const flush = () => { clearTimeout(st); st = 0; const s = JSON.stringify(cfg); if (s === last || Q.has('scene') || Q.has('style')) return; last = s; keep(KEY, s); keep(OWE, 1); K.call({act: 'panel', do: 'set', v: cfg}).then(r => { if (!r.error && s === last) keep(OWE, ''); }); };
  me.save = () => { clearTimeout(st); st = setTimeout(flush, 800); };
  function start() {
    let v = null, owe = false; try { v = JSON.parse(localStorage.getItem(KEY) || 'null'); owe = !!v && !!localStorage.getItem(OWE); } catch (e) { v = null; } cfg = Grid.clean(v); if (Q.has('style')) cfg.style = q('style'); if (Q.has('scene')) { cfg.at = q('scene'); cfg.auto = false; } if (Q.has('style') || Q.has('scene')) cfg = Grid.clean(cfg); state.now = cfg.state; last = v ? JSON.stringify(cfg) : ''; const first = JSON.stringify(cfg), page = cfg.at;
    if (q('demo') != null) { Live.demo(true, q('demo')); if (q('at')) Live.at = +q('at'); if (q('fix')) Live.fix = JSON.parse(q('fix')); } else Live.connect(q('live'), 50);
    measure(); D = Live.frame(); Hist.tick(D); me.again(); fullIcon(); tick(); if (window.Bridge && Bridge.ready) Bridge.ready(); if (Q.has('style') || Q.has('scene')) return;
    /* 座舱刚起来时要等几秒才回话，这几秒里人可能已经换了页、动了东西。拿刚打开时的那一份比：一样就不动；车机上的旧就补存；车机上的新才换过来，人还在他挑的那一页 */
    K.call({act: 'panel', do: 'get'}).then(r => {
      const c = r && r.v ? Grid.clean(r.v) : null; if (!c || JSON.stringify(c) === first) return; if (owe) { last = ''; me.save(); return; }
      if (ed()) Edit.end(); me.close(); last = JSON.stringify(c); if (cfg.at !== page && c.scenes.some(s => s.id === cfg.at)) { c.at = cfg.at; c.last = cfg.last === cfg.at ? cfg.at : c.last; c.state = cfg.state; me.save(); } cfg = c; state.now = c.state; me.again();
    });
  }
  /* 没人看的时候大小变了（在别的页里进出整屏），打着字的时候窗口变矮了（出来的是键盘），都先记着，过后再量：多半已经变回去了，不用重画，也不用退出编辑 */
  let rs = 0, sized = false; const size = () => { const a = W, b = H, c = rem; sized = false; measure(); if (abs(a - W) + abs(b - H) > .01 || c !== rem) redo(); fullIcon(); }, typing = () => (document.activeElement || {}).tagName === 'INPUT';
  const sizing = ms => { clearTimeout(rs); rs = setTimeout(() => { if (held || typing()) sized = true; else size(); }, ms); }; addEventListener('resize', () => sizing(60));
  me.start = start;
  return me;
})();
