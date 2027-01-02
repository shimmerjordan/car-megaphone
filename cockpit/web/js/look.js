/* “仪表”和“HUD”两页：左边是它现在的样子，底下投上去、收回来；右边挑样子、调选项。 */
'use strict';
const HUD = PAGE === 'hud', NAME = HUD ? 'HUD' : '仪表', TO = HUD ? ' HUD' : '仪表', AT = HUD ? ' HUD ' : TO, D = Live.D;
/* 里面那块预览跟着这一页的数据走 */
window.liveData = Live;
/* found：列表滚到过正在用的那张了 */
let part = 'look', V = null, found = false;
$('#page').innerHTML = '<section class=big><header><h1></h1><p></p></header><div class=see></div><div class=foot></div></section><section class="detail side"><div class=tabs></div><div class=scroll></div></section>';

const out = () => S.outs.filter(o => o.id === PAGE)[0] || {state: 'off', pick: -1};
/* 现在用的是哪一份排法。仪表可以不用排法，就是整套主题 */
const board = () => Templates.now(PAGE, S.set);
const bgOf = () => { const b = board(); return b ? b.bg : HUD ? 'none' : 'theme'; };
const themed = () => !HUD && (bgOf() === 'theme' || bgOf() === 'scene');
const saved = () => (S.layouts || []).filter(q => q.screen === PAGE);
const moving = () => S.parked === false;

/** 叫什么、底下一句话 */
function title() {
  const s = S.set, th = (names('theme').filter(q => q[0] === s.theme)[0] || ['', ''])[1], b = s[PAGE], l = b === 'own' && s[PAGE + 'Layout'], from = l && l.base && Templates.get(PAGE, l.base);
  if (!HUD && !b) return [th, ''];
  return [l ? l.name || '自己拼的' : (Templates.get(PAGE, b) || {name: ''}).name, from ? '从“' + from.name + '”改来' : themed() ? '背景是“' + th + '”' : ''];
}
/* 投上去以后就是真的数，没有数的那几块在 HUD 上是空的。写明缺什么，免得当成没显示全 */
function blank() {
  const b = board(), l = [], mu = source('音乐'), has = k => b.items.some(q => !q.hide && k.split(' ').indexOf(q.k) >= 0);
  if (!HUD || !b || !D.live) return '';
  if (has('nav lane light eye sapa tmc') && !D.nav.on) l.push(D.nav.eta ? '自带的高德读不到转向' : '没在导航');
  if (has('lyric music') && !D.title) l.push(mu && mu.action ? '还没允许读歌名' : '没在放歌');
  if (has('energy') && D.fuel == null) l.push('没读到油量');
  return l.length ? '。' + l.join('，') + '，那' + (l.length > 1 ? '几' : '一') + '块先空着' : '';
}
function status(o) {
  return S.safe ? SAFE : o.state === 'on' ? '正在' + AT + '上显示' + blank() : o.state === 'trial' ? '正在试，看一眼' + TO : o.state === 'locked' ? '已经停用：' + o.lock
    : o.pick < 0 ? '没有找到' + AT + '这块屏' : S.held ? '车机刚才重启了两次，这次没有自己投上去' : '还没有投上去，下面的数字是演示的';
}
function keys(o) {
  const ed = btn('编辑', 'edit', '', '', false, 'edit');
  return S.safe ? ed + btn('解除安全模式', 'safeOff', '', 'hi') : o.state === 'locked' ? ed + btn('重新启用', 'unlock', '', 'hi') : o.state === 'on' || o.state === 'trial' ? ed + btn('收回', 'stop') : ed + btn('投到' + TO, 'project', '', 'hi', o.pick < 0, 'cast');
}

function paint() {
  Factory.use(S.set, Editor.on);
  const o = out(), t = title();
  put($('.big h1'), esc(t[0]) + (t[1] ? '<small>' + esc(t[1]) + '</small>' : ''));
  put($('.big p'), esc(status(o)));
  put($('.big .foot'), keys(o));
  put($('.tabs'), seg('', part, [['look', '样子'], ['more', HUD ? '位置和亮度' : '选项']], 'part'));
  if (!busy) put($('.side .scroll'), part === 'look' ? looks() : HUD ? hudMore() : more()); tiny();
  if (!found) find();
  see(o);
  trial(o);
  Editor.tick(); moreLyrics();
}

/** 刚打开时，正在用的那张在下面就滚过去 */
function find() {
  const b = $('.side .scroll'), e = $('.looks .cur', b); found = true; if (!e) return;
  const r = e.getBoundingClientRect(), q = b.getBoundingClientRect(); if (r.bottom > q.bottom) b.scrollTop += r.top - q.top - (q.height - r.height) / 2;
}

