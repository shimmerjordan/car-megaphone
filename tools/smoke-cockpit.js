#!/usr/bin/env node
'use strict';
/*
 * 打开仪表盘以后，在模拟器里走一遍：没打开时一个多的进程都没有；几页都出得来；两块屏投得上；
 * 哪个进程坏了都会自己回来；没事做时自己退，再打开还能用；投着屏也换得了新版；关掉以后一个进程都不剩。
 * 页面是网页，直接接到它的调试口上点。副屏用安卓自带的“模拟辅助显示屏”，要 root，只在空的模拟器里跑。
 * 用法: node --experimental-websocket tools/smoke-cockpit.js <车机.apk> <截图目录> [make-ladder.sh 出的目录]
 * 会把模拟器里装着的鸣野删掉重装。adb 不在 PATH 里就设 ADB，连着好几台设备就设 ANDROID_SERIAL
 */
const {spawnSync} = require('child_process'), crypto = require('crypto'), fs = require('fs'), os = require('os'), path = require('path');
const [CAR, OUT, LADDER] = process.argv.slice(2), ADB = process.env.ADB || 'adb', PKG = 'com.car.talk', HOME = '/data/data/' + PKG;
fs.mkdirSync(OUT, {recursive: true});
fs.writeFileSync(path.join(OUT, 'cockpit-box.jsonl'), '');

const env = Object.assign({}, process.env, {MSYS_NO_PATHCONV: '1'});
const adb = (...a) => { const r = spawnSync(ADB, a, {env, maxBuffer: 1 << 28, timeout: 180000}); return String(r.stdout || '').replace(/\r/g, '') + String(r.stderr || '').replace(/\r/g, ''); };
const sh = c => adb('shell', c).trim(), sleep = ms => new Promise(r => setTimeout(r, ms)), now = () => Date.now();
let bad = 0, step = '开头';
const say = (ok, t, why) => { console.log((ok ? '  通过  ' : '  失败  ') + t + (ok || !why ? '' : '：' + why)); if (!ok) { bad = 1; if (process.env.GITHUB_ACTIONS) console.log('::error::座舱：' + t + (why ? '：' + String(why).slice(0, 300) : '')); } return ok; };
const note = t => console.log('        ' + t);

/** 等到条件成立，返回等了几毫秒；一直没有就是 0 */
async function till(sec, f) {
  const t = now();
  for (;;) {
    let v = false;
    try { v = await f(); } catch (e) { }
    if (v) return Math.max(1, now() - t);
    if (now() - t > sec * 1000) return 0;
    await sleep(500);
  }
}

// ---------------------------------------------------------------- 进程

/** 在跑的几个进程：'' 是鸣野自己，:cockpit 座舱，:cluster 仪表，:hud 抬头显示 */
function all() { const m = {}; for (const l of sh('ps -A -o PID,NAME').split('\n')) { const x = l.trim().split(/\s+/); if (x[1] && x[1].startsWith(PKG) && /^($|:)/.test(x[1].slice(PKG.length))) m[x[1].slice(PKG.length)] = x[0]; } return m; }
const names = m => Object.keys(m).map(k => k || '鸣野').join('、') || '一个都没有';
const code = p => sh(`cat /proc/${p}/maps 2> /dev/null | grep -oE 'run/[0-9]+.apk' | head -1`);
/** 每个进程占多少内存 */
function weigh(what) { const m = all(); note(what + '，占内存：' + Object.keys(m).map(k => (k || '鸣野') + ' ' + Math.round((+(sh('dumpsys meminfo ' + m[k]).match(/TOTAL\s+(\d+)/) || [0, 0])[1]) / 1024) + ' MB').join('，')); }

// ---------------------------------------------------------------- 页面

