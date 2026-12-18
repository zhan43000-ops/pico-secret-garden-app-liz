package com.example.secretgarden.scenes.reality

import android.util.Log
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import java.util.concurrent.ExecutorService
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal fun unit(v: Vector3): Vector3 { val l = Geo.len(v); return if (l < 1e-5f) Vector3(0f, 1f, 0f) else Geo.mul(v, 1f / l) }
internal fun cross(a: Vector3, b: Vector3) = Vector3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
internal fun dot(a: Vector3, b: Vector3) = a.x * b.x + a.y * b.y + a.z * b.z
private fun easeBack(x: Float): Float { val t = Geo.c01(x) - 1f; return 1f + 2.1f * t * t * t + 1.1f * t * t }

/** 彩色光雾：几团互相晕染的颜色 + 细颗粒，边缘完全化开 */
internal object Mist {
    private val pal = intArrayOf(0xFF7FB0, 0xFFC94A, 0x7FC7FF, 0xFF7A4A, 0xC59BFF, 0xFFE9B0)
    fun material(seed: Int, sp: Species): UnlitMaterial {
        val n = 128; val r = Random(seed); val cols = intArrayOf(sp.mid, sp.edge, pal[r.nextInt(6)], pal[r.nextInt(6)], pal[r.nextInt(6)])
        val bx = FloatArray(5) { (r.nextFloat() - .5f) * 1.0f }; val by = FloatArray(5) { (r.nextFloat() - .5f) * 1.0f }; val px = IntArray(n * n)
        for (i in px.indices) { val x = (i % n + .5f) / n * 2f - 1f; val y = (i / n + .5f) / n * 2f - 1f; var w = 1e-4f; val c = FloatArray(3)
            for (k in 0..4) { val d = (x - bx[k]) * (x - bx[k]) + (y - by[k]) * (y - by[k]); val g = kotlin.math.exp(-d * 5.5f); w += g; for (ch in 0..2) c[ch] += g * (cols[k] shr (16 - ch * 8) and 255) }
            val e = Geo.smooth(1f - sqrt(x * x + y * y)); val a = (e * (w * .75f).coerceAtMost(1f) * .62f + (r.nextFloat() - .5f) * .05f * e).coerceIn(0f, 1f)
            px[i] = android.graphics.Color.argb((a * 255).toInt(), (c[0] / w).toInt().coerceIn(0, 255), (c[1] / w).toInt().coerceIn(0, 255), (c[2] / w).toInt().coerceIn(0, 255)) }
        val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888); bmp.isPremultiplied = false; bmp.setPixels(px, 0, n, 0, 0, n, n)
        return Geo.textured(bmp, BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
    }
}

/**
 * 种下的一丛花：茎先长出来、顶着花苞，然后花瓣打开。[late] 秒后才开的，就是"有时收获"里需要等一等的那些。
 * 长好以后网格不再更新，只整体轻轻摇摆。
 */
internal class Cluster(val at: Vector3, val normal: Vector3, val seed: Int, kind: Int, val late: Float, fits: (Vector3) -> Boolean, private val pool: ExecutorService, grown: Boolean, private val solo: Float, private val face: Vector3) {
    private class Plant(val sp: Species, val x: Float, val y: Float, val z: Float, val g: Vector3, val h: Float, val bend: Vector3, val size: Float, val delay: Float, val seed: Int, val yaw: Float)
    private companion object { const val GROW = 1.5f; const val OPEN = 1.8f }
    private val plants: List<Plant>
    private val N = if (solo > 0f) 1 else 9          // [solo] > 0：轻轻放下的单枝花，茎长 solo 米
    private val off: IntArray; private val buf: VertBuf
    private val mist: ModelEntity; private val mistMat: UnlitMaterial
    private val mesh: DynMesh
    val entity = Entity()
    private var t = if (grown) 999f else 0f
    @Volatile private var busy = false; @Volatile private var ready = false
    private var key = -1f; private var leaving = -1f
    val gone get() = leaving >= 1f
    private val end = 1.2f + GROW + late + OPEN

