/* 拼面板。手势和说法跟鸣野首页排卡片一样（car/assets/ui/home.js） */
'use strict';
const Edit = (function () {
  const {G, save, close, sheet} = Panel, me = {}, $ = s => document.querySelector(s), body = document.body, on = () => body.classList.contains('ed'); let drag = null, knob = null, wait = 0, aim = 0, was = null, gap = [0, 0];
  const page = () => Panel.page(), items = () => page().s.items, mods = () => page().l, copy = () => items().map(o => Object.assign({}, o)), scale = () => page().e.getBoundingClientRect().width / page().e.offsetWidth || 1;
  const same = (a, b) => a.x === b.x && a.y === b.y && a.w === b.w && a.h === b.h, far = () => Math.abs(G.nx - G.x) + Math.abs(G.ny - G.y) > Math.min(innerWidth, innerHeight) / 60, mod = t => mods().filter(x => x.e.contains(t))[0];
  /* 几个里选一个 */
  const seg = (k, l, now) => `<div class=seg>${l.map(q => `<button data-do="${k}:${q[0]}"${String(now) === String(q[0]) ? ' class=on' : ''}>${q[1]}</button>`).join('')}</div>`;

  function veil(m) {
    const v = document.createElement('div'); v.className = 'veil'; v.innerHTML = `<div class=grab>${K.icon('move')}<span>${Grid.KINDS[m.k][0]}</span></div><button class="ex del" data-do=del>${K.icon('x')}</button>`; m.e.appendChild(v); m.v = v; bars(m);
  }
  /* 哪几条边能拖：一条边界只画一根，归左边、上面那一块。贴着屏幕边的不用 */
  function bars(m) { const l = items(), o = l[mods().indexOf(m)], L = !l.some(q => q.x + q.w === o.x && q.y < o.y + o.h && o.y < q.y + q.h), T = !l.some(q => q.y + q.h === o.y && q.x < o.x + o.w && o.x < q.x + q.w); for (const b of [].slice.call(m.v.querySelectorAll('.knob'))) b.remove(); for (const s of [o.x + o.w < Grid.COLS ? 'r' : o.x > 0 && L ? 'l' : '', o.y + o.h < Grid.ROWS ? 'b' : o.y > 0 && T ? 't' : '']) if (s) { const k = document.createElement('div'); k.className = 'knob ' + s; k.dataset.side = s; k.innerHTML = '<i></i>'; m.v.appendChild(k); } }
  me.begin = function (t) {
    if (on() || Panel.moving()) return; Panel.turned(); Panel.hand(page().s.id); Panel.eyes.off(); body.classList.add('ed'); page().e.classList.add('edit'); was = JSON.stringify(items()); mods().forEach(veil); const m = t && mod(t); if (m) lift(m, true); else G.mode = 'dead'; title();
  };
  me.end = function () {
    if (!on()) return; cancel(); Panel.halt(); Panel.turned(); body.classList.remove('ed'); page().e.classList.remove('edit'); mods().forEach(m => { if (m.v) m.v.remove(); m.v = null; }); if (owed || mods().some(m => m.stale)) fresh(); if (JSON.stringify(items()) !== was) save(); Panel.draw(); Panel.eyes.on();
  };
  const title = () => { $('#edname').textContent = page().s.name; };

  /* ---- 拖 */
  const spot = $('#spot');
  /* 刚进来的那一下长按是 first：松手不算点了它 */
  function lift(m, first) { const r = m.e.getBoundingClientRect(), k = scale(); drag = {m, i: mods().indexOf(m), from: copy(), now: items(), x: -1, y: -1, go: false, first}; gap = [(G.x - r.left) / k, (G.y - r.top) / k]; G.mode = 'lift'; m.e.classList.remove('glide'); m.e.classList.add('up'); page().up.appendChild(spot); spot.className = 'on'; Panel.put(spot, items()[drag.i]); follow(); }
  function follow() { const m = drag.m, k = scale(), p = page().e.getBoundingClientRect(), rem = Panel.rem(), o = drag.now[drag.i], s = Panel.rect(o), x = ((G.nx - p.left) / k - gap[0]) / rem, y = ((G.ny - p.top) / k - gap[1]) / rem; m.e.style.transform = `translate3d(${(x - s.x).toFixed(3)}rem,${(y - s.y).toFixed(3)}rem,0)`; return [x, y]; }
  /* 停一小会儿别人才让开，免得一路扫过去全在动 */
  function target(x, y) { const c = Panel.cell(), o = drag.now[drag.i], gx = Math.max(0, Math.min(Grid.COLS - o.w, Math.round((x - c.PAD) / (c.U + c.GAP)))), gy = Math.max(0, Math.min(Grid.ROWS - o.h, Math.round((y - c.PAD) / (c.V + c.GAP)))); if (gx === drag.x && gy === drag.y) return; drag.x = gx; drag.y = gy; clearTimeout(aim); aim = setTimeout(() => { if (!drag) return; const l = Grid.place(drag.from, drag.i, gx, gy); if (!l) return; lay(l, drag.i); Panel.put(spot, l[drag.i]); follow(); }, 90); }
  function lay(l, skip) { const old = drag ? drag.now : items(); page().s.items = l; if (drag) drag.now = l; l.forEach((o, i) => { const m = mods()[i], a = old[i]; if (!m) return; if (!same(a, o)) { m.e.classList.toggle('glide', i !== skip); Panel.put(m.e, o); m.stale = m.stale || a.w !== o.w || a.h !== o.h; } }); }
  /* 大小变了的，里面重画。手指又按下来了就先不动，它按着的正是要换掉的；抬起来再说 */
  let due = 0, owed = false; const soon = ms => { owed = true; clearTimeout(due); due = setTimeout(() => { if (G.id == null) fresh(); }, ms); };
  function fresh() { clearTimeout(due); owed = false; const l = mods(); l.forEach((m, i) => { if (!m.stale) return; const n = Panel.make(items()[i], page().up); page().up.insertBefore(n.e, m.e); if (m.i.off) m.i.off(); m.e.remove(); l[i] = n; if (on()) veil(n); }); if (on()) l.forEach(bars); Panel.tally(page()); Panel.draw(); }
  /* 换成另一份排法。前面几块还是原来那几块，挪了的滑过去，大小、种类变了的重画；多出来的是新加的。手指正拖着的到此为止：它记的还是换之前的几块 */
  function become(l) {
    if (drag || knob) { cancel(); Panel.halt(); } const old = items(), n = mods(); page().s.items = l; l.forEach((o, i) => { const m = n[i], a = old[i]; if (!m) { n[i] = Panel.make(o, page().up); if (on()) veil(n[i]); return; } m.stale = m.stale || a.k !== o.k || a.w !== o.w || a.h !== o.h; if (!same(a, o)) { m.e.classList.add('glide'); Panel.put(m.e, o); } }); Panel.tally(page()); Panel.turned(); soon(l.every((o, i) => !old[i] || same(old[i], o)) ? 0 : 200); save();
  }
  function remove(i) { const old = items().slice(), l = Grid.drop(old, i), m = mods()[i]; if (m.i.off) m.i.off(); m.e.remove(); mods().splice(i, 1); old.splice(i, 1); page().s.items = old; become(l); }

  me.down = function (e) {
    const b = e.target.closest('.knob'), m = mod(e.target); if (b && m) { G.mode = 'knob'; knob = {m, i: mods().indexOf(m), side: b.dataset.side, from: copy(), el: b, to: null}; b.classList.add('held'); return; }
    if (m && !e.target.closest('.ex')) wait = setTimeout(() => { wait = 0; if (G.mode === 'wait') lift(m); }, 150);
  };
  me.move = function () {
    if (G.mode === 'lift') { const p = follow(); if (!drag.go && !far()) return true; drag.go = true; target(p[0], p[1]); return true; }
    if (G.mode === 'wait' && wait && far()) { clearTimeout(wait); wait = 0; const m = mod(document.elementFromPoint(G.x, G.y)); if (m) { lift(m); return true; } }
    if (G.mode === 'knob') { const k = knob, c = Panel.cell(), p = page().e.getBoundingClientRect(), X = k.side === 'l' || k.side === 'r', v = ((X ? G.nx - p.left : G.ny - p.top) / scale() / Panel.rem() - c.PAD + c.GAP / 2) / ((X ? c.U : c.V) + c.GAP), to = Math.round(v); if (to !== k.to) { k.to = to; lay(Grid.pull(k.from, k.i, k.side, to), -1); } return true; }
    return false;
  };
  function cancel() { clearTimeout(wait); clearTimeout(aim); wait = 0; if (drag) { drag.m.e.classList.remove('up'); drag.m.e.style.transform = ''; spot.className = ''; $('#stage').appendChild(spot); drag = null; } if (knob) { knob.el.classList.remove('held'); knob = null; } }
  me.up = function () {
    const m = drag && drag.m, k = knob, tap = m && !drag.go && !drag.first; cancel(); if (tap) setTimeout(card, 0, m); if (m) { m.e.classList.add('glide'); setTimeout(() => m.e.classList.remove('glide'), 200); } if (m || k || owed) soon(210); return m || k;
  };
  me.tap = function (t) {
    const m = mod(t); if (!m) return me.end(); if (t.closest('[data-do]')) remove(mods().indexOf(m)); else card(m);
  };

  /* ---- 加一块，换一块，整页换个摆法 */
  const kinds = (l, now, ok) => `<div class=tray>${l.map(k => `<button data-do="pick:${k}"${k === now ? ' class=on' : ''}${ok && !ok(k) ? ' disabled' : ''}>${K.icon(K.OF[k])}<span>${Grid.KINDS[k][0]}</span></button>`).join('')}</div>`, all = Object.keys(Grid.KINDS);
  me.add = function () {
    const g = {}; all.forEach(k => { const q = Grid.KINDS[k]; (g[q[1]] = g[q[1]] || []).push(k); });
    sheet('加一块', Object.keys(g).map(t => `<h3>${t}</h3>${kinds(g[t])}`).join(''), {pick(k) { close(); const l = Grid.add(items(), k); if (l) become(l); else Panel.say('放不下了，先去掉一块'); }}, 'wide');
  };
  /* 这一块自己的选项 */
  const OPT = {
    cam: p => `<h3>看哪个</h3>${seg('see', [['front', '前'], ['rear', '后'], ['left', '左'], ['right', '右'], ['four', '四路一起']], p.see || 'front')}`, photo: p => `<h3>多久换一张</h3>${seg('every', [[10, '10 秒'], [20, '20 秒'], [60, '1 分钟'], [300, '5 分钟']], p.every || 20)}`,
    apps: () => '<h3>放哪几个</h3><div class=seg><button data-do=list>挑应用</button></div>'
  };
  function card(m) {
    const i = mods().indexOf(m), o = items()[i]; if (!o) return; const p = o.p = o.p || {}, done = () => { close(); mods()[i].stale = true; fresh(); save(); }; let small = false;
    const list = kinds(all, o.k, k => { const yes = k === o.k || !!Grid.swap(items(), i, k); small = small || !yes; return yes; });
    sheet(Grid.KINDS[o.k][0], `${OPT[o.k] ? OPT[o.k](p) : ''}<h3>换成${small ? '（灰的放不下，先把这一块拉大）' : ''}</h3>${list}<div class=foot><button data-do=del>去掉这一块</button></div>`, {
      pick(k) { close(); if (k !== o.k) become(Grid.swap(items(), i, k)); }, del() { close(); remove(i); }, see(v) { p.see = v; done(); }, every(v) { p.every = +v; done(); }, list() { choose(p, done); }
    }, 'wide');
  }
  const map = s => `<div class=map>${s.items.map(o => `<i style="left:${o.x / 16 * 100}%;top:${o.y / 8 * 100}%;width:${o.w / 16 * 100}%;height:${o.h / 8 * 100}%"><u>${o.w * o.h > 5 ? K.icon(K.OF[o.k]) : ''}</u></i>`).join('')}</div>`;
  me.ways = function () {
    if (!items().length) return Panel.say('先加几块'); const l = [items()].concat(Grid.ways(items(), 11)); if (l.length < 2) return Panel.say('块太多，排不出别的样子了');
    sheet('换个摆法', `<div class="scs ways">${l.map((q, i) => `<button data-do="way:${i}"${i ? '' : ' class=on'}>${map({items: q})}</button>`).join('')}</div>`, {way(i) { close(); if (+i) become(l[i]); }}, 'home');
  };
  /* 名字、背景、前后换了：全部重画 */
  function rebuild() { const keep = was; cancel(); body.classList.remove('ed'); Panel.again(); me.begin(); was = keep; save(); }

  function choose(p, done) {
    const ids = (p.ids || []).slice(); Mods.apps.list().then(l => { const draw = () => sheet('放哪几个应用', `<p class=tip>按点的先后排。一个都不选，就放常用的</p><div class="tray apps">${l.map(a => `<button data-do="app:${K.esc(a.id)}"${ids.indexOf(a.id) >= 0 ? ' class=on' : ''}>${a.icon ? `<img src="${K.esc(a.icon)}" alt="">` : K.icon('apps')}<span>${K.esc(a.name)}</span></button>`).join('')}</div><div class=foot><button data-do=ok class=hi>好了</button></div>`, {app(id) { const n = ids.indexOf(id); if (n >= 0) ids.splice(n, 1); else if (ids.length < 24) ids.push(id); const y = $('#sheet .body').scrollTop; draw(); $('#sheet .body').scrollTop = y; }, ok() { p.ids = ids; done(); }}, 'wide'); draw(); });
  }

  /* ---- 这一页 */
  const WHEN = [['', '不自动'], ['charge', '充电时'], ['trail', '越野时'], ['park', '停好车']], fresh_id = () => { let i = 1; const c = Panel.get(); while (c.scenes.some(s => s.id === 'my' + i)) i++; return 'my' + i; };
  me.scene = function () {
    const c = Panel.get(), s = page().s, i = c.scenes.indexOf(s), own = shelf().filter(b => b.id === s.id)[0], name = () => { const e = $('#sheet input'), v = e ? e.value.trim().slice(0, 8) : ''; if (v && v !== s.name) { s.name = v; save(); title(); } };
    sheet('这一页', `<div class=line><label>名字</label><input maxlength=8 value="${K.esc(s.name)}"></div><div class=line><label>背景</label>${seg('art', Grid.ART.map(k => [k, Skins.ARTS[k]]), s.art)}</div><div class=line><label>自己换过来</label>${seg('when', WHEN, s.when)}</div><div class="foot multi"><button data-do=left${i ? '' : ' disabled'}>往前挪</button><button data-do=right${i < c.scenes.length - 1 ? '' : ' disabled'}>往后挪</button><button data-do=copy>复制一页</button>${own ? '<button data-do=back>恢复原样</button>' : ''}<button data-do=del${c.scenes.length > 1 ? '' : ' disabled'}>删除这一页</button><button data-do=ok class=hi>好了</button></div>`, {
      art(v) { name(); s.art = v; rebuild(); me.scene(); }, when(v) { name(); c.scenes.forEach(x => { if (v && x.when === v) x.when = ''; }); s.when = v; save(); me.scene(); }, left() { name(); c.scenes.splice(i, 1); c.scenes.splice(i - 1, 0, s); rebuild(); me.scene(); }, right() { name(); c.scenes.splice(i, 1); c.scenes.splice(i + 1, 0, s); rebuild(); me.scene(); },
      copy() { name(); if (c.scenes.length >= Grid.SCENES) return Panel.say(`最多 ${Grid.SCENES} 页`); const n = JSON.parse(JSON.stringify(s)); n.id = fresh_id(); n.when = ''; let k = 2; const a = s.name.replace(/\d+$/, '').slice(0, 6); while (c.scenes.some(x => x.name === a + k)) k++; n.name = a + k; c.scenes.splice(i + 1, 0, n); c.at = n.id; close(); rebuild(); }, back() { Object.assign(s, {name: own.name, art: own.art, items: own.items}); close(); rebuild(); }, ok() { name(); close(); rebuild(); },
      del(v, b) { if (!b.dataset.sure) { b.dataset.sure = 1; b.textContent = '再点一次删除'; b.classList.add('bad'); Panel.turned(); return; } c.scenes.splice(i, 1); c.at = c.scenes[Math.max(0, i - 1)].id; close(); me.end(); Panel.again(); save(); }
    });
  };

  /* ---- 点「调整」：换页、换风格 */
  const shelf = () => Grid.built().concat(Grid.ready()), /* 弹层是停着的时候开的，点的时候车可能已经在走 */ parked = f => (...a) => { if (!Panel.moving()) return f(...a); close(); Panel.say('停好车再编辑'); };
  me.home = function () {
    const c = Panel.get(), go = !Panel.moving(), pic = s => `<button data-do="to:${s.id}"${s === page().s ? ' class=on' : ''}>${map(s)}<span>${K.esc(s.name)}</span></button>`, blank = t => `<button data-do=new class=new><div class=map>${K.icon('plus')}</div><span>${t}</span></button>`;
    sheet('面板', `<div class="scs${c.scenes.length > 5 ? ' many' : ''}">${c.scenes.map(pic).join('')}${go && c.scenes.length < Grid.SCENES ? blank('新建') : ''}</div><div class=sts>${Grid.STYLES.map(k => `<button data-do="style:${k}"${c.style === k ? ' class=on' : ''}><div class="smp st-${k}${Panel.night() ? ' dark' : ' light'}">${Skins.art(k, 'far', 900, 330)}<b>72</b></div><span>${Skins.NAMES[k]}</span></button>`).join('')}</div><div class=line>${seg('tone', [['auto', '跟着车机'], ['dark', '深色'], ['light', '浅色']], c.tone)}<button class="sw2${c.auto ? ' on' : ''}" data-do=auto><span>自动换场景<small>充电、越野、停好车时自己换过去</small></span><i></i></button><button data-do=edit class=hi${go ? '' : ' disabled'}>${go ? '编辑这一页' : '停好车再编辑'}</button></div>`, {
      to(id) { close(); Panel.to(id); }, style(k) { c.style = k; Panel.again(); save(); me.home(); }, tone(k) { c.tone = k; Panel.again(); save(); me.home(); }, auto() { c.auto = !c.auto; save(); me.home(); }, edit: parked(() => { close(); me.begin(); }),
      /* 空白的，按用处现成的，还有删掉了的自带的 */
      new: parked(() => {
        const gone = shelf().filter(b => !c.scenes.some(s => s.id === b.id)), make = s => { if (c.scenes.some(x => x.when === s.when)) s.when = ''; c.scenes.push(s); Panel.hand(s.id); close(); Panel.again(); if (!s.items.length) { me.begin(); me.add(); } }, blankOne = () => { const id = fresh_id(); make(Grid.blank(id, '我的' + id.slice(2))); };
        sheet('新建', `<div class=scs>${blank('空白的')}${gone.map(pic).join('')}</div>`, {new: parked(blankOne), to: parked(id => make(gone.filter(b => b.id === id)[0]))}, 'home');
      })
    }, 'home');
  };
  Panel.taps($('#edbar'), {done: me.end, add: me.add, way: me.ways, scene: me.scene});
  return me;
})();
Panel.start();
