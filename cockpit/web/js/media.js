/* 图片和视频。每个组件自己轮播：放指定的一个文件，或者整份列表。
   一块屏同时只放一个视频，车机的解码器就那几路。车机上用系统播放器（H.265 也能放），电脑和手机上用网页的 <video>。 */
'use strict';
function MediaDeck(which, base, opt) {
  opt = opt || {}; const me = {}, native = !opt.edit && !!(window.Bridge && typeof Bridge.video === 'function'); let slots = [], key = '', what = '', paused = false, set = {}, serial = 0, playing = null, active = 0;
  const url = q => base + 'media/' + encodeURIComponent(q.n) + (set.ver ? '?v=' + encodeURIComponent(set.ver) : ''), log = t => { if (window.Bridge && Bridge.log) Bridge.log(t); }, tell = () => { if (opt.changed) opt.changed(); };
  if (native) window.mediaEnded = function (seq, why) { if (seq !== active || !seq) return; const s = playing; active = 0; playing = null; tell(); if (!s) return; if (why) broken(s); else if (s.list.length > 1) next(s); };
  const rest = s => { if (s.timer) clearTimeout(s.timer); s.timer = 0; };
  function quit(s) {
    if (playing !== s) return; playing = null; if (native) { if (active) { active = 0; Bridge.video(''); } tell(); return; }
    const v = s.vid; s.vid = null; if (!v) return; v.onended = v.onerror = null; try { v.pause(); } catch (e) { /* 已经停了 */ } try { v.removeAttribute('src'); v.load(); } catch (e) { /* 同上 */ } if (v.parentNode) v.parentNode.removeChild(v);
  }
  function note(s, t) { s.host.innerHTML = ''; s.img = null; const d = document.createElement('div'), hud = which === 'hud'; d.style.cssText = 'position:absolute;left:0;right:0;top:50%;margin-top:-1em;text-align:center;color:rgba(255,255,255,.8);font:' + (hud ? 12 : 22) + 'px ' + F.sys; d.textContent = t; s.host.appendChild(d); }
  /* 放不了：写一句，过一会儿放下一个 */
  function broken(s) { rest(s); quit(s); note(s, opt.edit ? '视频，投上以后播放' : '这个视频放不了'); if (s.list.length > 1 && !paused) s.timer = setTimeout(() => next(s), 3000); }
  function image(s, q) {
    const u = url(q); if (s.img && s.img.dataset.u === u) return; const i = document.createElement('img'), was = s.img; i.dataset.u = u; i.alt = ''; i.decoding = 'async'; i.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;object-fit:' + s.fit + ';opacity:0;transition:opacity .4s'; if (!was) s.host.innerHTML = '';
    i.onload = () => { i.style.opacity = '1'; if (was) setTimeout(() => { if (was.parentNode) was.parentNode.removeChild(was); }, 420); }; i.onerror = () => { if (s.img === i) note(s, '图片打不开'); }; i.src = u; s.img = i; s.host.appendChild(i);
  }
  function video(s, q, loop) {
    if (playing && playing !== s) return; quit(s); s.host.innerHTML = ''; s.img = null; playing = s; if (paused) return;
    if (native) { active = ++serial; s.now = [q.n, loop]; tellPlace(s, q.n, loop); tell(); return; }
    const v = document.createElement('video'); v.muted = v.defaultMuted = v.autoplay = v.playsInline = true; v.setAttribute('playsinline', ''); v.setAttribute('muted', ''); v.loop = loop; v.preload = 'auto'; v.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;object-fit:' + s.fit + ';background:#000';
    v.onended = () => { if (s.vid === v && !loop) next(s); }; v.onerror = () => { if (s.vid === v) { log('视频放不了 ' + (v.error && v.error.code)); broken(s); } }; v.src = url(q); s.vid = v; s.host.appendChild(v); play(s);
  }
  function play(s) { const v = s.vid; try { const p = v.play(); if (p && p.catch) p.catch(e => { if (s.vid === v && !paused && e.name !== 'AbortError') broken(s); }); } catch (e) { broken(s); } }
  function show(s) {
    rest(s); const l = s.list; if (!l.length) { quit(s); note(s, opt.edit ? '图片、视频' : '还没有传图片视频'); return; } if (s.idx >= l.length) s.idx = 0; let q = l[s.idx];
    if (q.k === 'v' && playing && playing !== s) { let j = -1; for (let i = 1; i < l.length && j < 0; i++) if (l[(s.idx + i) % l.length].k !== 'v') j = (s.idx + i) % l.length; if (j < 0) { note(s, '一块屏同时只放一个视频'); return; } s.idx = j; q = l[j]; }
    if (q.k === 'v') video(s, q, l.length === 1); else { quit(s); image(s, q); } if (l.length > 1 && !paused) s.timer = setTimeout(() => next(s), q.k === 'v' ? 6e5 : (set.sec || 8) * 1000);
  }
  function next(s) { if (paused || s.list.length < 2) return; s.idx = (s.idx + 1) % s.list.length; show(s); }
  me.stop = function () { slots.forEach(s => { rest(s); quit(s); s.host.innerHTML = ''; }); slots = []; key = what = ''; };
  const tellPlace = (s, name, loop) => { const r = opt.place ? opt.place(s) : [s.x, s.y, s.w, s.h]; Bridge.video(JSON.stringify({name, seq: active, loop, contain: s.fit === 'contain', x: r[0], y: r[1], w: r[2], h: r[3], opacity: s.solid ? 100 : (s.a == null ? 100 : s.a) * (set.dim || 1), feather: s.solid ? 0 : s.f || 0, sides: s.fs || '', z: s.z || 0})); };
  /* list 是 [{host 放在哪个元素里, x, y, w, h, a, f, fs, z, solid 底下是不透明的网页, p {file 指定文件, fit}}] */
  me.sync = function (list, media, o) {
    me.pause(!!o.paused); const k = JSON.stringify([list.map(s => [s.x, s.y, s.w, s.h, s.a, s.f, s.fs, s.z, s.solid, s.p]), media, o.sec, o.ver, o.dim, o.at]); const stay = list.length === slots.length && list.every((s, i) => slots[i].host === s.host); if (k === key && stay) return;
    /* 只是挪了位置、改了透明度：接着放，不从头来 */
    const w = JSON.stringify([list.map(s => [s.solid, s.p]), media, o.sec, o.ver]); if (w === what && stay) { key = k; set.dim = o.dim || 1; list.forEach((s, i) => { for (const n of ['x', 'y', 'w', 'h', 'a', 'f', 'fs', 'z']) slots[i][n] = s[n]; }); if (native && playing && active) tellPlace(playing, playing.now[0], playing.now[1]); return; }
    const old = slots; me.stop(); key = k; what = w; set = {sec: Math.max(3, Math.min(60, +o.sec || 8)), ver: o.ver || '', dim: o.dim || 1};
    slots = list.map((s, i) => { const p = s.p || {}, one = media.filter(q => q.n === p.file), l = one.length ? one : media; return Object.assign({}, s, {fit: p.fit === 'contain' ? 'contain' : 'cover', list: l, idx: old[i] && old[i].list.length === l.length ? old[i].idx : l.length ? i % l.length : 0, timer: 0, img: null, vid: null}); }); slots.forEach(show);
  };
  /* 现在用系统播放器放着的是第几个，没有就是 −1 */
  me.live = () => native && playing && active ? slots.indexOf(playing) : -1;
  me.pause = function (on) {
    if (on === paused) return; paused = on; slots.forEach(s => { rest(s); if (on) { if (native) quit(s); else if (s.vid) try { s.vid.pause(); } catch (e) { /* 已经停了 */ } return; } if (s.vid) { play(s); if (s.list.length > 1) s.timer = setTimeout(() => next(s), 6e5); } else show(s); });
  };
  return me;
}