    init {
        val r = Random(seed); val wall = abs(normal.y) < 0.5f
        val g = if (wall) unit(Vector3(normal.x * .75f, .65f, normal.z * .75f)) else normal      // 墙上的花先探出来再向上
        val a = unit(cross(if (abs(normal.y) > .9f) Vector3(1f, 0f, 0f) else Vector3(0f, 1f, 0f), normal)); val b = cross(normal, a)
        plants = List(N) { i ->
            val an = i * 2.4f + r.nextFloat(); var ra = if (i == 0) 0f else .05f + .17f * r.nextFloat()
            var o: Vector3
            do { o = Geo.add(Geo.mul(a, cos(an) * ra), Geo.mul(b, sin(an) * ra)); ra *= .6f } while (ra > .01f && !fits(Geo.add(at, o)))
            val out = Geo.mul(unit(Geo.add(o, Geo.mul(a, .01f))), .10f + .25f * r.nextFloat())
            // 一朵主花，几朵搭配的花，再用花穗和满天星填出高低层次
            val sp = if (i == 0 || i == 3) Blossom.species[kind] else if (i == 1 || i == 5 || i == 7) Blossom.fillers[r.nextInt(Blossom.fillers.size)] else Blossom.species[r.nextInt(Blossom.species.size)]
            val big = i == 0
            if (solo > 0f) return@List Plant(Blossom.species[kind], 0f, 0f, 0f, unit(Geo.add(normal, Vector3((r.nextFloat() - .5f) * .2f, 0f, (r.nextFloat() - .5f) * .2f))), solo, Vector3(0f, 0f, 0f), .048f * Blossom.species[kind].size, 0f, r.nextInt(), r.nextFloat() * 6.28f)
            Plant(sp, o.x, o.y, o.z, unit(Geo.add(g, out)), (if (big) .24f else .09f + .13f * r.nextFloat()) * sp.tall * (if (wall) .7f else 1f), Geo.mul(a, (r.nextFloat() - .5f) * .5f),
                (if (big) .062f else .030f + .022f * r.nextFloat()) * sp.size, r.nextFloat() * .9f, r.nextInt(), r.nextFloat() * 6.28f)
        }
        off = IntArray(N + 1); for (i in 0 until N) off[i + 1] = off[i] + plants[i].sp.verts + Blossom.STEM_VERTS + 2 * Blossom.LEAF_VERTS
        buf = VertBuf(off[N]); val idx = ArrayList<Int>()
        for (i in 0 until N) { var o = off[i]; for (k in plants[i].sp.idx) idx += o + k; o += plants[i].sp.verts; for (k in Blossom.stemIdx) idx += o + k; o += Blossom.STEM_VERTS
            repeat(2) { for (k in Blossom.leafIdx) idx += o + k; o += Blossom.LEAF_VERTS } }
        mesh = DynMesh(off[N], idx.toIntArray(), .8f, "cluster"); entity.addChild(mesh.entity)
        // 脚下晕开的彩色光雾，贴着表面
        mistMat = Mist.material(seed, Blossom.species[kind]); val q = .42f; val c = Geo.mul(normal, .006f)
        mist = ModelEntity(Geo.quad(Geo.add(c, Geo.mul(a, -q), Geo.mul(b, -q)), Geo.add(c, Geo.mul(a, q), Geo.mul(b, -q)), Geo.add(c, Geo.mul(a, q), Geo.mul(b, q)), Geo.add(c, Geo.mul(a, -q), Geo.mul(b, q))), mistMat)
        entity.addChild(mist); Geo.pose(entity, at)
    }

    fun leave() { if (leaving < 0f) leaving = 0f }

    fun tick(dt: Float, time: Float) {
        t += dt
        if (leaving >= 0f) leaving += dt / 1.2f
        if (ready) { mesh.commit(); ready = false }
        val s = if (leaving >= 0f) (1f - Geo.smooth(leaving)).coerceAtLeast(.001f) else 1f
        Geo.pose(entity, at, s = s); mistMat.setOpacity((if (solo > 0f) .0f else 1f) * Geo.smooth((t - .6f) / 3f) * (.80f + .10f * sin(time * .7f + seed % 9)) * s)
        Geo.pose(mesh.entity, Vector3(0f, 0f, 0f), Quat(Vector3(1f, 0f, 0f), .022f * sin(time * .9f + seed % 7)).times(Quat(Vector3(0f, 0f, 1f), .028f * sin(time * 1.15f + seed % 5))))
        if (busy) return
        val tt = t.coerceAtMost(end); val waiting = tt > 1.2f + GROW && tt < GROW + late; val k = if (waiting) -2f else tt
        if (k == key) return
        key = k; busy = true
        pool.execute { try { write(tt); ready = true } catch (e: Throwable) { Log.e("Cluster", "write", e) } finally { busy = false } }
    }

