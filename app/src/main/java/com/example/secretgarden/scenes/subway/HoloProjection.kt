package com.example.secretgarden.scenes.subway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import com.example.secretgarden.scenes.subway.Geo.add
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 第一章投影（网页 index.html "holo" 段的原生重做）。坐标原点 = 书页中央（书平放后的书脊顶面），
 * +Y 竖直向上，+Z 朝向观者（与网页 holo 组一致）。
 *  1) 画面粒子：池塘插画 ch1_a 的 2 万颗彩色光点，从第一章书页螺旋升起汇成画面；柔和椭圆边缘，
 *     边缘光点像蒲公英种子飘离；伪深度（下方/边缘近、亮处远）；风吹轻摆；离场时向上、向观者飘散。
 *  2) 两层暖光光锥 + 30 道放射光线 + 书页光斑 + 镜头光晕
 *  3) 光束里飘的花粉光点（700）
 *  4) 围着投影打旋的花瓣与叶子（110）
 *  5) 两只蝴蝶
 *  6) 发光文字（可轻触）+ 外发光层
 */
internal class HoloProjection(ctx: Context, emitX: Float, private val chapter: Int = 1) {
    companion object {
        private const val TW = 2048; private const val TH = 1000
        const val HW = 1.0f; const val HH = 0.5f; const val HY0 = 0.05f; const val ZP = -0.5f
        private const val GX = 128; private const val GY = 64
        const val TEXT_NAME = "ch1_text"
        /** 点第一章后粒子飘散的时长（与花园粒子开场重叠衔接） */
        const val LEAVE = 3.6f
        val TEXT_POS = Vector3(0f, 0.30f, -0.12f)   // 在粒子画面（z = -0.5）前面
    }

    enum class State { OFF, RISING, ON, LEAVING }
    var state = State.OFF
        private set
    var t = 0f            // 状态计时
        private set
    val root = Entity().also { it.setName("holo") }
    /** 0..1：投影亮着时车厢变暗（网页 holoDim） */
    var dim = 0f
        private set

    private val emit = Vector3(emitX, 0f, 0f)

    // ---------- 1) 画面粒子 ----------
    private val img = QuadParticles(GX * GY, dotTex(64, 0.36f), BlendingMode.TRANSPARENT,
        Vector3(-6f, -3f, -5f), Vector3(6f, 4f, 4f), "holo_img")
    private val pu = FloatArray(GX * GY); private val pv = FloatArray(GX * GY)
    private val rr = FloatArray(GX * GY * 4)
    private val cr = FloatArray(GX * GY); private val cg = FloatArray(GX * GY); private val cb = FloatArray(GX * GY)
    private val nzA = FloatArray(GX * GY); private val lumA = FloatArray(GX * GY)

    // ---------- 2) 光 ----------
    private val beams = Entity()
    private val beamMats = ArrayList<UnlitMaterial>()
    private lateinit var raysMat: UnlitMaterial
    private val emitGlowMat: UnlitMaterial
    private val lensMat: UnlitMaterial

    // ---------- 3) 花粉 / 4) 花瓣 ----------
    private val motes = QuadParticles(700, dotTex(32, 0f), BlendingMode.ADD, Vector3(-1f, -0.2f, -1f), Vector3(1f, 1f, 0.5f), "holo_motes")
    private val moteR = FloatArray(700 * 4)
    private val flutter = QuadParticles(110, flutterTex(), BlendingMode.TRANSPARENT, Vector3(-1.3f, -0.2f, -1.2f), Vector3(1.3f, 1.2f, 0.8f), "holo_petals")
    private val flR = FloatArray(110 * 4)

    // ---------- 5) 蝴蝶 ----------
    private class Butterfly(val grp: Entity, val l: Entity, val r: Entity, val ph: Float, val mat: UnlitMaterial)
    private val butterflies = ArrayList<Butterfly>()

    // ---------- 6) 文字 ----------
    val text: Entity
    private val textMat: UnlitMaterial
    private val glowMat: UnlitMaterial
    private var textPulse = 0f
    private var frame = 0
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    @Volatile private var ready = false

