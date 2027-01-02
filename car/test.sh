#!/usr/bin/env bash
# 车机端自检，不需要车机。在 Git Bash 里跑：
#   JAVA_HOME=<jdk17> JAR=<android-28/android.jar> JSON=<android-json> [NODE=<node>] [CHROME=<Chromium 66 的 chrome.exe>] ./test.sh [logic] [channel] [ui]
# 这几样 tools/get-tools.sh 都会备好。不写就全跑。channel 很慢，可以拆开跑：channel:1/3 是三份里的第一份。
# 界面检查要和车机同版本的 Chromium 66，没给就跳过
set -uo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?}" "${JAR:?}"
NODE=${NODE:-node}; rc=0; T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
. ../tools/twice.sh
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Xmx220m -XX:+UseSerialGC}"

logic() {
  "$NODE" test/contract_test.js || rc=1
  bash test/pure_test.sh || rc=1
}

channel() {   # 第几份 一共几份
  echo "== 车外通道（假的车外系统）$1/$2"
  # 按真实时间播放，电脑太忙会误报，所以同时最多三个。没过的连运行日志一起打出来。每一份的端口错开，在同一台电脑上也不会撞
  local base i=0 x a f pids=() names=() again=() port
  base=$(python -I test/ports.py $((2291 + 40 * $1)) 40 | tr -d '\r') || { rc=1; return; }
  port=$base
  export OBJ="$(cygpath -m "$T/obj$1")"
  bash test/ext_test.sh --build "$OBJ" 2>&1 | grep -v "Picked up"
  # 跑一个场景：端口 场景 假系统的参数。ExtHarness 四分钟会自己停，这里再兜一层，免得别的程序卡住时一直等下去
  one() { LOG=1 PORT=$1 FAKE_ARGS="$3" timeout -k 10 300 bash test/ext_test.sh "$2" > "$T/$1.txt" 2>&1 || { case $? in 124|137) sleep 2; printf '\n  失败  5 分钟还没跑完，停掉了\n' >> "$T/$1.txt";; esac; return 1; }; }
  for x in clip card kill pull "nopull|--no-ftp" "hang|--ftp-hang 2" "jam|--jam-up 1" stream piece overlay long "stream|--no-n" "full|--full" selftest "selftest-stale|--stale" \
           "stall|--stall 2,14,27" "clip|--stall-up 1" "crowd|--max 3" again "stream|--lose 3,6,8,11,15,19,24" \
           "clip|--no-go" "clip|--no-cksum" "full|--no-go" "late|--slow-go" "clip|--lose-up 1,2" wake "wake|--no-ftp" fuse fuselive halt log dump quit left flow "flow|--stdio 4096" flowboth flowsong "flowsong|--stdio 4096" "flowsong|--flow-jam 2" "flowoff|--no-n" "flowoff|--stale" \
           "auth|--password tank"; do
    [ $((i++ % $2)) = $(($1 - 1)) ] || continue
    while [ "$(jobs -rp | wc -l)" -ge 3 ]; do wait -n || true; done
    a=""; [[ $x == *"|"* ]] && a="${x#*|}"
    one $port "${x%%|*}" "$a" & pids+=($!); names+=("$x"); port=$((port + 1))
  done
  for i in "${!pids[@]}"; do
    f="$T/$((base + i)).txt"; echo "-- ${names[$i]}"
    if wait "${pids[$i]}"; then grep -vE "Picked up|^[DIWE] [0-9]+ " "$f"; else again+=("$i"); grep -v "Picked up" "$f"; fi
  done
  # 机器卡一两秒，声音就真的会晚，不一定是代码不对：等别的都跑完，没过的单独再来一次，还不过才算
  for i in "${again[@]}"; do
    x=${names[$i]}; f="$T/$((base + i)).txt"; a=""; [[ $x == *"|"* ]] && a="${x#*|}"
    [ -z "${GITHUB_ACTIONS:-}" ] || echo "::warning::车外通道「$x」第一次没过，单独重跑：$(grep -E "^ +失败|Exception" "$f" | head -1)"
    echo "-- 单独重跑 $x"
    port=$((base + i + 1000)); f="$T/$port.txt"          # 换个端口：上一次要是卡住停掉的，假喇叭还占着
    if one $port "${x%%|*}" "$a"; then grep -vE "Picked up|^[DIWE] [0-9]+ " "$f"; else rc=1; grep -v "Picked up" "$f"; fi
  done
}

ui() {
  [ -n "${CHROME:-}" ] || { echo "（没给 CHROME，界面检查跳过）"; return; }
  mkdir -p "${SHOTS:=$T}"
  one() { "$NODE" --experimental-websocket --no-warnings test/browser.js "$CHROME" "$(cygpath -m "$SHOTS")" "$1"; }
  together "${MOST:-3}" 车机界面 one talk,rec sound,song scene learn auto mind setup takes,back morph jig home lay,notice deck guide,cars up light,size phone rev calm,early dash dcluster dedit,dhud deyes,dset dkeep,dcar dfiles,dfit dlight,dball
}

[ $# -gt 0 ] || set -- logic channel ui
for part in "$@"; do
  case $part in
    logic) logic;;
    channel) channel 1 1;;
    channel:*/*) part=${part#*:}; channel "${part%/*}" "${part#*/}";;
    ui) ui;;
    *) echo "不认识 $part"; exit 2;;
  esac
done
[ $rc = 0 ] && echo "全部自检通过" || echo "有没过的，往上翻"
exit $rc
