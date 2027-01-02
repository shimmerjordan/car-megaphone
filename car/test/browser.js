/*
 * 用车机同版本的 Chromium 66 打开界面，像手指一样去点，并截图。
 * 用法: node --experimental-websocket test/browser.js <chrome.exe> <输出目录> [只跑某几步,逗号分隔]
 * SLOW=6 把浏览器调慢六倍再跑，看看有没有按毫秒猜的检查：GitHub 上的机器慢，那种在那边才会不过
 */
const {spawn} = require('child_process'), fs = require('fs'), os = require('os'), path = require('path');
const [chrome, out, only] = process.argv.slice(2);
/* 这些端口浏览器一律不开（ERR_UNSAFE_PORT）。有的 Windows 从 1024 起分端口，碰上过 6000，整组都没跑成 */
const BAD = [1719, 1720, 1723, 2049, 3659, 4045, 4190, 5060, 5061, 6000, 6566, 6665, 6666, 6667, 6668, 6669, 6679, 6697, 10080];
/* Windows 上多组测试的 PID 取余可能相同，让系统分配临时端口，避免串到另一组。 */
const free = () => new Promise((resolve, reject) => {
  const s = require('net').createServer();
  s.once('error', reject);
  s.listen(0, '127.0.0.1', () => { const port = s.address().port; s.close(() => resolve(BAD.includes(port) ? free() : port)); });
});
let HTTP, CDP;
const W = +process.env.W || 2736, HH = +process.env.H || 980;
const sleep = ms => new Promise(r => setTimeout(r, ms));
let ws, id = 0, fails = 0;
const wait = {};
function send(method, params) {
  return new Promise((ok, no) => { wait[++id] = [ok, no]; ws.send(JSON.stringify({id, method, params: params || {}})); });
}
async function js(code) {
  const r = await send('Runtime.evaluate', {expression: code, awaitPromise: true, returnByValue: true});
  if (r.exceptionDetails) throw new Error(code.slice(0, 80) + ' → ' + JSON.stringify(r.exceptionDetails.exception || r.exceptionDetails).slice(0, 400));
  return r.result.value;
}
/** 打开一个网址，等到页面真的装好、sel 出来了再往下走。电脑忙的时候，固定等一两秒不一定够 */
async function go(url, sel) {
  for (let i = 0; i < 150; i++) {
    if (i % 50 === 0) { await js('window.__old=1').catch(() => 0); await send('Page.navigate', {url}); }
    await sleep(100);
    if (await js(`!window.__old&&document.readyState==='complete'&&!!document.querySelector(${JSON.stringify(sel)})`).catch(() => false)) return;
  }
  throw new Error('页面打不开 ' + url);
}
/** 截图时浏览器会把画面临时放大一倍，截完再改回来。没改回来就去按，会按到别处：截过图的，按之前等它重新画过两遍 */
let shaken = false;
const drawn = () => js('new Promise(function(r){requestAnimationFrame(function(){requestAnimationFrame(function(){setTimeout(r,50)})})})');
const still = async () => { if (shaken) { shaken = false; await drawn(); } };
const touch = async (type, x, y) => { const up = type === 'touchEnd' || type === 'touchCancel'; if (!up) await still(); return send('Input.dispatchTouchEvent', {type, touchPoints: up ? [] : [{x, y}]}); };
/** 要按的东西在哪。deck 是在座舱那块 iframe 里找。还没出来就等它出来，还在动（弹层正往上滑）就等它停稳再按，最多等 8 秒：机器一慢，过了几百毫秒也不一定好了 */
async function at(sel, n, deck) {
  const p = await js(`new Promise(function(ok){var t=Date.now(),was=[0,0],same=0;(function look(){
    var F=${deck ? 'DK.frame' : '{contentDocument:document}'},e=F&&F.contentDocument&&F.contentDocument.querySelectorAll(${JSON.stringify(sel)})[${n || 0}],late=Date.now()-t>8000,r,p,o;
    if(!e)return late?ok(null):setTimeout(look,50);
    e.scrollIntoView({block:'nearest'});r=e.getBoundingClientRect();o=${deck ? 'F.getBoundingClientRect()' : '{left:0,top:0}'};p=[o.left+r.left+r.width/2,o.top+r.top+r.height/2];
    same=Math.abs(p[0]-was[0])<3&&Math.abs(p[1]-was[1])<3?same+1:0;was=p;
    if(late||same>1)return ok(p);                       // 刚要动的头一两帧看着也是不动的，连着三帧没动才算
    requestAnimationFrame(look)})()})`);
  if (!p) throw new Error('页面上没有 ' + sel);
  return p;
}
/** 等 code 成立，最多等 8 秒。跟着状态走，不按固定时间等，电脑忙的时候也不会误报 */
async function till(code) { for (const t = Date.now(); Date.now() - t < 8000; await sleep(50)) if (await js(code)) return true; return false; }
async function tap(sel, n, deck) { const [x, y] = await at(sel, n, deck); await touch('touchStart', x, y); await sleep(40); await touch('touchEnd'); await sleep(160); }
async function shot(name) {
  const r = await send('Page.captureScreenshot', {format: 'png'});
  fs.writeFileSync(path.join(out, name + '.png'), Buffer.from(r.data, 'base64'));
  shaken = true;
  if (await js(`!!document.querySelector('path[d="undefined"]')`)) check(false, name + ' 里有没画的图标');
}
function check(ok, what, more) { console.log((ok ? '  通过  ' : '  失败  ') + what + (ok || !more ? '' : '：' + more)); if (!ok) fails++; }
const doing = d => `[data-do="${d}"]`, text = sel => js(`(document.querySelector(${JSON.stringify(sel)})||{textContent:''}).textContent`);
/** 让正在放的一直放着。电脑忙的时候，拍张图它就放完了，再点一下就成了重放 */
const keep = () => js('__mock.d.now=__mock.d.now&&Object.assign({},__mock.d.now);1');

/** 排首页卡片用的几样，home 和 lay 两组都用 */
function homeKit() {
  const card = id => `.card[data-card=${id}]`, on = () => js(`document.body.dataset.jigging||''`), at0 = '__mock.d.home', all = ['stage', 'quick', 'mode', 'ph', 'vol', 'last', 'fx'];
  /** 每张卡在卡片区里的位置，单位是设计稿的 100 像素 */
  const where = id => js(`(function(){var u=unit(),b=document.querySelector('.board').getBoundingClientRect(),r=document.querySelector('${card(id)}').getBoundingClientRect();return {x:(r.left-b.left)/u,y:(r.top-b.top)/u,w:r.width/u,h:r.height/u}})()`);
  /** 铺满了没有：卡片、句子两两不重叠，加上缝正好是整块。返回说得出的毛病 */
  const full = () => js(`(function(){var u=unit(),bad=[];function look(box,els,pad){var b=box.getBoundingClientRect(),W=b.width/u-2*pad+GAP,H=b.height/u-2*pad+GAP,sum=0,rs=els.map(function(e){var r=e.getBoundingClientRect();return [(r.left-b.left)/u-pad,(r.top-b.top)/u-pad,r.width/u,r.height/u]});
    rs.forEach(function(r,i){sum+=(r[2]+GAP)*(r[3]+GAP);if(r[0]<-0.02||r[1]<-0.02||r[0]+r[2]>W-GAP+0.02||r[1]+r[3]>H-GAP+0.02)bad.push('出界 '+(els[i].dataset.card||els[i].dataset.ref));rs.forEach(function(o,j){if(j>i&&r[0]<o[0]+o[2]-0.02&&o[0]<r[0]+r[2]-0.02&&r[1]<o[1]+o[3]-0.02&&o[1]<r[1]+r[3]-0.02)bad.push('重叠')})});
    if(Math.abs(sum/W/H-1)>0.004)bad.push('没铺满 '+(sum/W/H).toFixed(3))}
    look(document.querySelector('.board'),[].slice.call(document.querySelectorAll('.card')),PAD);look(document.querySelector('.quick'),[].slice.call(document.querySelectorAll('.quick>*')),0);
    [].forEach.call(document.querySelectorAll('.quick .say'),function(e){[].forEach.call(e.querySelectorAll('.b,.d'),function(x){var h=x.offsetHeight/parseFloat(getComputedStyle(x).lineHeight),t=x.textContent;
      if(h&&(x.offsetTop+x.offsetHeight>e.clientHeight+1||x.offsetLeft+x.offsetWidth>e.clientWidth-0.12*u||Math.abs(h-Math.round(h))>0.16||x.className==='b'&&t.length<5&&h>1.5))bad.push('字切了或者折了 '+t+' '+[h.toFixed(2),(e.clientWidth/u).toFixed(2),(e.clientHeight/u).toFixed(2)])})});
    return bad.join('，')})()`);
  const settle = async () => { await sleep(260); await drawn(); };
  /** 按住 sel，拖到卡片区里的 x、y（占宽高的几成），停一下再松手。hold = 停住时先看一眼 */
  const haul = async (sel, x, y, hold) => {
    const [a, b] = await at(sel), [l, t, w, h] = await js(`(function(){var r=document.querySelector('.board').getBoundingClientRect();return [r.left,r.top,r.width,r.height]})()`), X = l + w * x, Y = t + h * y;
    await touch('touchStart', a, b);
    await sleep(30);
    for (let i = 1; i <= 8; i++) { await touch('touchMove', a + (X - a) * i / 8, b + (Y - b) * i / 8); await sleep(25); }
    await sleep(200);
    if (hold) { await settle(); await hold(); }
    await touch('touchEnd');
    await settle();
  };
  const pull = async (key, dx, dy) => { const [x, y] = await at(`.knob[data-knob="${key}"]`); await touch('touchStart', x, y); await sleep(30); for (let i = 1; i <= 6; i++) { await touch('touchMove', x + dx * i / 6, y + (dy || 0) * i / 6); await sleep(20); } await touch('touchEnd'); await settle(); };
  const cols = () => js(`HM.L.cols.map(function(c){return c.rows.map(function(r){return r.cards.map(function(k){return k.id}).join('+')}).join('/')}).join(' | ')`), back = async () => { await js('Do.homeBack()'); await settle(); };
  return {card, on, at0, all, where, full, settle, haul, pull, cols, back};
}

