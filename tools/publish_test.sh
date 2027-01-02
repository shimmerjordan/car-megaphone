#!/usr/bin/env bash
# publish.sh 和 sync-cnb.sh 的自检，不连外网：gh、验签的工具、推代码都换成假的，CNB 换成本机的假网站，看它们各叫了什么。
# 最要紧的一条：内测版不能成为「最新」，不然所有人都会收到。用法: bash tools/publish_test.sh [gh|beta|cnb]
set -uo pipefail
export MSYS_NO_PATHCONV=1 PYTHONUTF8=1
cd "$(dirname "$0")/.."
T="$(mktemp -d)"; W="$(cygpath -m "$T" 2> /dev/null || echo "$T")"; bad=0 pid=''
trap 'kill $pid 2> /dev/null; rm -rf "$T"' EXIT
ok() { if eval "$1"; then echo "  通过  $2"; else echo "  失败  $2"; bad=1; fi; }
has() { grep -qF -- "$1" "$T/said"; }
py=python3; python3 -c '' 2> /dev/null || py=python
# 三份互不相干，一起跑省时间：gh 和 beta 查 publish.sh 怎么发正式版、内测版，cnb 查 sync-cnb.sh
if [ $# = 0 ]; then
  for x in gh beta cnb; do bash tools/publish_test.sh $x > "$T/$x" 2>&1 & pid="$pid $!"; done
  set -- $pid
  for x in gh beta cnb; do wait $1 || bad=1; shift; cat "$T/$x"; done
  [ $bad = 0 ] && echo 全部通过 || echo 有没过的
  exit $bad
fi

mkdir -p "$T/bin" "$T/tools"
# 英文的 Windows 默认不是 UTF-8，-I 又不看 PYTHONUTF8，写中文会报错。真发布是在 Linux 上，本来就是
cat > "$T/bin/python3" <<EOF
#!/usr/bin/env bash
exec $(command -v $py) -X utf8 "\$@"
EOF
# 假的 gh：记下每一句。出错时和真的一样，错误内容也打印到标准输出。
#   STATE=old 表示 beta-latest 已经有了，STATE=draft 表示上次断在半路，只留下一个草稿
#   TAG=abc 表示这一版的标签已经打在提交 abc 上，DONE=1 表示正式版的发布也建成了，NONE=1 表示一个正式版都没发过
#   LEAK=1 表示内测版一发出去就成了最新的，DEAF=2 表示发出去以后，头两次问不到最新的是哪个，DOWN=1 表示问什么都回 500
#   NOW=def456 表示 beta 上最新的已经是提交 def456，DENY=1 表示不让打标签，DENY=late 表示不让打，因为刚好又推了新的
#   SLIP=1 表示头一次打标签回 500，OLD=1 表示已经发布的那一版里就有这次的提交
cat > "$T/bin/gh" <<'EOF'
#!/usr/bin/env bash
echo "gh $*" | tr '\n' ' ' >> "$SAID"; echo >> "$SAID"
no() { echo "{\"message\":\"$1\"}"; exit 1; }
case "$1 $2" in
  "release view") case ${STATE:-} in old) echo false;; draft) echo true;; *) exit 1;; esac;;
  "release create"|"release edit") touch "$SAID.out";;
  api*)
    [ -z "${DOWN:-}" ] || no "Server Error"
    case "$*" in
      */git/ref/tags/beta-latest*) [ -n "${STATE:-}" ] && echo old123 || no "Not Found";;
      */git/ref/tags/*) [ -n "${TAG:-}" ] && echo "$TAG" || no "Not Found";;
      */git/ref/heads/*) [ -f "$SAID.late" ] && echo def456 || echo "${NOW:-abc123}";;
      */git/refs*)
        [ "${DENY:-}" != late ] || touch "$SAID.late"
        [ -z "${DENY:-}" ] || no "Resource not accessible by integration"
        [ -z "${SLIP:-}" ] || [ -f "$SAID.slip" ] || { touch "$SAID.slip"; no "Server Error"; };;
      */releases/tags/v*"--jq .id") [ -n "${DONE:-}" ] && echo 5 || no "Not Found";;
      */releases/latest*)
        if [ -n "${DEAF:-}" ] && [ -f "$SAID.out" ]; then echo x >> "$SAID.deaf"; [ "$(grep -c . "$SAID.deaf")" -gt "$DEAF" ] || no "Server Error"; fi
        [ -z "${NONE:-}" ] || no "Not Found"
        [ -n "${LEAK:-}" ] && [ -f "$SAID.out" ] && echo beta-latest || echo v1.10.10;;
      *endswith*) printf '11:car-megaphone-car-1.99.1.apk\n12:car-megaphone-car-1.99.4.apk\n';;
      *select*) echo 7;;
    esac;;
