#!/usr/bin/env python3
"""把花园的两份高斯粒子（bird + creekbrush）合并成一份、剔除坏粒子并精简，供真机使用。
用法：python3 tools/build_garden_merged.py [粒子数=1300000] [球谐阶数=1] [输出文件]
 - 重叠的两个高斯实体会互相画成黑色剪影 -> 合成一个实体（只排一次序）；
 - 去掉 >3 m 的坏粒子（最大 230 m）、几乎透明的、离花园很远的；其余按"从可到达位置看过去的可见贡献"排序保留。
除位置整体平移外各字段按字节原样保留。源文件只读。"""
import gzip, json, os, struct, sys
import numpy as np
R = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'); G = R + '/garden-src/'
ORIGIN = np.array([14.0, 1.0, -10.0])        # 花园 Y-up，写进 blocks.json 的 offset

def read(p):
    b = gzip.open(p).read(); mg, ver, n, sh, fb, fl, _ = struct.unpack('<IIIBBBB', b[:16]); assert ver == 2 and fb == 12, (ver, fb)
    o = 16; out = {}
    for k, w in (('pos', 9), ('a', 1), ('col', 3), ('sc', 3), ('rot', 3), ('sh', {0: 0, 1: 9, 2: 24, 3: 45}[sh])):
        out[k] = np.frombuffer(b, np.uint8, n * w, o).reshape(n, w); o += n * w
    q = out['pos'].reshape(n, 3, 3).astype(np.int32); v = q[..., 0] | q[..., 1] << 8 | q[..., 2] << 16
    out['p'] = np.where(v & 0x800000, v - 0x1000000, v) / 4096.0; out['flags'] = fl
    return out

def garden():
    """返回合并后的字段；p 为花园 Y-up 坐标（x, y 上, z）"""
    parts = []
    for f, off in (('bird', (4.1, 1.3, -4.2)), ('creekbrush', (21.8, 1.0, -14.9))):
        d = read(G + f + '.spz'); d['p'] = d['p'] * (1, -1, -1) + off; parts.append(d)
    m = {k: np.concatenate([d[k] for d in parts]) for k in ('p', 'a', 'col', 'sc', 'rot', 'sh')}; m['flags'] = parts[0]['flags']
    return m

def props(m):
    al = m['a'][:, 0] / 255.; sc = np.exp(m['sc'] / 16. - 10)
    rgb = np.clip((m['col'] / 255. - .5) / .15 * .2820948 + .5, 0, 1)
    s = np.sort(sc, 1); return al, s[:, 2], s[:, 1] * s[:, 2], rgb

ORIG = '/Users/zhansitong/Claude Code/pico spacial/handoff_2026-12-03/spatial/'     # 精简前的原始导出（只读，共 447 万）

