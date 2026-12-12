package com.example.secretgarden.scenes.reality

import android.graphics.Bitmap
import android.graphics.Color
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** 顶点工作区：位置、法线、颜色（sRGB 0..1）、uv */
internal class VertBuf(val n: Int) { val p = FloatArray(n * 3); val m = FloatArray(n * 3); val c = FloatArray(n * 3); val uv = FloatArray(n * 2) }

/** 花形：每层 [per] 片、共 [layers] 层花瓣，每片 nu×nv 个点。SPIKE 花穗、CLOUD 满天星、STAR 小星星另算 */
internal enum class Form(val per: Int, val layers: Int, val nu: Int, val nv: Int) {
    OPEN(5, 1, 9, 10), TULIP(3, 2, 9, 9), DAISY(16, 1, 3, 6), PEONY(6, 3, 6, 6), PETAL(1, 1, 7, 8), SPIKE(0, 0, 0, 0), CLOUD(0, 0, 0, 0), STAR(0, 0, 0, 0)
}

/** 颜色从花心 [base] 过渡到花瓣中段 [mid]、边缘 [edge]；其余是花形参数 */
internal class Species(
    val form: Form, val edge: Int, val mid: Int, val base: Int, val width: Float, val open: Float, val curl: Float,
    val cup: Float, val ruffle: Float, val notch: Float, val uneven: Float, val heart: Int = 0xF9B52A, val eye: Float = 1f, val tall: Float = 1f, val size: Float = 1f) {
    val verts: Int = Blossom.count(form)
    val idx: IntArray = Blossom.index(form)
}

/**
 * 用代码"捏"出来的立体花：带弧度、卷边、细褶的薄花瓣 + 花蕊 + 花萼，颜色从花心向边缘渐变，像逆光下的真花。
 * 花的局部坐标：原点在花托，+Y 是花朝向的方向，花瓣长度为 1。
 */
internal object Blossom {
    private const val STAMEN = 9; private const val DOME = 17; private const val CALYX = 11; private const val EXTRA = STAMEN * 4 + DOME + CALYX
    private const val FLORETS = 30; private const val RIM = 15; private const val FL = RIM + 5          // 花穗 / 满天星：每朵小花 16 点 + 花梗 4 点
    const val STEM_R = 7; const val STEM_VERTS = STEM_R * 4; private const val LEAF_N = 6; const val LEAF_VERTS = LEAF_N * 3

    fun count(f: Form) = when (f) { Form.SPIKE, Form.CLOUD -> FLORETS * FL; Form.STAR -> 11; Form.PETAL -> f.nu * f.nv; else -> f.per * f.layers * f.nu * f.nv + EXTRA }
    fun index(f: Form): IntArray = ArrayList<Int>().apply {
        fun fan(o: Int, n: Int = 10) { for (i in 0 until n) addAll(listOf(o, o + 1 + i, o + 1 + (i + 1) % n)) }
        when (f) {
            Form.STAR -> fan(0)
            Form.SPIKE, Form.CLOUD -> for (k in 0 until FLORETS) { val o = k * FL; fan(o, RIM); val q = o + RIM + 1; addAll(listOf(q, q + 1, q + 2, q, q + 2, q + 3)) }
            else -> {
                val n = f.per * f.layers; for (k in 0 until n) grid(k * f.nu * f.nv, f.nu, f.nv)
                if (f != Form.PETAL) { var o = n * f.nu * f.nv
                    repeat(STAMEN) { addAll(listOf(o, o + 1, o + 2, o, o + 2, o + 3)); o += 4 }
                    for (i in 0 until 8) { val j = (i + 1) % 8; addAll(listOf(o, o + 1 + i, o + 1 + j)); addAll(listOf(o + 1 + i, o + 9 + i, o + 1 + j, o + 1 + j, o + 9 + i, o + 9 + j)) }
                    fan(o + DOME) }
            }
        }
    }.toIntArray()

