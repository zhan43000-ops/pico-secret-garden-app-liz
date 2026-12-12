#!/usr/bin/env python3
"""合成花园的背景音和音效（全部由本脚本生成，无第三方素材）。输出 app/src/main/assets/audio/garden/*.wav，22.05 kHz 16 位。
garden_loop.wav 为立体声无缝循环：溪流 + 风 + 鸟鸣 + 舒缓的长音和拨弦；其余为单声道短音效。用法：python3 tools/build_garden_audio.py"""
import os, wave, numpy as np
R = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); O = R + '/app/src/main/assets/audio/garden/'; os.makedirs(O, exist_ok=True)
SR = 22050; rng = np.random.default_rng(12)
def save(n, x, peak):
    x = np.asarray(x, float); x = x / np.abs(x).max() * peak; ch = 1 if x.ndim == 1 else x.shape[1]
    with wave.open(O + n + '.wav', 'wb') as w: w.setnchannels(ch); w.setsampwidth(2); w.setframerate(SR); w.writeframes((x * 32767).astype('<i2').tobytes())
    print(n, round(len(x) / SR, 2), 's', 'rms', round(float(np.sqrt((x ** 2).mean())), 4))
def band(n, lo, hi, tilt=0.):          # 圈状（首尾相接）带限噪声
    f = np.fft.rfftfreq(n, 1 / SR); a = 1 / (1 + (lo / np.maximum(f, 1)) ** 4) / (1 + (f / hi) ** 4) * np.maximum(f, 20) ** tilt
    x = np.fft.irfft(a * np.exp(2j * np.pi * rng.random(len(f))), n); return x / x.std()
def slow(n, per, lo=0., hi=1.):       # 圈状慢起伏
    f = np.fft.rfftfreq(n, 1 / SR); x = np.fft.irfft(np.where((f > 0) & (f < 1 / per), 1, 0) * np.exp(2j * np.pi * rng.random(len(f))), n); x = (x - x.min()) / np.ptp(x); return lo + (hi - lo) * x
def T(s): return np.arange(int(s * SR)) / SR
def env(t, a, d): return np.minimum(t / a, 1) * np.exp(-t / d)
def lp(x, fc):
    f = np.fft.rfftfreq(len(x), 1 / SR); return np.fft.irfft(np.fft.rfft(x) / (1 + (f / fc) ** 4), len(x))

# ---------- 背景循环 64 秒 ----------
L = 64; N = L * SR; mix = np.zeros((N, 2)); wet = np.zeros((N, 2))
def put(buf, x, t, pan=0., g=1.):
    i = (int(t * SR) + np.arange(len(x))) % N; buf[i, 0] += x * g * np.sqrt((1 - pan) / 2); buf[i, 1] += x * g * np.sqrt((1 + pan) / 2)
for c in (0, 1):
    mix[:, c] += band(N, 350, 2600, -.35) * slow(N, 3, .75, 1) * .020                       # 溪流
    mix[:, c] += band(N, 180, 900, -.5) * slow(N, 7, .1, 1) ** 2 * .030                       # 风过树叶
for _ in range(900):                                                                            # 水泡般的咕噜
    t = T(rng.uniform(.03, .09)); f = rng.uniform(420, 1500); put(mix, np.sin(2 * np.pi * f * (t + 2.2 * t * t)) * np.sin(np.pi * t / t[-1]) ** 2, rng.uniform(0, L), rng.uniform(-.8, .8), rng.uniform(.002, .011))
def bird(kind):
    if kind == 0: notes = [(rng.uniform(3100, 3500), 1.18, .09)] * rng.integers(2, 5)                         # 轻啾
    elif kind == 1: b = rng.uniform(2300, 2700); notes = [(b * 1.5, .78, .22), (b, 1.0, .34)]                  # 两声口哨
    elif kind == 2: b = rng.uniform(3600, 4300); notes = [(b * rng.uniform(.85, 1.15), rng.uniform(.8, 1.25), .06) for _ in range(rng.integers(6, 12))]    # 婉转
    else: b = rng.uniform(760, 860); notes = [(b, .93, .30), (b * .98, .92, .42)]                                 # 远处的鸠
    o = []
    for f, r, d in notes:
        t = T(d); k = t / d; ph = 2 * np.pi * np.cumsum(f * (1 + (r - 1) * k) * (1 + .012 * np.sin(2 * np.pi * 26 * t))) / SR
        o += [(np.sin(ph) + .12 * np.sin(2 * ph)) * np.sin(np.pi * k) ** 1.2, np.zeros(int(SR * rng.uniform(.03, .10)))]
    return np.concatenate(o)
t = 1.
while t < L - 1:
    k = rng.choice(4, p=[.36, .24, .25, .15]); p = rng.uniform(-.9, .9); g = rng.uniform(.012, .034); b = bird(k); put(mix, b, t, p, g * .6); put(wet, b, t, p, g); t += rng.uniform(1.6, 4.2)
