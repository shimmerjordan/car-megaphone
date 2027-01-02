#!/usr/bin/env bash
# 把两个安装包装进已经开好的模拟器，打开，看界面出不出得来、会不会闪退，截图留底。
# 再像用户一样更新：装着旧的，软件弹窗问，点「更新」，看是不是真的换成了新的。
#   上一个发布版 → 这一版：用户这次会走的路
#   这一版 → 下一版：用户下次会走的路。更新的代码坏了的话，发出去就再也叫不回来
# 用法: tools/smoke.sh <车机.apk> <手机.apk> <截图目录> [放上一个发布版的目录] [make-ladder.sh 出的目录]
# 会把模拟器里装着的这两个软件删掉重装。只试其中一个就设 WHO=car 或 WHO=phone。电脑上连着好几台设备时，先设好 ANDROID_SERIAL
# 车机端最后还会打开仪表盘走一遍，见 smoke-cockpit.js。电脑上没有 node 就跳过，LADDER 那几样不想跑就不给目录
set -uo pipefail
export MSYS_NO_PATHCONV=1 PYTHONUTF8=1      # 在 Git Bash 里跑时，别把手机上的路径改成电脑上的
command -v python3 > /dev/null && python3 -c '' 2> /dev/null || python3() { python "$@"; }
CAR=$1 PHONE=$2 OUT=$3 LAST=${4:-} LADDER=${5:-} WHO=${WHO:-car phone}; mkdir -p "$OUT"; bad=0
api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
say() { if [ "$1" = 0 ]; then echo "  通过  $2"; else echo "  失败  $2"; echo "::error::API $api：$2"; bad=1; fi; }

declare -A PKG=([car]=com.car.talk [phone]=com.car.talk.phone) UI=([car]=.BoardActivity [phone]=.MainActivity) \
  SIZE=([car]=2880x1080 [phone]=1080x2340) DPI=([car]=160 [phone]=440) SEE=([car]='喊话\|车机端' [phone]='车机\|车外') NEW=([car]=$CAR [phone]=$PHONE)