    private val id = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private fun write(t: Float) {
        val pt = FloatArray(Blossom.STEM_R * 3)
        plants.forEachIndexed { i, p ->
            val o = off[i]; val k = Geo.smooth((t - p.delay * .5f) / GROW).coerceAtLeast(.001f); val b = easeBack((t - GROW - late - p.delay * .8f) / OPEN).coerceIn(0f, 1.06f)
            fun at(s: Float) = Vector3(p.x + p.g.x * p.h * s + p.bend.x * p.h * s * s, p.y + p.g.y * p.h * s + p.bend.y * p.h * s * s, p.z + p.g.z * p.h * s + p.bend.z * p.h * s * s)
            for (r in 0 until Blossom.STEM_R) { val q = at(k * r / (Blossom.STEM_R - 1f)); pt[r * 3] = q.x; pt[r * 3 + 1] = q.y; pt[r * 3 + 2] = q.z }
            Blossom.flower(buf, o, p.sp, b, p.seed)
            // 花头朝向：茎的末端方向，再往外侧低一点头
            val top = at(k); val up = unit(Geo.add(p.g, Geo.mul(p.bend, 1.6f * k), Geo.mul(Vector3(p.x, 0f, p.z), 2.2f), Geo.mul(face, (if (p.sp.form == Form.TULIP || p.sp.form == Form.SPIKE || p.sp.form == Form.CLOUD) .12f else .75f) * (.7f + .3f * sin(p.yaw)))))          // 花头朝向看花的人
            val ref = if (abs(up.y) < .9f) Vector3(0f, 1f, 0f) else Vector3(cos(p.yaw), 0f, sin(p.yaw)); val rx = unit(cross(up, ref)); val fz = cross(rx, up)
            val m = floatArrayOf(rx.x, up.x, fz.x, rx.y, up.y, fz.y, rx.z, up.z, fz.z)
            val size = p.size * Geo.smooth((k - .15f) / .5f) * (.62f + .38f * b)
            mesh.emit(o, buf, o, p.sp.verts, m, size, top.x, top.y, top.z)
            val so = o + p.sp.verts; Blossom.stem(buf, so, pt, .0014f + p.size * .018f)
            var lo = so + Blossom.STEM_VERTS
            for (n in 0..1) { val s = .18f + .22f * n; val an = p.yaw + n * 2.6f; val side = unit(Geo.add(Geo.mul(rx, cos(an)), Geo.mul(fz, sin(an)))); val q = at(minOf(s, k))
                Blossom.leaf(buf, lo, q.x, q.y, q.z, floatArrayOf(side.x, side.y, side.z), floatArrayOf(p.g.x, p.g.y, p.g.z), (p.h * .42f).coerceAtMost(.075f) * Geo.smooth((k - s) / .45f)); lo += Blossom.LEAF_VERTS }
            mesh.emit(so, buf, so, Blossom.STEM_VERTS + 2 * Blossom.LEAF_VERTS, id, 1f, 0f, 0f, 0f)
        }
    }
}

/**
 * 空中翻飞的花：整朵的花、散落的单片花瓣和会变色的小星星在人周围缓缓飘落、循环；最后 [THROW] 个是手里捏着或抛出去的花。
 * 坐标为 Stage 世界坐标。
 */
internal class AirFlowers(private val pool: ExecutorService) {
    class Fly { var on = false; var p = Vector3(0f, 0f, 0f); var v = Vector3(0f, 0f, 0f); var size = .04f; var sp = 0; var t = 0f; var held = false; var show = 0f }
    private companion object { const val FLOWERS = 34; const val PETALS = 80; const val STARS = 46; const val AMB = FLOWERS + PETALS + STARS; const val THROW = 16; const val N = AMB + THROW; const val GUIDES = 14; const val STAR0 = FLOWERS + PETALS }
    val thrown = List(THROW) { k -> Fly().also { it.sp = k % Blossom.species.size } }
    private val kinds: List<Species>; private val shapes: List<VertBuf>; private val at = IntArray(N + 1)       // 每个位置固定一种花
    private val mesh: DynMesh
    val entity get() = mesh.entity
    private val r = Random(21)
    private val px = FloatArray(N); private val py = FloatArray(N); private val pz = FloatArray(N); private val sz = FloatArray(N); private val base = FloatArray(N)
    private val vx = FloatArray(STARS); private val vy = FloatArray(STARS); private val vz = FloatArray(STARS); private var nextStar = 0
    private val age = FloatArray(N); private val ph = FloatArray(N) { r.nextFloat() * 6.28f }
    private val ax = FloatArray(N) { r.nextFloat() * 6.28f }; private val az = FloatArray(N) { r.nextFloat() * 6.28f }; private val wx = FloatArray(N) { .3f + r.nextFloat() * .9f }; private val fall = FloatArray(N) { .05f + r.nextFloat() * .09f }
    @Volatile private var busy = false; @Volatile private var ready = false
    private var center: Vector3? = null; private var t = 0f
    /** 漩涡的位置：种下几丛花之后，一小串花会朝那里飘去，悄悄指路 */
    var guide: Vector3? = null
    private var cost = 0f; private var runs = 0

