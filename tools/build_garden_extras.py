#!/usr/bin/env python3
"""由合并后的花园数据生成：开场粒子（入口视野里的粒子 + 小径/灯笼/花丛/小船等模型的采样点）、
天光穹顶贴图、两件高斯垃圾的网格版（避免多个高斯实体叠加出黑影）。用法：python3 tools/build_garden_extras.py [粒子数]"""
import sys, json
from build_garden_merged import *
from PIL import Image
A = R + '/app/src/main/assets/'; rng = np.random.default_rng(7)
N = int(sys.argv[1]) if len(sys.argv) > 1 else 220000
eye = np.array([4.75, .65, -.9])
# ---- 开场粒子 ----
m = garden(); p = m['p']; al, big, area, rgb = props(m)
v = p - eye; d = np.linalg.norm(v, axis=1); cosv = -v[:, 2] / np.maximum(d, 1e-3)
w = np.where((big < .6) & (al > .3) & (d > .9) & (d < 24) & (cosv > -.1), al * np.sqrt(area) / np.maximum(d, 1.5) ** 1.5, 0)
nm = int(N * .35); i = rng.choice(len(p), N - nm, replace=False, p=w / w.sum())
P = [p[i]]; C = [rgb[i]]
M = np.load(R + '/garden-src/mesh_pts.npz')
share = {'Clusters_of_leaves_on_the_creek_surface': .34, 'Dock_branch_decking': .16, 'Flower_bank_foliage_fine_vein_318': .13, 'Boat_central_vein': .12,
         'Nepenthes_lantern_4': .09, 'Wildflower_pollen_heart_044': .08, 'Wild_daisies_and_layered_stems__trimmed_12_07__002': .08}
for k, s in share.items():
    q = M[k]; q = np.c_[q[:, 0], q[:, 2], -q[:, 1], q[:, 3:]]; dd = np.linalg.norm(q[:, :3] - eye, axis=1)
    ww = 1 / np.maximum(dd, 1.5) ** 1.2; j = rng.choice(len(q), min(len(q), int(nm * s)), replace=False, p=ww / ww.sum()); P.append(q[j, :3]); C.append(q[j, 3:])
P = np.concatenate(P); C = np.clip(np.concatenate(C) * 1.35 + .06, 0, 1); n = len(P); d = np.linalg.norm(P - eye, axis=1)
# 散开时的位置：沿各自方向前后拉开（0.35～2.3 倍距离），形成纵深；太近的推到 0.7 m 外
v = P - eye; r = np.clip(d * rng.uniform(.35, 2.3, n), .7, 16); u = v / np.maximum(d, 1e-3)[:, None] * .55 + rng.normal(0, 1, (n, 3)) * [.5, .42, .5] + [0, .12, 0]; u /= np.linalg.norm(u, axis=1)[:, None]
start = eye + u * r[:, None]; start[:, 1] = np.where(start[:, 1] < -.3, -.3 + rng.random(n) ** 2 * 2.2, start[:, 1])
delay = np.clip((np.clip(d, 1, 16) - 1) / 15 * .5 + rng.random(n) * .1, 0, .6)     # 由近到远依次成形
np.c_[P, start, C, delay].astype('<f4').tofile(A + 'intro/entry_particles.bin'); print('particles', n)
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
