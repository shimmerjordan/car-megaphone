/* “文件”：看、删、改名、复制、移动车机里的文件。都在车机那边做，这里只列出来、点一点。 */
'use strict';
const Box = {root: '', path: '', items: null, bad: '', roots: [], pick: {}, clip: null, sort: 'at', most: 200, told: null};
const canSee = n => /\.(jpe?g|png|webp|gif|bmp)$/i.test(n), two = n => (n < 10 ? '0' : '') + n;
const when = t => { const d = new Date(t); return d.getFullYear() + '-' + two(d.getMonth() + 1) + '-' + two(d.getDate()) + ' ' + two(d.getHours()) + ':' + two(d.getMinutes()); };
const fdo = (d, o) => call(Object.assign({act: 'files', do: d}, o));
const picked = () => Object.keys(Box.pick), inTo = n => (Box.path ? Box.path + '/' : '') + n, rootOf = id => Box.roots.filter(r => r.id === id)[0] || {name: '', write: false};
const isUsb = r => r.id.slice(0, 3) === 'usb', whole = r => r.id === 'disk' || r.id === 'shared' || isUsb(r);
/* 整个存储排最前，再是 U 盘 */
const tidy = l => l.filter(r => r.id === 'disk').concat(l.filter(isUsb), l.filter(r => r.id !== 'disk' && !isUsb(r)));

function goDir(root, path) {
  const same = root === Box.root && path === Box.path;
  Box.root = root; Box.path = path; Box.pick = {};
  if (!same) { Box.items = null; Box.most = 200; $('.detail .scroll').scrollTop = 0; }
  draw();
  return fdo('list', {root, path}).then(r => { if (Box.root !== root || Box.path !== path) return; Box.items = r.items; Box.roots = tidy(r.roots); Box.bad = ''; draw(); }, e => { Box.items = []; Box.bad = e.error; draw(); });
}
/* 第一次进来：有整个存储就从它开始，没有权限就从应用自己的文件夹开始 */
function filesIn() {
  if (Box.root) return goDir(Box.root, Box.path);
  fdo('list', {root: 'inbox', path: ''}).then(r => { Box.roots = tidy(r.roots); const has = k => Box.roots.some(q => q.id === k); goDir(has('disk') ? 'disk' : has('shared') ? 'shared' : 'inbox', ''); }, e => { Box.items = []; Box.bad = e.error; draw(); });
}
function filesUp() { if (!Box.path) return false; goDir(Box.root, Box.path.split('/').slice(0, -1).join('/')); return true; }

