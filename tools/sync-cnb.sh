#!/usr/bin/env bash
# 把发布好的安装包和清单（update.json，内测版是 beta.json）自动同步到国内 CNB 加速镜像（cnb.cool）。
# 需在仓库 Secrets 中配置 CNB_TOKEN（访问令牌勾选 repo-code:rw 与 repo-release:rw）。
# 用法: NAME=1.10.7 LAST= tools/sync-cnb.sh <放安装包的目录>
# 内测版（1.99.N）只动 beta 分支和 beta-latest 那一个发布，不标成最新。软件先问这里，标错了所有人都会收到
set -Eeuo pipefail
trap 'echo "::error::sync-cnb.sh 第 $LINENO 行出错：$BASH_COMMAND"' ERR
: "${NAME:?}"

[ -n "${CNB_TOKEN:-}" ] || { echo "::notice::未配置 CNB_TOKEN，跳过同步 CNB 加速镜像"; exit 0; }

DIR=$1
V=$NAME
REPO=${CNB_REPO:-shimmerjordan/car-megaphone}
# 换地址只是自检用的，见 tools/publish_test.sh
export CNB_HOST=${CNB_HOST:-https://cnb.cool} CNB_API=${CNB_API:-https://api.cnb.cool}
API="$CNB_API/$REPO"
BETA='' T=v$V BRANCH=main J=update.json
! bash tools/version.sh is-beta "$V" || BETA=1 T=beta-latest BRANCH=beta J=beta.json
[ "${GITHUB_REF:-}" = "refs/heads/$BRANCH" ] || { echo "::error::$V 不能从 ${GITHUB_REF:-这里} 同步：正式版只从 main，内测版只从 beta"; exit 1; }
CAR="car-megaphone-car-$V.apk"
PHONE="car-megaphone-phone-$V.apk"

[ -f "$DIR/$CAR" ] && [ -f "$DIR/$PHONE" ] || { echo "::notice::这次没有要发的安装包，不同步 CNB 镜像"; exit 0; }

# 重跑以前的某一次时，镜像上可能已经是更新的一版，别换回旧的。没问到就照常往下做
WAS=$(curl -fsSL -m 30 "$CNB_HOST/$REPO/-/releases/$([ -n "$BETA" ] && echo "download/$T" || echo latest/download)/$J" 2> /dev/null | grep -oE '"ver": *"[0-9.]+"' | tr -dc '0-9.' || true)
[ "$(printf '%s\n' "$WAS" "$V" | sort -V | tail -1)" = "$V" ] || { echo "::notice::镜像上已经是 $WAS，比 $V 新，不换回去"; exit 0; }

OLD=''
[ -n "$BETA" ] || [ "$(date -u +%Y%m%d)" -ge 20270112 ] || OLD=CarTalk
N=$(bash tools/version.sh notes "$V" "${LAST:-}")
P=$(bash tools/version.sh page "$V" "${LAST:-}")
SHOW=$(bash tools/version.sh show "$V")

FILES=("$DIR/$CAR" "$DIR/$PHONE")
for w in car phone; do
  if [ -n "$OLD" ]; then
    [ -f "$DIR/$OLD-$w-$V.apk" ] || cp "$DIR/car-megaphone-$w-$V.apk" "$DIR/$OLD-$w-$V.apk"
    FILES+=("$DIR/$OLD-$w-$V.apk")
  fi
done
if [ ! -f "$DIR/$J" ]; then
  python3 -I - "$V" "$N" "$DIR/${OLD:-car-megaphone}-car-$V.apk" "$DIR/${OLD:-car-megaphone}-phone-$V.apk" > "$DIR/$J" <<'PY'
import sys, json, os, hashlib
one = lambda p: {'name': os.path.basename(p), 'size': os.path.getsize(p), 'sha': hashlib.sha256(open(p, 'rb').read()).hexdigest()}
ver, notes, car, phone = sys.argv[1:]
print(json.dumps({'ver': ver, 'notes': notes, 'car': one(car), 'phone': one(phone)}, ensure_ascii=False, indent=1))
PY
fi
FILES+=("$DIR/$J")

# 1. 同步分支和本次发布标签到 CNB（用 http.extraHeader，不把 Token 放进 URL）
AUTH_B64=$(printf 'cnb:%s' "$CNB_TOKEN" | base64 | tr -d '\r\n')
git tag -f "$T" HEAD
git -c "http.https://cnb.cool/.extraHeader=Authorization: Basic $AUTH_B64" push --force "https://cnb.cool/$REPO.git" "HEAD:refs/heads/$BRANCH" "refs/tags/$T:refs/tags/$T" || {
  echo "::error::推送代码/标签到 CNB 失败，请检查 CNB_TOKEN 是否勾选了 repo-code:rw 权限"
  exit 1
}

# 2. 创建或更新 CNB Release，并上传全部附件（APK + 清单）
python3 -I - "$API" "$REPO" "$T" "$BRANCH" "$V" "$BETA" "鸣野 $SHOW" "$P" "${FILES[@]}" <<'PY'
import json, os, re, subprocess, sys, time, urllib.error, urllib.request

api, repo, tag, branch, ver, beta, title, body, *files = sys.argv[1:]
token, host = os.environ['CNB_TOKEN'], os.environ['CNB_HOST']
hdrs = {
    'Authorization': f'Bearer {token}',
    'Accept': 'application/vnd.cnb.api+json',
    'User-Agent': 'CarTalk-CI',
}

def call(method, url, payload=None, allow_404=False):
    data = None
    h = dict(hdrs)
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode('utf-8')
        h['Content-Type'] = 'application/json'
    req = urllib.request.Request(url, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            raw = r.read().decode('utf-8', 'replace').strip()
            return r.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        err = e.read().decode('utf-8', 'replace')
        if allow_404 and e.code == 404:
            return 404, {}
        print(f'::error::CNB API {method} {url} 返回 {e.code}（请检查 CNB_TOKEN 的 repo-release:rw 权限）: {err[:400]}', file=sys.stderr)
        sys.exit(1)

def seen(where):
    """匿名看一眼清单：它的地址，和里面的版本号。'' = 那里没有这个文件，None = 没问到"""
    url, got = f'{host}/{repo}/-/releases/{where}', None
    for i in range(4):
        if i: time.sleep(float(os.environ.get('NAP', 5)))
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'CarTalk'}), timeout=30) as r:
                return url, json.loads(r.read().decode('utf-8')).get('ver')
        except urllib.error.HTTPError as e: got = '' if e.code == 404 else None
        except (OSError, ValueError) as e: got = None; print(f'  {url} 没问到：{e}')
    return url, got

