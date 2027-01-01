#!/usr/bin/env python3
"""把一张画做成会动的背景要用的三张图。做完再跑 loop.py，把它画成循环的小视频。

  python tools/art/wall.py titan tools/art/src/titan.webp [看遮罩.png]        画写到 web/art/titan/wall.webp，两张小图写到 tools/art/loop/，不进安装包

wall.webp 是画；titan-map.webp 上半张是远近、会飘的、第一组灯，下半张是湿地面、第二组灯、挡在雨前面的；titan-glow.webp 是三组光晕。
远近和抠人要用两个公开的小模型：Depth-Anything-V2-Small、SAM，都是 Apache-2.0。要先 pip install torch transformers opencv-python，
模型放在环境变量 WALL_MODELS 指的文件夹里（depth/ 和 sam/），没设就从 Hugging Face 下载。画是怎么画出来的，记在 wall.json。
"""
import os
import sys
from pathlib import Path

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parent.parent.parent
HAVE = os.environ.get('WALL_MODELS')
DEPTH, SAM = (HAVE + '/depth', HAVE + '/sam') if HAVE else ('depth-anything/Depth-Anything-V2-Small-hf', 'facebook/sam-vit-base')


def norm(a, lo=1, hi=99):
    p, q = np.percentile(a, lo), np.percentile(a, hi)
    return np.clip((a.astype(np.float32) - p) / max(1e-6, q - p), 0, 1)


def blur(a, s):
    return cv2.GaussianBlur(a.astype(np.float32), (0, 0), s) if s else a.astype(np.float32)


def grow(a, n):
    """往外扩 n 个像素，负数是往里收"""
    k = np.ones((abs(n) * 2 + 1,) * 2, np.uint8)
    return cv2.dilate(a.astype(np.float32), k) if n > 0 else cv2.erode(a.astype(np.float32), k)


class Pic:
    def __init__(self, path):
        self.im = cv2.imread(str(path))
        self.h, self.w = self.im.shape[:2]
        self.hsv = cv2.cvtColor(self.im, cv2.COLOR_BGR2HSV).astype(np.int32)
        self.y, self.x = np.mgrid[0:self.h, 0:self.w].astype(np.float32)
        self.seen = None

    def depth(self):
        """远近，越近越接近 1"""
        import torch
        from transformers import AutoImageProcessor, AutoModelForDepthEstimation
        p, m = AutoImageProcessor.from_pretrained(DEPTH), AutoModelForDepthEstimation.from_pretrained(DEPTH).eval()
        with torch.no_grad():
            d = m(**p(images=cv2.cvtColor(self.im, cv2.COLOR_BGR2RGB), return_tensors='pt')).predicted_depth[0].numpy()
        return norm(cv2.resize(d, (self.w, self.h), interpolation=cv2.INTER_CUBIC), .5, 99.5)

    def cut(self, on, off=(), box=None):
        """抠东西：on 是在它上面的点，off 是不在它上面的点，box 是框住它的方框，坐标都是画上的像素"""
        import torch
        from transformers import SamModel, SamProcessor
        if not self.seen:
            m, p = SamModel.from_pretrained(SAM).eval(), SamProcessor.from_pretrained(SAM)
            i = p(cv2.cvtColor(self.im, cv2.COLOR_BGR2RGB), return_tensors='pt')
            with torch.no_grad():
                self.seen = m, p, i, m.get_image_embeddings(i['pixel_values'])
        m, p, i, e = self.seen
        k = 1024 / max(self.w, self.h)
        a = {'input_points': torch.tensor([[[[x * k, y * k] for x, y in list(on) + list(off)]]], dtype=torch.float32), 'input_labels': torch.tensor([[[1] * len(on) + [0] * len(off)]])}
        if box:
            a['input_boxes'] = torch.tensor([[[v * k for v in box]]], dtype=torch.float32)
        with torch.no_grad():
            o = m(image_embeddings=e, multimask_output=True, **a)
        return p.image_processor.post_process_masks(o.pred_masks, i['original_sizes'], i['reshaped_input_sizes'])[0][0].numpy()[int(o.iou_scores[0, 0].argmax())].astype(np.float32)

    def tint(self, h0, h1, s=0, v=0, s1=255, v1=255):
        """颜色在这个范围里的地方。色相 0 到 179，h0 比 h1 大表示跨过红色"""
        h, a, b = self.hsv[..., 0], self.hsv[..., 1], self.hsv[..., 2]
        k = (h >= h0) & (h <= h1) if h0 <= h1 else (h >= h0) | (h <= h1)
        return (k & (a >= s) & (a <= s1) & (b >= v) & (b <= v1)).astype(np.float32)

    def area(self, *shapes, soft=0):
        m = np.zeros((self.h, self.w), np.float32)
        for q in shapes:
            cv2.fillPoly(m, [np.array(q, np.int32)], 1.)
        return blur(m, soft)

    def fall(self, x, y, r, r1=0):
        """离 (x, y) 越远越小，到 r 为 0；r1 以内都是 1"""
        return np.clip(1 - (np.hypot(self.x - x, self.y - y) - r1) / max(1, r - r1), 0, 1)


