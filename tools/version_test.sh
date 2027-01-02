#!/usr/bin/env bash
# version.sh 的自检：临时建一个小仓库，照着平时发版的顺序走一遍。用法: bash tools/version_test.sh
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT; bad=0
export ROOT="$T" GIT_CONFIG_GLOBAL=/dev/null GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
check() { if [ "$1" = "$2" ]; then echo "  通过  $3"; else echo "  失败  $3：是「$1」，该是「$2」"; bad=1; fi; }
v() { bash "$HERE/version.sh" "$@" 2>&1; }
now() { v | cut -d= -f2 | xargs; }          # 版本号 代号 上一次 发不发（没有上一次就少一项）
put() { git add -A && git commit -qm "$1"; }
base() { sed -i -E "s/versionName=\"[^\"]+\"/versionName=\"$1\"/" car/AndroidManifest.xml phone/AndroidManifest.xml; }

echo "== 版本号"
cd "$T" && git init -q . && git config core.autocrlf false
mkdir -p {car,phone}/{src,res,assets} shared/src/com/car/talk/link tools docs
for w in car phone; do printf '<manifest package="x"\n    android:versionCode="10900"\n    android:versionName="1.9.0">\n' > $w/AndroidManifest.xml; echo a > $w/src/A.java; done
printf '    public static final String NAME = "1.9.0";\n    public static final int CODE = 10900;\n' > shared/src/com/car/talk/link/AppVersion.java
printf '# 更新记录\n\n## 1.9.0\n\n- 甲\n- 乙\n\n## 1.8.1\n\n- 旧的\n' > CHANGELOG.md
put 头一次; for t in 1.8.0 1.8.0.1 1.8.1; do git tag v$t; done
check "$(now)" "1.9.0 10900 yes" "没发布过的：就发它"
check "$(v notes 1.9.0)" "$(printf -- '- 甲\n- 乙')" "说明就是 CHANGELOG 里那一节"
git tag v1.9.0
check "$(now)" "1.9.0 10900 1.9.0 no" "刚发布完：不再发"
echo x > README.md; echo x > docs/a.md; mkdir -p car/test; echo x > car/test/T.java; put 只改说明和测试
check "$(now)" "1.9.0 10900 1.9.0 no" "只改了说明和测试：不发"
mkdir -p car/assets; echo x > car/assets/radio.json; put 换了电台地址
check "$(now)" "1.9.0 10900 1.9.0 no" "只改了电台的单子：不发，车机自己会来取"
echo b > car/src/A.java; put 修好了锁车不响
check "$(now)" "1.9.0.1 10901 1.9.0 yes" "软件改过了：pre 号自己加一"
check "$(v notes 1.9.0.1 1.9.0)" "$(printf -- '- 修好了锁车不响\n\n1.9.0 的改动：\n- 甲\n- 乙')" "CHANGELOG 没添新的：用提交的标题"
sed -i 's/^- 乙$/- 乙\n- 丙/' CHANGELOG.md; put 补一条说明
check "$(v notes 1.9.0.1 1.9.0)" "$(printf -- '- 丙\n\n1.9.0 的改动：\n- 甲\n- 乙')" "CHANGELOG 添了新的：新的放前面"
check "$(v show 1.9.0.1) / $(v show 1.9.0)" "1.9.0 pre1 / 1.9.0" "给人看的写法"
check "$(v page 1.9.0.1 1.9.0)" "$(printf -- '- 丙\n\n1.9.0 的改动：\n\n- 甲\n- 乙')" "发布页上：条目挨着，不成条的各隔一行"
git tag v1.9.0.1; echo c > shared/src/B.java; put 再改
check "$(now)" "1.9.0.2 10902 1.9.0.1 yes" "接着上一次加"
check "$(v notes 1.9.0.2 1.9.0.1)" "$(printf -- '- 再改\n\n1.9.0 pre1 的改动：\n- 丙\n\n1.9.0 的改动：\n- 甲\n- 乙')" "隔了几版才更新的，前几次改了什么也看得到"
git rm -q shared/src/B.java; put 改回去
check "$(now)" "1.9.0.1 10901 1.9.0.1 no" "改了又改回去，和发布的一样：不发"
for i in 2 3 4 5 6 7 8 9; do git tag v1.9.0.$i; done; echo d > phone/src/A.java; put 又改
check "$(now)" "1.9.0.10 10910 1.9.0.9 yes" "pre 号没有上限，1.9.0.10 排在 1.9.0.9 后面"
git tag v1.9.0.10; base 1.9.1; put 新版本
check "$(now)" "1.9.1 10911 yes" "代号被前面占了：比上一个大 1"
git tag v1.9.1; base 1.10.0; put 又一版
check "$(now)" "1.10.0 11000 yes" "后面的回到照着版本号写"
base 1.9.12; put 修订号过了十
check "$(now | cut -d' ' -f1-2)" "1.9.12 10912" "修订号超过 9：比上一个大 1"
git tag v1.9.12; base 1.10.0; put 又一个小版本
check "$(now)" "1.10.0 11000 yes" "修订号过了十以后，下一个小版本还是照着版本号写"
check "$(v codes | tail -3 | xargs)" "1.9.0.10 10910 1.9.1 10911 1.9.12 10912" "能列出每一版的代号"
v stamp 1.10.0.3 11003
check "$(cat car/AndroidManifest.xml phone/AndroidManifest.xml shared/src/com/car/talk/link/AppVersion.java | grep -oE '1\.10\.0\.3|\b11003\b' | sort | uniq -c | xargs)" "3 1.10.0.3 3 11003" "打包前三个地方都写上"
base 1.10.0.3; put 写错了
case $(v; echo " 退出 $?") in *只写三个数*"退出 1") check 1 1 "源码里写了 pre 号：拦下来";; *) check 0 1 "源码里写了 pre 号：拦下来";; esac

