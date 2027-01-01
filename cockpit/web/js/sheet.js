/* 弹窗和一句话提示，中控页、手机页都用它。
   Sheet.open({id, title, html, on, foot, size, lock, closed, back, calm})
     html()  弹窗里画什么，返回一段 HTML。每次 Sheet.paint() 都会再问一遍，没变就不动，滚到哪也不变
     on      {名字: (值, 元素) => …}。HTML 里写 data-do="名字" data-v="值"，点了就叫它
     foot()  底下的按钮 [[写什么, 名字, 'go' | 'bad' | '', 图标的 SVG], …]，没有就不画
     size    'wide' 宽的，'small' 窄的；lock 为 true 时没有 ×，点外面也不关
     closed()  关掉以后叫一次
     back()  按返回键时先问它，返回 true 就不关了
     calm    刚弹出来这么多毫秒里点了不算。自己弹出来的才用：那一下多半是本来要点别的
   弹窗可以一层叠一层，最上面那个收点击 */
'use strict';
const Sheet = (function () {
  const list = [], me = {}, esc = me.esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';'), X = '<svg viewBox="0 0 24 24"><path d="M5 5l14 14M19 5L5 19"/></svg>';
  /* 1rem 是多少像素：车机横着，按宽和高里紧的那个；手机竖着 */
  me.phone = document.documentElement.className.indexOf('phone') >= 0 || innerWidth < 900 && innerHeight > innerWidth;
  /* 手机上键盘弹出来，页面只是矮了一截，字不跟着变小；键盘收起来就算写完了 */
  let was = 0, full = 0; const typing = () => { const e = document.activeElement; return !!e && (e.tagName === 'TEXTAREA' || e.tagName === 'INPUT' && e.type !== 'range'); };
  function size() { const w = innerWidth, h = innerHeight; if (w === was && typing()) { if (h < full - 60) return; document.activeElement.blur(); } full = w === was ? Math.max(full, h) : h; was = w; document.documentElement.style.fontSize = (me.phone ? Math.min(w / 7.1, 70) : Math.max(36, Math.min(w / 27.36, h / 9.6))) + 'px'; }
  if (me.phone) document.documentElement.classList.add('phone'); size(); addEventListener('resize', size);
  const top = () => list[list.length - 1];
  function draw(q) {
    const o = q.o, h = o.html ? o.html() : '', t = typeof o.title === 'function' ? o.title() : o.title || '', f = o.foot ? o.foot() : [], fk = JSON.stringify(f);
    if (q.t !== t) { q.t = t; q.el.querySelector('h2').textContent = t; }
    if (q.h !== h) { q.h = h; const y = q.body.scrollTop; q.body.innerHTML = h; q.body.scrollTop = y; q.el.classList.toggle('typing', !!q.body.querySelector('.in')); if (o.drawn) o.drawn(q.body); }
    if (q.f !== fk) { q.f = fk; q.foot.style.display = f.length ? '' : 'none'; q.foot.innerHTML = f.map(b => '<button class="btn ' + (b[2] || '') + '" data-do="' + b[1] + '">' + (b[3] || '') + esc(b[0]) + '</button>').join(''); }
  }
  me.open = function (o) {
    me.close(o.id, true); const el = document.createElement('div'); el.className = 'mask'; el.innerHTML = '<div class="sheet ' + (o.size || '') + '"><header><h2></h2>' + (o.lock ? '' : '<button class=x>' + X + '</button>') + '</header><div class=body></div><div class=foot></div></div>'; const q = {o, el, at: Date.now(), body: el.querySelector('.body'), foot: el.querySelector('.foot')};
    if (!o.title) el.querySelector('header').style.display = 'none'; list.push(q); document.body.appendChild(el);
    /* 按下和松开都在外面才算点外面：点了打字的地方，弹窗会往上挪，松手时手指底下已经是外面了。正在打字时点外面，只收起键盘 */
    el.addEventListener('mousedown', e => { q.out = e.target === el && !typing(); });
    el.addEventListener('click', e => {
      e.stopPropagation(); if (q !== top() || Date.now() - q.at < (o.calm || 0) || e.target === el && !q.out) return; if (e.target === el || e.target.closest('.x')) { if (!o.lock) shut(q); return; } const b = e.target.closest('[data-do]'); if (!b || b.disabled) return; const f = (o.on || {})[b.dataset.do]; if (f) f(b.dataset.v, b); else if (b.dataset.do === 'close') shut(q);
    }); draw(q); return q.body;
  };
  function shut(q, quiet) { const i = list.indexOf(q); if (i < 0) return; list.splice(i, 1); document.body.removeChild(q.el); if (q.o.closed && !quiet) q.o.closed(); }
  me.paint = id => list.slice().forEach(q => { if (!id || q.o.id === id) draw(q); });
  me.close = (id, quiet) => { const q = id ? list.filter(x => x.o.id === id)[0] : top(); if (q) shut(q, quiet); return !!q; };
  me.is = id => id ? list.some(q => q.o.id === id) : list.length > 0;
  /* 返回键：关掉最上面的。没有可关的返回 false */
  me.back = () => { const q = top(); if (!q) return false; if (!(q.o.back && q.o.back()) && !q.o.lock) shut(q); return true; };
  /* 问一句。keys = [[写什么, 做什么, 'go' | 'bad' | ''], …]，自动带一个“取消” */
  me.ask = (title, text, keys, no) => { const on = {}; keys.forEach((k, i) => { on['k' + i] = () => { me.close('ask', true); if (k[1]) k[1](); }; }); me.open({id: 'ask', title, size: 'small', html: () => '<p style="white-space:pre-line">' + esc(text) + '</p>', on, foot: () => (no === null ? [] : [[no || '取消', 'close', '']]).concat(keys.map((k, i) => [k[0], 'k' + i, k[2] || '']))}); };
  /* 让人写几个字 */
  me.type = (title, value, hint, done, long) => { const ok = () => { const v = body.querySelector('.in').value; me.close('type', true); done(v); }, body = me.open({id: 'type', title, size: 'small', html: () => long ? '<textarea class=in maxlength=300 placeholder="' + esc(hint) + '">' + esc(value) + '</textarea>' : '<input class=in maxlength=60 placeholder="' + esc(hint) + '" value="' + esc(value) + '">', on: {ok}, foot: () => [['取消', 'close', ''], ['好', 'ok', 'go']]}); const e = body.querySelector('.in'); e.focus(); if (!long) e.addEventListener('keydown', x => { if (x.key === 'Enter') ok(); }); };
  let sayT = 0; me.say = t => { let e = document.getElementById('say'); if (!e) { e = document.createElement('div'); e.id = 'say'; document.body.appendChild(e); } e.textContent = t; e.className = 'on'; clearTimeout(sayT); sayT = setTimeout(() => { e.className = ''; }, Math.min(6000, 1800 + t.length * 90)); };
  return me;
})();
