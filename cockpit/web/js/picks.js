/* 挑图片和视频：自选背景、车衣、仪表上轮着放的。能挑的是下载目录、收件箱和 U 盘最外面一层里的。
   车机那边的动作：pickable 有哪些，peek 一张小图，takePhoto、takeMedia 收下。 */
'use strict';
const size = n => n >= 1e9 ? (n / 1e9).toFixed(1) + ' GB' : n >= 1e6 ? (n / 1e6).toFixed(1) + ' MB' : Math.max(1, Math.round(n / 1e3)) + ' KB';

/** 选一个文件。video 连视频一起列；done(路径) */
function choose(title, video, done) {
  let l = null, bad = '', at = 0;
  const tile = (f, i) => '<button data-do=one data-v=' + i + (f.big ? ' disabled' : '') + '>' + (f.pic ? '<img data-peek=' + i + ' alt="">' : svg('film')) + '<span class=cut>' + esc(f.name) + '　' + size(f.size) + (f.big ? '，太大了' : '') + '</span></button>';
  Sheet.open({id: 'choose', title, size: 'wide', on: {one: v => { Sheet.close('choose'); done(l[+v].path); }},
    html: () => bad ? '<p class=para>' + esc(bad) + '</p>' : !l ? '<p class=para><i class=spin></i>正在找…</p>' : l.length ? '<div class=shots>' + l.map(tile).join('') + '</div>' : '<p class=para>没有找到。把图片' + (video ? '或视频' : '') + '放进车机的 Download 文件夹，或者插上 U 盘，再来选。</p>'});
  /* 小图一张一张要，快的先出来 */
  const next = () => {
    const q = $('#sheet img[data-peek]:not([src])'); if (!q || !Sheet.is('choose') || ++at > 60) return;
    call({act: 'peek', path: l[+q.dataset.peek].path, w: 480}).then(r => { q.src = r.data; }, () => { q.src = 'data:,'; }).then(next);
  };
  call({act: 'pickable', video: !!video}).then(r => { l = r.files || []; Sheet.paint(); next(); }, e => { bad = e.error; Sheet.paint(); });
}

/** 换自选背景；wrap 是换车衣 */
const pickPic = wrap => choose(wrap ? '选一张图片当车衣' : '选一张图片当背景', false, path => run({act: 'takePhoto', path, wrap: !!wrap}, '已经换上'));
const pickMedia = () => choose('选图片或视频', true, path => { say('正在存进来'); call({act: 'takeMedia', path}).then(() => { say('已添加'); poll(); }, e => { say(e.error); poll(); }); });

/** 轮着放的图片和视频 */
function mediaList() {
  const l = S.media || [], s = S.set, v = s.mediaVer ? '?v=' + encodeURIComponent(s.mediaVer) : '', on = S.importing, z = S.slim;
  return row(l.length ? l.length + ' 个，按顺序轮着放' : '还没有', '视频没有声音，一个最大 ' + (S.mediaMax >> 20) + ' MB。4K、60 帧的会自己压小', btn(on >= 0 ? '正在存 ' + on + '%' : '添加', 'pickMedia', '', 'hi', on >= 0))
    + l.map((m, i) => '<div class="line file">' + (m.kind === 'vid' ? '<div class=im>' + svg('film') + '</div>' : '<img class=im src="/media/' + encodeURIComponent(m.name) + v + '" alt="">') + '<div><div class="t cut">' + esc(m.name) + '</div><div class=d>' + esc(size(m.size || 0) + (z && z.name === m.name ? '，正在压小 ' + z.at + '%，好了自动换上' : '')) + '</div></div>' + (i ? btn('往前', 'mediaUp', m.name) : '') + btn('删除', 'mediaDrop', m.name) + '</div>').join('')
    + (l.length ? row('一张图片放多久', '', seg('mediaSec', s.mediaSec || 8, [[5, '5 秒'], [8, '8 秒'], [15, '15 秒'], [30, '30 秒']])) + row('比例不一样时', '', seg('mediaFit', s.mediaFit || 'cover', [['cover', '铺满，裁掉边'], ['contain', '整张都看到']])) : '');
}

Object.assign(DO, {
  pickMedia, pickPhoto: () => pickPic(false), pickWrap: () => pickPic(true),
  media: () => Sheet.open({id: 'media', title: '图片和视频', size: 'big', html: mediaList}),
  mediaUp: v => run({act: 'mediaMove', name: v, dir: -1}),
  mediaDrop: v => ask('删除“' + v + '”？', '只删仪表里的这一份，原来的文件还在。', [['删除', () => run({act: 'mediaDrop', name: v}), 'hi']])
});
