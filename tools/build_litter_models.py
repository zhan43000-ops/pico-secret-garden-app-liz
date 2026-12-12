#!/usr/bin/env python3
"""码头岸边的塑料盒（trash01）和塑料瓶（trash02）：程序建模，光照烘焙到顶点色。
原来由高斯粒子转换（瓶子只有 179 个粒子），近看是一片白点。输出格式见 PaintedMesh.kt。
用法：python3 tools/build_litter_models.py（只需 numpy）"""
import os, struct
import numpy as np
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/assets/garden/')
L = np.array([.35, .85, .40]); L /= np.linalg.norm(L)
H = L + np.array([0, .75, .66]); H /= np.linalg.norm(H)


def grid(P, C, close=True):
    """P (m, n, 3) 的曲面，n 方向首尾相接"""
    m, n = P.shape[:2]; i, j = np.mgrid[0:m - 1, 0:n if close else n - 1]; k = (j + 1) % n
    a, b, c, d = i * n + j, i * n + k, (i + 1) * n + j, (i + 1) * n + k
    return P.reshape(-1, 3), np.broadcast_to(C, P.shape).reshape(-1, 3), np.concatenate([np.stack([a, c, b], -1).reshape(-1, 3), np.stack([b, c, d], -1).reshape(-1, 3)])


def shade(part, out=None, gloss=.5):
    """平滑法线 + 天光 / 地面反光 + 高光。out：外侧参考点函数，保证法线朝外"""
    v, c, f = part; n = np.zeros_like(v); t = v[f]; fn = np.cross(t[:, 1] - t[:, 0], t[:, 2] - t[:, 0])
    for k in range(3): np.add.at(n, f[:, k], fn)
    n /= np.linalg.norm(n, axis=1)[:, None] + 1e-9
    if out is not None:
        s = np.sign((n * out(v)).sum(1)); n *= np.where(s == 0, 1, s)[:, None]
    d = np.clip(n @ L, 0, 1)[:, None]; sky = (.5 + .5 * n[:, 1])[:, None]
    lit = c * (.40 + .22 * sky + .45 * d) + np.array([.02, .05, .02]) * (1 - sky) + gloss * np.clip(n @ H, 0, 1)[:, None] ** 28
    return v, np.clip(lit, 0, 1), f


def join(parts):
    V, C, F, k = [], [], [], 0
    for v, c, f in parts: V.append(v); C.append(c); F.append(f + k); k += len(v)
    return np.concatenate(V), np.concatenate(C), np.concatenate(F)


def rot(axis, deg):
    a = np.radians(deg); c, s = np.cos(a), np.sin(a)
    return {'x': np.array([[1, 0, 0], [0, c, -s], [0, s, c]]), 'y': np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]]), 'z': np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]])}[axis]


def save(name, parts):
    v, c, f = join(parts); buf = np.zeros(len(v), [('p', '<f4', 3), ('c', 'u1', 4)])
    buf['p'] = v; buf['c'][:, :3] = np.round(np.clip(c, 0, 1) ** 2.0 * 255); buf['c'][:, 3] = 255      # SDK 把顶点色当线性值
    with open(OUT + name, 'wb') as o: o.write(struct.pack('<II', len(v), f.size) + buf.tobytes() + f.astype('<i4').tobytes())
    print(name, len(v), 'verts', len(f), 'tris', v.min(0).round(2), v.max(0).round(2))


