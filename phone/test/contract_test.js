/*
 * 手机端界面、手机端原生代码、车机端开放的接口，三边对不对得上。只读文件，不需要手机。
 * 用法：node phone/test/contract_test.js
 */
const fs = require('fs'), path = require('path'), vm = require('vm');
const ROOT = path.join(__dirname, '..'), CAR = path.join(ROOT, '../car'), SRC = path.join(ROOT, 'src/com/car/talk/phone');
const read = (f, r) => fs.readFileSync(path.join(r || ROOT, f), 'utf8');
const java = {};
fs.readdirSync(SRC).forEach(f => { java[f.replace('.java', '')] = fs.readFileSync(path.join(SRC, f), 'utf8'); });
const carJava = f => read('src/com/car/talk/' + f + '.java', CAR), update = read('../shared/src/com/car/talk/link/Update.java');
const ui = read('assets/ui/ui.js'), back2 = read('assets/ui/back.js'), learn = read('assets/ui/learn.js'), mind = read('assets/ui/mind.js'), jig = read('assets/ui/jig.js'), guide = read('assets/ui/guide.js'), auto = read('assets/ui/auto.js'), credit = read('assets/ui/credit.js'), letter = read('assets/ui/letter.js'), song = read('assets/ui/song.js'), voice = read('assets/ui/voice.js'), guard = read('assets/ui/guard.js'), morph = read('assets/ui/morph.js'), deck = read('assets/ui/deck.js'), disk = read('assets/ui/disk.js'), every = learn + mind + auto + guide + credit + letter + jig + song + ui + voice + guard + morph + deck + disk, mine1 = ui + deck + disk, css = read('assets/ui/ui.css'), html = read('assets/ui/index.html'), manifest = read('AndroidManifest.xml');

let bad = 0;
function check(ok, name, detail) {
  if (!ok) bad++;
  console.log((ok ? '  通过  ' : '  失败  ') + name + (detail ? '：' + detail : ''));
}
const all = (re, s) => { const a = new Set(); s.replace(re, (m, x) => { a.add(x); return m; }); return [...a]; };
const lack = (a, b) => a.filter(x => !b.includes(x));