echo "== 发布页"
base 1.10.2; printf '# 更新记录\n\n## 1.10.2\n\n【网盘/~ab12~:/https://a.example/s/0c】\n\n1. 谢谢@甲、@乙\n\n2. 看https://b.example/c/d_e。再说\n\n说完了\n\n- 一\n- 二\n' > CHANGELOG.md; put 一封信
check "$(v notes 1.10.2)" "$(printf '【网盘/~ab12~:/https://a.example/s/0c】\n1. 谢谢@甲、@乙\n2. 看https://b.example/c/d_e。再说\n说完了\n- 一\n- 二')" "弹窗里：原样，不留空行"
z=$(printf '\xe2\x80\x8b')
check "$(v page 1.10.2)" "$(printf '【网盘/\\~ab12\\~:/<https://a.example/s/0c>】\n\n1. 谢谢@%s甲、@%s乙\n\n2. 看<https://b.example/c/d_e>。再说\n\n说完了\n\n- 一\n- 二' $z $z)" "发布页上：不惊动同名的人，~ 不变删除线，网址不连着汉字"
v page 1.9.9 > /dev/null && check 0 1 "没写的那一版：发布页也拦下来" || check 1 1 "没写的那一版：发布页也拦下来"

echo "== 内测版"
beta() { v beta | cut -d= -f2 | xargs; }
base 1.10.1; put 还不是大版本
case $(v beta; echo " 退出 $?") in *大版本*"退出 1") check 1 1 "不是大版本的没有内测版";; *) check 0 1 "不是大版本的没有内测版";; esac
base 2.0.0; mkdir -p cockpit/web cockpit/test; printf '# 更新记录\n\n## 2.0.0\n\n- 仪表盘\n\n## 1.10.0\n\n- 旧的\n' > CHANGELOG.md; echo a > cockpit/web/a.js; put 仪表盘
check "$(beta)" "1.99.1 19901 yes" "第一次内测"
said=此为内测版本，后续会在鸣野正式包推送正式的更新。
check "$(v notes 1.99.1)" "$(printf -- '%s\n- 仪表盘' $said)" "说明先写明是内测版，再是要发的那个大版本的一节"
check "$(v page 1.99.1)" "$(printf -- '%s\n\n- 仪表盘' $said)" "发布页上也先写这一句，单独一行"
check "$(v notes 2.0.0)" "- 仪表盘" "正式版的说明里没有这一句"
check "$(v show 1.99.1) / $(v show 1.99.12)" "2.0.0 内测 1 / 2.0.0 内测 12" "给人看的写法"
git tag beta-1.99.1; git tag -f beta-latest > /dev/null
check "$(beta)" "1.99.1 19901 1.99.1 no" "软件没动：不发"
echo x > cockpit/test/T.java; put 只改座舱的测试
check "$(beta)" "1.99.1 19901 1.99.1 no" "只改了座舱的测试：不发"
echo b > cockpit/web/a.js; put 仪表更顺
check "$(beta)" "1.99.2 19902 1.99.1 yes" "座舱的网页改了：接着上一次加一"
check "$(v notes 1.99.2 1.99.1)" "$(printf -- '%s\n- 仪表更顺\n\n2.0.0 内测 1 的改动：\n- 仪表盘' $said)" "说明先写这次改的，再写上一次的。写明是内测版的那一句只有开头有"
sed -i 's/^- 仪表盘$/7. 谢谢大家\n\n- 仪表盘\n- 胎压/' CHANGELOG.md; put 信里改了一段
check "$(v notes 1.99.2 1.99.1 | head -3)" "$(printf -- '%s\n- 胎压\n\n' $said)" "信里改了一个字的那一段，不当成新添的"
check "$(now)" "2.0.0 20000 yes" "内测的标签不算正式发布过"
for i in 2 3 4 5 6 7 8 9 10 11; do git tag beta-1.99.$i; done; echo c > cockpit/web/a.js; put 又改
check "$(beta)" "1.99.12 19912 1.99.11 yes" "第十次以后也接得上"
check "$(git checkout -q -b main2 && v | sed -n 2p)" "code=20000" "正式版的代号比每一次内测都大"
git tag beta-1.99.99; echo d > cockpit/web/a.js; put 太多次
case $(v beta; echo " 退出 $?") in *用完了*"退出 1") check 1 1 "一百次以后拦下来";; *) check 0 1 "一百次以后拦下来";; esac
base 3.0.0; printf '# 更新记录\n\n## 3.0.0\n\n1. 谢谢甲\n2. 安全第一\n- 一\n' > CHANGELOG.md; put 又一个大版本; git tag beta-2.99.1
sed -i 's/^1\. 谢谢甲$/1. 谢谢甲某某/; s/^- 一$/- 一\n- 二/' CHANGELOG.md; echo e > cockpit/web/a.js; put 改了名字
check "$(v notes 2.99.2 2.99.1)" "$(printf -- '%s\n- 二\n\n3.0.0 内测 1 的改动：\n1. 谢谢甲某某\n2. 安全第一\n- 一' $said)" "信里改过的名字，上一次的说明里也用新的"

