package com.example.secretgarden.scenes.garden

import com.example.secretgarden.scenes.reality.VertBuf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 拾起垃圾后长出的花（design/flower-bloom 原型的移植）。这里只有纯计算：按时间 t 生成整株花的网格，
 * 不碰引擎，方便单元测试；引擎部分在 [GardenBloom]。
 *
 * 植株局部坐标：原点在花茎根部，+Y 向上，单位米（原型尺寸，外面再整体缩放到花园里的花高）。
 */
internal class BloomSpecies(
    val per: Int, val layers: Int, val len: Float, val width: Float, val open: Float, val curl: Float, val cup: Float,
    val ruffle: Float, val rufF: Float, val notch: Float, val tip: Float, val twist: Float, val shrink: Float, val rise: Float,
    edge: Int, mid: Int, base: Int, heart: Int, val eye: Float, val stN: Int, val stH: Float, val stR: Float, fil: Int, anther: Int,
    /** 花茎高（米，缩放前） */ val stem: Float, val antherL: Float = 1f, blotch: Int = -1,
) {
    val cEdge = rgb(edge); val cMid = rgb(mid); val cBase = rgb(base); val cHeart = rgb(heart); val cFil = rgb(fil); val cAnther = rgb(anther)
    val cBlotch = if (blotch >= 0) rgb(blotch) else null

    companion object {
        fun rgb(c: Int) = floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)

        /** 七种花，按 interact.json 里垃圾的编号 1..7 对应：粉、黄、紫、橙、白、红、蓝（和原来七朵花的颜色一致） */
        val all = listOf(
            // 粉色重瓣芍药
            BloomSpecies(5, 3, .085f, .95f, .62f, .55f, .5f, .010f, 5f, .10f, 6f, .5f, .32f, .62f, 0xFFC8E0, 0xFF8CC0, 0xFFF0D6, 0xFFD36A, .75f, 14, .20f, .10f, 0xFFF0B0, 0xFFC83A, .60f),
            // 黄色波斯菊
            BloomSpecies(8, 1, .085f, .44f, .26f, .16f, .18f, .004f, 4f, .22f, 7f, 0f, 0f, 0f, 0xFFE466, 0xFFD01C, 0xFF9A16, 0xB8601A, 1.7f, 26, .08f, .12f, 0xE8A020, 0xFFD21E, .68f),
            // 紫色百合
            BloomSpecies(3, 2, .115f, .40f, .22f, 1.5f, .38f, .006f, 6f, 0f, 2.4f, .5f, .05f, 0f, 0xD6B4FF, 0xA978F2, 0xFFF4DA, 0xF0A23A, .45f, 6, .85f, .32f, 0xEFE6C8, 0xC2521E, .66f, antherL = 2.2f),
            // 橙色毛茛
            BloomSpecies(6, 4, .072f, .9f, .80f, .20f, .6f, .004f, 5f, .04f, 6f, .5f, .34f, .70f, 0xFFBC66, 0xFF8A2C, 0xFFDB8E, 0x6E7A2A, .6f, 0, 0f, 0f, 0xFFF0B0, 0xFFF0B0, .58f),
            // 白色银莲
            BloomSpecies(6, 1, .088f, .78f, .45f, .28f, .35f, .010f, 5f, .05f, 6f, 0f, 0f, 0f, 0xFFFFFF, 0xFFF9F2, 0xEEE0FF, 0x2E2648, 1.25f, 30, .15f, .19f, 0x3A3060, 0x241C40, .64f),
            // 红色虞美人
            BloomSpecies(4, 1, .10f, 1.1f, .50f, .10f, .42f, .020f, 9f, .02f, 6f, 0f, 0f, 0f, 0xFF5C46, 0xF2301E, 0xE0281A, 0x9FB06A, 1.0f, 36, .13f, .22f, 0x2A1A20, 0x1E1418, .72f, blotch = 0x2A1418),
            // 蓝色桔梗
            BloomSpecies(5, 1, .088f, .80f, .58f, .22f, .55f, .003f, 4f, 0f, 2.6f, 0f, 0f, 0f, 0x9CC0FF, 0x5E86F0, 0xEAF0FF, 0xF6F0C8, .55f, 5, .36f, .05f, 0xF4F0D8, 0xFFF6D0, .60f),
        )
    }
}

