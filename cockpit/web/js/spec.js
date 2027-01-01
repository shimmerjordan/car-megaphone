/* “车型配置”页：哪一份配置说明车上哪个数是什么，换一份、从文件或网上收一份、导出给别人。
   还有“车上读到的数据”里点一项看到的：从哪几处来，各说多少，对不对得上。
   配置是别的车主写的，名字和说明都当普通的字来放。S、call、run、row、btn、draw 在 center.js 里 */
'use strict';
const Spec = {got: null, bad: '', from: ''}, sdo = (d, o) => call(Object.assign({act: 'spec', do: d}, o)), specIn = () => sdo('list').then(r => { Spec.got = r; Spec.bad = ''; draw(); }, e => { Spec.bad = e.error; draw(); });
const day = n => { const s = '' + n; return s.length === 8 ? s.slice(0, 4) + '-' + s.slice(4, 6) + '-' + s.slice(6) : ''; };
/* 和这台车机对不对得上 */
const fitText = q => q.any ? '' : q.fits ? q.checked ? '' : '这一版车机系统还没有人核对过' : '不是给这种车机的，数可能不对';
const about = q => [fitText(q) || (q.note || '').replace(/[。.]$/, ''), q.author && '作者 ' + q.author, day(q.rev)].filter(Boolean).join('，');
function specPage() {
  const r = Spec.got; if (!r) return '<p class="empty' + (Spec.bad ? ' no' : '') + '">' + esc(Spec.bad || '正在读…') + '</p>'; const now = r.list.filter(q => q.id === r.now)[0];
  return '<div class=box><h3>正在用</h3>' + (now ? row(now.name, fitText(now) || (now.any ? '核对过的数才显示' : '和这台车机对得上'), btn('导出', 'specShare')) + row('认得 ' + now.knows.length + ' 种数', now.tries.length ? '还有 ' + now.tries.length + ' 种没核对过，不放到画面上' : '都核对过', '', 'specVals') : row('没有配置', '', '')) + '</div>'
    + '<div class=box><h3>换一份</h3>' + r.list.filter(q => q.id !== r.now).map(q => row(q.name, about(q), (q.built ? '' : btn('删除', 'specDrop', q.id, 'bad')) + btn('使用', 'specUse', q.id))).join('') + row('从文件收一份', 'U 盘、车机下载目录里的 .json', btn('查找', 'specFind')) + row('在线配置', '别的车主做好的，要上网', btn('看看', 'specNet')) + '</div>'
    + '<p class=note>每款车记日志的写法不一样，配置写明哪个数是什么。用错了，画面上的数会不对，或者没有。</p>';
}
/* 收下以前先看清楚是什么 */
const specCard = (q, d, v, t, off) => row(q.name, [q.file, q.knows && '认得 ' + q.knows.length + ' 种数', about(q)].filter(Boolean).join('，'), btn(t, d, v, off ? '' : 'go', off));
function specPick(title, what, none, take) {
  let l = null, bad = ''; const get = (d, o) => sdo(d, o).then(r => { Sheet.close('spec'); specIn(); const q = l.filter(x => x.at === o.at && x.id === (o.id || x.id))[0] || {}; ask('收下了，现在用它吗？', q.name || '', [['使用', () => specUse(r.id, true), 'go']], '先不用'); }, e => say(e.error));
  Sheet.open({id: 'spec', title, html: () => l ? l.length ? l.map(q => specCard(q, 'take', q.at || q.id, q.had >= q.rev ? '已有' : q.had ? '更新' : '收下', q.had >= q.rev)).join('') : '<p>' + none + '</p>' : '<p>' + esc(bad || '正在找…') + '</p>', on: {take: v => take(get, v)}});
  sdo(what).then(r => { l = r.list; Sheet.paint('spec'); }, e => { bad = e.error; Sheet.paint('spec'); });
}
function specUse(id, sure) {
  const q = Spec.got && Spec.got.list.filter(x => x.id === id)[0] || {}, go = () => sdo('use', {id}).then(r => { Spec.got = r; say('已换成 ' + (q.name || id)); poll(); }, e => say(e.error)); if (sure && q.fits !== false) return go();
  ask('换成“' + (q.name || id) + '”？', (q.fits || q.any ? '' : '它不是给这种车机的，数可能不对。\n') + (q.knows && !q.knows.length ? '里面的数都还没核对过，先不放到画面上，在“车上读到的数据”里一项一项看。\n' : '') + '读到的数会先清掉，过几秒重新读。', [['换', go, 'go']]);
}
const SPEC_DO = {
  spec: () => { deep = 'spec'; $('#body').scrollTop = 0; draw(); specIn(); }, specVals: () => { openTab('debug'); Spec.from = 'spec'; DO.vals(); }, specUse: v => specUse(v), specDrop: v => { const q = Spec.got.list.filter(x => x.id === v)[0]; ask('删除这份配置？', q.name, [['删除', () => sdo('drop', {id: v}).then(r => { Spec.got = r; draw(); }, e => say(e.error)), 'bad']]); },
  specFind: () => specPick('从文件收一份', 'find', '没有找到。把 .json 文件放进 U 盘或者车机的 Download 文件夹再来。', (get, at) => get('take', {at})), specNet: () => specPick('在线配置', 'online', '还没有别的车型。', (get, id) => get('fetch', {id})),
  specShare: () => Sheet.type('车型和年款', (S.spec || {}).name || '', '例如 25 款坦克 300', name => sdo('share', {name}).then(r => say('已存到车机的 Download：' + r.file), e => say(e.error))),
  valSee: v => { Values.see = v; $('#body').scrollTop = 0; draw(); }, val: v => valSheet(v)
};