# ---------- 塑料瓶：沿 x 轴旋转体，瓶盖在 +x ----------
def bottle(R, at):
    N = 96; th = np.linspace(0, 2 * np.pi, N, endpoint=False); Ln, Rd = .72, .112
    def lathe(xs, rs, col, wob=None):
        xs, rs = np.array(xs, float), np.array(rs, float); r = rs[:, None] * (1 + (wob if wob is not None else 0))
        P = np.stack([np.broadcast_to(xs[:, None], (len(xs), N)), r * np.cos(th), r * np.sin(th)], -1)
        col = np.asarray(col, float); col = col[:, None, :] if col.ndim == 2 else col
        v, c, f = grid(P, col); v = v @ R.T + at; ax = R @ np.array([1., 0, 0])
        def out(p): q = p - at; return q - (q @ ax)[:, None] * ax + 1e-4 * np.sign(q @ ax)[:, None] * ax
        return v, c, f, out
    clear = np.array([.70, .88, .92]); deep = np.array([.40, .63, .70]); parts = []
    def add(p, g): parts.append(shade(p[:3], p[3], g))
    u = np.linspace(0, 1, 150); x = -Ln / 2 + u * Ln * .86
    # 轮廓：瓶底圆角 → 凹槽 → 标签 → 凹槽 → 瓶肩 → 瓶颈
    r = np.interp(u, [0, .02, .05, .10, .70, .78, .86, .92, 1], [.72, .88, .97, 1, 1, .90, .62, .36, .34]) * Rd
    groove = sum(np.exp(-((u - g) / .011) ** 2) for g in (.14, .20, .60, .66)); r *= 1 - .085 * groove
    col = clear + (deep - clear) * np.clip(groove * .9 + .75 * np.exp(-((u - .02) / .03) ** 2) + .5 * np.exp(-((u - .9) / .05) ** 2), 0, 1)[:, None]
    feet = (.10 * np.clip(1 - u / .07, 0, 1))[:, None] * np.cos(5 * th)[None]
    dent = (-.16 * np.exp(-((u - .42) / .10) ** 2))[:, None] * np.exp(-((th - 1.15) / .55) ** 2)[None]        # 捏瘪的一块
    add(lathe(x, r, col, feet + dent), .6)
    add(lathe([x[0], x[0] + .012], [.0005, r[0]], [deep * .75, deep]), .2)
    # 标签：蓝底、白色波浪带、黄色小圆点
    k = np.linspace(.245, .555, 130); lx = -Ln / 2 + k * Ln * .86; w = (k - .4) / .155
    wave = w[:, None] - .28 * np.sin(th * 3)[None]; C = np.where((wave > 0)[..., None], [.16, .50, .78], [.24, .68, .62]); e = np.clip((.23 - np.abs(wave)) / .06, 0, 1)[..., None]; C = C * (1 - e) + np.array([.97, .97, .93]) * e
    dd = np.hypot((np.mod(th * 6 + np.pi, 2 * np.pi) - np.pi)[None] / 6 * Rd, (w[:, None] - .74) * .155 * Ln * .86); e = np.clip((.011 - dd) / .003, 0, 1)[..., None]; C = C * (1 - e) + np.array([.98, .80, .30]) * e
    C = np.where((np.abs(w) > .94)[:, None, None], [.95, .95, .90], C)
    P = np.full((130, N), Rd * 1.018) * (1 + (-.16 * np.exp(-((k - .42) / .10) ** 2))[:, None] * np.exp(-((th - 1.15) / .55) ** 2)[None])
    Q = np.stack([np.broadcast_to(lx[:, None], P.shape), P * np.cos(th), P * np.sin(th)], -1); v, c, f = grid(Q, C); ax = R @ np.array([1., 0, 0])
    parts.append(shade((v @ R.T + at, c, f), lambda p: (p - at) - ((p - at) @ ax)[:, None] * ax, .3))
    # 颈环 + 竖纹瓶盖
    nx = x[-1]; nr = r[-1]
    add(lathe([nx - .012, nx - .010, nx + .002, nx + .004], [nr, nr * 1.38, nr * 1.38, nr], [.85, .95, .97]), .5)
    cap = np.array([.93, .36, .22]); ribs = np.array([0, 1, 1, 1, .3, 0])[:, None] * .05 * np.sign(np.cos(24 * th))[None]
    add(lathe(nx + np.array([.006, .008, .030, .058, .066, .067]), np.array([1.30, 1.42, 1.42, 1.40, 1.22, .01]) * nr, np.stack([cap * .7, cap, cap, cap, cap * 1.08, cap * 1.1]), ribs), .4)
    return parts