    private fun open(e: Int, m: Int, b: Int, w: Float = .74f, o: Float = .62f, u: Float = .16f, h: Int = 0xF9B52A, z: Float = 1f) = Species(Form.OPEN, e, m, b, w, o, .95f, .26f, .045f, .05f, u, h, size = z)
    private fun tulip(e: Int, m: Int, b: Int) = Species(Form.TULIP, e, m, b, .62f, 1.36f, .16f, .62f, .015f, -.10f, 0f, tall = 1.25f, size = 1.05f)
    private fun daisy(e: Int, m: Int, b: Int, h: Int, eye: Float = 2.6f) = Species(Form.DAISY, e, m, b, .17f, .30f, .35f, .25f, .01f, .05f, .05f, h, eye, size = .78f)
    private fun peony(e: Int, m: Int, b: Int) = Species(Form.PEONY, e, m, b, .56f, .46f, .55f, .42f, .075f, .10f, .1f, 0xFFD36A, .8f, size = .95f)
    private fun spray(f: Form, e: Int, m: Int, b: Int, tall: Float) = Species(f, e, m, b, 0f, 0f, 0f, 0f, 0f, 0f, 0f, tall = tall, size = .62f)
    /** 花（会被抛出、种下） */
    val species = listOf(
        open(0xFF9CC4, 0xFFC9DE, 0xFFFFFA), open(0xFF5A2E, 0xF23A1C, 0xFFB03A, .78f, .74f, .1f, 0xE8E27A), open(0xFFFEF8, 0xFFF8EA, 0xFFE38A, .72f, .55f, .28f), open(0xFFB01E, 0xFF8E12, 0xFFD95A, .76f, .70f, .2f, 0xC9601A),
        open(0xC98BEE, 0xE0B8F6, 0xFFF6C8, .66f, .6f, .3f), open(0xFF8A78, 0xFFB09C, 0xFFF0CE, .72f, .66f), open(0xD3369A, 0xE865B4, 0xFFE0A0, .62f, .7f, .2f), open(0xFFD84A, 0xFFE57E, 0xFFB42A, .74f, .6f, .24f, 0xE98A18),
        tulip(0xFFC2D0, 0xF8527C, 0xFFF1C4), tulip(0xFFF3E4, 0xFFC6D2, 0xE9EFA8), tulip(0xFFB347, 0xF0402C, 0xFFD970),
        daisy(0xFFFFFF, 0xFFFBF0, 0xFFE9A8, 0xFFB81E), daisy(0xFF7A4A, 0xFF5C6E, 0xFFD08A, 0x7A2A20), daisy(0xFFD93B, 0xFFC214, 0xF58A10, 0xE07A10),
        peony(0xFFB3D4, 0xF25FA4, 0xE23A86), peony(0xFFF0E2, 0xFFD0C4, 0xFF9E8E))
    /** 陪衬：花穗和满天星 */
    val fillers = listOf(
        spray(Form.SPIKE, 0xB9A2FF, 0x7E6BE8, 0xFFF4C0, 1.5f), spray(Form.SPIKE, 0xFF9DB8, 0xF4587E, 0xFFE9C0, 1.4f), spray(Form.SPIKE, 0xFFC552, 0xFF9A2E, 0xFFF0B0, 1.35f),
        spray(Form.CLOUD, 0xFFFFFF, 0xFFFAF0, 0xFFD968, 1.05f), spray(Form.CLOUD, 0xFFFFFF, 0xFFF4F6, 0xFFC7D4, .95f), spray(Form.CLOUD, 0x8FC4FF, 0x5C93F2, 0xFFF6B8, .9f))
    /** 散落的单片花瓣、小星星 */
    val petals = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 14).map { species[it] }.map { Species(Form.PETAL, it.edge, it.mid, it.base, .62f, .42f, .75f, .42f, .05f, .05f, 0f) }
    val star = Species(Form.STAR, 0xFFFFFF, 0xFFF6DC, 0xFFFFFF, 0f, 0f, 0f, 0f, 0f, 0f, 0f)

    val stemIdx: IntArray = ArrayList<Int>().apply {
        for (r in 0 until STEM_R - 1) for (i in 0 until 4) { val a = r * 4 + i; val b = r * 4 + (i + 1) % 4; addAll(listOf(a, a + 4, b, b, a + 4, b + 4)) } }.toIntArray()
    val leafIdx: IntArray = ArrayList<Int>().apply { grid(0, 3, LEAF_N) }.toIntArray()

    private fun ArrayList<Int>.grid(o: Int, nu: Int, nv: Int) {
        for (j in 0 until nv - 1) for (i in 0 until nu - 1) { val a = o + j * nu + i; addAll(listOf(a, a + nu, a + 1, a + 1, a + nu, a + nu + 1)) } }

    private fun VertBuf.set(i: Int, x: Float, y: Float, z: Float, rgb: Int, k: Float = 1f, u: Float = 0.5f, v: Float = 0.01f) {
        p[i * 3] = x; p[i * 3 + 1] = y; p[i * 3 + 2] = z; rgb(i, rgb, k); uv[i * 2] = u; uv[i * 2 + 1] = v }
    private fun VertBuf.rgb(i: Int, c0: Int, k: Float) { c[i * 3] = (c0 shr 16 and 255) / 255f * k; c[i * 3 + 1] = (c0 shr 8 and 255) / 255f * k; c[i * 3 + 2] = (c0 and 255) / 255f * k }
    private fun VertBuf.nor(i: Int, x: Float, y: Float, z: Float) { val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f); m[i * 3] = x / l; m[i * 3 + 1] = y / l; m[i * 3 + 2] = z / l }

    /** 网格面片的法线：相邻点差分 */
    private fun VertBuf.gridNormals(o: Int, nu: Int, nv: Int) {
        for (j in 0 until nv) for (i in 0 until nu) {
            val a = (o + j * nu + maxOf(i - 1, 0)) * 3; val b = (o + j * nu + minOf(i + 1, nu - 1)) * 3
            val c0 = (o + maxOf(j - 1, 0) * nu + i) * 3; val d = (o + minOf(j + 1, nv - 1) * nu + i) * 3
            val ux = p[b] - p[a]; val uy = p[b + 1] - p[a + 1]; val uz = p[b + 2] - p[a + 2]
            val vx = p[d] - p[c0]; val vy = p[d + 1] - p[c0 + 1]; val vz = p[d + 2] - p[c0 + 2]
            nor(o + j * nu + i, uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx)
        }
    }

    private fun VertBuf.mix(q: Int, sp: Species, e: Float, g: Float, k: Float) { for (ch in 0 until 3) { val sh = 16 - ch * 8; fun c(x: Int) = (x shr sh and 255) / 255f
        val m0 = c(sp.mid) + (c(sp.edge) - c(sp.mid)) * e.coerceIn(0f, 1f); c[q * 3 + ch] = (m0 + (c(sp.base) - m0) * g.coerceIn(0f, 1f)) * k } }

    /** 五瓣小花（16 点；星星 11 点），朝 (nx,ny,nz) */
    private fun VertBuf.floret(o: Int, x: Float, y: Float, z: Float, n: Vector3, r: Float, sp: Species, tone: Float, deep: Float = .22f) {
        val a = unit(cross(n, if (abs(n.y) < .8f) Vector3(0f, 1f, 0f) else Vector3(1f, 0f, 0f))); val b = cross(n, a)
        set(o, x, y, z, sp.base); nor(o, n.x, n.y, n.z)
        val star = sp.form == Form.STAR; val m = if (star) 10 else RIM
        for (i in 0 until m) {
            val notch = if (star) i % 2 == 1 else i % 3 == 0; val t = if (star) i / 10f * 6.2832f else (i / 3 + floatArrayOf(0f, .30f, .70f)[i % 3]) / 5f * 6.2832f          // 每瓣两个圆肩 + 一个浅缺口
            val q = if (!notch) r else r * (if (star) .45f else .60f); val ca = cos(t) * q; val sa = sin(t) * q; val h = if (notch) 0f else r * deep; val p = o + 1 + i
            set(p, x + a.x * ca + b.x * sa + n.x * h, y + a.y * ca + b.y * sa + n.y * h, z + a.z * ca + b.z * sa + n.z * h, if (notch) sp.mid else sp.edge, tone); nor(p, n.x + a.x * ca / r * .4f, n.y + a.y * ca / r * .4f, n.z + b.z * sa / r * .4f) }
    }

    /** 花穗：小花绕着主茎螺旋排列，越往上越小、越含苞；满天星：细枝散开成一团 */
    private fun spray(b: VertBuf, o: Int, sp: Species, bloom: Float, seed: Int) {
        val r = Random(seed); val spike = sp.form == Form.SPIKE
        for (k in 0 until FLORETS) {
            val f = k / (FLORETS - 1f); val a = k * 2.4f + r.nextFloat() * .5f; val q = o + k * FL; val x: Float; val y: Float; val z: Float; val n: Vector3; val ry: Float
            val on = Geo.smooth((bloom * 1.5f - f * .5f) / 1f).coerceAtLeast(.22f)
            if (spike) { val w = .62f * (1f - f * .78f); x = cos(a) * w * on; z = sin(a) * w * on; y = -1.4f + 5.6f * f; ry = y - .25f; n = unit(Vector3(cos(a), .35f + f, sin(a))) }
            else { val e = .25f + 1.15f * r.nextFloat(); val w = 1.75f * sqrt(r.nextFloat()) * (.35f + .65f * bloom); x = cos(a) * w; z = sin(a) * w; y = e + .9f * (1f - w * .3f); ry = -1.2f + .5f * r.nextFloat(); n = unit(Vector3(x * .5f, 1f, z * .5f)) }
            b.floret(q, x, y, z, n, (if (spike) .50f * (1f - f * .55f) else .20f + .10f * r.nextFloat()) * on, sp, .90f + .12f * r.nextFloat(), if (spike) .35f else .25f)
            val t = if (spike) .02f else .012f; val g = if (spike) 0x7FA850 else 0x9DBB6A
            val e = q + RIM + 1; b.set(e, -t, ry, 0f, g); b.set(e + 1, t, ry, 0f, g); b.set(e + 2, x + t, y, z, g); b.set(e + 3, x - t, y, z, g); for (i in 0..3) b.nor(e + i, 0f, .6f, 1f)
        }
    }

    /** [bloom]：0 花苞 → 1 盛开。[seed] 决定每朵花的细微差别 */
    fun flower(b: VertBuf, o: Int, sp: Species, bloom: Float, seed: Int) {
        val f = sp.form
        if (f == Form.SPIKE || f == Form.CLOUD) { spray(b, o, sp, bloom, seed); return }
        if (f == Form.STAR) { b.floret(o, 0f, 0f, 0f, Vector3(0f, 1f, 0f), 1f, sp, 1f, .1f); return }
        val nu = f.nu; val nv = f.nv; val pv = nu * nv; val count = f.per * f.layers
        val r = Random(seed); val rho = FloatArray(nv); val hy = FloatArray(nv); val al = FloatArray(nv); val many = f == Form.DAISY
        for (k in 0 until count) {
            val layer = k / f.per; val i0 = k % f.per; val deep = if (f == Form.PEONY) layer / (f.layers - 1f) else 0f      // 重瓣：里层更小、更直立
            val jit = r.nextFloat() - .5f
            // 单瓣花上面两片稍大，像三色堇；每片再有一点随机
            val big = (1f + sp.uneven * (if (f != Form.OPEN) jit else if (k < 2) 1f else if (k == 3) .35f else -.4f) + jit * .10f) * (1f - .42f * deep) * (if (f == Form.TULIP && layer == 1) .95f else 1f)
            val th = (i0 + .5f + layer * .5f) / f.per * 2f * PI.toFloat() + (r.nextFloat() - .5f) * (if (many) .10f else .18f); val ph = r.nextFloat() * 6.28f
            val ct = cos(th); val st = sin(th); val wide = sp.width * (if (f == Form.TULIP) .72f + .28f * bloom else .42f + .58f * bloom) * big; val tilt = (r.nextFloat() - .5f) * (if (f == Form.TULIP) .08f else .26f) + deep * .62f
            var pr = (if (many) .20f else if (f == Form.PETAL) -.5f else .05f) * (1f - .6f * deep); var py = .02f + .014f * (k % 2) - (if (f == Form.TULIP) .1f else 0f); var pvv = 0f
            val tone = .95f + .07f * r.nextFloat()
            for (j in 0 until nv) {
                val v = 1f - (1f - j / (nv - 1f)).pow(1.5f)
                // 郁金香先向外鼓成杯底，再向上合拢
                val full = if (f == Form.TULIP) .25f + 1.28f * Geo.smooth(v / .45f) - .10f * v + tilt else sp.open + tilt - sp.curl * v * v
                val a = (if (f == Form.TULIP) 1.50f - .95f * (1f - Geo.smooth(v / .35f)) else 1.42f).let { it + (full - it) * bloom }
                val d = (v - pvv) * big; pr += cos(a) * d; py += sin(a) * d; pvv = v; rho[j] = pr; hy[j] = py; al[j] = a
            }
            for (j in 0 until nv) {
                val v = 1f - (1f - j / (nv - 1f)).pow(1.5f); val tip = if (f == Form.TULIP) 2.4f else if (many) 4f else 6f
                val w = wide * (.10f + .90f * v.pow(.8f)) * sqrt((1f - v.pow(tip)).coerceAtLeast(0f)); val sa = sin(al[j]); val ca = cos(al[j])
                for (i in 0 until nu) {
                    val u = i / (nu - 1f) * 2f - 1f
                    val back = sp.notch * v * v * v * (1f - abs(u)) * (1f - abs(u)) * big
                    val off = sp.cup * w * u * u + sp.ruffle * sin(u * 4.2f + ph + v * 3f) * v * v * bloom
                    val rr = rho[j] - ca * back - sa * off; val y = hy[j] - sa * back + ca * off; val s = u * w; val q = o + k * pv + j * nu + i
                    b.set(q, rr * ct - s * st, y, rr * st + s * ct, sp.mid, 1f, .06f + .88f * (u * .5f + .5f), .1f + .88f * v)
                    b.mix(q, sp, Geo.smooth((v - .30f) / .70f) * .85f + .30f * abs(u) * v, exp(-v * v * 9f) + .30f * exp(-u * u * 7f) * (1f - v), tone * (.90f + .10f * Geo.smooth(v / .3f)) * (1f - .07f * deep))
                }
            }
            b.gridNormals(o + k * pv, nu, nv)
        }
        if (f == Form.PETAL) return
        var q = o + count * pv; val sc = (.35f + .65f * bloom); val fz = if (many) .35f else if (f == Form.TULIP) .8f else 1f
        repeat(STAMEN) { i ->           // 花蕊：细丝 + 明亮的花药
            val a = i / STAMEN.toFloat() * 6.283f + .3f; val h = (.24f + .12f * r.nextFloat()) * sc * fz; val e = (.07f + .13f * r.nextFloat()) * sc; val x = cos(a); val z = sin(a)
            b.set(q, x * .03f - z * .008f, .05f, z * .03f + x * .008f, 0xFFF0B0); b.set(q + 1, x * .03f + z * .008f, .05f, z * .03f - x * .008f, 0xFFF0B0)
            b.set(q + 2, x * e + z * .030f, h, z * e - x * .030f, sp.heart, 1.03f); b.set(q + 3, x * e - z * .030f, h, z * e + x * .030f, sp.heart, 1.03f)
            for (n in 0..3) b.nor(q + n, x * .3f, 1f, z * .3f); q += 4
        }
        val eye = sp.eye
        b.set(q, 0f, .12f * sc, 0f, sp.heart, 1.02f); b.nor(q, 0f, 1f, 0f)
        for (ring in 0..1) for (i in 0 until 8) { val a = i / 8f * 6.283f; val rr = (if (ring == 0) .055f else .09f) * sc * eye; val w = q + 1 + ring * 8 + i
            b.set(w, cos(a) * rr, (if (ring == 0) .10f else .03f) * sc, sin(a) * rr, sp.heart, if (ring == 0) (if (i % 2 == 0) 1f else .88f) else .78f); b.nor(w, cos(a), 1f - ring, sin(a)) }
        q += DOME
        b.set(q, 0f, -.12f, 0f, 0x6F9A3E); b.nor(q, 0f, -1f, 0f)
        for (i in 0 until 10) { val a = i / 10f * 6.283f; val tip = i % 2 == 0; val rr = if (tip) (if (f == Form.TULIP) .05f else .22f) else .05f
            b.set(q + 1 + i, cos(a) * rr, if (tip) .02f + .14f * (1f - bloom) else -.02f, sin(a) * rr, if (tip) 0x9CC85A else 0x7BA848); b.nor(q + 1 + i, cos(a), -.4f, sin(a)) }
    }

    /** 细茎：沿 [pt] 给出的折线画四棱细管 */
    fun stem(b: VertBuf, o: Int, pt: FloatArray, rad: Float) {
        for (r in 0 until STEM_R) {
            val a = maxOf(r - 1, 0) * 3; val c = minOf(r + 1, STEM_R - 1) * 3
            var tx = pt[c] - pt[a]; var ty = pt[c + 1] - pt[a + 1]; var tz = pt[c + 2] - pt[a + 2]; val l = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f); tx /= l; ty /= l; tz /= l
            val hx = if (abs(tx) > .8f) 0f else 1f; val hz = 1f - hx          // 参考方向，与茎不平行
            var sx = ty * hz; var sy = tz * hx - tx * hz; var sz = -ty * hx; val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f); sx /= sl; sy /= sl; sz /= sl
            val ux = ty * sz - tz * sy; val uy = tz * sx - tx * sz; val uz = tx * sy - ty * sx; val w = rad * (1.15f - .45f * r / (STEM_R - 1))
            for (i in 0 until 4) { val ca = cos(i * 1.5708f); val sa = sin(i * 1.5708f); val nx = sx * ca + ux * sa; val ny = sy * ca + uy * sa; val nz = sz * ca + uz * sa
                val q = o + r * 4 + i; b.set(q, pt[r * 3] + nx * w, pt[r * 3 + 1] + ny * w, pt[r * 3 + 2] + nz * w, if (r < 2) 0x4F7F30 else 0x78A843); b.nor(q, nx, ny, nz) }
        }
    }

    /** 叶子：从 (x,y,z) 沿 d 方向伸出、向 g 的反方向垂下 */
    fun leaf(b: VertBuf, o: Int, x: Float, y: Float, z: Float, d: FloatArray, g: FloatArray, len: Float) {
        val sx = d[1] * g[2] - d[2] * g[1]; val sy = d[2] * g[0] - d[0] * g[2]; val sz = d[0] * g[1] - d[1] * g[0]
        for (j in 0 until LEAF_N) { val v = j / (LEAF_N - 1f); val w = len * .20f * sin(PI.toFloat() * v.pow(.75f)).coerceAtLeast(0f) ; val rise = len * (.75f * v - .62f * v * v)
            for (i in 0..2) { val s = (i - 1) * w; val up = rise + (if (i == 1) 0f else w * .35f); val q = o + j * 3 + i
                b.set(q, x + d[0] * len * v + sx * s + g[0] * up, y + d[1] * len * v + sy * s + g[1] * up, z + d[2] * len * v + sz * s + g[2] * up, if (i == 1) 0xA4CC62 else 0x6FA63E, .88f + .12f * v) } }
        b.gridNormals(o, 3, LEAF_N)
    }

    private var tex: TextureResource? = null
    /** 花瓣纹理：极淡的放射状脉络和颗粒；第 0 行附近纯白，给花蕊和叶子用 */
    fun material(): UnlitMaterial {
        val t = tex ?: run {
            val n = 512; val r = Random(4)
            fun line(cells: Int): FloatArray { val g = FloatArray(cells + 2) { r.nextFloat() }; return FloatArray(n) { val x = it * cells / n.toFloat(); val i = x.toInt(); val k = Geo.smooth(x - i); g[i] + (g[i + 1] - g[i]) * k } }
            val fold = line(22); val fine = line(64); val px = IntArray(n * n)
            for (y in 0 until n) for (x in 0 until n) { val v = 1f - (y + .5f) / n; val fan = ((x + .5f) / n - .5f) / (.45f + .55f * v) + .5f; val i = (fan * n).toInt().coerceIn(0, n - 1)
                val amp = Geo.smooth((v - .08f) / .2f) * (1f - .55f * v)                  // 靠近花心的褶更深，边缘几乎没有
                val k = if (v < .06f) 1f else 1f - (.13f * fold[i] + .07f * fine[i]) * amp - .022f * r.nextFloat(); val d = 1f - k; px[y * n + x] = Color.rgb((255 * (1f - .35f * d)).toInt(), (255 * (1f - d)).toInt(), (255 * (1f - .95f * d)).toInt()) }          // 褶里透出暖光，而不是发灰 }
            Geo.keptTexture(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)).also { tex = it }
        }
        return UnlitMaterial.create(BlendingMode.OPAQUE).apply { setBaseColorTexture(t); setBaseColor(Color4(1f, 1f, 1f, 1f)); setCullingMode(MaterialCullingMode.NONE); setApplyToneMapping(false) }
    }
}