echo "== 这个仓库"
cd "$HERE/.."; unset ROOT
if [ -n "$(git tag -l v1.8.1)" ]; then
  for t in $(git tag -l 'v*'); do
    c=$(git show "$t:car/AndroidManifest.xml" | grep -oE 'versionCode="[0-9]+' | cut -d'"' -f2) n=$(git show "$t:car/AndroidManifest.xml" | grep -oE 'versionName="[^"]+' | cut -d'"' -f2)
    [ "v$n" != "$t" ] || echo "$n $c"          # pre 号是打包时才写上的，那些标签里看不出来
  done | sort -V > "$T/was"
  check "$(grep -Fxf "$T/was" <(v codes))" "$(cat "$T/was")" "发布过的代号都对得上"
fi
out=$(v); echo "$out" | sed 's/^/    /'
check "$(grep -cE '^(name=[0-9.]+|code=[0-9]+|last=[0-9.]*|publish=(yes|no))$' <<< "$out")" 4 "算得出来"
for p in $(sed -n '/^APP=(/,/)$/p' tools/version.sh | tr -d "()'" | sed 's/^APP=//; s/:exclude[^ ]*//' | tr ' ' '\n' | grep .); do [ -e "$p" ] || check "$p 不在" "" "算改动时看的每个地方都在"; done
[ $bad = 0 ] && echo 全部通过 || echo 有没过的
exit $bad
