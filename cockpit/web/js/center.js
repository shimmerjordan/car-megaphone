/* 中控页，也是手机“画面”页。左边是仪表、HUD 的样子或者三维车，右边是一页一页的设置。
   每一页是 PAGE[编号] 里的一个函数，返回一段 HTML，内容没变就不动页面。点了什么看 data-do，对应 DO 里的同名函数。 */
'use strict';
const $ = s => document.querySelector(s), D = Live.D, esc = Sheet.esc, say = Sheet.say, ask = Sheet.ask, PHONE = Sheet.phone; window.liveData = Live; window.say = say;
let S = null, PICKS = null, waits = {}, askN = 0, tab = (location.search.match(/[?&]tab=(cluster|hud|car|eyes|set|debug)\b/) || [])[1] || 'cluster', deep = '', busy = 0; const sub = {cluster: 'theme', hud: 'tpl'};

/* 找核心办事。车机和手机里走 Bridge，仿真器里走本机 HTTP */
window.got = (n, r) => { const w = waits[n]; delete waits[n]; if (w) r && r.error ? w[1](r) : w[0](r); };
const call = o => new Promise((ok, no) => { if (window.Bridge && Bridge.ask) { waits[++askN] = [ok, no]; Bridge.ask(askN, JSON.stringify(o)); } else fetch('/call', {method: 'POST', body: JSON.stringify(o)}).then(r => r.json()).then(r => r && r.error ? no(r) : ok(r)).catch(() => no({error: '应用没有在运行'})); });
const run = (o, t) => call(o).then(r => { if (t || r && r.msg) say(t || r.msg); poll(); return r; }, e => { say(e.error); poll(); return null; });
/* 刚改的还没生效时，那边推来的是旧值，先不听它的 */
let fresh = 0; const web = set => { S.set = Object.assign({}, S.set, set); draw(); fresh++; return run({act: 'web', set}).then(r => { setTimeout(() => fresh--, 400); return r; }); };

/* ---------------------------------------------------------------- 页面上的零件 */
const X = '<svg viewBox="0 0 24 24"><path d="M5 5l14 14M19 5L5 19"/></svg>', btn = (t, d, v, c, off) => '<button class="btn ' + (c || '') + '" data-do=' + d + (v ? ' data-v="' + esc(v) + '"' : '') + (off ? ' disabled' : '') + '>' + t + '</button>';
const row = (t, note, right, tap) => '<div class="row' + (tap ? ' tap" data-do=' + tap : '"') + '><div class=x><b>' + esc(t) + '</b>' + (note ? '<small>' + esc(note) + '</small>' : '') + '</div>' + (right || '') + (tap ? '<i class=arr></i>' : '') + '</div>', sw = (k, on) => '<div class="sw' + (on ? ' on' : '') + '" data-do=sw data-v=' + k + '></div>';
const seg = (k, v, l) => '<div class=seg>' + l.map(q => '<button data-do=set data-k=' + k + ' data-v="' + q[0] + '"' + ('' + q[0] === '' + v ? ' class=on' : '') + '>' + q[1] + '</button>').join('') + '</div>', line = (t, x) => '<div class=line><label>' + t + '</label>' + x + '</div>', subs = l => '<div class="seg top">' + l.map(q => '<button data-do=sub data-v=' + q[0] + (sub[tab] === q[0] ? ' class=on' : '') + '>' + q[1] + '</button>').join('') + '</div>';
const pct = v => Math.round(v * 100) + '%', off = (a, b) => v => (v > 0 ? b + ' ' : v < 0 ? a + ' ' : '') + Math.abs(v), hood = () => S.set.wrapHow === 'hood', FMT = {wallDim: v => v > 0 ? pct(v) : '不压', hudX: off('左', '右'), hudY: off('上', '下'), hudZoom: pct, hudDim: pct, hudBoxX: v => off('左', '右')(v - Factory.BOX.hudBoxX[0]), hudBoxY: v => off('上', '下')(v - Factory.BOX.hudBoxY[0]), hudBoxW: v => v, hudBoxH: v => v, wrapSize: pct, wrapX: v => off(hood() ? '左' : '前', hood() ? '右' : '后')(Math.round(v * 100)), wrapY: v => off(hood() ? '后' : '上', hood() ? '前' : '下')(Math.round(v * 100))};
const rng = (k, t, a, b, s, v) => '<div class=sld><label>' + t + '</label><input type=range data-r=' + k + ' min=' + a + ' max=' + b + ' step=' + s + ' value=' + v + '><output>' + FMT[k](v) + '</output></div>', source = n => (S && S.sources || []).filter(q => q.name === n)[0];
const back = t => '<div class=back data-do=up>' + t + '</div>', names = k => (PICKS && PICKS[k] || []).map(q => [q.id, q.name]), out = id => S && S.outs.filter(o => o.id === id)[0] || {state: 'off', pick: -1, name: id === 'hud' ? 'HUD' : '仪表'}, away = () => PHONE && !(S && S.link && S.link.on);

/* ---------------------------------------------------------------- 左边 */
/* 主题的颜色也用在按钮上 */
const TINT = {titan: '#7fe9ff', rouge: '#ff5a72', rider: '#25d8ff', coast: '#ff9ec7', suit: '#7fd4ff', grim: '#e0b050', kart: '#ffc928', block: '#8fd14f', photo: '#7cd4ff', offroad: '#ff9a2e', cat: '#ff9fb6', race: '#ff5a48', jade: '#53c096'};
const TABS = [['cluster', '仪表'], ['hud', 'HUD'], ['car', '车辆'], ['eyes', '影像'], ['set', '设置'], ['debug', '调试']], big = {}, rig = Rig($('#rig')), scr = () => tab === 'cluster' || tab === 'hud' ? tab : '';
rig.name = () => S ? carName(S.set.car) : '';
/* 盖着一整页文字时，后面的车和大图先停，省下来的给弹窗。测画面快慢时也停，只让仪表跑 */
const still = () => S && S.bench && S.bench.on || ['notice', 'guide', 'faq', 'tell', 'thanks', 'update'].some(Sheet.is); let stood = false;
/* 真的那块屏正投着，预览一秒画 12 次，把力气留给它；要用兼容画法的机器很慢，一秒一次 */
function stage() {
  if (S) Factory.use(S.set, Editor.on); const w = scr(); $('#see').style.display = w ? '' : 'none'; rig.show(!w && (!PHONE || tab === 'car') && !Editor.on); $('#left').style.display = PHONE && !w && tab !== 'car' ? 'none' : '';
  for (const k in big) { const on = k === w && !Editor.on && !still(); big[k].el.style.display = k === w ? '' : 'none'; big[k].hold(!on || document.hidden); big[k].calm(Soft.three ? 900 : !PHONE && out(k).state === 'on' ? 78 : 0); }
  if (w && S && !big[w]) { big[w] = View(w); $('#eyes').appendChild(big[w].el); } if (w && S) { big[w].set(S.set); fit(); }
}
function fit() { const w = scr(); if (!w || !big[w]) return; const r = parseFloat(document.documentElement.style.fontSize), L = $('#left'), v = big[w], a = PHONE ? L.clientWidth - .4 * r : L.clientWidth - 1.1 * r, b = PHONE ? 3.4 * r : L.clientHeight - 3.1 * r, z = Math.floor(Math.min(a, b * v.W / v.H)); if (v.k !== z / v.W) v.size(z); const n = PHONE ? '' : Math.max(z, 9 * r) + 'px'; $('#see>header').style.width = $('#act').style.width = n; }
/* 现在用的是哪一份画面，叫什么 */
const board = w => Templates.now(w, S.set), bgOf = w => { const b = board(w); return b ? b.bg : w === 'hud' ? 'none' : 'theme'; }, themed = () => bgOf('cluster') === 'theme' || bgOf('cluster') === 'scene';
function title(w) {
  const s = S.set, th = names('theme').filter(q => q[0] === s.theme).map(q => q[1])[0] || '', b = s[w], own = b === 'own' && s[w + 'Layout'], from = own && own.base && Templates.get(w, own.base), t = own ? own.name || '自己拼的' : (Templates.get(w, b) || {}).name; if (w === 'cluster' && !b) return [th, '整套主题'];
  return [t || '', from ? '从“' + from.name + '”改来' : w === 'cluster' && themed() ? '底下是' + th : ''];
}
function actBar() {
  const w = scr(); if (!w) return; const o = out(w), n = o.name, p = $('#see header p'), nm = title(w), ed = btn('编辑', 'edit', w); let st = '', c = '', b = '';
  if (away()) { st = '演示数据'; b = ed; }
  else if (o.state === 'on') { st = '正在显示'; c = 'on'; b = ed + btn('收回', 'stop', w); }
  else if (o.state === 'trial') { st = '画面正常吗？' + Math.max(0, o.left) + ' 秒后自动收回'; c = 'ask'; b = btn('不正常', 'stop', w) + btn('正常，保留', 'confirm', w, 'go'); }
  else if (o.state === 'locked') { st = '已锁住：' + o.lock; c = 'no'; b = ed + btn('解锁', 'unlock', w, 'go'); }
  else { st = o.pick < 0 ? '没有找到这块屏' : S.held ? '车机刚才重启了两次，这次没有自己投' : '现在是原厂画面'; b = ed + btn('投到' + n, 'project', w, 'go', o.pick < 0); }
  $('#see h1').textContent = n; if (p.textContent !== st) p.textContent = st; p.className = c; const h = '<div class=x><b>' + esc(nm[0]) + '</b><small>' + esc(nm[1]) + '</small></div>' + b; if (actBar.h !== h) $('#act').innerHTML = actBar.h = h;
}