let ws = null, n = 0, box = {}, wrong = [];
/** 接上鸣野的页面。它重新启动过就要重新接 */
async function link() {
  if (ws) { try { ws.close(); } catch (e) { } ws = null; }
  box = {};
  return till(60, async () => {
    const p = all()['']; if (!p) return false;
    const port = adb('forward', 'tcp:0', 'localabstract:webview_devtools_remote_' + p).trim().split('\n').pop();
    const t = (await (await fetch('http://127.0.0.1:' + port + '/json')).json()).find(x => x.type === 'page' && x.url.includes('appassets'));
    if (!t) return false;
    const w = new WebSocket(t.webSocketDebuggerUrl);
    await new Promise((y, no) => { w.onopen = y; w.onerror = no; });
    w.onmessage = e => {
      const m = JSON.parse(e.data), b = box[m.id];
      if (b) { delete box[m.id]; clearTimeout(b.t); m.error ? b.no(new Error(m.error.message)) : b.ok(m.result); }
      else if (m.method === 'Runtime.exceptionThrown') { const d = m.params.exceptionDetails; wrong.push(step + '：' + (d.exception && d.exception.description || d.text)); }
    };
    ws = w;
    await send('Runtime.enable');
    return js('!!(window.S&&window.api)');
  });
}
const send = (method, params) => new Promise((ok, no) => { const id = ++n; box[id] = {ok, no, t: setTimeout(() => { delete box[id]; no(new Error('页面没有回话')); }, 30000)}; ws.send(JSON.stringify({id, method, params: params || {}})); });
async function js(c) {
  const r = await send('Runtime.evaluate', {expression: c, awaitPromise: true, returnByValue: true});
  if (r.exceptionDetails) throw new Error(c.slice(0, 120) + ' → ' + String(r.exceptionDetails.exception && r.exceptionDetails.exception.description || r.exceptionDetails.text).slice(0, 400));
  return r.result.value;
}
/** 在座舱那一页里算；让座舱办一件事，拿回话 */
const inn = c => js('DK.frame.contentWindow.eval(' + JSON.stringify(c) + ')');
const ask = o => inn('call(' + JSON.stringify(o) + ').then(function(r){return JSON.stringify(r)},function(e){return JSON.stringify({error:String(e&&e.message||e)})})').then(JSON.parse);
const out = async id => (await ask({act: 'state'})).outs.find(o => o.id === id);
/** 点一个写着这几个字的按钮 */
const key = t => js(`(function(){var l=[].slice.call(document.querySelectorAll('button,.btn')).filter(function(e){return e.textContent.trim()===${JSON.stringify(t)}&&e.offsetParent});if(l[0])l[0].click();return !!l[0]})()`);
const open = async () => { sh(`am start -W -n ${PKG}/.BoardActivity`); return link(); };
const shot = name => { const r = spawnSync(ADB, ['exec-out', 'screencap', '-p'], {env, maxBuffer: 1 << 28}); fs.writeFileSync(path.join(OUT, 'cockpit-' + name + '.png'), r.stdout); };
/** 打开座舱的一页，等到里面有东西 */
async function page(id) {
  await js(`deckSide('deck');deckGo('${id}');1`);
  return till(60, () => js(`!!(DK.at==='${id}'&&DK.frame&&DK.frame.className==='on')`).then(v => v && inn(id === 'panel' ? `document.body.innerText.trim().length>20` : `!!S&&!!PICKS&&$('#page').children.length>1`)));
}

// ---------------------------------------------------------------- 几件事

async function turn(on) { await js(`api('deck',{op:'turn',on:${on},sure:true}).then(refresh).then(function(){return 1})`); }

/** 投上一块屏，留着。头一次打开要几十秒 */
async function project(id, w) {
  const s = await ask({act: 'state'}), d = s.screens.find(x => x.w === w);
  if (!d) return say(false, `找得到 ${w} 宽的那块屏`, JSON.stringify(s.screens));
  const r = await ask({act: 'project', out: id, display: d.id, parked: true});
  if (r.error) return say(false, id + ' 投得上', r.error);
  const t = await till(60, async () => { const o = await out(id); return o.state !== 'off' && !o.wait; }), o = await out(id);
  if (o.state === 'trial') await ask({act: 'confirm', out: id});
  return say(t && (await out(id)).state === 'on', `${id} 投上了，${(t / 1000).toFixed(1)} 秒出来画面`, JSON.stringify(o));
}
/** 两块屏都投着，画面都出来了 */
const both = async () => { const m = all(); return !!(m[':cluster'] && m[':hud']) && (await ask({act: 'state'})).outs.filter(o => (o.id === 'cluster' || o.id === 'hud') && o.state === 'on' && !o.wait).length === 2; };
/** 座舱自己的日志留一份：重装会一起删掉。机器太慢的时候，画面停三秒就会被收掉重开，一次比一次等得久，最久一分钟 */
function keep() {
  const s = sh(`cat $(ls ${HOME}/files/cockpit/logs/* 2> /dev/null | tail -3) < /dev/null`);
  fs.appendFileSync(path.join(OUT, 'cockpit-box.jsonl'), s + '\n');
  const n = (s.match(/收掉重开/g) || []).length;
  if (n) note(`机器太慢，画面收掉重开过 ${n} 次`);
}

