#!/usr/bin/env python3
"""合成几层氛围声（全部由本脚本生成，无第三方素材），22.05 kHz 16 位立体声无缝循环：
  audio/garden/calm_loop.wav  花园：一点点钢琴 + 颂钵（没有鼓），64 秒，和弦与 garden_loop 同步（D - Bm - G - A，每个 16 秒）
  audio/day_air.wav           白天列车：呼呼的风 + 轻快明亮的钢片琴 / 风铃，48 秒，和弦与 day_loop 同步
  audio/garden/joy.wav        第二章种下花、开心表情出现时：一声轻的钢琴和弦 + 鼓点重音（单声道）
用法：/usr/bin/python3 tools/build_ambience.py [--preview 目录]（--preview 另存几段和现有背景音混在一起的试听）"""
import os, sys, wave, numpy as np
R = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); A = R + '/app/src/main/assets/audio/'
SR = 22050; rng = np.random.default_rng(31)
def save(path, x, peak):
    x = np.asarray(x, float); x = x / np.abs(x).max() * peak; ch = 1 if x.ndim == 1 else x.shape[1]
    with wave.open(path, 'wb') as w: w.setnchannels(ch); w.setsampwidth(2); w.setframerate(SR); w.writeframes((x * 32767).astype('<i2').tobytes())
    print(os.path.basename(path), round(len(x) / SR, 2), 's', 'rms', round(float(np.sqrt((x ** 2).mean())), 4)); return x
def load(path):
    with wave.open(path) as w: ch = w.getnchannels(); x = np.frombuffer(w.readframes(w.getnframes()), '<i2') / 32768.
    return x.reshape(-1, ch) if ch > 1 else x
def T(s): return np.arange(int(s * SR)) / SR
def env(t, a, d): return np.minimum(t / a, 1) * np.exp(-t / d)
def band(n, lo, hi, tilt=0.):          # 圈状（首尾相接）带限噪声
    f = np.fft.rfftfreq(n, 1 / SR); a = 1 / (1 + (lo / np.maximum(f, 1)) ** 4) / (1 + (f / hi) ** 4) * np.maximum(f, 20) ** tilt
    x = np.fft.irfft(a * np.exp(2j * np.pi * rng.random(len(f))), n); return x / x.std()
def slow(n, per, lo=0., hi=1.):       # 圈状慢起伏
    f = np.fft.rfftfreq(n, 1 / SR); x = np.fft.irfft(np.where((f > 0) & (f < 1 / per), 1, 0) * np.exp(2j * np.pi * rng.random(len(f))), n); x = (x - x.min()) / np.ptp(x); return lo + (hi - lo) * x
def shape(x, fn):                      # 用频率响应函数 fn(f) 滤波（整段 FFT）
    f = np.fft.rfftfreq(len(x), 1 / SR); return np.fft.irfft(np.fft.rfft(x, axis=0) * (fn(f)[:, None] if x.ndim > 1 else fn(f)), len(x), axis=0)
def reson(f, fc, bw): return 1 / (1 + ((f - fc) / bw) ** 2)
hz = lambda m: 440 * 2 ** ((m - 69) / 12)
class Loop:
    def __init__(s, sec): s.N = int(sec * SR); s.mix = np.zeros((s.N, 2)); s.wet = np.zeros((s.N, 2))
    def put(s, x, t, pan=0., g=1., wet=0.):
        i = (int(t * SR) + np.arange(len(x))) % s.N; l = np.sqrt((1 - pan) / 2); r = np.sqrt((1 + pan) / 2)
        s.mix[i, 0] += x * g * l; s.mix[i, 1] += x * g * r
        if wet: s.wet[i, 0] += x * g * wet * l; s.wet[i, 1] += x * g * wet * r
    def verb(s, sec, lo=200, hi=5000, k=.8):   # 圈状混响
        t = T(sec * 4); ir = np.stack([band(len(t), lo, hi) * np.exp(-t / sec) for _ in (0, 1)], 1); ir /= np.sqrt((ir ** 2).sum(0)); pad = np.zeros((s.N, 2)); pad[:len(ir)] = ir
        s.mix += np.fft.irfft(np.fft.rfft(s.wet, axis=0) * np.fft.rfft(pad, axis=0), s.N, axis=0) * k

