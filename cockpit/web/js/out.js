/* 仪表或 HUD 那一页：?s=cluster|hud。edit=1 是中控上的预览，设置由外面那一页给。
   调试用的参数：demo=场景，at=固定时刻，theme=主题，cluster、hud=模板，layout=整份排法，meter=动力表显示什么，motion=1 背景动起来，fix={信号} */
'use strict';
Soft.probe(function () {
  const Q = new URLSearchParams(location.search), q = (k, d) => Q.get(k) == null ? d : Q.get(k), s = q('s', 'cluster'), edit = q('edit') === '1', still = !!(q('shot') || q('at')), el = document.getElementById('s'), st = window.stage = Stage(el, s, {gl: q('shot') ? {preserveDrawingBuffer: true} : null, now: still, quiet: !!q('shot'), edit});
  if (q('demo') != null) { Live.demo(true, q('demo')); if (q('at')) { Live.at = +q('at'); Live.step = .1; } if (q('fix')) Live.fix = JSON.parse(q('fix')); } else Live.connect(q('live'), s === 'hud' ? 100 : 50);
  let own = null; if (edit) window.preview = set => { own = set; Live.meter = set.meter || 'auto'; st.config(set); };
  else if (q('theme') || q('cluster') || q('hud') || q('layout')) { const l = q('layout') ? JSON.parse(q('layout')) : null; own = {theme: q('theme', 'offroad'), cluster: l && s === 'cluster' ? 'own' : q('cluster', ''), clusterLayout: l, hud: l && s === 'hud' ? 'own' : q('hud', q('theme', 'clean')), hudLayout: l, clusterNav: q('nav', 'turn'), car: q('car', 'tank400'), paint: q('paint', null), wrap: q('wrap', ''), wrapSkin: q('skin', ''), wrapHow: q('how', 'full'), wrapSize: +q('size', 1), wrapX: +q('wx', 0), wrapY: +q('wy', 0), wrapFlip: q('flip') === '1', photoSkin: q('photoSkin', 'dial'), motion: q('motion') === '1', mediaList: q('media') ? q('media').split(',').map(n => ({n, k: /\.(mp4|webm|mkv|mov)$/i.test(n) ? 'v' : 'i'})) : []}; st.config(own); }
  if (q('meter')) Live.meter = q('meter'); if (q('view')) st.force = q('view');
  /* 编辑器里的小图：把一个组件画进外面给的画布。数据定在一个转向、车道、红绿灯都有的时刻 */
  let fixed = null; const sample = () => { const a = Live.at, b = Live.step, on = Live.demoOn, sc = Live.scene; Live.demo(true, 'drive'); Live.at = 26; Live.step = .1; for (let i = 0; i < 12; i++) Live.frame(); fixed = Object.assign(JSON.parse(JSON.stringify(Live.D)), {pw: Object.assign({}, Live.D.pw), light: {c: 'green', s: 12, dir: 1, wait: 0}}); Live.at = a; Live.step = b; Live.demo(on, sc); Live.frame(); };
  if (edit) window.tile = (c, it, skin, col) => { if (!fixed) sample(); const g = c.getContext('2d'), k = Math.min(c.width / it.w, c.height / it.h); g.setTransform(1, 0, 0, 1, 0, 0); g.clearRect(0, 0, c.width, c.height); g.setTransform(k, 0, 0, k, (c.width - it.w * k) / 2, (c.height - it.h * k) / 2); try { Parts.draw(g, it, fixed, skin, col, st); } catch (e) { /* 画不出来就空着 */ } };
  if (edit) window.moving = () => st.moving();
  /* 停着没事时一秒看十次，不看的预览一秒四次。数据要一直取，断了两秒外面会当这一页停了，先把屏擦掉 */
  let late = 0, soon = 0; const next = () => { clearTimeout(late); cancelAnimationFrame(soon); const ms = window.held ? 250 : edit ? window.calm || 0 : st.idle && !still ? 100 : 0; if (ms > 20) late = setTimeout(tick, ms); else soon = requestAnimationFrame(tick); };
  /* 这块屏灭了、又亮了，车机那边来说一声。灭着的时候什么都不做：不取数、不画，视频和摄像头也收掉。
     整页也藏起来：屏一亮，系统先把最后那张原样摆出来，旧车速不能露面，等画好了新的再显 */
  let dark = false; window.rest = on => { on = !!on; if (on === !!window.held) return; window.held = on; if (on) { dark = true; el.style.visibility = 'hidden'; } st.rest(); if (!on) tick(); };
  /* 测画面快慢的时候，仪表放正在测的那个主题，也不自己降帧 */
  let was = null, test = null; const mine = () => { const a = Live.set, b = s === 'cluster' && a.bench; st.test = !!b; if (b && was !== a) { test = Object.assign({}, a, {theme: b, cluster: ''}); st.slow = false; } was = a; return b ? test : a; };
  /* 画到一半出错，这一张就不算，good 一直是假的，外面会当这一页停了 */
  let on = 0, good = true; function tick() { next(); if (window.held || !st.due()) return; Live.frame(good); good = false; if (Live.set && !own) st.config(mine()); if (own || Live.set) { st.frame(); if (dark) { dark = false; el.style.visibility = ''; } } good = true; if (!own && !Live.set) return; if (!on) { on = 1; if (!edit && window.Bridge && Bridge.ready) Bridge.ready(); } } requestAnimationFrame(tick);
  const film = () => { const t = window.Bridge && Bridge.film ? Bridge.film() : ''; return t ? JSON.parse(t) : undefined; };
  if (!edit) setInterval(() => { const f = film(); st.film(f); if (window.Bridge && Bridge.stat) Bridge.stat(JSON.stringify(Object.assign(st.stat(), {film: f, view: st.view, theme: s === 'hud' ? Live.set && Live.set.hud : st.id, board: st.board.items.length, tris: st.car ? st.car.tris : 0, soft: (Soft.two ? 2 : 0) + (Soft.three ? 3 : 0), wall: st.wallError, err: st.glError || '', need: st.need().join(' ')}))); }, 2000);
});
