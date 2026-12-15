package com.example.secretgarden.scenes.garden

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 章节手势演示（design/chapter-gestures 交接包，source/movement.js、hand.js 的移植）。纯计算，不碰引擎。
 *
 * 手模：WebXR generic-hand 网格（4933 点），MRTK 的 Open / Flat / Pinch / Grab 姿势是同一网格的几组顶点，
 * 姿势之间直接按顶点插值。assets/hints/hand.bin 由交接包 hand.json 转成（int16 × 0.01，单位约为毫米）。
 *
 * 坐标沿用网页：一格演示是 400 × 374 的画布，X 向右、Y 向下、Z 朝向观者；这里输出的是格子局部坐标（米），
 * 原点在画布 (200, 188)，x 向右、y 向上、z 朝向观者，每个画布单位 [M] 米。网页里的透视只用于 2D 叠加层，这里是真三维，不用。
 */
internal class HandModel(bytes: ByteArray) {
    val nv: Int; val idx: IntArray; val base: FloatArray; val poses = HashMap<String, List<FloatArray>>()
    init {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        check(b.get() == 'H'.code.toByte() && b.get() == 'N'.code.toByte() && b.get() == 'D'.code.toByte() && b.get() == '1'.code.toByte()) { "hand.bin" }
        nv = b.int; val ni = b.int
        idx = IntArray(ni) { b.short.toInt() and 0xFFFF }
        if (ni * 2 % 4 != 0) b.position(b.position() + 4 - ni * 2 % 4)
        fun arr() = FloatArray(nv * 3) { b.short * .01f }
        base = arr()
        for (k in listOf("Open", "Flat", "Pinch", "Grab")) { val c = b.int; poses[k] = List(c) { arr() } }
    }
}

internal class GestureMotion(private val model: HandModel?) {
    companion object {
        /** 一格宽 0.20 m（画布 400 单位） */
        const val M = .20f / 400f
        const val TAU = (PI * 2).toFloat()
        val NAMES = listOf("Open", "Flat", "Pinch", "Grab")
        private val LIGHT = run { val l = sqrt(.5f * .5f + .72f * .72f + .48f * .48f); floatArrayOf(-.5f / l, .72f / l, .48f / l) }
        fun clamp(x: Float) = x.coerceIn(0f, 1f)
        fun smooth(x: Float): Float { val t = clamp(x); return t * t * (3 - 2 * t) }
        fun ramp(v: Float, a: Float, b: Float) = smooth((v - a) / (b - a))
        fun arc(v: Float, a: Float, b: Float) = clamp((v - a) / (b - a))
        fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
        private fun sstep(e0: Float, e1: Float, x: Float) = smooth((x - e0) / (e1 - e0))
        /** 每个演示的周期（秒） */
        fun period(i: Int) = if (i == 2) 6f else 3f
    }

    // —— 输出：手（最多两只），每点位置 xyz（米）和颜色 rgba（0..1，未做线性化） ——
    val nv = model?.nv ?: 0
    val pos = FloatArray(2 * nv * 3); val col = FloatArray(2 * nv * 4)
    var hands = 0; private set
    private val tmp = FloatArray(nv * 3); private val nrm = FloatArray(nv * 3)

    // —— 输出：小光点（轨迹引导、花茎），x y z（米）、直径（米）、rgba ——
    val dots = Dots(200)
    // —— 输出：花头（雏菊贴片），x y z、直径、旋转、alpha、是否桃色 ——
    val heads = Heads(16)

    class Dots(val cap: Int) { val x = FloatArray(cap); val y = FloatArray(cap); val z = FloatArray(cap); val d = FloatArray(cap); val r = FloatArray(cap); val g = FloatArray(cap); val b = FloatArray(cap); val a = FloatArray(cap); var n = 0
        fun add(cx: Float, cy: Float, cz: Float, size: Float, cr: Float, cg: Float, cb: Float, ca: Float) { if (n >= cap) return
            x[n] = (cx - 200f) * M; y[n] = (188f - cy) * M; z[n] = cz * M; d[n] = size * M; r[n] = cr; g[n] = cg; b[n] = cb; a[n] = ca; n++ } }
    class Heads(val cap: Int) { val x = FloatArray(cap); val y = FloatArray(cap); val z = FloatArray(cap); val d = FloatArray(cap); val rot = FloatArray(cap); val a = FloatArray(cap); val peach = BooleanArray(cap); var n = 0
        fun add(cx: Float, cy: Float, cz: Float, r: Float, ang: Float, fade: Float, p: Boolean) { if (n >= cap) return
            x[n] = (cx - 200f) * M; y[n] = (188f - cy) * M; z[n] = cz * M; d[n] = r * 2.9f * M; rot[n] = -ang; a[n] = clamp(fade); peach[n] = p; n++ } }