# 钢琴：略带非谐的泛音、击弦噪声、高音衰减快
def piano(m, d=2.5, vel=1.):
    t = T(d); f = hz(m); B = .0004; x = np.zeros(len(t))
    for h in range(1, 9):
        fh = f * h * np.sqrt(1 + B * h * h)
        if fh > SR / 2.3: break
        x += np.sin(2 * np.pi * fh * t + rng.uniform(0, 6)) / h ** (1.6 - .35 * vel) * np.exp(-t * (1.1 + .55 * h) * (f / 260) ** .35)
    x += .6 * np.sin(2 * np.pi * f * 1.003 * t) * np.exp(-t * .9 * (f / 260) ** .35)                           # 第二根弦轻微失谐，声音更温暖
    hit = np.random.default_rng(int(m)).standard_normal(int(.02 * SR)) * np.exp(-np.arange(int(.02 * SR)) / (.003 * SR)) * .15
    x[:len(hit)] += shape(hit, lambda q: reson(q, min(f * 4, 4000), 1500))
    return x * np.minimum(t / .004, 1) * np.clip((d - t) / .25, 0, 1) * vel
def kick(g=1.):
    t = T(.45); return (np.sin(2 * np.pi * (48 * t + 70 * .04 * (1 - np.exp(-t / .04)))) * np.exp(-t / .16) + .15 * band(len(t), 800, 3000) * np.exp(-t / .006)) * g
def brush(d=.22, g=1.):          # 刷子 / 轻军鼓：带通噪声
    t = T(d); return band(len(t), 1800, 7000, -.2) * env(t, .004, d / 3.5) * g
def bell(m, d=2.2, g=1.):        # 钢片琴 / 风铃：非谐的金属泛音
    t = T(d); f = hz(m); return sum(a * np.sin(2 * np.pi * f * r * t + rng.uniform(0, 6)) * np.exp(-t * k) for r, a, k in ((1, 1, 1.8), (2.76, .35, 4), (5.4, .12, 9), (8.9, .05, 14))) * np.minimum(t / .002, 1) * g

def bowl(m, d=11., g=1.):
    """颂钵：敲一下，非谐泛音（约 1 : 2.8 : 5.3 : 8.6），每个泛音两根略失谐的正弦 → 慢慢"嗡嗡"拍动的余音，长衰减"""
    t = T(d); f = hz(m); x = np.zeros(len(t))
    for r, a, k, beat in ((1, 1, 1 / 7.5, rng.uniform(.6, 1.4)), (2.8, .55, 1 / 4.2, rng.uniform(1.5, 3)), (5.3, .22, 1 / 2.2, rng.uniform(2, 4)), (8.6, .08, 1 / 1.1, rng.uniform(3, 6))):
        fr = f * r * rng.uniform(.995, 1.005)
        if fr > SR / 2.3: continue
        x += a * (np.sin(2 * np.pi * fr * t + rng.uniform(0, 6)) + np.sin(2 * np.pi * (fr + beat) * t + rng.uniform(0, 6))) / 2 * np.exp(-t * k)
    hit = band(int(.03 * SR), 1500, 6000) * np.exp(-np.arange(int(.03 * SR)) / (.004 * SR)) * .08; x[:len(hit)] += hit         # 木槌轻敲
    return x * np.minimum(t / .003, 1) * np.clip((d - t) / 1.5, 0, 1) * g

