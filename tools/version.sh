#!/usr/bin/env bash
# 这一次该发哪个版本号。源码和 CHANGELOG.md 里只写三个数（1.9.0），pre 号不用写，这里看标签自己加：
#   这个版本号还没发布过      发它自己：1.9.0
#   发布过了，软件又改过      接着上一次加一：1.9.0.1、1.9.0.2……给人看的写成「1.9.0 pre1」
#   发布过了，软件没动        不发。只改了说明、测试、流程的都算没动
# beta 分支上的是内测版，只发给试车的车友，和上面的各走各的：
#   源码里写的是要发的那个大版本（2.0.0），第一次内测是 1.99.1，代号 19901，给人看的写成「2.0.0 内测 1」。
#   这样它比 1.x 都新，比 2.0.0 旧：正式版一发布，装着内测版的自己会换过去。每次内测留一个标签 beta-1.99.1
# 用法：
#   tools/version.sh                        打印四行：name= code= last=（这个版本号上一次发的是哪一个） publish=yes|no
#   tools/version.sh beta                   同上，算的是内测版
#   tools/version.sh stamp 1.9.0.1 10901    把版本号写进手上这份源码，打包前用，不要提交
#   tools/version.sh notes 1.9.0.1 1.9.0    这一版的说明，会显示在软件的更新弹窗里。后一个是上面的 last，没有就不写
#   tools/version.sh page 1.9.0.1 1.9.0     同一段说明，写成发布页上看的样子
#   tools/version.sh codes                  发布过的每一版和它的代号，一行一个
# 要看得到全部标签和历史，浅克隆下来的不行
set -euo pipefail
cd "${ROOT:-$(dirname "$0")/..}"
# 会进安装包的，和决定怎么打包的。电台的单子不算：车机自己会来取新的，不用为它发一版
APP=(car/AndroidManifest.xml car/src car/res car/assets phone/AndroidManifest.xml phone/src phone/res phone/assets shared/src shared/tell.txt
  cockpit/core cockpit/droid cockpit/car cockpit/assets cockpit/web cockpit/cars cockpit/tools/build.py tools/stubs
  LICENSE LICENSE-MIT tools/build-car.sh tools/build-phone.sh tools/pack.py ':(exclude)car/assets/radio.json')
# 内测版的说明都以这一句开头，正式版没有。装好第一次打开时弹的那封信上也有，写在 letter.js 里，两处要一样
SAID='此为内测版本，后续会在鸣野正式包推送正式的更新。'
# 内测版的样子，和 AppVersion.beta() 是同一条规矩
beta() { [[ $1 =~ ^[0-9]+\.99\.[0-9]+$ ]]; }
# 1.99.3 是 2.0.0 的内测
target() { echo "$((${1%%.*} + 1)).0.0"; }
show() { if beta "$1"; then echo "$(target "$1") 内测 ${1##*.}"; else sed -E 's/^([0-9]+\.[0-9]+\.[0-9]+)\.([0-9]+)$/\1 pre\2/' <<< "$1"; fi; }

# 代号给系统比大小，每发布一次都要变大。后两段不超过 9 时照着版本号写：1.9.0 是 10900，1.9.0.1 是 10901。
# 装着 1.8.0 pre1 的要从它倒推版本号。超过 9 了，就比上一个大 1：1.10.9 是 11090，1.10.10 是 11091。
# 标准输入是按先后排好的版本号，每个后面添上代号
codes() { awk -F. '{c = $1 * 10000 + $2 * 100 + $3 * 10 + $4; n = $3 > 9 || $4 > 9 || c <= n ? n + 1 : c; print $0, n}'; }
# 发布过的，按先后排好
tags() { git tag -l 'v*' | sed 's/^v//' | grep -E '^[0-9]+(\.[0-9]+){2,3}$' | sort -V || true; }