    // 当前这只手的摆放，供 [hp] 把手上的点换到画布坐标
    private var hSide = 1f; private var hX = 0f; private var hY = 0f; private var hZ = 0f; private var hS = 1f
    private var cr = 1f; private var sr = 0f; private var cp = 1f; private var sp = 0f; private var cf = 1f; private var sf = 0f
    private var withMesh = true

    /** 第 [i] 个演示（0 向前走、1 向后退、2 抛花、3 挥花束）在时间 [t]（秒）的样子；[mesh] = false 时只算光点和花（主线程用） */
    fun frame(i: Int, t: Float, mesh: Boolean) {
        withMesh = mesh && model != null; hands = 0; dots.n = 0; heads.n = 0
        val phase = t * TAU / 3f
        if (i < 2) {
            for (side in intArrayOf(-1, 1)) {
                val a = phase + (if (side == 1) PI.toFloat() else 0f)
                val reach = if (i == 0) cos(a) else -cos(phase); val pull = if (i == 0) sin(a) else sin(phase)
                val x = 200f + side * (if (i == 0) 108f + 10f * pull else 101f + 5f * reach)
                val y = if (i == 0) 249f - 34f * reach + 13f * pull else 262f - 18f * reach
                val z = -(if (i == 0) 100f else 147f) * reach
                if (i == 0) guide({ u -> floatArrayOf(200f + side * (158f + 10f * sin(u * 3.14f)), 112f + 126f * u, 80f - 140f * u) }, (1f - reach) / 2f, .32f + .68f * clamp(.5f + .65f * pull))
                else guide({ u -> floatArrayOf(200f + side * (158f + 10f * sin(u * 3.14f)), 257f - 143f * u, 65f - 155f * u) }, (1f + reach) / 2f, .88f)
                human(side.toFloat(), x, y, z, 1.02f, -side * (if (i == 0) .21f + .095f * pull else .15f),
                    if (i == 0) -.47f - .17f * reach - .12f * pull else -.24f + .19f * reach, if (i == 0) .60f + .18f * pull else .14f,
                    if (i == 0) "Open" else "Flat", if (i == 0) .54f + .32f * reach else .72f + .16f * reach)
            }
        } else if (i == 2) {
            val u = (t % 6f) / 6f
            val grip = ramp(u, .035f, .23f) * (1 - ramp(u, .433f, .55f)); val load = ramp(u, .23f, .38f); val cast = ramp(u, .37f, .53f); val back = ramp(u, .64f, .96f); val f = arc(u, .465f, .84f)
            val x = 99 - 24 * load + 77 * cast - 53 * back; val y = 267 + 32 * load - 77 * cast + 45 * back
            human(-1f, x, y, 31 * load - 107 * cast + 76 * back, 1.13f, .25f - .24f * load + .56f * cast - .32f * back, .035f - .52f * (cast - back), 1.03f + .06f * grip - .45f * (cast - back), "Pinch", grip)
            val grab = hp(-12f, 113f, -70f); val rest = floatArrayOf(216f, 161f, -28f)
            val flight = floatArrayOf(241 + 135 * f, 144 - 165 * sin(f * 2.30f) + 105 * f, -108 - 133 * f)
            val c = ramp(u, .07f, .215f); val m = ramp(u, .433f, .49f); val reset = ramp(u, .845f, .92f)
            val p = FloatArray(3) { k -> mix(mix(mix(rest[k], grab[k], c), flight[k], m), rest[k], reset) }
            val angle = -.17f + .59f * cast + 1.83f * f - 2.42f * reset
            guide({ q -> floatArrayOf(248 + 133 * q, 133 - 294 * q + 293 * q * q, -108 - 133 * q) }, f, .79f)
            flower(p[0] - sin(angle) * 22, p[1] + cos(angle) * 22, p[2], 82f, angle, 26f, 1 - ramp(u, .75f, .84f) + ramp(u, .92f, .999f), false)
        } else {
            val a = sin(phase); val swing = .51f * a
            human(1f, 228 + 6 * a, 294 + 7 * cos(phase * 2), 18 * cos(phase), 1.15f, swing + .06f, -.56f, 1.78f, "Grab", .93f)
            val p = hp(-7f, 69f, -32f); val angle = swing - .15f
            for (j in -2..2) { val ang = angle + j * .315f; val len = 101f - abs(j) * 10f
                flower(p[0] + j * 1.6f + 30 * sin(angle), p[1] - 30 * cos(angle), p[2] + j * 4f, len, ang, 19f + (2 - abs(j)) * 3f, 1f, abs(j) == 1) }
            for (j in -1..1) line(p[0] + 3 * j + 32 * sin(angle), p[1] - 32 * cos(angle), p[0] + j * 4 - 69 * sin(angle), p[1] + 65 * cos(angle), p[2], 9)
            for (j in 0 until 6) { val u = (t / 3f + j / 6f) % 1f; val sign = if (j % 2 == 1) 1f else -1f; val launch = sin(phase - u * TAU)
                heads.add(197 + launch * 90 + sign * u * 102, 117 - 80 * u + 71 * u * u + 17 * sin(j * 11f), -85 * u, 10 - 5 * u, t + j, ramp(u, 0f, .17f) * (1 - ramp(u, .58f, 1f)), j % 3 == 0) }
        }
    }

