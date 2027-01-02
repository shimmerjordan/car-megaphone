#!/usr/bin/env bash
# 座舱的自检，不需要车机。在 Git Bash 里跑：
#   export $(bash tools/get-tools.sh jar28 chrome); bash cockpit/test.sh [rest|live|panel]
# live 是卡时间的几组：总线、适配服务、实车数据、环视录像。rest 是其余的，再加网页和编译。
# panel 在 Chromium 66 里把面板划一遍、拼一遍，再试不顺的时候（手指丢了、车忽然动了、连点两下），再看每一页的字放不放得下，约四分钟；别的页在 car/test.sh ui 里。不写就全跑。
# 只跑名字对得上的几组：python cockpit/tools/build.py test '环视.*'
set -uo pipefail
cd "$(dirname "$0")/.."
NODE="${NODE:-node}" B=cockpit/tools/build.py bad=0 LIVE='总线|适配服务|实车数据|实时数据|听谁的|日志|信号|环视|采集'
case "${1:-}" in rest) only=("(?!$LIVE).*");; live) only=("($LIVE).*");; panel|'') only=();; *) echo "用法: cockpit/test.sh [rest|live|panel]" >&2; exit 2;; esac
ok() { echo "== $1"; "${@:2}" || { echo "失败  $1"; bad=1; }; }
# 面板的几组按时间算，机器卡一下就会误报：没过的再来一次，还不过才算
again() { "$@" && return; [ -z "${GITHUB_ACTIONS:-}" ] || echo "::warning::第一次没过，重跑：$*"; echo "-- 重跑"; "$@"; }
case "${1:-}" in panel|'')
  ok 面板的操作 again python cockpit/test/panel_run.py play ${SHOTS:+--shot "$SHOTS"}
  ok 面板不顺的时候 again python cockpit/test/panel_run.py odd ${SHOTS:+--shot "$SHOTS"}
  ok 面板的排版 again python cockpit/test/panel_run.py fit;;
esac
[ "${1:-}" != panel ] || exit $bad
if [ "${1:-}" != live ]; then
  ok 车机不认识的写法 python $B check
  ok 对着安卓9编译 python $B compile
  ok 网页 "$NODE" --test --test-reporter=spec cockpit/test/*.test.js
fi
ok "座舱 ${1:-全部}" python $B test "${only[@]}"
exit $bad
