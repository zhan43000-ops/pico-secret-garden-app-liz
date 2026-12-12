#!/usr/bin/env python3
"""把花园的两份高斯粒子（bird + creekbrush）合并成一份、剔除坏粒子并精简，供真机使用。
用法：python3 tools/build_garden_merged.py [粒子数=900000] [球谐阶数=1] [输出文件]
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

if __name__ == '__main__':
    N = int(sys.argv[1]) if len(sys.argv) > 1 else 900000; D = int(sys.argv[2]) if len(sys.argv) > 2 else 1
    out = sys.argv[3] if len(sys.argv) > 3 else R + '/app/src/main/assets/garden/garden.spz'
    m = garden(); p = m['p']; al, big, area, rgb = props(m)
    tour = np.array(json.load(open(R + '/app/src/main/assets/garden/blocks.json'))['tour'])
    cams = np.concatenate([np.c_[tour[:, 0], tour[:, 2] + .6, -tour[:, 1]][::2],
                           [[x, .7, -y] for x in range(11, 31, 3) for y in range(1, 20, 3)]])
    d = np.full(len(p), 1e9)
    for c in cams: d = np.minimum(d, np.linalg.norm(p - c, axis=1))
    ok = (big < 3) & (al > .06) & (d < 32) & (p[:, 1] > -3) & (p[:, 1] < 22)
    score = np.where(ok, al * area / np.maximum(d, .8) ** 2, -1)
    keep = np.sort(np.argsort(-score)[:min(N, int(ok.sum()))])
    print('total', len(p), 'valid', int(ok.sum()), 'keep', len(keep), 'fill kept %.3f' % (score[keep].sum() / score[ok].sum()))
    q = np.round((p[keep] - ORIGIN) * (1, -1, -1) * 4096).astype(np.int32) & 0xFFFFFF
    pos = np.stack([q & 255, q >> 8 & 255, q >> 16 & 255], 2).astype(np.uint8)
    body = struct.pack('<IIIBBBB', 0x5053474e, 2, len(keep), D, 12, m['flags'], 0) + pos.tobytes()
    for k in ('a', 'col', 'sc', 'rot'): body += m[k][keep].tobytes()
    if D: body += m['sh'][keep][:, :{1: 9, 2: 24, 3: 45}[D]].tobytes()
    with open(out, 'wb') as f: f.write(gzip.compress(body, 6))
    print(out, round(os.path.getsize(out) / 1e6, 1), 'MB')
