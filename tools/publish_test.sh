#!/usr/bin/env bash
# publish.sh 和 sync-cnb.sh 的自检，不连外网：gh、验签的工具、推代码都换成假的，CNB 换成本机的假网站，看它们各叫了什么。
# 最要紧的一条：内测版不能成为「最新」，不然所有人都会收到。用法: bash tools/publish_test.sh
set -uo pipefail
export MSYS_NO_PATHCONV=1 PYTHONUTF8=1
cd "$(dirname "$0")/.."
T="$(mktemp -d)"; W="$(cygpath -m "$T" 2> /dev/null || echo "$T")"; bad=0 pid=''
trap 'kill $pid 2> /dev/null; rm -rf "$T"' EXIT
ok() { if eval "$1"; then echo "  通过  $2"; else echo "  失败  $2"; bad=1; fi; }
has() { grep -qF -- "$1" "$T/said"; }
py=python3; python3 -c '' 2> /dev/null || py=python

mkdir -p "$T/bin" "$T/tools"
cat > "$T/bin/python3" <<EOF
#!/usr/bin/env bash
exec $(command -v $py) "\$@"
EOF
# 假的 gh：记下每一句。STATE=old 表示 beta-latest 已经有了；LEAK=1 表示内测版一发出去就成了最新的；DEAF=2 表示发出去以后，头两次问不到最新的是哪个
cat > "$T/bin/gh" <<'EOF'
#!/usr/bin/env bash
echo "gh $*" | tr '\n' ' ' >> "$SAID"; echo >> "$SAID"
case "$1 $2" in
  "release view") [ "${STATE:-}" = old ];;
  "release create"|"release edit") touch "$SAID.out";;
  api*)
    case "$*" in
      */git/ref/tags/*) exit 1;;
      */releases/latest*)
        if [ -n "${DEAF:-}" ] && [ -f "$SAID.out" ]; then echo x >> "$SAID.deaf"; [ "$(grep -c . "$SAID.deaf")" -gt "$DEAF" ] || exit 1; fi
        [ -n "${LEAK:-}" ] && [ -f "$SAID.out" ] && echo beta-latest || echo v1.10.10;;
      *endswith*) printf '11:car-megaphone-car-1.99.1.apk\n12:car-megaphone-car-1.99.4.apk\n';;
      *select*) echo 7;;
    esac;;
esac
EOF
cat > "$T/bin/git" <<'EOF'
#!/usr/bin/env bash
case " $* " in *" push "*) echo "git ${*#*push}" >> "$SAID"; exit 0;; *" tag -f "*) echo "git $*" >> "$SAID"; exit 0;; esac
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

# 假的 CNB：发布和附件都在内存里，叫了什么写进 said。LEAK 是一个文件，在的话内测版也算最新的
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
        if m and self.command == 'GET':
            tag = re.match(r'/(latest/download|download/([^/]+))/(.+)', rest); rid = latest[0] if tag.group(1).startswith('latest') else ([k for k, x in rels.items() if x['tag_name'] == tag.group(2)] or [0])[0]
            if os.path.exists(leak + '.deaf') and rid == latest[0]: return self.out(503)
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
            else: del rels[int(x[1])]; latest[0] = 1
            return self.out(204, raw=b'')
        self.out(404)
    do_GET = do_POST = do_PATCH = do_PUT = do_DELETE = go
s = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H)
open(portfile, 'w').write(str(s.server_port)); s.serve_forever()
EOF
"$T/bin/python3" "$W/cnb.py" "$W/said" "$W/leak" "$W/port" & pid=$!
for _ in $(seq 50); do [ -s "$T/port" ] && break; sleep 0.1; done
export NAP=0 CNB_TOKEN=x CNB_HOST="http://127.0.0.1:$(cat "$T/port")" CNB_API="http://127.0.0.1:$(cat "$T/port")" NO_PROXY=127.0.0.1 no_proxy=127.0.0.1

