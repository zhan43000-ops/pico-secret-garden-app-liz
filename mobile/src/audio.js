// 声音：背景循环 + 音效。手机要求第一次触摸后才能出声，unlock() 在"开始"按钮里调用
let ctx, master, muted = false; const buf = {}, loops = {}; const base = 'audio/';
const NAMES = ['day', 'air', 'garden', 'calm', 'announce', 'bloom', 'splash', 'joy', 'under', 'climb', 'pickup', 'rustle1', 'rustle2', 'rustle3', 'stroke1', 'stroke2', 'stroke3', 'stroke4', 'step1', 'step2', 'step3', 'step4', 'step5'];
const raw = {}; export function preload() { for (const n of NAMES) raw[n] = fetch(`${base}${n}.mp3`).then(r => r.arrayBuffer()).catch(() => null); }
export function unlock() {
  if (ctx) { ctx.resume(); return; } ctx = new (window.AudioContext || window.webkitAudioContext)(); master = ctx.createGain(); master.gain.value = muted ? 0 : 1; const lim = ctx.createDynamicsCompressor(); master.connect(lim).connect(ctx.destination);
  for (const n of NAMES) raw[n]?.then(async b => { if (!b) return; try { buf[n] = await ctx.decodeAudioData(b); if (loops[n]?.want) startLoop(n); } catch (e) { console.warn('audio', n, e); } });
  document.addEventListener('visibilitychange', () => document.hidden ? ctx.suspend() : ctx.resume());
}
function startLoop(n) { const l = loops[n]; if (l.src || !buf[n]) return; l.src = ctx.createBufferSource(); l.src.buffer = buf[n]; l.src.loop = true; l.src.connect(l.g); l.src.start(); }
export function loop(n, vol, fade = 1.5) { if (!ctx) return; const l = loops[n] ||= { g: ctx.createGain() }; if (!l.wired) { l.wired = true; l.g.gain.value = 0; l.g.connect(master); } l.want = vol > 0; if (vol > 0 && n !== 'train') startLoop(n);
  l.g.gain.cancelScheduledValues(ctx.currentTime); l.g.gain.setTargetAtTime(vol, ctx.currentTime, fade / 3); }
export function play(n, vol = 1, rate = 1, delay = 0) { if (!ctx) return; const pick = { rustle: 3, stroke: 4, step: 5 }[n]; const b = buf[pick ? n + (1 + Math.floor(Math.random() * pick)) : n]; if (!b) return; const s = ctx.createBufferSource(), g = ctx.createGain(); s.buffer = b; s.playbackRate.value = rate; g.gain.value = vol; s.connect(g).connect(master); s.start(ctx.currentTime + delay); }
/** 清脆的小铃音，用于按钮、对齐、翻章 */
export function chime(notes = [659, 988], vol = .12, gap = .09) { if (!ctx) return; notes.forEach((f, i) => { const o = ctx.createOscillator(), g = ctx.createGain(), t = ctx.currentTime + i * gap; o.type = 'sine'; o.frequency.value = f; g.gain.setValueAtTime(0, t); g.gain.linearRampToValueAtTime(vol, t + .012); g.gain.exponentialRampToValueAtTime(.0004, t + 1.1); o.connect(g).connect(master); o.start(t); o.stop(t + 1.2); }); }
/** 夜行列车：低频轰鸣 + 轨道接缝的"哐当" */
let clack; export function train(on) { if (!ctx) return; const l = loops.train ||= { g: ctx.createGain(), wired: false }; if (!l.wired) { l.wired = true; l.g.gain.value = 0; l.g.connect(master);
    const n = ctx.sampleRate * 4, b = ctx.createBuffer(1, n, ctx.sampleRate), d = b.getChannelData(0); let v = 0; for (let i = 0; i < n; i++) { v = (v + .02 * (Math.random() * 2 - 1)) / 1.02; d[i] = v * 3.2 * Math.min(1, i / 4000, (n - i) / 4000); }
    const s = ctx.createBufferSource(); s.buffer = b; s.loop = true; const f = ctx.createBiquadFilter(); f.type = 'lowpass'; f.frequency.value = 420; s.connect(f).connect(l.g); s.start(); }
  l.g.gain.setTargetAtTime(on ? .5 : 0, ctx.currentTime, .6); clearInterval(clack);
  if (on) clack = setInterval(() => { if (document.hidden) return; for (const dt of [0, .17]) { const o = ctx.createOscillator(), g = ctx.createGain(), t = ctx.currentTime + dt; o.frequency.setValueAtTime(95, t); o.frequency.exponentialRampToValueAtTime(45, t + .09); g.gain.setValueAtTime(.16, t); g.gain.exponentialRampToValueAtTime(.001, t + .13); o.connect(g).connect(l.g); o.start(t); o.stop(t + .15); } }, 1500); }
export function silence(fade = 1.5) { for (const n in loops) if (n !== 'train') loop(n, 0, fade); train(false); }
export function mute(m) { muted = m; if (master) master.gain.setTargetAtTime(m ? 0 : 1, ctx.currentTime, .05); } export const isMuted = () => muted;
export const buzz = p => { try { navigator.vibrate?.(p); } catch { } };