/* 没选过配置，默认的这一份又不是给这种车机的：问一次 */
let specAsked = false; function specHint() {
  const q = S.spec; if (specAsked || !q || q.fits || q.any || q.picked || PHONE || S.demo || S.parked === false || S.notice || !S.guided || Sheet.is()) return; specAsked = true;
  ask('这台车是“' + q.name + '”吗？', '这种车机没有现成的配置，默认用它的。是别的车，数可能不对，或者没有。', [['看看别的配置', () => { sdo('keep').catch(() => 0); openTab('set'); SPEC_DO.spec(); }], ['先用着', () => { sdo('keep').catch(() => 0); }, 'go']], null);
}

/* ---------------------------------------------------------------- 一个数从哪来 */
/* 开着“车上读到的数据”时，两秒问一次 */
let askAt = 0; function valsTick(now) { if (away() || S && S.demo || now - askAt < 2000) return; askAt = now; sdo('values').then(r => { const was = Values.stamp(); Values.feed(r); if (was !== Values.stamp()) draw(); Sheet.paint('val'); }, () => 0); }
function valSheet(k) {
  /* 正在用的在前，没收到的合成一行 */
  const html = () => { const l = Values.from(k), now = Values.now(k); if (!l.length) return '<p>' + esc(Values.how(k)) + '</p>'; return (now ? '<p>' + esc(now) + '。</p>' : '') + l.map(w => { const on = w.from.filter(q => q.n).sort((a, b) => (b.use ? 1 : 0) - (a.use ? 1 : 0)), no = w.from.filter(q => !q.n).map(q => q.at).filter((t, i, a) => a.indexOf(t) === i); return (l.length > 1 ? '<h4>' + esc(w.name) + '</h4>' : '') + on.map(q => one(w, q)).join('') + (no.length ? '<p class=note>没有收到：' + esc(no.join('、')) + '</p>' : ''); }).join('') + '<p class=note>和仪表上的对着看。说了不对的就不再用，上报日志时会带上。</p>'; };
  const one = (w, q) => '<div class="row src"><div class=x><b>' + esc(Values.tell(w, q)) + '</b><small>' + esc([q.at, Values.when(q), q.use ? Values.now(k) ? '最后收到的' : '正在用' : q.try ? '没核对过' : q.spare ? '备用' : ''].filter(Boolean).join('，')) + '</small>' + (q.same + q.off > 0 ? '<small' + (Values.clash(q) ? ' class=hot' : '') + '>' + esc('和别处的比过 ' + (q.same + q.off) + ' 次，' + (q.off ? q.off + ' 次不一样' + (q.mine == null ? '' : '，差得最多时是 ' + q.mine + ' 和 ' + q.other) : '都一样')) + '</small>' : '') + '</div>' + (q.n ? btn(q.try ? '对，用它' : '不对', 'say', (q.try ? '1' : '0') + q.id, 'sm' + (q.try ? ' go' : '')) : '') + '</div>';
  Sheet.open({id: 'val', title: Values.title(k), html, on: {say: v => sdo('say', {id: v.slice(1), on: v[0] === '1'}).then(() => { askAt = 0; say(v[0] === '1' ? '好，开始用它' : '好，不用它了'); }, e => say(e.error))}});
}
