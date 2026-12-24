// 花园点云精简：按"从能走到的地方看过去有多显眼"挑出最重要的 KEEP 个，去掉球谐，写成 garden.spz
// 同时把行走地图压成 walkmap.bin（高度 int16 毫米 + 标志位），并导出一份给开场粒子用的抽样点
import fs from 'node:fs'; import zlib from 'node:zlib'; import { fileURLToPath } from 'node:url';
const A = fileURLToPath(new URL('../../app/src/main/assets/', import.meta.url)), OUT = fileURLToPath(new URL('../public/garden/', import.meta.url));
const KEEP = +(process.env.KEEP || 480000);
const OFF = [14, 1, -10];
// ---- 行走地图 ----
const w = fs.readFileSync(A + 'garden/walkmap.bin'); let o = 4;
const nx = w.readInt32LE(o), ny = w.readInt32LE(o + 4), x0 = w.readFloatLE(o + 8), y0 = w.readFloatLE(o + 12), cell = w.readFloatLE(o + 16); o += 20;
const hs = new Float32Array(nx * ny), fl = w.subarray(o + nx * ny * 4, o + nx * ny * 5);
for (let i = 0; i < nx * ny; i++) hs[i] = w.readFloatLE(o + i * 4);
{ const b = Buffer.alloc(20 + nx * ny * 3); b.writeInt32LE(nx, 0); b.writeInt32LE(ny, 4); b.writeFloatLE(x0, 8); b.writeFloatLE(y0, 12); b.writeFloatLE(cell, 16);
  for (let i = 0; i < nx * ny; i++) b.writeInt16LE(Number.isNaN(hs[i]) ? -32768 : Math.max(-32000, Math.min(32000, Math.round(hs[i] * 1000))), 20 + i * 2);
  fl.copy(b, 20 + nx * ny * 2); fs.writeFileSync(OUT + 'walkmap.bin', b); }
console.log('walkmap', nx, ny, x0, y0, cell);
// ---- 读 spz v2 ----
const z = zlib.gunzipSync(fs.readFileSync(A + 'garden/garden.spz')), n = z.readUInt32LE(8), frac = z[13]; let p = 16;
const pos = z.subarray(p, p += n * 9), al = z.subarray(p, p += n), col = z.subarray(p, p += n * 3), sc = z.subarray(p, p += n * 3), rot = z.subarray(p, p += n * 3);
const i24 = i => { const v = pos[i] | pos[i + 1] << 8 | pos[i + 2] << 16; return (v & 0x800000 ? v - 0x1000000 : v) / (1 << frac); };
const P = new Float32Array(n * 3); for (let i = 0; i < n * 3; i++) P[i] = i24(i * 3);
const mm = [0, 1, 2].map(a => { let lo = 1e9, hi = -1e9; for (let i = 0; i < n; i++) { const v = P[i * 3 + a]; if (v < lo) lo = v; if (v > hi) hi = v; } return [lo, hi]; }); console.log('range', mm);
// 判断坐标朝向：与行走地图的地面高度比对（SY = 上方向的符号，SZ = 前后方向的符号）
const at = (gx, gy) => { const i = Math.round((gx - x0) / cell), j = Math.round((gy - y0) / cell); return i >= 0 && j >= 0 && i < nx && j < ny ? j * nx + i : -1; };
let best = null;
for (const sy of [1, -1]) for (const sz of [1, -1]) { let hit = 0;
  for (let i = 0; i < n; i += 7) { const k = at(P[i * 3] + OFF[0], -(P[i * 3 + 2] * sz + OFF[2])); if (k >= 0 && fl[k] & 1 && Math.abs(P[i * 3 + 1] * sy + OFF[1] - hs[k]) < .06) hit++; }
  console.log('sign', sy, sz, hit); if (!best || hit > best[2]) best = [sy, sz, hit]; }
