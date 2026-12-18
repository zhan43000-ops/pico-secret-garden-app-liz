package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.secretgarden.scenes.reality.DynMesh
import com.example.secretgarden.scenes.reality.VertBuf
import com.example.secretgarden.scenes.subway.Geo
import com.example.secretgarden.scenes.subway.QuadParticles
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.util.concurrent.ExecutorService
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 花园里拾起垃圾后长出的一株花（design/flower-bloom 原型）：
 * 光点溅起 → 绕着花茎盘旋升起、花茎长高、叶子舒展 → 光点向茎顶聚合、长出花苞 → 花瓣由外到内逐片绽放、光点散开飘落 → 侧枝半开、轻轻摇曳。
 *
 * [entity] 放在花园根实体下、花的根部；[scale] 把原型尺寸（花茎约 0.6 m）放大到花园里原来那朵花的高度。
 * 网格在后台线程 [pool] 写，主线程提交；粒子每帧在主线程算（位置直接由时间算出）。
 */
internal class GardenBloom(sp: BloomSpecies, seed: Int, base: Vector3, scale: Float, spray: Vector3, private val pool: ExecutorService) {
    internal companion object {
        /** 地铁阶段提前建好开花特效的贴图，种花时不再新建 */
        fun prewarm() { for (b in listOf(dot(), glow(), ring(), mist())) Geo.share(b) }
        private const val PN = 240; private const val AMB = 16
        val GOLD = floatArrayOf(1f, .92f, .64f); val WHITE = floatArrayOf(1f, 1f, .96f)
        var dotBmp: Bitmap? = null; var glowBmp: Bitmap? = null; var ringBmp: Bitmap? = null; var mistBmp: Bitmap? = null
        fun tex(n: Int, f: (Float) -> Float): Bitmap = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also { b ->
            val c = (n - 1) / 2f; for (j in 0 until n) for (i in 0 until n) { val d = hypot(i - c, j - c) / (n / 2f); b.setPixel(i, j, Color.argb((f(d).coerceIn(0f, 1f) * 255).toInt(), 255, 255, 255)) } }
        fun dot() = dotBmp ?: tex(32) { d -> exp(-d * d * 3.5f) * .7f + smoothF((.35f - d) / .35f) * .5f }.also { dotBmp = it }
        fun glow() = glowBmp ?: tex(64) { d -> if (d >= 1f) 0f else exp(-d * d * 5f) * (1f - d) }.also { glowBmp = it }
        fun ring() = ringBmp ?: tex(128) { d -> if (d >= 1f || d < .3f) 0f else exp(-((d - .72f) / .16f).let { it * it }) * .9f }.also { ringBmp = it }
        fun mist() = mistBmp ?: tex(64) { d -> if (d >= 1f) 0f else .85f * (1f - d) * (1f - d) }.also { mistBmp = it }
    }

    val entity = Entity()
    private val shape = BloomShape(sp, seed)
    private val sp = sp
    private val out = BloomOut()
    private val buf: VertBuf; private val ix: IntArray; private val mesh: DynMesh
    private val sway = Entity()
    private val parts = QuadParticles(PN, dot(), BlendingMode.TRANSPARENT, Vector3(-1.2f, -.2f, -1.2f), Vector3(1.2f, 1.6f, 1.2f), "bloom_motes")
    private val halo: ModelEntity; private val haloMat: UnlitMaterial
    private val ringE: ModelEntity; private val ringMat: UnlitMaterial
    private val mistMat: UnlitMaterial
    private val sprayAt = floatArrayOf(spray.x / scale, (spray.y / scale).coerceIn(0f, .3f) + .03f, spray.z / scale)
    private val base = base; private val k = scale

    /** 动画时间（秒）；< 0 表示还没开始 */
    var t = -1f; private set
    private var frozen = false; private var faced = false
    @Volatile private var busy = false; @Volatile private var ready = false
    private val wait = FloatArray(PN); private val ang = FloatArray(PN); private val rad = FloatArray(PN); private val f = FloatArray(PN); private val spd = FloatArray(PN)
    private val del = FloatArray(PN); private val sz = FloatArray(PN); private val cm = FloatArray(PN); private val ph = FloatArray(PN); private val dir = FloatArray(PN * 3)
    private val bs = FloatArray(PN); private val life = FloatArray(PN); private val sign = FloatArray(PN)

