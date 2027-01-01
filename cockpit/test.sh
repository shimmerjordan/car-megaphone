#!/usr/bin/env bash
# 座舱的自检，不需要车机。在 Git Bash 里跑：
#   export $(bash tools/get-tools.sh jar28); bash cockpit/test.sh [rest|live]
# live 是卡时间的几组：总线、适配服务、实车数据、环视录像。rest 是其余的，再加网页和编译。不写就全跑。
# 只跑名字对得上的几组：python cockpit/tools/build.py test '环视.*'
set -uo pipefail
cd "$(dirname "$0")/.."
NODE="${NODE:-node}" B=cockpit/tools/build.py bad=0 LIVE='总线|适配服务|实车数据|实时数据|听谁的|日志|信号|环视|采集'
case "${1:-}" in rest) only=("(?!$LIVE).*");; live) only=("($LIVE).*");; '') only=();; *) echo "用法: cockpit/test.sh [rest|live]" >&2; exit 2;; esac
ok() { echo "== $1"; "${@:2}" || { echo "失败  $1"; bad=1; }; }
if [ "${1:-}" != live ]; then
  ok 车机不认识的写法 python $B check
  ok 对着安卓9编译 python $B compile
  ok 网页 "$NODE" --test --test-reporter=spec cockpit/test/*.test.js
fi
ok "座舱 ${1:-全部}" python $B test "${only[@]}"
exit $bad