    init {
        // 画面粒子：按网格取样插画颜色（略微模糊，等效网页 textureLod 1.8），并取一张极模糊的亮度图算伪深度
        val src = Geo.bitmap(ctx, "subway/ch${chapter}_a.jpg")
        val small = Bitmap.createScaledBitmap(src, 320, 181, true)
        val blur = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(src, 16, 9, true), 64, 36, true)
        val crop = (1272f / 720f) / (HW / HH)          // 画面比 2:1，图片 1.77:1 → 纵向取中间 88%
        val rnd = Random(11)
        var i = 0
        for (j in 0 until GY) for (k in 0 until GX) {
            val u = (k + 0.5f + (rnd.nextFloat() - 0.5f) * 0.3f) / GX
            val v = (j + 0.5f + (rnd.nextFloat() - 0.5f) * 0.3f) / GY
            pu[i] = u; pv[i] = v
            for (c in 0 until 4) rr[i * 4 + c] = rnd.nextFloat()
            val sv = 0.5f + (v - 0.5f) * crop
            val px = small.getPixel((u * (small.width - 1)).toInt(), ((1f - sv) * (small.height - 1)).toInt())
            fun ch(x: Int) = (x / 255f).toDouble().pow(0.85).toFloat() * 1.1f
            cr[i] = ch(Color.red(px)) * 1.04f; cg[i] = ch(Color.green(px)) * 1.02f; cb[i] = ch(Color.blue(px)) * 0.95f
            lumA[i] = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f
            val bp = blur.getPixel((u * (blur.width - 1)).toInt(), ((1f - sv) * (blur.height - 1)).toInt())
            val lc = (0.3f * Color.red(bp) + 0.59f * Color.green(bp) + 0.11f * Color.blue(bp)) / 255f
            val dx = u - 0.5f; val dy = (v - 0.58f) * 1.4f
            val rad = Geo.smooth((sqrt(dx * dx + dy * dy) - 0.12f) / 0.5f)
            nzA[i] = (0.5f * (1f - v) + 0.45f * rad - 0.7f * (lc - 0.38f) + 0.1f).coerceIn(0f, 1f)
            i++
        }
        root.addChild(img.entity)

