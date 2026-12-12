#!/usr/bin/env python3
"""由 subway/pano.jpg 生成环绕补边贴图，避免低头 / 侧身 / 回头时看到黑边。
  pano_full.jpg      全景图，顶部原本纯黑的空洞补成天花板颜色
  pano_surround.jpg  经纬图（左 -180° → 右 180°，上 90° → 下 -90°），颜色从全景边缘平滑向外延伸
tools/sync_subway.sh 更新 pano.jpg 后需要重新运行。依赖 numpy、Pillow。"""
import os
import numpy as np
from PIL import Image, ImageFilter
A = os.path.join(os.path.dirname(__file__), '../app/src/main/assets/subway/')
# 与 SubwayScene.kt 的 curve() 相同
D, RH, RV, X0, Y0, X1, Y1, CX, CY, K = 1.4, 2.4, 1.8, -1152, -421, 3016, 1309, 1000, 632, 0.0011817


def pullpush(c, w):
    """空洞填充：逐级缩小求加权平均，再逐级放大补回"""
    if min(w.shape) <= 2:
        return np.where(w[..., None] > 0, c / np.maximum(w, 1e-6)[..., None], (c.sum((0, 1)) / max(w.sum(), 1e-6)))
    h, W = w.shape
    cs = c.reshape(h // 2, 2, W // 2, 2, 3).sum((1, 3)); ws = w.reshape(h // 2, 2, W // 2, 2).sum((1, 3))
    s = np.minimum(1, 1 / np.maximum(ws, 1e-6))
    lo = pullpush(cs * s[..., None], ws * s)
    up = np.stack([np.asarray(Image.fromarray(lo[..., i].astype('f')).resize((W, h), Image.BICUBIC)) for i in range(3)], -1)
    a = np.minimum(w, 1)[..., None]
    return up * (1 - a) + c / np.maximum(w, 1e-6)[..., None] * a


im = np.asarray(Image.open(A + 'pano.jpg').convert('RGB')).astype('f')
H, W = im.shape[:2]
# 1) 顶部黑洞
top = int(H * 0.125)
hole = np.zeros((H, W), bool); hole[:top] = im[:top].max(-1) < 26
m = Image.fromarray((hole * 255).astype('u1')).filter(ImageFilter.MinFilter(5)).filter(ImageFilter.MaxFilter(13))
hole = np.asarray(m) > 0
sm = np.asarray(Image.fromarray(im.astype('u1')).resize((1024, 512), Image.BOX)).astype('f')
hs = np.asarray(Image.fromarray((hole * 255).astype('u1')).resize((1024, 512), Image.BOX)) > 0
w = (~hs).astype('f'); w[int(512 * .17):] = 0
w *= (sm.max(-1) > 70)                       # 只取天花板亮色，不取描边
fill = pullpush(sm * w[..., None], w)
fill = np.asarray(Image.fromarray(np.clip(fill, 0, 255).astype('u1')).filter(ImageFilter.GaussianBlur(14)).resize((W, H), Image.BICUBIC)).astype('f')
a = np.asarray(Image.fromarray((hole * 255).astype('u1')).filter(ImageFilter.GaussianBlur(3))).astype('f')[..., None] / 255
full = im * (1 - a) + fill * a
Image.fromarray(np.clip(full, 0, 255).astype('u1')).save(A + 'pano_full.jpg', quality=93)
# 2) 环绕经纬图
OW, OH = 1024, 512
c = np.zeros((OH, OW, 3)); w = np.zeros((OH, OW))
ys, xs = np.mgrid[0:H:2, 0:W:2]
rx = X0 + (xs + .5) / W * (X1 - X0); ry = Y0 + (ys + .5) / H * (Y1 - Y0)
p = (rx - CX) * K / RH; q = -(ry - CY) * K / RV
x = RH * np.sin(p); y = RV * np.sin(q); z = (RH - D) - RH * np.cos(p) + RV * (1 - np.cos(q))
yaw = np.arctan2(x, -z); pit = np.arctan2(y, np.hypot(x, z))
i = np.clip(((yaw / np.pi + 1) / 2 * OW).astype(int), 0, OW - 1); j = np.clip(((.5 - pit / np.pi) * OH).astype(int), 0, OH - 1)
src = np.asarray(Image.fromarray(full.astype('u1')).filter(ImageFilter.GaussianBlur(14))).astype('f')[::2, ::2]
np.add.at(c, (j, i), src); np.add.at(w, (j, i), 1)
v = w > 0; c[v] /= w[v][:, None]; w = v.astype('f')
c3 = np.concatenate([c, c], 1); w3 = np.concatenate([w, w], 1)      # 左右循环，身后无接缝
o = pullpush(c3, w3); o = np.concatenate([o[:, OW:OW + OW // 2], o[:, OW // 2:OW]], 1)
# 越往身后、脚下越暗一点，像没有灯光的车厢另一侧
Y, X = np.mgrid[0:OH, 0:OW]; yawd = np.abs((X + .5) / OW * 360 - 180); pd = 90 - (Y + .5) / OH * 180
d = 1 - .45 * np.clip((yawd - 85) / 80, 0, 1) - .3 * np.clip((-pd - 30) / 50, 0, 1)
o = np.clip(o * d[..., None], 0, 255)
Image.fromarray(o.astype('u1')).filter(ImageFilter.GaussianBlur(2)).save(A + 'pano_surround.jpg', quality=92)