# 长音和弦（每 16 秒一个）+ 稀疏的拨弦
hz = lambda m: 440 * 2 ** ((m - 69) / 12)
for q, ch in enumerate(([50, 57, 62, 66, 69], [47, 54, 62, 66, 73], [43, 50, 59, 62, 69], [45, 52, 61, 64, 71])):
    t = T(20); e = np.sin(np.pi * np.clip(t / 20, 0, 1)) ** 1.1
    for m in ch:
        for det, p in ((-.06, -.5), (.06, .5)):
            f = hz(m + det); x = sum(np.sin(2 * np.pi * f * h * t + rng.uniform(0, 6)) / h ** 2.1 for h in (1, 2, 3)) * (1 + .15 * np.sin(2 * np.pi * rng.uniform(.08, .2) * t)); put(mix, x * e, q * 16, p, .0125); put(wet, x * e, q * 16, p, .008)
    for k in range(7):
        if rng.random() < .25: continue
        m = int(rng.choice([m + 12 for m in ch[2:]] + [ch[-1] + 24 - 12])); t = T(3.5); f = hz(m)
        x = (np.sin(2 * np.pi * f * t) + .35 * np.sin(2 * np.pi * 2 * f * t) * np.exp(-t * 3) + .12 * np.sin(2 * np.pi * 4.1 * f * t) * np.exp(-t * 9)) * env(t, .006, .8)
        at = q * 16 + 1.5 + k * 2 + rng.uniform(-.06, .06); p = rng.uniform(-.5, .5); put(mix, x, at, p, .034); put(wet, x, at, p, .034)
t = T(4.); ir = np.stack([band(len(t), 200, 5200) * np.exp(-t / .8) for _ in (0, 1)], 1); ir /= np.sqrt((ir ** 2).sum(0)); pad = np.zeros((N, 2)); pad[:len(ir)] = ir      # 圈状混响
mix += np.fft.irfft(np.fft.rfft(wet, axis=0) * np.fft.rfft(pad, axis=0), N, axis=0) * .8
save('garden_loop', mix, .62)

# ---------- 脚步（草叶 + 泥土）----------
for q in range(5):
    t = T(.34); n = len(t); heel = np.sin(2 * np.pi * (95 + 12 * rng.random()) * t * (1 - t)) * env(t, .006, .03)
    grass = band(n, 1300, 5200) * (env(t, .012, .035) * .5 + np.where(t > .07, env(t - .07, .02, .05), 0) * .8); dirt = band(n, 250, 1100) * env(t, .006, .045)
    grit = np.zeros(n)
    for _ in range(14): i = int(rng.uniform(.01, .2) * SR); grit[i:i + 40] += rng.normal(0, 1, 40) * np.exp(-np.arange(40) / 9) * rng.uniform(.2, 1)
    save(f'step{q + 1}', (heel * 1.2 + grass * .22 + dirt * .30 + grit * .10) * np.clip((t[-1] - t) / .05, 0, 1), .5)
# ---------- 水 ----------
def bubbles(d, k, f0, f1, a=0.):
    o = np.zeros(int(d * SR))
    for _ in range(k):
        s = a + (d - a - .12) * rng.random() ** 1.5; t = T(rng.uniform(.03, .10)); f = np.exp(rng.uniform(np.log(f0), np.log(f1))); x = np.sin(2 * np.pi * f * (t + 1.8 * t * t)) * np.abs(np.sin(np.pi * t / t[-1])) ** 1.5 * rng.uniform(.2, 1); i = int(s * SR); o[i:i + len(x)] += x[:len(o) - i]
    return o
t = T(2.6); n = len(t); thump = np.sin(2 * np.pi * np.cumsum(110 * np.exp(-t * 5) + 42) / SR) * env(t, .004, .16)
spray = band(n, 900, 6500) * (env(t, .012, .16) + .35 * np.where(t > .22, env(t - .22, .08, .35), 0)); body = band(n, 180, 900) * env(t, .01, .22)
save('splash', (thump * 1.5 + spray * .42 + body * .5 + bubbles(2.6, 90, 220, 1200, .15) * .28) * np.clip((2.6 - t) / .4, 0, 1), .8)
for q in range(4):
    d = rng.uniform(.75, .95); t = T(d); n = len(t); sw = np.sin(np.pi * np.clip(t / d, 0, 1)) ** 1.4 * np.exp(-t * 1.2)
    save(f'stroke{q + 1}', (band(n, 420, 2300) * sw * .4 + band(n, 160, 600) * sw * .4 + bubbles(d, 26, 350, 1500, .12) * .40), .5)