esac
EOF
cat > "$T/bin/git" <<'EOF'
#!/usr/bin/env bash
case " $* " in *" merge-base "*) [ -n "${OLD:-}" ]; exit;; *" push "*) echo "git ${*#*push}" >> "$SAID"; exit 0;; *" tag -f "*) echo "git $*" >> "$SAID"; exit 0;; esac
exec "$REAL_GIT" "$@"
EOF
cat > "$T/bin/unzip" <<'EOF'
#!/usr/bin/env bash
EOF
echo '#!/usr/bin/env bash
echo "Signer #1 certificate SHA-256 digest: c7299b89880322ae53c68fc40d9692e3127b1b92a6a17a4265be8a5cd1ce9201"' > "$T/tools/apksigner"
echo '#!/usr/bin/env bash
case $3 in *-phone-*) p=com.car.talk.phone;; *) p=com.car.talk;; esac
echo "package: name='"'\$p' versionCode='\$CODE' versionName='\$NAME'"' platformBuildVersionName="' > "$T/tools/aapt2"
chmod +x "$T"/bin/* "$T"/tools/*
export REAL_GIT="$(command -v git)" PATH="$T/bin:$PATH" SAID="$T/said" TOOLS="$T/tools" GITHUB_SHA=abc123 GITHUB_REPOSITORY=me/it GH_TOKEN=x

# 假的 CNB：发布和附件都在内存里，叫了什么写进 said。几个文件在不在，决定它怎么答：
#   leak 内测版也算最新的，leak.deaf 问不到最新的那份清单，leak.mute 接口不肯说哪个最新，leak.busy 正式版正好在上传，清单还没放上去
cat > "$T/cnb.py" <<'EOF'
import http.server, json, os, re, sys, urllib.parse
said, leak, portfile = sys.argv[1:]
rels, files, seq = {1: {'id': 1, 'tag_name': 'v1.10.10', 'assets': []}}, {(1, 'update.json'): b'{"ver": "1.10.10"}'}, [1]
latest = [1]
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def out(self, code, o=None, raw=None):
        b = raw if raw is not None else json.dumps(o or {}).encode()
        self.send_response(code); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def go(self):
        n = int(self.headers.get('Content-Length') or 0); body = self.rfile.read(n); p = urllib.parse.unquote(self.path)
        with open(said, 'a', encoding='utf-8') as f: f.write('cnb %s %s %s\n' % (self.command, p, body.decode('utf-8', 'replace') if self.command != 'PUT' else ''))
        m = re.search(r'/-/releases(.*)$', p); rest = m.group(1) if m else ''
        def put(rid, form):
            rels[rid].update(form)
            if form.get('make_latest') == 'true' or os.path.exists(leak): latest[0] = rid
        if p.startswith('/up/'):
            _, _, rid, name = p.split('/', 3); files[(int(rid), name)] = body; return self.out(200)
        if p.startswith('/ok/'):
            _, _, rid, name = p.split('?')[0].split('/', 3)
            a = rels[int(rid)]['assets']
            if all(x['name'] != name for x in a): seq[0] += 1; a.append({'id': seq[0], 'name': name})
            return self.out(200)
        if m and self.command == 'GET' and rest.startswith('/tags/'):
            r = [x for x in rels.values() if x['tag_name'] == rest[6:]]; return self.out(200, r[0]) if r else self.out(404)
        if m and self.command == 'GET' and rest == '/latest':
            return self.out(500) if os.path.exists(leak + '.mute') else self.out(200, rels[latest[0]]) if latest[0] in rels else self.out(404)
        if m and self.command == 'GET':
            tag = re.match(r'/(latest/download|download/([^/]+))/(.+)', rest); rid = latest[0] if tag.group(1).startswith('latest') else ([k for k, x in rels.items() if x['tag_name'] == tag.group(2)] or [0])[0]
            if os.path.exists(leak + '.deaf') and rid == latest[0]: return self.out(503)
            if os.path.exists(leak + '.busy') and rest.startswith('/latest/'): return self.out(404)
            raw = files.get((rid, tag.group(3))); return self.out(404) if raw is None else self.out(200, raw=raw)
        if m and self.command == 'POST' and not rest:
            seq[0] += 1; rels[seq[0]] = {'id': seq[0], 'assets': []}; put(seq[0], json.loads(body)); return self.out(201, rels[seq[0]])
        if m and self.command == 'PATCH': put(int(rest[1:]), json.loads(body)); return self.out(200, rels[int(rest[1:])])
        if m and self.command == 'POST':
            rid = rest.split('/')[1]; n = json.loads(body)['asset_name']; h = 'http://127.0.0.1:%d' % self.server.server_port
            return self.out(200, {'upload_url': '%s/up/%s/%s' % (h, rid, n), 'verify_url': '/ok/%s/%s' % (rid, n)})
        if m and self.command == 'DELETE':
            x = rest.split('/')
            if len(x) > 3: rels[int(x[1])]['assets'] = [a for a in rels[int(x[1])]['assets'] if a['id'] != int(x[3])]
            else: del rels[int(x[1])]; latest[0] *= latest[0] != int(x[1])        # 最新的那个删掉以后，一个最新的都没有
            return self.out(204, raw=b'')
        self.out(404)
    do_GET = do_POST = do_PATCH = do_PUT = do_DELETE = go
s = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H)
open(portfile, 'w').write(str(s.server_port)); s.serve_forever()
EOF
if [ $1 = cnb ]; then
  "$T/bin/python3" "$W/cnb.py" "$W/said" "$W/leak" "$W/port" & pid=$!
  for _ in $(seq 50); do [ -s "$T/port" ] && break; sleep 0.1; done
  export CNB_HOST="http://127.0.0.1:$(cat "$T/port")" NO_PROXY=127.0.0.1 no_proxy=127.0.0.1; export CNB_API="$CNB_HOST"
fi
export NAP=0 CNB_TOKEN=x

# 脚本 版本 代号 上一次。上传的安装包是两个小文件
run() {
  : > "$T/said"; rm -f "$T"/said.*; rm -rf "$T/dist"; mkdir "$T/dist"
  for w in ${WITH-car phone}; do echo "$w $2" > "$T/dist/car-megaphone-$w-$2.apk"; done
  local from=main; [[ $2 != *.99.* ]] || from=beta
  GITHUB_REF=refs/heads/${FROM:-$from} NAME=$2 CODE=$3 LAST=$4 bash "tools/$1" "$W/dist" > "$T/out" 2>&1
}
V=$(bash tools/version.sh | sed -n 's/^name=//p'); M=$((${V%%.*} - 1)).99
# 版本 清单：两处的说明对不对。发布页那一份怎么写，由 version_test.sh 查
told() {
  "$T/bin/python3" -I - "$W/said" "$W/dist/$2" "$(bash tools/version.sh notes "$1" '')" "$(bash tools/version.sh page "$1" '')" <<'PY'
import json, sys
said, listed, notes, page = sys.argv[1:]
said = open(said, encoding='utf-8').read().split('\n')
gh = [x for x in said if x.startswith('gh release create')]
cnb = [json.loads(x[x.index('{'):])['body'] for x in said if x.startswith('cnb P') and '/-/releases' in x and '"body"' in x]
assert gh or cnb
assert all('--notes ' + page.replace('\n', ' ') in x for x in gh) and all(x == page for x in cnb)
assert json.load(open(listed, encoding='utf-8'))['notes'] == notes
PY
}

X=publish.sh
still() { ! grep -qE 'gh release (create|edit|upload|delete)|gh api .*(-X |/git/refs )' "$T/said"; }      # 什么也没动
left() { [ -f "$T/dist/car-megaphone-car-$1.apk" ]; }      # 安装包还在原处：同步镜像的那一步会接着传
if [ $1 = gh ]; then
echo "== 发布：正式版"
run $X "$V" 20000 ''; ok "[ $? = 0 ]" "跑得完"
ok 'has "gh release create v$V " && has " --latest --title 鸣野"' "标成最新的"
ok '! grep -qE "prerelease|beta-" "$T/said"' "不碰内测的"
ok 'told "$V" update.json' "清单里是弹窗要显示的原话，发布页上是给发布页写的那一份"
TAG=abc123 run $X "$V" 20000 ''; ok "[ $? = 0 ] && has 'gh release create v$V '" "上次只留下了标签，发布没建成：重跑能接着发"
TAG=abc123 DONE=1 run $X "$V" 20000 ''; ok "[ $? = 0 ] && ! has 'gh release create'" "已经发过的：不再发"
TAG=def456 DONE=1 run $X "$V" 20000 ''; ok "[ $? != 0 ] && ! has 'gh release create'" "同一个版本号，别的提交已经发了：报错停下"
run $X 1.10.9 11090 ''; ok "[ $? != 0 ] && ! has 'gh release create'" "比已经发布的还旧：不发"
NONE=1 run $X "$V" 20000 ''; ok "[ $? = 0 ] && has 'gh release create v$V '" "以前一版都没发过：也发得出去"
DOWN=1 run $X "$V" 20000 ''; ok "[ $? != 0 ] && ! has 'gh release create'" "GitHub 一直回 500：什么也不发"
NOW=def456 run $X "$V" 20000 ''; ok "[ $? = 0 ] && has 'gh release create v$V ' && left $V" "跑着的时候又推了新的：照发，不然后来那次没跑成就漏了"
OLD=1 NOW=def456 run $X 9.9.9 99990 9.9.8; ok "[ $? = 0 ] && still && ! left 9.9.9" "对以前的某一次点了 Re-run all jobs：旧代码不当成新的一版发，镜像也不传"
OLD=1 run $X "$V" 20000 1.0.0; ok "[ $? = 0 ] && has 'gh release create v$V '" "把 main 强推回旧的提交，想退回去：照发"
elif [ $1 = beta ]; then
echo "== 发布：内测版"
run $X "$M.1" 19901 ''; ok "[ $? = 0 ]" "第一次跑得完"
ok 'has "gh release create beta-latest " && has "--prerelease --latest=false"' "标成预发布，不是最新的"
ok 'has "refs/tags/beta-$M.1"' "留一个标签，下次好接着数"
ok 'grep -E "release create|/git/refs " "$T/said" | head -1 | grep -qF "ref=refs/tags/beta-latest -f sha=abc123" && ! has --target' "先打标签，再照着标签建发布：GitHub 不让的话，什么都还没动"
ok '! grep -qE -- "--latest( |$)|CarTalk-| v$M" "$T/said"' "没有一句说它是最新的，也不带旧名字"
ok 'has "/beta.json" && ! has update.json' "清单叫 beta.json"
ok 'told "$M.1" beta.json' "清单和发布页上的说明各用各的"
STATE=old run $X "$M.5" 19905 ''; ok "[ $? = 0 ]" "以后几次跑得完"
ok '[ "$(grep -nE "release (upload|edit)" "$T/said" | sed -E "s/.*release (upload|edit).*(apk|json|notes).*/\1/" | xargs)" = "upload upload edit" ] && ! has "release create"' "换掉原来那一个里的文件，说明最后改"
ok 'has "DELETE repos/me/it/releases/assets/11" && ! has "assets/12 "' "只留最近三次的"
ok 'grep -E "release upload|git/refs/tags/beta-latest" "$T/said" | head -1 | grep -qF "PATCH repos/me/it/git/refs/tags/beta-latest -f sha=abc123"' "先挪标签，挪不动就什么也不换"
STATE=draft run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && has 'gh release delete beta-latest' && has 'gh release create beta-latest' && ! has 'release upload'" "上次断在半路留下的草稿：删掉重新建"
SLIP=1 STATE=old run $X "$M.5" 19905 ''; ok "[ $? = 0 ] && has 'refs/tags/beta-$M.5'" "打标签回了一次 500：再试"
DENY=1 STATE=old run $X "$M.5" 19905 ''; ok "[ $? != 0 ] && ! has 'gh release'" "一直不让打标签：报错，什么也没换"
NOW=def456 run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && still && ! left $M.1" "第一次发的时候又推了新的：让给那一次，不报错，镜像也不传"
NOW=def456 STATE=old run $X "$M.5" 19905 ''; ok "[ $? = 0 ] && still && ! left $M.5" "以后发的时候又推了新的：也一样"
DENY=late STATE=old run $X "$M.5" 19905 ''; ok "[ $? = 0 ] && ! has 'gh release' && ! left $M.5" "正要打标签的时候又推了新的：也一样"
NOW=def456 TAG=def456 run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && still && ! left $M.1" "重跑旧的那次，同一个版本号新的那次已经发了：也一样"
NOW=def456 TAG=abc123 run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && still && left $M.1" "自己已经发完、只差镜像的时候又推了新的：镜像照传"
TAG=abc123 run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && ! has 'gh release'" "已经发过的：不再发"
TAG=def456 run $X "$M.1" 19901 ''; ok "[ $? != 0 ] && ! has 'gh release'" "同一个版本号，别的提交已经发了：报错停下"
LEAK=1 run $X "$M.1" 19901 ''; ok "[ $? != 0 ] && has 'gh release delete beta-latest'" "万一成了最新的：马上撤下来，并且报错"
DEAF=2 run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && ! has 'gh release delete' && grep -q '最新的正式版还是 v1.10.10' '$T/out'" "一时问不到最新的是哪个：再问，不乱撤"
DEAF=9 run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && ! has 'gh release delete' && grep -q '::warning::没问到' '$T/out'" "一直问不到：只提醒，不撤"
LEAK=1 DEAF=2 run $X "$M.1" 19901 ''; ok "[ $? != 0 ] && has 'gh release delete beta-latest'" "后来才问到是它：照样撤"
else
X=sync-cnb.sh
took() { grep -qE 'cnb DELETE .*/-/releases/[0-9]+ ' "$T/said"; }       # 把整个发布撤下来了
quiet() { ! grep -qE '^git |^cnb (POST|PATCH|PUT|DELETE) ' "$T/said"; }   # 什么也没动
echo "== 国内镜像：正式版"
run $X "$V" 20000 ''; ok "[ $? = 0 ]" "跑得完"
ok 'told "$V" update.json' "清单和发布页上的说明各用各的"
ok 'has "HEAD:refs/heads/main refs/tags/v$V:refs/tags/v$V" && has "\"make_latest\": \"true\"" && has "\"prerelease\": false"' "推主干，标成最新的"
run $X 1.10.9 11090 ''; ok "[ $? = 0 ] && quiet" "重跑以前的某一次：不把新的换回旧的"