/* ---------------------------------------------------------------- 仪表、HUD */
const card = (d, id, name, src, on, more) => '<div class="card' + (on ? ' on' : '') + '" data-do=' + d + ' data-v="' + esc(id) + '"><div class=im>' + (src ? '<img src="' + src + '" alt="">' : more || '') + '</div><div class=n><b>' + esc(name) + '</b>' + (src ? more || '' : '') + '</div></div>', thumb = n => '/web/art/thumb/' + n + '.webp';
/* 模板的小图。HUD 有两种排法，看原厂现在显示什么 */
const tplPic = (w, id) => thumb(w === 'hud' ? 'hud-' + id + (S.set.hudMid ? '-mid' : '') : 'set-' + id);
/* 自己拼的没有现成的小图，用真的组件画一张。预览还没打开时先空着，开了会再画 */
const minis = {}; function mini(w, l) {
  const k = w + JSON.stringify([l.items, l.skin, l.c, l.bg]); if (minis[k]) return minis[k]; const v = big[w], W = w === 'hud' ? 480 : 1920, H = w === 'hud' ? 240 : 720, win = v && v.win(); if (!win || !win.tile) return '';
  const c = document.createElement('canvas'), g = c.getContext('2d'), z = 400 / W; c.width = 400; c.height = H * z; g.fillStyle = P2.lg(g, 0, 0, 0, c.height, ['#141b22', '#0a0e12']); g.fillRect(0, 0, 400, c.height);
  for (const q of l.items) { if (q.hide) continue; const t = document.createElement('canvas'), d = Parts.all[q.k]; if (!d) continue; t.width = Math.max(2, q.w * z * 2); t.height = Math.max(2, q.h * z * 2); if (d.live) { const e = t.getContext('2d'); e.fillStyle = '#1f2b36'; e.fillRect(0, 0, t.width, t.height); P2.icon(e, {map: 'road', media: 'note', cam: 'door', car3d: 'wheel'}[q.k], t.width / 2, t.height / 2, Math.min(t.width, t.height) * .4, '#7f95a8'); } else win.tile(t, q, l.skin, l.c); g.globalAlpha = (q.a == null ? 100 : q.a) / 100; g.drawImage(t, q.x * z, q.y * z, q.w * z, q.h * z); } g.globalAlpha = 1;
  const n = Object.keys(minis); if (n.length > 60) delete minis[n[0]]; try { return minis[k] = c.toDataURL('image/webp', .8); } catch (e) { return ''; }
}
const cutB = (d, id) => '<button class=cut data-do=' + d + ' data-v="' + esc(id) + '">' + X + '</button>', saved = w => (S.layouts || []).filter(q => q.screen === w);
function templates(w) {
  const s = S.set, id = s[w], own = s[w + 'Layout'], mine = saved(w), same = q => id === 'own' && own && own.name === q.name && JSON.stringify(own.items) === JSON.stringify(q.layout.items), kept = mine.some(same);
  return '<div class="grid ' + (w === 'hud' ? 'hud' : '') + '">' + (w === 'cluster' ? card('tpl', '', '不用模板', thumb(s.theme), !id) : '') + Templates.list(w).map(t => card('tpl', t.id, t.name, tplPic(w, t.id), id === t.id)).join('') + '</div>'
    + (own && !kept || mine.length ? '<div class=cap>我的</div><div class="grid ' + (w === 'hud' ? 'hud' : '') + '">' + (own && !kept ? card('tpl', 'own', own.name || '自己拼的', mini(w, own), id === 'own', '<span class=none></span>') : '') + mine.map(q => card('mine', q.id, q.name, mini(w, q.layout) || thumb('blank'), same(q), cutB('mineDrop', q.id))).join('') + '</div>' : '')
    + (id === 'own' && own && Templates.get(w, own.base) ? '<div class=box>' + row('恢复模板', '改动不要了，换回“' + Templates.get(w, own.base).name + '”', btn('恢复', 'reset', w)) + '</div>' : '');
}
const demoBox = s => '<div class=box><h3>演示数据</h3>' + seg('demo', s.demo, (away() ? [] : [['', '关']]).concat([['drive', '行驶'], ['trail', '越野'], ['park', '停车']])) + '<p>' + (away() ? '没连车机时，画面上放的都是演示数据' : '离开应用或者开动以后自己关') + '</p></div>';
/* 手机上：连的是哪台车，车机应用要不要更新 */
function linkBox() {
  const L = S.link || {}, u = S.carUp || {}, st = u.step || '', n = st === 'get' ? '正在下载 ' + u.ver : st === 'use' ? '正在传到车机' : st === 'hold' || st === 'told' ? u.ver + ' 已下载' : u.can ? '有新版 ' + u.ver : '';
  return '<div class=box>' + row(L.on || L.old ? L.name : '连接车机', L.text, '', 'nLink') + (L.on ? row('传文件', '放进车机，也能看、删、改名', '', 'nFiles') + row('遥控中控屏', '看着车上的画面点', '', 'nRemote') : '')
    + (u.now ? row('车机应用 ' + u.now, n, n ? btn('更新', 'carUp', '', u.skip ? '' : 'go') : '') : '') + '</div>';
}
/* 手机最上面那一条：连没连、有没有还没送过去的。返回 [样子, HTML] */
function linkBar() {
  const L = S.link || {}, u = S.unsent, g = S.sending, t = (b, s) => '<div class=x>' + (b ? '<b>' + esc(b) + '</b>　' : '') + esc(s) + '</div>';
  if (g) return g.bad ? ['no', t(g.text, '')] : ['', '<div class=x>' + esc(g.text) + '<div class=bar><i style="width:' + Math.max(3, g.pct || 0) + '%"></i></div></div>'];
  if (L.on && u) return ['no', t('手机上改过', u.join('、')) + btn('不要', 'unDrop', '', 'sm') + btn('送到车上', 'unSend', '', 'sm go')];
  if (L.old) return ['no', t('车机应用太旧', '更新以后才能一起改') + btn('去更新', 'carUp', '', 'sm go')];
  return L.on ? ['', t(L.name, '改了直接到车上')] : ['no', t(L.text || '没有连车机', u ? '改过的先存在手机上' : '先改好，连上再送过去') + btn('连接', 'nLink', '', 'sm')];
}
const MAPS = [['all', '整个屏'], ['left', '左边一半'], ['mid', '中间'], ['right', '右边一半']];
/* 原厂 HUD 现在显示什么：hudOem 是自己选的，hudMid 是车机那边算好的。日志里还没读到过，就先当成全部显示 */
/* 自动认、又还不知道的原因。空的就是知道 */
const oemWhy = s => s.hudOem !== 'auto' || Live.has('hudFw') ? '' : away() ? '连上车机才认得出来，' : Live.demoOn ? '' : '还没读到，';
const oemNow = s => { const w = oemWhy(s), x = '“' + (s.hudMid ? '只有车速和限速' : '全部显示') + '”'; return w ? w + '先当成' + x + (away() ? '' : '。在车上的 HUD 设置里随便改一项，就读到了') : (Live.has('hudFw') ? '现在认出来是' : '现在当成') + x; };
const oemRow = s => '<div class=box>' + (s.hudMid ? row('原厂 HUD 只有车速和限速', s.hud === 'own' ? '自带的模板已换成大的排法，自己拼的不变' : '已换成大的排法') : row('原厂 HUD 全部显示', oemWhy(s) && oemWhy(s) + '先这样算', btn('怎么腾地方', 'hudRoom', '', 'sm'))) + '</div>';
function hudMore(s) {
  const B = Factory.BOX, box = (k, t) => rng(k, t, B[k][1], B[k][2], 1, s[k]), st = out('hud').state;
  return '<div class="box fit">' + line('原厂 HUD 显示什么', seg('hudOem', s.hudOem, [['auto', '自动认'], ['all', '全部显示'], ['mid', '只有车速和限速']])) + (s.hudOem !== 'auto' ? '' : '<p>' + oemNow(s) + '</p>') + '</div>'
    + (!s.hudMid ? '' : '<div class=box><h3>对准原厂的字</h3><p>框要围住原厂的车速和限速，两边留够三位数车速的地方。模板照着它让开</p>' + box('hudBoxX', '左右') + box('hudBoxY', '上下') + box('hudBoxW', '宽') + box('hudBoxH', '高') + (away() ? '' : row('在 HUD 上画框', st === 'on' || st === 'trial' ? '离开这一页就收掉，最多两分钟' : '先投到 HUD 才看得到', sw('hudAim', s.hudAim))) + row('恢复成默认', '', btn('恢复', 'boxReset')) + '</div>')
    + '<div class=box>' + rng('hudX', '左右', -60, 60, 1, s.hudX) + rng('hudY', '上下', -40, 40, 1, s.hudY) + rng('hudZoom', '大小', .8, 1.2, .01, s.hudZoom) + rng('hudDim', '亮度', .3, 1, .05, s.hudDim) + row('恢复成默认', '', btn('恢复', 'hudReset')) + '</div><p class=note>原厂的车速和限速关不掉，一直盖在最上面。自带的模板都会躲开原厂的字。</p>';
}
/* 框只在调的时候画，走开就收掉 */
const aimOff = () => { if (S && S.set.hudAim && !away()) web({hudAim: false}); };
const PAGE = {
  cluster(s) {
    const v = sub.cluster, win = big.cluster && big.cluster.win(), wall = themed() && win && win.moving ? win.moving() : 0, dim = wall > 0 && bgOf('cluster') === 'theme'; let h = '';
    if (v === 'theme') h = (s.theme === 'photo' && themed() ? '<div class=box>' + row('自选背景', '选图片，换表的样式', '', 'photoSet') + '</div>' : '') + '<div class=grid>' + names('theme').map(q => card('theme', q[0], q[1], thumb(q[0]), themed() && s.theme === q[0])).join('') + '</div>';
    else if (v === 'tpl') h = templates('cluster');
    else h = '<div class=box>' + (bgOf('cluster') === 'theme' ? line('主题里的导航', seg('clusterNav', s.clusterNav, names('clusterNav'))) : '') + line('地图画面取中控屏的', seg('mapPart', s.mapPart, MAPS)) + (bgOf('cluster') === 'theme' ? line('三维车怎么摆', seg('carView', s.carView || '', [['', '跟主题'], ['fl', '车头朝左'], ['fr', '车头朝右'], ['side', '侧面'], ['back', '车尾']])) : '') + line('动力表', seg('meter', s.meter, [['auto', '自动'], ['output', '能量输出'], ['power', '电功率'], ['rpm', '转速']])) + '<p>' + {auto: '混动时转速和电功率一起显示，纯电时只有电功率，停着时是用电', output: '和原厂动力表一样的百分数，负数是回收', power: '电池出多少千瓦，发动机出力不算在内', rpm: '开着“读转速、油门和水温”才有。读不到就显示 --，不估算'}[s.meter] + '</p></div>'
      + (wall < 2 && !dim ? '' : '<div class=box>' + (wall < 2 ? '' : row('背景动起来', S.wall && s.motion === true ? '现在没有动：' + S.wall : '费显卡，画面可能变慢', sw('motion', s.motion === true))) + (dim ? rng('wallDim', '背景压暗', 0, .6, .05, s.wallDim || 0) : '') + '</div>');
    return subs([['theme', '主题'], ['tpl', '模板'], ['more', '选项']]) + h;
  },
  hud: s => subs([['tpl', '模板'], ['more', '位置和亮度']]) + (sub.hud === 'tpl' ? oemRow(s) + templates('hud') : hudMore(s)),
  car(s) {
    const skin = s.wrapSkin || '', on = !!(s.wrap || skin), h = s.wrapHow || 'full', sk = names('wrapSkin').filter(q => q[0]), heat = S.steerHeat || {}, pose = source('姿态');
    return (away() ? '' : '<div class="box use" id=use></div>') + '<div class=box><h3>车身颜色</h3><div class=dots>' + names('paint').map(q => '<i data-do=paint data-v="' + q[0] + '" title="' + q[1] + '"' + ((s.paint || '') === q[0] ? ' class=on' : '') + ' style="background:' + (q[0] || 'linear-gradient(135deg,#f1f2f3 50%,#33383d 50%)') + '"></i>').join('') + '</div></div>'
      + '<div class=box><h3>车衣</h3><div class=grid>' + card('skin', '', '不贴', '', !on, '<span class=none>原色</span>') + sk.map(q => card('skin', q[0], q[1], thumb('skin-' + q[0]), skin === q[0])).join('') + card('skin', 'my', '自己的图片', s.wrap ? '/wrap?v=' + s.wrap : '', !skin && !!s.wrap, s.wrap ? '' : '<span class=none>选图片</span>') + '</div>'
      + (on ? line('贴在哪', seg('wrapHow', h, names('wrapHow'))) + rng('wrapSize', '大小', .3, 3, .05, s.wrapSize || 1) + (h === 'tile' ? '' : rng('wrapX', h === 'hood' ? '左右' : '前后', -1, 1, .02, s.wrapX || 0) + rng('wrapY', h === 'hood' ? '前后' : '上下', -1, 1, .02, s.wrapY || 0)) + (h === 'full' || h === 'door' ? row('两边对称', '图里有字就别开，右边的字会反', sw('wrapFlip', !!s.wrapFlip)) : '') + (!skin && s.wrap ? row('换一张图片', '', '', 'wrapPic') : '') : '') + '</div>'
      + (mods(s).length ? '<div class=box><h3>改装件</h3><div class=chips>' + mods(s).map(q => btn(q[1], 'mod', q[0], 'sm' + (has(s, q[0]) ? ' on' : ''))).join('') + '</div><div class=chips>' + btn('全装上', 'mod', 'all', 'sm ghost', mods(s).every(q => has(s, q[0]))) + btn('全拆掉', 'mod', 'none', 'sm ghost', !s.mods) + '</div></div>' : '')
      + (away() ? '' : '<div class=box><h3>方向盘加热</h3>' + (heat.service ? row(heat.busy ? '正在切换' : heat.on === true ? '开着' : heat.on === false ? '关着' : '不知道开没开', heat.msg || (!heat.linked ? '实车数据没连上' : heat.on == null ? '点一下就知道了' : '挂 P 挡停稳时能用'), (heat.on === false ? '' : btn('关掉', 'heat', '', '', heat.busy || !heat.linked)) + (heat.on === true ? '' : btn('打开', 'heat', '1', 'go', heat.busy || !heat.linked))) : row('要先打开无障碍', '在车机的设置页里找到“座舱工坊”，打开它', btn('去打开', 'heatSet', '', 'go'))) + '</div>')
      + '<div class=box><h3>车模</h3>' + CARS.concat(MINE.map(c => 'my.' + c.id)).map(id => row(carName(id), (tplOf[id] || {}).credit || (id.slice(0, 3) === 'my.' ? '自己导入的' : ''), (id.slice(0, 3) === 'my.' ? btn('删除', 'dropCar', id.slice(3), 'bad') : '') + (s.car === id ? '<span class=note>正在用</span>' : btn('使用', 'useCar', id)))).join('') + (PHONE ? '' : row('导入车模', '在电脑仿真器里做好，放进车机的 Download', btn('查找', 'carFiles'))) + '</div>'
      + (away() ? '' : '<div class=box>' + row('坡度和侧倾', pose ? pose.state : '没有收到姿态数据', pose && pose.action ? btn(pose.action, 'source', '姿态') : '') + '</div>');
  },
  eyes: s => (away() ? '<div class=box>' + row('摄像头', '连上车机才能看', btn('连接', 'nLink')) + '</div>' : (PHONE ? '<div class=box>' + row('看摄像头', '一路一路大图看，也能四路一起看', '', 'nCams') + '</div>' : '') + camPage()) + mediaBox(s),
  set(s) {
    if (deep === 'files') return back('文件') + filesPage(); if (deep === 'spec') return back('车型配置') + specPage(); const q = source('实车数据'), am = source('高德'), mu = source('音乐'), bu = source('车内总线'), ks = source('车机适配服务'), sp = S.spec, at = source('定位'), g = S.song || {}, lone = away();
    return (PHONE ? linkBox() : '')
      + (lone ? '' : '<div class=box><h3>数据和投屏</h3>' + (S.qnx ? row('实车数据', q ? q.state : '') : row('实车数据', Live.D.live && !Live.D.demo ? '日志没有连接，现在只有别处来的几样' : '没有连接，画面上没有车速', btn('连接', 'qnx', '', 'go'))) + (sp ? row('车型配置', sp.name + (sp.fits ? sp.checked ? '' : '，这一版车机系统还没有人核对过' : '，不是给这种车机的'), '', 'spec') : '') + (S.bus == null ? '' : row('读转速、油门和水温', S.bus && bu ? bu.state : '从车内总线上读，不发指令。车上有异常就关掉', (S.bus && bu && bu.action ? btn(bu.action, 'source', '车内总线', 'sm') : '') + sw('bus', S.bus))) + (S.keys == null ? '' : row('读车窗、天窗和车外温度', S.keys && ks ? ks.state : '向车机自带的服务问，只问不改。车上有异常就关掉', (S.keys && ks && ks.action ? btn(ks.action, 'source', '车机适配服务', 'sm') : '') + sw('keys', S.keys))) + (at ? row('方向和海拔', at.state, at.action ? btn(at.action, 'source', '定位', 'sm') : '') : '') + row('开机自动投屏', '开机、打开应用时投上去。你自己收回的不投', sw('auto', S.auto)) + row('离开应用时收回画面', S.fgOnly ? '回到应用再投上' : '切到别的应用，画面也留着', sw('fgOnly', S.fgOnly)) + '</div>'
      + '<div class=box><h3>导航和音乐</h3>' + row('地图画面', s.mapOk ? s.mapMessage || '已允许' : s.mapMessage || '把中控屏上的地图放到仪表和 HUD', PHONE && !s.mapOk ? '' : s.mapOk ? btn('停止', 'mapStop') : btn('允许', 'mapAsk', '', 'go')) + row('转向、红绿灯、车道', am ? am.state : '等高德开始导航', btn('说明', 'navInfo', '', 'sm')) + row('歌名和歌词', mu ? mu.state : '还没有播放', mu && mu.action ? btn(mu.action, 'source', '音乐', 'go') : '') + row('联网找歌词', '播放器不给歌词时，按歌名去 lrclib.net 找', sw('lrc', g.online)) + '</div>')
      + '<div class=box>' + (PHONE ? '' : row('连接手机', '', '', 'pair') + row('文件', '看、删、移动车机里的文件', '', 'files')) + Tips.rows().map(r => '<div class="row tap" data-do=tip data-v=' + r.id + '><div class=x><b>' + esc(r.title) + '</b></div><small class="note' + (r.hot ? ' hot' : '') + '">' + esc(r.note || '') + '</small><i class=arr></i></div>').join('') + '</div>'
      + (lone ? demoBox(s) : '<div class=box>' + row('恢复原厂画面', '收回仪表和 HUD，清掉残影', btn('恢复', 'restoreAll', '', 'bad')) + (PHONE ? row('调试', '', '', 'dbg') : '') + '</div>');
  },
  debug(s) {
    if (away()) return back('调试') + demoBox(s); if (deep === 'vals') return back('车上读到的数据') + (S.demo ? '<p class="note hot">现在放的是演示数据，先在“调试”页关掉它</p>' : '') + Values.html(); const pick = o => { const p = out(o).pick, q = (S.screens || []).filter(x => x.id === p)[0]; return row(out(o).name, q ? '屏 ' + q.id + '，' + q.w + '×' + q.h : '没有找到', btn('清残影', 'restore', o, 'sm') + btn('换一块', 'pick', o, 'sm')); };
    return (PHONE ? back('调试') : '') + demoBox(s) + '<div class=box><h3>投到哪块屏</h3>' + pick('cluster') + pick('hud') + '</div>'
      + (S.draw != null ? '<div class=box><h3>画法</h3>' + seg('draw', S.draw, [['', '自动'], ['soft', '兼容'], ['old', '旧版']]) + '<p>画面不正常才换，下次投屏生效</p></div>' : '') + '<div class=box><h3>数据来源</h3>' + (S.sources || []).map(q => row(q.name, q.state, q.action ? btn(q.action, 'source', q.name, 'sm') : '')).join('') + '</div>'
      + benchBox() + '<div class=box>' + row('车上读到的数据', '每一项现在是多少、多久以前的', '', 'vals') + row('空调按钮', '方向盘加热找不到按钮时，打开空调画面再点它，然后上报日志', btn('记下来', 'heatDump', '', 'sm', !(S.steerHeat || {}).service)) + (PHONE ? row('采集', '把车上的数据打成一个包，存到手机', '', 'nCapture') + row('车机记录', '', '', 'nLog') : row('采集和日志', '', '', 'tools')) + '</div>';
  }
};

