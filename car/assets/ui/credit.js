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
var ROAD = '开车请以原车仪表和实际路况为准。本软件显示的数据和画面可能延迟、出错、卡住，不能当作驾驶依据。';
/* 日志里有什么、没有什么，导出和上报时都写明。README 和作者的那封信（letter.js）里也是这几样；没有的那几样由 Clean.java 去掉 */
var LOG_HAS = '车辆状态和信号、总里程、操作记录、打过的字、歌名、文件名、手机名称、局域网地址、软件设置、设备型号和系统信息';
var LOG_NOT = '录音、位置、通话短信、车架号、账号和密码';
var LOGS = '日志只用来排查问题（包含' + LOG_HAS + '），不收集' + LOG_NOT + '。';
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
  ['自带的趣味提示音', '来自网络，版权归原作者，请勿商用'],
  /* 下面这些是仪表盘功能用到的 */
  ['Tank 400 车模', '作者 teenlin3，CC BY 4.0 许可，改了比例，切开了车门和车轮', 'sketchfab.com/3d-models/5029bd364aa9408aace2e4254fb93e95'],
  ['Animagine XL 4.0', '画了几套仪表的背景，CreativeML Open RAIL++-M 许可', 'huggingface.co/cagliostrolab/animagine-xl-4.0'],
  ['tank400-surround-dashcam', '作者 yonah0704，参考了看到环视画面的办法', 'github.com/yonah0704/tank400-surround-dashcam'],
  ['H9-cluster', '作者 Arkasha18，参考了长城车机内部怎么连', 'github.com/Arkasha18/H9-cluster'],
  ['haval-app-tool-multimidia', '作者 bobaoapae，参考了长城车机的结构', 'github.com/bobaoapae/haval-app-tool-multimidia'],
  ['amap-dim-bridge', '作者 monkey-wenjun，参考了高德转向信息的格式', 'github.com/monkey-wenjun/amap-dim-bridge'],
  ['youth-ui', '作者 YouTH996，参考了中控面板怎么操作、怎么让高德导航回家', 'github.com/YouTH996/youth-ui'],
  ['氢桌面', '参考了用小图来挑布局的做法', 'qing.mvvs.cn'],
  ['fdbus', '作者 jeremyczhen，车内总线的消息格式', 'github.com/jeremyczhen/fdbus'],
  ['zhpilot', '作者 proyy，参考了转速、油门在哪条消息里', 'github.com/proyy/zhpilot'],
  ['QQ 音乐', '播放器不给歌词时从这里找', 'y.qq.com'],
  ['LRCLIB', '同上', 'lrclib.net'],
  ['网易云音乐', '同上', 'music.163.com'],
  ['歌词伴侣', '作者 zuo-qirun，参考了到哪几处找歌词、怎么比对', 'github.com/zuo-qirun/Lyrics-Companion']
];
/* 给本项目提交过代码的人，和 GitHub 上的名单一样。少了谁 contract_test.js 会说 */
var PEOPLE = ['shimmerjordan', 'BianLei'];
/* 给过专业知识指导、上车帮忙测试的车友 */
var FRIENDS = ['@xuxingyang', '@小伟汽车电瓶电器空调', '@生物狗阿良的越野路', '@zhangyunhao'];

/** 项目一行一个。row(名字, 说明, 网址) 画一行 */
function worksRows(row) { return WORKS.map(function (x) { return row(x[0], x[1], x[2]); }).join(''); }
function peopleRow(row) { return row('贡献者', PEOPLE.join('、'), AUTHOR.repo) + row('感谢车友', FRIENDS.join('、') + ' 等，专业知识指导和上车测试'); }

var noticed = false;
/**
 * 每次刷新都叫。@param seen 这一版看过了  @param busy 手上有事，先不弹
 * @return true = 还没看过，引导和更新的弹窗先等着
 */
function noticeFirst(seen, busy) {
  if (seen || noticed) return false;
  if (!sheetPaint && !busy && !shutting) noticeSheet();
  return true;
}
function noticeSheet() { mustSee('使用声明', noticePage, 'notice', function () { noticed = true; noticeSeen(); }); }
/* 刚关掉，还没轮到算是谁关的。这一下正好来刷新的话，先别弹，不然人点了「知道了」又弹出来 */
var shutting = false;
/** 要看过才算的弹窗。是人关掉的才算；被别的弹窗顶掉了，等那个关了再弹 */
function mustSee(title, page, kind, seen) {
  sheet(title, page, 0, 'wide');
  sheetKind = kind;
  sheetAt = Date.now();
  onClose = function () { shutting = true; setTimeout(function () { shutting = false; if (!sheetPaint) seen(); }, 0); };
}
