#!/usr/bin/env python3
"""把主题的背景做成几秒一圈、头尾接得上的小视频：web/loop/<主题>.mp4，车机上“背景动起来”放的就是它。改了 loop.js 或者底图就跑一次。

  python tools/art/loop.py [只做哪几个，逗号隔开]

怎么动写在 loop.js 里，画都是自己的。用本机的 Chrome 一帧帧画，交给 ffmpeg 压成 H.264，都不联网。
LOOP_CHROME、FFMPEG 两个环境变量可以指定在哪里（要新的 Chrome，车机那版在电脑上用不了显卡）；ffmpeg 没有的话，pip install imageio-ffmpeg 里带着一个。全部加起来不能超过 8 MB。
"""
import http.server
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / 'tools'))
from thumbs import CHROME, Files, Server, Tab  # noqa: E402

# 多压 MORE 帧再切掉：压到最后几帧时编码器知道后面没有了，会偷懒，接回开头时就跳一下
OUT, FPS, MOST, MORE = ROOT / 'web/loop', 30, 8 << 20, 50
# 每个主题压多狠：越大越小越糊。没写的用 DEF
CRF, DEF = {'rider': 31, 'grim': 30, 'kart': 30, 'photo': 30, 'block': 29}, 28
PAGE = '<!doctype html><meta charset=utf-8><script>let l = null</script><script src=/tools/art/loop.js></script>'


def ffmpeg():
    p = os.environ.get('FFMPEG') or shutil.which('ffmpeg')
    if not p:
        try:
            import imageio_ffmpeg
            p = imageio_ffmpeg.get_ffmpeg_exe()
        except ImportError:
            sys.exit('没有 ffmpeg：装一个，或者 pip install imageio-ffmpeg，或者用环境变量 FFMPEG 指给我')
    return p


def press(path, w, h, crf, n):
    """从管子里一帧帧收画面，压成一个视频。只有第一帧是整张的，每一圈都从头放；第 n 帧后面要切掉，所以它不能靠后面的帧。颜色写明是 709，车机不用猜"""
    path.with_suffix('.txt').write_text(f'{n - 1} P -1')
    return subprocess.Popen([ffmpeg(), '-y', '-v', 'error', '-f', 'rawvideo', '-pix_fmt', 'rgba', '-s', f'{w}x{h}', '-r', str(FPS), '-i', '-', '-an',
                             '-vf', 'scale=out_color_matrix=bt709:out_range=tv,format=yuv420p', '-c:v', 'libx264', '-preset', 'veryslow', '-profile:v', 'high', '-level', '4.0', '-crf', str(crf),
                             '-g', '9999', '-sc_threshold', '0', '-x264-params', f'aq-mode=3:ipratio=1.1:pbratio=1.1:threads=4:qpfile={path.stem}.txt', '-colorspace', 'bt709', '-color_primaries', 'bt709', '-color_trc', 'bt709', '-color_range', 'tv',
                             path.name], stdin=subprocess.PIPE, cwd=path.parent)


class Sink(Files):
    pipe = None

    def do_GET(self):
        if self.path != '/loop.html':
            return super().do_GET()
        b = PAGE.encode()
        self.send_response(200)
        self.send_header('Content-Type', 'text/html')
        self.send_header('Content-Length', str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_POST(self):
        Sink.pipe.write(self.rfile.read(int(self.headers['Content-Length'])))
        self.send_response(204)
        self.end_headers()


def main():
    only = sys.argv[1].split(',') if len(sys.argv) > 1 else None
    OUT.mkdir(exist_ok=True)
    srv = Server(('127.0.0.1', int(os.environ.get('PORT', 0))), Sink)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    home, dbg = tempfile.mkdtemp(prefix='loop-'), int(os.environ.get('DEBUG_PORT', 0)) or srv.server_port + 1
    exe = os.environ.get('LOOP_CHROME') or CHROME
    pr = subprocess.Popen([exe, f'--remote-debugging-port={dbg}', f'--user-data-dir={home}', '--headless', '--no-first-run', '--enable-gpu', '--use-angle=default', 'about:blank'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        import urllib.request
        ask = lambda p, m='GET': json.loads(urllib.request.urlopen(urllib.request.Request(f'http://127.0.0.1:{dbg}/json/{p}', method=m), timeout=10).read())
        for _ in range(100):
            try:
                ask('version')
                break
            except OSError:
                time.sleep(.1)
        t = Tab(ask('new?about:blank', 'PUT')['webSocketDebuggerUrl'])
        t.s.settimeout(600)
        t.call('Page.enable')

        def run(code):
            r = t.call('Runtime.evaluate', expression=f'(async()=>{{{code}}})()', awaitPromise=True, returnByValue=True)
            if 'exceptionDetails' in r:
                sys.exit(r['exceptionDetails'].get('exception', {}).get('description') or str(r['exceptionDetails']))
            return r['result'].get('value')
        t.call('Page.navigate', url=f'http://127.0.0.1:{srv.server_port}/loop.html')
        while t.js('typeof FX') != 'object':
            time.sleep(.1)
        for k in json.loads(t.js('JSON.stringify(Object.keys(FX))')):
            if only and k not in only:
                continue
            at, (w, h) = time.time(), json.loads(t.js(f'JSON.stringify(FX.{k}.size || [1920, 720])'))
            n = run(f"l = Loop({w}, {h}); return Math.round((await l.use('{k}')).period * {FPS});")
            part = Path(home) / (k + '.mp4')
            p = press(part, w, h, int(os.environ.get('CRF', 0)) or CRF.get(k, DEF), n)
            Sink.pipe = p.stdin
            run(f"for (let i = 0; i < {n + MORE}; i++) {{ l.draw(i % {n} / {FPS}); await fetch('/frame', {{method: 'POST', body: l.take()}}); }}")
            p.stdin.close()
            if p.wait() or subprocess.call([ffmpeg(), '-y', '-v', 'error', '-i', str(part), '-c', 'copy', '-frames:v', str(n), '-movflags', '+faststart', str(OUT / (k + '.mp4'))]):
                sys.exit('ffmpeg 没压成')
            size = (OUT / (k + '.mp4')).stat().st_size
            print(f'{k}：{w}×{h}，{n} 帧，{size / 1024:.0f} KB，一秒 {size * 8 * FPS / n / 1e6:.2f} 兆位，用了 {time.time() - at:.0f} 秒', flush=True)
    finally:
        pr.kill()
        pr.wait()
        srv.shutdown()
        time.sleep(.3)
        shutil.rmtree(home, ignore_errors=True)
    all_ = sum(f.stat().st_size for f in OUT.glob('*.mp4'))
    print(f'一共 {all_ / 1048576:.1f} MB')
    if all_ > MOST:
        sys.exit('超过 8 MB 了，把 CRF 调大一点')


if __name__ == '__main__':
    main()