/* ---------------------------------------------------------------- 测画面快慢 */
/* 车机的屏一秒最多 55 帧，45 以下看得出卡。大部分主题一秒只画二十几张，所以看的是屏每刷新一次页面来不来得及 */
function benchBox() {
  const b = S.bench || {}, l = (b.rows || []).filter(q => q.fps != null), bad = l.filter(q => q.fps < 45).map(q => q.name);
  const note = b.on ? '正在测“' + b.name + '”，第 ' + (b.done + 1) + ' 个，一共 ' + b.of + ' 个' : l.length ? (bad.length ? '跟不上的：' + bad.join('、') : '测过的都跟得上') + '。' + b.when.slice(0, 11) + ' 测的，上报日志时会带上' : '停好车、投着仪表的时候点。每个主题放几秒，一共两分钟左右';
  return '<div class=box>' + row('测画面快慢', note, btn(b.on ? '停下' : '开始', 'bench', b.on ? '' : '1', 'sm')) + (l.length ? '<div class="nums few">' + l.map(q => '<div' + (q.fps < 45 ? ' class=hot' : '') + '><label>' + esc(q.name) + '</label><b>' + Math.round(q.fps) + '</b><small>帧，' + q.ms + ' 毫秒</small></div>').join('') + '</div>' : '') + '</div>';
}

