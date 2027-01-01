/* 拼面板。手势和说法跟鸣野首页排卡片一样（car/assets/ui/home.js）。
   整页缩小一点，上面空出一条放按钮；每改一下都已经是能用的样子。 */
'use strict';
const Edit = (function () {
  const me = {}, $ = s => document.querySelector(s), body = document.body, on = () => body.classList.contains('ed'); let drag = null, knob = null, wait = 0, aim = 0, was = null, gap = [0, 0];
  const page = () => Panel.page(), items = () => page().s.items, mods = () => page().l, scale = () => page().e.getBoundingClientRect().width / page().e.offsetWidth || 1;
  const HAS = {cam: 1, photo: 1, apps: 1}, same = (a, b) => a.x === b.x && a.y === b.y && a.w === b.w && a.h === b.h, far = () => Math.abs(Panel.G.nx - Panel.G.x) + Math.abs(Panel.G.ny - Panel.G.y) > Math.min(innerWidth, innerHeight) / 60, mod = t => mods().filter(x => x.e.contains(t))[0];
  /* 几个里选一个 */
  const seg = (k, l, now) => `<div class=seg>${l.map(q => `<button data-do="${k}:${q[0]}"${String(now) === String(q[0]) ? ' class=on' : ''}>${q[1]}</button>`).join('')}</div>`;

  /* ---- 进来、出去 */
  function veil(m) {
    const v = document.createElement('div'); v.className = 'veil'; v.innerHTML = `<div class=grab>${K.icon('move')}<span>${Grid.KINDS[m.k][0]}</span></div>${HAS[m.k] ? `<button class="ex swp" data-do=opt>${K.icon('mode')}</button>` : ''}<button class="ex del" data-do=del>${K.icon('x')}</button>`; m.e.appendChild(v); m.v = v; bars(m);
  }
  /* 哪几条边能拖：一条边界只画一根，归左边、上面那一块。贴着屏幕边的不用 */
  function bars(m) { const l = items(), o = l[mods().indexOf(m)], L = !l.some(q => q.x + q.w === o.x && q.y < o.y + o.h && o.y < q.y + q.h), T = !l.some(q => q.y + q.h === o.y && q.x < o.x + o.w && o.x < q.x + q.w); for (const b of [].slice.call(m.v.querySelectorAll('.knob'))) b.remove(); for (const s of [o.x + o.w < Grid.COLS ? 'r' : o.x > 0 && L ? 'l' : '', o.y + o.h < Grid.ROWS ? 'b' : o.y > 0 && T ? 't' : '']) if (s) { const k = document.createElement('div'); k.className = 'knob ' + s; k.dataset.side = s; k.innerHTML = '<i></i>'; m.v.appendChild(k); } }
  me.begin = function (t) {
    if (on()) return; Panel.eyes.off(); body.classList.add('ed'); page().e.classList.add('edit'); was = JSON.stringify(items()); mods().forEach(veil); const m = t && mod(t); if (m) lift(m); else Panel.G.mode = 'dead'; title();
  };
  me.end = function () {
    if (!on()) return; cancel(); body.classList.remove('ed'); page().e.classList.remove('edit'); mods().forEach(m => { if (m.v) m.v.remove(); m.v = null; }); if (JSON.stringify(items()) !== was) Panel.save(); Panel.draw(); Panel.eyes.on();
  };
  const title = () => { $('#edname').textContent = page().s.name; };

  /* ---- 拖 */
  const spot = $('#spot');
  function lift(m) { const r = m.e.getBoundingClientRect(), k = scale(), G = Panel.G; drag = {m, i: mods().indexOf(m), from: items().map(o => Object.assign({}, o)), now: items(), x: -1, y: -1, go: false}; gap = [(G.x - r.left) / k, (G.y - r.top) / k]; G.mode = 'lift'; m.e.classList.add('up'); page().up.appendChild(spot); spot.className = 'on'; Panel.put(spot, items()[drag.i]); follow(); }
  function follow() { const m = drag.m, k = scale(), p = page().e.getBoundingClientRect(), rem = Panel.rem(), o = drag.now[drag.i], s = Panel.rect(o), x = ((Panel.G.nx - p.left) / k - gap[0]) / rem, y = ((Panel.G.ny - p.top) / k - gap[1]) / rem; m.e.style.transform = `translate3d(${(x - s.x).toFixed(3)}rem,${(y - s.y).toFixed(3)}rem,0)`; return [x, y]; }
  /* 停一小会儿别人才让开，免得一路扫过去全在动 */
  function target(x, y) { const c = Panel.cell(), o = drag.now[drag.i], gx = Math.max(0, Math.min(Grid.COLS - o.w, Math.round((x - c.PAD) / (c.U + c.GAP)))), gy = Math.max(0, Math.min(Grid.ROWS - o.h, Math.round((y - c.PAD) / (c.V + c.GAP)))); if (gx === drag.x && gy === drag.y) return; drag.x = gx; drag.y = gy; clearTimeout(aim); aim = setTimeout(() => { if (!drag) return; const l = Grid.place(drag.from, drag.i, gx, gy); if (!l) return; lay(l, drag.i); Panel.put(spot, l[drag.i]); follow(); }, 90); }
  function lay(l, skip) { const old = drag ? drag.now : items(); page().s.items = l; if (drag) drag.now = l; l.forEach((o, i) => { const m = mods()[i], a = old[i]; if (!m) return; if (!same(a, o)) { m.e.classList.toggle('glide', i !== skip); Panel.put(m.e, o); m.stale = m.stale || a.w !== o.w || a.h !== o.h; } }); }
  /* 大小变了的，里面重画 */
  function fresh() { const l = mods(); l.forEach((m, i) => { if (!m.stale) return; const n = Panel.make(items()[i], page().up); page().up.insertBefore(n.e, m.e); if (m.i.off) m.i.off(); m.e.remove(); l[i] = n; if (on()) veil(n); }); if (on()) l.forEach(bars); Panel.draw(); }

  me.down = function (e) {
    const b = e.target.closest('.knob'), m = mod(e.target); if (b && m) { Panel.G.mode = 'knob'; knob = {m, i: mods().indexOf(m), side: b.dataset.side, from: items().map(o => Object.assign({}, o)), el: b, to: null}; b.classList.add('held'); return; }
    if (m && !e.target.closest('.ex')) wait = setTimeout(() => { wait = 0; if (Panel.G.mode === 'wait') { lift(m); Panel.G.ate = performance.now() + 1e5; } }, 150);
  };
  me.move = function () {
    const G = Panel.G; if (G.mode === 'lift') { const p = follow(); if (!drag.go && !far()) return true; drag.go = true; target(p[0], p[1]); return true; }
    if (G.mode === 'wait' && wait && far()) { clearTimeout(wait); wait = 0; const m = mod(document.elementFromPoint(G.x, G.y)); if (m) { lift(m); G.ate = performance.now() + 1e5; return true; } }
    if (G.mode === 'knob') { const k = knob, c = Panel.cell(), p = page().e.getBoundingClientRect(), X = k.side === 'l' || k.side === 'r', v = ((X ? G.nx - p.left : G.ny - p.top) / scale() / Panel.rem() - c.PAD + c.GAP / 2) / ((X ? c.U : c.V) + c.GAP), to = Math.round(v); if (to !== k.to) { k.to = to; lay(Grid.pull(k.from, k.i, k.side, to), -1); } return true; }
    return false;
  };
  function cancel() { clearTimeout(wait); clearTimeout(aim); wait = 0; if (drag) { drag.m.e.classList.remove('up'); drag.m.e.style.transform = ''; spot.className = ''; $('#stage').appendChild(spot); drag = null; } if (knob) { knob.el.classList.remove('held'); knob = null; } }
  me.up = function () {
    if (!on()) return false; if (drag) { const m = drag.m; cancel(); m.e.classList.add('glide'); setTimeout(() => m.e.classList.remove('glide'), 200); setTimeout(fresh, 210); Panel.G.ate = performance.now() + 80; return true; }
    if (knob) { const m = knob.m; cancel(); setTimeout(fresh, 190); Panel.G.ate = performance.now() + 80; return true; } cancel(); return true;
  };
  me.tap = function (e) {
    const b = e.target.closest('[data-do]'), m = mod(e.target); if (!m) return me.end(); if (!b) return; const i = mods().indexOf(m); if (b.dataset.do === 'opt') return option(m, i);
    if (b.dataset.do === 'del') { const l = Grid.drop(items(), i); if (m.i.off) m.i.off(); m.e.remove(); mods().splice(i, 1); const old = items().slice(); old.splice(i, 1); page().s.items = l; l.forEach((o, n) => { const a = old[n], z = mods()[n]; if (!same(a, o)) { z.e.classList.add('glide'); Panel.put(z.e, o); z.stale = true; } }); setTimeout(fresh, 190); }
  };

  /* ---- 加一块 */
  me.add = function () {
    const g = {}; Object.keys(Grid.KINDS).forEach(k => { const q = Grid.KINDS[k]; (g[q[1]] = g[q[1]] || []).push(k); });
    Panel.sheet('加一块', Object.keys(g).map(t => `<h3>${t}</h3><div class=tray>${g[t].map(k => `<button data-do="pick:${k}">${K.icon(K.OF[k])}<span>${Grid.KINDS[k][0]}</span></button>`).join('')}</div>`).join(''), {pick(k) { Panel.close(); const l = Grid.add(items(), k); if (!l) return Panel.say('放不下了，先去掉一块'); again(l); }}, 'wide');
  };
  /* 整页换成另一种摆法 */
  function again(l) { page().s.items = l; rebuild(); }
  function rebuild() { const keep = was; cancel(); body.classList.remove('ed'); Panel.again(); me.begin(); was = keep; Panel.save(); }

  /* ---- 一块自己的选项 */
  function option(m, i) {
    const o = items()[i], p = o.p = o.p || {}, done = () => { Panel.close(); m.stale = true; fresh(); Panel.save(); };
    if (o.k === 'cam') Panel.sheet('看哪个摄像头', seg('set:see', [['front', '前'], ['rear', '后'], ['left', '左'], ['right', '右'], ['four', '四路一起']], p.see || 'front'), {set(v) { p.see = v.split(':')[1]; done(); }});
    if (o.k === 'photo') Panel.sheet('多久换一张', seg('set:every', [[10, '10 秒'], [20, '20 秒'], [60, '1 分钟'], [300, '5 分钟']], p.every || 20), {set(v) { p.every = +v.split(':')[1]; done(); }});
    if (o.k === 'apps') { const ids = (p.ids || []).slice(); Mods.apps.list().then(l => { const draw = () => Panel.sheet('放哪几个应用', `<p class=tip>按点的先后排。一个都不选，就放常用的</p><div class="tray apps">${l.map(a => `<button data-do="app:${K.esc(a.id)}"${ids.indexOf(a.id) >= 0 ? ' class=on' : ''}>${a.icon ? `<img src="${K.esc(a.icon)}" alt="">` : K.icon('apps')}<span>${K.esc(a.name)}</span></button>`).join('')}</div><div class=foot><button data-do=ok class=hi>好了</button></div>`, {app(id) { const n = ids.indexOf(id); if (n >= 0) ids.splice(n, 1); else if (ids.length < 24) ids.push(id); const y = $('#sheet .body').scrollTop; draw(); $('#sheet .body').scrollTop = y; }, ok() { p.ids = ids; done(); }}, 'wide'); draw(); }); }
  }

  /* ---- 这一页：名字、背景、什么时候自己换过来、复制、删除 */
  const WHEN = [['', '不自动'], ['charge', '充电时'], ['trail', '越野时'], ['park', '停好车']], fresh_id = () => { let i = 1; const c = Panel.get(); while (c.scenes.some(s => s.id === 'my' + i)) i++; return 'my' + i; };
  me.scene = function () {
    const c = Panel.get(), s = page().s, i = c.scenes.indexOf(s), own = Grid.built().filter(b => b.id === s.id)[0], name = () => { const e = $('#sheet input'), v = e ? e.value.trim().slice(0, 8) : ''; if (v && v !== s.name) { s.name = v; Panel.save(); title(); } };
    Panel.sheet('这一页', `<div class=line><label>名字</label><input maxlength=8 value="${K.esc(s.name)}"></div><div class=line><label>背景</label>${seg('art', Grid.ART.map(k => [k, Skins.ARTS[k]]), s.art)}</div><div class=line><label>自己换过来</label>${seg('when', WHEN, s.when)}</div><div class="foot multi"><button data-do=left${i ? '' : ' disabled'}>往前挪</button><button data-do=right${i < c.scenes.length - 1 ? '' : ' disabled'}>往后挪</button><button data-do=copy>复制一页</button>${own ? '<button data-do=back>恢复原样</button>' : ''}<button data-do=del${c.scenes.length > 1 ? '' : ' disabled'}>删除这一页</button><button data-do=ok class=hi>好了</button></div>`, {
      art(v) { name(); s.art = v; rebuild(); me.scene(); }, when(v) { name(); c.scenes.forEach(x => { if (v && x.when === v) x.when = ''; }); s.when = v; Panel.save(); me.scene(); }, left() { name(); c.scenes.splice(i, 1); c.scenes.splice(i - 1, 0, s); rebuild(); me.scene(); }, right() { name(); c.scenes.splice(i, 1); c.scenes.splice(i + 1, 0, s); rebuild(); me.scene(); },
      copy() { name(); if (c.scenes.length >= Grid.SCENES) return Panel.say(`最多 ${Grid.SCENES} 页`); const n = JSON.parse(JSON.stringify(s)); n.id = fresh_id(); n.when = ''; let k = 2; const a = s.name.replace(/\d+$/, '').slice(0, 6); while (c.scenes.some(x => x.name === a + k)) k++; n.name = a + k; c.scenes.splice(i + 1, 0, n); c.at = n.id; Panel.close(); rebuild(); }, back() { Object.assign(s, {name: own.name, art: own.art, items: own.items}); Panel.close(); rebuild(); }, ok() { name(); Panel.close(); rebuild(); },
      del(v, b) { if (!b.dataset.sure) { b.dataset.sure = 1; b.textContent = '再点一次删除'; b.classList.add('bad'); return; } c.scenes.splice(i, 1); c.at = c.scenes[Math.max(0, i - 1)].id; Panel.close(); me.end(); Panel.again(); Panel.save(); }
    });
  };

  /* ---- 点最下面那条：换场景、换风格 */
  me.home = function () {
    const c = Panel.get(), go = !Panel.moving(), map = s => `<div class=map>${s.items.map(o => `<i style="left:${o.x / 16 * 100}%;top:${o.y / 8 * 100}%;width:${o.w / 16 * 100}%;height:${o.h / 8 * 100}%"><u>${o.w * o.h > 5 ? K.icon(K.OF[o.k]) : ''}</u></i>`).join('')}</div>`, pic = s => `<button data-do="to:${s.id}"${s === page().s ? ' class=on' : ''}>${map(s)}<span>${K.esc(s.name)}</span></button>`, blank = t => `<button data-do=new class=new><div class=map>${K.icon('plus')}</div><span>${t}</span></button>`;
    Panel.sheet('面板', `<div class="scs${c.scenes.length > 5 ? ' many' : ''}">${c.scenes.map(pic).join('')}${go && c.scenes.length < Grid.SCENES ? blank('新建') : ''}</div><div class=sts>${Grid.STYLES.map(k => `<button data-do="style:${k}"${c.style === k ? ' class=on' : ''}><div class="smp st-${k}${Panel.night() ? ' dark' : ' light'}">${Skins.art(k, 'far', 900, 330)}<b>72</b></div><span>${Skins.NAMES[k]}</span></button>`).join('')}</div><div class=line>${seg('tone', [['auto', '跟着车机'], ['dark', '深色'], ['light', '浅色']], c.tone)}<button class="sw2${c.auto ? ' on' : ''}" data-do=auto><span>自动换场景<small>充电、越野、停好车时自己换过去</small></span><i></i></button><button data-do=edit class=hi${go ? '' : ' disabled'}>${go ? '编辑这一页' : '停好车再编辑'}</button></div>`, {
      to(id) { Panel.close(); Panel.show(id, 0, true); }, style(k) { c.style = k; Panel.again(); Panel.save(); me.home(); }, tone(k) { c.tone = k; Panel.again(); Panel.save(); me.home(); }, auto() { c.auto = !c.auto; Panel.save(); me.home(); }, edit() { Panel.close(); me.begin(); },
      /* 自带的删掉了，从这里加回来 */
      new() {
        const gone = Grid.built().filter(b => !c.scenes.some(s => s.id === b.id)), make = s => { if (c.scenes.some(x => x.when === s.when)) s.when = ''; c.scenes.push(s); c.at = s.id; Panel.close(); Panel.again(); Panel.save(); if (!s.items.length) { me.begin(); me.add(); } }, fresh = () => { const id = fresh_id(); make(Grid.blank(id, '我的' + id.slice(2))); };
        if (!gone.length) return fresh(); Panel.sheet('新建', `<div class=scs>${blank('空白的')}${gone.map(pic).join('')}</div>`, {new: fresh, to(id) { make(gone.filter(b => b.id === id)[0]); }}, 'home');
      }
    }, 'home');
  };
  $('#foot').onclick = () => { if (!on()) me.home(); }; $('#edbar').onclick = e => { const b = e.target.closest('[data-do]'); if (!b) return; if (b.dataset.do === 'done') me.end(); if (b.dataset.do === 'add') me.add(); if (b.dataset.do === 'scene') me.scene(); };
  return me;
})();
Panel.start();
