/* 网页画布一般由显卡画好，直接合成到屏上。有的机器合成不出来，画布那块是空的（安卓模拟器就是这样）。
   所以页面一打开先画两小块试一下；没显示出来就换成一格一格的小画布，小于 256×257 的画布由网页内核自己画，哪里都能显示，只是慢一些。 */
'use strict';
const Soft = {two: false, three: false};
/* 换替身。不用换就返回画布自己；换了就返回一个 div，画完要调 push() 把内容搬过去。solid：内容不透明，相邻两块可以叠一点，不留缝 */
Soft.view = function (c, three, solid) {
  if (!(three ? Soft.three : Soft.two)) return c; const N = 240, lap = solid ? 1 : 0, d = document.createElement('div'), mid = three ? document.createElement('canvas') : null; let t = [], w = 0, h = 0, own = false;
  d.className = c.className; d.style.cssText = c.style.cssText + ';overflow:hidden'; if (c.parentNode) c.parentNode.replaceChild(d, c);
  /* 外面定过多大就照外面的：HUD 的预览按两倍画，摆出来还是原来大 */
  function grid() {
    if (w !== c.width || h !== c.height) { w = c.width; h = c.height; d.innerHTML = ''; t = []; if (mid) { mid.width = w; mid.height = h; } else if (own || !d.style.width) { own = true; d.style.width = w + 'px'; d.style.height = h + 'px'; }
      for (let y = 0; y < h; y += N) for (let x = 0; x < w; x += N) { const q = document.createElement('canvas'), a = Math.min(N + lap, w - x), b = Math.min(N + lap, h - y); q.width = a; q.height = b; q.style.cssText = 'position:absolute;left:' + x / w * 100 + '%;top:' + y / h * 100 + '%;width:' + a / w * 100 + '%;height:' + b / h * 100 + '%'; d.appendChild(q); t.push([q.getContext('2d'), x, y, a, b]); } }
  }
  /* 每一帧都要重画的：格子少时（HUD 只有两格）直接在每一格上各画一遍，比整张取像素快一倍；格子多了反而慢 */
  if (c.width * c.height < 4e5) d.each = f => { grid(); for (const q of t) { q[0].setTransform(1, 0, 0, 1, -q[1], -q[2]); f(q[0]); } };
  d.push = function () {
    grid();
    /* 一定要取成像素再放进去：直接 drawImage，小画布里记的还是显卡上那张图，照样显示不出来 */
    const g = (mid || c).getContext('2d'); if (mid) { g.globalCompositeOperation = 'copy'; g.drawImage(c, 0, 0); } const p = g.getImageData(0, 0, w, h); for (const q of t) q[0].putImageData(p, -q[1], -q[2]);
  };
  return d;
};
/* 试一下再开始。车机里由外面看屏上真正显示的颜色，答案从 probed() 回来；电脑上不用试。?soft=2、3、23 可以指定 */
Soft.probe = function (go) {
  const s = new URLSearchParams(location.search).get('soft'); if (s != null) { Soft.two = s.indexOf('2') >= 0; Soft.three = s.indexOf('3') >= 0; return go(); } if (!window.Bridge || !Bridge.probe) return go();
  const d = document.createElement('div'), mk = (n, x) => { const c = document.createElement('canvas'); c.width = c.height = n; c.style.cssText = 'position:absolute;top:0;left:' + x + 'px'; d.appendChild(c); return c; };
  d.style.cssText = 'position:fixed;left:0;top:0;width:16px;height:8px;overflow:hidden;z-index:99'; const g = mk(300, 0).getContext('2d'), gl = mk(64, 8).getContext('webgl', {alpha: false}); document.body.appendChild(d);
  let on = true, n = 0; window.probed = (two, three, seen) => { if (!on) return; on = false; document.body.removeChild(d); Soft.two = !two; Soft.three = !three; if (Bridge.log && (!two || !three && gl)) Bridge.log('这台机器显示不了网页画布，换成兼容画法：' + (two ? '' : '平面') + (three ? '' : '三维') + ' ' + (seen || '')); go(); }; setTimeout(() => window.probed(true, true), 12000);
  (function draw() { if (!on) return; g.fillStyle = '#285a82'; g.fillRect(0, 0, 300, 300); if (gl) { gl.clearColor(130 / 255, 50 / 255, 30 / 255, 1); gl.clear(gl.COLOR_BUFFER_BIT); } if (++n === 3) Bridge.probe(); requestAnimationFrame(draw); })();
};