const BY = {at: (a, b) => b.at - a.at, name: (a, b) => a.name.localeCompare(b.name, 'zh'), size: (a, b) => b.size - a.size};
function filesTitle() {
  const R = rootOf(Box.root);
  return Box.path ? [R.name].concat(Box.path.split('/')).join(' › ') : R.all > 0 && whole(R) ? '剩 ' + size(R.free) + '，共 ' + size(R.all) + (R.write ? '' : '，只能看') : '看、删、移动车机里的文件';
}
function filesPage() {
  const R = rootOf(Box.root), disk = source('存储'), fixed = Box.root === 'themes' || Box.root === 'images' || Box.root === 'media';
  const l = (Box.items || []).slice().sort((a, b) => a.dir !== b.dir ? (a.dir ? -1 : 1) : BY[Box.sort](a, b));
  const one = q => { const ext = (q.name.match(/\.([a-z0-9]{1,4})$/i) || ['', ''])[1].toUpperCase(); return '<div class="line file' + (Box.pick[q.name] ? ' cur' : '') + '" data-do=fopen data-v="' + esc(q.name) + '"><div class=im>' + (q.dir ? svg('file') : '<b class=n>' + ext + '</b>') + '</div><div><div class="t cut">' + esc(q.name) + '</div><div class=d>' + when(q.at) + (q.dir ? '' : '　' + size(q.size)) + '</div></div><button class=ck data-do=fpick data-v="' + esc(q.name) + '"></button></div>'; };
  return (disk && disk.action ? row('还看不到整个车机存储', '允许以后，U 盘和下载目录也能看', btn('去允许', 'mend', '存储', 'hi')) : '')
    + (Box.roots.length > 1 ? '<div class="pick c4">' + Box.roots.map(r => '<button class="cut' + (r.id === Box.root ? ' cur' : '') + '" data-do=root data-v="' + esc(r.id) + '">' + esc(r.name) + '</button>').join('') + '</div>' : '')
    + '<div class=tools>' + (Box.path ? btn('上一层', 'fup') : '') + (R.write && !fixed ? btn('新建文件夹', 'fmkdir') : '') + (l.length > 1 ? '<div class=seg>' + [['at', '最近'], ['name', '名字'], ['size', '大小']].map(q => '<button data-do=fsort data-v=' + q[0] + (Box.sort === q[0] ? ' class=cur' : '') + '>' + q[1] + '</button>').join('') + '</div>' : '') + '</div>'
    + (Box.bad ? '<p class="para no">' + esc(Box.bad) + '</p>' : Box.items == null ? '<p class=para><i class=spin></i>正在读…</p>' : !l.length ? '<p class=para>这里是空的</p>' : l.slice(0, Box.most).map(one).join('')
      + (l.length > Box.most ? row('还有 ' + (l.length - Box.most) + ' 个', '', btn('接着显示', 'fmore')) : '') + (l.length >= 3000 ? '<p class=para>太多了，只列出 3000 个</p>' : ''));
}
/* 底下那一条：正在做的事、选中了几个、复制到哪里 */
function filesBar() {
  const j = S.job, n = picked().length, w = rootOf(Box.root).write, tell = (t, d) => '<div class=tx><div class="t cut">' + t + '</div>' + (d ? '<div class=d>' + d + '</div>' : '') + '</div>';
  if (j && !j.over) return tell('正在' + esc(j.what) + '　' + esc(j.name), (j.total ? Math.min(100, Math.floor(j.done * 100 / j.total)) : 0) + '%') + btn('停下', 'fstop');
  if (Box.clip) return tell((Box.clip.move ? '移动 ' : '复制 ') + Box.clip.names.length + ' 个到哪里？', '打开要放的文件夹，再点“放这里”') + btn('取消', 'fdrop') + btn('放这里', 'fpaste', '', 'hi', !w);
  return n ? tell('选了 ' + n + ' 个') + (n === 1 && w ? btn('改名', 'fname') : '') + btn('复制', 'fcopy') + (w ? btn('移动', 'fmove') + btn('删除', 'fkill') : '') + btn('取消', 'fnone') : '';
}
const paths = () => picked().map(inTo), fdone = p => p.then(r => { poll(); return r; }, e => { say(e.error); poll(); });
const again = () => goDir(Box.root, Box.path);
/** 看一张图片 */
function seePic(q) {
  let src = '', bad = '';
  Sheet.open({id: 'pic', title: q.name, size: 'wide', html: () => bad ? '<p class=para>' + esc(bad) + '</p>' : src ? '<img class=whole src="' + src + '" alt="">' : '<p class=para><i class=spin></i>正在打开…</p>'});
  call({act: 'peek', root: Box.root, path: inTo(q.name), w: 1600}).then(r => { src = r.data; Sheet.paint(); }, e => { bad = e.error; Sheet.paint(); });
}
const FILE_DO = {
  root: v => goDir(v, ''), fup: filesUp, fsort: v => { Box.sort = v; draw(); }, fmore: () => { Box.most += 400; draw(); }, fnone: () => { Box.pick = {}; draw(); }, fdrop: () => { Box.clip = null; draw(); }, fstop: () => fdone(fdo('stop')),
  fcopy: () => { Box.clip = {root: Box.root, names: paths()}; Box.pick = {}; draw(); }, fmove: () => { FILE_DO.fcopy(); Box.clip.move = true; draw(); },
  fpaste: () => { const k = Box.clip; Box.clip = null; fdone(fdo(k.move ? 'move' : 'copy', {root: k.root, paths: k.names, toRoot: Box.root, toPath: Box.path}).catch(e => { Box.clip = k; throw e; })); },
  fmkdir: () => Sheet.type('新建文件夹', '', '名字', v => v && fdo('mkdir', {root: Box.root, path: inTo(v)}).then(again, e => say(e.error))),
  fname: () => { const n = picked()[0]; Sheet.type('改名', n, '新名字', v => { if (v && v !== n) fdo('rename', {root: Box.root, path: inTo(n), name: v}).then(again, e => say(e.error)); }); },
  fkill: () => { const l = paths(), n = picked()[0]; fdo('count', {root: Box.root, paths: l}).then(r => ask('删除“' + n + '”' + (l.length > 1 ? '等 ' + l.length + ' 个' : '') + '？', (r.dirs ? '里面一共 ' : '') + (r.more ? '超过 ' : '') + r.files + ' 个文件，' + size(r.bytes) + '。\n删掉就没了，车机没有回收站。', [['删除', () => { Box.pick = {}; fdone(fdo('delete', {root: Box.root, paths: l})); }, 'hi']]), e => say(e.error)); },
  fpick: n => { if (Box.clip) return; if (Box.pick[n]) delete Box.pick[n]; else Box.pick[n] = true; draw(); },
  fopen: n => {
    const q = (Box.items || []).filter(i => i.name === n)[0]; if (!q) return;
    if (!Box.clip && picked().length) return FILE_DO.fpick(n);
    if (q.dir) return goDir(Box.root, inTo(n));
    if (Box.clip) return;
    if (canSee(n) && q.size < 4e7) seePic(q); else FILE_DO.fpick(n);
  }
};
/* 做完一件就重新读一遍，再说一声结果 */
function filesTick() {
  const j = S.job; if (Box.told == null) Box.told = j && j.over ? j.id : 0;      // 打开这一页以前就做完的，不再说
  if (!j || !j.over || Box.told === j.id) return;
  Box.told = j.id; if (j.msg) say(j.msg); if (Box.root) again();
}