def full():
    """现用粒子 + 从 12-03 原始导出里找回的粒子。返回合并字段，new 标记找回的部分。"""
    from scipy.spatial import cKDTree
    cur = garden(); cur['new'] = np.zeros(len(cur['p']), bool); n0 = len(cur['p']); T = cKDTree(cur['p'])
    tour = np.array(json.load(open(R + '/app/src/main/assets/garden/blocks.json'))['tour']); removed = cKDTree(np.load(G + 'removed.npy'))
    cut = np.percentile(cur['p'], [.2, 99.8], axis=0) + [[-1, -.5, -1], [1, 1, 1]]
    parts = [cur]
    for f in ('01_Bird_garden', '03_Creek_garden', 'Brush_Splat_15000'):
        d = read(ORIG + f + '.spz'); p = d['p']; n = len(p); r = d['rot'] / 127.5 - 1; w = np.sqrt(np.clip(1 - (r ** 2).sum(1), 0, 1))
        if 'Bird' in f:                                  # 鸟园后来绕竖轴转 3 度并平移（由 27 万对相同粒子反推，误差 < 0.1 mm）
            c, s = .99863, .05234; p = p @ np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]]).T + [2.2103, 0, -5.376]
            h = np.radians(1.5); qw, qy = np.cos(h), np.sin(h); x, y, z = r.T
            w, r = qw * w - qy * y, np.stack([qw * x + qy * z, qw * y + qy * w, qw * z - qy * x], 1)
        x, y, z = r.T; w, r = -x, np.stack([w, -z, y], 1); r = r * np.where(w < 0, -1, 1)[:, None]      # 原始文件是 Y-up，现用文件是 RDF：左乘绕 x 轴 180 度
        sh = np.full((n, 45), 128, np.uint8)
        if d['sh'].shape[1]:
            v = d['sh'][:, :9].astype(np.int16) - 128; v[:, :6] *= -1; sh[:, :9] = np.clip(v + 128, 0, 255)
        dist, idx = T.query(p, distance_upper_bound=.004); same = np.isfinite(dist)
        # 有意删除过的（备份在 .blend 的 Removed 集合）、走道上方清理过的、园子范围外的，都不找回
        gone = np.isfinite(removed.query(p, distance_upper_bound=.004)[0])
        near = cKDTree(tour[:, :2]).query(np.c_[p[:, 0], -p[:, 2]])[0] < .75
        keep = ~same & ~gone & ~(near & (p[:, 1] > .12) & (p[:, 1] < 2.0)) & (p > cut[0]).all(1) & (p < cut[1]).all(1)
        q = dict(p=p[keep], a=d['a'][keep], col=d['col'][keep], sc=d['sc'][keep], rot=np.clip(np.round(r[keep] * 127.5 + 127.5), 0, 255).astype(np.uint8), sh=sh[keep], new=np.ones(keep.sum(), bool))
        k = np.flatnonzero(same)[:200000]; j = idx[k]
        print(f, n, '已有', same.sum(), '有意删除', gone.sum(), '找回', keep.sum(), '| 校验 旋转差', np.median(np.abs(np.clip(np.round(r[k] * 127.5 + 127.5), 0, 255) - cur['rot'][j].astype(int))), '球谐差', np.median(np.abs(sh[k][:, :9].astype(int) - cur['sh'][j][:, :9])))
        parts.append(q)
    m = {k: np.concatenate([d[k] for d in parts]) for k in ('p', 'a', 'col', 'sc', 'rot', 'sh', 'new')}; m['flags'] = cur['flags']
    return m

if __name__ == '__main__':
    N = int(sys.argv[1]) if len(sys.argv) > 1 else 1300000; D = int(sys.argv[2]) if len(sys.argv) > 2 else 1
    out = sys.argv[3] if len(sys.argv) > 3 else R + '/app/src/main/assets/garden/garden.spz'
    m = full(); p = m['p']; al, big, area, rgb = props(m)
    tour = np.array(json.load(open(R + '/app/src/main/assets/garden/blocks.json'))['tour'])
    cams = np.concatenate([np.c_[tour[:, 0], tour[:, 2] + .6, -tour[:, 1]][::2],
                           [[x, .7, -y] for x in range(11, 31, 3) for y in range(1, 20, 3)]])
    d = np.full(len(p), 1e9)
    for c in cams: d = np.minimum(d, np.linalg.norm(p - c, axis=1))
    ok = (big < 3) & (al > .06) & (d < 32) & (p[:, 1] > -3) & (p[:, 1] < 22)
    score = np.where(ok, al * area / np.maximum(d, .8) ** 2, -1)
    keep = np.sort(np.argsort(-score)[:min(N, int(ok.sum()))])
    print('其中找回的', int(m['new'][keep].sum())); print('total', len(p), 'valid', int(ok.sum()), 'keep', len(keep), 'fill kept %.3f' % (score[keep].sum() / score[ok].sum()))
    q = np.round((p[keep] - ORIGIN) * (1, -1, -1) * 4096).astype(np.int32) & 0xFFFFFF
    pos = np.stack([q & 255, q >> 8 & 255, q >> 16 & 255], 2).astype(np.uint8)
    body = struct.pack('<IIIBBBB', 0x5053474e, 2, len(keep), D, 12, m['flags'], 0) + pos.tobytes()
    for k in ('a', 'col', 'sc', 'rot'): body += m[k][keep].tobytes()
    if D: body += m['sh'][keep][:, :{1: 9, 2: 24, 3: 45}[D]].tobytes()
    with open(out, 'wb') as f: f.write(gzip.compress(body, 6))
    print(out, round(os.path.getsize(out) / 1e6, 1), 'MB')