/* ---------------------------------------------------------------- 用电 */
/* 停着开空调、开着车、充电，各看各的。数字一直在变，所以框先占好位置，字一秒填两次，没变不动 */
function useText() {
  const U = D.us, one = (l, v, u) => v === '' || v == null ? '' : '<div><label>' + l + '</label><b>' + v + '</b><small>' + u + '</small></div>', cut = (l, t) => { const m = /^([\d.]+) (.+)$/.exec(t); return m ? one(l, m[1], m[2]) : one(l, t, ''); }, soc = D.soc == null ? '' : Math.round(D.soc);
  if (!U.on) return '<h3>用电</h3><p>' + (D.live ? '刚开始量，过几秒就有' : '连上实车数据就开始量') + '</p>';
  const now = one(U.in ? '正在充' : '现在', U.now >= 9.95 ? Math.round(U.now) : U.now, 'kW'), ac = one('空调', U.ac, 'kW'), more = [];
  const l = U.kind === 'charge' ? now + one('充进', U.sum, 'kWh') + one('电量', soc, '%') + cut('充了', U.time) : U.kind === 'drive' ? now + ac + one('用了', U.sum, 'kWh') + one('百公里', U.per, 'kWh') : now + ac + one('用了', U.sum, 'kWh') + cut('还能用', U.left);
  if (U.soc && soc !== '' && U.soc !== '' + soc) more.push('电量 ' + U.soc + '% 到 ' + soc + '%'); if (U.low && U.low !== '0') more.push('低压电器 ' + U.low + ' kW'); if (U.out && U.out !== '0') more.push('对外放电 ' + U.out + ' kW'); if (U.back) more.push('充回 ' + U.back + ' kWh'); if (U.km) more.push('开了 ' + U.km + ' km');
  return '<h3>用电<small>' + U.name + (U.kind !== 'charge' && U.time ? '，' + U.time : '') + '</small></h3><div class=nums>' + l + '</div>' + (more.length ? '<p>' + more.join('，') + '</p>' : '');
}
let used = ''; function useTick(again) { const e = $('#use'), h = e ? useText() : ''; if (e && (again || h !== used)) e.innerHTML = h; used = h; }