/** 时间轴（秒）：0 拾起 → 0.45–2.9 花茎长高 → 2.55 花苞 → 2.65 光点聚合 → 3.45–5.25 开花 → 4.4 侧枝半开 → 7.2 定形 */
internal object BloomTime {
    const val GROW_A = .45f; const val GROW_B = 2.9f; const val BUD = 2.55f; const val GATHER = 2.65f
    const val BLOOM = 3.45f; const val BLOOM_LEN = 1.8f; const val SIDE = 4.4f; const val SETTLE = 7.2f
}

internal fun c01(x: Float) = x.coerceIn(0f, 1f)
internal fun smoothF(x: Float): Float { val t = c01(x); return t * t * (3 - 2 * t) }
internal fun smootherF(x: Float): Float { val t = c01(x); return t * t * t * (t * (t * 6 - 15) + 10) }
internal fun easeBackF(x: Float): Float { val t = c01(x) - 1f; return 1f + 2.6f * t * t * t + 1.6f * t * t }
private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** 网格写入器：第一次只数点、记索引；之后每次按同样的顺序把点写进 [buf]。写入时先经过当前的局部→植株变换 */
internal class BloomOut {
    var buf: VertBuf? = null; var n = 0; val ix = ArrayList<Int>(); var first = true
    private var ox = 0f; private var oy = 0f; private var oz = 0f; private var s = 1f
    private var ax = 1f; private var ay = 0f; private var az = 0f; private var bx = 0f; private var by = 1f; private var bz = 0f; private var cx = 0f; private var cy = 0f; private var cz = 1f
    fun identity() { ox = 0f; oy = 0f; oz = 0f; s = 1f; ax = 1f; ay = 0f; az = 0f; bx = 0f; by = 1f; bz = 0f; cx = 0f; cy = 0f; cz = 1f }
    /** 局部 x→[r]，y→[u]，z→[f]，原点 [o]，缩放 [k] */
    fun frame(o: FloatArray, r: FloatArray, u: FloatArray, f: FloatArray, k: Float) {
        ox = o[0]; oy = o[1]; oz = o[2]; s = k; ax = r[0]; ay = r[1]; az = r[2]; bx = u[0]; by = u[1]; bz = u[2]; cx = f[0]; cy = f[1]; cz = f[2] }
    fun v(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, u: Float = .5f, w: Float = .02f) {
        val q = buf
        if (q != null) { val i = n * 3
            q.p[i] = ox + (ax * x + bx * y + cx * z) * s; q.p[i + 1] = oy + (ay * x + by * y + cy * z) * s; q.p[i + 2] = oz + (az * x + bz * y + cz * z) * s
            q.c[i] = r.coerceIn(0f, 1f); q.c[i + 1] = g.coerceIn(0f, 1f); q.c[i + 2] = b.coerceIn(0f, 1f); q.uv[n * 2] = u; q.uv[n * 2 + 1] = w }
        n++
    }
    fun v(x: Float, y: Float, z: Float, c: FloatArray, k: Float = 1f, u: Float = .5f, w: Float = .02f) = v(x, y, z, c[0] * k, c[1] * k, c[2] * k, u, w)
    fun tri(a: Int, b: Int, c: Int) { if (first) { ix += a; ix += b; ix += c } }
    fun grid(o: Int, nu: Int, nv: Int) { for (j in 0 until nv - 1) for (i in 0 until nu - 1) { val a = o + j * nu + i; tri(a, a + nu, a + 1); tri(a + 1, a + nu, a + nu + 1) } }
}

internal class BloomShape(val sp: BloomSpecies, private val seed: Int) {
    private companion object {
        val GREEN_DARK = BloomSpecies.rgb(0x4A7A2C); val GREEN = BloomSpecies.rgb(0x7DB04A); val GREEN_LIGHT = BloomSpecies.rgb(0xA8D06A); val LEAF_EDGE = BloomSpecies.rgb(0x5A9636)
        const val TAU = (PI * 2).toFloat(); const val R = 20; const val RB = 10; const val SIDES = 6
    }
    class State(val k: Float, val budS: Float, val bl: Float, val side: Float)

    /** 花茎（三次贝塞尔，4 个控制点 × xyz）、侧枝、三片叶子 [位置, 朝向角, 长, 宽] */
    val curve = FloatArray(12); private val branch = FloatArray(12); private val leaves: Array<FloatArray>
    /** 花头朝向看花的人：植株局部的水平方向 */
    var toUser = floatArrayOf(0f, 0f, 1f)