# ---------- 塑料餐盒：圆角长方形，棱纹侧壁，半开的盖子 ----------
def box(R, at, w=.98, d=.72, h=.28):
    N = 160; t = np.linspace(0, 2 * np.pi, N, endpoint=False)
    c_, s_ = np.cos(t), np.sin(t); k = 5.; q = (np.abs(c_) ** k + np.abs(s_) ** k) ** (-1 / k); ux, uz = q * c_, q * s_       # 超椭圆 = 圆角矩形
    def loop(sw, y): return np.stack([ux * (w / 2 - sw), np.full(N, y), uz * (d / 2 - sw)], -1)
    body = np.array([.80, .90, .88]); dark = np.array([.50, .65, .64]); rim = np.array([.97, .98, .95]); parts = []
    place = lambda p: p @ R.T + at
    def add(rows, col, outward, gloss, T=lambda p: p, cen=np.zeros(3)):
        P = np.stack(rows); v, c, f = grid(P, np.asarray(col, float)); v = place(T(v)); o = place(T(cen[None]))[0]
        parts.append(shade((v, c, f), lambda p: (p - o) * outward, gloss))
    rib = .5 + .5 * np.sign(np.cos(t * 28)); ys = np.linspace(0, 1, 9)
    def wall(inset, inner):
        rows, cols = [], []
        for y in ys:
            sw = .075 * (1 - y) + inset + (.010 * rib if .12 < y < .85 else 0 * rib); rows.append(np.stack([ux * (w / 2 - sw), np.full(N, -h / 2 + y * h), uz * (d / 2 - sw)], -1))
            cols.append((body * (.80 + .20 * y))[None] * (1 - .16 * (rib if .12 < y < .85 else 0 * rib))[:, None] * (.90 if inner else 1))
        return rows, np.stack(cols)
    mid = np.array([0., 0, 0]); add(*wall(0, False), 1, .35, cen=mid); add(*wall(.012, True), -1, .15, cen=np.array([0, h, 0]))
    floor = [np.stack([ux * (w / 2 - .087) * s, np.full(N, -h / 2 + .010 + (.010 if .55 < s < .75 else 0)), uz * (d / 2 - .087) * s], -1) for s in (1, .8, .75, .7, .55, .5, .25, .001)]
    add(floor, np.stack([np.tile(dark * a, (N, 1)) for a in (.9, 1.05, 1.2, 1.2, 1.05, 1, 1, 1)]), -1, .1, cen=np.array([0, -h * 3, 0]) * -1)
    add([loop(.078, -h / 2), loop(.20, -h / 2 - .001)][::-1], dark * .8, 1, 0)
    # 外翻的边沿
    y0 = h / 2; add([loop(.014, y0 - .004), loop(.010, y0 + .012), loop(-.018, y0 + .014), loop(-.034, y0 + .006), loop(-.034, y0 - .012), loop(-.004, y0 - .014)], rim, 1, .4)
    # 盖子：铰接在 -z 长边，掀开后微微后仰
    hinge = np.array([0, y0 + .014, -d / 2 - .02]); A = rot('x', -128)
    T = lambda p: (p - [0, 0, -d / 2 - .02]) @ A.T + hinge
    lid = np.array([.86, .95, .95])
    prof = [(-.034, .0), (-.034, .014), (-.004, .016), (.010, .050), (.030, .060)]
    top = [loop(a, b) for a, b in prof] + [np.stack([ux * (w / 2 - .03) * s, np.full(N, y), uz * (d / 2 - .03) * s], -1) for s, y in ((.86, .060), (.82, .050), (.5, .050), (.001, .050))]
    col = np.stack([np.tile(x, (N, 1)) for x in (rim, rim, lid * .86, lid * .92, rim, lid, lid * .78, lid * .9, lid * .9)])
    add(top, col, 1, .35, T, np.array([0, -.5, 0]))
    inner = [p - np.array([0, .007, 0]) for p in top]; add(inner, col * 1.18 + .06, -1, .1, T, np.array([0, .6, 0]))
    return parts


if __name__ == '__main__':
    save('trash01.bin', box(rot('y', 62) @ rot('z', 5) @ rot('x', 4), np.array([0., -.02, 0.])))
    # 瓶身方向沿用原来粒子的主轴：水平约 -45 度，瓶口略微翘起
    save('trash02.bin', bottle(rot('y', -47) @ rot('z', -9) @ rot('x', -25), np.array([0., .0, 0.])))