// ------------------------------------------------------------------ 左边的预览

/* 没投上去的时候用演示的数字，看得出完整的样子；投上去了就和车上一样 */
function see(o) {
  const demo = o.state !== 'on' && !S.demo;
  if (!V || V.demo !== demo) {
    if (V) V.end();
    if (!demo && !see.live) { see.live = true; Live.connect('', 120); }
    V = View(PAGE, demo ? {demo: 'drive'} : {}); V.demo = demo; $('.see').appendChild(V.el); place();
    /* 里面那页开了，自己拼的小图、有没有会动的背景才知道 */
    V.ready = () => setTimeout(draw, 600);
  }
  /* 力气留给车上那块屏：这里一秒最多画八张，要用兼容画法的机器一秒一张 */
  V.calm(Soft.three ? 900 : 125); V.hold(Editor.on || document.hidden); V.set(S.set); turn();
}
function place() { const e = $('.see'); if (V && e.clientWidth) V.size(Math.floor(Math.min(e.clientWidth, e.clientHeight * V.W / V.H))); }
window.sliding = () => { Factory.use(S.set); if (V) V.set(S.set); };
addEventListener('resize', place);
document.addEventListener('visibilitychange', () => { if (document.hidden) aimOff(); if (V) V.hold(Editor.on || document.hidden); turn(); });
/* 编辑时跟着屏幕走，平常一秒十次。用定时器，不叫浏览器每一帧都醒一次；看不见就整个停下 */
let late = 0, soon = 0;
function turn() { clearTimeout(late); cancelAnimationFrame(soon); if (!V || held || document.hidden) return; if (Editor.on) soon = requestAnimationFrame(loop); else late = setTimeout(loop, 90); }
function loop() { const now = performance.now(); if (!V.demo) Live.frame(); if (Editor.on) Editor.frame(now); else V.tick(now, D); turn(); }
hold = on => { if (on) { aimOff(); if (Editor.on) Editor.close(); } if (V) V.rest(on); turn(); };

// ------------------------------------------------------------------ 投上去、收回来

/* 有的车机要换一种画法才显示得出来：先换兼容的，再换旧版的 */
const other = () => S.draw != null && S.draw !== 'old', swap = () => run({act: 'draw', v: S.draw ? 'old' : 'soft'}, '已经换了，再投一次');
/* 正在试投，人还没点 */
let trying = false;
/* 第一次投，十几秒内不点“正常”就自己收回：万一画面不对，人不用摸黑来关 */
function trial(o) {
  if (o.state !== 'trial') {
    if (Sheet.is('trial')) Sheet.close('trial');
    /* 到时间自己收回的：多半是没看到画面，也可能没来得及点 */
    if (trying && o.state === 'off' && !S.safe) ask('刚才' + AT + '上有画面吗？', '没有点“正常，保留”，已经自动收回。', (other() ? [['没有，换一种画法', swap]] : []).concat([['有，再投一次', DO.project, 'hi']]), '不用');
    trying = false; return;
  }
  trying = true;
  if (!Sheet.is('trial')) Sheet.open({id: 'trial', title: '看一眼' + TO + '，画面正常吗？', lock: true, html: () => '<p class="para told">' + (out().wait ? '画面正在出来，要等几秒。' : '字清楚、没有花屏，就点“正常”。<br>' + Math.max(0, out().left) + ' 秒后自动收回。') + '</p>', foot: () => out().wait ? [['先不投了', 'stop', '']] : [['不正常，收回', 'stop', ''], ['正常，保留', 'confirm', 'hi']]});
}
Object.assign(DO, {
  part: v => { aimOff(); part = v; $('.side .scroll').scrollTop = 0; draw(); },
  project() {
    const go = parked => call({act: 'project', out: PAGE, display: out().pick, parked}).then(poll, e => {
      if (e.why !== 'ask') { say(e.error); return poll(); }
      ask('车停好了吗？', '第一次投到' + TO + '，要停好车、挂 P 挡。\n投上去以后有 15 秒看画面，不点“正常”就自动收回。', [['停好了', () => go(true), 'hi']]);
    });
    go(false);
  },
  stop() {
    const bad = out().state === 'trial'; trying = false;
    run({act: 'stop', out: PAGE}).then(r => { if (r && bad && other()) ask('换一种画法再试？', '可能是这台车机显示不了现在的画法。换一种，再投一次看看。', [['换一种', swap, 'hi']], '不用'); });
  },
  confirm: () => run({act: 'confirm', out: PAGE}, '好，以后直接投'),
  unlock: () => run({act: 'unlock', out: PAGE}),
  edit() { if (moving()) return say('停好车再编辑'); aimOff(); Editor.open(PAGE); }
});