    init {
        val r = Random(seed); val h = sp.stem * (.93f + .12f * r.nextFloat()); val la = r.nextFloat() * TAU; val lm = .03f + .04f * r.nextFloat()
        val lx = cos(la) * lm; val lz = sin(la) * lm
        floatArrayOf(0f, 0f, 0f, lx * .2f - lz * .3f, h * .33f, lz * .2f + lx * .3f, lx * .8f + lz * .2f, h * .68f, lz * .8f - lx * .2f, lx, h, lz).copyInto(curve)
        val a1 = r.nextFloat() * TAU
        leaves = arrayOf(floatArrayOf(.16f, a1, .13f, .030f), floatArrayOf(.34f, a1 + 2.6f, .11f, .027f), floatArrayOf(.58f, a1 + 4.4f, .075f, .020f))
        val b0 = bez(curve, .5f); val dx = cos(a1 + 1.3f); val dz = sin(a1 + 1.3f)
        floatArrayOf(b0[0], b0[1], b0[2], b0[0] + dx * .035f, b0[1] + .05f, b0[2] + dz * .035f, b0[0] + dx * .07f, b0[1] + .12f, b0[2] + dz * .07f, b0[0] + dx * .075f, b0[1] + .17f, b0[2] + dz * .075f).copyInto(branch)
    }

    fun state(t: Float) = State(smootherF((t - BloomTime.GROW_A) / (BloomTime.GROW_B - BloomTime.GROW_A)),
        .18f * smootherF((t - BloomTime.GROW_A) / 2.4f) + .82f * easeBackF((t - BloomTime.BUD) / .75f),
        c01((t - BloomTime.BLOOM) / BloomTime.BLOOM_LEN), .5f * smoothF((t - BloomTime.SIDE) / 1.7f))

    /** 主花花头中心（植株局部），粒子和光晕围着它 */
    fun headCenter(st: State): FloatArray { val tip = bez(curve, st.k); val up = headUp(st); val k = .02f * st.budS; return floatArrayOf(tip[0] + up[0] * k, tip[1] + up[1] * k, tip[2] + up[2] * k) }
    private fun headUp(st: State): FloatArray { val t = bezT(curve, max(st.k, .01f)); val w = .2f + .45f * st.bl; return norm(t[0] + toUser[0] * w, t[1] + toUser[1] * w, t[2] + toUser[2] * w) }

    /** 按时间 [t] 写整株花。第一次调用（[o].first）时只数点和建索引 */
    fun build(o: BloomOut, t: Float) {
        val st = state(t); o.n = 0
        // 主茎
        val pts = FloatArray(R * 3); val rad = FloatArray(R)
        for (i in 0 until R) { val s = st.k * i / (R - 1); bez(curve, s).copyInto(pts, i * 3); rad[i] = lerp(.0074f, .0044f, s) * (.4f + .6f * smoothF(st.k * 1.6f)) * (if (i == R - 1 && st.k < 1f) .6f else 1f) }
        o.identity(); tube(o, pts, rad) { v, c -> val m = v * st.k; floatArrayOf(lerp(GREEN_DARK[0], GREEN[0], m) * (.9f + .1f * c), lerp(GREEN_DARK[1], GREEN[1], m) * (.9f + .1f * c), lerp(GREEN_DARK[2], GREEN[2], m) * (.9f + .1f * c)) }
        // 叶子：花茎长过它们的位置后才舒展开
        for (lf in leaves) leaf(o, bez(curve, min(lf[0], st.k)), cos(lf[1]), sin(lf[1]), lf[2], lf[3], smoothF((st.k - lf[0]) / .38f))
        // 侧枝 + 小花苞
        val kb = smoothF((st.k - .55f) / .45f); val bp = FloatArray(RB * 3); val br = FloatArray(RB)
        for (i in 0 until RB) { val s = kb * i / (RB - 1); bez(branch, s).copyInto(bp, i * 3); br[i] = lerp(.0036f, .0026f, s) * (.3f + .7f * kb) }
        tube(o, bp, br) { v, _ -> floatArrayOf(lerp(GREEN[0], GREEN_LIGHT[0], v * .5f), lerp(GREEN[1], GREEN_LIGHT[1], v * .5f), lerp(GREEN[2], GREEN_LIGHT[2], v * .5f)) }
        val bt = bezT(branch, max(kb, .01f))
        headAt(o, bez(branch, kb), norm(bt[0] + toUser[0] * .3f, bt[1] + toUser[1] * .3f, bt[2] + toUser[2] * .3f), .5f * smoothF((kb - .2f) / .8f), st.side, seed + 99)
        // 主花
        headAt(o, bez(curve, st.k), headUp(st), st.budS, st.bl, seed)
    }