screen() { adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" > /dev/null 2>&1; adb shell cat /sdcard/ui.xml 2> /dev/null; }      # 画面一直在动时会失败，过一会儿再试
code() { adb shell dumpsys package "$1" | grep -oE 'versionCode=[0-9]+' | head -1 | cut -d= -f2; }
name() { adb shell dumpsys package "$1" | grep -oE 'versionName=[0-9.]+' | head -1 | cut -d= -f2; }
shell() { python3 -I -c "import sys, zipfile; z = zipfile.ZipFile(sys.argv[1]); print(z.read('assets/shell').decode().strip() if 'assets/shell' in z.namelist() else '')" "$1" | tr -d '\r'; }
root() { adb root > /dev/null; sleep 2; adb wait-for-device; }
net() { adb shell "svc wifi $1; svc data $1"; }
put() { adb uninstall "${PKG[$1]}" > /dev/null; adb install -g "$2" | tail -1; adb shell appops set "${PKG[$1]}" SYSTEM_ALERT_WINDOW allow; }

open() {   # 截图名 car|phone
  local p=${PKG[$2]} seen=1 i
  adb shell wm size "${SIZE[$2]}"; adb shell wm density "${DPI[$2]}"; sleep 2
  adb logcat -c
  adb shell am start -W -n "$p/${UI[$2]}" | grep -E "Status|TotalTime"
  for i in 1 2 3 4 5 6 7 8 9 10; do
    sleep 3
    screen | grep -q "${SEE[$2]}" && { seen=0; break; }
  done
  adb exec-out screencap -p > "$OUT/$1.png"
  say $seen "$1：界面出来了（有「${SEE[$2]}」）"
  well "$1" "$2"
}
well() {   # 截图名 car|phone。没有闪退，还在运行
  adb logcat -d > "$OUT/$1.log"
  grep -A25 "FATAL EXCEPTION" "$OUT/$1.log" | grep -q "${PKG[$2]}" && { grep -A25 "FATAL EXCEPTION" "$OUT/$1.log" | head -40; say 1 "$1：没有闪退"; } || say 0 "$1：没有闪退"
  [ -n "$(adb shell pidof "${PKG[$2]}")" ]; say $? "$1：还在运行"
}

# 点画面上的一个按钮，按钮上的字要整个对上。一直没有就返回 1。使用声明、第一次打开的引导挡在前面的话，先点掉
press() {   # 字（正则） [最多看几次]
  local i at
  for ((i = 0; i < ${2:-15}; i++)); do
    at=$(screen | python3 -I -c "
import html, re, sys
nodes = [dict(re.findall(r'(\S+?)=\"([^\"]*)\"', n)) for n in re.findall(r'<node [^>]*>', sys.stdin.buffer.read().decode('utf-8', 'replace'))]
for want in ('知道了', '跳过', sys.argv[1]):
    for a in nodes:
        if any(re.fullmatch(want, html.unescape(a.get(k, '')).strip()) for k in ('text', 'content-desc')):
            b = list(map(int, re.findall(r'\d+', a['bounds'])))
            print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2, 'skip' if want != sys.argv[1] else '')
            sys.exit()
" "$1" | tr -d '\r')
    [ -z "$at" ] || { sleep 1; adb shell input tap ${at% skip}; [[ $at == *skip ]] || return 0; }
    sleep 2
  done
  return 1
}

# 作者写给大家的话，弹窗的标题
MAIL=$(sed -n "s/^  name: '\(.*\)',\$/\1/p" "$(dirname "$0")/../car/assets/ui/letter.js")
mail() { local i; for i in 1 2 3 4 5; do sleep 2; ! screen | grep -qF "$MAIL" || return 0; done; return 1; }

# 第一次打开先是使用声明，再是作者的话，再是引导，看过以后再打开就没有了
guide() {   # car|phone
  local p=${PKG[$1]} i
  press '知道了' 6; say $? "$1：第一次打开有使用声明"
  mail && press '知道了' 6; say $? "$1：接着是作者写给大家的话"
  press '跳过' 6; say $? "$1：第一次打开有使用引导"
  sleep 2; adb shell am force-stop "$p"; adb shell am start -W -n "$p/${UI[$1]}" > /dev/null
  for i in 1 2 3 4 5 6; do sleep 3; screen > "$OUT/$1.xml"; grep -q "${SEE[$1]}" "$OUT/$1.xml" && break; done
  grep -q "${SEE[$1]}" "$OUT/$1.xml" && ! grep -qE '"(跳过|知道了)"' "$OUT/$1.xml"; say $? "$1：看过以后不再出来"
  adb exec-out screencap -p > "$OUT/$1-home.png"
}

# 新版已经下好的样子：安装包放在软件自己的目录里，记着它的大小和哈希。先断网，不然它又去问 GitHub，会把这一份当成多余的清掉
AS=CarTalk      # 装着 1.8.0 pre1 和更早版本的，只认这样开头的文件名
offer() {   # car|phone 版本 新包
  local p=${PKG[$1]} f="$AS-$1-$2.apk" x; x=$(mktemp)
  command -v cygpath > /dev/null && x=$(cygpath -m "$x")      # Windows 上的 adb 不认 /tmp
  net disable
  adb shell am force-stop "$p"
  python3 -I - "$1" "$2" "$3" "$f" > "$x" <<'PY'
import hashlib, html, json, sys
who, ver, src, name = sys.argv[1:]
d = open(src, 'rb').read()
r = json.dumps({'ver': ver, 'notes': '- test', who: {'name': name, 'size': len(d), 'sha': hashlib.sha256(d).hexdigest()}})
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map><string name=\"release\">%s</string></map>" % html.escape(r))
PY
  adb push "$3" /data/local/tmp/new.apk > /dev/null; adb push "$x" /data/local/tmp/update.xml > /dev/null; rm -f "$x"
  adb shell "cd /data/data/$p && mkdir -p files/give shared_prefs && cp /data/local/tmp/new.apk files/give/$f && cp /data/local/tmp/update.xml shared_prefs/ && chown -R \$(stat -c %u:%g /data/data/$p) files shared_prefs && chmod 660 shared_prefs/update.xml && restorecon -R /data/data/$p"
}

