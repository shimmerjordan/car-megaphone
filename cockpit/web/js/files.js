/* “文件”页：看、删、改名、复制、移动车机里的文件。S、call、run、draw、poll 在 center.js 里 */
'use strict';
const Box = {root: '', path: '', items: null, bad: '', roots: [], pick: {}, clip: null, sort: 'at', most: 200, job: 0};
const KIND = [['pc', /\.(jpe?g|png|webp|gif|bmp|heic)$/i], ['vd', /\.(mp4|mkv|webm|mov|avi|ts|3gp|flv|m4v)$/i], ['sd', /\.(mp3|flac|wav|m4a|aac|ogg|ape|opus|wma|lrc)$/i], ['apk', /\.apk$/i], ['zip', /\.(zip|rar|7z|tar|gz|car)$/i]], kindOf = n => (KIND.filter(k => k[1].test(n))[0] || ['doc'])[0];
const canSee = n => /\.(jpe?g|png|webp|gif|bmp)$/i.test(n), two = n => (n < 10 ? '0' : '') + n, when = t => { const d = new Date(t); return d.getFullYear() + '-' + two(d.getMonth() + 1) + '-' + two(d.getDate()) + ' ' + two(d.getHours()) + ':' + two(d.getMinutes()); };
const gb = n => n >= 1e9 ? (n / 1e9).toFixed(1) + ' GB' : n >= 1e6 ? (n / 1e6).toFixed(1) + ' MB' : n >= 1e3 ? Math.round(n / 1e3) + ' KB' : (n || 0) + ' B', fdo = (d, o) => call(Object.assign({act: 'files', do: d}, o));
const picked = () => Object.keys(Box.pick), inTo = n => (Box.path ? Box.path + '/' : '') + n, rootOf = id => Box.roots.filter(r => r.id === id)[0] || {name: id, write: false};
/* 整个存储排最前，再是 U 盘 */
const tidy = l => l.filter(r => r.id === 'disk').concat(l.filter(r => r.id.slice(0, 3) === 'usb'), l.filter(r => r.id !== 'disk' && r.id.slice(0, 3) !== 'usb'));
function goDir(root, path) {
  const same = root === Box.root && path === Box.path; Box.root = root; Box.path = path; Box.pick = {}; if (!same) { Box.items = null; Box.most = 200; $('#body').scrollTop = 0; } draw();
  return fdo('list', {root, path}).then(r => { if (Box.root !== root || Box.path !== path) return; Box.items = r.items; Box.roots = tidy(r.roots); Box.bad = ''; draw(); }, e => { Box.items = []; Box.bad = e.error; draw(); });
}
/* 第一次进来：有整个存储就从它开始，没有权限就从应用自己的文件夹开始 */
const filesIn = () => { if (Box.root) return goDir(Box.root, Box.path); fdo('list', {root: 'inbox', path: ''}).then(r => { Box.roots = tidy(r.roots); goDir(Box.roots.some(q => q.id === 'disk') ? 'disk' : Box.roots.some(q => q.id === 'shared') ? 'shared' : 'inbox', ''); }, e => { Box.items = []; Box.bad = e.error; draw(); }); };
const BY = {at: (a, b) => b.at - a.at, name: (a, b) => a.name.localeCompare(b.name, 'zh'), size: (a, b) => b.size - a.size};
function filesPage() {
  const R = rootOf(Box.root), all = R.all > 0 && (Box.root === 'disk' || Box.root.slice(0, 3) === 'usb' || Box.root === 'shared') ? '剩 ' + gb(R.free) + '，共 ' + gb(R.all) : '', l = (Box.items || []).slice().sort((a, b) => a.dir !== b.dir ? (a.dir ? -1 : 1) : BY[Box.sort](a, b)), fixed = Box.root === 'themes' || Box.root === 'images' || Box.root === 'media', disk = source('存储');
  return (disk && disk.action ? '<div class=box>' + row('还看不到整个车机存储', '允许以后，U 盘和下载目录也能看', btn('去允许', 'source', '存储', 'go')) + '</div>' : '')
    + '<div class=chips>' + Box.roots.map(r => btn(esc(r.name), 'root', r.id, 'sm' + (r.id === Box.root ? ' on' : ''))).join('') + '</div>'
    + row(Box.path ? Box.path.split('/').join(' › ') : R.name, Box.path ? R.name : all + (all && !R.write ? '，' : '') + (R.write || !Box.root ? '' : '只能看'), (Box.path ? btn('上一层', 'fup', '', 'sm') : '') + (R.write && !fixed ? btn('新建文件夹', 'fmkdir', '', 'sm') : ''))
    + (l.length > 1 ? '<div class=seg style="margin-bottom:.1rem">' + [['at', '最近的在前'], ['name', '按名字'], ['size', '大的在前']].map(q => '<button data-do=fsort data-v=' + q[0] + (Box.sort === q[0] ? ' class=on' : '') + '>' + q[1] + '</button>').join('') + '</div>' : '')
    + (Box.bad ? '<p class="empty no">' + esc(Box.bad) + '</p>' : Box.items == null ? '<p class=empty>正在读…</p>' : !l.length ? '<p class=empty>这里是空的</p>' : l.slice(0, Box.most).map(q => { const k = q.dir ? 'dir' : kindOf(q.name), m = q.name.match(/\.([a-z0-9]{1,4})$/i);
      return '<div class="fr' + (Box.pick[q.name] ? ' on' : '') + '" data-do=fopen data-v="' + esc(q.name) + '"><i class="fi ' + k + '">' + (q.dir ? '' : m ? m[1] : '') + '</i><div class=x><b>' + esc(q.name) + '</b><small>' + when(q.at) + (q.dir ? '' : '　' + gb(q.size)) + '</small></div><i class=ck data-do=fpick data-v="' + esc(q.name) + '"></i></div>'; }).join('')
      + (l.length > Box.most ? '<p class=empty>' + btn('还有 ' + (l.length - Box.most) + ' 个，接着显示', 'fmore') + '</p>' : '') + (l.length >= 3000 ? '<p class=empty>太多了，只列出 3000 个</p>' : ''));
}
/* 底下那一条：正在做的事、选中了几个、复制到哪里 */
function filesBar() {
  const j = S && S.job, n = picked().length, w = rootOf(Box.root).write;
  if (j && !j.over) return '<div class=x>正在' + j.what + '　' + esc(j.name) + '<div class=bar><i style="width:' + Math.min(100, j.total ? j.done * 100 / j.total : 0) + '%"></i></div></div>' + btn('停下', 'fstop');
  if (Box.clip) return '<div class=x>' + (Box.clip.move ? '移动 ' : '复制 ') + Box.clip.names.length + ' 个到哪里？<small>打开要放的文件夹，再点“放这里”</small></div>' + btn('取消', 'fdrop') + btn('放这里', 'fpaste', '', 'go', !w);
  if (n) return '<div class=x>选了 ' + n + ' 个</div>' + (n === 1 && /\.apk$/i.test(picked()[0]) ? btn('安装', 'fapk') : '') + (n === 1 && w ? btn('改名', 'fname') : '') + btn('复制', 'fcopy') + (w ? btn('移动', 'fmove') + btn('删除', 'fkill', '', 'bad') : '') + btn('取消', 'fnone');
  return '';
}
const paths = () => picked().map(inTo), fdone = p => p.then(r => { poll(); return r; }, e => { say(e.error); poll(); });
const FILE_DO = {
  root: v => goDir(v, ''), fup: () => goDir(Box.root, Box.path.split('/').slice(0, -1).join('/')), fsort: v => { Box.sort = v; draw(); }, fmore: () => { Box.most += 400; draw(); }, fnone: () => { Box.pick = {}; draw(); }, fdrop: () => { Box.clip = null; draw(); }, fstop: () => fdone(fdo('stop')),
  fcopy: () => { Box.clip = {root: Box.root, names: paths()}; Box.pick = {}; draw(); }, fmove: () => { FILE_DO.fcopy(); Box.clip.move = 1; draw(); },
  fpaste: () => { const k = Box.clip; Box.clip = null; fdone(fdo(k.move ? 'move' : 'copy', {root: k.root, paths: k.names, toRoot: Box.root, toPath: Box.path}).catch(e => { Box.clip = k; throw e; })); },
  fmkdir: () => Sheet.type('新建文件夹', '', '名字', v => v.trim() && fdo('mkdir', {root: Box.root, path: inTo(v.trim())}).then(() => goDir(Box.root, Box.path), e => say(e.error))),
  fname: () => { const n = picked()[0]; Sheet.type('改名', n, '新名字', v => { v = v.trim(); if (v && v !== n) fdo('rename', {root: Box.root, path: inTo(n), name: v}).then(() => goDir(Box.root, Box.path), e => say(e.error)); }); },
  fapk: () => run({act: 'install', root: Box.root, path: paths()[0]}).then(() => FILE_DO.fnone()),
  fkill: () => { const l = paths(); fdo('count', {root: Box.root, paths: l}).then(r => ask('删除“' + picked()[0] + '”' + (l.length > 1 ? '等 ' + l.length + ' 个' : '') + '？', (r.dirs ? '里面一共 ' : '') + (r.more ? '超过 ' : '') + r.files + ' 个文件，' + gb(r.bytes) + '。\n删掉就没了，车机没有回收站。', [['删除', () => { Box.pick = {}; fdone(fdo('delete', {root: Box.root, paths: l})); }, 'bad']]), e => say(e.error)); },
  fpick: n => { if (Box.clip) return; if (Box.pick[n]) delete Box.pick[n]; else Box.pick[n] = 1; draw(); },
  fopen: n => {
    if (Box.clip == null && picked().length) return FILE_DO.fpick(n); const q = Box.items.filter(i => i.name === n)[0]; if (!q) return; if (q.dir) return goDir(Box.root, inTo(q.name)); if (Box.clip) return;
    if (canSee(q.name) && q.size < 4e7) { $('#pic').className = 'on'; $('#pic p').textContent = q.name + '　' + gb(q.size); $('#pic img').src = '/file/' + encodeURIComponent(Box.root) + '/' + inTo(q.name).split('/').map(encodeURIComponent).join('/'); return; } Box.pick[q.name] = 1; draw();
  }
};
/* 做完一件就重新读一遍，再说一声结果 */
function filesTick() { const j = S.job; if (!j) return; if (!j.over) { Box.job = j.id; return; } if (Box.told === j.id) return; Box.told = j.id; if (j.msg) say(j.msg); if (deep === 'files') goDir(Box.root, Box.path); }
