'use strict';
/*
 * 系统权限：打开了的功能要哪些、给了没有，见 Perms.java。
 * 第一次打开、打开了新功能以后，缺要紧的就问一次；说了「先不给」的，下次不再提，在「设置 → 权限」里还能给。
 */
var PM = null, PMS = {asked: false, skip: ''};

function permPull() {
  return api('perms').then(function (d) {
    PM = d.list;
    PMS.skip = d.skip;
    if (sheetKind === 'perm') { if (permLack().length) sheetPaint(); else closeSheet(); }
    if (tab === 'setup' && page === 'perm') V.setup.paint();
  });
}
function permLack() { return (PM || []).filter(function (x) { return x.must && !x.ok; }); }
function permRow(x) { return line(x.name, x.why + (x.must ? '' : '。可以不给'), x.ok ? '<span class="d">已允许</span>' : btn('permAsk:' + x.id, '去允许', x.must ? 'hi' : '')); }

function permPage() {
  if (!PM) { permPull(); return '<p class="para">正在读取</p>'; }
  return '<p class="para">只列出打开了的功能要用的。不给也能用，只是那一项功能用不了。</p>' + PM.map(permRow).join('');
}

/** 每次刷新都叫。@return true = 正在问，更新的弹窗先等着 */
function permFirst() {
  if (sheetKind === 'perm') return true;
  if (!PM) { if (!PMS.asked) { PMS.asked = true; permPull().then(refresh); } return false; }
  var ids = permLack().map(function (x) { return x.id; });
  if (!ids.length || sheetPaint || GD.on || press || S.talk.on || eyesBusy() || ids.every(function (i) { return PMS.skip.split(',').indexOf(i) >= 0; })) return false;
  sheet('还缺几项系统权限', function () {
    return '<p class="para">开着的功能要用到下面几项。</p>' + permLack().map(permRow).join('') + '<div class="foot">' + btn('permSkip', '先不给') + '</div>';
  });
  sheetKind = 'perm';
  sheetAt = Date.now();
  onClose = permSkip;
  return true;
}
/** 关掉就是先不给：记下这几项，不再问 */
function permSkip() {
  var l = permLack().map(function (x) { return x.id; });
  if (!l.length) return;
  PMS.skip = l.join(',');
  api('perms', {skip: PMS.skip});
}

var PermDo = {
  permAsk: function (id) { api('permission', {id: id}); },
  permSkip: function () { closeSheet(); }
};