console.log('== 接口');
const win = {location: {search: ''}, __SAY: JSON.parse(read('assets/say/index.json', CAR)), __RADIO: JSON.parse(read('assets/radio.json', CAR)), URLSearchParams, setInterval() { }, setTimeout() { }, Date, Math, JSON, Object, console};
win.window = win;
vm.runInNewContext(read('test/mock_host.js', CAR), win);
vm.runInNewContext(read('test/mock_phone.js'), win);
const calls = [].concat(...(mine1.match(/\bapi\([^,)]+/g) || []).map(s => all(/'((?:me|car)\/[\w/]*\w)'/g, s)));
const me = calls.filter(x => x.startsWith('me/')), car = calls.filter(x => x.startsWith('car/')).map(x => x.slice(4));
/* 放歌的接口都从 songApi、songSet 走，前面的 music/ 它们自己加 */
car.push(...[].concat(...every.match(/\bsong(?:Api|Set)\([^,)]+/g).map(s => all(/'(\w+)'/g, s))).map(x => 'music/' + x));
/* 对 AI 设置、合记忆库是手机的原生代码自己去问车机的，页面不经手 */
car.push(...all(/link\.call\("([\w/]+)"/g, Object.values(java).join('\n')));
const uMe = [...new Set(me)], uCar = [...new Set(car)], host = all(/case "(me\/[\w/]+)"/g, java.Host), pl = carJava('PhoneLink');
const open = all(/"([\w/]+)"/g, pl.slice(pl.indexOf('Set<String> OPEN'), pl.indexOf('private static final Set<String> SLOW')));
const native = all(/case "\/api\/([\w/]+)"/g, carJava('TalkHost'));
check(uMe.length > 15 && !lack(uMe, host).length, '用到的手机接口原生都有', lack(uMe, host).join(' ') || uMe.length + ' 个');
check(!lack(host, uMe).length, '手机原生没有多余的接口', lack(host, uMe).join(' '));
check(!lack(uMe, Object.keys(win.__phone.api)).length, '假接口都有', lack(uMe, Object.keys(win.__phone.api)).join(' '));
check(uCar.length > 20 && !lack(uCar, open).length, '用到的车机接口都对手机开放', lack(uCar, open).join(' ') || uCar.length + ' 个');
/* 只有旧手机端还在用的：diag 是 1.0.0 的，现在改成导出日志了；music/align 是 1.10.1 以前对齐车里车外用的，现在只从一边出声 */
const OLD = ['diag', 'music/align'];
check(!lack(open, uCar.concat(OLD)).length, '车机没有对手机多开放什么', lack(open, uCar.concat(OLD)).join(' '));
check(!lack(open, native).length, '开放的接口车机真的有', lack(open, native).join(' '));
check(!open.some(x => /^(rec|log|channel|sig|phone|reset|talk\/start|file)/.test(x)), '开车里话筒、改连接参数、恢复默认设置都不开放', open.filter(x => /^(rec|log|channel|sig|phone|reset|talk\/start|file)/.test(x)).join(' '));

console.log('== 字段');
const puts = src => all(/put\("(\w+)"/g, src);
const st = java.Host.slice(java.Host.indexOf('private JSONObject state()')), q = Object.keys(win.__phone.api['me/state']()).filter(k => k !== 'bar');
check(!lack(q, puts(st)).length, '假的手机状态和原生一致', lack(q, puts(st)).join(' ') || q.length + ' 个');
const readQ = all(/\bQ\.(\w+)/g, mine1);
check(!lack(readQ, puts(st).concat('from')).length, '页面读的手机状态都有', lack(readQ, puts(st).concat('from')).join(' ') || readQ.length + ' 个');
/* 变声的账号：没连车机时存在手机上，送到车机就删；Token 不给界面、不进日志 */
const hubMorph = java.Hub.slice(java.Hub.indexOf('JSONObject morph(JSONObject b)')), mset = read('../shared/src/com/car/talk/link/MorphSet.java'), mjson = mset.slice(mset.indexOf('JSONObject json()'));
check(!lack(Object.keys(win.__phone.api['me/state']().morph).concat(all(/\bQ\.morph\.(\w+)/g, ui)), puts(hubMorph)).length && !lack(Object.keys(win.__phone.api['me/morph']({})), puts(mjson + hubMorph).concat('ok')).length, '变声的字段手机也对得上', Object.keys(win.__phone.api['me/morph']({})).join(' '));
check(!/put\("token"/.test(mjson + hubMorph) && /SHY = [^;]*"me\/morph"[^;]*"car\/morph"/.test(java.Host) && !/morph\.json|MorphSet|\.token\(\)/.test(java.Report + java.Files + java.Brief) && /getNoBackupFilesDir\(\), "morph\.json"/.test(java.Hub) && /if \(ok && morph\.whole\(\) == all\) morph\.drop\(\)/.test(java.Hub), '变声的 Token 不给界面、不进日志，送到车机后手机上就删掉');
const upJava = puts(update.slice(update.indexOf('public JSONObject json('), update.indexOf('private JSONObject release()'))), upMock = Object.keys(win.__phone.api['me/state']().up.phone);
const readUp = [...new Set(all(/\bu\.(\w+)/g, ui.slice(ui.indexOf('function part('), ui.indexOf('function hostSheet'))).concat(all(/\bQ\.up\.\w+\.(\w+)/g, ui)))];
check(readUp.length > 5 && !lack(readUp.concat(upMock), upJava).length, '软件更新的字段对得上', lack(readUp.concat(upMock), upJava).join(' ') || readUp.join(' '));
const job = Object.keys((() => { win.__phone.api['me/send']({kind: 'file'}); return win.__phone.d.jobs[0]; })()), jobJava = java.Files.slice(java.Files.indexOf('JSONArray json()'));
check(!lack(all(/\bj\.(\w+)/g, ui.slice(ui.indexOf('function jobs('), ui.indexOf('var forBall')) + ui.slice(ui.indexOf('function part('))), puts(jobJava)).length && !lack(job, puts(jobJava)).length, '传文件的状态对得上', lack(job, puts(jobJava)).join(' '));
const mock = win.__mock.api;
mock['music/play']({id: 'm1'});
mock.play({ref: 'lib:s1'});
const mindJs = read('../shared/src/com/car/talk/link/Mind.java'), md = win.__phone.api['me/mind']({}), mindPut = puts(mindJs.slice(mindJs.indexOf('JSONObject json()'), mindJs.indexOf('private synchronized int begin')));
check(!lack(Object.keys(md), mindPut.concat('ok', 'car')).length && !lack(Object.keys(md.car), puts(java.Twin)).length, 'AI 助手的字段原生都给', Object.keys(md.car).join(' '));
const data = {S: mock.state(), U: mock.setup(), M: mock.music({}).play, K: mock.music({}).sing, LY: mock['music/lyrics'](), C: mock.scene().scene}, shows = song + mine1;
Object.keys(data).forEach(k => {
  const o = data[k], wrong = [];
  shows.replace(new RegExp('\\b' + k + '\\.(\\w+)(?:\\.(\\w+))?', 'g'), (m, a, b, at) => {
    if (/[\w.$]/.test(shows[at - 1])) return m;
    if (!(a in o) && !(k === 'S' && a === 'at')) wrong.push(m);
    else if (b && o[a] && typeof o[a] === 'object' && !Array.isArray(o[a]) && !(b in o[a])) wrong.push(m);
    return m;
  });
  check(!wrong.length, '页面读的车机 ' + k + '.* 都存在', [...new Set(wrong)].join(' '));
});
const th = carJava('TalkHost'), sbAt = th.indexOf('private JSONObject settings('), sb = th.slice(sbAt, th.indexOf('\n    }\n', sbAt));
const keys = all(/\b(?:seg|sw)\('car\.(\w+)'/g, ui).concat('ball_op', 'say_who', 'mode');
check(keys.length > 8 && keys.every(k => sb.includes('"' + k + '"')), '每个车机设置项车机都会存', keys.filter(k => !sb.includes('"' + k + '"')).join(' ') || keys.join(' '));
const mine = all(/\b(?:seg|sw)\('me\.(\w+)'/g, ui).concat('mode', 'to'), sett = java.Host.slice(java.Host.indexOf('case "me/set"'), java.Host.indexOf('case "me/mic"'));
check(mine.every(k => sett.includes('"' + k + '"')), '每个手机设置项手机都会存', mine.join(' '));
const said = all(/hornSheet\('(\w+)'/g, ui);
check(said.length === 2 && Object.keys(win.__phone.api['me/state']().said).sort().join() === said.sort().join() && said.every(k => sett.includes('"said_' + k + '"') && st.includes('.put("' + k + '", sp.getBoolean("said_' + k + '"')), '「下次不再提示」手机记得住', said.join(' '));

console.log('== 手机和车机之间的话');
/* 主连接上来回的消息：一头发的，另一头得认得 */
const kinds = src => all(/put\("t", "(\w+)"/g, src).concat(all(/\\"t\\":\\"(\w+)\\"/g, src)), heard = src => all(/"(\w+)"\.equals\(t\)/g, src).concat(all(/case "(\w+)":/g, src));
const cl = java.CarLink, up = [...new Set(kinds(cl).concat(kinds(java.Talker)))], down = [...new Set(kinds(pl))];
check(up.length >= 5 && !lack(up, heard(pl)).length, '手机发的车机都认得', lack(up, heard(pl)).join(' ') || up.join(' '));
/* pong 不用专门认：收到任何东西都算车机还在 */
check(down.length >= 5 && !lack(down, heard(cl).concat('pong')).length, '车机发的手机都认得', lack(down, heard(cl).concat('pong')).join(' ') || down.join(' '));

/* 主连接与 K 歌话筒各走一条线。临时掉线可以重连，明确断开要把两条都关掉。 */
const linkStop = pl.slice(pl.indexOf('private void stop()'), pl.indexOf('JSONObject json()'));
check(linkStop.includes('s.bye(') && linkStop.includes('Sing.get(app).stop('), '关闭「允许手机连接」要通知主连接并关掉所有话筒');
const linkDrop = pl.slice(pl.indexOf('void op('), pl.indexOf('int sig()'));
check(linkDrop.includes('disconnect(s.id,') && linkDrop.includes('disconnect(id,') && linkDrop.includes('.op("drop", 0, id)') && linkDrop.includes('s.id.equals(id)') && !linkDrop.includes('.stop('), '断开和移除都只关对应手机的话筒，访客没有主连接也能移除');
const bye = cl.slice(cl.indexOf('"bye".equals(t)'), cl.indexOf('void call(String path, JSONObject body, final Reply'));
check(bye.includes('GUEST') && bye.includes('ear.stopAll(') && bye.includes('else ear.disconnected(') && /void disconnected\(String why\)\s*\{\s*singer\.on\(false\);\s*stopAll\(why\)/.test(java.Hub), '主动断开同时关喊话和 K 歌，访客仍可唱歌');
check(cl.slice(cl.indexOf('void forget('), cl.indexOf('boolean on()')).includes('ear.disconnected(') && /case "me\/leave": hub\.quit\(\)/.test(java.Host), '手机自己断开、移除配对也要关麦');

/* 传文件：手机会传、会取的种类，车机都得会 */
const pf = carJava('PhoneFiles'), puts1 = [...new Set(all(/\bsend:(\w+)'/g, ui).concat(all(/\bsend\('(\w+)'\)/g, ui), all(/\.blob\([^;]*?"(\w+)" : "\w+"/g, java.Host), all(/\.blob\([^;]*?" *: "(\w+)"/g, java.Host), all(/j\.kind = oldCar\(\) \? "\w+" : "(\w+)"/g, java.Files), all(/j\.kind = "(bg)"/g, java.Files)))];
check(puts1.length >= 8 && puts1.every(k => pf.includes('case "' + k + '":')), '手机会传的车机都会收', puts1.filter(k => !pf.includes('case "' + k + '":')).join(' ') || puts1.join(' '));
check(/j\.kind = "log"/.test(java.Files) && /"log"\.equals\(kind\)/.test(pf), '车机会给日志');
check(!lack(all(/\bb\.(\w+)/g, back2).concat(all(/\b(?:BG|CB)\.(\w+)/g, ui)), all(/put\("(\w+)"/g, read('../shared/src/com/car/talk/link/Backdrop.java'))).length, '背景的字段原生都给');
check(/<script src="back\.js"><\/script>\s*<script src="jig\.js"><\/script>\s*<script src="song\.js"><\/script>\s*<script src="ui\.js">/.test(html), '页面先装取景、长按排一排、唱歌，再装界面');
check(['deck', 'disk'].every(n => html.indexOf('"' + n + '.js"') > 0 && html.indexOf('"' + n + '.js"') < html.indexOf('"ui.js"')), '座舱那几页、管文件的那一页也在界面前面装好');

console.log('== 座舱');
/* 车机那一头：能做哪几样、回话里有什么，都在座舱核心的这几个类里 */
const COCKPIT = path.join(ROOT, '../cockpit'), core = f => read('core/src/com/cockpitlab/core/' + f + '.java', COCKPIT), side = core('net/PhoneSide'), says = side + core('sig/SteerHeat') + core('net/FileDesk'), cabin = win.__phone.deckAsk;
const acts2 = [...new Set(all(/\bact: '(\w+)'/g, deck + disk))];
check(acts2.length > 6 && acts2.every(a => side.includes('act.equals("' + a + '")')), '手机要座舱做的，座舱都肯做', acts2.join(' '));
const deep = o => o && typeof o === 'object' ? [].concat(...(Array.isArray(o) ? o.map(deep) : Object.keys(o).map(k => [k].concat(deep(o[k]))))) : [], told = [...new Set(deep(cabin({act: 'state'})))];
check(told.length > 20 && told.every(k => says.includes('"' + k + '"')), '假的座舱说的话和真的一样', told.filter(k => !says.includes('"' + k + '"')).join(' ') || told.length + ' 项');
const fields = [...new Set(all(/\bs\.(\w+)/g, deck.slice(deck.indexOf('function castRows'))).concat(all(/\b(?:o|h|c)\.(\w+)/g, deck.slice(deck.indexOf('function eyeWhy'), deck.indexOf('function deckLooks')))))].filter(k => !/^(filter|map|length|page|id)$/.test(k));
check(fields.length > 12 && !lack(fields, told.concat(all(/'(\w+)'/g, 'length'))).length, '页面读的座舱情况都有', lack(fields, told).join(' ') || fields.join(' '));
const looks = core('theme/Looks'), list = n => { const a = looks.slice(looks.indexOf('String[] ' + n + ' = {')).split(';')[0].match(/"[^"]*"/g).map(x => x.slice(1, -1)); return a.filter((x, i) => i % 2 === 0).map((x, i) => ({id: x, name: a[i * 2 + 1]})); }, has = cabin({act: 'looks'});
check(String(JSON.stringify(has.theme)) === JSON.stringify(list('CLUSTER')) && JSON.stringify(has.cluster) === JSON.stringify(list('BOARD')) && JSON.stringify(has.hud) === JSON.stringify(list('HUD')), '主题、模板的名单和车机上的一样', [has.theme, has.cluster, has.hud].map(x => x.length).join(' '));
const arts = [].concat(list('CLUSTER').map(x => x.id), list('BOARD').filter(x => x.id && x.id !== 'own').map(x => 'set-' + x.id), ...list('HUD').filter(x => x.id !== 'own').map(x => ['hud-' + x.id, 'hud-' + x.id + '-mid'])), lost = arts.filter(n => !fs.existsSync(path.join(COCKPIT, 'web/art/thumb', n + '.webp')));
check(arts.length > 30 && !lost.length, '每一种都有小图能取', lost.join(' ') || arts.length + ' 张');
/* 手机上说「在车机的哪里打开」，那里真的得有这几个字 */
const there = fs.readdirSync(path.join(COCKPIT, 'web/js')).filter(f => f.endsWith('.js')).map(f => read('web/js/' + f, COCKPIT)).join('') + read('assets/ui/cockpit.js', CAR) + read('assets/ui/ui.js', CAR), words = ['影像', '环视摄像头', '手机远程看', '方向盘加热', '去打开', '仪表盘', '启用仪表盘功能', '重新安装', '座舱'];
check(words.every(x => deck.includes(x) && there.includes(x)), '说到车机上的地方，车机上真的有', words.filter(x => !deck.includes(x) || !there.includes(x)).join(' ') || words.join(' '));
/* 管文件：要做的几样车机都会，问的时候带的、回话里读的，名字都对得上；假的座舱和真的说一样的话 */
const diskDo = [...new Set(all(/\bbox(?:Ask|Work|Quick)\('(\w+)'/g, disk).concat(['move', 'copy']))], fdesk = core('net/FileDesk'), fbox = core('net/FileBox');
check(diskDo.length > 7 && diskDo.every(d => fdesk.includes('d.equals("' + d + '")')), '管文件要做的，车机都会', diskDo.join(' '));
const handed = [...new Set(all(/\b(root|path|paths|name|toRoot|toPath): /g, disk))];
check(handed.length === 6 && handed.every(k => fdesk.includes('"' + k + '"')), '说是哪几个文件的写法，车机看得懂', handed.join(' '));
const askDisk = b => cabin(Object.assign({act: 'files', root: 'disk'}, b)), replied = [...new Set(deep([askDisk({do: 'list', path: 'Download'}), askDisk({do: 'count', paths: ['Download']}), askDisk({do: 'copy', paths: ['Music'], toRoot: 'disk', toPath: 'Movies'})]))];
check(replied.length > 18 && replied.every(k => (fdesk + fbox).includes('"' + k + '"')), '假的车机存储回的话和真的一样', replied.filter(k => !(fdesk + fbox).includes('"' + k + '"')).join(' ') || replied.length + ' 项');
const looked = [...new Set(all(/\b(?:q|R|r|d|j)\.(\w+)/g, disk))].filter(k => !/^(n|ok|error|down|length|then|getFullYear|up|state)$/.test(k));
check(looked.length > 14 && !lack(looked, replied.concat('job')).length, '页面读的文件情况都有', lack(looked, replied.concat('job')).join(' ') || looked.join(' '));
check(/down/.test(read('src/com/car/talk/CockpitLink.java', CAR)) && /d\.down/.test(disk), '座舱没起来，车机说得清，手机不再一个个文件夹试');
const ops = [...new Set(all(/\bop: '(\w+)'/g, deck.slice(deck.indexOf('看摄像头 ----------'))).concat(all(/eyePlace\('(\w+)'\)/g, deck), 'place'))];
check(ops.length > 4 && ops.every(x => (java.Host + java.MainActivity).includes('equals("' + x + '")') || x === 'place' && /b\.has\("at"\)/.test(java.MainActivity)), '看摄像头的每一种吩咐，原生都认得', ops.join(' '));

console.log('== 页面');
const twin = require('../../tools/dups.js')({back: back2, learn, mind, auto, guide, guard, morph, credit, letter, jig, song, deck, disk, ui});
check(!twin.length, '动作和函数没有重名，不会一个顶掉另一个', twin.join(' '));
const Do = ui.slice(ui.indexOf('var Do = {')) + mind.slice(mind.indexOf('var MindDo = {')) + auto.slice(auto.indexOf('var AutoDo = {')) + song.slice(song.indexOf('var SongDo = {')) + voice.slice(voice.indexOf('var VoiceDo = {')) + guard.slice(guard.indexOf('var GuardDo = {')) + morph.slice(morph.indexOf('var MorphDo = {')) + deck.slice(deck.indexOf('var DeckDo = {')) + disk.slice(disk.indexOf('var DiskDo = {')), acts = all(/data-do="(\w+)[:"']/g, every).concat(all(/\bbtn\('(\w+)/g, every), all(/\b(?:seg|sw)\('(\w+)'/g, song + mine1), all(/data-hold="(\w+)/g, mine1));
const noAct = acts.filter(a => !new RegExp("(?:^|[\\s,{])'?" + a + "'?\\s*[:,]").test(Do));
check(!noAct.length, '每个按钮都有动作', noAct.join(' ') || acts.length + ' 种');
const icons = all(/\b(\w+): 'M/g, ui), want = all(/\bsvg\('(\w+)'\)/g, every).concat(all(/\bbtn\('[^']*'(?: \+ \w+)?, [^()]*?, '[\w ]*', '(\w+)'\)/g, song + mine1));
check(icons.length > 10 && !lack(want, icons).length, '用到的图标都画了', lack(want, icons).join(' '));
const back = [...new Set([].concat(...Object.values(java).map(s => all(/\bjs\("(?:window\.\w+&&)?(\w+)\(/g, s))))];
check(back.length >= 4 && back.every(n => new RegExp('window\\.' + n + '\\b|function ' + n + '\\(').test(mine1)), '原生回调的函数页面都有', back.join(' '));
const pages = all(/'page:(\w+)'/g, ui), P = ui.slice(ui.indexOf('var P = {'), ui.indexOf('function hostSheet'));
check(pages.every(p => new RegExp('\\n  ' + p + ': function').test(P)), '每个设置子页都画了', pages.join(' '));
/* 老手机的 WebView 可能停在很旧的版本，和车机用同一条线 */
const code = (back2 + every).replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, ''), style = css.replace(/\/\*[\s\S]*?\*\//g, '');
const newJs = code.match(/\?\.[a-zA-Z_[(]|\?\?|\.flat\(|\.flatMap\(|\.replaceAll\(|\.at\(-|fromEntries|#[a-z]+\s*=/g) || [];
check(!newJs.length, '脚本没用旧手机不认识的写法', newJs.join(' '));
const newCss = style.match(/(?:^|[;{])\s*(?:gap|row-gap|column-gap|inset|aspect-ratio|backdrop-filter)\s*:|\b(?:clamp|min|max)\(|conic-gradient|:is\(|:where\(|:has\(|\ddvh/gm) || [];
check(!newCss.length, '样式没用旧手机不认识的写法', newCss.join(' '));
const bold = require('../../car/test/glyphs.js')(path.join(CAR, 'assets/ui/fonts/NotoSansSC-Bold.woff2'));
const shown = [html].concat(every, Object.values(java)).map(s => s.replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '')).join('');
const gone = [...new Set(shown.match(/[\u3000-\u30ff\u4e00-\u9fff\uff00-\uffef]/g))].filter(c => !bold.has(c.codePointAt(0)));
check(!gone.length, '自带的粗体字库不缺字', gone.join(''));

console.log('== 打包');
const cm = read('AndroidManifest.xml', CAR), ver = s => [s.match(/versionName="([^"]+)"/)[1], +s.match(/versionCode="(\d+)"/)[1]], [name, num] = ver(manifest);
check(String(ver(cm)) === String([name, num]), '两个 App 版本号一样，一起发布', ver(cm).join(' / ') + ' 和 ' + name + ' / ' + num);
check(new RegExp('^## ' + name.replace(/\./g, '\\.') + '\\n+[^#\\s]', 'm').test(fs.readFileSync(path.join(ROOT, '../CHANGELOG.md'), 'utf8').replace(/\r/g, '')), '更新记录里写了这一版', name);
/* pre 号和真正发布用的代号都由 tools/version.sh 看着标签算，它自己有自检 */
const [v1, v2, v3] = name.split('.').map(Number), code2 = v1 * 10000 + v2 * 100 + v3 * 10;
check(/^\d+\.\d+\.\d+$/.test(name) && (num === code2 || v3 > 9), '版本号只写三个数，pre 号发布时自己加；代号照着版本号写', name + ' / ' + num + (num === code2 ? '' : '，该是 ' + code2));
check([manifest, cm].every(m => m.includes('android:authorities="' + m.match(/package="([^"]+)"/)[1] + '.give"') && /android:name="com\.car\.talk\.link\.Give"[\s\S]{0,120}exported="false"/.test(m) && m.includes('REQUEST_INSTALL_PACKAGES')), '安装包和日志包只递给点名的软件');
const parts = all(/android:name="\.(\w+)"/g, manifest), perms = all(/uses-permission android:name="android\.permission\.(\w+)"/g, manifest);
check(parts.every(p => java[p]), '清单里的组件都有代码', parts.join(' '));
check(perms.includes('RECORD_AUDIO') && !perms.some(p => /LOCATION|CONTACTS|READ_PHONE|CALL|SMS|CAMERA|READ_EXTERNAL|MANAGE|QUERY_ALL/.test(p)), '没要用不着的权限', perms.join(' '));
check(/allowBackup="false"/.test(manifest), '配对钥匙不进系统备份');

/* 界面检查是按 test.sh 里的名单跑的，新加的一步忘了写进去，就一直没跑过 */
const walks = all(/^  async (\w+)\(/gm, read('test/browser.js')), named = (read('test.sh').match(/together "[^"]*" \S+ one (.+)/) || ['', ''])[1].split(/[ ,]+/);
check(walks.length > 9 && !lack(walks, named).length && !lack(named, walks).length, '界面检查的每一步都会跑到', lack(walks, named).concat(lack(named, walks)).join(' ') || walks.length + ' 步');

console.log(bad ? bad + ' 项失败' : '全部通过');
process.exit(bad ? 1 : 0);
