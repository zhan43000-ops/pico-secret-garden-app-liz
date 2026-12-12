#!/usr/bin/env python3
"""由合并后的花园数据生成：开场粒子（入口视野里的粒子 + 小径/灯笼/花丛/小船等模型的采样点）、
天光穹顶贴图、两件高斯垃圾的网格版（避免多个高斯实体叠加出黑影）。用法：python3 tools/build_garden_extras.py"""
import sys, json
from build_garden_merged import *
from PIL import Image
A = R + '/app/src/main/assets/'; rng = np.random.default_rng(7)
eye = np.array([4.75, .65, -.9])
# ---- 开场粒子 ----
# 鸟门：沿用最初那版 28.9 万颗（garden-src/gate_particles.bin），勾勒门洞、石头、树根的造型；再加周围和小径
g0 = np.fromfile(R + '/garden-src/gate_particles.bin', '<f4').reshape(-1, 10); GP, GC = g0[:, :3], g0[:, 6:9]
from scipy.ndimage import minimum_filter, maximum_filter
def outline(p):          # 从入口看过去前后景深突变的地方 = 轮廓
    v = p - eye; d = np.linalg.norm(v, axis=1); a = np.degrees(np.arctan2(v[:, 0], -v[:, 2])); e = np.degrees(np.arcsin(v[:, 1] / d)); q = .45
    I = np.clip(((e + 90) / q).astype(int), 0, 399); J = np.clip(((a + 180) / q).astype(int), 0, 799)
    z = np.full((400, 800), 40.); np.minimum.at(z, (I, J), d); z = minimum_filter(z, 3); far = maximum_filter(z, 5)
    return (d < z[I, J] * 1.05) & (far[I, J] > d * 1.35) & (d < 14)
ed = outline(GP)
# 轮廓加粗：每个轮廓点旁边再补 5 颗
q = np.repeat(np.flatnonzero(ed), 5); GP = np.r_[GP, GP[q] + rng.normal(0, .012, (len(q), 3))]; GC = np.r_[GC, GC[q]]; ed = np.r_[ed, np.ones(len(q), bool)]
m = garden(); p = m['p']; al, big, area, rgb = props(m)
v = p - eye; d = np.linalg.norm(v, axis=1); cosv = -v[:, 2] / np.maximum(d, 1e-3)
from scipy.spatial import cKDTree
w = np.where((big < .6) & (al > .3) & (d > .9) & (d < 24) & (cosv > -.1), al * np.sqrt(area) / np.maximum(d, 1.5) ** 1.5, 0)
c = np.flatnonzero(w); c = c[cKDTree(GP).query(p[c], distance_upper_bound=.12, workers=-1)[0] > .1]; nx = 45000; nm = 55000     # 只补鸟门粒子没覆盖到的地方
i = rng.choice(c, nx, replace=False, p=w[c] / w[c].sum())
P = [p[i]]; C = [rgb[i]]
M = np.load(R + '/garden-src/mesh_pts.npz')
share = {'Clusters_of_leaves_on_the_creek_surface': .26, 'Dock_branch_decking': .34, 'Flower_bank_foliage_fine_vein_318': .12, 'Boat_central_vein': .08,
         'Nepenthes_lantern_4': .08, 'Wildflower_pollen_heart_044': .06, 'Wild_daisies_and_layered_stems__trimmed_12_07__002': .06}
for k, s in share.items():
    q = M[k]; q = np.c_[q[:, 0], q[:, 2], -q[:, 1], q[:, 3:]]; dd = np.linalg.norm(q[:, :3] - eye, axis=1)
    ww = 1 / np.maximum(dd, 1.5) ** 1.2; j = rng.choice(len(q), min(len(q), int(nm * s)), replace=False, p=ww / ww.sum()); P.append(q[j, :3]); C.append(q[j, 3:] * .8)
