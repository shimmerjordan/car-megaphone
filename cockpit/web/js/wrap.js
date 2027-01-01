/* 车衣：把车主的一张图片摆到车身的五个面上，拼成一张展开图，车漆照着它上色。图里透明的地方还是车身颜色。 */
'use strict';
/* 展开图上各面占的位置，gl.js 里的 wrapAt 按同样的数取：左侧、右侧、朝上的、车头、车尾 */
const WRAP = {side: .28, top: .56, end: .84};
/* 图案仅在换车衣时生成一次，沿用上传图片的贴法、缩放和位置。 */
function wrapPattern(id) {
  const cv = document.createElement('canvas'), w = cv.width = 1024, h = cv.height = 512, g = cv.getContext('2d');
  function fill(color) { g.fillStyle = color; g.fillRect(0, 0, w, h); }
  if (id === 'rally') {
    fill('#172136');
    g.transform(1, 0, -.65, 1, 0, 0);
    ['#edf0db', '#ffbd48', '#f38032', '#d93928'].forEach((c, i) => {
      g.fillStyle = c; g.fillRect(425 + 99 * i, 0, 90, h);
      g.fillRect(847 + 16 * i, 0, 7, h);
    });
  } else if (id === 'ridge') {
    fill('#102f35');
    for (let n = -6; n < 40; n++) {
      g.beginPath();
      for (let x = 0; x <= w; x += 4) {
        const y = n * 16 + 40 * Math.sin(x * .011 + n * .07) + 26 * Math.cos(x * .018 - n * .1) + 11 * Math.cos(x * .037 + n * .14);
        if (x) g.lineTo(x, y); else g.moveTo(x, y);
      }
      g.lineWidth = n % 6 ? 2 : 5; g.strokeStyle = n % 6 ? '#36716a' : '#e0bd74'; g.stroke();
    }
  } else if (id === 'dune') {
    fill('#cabb97');
    let seed = 400;
    const rand = () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647; };
    for (let b = 0; b < 95; b++) {
      const x = Math.floor(rand() * 48) - 4, y = Math.floor(rand() * 24) - 2;
      g.fillStyle = ['#685a47', '#887f62', '#b4a17b', '#e8d6b5', '#474a42'][b % 5];
      for (let j = 0; j < 4; j++) g.fillRect((x + Math.floor(rand() * 5)) * 24, (y + j) * 24, 24 * (1 + Math.floor(rand() * 6)), 24);
    }
  } else {
    const grad = g.createLinearGradient(0, 0, w, h);
    ['#12182e', '#41328c', '#079b9d', '#a1e3c0', '#205478', '#171b33'].forEach((c, i) => grad.addColorStop(i / 5, c));
    fill(grad);
    for (let n = 0; n < 32; n++) {
      g.beginPath(); g.moveTo(0, 200 + 9 * n);
      g.bezierCurveTo(410, -130 + n * 16, 520, 680 - n * 8, w, n * 10);
      g.lineWidth = 3; g.strokeStyle = 'rgba(217,255,255,.21)'; g.stroke();
    }
  }
  return cv;
}
function Wrap(car, base) {
  const cv = document.createElement('canvas'); let key = '', src = '', pic = null, set = null, meta = null, timer = 0, last = -1e9;
  const num = (v, d, a, b) => typeof v === 'number' ? Math.max(a, Math.min(b, v)) : d;
  /* 每个面一套坐标：原点在这个面的正中，单位米，x 往右、y 往下，都按站在那一面看车时算。所以字在哪一面都是正的 */
  function sheet(S) {
    const B = car.extent(), P = car.meta.pivot || {}, L = B.z1 - B.z0, W = B.x * 2, H = B.y1 - B.y0, g = cv.getContext('2d'), kx = S / L, ky = WRAP.side * S / H, kt = (WRAP.end - WRAP.top) * S / W, ke = S / 2 / W, kh = (1 - WRAP.end) * S / H; cv.width = cv.height = S;
    const hood = P.hood ? P.hood[2] : B.z0 + L * .25, d0 = P.doorFL ? P.doorFL[2] : B.z0 + L * .31, d1 = P.doorRL ? P.doorRL[2] + (P.doorRL[2] - d0) * .95 : B.z0 + L * .73, y = B.y0 + H * .43, mid = (B.z0 + B.z1) / 2;
    const how = set.wrapHow || 'full', size = num(set.wrapSize, 1, .2, 4), sx = num(set.wrapX, 0, -1, 1), sy = num(set.wrapY, 0, -1, 1), iw = pic.width, ih = pic.height;
    const face = (x0, y0, w, h, m, draw) => { g.save(); g.setTransform(1, 0, 0, 1, 0, 0); g.beginPath(); g.rect(x0 * S, y0 * S, w * S, h * S); g.clip(); g.setTransform(m[0], m[1], m[2], m[3], m[4], m[5]); draw(); g.restore(); };
    const sides = (z, q, f) => { face(0, 0, 1, WRAP.side, [kx, 0, 0, ky, (z - B.z0) * kx, (B.y1 - q) * ky], () => f(1)); face(0, WRAP.side, 1, WRAP.side, [kx, 0, 0, ky, (B.z1 - z) * kx, WRAP.side * S + (B.y1 - q) * ky], () => { if (set.wrapFlip) g.scale(-1, 1); f(set.wrapFlip ? 1 : -1); }); };
    /* 机盖照站在车头前看，车顶照站在车后看 */
    const above = (z0, z1, z, front, f) => { const s = front ? -1 : 1; face((z0 - B.z0) / L, WRAP.top, (z1 - z0) / L, WRAP.end - WRAP.top, [0, s * kt, s * kx, 0, (z - B.z0) * kx, WRAP.top * S + B.x * kt], f); };
    const ends = f => { face(0, WRAP.end, .5, 1 - WRAP.end, [ke, 0, 0, kh, S / 4, WRAP.end * S + (B.y1 - y) * kh], f); face(.5, WRAP.end, .5, 1 - WRAP.end, [ke, 0, 0, kh, S * .75, WRAP.end * S + (B.y1 - y) * kh], f); };
    /* 铺满 w×h 米（full）或整张放进去，再按车主调的大小、位置挪 */
    const lay = (w, h, full, dx, dy) => { const k = (full ? Math.max(w / iw, h / ih) : Math.min(w / iw, h / ih)) * size; g.drawImage(pic, -iw * k / 2 + dx * w / 2, -ih * k / 2 + dy * h / 2, iw * k, ih * k); };
    g.imageSmoothingEnabled = true; g.imageSmoothingQuality = 'high';
    if (how === 'tile') {
      /* 先缩成一小块再铺，直接铺大图会有麻点 */
      const w = 1.3 * size, h = w * ih / iw, t = document.createElement('canvas'), tw = t.width = Math.max(8, Math.min(1024, Math.round(w * kx))), th = t.height = Math.max(8, Math.min(1024, Math.round(h * kx))), q = t.getContext('2d'); q.imageSmoothingQuality = 'high'; q.drawImage(pic, 0, 0, tw, th);
      const fill = () => { g.scale(w / tw, h / th); g.translate(-tw / 2, -th / 2); g.fillStyle = g.createPattern(t, 'repeat'); g.fillRect(-9 * tw / w, -9 * th / h, 18 * tw / w, 18 * th / h); }; sides(mid, y, fill); above(B.z0, B.z1, mid, false, fill); ends(fill);
    } else if (how === 'door') sides((d0 + d1) / 2, B.y0 + H * .36, s => lay(d1 - d0, H * .36, false, sx * 1.4 * s, sy * 1.6));
    else if (how === 'hood') above(B.z0, hood + .2, (B.z0 + hood) / 2 + .06, true, () => lay(W * .72, (hood - B.z0) * .8, false, sx, sy));
    else {
      sides(mid, y, s => lay(L, H * .8, true, sx * s, sy));
      above(B.z0, hood + .2, (B.z0 + hood) / 2, true, () => lay(W * .9, hood - B.z0, true, 0, 0)); above(hood + .2, B.z1, (hood + B.z1) / 2 + .2, false, () => lay(W * .85, (B.z1 - hood) * .8, true, 0, 0)); ends(() => lay(W, H * .8, true, 0, 0));
    }
    car.wrap(cv, B); cv.width = cv.height = 16;
  }
  /* 拖滑块时先拼小的，停下来再拼清楚的 */
  function put() { const now = performance.now(), quick = now - last < 500; last = now; clearTimeout(timer); sheet(quick ? 1024 : 2048); if (quick) timer = setTimeout(() => { if (pic && car.ready) sheet(2048); }, 400); }
  /* 每一帧、每次改设置都能叫，没变就什么都不做 */
  return function (s) {
    if (!car.ready || !s) return;
    const skin = s.wrapSkin || '';
    const k = skin || s.wrap ? [skin, s.wrap, s.wrapHow, s.wrapSize, s.wrapX, s.wrapY, s.wrapFlip].join() : ''; if (k === key && (!k || meta === car.meta)) return; key = k; meta = car.meta; set = s;
    if (!k) { clearTimeout(timer); car.wrap(null); pic = null; src = ''; return; }
    const u = skin ? 'skin:' + skin : base + 'wrap?v=' + encodeURIComponent(s.wrap); if (u === src) { if (pic) put(); return; }
    src = u;
    if (skin) { pic = wrapPattern(skin); put(); return; }
    pic = null; const i = new Image(); i.onload = () => { if (src === u) { pic = i; put(); } }; i.onerror = () => { if (src === u) { car.wrap(null); if (window.Bridge && Bridge.log) Bridge.log('车衣的图片打不开'); setTimeout(() => { if (src === u && !pic) src = key = ''; }, 3000); } }; i.src = u;
  };
}
