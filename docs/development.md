# 开发说明

[![测试和打包](https://github.com/shimmerjordan/car-megaphone/actions/workflows/build.yml/badge.svg)](https://github.com/shimmerjordan/car-megaphone/actions/workflows/build.yml)

安装和使用见[首页](../README.md)。

## 目录

| 目录 | 内容 |
|---|---|
| `car/` | 车机端。界面在 `assets/ui/`，接口是 `TalkHost.java` 的 `/api/*`，自带的车型配置在 `assets/cars/`，自带的电台在 `assets/radio.json` |
| `phone/` | 手机端。界面在 `assets/ui/`，接口在 `Host.java` |
| `cockpit/` | 座舱（仪表盘功能），打进车机端。读车、主题、摄像头在 `core/`，安卓部分在 `droid/`、`car/`，网页在 `web/`，见 [cockpit.md](cockpit.md) |
| `shared/` | 两端共用的代码 |
| `cars/` | 在线车型配置，格式见 [cars.md](cars.md)。座舱的在 `cockpit/cars/` |
| `tools/` | 打包、发布、下载工具，生成字体、行车语、背景图、图标和截图；`tools/leak.py` 检查源码和安装包里有没有个人信息 |
| `docs/` | 文档和截图 |

`shared/` 里的主要类：

| 类 | 作用 |
|---|---|
| `Wire`、`Pair`、`Beam` | 局域网协议、配对、K 歌话筒的声音包 |
| `Net` | 联网出错时重来，见[网络](#注意事项) |
| `Update` | 检查和下载更新 |
| `Shell`、`Runs`、`Again`、`Own` | 免安装更新 |
| `Log`、`Journal` | 运行记录、操作记录 |
| `Give`、`Tell` | 把文件交给其他软件、上报问题 |
| `Backdrop`、`Fit` | 背景图和视频、裁剪换算 |
| `Book` | 信号记忆库 |
| `CarShop` | 在线车型配置 |
| `Mind`、`Ai`、`Manual` | AI 助手的设置和对话、服务接口、给 AI 的说明书 |

## 打包和测试

在 Windows 的 Git Bash 里运行。需要 JDK 17（设置 `JAVA_HOME`）、Node 20 以上、Python 3。签名密钥放 `keys/tank400-sign.jks`，密码放 `keys/password.txt`（`keys/` 不提交）。

```bash
export $(bash tools/get-tools.sh)      # 下载 Android 接口包、打包工具、和车机同版本的 Chromium 66
bash tools/build-phone.sh              # 先打包手机端，它会放进车机端
bash tools/build-car.sh car-megaphone.apk
bash tools/test.sh                     # 全部测试，约十二分钟
```

- 只运行一部分：`phone/test.sh` 后加 `logic` 或 `ui`，`car/test.sh` 后加 `logic`、`channel` 或 `ui`
- 车外通道测试按真实时间播放，电脑太忙会误报，所以单独运行。Windows 进程不足时可用 `CHANNEL_SHARDS=1 bash tools/test.sh` 依次跑完同一批场景。在 GitHub 上由 `tools/limit.py` 看着，8 分钟没跑完就停掉重来
- 界面测试前加 `SLOW=3`，浏览器减速三倍。GitHub 上的机器较慢，推送前先这样运行一次
- 座舱的测试是 `cockpit/test.sh`，见 [cockpit.md](cockpit.md)
- 座舱在车机模拟器里的检查是 `cockpit/tools/smoke.py`，GitHub 上不跑，改了 `cockpit/car` 就自己跑一次。怎么准备写在文件开头

推送到 `main` 或 `beta`（合入 PR 也算）后，GitHub Actions 会运行全部测试、打包，再装进 Android 9 和 14 的模拟器，测试打开、从上一版更新、覆盖安装、更新到下一版（见 `tools/make-ladder.sh`）。Android 9 上还会走一遍仪表盘：打开、五个页面、投两块屏、各个进程坏掉后能不能自己回来、关掉（`tools/smoke-cockpit.js`）。安装包在 [Actions](https://github.com/shimmerjordan/car-megaphone/actions/workflows/build.yml) 里，文件名带 `-testkey` 的用临时密钥签名，不能和正式版互相覆盖。

提 PR 不会触发。想在合入前先测，在 Actions 页点「Run workflow」，选 `main`、`beta` 以外的分支，不会发布。选这两个和推送上去一样，会发布。

界面改动后重新生成截图：

```bash
node --experimental-websocket tools/make-shots.js "$CHROME"
```

自带的背景由 `tools/make-back.py` 生成，不要使用网上的图片。

## 发布

推送到 `main` 后自动发布。版本号由 [`tools/version.sh`](../tools/version.sh) 决定：

| 推送的内容 | 结果 |
|---|---|
| 换了版本号 | 按新版本号发布，如 1.9.0 |
| 版本号不变，软件有改动 | 自动加 pre 号，如 1.9.0 pre1 |
| 只改文档、测试、流程、`cars/`、`car/assets/radio.json` | 只测试，不发布 |

- **换版本号**：运行 `bash tools/version.sh stamp 1.10.0 11000`，会修改两个 `AndroidManifest.xml` 和 `AppVersion.java`，再在 `CHANGELOG.md` 加一节。`versionCode` = 主版本×10000 + 次版本×100 + 修订号×10。修订号超过 9 时比上一版大 1，如 1.10.10 是 11091。以前各版的用 `bash tools/version.sh codes` 查看
- **更新说明**：取 `CHANGELOG.md` 里对应的一节。发 pre 版时，新添的几条排在最前面；没有添加就用提交标题
- **pre 版**也是正式发布，所有用户都会收到更新提醒。标签和文件名里写成 `v1.9.0.1`
- **不要删除标签重新发布**，已更新的用户收不到。有问题就修改后再推送一次
- **发到一半失败了**，点 Re-run failed jobs，会接着发。不要点 Re-run all jobs
- 不想发布时推送到其他分支，合入 `main` 后才会发布

### 内测版

推送到 `beta` 分支，测试和打包跟 `main` 一样，但只发给内测的车友：

- 源码里写要发的大版本，如 2.0.0。第一次内测叫 1.99.1，软件里显示「2.0.0 内测 1」，比 1.x 新、比 2.0.0 旧
- 安装包都在 [beta-latest](https://github.com/shimmerjordan/car-megaphone/releases/tag/beta-latest) 这一个预发布里，只留最近三次。第一次要手动安装，以后自己更新
- 装着正式版的不会问它，所以收不到。装着内测版的两边都问，正式版发布后自动换成正式版
- 内测版的车型配置从 `beta` 分支读
- 推送用 `git push -u origin beta:beta`。别把 `beta` 推到 `main`：那就按 2.0.0 发给所有人了
- 连着推几次，只发最后一次。新的一推上去，旧的那次还没测完就停掉
- 测好后把 `beta` 合入 `main`，就按 2.0.0 正式发布
- 更新弹窗、第一次打开时的弹窗、发布页，开头都写明「此为内测版本」。句子在 `tools/version.sh` 和 `letter.js` 里各写一份，要一样。正式版没有这一句
- 内测版的清单叫 `beta.json`，正式版的叫 `update.json`。镜像上万一把内测版当成最新的，正式版也读不到它

`tools/publish_test.sh` 会检查内测版没有被标成最新。发布以后再到 [GitHub](https://github.com/shimmerjordan/car-megaphone/releases/latest) 和镜像的发布页看一眼，最新的应该还是正式版。

### 设置签名密钥

在仓库的 [Settings → Secrets and variables → Actions](https://github.com/shimmerjordan/car-megaphone/settings/secrets/actions) 里添加两项：

| 名称 | 内容 | 在 PowerShell 里复制到剪贴板 |
|---|---|---|
| `SIGN_KEYSTORE_BASE64` | 密钥文件的 Base64 | `[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\keys\tank400-sign.jks")) \| Set-Clipboard` |
| `SIGN_PASSWORD` | 密钥密码 | `(Get-Content keys\password.txt -Raw).Trim() \| Set-Clipboard` |

软件只接受这把密钥签名的新版。密钥要另外备份，丢失后已安装的用户无法更新。不要发给任何人，GitHub 账号要开启两步验证。

没有设置这两项时，Actions 用临时密钥打包，不发布。

### 上报的地址

上报问题用的地址和凭证不写在源码里。`shared/tell.txt` 是加密过的，只有正式签名密钥打得开。`tools/pack.py` 打包时把它换成用证书加密，放进安装包的 `assets/tell`，软件启动时由 `Tell.load` 打开。

用自己的密钥打包时没有这一份：手机端改为打包日志由用户自己发送，车机端不显示上报。

### 许可证

从 1.10.0 起是 PolyForm Noncommercial 1.0.0（`LICENSE`），禁止商用。来自 car-outward-speaker 的部分仍是 MIT（`LICENSE-MIT`），这份声明不能删。两份都会放进安装包的 `assets/`。

## 个人信息

推送后 `tools/leak.py` 会检查仓库里的每个文件和打好的安装包：邮箱、手机号、网卡地址、车架号、电脑上的路径、密钥和凭证。查到就不发布。

- 测试数据要编造：手机号用 `13812345678`，网卡地址用 `02:` 开头，车架号用 `LTEST` 开头，邮箱用 `example.com`
- 不要直接粘贴用户的日志。日志包、密钥放在 `keys/` 或仓库外面
- 作者公开的联系方式只写在 `credit.js` 里

## 免安装更新

安卓 9 的车机安装软件每次都要确认，坦克 400 还关闭了「未知来源」。所以从 1.6.0 起，新版不经过系统安装器：

1. `Update` 向 GitHub 查询、下载新版，核对 SHA-256、包名、版本号和签名
2. 没有在播放、录音、传文件时，`Again` 重启软件
3. `Shell`（清单里的 `appComponentFactory`）启动时向 `Runs` 查询使用哪一份，直接从下载的安装包加载代码
4. 界面显示并正常运行一段时间后，确认更新成功。启动失败就退回上一版

修改时注意：

- 用户第一次安装的那一版的 `Shell`、`Runs` 会一直管理之后的更新。`Runs` 写的文件格式不能改，只能增加
- 系统只认已安装的清单。清单里除版本号和注释外有任何改动（如增加权限），用户就要走一次系统安装。`tools/pack.py` 会计算清单编号，编号不同时自动改用安装器
- 界面和声音要用 `Own` 从自己的包里读取，不要用 `getAssets()` 和 `R`，它们读到的是已安装的旧版。换了图标也要重新安装才生效
- 不要使用由系统按类名加载的东西，如布局文件里的自定义控件、Intent 里自己的 Parcelable
- 界面显示后要调用一次 `update` 的 `shown`，否则 30 秒后会退回旧版
- 自己处理闪退时，要继续调用原来的 `UncaughtExceptionHandler`
- 安卓 8 不支持这个机制，使用系统安装器

## 车辆信号

坦克 400 的标准车辆属性是样板数据：厂牌为 `Toy Vehicle`，挡位一直是 P，电量一直是 100%。`VehicleMonitor` 识别到这种情况后不使用标准属性。真实信号在车外系统的日志里（`slog2info`，只读）。

哪一行是什么信号写在车型配置里，格式见 [cars.md](cars.md)。坦克 400 的那份按 2026 年 12 月 27 日到 29 日的实车日志编写。要点：

- 车门锁：`DoorLockSts` 为 1 已锁，2、3 未锁。仪表转述的 `lock cur` 相反，0 为已锁
- 防盗：`AntitheftSts` 为 2 设防，0 解除。原车的锁车音按它播放
- 转向灯：在车外锁车、解锁时两边同时闪，比车门锁早 0.1 秒，车辆休眠时早 2 秒；自动落锁、开锁不闪
- 挡位：`TGS_LEVER` 为 0 是 P，5 是 D，7 是 R，两台车都核对过；6 为 N、8 为手动模式是推断的；14、15 是断电后的无效值
- 车门、后备箱：`DrvDoorSts`、`PassengerDoorSts`、`RRDoorSts`、`TrunkSts` 为 1 打开，0 关闭，熄火后也有。左后车门按 `65578` 那一行推断。车窗、天窗、引擎盖在日志里还没找到，要在车上识别
- 充电枪：`OBC_ConnectSts` 为 1 已插，0 未插，熄火后也有。只管慢充，快充时一直是 0。只在变化时和车机启动时输出一次。仪表的插枪提示音那几行只在通电时有，不能用
- 小电瓶电压：`POWM` 写的，是仪表系统自己量的 12 伏供电。没点火 11.7 到 12.5，READY 以后 13 到 14.6。1.10.10 以前显示的是油量传感器的电压

处理流程：

| 类 | 作用 |
|---|---|
| `LogTail` | 持续读取日志 |
| `CarFile`、`Cars` | 读取、核对、切换车型配置 |
| `CarLog` | 按配置里的规则解析日志 |
| `CarState` | 合并日志、识别到的信号、标准属性，得到车辆的当前状态 |
| `SceneLogic` | 决定触发哪个场景 |
| `LockRule` | 判断锁车、解锁 |
| `SignalLearn`、`SignalMatch`、`Topic` | 识别信号：按提示做两遍动作，找出两遍都对应的那一行 |
| `SignalAsk` | 让 AI 从候选里选，再用记录核对 |
| `Past`、`Trial`、`BlackBox` | 最近 40 次识别结果、试车、保存日志 |
| `CarTrace`、`CarDump` | 行驶中持续记录车辆信号、导出时读取完整日志 |
| `HeadUnit` | 上报时附带的车机情况：声音出口、车内网络、原厂软件、系统属性。只读，用来适配新车型 |

- 锁车、解锁要车门锁和防盗一致才响。只看车门锁会误判：行车自动落锁、停车自动开锁都会变化。充电时可能不设防，改看转向灯是否同时闪。读不到防盗的车，看是否断电
- 断电后读到的挡位一律不用（`SceneLogic.trust`）
- 车外喇叭还没适配的车（配置里 `ready` 为 `false`）：`ChannelConfig.ready()` 为假，`TalkHost.isSandbox()` 为真，声音都在车里放，也不读车外日志，只记录系统设置和广播的变化。`TalkHost.knock` 隔一段时间连一次，`QnxClient` 第一次登录成功后转为正常使用，并记住
- 没关好：锁车时有车门、后备箱、引擎盖开着，先不放锁车音，过 `timing.ajar` 再看一遍，还开着就触发 `ajar`；只有车窗、天窗开着的，锁车音照常响，8 秒后再提醒（升窗要几秒）
- 车机启动比车外系统晚二十多秒。`BootReceiver` 收到开机广播后，`LogTail.ahead` 先登录读取，再交给 `CarState`
- 增加一种可识别的信号：在 `Topic` 里加一行，在 `tools/make-phrases.py` 里写提示语并生成声音，在 `learn.js` 里写说明
- 增加一条日志规则：写进车型配置，再把日志原文加进 `PureCheck` 的 `log` 组
- `car/test/ext_test.sh log` 测试断线、重连和补漏

### 信号记忆库

识别成功的信号保存在 `Book`。车机上另存一份到 `CarTalk/signals.json`，重装后可以恢复；手机上也有备份，连接时合并，同一条以后保存的为准。

车型配置里的 `signals` 每次启动时并入记忆库，不覆盖用户自己识别的。每条记录：

```json
{"topic": "lock", "key": "log:avasSvr slog # [signalAdapter][#]BCM#_DoorLockSts value:#@3", "on": "1", "off": "3",
 "from": "built", "car": "noch sa8155_v35_p02", "name": "坦克 400 Hi4-T 2024", "note": "1 已锁，3 未锁，实车日志确认"}
```

| 字段 | 说明 |
|---|---|
| `topic` | 信号类型，`Topic` 里的编号 |
| `key` | 信号来源。`log:` 为车外日志，数字换成 `#`，末尾 `@3` 表示读第 4 个数（从 0 开始），`@*` 表示出现即触发；`prop:编号:分区` 为标准车辆属性；`set:` 为系统设置；`act:` 为系统广播。`&&` 表示同时成立，`\|\|` 表示两个动作分别输出一行 |
| `on`、`off` | 第一个、第二个动作的读数，多个值用 `\|` 隔开 |
| `hold` | 多少毫秒没有再出现算结束，用于闪烁的灯和只输出一次的信号 |
| `scale` | 电量的倍数 |
| `steady` | 重复输出的信号，刚连接时读到的第一行不算触发 |
| `car`、`name` | 车机型号（`Build.MODEL`）、车型名称 |
| `cfg` | 来自哪份车型配置 |
| `from` | `built` 软件自带，`seed` 其他车主提供，`learn` 识别得到，`pick` 手动选择，`ai` AI 选择 |
| `at`、`n`、`state` | 保存时间、触发次数、状态：空为正常，`bad` 不对，`gone` 已删除 |

## 自动播放

| 类 | 作用 |
|---|---|
| `AutoRule` | 一条设置，判断到没到时间和地点。不碰系统，在 `AutoCheck` 里测试 |
| `AutoPlay` | 听通电和定位，播放、断线重连、让出声音 |
| `Radio` | 电台和播客：自带的单子、搜索、读取节目 |

- 自带的电台和播客写在 `car/assets/radio.json`。地址失效时直接改这个文件，`rev` 改成当天日期，推送后车机一天内会取到，不用发新版
- 只能用 https 地址，系统不允许这个软件连接 http
- 电台和播客不能放到车外，连续播放会损坏喇叭
- 定位权限和 1.10.6 新增的踏板读取权限写在 `tools/pack.py` 的 `LATER` 里，不影响清单编号。没有这项权限时，页面会提示重新安装
- 位置不写进日志，也不上报

## 放歌和 K 歌

| 类 | 作用 |
|---|---|
| `MusicEngine`、`Deck` | 放歌：解码后从车内或车外播放。已点的歌、去原唱、升降调也在这里 |
| `SongPipe` | 去原唱（`NoVoice`）、升降调（`KeyShift`） |
| `SongRing`、`MixTrack` | 车外播放用的 8 kHz 单声道声音，人声写在歌里 |
| `MusicLib`、`Initials`、`Lyrics` | 歌单、拼音首字母、歌词 |
| `Stage` | MV 画面，在网页下面，跟着声音的进度走。开车时不显示 |
| `Singer`（手机） | 录音、发送。48 kHz 单声道，10 毫秒一包 |
| `Sing`（车机） | 接收、混合，播放到车内音响；歌在车外时把人声送到车外 |
| `SingIn` | 一支话筒的接收缓冲：按网络抖动调整等待时间，丢包时补上 |
| `SingFx` | 去噪、防啸叫、混响、限幅 |
| `Flow`、`Said` | 没在放歌时，把手机话筒的声音连续送到车外 |

- 歌只从一边播放（设置项 `music_on`：开 = 车外，关 = 车内）。两边相差两秒多，一起播放没法唱
- 车外的低延迟在 `ExtStream.flow()`：`wave` 边播放边读文件，还没读到的部分可以改。先测出它提前多久读，有人说话时保持一条写入命令，每 48 毫秒改一块。在电脑上的假车外系统里，人声从车外出来晚约 0.42 秒，没在放歌时第一个字晚约 0.66 秒；还没有在实车上量过
- 车外系统用不了低延迟，或中途断了，自动换回一片一片播放。日志里搜「低延迟」
- 状态里有 `ktv` 的车机（1.10.2 起）才能点歌、去原唱；没有的，手机端用旧的歌曲页。接口 `music/align` 只给 1.10.1 以前的手机端留着

- 每支话筒是一条单独的连接，配对和主连接相同。发 `{"open":"mic","to":"song"}`，车机回答 `{"t":"mic","id":编号,"port":端口}`，或 `{"t":"bye","why":原因}`
- 声音走 UDP（`Beam`，默认端口 18289），每包用这次连接的密钥加密。UDP 不通时自动改走 TCP
- `to` 是 `song` 时人声跟着歌走，歌在车外就从车外出来；是 `in` 或没有写，只从车内出来。车机的 `pong` 里有 `far`，表示现在从车外出来
- 手机每秒发一次 `ping`，车机 6 秒收不到就断开
- 主连接已被占用时，车机回答的 `bye` 带 `"full":true`，手机仍可以当话筒
- 车机版本低于 1.10.0 时不要发 `{"open":"mic"}`，先看状态里有没有 `sing`
- 修改 `SingIn`、`SingFx` 后运行 `car/test/pure_test.sh sing`；修改放歌的部分运行 `car/test/pure_test.sh deck`；修改车外播放的部分运行 `car/test/ext_test.sh`

## 声浪

| 文件 | 作用 |
|---|---|
| `Motor`、`Engines` | 一台发动机的参数，全部 48 台的表 |
| `Revs` | 转速、挡位、离合、断油：踩多少油门，转速怎么变 |
| `Roar` | 按转速算出声音：每次点火一个脉冲，经过排气管共振，再加进气、涡轮、机械增压、回火、回声 |
| `Horn` | 换成车外喇叭放得出的 8 kHz 单声道 |
| `Howl` | 播放、保存设置、限制（行驶中、车外、麦克风开着） |
| `Drive`、`DriveCar` | 「跟随行车」时的车速、挡位、踏板、转速从哪来：座舱开着用它读好的，没开就自己订车内总线，再没有就照日志的，油门最后才估 |
| `Later` | 车内、车外一起响时，让车内的晚一点，两边对齐 |
| `rev.js`、`dash.js`、`dash/*.js` | 页面、仪表的公用部分、每套仪表 |

- 页面每一帧调用一次 `H.rev(油门, 刹车)`，拿回转速、车速、挡位去画。0.4 秒没有调用，当作松开油门
- 增加发动机：在 `Engines` 里加一行，再运行 `car/test/pure_test.sh roar`，它会检查音量、削波、怠速和换挡
- 改了影响响度的数，用 `RoarCheck even` 重新量，把打印出来的表贴进 `Engines.EVEN`
- 「跟随行车」时，坦克 400 的车速、踏板、转速、扭矩来自车内总线，只订阅，用的是座舱的读法和[车型配置](cockpit/车型配置.md)。响着的时候才连，头一次要停好车。能在「音效」里关掉，和座舱里「读转速、油门和水温」是同一个开关
- 总线读不到的车，用车型配置里标了 `live` 的信号：车速、刹车、实际挡位，见 [cars.md](cars.md)。油门由 `Revs` 推算
- 仪表不能大面积闪烁。断油一秒八次，放炮更密，画大块的东西要用 `revStep` 里缓过的 `lim`、`flash`、`puff`，不要直接用 `cut`。`browser.js` 的 `calm` 会检查
- 车外走低延迟的那条路（见上一节），满 10 秒提醒，到 `Fuse` 的上限停。喊话、场景音、放歌要用车外时，声浪让开
- 仪表不用 canvas：车机的 WebView 里大块的 canvas 是黑的。底图、表盘、指针先在电脑上画成图片，刻度、数字和灯用 SVG

增加一套仪表：

1. 在 `tools/dash/` 写画法，公用的材质、光影在 `kit.js`。用新版 Chrome 或 Edge 生成图片：`node --experimental-websocket tools/make-dash.js "$EDGE" 编号`，每套不超过 300 KB
2. 在 `car/assets/ui/dash/` 写同名的脚本，在 `dash.js` 的 `LOOKS` 里加一行
3. 生成列表里的小图：`node --experimental-websocket tools/make-shots.js "$CHROME" see`
4. 单独看一套：`node car/test/preview_server.js`，打开 `/dash.html?id=编号&eng=r35&rpm=7000`
5. 运行 `car/test/browser.js` 的 `dash`、`calm`、`rev` 三组。用到新的字，运行 `tools/make-dash-fonts.py`

## 日志

- 用 `com.car.talk.link.Log`，不要用 `android.util.Log`，后者无法导出。用户的操作用 `Log.did` 记录
- 打过的字、歌名、文件名、手机名称、局域网地址、总里程可以记，排查问题有用。不要记密码、AI 密钥、位置和通话短信
- 日志包由 `LogPack`（车机）和 `Report`（手机）生成，包括车辆状态、操作记录、运行记录、检查结果、车机情况、车辆信号记录、车外系统日志、车型配置、信号记忆库、座舱的报告
- 日志包里的每个文件都经过 `Clean.file`：去掉通话短信、账号、密码和密钥、手机号、邮箱、位置坐标、车架号、蓝牙地址。检查：`car/test/pure_test.sh clean`
- 日志里有什么、没有什么，写在 `credit.js` 的 `LOG_HAS`、`LOG_NOT`，界面、README、作者的那封信用的是同样几样。收集的东西变了，这几处一起改

## AI 助手

- `Ai` 只使用各家都有的两个接口：`GET /models` 和流式的 `POST /chat/completions`，不带其他参数。公网地址必须用 https
- `Mind` 管理设置和对话。密钥保存在不备份的目录里，界面只显示末尾四位，不写进日志。用户点「传到车机」后，`Twin` 才会同步到另一端
- 随问题发送的只有 `Manual`（说明书）和 `Brief`（当前情况），发送前由 `Mind.hide` 去掉局域网地址、邮箱、文件路径、引号里的名称和长串数字
- AI 不能直接操作。回答末尾的「操作：名称 参数」和 `mind.js` 的 `ACTS` 匹配时才显示为按钮。增加操作时在 `ACTS` 里加一行，再在两端 `ui.js` 的 `HELP` 里实现
- 各家的地址和默认模型在 `mind.js` 的 `SITES` 里

## 变声

| 文件 | 作用 |
|---|---|
| `Morph` | 开关、设置、试听。松手以后把这一句交给 `MorphJob`，没成的播原声 |
| `MorphJob` | 一句话：按下就连上，边说边送去识别，松手后把文字拿去合成。断了重连一次 |
| `Volc`、`Ws` | 火山引擎的消息格式、WebSocket 连接 |
| `MorphSet`（两端共用） | 账号和音色，存在不备份的目录里。手机没连车机时先存在手机上，连上就送过去，手机上不留 |
| `morph.js` | 页面、教程、音色表 |

- 用「流式语音识别」和「语音合成 2.0」。它直接换音色的那项服务已经停了
- 账号有两种：APP ID 加 Access Token，或者只有一个 API Key。界面只显示末尾四位；账号和听到的文字都不写进日志
- 增加音色：在 `morph.js` 的 `MORPH` 里加，编号是官方音色表里的去掉开头的 `zh_` 和结尾的 `_uranus_bigtts`。用到新的字，运行 `tools/make-fonts.py`
- 修改后运行 `car/test/pure_test.sh morph`，它在本机开一个假的火山引擎，不连外网

## 注意事项

界面：

- 车机的 WebView 是 Chromium 66，不支持 flex 的 `gap`、`clamp()`、`?.`、`??`，`contract_test.js` 会检查
- 同一页的脚本共用全局变量，动作和函数不能重名，`tools/dups.js` 会检查
- `auto.js`、`back.js`、`credit.js`、`guard.js`、`guide.js`、`jig.js`、`learn.js`、`letter.js`、`mind.js`、`morph.js`、`song.js` 两端各有一份，内容必须一致。首页卡片的 `home.js` 和声浪的 `rev.js`、`dash.js` 只有车机端有
- 使用声明、免责说明、参考的项目、贡献者写在 `credit.js`，首次安装和每次更新后弹出一次。有新的人提交代码时，把名字加进 `PEOPLE`，`contract_test.js` 会和提交记录核对
- `back.js` 的裁剪换算要和 `Fit.java` 一致，用 `car/test/fit.txt` 核对。背景视频由原生画在网页下面，网页背景要透明
- 界面、文档里提到的页面路径要真实存在，`contract_test.js` 会检查。改了界面名称，`Manual` 也要改

车辆：

- **不要连接车厂的车辆服务**（`com.gwm.android.adapter.server` 等）：实车上会触发整车保护重启。车辆状态只走标准 Car API 和只读日志
- 车外系统是 QNX，用 telnet 登录后调用 `/bin/wave` 播放。确定能响的格式是 8 kHz、16 位、单声道；16 kHz 会静音；48 kHz（高清音质）没有在坦克 400 上试过
- 一条命令连同换行不能超过 255 字节。新命令要加进 `PureCheck` 的 `cmd` 组
- 收到车外的 `CTGO_` 之后才能发送音频数据。车外不回复时 `QnxClient.way` 自动改用旧方法
- 一次登录要 1.4～2.7 秒，所以保持常连。车外同时登录的数量有限（默认 8 个），平时占用 5 个：4 个播放，1 个读日志。打开仪表盘功能后再多 2 个：座舱读日志、看摄像头。用完要关闭，否则后面的登录会被拒绝

声音：

- 车外喇叭长时间响可能损坏。播放到车外的声音都要在 `Fuse` 里计时：原车喇叭用 `Fuse.CAR`，上限能在设置里改；USB 声卡用 `Fuse.USB`，上限固定；还没开始放时，用 `UsbSpeaker.fuse()` 看现在是哪个。新加一处车外输出，`contract_test.js` 会不通过，确认计时了再改里面的表。能持续播放的新功能还要接上 `TooLong` 的 10 秒提醒。场景音的次数由 `Often` 限制；麦克风由 `AutoOff`（车机）和 `Idle`（手机）关闭；手机收到车外声音的循环由 `Round` 识别
- 喇叭闲置后再播放，开头会丢失约一秒。`Outside` 会先放一段听不见的低音，时长为 `wakeMs`，可以用 `Tune` 测量。新加的播放要经过 `ExtPlayer` 或 `ExtStream`
- 实时喊话先经过 `LiveGain`：放大人声，再减去 `EchoPath` 估算的回声。修改后运行 `car/test/pure_test.sh loop`
- 完全退出和紧急恢复在 `Rescue` 里，使用单独的线程和连接，不依赖其他模块。车外的清理在 `Sweep`，只结束播放本软件文件的 `wave`。新加的车外文件要按 `Sweep` 能识别的前缀命名

网络：

- 车机能访问 `api.github.com`，不能访问 `github.com` 的下载地址，系统的下载管理器也不可用，所以更新走接口的附件地址
- 安卓 9 的 `MediaPlayer` 在播放网上的声音时被释放，会弄坏整个进程共用的网络缓冲，之后的 `HttpURLConnection` 会抛数组越界。所有联网都要套 `Net.run`，`contract_test.js` 会检查
- GitHub 接口未登录时每小时限 60 次，只在打开软件或用户点击时查询，不要改成定时
- 发布的文件名由 `Update.apk` 决定。1.8.0 pre1 和更早的版本只认 `CarTalk-…`，`publish.sh` 会多传一份，到 2027-01-12 为止；以前几次发布里重复的那份，发新版时删掉

测试里的车外系统是模拟的（`car/test/fakeqnx/`），可以模拟连接卡死、登录已满、存储已满、丢字、缺少命令。实车的声音效果、锁车时机、信号读取只能上车验证。
