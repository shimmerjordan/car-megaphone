#!/usr/bin/env bash
# 手机端自检，不需要手机。在 Git Bash 里跑：
#   JAVA_HOME=<jdk17> [NODE=<node>] [CHROME=<Chromium 66 的 chrome.exe>] phone/test.sh [logic] [ui]
set -uo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?}"
NODE=${NODE:-node}; rc=0; T="$(cygpath -m "$(mktemp -d)")"; trap 'rm -rf "$T"' EXIT
. ../tools/twice.sh

logic() {
  local jb="$(cygpath -u "$JAVA_HOME")/bin"
  "$NODE" test/contract_test.js || rc=1
  "$jb/javac" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -d "$T/obj" src/com/car/talk/phone/{Gate,Round,Idle}.java test/GateCheck.java \
    && twice 喊话判断 "$jb/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$T/obj" com.car.talk.phone.GateCheck ../car/test || rc=1
}

ui() {
  [ -n "${CHROME:-}" ] || { echo "（没给 CHROME，界面检查跳过）"; return; }
  mkdir -p "${SHOTS:=$T/shots}"
  one() { "$NODE" --experimental-websocket --no-warnings test/browser.js "$CHROME" "$(cygpath -m "$SHOTS")" "$1"; }
  together "${MOST:-3}" 手机界面 one more join,hold open,sound file,setup takes,signal morph,side learn auto mind back jig guide,cars deck,disk eye up,size sing,notice,early
}

[ $# -gt 0 ] || set -- logic ui
for part in "$@"; do
  case $part in logic) logic;; ui) ui;; *) echo "不认识 $part"; exit 2;; esac
done
[ $rc = 0 ] && echo "全部自检通过" || echo "有没过的，往上翻"
exit $rc