    /** 轨迹引导：34 段小点，当前进度附近更亮，末端一个箭头 */
    private inline fun guide(pts: (Float) -> FloatArray, progress: Float, alpha: Float) {
        var last = pts(1f)
        for (i in 0..34) { val u = i / 34f; val p = pts(u); val a = .16f + .7f * max(0f, 1 - abs(u - progress) * 3).pow(2)
            val al = (.06f + .038f * floor(a * 23f)) * alpha
            dots.add(p[0], p[1], p[2], (if (i % 3 == 0) 2.5f else 1.4f) * 2.4f, 1f, .88f, .59f, al); last = p }
        val p = pts(.91f); val dx = last[0] - p[0]; val dy = last[1] - p[1]; val l = sqrt(dx * dx + dy * dy).coerceAtLeast(.001f); val ux = dx / l; val uy = dy / l
        for (s in intArrayOf(-1, 1)) for (k in 1..4) { val w = k * 2.5f
            dots.add(last[0] - ux * w - uy * s * w * .4f, last[1] - uy * w + ux * s * w * .4f, last[2], 3.2f, 1f, .86f, .57f, .8f * alpha) }
    }

    /** 一枝花：从 (x, y) 沿角度 [ang] 长 [len] 的花茎（光点），顶端一朵雏菊 */
    private fun flower(x: Float, y: Float, z: Float, len: Float, ang: Float, r: Float, fade: Float, peach: Boolean) {
        val dx = len * sin(ang); val dy = -len * cos(ang); val a = clamp(fade)
        for (k in 0 until 12) { val u = (k + .5f) / 12f
            dots.add(x + dx * u, y + dy * u, z, 3.4f, if (k % 4 == 0) .97f else .72f, if (k % 4 == 0) .91f else .93f, if (k % 4 == 0) .66f else .61f, .55f * a) }
        // 两片叶子：茎上两处向两侧各点几颗
        for (s in intArrayOf(-1, 1)) { val q = if (s == 1) .42f else .61f
            for (k in 1..3) { val w = k / 3f; dots.add(x + dx * q + cos(ang) * s * r * w * .9f, y + dy * q - r * .5f * w, z, 3.2f, .74f, .97f, .64f, .45f * a) } }
        heads.add(x + dx, y + dy, z, r, ang, a, peach)
    }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, z: Float, n: Int) {
        for (k in 0 until n) { val u = k / (n - 1f); dots.add(mix(x0, x1, u), mix(y0, y1, u), z, 3.6f, .75f, .85f, .57f, .5f) }
    }

    private fun rotate(x: Float, y: Float, z: Float, out: FloatArray, o: Int) {
        val a = hSide * (x * cf + z * sf); val b = z * cf - x * sf; val h = y * cp - b * sp; val k = y * sp + b * cp
        out[o] = a * cr + h * sr; out[o + 1] = h * cr - a * sr; out[o + 2] = k
    }

    /** 手上的点（手模坐标）→ 画布坐标（X 右、Y 下、Z 朝观者） */
    private fun hp(x: Float, y: Float, z: Float): FloatArray { val o = FloatArray(3); rotate(x, y, z, o, 0); return floatArrayOf(hX + hS * o[0], hY - hS * o[1], hZ + hS * o[2]) }

    private fun human(side: Float, x: Float, y: Float, z: Float, size: Float, roll: Float, pitch: Float, yaw: Float, pose: String, amount: Float) {
        hSide = side; hX = x; hY = y; hZ = z; hS = size
        cr = cos(roll); sr = sin(roll); cp = cos(pitch); sp = sin(pitch); cf = cos(yaw); sf = sin(yaw)
        if (!withMesh || hands >= 2) return
        val md = model ?: return
        val set = listOf(md.base) + md.poses.getValue(pose); val q = clamp(amount) * (set.size - 1); val id = min(set.size - 2, floor(q).toInt()); val u = q - id
        val one = set[id]; val two = set[id + 1]
        for (k in 0 until nv * 3) tmp[k] = one[k] + u * (two[k] - one[k])
        // 摆到画布里（y 朝上），再换成米
        val o = hands * nv * 3
        val ox = x - 200f; val oy = 188f - y
        for (v in 0 until nv) { val k = v * 3; rotate(tmp[k], tmp[k + 1], tmp[k + 2], pos, o + k)
            pos[o + k] = (pos[o + k] * size + ox) * M; pos[o + k + 1] = (pos[o + k + 1] * size + oy) * M; pos[o + k + 2] = (pos[o + k + 2] * size + z) * M }
        // 法线（摆好之后算，左手镜像后朝向会翻，着色按双面处理，不受影响）
        java.util.Arrays.fill(nrm, 0f); val ix = md.idx
        var t = 0
        while (t < ix.size) {
            val a = o + 3 * ix[t]; val b = o + 3 * ix[t + 1]; val c = o + 3 * ix[t + 2]
            val ux = pos[b] - pos[a]; val uy = pos[b + 1] - pos[a + 1]; val uz = pos[b + 2] - pos[a + 2]
            val wx = pos[c] - pos[a]; val wy = pos[c + 1] - pos[a + 1]; val wz = pos[c + 2] - pos[a + 2]
            val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
            for (s in 0..2) { val q2 = 3 * ix[t + s]; nrm[q2] += nx; nrm[q2 + 1] += ny; nrm[q2 + 2] += nz }
            t += 3
        }
        // 着色（hand.js 片元着色器的逐点版本）：指尖更亮更实，边缘一圈亮，手腕往下渐隐
        val co = hands * nv * 4
        for (v in 0 until nv) {
            val k = v * 3; var nx = nrm[k]; var ny = nrm[k + 1]; var nz = nrm[k + 2]; val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 1e-12f) { nx /= l; ny /= l; nz /= l } else { nx = 0f; ny = 0f; nz = 1f }
            if (nz < 0f) { nx = -nx; ny = -ny; nz = -nz }
            val h = md.base[k + 1]
            val edge = (1 - abs(nz)).let { it * it }; val lit = .59f + .41f * (nx * LIGHT[0] + ny * LIGHT[1] + nz * LIGHT[2])
            val finger = sstep(44f, 161f, h); val tip = sstep(116f, 166f, h)
            val al = (.13f + .13f * lit + .42f * finger + .26f * tip + .48f * edge).coerceIn(0f, .98f) * sstep(-62f, 34f, h)
            val kk = .26f + .49f * lit + .24f * tip + .28f * edge; val m = .27f + finger * .56f + .15f * edge
            val c = co + v * 4
            col[c] = mix(.61f, 1f, m) * kk; col[c + 1] = mix(.79f, .992f, m) * kk; col[c + 2] = mix(.76f, .943f, m) * kk; col[c + 3] = al
        }
        hands++
    }
}