def ease(d, wide=23, soft=12):
    """镜头移动时画会拉伸。让近处的边往外多占一圈，再抹匀，拉伸就落在背景上，近处的轮廓不会碎"""
    return blur(cv2.dilate(d.astype(np.float32), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * wide + 1, 2 * wide + 1))), soft)


def save(name, p, depth, lamp=None, sway=None, wet=None, neon=None, front=None, halo=()):
    out, loop = ROOT / 'web/art' / name, ROOT / 'tools/art/loop'
    out.mkdir(parents=True, exist_ok=True)
    loop.mkdir(exist_ok=True)
    none = np.zeros((p.h, p.w), np.float32)
    small = lambda a, w, h: np.clip(cv2.resize((none if a is None else a).astype(np.float32), (w, h), interpolation=cv2.INTER_AREA), 0, 1)
    byte = lambda *c: (np.dstack(c) * 255 + .5).astype(np.uint8)             # OpenCV 的次序是蓝、绿、红
    cv2.imwrite(str(out / 'wall.webp'), p.im if p.w == 2048 else cv2.resize(p.im, (2048, 768), interpolation=cv2.INTER_LANCZOS4), [cv2.IMWRITE_WEBP_QUALITY, 88])
    a = [small(q, 1024, 384) for q in (lamp, sway, ease(depth), front, neon, wet)]
    cv2.imwrite(str(loop / f'{name}-map.webp'), np.vstack([byte(*a[:3]), byte(*a[3:])]), [cv2.IMWRITE_WEBP_QUALITY, 92])
    g = [small(q, 512, 192) for q in list(halo) + [None] * (3 - len(halo))]
    g = [np.clip(blur(q, 4) * .55 + blur(q, 13) * .65 + blur(q, 34) * .65, 0, 1) for q in g]
    cv2.imwrite(str(loop / f'{name}-glow.webp'), byte(*g[::-1]), [cv2.IMWRITE_WEBP_QUALITY, 86])
    print(name, {f.name: f'{f.stat().st_size // 1024} KB' for f in [out / 'wall.webp', *sorted(loop.glob(name + '-*.webp'))]})


def sheet(p, path, **masks):
    """把几张遮罩叠在画上存成一张，看有没有抠错"""
    t = []
    for n, a in masks.items():
        v = cv2.cvtColor((a * 255).astype(np.uint8), cv2.COLOR_GRAY2BGR) if n == 'depth' else (p.im * .4 * (1 - a[..., None]) + np.array([80, 255, 80]) * a[..., None]).astype(np.uint8)
        t.append(cv2.putText(cv2.resize(v, (960, 360)), n, (10, 30), 0, 1, (255, 255, 255), 2))
    t += [np.zeros_like(t[0])] * (len(t) % 2)
    cv2.imwrite(path, np.vstack([np.hstack(t[i:i + 2]) for i in range(0, len(t), 2)]))