const STEPS = {
  /* 页面的文件是一个一个装进来的。中间窗口变了大小、外面叫它换到座舱，都不能出错，也不能白叫 */
  async early() {
    const url = 'http://127.0.0.1:' + HTTP + '/?bg=0&deck=1', {identifier} = await send('Page.addScriptToEvaluateOnNewDocument', {source: `window.__n=0;document.addEventListener('load',function(e){if(e.target.tagName!=='SCRIPT')return;__n++;dispatchEvent(new Event('resize'));document.dispatchEvent(new Event('visibilitychange'));if(window.goSide&&!window.__told){__told=window.S?'晚了':'早';goSide('cockpit')}},true)`});
    await go(url, '#rail button');
    check(await js('__n') > 15 && await js('__told') === '早' && await till(`tab==='deck'`), '文件还没装完就叫它去座舱：装完就去');
    for (const p of ['cluster', 'hud', 'eyes', 'set']) { await js(`deckGo('${p}');1`); check(await till(`DK.at==='${p}'&&DK.frame.className==='on'&&DK.frame.contentWindow.__n>1`), '座舱的 ' + p + ' 也一样'); }
    await send('Page.removeScriptToEvaluateOnNewDocument', {identifier});
    await go('http://127.0.0.1:' + HTTP + '/?bg=0', '#stage');
  },
  async talk() {
    const st = () => js(`document.querySelector('#stage').dataset.s`);
    await shot('talk-idle');
    let [x, y] = await at('#stage');
    check(x < W * 0.35, '喊话键在左手边');
    await touch('touchStart', x, y);
    await sleep(1600);
    check(await js('__mock.d.talk.on && __mock.d.talk.kind') === 'hold' && await st() === 'send', '松手播出：按下去开始录');
    await shot('talk-send');
    await touch('touchEnd');
    await sleep(900);
    check(await js('__mock.d.now && __mock.d.now.kind') === 'take' && await st() === 'take', '松手就播到车外');
    await shot('talk-take');
    await touch('touchStart', x, y);
    await sleep(500);
    check(await st() === 'send', '还在播也能接着说下一句');
    for (let i = 1; i <= 8; i++) await touch('touchMove', x + i * 90, y);
    await sleep(100);
    check((await js(`document.querySelector('#stage h1').textContent`)).includes('取消'), '滑出去会提示松手就取消');
    await shot('talk-drop');
    await touch('touchEnd');
    await sleep(300);
    check(!await js('__mock.d.now') && await st() === 'idle', '滑出去松手，不播');
    /* 机器卡一下，点一下就成了按住再松手：等它播完，再点一次 */
    for (let i = 0; i < 3 && !await js(`!!document.querySelector('[data-do="drop"]')`); i++) { await till(`document.querySelector('#stage').dataset.s==='idle'`); await tap('#stage'); await sleep(400); }
    await tap(doing('drop'));
    check(!await js('__mock.d.now') && !await js('__mock.d.talk.on'), '点一下录着，可以不播');

    await tap(doing('mode:live'));
    [x, y] = await at('#stage');
    await touch('touchStart', x, y);
    await sleep(450);
    check(await st() === 'wait', '实时：按下去立刻开始');
    await shot('talk-wait');
    await sleep(3200);
    check(await st() === 'air', '接通后整块变橙色');
    await shot('talk-air');
    await touch('touchMove', x + 700, y + 100);
    await sleep(100);
    check(await js('__mock.d.talk.on'), '实时喊话时手指滑动不会中断');
    await js(`__mock.say('已连续响 10 秒。最多连续响 30 秒，建议停一会儿', true);refresh()`);
    await sleep(400);
    const [bx, by, bw, bh] = await js(`(function(){var r=document.querySelector('#toast').getBoundingClientRect();return [r.left,r.top,r.right,r.bottom]})()`), key = await js(`document.querySelector('#stage').getBoundingClientRect().right`);
    check(await js(`document.querySelector('#toast').className`) === 'show warn' && await js('__mock.d.talk.on') && await st() === 'air', '响了 10 秒：冒黄色气泡，喊话照样继续');
    check(bx >= key && by > 0 && bw < W && bh < HH, '气泡不挡喊话键，也不出屏');
    await shot('talk-long');
    /* 一根手指按着喊话，另一根去点小叉 */
    const off = await js(`(function(){var r=$('#toast button').getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2,r.width,r.height]})()`), me = {x: x + 700, y: y + 100, id: 0};
    await send('Input.dispatchTouchEvent', {type: 'touchMove', touchPoints: [me, {x: off[0], y: off[1], id: 1}]});
    await sleep(60);
    await send('Input.dispatchTouchEvent', {type: 'touchMove', touchPoints: [me]});
    await sleep(200);
    check(await js(`getComputedStyle($('#toast')).display`) === 'none' && await js('__mock.d.talk.on') && await st() === 'air' && Math.min(off[2], off[3]) >= 87, '气泡上有小叉，按着喊话也能点掉，喊话不断');
    await touch('touchEnd');
    await sleep(250);
    check(!await js('__mock.d.talk.on') && await st() === 'idle', '松手就停');
    await tap('#stage');
    await sleep(300);
    check(await js('__mock.d.talk.on && __mock.d.talk.kind') === 'latch', '点一下 = 一直开着');
    await tap('#stage');
    check(!await js('__mock.d.talk.on'), '再点一下关');
    await js(`__mock.d.phone.peer='小米 14';__mock.d.talk={on:true,kind:'latch',src:'phone',at:Date.now()-5000};refresh()`);
    await sleep(300);
    await shot('talk-phone');
    [x, y] = await at('#stage');
    await touch('touchStart', x, y);
    await sleep(400);
    check(await js('__mock.d.talk.src') === 'page', '手机在说话时，按住就换成车里说');
    await touch('touchEnd');
    await js(`__mock.d.phone.peer='';refresh()`);

    await tap('.home .lvl');
    check(await js('__mock.d.vol.talk') === 5, '点音量条中间 = 5');
    [x, y] = await at('.home .lvl');
    const wide = await js(`document.querySelector('.home .lvl').clientWidth`);
    await touch('touchStart', x, y);
    for (let i = 1; i <= 10; i++) await touch('touchMove', x + i * wide * 0.04, y + i * 3);
    await touch('touchEnd');
    await sleep(100);
    check(await js('__mock.d.vol.talk') === 9, '拖动音量条跟手');
    await tap(doing('fxs'));
    await shot('sheet-fx');
    await tap(doing('fx:2'));
    check(await js('__mock.d.fx') === 2, '换声音效果');
    await js('goBack()');
    await js('__mock.api.volume({talk:8});__mock.api.fx({mode:0});__mock.api.shout_mode({mode:"send"});refresh()');

    await tap('.quick .say', 2);
    await sleep(900);
    check(await js('__mock.d.now && __mock.d.now.id') === 'say:after_you', '首页的常用句一点就播'); await keep();
    await shot('talk-say');
    await tap('.quick .say', 2);
    check(!await js('__mock.d.now'), '再点一下停');
    await js(`__mock.d.phone.ask={id:'q1',name:'小米 14',code:'4821'};refresh()`);
    await sleep(200);
    await shot('sheet-ask');
    await tap(doing('phoneOp:allow'));
    await sleep(200);
    check(await js('S.phone.peer') === '小米 14' && !await js(`document.querySelector('#mask').className`), '新手机要在车机上点允许');
    await js(`__mock.d.phone.peer='';__mock.d.phone.list.pop();refresh()`);
  },
  async rec() {
    await tap(doing('mode:rec'));
    await shot('rec-idle');
    const [x, y] = await at('#stage');
    await touch('touchStart', x, y);
    await sleep(3300);
    check(await js(`document.querySelector('#stage').dataset.s`) === 'rec' && !await js('__mock.d.talk.on'), '录音时不往车外送');
    await shot('rec-on');
    await touch('touchEnd');
    await sleep(600);
    check(await js(`document.querySelector('#stage').dataset.s`) === 'ready', '松手后进入试听');
    await shot('rec-ready');
    await tap(doing('recListen'));
    await sleep(900);
    check(await js('!!__mock.d.rec.preview'), '在车里听一遍');
    await shot('rec-listen');
    await tap(doing('recSend'));
    await sleep(1500);
    check(await js(`document.querySelector('#stage').dataset.s`) === 'take', '播给车外');
    await shot('rec-play');
    await sleep(3000);
    await tap(doing('recSave'));
    await sleep(200);
    check(await js('S.sounds.length') === 11 && await js('S.sounds[10].voice'), '存起来，进「我的」行车语');
    await tap(doing('recRedo'));
    await js(`__mock.api['sound/delete']({id:'v10'});__mock.api.shout_mode({mode:'send'});refresh()`);
  },
  async sound() {
    await tap('[data-tab=sound]');
    await sleep(200);
    await shot('say');
    check(await js(`document.querySelectorAll('.says').length`) === 6, '行车语按场合分组，自己的在最前');
    await tap(doing('say:say:beam'));
    await sleep(900);
    check(await js('__mock.d.now && __mock.d.now.id') === 'say:beam', '行车语一点就播');
    await tap('#stop');
    await tap(doing('voices'));
    await tap(doing('voiceUse:m'));
    check(await till(`__mock.d.set.say_who==='m'`), '换成男声');
    await js('closeSheet()');
    await till(`!sheetPaint`);
    await tap(doing('edit:home'));
    await shot('say-pick');
    await tap(doing('say:say:rest'));
    check(await js('S.quick.length') === 8, '首页满 8 个就不再加');
    await tap(doing('say:say:thanks'));
    await tap(doing('say:say:rest'));
    await sleep(100);
    check(await js(`S.quick.map(function(x){return x.ref}).join()`) === 'say:sorry,say:after_you,say:excuse,say:beam,say:light,say:move,say:reverse,say:rest', '挑首页的句子，按点的先后排');
    await tap(doing('edit:'));
    await tap(doing('edit:manage'));
    await shot('say-manage');
    await tap(doing('edit:'));
    await tap(doing('kind:sfx'));
    await shot('sound');
    await tap('.tile', 3);
    await sleep(1500);
    check(await js('__mock.d.now && __mock.d.now.id') === 'lib:s3' && await js(`document.querySelectorAll('.tile.play').length`) === 1, '音效点一下就播'); await keep();
    await shot('sound-play');
    await tap('.tile', 3);
    check(!await js('__mock.d.now'), '再点一下停');
    check(/最多响 30 秒，再点一下停止/.test(await text('.side')), '循环播放写明最多响多久，跟着上限走');
    await tap(doing('loop:1'));
    await tap('.tile', 1);
    await sleep(600);
    check(await js('__mock.d.now.loop'), '循环播放');
    await tap('#stop');
    check(!await js('__mock.d.now'), '左下角停止');
    await tap(doing('loop:0'));
    await tap(doing('edit:manage'));
    await tap('.tile', 0);
    await js(`document.querySelector('#newName').value='叮咚'`);
    await shot('sound-edit');
    await tap(doing('rename:s0'));
    check(await js('S.sounds[0].name') === '叮咚', '改名');
    await tap('.tile', 7);
    await tap(doing('del:s7'));
    check(await js('S.sounds.length') === 10, '删除要点两下，第一下不删');
    await tap(doing('del:s7'));
    await sleep(100);
    check(await js('S.sounds.length') === 9, '第二下才删');
    await tap(doing('edit:'));
    await tap(doing('tts'));
    await js(`document.querySelector('#ttsText').value='请让一让，谢谢'`);
    await shot('sheet-tts');
    await tap(doing('ttsGo:play'));
    await sleep(700);
    check(await js('__mock.d.now && __mock.d.now.id') === 'tts', '打字播报');
    await js('goBack()');
    await tap('#stop');
    await tap(doing('packs'));
    await sleep(500);
    await shot('sheet-files');
    await js('goBack()');
    await js('__mock.d.store=false;refresh()');
    await sleep(100);
    await tap(doing('packs'));
    await sleep(100);
    check((await js(`document.querySelector('#sheet').textContent`)).includes('没有存储权限'), '没有存储权限时说清楚，不说成“没找到文件”');
    await shot('sheet-files-perm');
    await tap(doing('perm'));
    await js('refresh()');
    await sleep(400);
    check(await js(`!!document.querySelector('#sheet [data-do^=import]')`), '允许以后文件自己列出来');
    await js('goBack()');
    await tap(doing('phone:in'));
    await sleep(300);
    check(await js(`document.querySelector('#sheet h2').textContent`) === '手机传入' && /网页/.test(await text('#sheet .qr')) && !await js(`!!document.querySelector('.qrs')`), '往车机传声音：一个码，打开网页');
    await shot('sheet-phone-in');
    await tap('#sheet .x');
    await sleep(200);
    check(!await js('__mock.d.up.on'), '关掉弹层就关掉传输服务');
    await tap('[data-tab=talk]');
    await tap('.ph [data-do=phone]');
    await sleep(300);
    check(/安装手机端 1\.8\.0/.test(await text('#sheet .body')) && await js(`document.querySelectorAll('.qrs .qr').length`) === 2 && /192\.168\.43\.1/.test(await text('.qrs')) && /GitHub/.test(await text('.qrs')), '手机当话筒：写明是哪一版，连着热点的、没连热点的各扫一个码');
    await shot('sheet-phone');
    await tap(doing('phoneNext'));
    await sleep(300);
    check(/172\.16\.11\.99/.test(await text('.qrs')), '扫了打不开，能换一个地址');
    await tap('#sheet .x');
    await sleep(200);
    check(!await js('__mock.d.up.on'), '关掉弹层，网页也关掉');
  },
  async song() {
    const tabs = () => js(`[].filter.call(document.querySelectorAll('#rail [data-tab]'),function(b){return b.offsetWidth}).map(function(b){return b.textContent}).join()`);
    const side = () => text('.where .cur'), name = n => `.songs .item:nth-of-type(${n})>button:not(.ad)`, plus = n => `.songs .item:nth-of-type(${n})>.ad`, m = k => js('__mock.d.music.' + k), pull = () => js('refresh();songPull(false)');
    await js('refresh()');
    check(await till(`document.querySelectorAll('#rail [data-tab]').length===6`) && (await tabs()).split(',').length === 6 && !await js('S.music'), '左边六页都在，歌默认在车内放');
    /* ---- 车内：手机当话筒 ---- */
    await tap('[data-tab=song]');
    check(await till(`document.querySelectorAll('.songs .item').length>5`) && await side() === '车内' && !await js(`!!document.querySelector('#mic')`) && /当话筒唱/.test(await text('.crew')), '没有手机时说明怎么连；车内没有「开麦唱」');
    await shot('sing-none');
    await tap(doing('phone'));
    check(await till(`!!document.querySelector('#sheet .qrs')`), '能直接看手机端的二维码');
    await js('closeSheet()');
    await tap(name(2));
    check(await till(`M.playing&&M.out==='in'`) && await m('playing') && await till(`/dry/.test(document.querySelector('#stop').className)`), '不用确认就能放，左下角不是车外有声音的橙色');
    await js(`__mock.join('小米 14 Ultra',118)`);
    await pull();
    check(await till(`document.querySelectorAll('.crew .singer').length===2`) && /晚 0\.12 秒/.test(await text('.crew')) && /还能连 3 部/.test(await text('.crew')), '接上一部手机：名字、晚多少、还能连几部');
    await shot('sing-one');
    await js(`__mock.join('后排的 iPad 不是手机名字很长很长很长',96);__mock.join('Mate 60');__mock.join('妈妈的手机',143);__mock.d.sing.mics[1].on=true;__mock.d.sing.mics[3].hot=true`);
    await pull();
    check(await till(`document.querySelectorAll('.crew .singer').length===4`) && await js(`document.querySelectorAll('.crew .singer.on').length`) === 1 && /有啸叫/.test(await text('.crew')) && !/还能连/.test(await text('.crew')), '四部都接上：谁在唱亮着，啸叫的写明');
    await shot('sing-four');
    await tap('.crew .singer button', 2);
    check(await till(`document.querySelectorAll('.crew .singer:not(.free)').length===3`) && await js('__mock.d.sing.mics.length') === 3, '点叉关掉一支');
    for (const [k, v] of [['k_song', 5], ['k_vol', 9], ['k_echo', 2]]) {
      const [x0, y0, w] = await js(`(function(r){return [r.left,r.top+r.height/2,r.width]})(document.querySelector('[data-lvl=${k}]').getBoundingClientRect())`);
      await touch('touchStart', x0 + w * v / 10, y0);
      await touch('touchEnd');
      await sleep(60);
    }
    check(await js(`[__mock.d.sing.song,__mock.d.sing.vol,__mock.d.sing.echo].join()`) === '5,9,2' && !await js(`!!document.querySelector('.desk .lvl.hot')`), '伴奏、人声、混响分开调；车里的不提醒伤喇叭');
    await tap(name(2));
    check(await till(`/K 歌话筒开着/.test(document.querySelector('#stop').textContent)`) && !await m('playing'), '再点一下歌名就停，左下角写着话筒还开着');
    await tap('#stop');
    check(await till('__mock.d.sing.mics.length===0') && await till(`/当话筒唱/.test(document.querySelector('.crew').textContent)`), '点停止，话筒都关掉');
    /* ---- 点歌 ---- */
    await tap(plus(1));
    await tap(plus(4));
    check(await till(`document.querySelectorAll('.songs .ad b').length===2`) && await js(`[].map.call(document.querySelectorAll('.songs .ad b'),function(e){return e.textContent}).join()`) === '1,2' && String(await m('wait')) === 'm0,m3', '加号点歌，写着排第几');
    await tap(plus(4));
    check(/已经点过了，排在第 2 首/.test(await text('#toast')) && (await m('wait')).length === 2, '点过的不会再排一遍');
    await tap(doing('shelf:wait'));
    check(await till(`document.querySelectorAll('.songs .item').length===2`) && /已点 2/.test(await text('.songs header')), '已点的歌单独一栏');
    await shot('song-wait');
    await tap(doing('songTop:m3'));
    check(await till(`/落日飞车去看海/.test(document.querySelector('.songs .item').textContent)`) && String(await m('wait')) === 'm3,m0', '能挪到最前面');
    await tap(doing('song:1'));
    check(await till(`__mock.d.music.track.id==='m3'`) && String(await m('wait')) === 'm0', '切歌先放点了的');
    await tap(doing('songDrop:m0'));
    check(await till(`/还没有点歌/.test(document.querySelector('.songs').textContent)`) && !(await m('wait')).length, '点了的能取消');
    await tap(doing('shelf:all'));
    await tap(doing('pickSheet'));
    await sleep(700);
    await tap(doing('abc:G'));
    await tap(doing('abc:L'));
    check(await js(`document.querySelector('#songQ').value`) === 'GL' && await js(`document.querySelectorAll('.hits .item').length`) === 1 && /公路向西/.test(await text('.hits')), '点歌：按拼音首字母找');
    await shot('song-pick');
    await js(`(function(){var e=document.querySelector('#songQ');e.value='老友';e.dispatchEvent(new Event('input',{bubbles:true}))})()`);
    check(await js(`document.querySelectorAll('.hits .item').length`) === 1 && /篝火旁边/.test(await text('.hits')), '也能按歌手找');
    await tap('.hits .item>button');
    check(await till(`/已点/.test(document.querySelector('#toast').textContent)`) && String(await m('wait')) === 'm2' && await js('sheetKind') === 'pick', '点名字是排队，页面不关，接着点下一首');
    await tap(doing('pickNow:m2'));
    check(await till(`__mock.d.music.track.id==='m2'&&!sheetPaint`) && !(await m('wait')).length, '三角是马上唱');
    /* ---- 原唱、伴奏、升降调 ---- */
    await tap(doing('cut:1'));
    check(await till('M.cut') && await m('cut') && /再点一下「伴奏」换一种/.test(await text('#toast')), '去原唱，提示不行时怎么办');
    await js('__mock.d.music.voices=2;songPull(false)');
    await till('M.voices===2');
    await tap(doing('cut:1'));
    await sleep(700);
    check(await js(`document.querySelectorAll('.ways button').length`) === 5 && /消人声/.test(await text('.ways .cur')), '五种去原唱的办法，带两条声音的才有后两种');
    await shot('song-ways');
    await tap(doing('songWay:3'));
    check(await till(`__mock.d.music.way===3&&/第 2 条声音/.test(document.querySelector('.ways .cur').textContent)`), '换一种，马上起作用');
    await js('closeSheet()');
    for (let i = 0; i < 3; i++) await tap(doing('keyBy:1'));
    check(await till(`__mock.d.music.key===3`) && /\+3/.test(await text('.pitch')), '升三个半音');
    await tap(doing('keyBy:0'));
    check(await till(`__mock.d.music.key===0`) && /原调/.test(await text('.pitch')), '点中间回到原调');
    /* ---- 大屏 ---- */
    await js(`api('music/play',{id:'m3'});api('music/seek',{ms:9000});songPull(false)`);
    await till(`M.track.id==='m3'&&LY.id==='m3'`);
    await tap(doing('big'));
    check(await till(`document.querySelector('.film.see .words .cur')`) && /我们一路向着光/.test(await text('.film .cur')) && await js('__mock.d.stage.on') && await js(`getComputedStyle(document.querySelector('.film')).backgroundColor`) === 'rgba(0, 0, 0, 0)', '大屏：MV 的地方是透的，歌词压在下面，唱到哪句亮哪句');
    await shot('song-big');
    await js('__mock.d.stage.drive=true;songPull(false)');
    check(await till(`/开车时不显示画面和歌词/.test(document.querySelector('.film').textContent)`) && !await js(`!!document.querySelector('.film.see,.words')`) && await m('playing'), '开着车：画面和歌词都收起来，声音照放');
    await shot('song-drive');
    await js('__mock.d.stage.drive=false;songPull(false)');
    await tap('#show ' + doing('song:1'));
    check(await till(`/没有歌词/.test(document.querySelector('.film').textContent)`), '没有画面也没有歌词的，写清楚');
    check(await js('goBack()') === true && !await js('big') && !await js('__mock.d.stage.on'), '按返回退出大屏，画面也撤掉');
    /* ---- 换到车外 ---- */
    await tap(doing('where:out'));
    await sleep(700);
    check(/音量不宜过高，时间不宜过长，否则会损伤喇叭/.test(await text('#sheet')) && /歌和人声只从车外喇叭出来/.test(await text('#sheet')) && /现在响满 30 秒会停，放整首歌要先在「设置 → 车外喇叭」调高时长上限/.test(await text('#sheet')) && !await js('S.music'), '换到车外，先说清楚会伤喇叭、默认多久会停');
    await tap(doing('close'));
    check(await side() === '车内', '取消就还是车内');
    await tap('[data-tab=setup]');
    await tap(doing('page:horn'));
    await shot('music-off');
    await tap(doing('music:1'));
    await sleep(700);
    await shot('sheet-music');
    const b = await js(`[].map.call(document.querySelectorAll('#sheet .foot button'),function(e){return [e.textContent,e.getBoundingClientRect().left]})`);
    check(b.map(x => x[0]).join() === '取消,换到车外' && b[0][1] < b[1][1] && !await js('S.music'), '打开前先说清楚会伤喇叭，再点一次才算');
    await tap(doing('close'));
    check(!await js('__mock.d.set.music_on'), '不打开就还是关着');
    check(/需要确认/.test(await js(`__mock.api.settings({music_on:true}).error`)), '没确认过，原生也不让开');
    await js('__mock.d.music.playing=true');
    await tap(doing('music:1'));
    await sleep(700);
    await tap(doing('hornGo'));
    check(await till('S.music') && await m('playing') && !await js('__mock.d.said.song'), '确认以后才换过去，歌接着放');
    await shot('music-on');
    await tap('[data-tab=song]');
    check(await till(`(document.querySelector('.where .cur')||{}).textContent==='车外'`) && await js(`!!document.querySelector('#mic')&&!document.querySelector('.crew')`), '车外：有「开麦唱」，用车机的麦克风');
    await tap(doing('songToggle'));
    check(await till('!M.playing') && /先放歌，再开麦/.test(await text('#mic')), '歌停着时说明先放歌');
    await shot('song-idle');
    await js('__mock.d.store=false;refresh()');
    check(await till(`!!document.querySelector('.songs .perm [data-do=perm]')`), '没有存储权限时说一声');
    await shot('song-perm');
    await tap(doing('perm'));
    await js('refresh()');
    check(await till(`!document.querySelector('.songs .perm [data-do=perm]')`), '允许以后歌单里的提示消失');
    await tap(name(2));
    check(await till(`M.playing&&M.out==='on'&&/车外播放中/.test(document.querySelector('.times').textContent)`), '点歌就放，写着车外在响');
    await tap('#mic');
    check(await till(`__mock.d.talk.on&&__mock.d.talk.kind==='sing'`) && await m('playing') && await till(`/麦克风开着/.test(document.querySelector('#mic').textContent)`), '歌放着的同时开麦');
    await sleep(1500);
    await shot('song-sing');
    await tap('#mic');
    await js(`__mock.join('小米 14 Ultra',118);__mock.join('Mate 60',96);__mock.d.sing.mics[0].far=__mock.d.sing.mics[0].on=true`);
    await pull();
    check(await till(`document.querySelectorAll('.desk.both .singer:not(.free)').length===2`) && await js(`document.querySelectorAll('.singer.on.far').length`) === 1 && /在车里/.test(await js(`document.querySelectorAll('.singer')[1].textContent`)) && await js(`!!document.querySelector('[data-lvl=k_vol]')`), '手机当话筒也从车外出来；还没从车外出来的写明在车里');
    await shot('song-both');
    const [x, y] = await at('.bar');
    await touch('touchStart', x, y);
    await touch('touchMove', x + 200, y);
    await touch('touchEnd');
    await sleep(100);
    check(Math.abs(await m('pos') / 218000 - 0.5) > 0.05, '拖动进度');
    await js(`api('settings',{music_on:false}).then(refresh)`);
    check(await till(`(document.querySelector('.where .cur')||{}).textContent==='车内'&&!!document.querySelector('.crew')`) && await js('tab') === 'song' && await m('playing') && await m('pos') > 1000, '在手机上换回车内：歌接着放，不从头来');
    await tap('#stop');
    check(await till('!__mock.d.music.playing'), '左下角停止也停歌');
    await tap(doing('where:out'));
    await sleep(700);
    await tap(doing('hornSkip'));
    await tap(doing('hornGo'));
    await till('S.music');
    await tap(doing('where:in'));
    check(await till('!S.music') && !await js(`document.querySelector('#mask').className`), '换回车内不用确认');
    await tap(doing('where:out'));
    check(await till('S.music') && !await js(`document.querySelector('#mask').className`) && await js('__mock.d.said.song&&!__mock.d.said.rev'), '勾了「下次不再提示」，下次直接换');
    await tap(doing('where:in'));
    await till('!S.music');
    /* 车外喇叭还没适配的车：只能在车内 */
    await js('__mock.d.noext=true;refresh()');
    await till('S.noext');
    await tap(doing('where:out'));
    check(/还没适配，只能在车里播放/.test(await text('#toast')) && !await js('sheetPaint'), '车外喇叭还没适配：换不过去，说明原因');
    await js('__mock.d.noext=false;refresh()');
    /* 歌很多 */
    await go('http://127.0.0.1:' + HTTP + '/?bg=0&songs=1000', '[data-tab]');
    await tap('[data-tab=song]');
    check(await till(`document.querySelectorAll('.songs .item').length===120`), '一千首歌：先画 120 首');
    await js(`(function(){var e=document.querySelector('.songs .scroll');e.scrollTop=e.scrollHeight})()`);
    check(await till(`document.querySelectorAll('.songs .item').length===240`), '滑到底接着画');
    await tap(doing('pickSheet'));
    await sleep(700);
    await tap(doing('abc:D'));
    check(await js(`document.querySelectorAll('.hits .item').length`) === 60 && /还有 9\d\d 首，再输入几个字母/.test(await text('.hits')), '找到太多：只列 60 首，请再输入');
    await js('closeSheet()');
  },
  async scene() {
    await tap('[data-tab=scene]');
    await till('C && C.list');
    await tap(doing('scene:ajar'));
    check(await js("!document.querySelector('[data-do^=\"learn:\"]') && document.querySelectorAll('.now>div').length===11"), '默认只读，十一处门窗没有采集按钮');
    await tap(doing('scene:'));
    check(!await js("document.querySelector('[data-do^=\"trial:\"],[data-do=book]')") && await js("__mock.api['scene/learn']({op:'start'}).ok===false&&__mock.api['scene/trial']({on:true}).ok===false"), '默认不开放试车、记忆库和直接采集');
    await tap('[data-tab=setup]'); await tap(doing('page:gen')); await tap(doing('set.debug:1'));
    check(await till('U.debug===true'), '调试模式从通用设置打开');
    await tap('[data-tab=scene]'); await tap(doing('scene:lock'));
    await sleep(300);
    await shot('scene-lock');
    await tap(doing('scene:reverse'));
    await shot('scene-reverse');
    await tap(doing('sceneSound:chime:b04.pcm'));
    await sleep(100);
    check(await js('__mock.of("reverse").sound') === 'chime:b04.pcm' && await js('__mock.d.cabin') === 'chime:b04.pcm', '选声音：选中并在车里放一遍');
    await tap(doing('sceneOn.drive:1'));
    check(await js(`__mock.scene.list.filter(function(x){return x.key==='drive'})[0].on`), '开关场景');
    await tap(doing('sceneTest:drive'));
    await sleep(700);
    check(await js('__mock.d.now && __mock.d.now.kind') === 'scene', '车外试一下');
    await tap('#stop');
    await tap(doing('scene:belt'));
    await shot('scene-belt');
    await tap(doing('sceneTest:belt'));
    await sleep(300);
    check(!await js('__mock.d.now') && await js('S.inside') === '安全带' && await js(`document.querySelector('#stop').className`) === 'live dry', '安全带默认在车里响，左下角能停');
    await tap(doing('sceneOut:1'));
    await sleep(100);
    check(await js('__mock.of("belt").out') === true && !!await js(`document.querySelector('.foot .go')`), '可以改成在车外响');
    await tap(doing('sceneOut:0'));
    await tap(doing('scene:reverse'));
    await tap(doing('sceneOut:0'));
    await sleep(100);
    check(await js('__mock.of("reverse").out') === false && /循环响，最多 90 秒/.test(await text('.detail .top')) && /车里试一下/.test(await text('.detail > .foot')), '每个场景都能改成在车里响');
    await tap(doing('sceneOut:1'));
    await tap(doing('scene:off'));
    check(/请带好手机，关好车窗/.test(await text('.detail .tell')) && await text('.detail > .foot .seg .cur') === '车里', '熄火默认在车里响，说清楚原车也有提醒');
    await shot('scene-off');
    await tap(doing('scene:ajar'));
    await sleep(100);
    await shot('scene-ajar');
    check(await js(`document.querySelectorAll('.detail .now>button').length`) === 11 && await text('.detail .now .cur') === '后备箱开着' && !await js(`!!document.querySelector('.detail .top [data-do^="learn:"]')`), '没关好：十一处现在开着还是关着，一处一格');
    await tap(doing('learn:winfl'));
    await shot('sheet-learn-winfl');
    check(/关窗前先看窗边/.test(await text('#sheet')) && /打开主驾车窗/.test(await text('.steps')), '点一格就去识别那一处');
    await tap(doing('learnOp:start'));
    check(await till(`/识别成功，已启用/.test($('#sheet').textContent)`), '车窗也认得出');
    await js('goBack()');
    await sleep(100);
    check(await text(doing('learn:winfl')) === '主驾车窗关着', '认出来就看得到开着还是关着');
    await tap(doing('scene:belt'));
    await tap(doing('learn:belt'));
    await shot('sheet-learn-belt');
    check(!/不用识别/.test(await text('#sheet')) && await text('#sheet .foot .hi') === '开始', '读不到的，直接开始');
    await tap(doing('learnOp:start'));
    await sleep(1300);
    check(/第 [12] 步：(系上安全带|解开)/.test(await text('#sheet')) && !/完成|做完了/.test(await text('#sheet .foot')), '识别：跟着提示做，不用按「完成」');
    await sleep(2900);
    check(await js('__mock.scene.learned.belt') && !await js('__mock.scene.learned.lock') && /识别成功，已启用/.test(await text('#sheet')), '识别安全带信号：两遍对得上就自己用上');
    await tap('#sheet .foot .hi');
    await tap(doing('scene:low'));
    await shot('scene-low');
    await tap(doing('sceneAt:30'));
    await sleep(100);
    check(await js('__mock.of("low").at') === 30, '低电量改成 30%');
    await tap(doing('perm'));
    await js(`api('scene').then(gotScene)`);
    await sleep(100);
    check(!await js(`document.querySelector('.detail [data-do=perm]')`), '允许读电量以后按钮消失');
    await tap(doing('scene:charge'));
    check(/深度睡眠，这时插枪不会响/.test(await text('.detail .scroll')), '充电：说清楚什么时候不响');
    await shot('scene-charge');
    await tap(doing('scene:lock'));
    check(!await js(`!!document.querySelector('.detail .tell')`), '别的场景没有这句');
    await tap(doing('learn:lock'));
    await shot('sheet-learn');
    check(/已经能读到，不用识别/.test(await text('#sheet')) && await text('#sheet .foot .hi') === '不识别', '本来就读得到的，先劝一句');
    await js('__mock.d.nolearn=true');
    await tap(doing('learnOp:start'));
    await sleep(1200);
    await shot('sheet-learn-run');
    await sleep(3000);
    await shot('sheet-learn-maybe');
    check(!await js('__mock.scene.learned.lock') && /比较接近，选一个/.test(await text('#sheet')), '对不上的不自己用，列出来让人选');
    await tap(doing('learnUse:0'));
    await sleep(100);
    check(await js('__mock.scene.learned.lock') && !await js(`document.querySelector('#mask').className`), '选一个用上');
    /* 倒车：认不出挡位的车型上 */
    await js(`__mock.d.nolearn=2;__mock.scene.list.forEach(function(x){if(x.key==='reverse'){x.sig='learn';x.learn='reverse';x.sig_text='无法判断倒挡，需要识别信号'}});api('scene').then(gotScene)`);
    await tap(doing('scene:reverse'));
    check(await text('.detail .top .hi') === '识别倒挡信号' && /无法判断倒挡/.test(await text('.detail .top')), '倒车也有识别按钮，说清楚还没认出倒挡');
    await tap(doing('learn:reverse'));
    check(/踩住刹车，车后不要站人/.test(await text('#sheet')), '识别倒挡：先提醒踩住刹车');
    await shot('sheet-learn-reverse');
    await tap(doing('learnOp:start'));
    await sleep(4100);
    check(/没有识别到/.test(await text('#sheet')) && await js(`!!document.querySelector('[data-do="learnOp:again"]')`), '没认出来，可以再来一次');
    await js('__mock.d.nolearn=0');
    await tap(doing('learnOp:again'));
    await sleep(4100);
    await shot('sheet-learn-done');
    await js('goBack()');
    await sleep(100);
    check(await js('__mock.scene.learned.reverse') && /重新识别倒挡信号/.test(await text('.detail .top')), '识别倒挡信号');
    /* 车辆信号、试车 */
    await tap(doing('scene:'));
    await shot('scene-car');
    check(await text('.detail h1') === '车辆信号' && await js(`document.querySelectorAll('.now>div').length`) === 11 && await js(`document.querySelectorAll('.did').length`) === 4 && await js(`[].every.call(document.querySelectorAll('.did .n'),function(x){return /^(\\d+ 月 \\d+ 日 )?\\d{1,2}:\\d\\d:\\d\\d$/.test(x.textContent)})`), '车辆信号：现在读到什么，最近几点几分认出了什么');
    await tap(doing('trial:1'));
    await sleep(200);
    await shot('scene-trial');
    check(await js('__mock.scene.trial.on') && /试车中，还有 1[45]:/.test(await text('.list .item')) && /结束试车/.test(await text('.detail .top')), '开始试车，看得到还剩多久');
    await tap(doing('mark:刚锁了车'));
    check(await js('__mock.d.marks.join()') === '刚锁了车', '没念出来的，点一下记进日志');
    await tap(doing('trial:0'));
    await tap(doing('pastClear'));
    await sleep(100);
    check(!await js('__mock.scene.trial.on') && !await js(`document.querySelectorAll('.did').length`) && /还没有记录/.test(await text('.detail .scroll')), '结束试车，清掉记录');
    await tap(doing('scene:hazard'));
    await tap(doing('sceneSound:lib:s2'));
    check(await till('__mock.of("hazard").sound==="lib:s2" && __mock.of("hazard").loop') && /关灯即停，20 秒后放慢，最多 3 分钟/.test(await text('.detail .top')), '双闪用上传声音也默认循环，写明最多响多久');
    await shot('scene-hazard');
    await tap(doing('sceneLoop:0'));
    check(await till('!__mock.of("hazard").loop') && /响一次/.test(await text('.detail > .foot')), '关闭循环就只响一次');
    await tap(doing('sceneLoop:1'));
    check(await till('__mock.of("hazard").loop && __mock.of("hazard").sound==="lib:s2"'), '恢复双闪循环，保留上传声音');
  },
  /* 最近说过的 10 句 */
  /* 每个场景都能识别；电量照着数去找；认准的进记忆库 */
  /* 长按排一排：首页的常用句、场景能挑的声音 */
  async jig() {
    const on = () => js(`document.body.dataset.jigging||''`), cell = ref => `.cell[data-ref="${ref}"]`, order = box => js(`jigRefs(document.querySelector('${box}'))`), seen = sel => js(`(function(){var e=document.querySelector(${JSON.stringify(sel)});return !!e&&e.offsetWidth>0})()`);
    /** 按住一块不放，到它真的晃起来为止（已经在排了，就是等它能拖）。数着毫秒松手的话，机器一慢就松早了 */
    const hold = async sel => { const p = await at(sel); await touch('touchStart', p[0], p[1]); await till('!!JIG.drag'); await sleep(60); return p; };
    const slide = async (a, b) => { for (let i = 1; i <= 10; i++) { await touch('touchMove', a[0] + (b[0] - a[0]) * i / 10, a[1] + (b[1] - a[1]) * i / 10); await sleep(25); } await sleep(120); await drawn(); };
    const drop = async () => { await touch('touchEnd'); await till('!JIG.drag'); await sleep(200); };
    const all = 'say:thanks,say:sorry,say:after_you,say:excuse,say:beam,say:light,say:move,say:reverse';

    await hold(cell('say:sorry'));
    check(await on() === 'home' && await seen('.ex.del') && await seen('.ex.swp') && await js('getComputedStyle(document.querySelector(".cell:not(.up) .in")).animationName') !== 'none', '首页的常用句长按：都晃起来，角上露出换、拿掉');
    await shot('jig-home');
    await js(`document.querySelectorAll('.quick .swp')[5].click();document.querySelectorAll('.quick .del')[3].click()`);
    await drop();
    check(!await js('__mock.d.now') && !await js('sheetPaint') && await on() === 'home' && await js('__mock.d.quick') === all, '松手还在排，不会顺带播出去、点到别的按钮，顺序也没动');
    await tap(cell('say:excuse') + ' .say');
    check(!await js('__mock.d.now') && await on() === 'home', '排的时候点方块，不播');
    let a = await hold(cell('say:thanks')), b = await at(cell('say:light'));
    await slide(a, b);
    check(await js(`document.querySelector('.cell.up').dataset.ref`) === 'say:thanks' && (await order('.quick')).join() === 'say:sorry,say:after_you,say:excuse,say:beam,say:light,say:thanks,say:move,say:reverse', '按住拖到第六个，后面的往前补');
    const [tx, ty] = await js(`(function(){var r=document.querySelector('.cell.up').getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2]})()`);
    check(Math.abs(tx - b[0]) < 6 && Math.abs(ty - b[1]) < 6, '拖着的那块跟着手指');
    await shot('jig-drag');
    await drop();
    check(await js('__mock.d.quick') === 'say:sorry,say:after_you,say:excuse,say:beam,say:light,say:thanks,say:move,say:reverse' && !await js(`document.querySelector('.cell.up')`), '松手就记下新的顺序');
    a = await hold(cell('say:thanks'));
    await slide(a, [a[0] - W * 0.6, a[1] - HH * 0.9]);
    await drop();
    check(await js('__mock.d.quick') === all, '拖到最前面外头去，就排第一个');
    await tap(cell('say:beam') + ' .del');
    check(await js('__mock.d.quick') === all.replace('say:beam,', '') && await js(`document.querySelectorAll('.quick .cell').length`) === 7 && await seen('.quick .add'), '右上角拿掉一个，空出来的地方能再加');
    await tap(cell('say:sorry') + ' .swp');
    check(await js('!!sheetPaint') && !await js(`!!document.querySelector('[data-do="jigTake:say:thanks"]')`) && await js(`!!document.querySelector('[data-do="jigTake:say:beam"]')`), '左上角换一个：列出能挑的，已经摆着的不再列');
    await till(`document.querySelectorAll('[data-do^="jigTake:chime:"]').length>20`);
    await shot('jig-pick');
    const chime = await js(`document.querySelector('[data-do^="jigTake:chime:"]').dataset.do.slice(8)`);
    await tap(doing('jigTake:' + chime));
    check((await js('__mock.d.quick')).split(',')[1] === chime && await on() === 'home' && (await text(cell(chime))).length > 1, '换成一个提示音，还在原来的位置');
    await tap('.quick .add');
    await tap(doing('jigTake:say:beam'));
    check((await js('__mock.d.quick')).split(',')[7] === 'say:beam' && !await js(`document.querySelector('.quick .add')`), '再加一个，满八个就不能加了');
    await tap('.home .tip');
    check(await on() === '' && !await seen('.ex.del') && await seen('.home .mode .seg'), '点空白处就排完了');
    await tap('.quick .say', 1);
    await sleep(300);
    check(await js('__mock.d.now.id') === chime, '换上的提示音点一下就播');
    /* 声音放完，界面要重画。正赶上手指按着的那半秒，不能把手指底下那块换掉 */
    const ring = `!!document.querySelector('.quick .play')`;
    await till(ring);
    a = await at(cell('say:move'));
    await touch('touchStart', a[0], a[1]); await sleep(150); await js('__mock.d.now=null;refresh()');
    check(await till('!!JIG.drag'), '按着的时候声音正好放完，长按照样认');
    await drop();
    check(!await js(ring) && await on() === 'home', '放下手，放完的样子也补上了');
    await tap(doing('jigEnd'));
    await hold(cell('say:move'));
    await drop();
    check(await js('goBack()') === true && await on() === '', '按返回也是排完了');
    await hold(cell('say:move'));
    await drop();
    await tap(doing('jigEnd'));
    check(await on() === '', '点「完成」');
    let p = await at('.quick .say', 3);
    await touch('touchStart', p[0], p[1]); await sleep(100); await touch('touchMove', p[0] + 160, p[1]); await sleep(600); await touch('touchEnd'); await sleep(200);
    check(await on() === '', '手指滑开了就不算长按');

    /* 场景 */
    await tap('[data-tab=scene]');
    await sleep(500);
    await tap(doing('scene:unlock'));
    const CH = '.pick[data-set=chime]', SAY = '.pick[data-set=say]', deck = () => js('__mock.scene.deck'), was = await order(CH), sound = k => js(`__mock.scene.list.filter(function(x){return x.key==='${k}'})[0].sound`);
    check(await js(`document.querySelector('${CH}>button').dataset.do`) === 'sceneSound:default', '默认提示音排最前，不能拿掉');
    await hold(cell(was[1]));
    check(await on() === 'scene' && await seen('.detail > .foot .tip'), '场景里的声音长按也晃起来');
    await shot('jig-scene');
    await drop();
    check(await sound('unlock') === 'default' && !await js('__mock.d.now'), '长按不会顺带选上、也不响');
    a = await hold(cell(was[0])); b = await at(cell(was[2]));
    await slide(a, b);
    await drop();
    check((await deck()).chime.slice(0, 3).join() === [was[1], was[2], was[0]].join(), '拖动换位置，记在车机上');
    await tap(cell(was[1]) + ' .del');
    check((await deck()).gone.join() === was[1] && (await order(CH)).indexOf(was[1]) < 0, '拿掉一个');
    await tap(cell(was[2]) + ' .swp');
    await tap(doing('jigTake:say:thanks'));
    check((await deck()).chime[0] === 'say:thanks' && !await js(`!!document.querySelector('${SAY} ${cell('say:thanks')}')`), '提示音换成一句行车语：摆到这一格，原来那组里就不再有');
    p = await at(cell(was[4]));
    await touch('touchStart', p[0], p[1]); await sleep(30); await touch('touchMove', p[0], p[1] - 90); await sleep(300);
    check(!await js('JIG.drag') && !await js('JIG.wait'), '排的时候一滑就走，是滚动，不是拖');
    await touch('touchEnd');
    await sleep(200);
    await js(`document.querySelector('.detail .scroll').scrollTop=0`);
    a = await hold(cell(was[4]));
    await slide(a, [a[0], HH - 190]);
    check(await till(`document.querySelector('.detail .scroll').scrollTop>100`), '拖到最下边，列表自己往下滚');
    await drop();
    await tap(doing('jigEnd'));
    await tap(doing('scene:door'));
    check((await order(CH))[0] === 'say:thanks' && (await order(CH)).indexOf(was[1]) < 0, '别的场景看到的也是这样排');
    await tap(cell('say:thanks') + ' button');
    await sleep(300);
    check(await sound('door') === 'say:thanks', '平时点一下还是选上');
    await js('__mock.d.now=null;refresh()');
    await hold(cell('say:thanks'));
    await drop();
    await tap(cell('say:thanks') + ' .del');
    await sleep(300);
    check(await sound('door') === 'default' && /已换回默认提示音/.test(await text('#toast')), '拿掉的正用着：换回默认提示音，说一声');
    await tap(doing('jigBack'));
    check(Object.keys(await deck()).length === 0 && (await order(CH)).join() === was.join(), '全部还原');
    await js(`Do.sceneSound('${was[3]}')`);
    await sleep(300);
    await tap(cell(was[3]) + ' .swp');
    await tap(doing('jigTake:say:bye'));
    await sleep(300);
    check(await sound('door') === 'say:bye' && (await order(CH))[3] === 'say:bye', '换掉的正用着：跟着换成新的');
    await tap(doing('jigBack'));
    await tap('[data-tab=talk]');
    check(await on() === '', '换到别的页，就算排完了');
    await js(`__mock.d.now=null;__mock.d.quick='${all}';Do.sceneSound&&refresh()`);
  },
  /* 首页的卡片：换位置、改宽窄、铺满、记得住 */
  async home() {
    const {card, on, at0, where, full, settle, haul, pull, cols, back} = homeKit();
    check(await cols() === 'stage | mode+ph/quick/vol+last+fx' && !await full(), '刚装好：喊话键在左，其余在右，铺满 ' + await full());
    check(await js(at0) === '', '没动过就不存');
    /* 怎么进去 */
    let [x, y] = await at(card('last'));
    await touch('touchStart', x, y);
    check(await till(`document.body.dataset.jigging==='home'`), '长按小卡片，也开始排');
    await touch('touchEnd');
    await settle();
    check(!await js('sheetPaint') && await on() === 'home' && await js(at0) === '', '松手不会顺带点开它，也没挪动');
    check(!await full(), '上面多一条说明，下面照样铺满 ' + await full());
    await shot('home-edit');
    await tap(card('stage'));
    check(!await js('__mock.d.talk.on') && await on() === 'home', '排的时候按喊话键不会喊出去');
    [x, y] = await at(card('stage'));
    await touch('touchStart', x, y); await sleep(500);
    check(!await js('__mock.d.talk.on') && await js('!!HM.drag'), '按住就是拎起来');
    await touch('touchEnd');
    await settle();
    check(await cols() === 'stage | mode+ph/quick/vol+last+fx' && await js(at0) === '', '没拖走就放回原处');

    /* 喊话键搬到最右边 */
    const was = await where('stage');
    await haul(card('stage') + ' .grab', 0.985, 0.5, async () => { check(await js(`!document.querySelector('.spot').hidden`), '拖着的时候看得到会放到哪'); await shot('home-drag'); });
    check(await cols() === 'mode+ph/quick/vol+last+fx | stage' && !await full(), '喊话键拖到最右边，单独一列 ' + await full());
    const now = await where('stage');
    check(Math.abs(now.w - was.w) < 0.05 && now.x > 12, '宽窄还是原来的');
    check(/"stage"/.test(await js(at0)) && JSON.parse(await js(at0)).cols.length === 2, '记在车机上');
    await tap(doing('jigEnd'));
    await settle();
    check(await on() === '' && !await full() && !await js(`document.querySelectorAll('.knob').length`), '点「完成」，还是铺满的 ' + await full());
    await shot('home-right');
    const saved = await js(at0), base = 'http://127.0.0.1:' + HTTP + '/?bg=0';
    await go(base + '&home=' + encodeURIComponent(saved), '#stage');
    await sleep(700);
    check(await cols() === 'mode+ph/quick/vol+last+fx | stage' && !await full(), '重新打开还是这样');
    /* 搬到右边以后，喊话照旧 */
    [x, y] = await at('#stage');
    await touch('touchStart', x, y); await sleep(500);
    check(await js('__mock.d.talk.on') && x > W * 0.6, '右边的喊话键照样能按');
    for (let i = 1; i <= 8; i++) await touch('touchMove', x - i * 110, y);
    await sleep(100);
    check(/取消/.test(await text('#stage h1')), '往左滑开也是不播');
    await touch('touchEnd');
    await sleep(300);
    check(!await js('__mock.d.now'), '滑开松手，没有播');
    await js(`__mock.say('已连续响 10 秒。最多连续响 30 秒，建议停一会儿', true);refresh()`);
    await sleep(300);
    check(await js(`document.querySelector('#toast').getBoundingClientRect().right<=document.querySelector('#stage').getBoundingClientRect().left&&document.querySelector('#toast').getBoundingClientRect().left>=document.querySelector('#rail').getBoundingClientRect().right`), '黄色气泡换到左边，不挡喊话键');
    await shot('home-right-toast');
    await go(base + '&new=1&home=' + encodeURIComponent(saved), '#stage');
    await till('!!sheetPaint');
    await sleep(700);
    check(await js(`document.querySelector('#mask').className==='show half'&&document.querySelector('#mask').getBoundingClientRect().right<=document.querySelector('#stage').getBoundingClientRect().left+1`), '「有新版」也弹在左边，喊话键能按');
    await shot('home-right-update');

    /* 改宽窄 */
    await go(base, '#stage');
    await sleep(500);
    await js('Do.homeEdit()');
    await settle();
    check(await on() === 'home', '设置里点「调整」也能进来');
    const px = await js('unit()'), s0 = await where('stage'), q0 = await where('quick');
    await pull('c:1', 3 * px);
    const s1 = await where('stage'), q1 = await where('quick');
    check(Math.abs(s1.w - s0.w - 3) < 0.06 && Math.abs(q0.w - q1.w - 3) < 0.06 && !await full(), '拖列中间的竖条：一边宽多少，另一边窄多少 ' + await full());
    await pull('c:1', -20 * px);
    check(Math.abs((await where('stage')).w - 5.4) < 0.05 && !await full(), '最窄到还能按为止 ' + await full());
    await shot('home-narrow');
    await pull('c:1', 20 * px);
    check((await where('quick')).w > 3.9 && !await full(), '另一边也一样 ' + await full());
    await back();
    check(await js(at0) === '' && await cols() === 'stage | mode+ph/quick/vol+last+fx', '恢复默认布局');
    const v0 = await where('vol');
    await pull('r:1:2:1', -1.5 * px);
    check(Math.abs(v0.w - (await where('vol')).w - 1.5) < 0.06 && !await full(), '一行里的卡片也能改宽窄 ' + await full());
    const wide = ref => js(`document.querySelector('.cell[data-ref="${ref}"]').offsetWidth/unit()`), t0 = await wide('say:thanks'), t1 = await wide('say:sorry');
    await pull('t:0:1', 1.2 * px);
    check(Math.abs(await wide('say:thanks') - t0 - 1.2) < 0.06 && Math.abs(t1 - await wide('say:sorry') - 1.2) < 0.06 && !await full(), '常用句也能一块宽一块窄 ' + await full());
    check(JSON.parse(await js(at0)).tiles['say:thanks'] > 1.2, '句子的宽窄也记下了');
    await shot('home-tiles');
    /* 宽窄不一样的句子换位置，不会来回跳 */
    const order = () => js(`jigRefs(document.querySelector('.quick')).join()`), first = await order();
    [x, y] = await at('.cell[data-ref="say:sorry"]');
    await touch('touchStart', x, y); await till('!!JIG.drag');
    const [ex, ey] = await js(`(function(){var r=document.querySelector('.cell[data-ref="say:thanks"]').getBoundingClientRect();return [r.left+r.width*0.3,r.top+r.height/2]})()`), seen = [];
    for (let i = 1; i <= 10; i++) { await touch('touchMove', x + (ex - x) * i / 10, y + (ey - y) * i / 10); await sleep(30); }
    for (let i = 0; i < 8; i++) { seen.push(await order()); await sleep(40); }
    check(new Set(seen).size === 1 && seen[0] !== first && seen[0].startsWith('say:sorry,say:thanks'), '窄的盖到宽的上面，换一次就停住');
    await touch('touchEnd');
    await till('!JIG.drag');
    await settle();
    check((await js('__mock.d.quick')).startsWith('say:sorry,say:thanks') && await wide('say:thanks') > await wide('say:sorry') + 1 && !await full(), '换了位置，各自还是原来的宽窄 ' + await full());
    await back();
    await js(`__mock.d.quick='say:thanks,say:sorry,say:after_you,say:excuse,say:beam';refresh()`);
    await settle();
    check(!await full() && await js(`document.querySelectorAll('.quick>*').length`) === 6, '只放五句：连着「再挑几句」一起铺满 ' + await full());
    await shot('home-five');
    await js(`__mock.d.quick='';refresh()`);
    await settle();
    check(!await full(), '一句都不放，也铺满 ' + await full());
    await js(`__mock.d.quick='say:thanks,say:sorry,say:after_you,say:excuse,say:beam,say:light,say:move,say:reverse';refresh()`);
    await settle();
  },
  /* 首页的卡片换各种摆法，每一种都要铺满 */
  async lay() {
    const {card, on, at0, all, full, settle, haul, cols, back} = homeKit();
    const base = 'http://127.0.0.1:' + HTTP + '/?bg=0';
    let x, y;
    await js('Do.homeEdit()');
    await settle();
    /* 别的摆法，各看一眼 */
    await haul(card('stage') + ' .grab', 0.3, 0.5);
    check(await cols() === 'mode+ph/stage+quick/vol+last+fx' && !await full(), '和常用句并排，上下各一条 ' + await full());
    await shot('home-row');
    await haul(card('stage') + ' .grab', 0.5, 0.2);
    check(await cols() === 'mode+ph/stage+quick/vol+last+fx' && !await full(), '上下叠着太矮，放不下，就还是并排 ' + await cols());
    await back();
    await haul(card('vol') + ' .grab', 0.2, 0.97);
    check(await cols() === 'stage/vol | mode+ph/quick/last+fx' && !await full(), '音量放到喊话键下面 ' + await cols() + await full());
    await shot('home-under');
    await haul(card('fx') + ' .grab', 0.99, 0.5);
    check(await cols() === 'stage/vol | mode+ph/quick/last | fx' && !await full(), '单独一列的小卡片，从上到下占满 ' + await cols() + await full());
    await haul(card('last') + ' .grab', 0.95, 0.9);
    check(!await full(), '一列里全是小卡片，平分 ' + await cols() + await full());
    await shot('home-three');
    await tap(doing('jigEnd'));
    await settle();
    await shot('home-three-done');
    /* 乱拖一通：每次都得铺满，卡片一张不少 */
    await js('Do.homeEdit()');
    await settle();
    let bad = '', n = 7;
    const rnd = k => { n = n * 1103515245 + 12345 & 0x7fffffff; return n / 0x7fffffff * k; };
    for (let i = 0; i < 22 && !bad; i++) {
      const id = all[Math.floor(rnd(7))], X = rnd(1), Y = rnd(1);
      await haul(card(id) + ' .grab', X, Y);
      bad = await full();
      if ((await js(`Object.keys(HM.R.card).sort().join()`)) !== all.slice().sort().join() || !await js('homeFits(HM.L)')) bad += '少了卡片或者太小';
      if (bad) bad = [id, X.toFixed(2), Y.toFixed(2), await cols(), bad].join(' ');
      if (i % 7 === 6) await shot('home-any-' + i);
    }
    check(!bad, '随便拖 22 次，次次铺满 ' + bad);
    const many = await js(at0);
    await go(base + '&home=' + encodeURIComponent(many), '#stage');
    await sleep(500);
    check(!await full() && await js('HM.text===homeText(HM.L)'), '存下来再读，一样');
    for (const s of ['{', '[]', '{"cols":[]}', '{"cols":[[1,[[1,["stage",1]]]]]}', '{"cols":[[1,[[1,["stage",1],["stage",1],["constructor",3]]]]]}', '{"cols":3,"tiles":null}', JSON.stringify({cols: [[1, all.map(id => [1, [id, 'x']])]], tiles: {'say:thanks': -4}})]) {
      await js(`__mock.d.home=${JSON.stringify(s)};refresh()`);
      await settle();
      const f = await full();
      if (f || await js(`Object.keys(HM.R.card).length`) !== 7) bad += s + f;
    }
    check(!bad, '存坏了就用本来的样子，不会白屏 ' + bad);
    await js(`__mock.d.home='';refresh()`);
    /* 拖到一半被系统收走、来了弹窗，都不乱 */
    await js('Do.homeEdit()');
    await settle();
    [x, y] = await at(card('stage') + ' .grab');
    await touch('touchStart', x, y); await sleep(200); await touch('touchMove', x + 900, y); await sleep(200); await touch('touchCancel'); await settle();
    check(await cols() === 'stage | mode+ph/quick/vol+last+fx' && !await js('HM.drag||HM.at') && await js(at0) === '', '拖到一半被系统打断，当没拖过');
    check(await js('goBack()') === true && await on() === '' && !await full(), '按返回，排完了');
    await js('refresh()');
  },
  /* 使用声明：每一版第一次打开都弹，排在引导和更新的前面，看过就不再出来 */
  async notice() {
    const base = 'http://127.0.0.1:' + HTTP + '/?bg=0', kind = () => js('sheetKind'), body = () => text('#sheet .body');
    check(await kind() === '', '这一版看过的不再出来');
    await go(base + '&notice=1&guide=1&new=1', '#sheet .nt'); await sleep(300); await shot('notice');
    const s = await body();
    check(/免费分享的开源软件，严禁一切商业盈利行为。如有任何收费均为侵权行为/.test(s) && await js(`document.querySelector('#sheet .body').textContent.indexOf(AUTHOR.web)>0&&document.querySelector('#sheet .body').textContent.indexOf(AUTHOR.mail)>0`), '写着免费、不许收费，还有作者的主页和邮箱');
    check(/欢迎不同车型的车友测试，在「设置 → 上报问题」提交报告/.test(s), '请其他车型的车友测试、提交报告');
    check(await js(`WORKS.every(function(x){return document.querySelector('#sheet .works').textContent.indexOf(x[0]+x[1])>=0})&&PEOPLE.every(function(p){return document.querySelector('#sheet .works').textContent.indexOf(p)>0})`), '参考的项目和贡献者都列出来');
    const fit = await js(`(function(){var s=document.querySelector('#sheet').getBoundingClientRect(),b=document.querySelector('#sheet .body'),i=document.querySelector('.who img');return s.top>=0&&s.bottom<=innerHeight&&b.scrollHeight<=b.clientHeight+1&&i.naturalWidth===264&&i.offsetWidth>200&&[].every.call(document.querySelectorAll('.who p,.nt .told'),function(e){return e.scrollWidth<=e.clientWidth+1})?'':[s.top,s.bottom,innerHeight,b.scrollHeight,b.clientHeight,i.naturalWidth,i.offsetWidth].join(' ')})()`);
    check(!fit, '一屏放得下，二维码清楚，邮箱没切掉 ' + fit);
    check(!await js('GD.on'), '引导先等着');
    await js(`askWas=S.phone.ask;__mock.d.phone.ask={id:'x1',name:'小米 14',code:'1234'};refresh()`); await sleep(300);
    check(await kind() === 'ask' && !await js('__mock.d.noticed'), '正看着，来了手机配对：先答那个，不算看过');
    await js(`__mock.d.phone.ask=null;refresh()`);
    check(await till(`sheetKind==='notice'`), '答完接着弹');
    await js(`noticeSheet();document.querySelector('#sheet .nt .foot .btn').click()`); await sleep(100);
    check(await kind() === 'notice' && !await js('__mock.d.noticed'), '刚弹出来那一下点不动，免得没看就关了');
    await sleep(700); await tap('#sheet .nt .foot .btn');
    check(await till('__mock.d.noticed&&GD.on'), '点了知道了：记下来，接着是引导');
    await tap(doing('guide:end'));
    check(await till(`sheetKind==='update'`), '最后才问更新');
    /* 作者写给大家的话：换到 2.0 以后弹一次，新装的、更新上来的都弹 */
    const mail = async q => { await go(base + q, '#sheet .ltr'); await sleep(300); }, tight = () => js(`(function(){var s=document.querySelector('#sheet').getBoundingClientRect(),b=document.querySelector('#sheet .body'),w=document.querySelector('.ltr .lt'),f=document.querySelector('.ltr .foot .btn').getBoundingClientRect(),i=[].slice.call(document.querySelectorAll('.ltr img'));return s.top>=0&&s.bottom<=innerHeight&&b.scrollHeight<=b.clientHeight+1&&f.bottom<=s.bottom&&w.scrollHeight>w.clientHeight&&w.scrollWidth<=w.clientWidth+1&&i.length===2&&i.every(function(x){return x.naturalWidth===222&&x.offsetWidth>=222})&&[].every.call(document.querySelectorAll('.ltr .who p'),function(e){return e.scrollWidth<=e.clientWidth+1})?'':[s.top,s.bottom,innerHeight,b.scrollHeight,b.clientHeight,f.bottom,w.scrollHeight,w.clientHeight,i.map(function(x){return x.naturalWidth+'/'+x.offsetWidth})].join(' ')})()`);
    await go(base + '&notice=1&letter=1&guide=1&new=1', '#sheet .nt'); await sleep(800); await tap('#sheet .nt .foot .btn');
    check(await till(`sheetKind==='letter'&&__mock.d.noticed`) && !await js('GD.on'), '看完使用声明，接着是作者写给大家的话');
    await shot('letter'); check(await js(`document.querySelector('#sheet').textContent.indexOf('内测')<0`), '正式版里不提内测');
    check(await js(`LETTER.text.every(function(t){return document.querySelector('.ltw').textContent.indexOf(t.replace(/^\\d+\\. /,''))>=0})`) && await js(`[LOG_HAS,LOG_NOT].every(function(t){return document.querySelector('.ltw').textContent.indexOf(t)>0})`), '全文都在，写明日志里有什么、没有什么');
    const f2 = await tight(); check(!f2, '二维码清楚，按钮不用滑就看得到，只有正文能滑 ' + f2);
    await js(`letterSheet();document.querySelector('#sheet .ltr .foot .btn').click()`); await sleep(100);
    check(await kind() === 'letter' && !await js('__mock.d.lettered'), '刚弹出来那一下点不动');
    await sleep(700); await tap('#sheet .ltr .foot .btn');
    check(await till(`__mock.d.lettered===LETTER.id&&GD.on`), '点了知道了：记下来，接着是引导');
    await tap(doing('guide:end')); check(await till(`sheetKind==='update'`), '最后才问更新');
    await mail('&letter=1&beta=1'); const f3 = await tight(); check(!f3 && /上报问题/.test(await text('#sheet .ltr .para')), '内测版多一句去哪里说问题，也放得下 ' + f3); check(await js(`document.querySelector('.ltr .lt').firstChild.textContent===LETTER.beta&&document.querySelector('.ltr .lt').scrollTop===0`), '内测版最上面写明是内测版本'); await shot('letter-beta');
    await js('goBack();refresh();1'); check(await till('__mock.d.lettered===LETTER.id') && await kind() === '', '按返回键关掉也算看过，这时正好来刷新也不会又弹出来');
    await js('refresh()'); await sleep(200); check(await kind() === '', '关掉以后不再出来');
    await go(base + '&letter=1&moving=1', '#stage'); await sleep(500); check(await kind() === '' && !await js('__mock.d.lettered'), '开着车：先不弹');
    await js('__mock.d.moving=false;refresh()'); check(await till(`sheetKind==='letter'`), '停下来再弹');
    await js(`goBack();go('setup');page='about';V.setup.paint();1`); await sleep(200); await tap(doing('letter')); check(await kind() === 'letter', '「致谢」里随时能再看');
    await mail('&letter=1&theme=light'); await js(`document.querySelector('.ltr .lt').scrollTop=99999`); await sleep(150); await shot('letter-light');
    await go(base + '&notice=1&talking=1', '#stage'); await sleep(500);
    check(await kind() === '' && !await js('__mock.d.noticed'), '正在喊话：先不弹');
    await js('__mock.d.talk.on=false;refresh()');
    check(await till(`sheetKind==='notice'`), '说完了再弹');
    await sleep(700); await js('goBack();refresh();1');
    check(await till('__mock.d.noticed') && await kind() === '', '按返回键关掉也算看过，这时正好来刷新也不会又弹出来');
    await js('refresh()'); await sleep(200); check(await kind() === '', '关掉以后不再出来');
    await go(base + '&notice=1&theme=light', '#sheet .nt'); await sleep(300); await shot('notice-light');
  },
  /* 仪表盘：没打开时和以前一样；要看完说明才能打开；座舱那边一次只露出一页，换走的先留一会儿 */
  async deck() {
    const base = 'http://127.0.0.1:' + HTTP + '/?bg=0', kind = () => js('sheetKind'), line = async t => (await js(`[].map.call(document.querySelectorAll('.detail .line'),function(e){return e.textContent}).join('\\n')`)).includes(t);
    const set = async () => { await js(`go('setup');page='deck';V.setup.paint();1`); await sleep(200); }, frames = () => js(`document.querySelectorAll('iframe').length`), seen = () => js(`[].filter.call(document.querySelectorAll('iframe'),function(f){return getComputedStyle(f).visibility==='visible'}).length`), src = () => js(`DK.frame?DK.frame.getAttribute('src'):''`);
    check(!await js(`document.querySelector('#side').innerHTML+document.querySelector('#decks').innerHTML`) && !await js(`document.body.classList.contains('duo')`) && !await frames(), '没打开：左上角没有多东西，也没有座舱的网页');
    await set();
    await shot('deck-off');
    await tap('.detail .sw');
    check(await kind() === 'deck' && /以原车仪表/.test(await text('#sheet .body')) && /使用者自己承担/.test(await text('#sheet .body')), '打开前先看说明：以原车仪表为准，后果自己承担');
    await shot('deck-terms');
    check(await js(`document.querySelector('[data-do=deckYes]').disabled`) && !await js('__mock.deck.want'), '先等几秒，不能直接点过去');
    const fit = await js(`(function(){var b=document.querySelector('#sheet .body'),s=document.querySelector('#sheet').getBoundingClientRect();return b.scrollHeight<=b.clientHeight+1&&s.top>=0&&s.bottom<=innerHeight?'':[b.scrollHeight,b.clientHeight,s.top,s.bottom].join(' ')})()`);
    check(!fit, '说明一屏看得全 ' + fit);
    await js('deckLeft=1;1');
    check(await till(`!document.querySelector('[data-do=deckYes]').disabled`), '看够时间，按钮亮了');
    await sleep(600); await tap('[data-do=deckYes]');
    check(await till(`__mock.deck.want&&__mock.deck.read&&document.body.classList.contains('duo')&&!sheetPaint`), '点了才打开，左上角多出两格');
    await shot('deck-on');
    await tap(doing('deckSide:deck'));
    check(await till(`tab==='deck'&&DK.frame&&DK.frame.className==='on'`) && /\/web\/panel\.html/.test(await src()), '换到座舱，先看面板');
    await sleep(400); await shot('deck-panel');
    const odd = [];
    for (const p of ['cluster', 'hud', 'eyes', 'set', 'panel']) {
      await tap(`[data-tab="deck:${p}"]`);
      if (!await till(`DK.at==='${p}'&&DK.frame&&DK.frame.className==='on'`) || await seen() !== 1 || await frames() > 4 || !(await src()).includes(p === 'panel' ? 'panel.html' : 'page=' + p)) odd.push(p + ' ' + await src() + ' ' + await seen() + '/' + await frames());
    }
    check(!odd.length, '五页都打得开，一次只露出一页，留着的不超过三页', odd.join('；'));
    await js(`bridge('panel',DK.frame.contentWindow).eyes(JSON.stringify([{slot:'a',seat:'left',x:10,y:20,w:300,h:200}]));1`);
    const eye = await js(`JSON.stringify([__mock.deck.eyes,Math.round(DK.frame.getBoundingClientRect().left*devicePixelRatio)])`).then(JSON.parse);
    check(eye[0].length === 1 && eye[0][0].x === eye[1] + 10 && eye[0][0].w === 300 && eye[0][0].seat === 'left', '摄像头放哪里，按整块屏的位置报给车机', JSON.stringify(eye));
    await js(`Mega.full(true);1`);
    check(await js(`DK.full&&__mock.deck.full&&document.body.classList.contains('whole')`) && await js(`DK.frame.getBoundingClientRect().width>=innerWidth-1`), '面板可以铺满整屏');
    await js('goBack();1');
    check(!await js('DK.full') && await js(`tab==='deck'`), '按返回，先退出整屏');
    await js(`__mock.deck.dead=true;refresh();1`); await sleep(400);
    check(!await text('.dk .down'), '座舱刚没了：先等几秒，不急着说');
    await js(`__mock.deck.worn=true;refresh();1`);
    check(await till(`/没有启动/.test((document.querySelector('.dk .down')||{}).textContent)`), '连着几次没起来：说清楚，数据是空的'); await shot('deck-down');
    await tap('.dk .down ' + doing('deckAgain'));
    check(await till(`__mock.deck.again&&!document.querySelector('.dk .down').textContent`), '能点再试一次');
    await js(`DK.down=1;deckDown();1`); check(/正在再试/.test(await text('.dk .down')), '还没起来：写着正在再试');
    await js(`Object.defineProperty(document,'hidden',{value:true,configurable:true});document.dispatchEvent(new Event('visibilitychange'));delete document.hidden;deckDown();1`);
    check(!await js('document.hidden') && !await text('.dk .down'), '去别的软件待了一阵再回来：座舱正在起来，从头等几秒，不急着说');
    await js(`__mock.deck.dead=false;refresh();1`); check(await till(`!document.querySelector('.dk .down').textContent`), '起来了，提示收掉');
    await js(`deckGo('cluster');1`); await js('goBack();1');
    check(await js(`DK.at`) === 'panel' && !await js('goBack()'), '再按回到面板，再按交还给系统');
    await tap(doing('deckSide:talk'));
    check(await till(`tab==='setup'`) && !await seen() && await js(`__mock.deck.eyes.length`) === 0, '换回喊话：回到原来那一页，座舱的网页收起来，摄像头放开');
    await js(`DK.kept.forEach(function(f){f.left-=61000});deckAge();1`); check(!await frames(), '一分钟没回座舱，网页全部拿掉');
    await js(`goSide('cockpit');1`);
    check(await till(`tab==='deck'`), '点悬浮球、通知能直接过来');
    await js(`goSide('talk');1`); await set();
    await tap('.detail .sw');
    check(await till(`!__mock.deck.want&&!document.body.classList.contains('duo')&&!document.querySelector('[data-do="deckSide:deck"]')`) && !await frames(), '关掉：马上恢复原来的界面，座舱的网页一页不留');
    await go(base + '&deck=1&side=cockpit', '.dk iframe');
    check(await till(`DK.frame&&DK.frame.className==='on'`), '上次停在座舱，再打开还在座舱');
    /* 开着的时候，上报多出座舱的几类 */
    await go(base + '&deck=1', '#stage'); await js(`__mock.d.tell=true;pullSetup();1`); await sleep(300); await js(`go('setup');page='bug';V.setup.paint();1`); await sleep(200);
    check(await js(`document.querySelectorAll('.detail .pick button').length`) === 18 && /座舱数据不对/.test(await text('.detail .scroll')), '开着仪表盘：上报问题多出座舱的六类'); await shot('deck-bug');
    await tap('[data-do="bugWhat:14"]'); await sleep(100); check(!await js('__mock.d.told') && /摄像头没画面/.test(await text('.detail > .foot')), '选了还没发'); await shot('deck-bug-pick');
    await tap(doing('bugGo')); check(await till(`/编号/.test(document.querySelector('#sheet').textContent)`, 4000) && await js('__mock.d.told') === '摄像头没画面', '点「发给作者」才发，带的是那一类', await js('__mock.d.told')); await js('closeSheet();1');
    await go(base + '&deck=again', '#stage'); await set();
    check(await line('重新安装') && !await js(`document.body.classList.contains('duo')`), '装着的安装包太旧：请重新安装，没装好不显示座舱');
    await go(base + '&deck=os', '#stage'); await set();
    check(await line('这台车机用不了') && !await js(`!!document.querySelector('.detail .sw')`), '系统太旧：说清楚，没有开关');
    await go(base + '&old=1', '#stage'); await set();
    check(await line('请卸载旧的「座舱工坊」'), '旧的座舱工坊还装着：提醒卸载');
    await tap('.detail .sw');
    check(/先卸载/.test(await text('#sheet')) && await kind() !== 'deck', '旧的没卸，先不给打开');
    await sleep(600); await tap('#sheet ' + doing('deckOld')); await js('__mock.deck.old=false;1'); await tap('#sheet ' + doing('deckAnyway'));
    check(await till(`sheetKind==='deck'`), '卸掉以后接着看说明');
    /* 开着的功能缺权限：问一次，说了先不给就不再问 */
    await go(base + '&deck=1&lack=overlay', '#stage');
    check(await till(`sheetKind==='perm'`) && /悬浮窗/.test(await text('#sheet .body')), '缺要紧的权限：打开时说一声');
    await shot('deck-perm');
    await sleep(600); await tap('#sheet ' + doing('permSkip')); await js('refresh()'); await sleep(300);
    check(!await js('sheetPaint'), '说了先不给，不再弹');
  },
  /* 第一次打开的引导：每一步都放得下，能进能退，跳过也算看过 */
  async guide() {
    const base = 'http://127.0.0.1:' + HTTP + '/?bg=0', step = () => js('GD.on?GD.at+1:0'), next = doing('guide:1');
    /** 这一步有没有东西出界、压在一起 */
    const fits = () => js(`(function(){var g=document.querySelector('#guide').getBoundingClientRect(),f=document.querySelector('.gf').getBoundingClientRect(),t=document.querySelector('.gt').getBoundingClientRect(),b=document.querySelector('.gb').getBoundingClientRect();
      return t.bottom<=f.top+1&&b.bottom<=f.top+1&&b.top>=g.top&&b.right<=g.right&&t.right<=b.left+1&&!document.querySelector('.cars,.gb .cut')||(document.querySelector('.cars')&&t.bottom<=f.top+1&&b.bottom<=f.top+1)?'':[t.bottom,b.bottom,f.top,b.right,g.right].join(' ')})()`);
    check(await step() === 0, '看过的不再出来');
    await go(base + '&guide=1&new=1', '#guide.show');
    await sleep(900);
    check(await step() === 1 && /car-megaphone-car-.*car-megaphone-phone-/.test(await text('#guide')) && !await js('sheetPaint'), '第一次打开先讲两个 app 各装哪里，「有新版」等看完再问');
    const bad = [];
    for (let i = 1; i <= 6; i++) {
      await sleep(250);
      const f = await fits();
      if (f || await step() !== i) bad.push(i + ' ' + f);
      await shot('guide-' + i);
      if (i === 2) check(/坦克 400 Hi4-T（2024 款）车机型号相符，请核对年款/.test(await text('#guide')) && !await js(`!!document.querySelector('[data-do^="guideCar"]')`), '认得出是坦克 400，不让选车型：选错了车外没声音');
      if (i === 4) check(await js('__mock.d.up.on'), '翻到二维码那一页才打开传文件的网页');
      if (i === 5) check(/深度睡眠/.test(await text('#guide')) && /原车没有解锁音效/.test(await text('#guide')), '讲清楚解锁音什么时候不响');
      if (i < 6) await tap(next);
    }
    check(!bad.length, '六步都放得下 ' + bad.join('，'));
    await js('goBack()');
    check(await step() === 5, '返回键退一步');
    await tap(next);
    await tap(doing('guide:end'));
    await sleep(300);
    check(await step() === 0 && await js('__mock.d.guided') && !await js('__mock.d.up.on') && !await js('__mock.d.again'), '看完记下来，网页关掉，没换车型就不重启');
    check(await till(`sheetKind==='update'`), '看完才问要不要更新');
    await go(base + '&guide=1&car=stock', '#guide.show');
    await sleep(400);
    await tap(next);
    check(/坦克 400 Hi4-T（2024 款）车机型号相符，请核对年款/.test(await text('.cars button')) && await text('.cars .cur .b') === '其他车型', '正用着「其他车型」的，标出哪份适合这台车');
    await shot('guide-pick');
    await tap(doing('guideCar:tank400-hi4t-2024'));
    await tap(doing('guide:end'));
    await sleep(300);
    check(await js('__mock.api.cars({}).cars.now') === 'tank400-hi4t-2024' && await js('__mock.d.again'), '点一下就能换回来');
    await go(base + '&guide=1&wrong=1&fits=0&theme=light', '#guide.show');
    await sleep(400);
    check(/装错了/.test(await text('#guide h1')), '车机端装到手机上：直接说装错了');
    await shot('guide-wrong');
    await tap(doing('guideGet'));
    check(await js('__mock.d.got'), '点一下去下载手机端');
    await tap(next);
    await sleep(200);
    const both = await text('#guide');
    check(/坦克 400 选第一个/.test(both) && /其他车型/.test(both) && !/适合这台车/.test(both), '认不出是哪款车才让选');
    await tap(doing('guideCar:stock'));
    check(await js('guideCar') === 'stock' && await js('__mock.api.cars({}).cars.now') === 'tank400-hi4t-2024', '挑了车型先记着，看完再换');
    await tap(doing('guide:end'));
    await sleep(300);
    check(await js('__mock.d.guided') && await js('__mock.api.cars({}).cars.now') === 'stock' && await js('__mock.d.again'), '跳过也算看过，挑好的车型照样换上');
    await go(base + '&guide=1&car=tank300-2025', '#guide.show');
    await sleep(400);
    await tap(next);
    await sleep(200);
    check(await text('.cars .cur .b') === '坦克 300（2025 款，适配中）' && /按车机型号选了「坦克 300（2025 款，适配中）」，不对就换一个/.test(await text('#guide')) && /声音先在车里放。欢迎测试，在「设置 → 上报问题」提交报告/.test(await text('#guide')) && await js(`document.querySelectorAll('.cars button').length`) === 4, '还没适配好的车：说清楚，也让换');
    check(!await fits(), '四份都放得下 ' + await fits());
    await shot('guide-raw');
    await tap(doing('guide:end'));
    await sleep(300);
    check(!await js('__mock.d.again'), '没换就不重启');
    await go(base, '#stage');
    await js(`__mock.d.did=[]`);
    await tap('[data-tab=setup]');
    await tap(doing('page:gen'));
    await tap(doing('guideOpen'));
    check(await step() === 1, '设置里能再看一遍');
    await tap(doing('guide:end'));
    check((await js('__mock.d.did')).join('，') === 'talk tab:setup，setup about page:gen，setup gen guideOpen，guide1 guide:end', '点过什么都记进操作记录 ' + (await js('__mock.d.did')).join('，'));
  },
  /* 车型配置：看、导入、换、删、导出 */
  async cars() {
    const now = () => js('__mock.api.cars({}).cars.now'), n = () => js('__mock.api.cars({}).cars.list.length'), body = () => text('#sheet .body'), page = () => text('.detail .scroll');
    await tap('[data-tab=setup]');
    await tap(doing('page:cars'));
    await sleep(300);
    check(/坦克 400 Hi4-T（2024 款）正在使用。车机型号相符，请核对年款/.test(await page()) && /坦克 300（2025 款，适配中）车外喇叭连不上时，声音先在车里放。暂无预设信号/.test(await page()) && /坦克 500（2023 \/ 2024 款，适配中）车外喇叭连不上时/.test(await page()) && /其他车型车外喇叭连不上时/.test(await page()) && !/原厂/.test(await page()), '自带四份，坦克 400 的正用着');
    check(await js(`(function(){var l=document.querySelector('.list');return l.scrollHeight<=l.clientHeight+1&&l.children.length===(U.tell?12:11)&&l.querySelector('[data-do="page:faq"]')!==null})()`), '左边的设置页一眼看全，含常见问题');
    await shot('cars');
    await tap(doing('carPick'));
    await sleep(500);
    check(/没有存储权限/.test(await body()) || /坦克300\.json/.test(await body()), '列出 U 盘里的配置文件');
    await tap('#sheet .line .btn');
    await sleep(400);
    check(/坦克 300（2023 款）/.test(await body()) && /老<b>张/.test(await body()) && !await js(`document.querySelector('#sheet .body b')`), '导入前先看是什么、谁写的，写了代码也只当字');
    check(/要另外填密码/.test(await body()) && /车门锁、挡位/.test(await body()), '自带哪些信号、要不要密码');
    await shot('cars-look');
    await tap(doing('carAdd'));
    await sleep(300);
    check(await n() === 5 && await now() === 'tank400-hi4t-2024' && !await js('sheetPaint') && /坦克 300（2023 款）/.test(await page()), '只保存，不换');
    await tap(doing('carShop'));
    await sleep(500);
    check(/适合这台车/.test(await body()) && /坦克 300/.test(await body()), '网上的配置，适合这台车的有标记');
    await shot('cars-shop');
    await tap('#sheet .line .btn', 1);
    await sleep(500);
    check(/会覆盖/.test(await body()), '已经有的，说明会覆盖');
    await tap(doing('close'));
    await tap(doing('carSee:stock'));
    check(/暂无预设信号/.test(await body()) && /这台车适合用「坦克 400 Hi4-T（2024 款）」。换了以后，锁车、解锁、倒车可能不响/.test(await body()) && /重启/.test(await body()) && await now() === 'tank400-hi4t-2024', '换之前先说清楚');
    await shot('cars-use');
    await tap(doing('carUse:stock'));
    await sleep(300);
    check(await now() === 'stock' && await js('__mock.d.again') && /正在重启/.test(await body()), '点「使用」就换上，软件重启');
    await tap(doing('close'));
    await tap(doing('page:ball')); await tap(doing('page:key'));
    await sleep(200);
    check(/没有方向盘按键的配置/.test(await page()), '没配方向盘按键的车，不给开关');
    await tap(doing('page:cars'));
    await sleep(200);
    await tap(doing('carDrop:tank300-2023-ab12'));
    await sleep(300);
    check(await n() === 5 && /确定删除「坦克 300（2023/.test(await body()), '删除前先确认');
    await tap(doing('carDropGo:tank300-2023-ab12'));
    await sleep(300);
    check(await n() === 4 && !await js('sheetPaint'), '导入的能删');
    check(!await js(`document.querySelector('[data-do^="carDrop:"]')`), '自带的没有删除');
    await tap(doing('carOut'));
    check(await js(`document.querySelector('#carName').value`) === '其他车型', '导出时先写上车型');
    await shot('cars-out');
    await tap(doing('carSave'));
    await sleep(300);
    check(/已存到/.test(await text('#toast')), '存到 Download');
    await js('__mock.d.offline=true');
    await tap(doing('carShop'));
    await sleep(500);
    check(/手机端/.test(await body()), '车机没网，提示可以在手机上弄');
    await tap(doing('close'));
    await js(`__mock.d.offline=false;Do.carUse('tank400-hi4t-2024');closeSheet();page='ball'`);
    /* 车外喇叭还没适配的车：哪里都写明声音在车里，能再试、能上报 */
    await go('http://127.0.0.1:' + HTTP + '/?bg=0&car=tank300-2025', '#stage');
    await js(`__mock.d.tell=true;pullSetup()`);
    await sleep(300);
    check(await text('#stage .txt') === '按住说话车外喇叭还没适配，声音先在车里放' && await text('#stop') === '车外喇叭还没适配', '首页写明声音在车里');
    await shot('raw-home');
    await tap('[data-tab=setup]');
    await tap(doing('page:horn'));
    await sleep(200);
    check(/车外喇叭还没接通坦克 300（2025 款，适配中） · 声音暂时只在车内播放/.test(await page()) && !/演练模式|喇叭预热|放歌/.test(await page()), '设置里：用不上的开关不放');
    await shot('raw-horn');
    await tap(doing('horn'));
    check(await till(`/车外系统拒绝连接/.test(document.querySelector('#toast').textContent)`), '再试一次，连不上就说原因');
    await tap('.detail [data-do="page:bug"]');
    check(await js('page') === 'bug' && await js(`WHAT.indexOf('适配新车型')`) === 7 && await js(`document.querySelectorAll('.detail .pick button').length`) === 12 && /实际车型/.test(await page()), '上报时能选「适配新车型」');
    await shot('raw-bug');
    await tap(doing('page:horn'));
    await js('__mock.d.reach=true');
    await tap(doing('horn'));
    check(await till(`/已接通/.test(document.querySelector('.detail .scroll').textContent)`) && /演练模式/.test(await page()), '连上了：和适配好的车一样');
  },
  async learn() {
    await go('http://127.0.0.1:' + HTTP + '/?bg=0', '[data-tab]');
    await sleep(400);
    await js('__mock.api.settings({debug:true})');
    await tap('[data-tab=scene]');
    await till(`typeof C==='object'&&C&&!!document.querySelector('.detail .top [data-do^="learn:"]')`);
    const names = await js(`C.list.map(function(x){Do.scene(x.key);var b=document.querySelector('.detail .top [data-do^="learn:"]');return x.name+'='+(b?b.textContent:'')})`);
    check(names.length === 16 && names.every(x => /^(没关好|倒车|起步|停车|空挡)=$/.test(x) || /^(?!倒车|起步|停车|空挡).*=(重新)?识别\S+信号$/.test(x)), '挡位读得到就不用识别，别的场景都能识别', names.join(' '));
    await tap(doing('scene:left'));
    await shot('learn-left');
    await tap(doing('learn:left'));
    await tap(doing('learnOp:start'));
    check(await till(`/识别成功，已启用/.test($('#sheet').textContent)`) && await js('__mock.scene.learned.left'), '左转灯也认得出');
    await js(`goBack();Do.learn('reverse')`);
    check(/已经能读到，不用识别/.test(await text('#sheet')), '从别处打开识别倒挡，也说一声不用');
    await js('goBack()');
    await tap(doing('scene:low'));
    await tap(doing('learn:low'));
    await sleep(100);
    check(await js(`$('#mask').className`) === 'show type', '要填数的靠上放，不被键盘挡住');
    await tap(doing('learnOp:start'));
    check(/1 到 100/.test(await text('#toast')) && await js('C.learn.topic') !== 'low', '没填数，不开始');
    await js(`$('#lowNow').value='76'`);
    await shot('sheet-learn-low');
    await tap(doing('learnOp:start'));
    check(await till(`/正在查找读数 76/.test($('#sheet').textContent)&&$('#mask').className==='show'`), '照仪表上的数去找');
    check(await till(`/有几个读数都符合/.test($('#sheet').textContent)`) && !await js('__mock.scene.learned.low'), '有几个一样的，不替他选');
    await shot('sheet-learn-low-maybe');
    await tap(doing('learnOp:again'));
    check(await js(`!!$('#lowNow')&&$('#lowNow').value===''`), '再来一次要重新填数');
    await js(`$('#lowNow').value='70'`);
    await tap(doing('learnOp:start'));
    check(await till(`/识别成功，已启用/.test($('#sheet').textContent)`) && await js('__mock.scene.learned.low'), '电量变了再找一次，就分清了');
    await js('goBack()');
    /* 拿不准，让 AI 挑 */
    await js('__mock.d.nolearn=true');
    await tap(doing('scene:charge'));
    await tap(doing('learn:charge'));
    await tap(doing('learnOp:start'));
    check(await till(`/比较接近，选一个/.test($('#sheet').textContent)`) && /填写后，可以让 AI 帮忙选/.test(await text('#sheet')) && !await js(`!!$('[data-do="learnOp:ai"]')`), '没填 AI，只说一声在哪里填');
    await js(`__mock.mind.on();refresh()`);
    check(await till(`!!$('[data-do="learnOp:ai"]')`), '填好了就能让它挑');
    await shot('sheet-learn-ai');
    await tap(doing('learnOp:ai'));
    check(await till(`/AI 正在分析/.test($('#sheet').textContent)`) && await till(`/识别成功，已启用/.test($('#sheet').textContent)`) && /AI：/.test(await text('#sheet')) && await js(`__mock.book.list.some(function(x){return x.topic==='charge'&&x.from==='ai'})`), 'AI 挑了一个，说得出为什么');
    await shot('sheet-learn-ai-done');
    await js('goBack()');
    await js('__mock.d.nolearn=2');
    await tap(doing('scene:door'));
    await tap(doing('learn:door'));
    await tap(doing('learnOp:start'));
    await till(`/没有识别到/.test($('#sheet').textContent)`);
    await tap(doing('learnOp:ai'));
    check(/没有收到信号变化/.test(await text('#toast')), '什么都没看到，不白问');
    await js('goBack();__mock.d.nolearn=0');
    /* 记忆库 */
    await tap(doing('scene:'));
    await sleep(200);
    check(/已保存 \d+ 条信号/.test(await text('.detail .scroll')) && /问 AI/.test(await text('.detail .scroll')), '车辆信号里看得到记忆库');
    await tap(doing('book'));
    await sleep(300);
    await shot('sheet-book');
    const row = n => js(`(function(){var r=[].filter.call(document.querySelectorAll('#sheet .line'),function(e){return e.textContent.indexOf('${n}')>=0})[0];return r?r.textContent:''})()`);
    check(/正在使用，软件自带，坦克 400/.test(await row('BCM_DoorLockSts')) && /已标为不对/.test(await row('LockCar')) && !await row('BCM_HzrdReq'), '记着从哪来、用没用、对不对；删掉的不列');
    const op = async (n, w) => { const v = await js(`[].filter.call(document.querySelectorAll('#sheet .line'),function(e){return e.textContent.indexOf('${n}')>=0})[0].querySelector('[data-do^="bookOp:${w}"]').getAttribute('data-do')`); await tap(doing(v)); await sleep(200); };
    await op('BCM_DoorLockSts', 'bad');
    check(await js(`!__mock.scene.learned.lock&&!__mock.book.use.lock`) && /已标为不对/.test(await row('BCM_DoorLockSts')), '标成不对，马上不用了');
    await op('BCM_DoorLockSts', 'ok');
    check(!/已标为不对/.test(await row('BCM_DoorLockSts')), '标错了能改回来');
    await op('TCM_GearLvrPos', 'use');
    check(/正在使用/.test(await row('TCM_GearLvrPos')) && await js('__mock.scene.learned.reverse'), '以前认准的，点一下就用上');
    await op('LockCar', 'gone');
    check(!await row('LockCar') && await js(`__mock.book.list.some(function(x){return x.label==='LockCar'&&x.state==='gone'})`), '删掉的不再列，留个记号');
    await js('goBack()');
  },
  async mind() {
    await go('http://127.0.0.1:' + HTTP + '/?bg=0', '[data-tab]');
    await sleep(400);
    const body = () => text('.detail .scroll'), S1 = () => text('#sheet');
    await tap('[data-tab=setup]');
    await tap(doing('page:mind'));
    await sleep(300);
    await shot('mind-empty');
    check(/锁车怎么不响/.test(await body()) && /建议在手机端/.test(await body()) && !await js(`!!$('[data-do=mindType]')`), '没填过：说清楚是干什么的，怎么填省事');
    await tap(doing('mindSet'));
    await sleep(200);
    await shot('mind-set');
    check(/cloud\.siliconflow\.cn/.test(await S1()) && await js(`document.querySelectorAll('.sites button').length`) === 8, '常见的几家点一下就行，写着去哪申请');
    await tap(doing('mindLink'));
    check(/请填写密钥/.test(await text('#toast')), '没填密钥，说一声');
    await tap(doing('mindPick:7'));
    check(await js(`!!$('#m_url')`), '别的服务自己填地址');
    await shot('mind-set-own');
    await tap(doing('mindPick:0'));
    await js(`$('#m_key').value='bad-1'`);
    await tap(doing('mindLink'));
    check(await till(`/正在连接/.test($('#sheet').textContent)`) && await till(`/密钥不对/.test($('#sheet').textContent)`) && await js(`$('#m_key').value`) === 'bad-1' && !await js('MD.on'), '连不上说原因，填过的字还在');
    await shot('mind-set-bad');
    await js(`$('#m_key').value='sk-demo-7Qm2'`);
    await tap(doing('mindLink'));
    check(await till(`/已连接，模型 deepseek-ai/.test($('#sheet').textContent)`) && await js(`$('#m_key').value===''&&/尾号 7Qm2/.test($('#m_key').placeholder)`), '连上了，密钥只留末尾四位');
    await shot('mind-set-ok');
    await js(`$('#m_model').value='qwen';$('#m_model').dispatchEvent(new Event('input',{bubbles:true}))`);
    check(await js(`document.querySelectorAll('.models button').length`) === 2, '模型多的时候，打几个字母就筛出来');
    await tap(doing('mindModel:Qwen/Qwen3-8B'));
    check(await till(`/已连接，模型 Qwen\\/Qwen3-8B/.test($('#sheet').textContent)`), '换一个模型');
    await tap('#sheet .foot .hi');
    check(!await js(`$('#mask').className`) && /硅基流动，Qwen/.test(await text('.detail .top')) && await js(`document.querySelectorAll('.asks button').length`) === 8, '填好了，常见的问题点一下就问');
    await js(`refresh()`);
    await shot('mind-ready');
    await tap(doing('mindQuick:0'));
    check(await till(`/正在思考|正在读取/.test($('.chat').textContent)`), '问出去，看得到它在想');
    await shot('mind-think');
    check(await till(`/可能是信号/.test($('.chat').textContent)&&!$('.chat .ops')`), '一个字一个字往外说，没说完不出按钮');
    check(await till("!MD.busy") && !await js("!!document.querySelector('.chat .ops .btn')") && !/^(learn|trial) /m.test(await js('__mock.d.acts')), '普通模式不告诉 AI 如何采集，也不显示历史回答里的采集按钮');
    await js("__mock.api.settings({debug:true});refresh();");
    await till("S && S.debug");
    await js("mindShow()");
    check(await js(`[].map.call(document.querySelectorAll('.chat .ops .btn'),function(b){return b.textContent}).join()`) === '识别锁车信号,开始试车' && !/操作/.test(await text('.chat')), '说完了，能帮着做的变成按钮');
    await shot('mind-talk');
    check(/^page about（致谢） ball（悬浮球与按键）/.test(await js('__mock.d.acts')) && !/issue|^page [^\n]*mind/.test(await js('__mock.d.acts')), '只告诉它这一端真的有的操作');
    await tap(doing('mindDo:learn lock'));
    check(await till(`/识别锁车信号/.test($('#sheet').textContent)`), '点了就打开识别');
    await js('goBack()');
    await tap(doing('mindType'));
    await shot('sheet-mind-type');
    await js(`$('#askText').value='声音不够大'`);
    await send('Input.dispatchKeyEvent', {type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13});
    check(await till(`MD.turns.length===4&&!MD.busy`) && !await js(`$('#mask').className`), '自己打字问，回车就行');
    check(await js(`document.querySelectorAll('.chat .ai:last-child .ops .btn').length`) === 3 && await js(`(function(e){return e.scrollHeight-e.scrollTop-e.clientHeight<3})($('.detail .scroll'))`), '按钮最多三个，编的不认；页面跟着最新的一句');
    await js('__mock.d.vol.talk=6');
    await tap(doing('mindDo:talk 8'));
    await sleep(100);
    check(await js('__mock.d.vol.talk') === 8 && /已执行：喊话音量调到 8/.test(await text('#toast')), '点了才改，改完说一声');
    await js(`__mock.d.aiBad='余额不够了，去它的网站充值，或者换一个免费的模型'`);
    await js(`Do.mindHelp()`);
    check(await till(`/余额不够了/.test($('.chat').textContent)&&!!$('[data-do=mindAgain]')`), '没答上来说原因，能再问');
    await shot('mind-bad');
    await js(`__mock.d.aiBad='';__mock.d.aiSlow=500`);            // 说慢点，来得及打断
    await tap(doing('mindAgain'));
    check(await till(`MD.busy==='ask'&&MD.now.length>4`), '再问一次');
    await tap(doing('mindStop'));
    check(await till(`!MD.busy&&/……$/.test(MD.turns[MD.turns.length-1].text)`), '不想听了就停');
    await js('__mock.d.aiSlow=0');
    await tap(doing('mindClear'));
    await sleep(100);
    check(await js(`!MD.turns.length&&!!$('.asks')`), '清掉聊天');
    await tap(doing('mindLook'));
    check(await till(`/现在的情况/.test($('#sheet').textContent)`) && /不含录音、位置、文件名/.test(await S1()), '看得到会发出去什么');
    await shot('mind-look');
    await js('goBack()');
    check(!/传到手机/.test(await body()), '没连手机，不提送过去');
    await js(`__mock.d.phone.peer='小米 14';__mock.mind.m.fine=false;__mock.mind.m.say='密钥不对，或者已经作废了';mindPull()`);
    await sleep(200);
    await tap(doing('mindSet'));
    check(/传到手机/.test(await S1()) && !/密钥不对/.test(await S1()), '软件重开过，设置里照样能送过去；以前没连成的不再提');
    await tap(doing('close'));
    await tap(doing('mindGive'));
    await sleep(200);
    check(/已和手机同步/.test(await body()) && /已传到手机/.test(await text('#toast')), '也给手机用，点一下送过去');
    await js(`__mock.d.phone.peer='';refresh()`);
    await tap(doing('mindSet'));
    await tap(doing('mindPick:1'));
    check(!/尾号/.test(await js(`$('#m_key').placeholder`)), '换了一家，要另填密钥');
    await tap(doing('mindPick:0'));
    await tap(doing('mindOff'));
    check(await js('MD.on') && /确定删除/.test(await S1()), '删掉要点两次');
    await tap(doing('mindOff'));
    await sleep(200);
    check(!await js('MD.on') && /填写 AI 服务后/.test(await body()), '删掉设置');
  },
  async takes() {
    const n = () => js(`document.querySelectorAll('.ten button').length`), cur = () => js(`[].indexOf.call(document.querySelectorAll('.ten button'),document.querySelector('.ten .cur'))`);
    await tap('[data-tab=talk]');
    await tap(doing('takes'));
    await sleep(200);
    await shot('takes');
    check(await n() === 6 && await cur() === 0 && /小米 14/.test(await text('.ten')) && /车里/.test(await text('.ten')) && await js(`[].every.call(document.querySelectorAll('.ten .at .n'),function(x){return /^(\\d+ 月 \\d+ 日 )?\\d{1,2}:\\d\\d$/.test(x.textContent)})`), '车里说的、手机说的都在，几点说的写着，先选中最新的一句');
    await tap(doing('take:t2'));
    check(await cur() === 2, '点一句选中');
    await tap(doing('listen:take:t2'));
    check(await js('__mock.d.cabin') === 'take:t2' && !await js('__mock.d.now'), '先在车里听');
    await tap(doing('takeOut'));
    await sleep(300);
    check(await js('__mock.d.now.id') === 'take:t2' && !!await js(`document.querySelector('.takes [data-do=stopSound]')`), '再播给车外，随时能停');
    await tap(doing('stopSound'));
    await js(`__mock.d.quick='say:thanks';refresh()`);
    await tap(doing('takeSave'));
    await sleep(300);
    await shot('takes-saved');
    check(await js('S.sounds.filter(function(x){return x.voice}).length') === 3 && /已存到「声音 → 行车语 → 我的」/.test(await text('.takes')), '一点就存为预设');
    await tap('.takes [data-do^="takeHome:"]');
    await sleep(200);
    check(await js('S.quick.length') === 2, '存好的能直接放到首页');
    await tap(doing('takeDrop'));
    await sleep(200);
    check(await n() === 5, '不想留的删掉');
    await js(`for(var i=0;i<8;i++)__mock.take(i%2?'':'小米 14');pullTakes()`);
    await sleep(300);
    await shot('takes-full');
    check(await n() === 10 && await js(`(function(){var b=document.querySelector('#sheet .body');return b.scrollHeight<=b.clientHeight+1})()`), '最多 10 句，一屏放得下，不用滑');
    await js(`__mock.api['takes/drop']({id:''});pullTakes()`);
    await sleep(200);
    check(/还没有/.test(await text('#sheet')), '一句都没有时，说明白怎么来的');
    await js('goBack()');
  },
  /* 变声：填账号、选音色，松手以后先换再播 */
  async morph() {
    const st = () => js(`document.querySelector('#stage').dataset.s`), has = s => js(`!!document.querySelector(${JSON.stringify(s)})`), sheet = () => text('#sheet');
    const type = (id, v) => js(`(function(){var e=$('#x_${id}');e.value='${v}';e.dispatchEvent(new Event('input',{bubbles:true}))})()`), busy = '#sheet .spin';
    await tap('[data-tab=setup]');
    await tap(doing('page:voice'));
    await shot('morph-line');
    await tap(doing('morph'));
    check(await till(`!!$('#x_appid')`) && await has('#sheet .qa') && !await has('#sheet .answer') && await js(`$('#sheet .qa button').getAttribute('aria-expanded')`) === 'false', '没填过账号：打开就是要填的框，教程收着');
    await shot('morph-form');
    await tap(doing('morphSave'));
    check(await till(`/请填写 Access Token/.test($('#toast').textContent)`), '没填就存：说缺什么');
    await type('appid', '1234567890');
    await tap(doing('morphTip'));
    check(await till(`!!$('#sheet .answer')`) && await js(`$('#x_appid').value`) === '1234567890' && /实名认证[\s\S]*开通管理[\s\S]*API Key 管理[\s\S]*API 服务中心[\s\S]*20 小时/.test(await text('#sheet .answer')), '教程点开才看得到，填到一半的字还在');
    await shot('morph-tip');
    await tap(doing('morphTip'));
    check(!await has('#sheet .answer'), '再点一下收起来');
    await type('token', 'bad-000000');
    await tap(doing('morphSave'));
    check(await till(`/连接失败：APP ID 或 Access Token 不对/.test($('#sheet').textContent)`) && await js(`$('#x_token').value`) === 'bad-000000', '连不上：写明原因，留在这里改');
    await shot('morph-bad');
    await type('token', 'demo-only-k7Qz');
    await tap(doing('morphSave'));
    check(await till(`/已连接火山引擎/.test($('#sheet').textContent)&&!!$('#sheet .vcards')`) && !await has('#sheet .vcards .cur') && await js(`document.body.innerHTML.indexOf('demo-only')<0`) && /尾号 k7Qz/.test(await sheet()), '连上了就选音色；Token 只显示尾号');
    await shot('morph-pick');
    await tap(doing('morphVoice:male_sunwukong'));
    check(await till(`__mock.d.cabin==='morph'&&/正在用：猴哥/.test($('#sheet').textContent)`) && await js(`$('#sheet .vcards .cur').textContent`) === '猴哥', '点一个就换上，车里放一句');
    check(await till(`/停止/.test(($('[data-do=morphHear]')||{}).textContent)`), '放着的时候能停');
    await shot('morph-hear');
    await tap(doing('morphHear'));
    check(await till(`__mock.d.cabin===''&&/车里试听/.test(($('[data-do=morphHear]')||{}).textContent)`), '点一下就停');
    await js(`__mock.d.morphBad='网络太慢'`);
    await tap(doing('morphHear'));
    check(await till(`/网络太慢/.test($('#sheet .vtop').textContent)`), '试听没换成：写明原因');
    await js(`__mock.d.morphBad='';__mock.d.mode='live';refresh()`);
    check(await till(`/现在不会变声播放方式是「实时喊话」/.test($('#sheet').textContent)`), '播放方式不对：说明白，给一个按钮');
    await shot('morph-way');
    await tap('#sheet ' + doing('mode:send'));
    check(await till(`__mock.d.mode==='send'&&!/不会变声/.test($('#sheet').textContent)`), '点一下改成松手播出');
    await js('goBack()');
    check(await till(`/正在用：猴哥/.test($('#view').textContent)`), '设置里看得到正在用谁');
    await tap('[data-tab=talk]');
    check(await till(`/变声：猴哥/.test(($('.fx')||{}).textContent)`), '首页那张卡也写着');
    const [x, y] = await at('#stage');
    const speak = async ms => { await touch('touchStart', x, y); await sleep(ms); await touch('touchEnd'); }, stay = step => js(`__mock.d.stay='${step}'`);      // 停在哪一步，看完再往下
    await stay('turn');
    await speak(1200);
    check(await till(`$('#stage').dataset.s==='turn'`) && !await js('__mock.d.now') && /正在变声/.test(await text('#stage h1')) && /正在变声/.test(await text('#stop')), '松手以后先变声，这时还没响');
    await shot('morph-turn');
    await stay('take');
    check(await till(`$('#stage').dataset.s==='take'`), '换好了播到车外');
    await tap(doing('stop'));
    await till(`$('#stage').dataset.s==='idle'`);
    await stay('turn');
    await speak(1200);
    await till(`$('#stage').dataset.s==='turn'`);
    await tap('#stage ' + doing('stop'));
    await stay('');
    await sleep(1300);
    check(await st() === 'idle' && !await js('__mock.d.now'), '变声的时候点停止：这句不播了');
    await js(`__mock.d.morphBad='网络太慢'`);
    await stay('take');
    await speak(1200);
    check(await till(`$('#stage').dataset.s==='take'&&/变声没成功，播的是原声。网络太慢/.test($('#toast').textContent)`), '没换成：播原声，说明原因');
    await js(`__mock.d.morphBad='';__mock.d.now=null;refresh()`);
    await js(`__mock.d.sandbox=true;refresh()`);
    await stay('turn');
    await speak(1000);
    check(await till(`$('#stage').dataset.s==='turn'`) && /在车里播/.test(await text('#stage p')), '演练时说的是车里');
    await js(`__mock.morph.drop();__mock.d.now=null;__mock.d.sandbox=false;__mock.d.stay='';refresh()`);
    await tap(doing('fxs'));
    await shot('morph-fx');
    await tap('#sheet ' + doing('morph'));
    check(await till(`/上一句听成：前面的车，麻烦让一让，谢谢。/.test($('#sheet').textContent)`), '看得到上一句听成了什么');
    await shot('morph-heard');
    await tap(doing('morphVoice:female_xiaohe:sichuan'));
    check(await till(`__mock.morph.m.voice==='female_xiaohe:sichuan'&&/正在用：四川话 女/.test($('#sheet').textContent)`) && await js(`$('#sheet .vcards .cur').textContent`) === '四川话 女', '方言也能选');
    await tap(doing('morphVoice:'));
    check(await till(`__mock.morph.m.voice===''&&/现在不变声/.test($('#sheet').textContent)`) && await js('__mock.morph.m.has'), '关闭变声，账号留着');
    await tap(doing('morphEdit'));
    check(await till(`!!$('#x_token')&&$('#x_appid').value==='1234567890'&&$('#x_token').value===''&&/尾号 k7Qz，不改就留空/.test($('#x_token').placeholder)`), '改账号：Token 不显示，不改就留空');
    await shot('morph-edit');
    await tap(doing('morphBack'));
    await tap(doing('morphOff'));
    check(await js('__mock.morph.m.has') && /确定删除/.test(await sheet()), '删除要点两下');
    await tap(doing('morphOff'));
    check(await till(`!__mock.morph.m.has&&!!$('#x_appid')&&$('#x_appid').value===''`), '删掉了，回到没填过的样子');
    await type('token', 'demo-only-k7Qz');
    await tap(doing('morphSave'));
    check(await till(`/火山引擎 API Key尾号 k7Qz/.test($('#sheet').textContent)`) && await js(`__mock.morph.m.appid===''`), '只填一个 API Key 也行');
    await js(`__mock.morph.op({op:'off'});refresh()`);
    await js('goBack()');
  },
  /* 自己的背景 */
  async back() {
    const b = k => js('ED.b.' + k), pic = () => js(`document.body.classList.contains('pic')`), two = async (type, p) => { if (p.length) await still(); return send('Input.dispatchTouchEvent', {type, touchPoints: p.map((q, i) => ({x: q[0], y: q[1], id: i + 1}))}); };
    await go('http://127.0.0.1:' + HTTP + '/', '[data-tab]');
    await sleep(600);
    await tap('[data-tab=setup]');
    await tap(doing('page:look'));
    const still = () => js('__mock.back().still'), ACTS = `[].map.call(document.querySelectorAll('.paper .btn'),function(e){return e.textContent}).join()`;
    check(await pic() && await still() === 'back-dark.webp' && /可以换成自己的/.test(await text('.paper')) && await js(ACTS) === '选图片或视频,不用背景', '装上就有一张自带的');
    await shot('back-own');
    await js(`__mock.d.theme='light';refresh()`);
    check(await till(`/back-light/.test(document.querySelector('.paper .crop').innerHTML)`) && await pic(), '换成浅色，跟着换成白天那张');
    await js(`__mock.d.theme='dark';refresh()`);
    await sleep(300);
    await tap(doing('bgPick'));
    await sleep(500);
    await shot('back-pick');
    check(await js(`document.querySelectorAll('.shots button').length`) === 4, 'U 盘和车机里的图片、视频列出来');
    await tap('.shots button', 1);
    await sleep(600);
    await shot('back-edit');
    check(Math.abs(await js(`(function(){var r=document.querySelector('#sheet .crop').getBoundingClientRect();return r.width/r.height})()`) - 2736 / 1080) < 0.01 && await b('z') === 1 && await js('__mock.back().own'), '取景框和屏幕一个比例，还没点「用这个」就不动现在的背景');
    const [x, y] = await at('#sheet .crop');
    await touch('touchStart', x, y);
    for (let i = 1; i <= 6; i++) await touch('touchMove', x, y - i * 30);
    await touch('touchEnd');
    check(await b('cy') > 0.55 && await b('cx') === 0.5, '拖动换位置');
    await touch('touchStart', x, y);
    for (let i = 1; i <= 8; i++) await touch('touchMove', x, y - i * 300);
    await touch('touchEnd');
    check(await js('backGap(ED.b)') === false && Math.abs(await js('(function(){var p=backPlace(ED.b);return p[1]+p[3]})()') - 1080) < 1, '拖到头就停，不露边');
    await two('touchStart', [[x - 100, y], [x + 100, y]]);
    for (let i = 1; i <= 5; i++) await two('touchMove', [[x - 100 - i * 20, y], [x + 100 + i * 20, y]]);
    await two('touchEnd', []);
    check(Math.abs(await b('z') - 2) < 0.08, '两根手指张开放大');
    await tap(doing('bgFit:0'));
    await sleep(100);
    check(await js('backGap(ED.b)') && await js(`document.querySelectorAll('[data-do^="bgFill:"]').length`) === 3, '完整显示：露出边来，可以选怎么填');
    await tap(doing('bgFill:color'));
    await tap(doing('bgInk:#1E3A5F'));
    await shot('back-color');
    check(await js(`getComputedStyle(document.querySelector('#sheet .crop').children[1]).backgroundColor`) === 'rgb(30, 58, 95)', '纯色填边');
    await tap(doing('bgFill:stretch'));
    check(await js(`document.querySelector('#sheet .crop').children[2].style.width`) === '100%' && await js(`document.querySelector('#sheet .crop').children[2].style.height`) === '100%', '拉伸铺满');
    await tap(doing('bgFill:soft'));
    await shot('back-soft');
    await tap(doing('bgFit:1'));
    await tap('[data-lvl=bg_show]');
    check(await b('show') === 5, '背景亮度');
    await tap(doing('bgUse'));
    await sleep(300);
    check(await pic() && await js('S.bg.on') && await js('__mock.back().show') === 5 && await js('__mock.back().name') === '竖着拍的.jpg', '点「用这个」才换上');
    await shot('back-setup');
    await sleep(2500);
    for (const t of ['talk', 'sound', 'scene']) { await tap(`[data-tab=${t}]`); await sleep(300); await shot('back-' + t); }
    check(await js(`getComputedStyle(document.body).backgroundColor`) === 'rgba(0, 0, 0, 0)' && !/rgba/.test(await js(`getComputedStyle(document.querySelector('#sheet')).backgroundColor`)), '页面是透明的，弹层不透');
    await tap('[data-tab=setup]');
    await tap(doing('bgAgain'));
    await sleep(200);
    await tap('[data-lvl=bg_z]');
    const z = await b('z');
    check(z > 1.05 && /取消/.test(await text('#sheet .foot')), '回来还能调，滑条改大小');
    await tap(doing('bgUse'));
    await sleep(200);
    check(Math.abs(await js('__mock.back().z') - z) < 1e-6, '调完存上');
    await js(`__mock.d.theme='light';refresh()`);
    await sleep(2300);
    await tap('[data-tab=talk]');
    await sleep(200);
    await shot('back-light');
    await js(`__mock.d.theme='dark';refresh()`);
    await tap('[data-tab=setup]');
    await shot('back-mine');
    check(await js(ACTS) === '更换,调整,用自带的,不用背景' && await js(`(function(){var a=document.querySelectorAll('.paper .btn'),z=a[a.length-1].getBoundingClientRect(),p=document.querySelector('.detail').getBoundingClientRect();return [].every.call(a,function(e){return e.scrollWidth<=e.clientWidth})&&z.right<=p.right})()`), '用着自己的：能换、能调、能换回自带的，四个按钮都放得下');
    await tap(doing('bgOff'));
    await sleep(200);
    check(!await pic() && await js(ACTS) === '选图片或视频,用自带的', '不用背景，就是素的');
    await tap(doing('bgOff:own'));
    await sleep(200);
    check(await pic() && await still() === 'back-dark.webp', '还能换回自带的');
  },
  async setup() {
    await go('http://127.0.0.1:' + HTTP + '/?bg=0', '#stage');
    await tap('[data-tab=setup]');
    await sleep(300);
    check(await js(`document.querySelector('.list .item').dataset.do`) === 'page:about', '致谢在设置列表第一个');
    await tap(doing('page:ball'));
    await sleep(150);
    await shot('setup-ball');
    await tap(doing('set.ball_sz:l'));
    await sleep(100);
    check(await js('__mock.d.set.ball_sz') === 'l', '悬浮球大小');
    await tap(doing('set.ball:0'));
    check(await js('__mock.d.set.ball') === false && await js(`!!document.querySelector('[data-do="set.ball:1"]')`), '悬浮球能关，也能再打开');
    await tap(doing('set.ball:1'));
    await tap(doing('set.autostart:0'));
    check(await js('__mock.d.set.autostart') === false, '开关写回');
    for (const f of ['duo', 'card']) { await tap(doing('set.ball_form:' + f)); await sleep(150); await shot('setup-ball-' + f); }
    check(await js('__mock.d.set.ball_form') === 'card', '悬浮球样子');
    await tap('.tune .lvl');
    await sleep(100);
    check(await js('__mock.d.set.ball_op') === 5, '悬浮球深浅');
    await js('__mock.d.set.ball_op=10');
    await tap(doing('dbl'));
    await sleep(100);
    await shot('sheet-dbl');
    await tap(doing('setDbl:lib:s2'));
    check(await js('__mock.d.set.ball_dbl') === 'lib:s2', '双击放哪一段');
    await tap(doing('page:voice'));
    await sleep(100);
    await tap(doing('set.cabin_fix:1'));
    check(await till('__mock.d.set.cabin_fix && U.cabin_fix'), '打开车内音效兼容');
    await tap(doing('listen:cabin-test'));
    check(await till('__mock.d.cabin==="cabin-test"') && !await js('__mock.d.now'), '车内试听不用车外喇叭');
    await shot('setup-cabin');
    await tap(doing('set.cabin_fix:0'));
    check(await till('!__mock.d.set.cabin_fix && !U.cabin_fix'), '可以恢复正常车内播放');
    for (const k of ['talk', 'sfx', 'scene']) await tap(`.vols [data-lvl=${k}]`);
    await sleep(100);
    check(await js('JSON.stringify(__mock.d.vol)+__mock.scene.level') === '{"talk":5,"sfx":5}5' && await js('S.vol.scene') === 5, '三个音量都在这一页');
    check(!/响度/.test(await text('.detail')), '没有响度这一项了');
    await js('__mock.d.vol={talk:7,sfx:7};__mock.scene.level=7');
    await tap(doing('hd'));
    await shot('sheet-hd');
    await tap(doing('hdOp:play'));
    await sleep(500);
    check(await js('__mock.d.now && __mock.d.now.id') === 'hd1' && await js('__mock.d.set.hd') === 0, '高清先放一句，还没打开');
    await shot('sheet-hd-1');
    await tap(doing('hdOp:no'));
    check(await js('hdStep') === 2, '没声音就换第二种方式');
    await tap(doing('hdOp:yes'));
    await sleep(100);
    check(await js('__mock.d.set.hd') === 2, '听清了才打开高清');
    await js('__mock.d.set.hd=0;__mock.d.now=null');
    await tap(doing('page:faq')); await sleep(120);
    check(await js("document.querySelectorAll('.qa').length===FAQ.filter(function(q){return q[1]}).length&&document.querySelectorAll('.faq>.sub').length") === 1 && /已经关机/.test(await text('.answer')), '常见问题默认展开锁车偶发无声的原因，仪表盘的单独一组');
    await tap(doing('faqToggle:0'));
    check(/积热/.test(await text('.answer')), '高音量的使用风险');
    await tap(doing('faqToggle:2'));
    check(/车内音效兼容/.test(await text('.answer')) && /已经重装过/.test(await text('.answer')) && /发送日志/.test(await text('.answer')), '车内无声时提供试听、兼容与重装仍无效的处理方法');
    await shot('faq-cabin');
    await tap(doing('faqToggle:3'));
    check(/最多响 3 分钟/.test(await text('.answer')) && /放慢/.test(await text('.answer')) && /关灯满 10 秒才会再响/.test(await text('.answer')), '转向灯、双闪会响多久：关灯就停，最多 3 分钟，20 秒后放慢');
    await tap(doing('faqToggle:4'));
    check(/试几次相关场景/.test(await text('.answer')) && /上报问题/.test(await text('.answer')), '先复现再上报');
    await tap(doing('faqToggle:5')); await sleep(200);
    check(/免驱 USB 声卡/.test(await text('.answer')) && await js(`[].every.call(document.querySelectorAll('.faq-pics img'),function(i){return i.naturalWidth>200})&&document.querySelectorAll('.faq-pics img').length`) === 2, 'USB 外接喇叭方案说明与两张配图清晰可见');
    await shot('faq-usb');
    await tap(doing('faqToggle:6')); await sleep(100);
    check(/登录密码/.test(await text('.answer')) && /关闭 23 端口/.test(await text('.answer')) && /USB 外接声卡/.test(await text('.answer')), '常见问题说明坦克 500 与 25 款坦克 300 适配原厂喇叭的结论与条件');
    await tap(doing('faqToggle:7')); await sleep(100);
    check(/2 针无源/.test(await text('.answer')) && /特斯拉/.test(await text('.answer')) && /VOYAH/.test(await text('.answer')) && /直接并联/.test(await text('.answer')), '常见问题说明更换特斯拉/VOYAH等车外喇叭的可行方式与避坑');
    /* 别的页上的按钮直接翻到那一条，问题在最上面 */
    for (const [page, act, say] of [['horn', 'usbGuide', /USB 外接喇叭/], ['deck', 'deckHelp', /怎么打开，怎么关/]]) {
      await tap(doing('page:' + page)); await sleep(100);
      if (act === 'usbGuide') await js('Do.usbGuide()'); else await tap(doing(act));          // 接线那个按钮，接着 USB 声卡才有
      await sleep(150);
      const q = await js(`(function(){var q=document.querySelector('.qa.current'),r=q.getBoundingClientRect(),b=document.querySelector('.detail .scroll').getBoundingClientRect();return [q.querySelector('button').textContent,Math.round(r.top-b.top)]})()`);
      check(say.test(q[0]) && Math.abs(q[1]) <= 2, '「' + act + '」翻到常见问题里的那一条', q.join(' ')); await shot('faq-' + act);
    }
    for (const p of ['voice', 'phone', 'look', 'gen', 'horn', 'ball', 'key', 'faq', 'about']) { await tap(doing('page:' + p)); await sleep(100); await shot('setup-' + p); }
    check(await js(`[].every.call(document.querySelectorAll('.gifts img'),function(i){return i.naturalWidth>200&&i.offsetWidth>300})&&document.querySelectorAll('.gifts img').length`) === 2 && /自愿打赏/.test(await text('.gifts')) && /提意见/.test(await text('.gifts')) && !/不收费|没有打赏|没有捐赠/.test(await text('.detail')), '致谢：自愿的收款码、提意见的入口都在，看得清');
    await tap(doing('notice')); await sleep(700); check(await js('sheetKind') === 'notice' && /侵权/.test(await text('#sheet .body')), '使用声明以后还能再看'); await tap(doing('close')); await sleep(200); check(!await js('sheetPaint'), '看完关得掉');
    await tap(doing('page:ball')); await tap(doing('page:key'));
    const link = async w => { await js(`__mock.d.set.vrkey=true;__mock.d.key='${w}';pullSetup()`); await sleep(150); return text('.detail .scroll'); };
    check(/已接通，松手结束，不会弹出 Carlink/.test(await link('direct')) && !/也会弹出/.test(await text('.detail .scroll')) && /正在接通/.test(await link('wait')) && !/Carlink/.test(await text('.detail .scroll')), '方向盘按键：接通了就说不会弹出 Carlink');
    check(/1\.6 秒后自动结束/.test(await link('offline')) && /长按时 Carlink 也会弹出/.test(await text('.detail .scroll')) && !/停用/.test(await text('.detail .scroll')), '没接通才说会一起弹出来，不叫人去停用'); await shot('setup-key-off');
    await js(`__mock.d.key='';pullSetup()`);
    await tap(doing('page:horn'));
    await tap(doing('usbMode:usb')); await sleep(150);
    check(await js('__mock.d.usb.on && U.usb.on'), '车外喇叭可切换到 USB 外接声卡通道');
    await js('refresh()'); check(await till(`!document.querySelector('.detail [data-do=guard]')`), '接在 USB 声卡上的喇叭不归这个上限管，不放这一行');
    await shot('setup-horn-usb');
    await tap(doing('usbMode:qnx')); await sleep(150);
    check(await js('!__mock.d.usb.on && !U.usb.on'), '车外喇叭可切回原车通道');
    /* 播放时长上限：换成不是默认的，先弹出风险，点了才改；换回默认不用再问 */
    const limits = () => js(`__mock.d.set.out_most+' '+__mock.d.set.out_sum`), page = () => text('.detail .scroll'), curs = () => js(`[].map.call(document.querySelectorAll('#sheet .cur'),function(e){return e.textContent}).join()`);
    check(await till(`!S.guard.usb`) && /播放时长上限连续响 30 秒，10 分钟内累计 3 分钟/.test(await page()), '原车喇叭默认连续响 30 秒、10 分钟内累计 3 分钟');
    await tap(doing('guard')); await sleep(300); await shot('sheet-guard');
    check(await curs() === '30 秒,3 分钟' && /默认 30 秒/.test(await text('#sheet')) && /默认 3 分钟/.test(await text('#sheet')), '打开看得到现在是多少、默认是多少');
    await tap(doing('guardSet:out_most:300')); await sleep(300);
    check(/改为 5 分钟/.test(await text('#sheet')) && /过热，可能烧坏/.test(await text('#sheet')) && await limits() === '30 180', '要调高，先弹出风险，这时还没改'); await shot('sheet-guard-ask');
    await tap('#sheet .foot ' + doing('guard'));
    check(await limits() === '30 180' && await curs() === '30 秒,3 分钟', '取消就不改');
    check(/需要确认/.test(await js(`__mock.api.settings({out_most:300}).error`)) && /需要确认/.test(await js(`__mock.api.settings({out_sum:0}).error`)) && /没有这一档/.test(await js(`__mock.api.settings({out_most:45,sure:true}).error`)) && await limits() === '30 180', '没确认过，原生也不让改');
    await tap(doing('guardSet:out_most:300')); await tap(doing('guardGo'));
    check(await till(`__mock.d.set.out_most===300&&!!document.querySelector('#sheet [data-do="guardSet:out_most:300"].cur')`) && /连续响到 3 分钟就会停/.test(await text('#sheet')), '点了仍要修改才改，并说明累计的更短');
    await tap(doing('guardSet:out_sum:0')); await sleep(300); check(/改为不限/.test(await text('#sheet')), '换成不限也要先看风险');
    await tap(doing('guardGo')); check(await till(`__mock.d.set.out_sum===0&&!!document.querySelector('#sheet [data-do="guardSet:out_sum:0"].cur')`), '累计可以不限'); await shot('sheet-guard-high');
    await tap(doing('close')); check(/播放时长上限连续响 5 分钟，累计不限/.test(await page()), '外面那一行跟着变');
    await tap('.detail ' + doing('guard')); await tap(doing('guardSet:out_most:30')); await till(`__mock.d.set.out_most===30`); await tap(doing('guardSet:out_sum:180'));
    check(await till(`__mock.d.set.out_sum===180`) && await limits() === '30 180' && !await js(`!!document.querySelector('[data-do=guardGo]')`), '换回默认直接生效，不用再问');
    await tap(doing('close'));
    await tap(doing('wake'));
    await shot('sheet-wake');
    await tap(doing('wakeMs:600'));
    check(await js('__mock.d.wake.ms') === 600, '提前多久叫醒喇叭，可以自己选');
    await tap(doing('wakeOp:start'));
    await sleep(300);
    check(/请保持安静/.test(await text('#sheet')), '也可以让它自己量');
    await sleep(2300);
    await shot('sheet-wake-done');
    check(await js('__mock.d.wake.ms') === 850 && /喇叭启动要 0.7 秒/.test(await text('#sheet')) && !!await js(`document.querySelector('[data-do="wakeMs:850"].cur')`), '量完说清楚，自己设好');
    await js('goBack()');
    await tap(doing('link'));
    await tap(doing('linkProbe'));
    await sleep(500);
    await shot('sheet-link');
    await js('goBack()');
    await tap(doing('diag'));
    await sleep(400);
    await shot('sheet-diag');
    check(!await js(`document.querySelector('[data-do=logs]')`), '没连手机时不放「发到手机」');
    await js(`__mock.d.phone.peer='小米 14';refresh()`);
    await sleep(150);
    await shot('sheet-diag-phone');
    await tap(doing('logs'));
    await sleep(100);
    check(await js('__mock.d.logs') === 1 && !await js(`document.querySelector('#mask').className`), '日志发到手机');
    /* 能直接上报的安装包：诊断里也有「发给作者」，点了去选哪里不对 */
    await js(`__mock.d.tell=true;pullSetup();1`); await sleep(200);
    await tap(doing('diag')); await sleep(400); await shot('sheet-diag-tell');
    check(await js(`document.querySelector('[data-do=bugOpen]').textContent`) === '发给作者', '诊断里能发给作者');
    await tap(doing('bugOpen')); await sleep(150);
    check(await js('page') === 'bug' && !await js(`document.querySelector('#mask').className`) && !await js('__mock.d.told'), '点了先去选哪里不对，还没发');
    await js(`__mock.d.tell=false;__mock.d.told='';Do.page('gen');pullSetup();1`); await sleep(200);
    await js(`__mock.d.phone.peer='';refresh()`);
    await tap(doing('page:gen'));
    await tap(doing('update'));
    await sleep(100);
    check(/正在检查/.test(await js(`document.querySelector('#sheet').textContent`)), '点检查更新就去查');
    await sleep(1500);
    check(/有新版 1.9.0/.test(await js(`document.querySelector('#sheet').textContent`)) && /忽略/.test(await js(`document.querySelector('.notes').textContent`)), '查到新版，写着改了什么');
    await shot('sheet-update');
    await js('goBack()');
    await sleep(100);
    await js('refresh()');
    await sleep(200);
    await shot('setup-new');
    check(await js(`document.querySelectorAll('.new').length`) === 2, '有新版时「设置」和「通用」上有标记');
    await tap(doing('reset'));
    await tap(doing('resetGo'));
    await sleep(100);
    check(!await js(`document.querySelector('#mask').className`), '恢复默认设置');
    check(!await js(`!!document.querySelector('[data-do="page:bug"]')`), '还没开通直接上报：车机上不放这一项');
    await js(`__mock.d.tell=true;pullSetup()`);
    await sleep(200);
    check(await js(`document.querySelectorAll('.list [data-do="page:bug"]').length`) === 1 && !/上报/.test(await text('.detail')), '「上报问题」在左边单独一项，不在「通用」里');
    const tall = await js(`(function(){var l=document.querySelector('.list'),b=l.lastElementChild.getBoundingClientRect();return [l.querySelectorAll('.item').length,l.scrollHeight-l.clientHeight,b.bottom-innerHeight,b.height]})()`);
    check(tall[0] === 12 && tall[1] <= 1 && tall[2] <= 1 && tall[3] >= 88, '左边多了一项，一屏还放得下 ' + tall.map(x => Math.round(x * 100) / 100).join(' '));
    await tap(doing('page:bug'));
    await shot('setup-bug');
    await tap(doing('bugCar')); await tap(doing('bugChoose:0:3')); await tap(doing('bugChoose:1:1')); await tap(doing('close'));
    check(/24 款坦克 500/.test(await text('.detail')) && !await js('__mock.d.told'), '可选填实际车型、动力，尚未发送');
    await js('bugCar=[0,0,0];V.setup.paint()');
    check(await js(`document.querySelectorAll('.detail .pick button').length`) === 12 && /选一个最接近的，再点「发给作者」，日志会一起发/.test(await text('.detail')) && (await text('.detail')).includes(await js('LOGS')) && /包含.+不收集录音.+密码/.test(await js('LOGS')) && !await js('__mock.d.told'), '上报问题：写明怎么发、日志里有什么，没点之前什么都不发');
    const send = await js(`(function(){var b=document.querySelector('.detail > .foot [data-do=bugGo]').getBoundingClientRect(),u=parseFloat(document.documentElement.style.fontSize)/100;return [b.width/u,b.height/u,innerHeight-b.bottom]})()`);
    check(send[0] >= 600 && send[1] >= 119 && send[2] >= 0, '「发给作者」固定在底下，不用滑就看得到，够大', send.map(Math.round).join(' '));
    await tap(doing('bugGo')); await sleep(100);
    check(!await js('__mock.d.told') && /先选一个/.test(await text('#toast')), '没选就点：提醒先选，不发');
    await tap(doing('bugWhat:1')); await sleep(100);
    check(!await js('__mock.d.told') && await js(`document.querySelector('.detail .pick .cur').textContent`) === '不该响的响了' && /不该响的响了/.test(await text('.detail > .foot')), '选了一个：标出来，还没发'); await shot('setup-bug-pick');
    await tap(doing('bugGo'));
    await sleep(60);
    check(/约半分钟/.test(await js(`document.querySelector('#sheet').textContent`)), '点了写着正在打包');
    await sleep(1100);
    check(await js('__mock.d.told') === '不该响的响了' && /编号 R1228-7KQM/.test(await js(`document.querySelector('#sheet').textContent`)), '发好了给一个编号');
    await shot('sheet-say-done');
    await js('goBack()');
    check(/编号 R1228-7KQM/.test(await text('.detail')) && !await js(`document.querySelector('.detail .pick .cur')`), '关掉以后，这一页还看得到编号，选的那个清掉了，不会再发一遍');
    await js('__mock.d.offline=true');
    await tap(doing('bugWhat:0')); await tap(doing('bugGo'));
    await sleep(1200);
    check(/发送失败：连接失败/.test(await js(`document.querySelector('#sheet').textContent`)) && await js(`!!document.querySelector('#sheet [data-do=bugGo]')`), '没发出去：说原因，能再试');
    await js('goBack();__mock.d.offline=false;__mock.d.told="";Do.page("mind");HELP.report()');
    await sleep(100);
    check(await js('page') === 'bug' && await js(`document.querySelectorAll('.detail .pick button').length`) === 12 && await js(`mindLabel('report','')`) === '上报问题' && !await js(`mindPages().bug`) && !await js('__mock.d.told'), 'AI 助手给的「上报问题」，点了也是先选哪里不对');
    await tap(doing('page:gen'));
    await tap(doing('quit'));
    await shot('sheet-quit');
    await tap(doing('quitGo:never'));
    await sleep(60);
    check(await js(`JSON.stringify(__mock.d.quit)`) === '{"factory":false,"never":true}' && /正在退出/.test(await js(`document.querySelector('#sheet').textContent`)), '完全退出：先问一次，点了写着正在退出');
    await js('goBack()');
    await tap(doing('quit:factory'));
    await shot('sheet-rescue');
    check(await js(`__mock.d.quit.never`) === true, '紧急恢复原厂：没确认之前什么都不做');
    await tap(doing('quitGo:factory'));
    await sleep(60);
    check(await js(`__mock.d.quit.factory`) === true && /正在恢复/.test(await js(`document.querySelector('#sheet').textContent`)), '紧急恢复原厂');
    await js('goBack()');
    await shot('setup-gen');
    await tap(doing('page:horn'));
    await tap(doing('mode:1'));
    await sleep(200);
    check(await js('__mock.d.sandbox'), '演练模式');
    await tap('[data-tab=talk]');
    await js(`__mock.api.shout_mode({mode:'live'});refresh()`);
    await tap('#stage');
    await sleep(1500);
    await shot('talk-dry');
    await tap('#stage');
    await js(`__mock.api.shout_mode({mode:'send'})`);
    await js(`__mock.d.sandbox=false;refresh()`);
  },
  /* 打开软件时有新版 */
  async up() {
    const base = 'http://127.0.0.1:' + HTTP + '/', sheet = () => js(`document.querySelector('#mask').className ? document.querySelector('#sheet').textContent : ''`);
    const open = async (q, ms) => { await go(base + q, '[data-tab]'); await sleep(ms || 1700); };
    await open('?new=1');
    check(/有新版 1.9.0/.test(await sheet()) && /当前 1.8.0/.test(await sheet()), '一打开就问要不要更新');
    await shot('up-ask');
    const b = await js(`[].map.call(document.querySelectorAll('#sheet .foot button'),function(e){return [e.textContent,e.getBoundingClientRect().left,e.offsetWidth]})`);
    check(b.map(x => x[0]).join() === '更新,忽略,忽略此版本' && b[0][1] < b[1][1] && b[0][2] > b[2][2], '三个选择：更新在最左边，也最大');
    const [x, y] = await at('#stage');
    await touch('touchStart', x, y);
    await sleep(500);
    check(await js('__mock.d.talk.on') && !!await sheet(), '弹窗开着，左边照样能按住喊话');
    await touch('touchEnd');
    await js(`__mock.d.now=null;refresh()`);
    await tap(doing('close'));
    check(!await sheet() && await js('__mock.d.later') === 1, '忽略');
    await sleep(1500);
    await js('refresh()');
    await sleep(300);
    check(!await sheet() && await js(`document.querySelectorAll('.new').length`) === 1, '这次不再弹，「设置」上留着标记');
    await open('?new=1');
    await js(`(function(){var p=refresh();goBack();return p})()`);
    await sleep(300);
    check(!await sheet() && await js('__mock.d.later') === 1, '按返回键关掉，正好有一次刷新在路上，也不会又弹出来');
    await tap('[data-tab=setup]');
    await tap(doing('page:gen'));
    await tap(doing('update'));
    check(!/忽略$/.test((await js(`[].map.call(document.querySelectorAll('#sheet .foot button'),function(e){return e.textContent}).join()`))), '自己点进来看的，不用再放「忽略」');

    await open('?new=1');
    await tap(doing('up:skip'));
    await shot('up-skip');
    check(!await sheet() && await js('__mock.api.update({}).up.skip'), '忽略此版本');
    await js('refresh()');
    await sleep(1500);
    check(!await sheet() && !await js(`document.querySelectorAll('.new').length`), '以后不弹，也没有标记');
    await tap('[data-tab=setup]');
    await tap(doing('page:gen'));
    await shot('up-gen-skip');
    await tap(doing('update'));
    check(/不再弹窗/.test(await sheet()) && await js(`!!document.querySelector('[data-do="up:go"]')`), '想更新时，设置里还能更新');

    /* 2.0.0 的说明开头是作者的一封信，很长 */
    for (const q of ['?new=1&next=2.0.0&mail=1', '?new=1&next=2.0.0&mail=1&beta=1']) {
      await open(q);
      const r = await js(`(function(){var n=document.querySelector('.notes'),s=document.querySelector('#sheet').getBoundingClientRect(),b=document.querySelector('#sheet .body'),f=document.querySelector('#sheet .foot .btn').getBoundingClientRect();return n.scrollHeight>n.clientHeight&&n.scrollWidth<=n.clientWidth+1&&n.clientHeight>300&&b.scrollHeight<=b.clientHeight+1&&s.top>=0&&s.bottom<=innerHeight&&f.bottom<=s.bottom?'':[n.scrollHeight,n.clientHeight,n.scrollWidth,n.clientWidth,b.scrollHeight,b.clientHeight,s.top,s.bottom,f.bottom].join(' ')})()`);
      check(!r, '说明很长：只有它自己能滑，按钮一直看得到 ' + r);
      await sleep(900); const h = await js(`document.querySelector('.notes').clientHeight+' '+document.querySelector('#mask').className`); check(/^3\d\d show.*long.*half/.test(h), '刷新以后不跳来跳去 ' + h);
      check(await js(`(document.querySelector('.notes .b')||{textContent:''}).textContent`) === (/beta/.test(q) ? await js('LETTER.beta') : ''), '要更新到内测版的，说明第一句写明');
      await shot('up-long' + (/beta/.test(q) ? '-beta' : ''));
    }

    await open('?new=1&next=1.8.0+pre1');
    check(/有新版 1\.8\.0 pre1当前 1\.8\.0。/.test(await sheet()), '版本号没变、只加了 pre 号的，写得清楚');
    await shot('up-pre');

    await open('?new=1');
    /* 弹出来的同一刻就点：等它自己弹出来再点，电脑忙时会晚过那 0.6 秒 */
    await js(`updateSheet(true);document.querySelector('[data-do="up:go"]').click()`);
    check(await js(`!__mock.api.update({}).up.state`), '刚弹出来那一下点不动，免得误点');
    await sleep(900);
    await js(`__mock.d.set.music_on=true;__mock.api['music/play']({id:'m1'});refresh()`);
    await tap(doing('up:go'));
    await sleep(900);
    check(await js(`parseFloat(document.querySelector('.prog i').style.width)`) > 10, '下载时看得到进度');
    await shot('up-get');
    await sleep(2400);
    await shot('up-wait');
    check(/当前操作结束后/.test(await sheet()) && !await js('__mock.d.swapped'), '正在放歌，先等着');
    await js(`__mock.d.music.playing=false;__mock.up.hold='停好车、挂 P 挡后';refresh();1`);
    check(await till(`/停好车、挂 P 挡后自动重启更新/.test(document.querySelector('#sheet').textContent)`) && !await js('__mock.d.swapped'), '仪表正投着、车在走：等停好再换，写清楚', await sheet());
    await js(`__mock.up.hold='';__mock.api['music/play']({id:'m1'});refresh();1`); await till(`/当前操作结束后/.test(document.querySelector('#sheet').textContent)`);
    await tap(doing('up:now'));
    await sleep(500);
    check(await js('__mock.d.swapped && S.news') === '', '也可以不等，马上换');

    await open('?new=1&sys=1');
    await tap(doing('up:go'));
    await sleep(3200);
    await shot('up-sys');
    await tap(doing('up:keep'));
    await tap(doing('up:install'));
    check(await js('__mock.d.installed'), '自己换不了的：能安装，也能存出来');

    await open('?new=fell');
    check(!await sheet(), '换过没起来的那一版，不再弹');
    await tap('[data-tab=setup]');
    await tap(doing('page:gen'));
    await tap(doing('update'));
    await shot('up-fell');
    check(/更新失败/.test(await sheet()), '设置里说清楚，可以再试');

    await open('?legacy=1');
    check(await js("sheetKind==='move'") && /CarTalk/.test(await sheet()) && /Megaphone/.test(await sheet()) && /2027 年 1 月 12 日/.test(await sheet()), '旧包升级后提醒日落日期和新版名字');
    await shot('move');
    await tap(doing('up:reload')); await sleep(300);
    check(await js("__mock.d.reinstall==='reload'") && /正在下载并校验/.test(await sheet()), '在本机重新下载同版安装包，显示进度');
    await tap(doing('up:cancel')); await sleep(300);
    await tap(doing('close')); await sleep(400);
    check(await js('__mock.d.moved') && !await sheet(), '稍后提醒会记下来');
    await tap('[data-tab=setup]'); await tap(doing('page:gen')); await sleep(300);
    await tap(doing('move')); await sleep(750);
    await tap(doing('up:again')); await sleep(250);
    check(await js("__mock.d.reinstall==='again'"), '设置里可随时用本机安装包覆盖安装');
    await open('?icon=old');
    await tap('[data-tab=setup]');
    await tap(doing('page:gen'));
    check(/桌面名称更新为「鸣野」/.test(await text('.detail')), '桌面名称更新为「鸣野」，通用里有「重新安装」');
    await tap(doing('autoAgain:icon'));
    await shot('up-icon');
    check(/桌面会显示新名称和图标/.test(await sheet()) && !/定位/.test(await sheet()), '说清楚装的是哪一版、会保留什么');
    await tap(doing('autoOp:again'));
    check(await js(`__mock.d.auto.slice(-1)[0].op`) === 'again', '把现在这一版交给系统安装器');
    await js('closeSheet()');

    await open('?new=1&net=0&talking');
    check(!await sheet(), '正在喊话时不弹');
    await js(`__mock.d.talk.on=false;refresh()`);
    await sleep(500);
    check(/有新版/.test(await sheet()), '喊完了再弹');
    await tap('[data-tab=sound]');
    check(!await sheet() && await js('__mock.d.later') === 1, '去别的页，就当是忽略');
    check(await js('__mock.d.shown'), '界面画出来以后，告诉过原生');
    await open('');
  },
  /* 声浪：踩踏板、换挡、换发动机和仪表、车内车外、跟随行车 */
  async rev() {
    const sheet = () => js(`$('#mask').className ? $('#sheet').textContent : ''`), W1 = k => js('__mock.W.' + k), ds = () => js(`document.querySelectorAll('.ds').length===1&&!!$('.ds.on')&&RV.key===R.look+R.car`);
    const see = async q => { await go('http://127.0.0.1:' + HTTP + '/?bg=0&' + q, '[data-tab]'); await sleep(300); await tap('[data-tab=rev]'); await till(`!!$('.ds.on')`); };
    /** 踏板上按多深的那一点 */
    const spot = async (pad, deep) => js(`(function(){var r=$('.pad.${pad}').getBoundingClientRect();return {x:r.left+r.width/2,y:r.bottom-r.height*${deep}*0.88}})()`);
    const feet = (type, p) => send('Input.dispatchTouchEvent', {type, touchPoints: p});
    await see('');
    check(await ds() && /地狱猫/.test(await text('.rr')) && /黄盘跑车/.test(await text('.rr')) && await js(`document.querySelectorAll('.ds img').length>4`), '打开就有仪表，写着哪台发动机、哪套仪表');
    await shot('rev');
    let gas = await spot('gas', 0.9);
    await touch('touchStart', gas.x, gas.y); await sleep(60); await touch('touchEnd');
    check(await js(`/先点「启动」/.test($('#toast').textContent)`) && await W1('state') === 0, '没启动就踩，告诉他先点「启动」');
    await tap(doing('revStart'));
    check(await till('RV.state===2') && await till(`/停止地狱猫/.test($('#rail').textContent)`) && await js(`$('#stop').className.indexOf('dry')>0`), '启动了，左下角能停；车内响的不用橙色');
    check(await W1('mode') === 1 && await text('.rr .seg .cur') === '自动', '一开始就是自动挡，踩了油门车速会走');

    await still();
    gas = await spot('gas', 0.9);
    const low = await spot('gas', 0.3), brake = await spot('brake', 0.8);
    await feet('touchStart', [Object.assign({id: 0}, gas)]);
    check(await till('__mock.W.gas>0.85&&__mock.W.gas<0.95') && await till('__mock.W.rpm>4500'), '按在哪里就是踩多深，转速跟着上来');
    const bar = k => js(`(function(){var e=$('.pad.${k} em').getBoundingClientRect(),i=$('.pad.${k} i').getBoundingClientRect();return [Math.round(100-100*i.height/e.height),parseInt($('.pad.${k} s').textContent),e.width]})()`), b1 = await bar('gas');
    check(b1[0] > 80 && Math.abs(b1[0] - b1[1]) < 6 && b1[2] >= 44, '踏板边上的力度条跟着走，写着百分之 ' + b1[1]);
    check(await till(`RV.v.spd>20&&RV.v.num>3000`) && await js(`(function(){var s=[].map.call(document.querySelectorAll('.ds text'),function(e){return e.textContent});return s.indexOf(String(RV.v.spd))>=0&&s.indexOf(String(RV.v.num))>=0})()`), '没跟着实车时，车速和转速也算出来写在仪表上');
    await shot('rev-gas');
    await feet('touchMove', [{x: low.x, y: low.y, id: 0}]);
    check(await till('Math.abs(__mock.W.gas-0.3)<0.03'), '按住往下推，收一点油');
    await feet('touchMove', [{x: low.x + 900, y: low.y, id: 0}]);
    await sleep(120);
    check(await js('Math.abs(__mock.W.gas-0.3)<0.03'), '手指滑出踏板也不会松掉');
    await feet('touchMove', [{x: low.x, y: low.y, id: 0}, Object.assign({id: 1}, brake)]);
    check(await till('__mock.W.gas>0.2&&__mock.W.brake>0.7'), '油门、刹车能一起踩');
    await feet('touchMove', [{x: low.x, y: low.y, id: 0}]);
    check(await till('__mock.W.gas>0.2&&__mock.W.brake===0'), '松开一个，另一个还踩着');
    await touch('touchEnd');
    check(await till('__mock.W.gas===0'), '松手就收油');

    await till('__mock.W.kmh<1&&__mock.W.gear===1');
    const paddle = await js(`[].map.call(document.querySelectorAll('.paddle .btn'),function(e){var r=e.getBoundingClientRect();return e.textContent+':'+(r.width>=180&&r.height>=160)}).join()`);
    check(paddle === '降挡:true,升挡:true', '自动挡时也有升挡、降挡两个大按钮', paddle);
    await tap(doing('revGear:1'));
    check(await W1('gear') === 2 && await W1('mode') === 2 && await till(`$('.rr .seg .cur').textContent==='手动'`), '点升挡就换，同时改成手动');
    await tap(doing('revGear:1'));
    check(await W1('gear') === 3, '再点再升');
    await tap(doing('revGear:-1'));
    check(await W1('gear') === 2, '点降挡退一挡');
    await shot('rev-hand');
    /* 顶在限转上：断油一秒八次，页面不跟着重画 */
    await tap(doing('revMode:0'));
    await js(`window.__n=0;window.__p=V.rev.paint;V.rev.paint=function(){window.__n++;return window.__p.apply(this,arguments)}`);
    gas = await spot('gas', 0.95);
    await feet('touchStart', [Object.assign({id: 0}, gas)]);
    await till('RV.v.cut'); await js('window.__n=0'); await sleep(1500);
    check(await js('RV.v.cut===1&&window.__n<=3'), '顶在限转上，页面不会一直重画', '1.5 秒重画 ' + await js('window.__n') + ' 次');
    await touch('touchEnd');
    await js('V.rev.paint=window.__p');

    await tap(doing('revCars'));
    const n = await js(`document.querySelectorAll('#sheet .say').length`), want = await js(`__CARS.length`);
    check(n === want && n >= 20 && /转子/.test(await sheet()) && /GT-R/.test(await sheet()) && /不是实车录音/.test(await sheet()), '能选的发动机有 ' + n + ' 台，写明声音是合成的');
    await shot('rev-cars');
    await tap(doing('revCar:rx7'));
    check(await W1('car') === 'rx7' && await till(`/RX-7/.test($('.rr').textContent)`) && await till(`document.querySelectorAll('.ds').length===1&&!!$('.ds.on')&&RV.key===R.look+R.car`) && !await sheet(), '换了发动机，仪表跟着重摆');

    const looks = await js('LOOKS.map(function(x){return x[0]})');
    await tap(doing('revLooks'));
    check(await js(`document.querySelectorAll('.looks img').length`) === looks.length && await till(`[].every.call(document.querySelectorAll('.looks img'),function(i){return i.complete&&i.naturalWidth>300})`), looks.length + ' 套仪表都有小图');
    await shot('rev-looks');
    await js('closeSheet()');
    let bad = '';
    for (const id of looks) {
      await js(`Do.revLook('${id}')`);
      if (!await till(`document.querySelectorAll('.ds').length===1&&!!$('.ds.on')&&RV.key==='${id}rx7'&&RV.dash.id==='${id}'`)) bad += ' ' + id;
    }
    check(!bad, '每一套都换得上，旧的收掉', bad);
    await js(`Do.revLook('yellow')`);

    await tap(doing('revSound'));
    await tap(doing('revTune:pipe:2')); await tap(doing('revTune:pops:2')); await tap(doing('revTune:turbo:2')); await tap(doing('revTune:echo:1'));
    check(await js('[__mock.W.pipe,__mock.W.pops,__mock.W.turbo,__mock.W.echo].join()') === '2,2,2,1' && await js(`(function(){var b=$('#sheet .body');return b.scrollHeight<=b.clientHeight+1})()`), '排气、回火、涡轮声、回声都能改，一屏放得下');
    await shot('rev-sound');
    await js('closeSheet()'); await sleep(200);

    await tap(doing('revOut:1'));
    check(/音量不宜过高，时间不宜过长，否则会损伤喇叭/.test(await sheet()) && !await W1('out'), '换到车外先说清楚');
    await shot('rev-out');
    await sleep(700);
    await tap('#sheet .foot ' + doing('close'));
    check(!await W1('out'), '点取消就不换');
    await tap(doing('revOut:1')); await sleep(700);
    await tap(doing('hornGo'));
    check(await W1('out') === true && await till(`$('#stop').className.trim()==='live'`) && await till(`!!$('.rr [data-lvl=rev_out]')`), '确认了才换到车外，左下角变橙色，音量也分开调');
    await shot('rev-outside');
    const [vx, vy] = await at('.rr [data-lvl=rev_out]');
    await touch('touchStart', vx + 60, vy); await sleep(60); await touch('touchEnd');
    check(await till('__mock.W.volOut!==5') && await W1('vol') === 7, '只改车外的音量');

    await tap(doing('revOut:0')); await till('!__mock.W.out'); await tap(doing('revOut:1')); await sleep(300);
    check(!!await sheet() && !await js(`$('#sheet .tick').classList.contains('on')`), '没勾「下次不再提示」，下次还问');
    await tap(doing('hornSkip')); check(await till(`$('#sheet .tick').classList.contains('on')`), '能勾上「下次不再提示」');
    await shot('rev-out-skip');
    await tap(doing('hornGo')); await till('__mock.W.out');
    await tap(doing('revOut:0')); await till('!__mock.W.out'); await tap(doing('revOut:1'));
    check(await till('__mock.W.out') && !await sheet() && await js('__mock.d.said.rev&&!__mock.d.said.song'), '勾过就直接换，唱歌的还照样问');

    /* 两边一起放：车内外的音量都能调，没对齐能自己挪；跟随行车时车外只在停着的时候响 */
    await tap(doing('revOut:0')); await till('!__mock.W.out'); await js('__mock.d.said.rev=false;refresh()'); await till('!S.said.rev');
    await tap(doing('revOut:2'));
    check(/开车后只在车内响/.test(await sheet()) && /两边才对得齐/.test(await sheet()) && !await W1('out'), '选两边也先说清楚，写明车内的跟着晚');
    await sleep(700); await tap(doing('hornGo'));
    check(await till(`__mock.W.both&&__mock.W.out&&document.querySelectorAll('.rr .lvl').length===2&&$('.rr ` + doing('revOut:2') + `').className==='cur'`) && await js(`$('.rr').scrollHeight<=$('.rr').clientHeight+1`), '两边都响：车内、车外的音量各有一条，一屏放得下');
    await shot('rev-both');
    const [nx, ny] = await at('.rr [data-lvl=rev_in]');
    await touch('touchStart', nx + 60, ny); await sleep(60); await touch('touchEnd');
    check(await till('__mock.W.vol!==7'), '车内的音量单独调');
    await tap(doing('revSound')); await tap(doing('revTune:gap:3'));
    check(await W1('gap') === 3 && await js(`(function(){var b=$('#sheet .body');return b.scrollHeight<=b.clientHeight+1})()`), '听着没对齐，能把车内的往前、往后挪');
    await shot('rev-gap');
    await js('closeSheet()'); await sleep(200);
    await js('__mock.W.slow=true;V.rev.timer()');
    check(await till(`/和车内对不齐/.test($('.rm .tip').textContent)`), '车外只能一片一片放的车，写明对不齐');
    await js('__mock.W.slow=false;__mock.W.real={kmh:0,brake:0,lever:1,gear:0,gas:0}');
    await tap('.rr ' + doing('revFollow:1'));
    check(await till(`__mock.W.mode===3&&__mock.W.out&&__mock.W.both&&!$('.rr ` + doing('revOut:1') + `')&&!!$('.rr ` + doing('revOut:2') + `')`) && await js(`$('.rr').scrollHeight<=$('.rr').clientHeight+1`), '停着打开跟随行车，两边接着响，不能只选车外');
    await shot('rev-both-follow');
    await js('__mock.W.bus.sw=2;V.rev.timer()'); await till('R.reads.sw===2'); await tap(doing('revSound'));
    const cutAt = await js(`(function(){var b=$('#sheet .body').getBoundingClientRect(),n=document.querySelectorAll('#sheet .line'),r=n[5].getBoundingClientRect();return n.length+' '+Math.round((b.bottom-r.top)/r.height*100)})()`);
    check(/^7 ([3-7]\d)$/.test(cutAt), '两边都响、又在读总线，音效多两行：第六行露一半，看得出要往下滑', cutAt);
    await shot('rev-sound-most');
    check(await js(`(function(){var b=$('#sheet .body'),s=$('#sheet .sw.on');b.scrollTop=9999;return s.getBoundingClientRect().bottom<=b.getBoundingClientRect().bottom})()`), '滑到底就是「读车内总线」');
    await js('closeSheet();__mock.W.bus.sw=0'); await sleep(200);
    await tap('.rr ' + doing('revFollow:0')); await till('!RV.state&&!__mock.W.state');
    await js('__mock.W.out=true;__mock.W.both=false;__mock.W.vol=7;V.rev.timer()'); await till('R.out&&!R.both');
    await tap(doing('revStart')); await till('RV.state===2');

    await js('__mock.W.real={kmh:43,brake:1,lever:4,gear:3,gas:0}');
    await tap('.rr ' + doing('revFollow:1'));
    check(await till('__mock.W.mode===3') && !await W1('out') && await till(`$('.pads').className==='pads see'`) && /车速、挡位、刹车从车上读取，油门是估算的。/.test(await text('.pace')) && !await js(`!!$('.paddle .btn')`), '跟随行车：自动换回车内，踏板只给看，写明哪些是车上读的');
    check(await till(`RV.v.brake>0.95&&RV.v.gear===3&&RV.v.spd===43`) && (await bar('brake'))[0] > 95 && await text('.pad.brake s') === '踩下', '车上的刹车、挡位、车速照着显示');
    await shot('rev-follow');
    for (let n = 1; n <= 9; n++) {
      await js('Object.assign(__mock.W.real,{gear:' + n + ',manual:true,measured:true,gas:62,brakePct:17})');
      check(await till("$('.road-sign').textContent==='M" + n + "' && RV.v.gear===" + n), '手动挡按实车显示 M' + n);
    }
    check(await till("$('.pad.gas b').textContent==='油门' && $('.pad.gas s').textContent==='62%' && $('.pad.brake s').textContent==='17%'"), '实测油门、刹车显示百分比');
    check(await js("$('.road-sign').getBoundingClientRect().right<=$('.rm').getBoundingClientRect().left && +$('.road-rpm .n').textContent>0"), '挡位不盖住仪表，跟车时显示模拟转速');
    await shot('rev-m9');
    /* 车内总线：读到了能选转速照谁的，左边写出真发动机的转速；没读到说为什么 */
    const fits = `(function(){var l=$('.rl').getBoundingClientRect(),p=$('.pads').getBoundingClientRect(),e=$('.pace').lastElementChild.getBoundingClientRect();return p.height>=200&&e.bottom<=l.bottom&&$('.rr').scrollHeight<=$('.rr').clientHeight+1})()`;
    await js('__mock.W.bus={bus:true,why:"",again:false};__mock.W.real.eng=0;V.rev.timer()');
    check(await till(`!!$('.rr ` + doing('revCopy:1') + `')`) && await till(`$('.real').textContent==='发动机停着'`) && /^车速、挡位、刹车、油门来自车内总线。/.test(await text('.pace')) && !await js(`!!$('.rr .road-rpm')`) && await js(fits), '总线读到了：写明来自总线，能选转速照谁的，纯电跑时写发动机停着');
    await tap('.rr ' + doing('revCopy:1'));
    check(await till(`__mock.W.copy===true&&/发动机停着，先照车算/.test($('.pace').textContent)`) && await js(fits), '选了照发动机的，它停着时说清楚先照车算');
    await js('__mock.W.real.eng=1734');
    check(await till(`$('.real').textContent.replace(/ /g,'')==='发动机1730r/min'&&!/先照车算/.test($('.pace').textContent)`) && await js(fits), '发动机转起来，显示它的转速');
    await shot('rev-engine');
    await js('__mock.W.bus={bus:false,why:"没读到：拒绝登录",again:true};__mock.W.real.eng=null;V.rev.timer()');
    check(await till(`/车内总线没读到：拒绝登录/.test($('.pace').textContent)&&!$('.real').textContent`) && await js(fits), '总线没读到：说为什么');
    await js('__mock.W.bus.why="上次读的时候，车机重启了。熄过火或刚更新过，点“再试”";__mock.W.real.measured=false;V.rev.timer()');
    check(await till(`/车内总线：上次读的时候/.test($('.pace').textContent)`) && await js(fits), '最长的那句也放得下', await js(`[$('.pads').offsetHeight,$('.pace').offsetHeight,$('.rl').scrollHeight-$('.rl').clientHeight].join()`));
    await shot('rev-nobus');
    await tap('.pace ' + doing('revBus'));
    check(await till(`__mock.W.bus.bus&&!$('.pace .btn')`), '点再试就再连一次');
    /* 不想让它读总线的，能关 */
    await js('__mock.W.bus.sw=2;V.rev.timer()'); await till('R.reads.sw===2'); await tap(doing('revSound'));
    check(await js(`!!$('#sheet .sw.on[data-do="revBusOn:0"]')`) && /只读/.test(await sheet()), '跟随行车时，音效里有「读车内总线」的开关');
    await shot('rev-bus');
    await tap(doing('revBusOn:0'));
    check(await till(`__mock.W.bus.sw===1&&!$('#sheet .sw.on')&&/车内总线没在读，在「音效」里打开/.test($('.pace').textContent)`) && await js(fits), '关了就不读，旁边写明在哪打开');
    await shot('rev-busoff');
    await tap(doing('revBusOn:1'));
    check(await till(`__mock.W.bus.sw===2&&!!$('#sheet .sw.on')&&!/没在读/.test($('.pace').textContent)`), '再打开就接着读');
    await js('closeSheet()'); await sleep(200);
    await tap('.rr ' + doing('revCopy:0')); await till('!__mock.W.copy');
    await js('__mock.W.bus={bus:false,why:"",again:false,sw:0};V.rev.timer()');
    check(await till(`!!$('.rr .road-rpm')`), '没有总线的车还是老样子');
    await tap(doing('revSound')); check(!/总线/.test(await sheet()), '音效里也没有那个开关'); await js('closeSheet()'); await sleep(200);
    await js('__mock.W.real.measured=true;V.rev.timer()'); await till("$('.pad.gas b').textContent==='油门'");
    await js('__mock.W.real.measured=false');
    check(await till("$('.pad.gas b').textContent==='油门估算'"), '实测消失后标明估算');
    gas = await spot('gas', 0.9);
    await touch('touchStart', gas.x, gas.y); await sleep(80); await touch('touchEnd');
    check(await js('RV.gas===0'), '跟随行车时踩屏幕没用');
    let sign = '';
    for (const k of [1, 2, 3]) { await js(`__mock.W.real={kmh:0,brake:0,lever:${k},gear:${k === 2 ? 1 : 0},gas:0}`); await till(`RV.v.lever===${k}`); sign += await js('dGear(RV.v)'); }
    check(sign === 'PRN', 'P、R、N 照挡杆写', sign);
    await tap('[data-tab=scene]'); await sleep(300);
    check(await W1('state') === 2 && /停止/.test(await text('#rail')), '跟着车速的，离开这一页接着响');
    await tap('[data-tab=rev]'); await till(`!!$('.ds.on')`);
    await tap(doing('revFollow:0'));
    await till('!RV.state');
    await tap(doing('revMode:0'));
    await tap(doing('revStart'));
    await till('RV.state===2');
    await tap(doing('revWide'));
    check(await js(`document.body.classList.contains('wide')&&getComputedStyle($('#rail')).display==='none'`) && await till(`!!$('.ds.on')&&$('.ds.on').offsetWidth>2200`), '全屏：两边的按钮收起来，仪表变宽');
    await shot('rev-wide');
    await tap('.rm ' + doing('revWide'));
    check(!await js(`document.body.classList.contains('wide')`), '点小叉回来');
    await tap(doing('revWide')); await js('goBack()'); await sleep(200);
    check(!await js(`document.body.classList.contains('wide')`) && await js('tab') === 'rev', '按返回键也先退出全屏');
    await tap('[data-tab=talk]');
    check(await till('__mock.W.state===0'), '离开这一页就熄火');

    await see('rev=1');
    check(await till('RV.state===2'), '打开时已经在响的，接着显示');
    await js('Do.stop()');
    check(await till('__mock.W.state===0'), '左下角的停止能停');
    await see('locked=1');
    check(await js(`getComputedStyle($('.pads')).display`) === 'none' && /行驶中不能踩/.test(await text('.pace')), '开着车不能踩');
    await shot('rev-locked');
    await tap('.pace ' + doing('revFollow:1'));
    check(await till('RV.state===2'), '打开跟随行车即自动启动');
    await tap('.rr ' + doing('revFollow:0'));
    check(await till('!RV.state && !__mock.W.state && __mock.W.mode===1'), '关闭跟随行车，声浪随即停止');
    await see('pace=0');
    check(/读不到车速/.test(await text('.rr')) && !await js(`!!$('.rr .sw')`), '读不到车速的车，说清楚');
    await see('reads=0');
    await tap('.rr ' + doing('revFollow:1'));
    check(await till(`$('.pads').className==='pads see one'`) && /^车速从车上读取/.test(await text('.pace')) && await js(`getComputedStyle($('.pad.brake')).display`) === 'none', '只读得到车速的车：不放刹车，也写明白');
    await see('rev=1');
    await js('__mock.d.talk.on=true');
    check(await till(`/先不出声/.test($('.rm .tip').textContent)`), '麦克风开着时说明为什么没声音');
    await js('__mock.d.talk.on=false;__mock.W.out=true;__mock.W.wait=2');
    check(await till(`/第一次要先试车外喇叭，约 10 秒/.test($('.rm .tip').textContent)`), '第一次用车外，说明要等多久');
    await js('__mock.W.wait=1');
    check(await till(`/正在接通车外/.test($('.rm .tip').textContent)`), '以后只说正在接通');
    await js('__mock.W.wait=0');
    check(await till(`!$('.rm .tip').textContent`), '接通了就不说了');
  },
  /* 顶在限转上（一秒断油八次）、收油放炮时，大块的东西不能跟着一闪一闪 */
  async calm() {
    await go('http://127.0.0.1:' + HTTP + '/?bg=0', '[data-tab]'); await tap('[data-tab=rev]'); await till(`!!$('.ds.on')`);
    const r = await js(`new Promise(function(done){
      var ids=LOOKS.map(function(x){return x[0]}),E=RL.filter(function(x){return x.id==='hellcat'})[0],box=document.createElement('div'),C=Node1.prototype.css,A=Node1.prototype.a,log=null,T=0,out={};
      box.style.cssText='position:fixed;left:0;top:0;width:1536px;height:980px;z-index:99';document.body.appendChild(box);
      function hear(n,k,v){if(!log||!/opacity|fill|stroke$|display|visibility|color|background/.test(k))return;var e=log.get(n);if(!e)log.set(n,e={});(e[k]=e[k]||[]).push([T,v])}
      Node1.prototype.css=function(k,v){if(this.was['_'+k]!==String(v))hear(this,k,v);return C.call(this,k,v)};
      Node1.prototype.a=function(k,v){if(this.was[k]!==String(v))hear(this,k,v);return A.call(this,k,v)};
      /* 来回变了几次：透明度差两成以上才算一次，颜色变一次算一次。返回最忙的那一秒 */
      function flips(l,k){var at=[],most=0,op=/opacity/.test(k),last=op?+l[0][1]:0,way=0;
        l.forEach(function(x){if(!op){at.push(x[0]);return}var v=+x[1];if(Math.abs(v-last)>=0.2){var w=v>last?1:-1;if(w!==way){at.push(x[0]);way=w}last=v}else if(way&&(v-last)*way>0)last=v});
        at.forEach(function(t,i){var n=0;for(var j=i;j<at.length&&at[j]<t+1;j++)n++;most=Math.max(most,n)});return most}
      (function next(i){
        if(i===ids.length){Node1.prototype.css=C;Node1.prototype.a=A;box.remove();return done(out)}
        var d=dashOpen(box,ids[i],E,function(){
          var v=revNew([2,E.cut,0,0,90,80,0,0,100,0,0],0),bad=[];log=new Map();
          for(var f=0;f<330;f++){T=f/60;var up=T>3,cut=!up&&Math.floor(T*16)%2;
            revStep(v,[2,up?Math.max(E.idle,E.cut-(T-3)*1500):E.cut-cut*170,Math.round(900+(up?-60*(T-3):40*T)),2,up?0:cut?40:95,up?10:80,cut,Math.floor(T*(up?12:5)),up?0:100,0,0],1/60);d.draw(v)}
          log.forEach(function(e,n){var r=n.el.getBoundingClientRect(),big=r.width*r.height/1536/980;if(big<0.02)return;for(var k in e){var m=flips(e[k],k);if(m>5)bad.push(k+' 一秒 '+m+' 次，占 '+Math.round(big*100)+'%：'+n.el.outerHTML.slice(0,70))}});
          log=null;out[ids[i]]=bad;d.drop();setTimeout(function(){next(i+1)},0)});
      })(0)})`);
    for (const id of Object.keys(r)) check(!r[id].length, id + '：断油、放炮时大块的东西不闪', r[id].slice(0, 3).join(' | '));
    check(Object.keys(r).length >= 13, '每一套都看过');
    /* 踩油门、换挡、每秒问一次状态的时候，页面不能把图重新装一遍，重装会白一下 */
    await tap(doing('revStart'));
    check(await till('RV.state===2'), '启动了');
    await sleep(600);
    await js(`window.__new={};window.__eye=new MutationObserver(function(l){l.forEach(function(m){[].forEach.call(m.addedNodes,function(x){if(x.nodeType===1){var k=m.target.getAttribute('class')||m.target.tagName;__new[k]=(__new[k]||0)+1}})})});__eye.observe($('.rm'),{childList:true,subtree:true})`);
    const [gx, gy] = await at('[data-pad=gas]');
    await touch('touchStart', gx, gy - 80); await sleep(1500); await touch('touchEnd'); await sleep(500);
    await tap(doing('revGear:1')); await js('refresh()'); await sleep(1200);
    const born = await js('__eye.disconnect();__new');
    check(!Object.keys(born).length, '踩油门、换挡、刷新状态，仪表都不重新装', JSON.stringify(born));
  },
  /* 每套仪表配每台发动机，几种宽窄、几种样子：画得出来，没有算坏的数，字体里都有这些字 */
  async dash() {
    await go('http://127.0.0.1:' + HTTP + '/dash.html?id=yellow', '.ds.on');
    const looks = await js('LOOKS.map(function(x){return x[0]})'), glyphs = require('./glyphs.js'), UI = path.join(__dirname, '../assets/ui'), have = {};
    const font = f => have[f] = have[f] || (f === 'H' ? glyphs(path.join(UI, 'fonts/NotoSansSC-Bold.woff2')) : f === 'N' ? glyphs(path.join(UI, 'fonts/BarlowCondensed-SemiBold.woff2')) : fs.existsSync(path.join(UI, 'dash', f + '.woff2')) ? glyphs(path.join(UI, 'dash', f + '.woff2')) : new Set());
    for (const id of looks) {
      const r = await js(`new Promise(function(done){
        var box=document.getElementById('box'),bad={},words={},slow=0,all=0,i=0,jobs=[];
        CARS.forEach(function(E,n){jobs.push([E,n%3===0?1536:n%3===1?2276:1078])});
        function next(){
          if(i===jobs.length)return done({bad:Object.keys(bad).slice(0,6),words:words,slow:slow,all:all});
          var E=jobs[i][0];box.style.width=jobs[i][1]+'px';box.style.height='980px';box.style.right='auto';i++;
          var d=dashOpen(box,'${id}',E,function(){
            var base=state(3),t=0;base.name=E.name;
            [{on:0,rpm:0,kmh:0,gear:0,load:0,boost:0,gas:0},{on:1,rpm:220,gear:0},{on:2,rpm:E.idle,kmh:0,gear:0,load:4,boost:0,gas:0},{rpm:E.red*0.7,kmh:E.fast*0.4,gear:2},{rpm:E.cut,kmh:E.fast,gear:E.gears,cut:1,flash:1,g:1.6,lat:-1.3},{rpm:E.cut*1.1,kmh:E.fast*1.1,gear:9,g:-1.6,lat:1.3,brake:1,best:0,mute:16,launch:4,shift:2},{rpm:E.idle,kmh:0,gear:0,lever:1},{rpm:E.idle*1.2,kmh:7,gear:1,lever:2}].forEach(function(x){
              for(var k=0;k<4;k++){t+=0.4;var v=Object.assign({},base,x,{t:t,dist:t*40,way:t*30,dt:0.016});v.lim=v.cut?1:0;v.pop=v.puff=v.flash;v.num=Math.round(v.rpm/10)*10;v.spd=Math.round(v.kmh);try{var a=performance.now();d.draw(v);slow=Math.max(slow,performance.now()-a);all+=performance.now()-a}catch(e){bad[E.id+' '+(e.stack||e).slice(0,200)]=1}}
              var h=box.innerHTML.match(/[^"<>]{0,40}(?:NaN|undefined|Infinity)[^"<>]{0,20}/);if(h)bad[E.id+' '+h[0]]=1;
              [].forEach.call(box.querySelectorAll('text,tspan,div'),function(e){var s='';[].forEach.call(e.childNodes,function(c){if(c.nodeType===3)s+=c.data});if(s.trim()){var f=getComputedStyle(e).fontFamily;words[f]=(words[f]||'');for(var c=0;c<s.length;c++)if(words[f].indexOf(s[c])<0)words[f]+=s[c]}});
            });
            d.drop();setTimeout(next,0)});
        }
        next()})`);
      const gone = [];
      for (const f of Object.keys(r.words)) { const use = f.split(',').map(x => x.trim().replace(/"/g, '')).filter(x => !/^(sans-serif|serif|monospace|SYS)$/.test(x)); for (const c of r.words[f]) if (c !== ' ' && c !== '\u00a0' && !use.some(x => font(x).has(c.codePointAt(0)))) gone.push(f + ':' + c); }
      check(!r.bad.length && !gone.length, id + '：' + (await js('CARS.length')) + ' 台发动机都画得对，字都有' + (r.bad.length ? ' ' + r.bad.join(' | ') : '') + (gone.length ? ' 缺字 ' + gone.slice(0, 12).join(' ') : ''));
    }
  },
  async light() {
    await js(`__mock.d.theme='light';__mock.d.set.music_on=true;refresh()`);
    await tap('[data-tab=talk]');
    await sleep(200);
    await shot('light-talk');
    await tap('[data-tab=sound]');
    await shot('light-say');
    await tap(doing('kind:sfx'));
    await tap('.tile', 7);
    await sleep(1500);
    await shot('light-sound');
    await tap('[data-tab=song]');
    await sleep(200);
    await shot('light-song');
    await tap('[data-tab=scene]');
    await sleep(200);
    await shot('light-scene');
    await tap('[data-tab=setup]');
    await sleep(200);
    await shot('light-setup');
    await js(`__mock.mind.on();Do.page('mind');Do.mindQuick('3')`);
    await till('MD.busy&&MD.now.length>4');
    await till('!MD.busy');
    await shot('light-mind');
    await js('Do.mindSet()');
    await sleep(200);
    await shot('light-mind-set');
    await js('goBack()');
    await tap('[data-tab=rev]');
    await till(`!!$('.ds.on')`);
    await shot('light-rev');
    await js(`__mock.say('说了 10 秒了。一次放太久可能伤到车外喇叭，最好分几次说', true);refresh()`);
    await sleep(300);
    await shot('light-long');
  },
  /* 手机扫码打开的网页 */
  async phone() {
    await send('Emulation.setDeviceMetricsOverride', {width: 390, height: 844, deviceScaleFactor: 2, mobile: true});
    await go('http://127.0.0.1:' + HTTP + '/phone', '#sounds li');
    await sleep(300);
    check(await js(`document.querySelector('#appgo').textContent`) === '安装手机端 1.8.0', '网页上写明是哪一版');
    check(await js(`!document.querySelector('#app').hidden && /1.6 MB/.test(document.querySelector('#appnote').textContent) && document.querySelector('#app a').getAttribute('href') === '/app.apk'`), '扫码打开就能装手机端');
    const pick = async (sel, names) => {
      const files = names.map(n => { const f = path.join(tmp, n); fs.writeFileSync(f, Buffer.alloc(300000)); return f; });
      const {root} = await send('DOM.getDocument'), {nodeId} = await send('DOM.querySelector', {nodeId: root.nodeId, selector: sel});
      await send('DOM.setFileInputFiles', {files, nodeId});
      await js(`document.querySelector(${JSON.stringify(sel)}).dispatchEvent(new Event('change',{bubbles:true}))`);
    };
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'ct-up-'));
    await pick('[data-to=up]', ['欢迎光临.mp3', '露营 & 开饭.wav']);
    await sleep(250);
    await shot('phone-up');
    await sleep(1200);
    check(await js(`[].map.call(document.querySelectorAll('#sounds b'),function(b){return b.textContent}).join('|')`) === '叮咚礼貌提醒|谢谢礼让|欢迎光临|露营 & 开饭' && await js(`document.querySelectorAll('#q_up li').length`) === 0, '一次选两个音效，依次传完');
    await pick('[data-to=up_song]', ['公路向西.flac', '下载的歌.ncm']);
    check(await till(`document.querySelectorAll('#songs li').length===2&&/加密/.test(document.querySelector('#q_up_song').textContent)`), '歌曲传进去；加密的说明原因');
    await pick('[data-to=up_song]', ['公路向西.lrc']);
    check(await till(`document.querySelectorAll('#q_up_song li').length===1&&/公路向西\.flac.*有歌词/.test(document.querySelector('#songs').textContent)`) && await js(`document.querySelectorAll('#songs li').length`) === 2, '歌词一起传，歌名后面写着有歌词');
    await js(`window.confirm=function(){return true};document.querySelector('#sounds [data-del]').click()`);
    await sleep(200);
    check(await js(`document.querySelectorAll('#sounds li').length`) === 3, '删除');
    await shot('phone');
    fs.rmSync(tmp, {recursive: true});
  },
  /* 自动播放：加一条、挑电台、选地点、改、删；没有定位权限时怎么办 */
  async auto() {
    const base = 'http://127.0.0.1:' + HTTP + '/?bg=0', list = () => js('__mock.auto.list'), now = () => js('__mock.auto.now'), box = () => text('#sheet'), page = () => text('.detail'), cur = k => js(`(document.querySelector('[data-do^="autoSet:${k}:"].cur')||{}).textContent`);
    const see = async q => { await go(base + q, '[data-tab]'); await sleep(300); await tap('[data-tab=scene]'); await tap(doing('scene:auto')); await sleep(200); };
    await see('');
    await shot('auto-none');
    check(/还没有添加/.test(await page()) && /时间胶囊/.test(await page()) && await text('.list .cur .t') === '自动播放', '一条都没有时给几个现成的，提醒原车也会播放');
    await tap(doing('autoNew:1'));
    await shot('auto-pod');
    check(await cur('days') === '工作日' && await cur('hours') === '早上' && await cur('min') === '一期' && /网事头条/.test(await box()) && await js(`[].map.call(document.querySelectorAll('.step .n'),function(e){return e.textContent}).join()`) === '5:00,10:00', '点现成的，都填好了');
    await tap(doing('autoSave'));
    check(await till(`!sheetPaint&&__mock.auto.list.length===1`) && (await list())[0].days === 31 && (await list())[0].min === -1 && /上车时，工作日 5:00 到 10:00，放完一期/.test(await page()), '保存后在单子里，写着什么时候放多久');

    await tap(doing('autoNew'));
    await tap(doing('autoTry'));
    check(/还没有选放什么/.test(await text('#toast')), '没选就试听：说一声');
    await tap(doing('autoPick'));
    check(await till(`document.querySelectorAll('#sheet .line').length===8`), '自带 8 个电台');
    await shot('auto-pick');
    await tap(doing('autoKind:pod'));
    check(await till(`/网事头条/.test($('#sheet').textContent)`), '换成播客');
    await tap(doing('autoKind:radio'));
    await till(`/中国之声/.test($('#sheet').textContent)`);
    await js(`(function(){var e=$('#a_q');e.value='北京';e.dispatchEvent(new Event('input',{bubbles:true}))})()`);
    await tap(doing('autoSeek'));
    check(await till(`/北京交通广播/.test($('#sheet').textContent)`) && await js(`$('#a_q').value`) === '北京', '按名字搜，搜完字还在');
    await shot('auto-found');
    await tap(doing('autoHear:0'));
    check(await till(`__mock.auto.now&&__mock.auto.now.state==='on'&&$('[data-do="autoOp:stop"]')&&$('#sheet [data-do="autoOp:stop"]').textContent==='停止'`) && await js('S.inside') === '北京交通广播', '先试听');
    await tap(doing('autoTake:0'));
    check(await till(`/北京交通广播/.test($('#sheet').textContent)&&!!$('.au')&&!__mock.auto.now`), '选好回到那一条，试听的停了');
    await tap(doing('autoSet:hours:own'));
    await tap(doing('autoStep:from:-30'));
    await tap(doing('autoStep:to:30'));
    await tap(doing('autoSet:min:0'));
    await shot('auto-own');
    check(await cur('hours') === '自己定' && await js('AE.from+","+AE.to+","+AE.min') === '390,630,0', '时间自己定，半小时一格');
    await js('AE.from=600;AE.to=630;sheetPaint()');
    await tap(doing('autoStep:from:30'));
    check(await js('AE.from') === 660, '两头不会调成一样');
    await tap(doing('autoSave'));
    await till(`__mock.auto.list.length===2`);
    check((await list())[1].src === 'https://a.b/1.m3u8' && !('own' in (await list())[1]) && !('wait' in (await list())[1]), '搜到的电台也能存，页面自己用的几样不发过去');

    await js('Do.autoNew(3)');
    await tap(doing('autoSave'));
    check(/还没有选地点/.test(await text('#toast')) && await js('!!sheetPaint'), '没选地点存不了');
    check(await js(`$('#a_place').value`) === '家' && /把车开到那里/.test(await box()), '到达地点：先说要到那里去点');
    await js(`(function(){var e=$('#a_place');e.value='公司车库';e.dispatchEvent(new Event('input',{bubbles:true}))})()`);
    await tap(doing('autoHere'));
    check(await till(`/误差约 12 米/.test($('#sheet').textContent)`) && await js(`$('#a_place').value`) === '公司车库', '记下现在的位置，打到一半的名字还在');
    await tap(doing('autoSet:out:1'));
    await tap(doing('autoSet:hours:pm'));
    await shot('auto-place');
    check(/车外最多播放 20 秒/.test(await box()) && !await js(`!!$('[data-do^="autoSet:min"]')`), '自己的声音能选车里车外，不用选放多久');
    await tap(doing('autoPick'));
    await shot('auto-sound');
    await tap(doing('autoSnd:say:welcome'));
    check(await js('AE.src') === 'say:welcome' && await js('AE.out') === true && await cur('out') === '车外', '换一句行车语，别的不变');
    await tap(doing('autoSave'));
    await till(`__mock.auto.list.length===3`);
    check((await list())[2].lat === 39.9 && (await list())[2].out === true && /到达「公司车库」，每天 16:00 到 21:00，车外响/.test(await page()), '到达地点的一条存好了');
    await shot('auto-list');

    const id = (await list())[1].id;
    await tap(doing('autoOn:' + id + ':0'));
    check(!(await list())[1].on && /2 条已打开/.test(await text('.list .cur')), '单独关掉一条');
    await tap(doing('autoEdit:' + id));
    await tap(doing('autoTry'));
    check(await till(`$('#sheet [data-do="autoOp:stop"]')&&/停止试听/.test($('#sheet').textContent)`), '改的时候也能试听');
    await tap(doing('autoDrop'));
    check((await list()).length === 3 && /确定删除/.test(await box()), '删除要点两次');
    await tap(doing('autoDrop'));
    check(await till(`__mock.auto.list.length===2&&!sheetPaint`), '删掉了');
    await sleep(1200);
    check(/正在播放/.test(await page()) && await js(`document.querySelector('#stop').className`) === 'live dry', '正在放的看得见，左下角能停');
    await tap('.detail ' + doing('autoOp:stop'));
    check(await now() === null, '停掉');

    await see('?auto=1&gps=ask'.replace('?', '&'));
    check(!/定位/.test(await page()), '没有用到地点就不提定位');
    await tap(doing('autoOn:a3:1'));
    check(/位置只在车机里比对/.test(await page()), '用到地点才要定位权限');
    await shot('auto-ask');
    await tap(doing('autoOp:grant'));
    check(!/定位权限/.test(await page()), '给了就好');
    await see('&auto=1&gps=old');
    await tap(doing('autoOn:a3:1'));
    await tap(doing('autoAgain'));
    await shot('auto-again');
    await tap(doing('autoOp:keep'));
    check(await till(`/已存到 .*Download/.test(document.body.textContent)`), '自己更新上来的要重新安装一次，车机不让装就存到 Download');
    await tap(doing('autoOp:again'));
    check(await js(`__mock.d.auto.slice(-1)[0].op`) === 'again', '也能直接交给系统安装器');
    await js('closeSheet()');
    await see('&auto=1&gps=off');
    await tap(doing('autoEdit:a3'));
    check(/定位没有打开/.test(await box()) && !await js(`!!$('#a_place')`), '定位关着：说清楚去哪里开');
    await js('goBack()');
  },
  /* 每个能点的东西量一遍：短边不小于 88 像素，字不小于 26 像素（仪表是一整幅画，刻度上的数字不算） */
  async size() {
    const seen = {};
    await js(`__mock.d.tell=true;__mock.d.set.debug=true;__mock.d.set.music_on=true;__mock.join('小米 14 Ultra',118);__mock.join('Mate 60',96);refresh()`);
    await sleep(200);
    /* 带冒号的是弹层：开在哪一页、怎么打开 */
    const SHEET = {'talk:takes': 'Do.takes()', 'talk:fx': 'Do.fxs()', 'talk:phone': 'Do.phone()', 'talk:in': `Do.phone('in')`, 'scene:car': `Do.scene('')`, 'scene:learn': `Do.learn('reverse')`, 'scene:own': `Do.learn('lock')`, 'scene:low': `Do.learn('low')`, 'scene:book': 'Do.book()', 'scene:auto': `Do.scene('auto')`, 'scene:autonew': 'Do.autoNew(3)', 'scene:autoown': `Do.autoNew(1);setTimeout(function(){Do.autoSet('when:place')},100)`, 'scene:autopick': 'Do.autoNew();Do.autoPick()', 'scene:autosnd': `Do.autoNew(3);Do.autoPick()`, 'setup:mind': `mindPull().then(Do.mindSet)`, 'setup:wake': 'Do.wake()', 'setup:guard': 'Do.guard()', 'setup:morph': 'Do.morph();setTimeout(Do.morphTip,250)', 'setup:morphpick': `__mock.morph.put({appid:'1234567890',token:'demo-only-k7Qz'});__mock.d.mode='live';refresh().then(Do.morph);setTimeout(function(){Do.morphVoice('female_ganmaodianyin')},250)`, 'setup:morphoff': `__mock.api.morph({op:'off'});__mock.d.mode='send';refresh()`, 'setup:guardask': `Do.guardSet('out_sum:0')`, 'setup:pick': 'Do.bgPick()', 'setup:edit': `Do.bgTake('/storage/U/1/竖着拍的.jpg');setTimeout(function(){Do.bgFit('0');Do.bgFill('color')},350)`,
      'talk:edit': 'Do.homeEdit()', 'scene:unlock': `Do.scene('unlock')`, 'setup:use': `pullCars().then(function(){Do.carSee('stock')})`, 'setup:out': 'Do.carOut()', 'setup:shop': 'Do.carShop()', 'setup:file': 'Do.carPick()',
      'song:pick': `closeSheet();Do.pickSheet();Do.abc('L')`, 'song:ways': `M.cut=true;M.voices=2;waySheet()`, 'song:wait': `closeSheet();api('music/queue',{op:'add',id:'m1'});api('music/queue',{op:'add',id:'m2'});songPull(false);Do.shelf('wait')`, 'song:big': `api('music/play',{id:'m3'});songPull(false);Do.big()`, 'song:in': `__mock.d.set.music_on=false;refresh();songPull(false)`,
      'rev:cars': 'Do.revCars()', 'rev:looks': 'Do.revLooks()', 'rev:sound': 'Do.revSound()', 'rev:out': `Do.revOut('1')`, 'rev:hand': `closeSheet();revSet('mode',2)`, 'rev:follow': `revSet('mode',3)`, 'rev:lock': `__mock.d.locked=true;revSet('mode',0)`, 'rev:wide': `__mock.d.locked=false;Do.revWide()`};
    for (let i = 1; i <= 6; i++) SHEET['setup:step' + i] = `guideOpen();for(var i=1;i<${i};i++)guideGo(1)`;
    for (const t of ['talk', 'sound', 'sfx', 'song', 'rev', 'scene', 'setup', 'voice', 'phone', 'horn', 'ball', 'key', 'cars', 'look', 'mind', 'faq', 'bug', 'gen', 'about'].concat(Object.keys(SHEET))) {
      if (SHEET[t]) { await js(`GD.on&&guideGo('end');goBack()`); await sleep(60); await tap(`[data-tab=${t.split(':')[0]}]`); await sleep(250); if (t === 'setup:edit') { await js('Do.bgPick()'); await sleep(400); } await js(SHEET[t] + ';1'); await sleep(500); }
      else if (t === 'sfx') await tap(doing('kind:sfx'));
      else if (await js(`!!document.querySelector('[data-tab=${t}]')`)) await tap(`[data-tab=${t}]`);
      else await tap(doing('page:' + t));
      await sleep(250);
      const r = await js(`(function(){var u=parseFloat(document.documentElement.style.fontSize)/100,o=[];
        document.querySelectorAll('button,.lvl,.bar,[data-do]').forEach(function(e){var b=e.getBoundingClientRect();if(e.classList.contains('sw')){if(b.width&&(Math.abs(b.width/u-124)>1||Math.abs(b.height/u-70)>1))o.push(['开关变形',e.dataset.do,Math.round(b.width/u),Math.round(b.height/u)]);return}if(b.width&&Math.min(b.width,b.height)/u<87.5)o.push(['小',e.textContent.slice(0,12)||e.className,Math.round(b.width/u),Math.round(b.height/u)])});
        document.querySelectorAll('body *').forEach(function(e){if(!e.childNodes.length||![].some.call(e.childNodes,function(n){return n.nodeType===3&&n.data.trim()}))return;if(e.closest('.ds')||!e.getBoundingClientRect().width)return;var f=parseFloat(getComputedStyle(e).fontSize)/u;if(f<25.9)o.push(['字',e.textContent.slice(0,12),f])});
        document.querySelectorAll('.btn,.seg button,.pick button,h1,.lvl span,#rail button,.say .b,.adds button').forEach(function(e){if(e.scrollWidth>e.clientWidth+1&&e.clientWidth)o.push(['溢出',e.textContent.slice(0,14),e.scrollWidth,e.clientWidth])});
        document.querySelectorAll('button,.lvl,[data-do],h1').forEach(function(e){var b=e.getBoundingClientRect(),p=e.parentElement;if(!b.width)return;while(p&&!/auto|scroll/.test(getComputedStyle(p).overflowY))p=p.parentElement;if(!p&&(b.bottom>innerHeight+1||b.right>innerWidth+1||b.top<-1||b.left<-1))o.push(['出屏',e.textContent.slice(0,12),Math.round(b.right/u),Math.round(b.bottom/u)])});
        if(document.documentElement.scrollWidth>innerWidth)o.push(['页面横向溢出']);return o})()`);
      if (r.length) seen[t] = r;
    }
    check(!Object.keys(seen).length, '所有按钮够大、文字够大、没有挤出去的字 ' + (Object.keys(seen).length ? JSON.stringify(seen) : ''));
  }
};
Object.assign(STEPS, require('./deck.js')({js, go, tap, at, touch, till, sleep, shot, check, drawn, text, base: () => 'http://127.0.0.1:' + HTTP + '/?bg=0'}));

(async () => {
  fs.mkdirSync(out, {recursive: true});
  HTTP = await free(); CDP = await free();
  const srv = spawn(process.execPath, [path.join(__dirname, 'preview_server.js'), HTTP], {stdio: 'ignore', env: Object.assign({}, process.env, {KEEP: '1'})});
  const prof = fs.mkdtempSync(path.join(os.tmpdir(), 'ct-chrome-'));
  const cr = spawn(chrome, ['--headless', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--remote-debugging-port=' + CDP, '--user-data-dir=' + prof, '--window-size=' + W + ',' + HH, 'about:blank'], {stdio: 'ignore'});
  const errors = [];
  try {
    let page;
    for (let i = 0; i < 80 && !page; i++) {
      await sleep(150);
      try { page = (await (await fetch('http://127.0.0.1:' + CDP + '/json')).json()).find(x => x.type === 'page'); } catch (e) { }
    }
    ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => { ws.onopen = r; });
    ws.onmessage = m => {
      const d = JSON.parse(m.data);
      if (d.id) { const [ok, no] = wait[d.id]; delete wait[d.id]; d.error ? no(new Error(JSON.stringify(d.error))) : ok(d.result); }
      else if (d.method === 'Runtime.exceptionThrown') errors.push(JSON.stringify(d.params.exceptionDetails).slice(0, 500));
      else if (d.method === 'Runtime.consoleAPICalled') errors.push(d.params.args.map(a => a.value).join(' ').slice(0, 500));
    };
    await send('Runtime.enable');
    await send('Page.enable');
    await send('Emulation.setDeviceMetricsOverride', {width: W, height: HH, deviceScaleFactor: 1, mobile: false});
    await send('Emulation.setTouchEmulationEnabled', {enabled: true});
    if (process.env.SLOW) await send('Emulation.setCPUThrottlingRate', {rate: +process.env.SLOW});
    /* 没有显卡帮忙，铺着背景的页面每一帧都要多算一整张图，几份一起跑就挤了：背景只在 back 里看 */
    await go('http://127.0.0.1:' + HTTP + '/' + (process.env.Q || '?bg=0'), '[data-tab]');
    await sleep(1200);
    await js('document.fonts.ready.then(function(){return 1})');
    for (const k of only ? only.split(',') : Object.keys(STEPS)) {
      console.log('== ' + k);
      try { await STEPS[k](); } catch (e) { check(false, e.message); }
    }
    check(!errors.length, '页面没有报错 ' + errors.slice(0, 3).join('\n'));
  } finally {
    cr.kill();
    srv.kill();
    try { fs.rmSync(prof, {recursive: true, force: true, maxRetries: 10, retryDelay: 100}); } catch (e) { }
  }
  console.log(fails ? fails + ' 项失败' : '全部通过');
  process.exit(fails ? 1 : 0);
})();