    init {
        kinds = List(N) { i -> when { i >= AMB -> Blossom.species[thrown[i - AMB].sp]; i >= STAR0 -> Blossom.star; i >= FLOWERS -> Blossom.petals[i % Blossom.petals.size]; else -> Blossom.species[i % Blossom.species.size] } }
        val made = HashMap<Pair<Species, Int>, VertBuf>()
        shapes = kinds.mapIndexed { i, s -> val v = (i / 16) % 3; made.getOrPut(s to v) { VertBuf(s.verts).also { Blossom.flower(it, 0, s, floatArrayOf(1f, .85f, .68f)[v], i * 31 + v) } } }
        val idx = ArrayList<Int>(); for (i in 0 until N) { for (k in kinds[i].idx) idx += at[i] + k; at[i + 1] = at[i] + kinds[i].verts }
        mesh = DynMesh(at[N], idx.toIntArray(), 30f, "air_flowers")
    }

    /** 花落地、开花时从 [p] 迸出一小把星星 */
    fun burst(p: Vector3, n: Vector3, count: Int) = repeat(count) { val k = nextStar; nextStar = (nextStar + 1) % STARS; val i = STAR0 + k; px[i] = p.x; py[i] = p.y; pz[i] = p.z; age[i] = 0f; base[i] = .006f + .008f * r.nextFloat()
        vx[k] = n.x * .5f + (r.nextFloat() - .5f) * .7f; vy[k] = n.y * .5f + .25f + r.nextFloat() * .35f; vz[k] = n.z * .5f + (r.nextFloat() - .5f) * .7f }

    private fun spawn(i: Int, head: Vector3, yaw: Float, first: Boolean) {
        // 多数落在眼前 ±70° 内，近处少、远处多
        val a = yaw + (r.nextFloat() + r.nextFloat() - 1f) * (if (i % 4 == 0) 3.1f else 1.25f); val d = .75f + 2.4f * sqrt(r.nextFloat())
        px[i] = head.x - sin(a) * d; pz[i] = head.z - cos(a) * d; py[i] = head.y + (if (first) -1.0f + 1.9f * r.nextFloat() else .7f + .5f * r.nextFloat())
        base[i] = if (i >= STAR0) .005f + .007f * r.nextFloat() else if (i >= FLOWERS) .013f + .013f * r.nextFloat() else (if (r.nextFloat() < .22f) .060f else .024f + .022f * r.nextFloat()) * kinds[i].size
        if (i >= STAR0) { vx[i - STAR0] = 0f; vy[i - STAR0] = 0f; vz[i - STAR0] = 0f }
        age[i] = if (first) -r.nextFloat() * 2.5f else 0f
    }