# 脚本 版本 代号 上一次。上传的安装包是两个小文件
run() {
  : > "$T/said"; rm -f "$T/said.out" "$T/said.deaf"; rm -rf "$T/dist"; mkdir "$T/dist"
  for w in car phone; do echo "$w $2" > "$T/dist/car-megaphone-$w-$2.apk"; done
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

echo "== 发布：正式版"
run publish.sh "$V" 20000 ''; ok "[ $? = 0 ]" "跑得完"
ok 'has "gh release create v$V " && has " --latest --title 鸣野"' "标成最新的"
ok '! grep -qE "prerelease|beta-" "$T/said"' "不碰内测的"
ok 'told "$V" update.json' "清单里是弹窗要显示的原话，发布页上是给发布页写的那一份"
run sync-cnb.sh "$V" 20000 ''; ok "[ $? = 0 ]" "国内镜像跑得完"
ok 'told "$V" update.json' "国内镜像：也是这样"
ok 'has "HEAD:refs/heads/main refs/tags/v$V:refs/tags/v$V" && has "\"make_latest\": \"true\"" && has "\"prerelease\": false"' "国内镜像：推主干，标成最新的"

echo "== 发布：内测版"
run publish.sh "$M.1" 19901 ''; ok "[ $? = 0 ]" "第一次跑得完"
ok 'has "gh release create beta-latest " && has "--prerelease --latest=false"' "标成预发布，不是最新的"
ok 'has "refs/tags/beta-$M.1"' "留一个标签，下次好接着数"
ok '! grep -qE -- "--latest( |$)|CarTalk-| v$M" "$T/said"' "没有一句说它是最新的，也不带旧名字"
ok 'has "/beta.json" && ! has update.json' "清单叫 beta.json"
ok 'told "$M.1" beta.json' "清单和发布页上的说明各用各的"
STATE=old run publish.sh "$M.5" 19905 ''; ok "[ $? = 0 ]" "以后几次跑得完"
ok '[ "$(grep -nE "release (upload|edit)" "$T/said" | sed -E "s/.*release (upload|edit).*(apk|json|notes).*/\1/" | xargs)" = "upload upload edit" ] && ! has "release create"' "换掉原来那一个里的文件，说明最后改"
ok 'has "DELETE repos/me/it/releases/assets/11" && ! has "assets/12 "' "只留最近三次的"
LEAK=1 run publish.sh "$M.1" 19901 ''; ok "[ $? != 0 ] && has 'gh release delete beta-latest'" "万一成了最新的：马上撤下来，并且报错"
DEAF=2 run publish.sh "$M.1" 19901 ''; ok "[ $? = 0 ] && ! has 'gh release delete' && grep -q '最新的正式版还是 v1.10.10' '$T/out'" "一时问不到最新的是哪个：再问，不乱撤"
DEAF=9 run publish.sh "$M.1" 19901 ''; ok "[ $? = 0 ] && ! has 'gh release delete' && grep -q '::warning::没问到' '$T/out'" "一直问不到：只提醒，不撤"
LEAK=1 DEAF=2 run publish.sh "$M.1" 19901 ''; ok "[ $? != 0 ] && has 'gh release delete beta-latest'" "后来才问到是它：照样撤"
for n in 1 2 3 4; do run sync-cnb.sh "$M.$n" 1990$n ''; ok "[ $? = 0 ]" "国内镜像第 $n 次跑得完"; done
ok 'has "HEAD:refs/heads/beta refs/tags/beta-latest:refs/tags/beta-latest" && ! has "heads/main"' "国内镜像：只推内测的分支"
ok 'has "\"make_latest\": \"false\"" && has "\"prerelease\": true" && ! has "\"make_latest\": \"true\""' "国内镜像：不标成最新的"
ok '[ "$(grep -c "cnb DELETE .*/assets/" "$T/said")" = 2 ]' "国内镜像：只留最近三次的"
ok 'has "/beta.json" && ! grep -q "asset_name.*update.json" "$T/said" && grep -q "最新的正式版还是 $V" "$T/out"' "国内镜像：清单叫 beta.json，最新的还是正式版"
touch "$T/leak.deaf"; run sync-cnb.sh "$M.4" 19904 ''; ok "[ $? = 0 ] && ! grep -qE 'cnb DELETE .*/-/releases/[0-9]+ ' '$T/said' && grep -q '::warning::没问到' '$T/out'" "国内镜像一时问不到：只提醒，不撤"; rm "$T/leak.deaf"
touch "$T/leak"; run sync-cnb.sh "$M.5" 19905 ''; ok "[ $? != 0 ] && grep -qE 'cnb DELETE .*/-/releases/[0-9]+ ' '$T/said'" "国内镜像万一成了最新的：马上撤下来，并且报错"
for x in publish.sh sync-cnb.sh; do
  FROM=beta run $x "$V" 20000 ''; ok "[ $? != 0 ] && [ ! -s '$T/said' ]" "$x：beta 分支上发不了正式版"
  FROM=main run $x "$M.1" 19901 ''; ok "[ $? != 0 ] && [ ! -s '$T/said' ]" "$x：main 上发不了内测版"
done
[ $bad = 0 ] && echo 全部通过 || { echo 有没过的; tail -5 "$T/out"; }
exit $bad
