#!/usr/bin/env bash
# 纯计算部分的检查，几组同时跑，没过的单独再来一次，还不过才算。用法: JAVA_HOME=<jdk17> JAR=<android.jar> JSON=<android-json> test/pure_test.sh [down|download|loud|scene|signal|file|dsp|wav|cmd|link|log|runs|long|fit|said|fuse|book|ask|ai|tell|clean|voice|loop|auto|sing|deck|roar|takes|usb|morph|drive|eye|disk ...]
# fuse 是没人来停时怎么自己停；voice 是喊话音质那一套（回声抑制、降噪、音量、二维码），用真人录音 voice8k.wav；loop 是实时喊话的闭环模拟；file 是车型配置，book 是信号记忆库，ask 是识别时问 AI，ai 是和 AI 服务说话，tell 是上报问题（都在本机开一个假的），clean 是日志交出去之前过的那一道，账号、密钥、位置这些要去掉，排查用的要留着，auto 是自动播放，sing 是 K 歌话筒，deck 是放歌（升降调、消人声、歌词、拼音首字母），roar 是声浪，morph 是变声（在本机开一个假的火山引擎），drive 是声浪要的车速、踏板从哪来，eye 是手机看摄像头的那条连接（两头都是真的，座舱是假的），disk 是手机让座舱办的事、存取整个车机存储里的文件
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?}" "${JAR:?}" "${JSON:?}"
JB="$(cygpath -u "$JAVA_HOME")/bin"
T="$(cygpath -m "$(mktemp -d)")"; trap 'rm -rf "$T"' EXIT
. ../tools/twice.sh
S=src/com/car/talk
"$JB/javac" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -cp "$JAR" -sourcepath ../cockpit/core/src -d "$T/obj" test/android/util/Log.java \
  $S/{AudioDecoder,PcmFile,Formats,Clip,RateStream,Rates,Loud,LiveLoud,Render,ExtPlayer,ExtStream,PieceOut,MusicOut,Feed,MixTrack,SceneLogic,LockRule,LogTail,SignalMatch,SignalAsk,Sig,Topic,CarFile,CarLog,CarTrace,CarDump,HeadUnit,LocalSpeaker,CabinAudio,Sweep,StreamDsp,StreamEnhancer,EchoCancel,WavUtil,LiveTalk,QnxClient,Flow,Said,ChannelConfig,VoiceFx,BuiltinSounds,QrCode,Mic,PhoneMic,TooLong,Outside,Fuse,AutoOff,Often,Lan,Talking,LiveGain,EchoPath,TuneCalc,Spoken,AutoRule,Radio,SingIn,SingFx,KeyShift,NoVoice,Lyrics,Initials,SongPipe,SongRing,Motor,Engines,Revs,Roar,Horn,Later,FdbusProto,FdbusClient,AdapterSignals,CarProbe,UsbSpeaker,MusicLimit,SoundLib,Takes,Ws,Volc,MorphJob,Drive,PhoneEyes,PhoneDeck,PhoneDisk}.java ../phone/src/com/car/talk/phone/EyeLink.java ../shared/src/com/car/talk/link/*.java \
  test/Run.java test/PureCheck.java test/DownloadCheck.java test/MindCheck.java test/FileCheck.java test/AiCheck.java test/TellCheck.java test/CleanCheck.java test/LoopCheck.java test/OfflineCheck.java test/AutoCheck.java test/SingCheck.java test/DeckCheck.java test/RoarCheck.java test/TakesCheck.java test/UsbRouteCheck.java test/MorphCheck.java test/DriveCheck.java test/EyePhone.java test/EyeCheck.java test/DiskCheck.java
[ $# -gt 0 ] || set -- down download loud scene signal file dsp wav cmd link log runs long fit said fuse book ask ai tell clean voice loop auto sing deck roar takes usb morph drive eye disk
LIMIT=${LIMIT:-240}      # 一组最多几秒。平时最慢的一组也只要几十秒
one() {
  local m=$1 c="com.car.talk.PureCheck $1"
  case $m in
    voice) c=OfflineCheck;;
    loop) c=com.car.talk.LoopCheck;;
    book|ask) c="com.car.talk.MindCheck $m .";;
    download) c=com.car.talk.link.DownloadCheck;;
    tell) c=com.car.talk.link.TellCheck;;
    clean) c=com.car.talk.link.CleanCheck;;
    file) c="com.car.talk.FileCheck $PWD/..";;
    auto) c="com.car.talk.AutoCheck $PWD/assets/radio.json";;
    sing) c=com.car.talk.SingCheck;;
    deck) c=com.car.talk.DeckCheck;;
    roar) c=com.car.talk.RoarCheck;;
    takes) c=com.car.talk.TakesCheck;;
    usb) c=com.car.talk.UsbRouteCheck;;
    drive) c="com.car.talk.DriveCheck $PWD/../cockpit";;
    eye) c=com.car.talk.EyeCheck;;
    disk) c=com.car.talk.DiskCheck;;
    ai|morph)
      "$JB/keytool" -genkeypair -alias a -keyalg RSA -dname CN=localhost -ext san=dns:localhost,ip:127.0.0.1 -validity 30 -keystore "$T/$m.p12" -storetype PKCS12 -storepass changeit > /dev/null 2>&1      # 本机假服务用的证书，用完就扔
      [ "$m" = ai ] && c="com.car.talk.link.AiCheck $T/$m.p12" || c="com.car.talk.MorphCheck $T/$m.p12";;
  esac
  # 到时间由 Run 停掉并打出停在哪里；Java 自己退不出来时再由 timeout 停掉
  timeout -k 5 $((LIMIT + 20)) "$JB/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Djava.io.tmpdir="$T" -cp "$T/obj;$JSON;$JAR;$(cygpath -m "$PWD/test")" Run $LIMIT $c || {
    [ $? -lt 124 ] || echo "  失败  $m 退不出来，停掉了"; return 1; }
}
set +e; rc=0
together $# 计算 one "$@"
exit $rc