function put(apk) {
  sh('am force-stop ' + PKG); adb('uninstall', PKG);
  const r = adb('install', '-g', apk);
  sh(`appops set ${PKG} SYSTEM_ALERT_WINDOW allow`);
  return r.includes('Success');
}
/** 第一次打开：使用声明、引导 */
async function first() {
  const ok = await open();
  if (ok) for (let i = 0; i < 8; i++) { if (!(await key('知道了')) && !(await key('跳过')) && i > 3) break; await sleep(900); }
  return ok;
}

(async () => {
  if (!adb('version').includes('Android Debug Bridge')) return say(false, '用得了 adb', ADB);
  adb('root'); await sleep(2500); adb('wait-for-device');
  console.log('== 仪表盘');
  sh('wm size 2880x1080; wm density 160; settings put global overlay_display_devices "1920x720/213;480x240/120"; logcat -G 8M; logcat -c; input keyevent 82');

  step = '没打开仪表盘';
  say(put(CAR), '装上了');
  say(await first(), '打开了，接上了页面');
  await sleep(4000);
  say(names(all()) === '鸣野', '没打开仪表盘时，只有鸣野自己一个进程', names(all()));

  step = '打开仪表盘';
  await turn(true);
  say(await till(60, () => js('!!(S.deck.on&&S.deck.up)')), '打开了仪表盘', await js('JSON.stringify(S.deck)'));
  say(await page('cluster'), '“仪表”那一页出来了');
  say(await till(40, async () => (await ask({act: 'demo', on: true, scene: 'drive'})).demo !== false && (await ask({act: 'state'})).demo), '演示数据打开了');
  const since = now();
  await project('cluster', 1920);
  await project('hud', 480);

  step = '换页';
  for (const [id, name] of [['panel', '面板'], ['hud', 'HUD'], ['eyes', '影像'], ['set', '设置'], ['cluster', '仪表']]) { say(await page(id), `“${name}”那一页出来了`); await sleep(1500); shot(id); }

  // 投满两分钟才算稳定，没满就坏了的，按规矩先锁住，不会自己回来。等的时候回到桌面：平时导航在前面，也是这样
  step = '投着';
  sh('input keyevent 3');
  await sleep(Math.max(20000, 128000 - (now() - since)));
  say(await till(90, both), '回到桌面，投满两分钟，两块屏都还在', names(all()));
  weigh('投着两块屏');

  step = '仪表的画面进程坏了';
  let was = all();
  sh('kill -9 ' + was[':cluster']);
  let t = await till(120, async () => { const m = all(); return m[':cluster'] && m[':cluster'] !== was[':cluster'] && both(); });
  say(t, `仪表的画面进程坏了，${(t / 1000).toFixed(0)} 秒后自己回来`, names(all()));

  step = '座舱进程坏了';
  was = all();
  sh('kill -9 ' + was[':cockpit']);
  t = await till(120, async () => { const m = all(); return m[':cockpit'] && m[':cockpit'] !== was[':cockpit'] && both(); });
  say(t, `座舱坏了，${(t / 1000).toFixed(0)} 秒后自己回来，两块屏接着投`, names(all()) + ' ' + await ask({act: 'state'}).then(s => JSON.stringify(s.outs), String));
  say(all()[''] === was[''], '座舱坏了，不连累鸣野');

  step = '鸣野自己坏了';
  was = all();
  sh('kill -9 ' + was['']);
  await sleep(1500);
  say(await open(), '鸣野自己坏了，能再打开');
  say(all()[':cluster'] === was[':cluster'] && all()[':cockpit'] === was[':cockpit'], '鸣野自己坏了，仪表的画面不断', names(all()));
  say(await page('cluster'), '再打开以后，座舱的页面接得上');

  step = '没事做时';
  for (const id of ['cluster', 'hud']) await ask({act: 'stop', out: id});
  sh('am start -a android.settings.SETTINGS');
  t = await till(100, () => !all()[':cockpit']);
  say(t, `不投屏，也不在看，${(t / 1000).toFixed(0)} 秒后座舱自己退出`, names(all()));
  await sleep(6000);
  say(names(all()) === '鸣野', '退出以后不会自己又起来', names(all()));
  say(await open() && await page('cluster') && (await ask({act: 'state'})).safe === false, '再打开，座舱又起来了，没有进安全模式');

  step = '关掉仪表盘';
  await turn(false);
  t = await till(40, () => names(all()) === '鸣野');
  say(t, '关掉以后，只剩鸣野自己一个进程', names(all()));
  say(await js(`S.deck.on===false&&!document.querySelector('.dk iframe')`), '关掉以后，页面上没有座舱了');
  shot('off');
  keep();

  if (LADDER) {
    step = '投着屏换新版';
    const old = path.join(LADDER, 'old-car.apk'), next = path.join(LADDER, 'new-car.apk'), want = (fs.readFileSync(next).length);
    say(put(old), '装上了旧版');
    await first(); await turn(true);
    say(await till(60, () => js('!!(S.deck.on&&S.deck.up)')) && await page('cluster'), '旧版打开了仪表盘');
    // 新版已经下好的样子，和 smoke.sh 的 offer 一样。先断网，不然它又去 GitHub 问
    sh('svc wifi disable; svc data disable; am force-stop ' + PKG);
    const d = fs.readFileSync(next), f = 'car-megaphone-car-2.0.0.apk', x = path.join(os.tmpdir(), 'update-' + process.pid + '.xml');
    const r = JSON.stringify({ver: '2.0.0', notes: '- test', car: {name: f, size: want, sha: crypto.createHash('sha256').update(d).digest('hex')}}).replace(/&/g, '&amp;').replace(/"/g, '&quot;');
    fs.writeFileSync(x, `<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map><string name="release">${r}</string></map>`);
    adb('push', next, '/data/local/tmp/new.apk'); adb('push', x, '/data/local/tmp/update.xml'); fs.unlinkSync(x);
    sh(`cd ${HOME} && mkdir -p files/give && cp /data/local/tmp/new.apk files/give/${f} && cp /data/local/tmp/update.xml shared_prefs/ && chown -R $(stat -c %u:%g ${HOME}) files shared_prefs && chmod 660 shared_prefs/update.xml && restorecon -R ${HOME}`);
    say(await open() && await page('cluster'), '旧版又打开了');
    await till(40, async () => (await ask({act: 'demo', on: true, scene: 'drive'})).demo !== false && (await ask({act: 'state'})).demo);
    await project('cluster', 1920);
    was = all();
    say(await till(60, () => key('更新')), '弹窗问要不要更新，点了');
    t = await till(120, () => { const m = all(); return m[''] && m[''] !== was[''] && code(m['']); });
    say(t, `投着屏，${(t / 1000).toFixed(0)} 秒后换成了新版`, await js(`(document.querySelector('#sheet')||{}).innerText`).catch(String));
    say(await link() && await page('cluster'), '新版的页面出来了');
    t = await till(90, async () => { const o = await out('cluster'); return o.state === 'on' && !o.wait && all()[':cluster']; });
    say(t, '换好以后，仪表自己接着投', JSON.stringify(await out('cluster')));
    const m = all();
    say(code(m[':cockpit']) && code(m[':cluster']), '座舱和画面进程跑的也是新版', code(m[':cockpit']) + ' ' + code(m[':cluster']));
    sh('svc wifi enable; svc data enable');
  }

  const log = adb('logcat', '-d'); fs.writeFileSync(path.join(OUT, 'cockpit.log'), log);
  const died = log.split('\n').filter((l, i, a) => /FATAL EXCEPTION/.test(l) && /com\.car\.talk/.test(a.slice(i, i + 3).join(' ')));
  say(!died.length, '没有闪退', died.join(' ｜ '));
  say(!wrong.length, '页面没有报错', wrong.slice(0, 5).join(' ｜ '));
  if (LADDER) keep();
})().catch(e => { say(false, step + '：没做完', e.stack); try { shot('broken'); keep(); fs.writeFileSync(path.join(OUT, 'cockpit.log'), adb('logcat', '-d')); } catch (x) { } }).then(() => {
  sh('settings delete global overlay_display_devices; svc wifi enable; svc data enable; wm size reset; wm density reset');
  process.exit(bad);
});
