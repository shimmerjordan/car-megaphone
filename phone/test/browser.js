/*
 * 在浏览器里像手指一样点一遍手机端界面，并截图。
 * 用法: node --experimental-websocket phone/test/browser.js <chrome.exe> <输出目录> [只跑某几步,逗号分隔]
 * THEME=light 用浅色跑一遍，看截图用
 * SLOW=6 把浏览器调慢六倍再跑：GitHub 上的机器慢，按毫秒猜的检查在那边才会不过，这样在自己电脑上就看得出来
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
const W = +process.env.W || 390, HH = +process.env.H || 780;
let HTTP, CDP;
const sleep = ms => new Promise(r => setTimeout(r, ms));
let ws, id = 0, fails = 0;
const wait = {};
const send = (method, params) => new Promise((ok, no) => { wait[++id] = [ok, no]; ws.send(JSON.stringify({id, method, params: params || {}})); });
async function js(code) {
  const r = await send('Runtime.evaluate', {expression: code, awaitPromise: true, returnByValue: true});
  if (r.exceptionDetails) { const x = r.exceptionDetails.exception; throw new Error(code.slice(0, 80) + ' → ' + (x && x.description || JSON.stringify(x || r.exceptionDetails)).slice(0, 400)); }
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
/** 等 code 成立，最多等 8 秒。跟着状态走，不按固定时间等，电脑忙的时候也不会误报 */
async function till(code) { for (const t = Date.now(); Date.now() - t < 8000; await sleep(50)) if (await js(code)) return true; return false; }
/** 让假手机、假车机停在哪一步（check 检查新版、get 下载、run 传送和打包、tell 发给作者、turn 变声、take 播放），看完再往下；'' 接着走 */
const stay = step => js(`__mock.d.stay='${step}'`);
/** 截图时浏览器会把画面临时放大一倍，截完再改回来。没改回来就去按，会按到别处：截过图的，按之前等它重新画过两遍 */
let shaken = false;
const drawn = () => js('new Promise(function(r){requestAnimationFrame(function(){requestAnimationFrame(function(){setTimeout(r,50)})})})');
const still = async () => { if (shaken) { shaken = false; await drawn(); } };
const touch = async (type, x, y) => { const up = type === 'touchEnd' || type === 'touchCancel'; if (!up) await still(); return send('Input.dispatchTouchEvent', {type, touchPoints: up ? [] : [{x, y}]}); };
/** 要按的东西在哪。还没出来就等它出来，还在动（弹层正往上滑）就等它停稳再按，最多等 8 秒：机器一慢，过了几百毫秒也不一定好了 */
async function at(sel, n) {
  const p = await js(`new Promise(function(ok){var t=Date.now(),was=[0,0],same=0;(function look(){
    var e=document.querySelectorAll(${JSON.stringify(sel)})[${n || 0}],late=Date.now()-t>8000,r,p;
    if(!e)return late?ok(null):setTimeout(look,50);
    e.scrollIntoView({block:'nearest'});r=e.getBoundingClientRect();p=[r.left+r.width/2,r.top+r.height/2];
    same=Math.abs(p[0]-was[0])<3&&Math.abs(p[1]-was[1])<3?same+1:0;was=p;
    if(late||same>1)return ok(p);                       // 刚要动的头一两帧看着也是不动的，连着三帧没动才算
    requestAnimationFrame(look)})()})`);
  if (!p) throw new Error('页面上没有 ' + sel);
  return p;
}
async function tap(sel, n) { const [x, y] = await at(sel, n); await touch('touchStart', x, y); await sleep(40); await touch('touchEnd'); await sleep(200); }
async function shot(name) {
  const r = await send('Page.captureScreenshot', {format: 'png'});
  fs.writeFileSync(path.join(out, 'p-' + name + '.png'), Buffer.from(r.data, 'base64'));
  shaken = true;
  if (await js(`!!document.querySelector('path[d="undefined"]')`)) check(false, name + ' 里有没画的图标');
}
function check(ok, what) { console.log((ok ? '  通过  ' : '  失败  ') + what); if (!ok) fails++; }
const doing = d => `[data-do="${d}"]`, h1 = () => js(`document.querySelector('#stage h1').textContent`), st = () => js(`document.querySelector('#stage').dataset.s`);
const open = async q => { await go('http://127.0.0.1:' + HTTP + '/' + (q || '') + (process.env.THEME ? (q ? '&' : '?') + 'theme=' + process.env.THEME : ''), '#stage'); await sleep(500); await js('document.fonts.ready.then(function(){return 1})'); };
/** 上半屏的字和音波不碰到；放不下时音波不画，也算 */
const APART = `(function(){var w=document.querySelector('#stage .wv');return getComputedStyle(w).visibility==='hidden'||document.querySelector('#stage .txt').getBoundingClientRect().bottom<=w.getBoundingClientRect().top})()`;
/** 手机横过来、竖回来 */
const turn = (w, h) => send('Emulation.setDeviceMetricsOverride', {width: w, height: h, deviceScaleFactor: 2, mobile: true});
const key = () => at('#stage .key'), text = sel => js(`(document.querySelector(${JSON.stringify(sel)})||{textContent:''}).textContent`), QUICK = '.quick .chip';
const two = async (type, p) => { if (p.length) await still(); return send('Input.dispatchTouchEvent', {type, touchPoints: p.map((q, i) => ({x: q[0], y: q[1], id: i + 1}))}); };