// ------------------------------------------------------------------ 样子

const thumb = n => '/web/art/thumb/' + n + '.webp';
/* 模板的小图。HUD 有两种排法，看原厂现在显示什么 */
const tplPic = (w, id) => thumb(w === 'hud' ? 'hud-' + id + (S.set.hudMid ? '-mid' : '') : 'set-' + id);
const card = (d, v, name, src, on, x) => '<button data-do=' + d + ' data-v="' + esc(v) + '"' + (on ? ' class=cur' : '') + '>' + '<img ' + (src[0] === '/' ? 'src' : 'data-mini') + '="' + esc(src) + '" alt="">' + '<div class="t cut">' + esc(name) + '</div>' + (x || '') + '</button>';
const grid = h => '<div class="looks' + (HUD ? ' hud' : '') + '">' + h + '</div>';

/* 自己拼的没有现成的小图，用真的组件画一张。预览还没打开时先空着，开了再补上；只动这几张，别的小图不重新读 */
const minis = {};
function tiny() { document.querySelectorAll('[data-mini]').forEach(e => { const q = e.dataset.mini, l = q === 'own' ? S.set[PAGE + 'Layout'] : (saved().filter(x => x.id === q)[0] || {}).layout, u = l && mini(PAGE, l); if (u && e.src !== u) e.src = u; }); }
function mini(w, l) {
  const k = w + JSON.stringify([l.items, l.skin, l.c, l.bg]), W = w === 'hud' ? 480 : 1920, H = w === 'hud' ? 240 : 720, win = V && V.win();
  if (minis[k]) return minis[k];
  if (!win || !win.tile) return '';
  const z = 480 / W, c = document.createElement('canvas'), g = c.getContext('2d'); c.width = 480; c.height = H * z;
  g.fillStyle = P2.lg(g, 0, 0, 0, c.height, ['#141b22', '#0a0e12']); g.fillRect(0, 0, c.width, c.height);
  for (const q of l.items) {
    const d = Parts.all[q.k]; if (q.hide || !d) continue;
    const t = document.createElement('canvas'); t.width = Math.max(2, q.w * z * 2); t.height = Math.max(2, q.h * z * 2);
    if (d.live) { const e = t.getContext('2d'); e.fillStyle = '#1f2b36'; e.fillRect(0, 0, t.width, t.height); P2.icon(e, {media: 'note', cam: 'door', car3d: 'wheel'}[q.k], t.width / 2, t.height / 2, Math.min(t.width, t.height) * .4, '#7f95a8'); } else win.tile(t, q, l.skin, l.c);
    g.globalAlpha = (q.a == null ? 100 : q.a) / 100; g.drawImage(t, q.x * z, q.y * z, q.w * z, q.h * z);
  }
  g.globalAlpha = 1; const old = Object.keys(minis); if (old.length > 40) delete minis[old[0]];
  try { return minis[k] = c.toDataURL('image/webp', .8); } catch (e) { return ''; }
}