    fun tick(dt: Float, time: Float, head: Vector3, yaw: Float, floorY: Float) {
        t += dt
        val c = center ?: head.also { h -> center = h; for (i in 0 until AMB) spawn(i, h, yaw, true) }
        center = Geo.add(c, Geo.mul(Geo.sub(head, c), (dt * .5f).coerceAtMost(1f)))
        for (i in 0 until AMB) {
            age[i] += dt
            val g = guide
            if (g != null && i < GUIDES) {
                val dx = g.x - px[i]; val dy = g.y - py[i]; val dz = g.z - pz[i]; val l = sqrt(dx * dx + dy * dy + dz * dz)
                if (l < .10f) { val a = yaw + (r.nextFloat() - .5f) * 1.4f; val d = .9f + r.nextFloat() * .6f; px[i] = head.x - sin(a) * d; pz[i] = head.z - cos(a) * d; py[i] = head.y - .1f + .4f * r.nextFloat(); age[i] = 0f; base[i] = .014f + .010f * r.nextFloat() }
                else { val v = .22f + .10f * wx[i] + (if (l < .8f) .25f else 0f); px[i] += dx / l * v * dt + sin(time * 1.1f + ph[i]) * .05f * dt; pz[i] += dz / l * v * dt + cos(time * .9f + ph[i]) * .05f * dt; py[i] += dy / l * v * dt + sin(time * 1.6f + ph[i]) * .08f * dt }
                sz[i] = base[i] * Geo.smooth(age[i] / 1.2f) * Geo.smooth((l - .05f) / .35f)
            } else {
                px[i] += sin(time * .5f + ph[i]) * .10f * dt; pz[i] += cos(time * .43f + ph[i] * 1.7f) * .08f * dt; py[i] -= fall[i] * dt
                if (i >= STAR0) { val k = i - STAR0; val d = 1f - 1.4f * dt; px[i] += vx[k] * dt; py[i] += vy[k] * dt; pz[i] += vz[k] * dt; vx[k] *= d; vy[k] *= d; vz[k] *= d }
                val low = Geo.smooth((py[i] - floorY - .03f) / .25f); sz[i] = base[i] * Geo.smooth(age[i] / (if (i >= STAR0) .3f else 1.4f)) * low
                val far = (px[i] - head.x).let { x -> (pz[i] - head.z).let { z -> x * x + z * z } } > 16f
                if (py[i] < floorY + .04f || far) spawn(i, head, yaw, false)
            }
        }
        thrown.forEachIndexed { k, f -> val i = AMB + k
            f.show = (f.show + (if (f.on) dt / .25f else -dt / .12f)).coerceIn(0f, 1f); px[i] = f.p.x; py[i] = f.p.y; pz[i] = f.p.z; sz[i] = f.size * Geo.smooth(f.show) }
        if (ready) { mesh.commit(); ready = false }
        if (busy) return
        busy = true
        val x = px.copyOf(); val y = py.copyOf(); val z = pz.copyOf(); val s = sz.copyOf(); val held = BooleanArray(N) { it >= AMB && thrown[it - AMB].held }
        pool.execute { val t0 = System.nanoTime(); try {
            val m = FloatArray(9)
            for (i in 0 until N) {
                if (s[i] < .0005f) { mesh.hide(at[i], kinds[i].verts); continue }
                val w = if (i >= AMB) 2.6f else if (i >= STAR0) 2.2f else 1f
                val a = if (held[i]) .9f else ax[i] + time * wx[i] * w; val b = if (held[i]) time * .6f else az[i] + time * wx[i] * .63f * w
                val ca = cos(a); val sa = sin(a); val cb = cos(b); val sb = sin(b)           // Ry(b)·Rx(a)
                m[0] = cb; m[1] = sb * sa; m[2] = sb * ca; m[3] = 0f; m[4] = ca; m[5] = -sa; m[6] = -sb; m[7] = cb * sa; m[8] = cb * ca
                mesh.emit(at[i], shapes[i], 0, kinds[i].verts, m, s[i], x[i], y[i], z[i], i in STAR0 until AMB)
            }
            ready = true; cost += (System.nanoTime() - t0) * 1e-6f; runs++; if (runs == 600) { Log.i("AirFlowers", "verts=${at[N]} avg ${cost / runs} ms"); cost = 0f; runs = 0 }
        } catch (e: Throwable) { Log.e("AirFlowers", "write", e) } finally { busy = false } }
    }

    fun take(): Fly? = thrown.filter { !it.on && it.show <= 0f }.randomOrNull(r)?.also { it.on = true; it.t = 0f; it.size = (.042f + .012f * r.nextFloat()) * Blossom.species[it.sp].size }
}

/**
 * 右手握着的立体花束：主花、郁金香、芍药，中间夹着满天星和花穗。白天地铁和第二章共用。
 * 局部坐标：原点 = 拳心，+Y = 花茎方向。整束直接挂在手的姿态上（不经后台线程），贴着手走。
 * [gap]：现实场景里手指在花茎前面，拳头那一段不画茎，看起来才像握在手里。
 */
internal class HeldBouquet(gap: Boolean) {
    class Frame(val grip: Vector3, val up: Vector3)
    companion object {
        private const val N = 13; private const val FIST = .042f
        /** 拳心与花茎方向。只用掌骨和指根，手指握紧或松开都不会让花束跳动；[to] 把世界坐标换成花束所在的坐标 */
        fun frame(h: HandPose, to: (Vector3) -> Vector3 = { it }): Frame? {
            fun j(i: HandJoint.Index) = to(h.joint(i).position)
            val w = j(HandJoint.Index.WRIST); val a = j(HandJoint.Index.INDEX_PROXIMAL); val b = j(HandJoint.Index.LITTLE_PROXIMAL); val p = j(HandJoint.Index.PALM)
            val ax = Geo.sub(a, b); if (Geo.len(ax) < .01f) return null
            val n = unit(cross(Geo.sub(a, w), Geo.sub(b, w)))          // 右手掌心朝向
            return Frame(Geo.add(p, Geo.mul(n, .030f), Geo.mul(Geo.sub(Geo.mul(Geo.add(a, b), .5f), p), .45f)), unit(ax))
        }
    }
    private val mesh: DynMesh
    val entity get() = mesh.entity
    private var grip: Vector3? = null; private var up = Vector3(0f, 1f, 0f); private var t = 0f; private var lost = 0f; private var seen = false; private var rel = Vector3(0f, 0f, 0f); private var show = 0f; private var logT = 0f
    /** 花束顶端，撒花从这里出去 */
    val top get() = Geo.add(grip ?: Vector3(0f, 1f, 0f), Geo.mul(up, .15f))
    var formed = false; private set
    /** 从 [from]（画中手里的花）开始，长大并飞到真实的手上 */
    fun form(from: Vector3) { formed = true; grip = from; t = 0f; show = 0f }

