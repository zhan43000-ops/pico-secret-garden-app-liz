// 花的生成：移植自 design/flower-bloom（与头显版 BloomShape.kt 同一套形状和时间轴）
import * as THREE from 'three';
// ---------- 小工具 ----------
export const clamp01 = x => Math.min(1, Math.max(0, x));
export const smooth = x => { x = clamp01(x); return x * x * (3 - 2 * x); };
export const smoother = x => { x = clamp01(x); return x * x * x * (x * (x * 6 - 15) + 10); };
export const easeBack = x => { x = clamp01(x); const c1 = 1.6, c3 = c1 + 1; return 1 + c3 * (x - 1) ** 3 + c1 * (x - 1) ** 2; };
export const lerp = (a, b, t) => a + (b - a) * t;
export const hex = c => [(c >> 16 & 255) / 255, (c >> 8 & 255) / 255, (c & 255) / 255];
export const mix3 = (a, b, t) => [lerp(a[0], b[0], t), lerp(a[1], b[1], t), lerp(a[2], b[2], t)];
const scale3 = (a, k) => [a[0] * k, a[1] * k, a[2] * k];
const add = (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
const sub = (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
const len = a => Math.hypot(a[0], a[1], a[2]);
const norm = a => { const l = len(a) || 1; return [a[0] / l, a[1] / l, a[2] / l]; };
const cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
export function rng(s) { return () => { s |= 0; s = s + 0x6D2B79F5 | 0; let t = Math.imul(s ^ s >>> 15, 1 | s); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }
function bez(c, s) { const u = 1 - s; return [0, 1, 2].map(i => u * u * u * c[0][i] + 3 * u * u * s * c[1][i] + 3 * u * s * s * c[2][i] + s * s * s * c[3][i]); }
function bezT(c, s) { const u = 1 - s; return norm([0, 1, 2].map(i => 3 * u * u * (c[1][i] - c[0][i]) + 6 * u * s * (c[2][i] - c[1][i]) + 3 * s * s * (c[3][i] - c[2][i]))); }

// ---------- 七种花 ----------
// len 花瓣长（米），width 宽/长，open 盛开角（弧度，0=水平），curl 瓣尖外卷，cup 横向兜起，ruffle 波浪边，notch 瓣尖凹口，tip 瓣形（大=圆，小=尖）
export const SP = [
  { name: '粉色重瓣芍药', per: 5, layers: 3, len: .085, width: .95, open: .62, curl: .55, cup: .5, ruffle: .010, rufF: 5, notch: .10, tip: 6, twist: .5, shrink: .32, rise: .62,
    edge: 0xFFC8E0, mid: 0xFF8CC0, base: 0xFFF0D6, heart: 0xFFD36A, eye: .75, stN: 14, stH: .20, stR: .10, fil: 0xFFF0B0, anther: 0xFFC83A, stem: .60 },
  { name: '黄色波斯菊', per: 8, layers: 1, len: .085, width: .44, open: .26, curl: .16, cup: .18, ruffle: .004, rufF: 4, notch: .22, tip: 7, twist: 0, shrink: 0, rise: 0,
    edge: 0xFFE466, mid: 0xFFD01C, base: 0xFF9A16, heart: 0xB8601A, eye: 1.7, stN: 26, stH: .08, stR: .12, fil: 0xE8A020, anther: 0xFFD21E, stem: .68 },
  { name: '紫色百合', per: 3, layers: 2, len: .115, width: .40, open: .22, curl: 1.5, cup: .38, ruffle: .006, rufF: 6, notch: 0, tip: 2.4, twist: .5, shrink: .05, rise: 0,
    edge: 0xD6B4FF, mid: 0xA978F2, base: 0xFFF4DA, heart: 0xF0A23A, eye: .45, stN: 6, stH: .85, stR: .32, fil: 0xEFE6C8, anther: 0xC2521E, antherL: 2.2, stem: .66 },
  { name: '橙色毛茛', per: 6, layers: 4, len: .072, width: .9, open: .80, curl: .20, cup: .6, ruffle: .004, rufF: 5, notch: .04, tip: 6, twist: .5, shrink: .34, rise: .70,
    edge: 0xFFBC66, mid: 0xFF8A2C, base: 0xFFDB8E, heart: 0x6E7A2A, eye: .6, stN: 0, stH: 0, stR: 0, stem: .58 },
  { name: '白色银莲', per: 6, layers: 1, len: .088, width: .78, open: .45, curl: .28, cup: .35, ruffle: .010, rufF: 5, notch: .05, tip: 6, twist: 0, shrink: 0, rise: 0,
    edge: 0xFFFFFF, mid: 0xFFF9F2, base: 0xEEE0FF, heart: 0x2E2648, eye: 1.25, stN: 30, stH: .15, stR: .19, fil: 0x3A3060, anther: 0x241C40, stem: .64 },
  { name: '红色虞美人', per: 4, layers: 1, len: .10, width: 1.1, open: .50, curl: .10, cup: .42, ruffle: .020, rufF: 9, notch: .02, tip: 6, twist: 0, shrink: 0, rise: 0, blotch: 0x2A1418,
    edge: 0xFF5C46, mid: 0xF2301E, base: 0xE0281A, heart: 0x9FB06A, eye: 1.0, stN: 36, stH: .13, stR: .22, fil: 0x2A1A20, anther: 0x1E1418, stem: .72 },
  { name: '蓝色桔梗', per: 5, layers: 1, len: .088, width: .80, open: .58, curl: .22, cup: .55, ruffle: .003, rufF: 4, notch: 0, tip: 2.6, twist: 0, shrink: 0, rise: 0,
    edge: 0x9CC0FF, mid: 0x5E86F0, base: 0xEAF0FF, heart: 0xF6F0C8, eye: .55, stN: 5, stH: .36, stR: .05, fil: 0xF4F0D8, anther: 0xFFF6D0, stem: .60 },
];
SP.forEach(s => { s.cEdge = hex(s.edge); s.cMid = hex(s.mid); s.cBase = hex(s.base); s.cHeart = hex(s.heart); });

// 时间轴（秒，速度 1×）
export const T = { growA: .45, growB: 2.9, bud: 2.55, gather: 2.65, bloom: 3.45, bloomLen: 1.8, side: 4.4, settle: 7.2 };

// ---------- 网格写入器：每帧按同样顺序写点，索引只在第一次建 ----------
class Writer {
  constructor() { this.p = []; this.c = []; this.uv = []; this.ix = []; this.first = true; }
  reset() { this.p.length = 0; this.c.length = 0; this.uv.length = 0; }
  get n() { return this.p.length / 3; }
  vert(q, c, u = .5, v = .02) { this.p.push(q[0], q[1], q[2]); this.c.push(c[0], c[1], c[2]); this.uv.push(u, v); }
  tri(a, b, c) { if (this.first) this.ix.push(a, b, c); }
  grid(o, nu, nv) { for (let j = 0; j < nv - 1; j++) for (let i = 0; i < nu - 1; i++) { const a = o + j * nu + i; this.tri(a, a + nu, a + 1); this.tri(a + 1, a + nu, a + nu + 1); } }
}

const GREEN_DARK = hex(0x4A7A2C), GREEN = hex(0x7DB04A), GREEN_LIGHT = hex(0xA8D06A), LEAF_EDGE = hex(0x5A9636);

function tube(W, pts, radius, colAt) {
  const S = 6, o = W.n, R = pts.length;
  for (let r = 0; r < R; r++) {
    const a = pts[Math.max(r - 1, 0)], b = pts[Math.min(r + 1, R - 1)];
    let t = sub(b, a); t = len(t) < 1e-7 ? [0, 1, 0] : norm(t);
    const ref = Math.abs(t[0]) > .9 ? [0, 0, 1] : [1, 0, 0];
    const s1 = norm(cross(t, ref)), s2 = cross(t, s1);
    for (let i = 0; i < S; i++) { const an = i / S * Math.PI * 2, c = Math.cos(an), s = Math.sin(an);
      W.vert(add(pts[r], scale3(add(scale3(s1, c), scale3(s2, s)), radius[r])), colAt(r / (R - 1), c)); }
  }
  for (let r = 0; r < R - 1; r++) for (let i = 0; i < S; i++) { const a = o + r * S + i, b = o + r * S + (i + 1) % S; W.tri(a, a + S, b); W.tri(b, a + S, b + S); }
}

// 叶子：从 at 沿 dir 伸出，年轻时卷成筒、立着，长大后舒展、拱起再垂下
function leaf(W, at, dir, L, Wd, g) {
  const nu = 5, nv = 10, o = W.n, up = [0, 1, 0], side = norm(cross(dir, up)), roll = 1 - g;
  const l = L * (.12 + .88 * g), w = Wd * (.35 + .65 * g);
  for (let j = 0; j < nv; j++) {
    const v = j / (nv - 1);
    const wv = w * Math.max(.06, Math.pow(Math.sin(Math.PI * Math.pow(v, .72)), .9));
    const fwd = l * v * (1 - .15 * v) * (.45 + .55 * g);
    const rise = l * (.62 * v - .80 * v * v) * (.55 + .45 * g) + roll * l * v * .9;
    for (let i = 0; i < nu; i++) {
      const u = i / (nu - 1) * 2 - 1, lift = .32 * Math.abs(u) * wv + roll * 1.7 * u * u * wv;
      const q = add(add(at, scale3(dir, fwd)), add(scale3(side, u * wv), scale3(up, rise + lift)));
      W.vert(q, scale3(mix3(LEAF_EDGE, GREEN_LIGHT, 1 - Math.abs(u)), .84 + .16 * v));
    }
  }
  W.grid(o, nu, nv);
}

// 一朵花头：花萼 + 花瓣 + 花心花蕊。局部坐标原点在花托，+Y 朝外；xf 把局部坐标换到植株坐标
function head(W, sp, bl, seed, xf) {
  const r = rng(seed);
  // 花萼：花苞时抱紧，开花后向下翻
  { const nu = 3, nv = 5, k = sp.len / .085;
    for (let i = 0; i < 5; i++) {
      const th = i / 5 * Math.PI * 2 + .3, ct = Math.cos(th), st = Math.sin(th), o = W.n;
      let rr = .005, y = -.003; const R = [], Y = [], A = [];
      for (let j = 0; j < nv; j++) { const v = j / (nv - 1), a = lerp(1.32, -.45, smooth(bl * 1.4)) - .25 * v * v;
        if (j) { const d = .028 * k / (nv - 1); rr += Math.cos(a) * d; y += Math.sin(a) * d; } R.push(rr); Y.push(y); A.push(a); }
      for (let j = 0; j < nv; j++) { const v = j / (nv - 1), w = .011 * k * Math.sin(Math.PI * Math.min(.95, .12 + v * .88));
        for (let ii = 0; ii < nu; ii++) { const u = ii / (nu - 1) * 2 - 1, s = u * w, off = .4 * w * u * u;
          const rx = R[j] - Math.sin(A[j]) * off, yy = Y[j] + Math.cos(A[j]) * off;
          W.vert(xf([rx * ct - s * st, yy, rx * st + s * ct]), mix3(GREEN_DARK, GREEN_LIGHT, v * .8)); } }
      W.grid(o, nu, nv);
    }
  }
  // 花瓣：外层先开，里层更小、更直立；每片自带一点随机
  const nu = 9, nv = 12, n = sp.per * sp.layers;
  for (let k = 0; k < n; k++) {
    const layer = Math.floor(k / sp.per), i0 = k % sp.per, d = sp.layers > 1 ? layer / (sp.layers - 1) : 0;
    const jit = r() - .5, big = (1 + jit * .12) * (1 - sp.shrink * d);
    const th = (i0 + .5 + layer * sp.twist) / sp.per * Math.PI * 2 + (r() - .5) * .15, ph = r() * 6.28, tone = .95 + .07 * r();
    const ct = Math.cos(th), st = Math.sin(th);
    const order = layer / sp.layers + i0 / (sp.per * sp.layers) * .6;
    const b = easeBack((bl - order * .42) / .58), bc = clamp01(b);
    const L = sp.len * big, Wm = sp.width * L * (.5 + .5 * bc);
    let rr = .004 + .004 * (1 - d), y = .002 + d * .004; const R = [], Y = [], A = [];
    for (let j = 0; j < nv; j++) {
      const v = j / (nv - 1);
      const aO = sp.open + sp.rise * d - sp.curl * v * v, aC = 1.30 + .75 * v * v * (1 - .3 * d);
      const a = aC + (aO - aC) * b;
      if (j) { const dv = L / (nv - 1); rr += Math.cos(a) * dv; y += Math.sin(a) * dv; }
      R.push(rr); Y.push(y); A.push(a);
    }
    const o = W.n;
    for (let j = 0; j < nv; j++) {
      const v = j / (nv - 1), prof = (.14 + .86 * Math.pow(v, .6)) * Math.sqrt(Math.max(0, 1 - Math.pow(v, sp.tip))), w = Wm * prof;
      const sa = Math.sin(A[j]), ca = Math.cos(A[j]);
      for (let i = 0; i < nu; i++) {
        const u = i / (nu - 1) * 2 - 1;
        const back = sp.notch * L * v * v * v * (1 - Math.abs(u)) ** 2;
        const off = sp.cup * w * u * u * (.4 + .6 * bc) + sp.ruffle * big * Math.sin(u * sp.rufF + ph + v * 4) * v * v * bc;
        const rx = R[j] - ca * back - sa * off, yy = Y[j] - sa * back + ca * off, s = u * w;
        const e = smooth((v - .3) / .7) * .85 + .3 * Math.abs(u) * v, g = Math.exp(-v * v * 9) + .3 * Math.exp(-u * u * 7) * (1 - v);
        let c = mix3(mix3(sp.cMid, sp.cEdge, clamp01(e)), sp.cBase, clamp01(g));
        if (sp.blotch) c = mix3(c, hex(sp.blotch), Math.exp(-v * v * 26) * .92);
        W.vert(xf([rx * ct - s * st, yy, rx * st + s * ct]), scale3(c, tone * (1 - .08 * d)), .06 + .88 * (u * .5 + .5), .1 + .88 * v);
      }
    }
    W.grid(o, nu, nv);
  }
  // 花心：微微隆起的圆盘
  const sc = .35 + .65 * clamp01(bl), Rd = sp.eye * .10 * sp.len * (.6 + .4 * sc), hD = .25 * Rd, o = W.n;
  W.vert(xf([0, .004 + hD, 0]), sp.cHeart);
  for (let ring = 0; ring < 2; ring++) for (let i = 0; i < 12; i++) { const a = i / 12 * Math.PI * 2, rr = ring ? Rd : Rd * .55;
    W.vert(xf([Math.cos(a) * rr, .004 + (ring ? 0 : hD * .7), Math.sin(a) * rr]), scale3(sp.cHeart, ring ? .72 : (i % 2 ? .92 : 1.04))); }
  for (let i = 0; i < 12; i++) { const j = (i + 1) % 12; W.tri(o, o + 1 + i, o + 1 + j); W.tri(o + 1 + i, o + 13 + i, o + 1 + j); W.tri(o + 1 + j, o + 13 + i, o + 13 + j); }
  // 花蕊：细丝 + 花药
  const fil = hex(sp.fil || 0xFFF0B0), ant = hex(sp.anther || sp.heart);
  for (let i = 0; i < sp.stN; i++) {
    const a = i / sp.stN * Math.PI * 2 + r() * .2, Ls = sp.stH * sp.len * (.3 + .7 * sc) * (.8 + .4 * r()), sp2 = sp.stR * sp.len * (.3 + .7 * sc) * (.8 + .4 * r());
    const ca = Math.cos(a), sa = Math.sin(a), b0 = [ca * Rd * .5, .006, sa * Rd * .5], t0 = [ca * (Rd * .5 + sp2), .006 + Ls, sa * (Rd * .5 + sp2)];
    const sd = [-sa, 0, ca], hw = .0007, aw = .0022 * (sp.antherL || 1), o2 = W.n;
    W.vert(xf(add(b0, scale3(sd, hw))), fil); W.vert(xf(sub(b0, scale3(sd, hw))), fil); W.vert(xf(sub(t0, scale3(sd, hw))), fil); W.vert(xf(add(t0, scale3(sd, hw))), fil);
    W.tri(o2, o2 + 1, o2 + 2); W.tri(o2, o2 + 2, o2 + 3);
    const o3 = W.n;
    W.vert(xf(add(t0, scale3(sd, aw))), ant); W.vert(xf(add(t0, [0, aw * .7, 0])), ant); W.vert(xf(sub(t0, scale3(sd, aw))), ant); W.vert(xf(sub(t0, [0, aw * .7, 0])), ant);
    W.tri(o3, o3 + 1, o3 + 2); W.tri(o3, o3 + 2, o3 + 3);
  }
}


// ---------- 贴图与材质 ----------
export function canvasTex(n, draw, srgb = false) { const cv = document.createElement('canvas'); cv.width = cv.height = n; draw(cv.getContext('2d'), n); const t = new THREE.CanvasTexture(cv); t.anisotropy = 2; if (srgb) t.colorSpace = THREE.SRGBColorSpace; return t; }
const radial = (stops) => canvasTex(128, (g, n) => { const r = g.createRadialGradient(n / 2, n / 2, 0, n / 2, n / 2, n / 2); stops.forEach(([o, c]) => r.addColorStop(o, c)); g.fillStyle = r; g.fillRect(0, 0, n, n); }, true);
export const glowTex = radial([[0, 'rgba(255,255,255,1)'], [.25, 'rgba(255,246,214,.75)'], [.6, 'rgba(255,236,190,.22)'], [1, 'rgba(255,236,190,0)']]);
const ringTex = radial([[0, 'rgba(255,255,255,0)'], [.62, 'rgba(255,255,255,0)'], [.82, 'rgba(255,250,225,.9)'], [1, 'rgba(255,250,225,0)']]);
const petalTex = (() => { const n = 256, r = rng(4);
  const line = cells => { const gg = Array.from({ length: cells + 2 }, r); return Array.from({ length: n }, (_, i) => { const x = i * cells / n, k = Math.floor(x), f = smooth(x - k); return gg[k] + (gg[k + 1] - gg[k]) * f; }); };
  const fold = line(22), fine = line(64);
  return canvasTex(n, g => { const img = g.createImageData(n, n);
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) {
      const v = 1 - (y + .5) / n, fan = ((x + .5) / n - .5) / (.45 + .55 * v) + .5, i = Math.min(n - 1, Math.max(0, Math.floor(fan * n)));
      const amp = smooth((v - .08) / .2) * (1 - .55 * v), k = v < .06 ? 1 : 1 - (.15 * fold[i] + .08 * fine[i]) * amp - .02 * r(), d = 1 - k, q = (y * n + x) * 4;
      img.data[q] = 255 * (1 - .35 * d); img.data[q + 1] = 255 * (1 - d); img.data[q + 2] = 255 * (1 - .95 * d); img.data[q + 3] = 255; }
    g.putImageData(img, 0, 0); }); })();
const plantMat = new THREE.ShaderMaterial({ side: THREE.DoubleSide,
  uniforms: { map: { value: petalTex }, L: { value: new THREE.Vector3(-.36, .8, .48).normalize() } },
  vertexShader: `attribute vec3 aCol; varying vec3 vC; varying vec2 vUv; varying vec3 vN;
    void main(){ vC = aCol; vUv = uv; vN = normalize(mat3(modelMatrix) * normal); gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.); }`,
  fragmentShader: `uniform sampler2D map; uniform vec3 L; varying vec3 vC; varying vec2 vUv; varying vec3 vN;
    void main(){ vec3 n = normalize(vN); float back = 0.; if (!gl_FrontFacing) { n = -n; back = 1.; }
      float d = dot(n, L); float lit = .80 + .24 * max(d, 0.) + .05 * d;
      vec3 c = vC * texture2D(map, vUv).rgb * lit; c *= mix(vec3(1.), vec3(1.05, .97, .88), back * .5); gl_FragColor = vec4(c, 1.); }` });
export const pMat = new THREE.ShaderMaterial({ transparent: true, depthWrite: false, uniforms: { uScale: { value: 1000 } },
  vertexShader: `attribute vec3 aCol; attribute float aSize; attribute float aAlpha; uniform float uScale; varying vec3 vC; varying float vA;
    void main(){ vec4 mv = modelViewMatrix * vec4(position, 1.); gl_PointSize = min(aSize * uScale / max(-mv.z, .05), 90.); gl_Position = projectionMatrix * mv; vC = aCol; vA = aAlpha; }`,
  fragmentShader: `varying vec3 vC; varying float vA;
    void main(){ float d = length(gl_PointCoord - .5) * 2.; float core = smoothstep(.35, 0., d); float a = vA * (exp(-d * d * 3.5) * .7 + core * .5);
      if (a < .004) discard; gl_FragColor = vec4(vC * (1. + .45 * core), min(a, 1.)); }` });
/** 一组可逐帧改写的柔光点 */
export class Dots {
  constructor(n) { this.n = n; const g = this.geo = new THREE.BufferGeometry(); this.pos = new Float32Array(n * 3); this.col = new Float32Array(n * 3); this.size = new Float32Array(n); this.a = new Float32Array(n);
    const set = (k, arr, s) => { const b = new THREE.BufferAttribute(arr, s); b.setUsage(THREE.DynamicDrawUsage); g.setAttribute(k, b); }; set('position', this.pos, 3); set('aCol', this.col, 3); set('aSize', this.size, 1); set('aAlpha', this.a, 1);
    this.obj = new THREE.Points(g, pMat); this.obj.frustumCulled = false; this.obj.renderOrder = 5; }
  set(i, x, y, z, r, g, b, s, a) { const k = i * 3; this.pos[k] = x; this.pos[k + 1] = y; this.pos[k + 2] = z; this.col[k] = r; this.col[k + 1] = g; this.col[k + 2] = b; this.size[i] = s; this.a[i] = a; }
  push() { for (const k in this.geo.attributes) this.geo.attributes[k].needsUpdate = true; }
}
const GOLD = [1, .92, .64], WHITE = [1, 1, .96], srgb = c => new THREE.Color().setRGB(c[0], c[1], c[2], THREE.SRGBColorSpace);

/** 一株花：start() 后按时间轴生长，grown() 直接开好 */
export class Plant {
  constructor(parent, { sp, seed, pos, scale = 1, face = [0, 0, 1], quat = null, dots = 150, speed = 1.7, side = true }) {
    this.sp = sp; this.seed = seed; this.speed = speed; this.t = -1; this.on = false; this.side = side; const r = rng(seed);
    this.root = new THREE.Group(); this.root.position.set(...pos); this.root.scale.setScalar(scale); if (quat) this.root.quaternion.copy(quat); parent.add(this.root);
    this.sway = new THREE.Group(); this.root.add(this.sway); this.root.visible = false; this.toCam = face;
    const H = sp.stem * (.93 + .12 * r()), la = r() * 6.28, lm = .03 + .04 * r(), lx = Math.cos(la) * lm + face[0] * .05, lz = Math.sin(la) * lm + face[2] * .05;
    this.curve = [[0, 0, 0], [lx * .2 - lz * .3, H * .33, lz * .2 + lx * .3], [lx * .8 + lz * .2, H * .68, lz * .8 - lx * .2], [lx, H, lz]];
    const a1 = r() * 6.28; this.leaves = [[.16, a1, .13, .030], [.34, a1 + 2.6, .11, .027], [.58, a1 + 4.4, .075, .020]];
    const bd = [Math.cos(a1 + 1.3), 0, Math.sin(a1 + 1.3)], b0 = bez(this.curve, .5);
    this.branch = [b0, add(b0, [bd[0] * .035, .05, bd[2] * .035]), add(b0, [bd[0] * .07, .12, bd[2] * .07]), add(b0, [bd[0] * .075, .17, bd[2] * .075])];
    this.W = new Writer(); this.geo = new THREE.BufferGeometry(); this.mesh = new THREE.Mesh(this.geo, plantMat); this.mesh.frustumCulled = false; this.sway.add(this.mesh);
    const flat = tex => { const m = new THREE.MeshBasicMaterial({ map: tex, transparent: true, opacity: 0, depthWrite: false }), q = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), m); q.rotation.x = -Math.PI / 2; q.position.y = .01; q.renderOrder = 4; this.root.add(q); return q; };
    this.ring = flat(ringTex); this.mist = flat(glowTex); this.mist.scale.setScalar(.8); this.mist.material.color = srgb(mix3(sp.cMid, [1, 1, 1], .35));
    this.halo = new THREE.Sprite(new THREE.SpriteMaterial({ map: glowTex, color: srgb(mix3(sp.cEdge, [1, 1, 1], .55)), transparent: true, opacity: 0, depthWrite: false })); this.halo.renderOrder = 4; this.sway.add(this.halo);
    this.n = dots; this.dots = new Dots(dots); this.root.add(this.dots.obj); const pr = rng(seed * 7 + 1);
    this.P = Array.from({ length: dots }, (_, i) => { const ph = Math.acos(1 - 2 * pr() * .75), az = pr() * 6.28;
      return { ang: pr() * 6.28, rad: .12 + .25 * pr(), f: .15 + .95 * pr(), spd: pr(), del: pr(), sz: (.008 + .018 * pr() ** 2) * scale * 1.15, cm: pr(), ph: pr() * 6.28, dir: [Math.sin(ph) * Math.cos(az), Math.cos(ph) * .85 + .15, Math.sin(ph) * Math.sin(az)], bs: .12 + .32 * pr(), life: 1.4 + 1.8 * pr(), sign: i % 3 ? 1 : -1 }; });
    this.head = [0, 0, 0]; this.k = 0; this.tick = 0;
  }
  start(delay = 0) { this.on = true; this.frozen = false; this.t = -delay * this.speed; this.root.visible = true; this.mesh.visible = false; }
  grown() { this.on = true; this.root.visible = true; this.t = 12; this.build(12); this.mesh.visible = true; this.frozen = true; }
  get bloomed() { return this.on && this.t > T.bloom; }
  state(t) { return { k: smoother((t - T.growA) / (T.growB - T.growA)), budS: .18 * smoother((t - T.growA) / 2.4) + .82 * easeBack((t - T.bud) / .75), bl: clamp01((t - T.bloom) / T.bloomLen), side: .5 * smooth((t - T.side) / 1.7) }; }
  build(t) {
    const sp = this.sp, st = this.state(t), W = this.W; W.reset(); const R = 14, pts = [], rad = [];
    for (let i = 0; i < R; i++) { const s = st.k * i / (R - 1); pts.push(bez(this.curve, s)); rad.push(lerp(.0074, .0044, s) * (.4 + .6 * smooth(st.k * 1.6)) * (i === R - 1 && st.k < 1 ? .6 : 1)); }
    tube(W, pts, rad, (v, c) => scale3(mix3(GREEN_DARK, GREEN, v * st.k), .9 + .1 * c));
    for (const [sa, yaw, L, Wd] of this.leaves) leaf(W, bez(this.curve, Math.min(sa, st.k)), [Math.cos(yaw), 0, Math.sin(yaw)], L, Wd, smooth((st.k - sa) / .38));
    if (this.side) { const kb = smooth((st.k - .55) / .45), bp = [], br = [];
      for (let i = 0; i < 8; i++) { const s = kb * i / 7; bp.push(bez(this.branch, s)); br.push(lerp(.0036, .0026, s) * (.3 + .7 * kb)); }
      tube(W, bp, br, v => mix3(GREEN, GREEN_LIGHT, v * .5));
      this.headAt(W, bez(this.branch, kb), norm(add(bezT(this.branch, Math.max(kb, .01)), scale3(this.toCam, .3))), .5 * smooth((kb - .2) / .8), st.side, this.seed + 99); }
    const tip = bez(this.curve, st.k), up = norm(add(bezT(this.curve, Math.max(st.k, .01)), scale3(this.toCam, .2 + .45 * st.bl)));
    this.headAt(W, tip, up, st.budS, st.bl, this.seed); this.head = add(tip, scale3(up, .02 * st.budS)); this.k = st.k;
    if (W.first) { W.first = false; const a = (k, v, n) => this.geo.setAttribute(k, new THREE.Float32BufferAttribute(v, n)); a('position', W.p, 3); a('aCol', W.c, 3); a('uv', W.uv, 2); this.geo.setIndex(W.ix); }
    else { const g = this.geo.attributes; g.position.array.set(W.p); g.position.needsUpdate = true; g.aCol.array.set(W.c); g.aCol.needsUpdate = true; }
    this.geo.computeVertexNormals();
  }
  headAt(W, tip, up, s, bl, seed) { const ref = Math.abs(up[1]) < .95 ? [0, 1, 0] : [1, 0, 0], rx = norm(cross(up, ref)), fz = cross(rx, up), k = Math.max(s, .0005);
    head(W, this.sp, bl, seed, q => [tip[0] + (rx[0] * q[0] + up[0] * q[1] + fz[0] * q[2]) * k, tip[1] + (rx[1] * q[0] + up[1] * q[1] + fz[1] * q[2]) * k, tip[2] + (rx[2] * q[0] + up[2] * q[1] + fz[2] * q[2]) * k]); }
  update(dt, time) {
    if (!this.on) return; this.t += dt * this.speed; const t = this.t; if (t < 0) return;
    // 花瓣网格隔帧重算，手机上也跟得上；长好后不再重算
    if (!this.frozen) { if (this.tick++ % 2 === 0 || t > T.settle) this.build(t); this.mesh.visible = t > T.growA; if (t > T.settle) this.frozen = true; }
    const sw = smooth((t - 2.6) / 1.5); this.sway.rotation.x = .022 * Math.sin(time * 1.05 + this.seed) * sw; this.sway.rotation.z = .03 * Math.sin(time * .83 + this.seed * 1.7) * sw;
    const st = this.state(t); this.halo.position.set(...this.head); const hg = smooth((t - 2.6) / .8) * (1 - smooth((t - T.bloom - .1) / .9));
    this.halo.material.opacity = .95 * hg + .10 * smooth((t - 5) / 2) * (.8 + .2 * Math.sin(time * 1.3)); this.halo.scale.setScalar(.05 + .12 * hg + .06 * smooth((t - 5) / 2));
    const re = clamp01((t - T.bloom) / 1.6); this.ring.scale.setScalar(.08 + 1.1 * smooth(re)); this.ring.material.opacity = .75 * Math.sin(Math.PI * Math.min(1, re * 1.15)) * (re < 1 ? 1 : 0);
    this.mist.material.opacity = .4 * smooth(t / 1.2) * (1 - .6 * smooth((t - 4) / 2)); this.motes(t, time, st);
  }
  motes(t, time) {
    const hl = this.head, sp = this.sp, amb = 10, all = t < 9; this.dots.geo.setDrawRange(0, all ? this.n : amb);
    for (let i = 0; i < (all ? this.n : amb); i++) {
      const P = this.P[i], es = 1 - (1 - clamp01(t / .7)) ** 2, rr = (.08 + .16 * P.spd) * es * P.rad / .37;
      const pS = [Math.cos(P.ang) * rr, .06 + .22 * es * P.f, Math.sin(P.ang) * rr];
      const u = smooth((t - .45 - P.del * .35) / 2.3), c = bez(this.curve, Math.min(1, P.f * u) * this.k), radius = lerp(P.rad, .03 + .035 * (1 - P.f), u), an = P.ang + P.sign * t * (1.7 + 1.3 * P.spd);
      let p = mix3(pS, add(c, [Math.cos(an) * radius, .02 + .015 * Math.sin(t * 3 + P.ph), Math.sin(an) * radius]), smooth((t - .4) / .55));
      const w2 = smooth((t - T.gather - P.del * .45) / .8), o = .024 * (1 - w2 * .5); p = mix3(p, add(hl, [Math.cos(an * 2 + t * 5) * o, .016 * Math.sin(t * 4 + P.ph), Math.sin(an * 2 + t * 5) * o]), w2);
      const tb = t - T.bloom - P.del * .15; let alpha = smooth(t / .2) * (.72 + .28 * w2), c3 = mix3(mix3(GOLD, WHITE, P.cm), WHITE, .5 * w2), size = P.sz * (.8 + .35 * w2);
      if (tb > 0) { const dist = P.bs * (1 - Math.exp(-tb * 2.6)), pb = add(add(hl, scale3(P.dir, dist)), [Math.sin(tb * 1.6 + P.ph) * .025 * tb, -.035 * tb * tb, Math.cos(tb * 1.3 + P.ph) * .025 * tb]); pb[1] = Math.max(pb[1], .006);
        p = mix3(p, pb, smooth(tb / .15)); alpha *= 1 - smooth(tb / P.life); c3 = mix3(c3, mix3(sp.cEdge, sp.cMid, P.cm), smooth(tb / .4) * .75); size *= 1 - .4 * smooth(tb / 2); }
      if (i < amb) { const wa = smooth((t - 4.6 - P.del) / 1.5); if (wa > 0) { const fr = (time * .07 + P.f) % 1, a2 = P.ang + time * .5 * P.sign, r2 = .06 + .06 * P.f;
        p = mix3(p, add(hl, [Math.cos(a2) * r2, -.02 + .16 * fr, Math.sin(a2) * r2]), wa); alpha = Math.max(alpha, wa * .55 * Math.sin(Math.PI * fr)); c3 = mix3(c3, mix3(GOLD, WHITE, .5), wa); size = lerp(size, P.sz * .8, wa); } }
      this.dots.set(i, p[0], p[1], p[2], c3[0], c3[1], c3[2], size * (.75 + .25 * Math.sin(time * 7 + P.ph * 5)), alpha);
    }
    this.dots.push();
  }
  dispose() { this.root.removeFromParent(); this.geo.dispose(); this.dots.geo.dispose(); }
}
