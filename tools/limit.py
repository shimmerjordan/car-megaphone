"""跑一条命令，太久没跑完就停掉，再来一次。
GitHub 的 Windows 机器上，Git Bash 偶尔会整个僵住：没有输出，也不退出，车外通道那几组碰到过两回，发布就一直等着。
那时写在 bash 里的时限也不管用，所以从外面看着。停掉以前打出谁还在跑、各个场景跑到哪里，好找原因。
用法: python tools/limit.py <几分钟> <命令...>    第二次不再限时。返回最后一次的结果"""
import glob, json, os, shutil, subprocess, sys, tempfile, threading, time

TOOLS = {n + '.exe' for n in 'bash sh java python timeout sleep tail gawk awk grep sed dd cat tee'.split()}
LIST = ("Get-CimInstance Win32_Process | Where-Object CreationDate | ForEach-Object { [pscustomobject]@{i=$_.ProcessId;p=$_.ParentProcessId;n=$_.Name;"
        "a=[int]((Get-Date)-$_.CreationDate).TotalSeconds;c=[int](($_.KernelModeTime+$_.UserModeTime)/1e7);l=$_.CommandLine} } | ConvertTo-Json -Compress")


def say(s):
    sys.stdout.buffer.write((s + '\n').encode('utf-8'))
    sys.stdout.buffer.flush()


def pump(f):
    while True:
        b = f.read1(65536)
        if not b:
            return
        sys.stdout.buffer.write(b)
        sys.stdout.buffer.flush()


def ours(top, since):
    """它开的程序：一级一级往下找。中间一级已经没了的接不上，在 GitHub 上再按名字和时间认；自己电脑上不这样认，免得停掉别人的"""
    try:
        out = subprocess.run(['powershell', '-NoProfile', '-Command', LIST], stdin=subprocess.DEVNULL, capture_output=True, timeout=60).stdout
        all_ = {x['i']: x for x in json.loads(out.decode('utf-8', 'replace'))}
    except (OSError, ValueError, subprocess.SubprocessError) as e:
        say('没看成谁在跑：%r' % e)
        return []
    got, more = set(), {top}
    while more:
        got |= more
        more = {i for i, x in all_.items() if x['p'] in got} - got
    if os.environ.get('GITHUB_ACTIONS'):
        up, me = set(), os.getpid()
        while me in all_ and me not in up:
            up.add(me)
            me = all_[me]['p']
        got |= {i for i, x in all_.items() if x['n'].lower() in TOOLS and x['a'] <= time.time() - since + 2 and i not in up}
    return [all_[i] for i in sorted(got) if i in all_]


def stuck(p, since):
    left = ours(p.pid, since)
    for x in left:
        say('  %6d ← %-6d 开了 %d 秒，用了 %d 秒处理器  %s' % (x['i'], x['p'], x['a'], x['c'], (x['l'] or x['n'])[:200]))
    for f in sorted(glob.glob(os.path.join(tempfile.gettempdir(), 'tmp.*', '*.txt'))):
        try:
            if os.path.getmtime(f) < since:
                continue
            with open(f, encoding='utf-8', errors='replace') as r:
                say('  %s：%s' % (os.path.basename(f), ' | '.join(r.read().splitlines()[-2:])[:300]))
        except OSError:
            pass
    for i in [p.pid] + [x['i'] for x in left]:
        subprocess.run(['taskkill', '/F', '/T', '/PID', str(i)], stdin=subprocess.DEVNULL, capture_output=True)


def run(cmd, sec):
    """返回退出码，太久没跑完是 None"""
    since = time.time()
    p = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    t = threading.Thread(target=pump, args=(p.stdout,), daemon=True)
    t.start()
    try:
        rc = p.wait(sec)
    except subprocess.TimeoutExpired:
        say('%s%d 秒还没跑完，停掉重来：%s' % ('::warning::' if os.environ.get('GITHUB_ACTIONS') else '-- ', sec, ' '.join(sys.argv[2:])))
        stuck(p, since)
        return None
    # 它留在后面的程序可能还占着输出，不一直等
    t.join(10)
    return rc


if __name__ == '__main__':
    # 直接写 bash 的话，Windows 会先找到系统目录里的那个，不是 Git 的
    cmd = [shutil.which(sys.argv[2]) or sys.argv[2]] + sys.argv[3:]
    rc = run(cmd, float(sys.argv[1]) * 60)
    sys.exit(run(cmd, None) if rc is None else rc)