    init {
        val idx = ArrayList<Int>(); val r = Random(12); val pt = FloatArray(Blossom.STEM_R * 3); val sps = Blossom.species; val fl = Blossom.fillers
        val kinds = listOf(sps[0], sps[2], fl[3], sps[14], sps[8], sps[3], fl[0], sps[4], sps[11], fl[4], sps[1], sps[9], fl[1])
        val off = IntArray(N + 1); for (i in 0 until N) off[i + 1] = off[i] + kinds[i].verts + 2 * Blossom.STEM_VERTS + Blossom.LEAF_VERTS
        val buf = VertBuf(off[N])
        for (i in 0 until N) {
            val sp = kinds[i]; val fv = sp.verts; val one = VertBuf(fv); val o = off[i]; val a = i * 2.4f; val ra = .027f * sqrt(i.toFloat()); val h = .160f - ra * .55f + .015f * r.nextFloat(); val x = cos(a) * ra; val z = sin(a) * ra
            val ax = unit(Vector3(x * 6f, 1f, z * 6f + .35f)); val rx = unit(cross(ax, Vector3(0f, 0f, 1f))); val fz = cross(rx, ax); val s = (if (i < 6) .042f else .030f + .008f * r.nextFloat()) * sp.size
            Blossom.flower(one, 0, sp, .85f + .15f * r.nextFloat(), 50 + i)
            for (k in 0 until fv) { val q = k * 3; val d = (o + k) * 3
                fun m(v: FloatArray, w: Float, e: Vector3, out: FloatArray) { val p = v[q] * w; val u = v[q + 1] * w; val f = v[q + 2] * w
                    out[d] = rx.x * p + ax.x * u + fz.x * f + e.x; out[d + 1] = rx.y * p + ax.y * u + fz.y * f + e.y; out[d + 2] = rx.z * p + ax.z * u + fz.z * f + e.z }
                m(one.p, s, Vector3(x, h, z), buf.p); m(one.m, 1f, Vector3(0f, 0f, 0f), buf.m); for (c in 0..2) buf.c[d + c] = one.c[q + c]; buf.uv[(o + k) * 2] = one.uv[k * 2]; buf.uv[(o + k) * 2 + 1] = one.uv[k * 2 + 1] }
            // 花茎在拳心收成一束，拳头下面露出一小截并向外散开
            fun stem(at: Int, y0: Float, y1: Float) { for (n in 0 until Blossom.STEM_R) { val y = y0 + (y1 - y0) * n / (Blossom.STEM_R - 1f); val f = if (y < 0f) .12f + y * 5f else .12f + .88f * Math.pow((y / h).toDouble(), 1.3).toFloat()
                pt[n * 3] = x * f; pt[n * 3 + 1] = y; pt[n * 3 + 2] = z * f }; Blossom.stem(buf, at, pt, .0021f) }
            val so = o + fv; stem(so, if (gap) FIST else 0f, h); stem(so + Blossom.STEM_VERTS, -.085f - .02f * r.nextFloat(), if (gap) -FIST else 0f)
            val lo = so + 2 * Blossom.STEM_VERTS
            Blossom.leaf(buf, lo, x * .5f, h * .55f, z * .5f, floatArrayOf(cos(a + 1.1f), 0f, sin(a + 1.1f)), floatArrayOf(0f, 1f, 0f), .062f)
            for (k in sp.idx) idx += o + k; for (n in 0..1) for (k in Blossom.stemIdx) idx += so + n * Blossom.STEM_VERTS + k; for (k in Blossom.leafIdx) idx += lo + k
        }
        mesh = DynMesh(off[N], idx.toIntArray(), .4f, "held_bouquet")
        mesh.emit(0, buf, 0, buf.n, floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), 1f, 0f, 0f, 0f); mesh.commit(); Geo.pose(entity, Vector3(0f, 0f, 0f), s = .001f)
    }

    /** [hand] 为空：保持手最后相对身体的位置，跟着人走（花一直在手边，不消失）；从未追踪到手时停在身前偏右 */
    fun tick(dt: Float, time: Float, hand: Frame?, head: Vector3, yaw: Float) {
        t += dt; if (hand != null) { seen = true; lost = 0f } else lost += dt
        val c = cos(yaw); val s = sin(yaw); val g0 = grip
        val goal = hand ?: if (seen) Frame(Vector3(head.x + c * rel.x + s * rel.z, head.y + rel.y, head.z - s * rel.x + c * rel.z), up) else Frame(Vector3(head.x + c * .22f - s * .48f, head.y - .34f + .004f * sin(time), head.z - s * .22f - c * .48f), unit(Vector3(c * .12f, 1f, -s * .12f)))
        show = (show + dt / .8f).coerceIn(0f, 1f)
        if (hand != null) { val d = Geo.sub(hand.grip, head); rel = Vector3(c * d.x - s * d.z, d.y, s * d.x + c * d.z) }
        // 手抖时略微平滑，手动得快时几乎不滞后
        val far = g0?.let { Geo.len(Geo.sub(goal.grip, it)) } ?: 9f; val rate = if (formed && t < 1.4f) 4f + 20f * t else 30f + 1500f * far; val k = (dt * rate).coerceAtMost(1f)
        val g = grip?.let { Geo.add(it, Geo.mul(Geo.sub(goal.grip, it), k)) } ?: goal.grip; grip = g
        up = unit(Geo.add(up, Geo.mul(Geo.sub(goal.up, up), (dt * 22f).coerceAtMost(1f))))
        var rx = cross(up, Geo.sub(head, g)); if (Geo.len(rx) < .02f) rx = Vector3(1f, 0f, 0f); rx = unit(rx); val fz = cross(rx, up)          // 花面始终朝向看花的人
        val e = Geo.smooth(show); Geo.pose(entity, g, quat(rx, up, fz), (e * (1f + .012f * sin(time * 1.4f))).coerceAtLeast(.001f))
        logT += dt; if (logT > 5f) { logT = 0f; Log.i("HeldBouquet", "tracked=${hand != null} show=$show gap=%.1fmm".format(far * (1f - k) * 1000f)) }
    }

    private fun quat(x: Vector3, y: Vector3, z: Vector3): Quat {
        val tr = x.x + y.y + z.z
        return if (tr > 0f) { val s = sqrt(tr + 1f) * 2f; Quat((y.z - z.y) / s, (z.x - x.z) / s, (x.y - y.x) / s, .25f * s) }
        else if (x.x > y.y && x.x > z.z) { val s = sqrt(1f + x.x - y.y - z.z) * 2f; Quat(.25f * s, (y.x + x.y) / s, (z.x + x.z) / s, (y.z - z.y) / s) }
        else if (y.y > z.z) { val s = sqrt(1f + y.y - x.x - z.z) * 2f; Quat((y.x + x.y) / s, .25f * s, (z.y + y.z) / s, (z.x - x.z) / s) }
        else { val s = sqrt(1f + z.z - x.x - y.y) * 2f; Quat((z.x + x.z) / s, (z.y + y.z) / s, .25f * s, (x.y - y.x) / s) }
    }
}