# 装着旧的，新版来了：等软件自己弹窗，点「更新」。要走系统安装器的，到它的画面上再点一次
renew() {   # 截图名 car|phone 新包 新包的代号 新包的版本 self|sys
  local n=$1 w=$2 p=${PKG[$2]} i ok=1
  adb shell appops set "$p" REQUEST_INSTALL_PACKAGES allow > /dev/null 2>&1
  offer "$w" "$5" "$3"
  # 上一遍留下的安装画面要先清掉：同一个安装包再交给安装器，系统只会把旧画面原样叫回来
  [ "$6" = self ] || for i in com.android.packageinstaller com.google.android.packageinstaller; do adb shell am force-stop $i; done
  adb shell wm size "${SIZE[$w]}"; adb shell wm density "${DPI[$w]}"; sleep 2; adb logcat -c
  adb shell am start -W -n "$p/${UI[$w]}" > /dev/null
  press '更新|安装'; say $? "$n：弹窗问要不要更新，点了"
  if [ "$6" = self ]; then
    for ((i = 0; i < 20 && ok; i++)); do sleep 2; adb shell "cat /proc/\$(pidof $p | cut -d' ' -f1)/maps 2> /dev/null" | grep -q "run/$4.apk" && ok=0; done
    say $ok "$n：重新打开，跑着的就是 $4"
    for ((i = 0; i < 10; i++)); do sleep 2; screen | grep -q "${SEE[$w]}" && break; done
    [ $i -lt 10 ]; say $? "$n：新版的界面出来了"
  else
    press 'INSTALL|Install|UPDATE|Update|安装|更新|继续安装' 20; say $? "$n：到了系统的安装画面，点了"
    for ((i = 0; i < 20 && ok; i++)); do sleep 2; [ "$(code "$p")" = "$4" ] && ok=0; done
    say $ok "$n：系统登记的是 $4"
    # 安装器「装好了」的框有时晚一步才出来，盖在刚打开的软件上面，所以没看到就再打开一次
    for ((i = 0; i < 10; i++)); do adb shell am start -W -n "$p/${UI[$w]}" > /dev/null; sleep 2; screen | grep -q "${SEE[$w]}" && break; done
    [ $i -lt 10 ]; say $? "$n：装完能打开"
  fi
  # 「装好了」的框这时才盖上来的话，也再打开一次
  press '知道了' 8 || { adb shell am start -W -n "$p/${UI[$w]}" > /dev/null; press '知道了' 8; }; say $? "$n：更新以后第一次打开，有使用声明"
  adb exec-out screencap -p > "$OUT/$n.png"
  well "$n" "$w"
  net enable
}
# 外壳一样、安卓 9 以上，软件自己换；不然走系统安装器
way() { [ "$api" -ge 28 ] && [ -n "$(shell "$1")" ] && [ "$(shell "$1")" = "$(shell "$2")" ] && echo self || echo sys; }

# 临时密钥签的包，正式版会因为签名不对而不要它。这时跳过核对，直接放到启动时去找的地方，只试换上以后起不起得来
slip() {   # 截图名 car|phone 新包 新包的代号
  local p=${PKG[$2]} d="/data/data/${PKG[$2]}/no_backup/run"
  adb push "$3" /data/local/tmp/new.apk > /dev/null
  adb shell "mkdir -p $d && cp /data/local/tmp/new.apk $d/$4.apk && chmod 400 $d/$4.apk && printf 'now=$4\nlen=$(wc -c < "$3" | tr -d ' ')\nfresh=1\n' > $d/state && chown -R \$(stat -c %u:%g /data/data/$p) $d && restorecon -R $d" > /dev/null
  open "$1" "$2"
  adb shell "cat /proc/\$(pidof $p | cut -d' ' -f1)/maps" | grep -q "run/$4.apk"; say $? "$1：自己换到了 $4"
}

echo "== Android API $api"
for w in $WHO; do
  adb uninstall "${PKG[$w]}" > /dev/null 2>&1      # 以前的数据还在的话，使用声明和引导就不会再出来
  adb install -g "${NEW[$w]}" | tail -1; say $? "$w 装上了"
  adb shell appops set "${PKG[$w]}" SYSTEM_ALERT_WINDOW allow
done
declare -A CODE NAME
for w in $WHO; do CODE[$w]=$(code "${PKG[$w]}"); NAME[$w]=$(name "${PKG[$w]}"); open $w $w; guide $w; done