/** 每帧可改写的不透明网格。后台线程 [emit] 写缓冲，主线程 [commit] 交给引擎 */
internal class DynMesh(val verts: Int, idx: IntArray, box: Float, name: String) {
    private companion object {
        const val STRIDE = 24; const val LX = -.36f; const val LY = .80f; const val LZ = .48f
        val LIN = IntArray(1025) { ((it / 1024f).pow(2.2f) * 255f + .5f).toInt() }       // 顶点色按线性空间处理
    }
    private val buf = ByteBuffer.allocateDirect(verts * STRIDE).order(ByteOrder.nativeOrder())
    private val mesh: MeshResource
    val entity = Entity().also { it.setName(name) }

    init {
        val raw = RawMesh.create(RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 16, 0))
            .vertexCount(verts).indexCount(idx.size).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(true)
            .boundingBox(BoundingBox(Vector3(-box, -box, -box), Vector3(box, box, box)))
            .addSubMesh(0, idx.size, 0, name, PrimitiveType.TRIANGLES).build())
        raw.populateVertexBuffer(0) { d -> buf.rewind(); d.put(buf); true }
        raw.populateIndicesBuffer { d -> val ib = d.order(ByteOrder.nativeOrder()); for (i in idx) ib.putInt(i); true }
        mesh = MeshResource.createWithRawMesh(raw, name)
        entity.components[ModelComponent::class.java] = ModelComponent(mesh, Blossom.material())
    }

    /** 把 [b] 的 n 个顶点按旋转 [m]（3×3 行优先）、缩放 [s]、平移写到第 [at] 个顶点起，并按固定的光照方向算明暗 */
    fun emit(at: Int, b: VertBuf, from: Int, n: Int, m: FloatArray, s: Float, tx: Float, ty: Float, tz: Float, holo: Boolean = false) {
        for (i in 0 until n) {
            val k = (from + i) * 3; val o = (at + i) * STRIDE; val x = b.p[k] * s; val y = b.p[k + 1] * s; val z = b.p[k + 2] * s
            buf.putFloat(o, m[0] * x + m[1] * y + m[2] * z + tx); buf.putFloat(o + 4, m[3] * x + m[4] * y + m[5] * z + ty); buf.putFloat(o + 8, m[6] * x + m[7] * y + m[8] * z + tz)
            val a = b.m[k]; val c = b.m[k + 1]; val d = b.m[k + 2]
            val l = (m[0] * a + m[1] * c + m[2] * d) * LX + (m[3] * a + m[4] * c + m[5] * d) * LY + (m[6] * a + m[7] * c + m[8] * d) * LZ
            // 花瓣很薄：受光面明亮，背光面透出更暖、更饱和的光。小星星按朝向变色，像全息贴纸
            val lit = .84f + .18f * sqrt(l * l + .04f); val thin = if (l < 0f) -l * .07f else 0f
            for (ch in 0..2) { val h = if (holo) .74f + .34f * cos(l * 7f + ch * 2.1f + at * .9f) else 1f - thin * ch
                buf.put(o + 12 + ch, LIN[(b.c[k + ch] * lit * h * 1024f).toInt().coerceIn(0, 1024)].toByte()) }
            buf.put(o + 15, -1); buf.putFloat(o + 16, b.uv[(from + i) * 2]); buf.putFloat(o + 20, b.uv[(from + i) * 2 + 1])
        }
    }
    /** 收成一个点 = 不可见 */
    fun hide(at: Int, n: Int) { for (i in at until at + n) { buf.putFloat(i * STRIDE, 0f); buf.putFloat(i * STRIDE + 4, 0f); buf.putFloat(i * STRIDE + 8, 0f) } }
    fun commit() { mesh.updateRawMeshVertexBuffer(0) { d -> buf.rewind(); d.put(buf); true } }
}
