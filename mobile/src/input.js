// 触控：左下半屏浮动摇杆，其余地方滑动转视角，轻点 = 互动。电脑上可用 WASD + 鼠标
export const input = { mx: 0, my: 0, dx: 0, dy: 0, yaw: 0, stick: false, pointers: new Map(), onTap: null, onSwipe: null, grab: null, touched: 0 };
const joy = document.getElementById('joy'), knob = document.getElementById('knob'), cv = document.getElementById('c'); const R = 52; let jp = null; const keys = {};
function home() { joy.classList.remove('on'); joy.style.left = joy.style.top = ''; knob.style.transform = ''; input.mx = input.my = 0; }
export function setStick(on) { input.stick = on; joy.hidden = !on; if (!on) { jp = null; } home(); }
cv.addEventListener('pointerdown', e => { e.preventDefault(); try { cv.setPointerCapture(e.pointerId); } catch { }
  const p = { id: e.pointerId, x: e.clientX, y: e.clientY, x0: e.clientX, y0: e.clientY, t0: performance.now(), moved: 0, hist: [[performance.now(), e.clientX, e.clientY]], kind: 'look' }; input.pointers.set(e.pointerId, p); input.touched = performance.now();
  if (input.grab?.(p)) p.kind = 'grab'; else if (input.stick && jp === null && e.pointerType !== 'mouse' && e.clientX < innerWidth * .45 && e.clientY > innerHeight * .42) { p.kind = 'joy'; jp = p; joy.style.left = e.clientX + 'px'; joy.style.top = e.clientY + 'px'; } });
cv.addEventListener('pointermove', e => { const p = input.pointers.get(e.pointerId); if (!p) return; const dx = e.clientX - p.x, dy = e.clientY - p.y; p.x = e.clientX; p.y = e.clientY; p.moved = Math.max(p.moved, Math.hypot(p.x - p.x0, p.y - p.y0)); p.hist.push([performance.now(), p.x, p.y]); if (p.hist.length > 8) p.hist.shift();
  if (p.kind === 'look') { input.dx += dx; input.dy += dy; }
  if (p.kind === 'joy') { let x = p.x - p.x0, y = p.y - p.y0; const l = Math.hypot(x, y); if (l > 6) joy.classList.add('on'); if (l > R) { x *= R / l; y *= R / l; } knob.style.transform = `translate(${x}px,${y}px)`; const m = Math.min(1, Math.max(0, (l - 6) / (R - 6))), k = l > 0 ? m / Math.hypot(x, y) : 0; input.mx = x * k || 0; input.my = -y * k || 0; } });
function up(e) { const p = input.pointers.get(e.pointerId); if (!p) return; input.pointers.delete(e.pointerId); if (p === jp) { jp = null; home(); } const now = performance.now();
  if (e.type === 'pointercancel') return; const h = p.hist.find(q => now - q[0] < 120) || p.hist[0], dt = Math.max(16, now - h[0]);
  if (p.kind === 'grab') input.onSwipe?.({ dx: p.x - p.x0, dy: p.y - p.y0, vx: (p.x - h[1]) / dt, vy: (p.y - h[2]) / dt, x: p.x, y: p.y, tap: p.moved < 10 }); else if (p.moved < 12 && now - p.t0 < 450) input.onTap?.(p.x, p.y); }
cv.addEventListener('pointerup', up); cv.addEventListener('pointercancel', up);
addEventListener('keydown', e => { keys[e.key.toLowerCase()] = 1; }); addEventListener('keyup', e => { keys[e.key.toLowerCase()] = 0; }); addEventListener('blur', () => { for (const k in keys) keys[k] = 0; });
export function move() { const kx = (keys.d || keys.arrowright ? 1 : 0) - (keys.a || keys.arrowleft ? 1 : 0), ky = (keys.w || keys.arrowup ? 1 : 0) - (keys.s || keys.arrowdown ? 1 : 0); return input.stick ? [input.mx || kx, input.my || ky] : [0, 0]; }
export function look() { const r = [input.dx, input.dy]; input.dx = input.dy = 0; return r; }
for (const t of ['gesturestart', 'contextmenu', 'dblclick']) document.addEventListener(t, e => e.preventDefault()); document.addEventListener('touchmove', e => { if (e.target === cv) e.preventDefault(); }, { passive: false });
