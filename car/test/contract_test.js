/*
 * 页面、原生代码、测试用的假接口，三边对不对得上。只读文件，不需要车机。
 * 用法：node test/contract_test.js
 */
const fs = require('fs'), path = require('path'), vm = require('vm');
const ROOT = path.join(__dirname, '..'), SRC = path.join(ROOT, 'src/com/car/talk');
const read = f => fs.readFileSync(path.join(ROOT, f), 'utf8');
const java = {};
fs.readdirSync(SRC).forEach(f => { java[f.replace('.java', '')] = fs.readFileSync(path.join(SRC, f), 'utf8'); });
const LINK = path.join(ROOT, '../shared/src/com/car/talk/link'), link = {};
fs.readdirSync(LINK).forEach(f => { link[f.replace('.java', '')] = fs.readFileSync(path.join(LINK, f), 'utf8'); });
java.Update = link.Update;
java.Backdrop = link.Backdrop;
const ui = read('assets/ui/ui.js'), back = read('assets/ui/back.js'), learn = read('assets/ui/learn.js'), mind = read('assets/ui/mind.js'), jig = read('assets/ui/jig.js'), home = read('assets/ui/home.js'), guide = read('assets/ui/guide.js'), auto = read('assets/ui/auto.js'), credit = read('assets/ui/credit.js'), letter = read('assets/ui/letter.js'), song = read('assets/ui/song.js'), rev = read('assets/ui/rev.js'), dash = read('assets/ui/dash.js'), voice = read('assets/ui/voice.js'), guard = read('assets/ui/guard.js'), morph = read('assets/ui/morph.js'), perm = read('assets/ui/perm.js'), cockpit = read('assets/ui/cockpit.js'), every = learn + mind + auto + home + guide + credit + letter + jig + song + dash + rev + ui + voice + guard + morph + perm + cockpit, css = read('assets/ui/ui.css') + read('assets/ui/dash.css'), phone = read('assets/ui/upload.html'), manifest = read('AndroidManifest.xml');

let bad = 0;
function check(ok, name, detail) {
  if (!ok) bad++;
  console.log((ok ? '  通过  ' : '  失败  ') + name + (detail ? '：' + detail : ''));
}
const all = (re, s) => { const a = new Set(); s.replace(re, (m, x) => { a.add(x); return m; }); return [...a]; };
const lack = (a, b) => a.filter(x => !b.includes(x));

console.log('== 接口');
const win = {location: {search: ''}, __SAY: JSON.parse(read('assets/say/index.json')), __RADIO: JSON.parse(read('assets/radio.json')), URLSearchParams, setInterval() { }, setTimeout() { }, Date, Math, JSON, Object, console};
win.window = win;
vm.runInNewContext(read('test/mock_host.js'), win);
const mock = win.__mock.api;
const names = [].concat(...((rev + perm + cockpit + ui).match(/\bapi\([^,)]+/g) || []).map(s => all(/'([a-z]+(?:[/_][a-z]+)*)'/g, s)), ...every.match(/\bsong(?:Api|Set)\([^,)]+/g).map(s => all(/'(\w+)'/g, s).map(x => 'music/' + x))), used = [...new Set(names)].filter(n => n !== 'rec'), native = all(/case "\/api\/([\w/]+)"/g, java.TalkHost);
check(!lack(used, native).length, '页面用到的接口原生都有', lack(used, native).join(' ') || used.length + ' 个');
/* music/align：1.10.1 以前的手机端还会调 */
const KEPT = ['log', 'music/align'];
if (/path: '\/api\/cockpit'/.test(cockpit)) used.push('cockpit');
check(!lack(native, used.concat(KEPT)).length, '原生没有多余的接口', lack(native, used.concat(KEPT)).join(' '));
check(!lack(used, Object.keys(mock)).length, '假接口都有', lack(used, Object.keys(mock)).join(' '));
const phoneUsed = all(/(\/(?:del_song|del|dl|api\/list|app\.apk))\b/g, phone).concat(all(/data-to="(\w+)"/g, phone).map(x => '/' + x));
check(phoneUsed.length === 7 && phoneUsed.every(p => java.UploadServer.includes('path.equals("' + p + '")')), '手机传音频那一页的地址原生都有', phoneUsed.join(' '));