/* ---------------------------------------------------------------- 车型、车衣、图片视频 */
const CARS = ['tank400', 'suv'], tplOf = {}; let MINE = []; for (const id of CARS) fetch('/web/models/' + id + '/template.json').then(r => r.json()).then(t => { tplOf[id] = t; draw(); }).catch(() => 0);
/* 改装件：车型自己写着有哪些，[[字母, 名字], …]。装了哪些是一串字母 */
const mods = s => (tplOf[s.car] || {}).mods || [], has = (s, k) => (s.mods || '').indexOf(k) >= 0;
const carName = id => tplOf[id] && tplOf[id].name || (id && id.slice(0, 3) === 'my.' ? id.slice(3) : id || ''), carList = () => call({act: 'cars'}).then(r => { MINE = r.cars || []; for (const c of MINE) tplOf['my.' + c.id] = c; draw(); }, () => 0);
let moving = ''; window.mediaProgress = (t, p) => { moving = '<p>' + esc(t) + '</p>' + (p == null ? '' : '<div class=bar><i style="width:' + Math.max(3, p) + '%"></i></div>'); document.querySelectorAll('.moving').forEach(e => { e.innerHTML = moving; }); };
function mediaBox(s, bare) {
  const l = S.media || [], v = s.mediaVer ? '?v=' + encodeURIComponent(s.mediaVer) : '';
  return (bare ? '<div>' : '<div class=box><h3>图片和视频</h3>') + row(l.length ? l.length + ' 个，按顺序轮着放' : '还没有', '视频不出声音，一个最大 ' + (S.mediaMax >> 20) + ' MB', btn('添加', 'pickMedia', '', 'go')) + '<div class=moving>' + moving + '</div>'
    + l.map((m, i) => '<div class=row>' + (m.kind === 'vid' ? '<div class=vid>视频</div>' : '<img class=mp src="/media/' + encodeURIComponent(m.name) + v + '" alt="">') + '<div class=x><b class=cutoff>' + esc(m.name) + '</b><small>' + (m.note ? esc(m.note) : gb(m.size || 0)) + '</small></div>' + (i ? btn('上移', 'mediaUp', m.name, 'sm') : '') + btn('删除', 'mediaDrop', m.name, 'sm bad') + '</div>').join('')
    + (l.length ? line('一张放多久', seg('mediaSec', s.mediaSec || 8, [[5, '5 秒'], [8, '8 秒'], [15, '15 秒'], [30, '30 秒']])) + line('放不满时', seg('mediaFit', s.mediaFit || 'cover', [['cover', '铺满，裁掉边'], ['contain', '整张都看到']])) : '') + '</div>';
}
function photoSet() {
  Sheet.open({id: 'photo', title: '自选背景', on: DO, html: () => { const s = S.set, list = s.photoSrc === 'list'; return line('背景用', seg('photoSrc', s.photoSrc || 'one', [['one', '一张图片'], ['list', '轮播图片和视频']])) + (list ? row((S.media || []).length ? (S.media || []).length + ' 个图片和视频' : '还没有图片和视频', '', btn((S.media || []).length ? '换' : '添加', 'media', '', 'go')) : row(s.photo ? '已经选了一张' : '还没有选，先用自带的', '', btn('选图片', 'photo', '', 'go')) + line('图上加', seg('photoFx', s.photoFx || 'dust', [['none', '不加'], ['dust', '光点'], ['rain', '雨'], ['snow', '雪']]))) + line('表的样式', seg('photoSkin', s.photoSkin || 'dial', names('photoSkin'))); }});
}
/* 从系统的界面里选，或者从 Download 里列出来挑 */
const listed = (r, empty, done) => { const l = r.files; if (!l) return; if (!l.length) return ask('没有找到', empty, [['知道了', null, 'go']], null); Sheet.open({id: 'pick', title: '选一个', on: {one: v => { Sheet.close('pick'); done(l[+v].path); }}, html: () => l.slice(0, 40).map((f, i) => '<div class="row tap" data-do=one data-v=' + i + '><div class=x><b>' + esc(f.name) + '</b></div><i class=arr></i></div>').join('')}); };
const chooser = (accept, many, done) => { const i = document.createElement('input'); i.type = 'file'; i.accept = accept; i.multiple = many; i.onchange = () => i.files.length && done(Array.prototype.slice.call(i.files)); i.click(); };
const shrink = (f, make) => new Promise((ok, no) => { const u = URL.createObjectURL(f), i = new Image(); i.onload = () => { const c = document.createElement('canvas'); make(c, i); URL.revokeObjectURL(u); ok(c); }; i.onerror = () => { URL.revokeObjectURL(u); no({error: f.name + ' 打不开'}); }; i.src = u; });
const keep = (kind, c, type) => { const b = c.toDataURL(type, .9); return call({act: 'save', kind, at: 0, last: true, data: b.slice(b.indexOf(',') + 1)}).then(() => web(kind === 'wrap' ? {wrap: '' + Date.now(), wrapSkin: ''} : {photo: '' + Date.now()})); };
function pickPic(wrap) {
  if (S.pick) return call({act: 'pickPhoto', wrap}).then(r => listed(r, '把图片放进车机的 Download 文件夹再来。', path => run({act: 'takePhoto', path, wrap}, '已换上')), e => say(e.error));
  /* 车衣整张留着，透明的地方也留着；背景缩到仪表那么大，铺满裁掉多余的 */
  chooser('image/*', false, l => shrink(l[0], (c, i) => { const k = wrap ? Math.min(1, 2048 / Math.max(i.width, i.height)) : Math.max(1920 / i.width, 720 / i.height), w = i.width * k, h = i.height * k; c.width = wrap ? Math.max(1, Math.round(w)) : 1920; c.height = wrap ? Math.max(1, Math.round(h)) : 720; c.getContext('2d').drawImage(i, wrap ? 0 : (1920 - w) / 2, wrap ? 0 : (720 - h) / 2, w, h); }).then(c => keep(wrap ? 'wrap' : 'photo', c, wrap ? 'image/webp' : 'image/jpeg')).catch(e => say(e.error)));
}
const b64 = u8 => { let s = ''; for (let i = 0; i < u8.length; i += 8192) s += String.fromCharCode.apply(null, u8.subarray(i, Math.min(u8.length, i + 8192))); return btoa(s); }, bytes = f => new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(new Uint8Array(r.result)); r.onerror = () => no({error: '读不出来'}); r.readAsArrayBuffer(f); });
const fileName = (raw, ext) => (raw.replace(/\.[^.]+$/, '').replace(/[^a-zA-Z0-9\u4e00-\u9fa5_-]+/g, '_').slice(0, 32) || 'media') + '_' + (Date.now() % 10000).toString(36) + '.' + ext;
/* 分块送上去，大视频也只有一小块在内存里 */
async function sendFile(f, name, label) { const N = 196608; for (let at = 0; at < f.size || at === 0; at += N) { const end = Math.min(f.size, at + N); mediaProgress(label + '　' + Math.floor(at * 100 / Math.max(1, f.size)) + '%', at * 100 / Math.max(1, f.size)); await call({act: 'save', kind: 'media', name, at, total: f.size, last: end >= f.size, data: b64(await bytes(f.slice(at, end)))}); if (end >= f.size) return; } }
async function addMedia(l) {
  let ok = 0, bad = ''; for (let i = 0; i < l.length; i++) { const f = l[i], ext = (f.name.match(/\.([a-z0-9]+)$/i) || ['', ''])[1].toLowerCase(), label = '正在存 ' + (i + 1) + ' / ' + l.length; try {
    if (/^(jpe?g|png|webp)$/.test(ext)) { const c = await shrink(f, (c, i) => { const k = Math.min(1, 1920 / i.width, 1080 / i.height); c.width = Math.max(1, Math.round(i.width * k)); c.height = Math.max(1, Math.round(i.height * k)); c.getContext('2d').drawImage(i, 0, 0, c.width, c.height); }), png = ext === 'png', b = await new Promise(r => c.toBlob(r, png ? 'image/png' : 'image/jpeg', .86)); await sendFile(b, fileName(f.name, png ? 'png' : 'jpg'), label); }
    else { if (f.size > S.mediaMax) throw {error: f.name + ' 太大，最多 ' + (S.mediaMax >> 20) + ' MB'}; await sendFile(f, fileName(f.name, ext), label); } ok++; } catch (e) { bad = e.error || '' + e; } }
  mediaProgress('', null); moving = ''; say(bad ? (ok ? '存了 ' + ok + ' 个，' : '') + bad : '已添加 ' + ok + ' 个'); poll();
}