    private fun headAt(o: BloomOut, tip: FloatArray, up: FloatArray, s: Float, bl: Float, seed: Int) {
        val ref = if (abs(up[1]) < .95f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val rx = cross(up, ref).let { norm(it[0], it[1], it[2]) }; val fz = cross(rx, up)
        o.frame(tip, rx, up, fz, max(s, .0005f)); head(o, bl, seed); o.identity()
    }

    private inline fun tube(o: BloomOut, pts: FloatArray, radius: FloatArray, col: (Float, Float) -> FloatArray) {
        val n = radius.size; val o0 = o.n
        for (r in 0 until n) {
            val a = max(r - 1, 0) * 3; val b = min(r + 1, n - 1) * 3
            var tx = pts[b] - pts[a]; var ty = pts[b + 1] - pts[a + 1]; var tz = pts[b + 2] - pts[a + 2]; val l = sqrt(tx * tx + ty * ty + tz * tz)
            if (l < 1e-7f) { tx = 0f; ty = 1f; tz = 0f } else { tx /= l; ty /= l; tz /= l }
            val ref = if (abs(tx) > .9f) floatArrayOf(0f, 0f, 1f) else floatArrayOf(1f, 0f, 0f)
            val s1 = cross(floatArrayOf(tx, ty, tz), ref).let { norm(it[0], it[1], it[2]) }; val s2 = cross(floatArrayOf(tx, ty, tz), s1)
            for (i in 0 until SIDES) { val an = i / SIDES.toFloat() * TAU; val c = cos(an); val s = sin(an); val w = radius[r]
                val cc = col(r / (n - 1f), c)
                o.v(pts[r * 3] + (s1[0] * c + s2[0] * s) * w, pts[r * 3 + 1] + (s1[1] * c + s2[1] * s) * w, pts[r * 3 + 2] + (s1[2] * c + s2[2] * s) * w, cc) }
        }
        for (r in 0 until n - 1) for (i in 0 until SIDES) { val a = o0 + r * SIDES + i; val b = o0 + r * SIDES + (i + 1) % SIDES; o.tri(a, a + SIDES, b); o.tri(b, a + SIDES, b + SIDES) }
    }

    /** 叶子：从 at 沿 (dx,0,dz) 伸出，年轻时卷成筒、立着，长大后舒展、拱起再垂下 */
    private fun leaf(o: BloomOut, at: FloatArray, dx: Float, dz: Float, len: Float, wd: Float, g: Float) {
        val nu = 5; val nv = 10; val o0 = o.n; val sx = -dz; val sz = dx; val roll = 1f - g          // side = dir × up
        val l = len * (.12f + .88f * g); val w = wd * (.35f + .65f * g)
        for (j in 0 until nv) {
            val v = j / (nv - 1f); val wv = w * max(.06f, sin(PI.toFloat() * v.pow(.72f)).coerceAtLeast(0f).pow(.9f))
            val fwd = l * v * (1 - .15f * v) * (.45f + .55f * g); val rise = l * (.62f * v - .80f * v * v) * (.55f + .45f * g) + roll * l * v * .9f
            for (i in 0 until nu) { val u = i / (nu - 1f) * 2 - 1; val lift = .32f * abs(u) * wv + roll * 1.7f * u * u * wv; val m = 1 - abs(u); val k = .84f + .16f * v
                o.v(at[0] + dx * fwd + sx * u * wv, at[1] + rise + lift, at[2] + dz * fwd + sz * u * wv,
                    lerp(LEAF_EDGE[0], GREEN_LIGHT[0], m) * k, lerp(LEAF_EDGE[1], GREEN_LIGHT[1], m) * k, lerp(LEAF_EDGE[2], GREEN_LIGHT[2], m) * k) }
        }
        o.grid(o0, nu, nv)
    }

    /** 花头（局部坐标：原点在花托，+Y 朝外）：花萼 + 花瓣 + 花心 + 花蕊 */
    private fun head(o: BloomOut, bl: Float, seed: Int) {
        val r = Random(seed); val k0 = sp.len / .085f
        val R0 = FloatArray(12); val Y0 = FloatArray(12); val A0 = FloatArray(12)
        // 花萼：花苞时抱紧，开花后向下翻
        for (i in 0 until 5) {
            val th = i / 5f * TAU + .3f; val ct = cos(th); val st = sin(th); val o0 = o.n
            var rr = .005f; var y = -.003f
            for (j in 0 until 5) { val v = j / 4f; val a = lerp(1.32f, -.45f, smoothF(bl * 1.4f)) - .25f * v * v
                if (j > 0) { val d = .028f * k0 / 4f; rr += cos(a) * d; y += sin(a) * d }; R0[j] = rr; Y0[j] = y; A0[j] = a }
            for (j in 0 until 5) { val v = j / 4f; val w = .011f * k0 * sin(PI.toFloat() * min(.95f, .12f + v * .88f))
                for (ii in 0 until 3) { val u = ii - 1f; val s = u * w; val off = .4f * w * u * u; val rx = R0[j] - sin(A0[j]) * off; val yy = Y0[j] + cos(A0[j]) * off; val m = v * .8f
                    o.v(rx * ct - s * st, yy, rx * st + s * ct, lerp(GREEN_DARK[0], GREEN_LIGHT[0], m), lerp(GREEN_DARK[1], GREEN_LIGHT[1], m), lerp(GREEN_DARK[2], GREEN_LIGHT[2], m)) } }
            o.grid(o0, 3, 5)
        }
        // 花瓣：外层先开，里层更小、更直立；每片自带一点随机
        val nu = 9; val nv = 12; val n = sp.per * sp.layers
        for (k in 0 until n) {
            val layer = k / sp.per; val i0 = k % sp.per; val d = if (sp.layers > 1) layer / (sp.layers - 1f) else 0f
            val jit = r.nextFloat() - .5f; val big = (1 + jit * .12f) * (1 - sp.shrink * d)
            val th = (i0 + .5f + layer * sp.twist) / sp.per * TAU + (r.nextFloat() - .5f) * .15f; val ph = r.nextFloat() * 6.28f; val tone = .95f + .07f * r.nextFloat()
            val ct = cos(th); val st = sin(th)
            val order = layer / sp.layers.toFloat() + i0 / (sp.per * sp.layers).toFloat() * .6f
            val b = easeBackF((bl - order * .42f) / .58f); val bc = c01(b)
            val len = sp.len * big; val wm = sp.width * len * (.5f + .5f * bc)
            var rr = .004f + .004f * (1 - d); var y = .002f + d * .004f
            for (j in 0 until nv) { val v = j / (nv - 1f)
                val aO = sp.open + sp.rise * d - sp.curl * v * v; val aC = 1.30f + .75f * v * v * (1 - .3f * d); val a = aC + (aO - aC) * b
                if (j > 0) { val dv = len / (nv - 1); rr += cos(a) * dv; y += sin(a) * dv }; R0[j] = rr; Y0[j] = y; A0[j] = a }
            val o0 = o.n
            for (j in 0 until nv) {
                val v = j / (nv - 1f); val prof = (.14f + .86f * v.pow(.6f)) * sqrt(max(0f, 1 - v.pow(sp.tip))); val w = wm * prof
                val sa = sin(A0[j]); val ca = cos(A0[j])
                for (i in 0 until nu) {
                    val u = i / (nu - 1f) * 2 - 1
                    val back = sp.notch * len * v * v * v * (1 - abs(u)).let { it * it }
                    val off = sp.cup * w * u * u * (.4f + .6f * bc) + sp.ruffle * big * sin(u * sp.rufF + ph + v * 4) * v * v * bc
                    val rx = R0[j] - ca * back - sa * off; val yy = Y0[j] - sa * back + ca * off; val s = u * w
                    val e = c01(smoothF((v - .3f) / .7f) * .85f + .3f * abs(u) * v); val g = c01(exp(-v * v * 9) + .3f * exp(-u * u * 7) * (1 - v))
                    val kk = tone * (1 - .08f * d); val bt = sp.cBlotch; val bw = if (bt != null) exp(-v * v * 26) * .92f else 0f
                    fun ch(c: Int): Float { val m0 = lerp(sp.cMid[c], sp.cEdge[c], e); val m1 = lerp(m0, sp.cBase[c], g); return (if (bt != null) lerp(m1, bt[c], bw) else m1) * kk }
                    o.v(rx * ct - s * st, yy, rx * st + s * ct, ch(0), ch(1), ch(2), .06f + .88f * (u * .5f + .5f), .1f + .88f * v)
                }
            }
            o.grid(o0, nu, nv)
        }
        // 花心：微微隆起的圆盘
        val sc = .35f + .65f * c01(bl); val rd = sp.eye * .10f * sp.len * (.6f + .4f * sc); val hd = .25f * rd; val o0 = o.n
        o.v(0f, .004f + hd, 0f, sp.cHeart)
        for (ring in 0..1) for (i in 0 until 12) { val a = i / 12f * TAU; val rr = if (ring == 1) rd else rd * .55f
            o.v(cos(a) * rr, .004f + (if (ring == 1) 0f else hd * .7f), sin(a) * rr, sp.cHeart, if (ring == 1) .72f else if (i % 2 == 1) .92f else 1.04f) }
        for (i in 0 until 12) { val j = (i + 1) % 12; o.tri(o0, o0 + 1 + i, o0 + 1 + j); o.tri(o0 + 1 + i, o0 + 13 + i, o0 + 1 + j); o.tri(o0 + 1 + j, o0 + 13 + i, o0 + 13 + j) }
        // 花蕊：细丝 + 花药
        for (i in 0 until sp.stN) {
            val a = i / sp.stN.toFloat() * TAU + r.nextFloat() * .2f; val ls = sp.stH * sp.len * (.3f + .7f * sc) * (.8f + .4f * r.nextFloat()); val sp2 = sp.stR * sp.len * (.3f + .7f * sc) * (.8f + .4f * r.nextFloat())
            val ca = cos(a); val sa = sin(a); val bx = ca * rd * .5f; val bz = sa * rd * .5f; val tx = ca * (rd * .5f + sp2); val ty = .006f + ls; val tz = sa * (rd * .5f + sp2)
            val hw = .0007f; val aw = .0022f * sp.antherL; val sdx = -sa; val sdz = ca; val f = sp.cFil; val an = sp.cAnther; val p = o.n
            o.v(bx + sdx * hw, .006f, bz + sdz * hw, f); o.v(bx - sdx * hw, .006f, bz - sdz * hw, f); o.v(tx - sdx * hw, ty, tz - sdz * hw, f); o.v(tx + sdx * hw, ty, tz + sdz * hw, f)
            o.tri(p, p + 1, p + 2); o.tri(p, p + 2, p + 3)
            val q = o.n
            o.v(tx + sdx * aw, ty, tz + sdz * aw, an); o.v(tx, ty + aw * .7f, tz, an); o.v(tx - sdx * aw, ty, tz - sdz * aw, an); o.v(tx, ty - aw * .7f, tz, an)
            o.tri(q, q + 1, q + 2); o.tri(q, q + 2, q + 3)
        }
    }
}

/** 由三角形累加出顶点法线 */
internal fun bloomNormals(b: VertBuf, n: Int, ix: IntArray) {
    java.util.Arrays.fill(b.m, 0, n * 3, 0f)
    var i = 0
    while (i < ix.size) {
        val a = ix[i] * 3; val c = ix[i + 1] * 3; val d = ix[i + 2] * 3; i += 3
        val ux = b.p[c] - b.p[a]; val uy = b.p[c + 1] - b.p[a + 1]; val uz = b.p[c + 2] - b.p[a + 2]
        val vx = b.p[d] - b.p[a]; val vy = b.p[d + 1] - b.p[a + 1]; val vz = b.p[d + 2] - b.p[a + 2]
        val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
        for (q in intArrayOf(a, c, d)) { b.m[q] += nx; b.m[q + 1] += ny; b.m[q + 2] += nz }
    }
    for (k in 0 until n) { val q = k * 3; val l = sqrt(b.m[q] * b.m[q] + b.m[q + 1] * b.m[q + 1] + b.m[q + 2] * b.m[q + 2])
        if (l > 1e-12f) { b.m[q] /= l; b.m[q + 1] /= l; b.m[q + 2] /= l } else { b.m[q] = 0f; b.m[q + 1] = 1f; b.m[q + 2] = 0f } }
}

internal fun bez(c: FloatArray, s: Float): FloatArray { val u = 1 - s; val a = u * u * u; val b = 3 * u * u * s; val d = 3 * u * s * s; val e = s * s * s
    return FloatArray(3) { i -> a * c[i] + b * c[3 + i] + d * c[6 + i] + e * c[9 + i] } }
internal fun bezT(c: FloatArray, s: Float): FloatArray { val u = 1 - s
    return FloatArray(3) { i -> 3 * u * u * (c[3 + i] - c[i]) + 6 * u * s * (c[6 + i] - c[3 + i]) + 3 * s * s * (c[9 + i] - c[6 + i]) }.let { norm(it[0], it[1], it[2]) } }
internal fun norm(x: Float, y: Float, z: Float): FloatArray { val l = sqrt(x * x + y * y + z * z); return if (l < 1e-9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(x / l, y / l, z / l) }
internal fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