function looks() {
  const s = S.set, id = s[PAGE], own = s[PAGE + 'Layout'], mine = saved(), same = q => id === 'own' && own && own.name === q.name && JSON.stringify(own.items) === JSON.stringify(q.layout.items), kept = mine.some(same), from = id === 'own' && own && Templates.get(PAGE, own.base), am = source('高德');
  return (own && !kept || mine.length ? sub('我的') + grid((own && !kept ? card('tpl', 'own', own.name || '自己拼的', 'own', id === 'own') : '') + mine.map(q => card('mine', q.id, q.name, q.id, same(q), '<em data-do=mineDrop data-v="' + esc(q.id) + '">' + svg('x') + '</em>')).join('')) : '')
    + (from ? row('改乱了？', '换回“' + from.name + '”原来的样子', btn('恢复', 'reset')) : '')
    + (HUD ? '' : (s.theme === 'photo' && themed() ? row('自选背景', '换图片，挑表的样式', '', 'photoSet') : '') + sub('整套主题') + grid(names('theme').map(q => card('theme', q[0], q[1], thumb(q[0]), !id && s.theme === q[0])).join('')))
    + sub(HUD ? '自带的' : '自由排版，每一块都能改') + (id === 'navi' ? row('转向、车道、红绿灯', am ? am.state : '要用高德地图车机版导航') : '') + grid(Templates.list(PAGE).map(t => card('tpl', t.id, t.name, tplPic(PAGE, t.id), id === t.id)).join(''));
}
/* 这份排法要用到的东西还缺什么，缺了就问 */
function needs() {
  const l = board(), has = k => !!l && l.items.some(q => q.k === k && !q.hide), mu = source('音乐'), g = S.song || {}; if (!has('lyric') && !has('music')) return;
  const net = () => { if (has('lyric') && !g.asked && !g.online) ask('要联网找歌词吗？', lyricNote() + '。', [['不用', () => run({act: 'lrc', on: false})], ['打开', () => run({act: 'lrc', on: true}), 'hi']], null); };
  if (mu && mu.action) ask('要允许“读取通知”', '封面、切歌和播放器自带的歌词都要它。不允许的话，只有自带的播放器放歌时有歌名和进度。\n在打开的系统设置里，把“鸣野”打开。', [['去允许', () => mend('音乐'), 'hi']], '先不用', net); else net();
}
/* 从前只答应过到 lrclib.net 找的，再问一次。没答就关掉的算不用 */
let moreAsked = false;
function moreLyrics() {
  const g = S.song; if (moreAsked || !g.online || g.asked || S.parked === false || Sheet.is()) return; moreAsked = true;
  const tell = every => () => { run({act: 'lrc', on: true, every}); };
  ask('找歌词多问两处？', '原来只问 lrclib.net。QQ 音乐和网易云音乐的中文歌更全，要找的歌名和歌手也会发给它们。', [['不用', tell(false)], ['好', tell(true), 'hi']], null, tell(false));
}
const own = (s, l) => ({[PAGE]: s, [PAGE + 'Layout']: l});
Object.assign(DO, {
  theme(v) { const again = S.set.theme === v && !S.set.cluster; web({theme: v, cluster: ''}); if (v === 'photo' && (again || (S.set.photoSrc === 'list' ? !(S.media || []).length : !S.set.photo))) DO.photoSet(); },
  tpl(v) { web({[PAGE]: v}); needs(); },
  mine(v) { const q = saved().filter(x => x.id === v)[0]; if (q) { web(own('own', q.layout)); needs(); } },
  mineDrop(v) { const q = saved().filter(x => x.id === v)[0]; if (q) ask('删除“' + q.name + '”？', '', [['删除', () => run({act: 'layoutDrop', id: v}), 'hi']]); },
  reset() { const b = S.set[PAGE + 'Layout'].base; ask('换回“' + Templates.get(PAGE, b).name + '”？', '自己改过的就没有了。想留着，先在“编辑”里存成模板。', [['换回', () => web(own(b, null)), 'hi']]); }
});

// ------------------------------------------------------------------ 仪表的选项

const METER = {auto: '混动时转速和电功率一起显示，纯电时只有电功率，停着时是用电', output: '和原厂动力表一样的百分数，负数是回收', power: '电池出多少千瓦，发动机出力不算在内', rpm: '读不到转速时显示 --，不估算'};
LVL.wallDim = {text: v => v > 0 ? pct(v) : '不压'};
function more() {
  const s = S.set, bg = bgOf(), full = bg === 'theme', w = V && V.win(), wall = themed() && w && w.moving ? w.moving() : 0, n = (S.media || []).length;
  return (s.cluster && themed() ? opt('背景用哪套主题', pick('theme', s.theme, names('theme'), 4)) : '')
    + opt('动力表', seg('meter', s.meter, [['auto', '自动'], ['output', '能量输出'], ['power', '电功率'], ['rpm', '转速']]), METER[s.meter])
    + (full ? opt('三维车', pick('carView', s.carView || '', [['', '跟主题'], ['fl', '车头朝左'], ['fr', '车头朝右'], ['side', '侧面'], ['back', '车尾']], 5)) + row('下一个路口', '用高德地图车机版导航时显示转向和距离', sw('', s.clusterNav !== 'off', 'navOn')) : '')
    + row('充电画面', '停着充电时自动换过去，拔枪或者开走就换回来', sw('', s.charge !== false, 'chargeOn'))
    + (wall > 1 ? row('背景动起来', S.wall && s.motion === true ? '现在没有动：' + S.wall : '放一小段循环的动画', sw('motion', s.motion === true)) : '')
    + (wall && full ? '<div class=opt>' + lvl('wallDim', '背景压暗', 0, .6, .05, s.wallDim || 0) + '</div>' : '')
    + row('图片和视频', n ? n + ' 个，轮着放' : '放在背景里，或者自由排版的一块里', '', 'media');
}
Object.assign(DO, {
  navOn: () => web({clusterNav: S.set.clusterNav === 'off' ? 'turn' : 'off'}), chargeOn: () => web({charge: S.set.charge === false}),
  photoSet: () => Sheet.open({id: 'photo', title: '自选背景', size: 'big', html() {
    const s = S.set, list = s.photoSrc === 'list', n = (S.media || []).length;
    return opt('背景放什么', seg('photoSrc', s.photoSrc || 'one', [['one', '一张图片'], ['list', '轮着放图片和视频']]))
      + (list ? row(n ? n + ' 个图片和视频' : '还没有图片和视频', '', btn(n ? '管理' : '添加', 'media', '', n ? '' : 'hi')) : row(s.photo ? '已经选了一张' : '还没有选，先用自带的', '', btn('选图片', 'pickPhoto', '', 'hi')) + opt('图上加点动静', seg('photoFx', s.photoFx || 'dust', [['none', '不加'], ['dust', '光点'], ['rain', '雨'], ['snow', '雪']])))
      + opt('表的样式', seg('photoSkin', s.photoSkin || 'dial', names('photoSkin')));
  }})
});