/* ---------------------------------------------------------------- 点了什么 */
/* 地图画面：先告诉人系统的确认框在哪里点，再弹它 */
function mapAsk() {
  if (PHONE) return say('要在车机上点“允许”'); if (S.set.mapOk) return;
  Sheet.open({id: 'map', title: '允许地图画面', size: 'small', html: () => '<p>接下来车机会弹出系统的确认框，像这样：</p><div class=sysbox data-do=go><b>座舱工坊 将开始截取您的屏幕上显示的所有内容</b><p class=t1><i></i>不再显示</p><p class=t2><span>取消</span><u>立即开始</u></p></div><p>先勾“不再显示”，再点右下角的“立即开始”。以后就不再问。</p><p class=note>投的是整个中控屏，别的应用打开时也会出现在仪表上。</p>', on: {go: () => { Sheet.close('map'); run({act: 'mapAsk'}); }}, foot: () => [['先不用', 'close', ''], ['下一步', 'go', 'go']]});
}
/* 用到地图或歌词的画面，少什么就问什么 */
function needs(w) {
  const l = board(w), has = k => !!l && l.items.some(q => q.k === k && !q.hide); if (away() || !S.set) return; if ((has('map') || w === 'cluster' && bgOf(w) === 'theme' && S.set.clusterNav === 'map') && !S.set.mapOk) return mapAsk();
  const mu = source('音乐'), g = S.song || {}; if (!has('lyric') && !has('music')) return; if (mu && mu.action) return ask('要允许“读取通知”', '歌名、封面和歌词从播放器的通知里来。在打开的设置页里，把“座舱工坊”打开。', [['去允许', () => run({act: 'source', name: '音乐'}), 'go']], '先不用');
  if (has('lyric') && !g.asked) ask('联网找歌词？', '播放器自己不给歌词时，按歌名到 lrclib.net 找。歌名和歌手会发过去。', [['打开', () => run({act: 'lrc', on: true}), 'go']], '不用');
}
const NAV = '用高德地图车机版 9.5（公版），开始导航就有，不用另外设置。\n车上自带的高德不往外发这些数据，只能用“地图画面”。', openTab = t => { aimOff(); tab = t; deep = ''; Spec.from = ''; try { history.replaceState(null, '', '?' + (PHONE ? 'phone=1&' : '') + 'tab=' + t); } catch (e) { /* 只是为了重新打开时还在这一页 */ } $('#body').scrollTop = 0; if (t === 'car') carList(); draw(); };
const DO = Object.assign({
  tab: openTab, sub: v => { aimOff(); sub[tab] = v; $('#body').scrollTop = 0; draw(); }, up: () => { if (deep === 'vals' && Spec.from) { openTab('set'); return SPEC_DO.spec(); } if (deep) deep = ''; else if (tab === 'debug') tab = 'set'; $('#body').scrollTop = 0; draw(); }, dbg: () => openTab('debug'), vals: () => { deep = 'vals'; $('#body').scrollTop = 0; draw(); }, files: () => { deep = 'files'; $('#body').scrollTop = 0; draw(); filesIn(); }, media: () => Sheet.open({id: 'media', title: '图片和视频', on: DO, html: () => mediaBox(S.set, true)}), tip: v => Tips.open(v), navInfo: () => ask('转向、红绿灯、车道', NAV, [['知道了', null, 'go']], null),
  set(v, el) { const k = el.dataset.k; if (k === 'demo') return run({act: 'demo', on: !!v, scene: v || 'drive'}); if (k === 'draw') return run({act: 'draw', v}); if (k === 'wrapHow') { web({wrapHow: v, wrapX: 0, wrapY: 0, wrapSize: 1}); return rig.wrapSee(v); } web({[k]: k === 'mediaSec' ? +v : v}); if (k === 'clusterNav' && v === 'map' && !away()) mapAsk(); Sheet.paint(); },
  sw(v) { if (v === 'bus') return run({act: 'bus', on: !S.bus}); if (v === 'keys') return run({act: 'keys', on: !S.keys}); if (v === 'auto') return run({act: 'auto', on: !S.auto}); if (v === 'fgOnly') return run({act: 'fgonly', on: !S.fgOnly}); if (v === 'lrc') return run({act: 'lrc', on: !(S.song || {}).online}); web({[v]: !S.set[v]}); },
  theme(v) { const again = S.set.theme === v && themed(); web(themed() && S.set.cluster ? {theme: v} : {theme: v, cluster: ''}); if (v === 'photo' && (again || !S.set.photo && !(S.media || []).length)) photoSet(); }, tpl(v) { web({[tab]: v}); needs(tab); }, mine(v) { const q = saved(tab).filter(x => x.id === v)[0]; if (q) { web({[tab]: 'own', [tab + 'Layout']: q.layout}); needs(tab); } },
  mineDrop: v => { const q = saved(tab).filter(x => x.id === v)[0]; if (q) ask('删除“' + q.name + '”？', '', [['删除', () => run({act: 'layoutDrop', id: v}), 'bad']]); }, reset: w => { const l = S.set[w + 'Layout'], b = l && l.base; if (b) ask('恢复成“' + Templates.get(w, b).name + '”？', '自己改过的就没有了。要留着，先在“编辑”里存成模板。', [['恢复', () => web({[w]: b, [w + 'Layout']: null}), 'go']]); }, hudReset: () => web({hudX: 0, hudY: 0, hudZoom: 1, hudDim: 1}),
  boxReset: () => { const B = Factory.BOX, d = {}; for (const k in B) d[k] = B[k][0]; web(d); },
  hudRoom: () => ask('让原厂 HUD 只留车速和限速', '在车上的 HUD 设置里，把辅助驾驶显示和导航显示都关掉。原厂就只在中间显示车速和限速，空出来的地方大得多。\n应用自己认得出来，模板会换成大的排法。没有换的话，到“位置和亮度”里选“只有车速和限速”。', [['知道了', null, 'go']], null),
  edit(w) { if (S.parked === false && !away()) return say('停好车再编辑'); aimOff(); Editor.open(w); },
  project(o) { const q = out(o), go = p => call({act: 'project', out: o, display: q.pick, parked: p}).then(poll, e => { if (e.why === 'ask') ask('车停好了吗？', '第一次投' + q.name + '要停好车、挂 P 挡。\n投上去以后有 15 秒看画面，不点“正常，保留”就自动收回。', [['停好了', () => go(true), 'go']]); else { say(e.error); poll(); } }); go(false); },
  stop: o => { const t = out(o).state === 'trial'; run({act: 'stop', out: o}).then(r => { if (r && t && S.draw != null && S.draw !== 'old') ask('换一种画法再试？', '可能是这台车机显示不了现在的画法。换一种，再投一次看看。', [['换', () => run({act: 'draw', v: S.draw ? 'old' : 'soft'}, '已换，再投一次'), 'go']], '不用'); }); }, confirm: o => run({act: 'confirm', out: o}, '已保留，下次直接投'), unlock: o => run({act: 'unlock', out: o}), restore: o => run({act: 'restore', out: o}, '已清掉'), restoreAll: () => run({act: 'restoreAll'}, '已恢复原厂画面'),
  pick: o => Sheet.open({id: 'pick', title: out(o).name + '投到哪块屏', on: {one: v => { Sheet.close('pick'); run({act: 'pick', out: o, display: +v}); }}, html: () => '<p>自动认出来的一般是对的。投上去看不到画面时，再换一块。</p>' + (S.screens || []).map(q => '<div class="row tap" data-do=one data-v=' + q.id + '><div class=x><b>屏 ' + q.id + '</b><small>' + q.w + '×' + q.h + '</small></div><i class=arr></i></div>').join('')}),
  source: v => run({act: 'source', name: v}), qnx: () => run({act: 'qnxlink', on: true}), tools: () => run({act: 'tools'}), mapAsk, mapStop: () => run({act: 'mapStop'}), photoSet, photo: () => pickPic(false), wrapPic: () => pickPic(true), paint: v => web({paint: v}),
  mod(v) { const l = mods(S.set), m = l.filter(q => v === 'all' || v !== 'none' && (q[0] === v) !== has(S.set, q[0])).map(q => q[0]).join(''); web({mods: m}); if (v === 'all') rig.modSee('b'); else if (m.indexOf(v) >= 0) rig.modSee(v); },
  pair: pairSheet, skin(v) { if (v === 'my') { if (!S.set.wrap) return pickPic(true); web({wrapSkin: ''}); } else web(v ? {wrapSkin: v} : {wrap: '', wrapSkin: ''}); if (v) rig.wrapSee(S.set.wrapHow); },
  bench: v => run({act: 'bench', on: !!v}), heat: v => run({act: 'steerHeat', on: !!v}), heatSet: () => run({act: 'steerHeatSettings'}), heatDump: () => run({act: 'steerHeatDump'}),
  useCar: v => web({car: v}), dropCar: v => ask('删除这个车模？', carName('my.' + v), [['删除', () => call({act: 'dropCar', id: v}).then(() => { carList(); poll(); }, e => say(e.error)), 'bad']]), carFiles: () => call({act: 'carFiles'}).then(r => listed({files: r.files || []}, '把 .car 文件放进车机的 Download 文件夹再来。', path => run({act: 'takeCar', path}, '已导入').then(carList)), e => say(e.error)),
  pickMedia: () => { if (S.pick) return call({act: 'pickMedia'}).then(r => listed(r, '把图片或视频放进车机的 Download 文件夹，或者用手机传过来。', path => run({act: 'takeMedia', path}, '已添加')), e => say(e.error)); chooser('image/jpeg,image/png,image/webp,image/gif,video/*,.mkv', true, addMedia); }, mediaUp: v => run({act: 'mediaMove', name: v, dir: -1}), mediaDrop: v => ask('删除“' + v + '”？', '', [['删除', () => run({act: 'mediaDrop', name: v}), 'bad']]),
  nLink: () => run({act: 'open', page: 'link'}), nFiles: () => run({act: 'open', page: 'files'}), nCams: () => run({act: 'open', page: 'cams'}), nRemote: () => run({act: 'open', page: 'remote'}), nCapture: () => run({act: 'open', page: 'capture'}), nLog: () => run({act: 'open', page: 'log'}),
  carUp: () => Tips.open('update', 'car'), unSend: () => run({act: 'unsent', do: 'send'}), unDrop: () => ask('手机上改的不要了？', '手机会换成车上现在的样子。', [['不要了', () => run({act: 'unsent', do: 'drop'}), 'bad']])
}, FILE_DO, CAM_DO, SPEC_DO);
function pairSheet() {
  let p = null, t = 0; const ask = (d, i) => call({act: 'pair', do: d || '', i}).then(r => { p = r; Sheet.paint('pair'); }, e => say(e.error)), tick = () => { clearTimeout(t); t = setTimeout(() => { if (Sheet.is('pair')) ask().then(tick); }, 1000); };
  Sheet.open({id: 'pair', title: '连接手机', size: 'small', html() {
    if (!p) return '<p>稍等…</p>'; const near = p.addr.length ? '<p class=note>搜不到时手动输入地址：' + esc(p.addr.join('、')) + '</p>' : '<p class="note hot">车机现在没有连网络。</p>';
    return (!p.on ? '<p>' + esc(p.why || '现在不让手机连接。') + '</p>' : p.pin ? '<p>手机和车机连同一个 Wi-Fi，或者让车机连手机热点。在手机上打开“座舱助手”，点搜到的车机，输入：</p><p class=pin>' + p.pin.slice(0, 3) + ' ' + p.pin.slice(3) + '</p><p class=note>' + p.left + ' 秒内有效</p>' + near : '<p>配对码已经用过或者过期。</p>') + (p.peers.length ? '<h4>配对过的手机</h4>' + p.peers.map((q, i) => row(q.name, q.on ? '正在连接' : '', btn('移除', 'drop', i, 'sm ghost'))).join('') : '');
  }, foot: () => p ? [p.on ? ['不让手机连接', 'off', 'ghost'] : 0, p.pin ? 0 : [p.on ? '换一个配对码' : '打开', 'open']].filter(Boolean) : [], on: {drop: v => ask('drop', +v), off: () => ask('off'), open: () => ask('open')}, closed: () => { clearTimeout(t); call({act: 'pair', do: 'close'}).catch(() => 0); }}); ask('open').then(tick);
}
document.body.addEventListener('click', e => { const x = e.target.closest('[data-do]'); if (!x || x.disabled || e.target.closest('.mask') || e.target.closest('#ed')) return; const f = DO[x.dataset.do]; if (f) f(x.dataset.v || '', x); });
$('#tabs').innerHTML = TABS.filter(t => !PHONE || t[0] !== 'debug').map(t => '<button data-do=tab data-v=' + t[0] + '>' + t[1] + '</button>').join(''); $('#pic').addEventListener('click', () => { $('#pic').className = ''; $('#pic img').removeAttribute('src'); }); $('#pic img').onerror = () => { if ($('#pic img').getAttribute('src')) $('#pic p').textContent = '这张图片打不开'; };
/* 滑块：拖着时先发过去看效果，松手才算数。手指还按着就被系统收走触摸时，不会再报松手 */
let rt = 0; const slide = e => { const el = e.target, k = el.dataset.r, c = el.dataset.cr, done = e.type === 'change', v = +el.value; if (!k && !c) return; el.nextElementSibling.textContent = (c ? CFMT[c] : FMT[k])(v); busy = done ? 0 : 1; clearTimeout(rt); if (c) { if (done) eyeLook(() => ({[c]: v})); else rt = setTimeout(() => call({act: 'camLook', id: eye, look: {[c]: v}}).catch(() => 0), 150); return; } if (done) return web({[k]: v}); S.set = Object.assign({}, S.set, {[k]: v}); if (k.slice(0, 4) === 'wrap') rig.wrapSee(S.set.wrapHow); Factory.use(S.set); if (big[tab]) big[tab].set(S.set); rt = setTimeout(() => call({act: 'web', set: {[k]: v}}).catch(() => 0), 40); };
document.body.addEventListener('input', slide); document.body.addEventListener('change', slide); document.body.addEventListener('touchcancel', () => setTimeout(() => { if (busy) { busy = 0; draw(); } }, 0));