/**
 * 第二章手边的花束（用户选定的效果）：花头高、花茎长，柔和地跟着右手；手离开视野时飘在身前偏右，始终看得到。
 * 白天地铁用的是更贴手的 [HeldBouquet]。
 */
internal class RoomBouquet(private val pool: ExecutorService) {
    private companion object { const val N = 13 }
    private val buf: VertBuf; private val mesh: DynMesh
    val entity get() = mesh.entity
    private var grip: Vector3? = null; private var up = Vector3(0f, 1f, 0f); private var t = 0f; private var lost = 9f
    /** 最近一次看到右手时，握点相对头的位置（头的水平朝向坐标系）；手短暂丢失时花束留在这里，不会飘远 */
    private var rel: Vector3? = null
    @Volatile private var busy = false; @Volatile private var ready = false
    /** 花束顶端，撒花从这里出去 */
    val top get() = Geo.add(grip ?: Vector3(0f, 1f, 0f), Geo.mul(up, .22f))

    init {
        val idx = ArrayList<Int>(); val r = Random(12); val pt = FloatArray(Blossom.STEM_R * 3); val sps = Blossom.species; val fl = Blossom.fillers
        val kinds = listOf(sps[0], sps[2], fl[3], sps[14], sps[8], sps[3], fl[0], sps[4], sps[11], fl[4], sps[1], sps[9], fl[1]); val off = IntArray(N + 1); for (i in 0 until N) off[i + 1] = off[i] + kinds[i].verts + Blossom.STEM_VERTS + Blossom.LEAF_VERTS
        buf = VertBuf(off[N])
        for (i in 0 until N) {
            val sp = kinds[i]; val fv = sp.verts; val one = VertBuf(fv); val o = off[i]; val a = i * 2.4f; val ra = .030f * sqrt(i.toFloat()); val h = .235f - ra * .75f + .02f * r.nextFloat(); val x = cos(a) * ra; val z = sin(a) * ra
            val ax = unit(Vector3(x * 5f, 1f, z * 5f + .35f)); val rx = unit(cross(ax, Vector3(0f, 0f, 1f))); val fz = cross(rx, ax); val s = (if (i < 6) .044f else .032f + .008f * r.nextFloat()) * sp.size
            Blossom.flower(one, 0, sp, .85f + .15f * r.nextFloat(), 50 + i)
            for (k in 0 until fv) { val q = k * 3; val d = (o + k) * 3
                fun m(v: FloatArray, w: Float, e: Vector3, out: FloatArray) { val p = v[q] * w; val u = v[q + 1] * w; val f = v[q + 2] * w
                    out[d] = rx.x * p + ax.x * u + fz.x * f + e.x; out[d + 1] = rx.y * p + ax.y * u + fz.y * f + e.y; out[d + 2] = rx.z * p + ax.z * u + fz.z * f + e.z }
                m(one.p, s, Vector3(x, h, z), buf.p); m(one.m, 1f, Vector3(0f, 0f, 0f), buf.m); for (c in 0..2) buf.c[d + c] = one.c[q + c]; buf.uv[(o + k) * 2] = one.uv[k * 2]; buf.uv[(o + k) * 2 + 1] = one.uv[k * 2 + 1] }
            for (n in 0 until Blossom.STEM_R) { val k = n / (Blossom.STEM_R - 1f); val f = -.14f * x + (x + .14f * x) * k * k; val g = -.14f * z + (z + .14f * z) * k * k; pt[n * 3] = f; pt[n * 3 + 1] = -.07f + (h + .07f) * k; pt[n * 3 + 2] = g }
            Blossom.stem(buf, o + fv, pt, .0022f)
            Blossom.leaf(buf, o + fv + Blossom.STEM_VERTS, x * .4f, h * .42f, z * .4f, floatArrayOf(cos(a + 1.1f), 0f, sin(a + 1.1f)), floatArrayOf(0f, 1f, 0f), .075f)
            for (k in sp.idx) idx += o + k; for (k in Blossom.stemIdx) idx += o + fv + k; for (k in Blossom.leafIdx) idx += o + fv + Blossom.STEM_VERTS + k
        }
        mesh = DynMesh(off[N], idx.toIntArray(), 30f, "held_bouquet")
    }