def top():
    """镜像把哪个标签当成最新的。'' = 一个都没有，None = 没问到"""
    try:
        with urllib.request.urlopen(urllib.request.Request(f'{api}/-/releases/latest', headers=hdrs), timeout=30) as r:
            return json.loads(r.read().decode('utf-8')).get('tag_name')
    except urllib.error.HTTPError as e: return '' if e.code == 404 else None
    except (OSError, ValueError): return None

def down():
    """内测版成了「最新」的话，所有人都会来问它：撤下来。撤了以后一个最新的都没有，就把原来的正式版标回去"""
    call('DELETE', f'{api}/-/releases/{rid}')
    if was and was != tag and top() == '':
        _, old = call('GET', f'{api}/-/releases/tags/{was}')
        call('PATCH', f'{api}/-/releases/{old["id"]}', {'make_latest': 'true'})
    sys.exit(f'::error::内测版 {ver} 在 CNB 上被当成了最新的正式版，已经撤下来了。现在最新的是 {top() or "？去发布页看一眼"}')

was = top() if beta else None
status, rel = call('GET', f'{api}/-/releases/tags/{tag}', allow_404=True)
form = {
    'name': title,
    'body': body,
    'draft': False,
    'prerelease': bool(beta),
    'make_latest': 'false' if beta else 'true',
}
if status == 404:
    form['tag_name'] = tag
    form['target_commitish'] = branch
    _, rel = call('POST', f'{api}/-/releases', form)
    print(f'已创建 CNB Release: {tag} (id={rel["id"]})')
else:
    call('PATCH', f'{api}/-/releases/{rel["id"]}', form)
    print(f'已更新 CNB Release: {tag} (id={rel["id"]})')

rid = rel['id']
# 刚建好就看一眼，别等几分钟的上传
if beta and top() == tag: down()
for path in files:
    name = os.path.basename(path)
    size = os.path.getsize(path)
    _, up = call('POST', f'{api}/-/releases/{rid}/asset-upload-url', {
        'asset_name': name,
        'size': size,
        'overwrite': True,
        'ttl': 0,
    })
    upload_url = up['upload_url']
    verify_url = up['verify_url']
    if verify_url.startswith('/'):
        verify_url = os.environ['CNB_API'] + verify_url
    if 'ttl=' not in verify_url:
        verify_url += ('&' if '?' in verify_url else '?') + 'ttl=0'
    print(f'上传 {name} ({size} bytes) ...')
    cmd = ['curl', '-fsS', '--retry', '3', '--retry-delay', '3', '-X', 'PUT', '-T', path]
    if 'content-type' in upload_url.lower():
        cmd += ['-H', 'Content-Type: application/octet-stream']
    cmd.append(upload_url)
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        print(f'::error::上传 {name} 到 CNB 存储失败 (rc={r.returncode}): {r.stderr[:400]}', file=sys.stderr)
        sys.exit(1)
    call('POST', verify_url)
    print(f'  完成 {name}')

# 3. 匿名抽检一次国内直链是否立即可用
if beta:
    # 照软件的问法再看一遍。最新的那里没有 update.json，可能是正式版正好也在上传；有 beta.json 才说明最新的成了内测版
    url, got = seen('latest/download/update.json')
    if got == ver or got == '' and seen('latest/download/beta.json')[1]: down()
    print(f'最新的正式版还是 {got}' if got else f'::warning::没问到最新的正式版是哪一个，打开 {url} 看一眼')
    # 只留最近三次的安装包。删不掉不碍事
    _, rel = call('GET', f'{api}/-/releases/tags/{tag}')
    for a in rel.get('assets') or []:
        m = re.search(r'\.(\d+)\.apk$', a.get('name', ''))
        if not m or int(m.group(1)) > int(ver.split('.')[-1]) - 3: continue
        try: urllib.request.urlopen(urllib.request.Request(f'{api}/-/releases/{rid}/assets/{a["id"]}', headers=hdrs, method='DELETE'), timeout=60).close()
        except OSError as e: print(f'::warning::{a["name"]} 没删掉：{e}')
url, got = seen(f'download/{tag}/beta.json' if beta else 'latest/download/update.json')
assert got == ver, f'CNB 上的清单版本不对: {got} vs {ver}'
print(f'CNB 匿名直链核对通过: {url} (ver={got})')
PY