P = np.concatenate([GP] + P); C = np.concatenate([GC * 1.9 + .05] + C); n = len(P); d = np.linalg.norm(P - eye, axis=1)
gate = np.arange(n) < len(GP); edge = np.zeros(n, bool); edge[:len(GP)] = ed
C[edge] = C[edge] * 1.35 + .22; C = np.clip(C, 0, 1)
# 散开：鸟门粒子只在自己附近散开（成形过程始终看得出造型）；其余向前后纵深拉开
v = P - eye; u = v / np.maximum(d, 1e-3)[:, None]
# 旋转的粒子：五圈倾斜角度各不相同的光环绕着观者（内圈近、外圈远），环上疏密不均像流动的丝带，再加一些细尘
arm = rng.integers(0, 5, n); rad0 = np.array([1.5, 2.2, 3.1, 4.3, 5.8])[arm]; tilt = np.array([.30, -.24, .42, -.36, .22])[arm]
az = rng.random(n) * 2 * np.pi; az += .10 * np.sin(2 * az + arm * 1.9)
off = rng.normal(0, 1, n); r = rad0 * (1 + .05 * rng.normal(0, 1, n) + .03 * off)
h = r * (tilt * np.sin(az + arm * 1.7) + .05 + .035 * np.sin(4 * az + arm) + .022 * off * (1 + .25 * np.sin(3 * az + arm)))
dust = rng.random(n) < .16; r = np.where(dust, .9 + 7 * rng.random(n), r); az = np.where(dust, rng.random(n) * 2 * np.pi, az); h = np.where(dust, rng.normal(.2, .3 + .30 * r), h)
wide = np.c_[eye[0] + r * np.cos(az), eye[1] + h, eye[2] + r * np.sin(az)]
near = eye + v * rng.uniform(.85, 1.25, n)[:, None] + rng.normal(0, 1, (n, 3)) * np.clip(d * .045, .05, .4)[:, None]
stone = (P[:, 1] < .45) & (d < 6.5)          # 门前的石头粒子很密，多数参与旋转，避免聚成一团亮斑
start = np.where((gate & (rng.random(n) < np.where(stone, .10, .55)))[:, None], near, wide)
start[:, 1] = np.where(start[:, 1] < -.6, -.6 + rng.random(n) ** 2 * 2, start[:, 1])
# 先描出鸟门轮廓，再由近到远填满，最后是周围和小径
k = np.clip(d, 1, 16) / 16; delay = np.where(edge, .10 * k, np.where(gate, .12 + .30 * k, .25 + .33 * k)) + rng.random(n) * .05
o = rng.permutation(n)
np.c_[P, start, C, delay][o].astype('<f4').tofile(A + 'intro/entry_particles.bin'); print('particles', n, 'outline', int(ed.sum()))
# ---- 天光穹顶（经纬图，左右无缝）----
W, H = 2048, 1024; y = np.linspace(1, -1, H)[:, None] * 90; x = np.linspace(0, 2 * np.pi, W, endpoint=False)[None]
def noise(oct0, k, seed):
    r = np.random.default_rng(seed); o = np.zeros((H, W)); amp = 1.
    for f in (oct0, oct0 * 2, oct0 * 4, oct0 * 8):
        g = r.random((f // 2 + 2, f)); g = np.c_[g, g[:, :1]]
        yy = np.linspace(0, f // 2, H); xx = np.linspace(0, f, W, endpoint=False); a, b = yy.astype(int), xx.astype(int); s = lambda t: t * t * (3 - 2 * t)
        u, v_ = s(yy - a)[:, None], s(xx - b)[None]
        o += amp * ((g[a][:, b] * (1 - v_) + g[a][:, b + 1] * v_) * (1 - u) + (g[a + 1][:, b] * (1 - v_) + g[a + 1][:, b + 1] * v_) * u); amp *= k
    return o / o.max()
key = [(-90, (.10, .17, .12)), (-20, (.16, .26, .18)), (-4, (.30, .43, .30)), (6, (.50, .62, .46)), (28, (.70, .80, .64)), (60, (.86, .90, .76)), (90, (.96, .95, .84))]
img = np.stack([np.interp(y[:, 0], [a for a, _ in key], [c[k] for _, c in key]) for k in range(3)], 1)[:, None].repeat(W, 1)
leaf = np.clip((noise(24, .62, 3) - .50) * 5, 0, 1) * np.clip(1 - np.abs(y - 8) / 34, 0, 1)      # 远处柔和的树影
img = img * (1 - leaf[..., None] * .45) + np.array([.20, .34, .20]) * leaf[..., None] * .45
cl = noise(6, .5, 9)[..., None]; img *= .94 + .10 * cl
img += np.exp(-((y - 62) / 30) ** 2)[..., None] * (.5 + .5 * np.cos(x))[..., None] ** 3 * np.array([.12, .10, .03])      # 偏一侧的暖光
img += rng.normal(0, .006, (H, W, 1)); Image.fromarray((np.clip(img, 0, 1) * 255).astype(np.uint8)).save(A + 'garden/sky_dome.jpg', quality=92)
# ---- 垃圾：高斯 -> 小八面体网格 ----
for t in ('trash01', 'trash02'):
    b = read(A + 'garden/' + t + '.spz'); c = b['p'] * (1, -1, -1); sc = np.exp(b['sc'] / 16. - 10) * 1.25; a, _, _, col = props(b)
    r = b['rot'] / 127.5 - 1; qw = np.sqrt(np.clip(1 - (r ** 2).sum(1), 0, 1)); qx, qy, qz = r.T; ok = a > .3
    Rm = np.stack([1 - 2 * (qy**2 + qz**2), 2 * (qx*qy - qz*qw), 2 * (qx*qz + qy*qw), 2 * (qx*qy + qz*qw), 1 - 2 * (qx**2 + qz**2), 2 * (qy*qz - qx*qw),
                   2 * (qx*qz - qy*qw), 2 * (qy*qz + qx*qw), 1 - 2 * (qx**2 + qy**2)], 1).reshape(-1, 3, 3)
    ax = Rm * sc[:, None, :] * np.array([1, -1, -1])[None, :, None]                 # 列 = 各主轴，转到 Y-up
    vs = np.stack([c + s * ax[:, :, k] for k in range(3) for s in (1, -1)], 1)[ok]; col = col[ok]
    F = np.array([[0, 2, 4], [2, 1, 4], [1, 3, 4], [3, 0, 4], [2, 0, 5], [1, 2, 5], [3, 1, 5], [0, 3, 5]]); k = len(vs)
    buf = np.zeros((k * 6), [('p', '<f4', 3), ('c', 'u1', 4)]); buf['p'] = vs.reshape(-1, 3)
    shade = np.array([1, .9, 1.06, .8, 1, .92])[None, :, None]; buf['c'][:, :3] = (np.clip(col[:, None] * shade, 0, 1) * 255).reshape(-1, 3); buf['c'][:, 3] = 255
    idx = (F[None] + np.arange(k)[:, None, None] * 6).astype('<i4')
    with open(A + f'garden/{t}.bin', 'wb') as f: f.write(struct.pack('<II', k * 6, idx.size) + buf.tobytes() + idx.tobytes())
    print(t, k, 'blobs', vs.reshape(-1, 3).min(0).round(2), vs.reshape(-1, 3).max(0).round(2))
