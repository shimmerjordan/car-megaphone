#!/usr/bin/env bash
# 全部自检，不需要车机和手机，十二分钟左右。在 Git Bash 里跑：
#   export $(bash tools/get-tools.sh jar28 json chrome); bash tools/test.sh
# 另外要有 JDK 17（JAVA_HOME）、Node 20 以上（NODE 或者在 PATH 里）、Python 3。
# 能同时跑的都同时跑，分成四拨：座舱的总线、车外通道是按真实时间走的，电脑太忙会误报，所以各自单独一拨。
# 每一样的完整输出在 $OUT 里，没过的把原因打出来。GitHub 上是分到几台机器同时跑的，见 .github/workflows/build.yml
# Windows 同时开太多进程时可设 CHANNEL_SHARDS=1，每份最多同时测三个车外场景。
set -uo pipefail
shards="${CHANNEL_SHARDS:-3}"
case "$shards" in 1|2|3) ;; *) echo "CHANNEL_SHARDS 应为 1、2 或 3" >&2; exit 2;; esac
cd "$(dirname "$0")/.."
OUT="${OUT:-$(mktemp -d)}"; mkdir -p "$OUT"; bad=0 names=() pids=()
go() { names+=("$1"); { "${@:2}" > "$OUT/$1.txt" 2>&1; c=$?; echo "$SECONDS $c" > "$OUT/$1.done"; exit $c; } & pids+=($!); }
# 等这一拨都跑完，再一样样报结果
gather() {
  local i n at c start=$1
  for i in "${!pids[@]}"; do
    wait "${pids[$i]}"; n=${names[$i]}; read -r at c < "$OUT/$n.done"
    if [ "$c" = 0 ]; then echo "通过  $n  $((at - start)) 秒，$(grep -cE '^ *(通过|ok) ' "$OUT/$n.txt") 项"
    else bad=1; echo "没过  $n  $((at - start)) 秒"; grep -E "^ *失败|FAIL|Exception|rror|✗|^not ok" "$OUT/$n.txt" | head -12 | sed 's/^/      /'; fi
  done
  names=() pids=()
}

go 手机计算 bash phone/test.sh logic
go 车机计算 bash car/test.sh logic
go 版本号 bash tools/version_test.sh
go 打包 python tools/pack_test.py
go 个人信息 python tools/leak.py
gather 0
t=$SECONDS
go 座舱 bash -c 'bash cockpit/test.sh rest; a=$?; bash cockpit/test.sh live && exit $a'
gather $t
t=$SECONDS; export MOST="${MOST:-4}"
go 车机界面 bash car/test.sh ui
go 手机界面 bash phone/test.sh ui
go 座舱面板 bash cockpit/test.sh panel
gather $t
t=$SECONDS
for ((i=1; i<=shards; i++)); do go 车外通道$i bash car/test.sh channel:$i/$shards; done
gather $t
echo "一共 $SECONDS 秒，完整输出在 $OUT"
exit $bad
