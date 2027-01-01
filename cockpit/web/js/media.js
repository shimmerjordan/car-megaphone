/* 图片和视频。每个组件自己轮播：放指定的一个文件，或者整份列表。
   一块屏同时只放一个视频，车机的解码器就那几路。车机上用自己的播放器（H.265 也能放），画面垫在网页底下；电脑和手机上用网页的 <video>。 */
'use strict';
function MediaDeck(which, base, opt) {
  opt = opt || {}; const me = {}, native = !opt.edit && !!(window.Bridge && typeof Bridge.video === 'function'); let slots = [], key = '', what = '', paused = false, set = {}, serial = 0, playing = null, active = 0, lit = false;
  const url = q => q.n[0] === '@' ? base + 'web/loop/' + q.n.slice(1) + '.mp4' : base + 'media/' + encodeURIComponent(q.n) + (set.ver ? '?v=' + encodeURIComponent(set.ver) : ''), log = t => { if (window.Bridge && Bridge.log) Bridge.log(t); }, tell = () => { if (opt.changed) opt.changed(); };
  if (native) {
    /* 底下真的有画面了，网页才让位：早了看到的是原厂画面 */
    window.mediaOn = function (seq) { if (seq && seq === active && !lit) { lit = true; tell(); } };
    /* 接着还是视频的，上一段的最后一帧先留着，等下一段出来；不是就收掉 */
    window.mediaEnded = function (seq, why) { if (seq !== active || !seq) return; const s = playing, was = lit; active = 0; playing = null; if (why) lit = false; if (s) { if (why) broken(s, was); else if (s.list.length > 1) next(s); } if (!playing) { lit = false; if (!why) Bridge.video(''); } tell(); };
  }
  const rest = s => { if (s.timer) clearTimeout(s.timer); s.timer = 0; };
  function quit(s) {
    if (playing !== s) return; playing = null; if (native) { lit = false; if (active) { active = 0; Bridge.video(''); } tell(); return; }
    const v = s.vid; s.vid = null; if (!v) return; v.onended = v.onerror = null; try { v.pause(); } catch (e) { /* 已经停了 */ } try { v.removeAttribute('src'); v.load(); } catch (e) { /* 同上 */ } if (v.parentNode) v.parentNode.removeChild(v);
  }
  function note(s, t) { s.host.innerHTML = ''; s.img = null; const d = document.createElement('div'), hud = which === 'hud'; d.style.cssText = 'position:absolute;left:0;right:0;top:50%;margin-top:-1em;text-align:center;color:rgba(255,255,255,.8);font:' + (hud ? 12 : 22) + 'px ' + F.sys; d.textContent = t; s.host.appendChild(d); }
  /* 放不了：写一句，过一会儿放下一个。原来放得好好的，多半是解码器被车机自己拿去用了，过二十秒再试 */
  function broken(s, was) { const many = s.list.length > 1; rest(s); quit(s); if (s.own) s.host.innerHTML = ''; else note(s, opt.edit ? '视频，投上以后播放' : '这个视频放不了'); if ((many || was) && !paused) s.timer = setTimeout(() => many ? next(s) : show(s), many ? 3000 : 20000); }
  function image(s, q) {
    const u = url(q); if (s.img && s.img.dataset.u === u) return; const i = document.createElement('img'), was = s.img; i.dataset.u = u; i.alt = ''; i.decoding = 'async'; i.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;object-fit:' + s.fit + ';opacity:0;transition:opacity .4s'; if (!was) s.host.innerHTML = '';
    i.onload = () => { i.style.opacity = '1'; if (was) setTimeout(() => { if (was.parentNode) was.parentNode.removeChild(was); }, 420); }; i.onerror = () => { if (s.img === i) note(s, '图片打不开'); }; i.src = u; s.img = i; s.host.appendChild(i);
  }
  function video(s, q, loop) {
    if (playing && playing !== s) return; quit(s); s.host.innerHTML = ''; s.img = null; playing = s; if (paused) return;
    if (native) { active = ++serial; s.now = [q.n, loop]; tellPlace(s, q.n, loop); tell(); return; }
    const v = document.createElement('video'); v.muted = v.defaultMuted = v.autoplay = v.playsInline = true; v.setAttribute('playsinline', ''); v.setAttribute('muted', ''); v.loop = loop; v.preload = 'auto'; v.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;object-fit:' + s.fit + ';background:#000';
    v.onplaying = tell; v.onended = () => { if (s.vid === v && !loop) next(s); }; v.onerror = () => { if (s.vid === v) { log('视频放不了 ' + (v.error && v.error.code)); broken(s); } }; v.src = url(q); s.vid = v; s.host.appendChild(v); play(s);
  }
  function play(s) { const v = s.vid; try { const p = v.play(); if (p && p.catch) p.catch(e => { if (s.vid === v && !paused && e.name !== 'AbortError') broken(s); }); } catch (e) { broken(s); } }
  function show(s) {
    rest(s); const l = s.list; if (!l.length) { quit(s); note(s, opt.edit ? '图片、视频' : '还没有传图片视频'); return; } if (s.idx >= l.length) s.idx = 0; let q = l[s.idx];
    if (q.k === 'v' && playing && playing !== s) { let j = -1; for (let i = 1; i < l.length && j < 0; i++) if (l[(s.idx + i) % l.length].k !== 'v') j = (s.idx + i) % l.length; if (j < 0) { note(s, '一块屏同时只放一个视频'); return; } s.idx = j; q = l[j]; }
    if (q.k === 'v') video(s, q, l.length === 1); else { quit(s); image(s, q); } if (l.length > 1 && !paused) s.timer = setTimeout(() => next(s), q.k === 'v' ? 6e5 : (set.sec || 8) * 1000);
  }
  function next(s) { if (paused || s.list.length < 2) return; s.idx = (s.idx + 1) % s.list.length; show(s); }
  me.stop = function () { slots.forEach(s => { rest(s); quit(s); s.host.innerHTML = ''; }); slots = []; key = what = ''; };
  /* flat 是能不能单独一层，不跟着网页一起重画，省一大截显卡：要不透明、不淡边，铺满整屏或者四周有网页盖着，底下也没有摄像头 */
  const WW = which === 'hud' ? 480 : 1920, HH = which === 'hud' ? 240 : 720;
  const tellPlace = (s, name, loop) => {
    const r = opt.place ? opt.place(s) : [s.x, s.y, s.w, s.h], a = s.solid ? 100 : (s.a == null ? 100 : s.a) * (set.dim || 1), f = s.solid ? 0 : s.f || 0, all = r[0] <= 0 && r[1] <= 0 && r[0] + r[2] >= WW && r[1] + r[3] >= HH;
    Bridge.video(JSON.stringify({name, seq: active, loop, contain: s.fit === 'contain', x: r[0], y: r[1], w: r[2], h: r[3], opacity: a, feather: f, sides: s.fs || '', z: s.z || 0, solid: !!s.solid, flat: !set.old && !s.over && a >= 100 && !f && (all || !!s.solid)}));
  };
  /* list 是 [{host 放在哪个元素里, x, y, w, h, a, f, fs, z, solid 周围是不透明的网页, over 底下有摄像头, own 自带的循环片叫什么, p {file 指定文件, fit}}] */
  me.sync = function (list, media, o) {
    me.pause(!!o.paused); const k = JSON.stringify([list.map(s => [s.x, s.y, s.w, s.h, s.a, s.f, s.fs, s.z, s.solid, s.over, s.own, s.p]), media, o.sec, o.ver, o.dim, o.at, o.old]); const stay = list.length === slots.length && list.every((s, i) => slots[i].host === s.host); if (k === key && stay) return;
    /* 只是挪了位置、改了透明度：接着放，不从头来 */
    const w = JSON.stringify([list.map(s => [s.solid, s.own, s.p]), media, o.sec, o.ver]); if (w === what && stay) { key = k; set.dim = o.dim || 1; set.old = o.old; list.forEach((s, i) => { for (const n of ['x', 'y', 'w', 'h', 'a', 'f', 'fs', 'z', 'over']) slots[i][n] = s[n]; }); if (native && playing && active) tellPlace(playing, playing.now[0], playing.now[1]); return; }
    const old = slots; me.stop(); key = k; what = w; set = {sec: Math.max(3, Math.min(60, +o.sec || 8)), ver: o.ver || '', dim: o.dim || 1, old: o.old};
    slots = list.map((s, i) => { const p = s.p || {}, one = media.filter(q => q.n === p.file), l = s.own ? [{n: s.own, k: 'v'}] : one.length ? one : media; return Object.assign({}, s, {fit: p.fit === 'contain' ? 'contain' : 'cover', list: l, idx: old[i] && old[i].list.length === l.length ? old[i].idx : l.length ? i % l.length : 0, timer: 0, img: null, vid: null}); }); slots.forEach(show);
  };
  /* 车机上正在放、已经有画面的是第几个，没有就是 −1。wait 是叫它放了、画面还没出来 */
  me.live = () => native && playing && active && lit ? slots.indexOf(playing) : -1; me.wait = () => native && !!playing && !!active && !lit;
  /* 垫在最底下的那个，有画面了没有 */
  me.shown = () => { const v = slots[0] && slots[0].vid; return native ? me.live() === 0 : !!v && v.readyState > 1 && !v.paused; };
  me.pause = function (on) {
    if (on === paused) return; paused = on; slots.forEach(s => { rest(s); if (on) { if (native) quit(s); else if (s.vid) try { s.vid.pause(); } catch (e) { /* 已经停了 */ } return; } if (s.vid) { play(s); if (s.list.length > 1) s.timer = setTimeout(() => next(s), 6e5); } else show(s); });
  };
  return me;
}