/* ---------------------------------------------------------------- 画页面、问状况 */
let shown = '', barred = '', linked = ''; function draw() {
  document.querySelectorAll('#tabs button').forEach(b => { b.className = b.dataset.v === tab || PHONE && tab === 'debug' && b.dataset.v === 'set' ? 'on' : ''; }); if (!S || !PICKS) return; document.documentElement.style.setProperty('--ac', TINT[S.set.theme] || '#ff9a2e'); stage(); actBar(); rig.set(S.set);
  if (!busy) { const h = PAGE[tab](S.set); if (h !== shown) { const e = $('#body'), y = e.scrollTop; e.innerHTML = shown = h; e.scrollTop = y; if (deep === 'vals') Values.tick(e); useTick(true); } } const b = deep === 'files' ? filesBar() : ''; if (b !== barred) { barred = b; $('#bar').innerHTML = b; $('#bar').className = b ? 'on' : ''; }
  if (PHONE) { const t = linkBar(); if (t[1] !== linked) { linked = t[1]; $('#link').innerHTML = t[1]; $('#link').className = t[0]; } } Sheet.paint();
}
let pt = 0, heard = null; function poll() {
  clearTimeout(pt); return Promise.all([call({act: 'state'}), PICKS || call({act: 'looks'})]).then(a => { const first = !S, r = a[0], q = r.say, was = away(); PICKS = a[1]; S = r; $('#e').textContent = ''; if (!first && was !== away()) carList(); if (q && q[0] !== heard) { if (heard != null && q[1]) say(q[1]); heard = q[0]; } draw(); filesTick(); Tips.tick(); specHint(); Editor.tick(); if (first && window.Bridge && Bridge.ready) Bridge.ready(); }, e => { if (S) S.outs = []; $('#e').textContent = S ? '' : e.error || ''; }).then(() => { pt = setTimeout(poll, S && (S.sending || S.carUp && S.carUp.step || S.job && !S.job.over || S.tell && S.tell.busy || S.outs.some(o => o.state === 'trial') || S.up && S.up.step || S.steerHeat && (S.steerHeat.busy || S.steerHeat.learning)) ? 300 : 1000); });
}
/* 左边的三维车没在动时，数据一秒看八次就够；动起来、手指碰到了，再跟着屏走 */
let it = 0, vt = 0, at = 0, lively = 0; addEventListener('pointerdown', () => { lively = performance.now() + 600; }, true); function loop(now) {
  requestAnimationFrame(loop); if (window.held || document.hidden || !Editor.on && now > lively && now - at < 120) return; at = now; Live.frame(); const v = big[scr()]; if (still() !== stood) { stood = !stood; stage(); } if (v && !Editor.on) v.tick(now, D); if (Editor.on) Editor.frame(now); else if (!stood && rig.frame(now, D)) lively = now + 600;
  if (now - vt > 400) { vt = now; if (deep === 'vals') { valsTick(now); Values.tick($('#body')); } else if (tab === 'car') useTick(); }
  /* 手机和车机可能同时在改：那边推来的新设置马上用上 */
  if (S && Live.set && !busy && !fresh && !Editor.on && now - it > 200) { it = now; let diff = false; for (const k in Live.set) if (JSON.stringify(Live.set[k]) !== JSON.stringify(S.set[k])) { diff = true; break; } if (diff) { const ver = S.set.mediaVer; S.set = Object.assign({}, S.set, Live.set); if (ver !== S.set.mediaVer) poll(); else draw(); } }
}
addEventListener('resize', () => { shown = ''; if (S) draw(); }); document.addEventListener('visibilitychange', () => { if (document.hidden) aimOff(); if (S) stage(); });
/* 手机的返回键：先关弹窗，再退一层。没有可退的返回 false */
window.goBack = () => { if (Editor.on) return Editor.back(); if (Sheet.back()) return true; if (deep || PHONE && tab === 'debug') { DO.up(); return true; } return false; };
Tips.init({call, state: () => S, phone: PHONE, go: openTab, busy: () => Editor.on || busy, save: window.Bridge && Bridge.savePic && ((url, name) => call({act: 'savePic', url, name}).then(r => r.msg))}); Soft.probe(() => { Live.connect(); poll(); if (tab === 'car') carList(); requestAnimationFrame(loop); });
