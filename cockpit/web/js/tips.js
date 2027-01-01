/* 使用声明、使用引导、更新、常见问题、上报日志、致谢。中控页和手机页都用，排在 sheet.js 后面。
   写什么在 about/about.json，样子在 css/tips.css，图在 js/hints.js（用到时自己读进来）。
   Tips.init({call, state, phone, go, busy, save})
     call(msg)  找核心办事，返回 Promise，办不成就带着 {error} 拒绝
     state()    最近一次的状况。用到 version、notice、guided、up、tell、parked、outs
     phone      在手机应用里；go(页) 翻到那一页
     busy()     可以不给。返回 true 就是手上有事，先不自己弹
     save(网址, 名字)  可以不给。手机上把一张图存进相册，给了才有“保存到相册”
   Tips.tick()  每次刷新状况以后叫一次：该弹的自己弹，开着的跟着变
   Tips.open('notice' | 'guide' | 'update' | 'faq' | 'tell' | 'thanks')，手机上 Tips.open('update', 'car') 是更新车机应用，看 carUp
   Tips.rows()  设置页上的几行：[{id, title, note, hot}]，hot 是要标出来的 */
'use strict';
const Tips = (function () {
  const me = {}, esc = Sheet.esc, HERE = document.currentScript.src.replace(/js\/[^\/]*$/, ''), S = () => o.state() || {}, up = () => S()[who ? 'carUp' : 'up'] || {}, tell = () => S().tell || {};
  /* who：更新的弹窗说的是哪一个应用，'car' 是手机上看车机应用 */
  let o = {state: () => null}, X = null, who = '';
  const ICON = {down: '<svg viewBox="0 0 24 24"><path d="M12 4v11M7 11l5 5 5-5M5 20h14"/></svg>'}, TAB = {cluster: '仪表', hud: 'HUD', car: '车辆', eyes: '影像', set: '设置', debug: '调试'};
  const pic = q => HERE + 'about/' + q.img, code = q => '<img src="' + pic(q) + '" alt="" decoding=sync>', site = u => esc(u.replace(/^https?:\/\/(www\.)?/, '').replace(/\/$/, '')), mb = n => (n / 1048576).toFixed(1) + ' MB';
  const ago = ms => { const m = Math.floor(ms / 60000); return m < 1 ? '刚刚' : m < 60 ? m + ' 分钟前' : m < 1440 ? Math.floor(m / 60) + ' 小时前' : Math.floor(m / 1440) + ' 天前'; };
  const p = (s, c) => '<p class="t-p ' + (c || '') + '">' + s + '</p>';
  /* 办一件事。回答里带着新的状况就先用上，不等下一次刷新 */
  function act(m) { return o.call(m).then(r => { const s = S(); if (r && r.up) s.up = r.up; if (r && r.carUp) s.carUp = r.carUp; if (r && r.tell) s.tell = r.tell; Sheet.paint(); return r; }, e => { Sheet.say(e && e.error || '没有成功'); }); }
  const upDo = d => act(who ? {act: 'update', do: d, who} : {act: 'update', do: d});

  /* 没读到，过两秒再读 */
  const read = () => { fetch(HERE + 'about/about.json').then(r => r.json()).then(r => { X = r; Sheet.paint(); }, () => setTimeout(read, 2000)); };
  me.init = q => { o = q; if (o.phone == null) o.phone = Sheet.phone; read(); };
  /* 每个弹窗都这样开：没读完文字就先等着 */
  function sheet(q) { const h = q.html; q.size = 'tp ' + (q.size || ''); q.html = () => X ? h() : p('正在读'); return Sheet.open(q); }

  /* ------------------------------------------------------------ 自己弹 */

  /* 上一次碰屏幕是什么时候；正按着；这一页开着的时候已经弹过的 */
  let touchAt = 0, down = false; const seen = {};
  ['touchstart', 'touchend', 'touchcancel', 'mousedown', 'mouseup'].forEach(k => addEventListener(k, e => { touchAt = Date.now(); down = e.touches ? e.touches.length > 0 : k === 'mousedown'; }, {capture: true, passive: true}));
  const free = () => X && !Sheet.is() && !down && Date.now() - touchAt > 1200 && !document.hidden && !(o.busy && o.busy());

  let before = '';
  me.tick = () => {
    const s = o.state(); if (!s) return; const u = s.up || {}, halt = s.parked === false, step = u.step || '';
    /* 换好了、没弹着的时候没成，都只说一句 */
    if (u.did && seen.did !== u.did) { seen.did = u.did; Sheet.say('已更新到 ' + u.did); act({act: 'update', do: 'ok'}); }
    if (step !== before) { before = step; if (!Sheet.is('update')) { if (step === 'bad' && seen.mine) Sheet.say('更新没有成：' + u.why); if (step === 'use' && !u.total) Sheet.say('正在换上 ' + u.ver + '，应用会自己重新打开'); } }
    if (Sheet.is('update')) live();
    Sheet.paint();
    if (!free()) return;
    if (s.notice && !seen.notice) return notice(true);
    /* 开着车不打扰，停好再说 */
    if (halt) return;
    if (s.guided === false && !seen.guide) return guide(true);
    if (u.ask && seen.ask !== u.ver || u.back && seen.back !== u.back || step === 'hold' && seen.hold !== u.ver || step === 'told' && seen.told !== u.why) update(true);
  };
  const DO = {notice, guide, update, faq, tell: report, thanks};
  me.open = (id, which) => { if (DO[id]) DO[id](false, which); };

  me.rows = () => {
    const u = S().up || {}, v = S().version || u.now || '', t = tell(); let n = v, hot = false;
    if (u.back) { n = u.back + ' 更新失败，已退回'; hot = true; }
    else if (u.step === 'find') n = '正在检查';
    else if (u.step === 'get') n = '正在下载 ' + u.ver + (u.total ? '，' + Math.floor(u.done / u.total * 100) + '%' : '');
    else if (u.step === 'hold' || u.step === 'told') { n = u.ver + ' 已下载'; hot = true; }
    else if (u.step === 'use') n = '正在换上 ' + u.ver;
    else if (u.can) { n = '有新版 ' + u.ver + (u.skip ? '，已忽略' : ''); hot = !u.skip; }
    else if (u.ago >= 0) n = v + '，已是最新';
    return [{id: 'thanks', title: '致谢', note: '支持作者，进群交流'}, {id: 'update', title: '更新', note: n, hot},
      {id: 'faq', title: '常见问题', note: ''}, {id: 'tell', title: '上报日志', note: t.busy ? '正在发送' : t.id ? '上一份的编号 ' + t.id : ''}, {id: 'guide', title: '使用引导', note: ''}].map(r => { r.hot = !!r.hot; return r; });
  };

  /* ------------------------------------------------------------ 使用声明、致谢 */

  /* 一行：手机上有网址的能点开，车机上没有浏览器，只写出来 */
  function row(t, d, url, small) { const h = '<div class=x><b>' + esc(t) + '</b><small>' + esc(d) + (url && !small ? '<br>' + site(url) : '') + '</small></div>'; return o.phone && url ? '<a class=row href="' + esc(url) + '" target=_blank rel=noopener>' + h + '<i class=arr></i></a>' : '<div class=row>' + h + '</div>'; }
  const people = () => row('贡献者', X.people.join('、'), X.repo + '/graphs/contributors', true);
  const links = () => row(X.group.title, '进车友群，反馈问题或提建议', X.group.link, true) + row(X.issues.title, '在 GitHub 上提问题', X.issues.link, true) + row('作者', X.author, X.repo) + people();

  /* 是人关掉的才算看过。记的是版本，所以更新以后会再弹一次 */
  function notice(auto) {
    const one = (t, d, url) => '<div><div>' + esc(t) + '</div><p>' + esc(d) + (url ? '<br>' + site(url) : '') + '</p></div>';
    sheet({id: 'notice', title: '使用声明', size: 'wide', calm: auto ? 600 : 0,
      html: () => { const t = [X.notice, X.disclaim, X.invite].map(s => '<p class=t-told>' + esc(s) + '</p>').join(''); return o.phone ? t + links() + '<div class="row t-cap">参考和用到的项目</div>' + X.works.map(w => row(w[0], w[1], w[2])).join('')
        : '<div class=t-nt><div>' + t + '<div class=t-who>' + code(X.group) + '<div><b>' + esc(X.author) + '</b><p>扫码进群与反馈<br>' + site(X.repo) + '</p></div></div><button class="btn go" data-do=close>知道了</button></div><div class=t-works><div class=t-sub>参考和用到的项目</div>' + X.works.map(w => one(w[0], w[1], w[2])).join('') + one('贡献者', X.people.join('、')) + '</div></div>'; },
      foot: () => o.phone ? [['知道了', 'close', 'go']] : [], closed: () => { seen.notice = true; if (S().notice) o.call({act: 'noticed'}).catch(() => 0); }});
  }

  function thanks() {
    const gift = q => '<div>' + code(q) + '<div><h2>' + esc(q.title) + '</h2><p>' + esc(q.text) + '</p></div></div>', with2 = (t, d, name, k) => '<div class=row><div class=x><b>' + esc(t) + '</b><small>' + esc(d) + '</small></div><button class=btn data-do=' + k + '>' + name + '</button></div>';
    sheet({id: 'thanks', title: '致谢', size: 'wide', on: {
      notice: () => notice(), tell: () => report(), save: () => o.save(pic(X.thanks), X.thanks.title).then(m => Sheet.say(m || '已存到相册'), e => Sheet.say(e && e.error || '没有存成'))},
      html: () => { const own = with2((o.phone ? '座舱助手 ' : '座舱工坊 ') + (S().version || ''), X.free + '。' + X.disclaim, '使用声明', 'notice') + with2('测试别的车型', X.invite, '上报日志', 'tell'), works = X.works.map(w => row(w[0], w[1], w[2])).join('');
        return o.phone ? '<div class=t-gift>' + code(X.thanks) + '<h2>' + esc(X.thanks.title) + '</h2><p>' + esc(X.thanks.text) + '</p>' + (o.save ? '<button class=btn data-do=save>' + ICON.down + '保存到相册</button>' : '<p>截屏以后，在微信“扫一扫”里点“相册”选它。</p>') + '</div>' + own + links() + '<div class="row t-cap">参考和用到的项目</div>' + works
          : '<div class=t-gifts>' + [X.group, X.issues, X.thanks].map(gift).join('') + '</div>' + own + '<div class="row t-cap">参考和用到的项目</div><div class=t-pair2>' + works + row('作者', X.author, X.repo) + row('贡献者', X.people.join('、')) + '</div>'; }});
  }

  /* ------------------------------------------------------------ 图 */

  let art = null; const hints = () => art || (art = new Promise((ok, no) => { const e = document.createElement('script'); e.src = HERE + 'js/hints.js'; e.onload = () => ok(Hints); e.onerror = () => { art = null; no(); }; document.head.appendChild(e); }));

  /* ------------------------------------------------------------ 使用引导 */

  function guide(auto) {
    let at = 0, stop = null; const steps = () => X.steps[o.phone ? 'phone' : 'car'], halt = () => { if (stop) stop(); stop = null; };
    const to = i => { at = Math.max(0, Math.min(steps().length - 1, i)); Sheet.paint('guide'); }, end = () => { Sheet.close('guide'); };
    const box = sheet({id: 'guide', size: 't-full', lock: true, calm: auto ? 600 : 0,
      html: () => { const l = steps(), s = l[at], last = at === l.length - 1, b = (k, t, c) => '<button class="btn ' + (c || '') + '" data-do=' + k + '>' + t + '</button>';
        return '<div class=t-gd><div class=t-gt><div class=t-n>' + (at + 1) + ' / ' + l.length + '</div><h1>' + esc(s.t) + '</h1>' + s.p.map(x => '<p>' + esc(x) + '</p>').join('') + '</div><div class=t-gb></div></div>'
          + '<div class=t-gf>' + (last ? '' : b('end', '跳过')) + '<div class=t-dots>' + l.map((x, i) => '<button data-do=to data-v=' + i + (i === at ? ' class=on' : '') + '></button>').join('') + '</div><i class=t-sp></i>' + (at ? b('prev', '上一步') : '') + b(last ? 'start' : 'next', last ? '开始使用' : '下一步', 'go') + '</div>'; },
      on: {end, prev: () => to(at - 1), next: () => to(at + 1), to: v => to(+v), start: () => { end(); if (auto && o.go) o.go('cluster'); }},
      back: () => { if (at) to(at - 1); return true; },
      drawn: b => { halt(); const e = b.querySelector('.t-gb'), s = X && steps()[at]; if (e) hints().then(H => { if (e.isConnected) { halt(); stop = H.play(e, s.pic, o.phone); } }, () => 0); },
      closed: () => { halt(); seen.guide = true; if (S().guided === false) o.call({act: 'guided'}).catch(() => 0); }});
    /* 左右划也能翻 */
    let x = 0, y = 0; box.addEventListener('touchstart', e => { x = e.touches[0].clientX; y = e.touches[0].clientY; }, {passive: true});
    box.addEventListener('touchend', e => { const t = e.changedTouches[0], d = t.clientX - x; if (Math.abs(d) > innerWidth * .12 && Math.abs(d) > 2 * Math.abs(t.clientY - y)) to(at + (d < 0 ? 1 : -1)); }, {passive: true});
  }

  /* ------------------------------------------------------------ 常见问题 */

  let open = 0;
  function faq() {
    const box = sheet({id: 'faq', title: '常见问题', html: () => X.guide.map((g, i) => '<div class="t-qa' + (i === open ? ' on' : '') + '"><button data-do=fold data-v=' + i + '><span>' + esc(g.t) + '</span><b>' + (i === open ? '−' : '+') + '</b></button>' + (i !== open ? '' :
        '<div class=t-an><div class=t-tx>' + g.p.map(x => '<p>' + esc(x) + '</p>').join('') + '</div>' + (g.pic ? '<div class=t-pic data-pic=' + g.pic + '></div>' : '') + '<div class=t-ops>' + (g.go ? '<button class=btn data-do=go data-v=' + g.go + '>打开“' + TAB[g.go] + '”页</button>' : '') + (i ? '<button class="btn' + (g.go ? '' : ' go') + '" data-do=tell>上报日志</button>' : '') + '</div></div>') + '</div>').join(''),
      on: {tell: () => report(), go: v => { Sheet.close('faq'); if (o.go) o.go(v); },
        /* 上面那个收起来以后，点的这一个还在手指底下 */
        fold: (v, e) => { const y = e.getBoundingClientRect().top; open = open === +v ? -1 : +v; Sheet.paint('faq'); const b = box.querySelectorAll('.t-qa>button')[+v]; box.scrollTop += b.getBoundingClientRect().top - y; const q = b.parentNode.getBoundingClientRect(), r = box.getBoundingClientRect(); if (q.bottom > r.bottom) box.scrollTop += Math.min(q.bottom - r.bottom, q.top - r.top); }},
      drawn: b => { const e = b.querySelector('[data-pic]'); if (e) hints().then(H => { e.innerHTML = H.small(e.dataset.pic); }, () => 0); }});
  }

  /* ------------------------------------------------------------ 上报日志 */

  const R = {what: '', text: '', sent: false, err: ''};
  function report() {
    R.sent = false; R.err = '';
    const st = () => { const t = tell(); return t.busy ? 'busy' : R.sent && t.id ? 'done' : R.sent && (R.err || t.why) ? 'bad' : 'form'; }, mark = b => b.querySelectorAll('.t-kinds button').forEach(e => { e.className = e.dataset.v === R.what ? 'on' : ''; });
    const box = sheet({id: 'tell', title: '上报日志', size: 'wide t-tell',
      html: () => { const t = tell(), k = st();
        if (k === 'busy') return p('正在收集日志并发送。只读取，不改动车辆。') + p('关掉这一页也会继续。');
        if (k === 'done') return '<div class=t-sentno><div><h1 class=t-ver>编号 <b>' + esc(t.id) + '</b></h1>' + p('已发给作者。在群里或 GitHub 上说这个编号就行，' + (o.phone ? '截屏' : '拍张照') + '记下来。') + '</div>' + (o.phone ? '' : '<div class=t-who>' + code(X.group) + '<div><b>' + esc(X.group.title) + '</b><p>' + esc(X.group.text) + '</p></div></div>') + '</div>' + (o.phone ? row(X.group.title, '进群说编号', X.group.link, true) : '');
        if (k === 'bad') return p('发送失败：' + esc(R.err || t.why) + '。') + p('可以' + (o.phone ? '点“发给别人”' : '点“存成文件”') + '，再发到群里。');
        return p('哪方面的问题？') + '<div class=t-kinds>' + X.what.map(w => '<button data-do=what data-v="' + esc(w) + '">' + esc(w) + '</button>').join('') + '</div><textarea class=in maxlength=300 placeholder="说说当时在做什么、看到了什么"></textarea>' + p(esc(X.pack) + (t.on ? '' : '不能直接发给作者。') + (t.id ? '上一份的编号：' + esc(t.id) + '。' : ''), 't-sm'); },
      /* 打字时键盘盖住下面将近一半，车机上页面自己不知道：靠上，只留标题、打字的地方和按钮。写完等一下再变回来，免得刚点的按钮跑掉 */
      drawn: b => { mark(b); const e = b.querySelector('textarea'), edit = on => b.parentNode.parentNode.classList.toggle('t-edit', on); if (!e) return edit(false); e.value = R.text; e.oninput = () => { R.text = e.value; }; e.onfocus = () => setTimeout(() => edit(document.activeElement === e), 60); e.onblur = () => setTimeout(() => edit(document.activeElement === e), 300); },
      back: () => { const e = document.activeElement; if (e.tagName !== 'TEXTAREA') return false; e.blur(); return true; },
      foot: () => { const k = st(), file = [o.phone ? '发给别人' : '存成文件', 'save', '']; return k === 'busy' ? [] : k === 'done' ? [['知道了', 'close', 'go']] : k === 'bad' ? [['再试一次', 'send', 'go'], file] : (tell().on ? [['发给作者', 'send', 'go']] : []).concat([tell().on ? file : file.slice(0, 2).concat('go')]); },
      on: {what: v => { R.what = R.what === v ? '' : v; mark(box); }, save: () => act({act: 'tell', do: 'save', what: R.what, text: R.text}).then(r => { if (r && r.msg) Sheet.say(r.msg); }),
        send: () => { if (!R.what && !R.text.trim()) return Sheet.say('先选一类，或者写几句'); R.sent = true; R.err = ''; const s = S(); s.tell = Object.assign({}, s.tell, {busy: true, id: '', why: ''}); Sheet.paint('tell'); o.call({act: 'tell', do: 'send', what: R.what, text: R.text}).then(r => { if (r && r.tell) S().tell = r.tell; Sheet.paint('tell'); }, e => { R.err = e && e.error || '没有发出去'; S().tell = Object.assign({}, S().tell, {busy: false}); Sheet.paint('tell'); }); }}});
    box.parentNode.parentNode.classList.add('t-low');
  }

  /* ------------------------------------------------------------ 更新 */

  /* 下载多快：看最近几秒里多了多少 */
  let past = [];
  function live() {
    const u = up(), box = document.querySelector('.tp.t-up'), bar = box && box.querySelector('.t-prog i'); if (!u.total || !u.done) past = []; if (!bar) return;
    const now = Date.now(), n = past.length; if (u.total && (!n || past[n - 1][1] !== u.done)) past.push([now, u.done]); while (past.length > 2 && now - past[0][0] > 5000) past.shift();
    const a = past[0], b = past[past.length - 1], v = a && b[0] - a[0] > 700 ? (b[1] - a[1]) / (b[0] - a[0]) * 1000 : 0;
    /* 文字换了，条也是新画的：直接到位，不从头再长一遍 */
    const born = !bar.style.width; if (born) bar.style.transition = 'none'; bar.style.width = (u.total ? u.done / u.total * 100 : 0).toFixed(1) + '%'; if (born) { bar.offsetWidth; bar.style.transition = ''; }
    const e = box.querySelector('.t-num'); if (e) e.textContent = u.total ? mb(u.done) + ' / ' + mb(u.total) + (v > 0 ? '，每秒 ' + mb(v) : '') : '正在连接';
  }
  function update(auto, which) {
    who = which || '';
    const h1 = t => '<h1 class=t-ver>' + esc(t) + '</h1>', bar = '<div class=t-prog><i></i></div>', whole = u => u.step === 'get' && u.total > 0 && u.done >= u.total;
    /* 说过的记下来，状况还没刷新也不会再弹一次。开着车时关掉的“已下载”不算，停好再问 */
    const told = () => { const u = up(); if (who) return; seen.ask = u.ver; if (u.back) seen.back = u.back; if (u.step === 'told') seen.told = u.why; if (u.step === 'hold' && S().parked !== false) seen.hold = u.ver; };
    /* 现在该说哪一种 */
    const kind = u => u.step === 'find' ? 'find' : u.back ? 'back' : u.step || (u.can ? 'new' : 'none');
    sheet({id: 'update', title: who ? '更新车机应用' : '更新', size: 't-up', calm: auto ? 600 : 0,
      html: () => { const s = S(), u = up(), v = esc(u.ver), now = esc(u.now || !who && s.version || ''), k = kind(u);
        if (k === 'find') return p('正在检查');
        if (k === 'back') return h1(u.back + ' 更新失败') + p('已退回 ' + now + '，设置都在。') + (u.fault ? p('原因：' + esc(u.fault) + '。') : '');
        if (k === 'get') return whole(u) ? h1('正在核对 ' + u.ver) + bar + p('下载完了，正在检查安装包。') : h1('正在下载 ' + u.ver) + bar + p('<span class=t-num></span>') + p('关掉这一页也会继续。');
        if (k === 'use') return u.total ? h1('正在传过去') + bar + p('<span class=t-num></span>') : h1(u.ver + ' 已下载') + p('即将重启，几秒后自己打开。');
        if (k === 'hold') return h1(u.ver + ' 已下载') + p(esc(u.why) + '。') + p('更新后自动重启，设置都在。');
        if (k === 'told') return h1(u.ver + ' 已下载') + p(esc(u.why) + '。');
        if (k === 'bad') return (v ? h1(u.ver + ' 没有更新成') : '') + p(esc(u.why) + '。') + (o.phone ? '' : p('车机连不上外网时，手机连上车机，由手机下载好传过来。'));
        if (k === 'new') return h1('有新版 ' + u.ver) + p('当前 ' + now + (u.size ? '，安装包 ' + mb(u.size) : '') + '。' + (u.skip ? '已忽略此版本。' : '')) + p('更新后自动重启，设置都在' + ((s.outs || []).some(q => q.state === 'on') && (who || !o.phone) ? '，仪表和 HUD 会自己投回去。' : '。')) + (u.notes ? '<div class=t-notes>' + esc(u.notes) + '</div>' : '');
        return u.now != null ? h1(now + (u.ago >= 0 ? ' 已是最新' : '')) + p((u.ago >= 0 ? ago(u.ago) + '检查。' : '还没有检查过。') + '每次打开应用自动检查。') : h1(now) + p('这里不能检查更新。'); },
      drawn: live,
      foot: () => { const u = up(), k = kind(u);
        return k === 'back' ? [['再试一次', 'retry', 'go'], ['知道了', 'close']] : k === 'get' ? whole(u) ? [] : [['取消下载', 'cancel']] : k === 'hold' ? [['立即更新', 'go', 'go'], ['以后再说', 'later']] : k === 'told' ? [['知道了', 'close', 'go'], ['再试一次', 'get']]
          : k === 'bad' ? [['再试一次', u.can ? 'get' : 'look', 'go']] : k === 'new' ? [['更新', 'get', 'go', ICON.down]].concat(auto ? [['忽略', 'close']] : [], u.skip ? [['重新检查', 'look']] : [['忽略此版本', 'skip']]) : k === 'none' && u.now != null ? [[u.ago >= 0 ? '重新检查' : '检查更新', 'look']] : []; },
      on: {look: () => upDo('look'), get: () => { seen.mine = true; upDo('get'); }, go: () => upDo('go'), cancel: () => upDo('later'), later: () => { told(); Sheet.close('update', true); upDo('later'); },
        retry: () => { told(); upDo('ok').then(() => upDo(up().can ? 'get' : 'look')); },
        skip: () => { const v = up().ver; told(); Sheet.close('update', true); upDo('skip'); Sheet.say(v + ' 不再提醒，“设置”里还能更新'); }},
      /* 关掉就是“这次先不更新”，下次打开应用再问；说的话也算看过了。正在下载、等着换的照旧 */
      closed: () => { const u = up(), k = kind(u); told(); if (k === 'back' || k === 'told' || k === 'bad') upDo('ok'); else if (k === 'new' && u.ask) upDo('later'); }});
    if (!auto && up().now != null && kind(up()) === 'none') upDo('look');
  }
  return me;
})();
/* 页面用 window.Tips 看有没有这个文件，const 不会自己挂上去 */
window.Tips = Tips;