        // 光锥（外层罩住整幅画面，内层亮芯）+ 放射光线：从书脊中央发出
        val apex = Vector3(0f, 0.006f, 0f)
        Geo.pose(beams, apex)
        for ((k, s, yOff) in listOf(Triple(0.85f, 1.08f, 0f), Triple(0.7f, 0.42f, -0.08f))) {
            val cy = HY0 + HH / 2f
            val c = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (a, b) -> Vector3(a * HW / 2 * s, cy + b * HH / 2 * s + yOff - apex.y, ZP) }
            val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>(); val idx = ArrayList<Int>()
            for (f in 0 until 4) { val b0 = pos.size; pos += Vector3(0f, 0f, 0f); pos += c[f]; pos += c[(f + 1) % 4]
                uv += Vector2(0.5f, 1f); uv += Vector2(0f, 0f); uv += Vector2(1f, 0f); idx += listOf(b0, b0 + 1, b0 + 2) }
            val m = Geo.textured(beamTex(), BlendingMode.ADD).apply { setOpacity(k) }
            beamMats += m
            beams.addChild(ModelEntity(mesh(pos, uv, idx, "beam"), m))
        }
        run {
            val r = Random(77); val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>(); val idx = ArrayList<Int>()
            repeat(30) {
                val tx = (r.nextFloat() - 0.5f) * HW * 1.1f; val ty = HY0 + r.nextFloat() * HH * 1.02f - apex.y; val tz = ZP + (r.nextFloat() - 0.5f) * 0.1f
                val w1 = 0.02f + r.nextFloat() * 0.05f
                // 两片交叉的细长片：一片横向展开，一片纵向展开
                for (axis in 0..1) {
                    val b0 = pos.size
                    fun off(w: Float) = if (axis == 0) Vector3(w, 0f, 0f) else Vector3(0f, w, 0f)
                    pos += off(-0.002f); pos += off(0.002f); pos += add(Vector3(tx, ty, tz), off(w1)); pos += add(Vector3(tx, ty, tz), off(-w1))
                    uv += Vector2(0f, 1f); uv += Vector2(1f, 1f); uv += Vector2(1f, 0f); uv += Vector2(0f, 0f)
                    idx += listOf(b0, b0 + 1, b0 + 2, b0, b0 + 2, b0 + 3)
                }
            }
            raysMat = Geo.textured(rayTex(), BlendingMode.ADD).apply { setOpacity(0.8f) }
            beams.addChild(ModelEntity(mesh(pos, uv, idx, "rays"), raysMat))
        }
        root.addChild(beams)
        // 书页光斑（平躺）与镜头光晕（正对观者）
        val glow = glowTex()
        emitGlowMat = Geo.textured(glow, BlendingMode.ADD).apply { setOpacity(0f) }
        root.addChild(ModelEntity(Geo.quad(
            Vector3(emitX - 0.1f, 0.006f, 0.07f), Vector3(emitX + 0.1f, 0.006f, 0.07f),
            Vector3(emitX + 0.1f, 0.006f, -0.07f), Vector3(emitX - 0.1f, 0.006f, -0.07f)), emitGlowMat))
        lensMat = Geo.textured(glow, BlendingMode.ADD).apply { setOpacity(0f) }
        root.addChild(ModelEntity(Geo.rect(Vector3(emitX, 0.016f, 0.01f), 0.15f, 0.15f), lensMat))

        // 花粉
        val mr = Random(23); for (q in moteR.indices) moteR[q] = mr.nextFloat()
        for (q in 0 until 700) { motes.r[q] = 1f; motes.g[q] = 0.95f; motes.b[q] = 0.75f }
        root.addChild(motes.entity)
        // 花瓣 / 叶子
        val fr = Random(41); for (q in flR.indices) flR[q] = fr.nextFloat()
        for (q in 0 until 110) {
            val w = flR[q * 4 + 3]
            val tint = when { w < 0.21f -> floatArrayOf(1f, 0.82f, 0.88f); w < 0.42f -> floatArrayOf(1f, 1f, 0.96f); w < 0.62f -> floatArrayOf(1f, 0.93f, 0.7f); else -> floatArrayOf(0.8f, 0.95f, 0.7f) }
            flutter.r[q] = tint[0]; flutter.g[q] = tint[1]; flutter.b[q] = tint[2]
            val leaf = w >= 0.62f
            flutter.u0[q] = if (leaf) 0.5f else 0f; flutter.u1[q] = if (leaf) 1f else 0.5f
        }
        root.addChild(flutter.entity)

        // 蝴蝶
        for ((c1, c2, ph) in listOf(Triple(0xFFF4A259.toInt(), 0xFFFFE3A3.toInt(), 0f), Triple(0xFF9EC5E8.toInt(), 0xFFF3F8FF.toInt(), 2.6f))) {
            val mat = Geo.textured(wingTex(c1, c2), BlendingMode.TRANSPARENT)
            val grp = Entity()
            fun wing(sign: Float): Entity {
                val w = 0.042f
                val e = ModelEntity(Geo.quad(
                    Vector3(0f, 0f, w / 2), Vector3(sign * w, 0f, w / 2), Vector3(sign * w, 0f, -w / 2), Vector3(0f, 0f, -w / 2),
                    if (sign > 0) listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))
                    else listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))), mat)
                grp.addChild(e); return e
            }
            val l = wing(1f); val r = wing(-1f)
            grp.addChild(ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), 0.003f, 0.003f), Geo.solid(Color4(0.29f, 0.23f, 0.16f, 1f))))
            root.addChild(grp)
            butterflies += Butterfly(grp, l, r, ph, mat)
        }

        // 发光文字（外发光层在后）
        val tw = 0.92f; val th = tw * TH / TW
        glowMat = Geo.textured(textBitmap(glowOnly = true), BlendingMode.ADD).apply { setOpacity(0f) }
        root.addChild(ModelEntity(Geo.rect(add(TEXT_POS, Vector3(0f, 0f, -0.004f)), tw * 1.04f, th * 1.04f), glowMat))
        textMat = Geo.textured(textBitmap(glowOnly = false), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
        text = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), tw, th), textMat)
        text.setName(TEXT_NAME); Geo.pose(text, TEXT_POS)
        text.components.set(InteractableComponent())
        text.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(tw, th, 0.03f))), PhysicsMaterialResource()))
        root.addChild(text)

        hideAll()
    }

    private fun hideAll() {
        img.setVisible(false); motes.setVisible(false); flutter.setVisible(false)
        Geo.opacity(beams, 0f)
        for (b in butterflies) Geo.opacity(b.grp, 0f)
    }

    /** 投影升起（网页 showChapter(1)） */
    fun rise() {
        if (state != State.OFF) return
        state = State.RISING; t = 0f
        img.setVisible(true); motes.setVisible(true); flutter.setVisible(true)
    }

    /** 文字被轻触时闪一下（不离场） */
    fun pulse() { textPulse = 1f }

    /** 进入第一章：粒子向上、向观者飘散，光束收起（网页 holoState='leaving'） */
    fun leave() {
        if (state == State.LEAVING) return
        state = State.LEAVING; t = 0f; textPulse = 1f
    }

    /** 下一幕的粒子已经亮起：离场的粒子从这时起才慢慢淡出；在那之前一直飘着、转着，中间不会黑 */
    fun handOff() { if (handT < 0f) handT = t }
    private var handT = -1f
    private val gone: Float get() = if (handT < 0f) 0f else ((t - handT) / 3.6f).coerceIn(0f, 1f)
    val finished: Boolean get() = state == State.LEAVING && gone >= 1f
    val textReady: Boolean get() = state == State.ON || (state == State.RISING && t > 2.4f)

    fun tick(dt: Float, time: Float) {
        dim += (((if (state == State.RISING || state == State.ON) 1f else 0f)) - dim) * (dt * 1.2f).coerceAtMost(1f)
        if (state == State.OFF) return
        t += dt
        fun c01(x: Float) = x.coerceIn(0f, 1f)
        fun sm(x: Float) = Geo.smooth(x)
        val rise: Float; val burst: Float; val beam: Float; val beamOp: Float; val moteOp: Float; val vis: Float; val textOp: Float
        if (state == State.LEAVING) {
            val k = c01(t / 1.4f); vis = 1 - k
            rise = 1f; burst = c01(t / LEAVE); beam = 1f; beamOp = 1 - k; moteOp = 1 - k
            emitGlowMat.setOpacity((1 - k) * 0.8f); lensMat.setOpacity((1 - k) * 0.8f)
            // 点击后文字先变亮，再随粒子慢慢化开
            textOp = 1f - sm(c01((t - 0.5f) / (LEAVE * 0.6f)))
        } else {
            burst = 0f; beamOp = 1f
            beam = sm(c01((t - 0.4f) / 1.0f))
            emitGlowMat.setOpacity(c01((t - 0.2f) / 0.6f) * (0.8f + 0.2f * sin(time * 2.2f)))
            lensMat.setOpacity(c01((t - 0.2f) / 0.5f) * (0.85f + 0.15f * sin(time * 3.1f)))
            moteOp = c01((t - 0.8f) / 1.0f)
            rise = c01((t - 0.8f) / 2.4f)
            vis = 1f
            textOp = sm(c01((t - 2.4f) / 1.2f))
            Geo.pose(text, add(TEXT_POS, Vector3(0f, -0.02f * (1 - textOp), 0f)))
            if (state == State.RISING && t > 3.6f) state = State.ON
        }
        // 光：光锥从书脊向画面长出
        Geo.opacity(beams, beamOp)
        Geo.tf(beams).setScaleVector(Vector3(beam.coerceAtLeast(0.001f), beam.coerceAtLeast(0.001f), beam.coerceAtLeast(0.001f)))
        raysMat.setOpacity(0.8f * (0.6f + 0.4f * sin(time * 0.5f)) * beamOp)

        // 文字：轻轻呼吸，点按时闪一下
        textPulse = (textPulse - dt * 2.5f).coerceAtLeast(0f)
        textMat.setOpacity(textOp)
        val lit = if (state == State.LEAVING) sm(c01(t / 0.4f)) else 0f
        val b = 0.86f + 0.14f * lit
        textMat.setBaseColor(com.pico.spatial.core.math.Color4(b, b, b * (0.97f + 0.03f * lit), 1f))
        glowMat.setOpacity(textOp * (0.12f + 0.04f * sin(time * 1.6f) + 0.55f * lit))
        val ts = 1f + 0.04f * sin(PI.toFloat() * textPulse)
        Geo.tf(text).setScaleVector(Vector3(ts, ts, ts))

        frame++
        val t0 = android.os.SystemClock.elapsedRealtimeNanos()
        // 粒子计算放到后台线程，主线程只提交上一轮算好的缓冲（避免卡住主线程 → "没有响应"）
        if (!busy) {
            if (ready) { img.commit(); motes.commit(); ready = false }
            busy = true
            val tm = time; val ri = rise; val bu = burst; val mo = moteOp; val go = gone; val lt = if (state == State.LEAVING) t else 0f
            worker.execute {
                try { updateImage(tm, ri, bu, go, lt); updateMotes(tm, mo); ready = true }
                catch (e: Throwable) { android.util.Log.e("HoloProjection", "particle update failed", e) }
                finally { busy = false }
            }
        }
        val ms = (android.os.SystemClock.elapsedRealtimeNanos() - t0) / 1e6f
        if (frame % 90 == 0) android.util.Log.i("HoloProjection", "state=$state t=$t particles ms=$ms")
        val fl = if (state == State.RISING || state == State.ON) c01((t - 1.2f) / 1.5f) else vis
        updateFlutter(time, fl)
        updateButterflies(time, fl)
        if (finished) { img.setVisible(false); motes.setVisible(false); flutter.setVisible(false) }
    }

    private fun ease(x: Float) = if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).let { it * it * it } / 2

    private fun updateImage(time: Float, rise: Float, burst: Float, gone: Float, leaveT: Float) {
        val n = GX * GY
        for (i in 0 until n) {
            val u = pu[i]; val v = pv[i]
            val r0 = rr[i * 4]; val r1 = rr[i * 4 + 1]; val r2 = rr[i * 4 + 2]; val r3 = rr[i * 4 + 3]
            val nz = nzA[i]
            val zz = (nz - 0.55f) * 0.45f + (r2 - 0.5f) * 0.01f
            // 柔和的圆角矩形边缘，边缘随时间起伏
            val qx = (u - 0.5f) * 2f; val qy = (v - 0.5f) * 2f
            val an = atan2(qy, qx)
            val wob = 0.05f * sin(an * 5f + time * 0.6f) + 0.035f * sin(an * 9f - time * 0.45f)
            val ax = abs(qx); val ay = abs(qy)
            val rq = sqrt(sqrt(ax * ax * ax * ax + ay * ay * ay * ay))
            val edge = 1f - Geo.smooth((rq - (0.86f + wob * 0.6f)) / 0.16f)
            val loose = 1f - edge
            var tx = (u - 0.5f) * HW * (1f + zz * 0.35f); var ty = HY0 + v * HH; var tz = zz + ZP
            tx += (sin(time * 0.7f + v * 3f + r0 * 2f) * 0.004f + sin(time * 1.9f + r1 * 20f) * 0.0015f) * (1f + nz)
            val dr = time * (0.04f + 0.05f * r2) + r3; val drift = dr - floor(dr)
            tx += loose * sin(r0 * 30f + time * 0.5f) * 0.1f; ty += loose * drift * 0.28f; tz += loose * cos(r1 * 20f + time * 0.4f) * 0.08f
            // 汇聚：从书页螺旋升起
            val e = ease((rise * 1.8f - (r2 * 0.45f + v * 0.35f)).coerceIn(0f, 1f))
            val sx = emit.x + (r0 - 0.5f) * 0.04f; val sy = emit.y + 0.005f; val sz = emit.z + (r1 - 0.5f) * 0.04f
            val ang = r3 * 6.2832f + e * 5f
            val se = sin(PI.toFloat() * e)
            var px = sx + (tx - sx) * e + cos(ang) * 0.12f * se
            var py = sy + (ty - sy) * e + se * 0.06f
            var pz = sz + (tz - sz) * e + sin(ang) * 0.12f * se
            // 离场：画面像一阵风一样散开，向四周和观者身边飘去，并渐渐变成花园粒子开场那种白色光点
            val bk = 1f - (1f - burst).let { it * it * it }
            // 一部分掠过观者身边，一部分退向远处，拉开前后层次；外圈带一点旋转
            val far = r2 * r2 * 4.2f - 1.6f          // -1.6（远）.. 2.6（身后）
            val wide = 1f + 0.45f * abs(far)
            val sw = bk * (1.1f - r3) * 0.9f + 0.13f * leaveT * bk * (0.6f + 0.8f * r1); val ox = ((tx) * 2.8f + (r0 - 0.5f) * 2.0f) * wide; val oy = ((ty - (HY0 + HH * 0.5f)) * 2.8f + (r1 - 0.5f) * 1.4f) * wide
            px += (ox * cos(sw) - oy * sin(sw)) * bk
            py += (ox * sin(sw) * 0.5f + oy * cos(sw) + 0.2f) * bk
            pz += far * bk
            img.x[i] = px; img.y[i] = py; img.z[i] = pz
            img.size[i] = 0.0105f * (0.92f + 0.22f * r1 + (1f - e) * 0.6f + loose * 0.4f) * (1f + burst * 0.6f)
            val warm = 1f - e
            val wh = Geo.smooth(burst * 1.6f)
            img.r[i] = (cr[i] + 0.07f * warm) * (1 - wh) + wh; img.g[i] = (cg[i] + 0.06f * warm) * (1 - wh) + wh; img.b[i] = (cb[i] + 0.02f * warm) * (1 - wh) + wh
            val alive = if (e > 0.001f) 1f else 0f
            img.a[i] = (0.93f + 0.07f * sin(time * 2f + r0 * 50f)) * (0.3f + 0.7f * e) * alive * (1f - 0.45f * Geo.smooth((burst - 0.5f) / 0.5f)) * (1f - Geo.smooth((gone * 1.5f - r0 * 0.5f))) *
                (0.12f + 0.88f * edge) * (1f + (sin(PI.toFloat() * drift) - 1f) * loose) *
                (0.6f + 0.4f * Geo.smooth(lumA[i] / 0.15f)) * 1.15f * (if (chapter == 2) 0.8f else 1f)
        }
        img.prepare()
    }

    private fun updateMotes(time: Float, op: Float) {
        for (i in 0 until 700) {
            val a = moteR[i * 4]; val b = moteR[i * 4 + 1]; val c = moteR[i * 4 + 2]; val d = moteR[i * 4 + 3]
            val ff = time * (0.08f + 0.07f * c) + d; val f = ff - floor(ff)
            val sx = emit.x + (a - 0.5f) * 0.03f; val sz = (b - 0.5f) * 0.03f
            val ex = (a - 0.5f) * HW * 1.05f; val ey = HY0 + b * HH; val ez = ZP + (c - 0.5f) * 0.3f
            motes.x[i] = sx + (ex - sx) * f + sin(time * 1.2f + c * 20f) * 0.01f * f
            motes.y[i] = ey * f
            motes.z[i] = sz + (ez - sz) * f + cos(time * 0.9f + a * 17f) * 0.008f * f
            motes.size[i] = 0.004f + 0.006f * c
            motes.a[i] = sin(PI.toFloat() * f) * op * 0.7f
        }
        motes.prepare()
    }

    private fun updateFlutter(time: Float, op: Float) {
        for (i in 0 until 110) {
            val a0 = flR[i * 4]; val b0 = flR[i * 4 + 1]; val c0 = flR[i * 4 + 2]; val d0 = flR[i * 4 + 3]
            val ff = time * (0.035f + 0.03f * c0) + d0; val f = ff - floor(ff)
            val a = time * (0.25f + 0.25f * a0) + b0 * 6.2832f; val rad = 0.55f + 0.55f * c0
            flutter.x[i] = sin(a) * rad + sin(time * 1.7f + d0 * 30f) * 0.02f
            flutter.y[i] = HY0 * 0.4f + f * (HH + 0.3f)
            flutter.z[i] = ZP * 0.5f + cos(a) * rad * 0.45f
            flutter.size[i] = 0.02f + 0.02f * a0
            val vAng = time * (1f + 2f * c0) * (if (a0 > 0.5f) 1f else -1f) + b0 * 9f
            flutter.rot[i] = vAng
            flutter.squash[i] = 0.55f + 0.45f * abs(sin(vAng * 0.7f))
            flutter.a[i] = Geo.smooth(f / 0.12f) * Geo.smooth((1f - f) / 0.2f) * op * 0.9f
        }
        flutter.upload()
    }

    private fun bfPos(x: Float) = Vector3(
        sin(x * 0.8f) * 0.75f + sin(x * 2.1f) * 0.06f,
        HY0 + HH * 0.5f + sin(x * 1.3f) * 0.3f + sin(x * 3.7f) * 0.03f,
        ZP * 0.35f + cos(x * 0.6f) * 0.3f)

    private fun updateButterflies(time: Float, op: Float) {
        for (b in butterflies) {
            Geo.opacity(b.grp, op)
            val tt = time * 0.55f + b.ph
            val p = bfPos(tt); val q = bfPos(tt + 0.05f)
            val yaw = atan2(q.x - p.x, q.z - p.z)          // 局部 +Z 指向前进方向
            Geo.pose(b.grp, p, Quat(Vector3(0f, 1f, 0f), yaw))
            val flap = sin(time * 16f + b.ph * 3f) * 0.9f + 0.2f
            Geo.tf(b.l).setQuaternion(Quat(Vector3(0f, 0f, 1f), flap))
            Geo.tf(b.r).setQuaternion(Quat(Vector3(0f, 0f, 1f), -flap))
        }
    }

    fun owns(e: Entity?): Boolean {
        var x = e
        while (x != null) { if (x.getName() == TEXT_NAME) return true; x = x.getParent() }
        return false
    }

    // ---------------- 贴图 ----------------
    private fun mesh(pos: List<Vector3>, uv: List<Vector2>, idx: List<Int>, name: String): MeshResource =
        MeshResource.createWithMeshModel(MeshModel(pos, idx, List(pos.size) { Vector3(0f, 0f, 1f) }, List(pos.size) { Vector4(1f, 0f, 0f, 1f) }, uv), null, name)

    /** 圆点：hard=0 时为柔光点（花粉），否则 smoothstep(.5, hard) 的软边圆 */
    private fun dotTex(s: Int, hard: Float): Bitmap {
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val px = IntArray(s * s)
        for (j in 0 until s) for (i in 0 until s) {
            val d = sqrt(((i + 0.5f) / s - 0.5f).let { it * it } + ((j + 0.5f) / s - 0.5f).let { it * it })
            val a = if (hard > 0f) Geo.smooth((0.5f - d) / (0.5f - hard)) else Geo.smooth((0.5f - d) / 0.5f)
            px[j * s + i] = Color.argb((a * 255).toInt(), 255, 255, 255)
        }
        b.setPixels(px, 0, s, 0, 0, s, s); return b
    }

    private fun glowTex(): Bitmap {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(0f, 0f, 128f, 128f, Paint().apply {
            shader = RadialGradient(64f, 64f, 64f, intArrayOf(0xFFFFFAE4.toInt(), 0x73FFE2A0, 0x00FFE2A0), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        })
        return b
    }

    /** 光锥：v=1 在光源（亮），v=0 在画面边（淡）；横向一束束放射纹 */
    private fun beamTex(): Bitmap {
        val w = 128; val h = 128; val px = IntArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            val hgt = 1f - j / (h - 1f)            // 0 = 光源
            val ang = i / (w - 1f) * 6.2832f
            val rays = 0.72f + 0.28f * (0.5f + 0.5f * sin(ang * 5f)).pow(2)
            val a = (0.03f + 0.36f * (1f - hgt).pow(2.4f)) * rays
            val g = Geo.smooth(hgt / 0.9f)
            px[(h - 1 - j) * w + i] = Color.argb((a * 255).toInt().coerceIn(0, 255),
                ((1f + (0.9f - 1f) * g) * 255).toInt(), ((0.92f + (1f - 0.92f) * g) * 255).toInt(), ((0.70f + (0.8f - 0.70f) * g) * 255).toInt())
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun rayTex(): Bitmap {
        val w = 32; val h = 128; val px = IntArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            val vy = 1f - j / (h - 1f)               // uv.y：1 = 光源
            val across = (1f - abs(i / (w - 1f) - 0.5f) * 2f).pow(2)
            val a = across * (0.35f * vy.pow(1.6f) + 0.04f)
            px[j * w + i] = Color.argb((a * 255).toInt().coerceIn(0, 255), 255, 242, 210)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun flutterTex(): Bitmap {
        val b = Bitmap.createBitmap(256, 128, Bitmap.Config.ARGB_8888); val g = Canvas(b)
        g.save(); g.translate(64f, 64f)
        val petal = Path().apply { moveTo(0f, -46f); cubicTo(34f, -30f, 30f, 26f, 0f, 44f); cubicTo(-30f, 26f, -34f, -30f, 0f, -46f) }
        g.drawPath(petal, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, -10f, 46f, 0xFFFFFFFF.toInt(), 0xFFFFD9E2.toInt(), Shader.TileMode.CLAMP) })
        g.restore()
        g.save(); g.translate(192f, 64f); g.rotate(17f)
        val leaf = Path().apply { moveTo(0f, -48f); quadTo(36f, 0f, 0f, 48f); quadTo(-36f, 0f, 0f, -48f) }
        g.drawPath(leaf, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(-30f, 0f, 30f, 0f, 0xFFCFE9A8.toInt(), 0xFFFFFFFF.toInt(), Shader.TileMode.CLAMP) })
        g.drawLine(0f, -44f, 0f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x9978A050.toInt(); strokeWidth = 2f })
        g.restore()
        return b
    }

    private fun wingTex(c1: Int, c2: Int): Bitmap {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888); val g = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(10f, 64f, 90f, c2, c1, Shader.TileMode.CLAMP) }
        g.drawPath(Path().apply { moveTo(4f, 60f); cubicTo(40f, -6f, 124f, 4f, 108f, 46f); cubicTo(100f, 62f, 60f, 64f, 4f, 64f) }, p)
        g.drawPath(Path().apply { moveTo(4f, 66f); cubicTo(60f, 66f, 98f, 82f, 88f, 108f); cubicTo(76f, 128f, 26f, 112f, 4f, 70f) }, p)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD9FFFFFF.toInt() }
        for ((x, y, r) in listOf(Triple(84f, 36f, 6f), Triple(64f, 30f, 4f), Triple(70f, 96f, 5f))) g.drawCircle(x, y, r, dot)
        return b
    }

    /** 章节文字：宋体、中英对照、白字（亮度由材质颜色控制）；glowOnly 时只画柔光层 */
    private fun textBitmap(glowOnly: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val song = Typeface.create("serif", Typeface.NORMAL)
        // 很淡的暗色衬底（椭圆渐隐），让文字压在粒子上也看得清
        if (!glowOnly) cv.drawRect(0f, 0f, TW.toFloat(), TH.toFloat(), Paint().apply {
            shader = RadialGradient(TW / 2f, TH / 2f, TW * 0.5f, if (chapter == 2) intArrayOf(0xD908120C.toInt(), 0xB808120C.toInt(), 0x0008120C) else intArrayOf(0x9908120C.toInt(), 0x6608120C, 0x0008120C), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            val m = android.graphics.Matrix(); m.setScale(1f, TH / (TW * 0.8f), TW / 2f, TH / 2f); shader.setLocalMatrix(m)
        })
        fun line(txt: String, y: Float, size: Float, bold: Boolean = false, alpha: Int = 255) {
            cv.drawText(txt, TW / 2f, y, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = if (bold) Typeface.create(song, Typeface.BOLD) else song
                textSize = size; textAlign = Paint.Align.CENTER
                color = if (glowOnly) 0xFFFFEBC0.toInt() else Color.argb(alpha, 255, 255, 255)
                if (glowOnly) maskFilter = android.graphics.BlurMaskFilter(26f, android.graphics.BlurMaskFilter.Blur.NORMAL)
                else setShadowLayer(8f, 0f, 2f, 0x99000000.toInt())
            })
        }
        if (chapter == 2) {
            line("第二章　常常期待，有时收获", 150f, 108f, bold = true)
            line("Chapter Two · Hope Often, Harvest Sometimes", 240f, 60f, alpha = 235)
            line("原来，善意的馈赠未必需要轰轰烈烈的付出。", 400f, 72f)
            line("Kindness never has to be a grand gesture.", 474f, 52f, alpha = 230)
            line("有时，只是伸出手，递出一份微小的温暖，", 590f, 72f)
            line("自己心底也会留存绵长温柔的芬芳。", 680f, 72f)
            line("Sometimes you only reach out and offer a little warmth,", 758f, 52f, alpha = 230)
            line("and its gentle fragrance stays with you.", 822f, 52f, alpha = 230)
            line("轻触文字，开启第二章　·　Tap to begin", 940f, 50f, alpha = 235)
            return bmp
        }
        line("第一章　不弃微末，常常播种", 150f, 108f, bold = true)
        line("Chapter One · Small Things, Sown Often", 240f, 60f, alpha = 235)
        line("改变世界，不一定需要惊天动地的大事。", 400f, 72f)
        line("Changing the world doesn't always take something grand.", 474f, 52f, alpha = 230)
        line("有时只是弯下腰，拾起一件被遗弃的东西，", 590f, 72f)
        line("就能让一处土地重新焕发生机。", 680f, 72f)
        line("Sometimes you only bend down, pick up what was left behind,", 758f, 52f, alpha = 230)
        line("and a patch of land comes back to life.", 822f, 52f, alpha = 230)
        line("轻触文字，走进花园　·　Tap to enter the garden", 940f, 50f, alpha = 235)
        return bmp
    }
}
