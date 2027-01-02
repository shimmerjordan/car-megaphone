#!/usr/bin/env bash
# 只在 build.yml 里跑：把刚刚测过的两个安装包核对一遍，没问题才发布。包名、版本、签名对不上的一律不发。
# 用法: NAME=1.9.0.1 CODE=10901 LAST=1.9.0 tools/publish.sh <放安装包的目录>      前三样是 tools/version.sh 算出来的
# 内测版（1.99.N）不另建发布：全放进标签叫 beta-latest 的那一个，标成预发布。普通用户的软件只问「最新的正式版」，看不到它。
# 它的清单叫 beta.json，不叫 update.json：哪怕哪天被当成了最新的，普通用户的软件也读不出来
set -Eeuo pipefail
trap 'echo "::error::publish.sh 第 $LINENO 行出错：$BASH_COMMAND"' ERR
: "${NAME:?}" "${CODE:?}" "${GITHUB_SHA:?}" "${GITHUB_REPOSITORY:?}" "${GH_TOKEN:?}" "${TOOLS:=$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)}"
# 正式密钥的证书指纹。换了密钥，已经装着的就更新不了
CERT=c7299b89880322ae53c68fc40d9692e3127b1b92a6a17a4265be8a5cd1ce9201
die() { echo "::error::没有发布：$1"; exit 1; }
skip() { echo "::notice::$1"; exit 0; }
LATER="GitHub 没有回答。等一会儿，点这一页右上角的 Re-run failed jobs"
# 问 GitHub 一句。没有那样东西（404）就是空的；回 500 之类的歇一下再问，一直问不到才算出错。
# gh 出错时会把错误内容也打印出来，不能当成答案
ask() {   # 地址 取哪一项
  local a i
  for i in 1 2 3 4 5; do
    if a=$(gh api "repos/$GITHUB_REPOSITORY/$1" --jq "$2" 2> /dev/null); then echo "$a"; return; fi
    [[ $a != *'"Not Found"'* ]] || return 0
    [ $i = 5 ] || sleep "${NAP:-5}"
  done
  return 1
}
# 这次的提交是不是分支上最新的
newest() { local h; h=$(ask "git/ref/heads/${GITHUB_REF##*/}" .object.sha) || die "$LATER"; [ "$h" = "$GITHUB_SHA" ]; }
# 这次不发，已经发出去的不动。安装包挪开，同步镜像的那一步看到没有就不传
pass() { mkdir -p "$DIR/late"; mv "$DIR"/*.apk "$DIR/late/"; skip "$V 这次不发：$1"; }
NEXT="beta 上又有了新的提交，由那一次来发。那一次没跑的话，在 Actions 页上选 beta 手动运行"
# 把标签放到这次的提交上，没有就新建。提交里的 .github/workflows 和某个分支上的一样，GitHub 才让自带的令牌给它打标签：
# 刚推上来的都一样，后来又推了新的就不一定
tag() {   # 标签
  local at i
  for i in 1 2 3; do
    at=$(ask "git/ref/tags/$1" .object.sha) || die "$LATER"
    [ "$at" != "$GITHUB_SHA" ] || return 0
    if [ -n "$at" ]; then gh api -X PATCH "repos/$GITHUB_REPOSITORY/git/refs/tags/$1" -f sha="$GITHUB_SHA" -F force=true > /dev/null && return
    else gh api "repos/$GITHUB_REPOSITORY/git/refs" -f ref="refs/tags/$1" -f sha="$GITHUB_SHA" > /dev/null && return; fi
    [ $i = 3 ] || sleep "${NAP:-5}"
  done
  newest || pass "$NEXT"
  die "标签 $1 没打上，原因见上一行。先点 Re-run failed jobs。一直是 403 或 404 的话，要换一个有 workflows 权限的令牌"
}

DIR=$1 V=$NAME
CAR=car-megaphone-car-$V.apk PHONE=car-megaphone-phone-$V.apk
# MARK 这一版的标签，T 安装包挂在哪个标签的发布下，J 给软件查新版看的清单
BETA='' MARK=v$V T=v$V J=update.json
! bash tools/version.sh is-beta "$V" || BETA=1 MARK=beta-$V T=beta-latest J=beta.json
[ "${GITHUB_REF:-}" = "refs/heads/$([ -n "$BETA" ] && echo beta || echo main)" ] || die "$V 不能从 ${GITHUB_REF:-这里} 发：正式版只从 main，内测版只从 beta"
# 1.8.0 pre1 和更早的软件只认 CarTalk- 开头的名字，内容和上面两个一样。带到 2027-01-12，留两周给它们更新，之后只发上面两个
OLD=''; [ -n "$BETA" ] || [ "$(date -u +%Y%m%d)" -ge 20270112 ] || OLD=CarTalk
AT=$(ask "git/ref/tags/$MARK" .object.sha) || die "$LATER"
# 内测版只发 beta 上最新的那个提交，跑着的时候又推了新的，就让给那一次
[ -z "$BETA" ] || [ "$AT" = "$GITHUB_SHA" ] || newest || pass "$NEXT"
# 正式版照发，免得后来那次没跑成就漏了。只有一种不发：对以前的某一次点了 Re-run all jobs。已经发布的那一版里就有这个提交，
# 版本号却会接着往后编，大家会被换回旧代码。把 main 强推回旧提交的不算，它是 main 上最新的
[ -n "$BETA" ] || [ -z "${LAST:-}" ] || ! git merge-base --is-ancestor "$GITHUB_SHA" "v$LAST" 2> /dev/null || newest ||
  pass "这个提交比已经发布的 $LAST 还旧"
# 重跑的是旧的那一次：同一个版本号，后来的推送已经发了。报错停下，免得接着拿旧包去换国内镜像上的
[ -z "$AT" ] || [ "$AT" = "$GITHUB_SHA" ] || die "$V 已经由另一次提交（${AT:0:7}）发布了"
# 内测版的标签最后才打，有它就是发完了。正式版看发布在不在：GitHub 建发布时回 500，会只留下标签
[ -n "$BETA" ] || AT=$(ask "releases/tags/$MARK" .id) || die "$LATER"
[ -z "$AT" ] || skip "$V 已经发布过了"
[ -f "$DIR/$CAR" ] && [ -f "$DIR/$PHONE" ] ||
  skip "$V 还没有发布：仓库的 Secrets 里没有签名密钥。加上 SIGN_KEYSTORE_BASE64 和 SIGN_PASSWORD，再点这一页右上角的 Re-run all jobs"
# 软件只会往新的换，版本号倒着走，谁也收不到
L=$(ask releases/latest .tag_name) || die "$LATER"
[ "$(printf '%s\n' "${L#v}" "$V" | sort -V | tail -1)" = "$V" ] || die "$V 比已经发布的 ${L#v} 还旧"

check() {   # 安装包 包名
  local certs info
  certs=$("$TOOLS/apksigner" verify --print-certs "$1" | grep -oE 'certificate SHA-256 digest: [0-9a-f]+' | sort -u)
  info=$("$TOOLS/aapt2" dump badging "$1")
  [ "$certs" = "certificate SHA-256 digest: $CERT" ] || die "$1 不是用正式密钥签的。看看 Secrets 里放的是不是 tank400-sign.jks"
  [[ $info == "package: name='$2' versionCode='$CODE' versionName='$V' "* ]] || die "$1 的包名或版本不对"
  # 少了它，用户那边就不能直接上报
  [ ! -f shared/tell.txt ] || unzip -l "$1" assets/tell > /dev/null || die "$1 里没有上报的地址，看看 shared/tell.txt"
}
check "$DIR/$CAR" com.car.talk
check "$DIR/$PHONE" com.car.talk.phone

N=$(bash tools/version.sh notes "$V" "${LAST:-}")      # 写进清单，软件里照着显示
P=$(bash tools/version.sh page "$V" "${LAST:-}")       # 发布页上看的
SHOW=$(bash tools/version.sh show "$V")
FILES=("$DIR/$CAR" "$DIR/$PHONE")
for w in car phone; do [ -z "$OLD" ] || { cp "$DIR/car-megaphone-$w-$V.apk" "$DIR/$OLD-$w-$V.apk"; FILES+=("$DIR/$OLD-$w-$V.apk"); }; done
# GitHub 的接口连不上时，App 会改取这个文件，里面有大小和哈希。带着旧名字的时候写旧名字，新版两种都认
python3 -I - "$V" "$N" "$DIR/${OLD:-car-megaphone}-car-$V.apk" "$DIR/${OLD:-car-megaphone}-phone-$V.apk" > "$DIR/$J" <<'PY'
import sys, json, os, hashlib
one = lambda p: {'name': os.path.basename(p), 'size': os.path.getsize(p), 'sha': hashlib.sha256(open(p, 'rb').read()).hexdigest()}
ver, notes, car, phone = sys.argv[1:]
print(json.dumps({'ver': ver, 'notes': notes, 'car': one(car), 'phone': one(phone)}, ensure_ascii=False, indent=1))
PY
cat "$DIR/$J"
if [ -z "$BETA" ]; then
  # pre 版也标成最新：软件问的就是「最新的那个发布」，标成预发布的它看不到，谁也收不到更新
  gh release create "v$V" "${FILES[@]}" "$DIR/$J" --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" --latest --title "鸣野 $SHOW" --notes "$P"
else
  ON=(--repo "$GITHUB_REPOSITORY") HIDE=(--prerelease --latest=false --title "鸣野 $SHOW" --notes "$P")
  # 先打标签。GitHub 不让的话就停在这里，车友看到的还是上一版
  tag "$T"
  # 上一次建到一半断了，会留下一个草稿，别人看不见它，往里放也没用。删掉重新建
  D=$(gh release view "$T" "${ON[@]}" --json isDraft --jq .isDraft 2> /dev/null || true)
  [ "$D" != true ] || gh release delete "$T" "${ON[@]}" --yes
  if [ "$D" = false ]; then
    # 先放新的安装包，再换清单，最后才改说明：断在哪一步，装着内测版的看到的都是完整的一版
    gh release upload "$T" "${FILES[@]}" "${ON[@]}" --clobber
    gh release upload "$T" "$DIR/$J" "${ON[@]}" --clobber
    gh release edit "$T" "${ON[@]}" "${HIDE[@]}"
  # 标签已经有了，不用写 --target。写了，GitHub 又要查一遍那个提交
  else gh release create "$T" "${FILES[@]}" "$DIR/$J" "${ON[@]}" "${HIDE[@]}"; fi
  # 内测版成了「最新」的话，所有人都会收到，马上撤下来。没问到的不算
  now=$(ask releases/latest .tag_name) || now=''
  [ "$now" != "$T" ] || { gh release delete "$T" "${ON[@]}" --yes; die "内测版被当成了最新的正式版，已经撤下来了"; }
  [ -n "$now" ] && echo "最新的正式版还是 $now" || echo "::warning::没问到最新的正式版是哪一个，去发布页看一眼"
  tag "$MARK"
fi

# 发布页上不显示文件名，显示这几句话，一看就知道该下哪个。没标成也不碍事，已经发出去了
label() {
  local id
  id=$(gh api "repos/$GITHUB_REPOSITORY/releases/tags/$T" --jq ".assets[] | select(.name == \"$1\") | .id") &&
    gh api -X PATCH "repos/$GITHUB_REPOSITORY/releases/assets/$id" -f label="$2" > /dev/null || echo "::warning::$1 没标上说明"
}
label "$CAR" "${BETA:+内测版，}车机装这个：$CAR"
label "$PHONE" "${BETA:+内测版，}手机装这个：$PHONE"
label "$J" "不用下载：软件查新版用"
if [ -n "$BETA" ]; then
  # 只留最近三次的安装包
  for x in $(ask "releases/tags/$T" '.assets[] | select(.name | endswith(".apk")) | "\(.id):\(.name)"' || true); do
    n=${x%.apk}; n=${n##*.}
    [ "$n" -gt $((${V##*.} - 3)) ] || gh api -X DELETE "repos/$GITHUB_REPOSITORY/releases/assets/${x%%:*}" > /dev/null || echo "::warning::${x#*:} 没删掉"
  done
  exit 0
fi
[ -z "$OLD" ] || { label "$OLD-car-$V.apk" "不用下载：给 1.8.0 和更早的版本自动更新用（车机）"; label "$OLD-phone-$V.apk" "不用下载：给 1.8.0 和更早的版本自动更新用（手机）"; }

# 旧软件只看最新的那次发布，以前几次里旧名字的那份没人用了。同一次发布里有新名字的、内容一模一样才删
twins() { gh api --paginate "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq ".[] | select(.tag_name != \"v$V\") | .assets as \$all | \$all[] | . as \$old | select((.name | startswith(\"CarTalk-\")) and (.digest // \"\") != \"\" and any(\$all[]; .digest == \$old.digest and .size == \$old.size and (.name | startswith(\"car-megaphone-\")))) | .id"; }
for id in $(twins || true); do gh api -X DELETE "repos/$GITHUB_REPOSITORY/releases/assets/$id" > /dev/null || echo "::warning::旧名字的安装包 $id 没删掉"; done

# 下架的版本：安装包删掉，标签和更新说明留着
for v in 1.9.0 1.9.1 1.9.1.1; do
  for id in $(gh api "repos/$GITHUB_REPOSITORY/releases/tags/v$v" --jq '.assets[] | select(.name | endswith(".apk")) | .id' || true); do
    gh api -X DELETE "repos/$GITHUB_REPOSITORY/releases/assets/$id" > /dev/null || echo "::warning::$v 的安装包 $id 没删掉"
  done
done