def titan(p):
    d = p.depth()
    cyan = p.tint(84, 104, 120, 175) * (d > .3)
    face = p.area([(975, 205), (1125, 205), (1125, 320), (975, 320)])
    eye, body = cyan * face, cv2.morphologyEx(cyan * (1 - face), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
    sky = p.tint(0, 179, 0, 236, 60) * (d < .3)
    # 太白的地方压一点，留出再亮的余地
    v = p.im.astype(np.float32) / 255
    p.im = (np.where(v > .72, .72 + (v - .72) * .62, v) * 255).astype(np.uint8)
    return dict(depth=d, lamp=blur(eye, 1.2), neon=blur(body, 1.2), front=blur((d > .3).astype(np.float32), 1.2), halo=(eye, body, sky))


def most(a):
    """只留最大的一块"""
    n, k, st, _ = cv2.connectedComponentsWithStats((a > .5).astype(np.uint8))
    return (k == 1 + st[1:, 4].argmax()).astype(np.float32) if n > 1 else a


def rider(p):
    d = p.depth()
    who = np.maximum(p.cut([(1345, 330), (1590, 420), (1165, 520), (1600, 560)], [(1000, 300), (1750, 300)], (1090, 180, 1705, 645)), p.cut([(1335, 215), (1300, 330)], [(1200, 200), (1450, 150)], (1240, 175, 1430, 420)))
    who = blur(most(cv2.morphologyEx(who, cv2.MORPH_CLOSE, np.ones((9, 9), np.uint8))), 1.2)
    hair = p.area([(1284, 205), (1376, 205), (1384, 286), (1280, 286)], soft=8) * who * (1 - p.fall(1337, 220, 34, 20))     # 脸不动
    road = p.area([(0, 486), (2048, 486), (2048, 768), (0, 768)], soft=5) * (1 - who)
    sky = p.area([(1040, 0), (1700, 0), (1560, 470), (1010, 470)], soft=14) * (1 - who)
    neon = cv2.morphologyEx(p.tint(0, 179, 95, 185), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8)) * (p.y < 480) * (1 - who) * (1 - sky * p.tint(84, 116, 60, 60))
    lamp = p.fall(1586, 397, 24, 9) * p.tint(0, 179, 0, 110)
    return dict(depth=d, lamp=blur(lamp, 1.5), sway=hair, wet=road, neon=blur(neon, 1.5), front=who, halo=(lamp, neon, sky * .5))


def rouge(p):
    d = p.depth()
    car = most(cv2.morphologyEx(p.cut([(760, 300), (960, 330), (740, 480), (1185, 490), (990, 540)], [(1330, 400), (500, 300)], (600, 225, 1235, 625)), cv2.MORPH_CLOSE, np.ones((9, 9), np.uint8)))
    she = most(cv2.morphologyEx(p.cut([(1330, 290), (1335, 400), (1335, 560)], [(1180, 300), (1450, 400)], (1240, 245, 1405, 725)), cv2.MORPH_CLOSE, np.ones((7, 7), np.uint8)))
    who = blur(np.maximum(car, she), 1.2)
    hair = p.area([(1280, 262), (1352, 262), (1356, 345), (1300, 345), (1296, 470), (1256, 470), (1262, 380), (1284, 330)], soft=6) * blur(p.tint(0, 179, 0, 105, 90), 2) * who * (1 - p.fall(1329, 290, 34, 20))
    coat = p.area([(1250, 560), (1400, 560), (1400, 640), (1250, 640)], soft=16) * who * .45
    road = p.area([(0, 526), (227, 535), (587, 542), (1413, 541), (1720, 515), (2048, 489), (2048, 768), (0, 768)], soft=5) * (1 - who)
    red = p.tint(168, 10, 130, 150)
    tail = cv2.morphologyEx(red * p.area([(600, 330), (650, 330), (650, 440), (600, 440)], [(842, 330), (912, 330), (912, 445), (842, 445)], [(715, 240), (760, 240), (760, 262), (715, 262)]), cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    neon = cv2.morphologyEx(np.maximum(p.tint(165, 10, 60, 205), p.tint(0, 179, 0, 235)), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8)) * (1 - road) * (1 - grow(who, 3))
    tail = blur(tail, 1.5)
    p.im = (p.im * (1 - .5 * tail[..., None])).astype(np.uint8)            # 尾灯先压暗，亮多少由车灯和刹车决定
    return dict(depth=d, lamp=tail, sway=np.maximum(hair, coat), wet=road, neon=blur(neon, 1.5), front=who, halo=(tail, neon, None))


if __name__ == '__main__':
    which, src = sys.argv[1], Pic(sys.argv[2])
    got = {'titan': titan, 'rouge': rouge, 'rider': rider}[which](src)
    save(which, src, **got)
    if len(sys.argv) > 3:
        sheet(src, sys.argv[3], **{k: v for k, v in got.items() if k != 'halo'})
