'use strict';
/*
 * 作者写给大家的话：换到 2.0 以后第一次打开时弹一次，排在使用声明后面、引导前面。新装的、更新上来的、装内测版的都弹。
 * 车机和手机是同一份，两边要一模一样。CHANGELOG.md 里 2.0.0 那一节的开头也是它，更新弹窗照那里显示，改的时候两处一起改。
 * 怎么摆由各自的 ui.js 给：
 *   letterPage()   弹窗里画什么
 *   letterSeen()   看过了，把 LETTER.id 记下来。以后再写一封，换个 id 就会再弹一次
 */
var LETTER = {
  id: '2.0',
  name: '鸣野 2.0',
  /* 内测版才有，写在最前面。更新弹窗和发布页上的那一句由 tools/version.sh 写，两处要一样 */
  beta: '此为内测版本，后续会在鸣野正式包推送正式的更新。',
  text: [
    '是的没错，鸣野迎来了它的2.0版本，这是一次重大的版本更新，欢迎并感谢大家愿意参与这个开源项目的体验。',
    '【这是夸克网盘链接（您也可以直接更新）/~476b3dODF0~:/https://pan.quark.cn/s/0c34d48abbf2】',
    '1. 基于24款坦克400hi4t也就是我的爱车，适配了座舱显示相关。主要包括仪表盘自定义，HUD自定义，歌词投射，导航投射，左右转摄像头补盲等功能；',
    '2. 优化了鸣野原来部分不太准确的数据获取来源和解析方式；',
    '3. 座舱相关是灰度开放的功能，您可以随时在设置里关闭座舱相关，只体验鸣野原版的对外喊话相关功能；',
    '4. 我一直觉得安全是最重要的事情，我十分建议您保持理性的头脑体验和批判我的产品，一定一定注意安全，不论是人身安全还是车机安全。',
    '5. 为什么做在鸣野里而不单独开一个项目？其实在集成进鸣野之前是一个单独的项目（当然是开源），已经经过了部分车友的黑盒测试。最重要的原因是需要保证数据流可用性，鸣野的部分功能已经需要读取部分车机数据，如果多开需要读取数据的软件，可能会因为某些数据流的I/O通道数限制导致读不到甚至大家都卡死了。综合考虑打算沿用鸣野项目进行集成。',
    '6. 关于座舱数据以及行车数据，我都采取了最小性原则，不需要用的时候不采集，关闭的功能不会继续采集数据。以及上报日志的时候不会收集任何隐私信息（日志包含' + LOG_HAS + '，用来排查问题；不含' + LOG_NOT + '），欢迎您随时扫描这个开源项目进行筛查和指正。',
    '7. 特别感谢@xuxingyang、@小伟汽车电瓶电器空调、@生物狗阿良的越野路、@zhangyunhao等车友的专业知识指导和测试，为我在没有时间测试的时候节省了大量精力（哦是的没错，我在1.1号忙着领证，并没有更新很多内容。有人问了吗？并没有，我只是想说）',
    '8. 也欢迎大家体验我另一个维护了将近一年的开源项目（类似世界迷雾或者高德的足迹）：https://github.com/shimmerjordan/explore_travel。我也适配了车机，只需要存储和定位权限就行。可以体验包括行驶轨迹记录，旅行手帐等功能。哦对了，如果您允许联网了，甚至可以进行车友间的轨迹实时共享和对话，还有AI规划，排行榜等有意思的功能。并且可以支持多设备同步，和您的安卓手机组合，可以记录您一生足迹和手帐记忆。我也放在了夸克网盘链接里。',
    '说了许多了，祝大家体验快乐，愿大家安全随行，多多批评方便我往前改进，也请求各位相关技术佬star/fork/issue/pr'
  ],
  /* 信里的两个地址：名字、说明、网址、车机上给手机扫的码 */
  links: [
    ['夸克网盘', '安装包都放在这里', 'pan.quark.cn/s/0c34d48abbf2', 'quark.png'],
    ['explore_travel', '足迹、行程和手帐，作者的另一个开源项目', 'github.com/shimmerjordan/explore_travel', 'travel.png']
  ]
};

/** 正文。带编号的，编号单独占一列，后面的字对得齐。@param beta 装着的是内测版 */
function letterText(beta) {
  return '<div class="lt">' + (beta ? '<p class="trial b">' + LETTER.beta + '</p>' : '') + LETTER.text.map(function (t) {
    var m = /^(\d+)\. (.*)$/.exec(t);
    return m ? '<div class="no"><i>' + m[1] + '</i><p>' + esc(m[2]) + '</p></div>' : '<p>' + esc(t) + '</p>';
  }).join('') + '</div>';
}

/** 更新说明。要更新到内测版的，第一句醒目一点 */
function notesText(s) {
  var n = s.indexOf(LETTER.beta) ? 0 : LETTER.beta.length;
  return (n ? '<span class="b">' + LETTER.beta + '</span>' : '') + esc(s.slice(n));
}

var lettered = false;
/**
 * 每次刷新都叫，排在 noticeFirst 后面。@param seen 看过的是哪一封  @param busy 手上有事，先不弹
 * @return true = 还没看过，引导和更新的弹窗先等着
 */
function letterFirst(seen, busy) {
  if (seen === LETTER.id || lettered) return false;
  if (!sheetPaint && !busy && !shutting) letterSheet();
  return true;
}
function letterSheet() { mustSee(LETTER.name, letterPage, 'letter', function () { lettered = true; letterSeen(); }); }
