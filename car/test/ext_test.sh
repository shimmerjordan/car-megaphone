#!/usr/bin/env bash
# 车外播放端到端测试（假车外系统）。用法: JAVA_HOME=<jdk17> JSON=<android-json> test/ext_test.sh [场景...]
# 要跑好几遍时先编译一次：test/ext_test.sh --build <目录>，后面每次带上 OBJ=<目录>
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?}" "${JSON:?}"
JB="$(cygpath -u "$JAVA_HOME")/bin"
S=src/com/car/talk
build() { "$JB/javac" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -cp "$JSON" -d "$1" test/android/util/Log.java \
  $S/{QnxClient,LiveTalk,Flow,Said,Later,WavUtil,Rates,Feed,ChannelConfig,MixTrack,MusicOut,ExtStream,PieceOut,Outside,Fuse,ExtPlayer,CarFile,CarLog,CarTrace,CarDump,LogTail,Sweep,LockRule,SceneLogic,SignalMatch,Sig,Topic}.java ../shared/src/com/car/talk/link/{Guard,Journal,Log,Clean,Mind,Ai,Net,Manual}.java test/ExtHarness.java; }
[ "${1:-}" != --build ] || { build "$2"; exit; }
T="$(cygpath -m "$(mktemp -d)")"; mkdir -p "$T/share"
[ -n "${OBJ:-}" ] || { OBJ="$T/obj"; build "$OBJ"; }
PORT=${PORT:-2323}
# 实车喇叭允许前后两片短暂重叠（分片喊话就是这么放的），测分片时照这个来
case " $* " in *" card "*|*" piece "*|*" full "*|*" again "*|*" quit "*|*" flowoff "*) export FAKE_MIX=1;; esac
case " $* " in *" flow"*) export FAKE_NATIVE=1;; esac
case "${FAKE_ARGS:-}" in *flow-jam*) touch "$T/share/.jam";; esac
FAKE_DEV=$((PORT+30000)) python -I test/fakeqnx/fake_qnx.py --port $PORT --dir "$T/share" ${FAKE_ARGS:-} > "$T/fake.log" 2>&1 &
FP=$!
trap 'kill $FP 2>/dev/null; rm -rf "$T" 2>/dev/null || true' EXIT       # 假喇叭还没放完的文件 Windows 不让删，不算没过
sleep 0.8
rc=0; "$JB/java" ${LOG:+-Dlog=1} -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$OBJ;$JSON" com.car.talk.ExtHarness "$T/share" $PORT "${@:-clip}" 2>&1 || rc=$?
if grep -E "line too long|early data" "$T/fake.log"; then echo "  失败  有命令会被终端截断，或者数据发早了会丢"; rc=1; fi
exit $rc