/* 歌单里的一首：点名字，点加号 */
const SONG = '.scroll .item>button:not(.ad)', PLUS = '.scroll .item>.ad';
const STEPS = {
  /* 页面的文件是一个一个装进来的，中间手机转了个方向：不能出错 */
  async early() {
    const {identifier} = await send('Page.addScriptToEvaluateOnNewDocument', {source: `window.__n=0;document.addEventListener('load',function(e){if(e.target.tagName!=='SCRIPT')return;__n++;dispatchEvent(new Event('resize'));document.dispatchEvent(new Event('visibilitychange'))},true)`});
    await open('?phase=on'); check(await js('__n') > 12, '文件还没装完窗口就变了大小：照常打开');
    await send('Page.removeScriptToEvaluateOnNewDocument', {identifier});
  },
  async join() {
    await open('?phase=find&first=1'); await shot('find');
    await open('?phase=none&first=1&lan=0'); check(await js(`!!document.querySelector('[data-do=wifi]')`), '没连 Wi-Fi 时带去系统设置'); await shot('none');
    await tap(doing('find')); await sleep(900);
    check((await h1()).includes('找到'), '找到车机后让用户点连接'); await shot('pick');
    await tap('#stage .acts .btn'); await sleep(300);
    check(await st() === 'code' && (await js(`document.querySelector('.code').textContent`)) === '4821', '配对时显示四位数字'); await shot('pair');
    await sleep(1700);
    check(await st() === 'idle' && await js(`document.querySelectorAll('${QUICK}').length`) === 8, '车机点了允许就进首页');
  },
  async hold() {
    await shot('hold');
    const [x, y] = await key();
    await touch('touchStart', x, y); await sleep(400);
    check(await st() === 'wait', '按住：马上开始'); await sleep(1100);
    check(await st() === 'air' && (await js('__phone.d.bar.top')).toUpperCase() === '#FF6A13', '车外响了整块变橙，状态栏也跟着变'); await shot('hold-air');
    await js(`toast('已连续响 10 秒。最多连续响 30 秒，建议停一会儿', true)`); await sleep(400);
    check(await js(`document.querySelector('#toast').className`) === 'show warn' && await st() === 'air' && await js('__phone.sent.length') === 1 && await js(`document.querySelector('#toast').getBoundingClientRect().bottom < document.querySelector('#stage .key').getBoundingClientRect().top`), '响了 10 秒：黄色气泡冒在上面，不挡手，也不打断'); await shot('hold-long');
    /* 一根手指按着说话，另一根去点小叉 */
    const off = await js(`(function(){var r=$('#toast button').getBoundingClientRect();return [r.left+r.width/2,r.top+r.height/2,r.width,r.height]})()`), me = {x, y, id: 0};
    await send('Input.dispatchTouchEvent', {type: 'touchMove', touchPoints: [me, {x: off[0], y: off[1], id: 1}]}); await sleep(60);
    await send('Input.dispatchTouchEvent', {type: 'touchMove', touchPoints: [me]}); await sleep(300);
    check(await js(`document.querySelector('#toast').className`) === 'warn' && await st() === 'air' && await js('__phone.sent.length') === 1 && Math.min(off[2], off[3]) >= 43, '气泡上有小叉，按着说话也能点掉，说话不断');
    await touch('touchEnd'); await sleep(400);
    check(await st() === 'idle' && await js('__phone.sent.length') === 2 && !await js('__phone.sent[1].drop'), '松手就停');
    await tap('#stage .top button');
    check(await js('Q.defer'), '右上角换成说完再播');
    await touch('touchStart', x, y); await sleep(1200);
    check(await st() === 'rec', '说完再播：按着只是录'); await shot('hold-rec');
    await touch('touchMove', x, y - 260); await sleep(120);
    check((await h1()).includes('取消'), '往上滑提示松手不播');
    await touch('touchEnd'); await sleep(200);
    check(await js('__phone.sent[3].drop'), '滑出去松手，不播');
    await touch('touchStart', x, y); await sleep(1000); await touch('touchEnd'); await sleep(900);
    check(await st() === 'air' && (await h1()).includes('正在响'), '松手后车外播这一句'); await shot('hold-take');
    await sleep(2600);
    await touch('touchStart', x, y); await sleep(60); await touch('touchEnd'); await sleep(200);
    check(await js('__phone.sent[__phone.sent.length-1].drop') && /按住/.test(await js(`document.querySelector('#toast').textContent`)), '误碰一下不会播，提示怎么用');
    await touch('touchStart', x, y); await sleep(1000); await js('__phone.cut()'); await sleep(900);
    check((await h1()) === '已停止' && await st() === 'idle', '还按着，车机先停了：告诉他已经停了'); await shot('hold-cut');
    await touch('touchEnd'); await sleep(200);
    check((await h1()) === '按住说话' && await js('__phone.sent[__phone.sent.length-1].drop'), '松手后能重新来');
    /* 车机上开着声浪：手机上多一个停止键，停了就收起来 */
    const cut = doing('revOff'), label = () => js(`(document.querySelector('${cut}')||{textContent:''}).textContent`);
    check(!await label(), '车机没开声浪时，手机上不多出按键');
    await js('__mock.W.state=2;refresh()'); check(await till(`!!document.querySelector('${cut}')`) && (await label()) === '停止声浪', '车机上开着声浪：手机上能停'); await shot('hold-rev');
    await js('__mock.W.out=true;refresh()'); check(await till(`/停止车外声浪/.test((document.querySelector('${cut}')||{}).textContent)`) && await js(`document.querySelector('${cut}').classList.contains('go')`), '在车外响的，写明车外，颜色也换');
    await tap(cut); check(await till(`!document.querySelector('${cut}')`) && await js('__mock.W.state') === 0, '点一下就停了，按键收起来');
    /* 车里车外正在响的，手机上都能停。场景音、自动播放下面多一个键，写着是哪一个；常用句和刚说的那句不多，页面不会跳 */
    const hush = doing('hush'), big = '.home ' + hush, word = () => js(`(document.querySelector('${big}')||{textContent:''}).textContent`);
    const ring = (kind, id, label) => js(`__mock.d.now={kind:'${kind}',id:'${id}',label:'${label}',at:Date.now(),dur:1500,loop:true,round:1};refresh()`);
    check(!await js(`!!document.querySelector('${hush}')`), '没有声音时没有停止键');
    await ring('scene', 'hazard', '双闪'); check(await till(`!!document.querySelector('${big}')`) && await word() === '停止播放「双闪」' && await js(`document.querySelector('${big}').classList.contains('go')`), '场景音在车外响：手机上能停，写着是哪一个'); await shot('hold-hush');
    await js('__mock.W.state=2;refresh()'); check(await till(`document.querySelectorAll('.ctl>.btn').length===2&&${APART}`), '停止键多了，音波让开，不压着字'); await shot('hold-hush-rev'); await js('__mock.W.state=0;refresh()'); await till(`document.querySelectorAll('.ctl>.btn').length===1`);
    await tap(big); check(await till(`!document.querySelector('${hush}')`) && !await js('__mock.d.now'), '点一下就停了');
    await js(`__mock.d.inside='安全带';refresh()`); check(await till(`!!document.querySelector('${big}')`) && await word() === '停止播放「安全带」' && await js(`document.querySelector('${big}').classList.contains('hi')`), '在车里响的也能停');
    await tap(big); check(await till(`!document.querySelector('${hush}')`) && !await js('__mock.d.inside'), '车里的也停了');
    const tall = () => js(`document.querySelector('#stage').offsetHeight`), was = await tall();
    await ring('take', 'take', '你说的话'); check(await till(`!!document.querySelector('#stage .top ${hush}')`) && !await word() && await tall() === was, '刚说的那句：停止在右上角，页面不跳'); await shot('hold-hush-take');
    await tap('#stage .top ' + hush); check(await till(`!document.querySelector('${hush}')`) && !await js('__mock.d.now'), '右上角点一下也停了');
    await ring('clip', 'say:sorry', '不好意思'); check(await till(`document.querySelectorAll('.quick .play').length===1`) && !await js(`!!document.querySelector('${hush}')`), '常用句再点一下就停，不用多一个键');
    await js('__mock.d.now=null;refresh()');
    await open('?oldcar=1.9.0'); await js(`window.__said=[];(function(f){__mock.api.stop=function(b){__said.push(JSON.stringify(b));return f(b)}})(__mock.api.stop);1`);
    await js(`__mock.d.inside='安全带';refresh()`); await tap(big); await ring('scene', 'lock', '锁车'); await tap(big);
    check(await till(`__said.length===2`) && await js(`__said[0]==='{}'&&/sound/.test(__said[1])`) && await till(`!document.querySelector('${hush}')`), '旧的车机端：车里的要全部停才停得掉');
    await open();
  },
  async open() {
    await tap(doing('mode:open')); await sleep(200);
    check(await js('Q.mode') === 'hold' && await js(`!!document.querySelector('[data-do=modeOk]')`), '头一次换成一直开着：先说清楚会怎样'); await shot('sheet-open');
    await tap(doing('close')); check(await js('Q.mode') === 'hold', '不换就还是按住说');
    await tap(doing('mode:open')); await tap(doing('modeOk')); await sleep(200);
    check(await js('Q.mode') === 'open' && !await js('sheetPaint'), '点了知道才换过去');
    await tap(doing('mode:hold')); await tap(doing('mode:open')); await sleep(200);
    check(await js('Q.mode') === 'open' && !await js('sheetPaint'), '以后再换不用再问'); await shot('open');
    const [x, y] = await key();
    await touch('touchStart', x, y); await sleep(50); await touch('touchEnd'); await sleep(300);
    check(await js('Q.always'), '点一下打开');
    await sleep(1300);
    check(await st() === 'air', '有人说话，车外响'); await shot('open-air');
    for (let i = 0; i < 60 && await st() !== 'ear'; i++) await sleep(100);
    check(await st() === 'ear' && (await h1()) === '正在听', '说完回到在听'); await shot('open-ear');
    await js(`__phone.d.own=true;__me()`);
    check(await till(`document.querySelector('#stage h1').textContent.indexOf('车里有人')>=0`), '车里的人用车机喊话时，手机先不听');
    await js(`__phone.d.own=false;__me()`);
    await touch('touchStart', x, y); await sleep(50); await touch('touchEnd'); await sleep(300);
    check(!await js('Q.always') && await st() === 'idle', '再点一下关掉');
    await js('volKey(1)'); await sleep(100);
    check(await js('__mock.d.vol.talk') === 8 && !await js(`document.querySelector('#toast').className.indexOf('warn')>=0`), '手机音量键调的是车外音量');
    await js('volKey(1)'); await sleep(100); check(await js('__mock.d.vol.talk') === 9 && /可能损伤喇叭/.test(await text('#toast')) && await js(`document.querySelector('#toast').className`) === 'show warn' && await js(`!!document.querySelector('.lvl.hot')`), '超过 8 就提醒可能损伤喇叭');
    await tap(QUICK, 1); await sleep(300);
    check(await js('__mock.d.now.id') === 'say:sorry' && await js(`document.querySelectorAll('.quick .play').length`) === 1, '常用句一点就播'); await shot('quick');
    if (!await js('__mock.d.now')) { await tap(QUICK, 1); await till('__mock.d.now'); }          // 截图太慢，已经放完了
    const end = await js('__mock.d.now.at+__mock.d.now.dur'); await tap(QUICK, 1);
    check(await till('!__mock.d.now') && await js('Date.now()') < end, '再点一下停');
    check((await js('goBack()')) === false, '首页按返回键退到后台');
    await js(`__phone.d.always=true;__phone.d.phase='find';__me()`);
    check(await till(`Q.always && !!document.querySelector('[data-do=alwaysOff]')`), '临时掉线时能手动关闭常开麦');
    await tap(doing('alwaysOff'));
    check(await till(`!Q.always && !__phone.d.always && !document.querySelector('[data-do=alwaysOff]')`), '没连上车机也能关麦');
  },
  async sound() {
    await tap('[data-tab=sound]'); await sleep(300); await shot('say');
    check(await js(`document.querySelectorAll('.say').length`) === 32, '行车语都在，自己的排最前');
    await tap(doing('voices')); await till('voiceHas()&&voiceHas().list.length'); await sleep(200); await tap(doing('voiceUse:m')); check(await till(`__mock.d.set.say_who==='m'`), '换男声'); await js('closeSheet()'); await till(`!sheetPaint`);
    await tap(doing('kind:sfx')); await sleep(200); await shot('sfx');
    const [x, y] = await at('.say', 2);
    await touch('touchStart', x, y); await till(`!!document.querySelector('#newName')`); await touch('touchEnd'); await sleep(200);
    check(await js(`!!document.querySelector('#newName')`) && !await js('__mock.d.now'), '长按弹出改名、删除，不会顺带播出去'); await shot('sheet-item');
    await tap('[data-do^="del:"]'); check(await till(`document.querySelector('[data-do^="del:"]').textContent==='确定删除'`), '删除要点两下');
    await tap('[data-do^="del:"]'); check(await till('S.sounds.length===9'), '删掉了');
    await tap(doing('add')); await shot('sheet-add'); await tap(doing('rec')); await sleep(200);
    const b = await at('.recbox'); await touch('touchStart', b[0], b[1]); await sleep(1200); await shot('sheet-rec-on');
    await js('press.at-=10000'); await sleep(400); check(/已录 10 秒。车外最多连续响 30 秒/.test(await js(`document.querySelector('#toast').textContent`)), '录到 10 秒，说清楚车外最多连续响多久');
    await touch('touchEnd'); await sleep(300);
    check(await js(`!!document.querySelector('#recName')`), '录一句，松手就能听、能存'); await shot('sheet-rec');
    await tap(doing('recDo:save')); check(await till('!sheetPaint&&S.sounds.length===10'), '存进行车语');
    await tap(doing('add')); await tap(doing('tts')); await js(`document.querySelector('#ttsText').value='前面掉头，麻烦等一下'`); await shot('sheet-tts');
    await tap(doing('ttsDo:play')); await sleep(500); check(await js('__mock.d.now.id') === 'tts', '打字念给车外'); await tap(doing('close'));
    await js(`__mock.d.set.debug=true;__mock.d.set.music_on=true;refresh()`); await till('S.music');
    await tap(doing('kind:song')); await tap(SONG, 1);
    check(await till(`M.playing&&document.querySelector('.deck').className==='deck air'`) && await js('__mock.d.music.playing') && await text('.scroll .seg .cur') === '车外', '歌在车外放：点歌就放，变橙'); await shot('song');
    await tap(doing('singGo')); check(await till(`document.querySelector('#stage')&&document.querySelector('#stage').dataset.s==='air'`) && /车外正在响声音从车外喇叭播放，晚 0\.12 秒/.test(await text('#stage .txt') + await js('V.talk.say.replace(/<[^>]+>/g,"")')), '歌在车外，话筒也从车外出来，整块变橙');
    await js(`__mock.d.now={kind:'scene',id:'hazard',label:'双闪',at:Date.now(),dur:1500,loop:true,round:1};refresh()`); check(await till(`!!document.querySelector('.home [data-do=hush]')&&${APART}`), '唱歌时多了停止键，音波不压着歌词'); await shot('sing'); await js('__mock.d.now=null;refresh()');
    await open('?oldcar=1.9.1'); await tap('[data-tab=sound]'); await sleep(300);
    check(!await js(`document.querySelector('[data-do="kind:song"]')`), '车机端是 1.9：车外放歌没打开，就没有「歌曲」');
  },
  /* 喊话页：话筒的声音从车外还是车内出来 */
  async side() {
    const press = async () => { const [x, y] = await key(); await touch('touchStart', x, y); await sleep(50); await touch('touchEnd'); await sleep(100); };
    check(await text('.duo .cur') === '车外' && await js(`document.querySelectorAll('.duo .seg').length`) === 2, '平时从车外出声');
    await tap(doing('mode:open')); await tap(doing('modeOk')); await till(`Q.mode==='open'`); await press(); await till('Q.always');
    await tap(doing('to:in'));
    check(await till(`Q.to==='in'&&!Q.always&&!sheetPaint`) && (await h1()) === '点一下开话筒' && /从车内音响播放，不往车外送/.test(await text('#stage p')), '换到车内不用确认，正开着的车外话筒马上关'); await shot('side-in');
    check(await js(`document.querySelectorAll('.quick button').length===0&&!document.querySelector('[data-do^="mode:"],[data-do^="defer:"]')&&getComputedStyle(document.querySelector('#stage .key')).backgroundColor==='rgb(242, 243, 245)'`), '往车外送的都收起来，大键不是橙色');
    await press(); check(await till(`document.querySelector('#stage').dataset.s==='ear'`) && await js(`__phone.d.sing.to`) === 'in' && (await h1()) === '话筒开着' && /声音从车内音响播放，晚 0\.12 秒/.test(await text('#stage p')) && !await js('__phone.d.air'), '点一下打开，声音只在车内'); await shot('side-in-on');
    await js('volKey(1)'); check(await till('__phone.d.sing.vol===8') && await js('__mock.d.vol.talk') === 7, '音量键调的是话筒，车外音量不动');
    await js(`__mock.d.set.music_on=true;__me()`); await till('S.music'); await sleep(300); check(await st() === 'ear' && !await js('Q.sing.far'), '歌在车外放，话筒选了车内就还在车内'); await js(`__mock.d.set.music_on=false;__me()`);
    await tap(doing('to:out')); await sleep(200); await shot('side-ask');
    const b = await js(`[].map.call(document.querySelectorAll('#sheet .foot button'),function(e){return e.textContent})`);
    check(b.join() === '取消,换到车外' && /周围的人都能听到/.test(await text('#sheet')) && /音量不宜过高，时间不宜过长，否则会损伤喇叭/.test(await text('#sheet')) && await js(`Q.to==='in'&&Q.sing.on`), '换到车外：先警示，没点之前不变');
    await tap(doing('close')); check(await js(`Q.to`) === 'in' && await st() === 'ear', '取消：还在车内');
    await tap(doing('to:out')); await tap(doing('hornGo')); check(await till(`Q.to==='out'&&!Q.sing.on&&document.querySelector('#stage').dataset.s==='idle'`), '确认才换，话筒先关掉，不会一换就往车外响');
    await tap(doing('to:in')); await till(`Q.to==='in'`); await tap(doing('to:out')); check(!await js(`document.querySelector('#sheet .tick').classList.contains('on')`), '没勾「下次不再提示」，下次还问');
    await tap(doing('hornSkip')); check(await till(`document.querySelector('#sheet .tick').classList.contains('on')`), '能勾上「下次不再提示」'); await shot('side-skip'); await tap(doing('hornGo')); await till(`Q.to==='out'`);
    await tap(doing('to:in')); await till(`Q.to==='in'`); await tap(doing('to:out')); check(await till(`Q.to==='out'`) && !await js('sheetPaint') && await js(`__phone.d.said.mic&&!__phone.d.said.song`), '勾过就直接换，唱歌的还照样问');
    await tap(doing('to:in')); await till(`Q.to==='in'`); await js(`__mock.d.sandbox=true;__me()`); await till('S.sandbox'); await tap(doing('to:out')); check(await till(`Q.to==='out'`) && !await js('sheetPaint'), '演练模式本来就在车里响，不用警示');
    await open('?to=in'); check(await js(`document.querySelector('.ctl .cur').textContent`) === '车内', '下次打开还是上次选的');
    await open('?to=in&oldcar=1.9.1'); check(!await js(`document.querySelector('[data-do^="to:"]')`) && (await h1()) === '按住说话', '车机端是 1.9：没有车内这一路，不放这个开关');
    await open('?oldcar=1.10.1'); await tap(doing('to:in')); await till(`Q.to==='in'`); await press(); check(await till(`document.querySelector('#stage').dataset.s==='ear'`), '车机端是 1.10.1：也能选车内');
  },
  /* K 歌：点歌、当话筒、去原唱、升降调、歌词 */
  async sing() {
    const body = () => text('.scroll'), deck = () => js(`document.querySelector('.deck').className.trim()`), m = k => js('__mock.d.music.' + k), first = `M&&document.querySelectorAll('.scroll .item').length>2`;
    await tap('[data-tab=sound]'); await tap(doing('kind:song')); await till(first);
    check(await deck() === 'deck' && await text('.scroll .seg .cur') === '车内' && await js(`document.querySelectorAll('.scroll .lvl').length`) === 1, '不用先打开什么，就能在车内放歌');
    await tap(SONG, 1); check(await till('__mock.d.music.playing&&M.playing') && await deck() === 'deck', '在车内放，不变橙'); await shot('song-in');
    /* 点歌 */
    await tap(PLUS, 0); await tap(PLUS, 3); check(await till(`document.querySelectorAll('.item .ad b').length===2`) && String(await m('wait')) === 'm0,m3' && /已点 2/.test(await text('.shelf')), '加号点歌，写着排第几');
    await tap(doing('shelf:wait')); check(await till(`document.querySelectorAll('.scroll .item').length===2`), '已点的歌单独一栏'); await shot('song-wait');
    await tap(doing('songTop:m3')); check(await till(`__mock.d.music.wait.join()==='m3,m0'&&document.querySelector('[data-do^="songDrop:"]').dataset['do']==='songDrop:m3'`), '挪到最前面'); await tap(doing('songDrop:m0')); check(await till(`__mock.d.music.wait.join()==='m3'`), '取消一首'); await tap(doing('step:1')); check(await till(`__mock.d.music.track.id==='m3'&&!__mock.d.music.wait.length`), '切歌先放点了的');
    await tap(doing('shelf:all')); await tap(doing('pickSheet')); await sleep(200);
    await js(`(function(){var e=document.querySelector('#songQ');e.value='gl';e.dispatchEvent(new Event('input',{bubbles:true}))})()`); check(await js(`document.querySelectorAll('.hits .item').length`) === 1 && /公路向西/.test(await text('.hits')), '点歌：拼音首字母也能找'); await shot('song-pick');
    const tall = () => js(`document.querySelector('#sheet').offsetHeight`), h0 = await tall(); await js(`(function(){var e=document.querySelector('#songQ');e.value='没有这首';e.dispatchEvent(new Event('input',{bubbles:true}))})()`); check(/没有找到/.test(await text('.hits')) && await tall() === h0, '找不到就说一声，弹层不忽高忽低');
    await js(`(function(){var e=document.querySelector('#songQ');e.value='';e.dispatchEvent(new Event('input',{bubbles:true}))})()`); await tap('.hits .item>button', 0); check(await till(`__mock.d.music.wait.join()==='m0'`) && await js('sheetKind') === 'pick' && /已点/.test(await text('#toast')), '点名字是排队，接着能点下一首'); await tap(doing('pickNow:m1')); check(await till(`__mock.d.music.track.id==='m1'&&!sheetPaint`), '三角是马上唱');
    /* 去原唱、升降调 */
    await tap(doing('cut:1')); check(await till(`__mock.d.music.cut&&M.cut`), '去原唱'); await tap(doing('cut:1')); check(await till(`document.querySelectorAll('.ways button').length===3`), '再点一下，换一种办法'); await shot('song-ways'); await tap(doing('songWay:1')); check(await till('__mock.d.music.way===1'), '换成左声道'); await tap(doing('close'));
    await tap(doing('keyBy:-1')); await tap(doing('keyBy:-1')); check(await till('__mock.d.music.key===-2') && /−2/.test(await text('.pitch')), '降两个半音'); await tap(doing('keyBy:0')); check(await till('__mock.d.music.key===0'), '点中间回到原调');
    check(await js(`(function(){var p=songPull(false);Do.keyBy('-1');Do.cut('0');level('k_song',3);return p.then(function(){return [M.key,M.cut,K.song].join()})})()`) === '-1,false,3', '改之前问车机的，改完才回来：不会把刚改的盖掉'); await js(`Do.keyBy('0')`);
    /* 当话筒 */
    await tap(doing('singGo')); check(await till(`document.querySelector('#stage')&&document.querySelector('#stage').dataset.s==='ear'`) && await js(`__phone.d.sing.to`) === 'song' && await js(`document.querySelectorAll('.home .keys button').length`) === 3 && await js(`!!document.querySelector('.home .tones')`), '点「当话筒唱」：到喊话页，重唱、切歌、升降调都在手边');
    await js(`__mock.d.music.pos=9000;__mock.d.music.at=Date.now();songPull(false)`); check(await till(`document.querySelector('#stage h1').textContent==='我们一路向着光'`) && await text('#stage p') === '山那边有海浪' && await text('#stage .top span') === '公路向西', '大字是正在唱的一句，小字是下一句'); await shot('mic-words');
    await js(`__mock.api['music/toggle']();songPull(false)`); check(await till(`document.querySelector('#stage h1').textContent==='话筒开着'`) && /声音从车内音响播放，晚 0\.12 秒/.test(await text('#stage p')), '歌停了：说清楚声音从哪出来、晚多少'); await sleep(300);
    check(await js(`document.querySelectorAll('#stage .wv path')[0].getAttribute('d').length>400&&/^0:\\d\\d$/.test(document.querySelector('#stage .clock').textContent)`), '看得到自己的音波和唱了多久'); await shot('mic-on');
    check(await js(`document.querySelectorAll('.quick button').length===0&&!document.querySelector('[data-do^="mode:"]')&&!document.querySelector('[data-do^="defer:"]')`), '常用句、按住说这些往车外送的都收起来');
    await js('volKey(1)'); await sleep(200); check(await js('__phone.d.sing.vol') === 8 && /话筒音量 8/.test(await text('#toast')) && /话筒音量8|话筒音量[^]*8/.test(await text('.ctl')), '音量键调的是话筒');
    await js(`__phone.d.sing.hot=true;__me()`); await till(`document.querySelector('#stage h1').textContent==='有啸叫'`); check(/离喇叭远一点/.test(await text('#stage p')), '有啸叫：告诉他怎么办'); await shot('mic-hot'); await js(`__phone.d.sing.hot=false;__mock.join('小米 14',131);__me()`);
    await tap('[data-tab=sound]'); await till(`document.querySelectorAll('.scroll .lvl').length===3`); check(/连着的话筒：这部手机、小米 14/.test(await body()) && await text(doing('singGo')) === '关闭话筒', '歌曲页：看得到几支话筒，能调人声和混响'); await shot('song-mics');
    const [x, y] = await at('.scroll .lvl', 2); await touch('touchStart', x, y); await sleep(60); await touch('touchEnd'); check(await till('__mock.d.sing.echo===5'), '混响能调');
    /* 换到车外：歌和话筒一起过去 */
    await tap(doing('where:out')); await sleep(200); check(/换到车外播放/.test(await text('#sheet')) && /歌和人声只从车外喇叭出来/.test(await text('#sheet')) && !await js('__mock.d.set.music_on'), '歌换到车外也先警示'); await tap(doing('close'));
    await tap(doing('where:out')); await tap(doing('hornGo')); check(await till(`S.music&&Q.sing.far&&!!document.querySelector('[data-lvl=level]')`), '确认以后，歌和人声一起到车外'); await tap(doing('where:in')); check(await till(`!S.music&&!Q.sing.far`) && !await js('sheetPaint'), '换回车内不用确认');
    await tap(doing('singGo')); check(await till('!__phone.d.sing.on&&!Q.sing.on') && await js(`tab`) === 'sound', '再点一下关掉，还在这一页');
    await tap(doing('singGo')); await till(`document.querySelector('#stage')&&document.querySelector('#stage').dataset.s==='ear'`);
    const k = await key(); await touch('touchStart', k[0], k[1]); await sleep(50); await touch('touchEnd'); check(await till(`!Q.sing.on&&document.querySelector('#stage').dataset.s==='idle'`), '点大键也能关掉');
    await open('?guest=1'); check((await h1()) === '已有手机连接' && /「小米 14」已连接/.test(await text('#stage p')) && await js(`document.querySelectorAll('#stage .acts .btn').length`) === 2, '另一部手机占着：还能当话筒'); await shot('guest');
    await tap(doing('singGo')); check(await till(`document.querySelector('#stage').dataset.s==='ear'`) && await js(`document.querySelectorAll('.home .lvl').length`) === 1, '占着也能唱'); await shot('guest-on');
    await js(`__mock.d.set.music_on=true;__me()`);
    check(await till(`!S && document.querySelector('#stage').dataset.s==='air'`) && await js(`V.talk.draw(); !!document.querySelector('#stage .clock').textContent`), '访客唱到车外，没有主连接的状态也能画音波和计时');
    const g = await key(); await touch('touchStart', g[0], g[1]); await sleep(50); await touch('touchEnd'); check(await till(`!Q.sing.on&&document.querySelector('#stage').dataset.s==='off'`), '唱完回到刚才那一屏');
    /* 歌很多 */
    await open('?songs=600'); await tap('[data-tab=sound]'); await tap(doing('kind:song')); check(await till(`document.querySelectorAll('.scroll .item').length===120`), '几百首歌：先画 120 首'); await js(`(function(){var e=document.querySelector('.scroll');e.scrollTop=e.scrollHeight})()`); check(await till(`document.querySelectorAll('.scroll .item').length===240`), '滑到底接着画');
    /* 1.10.1 的车机：没有点歌、去原唱，车外放是车里车外一起响 */
    await open('?oldcar=1.10.1'); await tap('[data-tab=sound]'); await tap(doing('kind:song')); await till(`document.querySelectorAll('.scroll .row').length>2`); check(await deck() === 'deck' && /只在车里播放/.test(await text('.deck')) && !await js(`document.querySelector('.tones,.shelf,[data-do^="where"]')`), '车机端是 1.10.1：还是原来的歌曲页');
    await tap('.scroll .row', 1); await till('M.playing'); await tap(doing('singGo')); check(await till(`document.querySelector('#stage')&&document.querySelector('#stage').dataset.s==='ear'`) && !await js(`document.querySelector('.home .tones')`), '一样能当话筒唱'); await shot('old-mic');
    await js(`Do.singGo();__mock.d.set.debug=true;__mock.d.set.music_on=true;refresh()`); await till('S.music'); await tap('[data-tab=sound]'); check(await till(`document.querySelector('.deck.air')&&!!document.querySelector('[data-do=sing]')`) && /车里车外同步播放/.test(await text('.deck')), '旧车机打开了车外放歌：照原来的说法'); await tap(doing('sing')); check(await js('tab') === 'talk' && /跟着唱/.test(await text('#stage .txt')), '去喊话页开麦');
  },
  async file() {
    await tap('[data-tab=file]'); await sleep(300); await shot('file');
    await tap(doing('pick:*/*')); await sleep(300); await shot('sheet-send');
    await tap(doing('send:song')); await sleep(500); check(await js(`document.querySelectorAll('.job').length`) === 1, '传文件看得到进度'); await shot('file-run');
    await sleep(1600); check(/已放进车机的歌单/.test(await js(`document.querySelector('.job').textContent`)), '传完说清楚放到哪了');
    await tap(doing('carFile:0')); await shot('sheet-file'); await tap('[data-do^="getFile:"]'); await sleep(1900);
    check(/打开/.test(await js(`document.querySelectorAll('.job')[1].textContent`)), '从车机取文件，取完能打开'); await shot('file-got');
    await js(`__pickNext=[{id:9,name:'a.pdf',size:9,type:'application/pdf'},{id:10,name:'b.jpg',size:9,type:'image/jpeg'}]`);
    await tap(doing('pick:*/*')); await sleep(400); check(!await js('sheetPaint') && await js('Q.jobs.length') === 3, '别的文件不多问，直接放进 Download');
    const ways = () => js(`[].map.call(document.querySelectorAll('#sheet .stack button'),function(e){return e.textContent}).join()`);
    await js(`__picked([{id:11,name:'公路向西.mp4',size:9e7,type:'video/mp4'}])`); check((await ways()).startsWith('歌曲，可以跟唱,取出声音，存为音效'), 'MV 能放进歌单'); await shot('sheet-film'); await tap(doing('close'));
    await js(`__picked([{id:12,name:'公路向西.mpg',size:9e7,type:''},{id:13,name:'公路向西.lrc',size:900,type:'application/octet-stream'}])`); check(await ways() === '歌单。MV 有画面，歌词会显示,只存到车机的 Download', '歌和歌词能一起传'); await shot('sheet-films'); await tap(doing('send:song')); check(await till('Q.jobs.length===4&&!sheetPaint'), '传进歌单');
    await open('?oldcar=1.10.1'); await js(`__picked([{id:14,name:'公路向西.lrc',size:900,type:''}])`); check(await till('Q.jobs.length===1') && !await js('sheetPaint'), '车机端是 1.10.1：不认识歌词，放进 Download');
  },
  /* 座舱：标签什么时候有，投屏、换样子、方向盘加热 */
  async deck() {
    const tabs = () => js(`[].filter.call(document.querySelectorAll('#tabs button'),function(b){return b.offsetWidth}).map(function(b){return b.textContent}).join()`), body = () => text('.scroll'), say = n => js(`document.querySelectorAll('.cast')[${n}].querySelector('.d').textContent`);
    const cabin = code => js(`(function(s,c){${code}})(__phone.deck.s,__phone.deck);__phone.deck.asked.length`), last = () => js('JSON.stringify(__phone.deck.asked[__phone.deck.asked.length-1]||0)');
    check(await tabs() === '喊话,声音,文件,设置', '车机上没打开仪表盘：不多出标签');
    await tap('[data-tab=setup]'); await till(`/车机通用/.test(document.querySelector('.scroll').textContent)`);
    check(/座舱看摄像头、投屏、方向盘加热、管理车机文件。在车机「设置 → 仪表盘」里打开「启用仪表盘功能」没打开/.test(await body()), '设置里有一行，写着在车机的哪里打开');
    await js(`[].filter.call(document.querySelectorAll('.row .t'),function(e){return e.textContent==='座舱'})[0].scrollIntoView({block:'center'})`); await shot('deck-off');
    for (const [q, re, what] of [['?deck=again', /还差一步：在车机「设置 → 仪表盘」里点「重新安装」/, '打开了、还差重新安装：说差哪一步'], ['?deck=os', /这台车机用不了，要安卓 9 或更高的系统/, '车机系统太旧：说用不了'], ['?oldcar=1.9.0', /车机端更新以后才有/, '旧的车机端：说要更新']]) {
      await open(q); await tap('[data-tab=setup]'); await till(`/座舱/.test(document.querySelector('.scroll').textContent)`);
      check(re.test(await body()) && await tabs() === '喊话,声音,文件,设置', what + '，没有标签');
    }
    await open('?deck=1&phase=find'); check(await tabs() === '喊话,声音,座舱,文件,设置', '上次连的车打开着：还没连上，标签就在，不会一会儿多一个');
    await tap('[data-tab=deck]'); check(/连上车机才能用座舱/.test(await body()) && await js(`!!document.querySelector('[data-do=goTalk]')`), '没连着：说要先连接'); await shot('deck-none');
    await open('?deck=1'); await tap('[data-tab=deck]'); check(await till(`document.querySelectorAll('.cast').length===2&&document.querySelectorAll('.cast img').length===2`), '打开着：两块屏，各有现在样子的小图');
    check(!/正在读取/.test(await body()) && await js(`[].every.call(document.querySelectorAll('.cast img'),function(i){return i.complete&&i.naturalWidth>100})`), '小图从车机取来了'); await shot('deck');
    const side = () => text('.row .seg .cur'), hint = () => js(`(document.querySelector('.scroll .row .d')||{textContent:''}).textContent`);
    check(await side() === '喊话', '最上面写着车机正显示哪一边'); await tap(doing('carSide:1')); check(await till(`__mock.deck.side===true&&S.deck.side`) && await side() === '座舱', '在手机上能把车机换到座舱'); await tap(doing('carSide:0')); check(await till(`__mock.deck.side===false&&!S.deck.side`) && await side() === '喊话', '也能换回喊话');
    await js(`__mock.deck.front=false;__me()`); check(await till(`/下次打开就是这一边/.test(document.querySelector('.scroll').textContent)`), '车机上没开着鸣野：说清楚下次打开才看得到'); await js(`__mock.deck.front=true;__me()`);
    await js(`__phone.deck.down='座舱刚才断开了'`); await js('deckPull().then(deckPull).then(deckPull)'); check(await till(`!!document.querySelector('[data-do=deckAgain]')`) && await side() === '喊话', '座舱没有回话时也能换回喊话'); await js(`__phone.deck.down=''`); await tap(doing('deckAgain')); await till(`document.querySelectorAll('.cast img').length===2`);
    check(!/座舱看摄像头/.test((await tap('[data-tab=setup]'), await till(`/车机通用/.test(document.querySelector('.scroll').textContent)`), await body())), '打开着就不用在设置里再写一行'); await tap('[data-tab=deck]');

    /* 投屏 */
    await tap(doing('castOn:cluster')); check(await last() === '{"act":"project","out":"cluster"}' && await till(`document.querySelectorAll('.cast')[0].querySelector('.d').textContent==='画面正在出来'`), '投上去：画面还没出来时写着正在出来，没有倒计时'); await shot('deck-wait');
    check(await till(`document.querySelectorAll('.cast')[0].querySelector('.d').textContent==='正在显示'`), '出来了：正在显示'); await shot('deck-on');
    await tap(doing('castOff:cluster')); check(await till(`document.querySelectorAll('.cast')[0].querySelector('.d').textContent==='没有投'`) && await last() === '{"act":"stop","out":"cluster"}', '收回');
    await cabin(`s.outs[1].sure=false`); await js('deckPull()'); check(await till(`/第一次要停好车、挂 P 挡，在车机「座舱 → HUD」里投/.test(document.querySelectorAll('.cast')[1].textContent)`) && !await js(`!!document.querySelector('[data-do="castOn:hud"]')`), '没在车上确认过的屏：说要在车机上投，手机上没有按钮');
    await cabin(`s.outs[1].state='trial';s.outs[1].left=12`); await js('deckPull()'); check(await till(`/还有 12 秒/.test(document.querySelectorAll('.cast')[1].textContent)`) && await js(`!!document.querySelector('[data-do="castOff:hud"]')`), '车机上正在试：看得到还有几秒，能收回');
    await cabin(`s.outs[1].state='locked';s.outs[1].lock='上次投上去以后车机重启了'`); await js('deckPull()'); check(await till(`/已经停用：上次投上去以后车机重启了。要在车机上重新启用/.test(document.querySelectorAll('.cast')[1].textContent)`), '停用了：写原因，去车机上启用');
    await cabin(`s.outs[1].state='off';s.outs[1].has=false;s.safe=true`); await js('deckPull()'); check(await till(`/安全模式/.test(document.querySelectorAll('.cast')[0].textContent)`) && !await js(`!!document.querySelector('[data-do^="castOn"]')`), '安全模式：都不能投'); await shot('deck-safe');
    await cabin(`s.outs[1].has=s.outs[1].sure=true;s.safe=false`); await js('deckPull()');

    /* 换样子 */
    await tap(doing('deckPage:cluster')); check(await text('.head h1') === '仪表的样子' && await till(`document.querySelectorAll('.looks img').length===21`), '主题 13 套，模板 8 种，都有小图'); await shot('deck-look');
    await tap(doing('deckLook:theme:coast')); check(await last() === '{"act":"web","set":{"theme":"coast","cluster":""}}' && await till(`document.querySelector('.looks .cur').textContent==='海岸'`), '换主题：同时不再用模板');
    await tap(doing('deckLook:cluster:trail')); check(await last() === '{"act":"web","set":{"cluster":"trail"}}' && await till(`document.querySelectorAll('.looks .cur').length===1&&document.querySelector('.looks .cur').textContent==='越野数据'`), '换模板：主题那边不再亮着'); await shot('deck-look-end');
    check(!/自己拼的|只用主题/.test(await body()), '没有自己拼过的，就不列'); await cabin(`s.set.own.cluster=true`); await js('deckPull()'); check(await till(`/自己拼的/.test(document.querySelector('.scroll').textContent)`), '车机上拼过的，手机上能换');
    await js('goBack()'); check(await text('.head h1') === '座舱' && /越野数据/.test(await body()), '返回键回到上一层，名字跟着变了');
    await tap(doing('deckPage:hud')); await cabin(`s.set.mid=true`); await js('deckPull()'); check(await till(`document.querySelectorAll('.looks img[src*="-mid.webp"]').length===9`) && await text('.head h1') === 'HUD 的样子', 'HUD 的小图跟着原厂显示什么换'); await shot('deck-hud');
    await tap('[data-tab=deck]'); check(await text('.head h1') === '座舱', '再点一下标签也回来');

    /* 方向盘加热 */
    const heat = () => js(`[].filter.call(document.querySelectorAll('.scroll>.row'),function(e){return e.querySelector('.t').textContent==='方向盘加热'})[0].textContent`);
    check(/关着/.test(await heat()) && await js(`document.querySelectorAll('[data-do^="heat:"]').length`) === 1, '关着：只有「打开」'); await tap(doing('heat:1'));
    check(await last() === '{"act":"steerHeat","on":true}' && await till(`/正在切换/.test(document.querySelector('.scroll').textContent)&&!document.querySelector('[data-do^="heat:"]')`), '正在切换时不能再点'); check(await till(`/开着。已打开/.test(document.querySelector('.scroll').textContent)`) && await js(`!!document.querySelector('[data-do="heat:0"]')`), '开了，能关'); await shot('deck-heat');
    await js('__phone.deck.stuck=true'); await tap(doing('heat:0')); check(await till(`/开着。空调画面里没找到加热按钮/.test(document.querySelector('.scroll').textContent)`) && await js(`!!document.querySelector('[data-do=heatDump]')`), '没成：写原因，能记下来给作者看'); await shot('deck-heat-bad');
    await tap(doing('heatDump')); check(await last() === '{"act":"steerHeatDump"}' && await till(`!document.querySelector('[data-do=heatDump]')`), '记下来以后，这一行收起来');
    await cabin(`s.heat.on=null;s.heat.msg=''`); await js('deckPull()'); check(await till(`/不知道开没开。点一下就知道了/.test(document.querySelector('.scroll').textContent)`) && await js(`document.querySelectorAll('[data-do^="heat:"]').length`) === 2, '不知道开没开：两个都给');
    await cabin(`s.parked=false`); await js('deckPull()'); check(await till(`/停稳、挂 P 挡时能用/.test(document.querySelector('.scroll').textContent)`) && await js(`document.querySelectorAll('[data-do^="heat:"]').length`) === 0, '车在开：不能点');
    await cabin(`s.parked=true;s.heat.linked=false`); await js('deckPull()'); check(await till(`/实车数据没连上/.test(document.querySelector('.scroll').textContent)`), '数据没连上：说明白');
    await cabin(`s.heat.linked=true;s.heat.service=false`); await js('deckPull()'); check(await till(`/先在车机上打开“无障碍”：座舱 → 设置 → 方向盘加热 → 去打开/.test(document.querySelector('.scroll').textContent)`), '没给权限：说在车机的哪里给');

    /* 座舱起不来、半路没了、车机上关掉了 */
    await js(`__phone.deck.down='座舱刚才断开了，再试一次'`); await js('deckPull()'); check(await js(`document.querySelectorAll('.cast').length`) === 2, '偶尔一次没问到，先留着上次的'); await js('deckPull().then(deckPull)');
    check(await till(`/座舱刚才断开了/.test(document.querySelector('.scroll').textContent)&&!document.querySelector('.cast')`), '一直问不到：写原因'); await shot('deck-down');
    await js(`__phone.deck.down=''`); await tap(doing('deckAgain')); check(await till(`document.querySelectorAll('.cast').length===2`), '再试一次就好了');
    await js('__mock.deck.want=false;__me()'); check(await till(`tab==='talk'`) && await tabs() === '喊话,声音,文件,设置' && await js('__phone.d.deck') === false, '车机上关掉了：回到喊话，标签收起来');
  },
  /* 看摄像头：四路一起看、放大、横过来、没有画面、截图、退出来 */
  async eye() {
    const opened = async q => { await open(q || '?deck=1'); await tap('[data-tab=deck]'); await till(`!!document.querySelector('.eyes')`); };
    const seen = () => js(`[].filter.call(document.querySelectorAll('#eye .ey'),function(e){return e.classList.contains('seen')}).length`), at4 = () => js('__phone.eye.at'), ops = () => js('__phone.eye.ops.join()'), ey = n => '#eye .ey:nth-of-type(' + (n + 1) + ')';
    /** 四格：都在屏幕里，是 4 比 3，互相不压，也不压到按钮 */
    const neat = () => js(`(function(){var o=[],a=[].map.call(document.querySelectorAll('#eye .ey,#eye header,#eye footer div'),function(e){var r=e.getBoundingClientRect();return [r.left,r.top,r.right,r.bottom,e.className||e.tagName]}).filter(function(r){return r[2]-r[0]>0});
      a.forEach(function(r,i){if(r[0]<-1||r[1]<-1||r[2]>innerWidth+1||r[3]>innerHeight+1)o.push('出屏 '+r[4]);if(/ey/.test(r[4])&&Math.abs((r[2]-r[0])/(r[3]-r[1])-4/3)>.02)o.push('变形 '+i);
      a.slice(i+1).forEach(function(q){if(r[0]<q[2]-1&&q[0]<r[2]-1&&r[1]<q[3]-1&&q[1]<r[3]-1)o.push('压住 '+r[4]+' '+q[4])})});
      var n=__phone.eye.at.filter(function(r){return r[2]}).length;if(n!==a.filter(function(r){return /ey/.test(r[4])}).length)o.push('原生画的和网页摆的不一样多');return o.join()})()`);
    await opened(); await tap('.eyes'); check(await js('EY.on') && /正在连接|正在打开/.test(await text('#eye')), '打开：还没有画面时，每一格都写着在做什么'); await shot('eye-wait');
    check(await till(`document.querySelectorAll('#eye .ey.seen').length===4`) && await text('#eye').then(t => /前/.test(t) && /右/.test(t)), '四路一路一路地出来'); await shot('eye'); const bar = await js('JSON.stringify(__phone.d.bar)'); check(bar === '{"top":"#000000","bottom":"#000000","dark":true}', '上下两条系统栏也是黑的 ' + bar);
    let bad = [await neat()]; check(await js(`getComputedStyle(document.querySelector('#view')).visibility==='hidden'&&getComputedStyle(document.body).backgroundColor`) === 'rgba(0, 0, 0, 0)', '网页是透明的，看得见下面的画面');
    await tap(ey(1)); bad.push(await neat()); const one = await at4(); check(one[1][2] > 380 && one[0][2] > 100 && one[0][2] < 140, '点「后」：放大，另外三路在下面还在动'); await shot('eye-big');
    await turn(844, 390); await till('innerWidth===844&&document.querySelector("#eye").className==="flat"'); await sleep(200); bad.push(await neat()); await shot('eye-flat-big'); check((await at4())[1][3] > 330, '横过来，大的那一路差不多占满高');
    await tap(ey(1)); bad.push(await neat()); await shot('eye-flat'); check((await at4())[1][3] > 180, '再点一下缩回去，四路占满高');
    await turn(1180, 820); await sleep(300); bad.push(await neat()); await turn(W, HH); await till(`innerWidth===${W}`); await sleep(200); bad.push(await neat()); check(!bad.filter(Boolean).length, '竖着、横着、平板：四格都不变形、不出屏、不压住按钮 ' + bad.filter(Boolean).join('；'));
    await tap(doing('eyeTurn')); check(/turn$/.test(await ops()), '「横过来」交给原生转');
    await tap(doing('eyeShot')); check(await till(`/已存到手机相册/.test(document.querySelector('#toast').textContent)`) && await js('__phone.eye.shots.join()') === '一起看', '截图：四路拼在一起存进相册'); await tap(ey(2)); await tap(doing('eyeShot')); check(await till(`__phone.eye.shots.join()==='一起看,左'`), '放大时只截这一路');
    await js('goBack()'); check(await js('EY.on&&EY.big===-1'), '返回键先缩回去');
    /* 一路没有画面 */
    await js(`__phone.eye.why[3]='右边的摄像头打不开，还在试';__phone.eyeSay()`); check(await seen() === 3 && /右边的摄像头打不开，还在试/.test(await text(ey(3))), '一路坏了：那一格写原因，别的照看'); await shot('eye-bad');
    await tap(ey(3)); check(/tap$/.test(await ops()) && await js('EY.big') === -1 && await till(`document.querySelectorAll('#eye .ey.seen').length===4`), '点没有画面的那一格：马上再试，不放大');
    await js(`__phone.eye.end='车机上关掉了远程看';__phone.eyeSay()`); check(await seen() === 0 && /车机上关掉了远程看点一下再试/.test(await text(ey(0))), '车机上关掉了：每一格写原因，点一下才再试'); await shot('eye-end');
    await tap(doing('eyeShot')); check(await till(`/现在没有画面，截不了/.test(document.querySelector('#toast').textContent)`), '没有画面不存空图');
    /* 断线：画面停在原生那边处理，这一页不关；连上的车换成没打开座舱的，就退出来 */
    await js(`__phone.d.phase='find';__me()`); await sleep(300); check(await js('EY.on'), '临时断线：这一页留着，等它连回来'); await js(`__phone.d.phase='on';__me()`); await sleep(300);
    await js('goBack()'); check(!await js('EY.on') && /close$/.test(await ops()) && await js(`getComputedStyle(document.querySelector('#view')).visibility`) === 'visible', '返回键退出来：告诉原生停掉');
    await tap('.eyes'); await sleep(300); await js('__mock.deck.want=false;__me()'); check(await till(`!EY.on&&tab==='talk'`) && /close$/.test(await ops()), '车机上把仪表盘关了：自己退出来'); await js('__mock.deck.want=true');
    /* 不能看的时候不让进，写清楚在车机的哪里打开 */
    for (const [code, re, what] of [['s.cams.list=[];s.cams.hold="先在“影像”里打开“环视摄像头”"', /在车机「座舱 → 影像」里打开「环视摄像头」才能看/, '环视没打开'], ['s.cams.remote=false', /车机上不让远程看。在车机「座舱 → 影像」里打开「手机远程看」/, '不让远程看'], ['s.cams.hold="第一次打开摄像头，先停好车、挂 P 挡"', /第一次打开摄像头，先停好车、挂 P 挡/, '第一次要停好车']]) {
      await open('?deck=1'); await js(`(function(s){${code}})(__phone.deck.s)`); await tap('[data-tab=deck]'); await till(`!!document.querySelector('.eyes')`); check(re.test(await text('.eyes')) && !await js(`!!document.querySelector('[data-do=eyeOpen]')`), what + '：写在按钮上，点不进去'); if (/不让/.test(what)) await shot('eye-no');
    }
    await open('?deck=1'); await js(`__phone.deck.s.cams.list.splice(1,3)`); await tap('[data-tab=deck]'); await tap('.eyes'); check(await till(`document.querySelectorAll('#eye .ey.seen').length>0`) && (await at4())[0][2] > 380 && !await neat(), '只有一路：直接放大');
    await js('goBack()'); check(!await js('EY.on'), '只有一路时，返回键直接退出来');
  },
  /* 打开软件时有新版 */
  /* 座舱开着时的「文件」：整个车机存储和 U 盘 */
  async disk() {
    const body = () => text('.scroll'), bar = () => text('.boxbar'), head = () => text('.head h1'), names = () => js(`[].map.call(document.querySelectorAll('.scroll [data-do^="boxOpen"] .t'),function(e){return e.textContent}).join()`), acts = () => js(`[].map.call(document.querySelectorAll('.boxbar .btn'),function(b){return b.textContent}).join()`);
    const nth = n => js(`BX.list.filter(function(q){return q.name===${JSON.stringify(n)}})[0].n`), into = async n => { await tap(doing('boxOpen:' + await nth(n))); await drawn(); }, tick = async n => tap(doing('boxPick:' + await nth(n)));
    const here = (root, path) => till(`BX.root==='${root}'&&BX.path===${JSON.stringify(path)}&&!!BX.list`), last = () => js(`JSON.stringify(__phone.deck.asked.filter(function(b){return b.act==='files'&&b.do!=='list'}).pop()||0)`), toasted = re => till(`${re}.test(document.querySelector('#toast').textContent)`), sheet = () => text('#sheet');
    await tap('[data-tab=file]'); check(await till(`document.querySelectorAll('.scroll [data-do^=carFile]').length>1`) && !await js(`!!document.querySelector('[data-do^=box]')`) && /车机的 Download，还剩/.test(await body()) && /传文件到车机/.test(await body()), '座舱没打开：和以前一样，只有 Download');
    await open('?deck=1'); await tap('[data-tab=file]');
    check(await here('disk', 'Download') && await head() === 'Download' && await names() === '路书,公路向西.mp3,露营清单.pdf,导航升级.apk,行车记录 2026-12-28.mp4', '打开着：先看 Download，文件夹在前，新的在前'); await shot('disk');
    check(/传文件到这里/.test(await body()) && /车机存储，剩 23.4 GB/.test(await body()) && !await bar(), '能传到这里，写着还剩多少');
    await tap(doing('boxBy')); check(/按名字排/.test(await body()) && /^路书,导航升级/.test(await names()), '按名字排'); await tap(doing('boxBy')); check(/按大小排/.test(await body()) && /^路书,行车记录/.test(await names()), '按大小排'); await tap(doing('boxBy'));

    /* 进文件夹、往外走、换一块存储 */
    await into('路书'); check(await here('disk', 'Download/路书') && await head() === '路书' && /车机存储 › Download，剩/.test(await body()), '进文件夹：写着在哪里');
    await into('照片'); await here('disk', 'Download/路书/照片'); await tap(doing('boxUp')); await here('disk', 'Download/路书'); await js('goBack()'); await here('disk', 'Download'); await js('goBack()');
    check(await here('disk', '') && await head() === '文件' && /剩 23.4 GB，共 100.0 GB/.test(await body()) && await js(`document.querySelectorAll('.seg button').length`) === 2, '左上角、返回键都是往外走一层；最外面能换 U 盘'); await shot('disk-top');
    await into('Android'); check(await here('disk', 'Android') && /这里只能看，不能改/.test(await body()) && !await js(`!!document.querySelector('[data-do=boxNew],[data-do=boxSend]')`), '系统的文件夹：只能看'); await js('goBack()'); await here('disk', '');
    await tap(doing('boxRoot:1')); check(await here('usb-1234-ABCD', '') && /这里只能看，不能改/.test(await body()) && /剩 12.0 GB，共 28.9 GB/.test(await body()), 'U 盘：不让写的说只能看'); await shot('disk-usb');
    await tick('保养手册.pdf'); check(await acts() === '全选,取消,存到手机,复制', '只能看的地方：能取、能复制走，不能删'); await tap(doing('boxNone')); await tap(doing('boxRoot:0')); await here('disk', ''); await into('Download'); await here('disk', 'Download');

    /* 选、删 */
    await tick('公路向西.mp3'); check(/选了 1 个/.test(await bar()) && await acts() === '全选,取消,存到手机,复制,移动,改名,删除', '选一个：能做的都在底下'); await shot('disk-pick');
    await into('路书'); check(/选了 2 个/.test(await bar()) && await acts() === '全选,取消,复制,移动,删除' && await head() === 'Download', '选着的时候点一行就是再选一个，不进去；有文件夹就不能存到手机'); await shot('disk-pick2');
    await js('goBack()'); check(!await bar() && await here('disk', 'Download'), '返回键先放下选中的');
    await js(`[].filter.call(document.querySelectorAll('.scroll [data-hold]'),function(e){return /路书/.test(e.textContent)})[0].id='lp'`); { const [x, y] = await at('#lp'); await touch('touchStart', x, y); await sleep(700); await touch('touchEnd'); await sleep(450); } check(/选了 1 个/.test(await bar()) && await head() === 'Download', '长按也是选中，松手不会再点一下');
    await tick('露营清单.pdf'); await tap(doing('boxKill')); check(await till('!!sheetPaint') && /删除「(路书|露营清单.pdf)」等 2 个？/.test(await sheet()) && /里面一共 4 个文件，3.5 MB。删掉就没了，车机没有回收站。/.test(await sheet()), '删之前先数：有几个、多大、删了找不回来'); await shot('disk-kill');
    await tap('#sheet ' + doing('close')); check(/"do":"count"/.test(await last()) && /路书/.test(await names()) && /选了 2 个/.test(await bar()), '不删：什么都没动');
    await js('__phone.disk.slow=1500'); await tap(doing('boxKill')); await till('!!sheetPaint'); await tap('#sheet ' + doing('boxOk')); check(await last() === '{"act":"files","do":"delete","root":"disk","paths":["Download/路书","Download/露营清单.pdf"]}' && await till(`/正在删除 \\d+%/.test(document.querySelector('.boxbar').textContent)`) && await acts() === '停下', '删得久：看得到做到哪了，能停'); await shot('disk-job');
    check(await toasted('/删除了 4 个文件/') && await till(`!document.querySelector('.boxbar').textContent`) && await till(`!/路书|露营清单/.test(document.querySelector('.scroll').textContent)`), '删好了：说一声，那几个不在了'); await js('__phone.disk.slow=0');
    await tick('公路向西.mp3'); await tap(doing('boxKill')); await till('!!sheetPaint'); check(/删除「公路向西.mp3」？/.test(await sheet()) && /^(?!.*里面一共).*1 个文件，8.4 MB。/.test((await sheet()).replace(/\n/g, '')), '只删一个文件：不说“里面”'); await js('goBack()'); await tap(doing('boxNone'));

    /* 新建、改名 */
    const put = async v => js(`(function(e){e.value=${JSON.stringify(v)}})($('#boxText'))`);
    await tap(doing('boxNew')); await till('!!sheetPaint'); await shot('disk-new'); await put('公路向西.mp3'); await tap('#sheet ' + doing('boxOk')); check(await toasted('/已经有“公路向西.mp3”了/') && await js('!!sheetPaint'), '新建时重名：说一声，字还在，改了再点');
    await put('露营'); await tap('#sheet ' + doing('boxOk')); check(await till(`!sheetPaint&&/露营/.test(document.querySelector('.scroll').textContent)`) && await last() === '{"act":"files","do":"mkdir","root":"disk","path":"Download/露营"}', '建好了');
    await into('导航升级.apk'); check(await till('!!sheetPaint') && /91.9 MB/.test(await sheet()) && /安装包要在车机的文件管理里打开安装/.test(await sheet()) && await js(`[].map.call(document.querySelectorAll('#sheet .btn'),function(b){return b.textContent}).join()`) === '存到手机,复制,移动,改名,删除', '点一个文件：大小、能做什么'); await shot('disk-file');
    await tap('#sheet ' + doing('boxName')); await till(`!!document.querySelector('#boxText')`); check(await js(`$('#boxText').value`) === '导航升级.apk' && await js(`$('#boxText').selectionEnd`) === 4, '改名：原来的名字在，后缀不选上'); await put('导航.apk'); await tap('#sheet ' + doing('boxOk'));
    check(await till(`/导航.apk/.test(document.querySelector('.scroll').textContent)`) && await last() === '{"act":"files","do":"rename","root":"disk","path":"Download/导航升级.apk","name":"导航.apk"}', '改好了');

    /* 复制、移动 */
    await tick('导航.apk'); await tick('公路向西.mp3'); await tap(doing('boxCopy')); check(/复制 2 个到哪里？/.test(await bar()) && /先打开要放的文件夹/.test(await bar()) && await acts() === '取消,放这里' && !await js(`!!document.querySelector('.ck,[data-do=boxSend]')`), '复制：先打开要放的文件夹'); await shot('disk-clip');
    await js('goBack()'); await here('disk', ''); await tap(doing('boxRoot:1')); await here('usb-1234-ABCD', ''); check(/这里放不了，换个文件夹/.test(await bar()) && await acts() === '取消', '不让写的 U 盘：说放不了');
    await tap(doing('boxRoot:0')); await here('disk', ''); await into('Music'); await here('disk', 'Music'); await tap(doing('boxPut')); check(await toasted('/复制了 2 个文件/') && await till(`/公路向西 \\(2\\).mp3/.test(document.querySelector('.scroll').textContent)`) && await last() === '{"act":"files","do":"copy","root":"disk","paths":["Download/导航.apk","Download/公路向西.mp3"],"toRoot":"disk","toPath":"Music"}', '放下了：重名的自动加编号，不覆盖');
    await into('山脊线.flac'); await till('!!sheetPaint'); await tap('#sheet ' + doing('boxMove')); await tap(doing('boxPut')); check(await toasted('/本来就在这里/') && /移动 1 个到哪里？/.test(await bar()), '没成：说为什么，要移动的还拿着');
    await js('goBack()'); await here('disk', ''); await into('Movies'); await here('disk', 'Movies'); await js('__phone.disk.slow=4000'); await tap(doing('boxPut')); await till(`/正在移动/.test(document.querySelector('.boxbar').textContent)`); await tap(doing('boxStop')); check(await toasted('/已停下/') && await till(`!document.querySelector('.boxbar').textContent`), '移动到一半能停'); await js('__phone.disk.slow=0');

    /* 传到这里、取回手机 */
    await tap(doing('boxSend')); check(await till(`/已放进车机的「Movies」/.test(document.querySelector('.scroll').textContent)`) && await js('__phone.kind') === 'disk' && await till(`BX.list.some(function(q){return q.name==='公路向西.mp3'})`), '传到正看着的文件夹，传完列表里就有'); await shot('disk-sent');
    await into('沙漠日落.mp4'); await till('!!sheetPaint'); await tap('#sheet ' + doing('boxGet')); check(await js('JSON.stringify(__phone.want)') === '{"kind":"disk","name":"沙漠日落.mp4","size":214748364,"root":"disk","path":"Movies/沙漠日落.mp4"}' && await toasted('/正在存到手机的「下载」/'), '存到手机');
    await tap(doing('boxAll')).catch(() => 0); await tick('沙漠日落.mp4'); await tick('公路向西.mp3'); await js(`window.__got=[];(function(f){__phone.api['me/get']=function(b){__got.push(b.path);return f(b)}})(__phone.api['me/get']);1`); await tap(doing('boxGet')); check(await till(`__got.length===2`) && await js('__got.sort().join()') === 'Movies/公路向西.mp3,Movies/沙漠日落.mp4' && !await bar(), '选几个一起存到手机');

    /* 文件多；U 盘拔了；座舱没起来；断开；车机上关掉了 */
    await js(`(function(d){for(var i=0;i<450;i++)d['录音 '+(1000+i)+'.wav']=[1000+i,i/50]})(__phone.spot('disk','Music'))`); await js('goBack()'); await here('disk', ''); await into('Music'); await here('disk', 'Music');
    check(await js(`document.querySelectorAll('.scroll [data-do^=boxOpen]').length`) === 200 && /还有 254 个，接着显示/.test(await body()), '文件多：先列 200 个'); await tap(doing('boxMore')); check(await js(`document.querySelectorAll('.scroll [data-do^=boxOpen]').length`) === 454, '接着显示');
    await js(`document.querySelector('.scroll').scrollTop=1500`); await js(`boxGo('disk','')`); await js(`boxGo('disk','Music')`); check(await till(`document.querySelector('.scroll').scrollTop>1400`), '退出去再回来，还在原来的地方');
    await js(`boxGo('usb-1234-ABCD','歌')`); await here('usb-1234-ABCD', '歌'); await js(`__phone.disk.usb=false`); await js('boxAgain()'); check(await till(`/U 盘已经拔掉了/.test(document.querySelector('.scroll').textContent)`) && await js(`!!document.querySelector('[data-do=boxRe]')`), '看着的时候拔了：说拔掉了'); await shot('disk-gone');
    await tap('[data-tab=talk]'); await tap('[data-tab=file]'); check(await here('disk', ''), '再进来：U 盘不在了，回到车机存储');
    await js(`__phone.deck.down='座舱连着几次没能启动'`); await tap('[data-tab=talk]'); await tap('[data-tab=file]'); check(await till(`/现在只能看 Download座舱连着几次没能启动/.test(document.querySelector('.scroll').textContent)&&document.querySelectorAll('.scroll [data-do^=carFile]').length>1`), '座舱起不来：还能看 Download，写着为什么'); await shot('disk-down');
    await js(`__phone.deck.down=''`); await tap(doing('boxTry')); check(await here('disk', '') && await till(`/共 100.0 GB/.test(document.querySelector('.scroll').textContent)`), '再试：又能看整个存储');
    await js(`boxGo('disk','Movies')`); await tap(doing('boxNew')); await till('!!sheetPaint'); await js(`__phone.d.phase='lost';__me()`); check(await till(`!sheetPaint&&/连上车机才能传文件/.test(document.querySelector('.scroll').textContent)&&!document.querySelector('.boxbar').textContent`), '断开了：弹层收掉，说要先连接');
    await js(`__phone.d.phase='on';__me()`); check(await here('disk', 'Movies') && await till(`/沙漠日落/.test(document.querySelector('.scroll').textContent)`), '又连上：还是刚才的文件夹');
    await js(`__pickNext=[{id:9,name:'说明书.pdf',size:1000,type:'application/pdf'}];__picked(__pickNext,true)`); check(await here('disk', 'Download') && await js('__phone.kind') === 'file', '从别的软件分享来的：放进 Download，也打开那里');
    await js('__mock.deck.want=false;__me()'); check(await till(`document.querySelectorAll('.scroll [data-do^=carFile]').length>1&&!document.querySelector('.scroll [data-do^=boxOpen]')`), '车机上关掉了：变回只有 Download');
  },
  async up() {
    /* 刚弹出来 0.6 秒内点不动，免得误点 */
    const load = async q => { await open(q); await sleep(700); };
    const sheet = () => js(`document.querySelector('#mask').className ? document.querySelector('#sheet').textContent : ''`), body = () => js(`(document.querySelector('.scroll')||{textContent:''}).textContent`);
    await load('?new=1');
    check(/有新版 1\.9\.0/.test(await sheet()) && /手机 1\.8\.0，车机 1\.8\.0，一起更新/.test(await sheet()), '一打开就问，手机和车机一起问'); await shot('ask');
    check(await js(`[].map.call(document.querySelectorAll('#sheet .body button'),function(e){return e.textContent}).join()`) === '更新,忽略,忽略此版本', '三个选择');
    await tap(doing('close')); await sleep(1500); await js('__me()'); await sleep(200); check(!await sheet() && await js('__phone.later') === 2 && await js(`!!document.querySelector('#tabs .new')`), '忽略：这次不再弹，设置那里留着记号');
    await load('?new=1'); check(await js('goBack();paint();sheetKind') === '', '按返回键关掉，正好来一次刷新，也不会又弹出来'); await sleep(1500); await js('__me()'); await sleep(200); check(!await sheet() && await js('__phone.later') === 2, '返回键也算忽略');
    await load('?new=1'); await tap(doing('upSkip')); await shot('ask-skip'); await sleep(1500); check(!await sheet() && !await js(`!!document.querySelector('#tabs .new')`), '忽略此版本：不弹，也没有记号');
    await tap('[data-tab=setup]'); await tap(doing('page:up')); check((await body()).split('已忽略').length === 3 && await js(`!!document.querySelector('[data-do="up:go:phone"]')`), '想更新时，设置里还能更新');
    await load('?new=1'); await tap(doing('upGo')); check(await till(`/正在下载/.test(document.querySelector('#sheet').textContent)`), '点了更新，就在弹窗里看进度'); await shot('ask-get');
    check(await till(`/传给车机[^]*等文件传完|等文件传完[^]*传给车机/.test(document.querySelector('#sheet').textContent)&&!__phone.swapped`), '手机自己的先等着，把车机那份传完'); await shot('ask-push');
    check(await till(`__phone.swapped&&Q.app==='1.9.0'`) && await js(`Q.jobs.every(function(j){return j.state==='ok'})`), '传完手机再换');
    await load('?new=car'); check(/车机当前 1\.8\.0/.test(await sheet()), '只有车机旧，就只问车机的'); await shot('ask-car');
    await load('?new=car&phase=find'); check(!await sheet(), '没连着车机，不问车机的'); await js(`__phone.d.phase='on';__me()`); await sleep(400); check(/车机当前/.test(await sheet()), '连上了再问');
    await load('?new=1&next=1.8.0+pre2&oldcar=1.8.0+pre1'); check(/有新版 1\.8\.0 pre2手机 1\.8\.0，车机 1\.8\.0 pre1，一起更新。更新后自动重启/.test(await sheet()), '版本号没变、只加了 pre 号的，写得清楚'); await shot('ask-pre');
    await load('?new=1&oldcar=1.5.0'); check(/在车机屏幕上点「安装」/.test(await sheet()), '车机端是 1.5：先说好要去车机上点一下');
    await load('?new=fell'); check(!await sheet(), '换过没起来的那一版，不再弹'); await tap('[data-tab=setup]'); await tap(doing('page:up')); check(/更新失败，已退回/.test(await body()), '设置里说清楚，可以再试');
    await load('?new=1&x=1'); await js(`closeSheet();__phone.d.up.phone.ask=true;__phone.d.always=true;__me()`); await sleep(1600); await js('__me()'); await sleep(200); check(!await sheet(), '话筒开着时不弹'); await js(`__phone.d.always=false;__me()`); await sleep(300); check(!!await sheet(), '关了再弹');
    check(await js('__phone.shown'), '界面画出来以后，告诉过原生');
    await load('?legacy=1');
    check(await js("sheetKind==='move'") && /CarTalk/.test(await sheet()) && /Megaphone/.test(await sheet()) && /2027 年 1 月 12 日/.test(await sheet()), '旧包升级后提醒日落日期和新版名字');
    await shot('move');
    await tap(doing('up:reload')); await sleep(300);
    check(await js('__phone.reload') && /正在下载并校验/.test(await sheet()), '在本机重新下载同版安装包，显示进度');
    await tap(doing('up:cancel')); await sleep(300);
    await tap(doing('close')); await sleep(400);
    check(await js('__phone.moved') && !await sheet(), '稍后提醒会记下来');
    await tap('[data-tab=setup]'); await tap(doing('page:up')); await sleep(300);
    await tap(doing('move')); await sleep(750);
    await tap(doing('up:again')); await sleep(250);
    check(await js('__phone.again'), '设置里可随时用本机安装包覆盖安装');
    await open('');
  },
  /* 软件更新：手机自己的、替车机下的；导出日志 */
  async more() {
    const text = sel => js(`(document.querySelector(${JSON.stringify(sel)})||{textContent:''}).textContent`), body = () => text('.scroll');
    const sees = (re, sel) => till(`${re}.test((document.querySelector(${JSON.stringify(sel || '.scroll')})||{textContent:''}).textContent)`), note = re => sees(re, '#mask.show #sheet');
    const got = () => till(`__phone.d.up.car.state==='ready'`), packed = () => till('__phone.d.jobs.some(function(j){return j.packed})');
    await tap('[data-tab=setup]'); await sleep(300);
    check(!await js(`!!document.querySelector('#tabs .new')`), '没有新版时不打扰');
    await tap(doing('page:up')); await sleep(200); await shot('up'); check((await body()).split('已是最新').length === 3, '两个都是最新');
    await stay('check'); await tap(doing('up:check')); check(await sees(/正在检查/), '正在查'); await stay('');
    check(await till(`(function(t){return t.split('有新版 1.9.0').length===3&&t.indexOf('自动退回')>=0&&!!document.querySelector('#tabs .new')})(document.querySelector('.scroll').textContent)`), '查到新版：写明改了什么，设置那里有个记号'); await shot('up-new');
    await stay('get'); await tap(doing('up:go:car')); check(await sees(/正在下载 1\.9\.0，[\d.]+ (KB|MB) \/ 7\.6 MB/), '下载看得到进度'); await shot('up-get');
    await stay('run'); check(await sees(/正在把 1\.9\.0 传给车机/), '车机端：手机下好，自己传过去'); await shot('up-push');
    await stay(''); check(await sees(/1\.9\.0 已传到车机，车机空闲时自动更新/), '传完说清楚：车机会自己换上'); await shot('up-pushed');
    await js(`__phone.d.phase='find';__me()`); check(await sees(/上次连接时/) && await js('page') === 'up', '没连着车机也能看、能先下好'); await js(`__phone.d.phase='on';__me()`); await till('on()');
    await tap(doing('up:go:phone')); check(await till('__phone.swapped') && await sees(/手机端 1\.9\.0已是最新/), '手机端：下好就自己换上');
    await open('?news=1&oldcar=1.4.0'); await tap('[data-tab=setup]'); check(await sees(/有新版 1\.9\.0/), '设置里写着有新版'); await tap(doing('page:up')); await tap(doing('up:go:car')); await got();
    check(await sees(/安装包已放进车机的 Download，请用沙发管家安装/), '车机端太旧：放进它的 Download，说明白怎么装'); await shot('up-old');
    await open('?news=1&oldcar=1.5.0'); await tap('[data-tab=setup]'); await tap(doing('page:up')); await tap(doing('up:go:car')); await got();
    check(await sees(/1\.9\.0 已传到车机，请在车机屏幕上点「安装」/), '车机端是 1.5：告诉他去车机上点安装');
    await open('?news=1&sys=1'); await tap('[data-tab=setup]'); await tap(doing('page:up')); await tap(doing('up:go:phone')); await tap(doing('up:install')); check(await js('__phone.installed'), '自己换不了的，交给系统安装器');
    await open('?icon=old'); await tap('[data-tab=setup]'); await tap(doing('page:up')); check((await body()).includes('桌面名称更新为「鸣野」'), '桌面名称更新为「鸣野」，说清楚为什么'); await shot('up-icon'); await tap(doing('up:again')); check(await js('__phone.again'), '把现在这一版重新安装一次');
    await open('?net=0'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:up')); await tap(doing('up:check')); check(await sees(/连不上 GitHub/), '上不了网时说清楚'); await shot('up-bad');

    await js('goBack()'); await stay('run'); await tap(doing('logs')); check(await note(/约半分钟/), '导出日志：点一下就开始'); await shot('logs-run'); await stay('');
    check(await note(/已存到手机的「下载」：鸣野日志_/) && !(await text('#sheet')).includes('没有车机的'), '好了告诉他存在哪'); await shot('logs');
    await tap(doing('share')); check(await js('__phone.shared'), '能直接发给别人'); await tap(doing('close'));
    await tap('[data-tab=file]'); await sleep(200); check(await js(`!!document.querySelector('.job [data-do=share]')`), '「文件」里也看得到这一包');
    await tap('[data-tab=talk]'); await js('__logs()'); check(await sees(/^导出日志$/, '#mask.show #sheet h2'), '车机上点了发到手机，手机自己翻到这一页'); await tap(doing('close'));
    await js(`__phone.d.phase='none';__me()`); await till('!on()'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('logs')); check(await note(/没有车机的：没连上车机/), '没连着车机也能导，说明里面缺什么'); await shot('logs-alone');
    /* 退出：手机端、车机端都能；紧急恢复要再问一次 */
    await tap(doing('close')); await tap(doing('quit')); await sleep(200); check(await js(`!!document.querySelector('[data-do="quitGo:me"]') && !document.querySelector('[data-do="quitGo:car"]')`), '没连着车机时，只能退出手机端'); await tap(doing('close'));
    for (const v of ['1.7.0', '1.8.0', '1.8.0+pre1']) { await open('?oldcar=' + v); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('quit')); await sleep(200); check(/车机端更新到 1\.8\.1 后/.test(await text('#sheet')) && !await js(`!!document.querySelector('[data-do="quitGo:car"]')`), '车机端太旧，不认识退出：说清楚，不放按不动的按钮，' + v); await tap(doing('close')); }
    await open('?oldcar=1.8.1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('quit')); await sleep(200); await shot('quit');
    await tap(doing('quitGo:ask')); await sleep(100); check(await js('!__mock.d.quit') && /停止车机的所有声音/.test(await text('#sheet')), '让车机紧急恢复原厂：先说清楚，再点一次才做'); await shot('quit-ask');
    await tap(doing('quitGo:factory')); await sleep(200); check(await js('__mock.d.quit.factory') === true && /自动关闭/.test(await text('#sheet')), '车机紧急恢复原厂'); await shot('quit-done'); await tap(doing('close'));
    await tap(doing('quit')); await tap(doing('quitGo:car')); await sleep(200); check(await js('__mock.d.quit.factory') === false, '让车机端退出'); await tap(doing('close'));
    await tap(doing('quit')); await tap(doing('quitGo:me')); await sleep(100); check(await js('__phone.quit'), '退出手机端'); await tap(doing('close'));
    /* 上报问题：作者那边开通了就一点发过去，没开通就打包让人自己发 */
    await open('?tell=1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('bug')); await sleep(200); check(await js(`document.querySelectorAll('#sheet .pick button').length`) === 12 && !await js('__phone.say'), '上报问题：先选哪里不对，没点发送之前什么都不发'); await shot('say');
    const low = () => js(`(function(){var b=document.querySelector('#sheet .foot .hi').getBoundingClientRect(),s=document.querySelector('#sheet').getBoundingClientRect();return document.querySelector('#sheet .foot .hi').textContent+' '+(b.bottom<=s.bottom&&b.bottom<=innerHeight&&b.height>40)})()`);
    check(await low() === '发给作者 true', '「发给作者」不用滑就看得到', await low());
    await tap(doing('bugGo')); await sleep(100); check(!await js('__phone.say'), '没选就点发送：提醒先选'); await js(`document.querySelector('#bug_text').value='昨晚八点充电时响了三次'`); await tap(doing('bugWhat:1')); await sleep(100);
    check(await js(`document.querySelector('#bug_text').value`) === '昨晚八点充电时响了三次' && await js(`document.querySelector('#sheet .cur').textContent`) === '不该响的响了', '选了一个，写了一半的字还在'); await js(`document.querySelector('#bug_reach').value='微信 abc'`); await shot('say-full');
    await stay('run'); await tap(doing('bugGo')); check(await note(/约半分钟/) && JSON.stringify(await js('__phone.say')) === '{"what":"不该响的响了","text":"昨晚八点充电时响了三次","reach":"微信 abc"}', '点一下：打包，写的话一起带上');
    await stay('tell'); check(await note(/正在发送/), '打好包接着就发'); await stay(''); check(await note(/编号 R1228-7KQM/), '发好了给一个编号'); await shot('say-done'); await tap(doing('close'));
    await tap('[data-tab=file]'); await sleep(200); check(/已发给作者，编号 R1228-7KQM/.test(await body()), '「文件」里也查得到编号');
    await open('?tell=1&net=0'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('bug')); await tap(doing('bugWhat:0')); await tap(doing('bugGo')); await packed(); check(await note(/发送失败：连接失败/) && await js(`!!document.querySelector('#sheet [data-do=share]')`), '没发出去：说原因，也能发给别人'); await shot('say-bad');
    await tap(doing('bugAgain')); check(await note(/编号 R1228-7KQM/), '再发一次不用重新打包'); await tap(doing('close'));
    await open('?tell=1&deck=1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('bug')); await sleep(200); check(await js(`document.querySelectorAll('#sheet .pick button').length`) === 18, '车机开着仪表盘：多出座舱的六类'); await shot('say-deck');
    await tap(doing('bugWhat:14')); await sleep(100); check(/哪一路/.test(await js(`document.querySelector('#bug_text').placeholder`)), '摄像头没画面：提示写哪一路'); await tap(doing('bugGo')); await sleep(300); check((await js('__phone.say')).what === '摄像头没画面', '带的是那一类');
    await open('?x=1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('bug')); await tap(doing('bugWhat:7')); await sleep(100); check(await js(`document.querySelector('#bug_text').placeholder`) === '车型、年款、动力，原车车外有没有喇叭', '适配新车型：提示要写什么'); await shot('say-car'); await tap(doing('bugWhat:8')); await sleep(100);
    check(/车内试听/.test(await js("document.querySelector('#bug_text').placeholder")), '车内没声音会提示补充试听结果');
    await tap(doing('bugWhat:10')); await sleep(100);
    check(/循环响/.test(await js("document.querySelector('#bug_text').placeholder")), '双闪不循环会提示补充时长和开关');
    await tap(doing('bugWhat:11')); await sleep(100); check(/听到什么/.test(await js(`document.querySelector('#bug_text').placeholder`)), '换一个就换回来'); await tap(doing('bugGo')); check(await note(/已打包，并存到手机的「下载」/) && await js(`!!document.querySelector('#sheet [data-do=share]')`), '还没开通直接上报：打好包，自己发给别人'); await shot('say-pack'); await tap(doing('close'));
    /* 导出日志里也能发给作者：说一下哪里不对，发的就是刚导出的那一包 */
    await open('?tell=1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('logs')); check(await note(/已存到手机的「下载」/) && await js(`['logGo','share','logTell'].every(function(k){return document.querySelector('#sheet [data-do='+k+']')})`), '导出日志：能发给别人，也能发给作者'); await shot('logs-tell');
    await tap(doing('logTell')); await sleep(100); check(/刚才导出的那一包/.test(await text('#sheet')) && !await js('__phone.have'), '先说哪里不对，还没发'); await tap(doing('bugWhat:3')); await tap(doing('bugGo')); check(await note(/编号 R1228-7KQM/) && await js('__phone.have') && (await js('__phone.say')).what === '车外没声音', '发的是刚导出的那一包，不再收集一遍'); await tap(doing('close'));
    await open('?nokeep=1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('logs')); check(await note(/没存到「下载」/) && await js(`!!document.querySelector('#sheet [data-do=share]')`), '没有存储权限也能发给别人'); await shot('logs-nokeep');
  },
  async setup() {
    await tap('[data-tab=setup]'); await sleep(300); await shot('setup');
    await tap(doing('me.sense:2')); check(await js('__phone.d.sense') === 2, '灵敏度');
    check(/音量和音质\s*喊话 7/.test(await text('.scroll')), '外面就能看到音量'); await tap(doing('page:loud')); await shot('set-loud'); for (const k of ['talk', 'sfx', 'scene']) await tap(`[data-lvl=${k}]`); await sleep(200); check(await js('JSON.stringify(__mock.d.vol)+__mock.scene.level') === '{"talk":5,"sfx":5}5' && !/响度/.test(await text('.scroll')), '改车机的三个音量，没有响度了');
    /* 状态问出去了、还没回来的时候改 */
    check(await js(`new Promise(function(ok){(function go(){if(pulling)return setTimeout(go,10);var call=PhoneHost.call;PhoneHost.call=function(s){var r=call.call(PhoneHost,s);if(JSON.parse(s).path==='car/state'){PhoneHost.call=call;level('talk',3);level('scene',2)}return r};pull().then(function(){var a=[S.vol.talk,S.vol.scene];volKey(1);ok(a.concat(S.vol.talk).join())})})()})`) === '3,2,4', '改音量之前问车机的，改完才回来：不会跳回旧的，接着按音量键也不少一格');
    await js(`level('talk',5);level('scene',5)`); await sleep(200);
    await tap(doing('hd')); check((await js('__phone.d.bar.top')) === '#060708' && (await js('__phone.d.bar.bottom')).toUpperCase() === '#1A1D21', '弹层打开时状态栏一起变暗'); await tap(doing('hdOp:play')); await shot('sheet-hd'); await tap(doing('hdOp:yes')); await sleep(200); check(await js('__mock.d.set.hd') === 1, '高清：听到了才打开'); check((await js('__phone.d.bar.top')).toUpperCase() === '#101214', '弹层关掉后变回来');
    check(await js('goBack()') && await js('page') === '', '返回键回上一层');
    await tap(doing('page:scene')); await sleep(200); await shot('set-scene'); await tap(doing('sceneOn.door:1')); await sleep(150);
    await tap(doing('scene:hazard')); await tap(doing('sceneSound:lib:s2'));
    check(await till('__mock.of("hazard").sound==="lib:s2" && __mock.of("hazard").loop') && /关灯即停，20 秒后放慢，最多 3 分钟/.test(await text('.scroll')), '手机选上传声音后双闪仍循环，写明最多响多久');
    await shot('set-hazard');
    await tap(doing('sceneLoop:0')); await sleep(150);
    check(!await js('__mock.of("hazard").loop'), '从手机关闭双闪循环');
    await tap(doing('sceneLoop:1')); await sleep(150);
    check(await js('__mock.of("hazard").loop && __mock.of("hazard").sound==="lib:s2"'), '恢复循环保留上传声音');
    await tap('.back');
    check(await js(`__mock.scene.list.filter(function(x){return x.key==='door'})[0].on`), '开场景');
    await tap(doing('scene:reverse')); await sleep(200); await shot('set-one'); await tap(doing('sceneSound:say:reverse')); await sleep(150);
    check(await js(`__mock.scene.list.filter(function(x){return x.key==='reverse'})[0].sound`) === 'say:reverse', '换场景声音');
    await tap('.back'); await sleep(200); await tap(doing('scene:belt')); await sleep(200); await shot('set-belt');
    check((await js(`document.querySelector('[data-do=sceneTest]').textContent`)) === '车里试一下' && !await js(`!!document.querySelector('[data-do="learn:belt"]')`), '安全带默认在车里响，普通模式不能开始识别');
    await tap(doing('sceneOut:1')); await sleep(150); check((await js(`document.querySelector('[data-do=sceneTest]').textContent`)) === '车外试一下', '也能换到车外响');
    await tap('.back'); await sleep(200); await tap(doing('scene:low')); await sleep(200); await shot('set-low'); await tap(doing('sceneAt:30')); await sleep(150);
    check(await js(`__mock.scene.list.filter(function(x){return x.key==='low'})[0].at`) === 30 && /去允许/.test(await js(`document.querySelector('.row .d').textContent`)), '低电量：剩多少提醒，没允许读电量时说去哪允许');
    await tap('.back'); await sleep(200); await tap(doing('scene:charge')); await sleep(200); check(/深度睡眠，这时插枪不会响/.test(await text('.tell')), '充电：说清楚什么时候不响');
    await tap('.back'); await sleep(200); await tap(doing('scene:ajar')); await sleep(200); await shot('set-ajar'); check(await js(`document.querySelectorAll('.now>div').length`) === 11 && await text('.now .cur') === '后备箱开着', '普通模式只读，十一处门窗一处一格');
    await tap('.back'); await sleep(200); await tap(doing('scene:off')); await sleep(200); await shot('set-off'); check(await text(doing('sceneTest')) === '车里试一下' && /关好车窗/.test(await text('.tell')), '熄火默认在车里响');
    await tap('.back'); await sleep(200); await tap(doing('scene:reverse')); await sleep(200);
    const cut = async () => { const was = await js('page'); await js(`__phone.d.phase='find';__me()`); const gone = await till(`page===''`); await js(`__phone.d.phase='on';__me()`); return gone && till(`page==='${was}'`); };
    check(await cut() && await js('page') === 'one' && (await js(`document.querySelector('h1').textContent`)) === '倒车', '断一下再连上，还在刚才那一页');
    check(await js('goBack()') && await js('page') === 'scene' && await js('goBack()') && await js('page') === '', '返回键一层一层回');
    await tap(doing('page:ball')); await shot('set-ball'); check(await cut() && await js('page') === 'ball', '车机设置页也一样'); await tap(doing('car.ball_form:card')); await sleep(150); check(await js('__mock.d.set.ball_form') === 'card', '悬浮球形状');
    await tap('.back'); await tap(doing('page:look')); await shot('set-look');
    await tap(doing('car.cabin_fix:1'));
    check(await till('__mock.d.set.cabin_fix && U.cabin_fix'), '手机可以打开车内音效兼容');
    await tap(doing('cabinTest'));
    check(await till('__mock.d.cabin==="cabin-test"') && !await js('__mock.d.now'), '手机控制车内试听，不触发车外喇叭');
    await tap(doing('car.cabin_fix:0'));
    check(await till('!__mock.d.set.cabin_fix && !U.cabin_fix'), '手机可以恢复正常车内播放');
    await tap(doing('music:1')); await sleep(700); await shot('sheet-music'); check(/否则会损伤喇叭/.test(await js(`document.querySelector('#sheet').textContent`)) && /现在响满 30 秒会停，放整首歌要先在「设置 → 车机通用」调高时长上限/.test(await text('#sheet')) && !await js('S.music'), '打开放歌和唱歌，先说清楚会伤喇叭、默认多久会停');
    await tap(doing('close')); check(!await js('__mock.d.set.music_on'), '不打开就还是关着');
    await tap(doing('music:1')); await sleep(700); await tap(doing('hornGo')); await sleep(400); check(await js('S.music') && await js(`!!document.querySelector('[data-do="music:0"]')`), '再点一次才打开'); await shot('set-look-music');
    await tap(doing('music:0')); await sleep(400); check(!await js('S.music'), '关掉不用确认');
    /* 播放时长上限：换成不是默认的，先弹出风险，点了才改；换回默认不用再问 */
    const curs = () => js(`[].map.call(document.querySelectorAll('#sheet .cur'),function(e){return e.textContent}).join()`);
    check(/播放时长上限连续响 30 秒，10 分钟内累计 3 分钟/.test(await text('.scroll')), '手机上也看得到播放时长上限');
    await tap('.scroll ' + doing('guard')); await sleep(300); await shot('sheet-guard'); check(await curs() === '30 秒,3 分钟', '打开看得到现在是多少');
    await tap(doing('guardSet:out_most:300')); await sleep(300); await shot('sheet-guard-ask'); check(/过热，可能烧坏/.test(await text('#sheet')) && await js('__mock.d.set.out_most') === 30, '要调高，先弹出风险，这时还没改');
    await tap('#sheet .foot ' + doing('guard')); check(await js('__mock.d.set.out_most') === 30 && await curs() === '30 秒,3 分钟', '取消就不改');
    await tap(doing('guardSet:out_most:300')); await tap(doing('guardGo')); check(await till(`__mock.d.set.out_most===300&&!!document.querySelector('#sheet [data-do="guardSet:out_most:300"].cur')`), '点了仍要修改才改');
    await tap(doing('guardSet:out_most:30')); check(await till(`__mock.d.set.out_most===30&&!!document.querySelector('#sheet [data-do="guardSet:out_most:30"].cur')`) && !await js(`!!document.querySelector('[data-do=guardGo]')`), '换回默认直接生效');
    await js(`__phone.d.phase='find';__me()`); check(await till(`!sheetPaint`), '断线时这一页自己关掉'); await js(`__phone.d.phase='on';__me()`); await till(`page==='look'`); await tap('.back'); await tap(doing('page:loud')); await tap(doing('page:way')); await shot('set-way'); await tap('.back');
    await tap(doing('page:fx')); await shot('set-fx'); await tap('.back'); await tap('.back');
    await tap(doing('page:link')); await shot('set-link'); await tap(doing('host')); await shot('sheet-host'); await tap(doing('close')); await tap('.back');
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
    check(/免驱 USB 声卡/.test(await text('.answer')) && await js(`[].every.call(document.querySelectorAll('.faq-pics img'),function(i){return i.naturalWidth>200})&&document.querySelectorAll('.faq-pics img').length`) === 2, '手机端 USB 外接喇叭方案说明与两张配图清晰可见');
    await shot('faq-usb');
    await tap(doing('faqToggle:6')); await sleep(100);
    check(/登录密码/.test(await text('.answer')) && /关闭 23 端口/.test(await text('.answer')) && /USB 外接声卡/.test(await text('.answer')), '手机端常见问题说明坦克 500 与 25 款坦克 300 适配原厂喇叭的结论与条件');
    await tap(doing('faqToggle:7')); await sleep(100);
    check(/2 针无源/.test(await text('.answer')) && /特斯拉/.test(await text('.answer')) && /VOYAH/.test(await text('.answer')) && /直接并联/.test(await text('.answer')), '手机端常见问题说明更换特斯拉/VOYAH等车外喇叭的可行方式与避坑');
    await tap('.back');
    await tap(doing('page:about')); await sleep(200); await shot('set-about');
    check(await js(`document.querySelector('.gift img').naturalWidth`) > 300 && /自愿打赏/.test(await text('.gift')) && !/不收费|没有打赏|没有捐赠/.test(await text('.scroll')), '致谢：自愿的收款码看得清');
    await tap(doing('thanks')); await sleep(100); check(await js('__phone.thanks') && /已存到相册/.test(await text('#toast')), '自己的屏幕自己扫不了，能存到相册再扫');
    await tap(doing('issues')); check(await js('__phone.web') === await js('AUTHOR.community'), '提意见：直接打开网页');
    await tap(doing('notice')); await sleep(700); check(await js('sheetKind') === 'notice' && /侵权/.test(await text('#sheet .body')), '使用声明以后还能再看'); await tap(doing('close')); await sleep(200); check(!await js('sheetPaint'), '看完关得掉');
  },
  /* 最近说过的 10 句 */
  async takes() {
    const n = () => js(`document.querySelectorAll('.ten button').length`);
    await tap(doing('takes')); await sleep(200); await shot('takes');
    check(await n() === 6 && await js(`document.querySelector('.ten button').className`) === 'cur' && /车里/.test(await text('.ten')) && /小米 14/.test(await text('.ten')) && await js(`[].every.call(document.querySelectorAll('.ten .at .n'),function(x){return /^(\\d+ 月 \\d+ 日 )?\\d{1,2}:\\d\\d$/.test(x.textContent)})`), '车里说的、手机说的都在，几点说的写着，先选中最新的一句');
    await tap(doing('had:t2')); await tap(doing('hadOp:listen')); await sleep(100); check(await js('__mock.d.cabin') === 'take:t2' && !await js('__mock.d.now'), '先在车里听一遍');
    await tap(doing('hadOp:out')); await sleep(300); check(await js('__mock.d.now.id') === 'take:t2' && await js(`!!document.querySelector('[data-do="hadOp:stop"]')`), '再播到车外，随时能停'); await tap(doing('hadOp:stop')); await sleep(200);
    await tap(doing('hadOp:save')); await sleep(400); check(await js('S.sounds.filter(function(x){return x.voice}).length') === 3 && /已存，去查看/.test(await text('#sheet')), '一点就存为预设'); await shot('takes-saved');
    await tap(doing('hadOp:drop')); await sleep(300); check(await n() === 5, '不想留的删掉');
    await js(`for(var i=0;i<8;i++)__mock.take(i%2?'':'小米 14');pullTakes()`); await sleep(300); await shot('takes-full');
    check(await n() === 10 && await js(`(function(){var a=document.querySelectorAll('#sheet .foot'),r=a[a.length-1].getBoundingClientRect(),m=document.querySelector('#sheet .body');return r.bottom<=innerHeight&&m.scrollHeight<=m.clientHeight+1})()`), '10 句也放得下，按钮一直在底下');
    await js(`__phone.d.phase='find';__me()`); await sleep(300); check(!await js('sheetPaint'), '和车机断开就收起来');
    await open('?oldcar=1.6.0'); check(!await js(`document.querySelector('.had')`) && await js(`document.querySelectorAll('${QUICK}').length`) === 8, '车机端还是旧的，不放这个按钮');
  },
  /* 车辆信号、试车、识别 */
  /* 变声：连着车机直接改车机的；没连着先存在手机上，连上再送 */
  async morph() {
    const type = (id, v) => js(`(function(){var e=$('#x_${id}');e.value='${v}';e.dispatchEvent(new Event('input',{bubbles:true}))})()`), has = s => js(`!!document.querySelector(${JSON.stringify(s)})`), toast = () => text('#toast');
    await tap('[data-tab=setup]'); await shot('morph-row');
    check(/未设置/.test(await text('.scroll ' + doing('morph'))), '设置里有一行，写着还没设置');
    await tap('.scroll ' + doing('morph'));
    check(await till(`!!$('#x_appid')`) && await has('#sheet .qa') && !await has('#sheet .answer'), '打开就是要填的框，教程收着'); await sleep(250); await shot('morph-form');
    await type('appid', '1234567890'); await tap(doing('morphTip'));
    check(await till(`!!$('#sheet .answer')`) && await js(`$('#x_appid').value`) === '1234567890' && /说完再播/.test(await text('#sheet .answer')), '教程点开才看得到，填到一半的字还在'); await shot('morph-tip');
    await tap('#sheet .answer [data-do^="web:"]'); check(await js('__phone.web') === 'https://console.volcengine.com/speech/new', '手机上能直接打开控制台');
    await tap(doing('morphTip')); await type('token', 'demo-only-k7Qz'); await tap(doing('morphSave'));
    check(await till(`__mock.morph.m.has&&!!$('#sheet .vcards')&&/已连接火山引擎/.test($('#sheet').textContent)`) && !await js('__phone.api["me/morph"]({}).has'), '连着车机：直接存到车机上，手机上不留'); await sleep(200); await shot('morph-pick');
    await tap(doing('morphVoice:male_qingcang'));
    check(await till(`__mock.morph.m.voice==='male_qingcang'&&__mock.d.cabin==='morph'&&/正在用：擎苍/.test($('#sheet').textContent)`), '点一个音色，车里放一句');
    check(/现在不会变声播放方式是「边说边播」/.test(await text('#sheet')), '手机的播放方式不对，说明白'); await shot('morph-way');
    await tap('#sheet ' + doing('defer:1')); check(await till(`__phone.d.defer&&!/不会变声/.test($('#sheet').textContent)`), '点一下改成说完再播');
    await js('goBack()'); check(await till(`/擎苍/.test($('.scroll [data-do=morph]').textContent)`), '设置里写着正在用谁');
    await tap('[data-tab=talk]'); const [x, y] = await key(), say = async () => { await touch('touchStart', x, y); await sleep(1100); await touch('touchEnd'); };
    await stay('turn'); await say(); check(await till(`$('#stage').dataset.s==='turn'`) && (await h1()).includes('正在变声') && await js('!__mock.d.now'), '松手以后先变声，还没响'); await shot('morph-turn');
    await stay('take'); check(await till(`$('#stage').dataset.s==='air'`) && (await h1()).includes('正在响'), '换好了播到车外');
    await js('__mock.d.now=null;__phone.d.busy=false;refresh()'); await till(`$('#stage').dataset.s==='idle'`);
    await stay('turn'); await say(); await till(`$('#stage').dataset.s==='turn'`); await tap('#stage .top ' + doing('hush')); await stay(''); await sleep(1300);
    check(await st() === 'idle' && await js('!__mock.d.now'), '变声的时候在手机上点停止：不播了');
    /* 没连着 */
    await open('?phase=none&bg=0'); await tap('[data-tab=setup]'); await tap('.scroll ' + doing('morph'));
    check(await till(`!!$('#x_appid')`) && /先存在手机上，连上自动发到车机/.test(await text('#sheet')), '没连车机也能填，说清楚存在哪'); await sleep(250); await shot('morph-off');
    await type('appid', '1234567890'); await type('token', 'demo-only-k7Qz'); await tap(doing('morphSave'));
    check(await till(`!!$('#sheet .vcards')`) && !await has(doing('morphHear')) && await js('__phone.api["me/morph"]({}).has&&!__mock.morph.m.has'), '存在手机上，这时不能试听');
    await tap(doing('morphVoice:male_m191:yue')); check(await till(`/正在用：粤语 男/.test($('#sheet').textContent)`), '音色也能先选好'); await shot('morph-wait');
    await js(`__phone.d.phase='on';__me()`);
    check(await till(`__mock.morph.m.has&&__mock.morph.m.voice==='male_m191:yue'&&!__phone.api['me/morph']({}).has`) && /变声账号已发到车机/.test(await toast()), '连上就送过去，手机上不留');
    check(await till(`!!$('[data-do=morphHear]')&&/尾号 k7Qz/.test($('#sheet').textContent)`), '开着的这一页跟着换成车机上的');
    await open('?oldcar=1.9.0&mine=1&bg=0'); await sleep(500); await tap('[data-tab=setup]');
    check(/车机端要更新/.test(await text('.scroll ' + doing('morph'))), '车机端太旧：写明要更新');
    await tap('.scroll ' + doing('morph')); check(/版本太低，更新后才能变声/.test(await text('#sheet')) && await js('__phone.api["me/morph"]({}).has'), '打开说明原因，手机上存的还在'); await shot('morph-old');
    await open('?bg=0');
  },
  async signal() {
    await tap('[data-tab=setup]'); await tap(doing('page:look')); await tap(doing('car.debug:1'));
    check(await till('U.debug===true'), '在车机通用里打开调试模式'); await tap('.back');
    await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(200); await tap(doing('page:sig')); await sleep(200); await shot('sig');
    check(await js(`document.querySelectorAll('.now>div').length`) === 11 && /现在/.test(await text('.scroll')) && /已播放/.test(await text('.scroll')) && await js(`[].filter.call(document.querySelectorAll('.v.n'),function(x){return /^(\\d+ 月 \\d+ 日 )?\\d{1,2}:\\d\\d:\\d\\d$/.test(x.textContent)}).length`) === 4, '车辆信号：现在读到什么，最近几点几分认出了什么');
    await tap(doing('trial:1')); await sleep(200); await shot('sig-trial'); check(await js('__mock.scene.trial.on') && /还有 1[45]:/.test(await text('.set')), '在手机上开始试车');
    await tap(doing('mark:刚挂了倒挡')); check(await js('__mock.d.marks.join()') === '刚挂了倒挡', '没念出来的，点一下记进日志');
    await tap(doing('trial:0')); await tap(doing('pastClear')); await sleep(200); check(!await js('__mock.scene.trial.on') && /还没有记录/.test(await text('.scroll')), '结束试车，清掉记录');
    check(await js('goBack()') && await js('page') === 'scene', '返回键回到场景');
    await tap(doing('scene:reverse')); await sleep(200); check(!await js(`document.querySelector('[data-do^="learn:"]')`), '挡位读得到，倒车不用识别');
    await js(`__mock.scene.list.forEach(function(x){if(x.key==='reverse'){x.sig='learn';x.learn='reverse';x.sig_text='无法判断倒挡，需要识别信号'}});api('car/scene',null,true).then(gotScene)`); await sleep(300);
    await tap(doing('learn:reverse')); await sleep(100); await shot('learn'); check(/踩住刹车，车后不要站人/.test(await text('#sheet')), '倒挡也能识别，先提醒踩住刹车');
    await tap(doing('learnOp:start')); check(await till(`/第 [12] 步：/.test($('#sheet').textContent)`), '在车外也看得到念到哪一步'); await shot('learn-run');
    await js(`__phone.d.phase='find';__me()`); await sleep(200); check(/断开了/.test(await text('#sheet')), '断开了说清楚，车机那边不受影响'); await js(`__phone.d.phase='on';__me()`);
    check(await till(`/识别成功，已启用/.test($('#sheet').textContent)&&__mock.scene.learned.reverse`), '连回来接着看，认出来就用上'); await shot('learn-done'); await js('closeSheet()');
    await open('?oldcar=1.6.0'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(200); check(!await js(`document.querySelector('[data-do="page:sig"]')`) && !await js(`document.querySelector('[data-do="scene:ajar"]')`), '车机端还是旧的，不放车辆信号、没关好');
    await tap(doing('scene:belt')); await sleep(200); check(!await js(`document.querySelector('[data-do^="learn:"]')`) && /在车机「场景 → 安全带」里识别信号/.test(await text('.row .d')), '旧车机端：说清楚去车机上识别');
  },
  /* 自动播放：在手机上加一条、改一条。定位权限要去车机上点 */
  async auto() {
    const list = () => js('__mock.auto.list'), box = () => text('#sheet'), body = () => text('.scroll'), see = async q => { await open(q); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(200); };
    await see(''); await shot('auto-row'); await tap(doing('page:auto')); await sleep(300); await shot('auto-none');
    check(/还没有添加/.test(await body()) && await js(`document.querySelector('h1').textContent`) === '自动播放', '手机上也能设自动播放');
    await tap(doing('autoNew:0')); await sleep(200); await shot('auto-new'); check(/中国之声/.test(await box()) && /车外喇叭放久了会坏/.test(await box()), '现成的都填好了');
    await tap(doing('autoPick')); check(await till(`document.querySelectorAll('#sheet .row').length===8`), '电台从车机那边来'); await shot('auto-pick');
    await tap(doing('autoKind:pod')); check(await till(`/声动早咖啡/.test($('#sheet').textContent)`), '换成播客'); await tap(doing('autoTake:1')); await sleep(200); await tap(doing('autoSet:hours:am')); await shot('auto-pod');
    check(await js('AE.min') === -1 && /5:00/.test(await box()), '播客默认放一期');
    await tap(doing('autoSave')); check(await till(`__mock.auto.list.length===1&&!sheetPaint`) && /上车时，每天 5:00 到 10:00，放完一期/.test(await body()), '存到车机');
    await tap(doing('autoEdit:' + (await list())[0].id)); await sleep(200); await tap(doing('autoSet:when:place'));
    await js(`(function(){var e=$('#a_place');e.value='公司';e.dispatchEvent(new Event('input',{bubbles:true}))})()`); await tap(doing('autoHere')); check(await till(`/误差约 12 米/.test($('#sheet').textContent)`) && await js(`$('#a_place').value`) === '公司', '用车机现在的位置'); await shot('auto-place');
    await tap(doing('autoSave')); check(await till(`__mock.auto.list[0].place==='公司'&&!sheetPaint`), '改好了');
    await tap(doing('autoOn:' + (await list())[0].id + ':0')); await sleep(200); check(!(await list())[0].on, '关掉一条');
    check(await js('goBack()') && await js('page') === 'scene', '返回键回到场景');
    await see('?auto=1&gps=ask'); await tap(doing('page:auto')); await sleep(300); await tap(doing('autoOn:a3:1')); await sleep(200); await shot('auto-list');
    check(/请在车机「场景 → 自动播放」里允许定位/.test(await body()) && !await js(`!!document.querySelector('[data-do="autoOp:grant"]')`), '权限要去车机上给');
    await see('?oldcar=1.9.0'); check(!await js(`!!document.querySelector('[data-do="page:auto"]')`), '旧车机端没有这一页');
  },
  /* 背景：手机的、替车机挑的 */
  /* 每个场景都能识别；手机上填了 AI 就由手机去问；记忆库；旧的车机端 */
  async learn() {
    await js('__mock.api.settings({debug:true})');
    const S1 = () => text('#sheet'), body = () => text('.scroll'), note = () => text('#toast');
    await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(300);
    const names = await js(`C.list.map(function(x){Do.scene(x.key);var b=document.querySelector('[data-do^="learn:"]');return x.name+'='+(b?b.textContent:'')})`);
    check(names.length === 16 && names.every(x => /^(没关好=主驾车门关着|(倒车|起步|停车|空挡)=)$/.test(x) || /^(?!倒车|起步|停车|空挡).*=(重新)?识别\S+信号$/.test(x)), '挡位读得到就不用识别，别的场景都能在手机上识别', names.join(' '));
    await js(`Do.scene('lock')`); await sleep(100); await tap(doing('learn:lock')); check(/已经能读到，不用识别/.test(await S1()) && await text('#sheet .foot .hi') === '不识别', '本来就读得到的，先劝一句'); await shot('learn-own'); await js('goBack()');
    await js(`Do.scene('low')`); await tap(doing('learn:low')); await tap(doing('learnOp:start')); check(/1 到 100/.test(await note()), '电量要先填仪表上的数');
    await js(`$('#lowNow').value='76';__me()`); await sleep(200); check(await js(`$('#lowNow').value`) === '76', '界面自己刷新，填到一半的不丢'); await shot('learn-low');
    await tap(doing('learnOp:start')); check(await till(`/有几个读数都符合/.test($('#sheet').textContent)`), '有几个一样的，不替他选'); await tap(doing('learnOp:again')); await js(`$('#lowNow').value='70'`); await tap(doing('learnOp:start'));
    check(await till(`/识别成功，已启用/.test($('#sheet').textContent)`), '电量变了再找一次，就分清了'); await js('goBack()');

    await open('?ai=1'); await js('__mock.api.settings({debug:true});__mock.d.nolearn=true'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(300); await tap(doing('scene:charge')); await sleep(200); await tap(doing('learn:charge')); await tap(doing('learnOp:start'));
    check(await till(`/比较接近，选一个/.test($('#sheet').textContent)&&!!$('[data-do="learnOp:ai"]')`), '手机上填了 AI，车机上没填也能让它挑'); await shot('learn-maybe');
    await tap(doing('learnOp:ai')); check(await till(`/AI 正在分析/.test($('#sheet').textContent)`), '手机自己去问'); await shot('learn-ai-run');
    check(await till(`/识别成功，已启用/.test($('#sheet').textContent)`) && await js(`__mock.d.once.length===2&&/pick/.test(__mock.d.answer)`) && /AI：/.test(await S1()), '车机没连外网也行：回答交给车机核对、用上'); await shot('learn-ai-done'); await js('goBack()');
    await js(`__mock.d.aiBad='密钥不对'`); await tap(doing('learn:charge')); await tap(doing('learnOp:again')); await till(`/比较接近，选一个/.test($('#sheet').textContent)`); await tap(doing('learnOp:ai'));
    check(await till(`/密钥不对/.test($('#toast').textContent)`) && await till(`!!$('[data-do="learnOp:ai"]')`), '没问成说原因，能再点'); await js(`goBack();__mock.d.aiBad='';__mock.d.nolearn=0`);

    await js(`Do.page('sig')`); await sleep(300); check(/信号记忆库/.test(await body()) && /让 AI 根据/.test(await body()), '车辆信号里有记忆库，填了 AI 能直接问');
    await tap(doing('page:book')); await sleep(300); await shot('book');
    const row = n => js(`(function(){var r=[].filter.call(document.querySelectorAll('.row.long'),function(e){return e.textContent.indexOf('${n}')>=0})[0];return r?r.textContent:''})()`);
    const op = async (n, w) => { await tap(doing(await js(`[].filter.call(document.querySelectorAll('.row.long'),function(e){return e.textContent.indexOf('${n}')>=0})[0].querySelector('[data-do^="bookOp:${w}"]').getAttribute('data-do')`))); await sleep(200); };
    check(/正在使用，软件自带，坦克 400/.test(await row('BCM_DoorLockSts')) && /已标为不对/.test(await row('LockCar')), '记忆库：从哪来、用没用、对不对');
    await op('BCM_DoorLockSts', 'bad'); check(/已标为不对/.test(await row('BCM_DoorLockSts')) && await js('!__mock.book.use.lock'), '在手机上标成不对，车机就不用了');
    await op('TCM_GearLvrPos', 'use'); check(/正在使用/.test(await row('TCM_GearLvrPos')), '以前认准的，点一下就用上');
    check(await js('goBack()') && await js('page') === 'sig' && await js('goBack()') && await js('page') === 'scene', '返回键一层一层回');

    await open('?oldcar=1.7.0&ai=1'); await js('__mock.api.settings({debug:true});__mock.d.nolearn=true'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(300);
    check(await js(`C.list.filter(function(x){Do.scene(x.key);return document.querySelector('[data-do^="learn:"]')}).length`) === 7, '车机端是 1.7：还是原来那三种能识别');
    await js(`Do.learn('belt')`); await tap(doing('learnOp:start')); await till(`/比较接近，选一个/.test($('#sheet').textContent)`); check(!/AI/.test(await S1()), '旧车机端不会让 AI 挑，就不提'); await js('goBack()');
    await js(`Do.page('sig')`); await sleep(300); check(/最近识别到的/.test(await body()) && !/记忆库/.test(await body()), '旧车机端没有记忆库');
  },
  async mind() {
    const S1 = () => text('#sheet'), body = () => text('.scroll'), note = () => text('#toast');
    await tap('[data-tab=setup]'); await sleep(200); check(/AI 助手/.test(await body()) && /未设置/.test(await body()), '设置里有 AI 助手'); await tap(doing('page:mind')); await sleep(300); await shot('mind-empty');
    check(!await js(`!!$('#askText')`) && /填写 AI 服务后/.test(await body()), '没填过：说清楚是干什么的'); await tap(doing('mindSet')); await sleep(200); await shot('mind-set');
    await tap(doing('mindKey')); check(await js('__phone.web') === 'https://cloud.siliconflow.cn/account/ak', '去申请密钥，直接打开网页');
    await tap(doing('mindPick:7')); check(await js(`!!$('#m_url')`), '别的服务自己填地址'); await shot('mind-set-own'); await tap(doing('mindPick:0')); await js(`$('#m_key').value='bad-1'`); await tap(doing('mindLink'));
    check(await till(`/密钥不对/.test($('#sheet').textContent)`) && await js(`$('#m_key').value`) === 'bad-1', '连不上说原因，填过的字还在'); await js(`$('#m_key').value='sk-demo-7Qm2';__me()`); await sleep(100); await tap(doing('mindLink'));
    check(await till(`/已连接，模型 deepseek-ai/.test($('#sheet').textContent)`) && await js(`/尾号 7Qm2/.test($('#m_key').placeholder)`), '连上了，密钥只留末尾四位'); await shot('mind-set-ok'); await tap('#sheet .foot .hi'); await sleep(200); await shot('mind-ready');
    await js(`$('#askText').value='锁车没声';__me()`); await sleep(1200); check(await js(`$('#askText').value`) === '锁车没声', '打到一半，界面自己刷新也不丢'); await js(`$('#askText').focus()`); await send('Input.dispatchKeyEvent', {type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13});
    check(await till(`MD.busy==='ask'&&!!$('[data-do=mindStop]')`) && await js(`$('#askText').value`) === '', '回车就问，问完框里清空'); await shot('mind-think');
    check(await till("!MD.busy") && !await js("!!document.querySelector('.chat .ops .btn')") && !/^(learn|trial) /m.test(await js('__mock.d.acts')), '普通模式不告诉 AI 如何采集，也不显示历史回答里的采集按钮');
    await js("__mock.api.settings({debug:true});__me();");
    await till("S && S.debug");
    await js("mindShow()");
    check(await js(`[].map.call(document.querySelectorAll('.chat .ops .btn'),function(b){return b.textContent}).join()`) === '识别锁车信号,开始试车' && !/操作/.test(await text('.chat')), '说完了，能帮着做的变成按钮'); await shot('mind-talk');
    check(/^page link（连接）/.test(await js('__mock.d.acts')) && !/^(test|wake) /m.test(await js('__mock.d.acts')), '只告诉它手机上真的有的操作');
    await tap(doing('mindDo:learn lock')); check(await till(`/识别锁车信号/.test($('#sheet').textContent)`), '点了就打开识别'); await tap(doing('learnOp:start')); check(await till(`/识别成功/.test($('#sheet').textContent)`), '在 AI 那一页打开的，进度也跟着走'); await js('goBack()');
    await js(`$('#askText').value='声音不够大'`); await tap(doing('mindSend')); check(await till(`MD.turns.length===4&&!MD.busy`), '也能点「问」'); await tap(doing('mindDo:way send')); await sleep(200); check(/已执行：换成「松手播出」/.test(await note()), '点了才改，改完说一声');
    await tap(doing('mindDo:talk 8')); await sleep(100); check(await js('__mock.d.vol.talk') === 8 && /已执行：喊话音量调到 8/.test(await note()), '音量也能直接调');
    await js(`__phone.d.phase='none';__me()`); await sleep(200); check(await js('page') === 'mind', '没连车机也能用'); await tap(doing('mindDo:talk 8')); check(/请先连接车机/.test(await note()), '要连着才做得了的，说一声'); await js(`__phone.d.phase='on';__me()`); await sleep(300);
    await tap(doing('mindClear')); await sleep(200); await tap(doing('mindLook')); check(await till(`/现在的情况/.test($('#sheet').textContent)`) && /不含录音、位置、文件名/.test(await S1()), '看得到会发出去什么'); await shot('mind-look'); await js('goBack()');
    check(/传到车机/.test(await body())); await tap(doing('mindGive')); check(await till(`/已和车机同步/.test($('.scroll').textContent)`) && await js('__mock.mind.m.on') && await js('S.ai||refresh().then(function(){return S.ai})'), '点一下送给车机，那边不用再填'); await shot('mind-shared');
    await tap(doing('mindSet')); await tap(doing('mindPick:1')); await tap(doing('mindPick:0')); await tap(doing('mindOff')); check(await js('MD.on') && /确定删除/.test(await S1()), '删掉要点两次'); await tap(doing('mindOff')); await sleep(200); check(!await js('MD.on') && /填写 AI 服务后/.test(await body()), '删掉设置');
    await open('?carai=1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:mind')); await sleep(300); check(/车机已填写/.test(await body()), '车机上填过，告诉他怎么拿过来'); await shot('mind-car');
    await open('?ai=1&oldcar=1.7.0'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:mind')); await sleep(300); check(/车机端需要 1.8 以上版本/.test(await body()), '车机端太旧，说清楚');
  },
  /* 长按排一排：首页的常用句、场景能挑的声音。和车机端用的是同一份 jig.js */
  async jig() {
    const on = () => js(`document.body.dataset.jigging||''`), cell = ref => `.cell[data-ref="${ref}"]`, order = box => js(`jigRefs(document.querySelector('${box}'))`), seen = sel => js(`(function(){var e=document.querySelector(${JSON.stringify(sel)});return !!e&&e.offsetWidth>0})()`);
    /* 按到它真的晃起来为止。数着毫秒松手的话，机器一慢就松早了 */
    const hold = async sel => { const p = await at(sel); await touch('touchStart', p[0], p[1]); await till('!!JIG.drag'); await sleep(60); return p; };
    const slide = async (a, b) => { for (let i = 1; i <= 10; i++) { await touch('touchMove', a[0] + (b[0] - a[0]) * i / 10, a[1] + (b[1] - a[1]) * i / 10); await sleep(25); } await sleep(120); await drawn(); };
    const drop = async () => { await touch('touchEnd'); await till('!JIG.drag'); await sleep(200); };
    const all = 'say:thanks,say:sorry,say:after_you,say:excuse,say:beam,say:light,say:move,say:reverse', quick = () => js('__mock.d.quick'), DONE = doing('jigEnd');
    check(!await seen('.quick .add') && await js(`document.querySelector('.quick').scrollWidth>innerWidth`), '平时是一排，能横着滑');
    let a = await hold(cell('say:sorry'));
    check(await on() === 'home' && await seen('.ex.del') && await seen('.ex.swp') && await js('__phone.buzzed>0'), '首页的常用句长按：摊开、晃起来、震一下');
    check(await js(`[].every.call(document.querySelectorAll('.quick .cell'),function(c){var r=c.getBoundingClientRect();return r.left>=0&&r.right<=innerWidth})`) && await js(`document.querySelector('.home').getBoundingClientRect().bottom<=document.querySelector('#tabs').getBoundingClientRect().top+1`), '八个都看得见，不用滑'); await shot('jig-home');
    const [ux, uy] = await js(`(function(){var r=document.querySelector('.cell.up').getBoundingClientRect();return [r.left,r.top,r.right,r.bottom]})()`).then(r => [a[0] > r[0] && a[0] < r[2], a[1] > r[1] && a[1] < r[3]]);
    check(ux && uy, '摊开以后，按着的那个还在手指底下');
    await js(`document.querySelectorAll('.quick .swp')[5].click();document.querySelectorAll('.quick .del')[3].click()`); check(!await js('sheetPaint') && await quick() === all, '松手时补的那一下点击，落在别人的按钮上也不算');
    await drop(); check(!await js('__mock.d.now') && !await js('sheetPaint') && await on() === 'home' && await quick() === all, '松手还在排，不会顺带播出去；手指没动过，顺序就不变');
    await tap(cell('say:excuse') + ' .chip'); check(!await js('__mock.d.now') && await on() === 'home', '排的时候点方块，不播');
    a = await hold(cell('say:thanks')); await slide(a, await at(cell('say:light'))); await shot('jig-drag'); await drop();
    check(await quick() === 'say:sorry,say:after_you,say:excuse,say:beam,say:light,say:thanks,say:move,say:reverse', '拖动换位置，记在车机上');
    await tap(cell('say:beam') + ' .del'); check(!/beam/.test(await quick()) && await js(`document.querySelectorAll('.quick .cell').length`) === 7, '右上角拿掉一个');
    await tap(cell('say:sorry') + ' .swp'); await till(`document.querySelectorAll('[data-do^="jigTake:chime:"]').length>20`); await shot('jig-pick');
    const chime = await js(`document.querySelector('[data-do^="jigTake:chime:"]').dataset.do.slice(8)`); await tap(doing('jigTake:' + chime));
    check((await quick()).split(',')[0] === chime && await on() === 'home', '左上角换成一个提示音，还在原来的位置');
    await tap('.quick .add'); await tap(doing('jigTake:say:beam')); check((await quick()).split(',')[7] === 'say:beam', '空出来的地方再加一个');
    const [x, y] = await at('#stage'); await touch('touchStart', x, y); await sleep(300); const quiet = !await js('__phone.sent.length'); await touch('touchEnd'); await sleep(200);
    check(await on() === '' && quiet && await st() === 'idle', '点上面空白处：排完了，不会当成喊话');
    await tap(QUICK, 0); await sleep(300); check(await js('__mock.d.now.id') === chime, '平时点一下就播');
    /* 声音放完，界面要重画。正赶上手指按着的那半秒，不能把手指底下那块换掉 */
    const ring = `!!document.querySelector('.quick .play')`, ends = '__mock.d.now=null;pull()';
    await till(ring); a = await at(cell('say:move')); await touch('touchStart', a[0], a[1]); await sleep(150); await js(ends); check(await till('!!JIG.drag'), '按着的时候声音正好放完，长按照样认'); await drop(); check(!await js(ring) && await on() === 'home', '放下手，放完的样子也补上了'); await tap(DONE);
    await tap(QUICK, 0); await till(ring); a = await at(QUICK, 1); await touch('touchStart', a[0], a[1]); await touch('touchMove', a[0] - 60, a[1]); await js(ends); await touch('touchEnd'); await sleep(600); check(!await js(ring) && await on() === '', '滑动的时候放完也一样');
    await hold(cell('say:move')); await drop(); await tap(DONE); check(await on() === '' && await seen('.home .seg'), '点「完成」');
    await hold(cell('say:move')); await drop(); check(await js('goBack()') === true && await on() === '', '按返回也是排完了');
    /* 场景 */
    await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(300); await tap(doing('scene:door')); await sleep(400);
    const CH = '.pick[data-set=chime]', was = await order(CH), deck = () => js('__mock.scene.deck'), sound = () => js(`__mock.scene.list.filter(function(x){return x.key==='door'})[0].sound`);
    await hold(cell(was[1])); check(await on() === 'scene' && await seen('.askbar .tip') && await sound() === 'say:step', '场景里的声音长按也晃起来，不会顺带选上'); await shot('jig-scene'); await drop();
    a = await hold(cell(was[0])); await slide(a, await at(cell(was[2]))); await drop(); check((await deck()).chime.slice(0, 3).join() === [was[1], was[2], was[0]].join(), '拖动换位置');
    await tap(cell(was[1]) + ' .del'); check((await deck()).gone.join() === was[1] && (await order(CH)).indexOf(was[1]) < 0, '拿掉一个');
    await js(`document.querySelector('${cell('say:step')}').scrollIntoView({block:'center'})`); await sleep(100); await tap(cell('say:step') + ' .del'); await sleep(300); check(await sound() === 'default' && /已换回默认提示音/.test(await text('#toast')), '拿掉的正用着：换回默认提示音，说一声');
    await tap(doing('jigBack')); check(Object.keys(await deck()).length === 0 && (await order(CH)).join() === was.join(), '还原');
    await tap(DONE); check(await on() === '' && !await seen('.askbar .tip'), '排完了，底下那条收起来');
    await hold(cell(was[1])); await drop(); await tap('.head .back'); check(await on() === '' && await js('page') === 'scene', '回上一页也算排完了');
    await open('?oldcar=1.8.1'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:scene')); await sleep(300); await tap(doing('scene:lock')); await sleep(300);
    check(!await js(`!!document.querySelector('.cell')`) && await js(`document.querySelectorAll('.pick button').length`) > 40, '车机端还是旧的：声音照样能挑，只是不能排');
  },
  async back() {
    const b = k => js('ED.b.' + k), pic = () => js(`document.body.classList.contains('pic')`), top = () => js('__phone.d.bar.top'), ratio = () => js(`(function(){var r=document.querySelector('#sheet .crop').getBoundingClientRect();return r.width/r.height})()`);
    const next = (name, type) => js(`__pickNext=[{id:1,name:'${name}',size:3e6,type:'${type}'}]`);
    await open();                                      // 别的组都是素底的：铺着背景，每一帧都要多算一整张图，几份一起跑就挤了
    await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:bg')); await sleep(200); await shot('bg-own');
    const ACTS = i => js(`[].map.call(document.querySelectorAll('.paper')[${i}].querySelectorAll('.btn'),function(e){return e.textContent}).join()`);
    check(await pic() && await js(`document.querySelectorAll('.paper').length`) === 2 && await ACTS(0) === '选图片或视频,不用背景' && await ACTS(1) === '选图片或视频,不用背景' && /自带的/.test(await text('.paper')), '装上就有一张自带的，手机、车机都有');
    await next('露营日落.jpg', 'image/jpeg'); await tap(doing('bgPick:me')); await sleep(500); await shot('bg-edit');
    check(await js('__phone.asked') === 'image/*,video/*' && Math.abs(await ratio() - 1080 / 2340) < 0.01 && await js(`!!document.querySelector('.paper')&&/自带的/.test(document.querySelector('.paper').textContent)`), '图片、视频都能选，取景框和手机屏幕一个比例，还没点「用这个」就不动现在的');
    const [x, y] = await at('#sheet .crop'); await js(`addEventListener('pointerdown',function(e){window.__at=Math.round(e.clientX)+','+Math.round(e.clientY)},true)`);
    const moved = async (code, what) => { const ok = await till(code); check(ok, what + (ok ? '' : `：按的是 ${Math.round(x)},${Math.round(y)}，落在 ${await js('__at')}，结果 ${await b('cx')} / ${await b('z')}`)); };
    await touch('touchStart', x, y); for (let i = 1; i <= 5; i++) await touch('touchMove', x - i * 8, y); await touch('touchEnd'); await moved('ED.b.cx>0.55', '拖动换位置');
    await two('touchStart', [[x - 20, y], [x + 20, y]]); for (let i = 1; i <= 5; i++) await two('touchMove', [[x - 20 - i * 4, y], [x + 20 + i * 4, y]]); await two('touchEnd', []); await moved('Math.abs(ED.b.z-2)<0.15', '两根手指张开放大');
    await tap(doing('bgFit:0')); await tap(doing('bgFill:color')); await tap(doing('bgInk:#1E3A5F')); await shot('bg-color'); check(await js(`getComputedStyle(document.querySelector('#sheet .crop').children[1]).backgroundColor`) === 'rgb(30, 58, 95)', '完整显示，四边填颜色');
    check(await js(`(function(){var m=document.querySelector('#sheet .body');return m.scrollHeight<=m.clientHeight+1})()`), '取景这一页不用滑');
    await tap(doing('bgFill:soft')); await tap('[data-lvl=bg_show]'); check(await b('show') === 5, '背景亮度'); await tap(doing('bgFit:1'));
    await tap(doing('bgUse')); await sleep(300); check(await pic() && await js('Q.bg.on') && (await top()) === '#94101214', '点「用这个」才换上，状态栏也透出来'); await shot('bg-used');
    await sleep(2300); await tap('[data-tab=talk]'); await sleep(200); await shot('bg-talk'); check(await top() === '#00000000', '首页让背景整个露出来');
    await tap(doing('takes')); await sleep(200); check(await top() === '#99000000' && (await js('__phone.d.bar.bottom')).toUpperCase() === '#1A1D21', '弹层打开时状态栏一起变暗，弹层不透'); await js('closeSheet()');
    const k = await key(); await touch('touchStart', k[0], k[1]); await sleep(1500); check((await top()).toUpperCase() === '#FF6A13', '车外响时照样整块变橙'); await shot('bg-air'); await touch('touchEnd'); await sleep(300);
    await tap('[data-tab=sound]'); await sleep(200); await shot('bg-sound');
    await tap('[data-tab=setup]'); await tap(doing('page:bg')); await sleep(200); await tap(doing('bgAgain')); await sleep(200); check(/取消/.test(await text('#sheet .foot')), '回来还能调'); await tap(doing('close'));
    /* 车机的 */
    await next('竖着拍的.jpg', 'image/jpeg'); await tap(doing('bgPick:car')); await sleep(500); await shot('bg-car'); check(Math.abs(await ratio() - 2736 / 1080) < 0.01, '给车机挑的，按车机屏幕的比例取景');
    await tap(doing('bgFit:0')); await tap(doing('bgUse')); await sleep(300); await shot('bg-car-send'); check(/正在传/.test(await text('.job')) && await js('__phone.gave.z') < 0.4, '取好景传过去，看得到进度'); await sleep(1700);
    check(await js('__mock.back().name') === '竖着拍的.jpg' && /车机背景已更换/.test(await text('.job')) && /竖着拍的/.test(await js(`document.querySelectorAll('.paper')[1].textContent`)), '传完车机就换上'); await shot('bg-car-done');
    check(await ACTS(0) === '更换,调整,用自带的,不用背景' && await ACTS(1) === '更换,用自带的,不用背景', '用着自己的，能换回自带的');
    await tap(doing('bgOff:car')); await sleep(200); check(!await js('__mock.back().on') && await pic(), '车机的不用了，手机的不受影响'); await tap(doing('bgOff:me')); await sleep(200); check(!await pic(), '手机的也不用了，就是素的');
    await tap(doing('bgOwn:car')); await sleep(200); check(await js('__mock.back().own') && !await pic(), '车机的换回自带的'); await tap(doing('bgOwn:me')); await sleep(200); check(await pic() && /自带的/.test(await text('.paper')), '手机的也换回自带的');
    await next('说明书.pdf', 'application/pdf'); await tap(doing('bgPick:me')); await sleep(400); check(!await js('sheetPaint') && /请选图片或视频/.test(await text('#toast')), '挑错了文件，说清楚');
    /* 从相册分享过来的 */
    await js(`forBack='me';__picked([{id:5,name:'沙漠.mp4',size:9e6,type:'video/mp4'}],true)`); await sleep(200); await shot('sheet-share'); check(await js(`[].map.call(document.querySelectorAll('#sheet .stack button'),function(e){return e.textContent}).join()`) === '歌曲，可以跟唱,取出声音，存为音效,存到车机的 Download,用作车机背景,用作手机端背景', '分享来的视频，可以直接当背景；刚才点了选图片又取消，不影响'); await js('closeSheet()');
    await next('露营日落.jpg', 'image/jpeg'); await js(`__phone.d.phase='none';__me()`); await sleep(300); await js(`__picked([{id:6,name:'露营日落.jpg',size:9e6,type:'image/jpeg'}],true)`); await sleep(200); check(await js(`[].map.call(document.querySelectorAll('#sheet .stack button'),function(e){return e.textContent}).join()`) === '用作手机端背景', '没连车机，也能当手机端的背景');
    await tap('#sheet .stack .btn'); await sleep(400); check(await js(`!!document.querySelector('#sheet .crop')`), '接着就取景');
    await open('?oldcar=1.6.0'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:bg')); await sleep(200); check(/车机端更新到 1.7 后/.test(await text('.scroll')) && !await js(`document.querySelector('[data-do="bgPick:car"]')`), '车机端还是旧的，说清楚要先更新');
    await open('?bg=1&theme=light'); await shot('bg-light');
  },
  /* 使用声明：每一版第一次打开都弹，排在引导和更新的前面，看过就不再出来 */
  async notice() {
    const base = '?bg=0', kind = () => js('sheetKind'), body = () => text('#sheet .body');
    check(await kind() === '', '这一版看过的不再出来');
    await go('http://127.0.0.1:' + HTTP + '/' + base + '&notice=1&guide=1&new=1', '#sheet .nt'); await sleep(500); await shot('notice');
    const s = await body();
    check(/免费分享的开源软件，严禁一切商业盈利行为。如有任何收费均为侵权行为/.test(s) && await js(`[AUTHOR.web,AUTHOR.mail].concat(PEOPLE,WORKS.map(function(x){return x[0]+x[1]})).every(function(x){return document.querySelector('#sheet .body').textContent.indexOf(x)>=0})`), '写着免费、不许收费，有作者的主页和邮箱、参考的项目、贡献者');
    check(/欢迎不同车型的车友测试，在「设置 → 上报问题」提交报告/.test(s), '请其他车型的车友测试、提交报告');
    check(await js(`(function(){var b=document.querySelector('#sheet .nt+.foot .btn').getBoundingClientRect(),m=document.querySelector('#sheet [data-do=mail] .d');return b.bottom<=innerHeight&&b.top>innerHeight/2&&m.scrollWidth<=m.clientWidth+1})()`), '不用滑就点得到「知道了」，邮箱没切掉');
    check(!await js('GD.on'), '引导先等着');
    await js(`noticeSheet();document.querySelector('#sheet .nt+.foot .btn').click()`); await sleep(100);
    check(await kind() === 'notice' && !await js('__phone.d.noticed'), '刚弹出来那一下点不动，免得没看就关了');
    await sleep(700); await tap('#sheet [data-do^="web:"]'); check(await js('__phone.web') === 'https://github.com/shimmerjordan', '点主页直接打开');
    await js(`window.__copy='';document.addEventListener('copy',function(){__copy=document.activeElement.value})`); await tap(doing('mail'));
    check(await till(`__copy===AUTHOR.mail&&/shimmerjordan@|已复制/.test(document.querySelector('#toast').textContent)`), '点邮箱就复制');
    await tap('#sheet .nt+.foot .btn');
    check(await till('__phone.d.noticed&&GD.on'), '点了知道了：记下来，接着是引导');
    await tap(doing('guide:end'));
    check(await till(`sheetKind==='up'`), '最后才问更新');
    /* 作者写给大家的话：换到 2.0 以后弹一次 */
    const home = 'http://127.0.0.1:' + HTTP + '/' + base;
    await go(home + '&notice=1&letter=1&guide=1&new=1', '#sheet .nt'); await sleep(800); await tap('#sheet .nt+.foot .btn');
    check(await till(`sheetKind==='letter'&&__phone.d.noticed`) && !await js('GD.on'), '看完使用声明，接着是作者写给大家的话');
    await sleep(300); await shot('letter');
    check(await js(`LETTER.text.every(function(t){return document.querySelector('#sheet .lt').textContent.indexOf(t.replace(/^\\d+\\. /,''))>=0})`), '全文都在');
    check(await js(`(function(){var b=document.querySelector('#sheet .foot .btn').getBoundingClientRect(),t=document.querySelector('#sheet .lt'),s=document.querySelector('#sheet').getBoundingClientRect();return b.bottom<=innerHeight&&b.top>innerHeight/2&&t.scrollWidth<=t.clientWidth+1&&s.top>=0})()`), '不用滑就点得到「知道了」，长网址会换行');
    await js(`letterSheet();document.querySelector('#sheet .foot .btn').click()`); await sleep(100);
    check(await kind() === 'letter' && !await js('__phone.d.lettered'), '刚弹出来那一下点不动');
    await sleep(700); for (let i = 0; i < 2; i++) { await js(`document.querySelectorAll('#sheet [data-do^="web:"]')[${i}].scrollIntoView({block:'nearest'})`); await sleep(100); await js(`document.querySelectorAll('#sheet [data-do^="web:"]')[${i}].click()`); check(await js('__phone.web') === 'https://' + await js(`LETTER.links[${i}][2]`), '点网址直接打开 ' + await js('__phone.web')); }
    await tap('#sheet .foot .btn'); check(await till(`__phone.d.lettered===LETTER.id&&GD.on`), '点了知道了：记下来，接着是引导');
    await tap(doing('guide:end')); check(await till(`sheetKind==='up'`), '最后才问更新');
    await go(home + '&letter=1&theme=light', '#sheet .lt'); await sleep(500); await js(`document.querySelector('#sheet .body').scrollTop=99999`); await sleep(150); await shot('letter-light');
    check(await js(`document.querySelector('#sheet').textContent.indexOf('内测')<0`), '正式版里不提内测');
    await js('goBack();paint()'); check(await till('__phone.d.lettered===LETTER.id') && await kind() === '', '按返回键关掉也算看过，这时正好来刷新也不会又弹出来');
    await go(home + '&letter=1&beta=1', '#sheet .lt'); await sleep(500); check(await js(`document.querySelector('#sheet .lt').firstChild.textContent===LETTER.beta&&document.querySelector('#sheet .body').scrollTop===0`), '内测版最上面写明是内测版本'); await shot('letter-beta'); await js('goBack()');
    await js(`go('setup');Do.page('about');1`); await sleep(200); await tap(doing('letter')); check(await kind() === 'letter', '「致谢」里随时能再看');
    /* 更新说明很长时 */
    await go(home + '&new=1&next=2.0.0&mail=1', '#sheet .notes'); await sleep(500); await shot('up-long');
    const fits = () => js(`(function(){var n=document.querySelector('.notes'),s=document.querySelector('#sheet').getBoundingClientRect(),b=document.querySelector('#sheet .body'),f=document.querySelector('#sheet .foot .btn').getBoundingClientRect();return n.scrollHeight>n.clientHeight&&n.scrollWidth<=n.clientWidth+1&&b.scrollHeight<=b.clientHeight+1&&s.top>=0&&f.bottom<=innerHeight?'':[n.scrollHeight,n.clientHeight,n.scrollWidth,n.clientWidth,b.scrollHeight,b.clientHeight,s.top,f.bottom].join(' ')})()`);
    let r = await fits(); check(!r, '更新说明很长：只有它自己能滑，按钮一直看得到，网址不会切掉 ' + r);
    /* 矮的手机，还有多出“带全部音色”那一行和按钮的时候 */
    for (const [w, h, full] of [[411, 598, 0], [360, 568, 0], [390, 780, 1], [360, 568, 1]]) {
      await turn(w, h); await js(`__phone.d.up.car.full=${full ? 52e6 : 0};__me()`); const keys = await till(`document.querySelectorAll('#sheet [data-do^=upGo]').length===${1 + full}`); await sleep(200); r = await fits();
      check(keys && !r, w + '×' + h + (full ? '，能带全部音色' : '') + '：按钮也一直看得到 ' + r); await shot('up-long-' + w + 'x' + h + (full ? '-full' : ''));
    }
    await turn(W, HH);
    await go(home + '&new=1&next=2.0.0&mail=1&beta=1', '#sheet .notes'); await sleep(500); check(await js(`document.querySelector('.notes .b').textContent===LETTER.beta`), '要更新到内测版的，说明第一句写明'); await shot('up-beta');
    await go('http://127.0.0.1:' + HTTP + '/' + base + '&notice=1&theme=light', '#sheet .nt'); await sleep(500); await shot('notice-light');
    await js(`document.querySelector('#sheet .body').scrollTop=9999`); await sleep(100); await shot('notice-end');
    await js('goBack();paint()'); check(await till('__phone.d.noticed') && await kind() === '', '按返回键关掉也算看过，这时正好来刷新也不会又弹出来');
    await js('__me()'); await sleep(300); check(await kind() === '', '关掉以后不再出来');
  },
  /* 第一次打开的引导：每一步都放得下，能进能退，在里面就能连上车机 */
  async guide() {
    const step = () => js('GD.on?GD.at+1:0'), next = doing('guide:1'), G = () => text('#guide');
    /** 这一步的字和图有没有出界、压住下面的按钮；放不下的那几步要能滑 */
    const fits = () => js(`(function(){var f=document.querySelector('.gf').getBoundingClientRect(),d=document.querySelector('.gd'),r=d.getBoundingClientRect(),o=[];
      if(f.bottom>innerHeight+1||r.bottom>f.top+1)o.push('压住了');if(d.scrollHeight>d.clientHeight+1&&!/auto|scroll/.test(getComputedStyle(d).overflowY))o.push('滑不动');
      document.querySelectorAll('#guide *').forEach(function(e){var b=e.getBoundingClientRect();if(b.width&&(b.right>innerWidth+1||b.left<-1))o.push('出屏 '+e.textContent.slice(0,10))});
      return o.join()+(d.scrollHeight>d.clientHeight+1?'':'')})()`);
    check(await step() === 0, '看过的不再出来');
    await go('http://127.0.0.1:' + HTTP + '/?guide=1&new=1&phase=find&first=1', '#guide.show'); await sleep(900);
    check(await step() === 1 && /car-megaphone-car[^]*car-megaphone-phone/.test(await G()) && !await js('sheetPaint'), '第一次打开先讲两个 app 各装哪里，「有新版」等看完再问');
    const bad = [], bar = () => js('[__phone.d.bar.top,__phone.d.bar.bottom,__phone.d.bar.dark].join()');
    check(await bar() === '#101214,#101214,true', '上下两条系统栏和引导一个颜色 ' + await bar());
    for (let i = 1; i <= 6; i++) {
      await sleep(200); const f = await fits(); if (f || await step() !== i) bad.push(i + ' ' + f); await shot('guide-' + i);
      if (i === 2) {
        await js(`__phone.d.phase='pick';__phone.d.found=[{name:'坦克 400',host:'192.168.43.1',port:18288,known:false}];__me()`); await sleep(200);
        await tap('#guide [data-do^="join:"]'); await sleep(300); check(/4821/.test(await G()), '在引导里就能连，写着要核对的数字'); await shot('guide-pair');
        check(await till(`/已连上「坦克 400」/.test(document.querySelector('#guide').textContent)`), '车机点了允许，这里跟着变');
      }
      if (i === 5) check(/深度睡眠/.test(await G()) && /原车没有解锁音效/.test(await G()), '讲清楚解锁音什么时候不响');
      if (i < 6) await tap(next);
    }
    check(!bad.length, '六步都放得下 ' + bad.join('，'));
    check(await js('goBack()') === true && await step() === 5, '返回键退一步');
    await tap(next); await tap(doing('guide:end')); await sleep(200); check(await step() === 0 && await js('__phone.d.guided'), '看完记下来');
    check(await till(`/有新版/.test(document.querySelector('#sheet').textContent)&&document.querySelector('#mask').classList.contains('show')`), '看完才问要不要更新');
    await go('http://127.0.0.1:' + HTTP + '/?guide=1&wrong=1&theme=light', '#guide.show'); await sleep(300); await shot('guide-wrong');
    check(/装错了/.test(await text('#guide h1')) && /请换成车机端/.test(await G()), '手机端装到车机上：直接说装错了');
    const light = await bar();
    await tap(doing('guide:end')); await sleep(200); check(await step() === 0 && await js('__phone.d.guided'), '跳过也算看过');
    check(light === '#e9ebee,#e9ebee,false' && await bar() !== light, '浅色的也一样，看完换回来 ' + light + ' → ' + await bar());
    await open(); await js('__phone.did=[]'); await tap('[data-tab=setup]'); await sleep(200); await tap(doing('guideOpen')); check(await step() === 1, '设置里能再看一遍'); await tap(doing('guide:end'));
    check((await js('__phone.did')).join('，') === 'talk tab:setup，setup guideOpen，guide1 guide:end', '点过什么都记进操作记录 ' + (await js('__phone.did')).join('，'));
  },
  /* 车型配置：在手机上看、导入、换、删、导出 */
  async cars() {
    const now = () => js('__mock.api.cars({}).cars.now'), n = () => js('__mock.api.cars({}).cars.list.length'), S1 = () => text('#sheet .body'), page = () => text('.scroll');
    await tap('[data-tab=setup]'); check(await till(`/车型配置坦克 400/.test($('.scroll').textContent)`), '设置里写着现在用哪一份'); await tap(doing('page:cars')); await sleep(300); await shot('cars');
    check(/坦克 400 Hi4-T（2024 款）正在使用。车机型号相符，请核对年款/.test(await page()) && /坦克 300（2025 款，适配中）车外喇叭连不上时，声音先在车里放。暂无预设信号/.test(await page()) && /坦克 500（2023 \/ 2024 款，适配中）车外喇叭连不上时/.test(await page()) && /其他车型车外喇叭连不上时/.test(await page()) && !/原厂/.test(await page()), '车机上有哪几份');
    await js(`__pickNext=[{id:3,name:'坦克300.json',size:2100,type:'application/json'}]`); await tap(doing('carPick')); await sleep(600);
    check(/坦克 300（2023 款）/.test(await S1()) && /老<b>张/.test(await S1()) && !await js(`document.querySelector('#sheet .body p b')`), '导入前先看是什么、谁写的，写了代码也只当字'); await shot('cars-look');
    check(/要在车机上另外填密码/.test(await S1()) && /车门锁、挡位/.test(await S1()), '自带哪些信号、要不要密码');
    await tap(doing('carAdd')); await sleep(400); check(await n() === 5 && await now() === 'tank400-hi4t-2024' && !await js('sheetPaint') && /坦克 300/.test(await page()), '只保存，不换');
    await tap(doing('carShop')); await sleep(500); await shot('cars-shop'); check(/适合这台车/.test(await S1()) && /坦克 300/.test(await S1()), '网上的配置由手机去取');
    await tap('#sheet .row', 1); await sleep(600); check(/会覆盖/.test(await S1()), '已经有的，说明会覆盖'); await tap(doing('close'));
    await tap(doing('carSee:tank300-2023-ab12')); await tap(doing('carDrop:tank300-2023-ab12')); check(await n() === 5 && /确定删除/.test(await S1()), '删除要点两下'); await tap(doing('carDrop:tank300-2023-ab12')); await sleep(400); check(await n() === 4 && !await js('sheetPaint'), '第二下才删');
    await tap(doing('carSee:stock')); check(/暂无预设信号/.test(await S1()) && /这台车适合用「坦克 400 Hi4-T（2024 款）」。换了以后，锁车、解锁、倒车可能不响/.test(await S1()) && /重启/.test(await S1()) && !await js(`!!document.querySelector('[data-do^="carDrop"]')`), '换之前先说清楚，自带的不能删');
    await tap(doing('carUse:stock')); await sleep(400); check(await now() === 'stock' && /车机正在重启/.test(await text('#toast')), '点「使用」就换上');
    await js(`Do.page('cars');pullCars()`); await sleep(300); await tap(doing('carOut')); await shot('cars-out'); check(await js(`document.querySelector('#carName').value`) === '其他车型', '导出时先写上车型');
    await tap(doing('carSave:save')); await sleep(300); check(await js('__phone.cfg.op') === 'save' && /车型配置_其他车型/.test(await js('__phone.cfg.name')) && /已存到/.test(await text('#toast')), '存到手机');
    await tap(doing('carOut')); await tap(doing('carSave:share')); await sleep(300); check(await js('__phone.cfg.op') === 'share' && !await js('sheetPaint'), '也能发给别人');
    /* 车外喇叭还没适配的车 */
    await open('?car=tank300-2025&bg=0'); check(await text('#stage .txt') === '按住说话车外喇叭还没适配，声音先在车里放', '首页写明声音在车里'); await shot('raw');
    await js('__phone.d.defer=true;__mock.d.noext=false;__mock.d.sandbox=true;pull();1'); check(await till(`/松手后播到车里/.test($('#stage .txt').textContent)`), '开着演练模式：不说播到车外'); await js('__mock.d.noext=true;__mock.d.sandbox=false;pull();1');
    await tap('[data-tab=setup]'); await sleep(200); await tap(doing('page:look')); check(await till(`/车外喇叭还没适配/.test($('.scroll').textContent)`) && !/演练模式|放歌/.test(await page()), '用不上的开关不放'); await shot('raw-look');
    await open('?x=1');
    /* 从微信分享过来的：这时手机端刚打开，还没进过设置 */
    await js(`__picked([{id:4,name:'坦克300.json',size:2100,type:'application/octet-stream'}],true)`); await sleep(200); await shot('cars-shared'); check(await js(`[].map.call(document.querySelectorAll('#sheet .stack button'),function(e){return e.textContent}).join()`) === '导入为车型配置,存到车机的 Download', '分享来的 .json，刚打开也能直接导入');
    await tap(doing('carOpen')); await sleep(500); check(/坦克 300（2023 款）/.test(await S1()), '接着就让人看是什么'); await tap(doing('close'));
    await js(`__phone.badFile=true;__pickNext=[{id:5,name:'别的.json',size:20,type:'application/json'}]`); await tap('[data-tab=setup]'); await tap(doing('page:cars')); await tap(doing('carPick')); await sleep(600); check(/不是车型配置/.test(await text('#toast')), '不是配置文件，说一声');
    await open('?oldcar=1.9.0'); await tap('[data-tab=setup]'); await sleep(300); check(!/车型配置/.test(await page()), '车机端还是旧的，不放这一行'); await tap(doing('page:loud')); await tap(doing('car.loud:0')); await sleep(200); check(await js('__mock.d.set.loud') === 0, '旧车机还有响度，照样能改');
  },
  /* 每页量一遍：能点的不小于 43，字不小于 11，不挤、不出屏 */
  /* 数组是分两下的：先做什么、等到什么、再做什么 */
  async size() {
    const seen = {}, more = ['deck', `!Do.deckPage('cluster')`, `!Do.deckPage('hud')`, `!__phone.deck.s.heat.ok=false;__phone.deck.s.heat.msg='空调画面里没找到加热按钮，已经退回原来的画面';__phone.deck.s.outs[0].state='locked';__phone.deck.s.outs[0].lock='上次投上去以后车机重启了';Do.deckPage('');deckPull()`, '!Do.eyeOpen()', `!Do.eyeTap('1')`, `!__phone.eye.why=['上次打开摄像头后，车机自己重启过。点“再试”就行','','','没有这一路摄像头'];Do.eyeTap('1');__phone.eyeSay()`,
      '!Do.eyeClose();go(\'file\')', `!boxGo('disk','')`, `!boxGo('usb-1234-ABCD','')`, `!boxGo('disk','Download').then(function(){Do.boxAll()})`, `!Do.boxNone();Do.boxPick(BX.list[1].n)`, '!Do.boxCopy()', `!Do.boxDrop();Do.boxOpen(BX.list.filter(function(q){return /apk/.test(q.name)})[0].n)`, '!Do.boxNew()', `!Do.boxPick(BX.list[0].n);Do.boxKill()`, `!Do.boxNone();__phone.disk.slow=9000;boxWork('delete',{root:'disk',paths:['Download/露营清单.pdf']})`, `!boxGo('disk','没有的')`, `!__phone.deck.down='座舱连着几次没能启动';Do.boxTry()`];
    for (const [q, list] of [['?news=1', null], ['?news=1&deck=1', more]]) {
    await open(q); await js(`__mock.d.set.debug=true;__mock.d.set.music_on=true;refresh()`); await sleep(500);
    await js(`__pickNext=[{id:1,name:'竖着拍的.jpg',size:3e6,type:'image/jpeg'}]`);
    for (const t of list || ['talk', 'sound', 'kind:sfx', 'kind:song', 'file', 'setup', 'page:loud', "!Do.page('way')", 'page:scene', 'page:sig', '!Do.page(\'auto\')', '!Do.autoNew(3)', '!Do.autoNew(1)', '!Do.autoPick()', '!Do.autoKind(\'sound\')', 'page:ball', 'page:look', '!Do.guard()', `!Do.guardSet('out_sum:0')`, ['Do.morph()', `MP&&sheetKind==='morph'`, 'Do.morphTip()'], [`MP=null;__mock.morph.put({appid:'1234567890',token:'demo-only-k7Qz'});refresh().then(Do.morph)`, `MP&&MP.has&&sheetKind==='morph'`, `Do.morphVoice('female_ganmaodianyin')`], 'page:link', 'page:bg', 'page:up', 'page:faq', 'page:about', 'page:mind', 'page:cars', `!Do.carSee('stock')`, '!Do.carOut()', '!guideOpen()', '!guideGo(1)', '!guideGo(1)', '!guideGo(1)', '!guideGo(1)', '!guideGo(1)', `!guideGo('end');mindPull().then(Do.mindSet)`, `!__phone.mind.on();mindPull();Do.mindQuick('3')`, `!closeSheet();Do.page('book')`, `!Do.scene('low');Do.learn('low')`, '!Do.takes()', `!Do.scene('reverse');Do.learn('reverse')`, [`ED=null;Do.bgPick('me')`, 'ED', `Do.bgFit('0');Do.bgFill('color')`], `!Do.bgPick('car')`, '!goBack();go(\'talk\');__mock.W.state=2;__mock.W.out=true;refresh()', `!__mock.d.now={kind:'scene',id:'x',label:'环球资讯广播',at:Date.now(),dur:9000,loop:true,round:1};refresh()`]) {
      if (Array.isArray(t)) { await js('closeSheet();' + t[0] + ';1'); if (await till('!!(' + t[1] + ')')) await js(t[2] + ';1'); else check(false, '等不到 ' + t[1]); await sleep(500); }
      else if (t[0] === '!') { await js('closeSheet();' + t.slice(1) + ';1'); await sleep(500); }
      else if (t === 'page:sig') { await js(`page='';go('setup');Do.page('sig')`); await sleep(200); }
      else if (t.startsWith('page:')) { await js(`closeSheet();page='';go('setup')`); await sleep(300); await tap(doing(t)); if (!await till(`page===${JSON.stringify(t.slice(5))}`)) check(false, '打不开 ' + t); } else if (t.startsWith('kind:')) await tap(doing(t)); else await tap(`[data-tab=${t}]`);
      await sleep(250);
      const r = await js(`(function(){var u=parseFloat(document.documentElement.style.fontSize)/100,o=[];
        document.querySelectorAll('button,.lvl,.bar,[data-do]').forEach(function(e){var b=e.getBoundingClientRect();if(e.classList.contains('sw')&&b.width&&(Math.abs(b.width/u-52)>1||Math.abs(b.height/u-32)>1))o.push(['开关变形',e.dataset.do,Math.round(b.width/u),Math.round(b.height/u)]);if(/sw|bar/.test(e.className))return;if(b.width&&Math.min(b.width,b.height)/u<43.5)o.push(['小',e.textContent.slice(0,12)||e.className,Math.round(b.width/u),Math.round(b.height/u)])});
        document.querySelectorAll('body *').forEach(function(e){if(!e.childNodes.length||![].some.call(e.childNodes,function(n){return n.nodeType===3&&n.data.trim()}))return;if(!e.getBoundingClientRect().width)return;var f=parseFloat(getComputedStyle(e).fontSize)/u;if(f<10.9)o.push(['字',e.textContent.slice(0,12),f])});
        document.querySelectorAll('.btn span,.seg button,.pick button,h1,.lvl span,.row .t').forEach(function(e){if(e.scrollWidth>e.clientWidth+1&&e.clientWidth)o.push(['溢出',e.textContent.slice(0,14),e.scrollWidth,e.clientWidth])});
        document.querySelectorAll('button,.lvl,[data-do],h1').forEach(function(e){var b=e.getBoundingClientRect(),p=e.parentElement;if(!b.width)return;while(p&&!/auto|scroll/.test(getComputedStyle(p).overflow+getComputedStyle(p).overflowY+getComputedStyle(p).overflowX))p=p.parentElement;if(!p&&(b.bottom>innerHeight+1||b.right>innerWidth+1||b.top<-1||b.left<-1))o.push(['出屏',e.textContent.slice(0,12),Math.round(b.right/u),Math.round(b.bottom/u)])});
        if(document.documentElement.scrollWidth>innerWidth)o.push(['页面横向溢出']);return o})()`);
      if (r.length) seen[t] = r;
    }
    }
    check(!Object.keys(seen).length, '所有按钮够大、文字够大、没有挤出去的字 ' + (Object.keys(seen).length ? JSON.stringify(seen) : ''));
  }
};

(async () => {
  fs.mkdirSync(out, {recursive: true});
  HTTP = await free(); CDP = await free();
  const srv = spawn(process.execPath, [path.join(__dirname, 'preview_server.js'), HTTP], {stdio: 'ignore'});
  const prof = fs.mkdtempSync(path.join(os.tmpdir(), 'ct-chrome-'));
  const cr = spawn(chrome, ['--headless', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--remote-debugging-port=' + CDP, '--user-data-dir=' + prof, '--window-size=' + W + ',' + HH, 'about:blank'], {stdio: 'ignore'});
  const errors = [];
  try {
    let page;
    for (let i = 0; i < 80 && !page; i++) { await sleep(150); try { page = (await (await fetch('http://127.0.0.1:' + CDP + '/json')).json()).find(x => x.type === 'page'); } catch (e) { } }
    ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise(r => { ws.onopen = r; });
    ws.onmessage = m => {
      const d = JSON.parse(m.data);
      if (d.id) { const [ok, no] = wait[d.id]; delete wait[d.id]; d.error ? no(new Error(JSON.stringify(d.error))) : ok(d.result); }
      else if (d.method === 'Runtime.exceptionThrown') errors.push(JSON.stringify(d.params.exceptionDetails).slice(0, 500));
      else if (d.method === 'Runtime.consoleAPICalled') errors.push(d.params.args.map(a => a.value).join(' ').slice(0, 500));
    };
    await send('Runtime.enable'); await send('Page.enable');
    await send('Emulation.setDeviceMetricsOverride', {width: W, height: HH, deviceScaleFactor: 2, mobile: true});
    await send('Emulation.setTouchEmulationEnabled', {enabled: true});
    if (process.env.SLOW) await send('Emulation.setCPUThrottlingRate', {rate: +process.env.SLOW});
    for (const k of only ? only.split(',') : Object.keys(STEPS)) {
      console.log('== ' + k);
      try { await open(process.env.Q || '?bg=0'); await STEPS[k](); const e = await js('window.__err||""'); if (e) check(false, e); } catch (e) { check(false, e.message); }
    }
    check(!errors.length, '页面没有报错 ' + errors.slice(0, 3).join('\n'));
  } finally {
    cr.kill(); srv.kill();
    try { fs.rmSync(prof, {recursive: true, force: true, maxRetries: 10, retryDelay: 100}); } catch (e) { }
  }
  console.log(fails ? fails + ' 项失败' : '全部通过');
  process.exit(fails ? 1 : 0);
})();
