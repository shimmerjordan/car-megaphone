/* 一块屏的预览：底下是原厂画面（示意），中间是 out.html 真的在画，最上面是原厂盖住我们的灯和字。
   只给人看，不会动到车上的屏。中控页拿它当大图，编辑器在它上面拖组件。
   View('cluster' | 'hud', {demo 用演示数据画，soft 兼容画法}) */
'use strict';
function View(which, o) {
  o = o || {}; const hud = which === 'hud', W = hud ? 480 : 1920, H = hud ? 240 : 720, el = document.createElement('div'), box = document.createElement('div'), me = {which, W, H, k: 1, el, box, plain: false};
  el.className = 'view ' + which; box.className = 'vin'; box.style.width = W + 'px'; box.style.height = H + 'px'; el.appendChild(box);
  const layer = (z, c) => { const e = document.createElement('canvas'); e.width = W * z; e.height = H * z; e.className = c; box.appendChild(e); const v = Soft.view(e, false, c === 'low'); v.style.width = W + 'px'; v.style.height = H + 'px'; return {g: e.getContext('2d'), v, z}; };
  const low = layer(hud ? 2 : .5, 'low'), frame = document.createElement('iframe'); frame.width = W; frame.height = H; frame.src = '/web/out.html?s=' + which + '&edit=1&soft=' + (Soft.two ? 2 : '') + (Soft.three ? 3 : '') + (o.demo ? '&demo=' + o.demo : ''); box.appendChild(frame); const top = layer(hud ? 2 : .5, 'top');
  if (!hud) { const g = layer(.5, 'edge').g; g.scale(.5, .5); g.fillStyle = '#06080a'; g.beginPath(); g.rect(0, 0, W, H); Factory.EDGE.forEach((p, i) => i ? g.lineTo(p[0], p[1]) : g.moveTo(p[0], p[1])); g.closePath(); g.fill('evenodd'); }
  let set = null, held = false, asleep = false, calm = o.demo ? 0 : 250, ended = false, at = 0, was = '', road = '', wait = 0;
  const win = me.win = () => { try { return frame.contentWindow; } catch (e) { return null; } };
  /* 里面那一页还没打开时先记着，开了再给 */
  function give() { clearTimeout(wait); if (ended || !set) return; const w = win(); if (w && w.preview) { w.held = held; w.calm = calm; if (asleep) w.rest(true); w.preview(set); if (me.ready) { const f = me.ready; me.ready = null; f(w); } } else wait = setTimeout(give, 80); }
  me.set = s => { set = s; give(); };
  me.size = w => { me.k = w / W; el.style.width = w + 'px'; el.style.height = H * me.k + 'px'; box.style.transform = 'scale(' + me.k + ')'; };
  me.hold = on => { held = on; const w = win(); if (w && !asleep) w.held = on; };
  /* 整页收起来了，里面不画、不取数、不放视频。再看时画好新的才露出来，不会先闪一下旧车速 */
  me.rest = on => { asleep = on; const w = win(); if (w && w.rest) w.rest(on); };
  /* 两张之间至少隔多少毫秒。只给人看的一秒四次，编辑时照常 */
  me.calm = ms => { calm = o.demo ? ms : Math.max(250, ms); const w = win(); if (w) w.calm = calm; };
  /* 原厂那几层也是一秒四次，没变就不画 */
  me.tick = function (now, D) {
    if (held || now - at < Math.max(250, calm)) return; at = now; const w = win(), s = Factory.from(o.demo && w && w.stage ? w.stage.D : D), k = JSON.stringify(s); if (k === was) return; was = k; const draw = (l, f) => { const g = l.g; g.setTransform(1, 0, 0, 1, 0, 0); g.clearRect(0, 0, W * l.z, H * l.z); g.setTransform(l.z, 0, 0, l.z, 0, 0); g.save(); f(g); g.restore(); if (l.v.push) l.v.push(); };
    if (hud) { if (!road) { road = 'y'; draw(low, g => Factory.road(g, W, H, null, 0)); } draw(top, g => Factory.hudOver(g, s)); }
    else { draw(low, g => Factory.clusterUnder(g, s)); draw(top, g => Factory.clusterOver(g, s)); }
  };
  me.end = () => { ended = true; clearTimeout(wait); frame.src = 'about:blank'; if (el.parentNode) el.parentNode.removeChild(el); };
  return me;
}