    fun tick(dt: Float, time: Float, hand: Pair<Vector3, Vector3>?, head: Vector3, yaw: Float) {
        t += dt; if (hand != null) lost = 0f else lost += dt
        val c = cos(yaw); val s = sin(yaw)
        // 12-18 头显反馈"花束离人太远、不像握在手上"：手丢失 0.5 秒就飘到身前 0.48 米处，而握拳时右手常短暂丢失。
        // 现在 2 秒内留在手最后的位置（跟着头转），之后才回到身前偏右、更贴身的位置；看得到手时几乎不滞后地贴住
        if (hand != null) { val d = Geo.sub(hand.first, head); rel = Vector3(c * d.x - s * d.z, d.y, s * d.x + c * d.z) }
        val keep = rel?.takeIf { lost < 2f }
        val goal = hand ?: if (keep != null) (Vector3(head.x + c * keep.x + s * keep.z, head.y + keep.y, head.z - s * keep.x + c * keep.z) to up)
            else (Vector3(head.x + c * .20f - s * .34f, head.y - .40f + .004f * sin(time), head.z - s * .20f - c * .34f) to unit(Vector3(c * .12f, 1f, -s * .12f)))
        val far = grip?.let { Geo.len(Geo.sub(goal.first, it)) } ?: 9f
        val k = (dt * (if (hand != null) 30f + 1500f * far else 3f)).coerceAtMost(1f); val g = grip?.let { Geo.add(it, Geo.mul(Geo.sub(goal.first, it), k)) } ?: goal.first; grip = g
        up = unit(Geo.add(up, Geo.mul(Geo.sub(goal.second, up), k * .7f)))
        if (ready) { mesh.commit(); ready = false }
        if (busy) return
        busy = true
        var rx = cross(up, Geo.sub(head, g)); if (Geo.len(rx) < .02f) rx = Vector3(1f, 0f, 0f); rx = unit(rx); val fz = cross(rx, up); val u = up
        val m = floatArrayOf(rx.x, u.x, fz.x, rx.y, u.y, fz.y, rx.z, u.z, fz.z); val size = Geo.smooth(t / 1.2f).coerceAtLeast(.001f)
        pool.execute { try { mesh.emit(0, buf, 0, buf.n, m, size, g.x, g.y, g.z); ready = true } catch (e: Throwable) { Log.e("RoomBouquet", "write", e) } finally { busy = false } }
    }
}