if [ -n "$LAST" ]; then
  echo "== 从上一个发布版换过来"
  root
  for w in $WHO; do
    from=$(ls "$LAST"/*-$w-*.apk 2> /dev/null | head -1) to=${NEW[$w]} p=${PKG[$w]}
    [ -f "$from" ] || { echo "  跳过  $w：没有上一个发布版"; continue; }
    put $w "$from"; old=$(code "$p")
    [ "${CODE[$w]}" -gt "$old" ] || { echo "  跳过  $w：上一个发布版已经是 $old"; continue; }
    adb shell am start -W -n "$p/${UI[$w]}" > /dev/null; sleep 6; adb shell am force-stop "$p"
    if [[ $to == *-testkey.apk ]]; then
      if [ "$(way "$from" "$to")" = self ]; then slip "$w-new" $w "$to" "${CODE[$w]}"; else echo "  跳过  $w：要覆盖安装，可这个包是临时密钥签的"; fi
      continue
    fi
    renew "$w-new" $w "$to" "${CODE[$w]}" "${NAME[$w]}" "$(way "$from" "$to")"
    mail; say $? "$w-new：更新上来的，也有作者写给大家的话"
    # 自己下载安装包、直接盖上去装的人也不少：声音和设置要还在
    put $w "$from"; adb shell am start -W -n "$p/${UI[$w]}" > /dev/null; sleep 6; adb shell am force-stop "$p"
    adb shell "echo keep > /data/data/$p/files/keep.txt"
    adb install -r -g "$to" | grep -q Success; say $? "$w-over：直接盖在 $old 上装好了"
    [ "$(code "$p")" = "${CODE[$w]}" ] && [ "$(adb shell cat /data/data/$p/files/keep.txt | tr -d '\r')" = keep ]; say $? "$w-over：版本是新的，原来的数据还在"
    open "$w-over" $w
  done
fi

if [ -n "$LADDER" ]; then
  echo "== 装着这一版的代码，以后的新版换不换得了"
  AS=car-megaphone
  root
  for w in $WHO; do
    p=${PKG[$w]}
    # 真的去 GitHub 查、下载、核对一遍。这里装的是临时密钥签的，所以走到最后一步该说签名不对，不装
    put $w "$LADDER/old-$w.apk"; net enable; sleep 5; adb logcat -c
    adb shell wm size "${SIZE[$w]}"; adb shell wm density "${DPI[$w]}"
    adb shell am start -W -n "$p/${UI[$w]}" > /dev/null
    if press '更新' 20; then
      for ((i = 0; i < 60; i++)); do sleep 3; adb logcat -d -s Update | grep -qE '下好了|没成' && break; done
      adb logcat -d -s Update | grep -q '下好了'; say $? "$w-net：从 GitHub 下好了一个新版"
      sleep 2; adb logcat -d -s Update | grep -q '签名不一致'; say $? "$w-net：签名不对的不装"
      adb logcat -d -s Update | sed 's/^/    /' | tail -8
    else echo "  跳过  $w-net：没问要不要更新，多半是连不上 GitHub"; adb logcat -d -s Update | tail -3; fi
    put $w "$LADDER/old-$w.apk"      # 重新装一遍。只清数据的话权限也没了，系统问权限的框会挡在更新的弹窗前面
    how=$(way "$LADDER/old-$w.apk" "$LADDER/new-$w.apk")
    renew "$w-next" $w "$LADDER/new-$w.apk" "${CODE[$w]}" "${NAME[$w]}" "$how"
    [ "$how" = self ] || continue        # 安卓 8 上，上面那一遍走的就是系统安装器
    put $w "$LADDER/old-$w.apk"
    renew "$w-moved" $w "$LADDER/moved-$w.apk" "${CODE[$w]}" "${NAME[$w]}" sys
  done
fi
# 仪表盘只有车机端有，安卓 9 以上才打得开
if [[ " $WHO " == *" car "* ]] && [ "$api" -ge 28 ]; then
  if command -v node > /dev/null; then node --experimental-websocket --no-warnings "$(dirname "$0")/smoke-cockpit.js" "$CAR" "$OUT" "$LADDER" || bad=1
  else echo "  跳过  仪表盘：没有 node"; fi
fi
adb shell wm size reset; adb shell wm density reset
exit $bad