def calm():
    """花园：一点点钢琴 + 颂钵，64 秒，与 garden_loop 同步（D - Bm - G - A，每个和弦 16 秒）。没有鼓。
    钢琴：每小节（4 秒）一个轻的低音，隔小节三个音的慢分解和弦，每个和弦一句很短的旋律；颂钵：每 5～9 秒敲一下，音高取当前和弦的根音或五音"""
    L = Loop(64)
    CH = ((50, 57, 62, 66, 69), (47, 54, 62, 66, 73), (43, 50, 59, 62, 69), (45, 52, 61, 64, 71))
    for q, ch in enumerate(CH):
        for k in range(4):
            t0 = q * 16 + k * 4
            L.put(piano(ch[0], 4., .6), t0, -.25, .16, .4)
            if k % 2 == 1:
                for j, s in enumerate((ch[2], ch[3], ch[4])): L.put(piano(s, 3., .5), t0 + .9 + j * .55 + rng.uniform(-.02, .02), rng.uniform(-.1, .4), .085, .5)
        pcs = {c % 12 for c in ch}; mel = [n for n in range(72, 86) if n % 12 in pcs]; at = q * 16 + rng.uniform(5.5, 7.5)
        for n in rng.choice(mel, size=3, replace=False): L.put(piano(int(n), 3.2, .6), at, .25, .09, .6); at += rng.uniform(.7, 1.1)
    t = rng.uniform(.5, 2)
    while t < 63:
        q = int(t // 16); ch = CH[q]; m = int(rng.choice([ch[0] + 12, ch[1] + 12, ch[0] + 24]))
        L.put(bowl(m, 11., rng.uniform(.7, 1.)), t, rng.uniform(-.7, .7), .30, .5); t += rng.uniform(5, 9)
    L.verb(2.2, 200, 4500, .6)
    return L.mix

def day_air():
    """白天列车：开着的窗外呼呼的风（一阵一阵）+ 风铃和钢片琴的轻快亮音，和弦与 day_loop 同步（每 6 秒一个）"""
    L = Loop(48); N = L.N
    for c in (0, 1):
        gust = slow(N, 4.5, 0, 1) ** 2.2; L.mix[:, c] += band(N, 220, 1300, -.4) * (.25 + .9 * gust) * .55
        sweep = slow(N, 6, 0, 1)                                                                   # 呼——的哨音：窄带随风势起伏
        L.mix[:, c] += shape(band(N, 300, 2500), lambda q: reson(q, 700, 60) + reson(q, 1050, 80)) * (.15 + .85 * gust) * .25 * (.6 + .4 * sweep)
    CH = ((50, 57, 62, 66), (47, 54, 59, 62), (43, 50, 59, 62), (45, 52, 57, 61), (50, 57, 62, 66), (42, 54, 57, 61), (43, 50, 59, 62), (45, 52, 57, 64))
    for q, ch in enumerate(CH):
        pool = sorted({p % 12 for p in ch}); hi = [m for m in range(79, 104) if m % 12 in pool]
        for j in range(rng.integers(2, 4)):                                                       # 一串上行的钢片琴
            at = q * 6 + rng.uniform(.3, 5); s = rng.integers(0, max(len(hi) - 3, 1))
            for k in range(rng.integers(3, 6)): L.put(bell(hi[min(s + k, len(hi) - 1)], 1.6, .9 - .1 * k), at + k * .17, rng.uniform(-.7, .7), .05, .6)
        for j in range(rng.integers(4, 8)): L.put(bell(rng.choice(hi) + 12 * (rng.random() < .3), 2.6, .5), q * 6 + rng.uniform(0, 6), rng.uniform(-.9, .9), .028, .8)   # 风铃
    L.verb(1.4, 400, 7000, .7)
    return L.mix

def joy():
    """开心表情出现：一声轻的钢琴和弦（D 大九，琶音很快）+ 柔和底鼓 + 刷子，结尾一点亮音"""
    o = np.zeros(int(2.4 * SR))
    for k, m in enumerate((62, 69, 74, 78, 81, 88)):
        x = piano(m, 2.2, .9 - .05 * k); i = int(.035 * k * SR); o[i:i + len(x)] += x * (.9 if k < 4 else .6)
    x = kick(1.); o[:len(x)] += x * 1.1; x = brush(.3); o[:len(x)] += x * .25
    x = bell(93, 1.4, .5); i = int(.2 * SR); o[i:i + len(x)] += x * .35
    t = T(2.4); ir = band(int(1.6 * SR), 300, 6000) * np.exp(-T(1.6) / .45); ir /= np.sqrt((ir ** 2).sum()); n2 = 2 * len(o)
    return o + np.fft.irfft(np.fft.rfft(o, n2) * np.fft.rfft(ir, n2), n2)[:len(o)] * .5

if __name__ == '__main__':
    b = save(A + 'garden/calm_loop.wav', calm(), .5)
    d = save(A + 'day_air.wav', day_air(), .5)
    j = save(A + 'garden/joy.wav', joy(), .55)
    if '--preview' in sys.argv:          # 试听：按 SoundEngine 里的增益和现有背景音混在一起，各 20 秒
        P = sys.argv[sys.argv.index('--preview') + 1]; os.makedirs(P, exist_ok=True); n = 20 * SR; O = lambda name, x: save(os.path.join(P, name), np.clip(x, -.98, .98), np.abs(x).max().clip(None, .98))
        def train(n):          # 夜间地铁的车厢声（与 SoundEngine 持续层相近）
            w = rng.uniform(-1, 1, n); br = np.zeros(n); acc = 0.
            for i in range(n): acc = (acc + .02 * w[i]) / 1.02; br[i] = acc
            r = shape(br * 3.5, lambda q: 1 / np.sqrt(1 + (q / 140) ** 4)) * .5 + shape(w, lambda q: reson(q, 420, 350)) * .04; return np.stack([r, r], 1)
        g = load(A + 'garden/garden_loop.wav'); O('preview_garden.wav', g[:n] * .8 + b[:n] * .8 * .6)
        dl = load(A + 'day_loop.wav'); O('preview_day_train.wav', train(n) * .45 + dl[:n] * .9 + d[:n] * .7)
        O('preview_joy.wav', np.stack([j, j], 1) * .7)