// ------------------------------------------------------------------ HUD 的位置和亮度

const BOX = Factory.BOX, mid = k => BOX[k][0];
Object.assign(LVL, {hudX: {text: way('左', '右')}, hudY: {text: way('上', '下')}, hudZoom: {text: pct}, hudDim: {text: pct}, hudBoxX: {text: v => way('左', '右')(v - mid('hudBoxX'))}, hudBoxY: {text: v => way('上', '下')(v - mid('hudBoxY'))}, hudBoxW: {text: v => v}, hudBoxH: {text: v => v}});
/* 自动认、又还不知道的时候，说明白先当成哪一种 */
function oemNow(s) {
  const x = '“' + (s.hudMid ? '只有车速和限速' : '全部显示') + '”';
  return s.hudOem !== 'auto' ? '' : S.hudSeen ? '认出来是' + x : '还没有读到，先当成' + x + '。在车上的 HUD 设置里随便改一项，就读到了';
}
function hudMore() {
  const s = S.set, st = out().state, box = (k, t) => lvl(k, t, BOX[k][1], BOX[k][2], 1, s[k]);
  return opt('原厂 HUD 现在显示什么', seg('hudOem', s.hudOem, [['auto', '自动认'], ['all', '全部显示'], ['mid', '只有车速和限速']]), oemNow(s))
    + (s.hudMid ? '<div class="opt lvls"><div class=t>对准原厂的字</div><div class=d>框要围住原厂的车速和限速，两边留够三位数车速的地方</div>' + box('hudBoxX', '左右') + box('hudBoxY', '上下') + box('hudBoxW', '宽') + box('hudBoxH', '高') + '</div>'
      + row('在 HUD 上画出这个框', st === 'on' ? '离开这一页就收掉，最多两分钟' : '先投到 HUD 才看得到', sw('hudAim', s.hudAim)) + row('恢复成默认', '', btn('恢复', 'boxReset'))
      : row('想让字更大？', '把原厂 HUD 调成只显示车速和限速，空出来的地方大得多', btn('怎么调', 'hudRoom')))
    + '<div class="opt lvls"><div class=t>我们的画面</div>' + lvl('hudX', '左右', -60, 60, 1, s.hudX) + lvl('hudY', '上下', -40, 40, 1, s.hudY) + lvl('hudZoom', '大小', .8, 1.2, .01, s.hudZoom) + lvl('hudDim', '亮度', .3, 1, .05, s.hudDim) + '</div>'
    + row('恢复成默认', '原厂的车速和限速一直在最上面，关不掉', btn('恢复', 'hudReset'));
}
/* 框只在调的时候画，走开就收掉 */
function aimOff() { if (HUD && S && S.set.hudAim) web({hudAim: false}); }
Object.assign(DO, {
  hudReset: () => web({hudX: 0, hudY: 0, hudZoom: 1, hudDim: 1}),
  boxReset: () => { const d = {}; for (const k in BOX) d[k] = mid(k); web(d); },
  hudRoom: () => ask('让原厂 HUD 只留车速和限速', '在车上的 HUD 设置里，把“辅助驾驶显示”和“导航显示”都关掉。原厂就只在中间显示车速和限速。\n这边会自己认出来，换成更大的排法。没有换的话，在上面选“只有车速和限速”。', [['知道了', null, 'hi']], null)
});

leaf = () => Editor.on ? Editor.back() : false;
window.goBack = () => Editor.on ? Editor.back() : Sheet.back();
addEventListener('pagehide', aimOff);
Soft.probe(poll);