# 源码里写的版本号
base() {
  local v; v=$(grep -oE 'versionName="[^"]+' car/AndroidManifest.xml | cut -d'"' -f2)
  [[ $v =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "::error::版本号只写三个数，pre 号会自己加：$v" >&2; exit 1; }
  echo "$v"
}
# 软件从那个标签以后动过没有
moved() { ! git diff --quiet "$1" HEAD -- "${APP[@]}"; }

# CHANGELOG.md 里某一版那一节，不要空行
section() { tr -d '\r' | awk -v t="## $1" '/^## / {on = $0 == t; next} on && NF'; }

# 开头那封信里编了号的段落，都用现在的写法：改过的名字、错字，前几次的说明里也跟着改
fresh() { awk 'NR == FNR {if (/^[0-9]+\. /) now[$1] = $0; next} /^[0-9]+\. / && ($1 in now) {$0 = now[$1]} {print}' <(section "$1" < CHANGELOG.md) -; }

# pre 版写的是比上一次多了什么：这一节里新添的几条；一条没添，就用提交的标题。后面接着列出前几次的，免得隔了几版才更新的人漏看
notes() {   # 版本 上一次
  local base to=HEAD head='' was from new
  base=$(cut -d. -f1-3 <<< "$1") was=("v$base" "v$base.*")
  if beta "$1"; then base=$(target "$1") was=("beta-${1%.*}.*"); fi
  [ -n "$(section "$base" < CHANGELOG.md)" ] || { echo "::error::CHANGELOG.md 里没写 $base" >&2; exit 1; }
  ! beta "$1" || echo "$SAID"
  for from in $([ -z "${2:-}" ] || git tag -l "${was[@]}" | sort -rV); do
    # 开头那封信里编了号的段落，改一个字也不算新添的
    new=$(git show "$to:CHANGELOG.md" | section "$base" | grep -vxFf <(git show "$from:CHANGELOG.md" | section "$base"; echo -) | grep -vE '^[0-9]+\. ' || true)
    [ -n "$new" ] || new=$(git log --reverse --no-merges --format='- %s' "$from..$to" -- "${APP[@]}")
    printf '%s%s\n' "$head" "${new:-- 小修小补}"
    to=$from head=$(printf '\n%s 的改动：\n.' "$(show "${from#*[v-]}")"); head=${head%.}
  done
  printf '%s%s\n' "$head" "$(git show "$to:CHANGELOG.md" | section "$base" | fresh "$base")"
}
# 发布页把它当 Markdown：不成条的各隔一行，不然挤成一段；@名字 中间垫一个看不见的字，免得去打扰同名的人；~ 不当成删除线；
# 网址圈起来，免得连着后面的汉字。软件从发布页取说明时会改回来，见 Update.plain
page() { awk 'NR > 1 && NF && was != "" && !(/^- / && was ~ /^- /) {print ""} {was = $0; print}' | sed -E 's/@/@\xE2\x80\x8B/g; s/~/\\~/g; s#https?://[A-Za-z0-9._/%?=&+-]+#<&>#g'; }

case ${1:-} in
  '')
    V=$(base)
    all=$(tags)
    last=$(grep -E "^${V//./\\.}(\.[0-9]+)?$" <<< "$all" | tail -1 || true)
    name=$V publish=yes
    if [ -n "$last" ]; then
      if moved "v$last"; then n=${last#"$V"}; n=${n#.}; name=$V.$((${n:-0} + 1))
      else name=$last publish=no; fi
    fi
    printf 'name=%s\ncode=%s\nlast=%s\npublish=%s\n' "$name" "$(printf '%s\n%s\n' "$all" "$name" | grep . | sort -Vu | sed "/^${name//./\\.}\$/q" | codes | tail -1 | cut -d' ' -f2)" "$last" $publish
    ;;
  beta)
    V=$(base)
    [[ $V =~ ^[1-9][0-9]*\.0\.0$ ]] || { echo "::error::只有 2.0.0 这样的大版本有内测版，源码里写的是 $V" >&2; exit 1; }
    pre=$((${V%%.*} - 1)).99
    last=$(git tag -l "beta-$pre.*" | sed 's/^beta-//' | sort -V | tail -1)
    n=${last##*.} publish=yes
    if [ -z "$last" ] || moved "beta-$last"; then n=$((${n:-0} + 1)); else publish=no; fi
    [ "$n" -le 99 ] || { echo "::error::内测版的代号用完了，最多 99 次" >&2; exit 1; }
    printf 'name=%s\ncode=%s\nlast=%s\npublish=%s\n' "$pre.$n" $((${pre%.*} * 10000 + 9900 + n)) "$last" $publish
    ;;
  stamp)
    sed -i -E "s/versionCode=\"[0-9]+\"/versionCode=\"$3\"/; s/versionName=\"[^\"]+\"/versionName=\"$2\"/" car/AndroidManifest.xml phone/AndroidManifest.xml
    sed -i -E "s/NAME = \"[^\"]+\";/NAME = \"$2\";/; s/CODE = [0-9]+;/CODE = $3;/" shared/src/com/car/talk/link/AppVersion.java
    ;;
  notes) notes "$2" "${3:-}";;
  page) notes "$2" "${3:-}" | page;;
  codes) tags | codes;;
  show) show "$2";;
  is-beta) beta "$2";;
  *) echo "不认识 $1" >&2; exit 2;;
esac
