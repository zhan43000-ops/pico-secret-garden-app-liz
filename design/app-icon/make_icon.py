import sys
from PIL import Image, ImageFilter
import numpy as np
S, O = sys.argv[1], sys.argv[2]   # 标题取自 S（带标题的原画），背景取自 argv[3]
src = Image.open(S).convert('RGB'); a = np.asarray(src).astype(np.float32)
H, W = a.shape[:2]
mn = a.min(2); mx = a.max(2)
# 标题文字的柔和遮罩：亮、低饱和；只取灰带以下，去掉右下角签名
soft = np.clip((mn - 150) / 70, 0, 1) * np.clip(1 - (mx - mn - 30) / 40, 0, 1)
soft[:1340] = 0; soft[:, 1800:] = 0
hard = soft > 0.5
ys, xs = np.nonzero(hard); x0, x1, y0, y1 = xs.min(), xs.max(), ys.min(), ys.max()
print('title bbox', x0, x1, y0, y1, 'center x', (x0 + x1) / 2)
# 1) 背景：没有标题的原画（第二张图），以中间戴头显人物身后的亮框为中心（x≈478）截成正方形，不做压暗
bgsrc = Image.open(sys.argv[3]).convert('RGB'); BW, BH = bgsrc.size
cx = 478; half = min(cx, BW - cx, BH // 2)
bg = bgsrc.crop((cx - half, BH // 2 - half, cx + half, BH // 2 + half)).resize((1024, 1024), Image.LANCZOS)
# 2) 前景：标题（纯白、无阴影）沿圆形边缘弯成弧形：字底贴着半径 RB 的圆、字头朝圆心；
#    复制 COPIES 份绕圆一周均匀排开（第一份在正下方）
tw = x1 - x0 + 1; th = y1 - y0 + 1
import os; NH = int(os.environ.get("NH", 236)); NW = int(tw * NH / th); RB = float(os.environ.get("RB", 496)); COPIES = int(os.environ.get("COPIES", 1))
alpha = np.asarray(Image.fromarray((soft[y0:y1 + 1, x0:x1 + 1] * 255).astype('uint8')).resize((NW, NH), Image.LANCZOS)).astype(np.float32)
SS = 2; N = 1024 * SS                                   # 2 倍超采样再缩小，弧形边缘更顺
yy, xx = np.mgrid[0:N, 0:N].astype(np.float32) / SS
dx, dy = xx - 511.5, yy - 511.5
r = np.sqrt(dx * dx + dy * dy); phi = np.arctan2(dy, dx)          # phi = pi/2 在正下方
rmid = RB - NH / 2; span = NW / rmid
print('one title spans %.0f deg, %d copies' % (np.degrees(span), COPIES))
v = NH - (RB - r)                                                   # 半径越小越靠字的上部
val = np.zeros_like(r)
for c in range(COPIES):
    d = (phi - np.pi / 2 - c * 2 * np.pi / COPIES + np.pi) % (2 * np.pi) - np.pi
    u = (0.5 - d / span) * NW
    ok = (u >= 0) & (u <= NW - 1) & (v >= 0) & (v <= NH - 1)
    u0 = np.clip(np.floor(u).astype(int), 0, NW - 2); v0 = np.clip(np.floor(v).astype(int), 0, NH - 2); fu = np.clip(u - u0, 0, 1); fv = np.clip(v - v0, 0, 1)
    val = np.maximum(val, (alpha[v0, u0] * (1 - fu) * (1 - fv) + alpha[v0, u0 + 1] * fu * (1 - fv) + alpha[v0 + 1, u0] * (1 - fu) * fv + alpha[v0 + 1, u0 + 1] * fu * fv) * ok)
A = Image.fromarray(val.clip(0, 255).astype('uint8')).resize((1024, 1024), Image.LANCZOS)
fg = Image.new('RGBA', (1024, 1024), (255, 255, 255, 255)); fg.putalpha(A)
# 圆形遮罩（和原 sdf_0 一样贴边的圆）
yy, xx = np.mgrid[0:1024, 0:1024]; d = np.sqrt((xx - 511.5) ** 2 + (yy - 511.5) ** 2)
circ = np.clip((511 - d) / 2.5, 0, 1)
bgA = bg.convert('RGBA'); bgA.putalpha(Image.fromarray((circ * 255).astype('uint8')))
fg_a = np.asarray(fg)[..., 3].astype(np.float32) / 255 * circ
fg = fg.copy(); fg.putalpha(Image.fromarray((fg_a * 255).astype('uint8')))
def sdf(alpha_img, grow=3, blur=4):
    return Image.merge('RGBA', [alpha_img.filter(ImageFilter.MaxFilter(grow)).filter(ImageFilter.GaussianBlur(blur))] * 4)
bgA.save(f'{O}/icon_3d_layer_0.png'); fg.save(f'{O}/icon_3d_layer_1.png')
sdf(Image.fromarray((circ * 255).astype('uint8')), 1, 3).save(f'{O}/icon_3d_sdf_0.png')
sdf(fg.split()[3], 5, 3).save(f'{O}/icon_3d_sdf_1.png')
flat = Image.alpha_composite(bgA, fg); flat.save(f'{O}/ic_spatial_launcher.png')
# 自适应图标前景（1424，内容放中间约 66%）
fgl = Image.new('RGBA', (1424, 1424), (0, 0, 0, 0)); sq = Image.alpha_composite(bg.convert('RGBA'), fg.copy()) ; 
full = Image.alpha_composite(bg.convert('RGBA'), Image.composite(fg, Image.new('RGBA',(1024,1024),(0,0,0,0)), Image.fromarray((np.asarray(fg)[...,3]).astype('uint8'))))
fgl.paste(full.resize((944, 944), Image.LANCZOS), (240, 240)); fgl.save(f'{O}/ic_launcher_foreground.png')
