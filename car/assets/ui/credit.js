'use strict';
/*
 * 使用声明：首次安装、每次更新以后，第一次打开时弹出来。「致谢」那一页也用这里的内容。
 * 车机和手机是同一份，两边要一模一样；怎么摆由各自的 ui.js 给：
 *   noticePage()   弹窗里画什么
 *   noticeSeen()   看过了，记下来。记的是版本号，所以更新以后会再弹一次
 */
var NOTICE = '此为免费分享的开源软件，严禁一切商业盈利行为。如有任何收费均为侵权行为，欢迎向原作者反映，协助索赔。';
/** 免责说明 */
var DISCLAIM = '本软件仅供学习，自愿试用，作者不对使用产生的一切损失负责。';
/** 请大家帮着适配别的车型。path = 上报在哪一页，两边不一样 */
function invite(path) { return '欢迎不同车型的车友测试，在「' + path + '」提交报告，帮助更快适配更多车型。'; }
var AUTHOR = {name: 'shimmerjordan', web: 'github.com/shimmerjordan', repo: 'github.com/shimmerjordan/car-megaphone', mail: 'shimmerjordan@foxmail.com', community: 'https://www.axureshow.com/project/ez9Ypf0l/'};
/* 参考和用到的项目：名字、说明、网址 */
var WORKS = [
  ['car-outward-speaker', '作者 yonah0704，MIT 许可。本项目在它的代码上修改', 'github.com/yonah0704/car-outward-speaker'],
  ['车外喊话 Pro', '参考了它的功能，代码、图片和声音都是另做的'],
  ['Kokoro-82M、sherpa-onnx', '合成行车语，Apache 2.0，音色数据来自 LongMaoData'],
  ['火山引擎豆包语音', '合成热门拟人、趣味角色和部分方言音色'],
  ['Radio Browser、苹果播客', '搜索电台和播客时用的公开目录'],
  ['QNX Neutrino 官方文档', '车外系统的命令用法'],
  ['engine-sim、brul.app', '声浪参考了它们的方法和玩法，代码、声音、图片都是另做的', 'github.com/ange-yaghi/engine-sim'],
  ['思源黑体、Barlow 等字体', '界面和仪表用，SIL OFL 1.1 许可'],
  ['自带的趣味提示音', '来自网络，版权归原作者，请勿商用']
];
/* 给本项目提交过代码的人，和 GitHub 上的名单一样。少了谁 contract_test.js 会说 */
var PEOPLE = ['shimmerjordan', 'BianLei', 'idiot0331'];

/** 项目一行一个。row(名字, 说明, 网址) 画一行 */
function worksRows(row) { return WORKS.map(function (x) { return row(x[0], x[1], x[2]); }).join(''); }
function peopleRow(row) { return row('贡献者', PEOPLE.join('、'), AUTHOR.repo); }

var noticed = false;
/**
 * 每次刷新都叫。@param seen 这一版看过了  @param busy 手上有事，先不弹
 * @return true = 还没看过，引导和更新的弹窗先等着
 */
function noticeFirst(seen, busy) {
  if (seen || noticed) return false;
  if (!sheetPaint && !busy) noticeSheet();
  return true;
}
function noticeSheet() {
  sheet('使用声明', noticePage, 0, 'wide');
  sheetKind = 'notice';
  sheetAt = Date.now();
  /* 是人关掉的才算看过；被别的弹窗顶掉了，等那个关了再弹 */
  onClose = function () { setTimeout(function () { if (!sheetPaint) { noticed = true; noticeSeen(); } }, 0); };
}