t = T(2.2); save('under', (lp(band(len(t), 60, 320), 300) * np.sin(np.pi * t / 2.2) * .5 + bubbles(2.2, 70, 160, 700) * .6), .6)
t = T(1.5); save('climb', (band(len(t), 500, 3800) * env(t, .05, .25) * .4 + bubbles(1.5, 55, 600, 2400, .1) * .5), .5)
# ---------- 拨开枝叶 ----------
for q in range(3):
    d = .8; t = T(d); n = len(t); g = np.zeros(n)
    for _ in range(9): c = rng.uniform(.05, .6); w = rng.uniform(.02, .07); g += np.exp(-((t - c) / w) ** 2) * rng.uniform(.3, 1)
    crack = np.zeros(n)
    for _ in range(26): i = int(rng.uniform(.03, .65) * SR); crack[i:i + 30] += rng.normal(0, 1, 30) * np.exp(-np.arange(30) / 6)
    save(f'rustle{q + 1}', band(n, 1700, 7500) * g * .35 * np.clip((d - t) / .1, 0, 1) + crack * .12, .45)
# ---------- 拾取、开花 ----------
t = T(.5); save('pickup', np.sin(2 * np.pi * np.cumsum(420 + 520 * np.clip(t / .12, 0, 1)) / SR) * env(t, .005, .09) + band(len(t), 900, 3500) * env(t, .004, .04) * .25, .5)
d = 4.; o = np.zeros(int(d * SR))
for k, m in enumerate((74, 78, 81, 86, 90, 93)):
    t = T(d - .13 * k - .02); f = hz(m); x = (np.sin(2 * np.pi * f * t) + .3 * np.sin(2 * np.pi * 2.76 * f * t) * np.exp(-t * 6) + .2 * np.sin(2 * np.pi * 2 * f * t)) * env(t, .008, .75); i = int(.13 * k * SR); o[i:i + len(x)] += x * (.9 - .07 * k)
t = T(d); o += band(len(t), 4200, 8500) * np.sin(np.pi * np.clip(t / 1.6, 0, 1)) ** 2 * .07
n2 = 2 * len(o); rv = np.fft.irfft(np.fft.rfft(o, n2) * np.fft.rfft(ir[:, 0], n2), n2)[:len(o)]; save('bloom', (o + rv * .8) * np.clip((d - t) / .8, 0, 1), .5)

# ---------- 白天地铁的音乐：48 秒无缝循环，柔和的电钢琴分解和弦 + 高音旋律 ----------
L = 48; N = L * SR; mix = np.zeros((N, 2)); wet = np.zeros((N, 2)); rng = np.random.default_rng(21)
def key(m, d, soft=1.):
    t = T(d); f = hz(m); return (np.sin(2 * np.pi * f * t + .9 * soft * np.sin(2 * np.pi * f * t) * np.exp(-t * 3)) + .18 * np.sin(2 * np.pi * 2 * f * t) * np.exp(-t * 4) + .05 * np.sin(2 * np.pi * 7 * f * t) * np.exp(-t * 18)) * env(t, .008, d * .3) * np.clip((d - t) / .2, 0, 1)
CH = ([50, 57, 62, 66], [47, 54, 59, 62], [43, 50, 59, 62], [45, 52, 57, 61], [50, 57, 62, 66], [42, 54, 57, 61], [43, 50, 59, 62], [45, 52, 57, 64])
ME = ((78, 0), (76, 2.25), (74, 3), (None, 0), (78, .75), (81, 1.5), (None, 0), (79, 0), (78, 1.5), (74, 3), (None, 0), (76, .75), (73, 3), (None, 0), (81, 0), (83, 1.5), (81, 3), (None, 0), (78, .75), (76, 2.25), (None, 0), (74, 0), (79, 2.25), (None, 0), (76, 0), (73, 2.25), (74, 4.5))
for q, ch in enumerate(CH):
    for k in range(8):
        m = ch[(0, 1, 2, 3, 2, 3, 1, 2)[k]]; x = key(m, 3.); at = q * 6 + k * .75 + rng.uniform(-.015, .015); g = (.060 if k == 0 else .036) * rng.uniform(.85, 1.1); p = rng.uniform(-.35, .35); put(mix, x, at, p, g); put(wet, x, at, p, g * .5)
    for m in ch[1:]:
        t = T(8); put(mix, np.sin(2 * np.pi * hz(m) * t) * np.sin(np.pi * t / 8) ** 1.3, q * 6 - 1, rng.uniform(-.6, .6), .010)
q = 0
for m, b in ME:
    if m is None: q += 1; continue
    x = key(m, 3.6, .6); put(mix, x, q * 6 + b, .15, .050); put(wet, x, q * 6 + b, .15, .045)
pad = np.zeros((N, 2)); pad[:len(ir)] = ir; mix += np.fft.irfft(np.fft.rfft(wet, axis=0) * np.fft.rfft(pad, axis=0), N, axis=0) * .8
save('../day_loop', mix, .6)