echo "== 国内镜像：内测版"
WITH='' run $X "$M.1" 19901 ''; ok "[ $? = 0 ] && quiet" "publish.sh 让给了后来那次，安装包挪开了：什么也不传"
for n in 1 2 3 4; do run $X "$M.$n" 1990$n ''; ok "[ $? = 0 ]" "第 $n 次跑得完"; done
ok 'has "HEAD:refs/heads/beta refs/tags/beta-latest:refs/tags/beta-latest" && ! has "heads/main"' "只推内测的分支"
ok 'has "\"make_latest\": \"false\"" && has "\"prerelease\": true" && ! has "\"make_latest\": \"true\""' "不标成最新的"
ok '[ "$(grep -c "cnb DELETE .*/assets/" "$T/said")" = 2 ]' "只留最近三次的"
ok 'has "/beta.json" && ! grep -q "asset_name.*update.json" "$T/said" && grep -q "最新的正式版还是 $V" "$T/out"' "清单叫 beta.json，最新的还是正式版"
run $X "$M.2" 19902 ''; ok "[ $? = 0 ] && quiet" "重跑以前的某一次：不把新的换回旧的"
touch "$T/leak.deaf"; run $X "$M.4" 19904 ''; ok "[ $? = 0 ] && ! took && grep -q '::warning::没问到' '$T/out'" "一时问不到：只提醒，不撤"; rm "$T/leak.deaf"
touch "$T/leak.busy"; run $X "$M.4" 19904 ''; ok "[ $? = 0 ] && ! took" "正式版正好也在上传：不乱撤"; rm "$T/leak.busy"
touch "$T/leak"; run $X "$M.5" 19905 ''; ok "[ $? != 0 ] && took && ! has asset-upload-url" "万一成了最新的：不等上传，马上撤下来，并且报错"
ok '[ "$(curl -fsS "$CNB_HOST/-/releases/latest/download/update.json" | grep -oE "\"ver\": \"[0-9.]+")" = "\"ver\": \"$V" ]' "撤下来以后，最新的又是正式版"
touch "$T/leak.mute"; run $X "$M.5" 19905 ''; ok "[ $? != 0 ] && took" "接口不肯说哪个最新：看清单的地址也认得出，照样撤"; rm "$T/leak" "$T/leak.mute"
fi
[ $1 = beta ] || { FROM=beta run $X "$V" 20000 ''; ok "[ $? != 0 ] && [ ! -s '$T/said' ]" "beta 分支上发不了正式版"
FROM=main run $X "$M.1" 19901 ''; ok "[ $? != 0 ] && [ ! -s '$T/said' ]" "main 上发不了内测版"; }
[ $bad = 0 ] || tail -5 "$T/out"
exit $bad