console.log('== 字段');
mock['music/play']({id: 'm1'});
mock.play({ref: 'lib:s1'});
const data = {
  S: [mock.state(), ['TalkHost', 'RecShout', 'PhoneLink', 'BallTalk', 'Backdrop', 'Morph', 'CockpitLink']],
  U: [mock.setup(), ['TalkHost', 'ChannelConfig', 'ChannelStore', 'UsbSpeaker', 'FactorySound', 'Iccoa', 'PhoneLink', 'Update', 'Tune']],
  M: [mock.music({}).play, ['MusicEngine', 'MusicLib', 'TalkHost']],
  K: [mock.music({}).sing, ['Sing', 'SingIn']],
  ST: [mock.music({}).stage, ['Stage']],
  LY: [mock['music/lyrics'](), ['MusicEngine', 'Lyrics', 'TalkHost']],
  C: [mock.scene().scene, ['Scenes', 'SignalLearn', 'Trial', 'Past']]
};
const [sceneKeys, sceneNames, sceneWhen] = ['KEYS', 'NAMES', 'WHEN'].map(n => all(/"([^"]*)"/g, java.Scenes.match(new RegExp('\\b' + n + ' = \\{([\\s\\S]*?)\\};'))[1]));
check(mock.scene().scene.list.length === sceneKeys.length && mock.scene().scene.list.every(x => { const i = sceneKeys.indexOf(x.key); return x.name === sceneNames[i] && x.when === sceneWhen[i]; }), '假数据里场景的名字和说明，跟软件里一字不差');
/* 假接口故意不给的：只有出过问题的车上才有 */
const RARE = {U: ['factory'], S: ['at']};      // S.at 是页面自己记的收到时间
const topics = all(/new Topic\((?:"(\w+)"|SignalMatch)/g, java.Topic).filter(Boolean).concat(all(/String (?:LOCK|BELT|REVERSE) = "(\w+)"/g, java.SignalMatch), all(/\b(?:BELT|REVERSE) = "(\w+)"/g, java.SignalMatch), all(/\bpart\("(\w+)"/g, java.Topic));
const shows = song + cockpit + ui;
Object.keys(data).forEach(k => {
  const [o, files] = data[k], src = files.map(f => java[f] || '').join('\n'), put = all(/put\("(\w+)"/g, src);
  const names = [];
  (function walk(x) { Object.keys(x).forEach(n => { names.push(n); if (x[n] && typeof x[n] === 'object' && !Array.isArray(x[n])) walk(x[n]); }); })(o);
  const ghost = lack(names, put.concat('ok', k === 'C' ? topics : []));          // 「认识了没有」是按信号的编号列的
  check(!ghost.length, k + ' 的字段原生都给', ghost.join(' ') || names.length + ' 个');
  const wrong = [];
  shows.replace(new RegExp('\\b' + k + '\\.(\\w+)(?:\\.(\\w+))?', 'g'), (m, a, b, at) => {
    if (/[\w.$]/.test(shows[at - 1])) return m;
    if (!(a in o) && !(RARE[k] || []).includes(a)) wrong.push(m);
    else if (b && o[a] && typeof o[a] === 'object' && !Array.isArray(o[a]) && !(b in o[a])) wrong.push(m);
    return m;
  });
  check(!wrong.length, '页面读的 ' + k + '.* 都存在', [...new Set(wrong)].join(' '));
});
/* 背景、最近说过的：另外拉的，不在上面四份里 */
const rows = {bg: [mock.bg().bg, 'Backdrop'], take: [mock.takes().list[0], 'Takes']};
rows.bg[0] = Object.assign({}, rows.bg[0], mock['bg/pick']({path: '/storage/U/0/a.jpg'}).bg);
Object.keys(rows).forEach(k => { const lost = lack(Object.keys(rows[k][0]), all(/put\("(\w+)"/g, java[rows[k][1]])); check(!lost.length, (k === 'bg' ? '背景' : '最近说过的') + '的字段原生都给', lost.join(' ') || Object.keys(rows[k][0]).join(' ')); });
check(!lack(all(/\bb\.(\w+)/g, back), Object.keys(rows.bg[0])).length, '取景用到的字段都有', lack(all(/\bb\.(\w+)/g, back), Object.keys(rows.bg[0])).join(' '));
const setAt = java.TalkHost.indexOf('private JSONObject settings('), setBody = java.TalkHost.slice(setAt, java.TalkHost.indexOf('\n    }\n', setAt));
const keys = all(/\b(?:seg|sw)\('set\.(\w+)'/g, ui);
check(keys.length > 5 && keys.every(k => setBody.includes('"' + k + '"')), '每个设置项原生都会存', keys.join(' '));

console.log('== 识别信号、记忆库、AI 助手');
check(['learn.js', 'mind.js', 'auto.js', 'jig.js', 'guide.js', 'guard.js', 'morph.js', 'credit.js', 'letter.js', 'song.js'].every(f => read('assets/ui/' + f) === fs.readFileSync(path.join(ROOT, '../phone/assets/ui', f), 'utf8')), '车机端和手机端用的是同一份');
const own = vm.runInNewContext('var MD=null,document={addEventListener(){}};function setInterval(){}' + every.slice(0, (learn + mind).length) + ';({SCENE,MARKS,LEARN,ACTS,SITES,QUICK,FROM,mindSite,mindOf})', {}), S2 = java.Scenes, list = n => (S2.match(new RegExp('String\\[\\] ' + n + ' = \\{([^}]*)\\}')) || [])[1].match(/"[^"]+"/g).map(s => s.slice(1, -1));
check(String(Object.keys(own.SCENE)) === String(list('KEYS')) && String(Object.values(own.SCENE)) === String(list('NAMES')), '十六个场景的名字和原生一样');
check(topics.length === 23 && String(Object.keys(own.LEARN).sort()) === String(topics.slice().sort()), '每种信号都写了怎么识别', topics.join(' '));
/* 写的「大约多少秒」和真正要多久差不到一成 */
const PART = java.Topic.match(/out \? (\d+) : (\d+), glass\(id\) \|\| out \? (\d+) : (\d+)/), partOf = t => /^(trunk|hood)$/.test(t) ? [0, PART[1], PART[3]] : /^(win|roof)/.test(t) ? [0, PART[2], PART[3]] : /^door./.test(t) ? [0, PART[2], PART[4]] : null;
const slow = topics.filter(t => {
  const m = partOf(t) || java.Topic.match(new RegExp('new Topic\\((?:"' + t + '"|SignalMatch\\.' + t.toUpperCase() + '),(?: "[^"]*",){5} (\\d+), (\\d+)')), say = +(own.LEARN[t].go.match(/约 (\d+) 秒/) || [])[1];
  const ms = t === 'low' ? +(java.SignalLearn.match(/SCAN_MS = (\d+)/) || [])[1] : m && +m[1] + 4 * (+m[2] + +(java.SignalLearn.match(/SAY_MS = (\d+)/) || [])[1]);
  return !ms || !say || Math.abs(say - ms / 1000) > say * 0.1;
});
check(!slow.length, '写的时间和真的差不多', slow.join(' '));
const cues = [].concat(...topics.filter(t => t !== 'low').map(t => partOf(t) ? ['open', 'shut'] : java.Topic.match(new RegExp('new Topic\\((?:"' + t + '"|SignalMatch\\.' + t.toUpperCase() + '),(?: "[^"]*",){3} "(\\w+)", "(\\w+)"')).slice(1))).map(c => [c, c + '2']).reduce((a, b) => a.concat(b), []);
check(!cues.filter(c => !fs.existsSync(path.join(ROOT, 'assets/say/cue', c + '.ogg'))).length, '每一步的提示都录了', cues.filter(c => !fs.existsSync(path.join(ROOT, 'assets/say/cue', c + '.ogg'))).join(' ') || new Set(cues).size + ' 句');
const dish = mock.book({}), bookPut = all(/put\("(\w+)"/g, java.Scenes + java.TalkHost + link.Book), fields = Object.keys(dish).concat(...dish.list.map(o => Object.keys(o))), bookRead = all(/\bo\.(\w+)/g, learn.slice(learn.indexOf('/* ---- 信号记忆库')));
check(!lack(Object.keys(dish), bookPut).length && !lack(bookRead, fields).length, '记忆库的字段对得上', bookRead.join(' '));
const seeds = JSON.parse(read('assets/cars/tank400-hi4t-2024.json')).signals;
check(seeds.length > 4 && seeds.every(o => topics.includes(o.topic) && /^(log|prop):.+@\d$/.test(o.key) && o.car && o.name && o.on !== o.off && /^(built|seed)$/.test(o.from)), '自带的信号都写全了', seeds.length + ' 条');
const card = mock.mind({}), mindPut = all(/put\("(\w+)"/g, link.Mind.slice(link.Mind.indexOf('JSONObject json()'), link.Mind.indexOf('private synchronized int begin'))), mindRead = all(/\bMD\.(\w+)/g, every).concat(all(/\bm\.(\w+)/g, mind.slice(mind.indexOf('function mindFill'), mind.indexOf('function mindKeep'))));
check(!lack(Object.keys(card), mindPut.concat('ok', 'phone')).length && !lack(mindRead, mindPut).length, 'AI 助手的字段原生都给', lack(mindRead, mindPut).join(' ') || mindPut.join(' '));
const helps = src => all(/^  (\w+): /gm, src.slice(src.indexOf('var HELP = {'), src.indexOf('\n};', src.indexOf('var HELP = {')))), ph = fs.readFileSync(path.join(ROOT, '../phone/assets/ui/ui.js'), 'utf8'), hc = helps(ui), hp = helps(ph);
check(hc.length > 10 && hp.length > 10 && !lack(hc.concat(hp), Object.keys(own.ACTS)).length && !lack(Object.keys(own.ACTS), hc.concat(hp)).length, 'AI 能给的按钮，点了都有反应', '车机 ' + hc.length + ' 种，手机 ' + hp.length + ' 种');
check(own.SITES.every((s, i) => s.name && (i === own.SITES.length - 1 ? !s.url : /^https:/.test(s.url) && /^https:/.test(s.key) && s.model && own.mindSite(s.url) === i)), '每一家的地址都认得回来', own.SITES.map(s => s.name).join(' '));
/* 写给 AI 的说明书里提到的页面、按钮，界面上得真有，不然它会指一条走不通的路 */
const top = path.join(ROOT, '..'), web = path.join(top, 'cockpit/web/js'), deckWeb = [web, web + '/panel'].map(d => fs.readdirSync(d).filter(f => /\.js$/.test(f)).map(f => fs.readFileSync(path.join(d, f), 'utf8')).join('\n')).join('\n'), deckPh = ['deck', 'disk'].map(f => fs.readFileSync(path.join(top, 'phone/assets/ui', f + '.js'), 'utf8')).join('\n');
const where = {车机: every + deckWeb, 手机: ph + deckPh + learn + mind + auto + guide + guard + morph + credit + letter + song}, isPage = (who, x) => ["'", '>'].some(q => where[who].includes(q + x));
/** 一段文字里提到的页面，哪些是没有的。每一处都写成 车机「设置 → 手机」 这样；没写哪一端的按 own 算，own 是空的就两端都算 */
const lostIn = (s, own, all) => {
  const lost = [];
  s.replace(/(车机|手机)?端?的?(?:里|上)?「([^「」\n]+)」/g, (m, who, p) => { if (all && who || p.includes(' → ')) p.split(' → ').forEach(x => { if (!(who ? [who] : own ? [own] : ['车机', '手机']).some(w => isPage(w, x))) lost.push((who || own || '') + ' ' + x); }); return m; });
  return lost;
};
const lost = lostIn(link.Manual, '车机', true);
check(!lost.length, '写给 AI 的说明书里，页面都真的有', [...new Set(lost)].join('，') || (link.Manual.match(/(车机|手机)「/g) || []).length + ' 处');
/* 界面、提示、文档里让人去的页面也一样 */
const bareJava = o => Object.keys(o).filter(k => k !== 'Manual').map(k => o[k].replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')).join('\n'), md = ['README.md', 'CHANGELOG.md'].concat(['development.md', 'cars.md', 'cockpit.md'].map(f => 'docs/' + f), fs.readdirSync(path.join(top, 'docs/cockpit')).filter(f => /\.md$/.test(f)).map(f => 'docs/cockpit/' + f));
const pj0 = path.join(ROOT, '../phone/src/com/car/talk/phone'), pjava = {};
fs.readdirSync(pj0).forEach(f => { pjava[f.replace('.java', '')] = fs.readFileSync(path.join(pj0, f), 'utf8'); });
const deckJava = {};
(function walk(d) { fs.readdirSync(d, {withFileTypes: true}).forEach(f => { const p = path.join(d, f.name); if (f.isDirectory()) walk(p); else if (/\.java$/.test(p)) deckJava[p] = fs.readFileSync(p, 'utf8'); }); })(path.join(top, 'cockpit/core/src'));
const lost2 = lostIn(every + deckWeb + bareJava(java) + bareJava(deckJava), '车机').concat(lostIn(ph + deckPh + bareJava(pjava), '手机'), lostIn(learn + mind + auto + guide + guard + morph + credit + letter + song + bareJava(link), ''), ...md.map(f => lostIn(fs.readFileSync(path.join(top, f), 'utf8'), '').map(x => f + ' ' + x)));
check(!lost2.length, '界面、提示、文档里提到的页面都真的有', [...new Set(lost2)].join('，'));

console.log('== 使用声明');
const about = vm.runInNewContext(credit + ';({NOTICE,DISCLAIM,ROAD,LOG_HAS,LOG_NOT,LOGS,AUTHOR,WORKS,PEOPLE,FRIENDS})', {}), log = require('child_process').spawnSync('git', ['-C', top, 'log', '--format=%aN'], {encoding: 'utf8'});
const people = log.status === 0 ? [...new Set(log.stdout.split('\n').filter(x => x && !/\[bot\]$/.test(x)))] : [];
check(!lack(people, about.PEOPLE).length, '提交过代码的人都在贡献者里，少了就加进 credit.js（两端各一份）', lack(people, about.PEOPLE).join(' ') || about.PEOPLE.join(' '));
check(/仅供学习/.test(about.DISCLAIM) && /自愿试用/.test(about.DISCLAIM) && /不对使用产生的一切损失负责/.test(about.DISCLAIM) && every.includes("'</p><p class=\"para told\">' + DISCLAIM") && ph.includes("'</p><p class=\"para told\">' + DISCLAIM"), '免责说明：学习用、自愿试用、不对损失负责，两端都显示');
check(/以原车仪表/.test(about.ROAD) && /不能当作驾驶依据/.test(about.ROAD) && every.includes("'</p><p class=\"para told\">' + ROAD") && ph.includes("'</p><p class=\"para told\">' + ROAD"), '两端都写明：开车以原车仪表为准');
check(['xuxingyang', '小伟汽车电瓶电器空调', '生物狗阿良的越野路', 'zhangyunhao'].every(x => about.FRIENDS.includes('@' + x)) && /teenlin3，CC BY 4\.0/.test(JSON.stringify(about.WORKS)), '感谢了帮忙的车友；车模写明作者和许可');
check(/^此为免费分享的开源软件，严禁一切商业盈利行为。/.test(about.NOTICE) && /^github\.com\/[\w-]+$/.test(about.AUTHOR.web) && about.AUTHOR.repo.startsWith(about.AUTHOR.web + '/') && /^[\w.-]+@[\w.-]+$/.test(about.AUTHOR.mail) && link.Down.includes('"' + about.AUTHOR.repo.slice(11) + '"'), '作者的主页、项目、邮箱都写了');
check(/putInt\("noticed", AppVersion\.CODE\)/.test(java.TalkHost) && /getInt\("noticed", 0\) >= AppVersion\.CODE/.test(java.TalkHost) && /putInt\("noticed", AppVersion\.CODE\)/.test(pjava.Host) && /getInt\("noticed", 0\) >= AppVersion\.CODE/.test(pjava.Host) && /"guided", "noticed"[,)]/.test(java.TalkHost), '两端都记着看过的是哪一版，更新以后再弹一次；恢复默认设置不会再弹');
/* 作者写给大家的话：换到 2.0 以后弹一次，更新弹窗里照 CHANGELOG.md 显示，两处得是同一封 */
const mail = vm.runInNewContext(credit + letter + ';LETTER', {}), log2 = fs.readFileSync(path.join(top, 'CHANGELOG.md'), 'utf8').replace(/\r/g, ''), part2 = log2.slice(log2.indexOf('\n## 2.0.0\n') + 10).split('\n## ')[0].split('\n').filter(x => x.trim());
check(mail.text.length > 9 && mail.text.every((x, i) => x === part2[i]), '作者写给大家的话，弹窗和更新说明里一字不差', mail.text.filter((x, i) => x !== part2[i]).map(x => x.slice(0, 20)).join('，') || mail.text.length + ' 段');
check(/^此为内测版本，后续会在鸣野正式包推送正式的更新。$/.test(mail.beta) && fs.readFileSync(path.join(top, 'tools/version.sh'), 'utf8').includes("\nSAID='" + mail.beta + "'") && !log2.includes(mail.beta) && ui.includes('letterText(S.beta)') && ph.includes('letterText(Q.up.phone.beta)') && [ui, ph].every(s => s.includes('notesText(u.notes)') && !s.includes('esc(u.notes)')), '内测版的两个弹窗开头都写明是内测版，正式版没有这一句');
check(mail.links.every(x => mail.text.some(t => t.includes('https://' + x[2])) && fs.existsSync(path.join(ROOT, 'assets/ui', x[3]))) && mail.text.some(t => t.includes(about.LOG_HAS) && t.includes(about.LOG_NOT)) && about.FRIENDS.every(x => mail.text.some(t => t.includes(x))), '信里的网址有码可以扫，日志里有什么、感谢谁，和别处写的一样');
check([java.TalkHost, pjava.Host].every(s => /put\("lettered", sp\.getString\("lettered", ""\)\)/.test(s)) && /String\[\] texts = \{[^}]*"lettered"/.test(java.TalkHost) && /putString\("lettered", /.test(pjava.Host) && /"noticed", "lettered"[,)]/.test(java.TalkHost), '两端都记着看过的是哪一封；恢复默认设置不会再弹');

console.log('== 自动播放');
mock.auto({op: 'save', item: {when: 'place', lat: 1, lng: 2, src: 'id:zgzs', name: 'x', place: 'y', r: 300, days: 127, from: 0, to: 0, what: 'radio', min: 30, out: false, on: true}});
mock.auto({op: 'test', item: {what: 'radio', src: 'id:zgzs', name: 'x'}});
const show = mock.auto({}), put2 = all(/put\("(\w+)"/g, java.AutoPlay + java.AutoRule + java.Radio), take2 = all(/\bo\.opt\w*\("(\w+)"/g, java.AutoRule);
check(!lack(Object.keys(show).concat(Object.keys(show.list[0]), Object.keys(show.now), Object.keys(mock.auto({op: 'here'})), Object.keys(mock.auto({op: 'find', kind: 'pod', q: ''}).list[0])), put2.concat('ok')).length
  && !lack(all(/\bAU\.(\w+)/g, auto + ui), Object.keys(show)).length && !lack(all(/\bAU\.now\.(\w+)|\bn\.(state|title|id)\b/g, auto).filter(Boolean), Object.keys(show.now)).length, '自动播放的字段原生都给', put2.join(' '));
const at2 = vm.runInNewContext('var document={addEventListener(){}};' + auto + ';({STARTS,HOURS,DAYS,KINDS,AUTO_IS})', {}), stock = win.__RADIO.radio.concat(win.__RADIO.pod), said = win.__SAY;
check(at2.STARTS.every(s => { const x = s[1], o = x.src.startsWith('id:') ? stock.find(r => 'id:' + r.id === x.src) : said.find(r => 'say:' + r.id === x.src); return o && o.name === x.name && !lack(Object.keys(x), take2).length && (x.when !== 'place' || x.place); }), '现成的几条，要放的都真的有', at2.STARTS.map(s => s[0]).join(' '));
check(['ask', 'old', 'off', 'ok'].every(s => java.AutoPlay.includes('"' + s + '"')) && all(/AU\.can [!=]== '(\w+)'/g, auto).every(s => ['ask', 'old', 'off', 'ok'].includes(s)) && Object.keys(at2.AUTO_IS).every(s => java.AutoPlay.includes('state = "' + s + '"')), '定位能不能用、放到哪一步，两边说法一样');
check(all(/op: '(\w+)'/g, auto).concat(all(/'autoOp:(\w+)'/g, auto)).every(o => new RegExp('case "' + o + '"|equals\\("' + o + '"\\)|"grant\\|again"').test(java.AutoPlay + java.TalkHost)), '页面发的操作车机都认得');
check(!/Log\.\w+\([^;]*(?:Latitude|Longitude|\b(?:lat|lng)\b)/.test(java.AutoPlay + java.AutoRule) && !/Latitude|Longitude|\blat\b/.test(java.Diag + java.Brief + java.BlackBox), '位置不写进日志、不发给别人');
check(manifest.includes('android.permission.ACCESS_FINE_LOCATION') && !/BACKGROUND_LOCATION/.test(manifest) && read('../tools/pack.py').includes("LATER = ['ACCESS_FINE_LOCATION']"), '定位权限算后加的：没有它也能自己换上新版');

console.log('== 音频格式');
const fm = n => java.Formats.match(new RegExp(' ' + n + ' = "([^"]+)"'))[1].replace(/\\\\/g, '\\'), exts = (fm('AUDIO') + '|' + fm('VIDEO')).split('|'), accept = all(/accept="([^"]+)"/g, phone), any = 'audio/*,video/*,' + exts.map(x => '.' + x).join(',');
check(String(accept) === String([any, any + ',.lrc,application/octet-stream,text/plain']) && ph.includes('/\\.(' + fm('AUDIO') + ')$/i, LOCKED = /\\.(' + fm('LOCKED') + ')$/i') && ph.includes('FILM = /\\.(' + fm('VIDEO') + ')$/i'), '网页、手机端、车机端认的是同一份格式', exts.length + ' 种');

console.log('== 背景取景');
check(back === fs.readFileSync(path.join(ROOT, '../phone/assets/ui/back.js'), 'utf8'), '车机端和手机端用的是同一份');
check(/<script src="back\.js"><\/script>\s*<script src="jig\.js"><\/script>\s*<script src="perm\.js"><\/script>\s*<script src="cockpit\.js"><\/script>\s*<script src="ui\.js">/.test(read('assets/ui/index.html')), '页面先装取景、长按排一排，再装界面');
const Fit = vm.runInNewContext(back + ';Fit', {}), table = read('test/fit.txt').split(/\r?\n/).filter(l => l && l[0] !== '#').map(l => l.split(' ').map(Number));
check(['back-dark.webp', 'back-light.webp'].every(f => ['assets/ui/', '../phone/assets/ui/'].every(d => { try { return fs.statSync(path.join(ROOT, d + f)).size < 200000; } catch (e) { return false; } })) && link.Backdrop.includes('"ui/back-" + (dark ? "dark" : "light") + ".webp"'), '自带的背景白天、夜里各一张，两边都有');
const off = table.filter(v => { const p = Fit.place(...v.slice(0, 7)); return Fit.gap(p, v[2], v[3]) !== !!v[11] || p.some((x, i) => Math.abs(x - v[7 + i]) > 0.11); });
check(table.length === 16 && !off.length, '取景框里看到的，和原生铺上去的一样', off.join(' | '));

console.log('== 车里的提示音');
check(/compat \|\| !music/.test(java.CabinAudio) && /abandonAudioFocusRequest/.test(java.CabinAudio) && !/AudioFocus/.test(java.Scenes) && /LocalSpeaker\.playOnce\(pcm/.test(java.Scenes), '默认有音乐就混播，兼容模式共用临时焦点，播完归还');
/* 坦克 400 上低延迟的走另一个出口，写得进去，车里听不到（R1230-P88R） */
const noted = Object.keys(java).map(k => [k, java[k].replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')]), speaks = noted.filter(x => /new AudioTrack\b/.test(x[1])).map(x => x[0]), hasty = noted.filter(x => /PERFORMANCE_MODE/.test(x[1])).map(x => x[0]);
check(speaks.join() === 'LocalSpeaker' && !hasty.length && ['Howl', 'Sing', 'Deck'].every(k => /LocalSpeaker\.open\(/.test(java[k])), '车里的声音都从同一处打开，和放歌一个出口，不用低延迟', speaks.concat(hasty).join(' '));
check(/Math\.max\(ms, 100\)/.test(java.LocalSpeaker) && /setUsage\(AudioAttributes\.USAGE_MEDIA\)\.setContentType\(AudioAttributes\.CONTENT_TYPE_MUSIC\)/.test(java.LocalSpeaker), '当成音乐放：缓冲不小于 100 毫秒');

console.log('== 车外播放保护');
const engine = java.MusicEngine;
const opening = engine.slice(engine.indexOf('private void open('), engine.indexOf('private void resume('));
const resuming = engine.slice(engine.indexOf('private void resume('), engine.indexOf('private final Runnable polite'));
check([opening, resuming].every(s => /cooling\(now\)[\s\S]*startClock\(now\)[\s\S]*d\.play\(\)/.test(s)) &&
  /o\.open\(\)[\s\S]*tired\(launchAt\)[\s\S]*o\.launch\(\)/.test(engine) && /private String tired\([^}]*limit\.rest\([^}]*Fuse\.CAR\.refuseOpen\(/.test(engine), 'USB 开歌、续播和原车连接就绪后，出声前都检查冷却');
/* 变声：字段对得上，音色编号存得下，Token 不进界面、日志 */
const mset = link.MorphSet, mcard = mock.morph({}), mputs = all(/put\("(\w+)"/g, mset.slice(mset.indexOf('JSONObject json()')) + java.Morph), mread = all(/\bMP\.(\w+)/g, morph);
const vox = vm.runInNewContext(morph.slice(0, morph.indexOf('var MP')) + ';MORPH', {}), vids = [].concat(...vox.map(g => g[1].map(x => x[0]))), vnames = [].concat(...vox.map(g => g[1].map(x => x[1])));
check(mread.length > 3 && !lack(Object.keys(mcard).concat(mread), mputs.concat('ok')).length, '变声的字段原生都给', lack(Object.keys(mcard).concat(mread), mputs.concat('ok')).join(' ') || mread.join(' '));
check(vids.length > 30 && new Set(vids).size === vids.length && new Set(vnames).size === vnames.length && vids.every(x => /^(fe)?male_[a-z0-9]{2,40}(:[a-z]{2,20})?$/.test(x)) && mset.includes('"((fe)?male_[a-z0-9]{2,40}(:[a-z]{2,20})?)?"'), '变声的音色没有重复，编号车机都认', vids.length + ' 个');
check(!/put\("token"/.test(mset.slice(mset.indexOf('JSONObject json()')) + java.Morph) && /SHY = [^;]*"\/api\/morph"/.test(java.TalkHost) && !/morph\.json|MorphSet|\.token\(\)/.test(java.Diag + java.BlackBox + java.Brief + java.TalkHost) && /getNoBackupFilesDir\(\), "morph\.json"/.test(java.Morph), '变声的 Token 不给界面，不进日志和检查结果，也不备份');
/* 原车喇叭的上限：默认 30 秒、3 分钟，改成别的要带 sure */
const steps = n => (java.TalkHost.match(new RegExp('\\b' + n + ' = java\\.util\\.Arrays\\.asList\\(([^)]*)\\)')) || ['', ''])[1].replace(/\s/g, ''), lim = mock.state().guard;
check(steps('MOSTS') === String(lim.mosts) && steps('SUMS') === String(lim.sums) && +(java.Fuse.match(/MOST_MS = (\d+)/) || [])[1] === lim.mosts[0] * 1000 && +(java.Fuse.match(/SUM_MS = (\d+)/) || [])[1] === lim.sums[0] * 1000, '播放时长上限：页面上能选的和原生一样，头一档就是默认值', steps('MOSTS') + ' / ' + steps('SUMS'));
check(['out_most', 'out_sum'].every(k => setBody.includes('raised(b, "' + k + '"') && new RegExp('\\b' + k + ': \\[').test(guard)) && /\) && !b\.optBoolean\("sure"\)\) return errObj\("调高上限/.test(setBody) && /b = \{sure: true\}/.test(guard) && /loadSettings\(\) \{[\s\S]*?\n        limits\(\);/.test(java.TalkHost), '上限不是默认值的，没确认过风险不让存；开机时照存的来');
const unplug = engine.slice(engine.indexOf('private boolean pauseIfUsbChanged('), engine.indexOf('void play(final String id)'));
check(java.TalkHost.includes('music.usbChanged()') && /stopFollowing\([\s\S]*drop\(\)/.test(unplug) &&
  /void stopFollowing\([^}]*if \(m\.song\)[^}]*remove\(m\)/.test(java.Sing), '拔卡先摘除跟唱麦再停歌，独立车内麦保留');
const routing = java.Sing.slice(java.Sing.indexOf('private void route('), java.Sing.indexOf('private static final class Road'));
check(/card\.lost\([^{]*\{\s*closeUsb\(\);\s*stopFollowing\([\s\S]*?continue;[\s\S]*?m\.far = m\.song && wide/.test(routing), '没放歌时拔卡也先关跟唱麦，再换路');
check(/class Card extends Way[\s\S]*new Fuse\.Stream\(Fuse\.USB\)[\s\S]*sound\.ring\(/.test(java.Howl) &&
  /usbVoice = new Fuse\.Stream\(Fuse\.USB\)[\s\S]*!usbSong && voice\) usbVoice\.ring\(/.test(java.Sing), 'USB 声浪和独唱按写入队列累计响声时长');
check(/u != null\) send\(u, c\.pcm\)/.test(java.BallTalk) && /void send\(UsbSpeaker\.Stream u[^}]*Fuse\.USB\.blocked\(now\)\) return;[^}]*card\.ring\([^}]*u\.write\(pcm\)/.test(java.BallTalk) &&
  /ExtPlayer\.get\(\)\.other\(j, Fuse\.USB, src,/.test(java.TalkHost), 'USB 喊话和整段的声音都计时');
/* 往车外送声音的每一处。多出来一处，这里就不通过：先让它计入 Fuse，再改这张表 */
[['启动原车的播放程序', /QnxClient\.buildLaunch(?:After)?\(|"[^"]*\/bin\/wave " \+/g, 'ExtPlayer 2，ExtStream 3，LiveTalk 3，QnxClient 2'],
  ['原车的几种放法', /new (?:LiveTalk|PieceOut|ExtStream|Flow)\(/g, 'BallTalk 1，ExtPlayer 2，ExtStream 1，Howl 1，LiveTalk 1，MusicEngine 2，PieceOut 1，Sing 1'],
  ['交给别处计时的', /new LiveTalk\(false/g, 'PieceOut 1'],
  ['USB 声卡', /\bopenUsb\(|UsbSpeaker\.(?:playOnce|playOnDevice|openStream)\(|new (?:UsbSpeaker\.)?Stream\(dev/g, 'BallTalk 1，Deck 1，Howl 1，LocalSpeaker 1，Sing 1，TalkHost 2，UsbSpeaker 3'],
  ['计时', /\b(?:CAR|USB|fuse|f|sound|card|usbVoice)\.ring\(/g, 'BallTalk 1，ExtPlayer 3，Flow 1，Fuse 1，Howl 1，LiveTalk 1，MusicEngine 1，Sing 1']
].forEach(([name, re, want]) => {
  const got = Object.keys(java).sort().map(k => [k, (java[k].match(re) || []).length]).filter(x => x[1]).map(x => x.join(' ')).join('，');
  check(got === want, '车外出声的地方没有多也没有少：' + name, got === want ? '' : '现在是 ' + got);
});
const usbTest = java.TalkHost.slice(java.TalkHost.indexOf('private JSONObject usbOp('), java.TalkHost.indexOf('private void channelChanged('));
check(/playOnDevice\([\s\S]*seq != cabinSeq \|\| SAND\.equals\(mode\)/.test(usbTest) &&
  /for \(int off[^}]*cancel\.isCancelled\(\)[^}]*s\.write\(part\)/.test(java.UsbSpeaker), 'USB 测试音播放中能随时停止，进入演练模式也停止');

console.log('== 页面');
const twin = require('../../tools/dups.js')({back, learn, mind, auto, home, guide, guard, morph, credit, letter, jig, song, dash, rev, perm, cockpit, ui});
check(!twin.length, '动作和函数没有重名，不会一个顶掉另一个', twin.join(' '));
const what = s => [/var WHAT = (\[[^\]]+\])/, /var WHAT_DECK = (\[[^\]]+\])/].map(r => (s.match(r) || [])[1]).filter((x, i, l) => l.length === 2 && x).join(' ');
check(what(ui) && what(ui) === what(ph), '上报问题，两边列的是同样几种', what(ui));
check(/Mind\.noId\(s\.toString\(\)\)/.test(java.Diag) && java.Diag.includes('!Mind.whose(n, v)') && /private void put\(String s\) \{[^}]*Mind\.noId\(s\)/.test(java.BlackBox) && /Mind\.noId\(s\.toString\(\)\)/.test(fs.readFileSync(path.join(ROOT, '../phone/src/com/car/talk/phone/Report.java'), 'utf8')), '进日志包的检查结果、黑匣子，都先抹掉蓝牙地址和车架号，账号和车牌不收');
check([java.LogPack, fs.readFileSync(path.join(ROOT, '../phone/src/com/car/talk/phone/Report.java'), 'utf8')].every(s => all(/\bz\.write\(([^;]+)\);/g, s).join() === 'Clean.file(name, text).getBytes("UTF-8")' && !/Log\.copy\w*\(z\)|copyFlow\(z\)/.test(s)), '日志包里的每个文件都先从 Clean 过，没有绕开的');
check(about.LOGS.includes(about.LOG_HAS) && about.LOGS.includes(about.LOG_NOT) && all(/\b(LOGS)\b/g, ui).length && all(/\b(LOGS)\b/g, ph).length && [about.LOG_HAS, about.LOG_NOT].every(x => fs.readFileSync(path.join(top, 'README.md'), 'utf8').includes(x)), '日志里有什么、没有什么，两端上报的地方和 README 写的一样');
check(jig.includes("'scene/set', {deck: d}") && java.Scenes.includes('optJSONObject("deck")') && !java.TalkHost.slice(java.TalkHost.indexOf('Set<String> kept()')).slice(0, 900).includes('scene_deck'), '场景里的声音怎么排，车机会存；恢复默认设置时还原');
const DoBody = ui.slice(ui.indexOf('var Do = {')) + mind.slice(mind.indexOf('var MindDo = {')) + auto.slice(auto.indexOf('var AutoDo = {')) + song.slice(song.indexOf('var SongDo = {')) + rev.slice(rev.indexOf('var RevDo = {')) + voice.slice(voice.indexOf('var VoiceDo = {')) + guard.slice(guard.indexOf('var GuardDo = {')) + morph.slice(morph.indexOf('var MorphDo = {')) + perm.slice(perm.indexOf('var PermDo = {')) + cockpit.slice(cockpit.indexOf('var DeckDo = {')), acts = all(/data-do="(\w+)/g, every).concat(all(/\bbtn\('(\w+)/g, every), all(/\b(?:seg|sw)\('(\w+)[':]/g, every));
const noAct = acts.filter(a => !new RegExp("(?:^|[\\s,{])'?" + a + "'?\\s*:").test(DoBody));
check(!noAct.length, '每个按钮都有动作', noAct.join(' ') || acts.length + ' 种');
const icons = all(/\b(\w+): 'M/g, ui), want = all(/\bsvg\('(\w+)'\)/g, every);
check(icons.length > 10 && !lack(want, icons).length, '用到的图标都画了', lack(want, icons).join(' '));
/* 车机是 Chromium 66：这些写法要么不认，要么不起作用 */
const code = (back + every).replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, ''), style = css.replace(/\/\*[\s\S]*?\*\//g, '');
const newJs = code.match(/\?\.[a-zA-Z_[(]|\?\?|\.flat\(|\.flatMap\(|\.replaceAll\(|\.at\(-|fromEntries|#[a-z]+\s*=/g) || [];
check(!newJs.length, '脚本没用车机不认识的写法', newJs.join(' '));
const newCss = style.match(/(?:^|[;{])\s*(?:gap|row-gap|column-gap|inset|aspect-ratio|backdrop-filter)\s*:|\b(?:clamp|min|max)\(|conic-gradient|:is\(|:where\(|:has\(|\ddvh/gm) || [];
check(!newCss.length, '样式没用车机不认识的写法', newCss.join(' '));

const glyphs = require('./glyphs.js');
const bold = glyphs(path.join(ROOT, 'assets/ui/fonts/NotoSansSC-Bold.woff2'));
const shown = [every.replace(/\/\*[\s\S]*?\*\//g, ''), read('assets/ui/index.html'), java.Scenes, java.TalkHost, java.Chimes, java.BuiltinSounds, java.MusicLib, java.Engines].join('');
const gone = [...new Set(shown.match(/[\u3000-\u30ff\u4e00-\u9fff\uff00-\uffef]/g))].filter(c => !bold.has(c.codePointAt(0)));
check(bold.size > 3000 && !gone.length, '自带的粗体字库不缺字', gone.join('') || bold.size + ' 个字');

check(/final int vol = cueLevel\(\);/.test(java.Scenes) && /private int cueLevel\(\) \{ return Math\.max\(1, level\(\)\); \}/.test(java.Scenes) && /j\.busyWaitMs = 1500;\s+ExtPlayer\.get\(\)\.play\(j, spoken\(c, vol\)\)/.test(java.Scenes) && learn.includes('提示的音量和场景音量一样'), '识别时的提示，音量跟着场景走');
console.log('== 声浪');
/* 页面、假接口、原生三处说的是同一件事 */
const howlSet = all(/\.put\("(\w+)"/g, java.Howl.slice(java.Howl.indexOf('private JSONObject set()'), java.Howl.indexOf('private static JSONArray cars()'))).filter(k => !['rev', 'cars', 'v', 'brake', 'gear', 'gas', 'fresh', 'access'].includes(k)), revOf = all(/\bR\.(\w+)/g, rev);
const fakeRev = Object.keys(mock.rev({list: true}).rev), motors = [...java.Engines.matchAll(/add\([A-Z]+, "(\w+)"/g)].map(m => m[1]);
check(howlSet.length > 12 && !lack(howlSet, fakeRev).length && !lack(fakeRev, howlSet).length && !lack(revOf, howlSet).length, '声浪的设置和现状，三处一样', [...lack(howlSet, fakeRev), ...lack(fakeRev, howlSet), ...lack(revOf, howlSet)].join(' ') || howlSet.length + ' 项');
const reads = [...new Set(all(/R\.reads\.(\w+)/g, rev).concat(all(/\br\.(\w+)/g, rev.slice(rev.indexOf('function revReads()'), rev.indexOf('function revSay()')))))].sort(), tells = java.Howl.slice(java.Howl.indexOf('JSONObject reads('), java.Howl.indexOf('void shift(')) + java.Drive.slice(java.Drive.indexOf('JSONObject json()'));
check(reads.length === 9 && Object.keys(mock.rev({}).rev.reads).sort().join() === reads.join() && !lack(reads, all(/\bput\("(\w+)"/g, tells)).length, '车上读得到哪些、从哪读的，三处一样', reads.join(' '));
const hset = java.Howl.slice(java.Howl.indexOf('private synchronized String set('), java.Howl.indexOf('private void apply()')), hlook = java.Howl.slice(java.Howl.indexOf('private boolean look()'), java.Howl.indexOf('private synchronized boolean quit()'));
check(/if \(wide && !out\) \{\s*if \(!b\.optBoolean\("sure"\)\)[\s\S]*?if \(!parked\(m\)\) return[\s\S]*?refuseOpen\(/.test(hset) && /!parked\(mode\)[^\n]*inside\(/.test(hlook) && /boolean parked\(int m\) \{ return !TalkHost\.get\(app\)\.driving\(\)/.test(java.Howl) && /w\.fuse\.fullOpen\(/.test(java.Howl) && /if \(full\(w\.fuse\)\) return/.test(java.Howl), '声浪放到车外（两边也一样）：确认过、停着、没响到上限才放，开走和到上限就停');
const asks = all(/hornSheet\('(\w+)'/g, ui + rev), flags = java.TalkHost.slice(java.TalkHost.indexOf('String[] flags'), java.TalkHost.indexOf('String[] flags') + 200);
check(asks.length === 2 && Object.keys(mock.state().said).sort().join() === asks.sort().join() && asks.every(k => flags.includes('"said_' + k + '"') && java.TalkHost.includes('.put("' + k + '", sp.getBoolean("said_' + k + '"')), '「下次不再提示」都记得住', asks.join(' '));
const revSets = vm.runInNewContext('(' + rev.match(/var REV_SET = (\[[^;]+\]);/)[1] + ')'), most = k => +java.Howl.match(new RegExp('\\b' + k + ' = in\\(b\\.optInt\\("' + k + '", ' + k + '\\), (\\d+)\\)'))[1];
revSets.push(vm.runInNewContext('(' + rev.match(/var REV_GAP = (\[[^;]+\]);/)[1] + ')'));
check(revSets.length === 6 && revSets.every(s => s[2].length === most(s[0]) + 1), '音效的每一档，原生都认', revSets.map(s => s[1] + ' ' + s[2].length).join('，'));
check(all(/op: '(\w+)'/g, rev).every(o => java.Howl.includes('op.equals("' + o + '")')) && motors.length === 48 && new Set(motors).size === 48, '发动机 ' + motors.length + ' 台，编号不重复；启动、熄火、换挡都有人接');
/* 每套仪表：脚本、小样、图都在，没有多余的图，也不太大 */
const looks = vm.runInNewContext('(' + dash.match(/var LOOKS = (\[[\s\S]*?\n?\]);/)[1] + ')'), dir = path.join(ROOT, 'assets/ui/dash'), lying = fs.readdirSync(dir), seen = new Set(['OFL.txt']);
const heavy = looks.map(([id]) => {
  const box = {LOOK: {}}, wrong = [];
  if (!lying.includes(id + '.js') || !lying.includes('see-' + id + '.webp')) return id + ' 没有脚本或小样';
  const src = fs.readFileSync(path.join(dir, id + '.js'), 'utf8');
  vm.runInNewContext(src + ';this.L=LOOK', box);
  const L = box.L[id];
  [...L.pics.map(p => p + '.webp'), ...L.fonts.map(f => f + '.woff2')].forEach(f => { if (!lying.includes(f)) wrong.push(f); seen.add(f); });
  [id + '.js', 'see-' + id + '.webp'].forEach(f => seen.add(f));
  const bare = src.replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, ''), odd = bare.match(/\?\.[a-zA-Z_[(]|\?\?|\.flat\(|\.flatMap\(|\.replaceAll\(|\.at\(-|fromEntries|<canvas|createElement\('canvas/g);
  if (odd) wrong.push('写法 ' + odd[0]);
  const kb = L.pics.reduce((n, p) => n + (lying.includes(p + '.webp') ? fs.statSync(path.join(dir, p + '.webp')).size : 0), 0) / 1024;
  if (kb > 310) wrong.push(Math.round(kb) + ' KB');
  if (!L.tone || typeof L.make !== 'function' || !fs.existsSync(path.join(ROOT, '../tools/dash', id + '.js'))) wrong.push('缺底色或画法');
  return wrong.length ? id + ' ' + wrong.join(' ') : '';
}).filter(Boolean);
check(looks.length >= 10 && new Set(looks.map(x => x[0])).size === looks.length && !heavy.length, '仪表 ' + looks.length + ' 套，脚本、小样、图和画法都齐', heavy.join('；'));
check(!lying.filter(f => !seen.has(f)).length, '仪表的文件夹里没有用不到的东西', lying.filter(f => !seen.has(f)).join(' '));

console.log('== 打包');
const name = (manifest.match(/versionName="([^"]+)"/) || [])[1], num = (manifest.match(/versionCode="(\d+)"/) || [])[1];
check(link.AppVersion.includes('NAME = "' + name + '"') && link.AppVersion.includes('CODE = ' + num + ';'), '版本号两处一致', name + ' / ' + num);
const parts = all(/android:name="\.(\w+)"/g, manifest);
check(parts.every(p => java[p]), '清单里的组件都有代码', parts.join(' '));

console.log('== 座舱');
/* 座舱的组件写在鸣野的清单里，代码在 cockpit/car 下面。CockpitLink 靠清单里有没有它们，判断要不要重新安装 */
const deckSrc = path.join(ROOT, '../cockpit/car/src/com/cockpitlab/car'), deckParts = all(/android:name="com\.cockpitlab\.car\.([\w$]+)"/g, manifest), deckNeed = all(/"com\.cockpitlab\.car\.([\w$]+)"/g, java.CockpitLink);
check(deckParts.length > 3 && deckParts.every(x => { const [a, b] = x.split('$'), f = path.join(deckSrc, a + '.java'); return fs.existsSync(f) && (!b || new RegExp('class ' + b + ' ').test(fs.readFileSync(f, 'utf8'))); }), '清单里座舱的组件都有代码', deckParts.join(' '));
check(!lack(deckNeed, deckParts).length, '判断要不要重新安装时看的组件，清单里都有', lack(deckNeed, deckParts).join(' '));
check(['MediaListener', 'SteerHeatService'].every(x => new RegExp('com\\.cockpitlab\\.car\\.' + x + '"[^>]*android:enabled="false"').test(manifest)), '读歌名、方向盘加热平时关着，用到才打开');
const deckText = vm.runInNewContext(cockpit.slice(cockpit.indexOf('var DECK_TERMS'), cockpit.indexOf('function deckTerms')) + ';DECK_TERMS.map(function(x){return x.join("")}).join("")+DECK_DUTY', {});
check(/以原车仪表/.test(deckText) && /卡住/.test(deckText) && /后视镜/.test(deckText) && /事故/.test(deckText) && /使用者自己承担/.test(deckText) && /errObj\("要先看完说明"\)/.test(java.TalkHost), '打开仪表盘前的免责声明：以原车为准、会卡住、后果自负，没看完后台也不给开');
const news = fs.readFileSync(path.join(top, 'CHANGELOG.md'), 'utf8').replace(/\r/g, '').split(/^## /m).filter(x => x.startsWith('2.0.0'))[0] || '';
check(/风险/.test(news) && /以原车仪表为准/.test(news) && /默认关闭/.test(news), '更新记录里写明了仪表盘的风险');

console.log('== 自己换版本');
const both = [manifest, read('../phone/AndroidManifest.xml')], mine = Object.assign({}, java, link), pj = path.join(ROOT, '../phone/src/com/car/talk/phone');
fs.readdirSync(pj).forEach(f => { mine['phone/' + f.replace('.java', '')] = fs.readFileSync(path.join(pj, f), 'utf8'); });
check(both.every(m => m.includes('android:appComponentFactory="com.car.talk.link.Shell"') && /android:name="com\.car\.talk\.link\.Again"\s+android:exported="false"\s+android:process=":again"/.test(m)), '两个 App 都接了外壳');
/* 换上新版以后，系统给的资源还是装着的旧版里的：界面、声音、图标都要从 Own 拿 */
const old = Object.keys(mine).filter(k => k !== 'Own' && /getAssets\(|(?<![\w.])R\.\w+\.\w+|android_asset/.test(mine[k].replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')));
check(!old.length, '没有从系统给的旧资源里取东西', old.join(' '));
/* 给人看的写「1.8.0 pre1」，比大小的、连上时报给手机的要留着 1.8.0.1 */
const HI = /put\("t", "hi"\)[^;]*put\("version", AppVersion\.NAME\)/;
/* 二维码里手机端的下载地址：标签和文件名要和 publish.sh 上传的一样 */
const APK = 'Update.apk("phone", AppVersion.NAME)', WEB = 'Update.page("phone", AppVersion.NAME)', pub = read('../tools/publish.sh');
check(java.TalkHost.includes(WEB) && link.Update.includes('return "car-megaphone-" + who + "-" + ver + ".apk";') && link.Update.includes('"releases/download/" + (AppVersion.beta(ver) ? BETA : "v" + ver) + "/" + file')
  && /BETA = "beta-latest"/.test(link.Update) && /MARK=beta-\$V T=beta-latest/.test(pub) && /gh release create "\$T" "\$\{FILES\[@\]\}"/.test(pub) && /CAR=car-megaphone-car-\$V\.apk PHONE=car-megaphone-phone-\$V\.apk/.test(pub) && /FILES=\("\$DIR\/\$CAR" "\$DIR\/\$PHONE"\)/.test(pub) && /"v\$V" "\$\{FILES\[@\]\}"/.test(pub), '扫码从 GitHub 下载的，就是发布时上传的那个文件');
const bare = Object.keys(mine).filter(k => !['AppVersion', 'Update'].includes(k) && /AppVersion\.NAME/.test(mine[k].replace(/json\(AppVersion\.NAME\)/g, '').replace(HI, '').replace(WEB, '').replace(APK, '')));
check(HI.test(java.PhoneLink) && !bare.length, '版本号给人看的写明 pre 号，报给手机的能比大小', bare.join(' '));
/* 外壳的编号：只改版本号和注释不变，动了别的就变 */
const py = require('child_process').spawnSync('python', ['-I', '-B', '-c', 'import sys,json,importlib.util as u\ns=u.spec_from_file_location("pack",sys.argv[1]);p=u.module_from_spec(s);s.loader.exec_module(p)\nprint(json.dumps([p.shell(x) for x in json.load(sys.stdin)]))', path.join(ROOT, '../tools/pack.py')],
  {encoding: 'utf8', env: Object.assign({}, process.env, {PYTHONIOENCODING: 'utf-8'}), input: JSON.stringify([manifest, manifest.replace(/versionCode="\d+"/, 'versionCode="109999"').replace(/versionName="[^"]+"/, 'versionName="10.99.9.9"').replace(/<!--[\s\S]*?-->/g, '').replace(/\r?\n/g, '\r\n'), manifest.replace('</application>', '<activity android:name=".X" /></application>'), both[1], manifest.replace(' android:priority="999"', '')]).replace(/[\u0080-\uffff]/g, c => '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0'))});
const ids = py.status === 0 ? JSON.parse(py.stdout) : [];
check(ids.length === 5 && ids[0] === ids[1] && ids[0] !== ids[2] && ids[0] !== ids[3] && ids[4] === ids[0] && manifest.includes('android:priority="999"'), '只改版本号、开机的先后，不用重新安装；动了清单别的地方才用', ids[0] || String(py.stderr || py.error).slice(-300));
/* 1.5.0 到现在都是这两个。变了的话，装着旧版的人都得经过系统安装器：确定要这样，再来改这里 */
check(ids[0] === '4798aad635e2bbaf' && ids[3] === 'b6684b5d39abbf02', '外壳的编号没变，装着旧版的都能自己换上', ids[0] + ' ' + ids[3]);

console.log('== 车上的底线');
const src = Object.keys(java).map(k => java[k].replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')).join('\n');
/* 实车上连过车厂的车辆服务，触发了整车保护重启 */
check(!/com\.gwm\.android\.adapter|gwm_adapter|IGwmAdapter/.test(src), '不碰车厂的车辆服务');
check(!/"[^"\n]*(?:\bslay\b|\bshutdown\b|\breboot\b|slog2info [^"]*-c\b)/.test(src), '不结束别人的进程、不重启、不清日志');
const etc = Object.keys(java).filter(k => /\/etc\/nobo_audio/.test(java[k].replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')));
/* 安卓 9 的网络缓冲会被系统播放器弄坏，没套 Net 的联网会闪退 */
const naked = Object.keys(java).filter(k => /\.openConnection\(/.test(java[k]) && !/Net\.run\(/.test(java[k]));
check(Object.keys(java).some(k => /\.openConnection\(/.test(java[k])) && !naked.length, '联网都套着 Net', naked.join(' '));
check(etc.join() === 'FactorySound', '只有“换回原厂锁车音文件”会写车外系统的 /etc', etc.join(' '));

/* 界面检查是按 test.sh 里的名单跑的，新加的一步忘了写进去，就一直没跑过 */
const walks = all(/^  async (\w+)\(/gm, read('test/browser.js')).concat(all(/^    async (\w+)\(/gm, read('test/deck.js'))), named = (read('test.sh').match(/together "[^"]*" \S+ one (.+)/) || ['', ''])[1].split(/[ ,]+/);
check(walks.length > 9 && !lack(walks, named).length && !lack(named, walks).length, '界面检查的每一步都会跑到', lack(walks, named).concat(lack(named, walks)).join(' ') || walks.length + ' 步');

console.log(bad ? bad + ' 项失败' : '全部通过');
process.exit(bad ? 1 : 0);