const [SY, SZ] = best;
// ---- 采样能到达的位置（陆地 + 水面），网格化求最近距离 ----
const spots = []; for (let j = 0; j < ny; j += 6) for (let i = 0; i < nx; i += 6) { const k = j * nx + i; if (fl[k] & 3) spots.push([x0 + i * cell, (Number.isNaN(hs[k]) ? 0 : hs[k]) + .7, -(y0 + j * cell)]); }
console.log('spots', spots.length);
const G = .5, cache = new Map(), near = (x, y, zz) => { const key = Math.round(x / G) + ',' + Math.round(y / G) + ',' + Math.round(zz / G); let d = cache.get(key); if (d === undefined) { d = 1e9; for (const s of spots) { const q = (s[0] - x) ** 2 + (s[1] - y) ** 2 + (s[2] - zz) ** 2; if (q < d) d = q; } cache.set(key, d); } return Math.max(.6, d); };
const W = new Float64Array(n);
for (let i = 0; i < n; i++) { const e = [0, 1, 2].map(a => Math.exp(sc[i * 3 + a] / 16 - 10)).sort((a, b) => b - a), a = al[i] / 255;
  W[i] = a < .03 ? 0 : a * Math.pow(e[0] * Math.max(e[1], e[0] * .15), .8) / Math.pow(near(P[i * 3] + OFF[0], P[i * 3 + 1] * SY + OFF[1], P[i * 3 + 2] * SZ + OFF[2]), .8); }
// 带一点随机的重要度抽样：保住大的，小的按比例留下并放大补偿，避免细碎处变成空洞
const sorted = Float64Array.from(W).sort().reverse(); let lo = 0, hi = sorted[0]; for (let it = 0; it < 60; it++) { const T = (lo + hi) / 2; let s = 0; for (let i = 0; i < n; i++) s += Math.min(1, W[i] / T); if (s > KEEP) lo = T; else hi = T; }
let seed = 7; const rnd = () => { seed |= 0; seed = seed + 0x6D2B79F5 | 0; let t = Math.imul(seed ^ seed >>> 15, 1 | seed); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; };
const keep = [], boost = []; for (let i = 0; i < n; i++) { const pr = Math.min(1, W[i] / hi); if (rnd() < pr) { keep.push(i); boost.push(Math.min(.42, -.5 * Math.log(pr) * .6)); } }
// 按空间排序（Morton），压缩率更好
const mort = i => { let r = 0n; const q = [0, 1, 2].map(a => Math.floor((P[i * 3 + a] - mm[a][0]) / (mm[a][1] - mm[a][0]) * 1023)); let v = 0; for (let b = 9; b >= 0; b--) v = v * 8 + ((q[0] >> b & 1) << 2 | (q[1] >> b & 1) << 1 | (q[2] >> b & 1)); return v; };
const ord = keep.map((k, j) => [mort(k), k, boost[j]]).sort((a, b) => a[0] - b[0]), m = ord.length;
const out = Buffer.alloc(16 + m * 19); z.copy(out, 0, 0, 16); out.writeUInt32LE(m, 8); out[12] = 0; let q = 16;
for (const [, k] of ord) { pos.copy(out, q, k * 9, k * 9 + 9); q += 9; } for (const [, k] of ord) out[q++] = al[k];
for (const [, k] of ord) { col.copy(out, q, k * 3, k * 3 + 3); q += 3; }
for (const [, k, b] of ord) for (let a = 0; a < 3; a++) out[q++] = Math.min(255, Math.round(sc[k * 3 + a] + b * 16));
for (const [, k] of ord) { rot.copy(out, q, k * 3, k * 3 + 3); q += 3; }
const gz = zlib.gzipSync(out, { level: 9 }); fs.writeFileSync(OUT + 'garden.spz', gz); console.log('splats', n, '->', m, (gz.length / 1e6).toFixed(1) + ' MB');
// ---- 开场粒子：从原来的 43 万点里抽 7 万（目标 xyz、起点 xyz 半精度→int16 厘米/毫米、颜色、延迟）----
const ib = fs.readFileSync(A + 'intro/entry_particles.bin'), N0 = ib.length / 40, M = 70000, ob = Buffer.alloc(M * 16);
for (let i = 0; i < M; i++) { const s = Math.floor(i * N0 / M) * 40; for (let a = 0; a < 6; a++) ob.writeInt16LE(Math.max(-32767, Math.min(32767, Math.round(ib.readFloatLE(s + a * 4) * 500))), i * 16 + a * 2); for (let a = 0; a < 3; a++) ob[i * 16 + 12 + a] = Math.max(0, Math.min(255, ib.readFloatLE(s + 24 + a * 4) * 255)); ob[i * 16 + 15] = Math.max(0, Math.min(255, ib.readFloatLE(s + 36) * 255)); }
fs.writeFileSync(OUT + 'intro.bin', ob);