    init {
        // 第一遍只数点、建索引；之后每帧按同样的顺序写
        shape.build(out, 0f); ix = out.ix.toIntArray(); buf = VertBuf(out.n); out.buf = buf; out.first = false
        mesh = DynMesh(out.n, ix, 1.2f, "garden_bloom")
        entity.addChild(sway); sway.addChild(mesh.entity)
        entity.addChild(parts.entity); parts.setVisible(false)
        haloMat = Geo.textured(glow(), BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(lerp(sp.cEdge[0], 1f, .55f), lerp(sp.cEdge[1], 1f, .55f), lerp(sp.cEdge[2], 1f, .55f), 1f)); setOpacity(0f) }
        halo = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), 1f, 1f), haloMat); entity.addChild(halo)
        ringMat = Geo.textured(ring(), BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(1f, .98f, .88f, 1f)); setOpacity(0f) }
        ringE = ModelEntity(flat(.5f, .004f), ringMat); entity.addChild(ringE)
        mistMat = Geo.textured(mist(), BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(lerp(sp.cMid[0], 1f, .35f), lerp(sp.cMid[1], 1f, .35f), lerp(sp.cMid[2], 1f, .35f), 1f)); setOpacity(0f) }
        entity.addChild(ModelEntity(flat(.35f, .003f), mistMat))
        val r = kotlin.random.Random(seed * 7 + 1)
        for (i in 0 until PN) { val a = acos(1f - 2f * r.nextFloat() * .75f); val z = r.nextFloat() * 6.28f
            ang[i] = r.nextFloat() * 6.28f; rad[i] = .12f + .25f * r.nextFloat(); f[i] = .15f + .95f * r.nextFloat(); spd[i] = r.nextFloat(); del[i] = r.nextFloat()
            sz[i] = .008f + .018f * r.nextFloat().let { it * it }; cm[i] = r.nextFloat(); ph[i] = r.nextFloat() * 6.28f
            dir[i * 3] = sin(a) * cos(z); dir[i * 3 + 1] = cos(a) * .85f + .15f; dir[i * 3 + 2] = sin(a) * sin(z)
            bs[i] = .12f + .32f * r.nextFloat(); life[i] = 1.4f + 1.8f * r.nextFloat(); sign[i] = if (i % 3 == 0) -1f else 1f }
        Geo.pose(entity, base, s = k); entity.enabled = false
    }

    private fun flat(h: Float, y: Float) = Geo.quad(Vector3(-h, y, -h), Vector3(h, y, -h), Vector3(h, y, h), Vector3(-h, y, h))

    /** 开始生长；[grown]：从漩涡回来时花已经开好 */
    fun start(grown: Boolean) { t = if (grown) 99f else 0f; entity.enabled = true; parts.setVisible(true) }

    /** [time] 全局秒；(ux, uz) 用户在花园里的水平位置 */
    fun tick(dt: Float, time: Float, ux: Float, uz: Float) {
        if (t < 0f) return
        t += dt
        // 花头朝向：开始时看花的人所在的方向（只定一次，之后不跟着转）
        val dx = (ux - base.x) / k; val dz = (uz - base.z) / k
        if (!faced) { faced = true; shape.toUser = norm(dx, 0f, dz) }
        if (ready) { mesh.commit(); ready = false; if (t > BloomTime.SETTLE) frozen = true }
        if (!frozen && !busy) { busy = true; val tt = t
            pool.execute { try { shape.build(out, tt); bloomNormals(buf, out.n, ix); mesh.emit(0, buf, 0, out.n, ID, 1f, 0f, 0f, 0f); ready = true } catch (e: Throwable) { Log.e("GardenBloom", "build", e) } finally { busy = false } } }
        // 长好以后整株轻轻摇摆
        val sw = smoothF((t - 2.6f) / 1.5f)
        Geo.pose(sway, Vector3(0f, 0f, 0f), Quat(Vector3(1f, 0f, 0f), .022f * sin(time * 1.05f + ph[0]) * sw).times(Quat(Vector3(0f, 0f, 1f), .03f * sin(time * .83f + ph[1]) * sw)))
        val st = shape.state(min(t, 30f)); val hc = shape.headCenter(st); val yaw = atan2(dx, dz); val face = Quat(Vector3(0f, 1f, 0f), yaw)
        // 花苞光晕：聚合时最亮，开花后留一点
        val hg = smoothF((t - 2.6f) / .8f) * (1f - smoothF((t - BloomTime.BLOOM - .1f) / .9f)); val idle = smoothF((t - 5f) / 2f)
        haloMat.setOpacity(.95f * hg + .10f * idle * (.8f + .2f * sin(time * 1.3f))); Geo.pose(halo, Vector3(hc[0], hc[1], hc[2]), face, .05f + .12f * hg + .06f * idle)
        // 开花时地面泛起一圈光
        val re = c01((t - BloomTime.BLOOM) / 1.6f); ringMat.setOpacity(if (re < 1f) .75f * sin(PI.toFloat() * min(1f, re * 1.15f)) else 0f); Geo.pose(ringE, Vector3(0f, 0f, 0f), null, .08f + 1.1f * smoothF(re))
        mistMat.setOpacity(.5f * smoothF(t / 1.2f) * (1f - .45f * smoothF((t - 4f) / 2f)))
        motes(time, st, hc, yaw)
    }

    private fun motes(time: Float, st: BloomShape.State, hl: FloatArray, yaw: Float) {
        val t = t; val cy = cos(yaw); val sy = sin(yaw); val q = parts
        Geo.pose(parts.entity, Vector3(0f, 0f, 0f), Quat(Vector3(0f, 1f, 0f), yaw))
        val gold = GOLD; val white = WHITE
        for (i in 0 until PN) {
            // 1 溅起（从垃圾原来的位置）
            val es = 1 - (1 - c01(t / .7f)).let { it * it }; val sdx = cos(ang[i]) * rad[i] / .37f; val sdz = sin(ang[i]) * rad[i] / .37f
            val s0 = (.08f + .16f * spd[i]) * es
            var px = sprayAt[0] + sdx * s0; var py = sprayAt[1] + .22f * es * f[i]; var pz = sprayAt[2] + sdz * s0
            // 2 盘旋升起，围着正在长高的花茎
            val u = smoothF((t - .45f - del[i] * .35f) / 2.3f); val c = bez(shape.curve, min(1f, f[i] * u) * st.k)
            val radius = lerp(rad[i], .03f + .035f * (1 - f[i]), u); val an = ang[i] + sign[i] * t * (1.7f + 1.3f * spd[i])
            val w1 = smoothF((t - .4f) / .55f)
            px = lerp(px, c[0] + cos(an) * radius, w1); py = lerp(py, c[1] + .02f + .015f * sin(t * 3 + ph[i]), w1); pz = lerp(pz, c[2] + sin(an) * radius, w1)
            // 3 向花苞聚合
            val w2 = smoothF((t - BloomTime.GATHER - del[i] * .45f) / .8f); val orb = .024f * (1 - w2 * .5f)
            px = lerp(px, hl[0] + cos(an * 2 + t * 5) * orb, w2); py = lerp(py, hl[1] + .016f * sin(t * 4 + ph[i]), w2); pz = lerp(pz, hl[2] + sin(an * 2 + t * 5) * orb, w2)
            var alpha = smoothF(t / .2f) * (.72f + .28f * w2); var size = sz[i] * (.8f + .35f * w2)
            val m0 = lerp(0f, 1f, cm[i]); var cr = lerp(lerp(gold[0], white[0], m0), white[0], .5f * w2); var cg = lerp(lerp(gold[1], white[1], m0), white[1], .5f * w2); var cb = lerp(lerp(gold[2], white[2], m0), white[2], .5f * w2)
            // 4 开花时散开、慢慢飘落，染上花的颜色
            val tb = t - BloomTime.BLOOM - del[i] * .15f
            if (tb > 0f) {
                val dist = bs[i] * (1 - exp(-tb * 2.6f)); val wb = smoothF(tb / .15f)
                val bx = hl[0] + dir[i * 3] * dist + sin(tb * 1.6f + ph[i]) * .025f * tb; val by = max(.006f, hl[1] + dir[i * 3 + 1] * dist - .035f * tb * tb); val bz = hl[2] + dir[i * 3 + 2] * dist + cos(tb * 1.3f + ph[i]) * .025f * tb
                px = lerp(px, bx, wb); py = lerp(py, by, wb); pz = lerp(pz, bz, wb)
                alpha *= 1 - smoothF(tb / life[i]); size *= 1 - .4f * smoothF(tb / 2f); val wc = smoothF(tb / .4f) * .75f
                cr = lerp(cr, lerp(sp.cEdge[0], sp.cMid[0], cm[i]), wc); cg = lerp(cg, lerp(sp.cEdge[1], sp.cMid[1], cm[i]), wc); cb = lerp(cb, lerp(sp.cEdge[2], sp.cMid[2], cm[i]), wc)
            }
            // 5 留下几颗花粉，绕着花慢慢转
            if (i < AMB) { val wa = smoothF((t - 4.6f - del[i]) / 1.5f)
                if (wa > 0f) { val fr = (time * .07f + f[i]) % 1f; val a2 = ang[i] + time * .5f * sign[i]; val r2 = .06f + .06f * f[i]
                    px = lerp(px, hl[0] + cos(a2) * r2, wa); py = lerp(py, hl[1] - .02f + .16f * fr, wa); pz = lerp(pz, hl[2] + sin(a2) * r2, wa)
                    alpha = max(alpha, wa * .55f * sin(PI.toFloat() * fr)); size = lerp(size, sz[i] * .8f, wa)
                    cr = lerp(cr, .98f, wa); cg = lerp(cg, .96f, wa); cb = lerp(cb, .80f, wa) } }
            // 植株坐标 → 粒子实体坐标（粒子实体绕 Y 转向看花的人，方片才正对着人）
            q.x[i] = px * cy - pz * sy; q.y[i] = py; q.z[i] = px * sy + pz * cy
            q.size[i] = size * (.75f + .25f * sin(time * 7 + ph[i] * 5)); q.a[i] = alpha; q.r[i] = cr; q.g[i] = cg; q.b[i] = cb
        }
        q.upload()
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private val ID = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
}
