package com.example.secretgarden.scenes.intro

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.sin

private const val TAG = "ParticleIntro"

/**
 * 粒子开场（节点严格按顺序）：
 *   0 在四周的空间里陆续亮起（接住地铁投影飘散的光点），分层绕着观者旋转
 *   1 蓄力后由近到远聚合，鸟门、小径、灯笼、花丛、小船都先由粒子成形；天光微亮
 *   2 [reveal] 交来的真实花园加载完之前，粒子停在成形状态轻轻浮动，绝不先露出模型
 *   3 高斯花园淡入、天光亮起 → 4 模型（小径等）淡入 → 5 粒子向上飘散淡出 → 结束（发光、垃圾等由 BlockLoader 之后加载）
 * 数据 assets/intro/entry_particles.bin（tools/build_garden_extras.py）：每点 float32 x10：目标 xyz、起点 xyz、rgb、延迟。
 * 顶点在后台线程计算，主线程只提交。
 */
object ParticleIntro {
    var ASSEMBLE = 6.0f
    var WINDOW = 0.4f        // 单个粒子的飞行时间，占 ASSEMBLE 的比例
    var SPLAT_FADE_START = 5.9f
    var SPLAT_FADE = 1.6f
    var MESH_DELAY = 0.8f    // 模型比高斯花园晚多久开始淡入
    var MESH_FADE = 1.2f
    var POINTS_FADE = 1.6f
    private const val MAX_WAIT = 20f

    private const val STRIDE = 16
    private var n = 0
    private lateinit var data: FloatArray
    private lateinit var wide: BooleanArray       // 起点离目标很远 = 参与旋转的粒子
    private var mesh: MeshResource? = null
    private var mat: UnlitMaterial? = null
    private var pointsEntity: Entity? = null
    private var splat: Entity? = null
    private var meshes: Entity? = null
    @Volatile private var ready = false
    private var time = 0f; private var clock = 0f; private var waited = 0f
    private var running = false
    val isRunning: Boolean get() = running
    /** 聚合进度 0..1，用来点亮天光 */
    var onProgress: ((Float) -> Unit)? = null

    private val pool = Executors.newFixedThreadPool(4)
    private val busy = AtomicBoolean(false)
    private val fresh = AtomicBoolean(false)
    private lateinit var buf: ByteBuffer

    private var prepared = false
    private lateinit var idx: ByteBuffer
    /** 在后台提前读好粒子数据（第一章投影升起时调用），切换场景时就不用再等，中间不会黑屏 */
    fun preload(ctx: Context) { if (!prepared) pool.execute { runCatching { prepare(ctx) }.onFailure { Log.e(TAG, "preload failed", it) } } }
    @Synchronized private fun prepare(ctx: Context) {
        if (prepared) return
        val t0 = android.os.SystemClock.elapsedRealtime()
        val bytes = ctx.assets.open("intro/entry_particles.bin").use { it.readBytes() }
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        data = FloatArray(fb.remaining()).also { fb.get(it) }
        n = data.size / 10
        wide = BooleanArray(n) { i -> val o = i * 10; val ax = data[o + 3] - data[o]; val ay = data[o + 4] - data[o + 1]; val az = data[o + 5] - data[o + 2]
            val tx = data[o] - EX; val tz = data[o + 2] - EZ; ax * ax + ay * ay + az * az > 0.25f * (tx * tx + tz * tz) + 0.3f }
        buf = ByteBuffer.allocateDirect(n * STRIDE).order(ByteOrder.nativeOrder())
        idx = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()); for (i in 0 until n) idx.putInt(i)
        val r = kotlin.random.Random(5); mr = FloatArray(NM * 4) { r.nextFloat() }
        prepared = true
        Log.i(TAG, "prepared $n points in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }
    /** 已经播放的时间（秒）：地铁投影的粒子据此决定何时淡出 */
    val elapsed: Float get() = if (running) clock else 0f

    fun start(ctx: Context, parent: Entity) {
        prepare(ctx); fresh.set(false)
        writeRange(0, n, 0f, 0f, 0f)
        val desc = RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .vertexCount(n).indexCount(n).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(true)
            .boundingBox(BoundingBox(Vector3(-40f, -10f, -45f), Vector3(50f, 30f, 20f)))
            .addSubMesh(0, n, 0, "points", PrimitiveType.POINTS)
            .build()
        val raw = RawMesh.create(desc)
        raw.populateVertexBuffer(0) { dst -> dst.put(view()); true }
        raw.populateIndicesBuffer { dst -> dst.put(idx.duplicate().also { it.rewind() }); true }
        val m = MeshResource.createWithRawMesh(raw, "intro_points")
        val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setApplyToneMapping(false); setOpacity(1f) }
        val e = Entity()
        e.components[ModelComponent::class.java] = ModelComponent(m, material)
        parent.addChild(e)
        mesh = m; mat = material; pointsEntity = e
        runCatching { startMotes(parent) }.onFailure { Log.e(TAG, "motes failed", it) }
        time = 0f; clock = 0f; waited = 0f; ready = false; splat = null; meshes = null; running = true
        System.register(IntroSystem::class.java)
        Log.i(TAG, "intro started: $n points")
    }

    /** 真实花园和模型都已加载（透明度 0）：粒子成形后开始淡入 */
    fun reveal(splatEntity: Entity?, meshRoot: Entity?) { splat = splatEntity; meshes = meshRoot; ready = true }

    // 仅供源项目留档代码（LegacyGardenStage / ChunkStreamer）编译，App 不使用
    var DEBUG_HOLD = false
    var probe: (() -> String)? = null
    fun start(ctx: Context, parent: Entity, splatEntity: Entity) {
        splatEntity.components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
        start(ctx, parent); reveal(splatEntity, null)
    }

    private fun view() = buf.duplicate().also { it.rewind() }
    private fun smootherstep(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * t * (t * (t * 6 - 15) + 10) }

    // 花园坐标里观者的眼睛和朝向
    private const val EX = 4.7465f; private const val EY = 0.65f; private const val EZ = -0.9003f
    private const val FX = -0.0993f; private const val FZ = -0.995f
    private const val HOLD = 1.1f            // 爆开后漂浮多久才开始聚合

    private fun writeRange(from: Int, to: Int, t: Float, sway: Float, rise: Float) {
        val u = (t - HOLD) / (ASSEMBLE - HOLD)
        val b = buf.duplicate().order(ByteOrder.nativeOrder())
        for (i in from until to) {
            val o = i * 10; val p = i * STRIDE
            val ph = i * 0.618f; val fr = ph % 1f
            val x = ((u - data[o + 9]) / WINDOW).coerceIn(0f, 1f)
            // 先向外轻轻一张（蓄力），再收拢
            val k = smootherstep(x) - 0.10f * sin(3.14159f * (x * 2.6f).coerceAtMost(1f))
            // 没有集中的起点：粒子就在四周的空间里陆续亮起，接住地铁投影飘散出来的光点
            val lit = smootherstep((t - fr * 1.3f) / 0.9f)
            val e = 1f - smootherstep(1f - (t / 3f).coerceAtMost(1f))
            val g = 0.72f + 0.28f * e
            val dx = (data[o + 3] - EX) * g; val dz = (data[o + 5] - EZ) * g; val dist = kotlin.math.sqrt(dx * dx + dz * dz)
            // 鸟门粒子只轻轻转动，始终看得出造型；其余粒子分成几层绕着观者旋转，边转边收进最后的位置
            val fr2 = (i * 0.7548776662 % 1.0).toFloat(); val open = (1f - k).coerceIn(0f, 1f)
            val an = if (wide[i]) (0.9f + 0.35f * t) * (0.97f + 0.06f * fr2) * (2.2f / (1.2f + dist * 0.3f)) * open else (0.04f * t + 0.16f) * open
            val ca = cos(an); val sa = sin(an); val sx = EX + ca * dx + sa * dz; val sz = EZ - sa * dx + ca * dz
            val sy = EY + (data[o + 4] - EY) * g + (if (wide[i]) 0.03f * sin(an * 2.2f + fr * 6.283f) * open else 0f)
            val free = (1f - k).coerceIn(0f, 1f); val amp = 0.006f + 0.06f * free + rise * 0.12f
            b.putFloat(p, sx + (data[o] - sx) * k + amp * sin(sway * 1.1f + ph))
            b.putFloat(p + 4, sy + (data[o + 1] - sy) * k + amp * sin(sway * 0.8f + ph * 1.7f) + rise * rise * (0.25f + 0.5f * fr))
            b.putFloat(p + 8, sz + (data[o + 2] - sz) * k + amp * sin(sway * 0.9f + ph * 2.3f))
            // 近亮远暗，散开时也看得出前后
            val lum = (1f - free * (if (wide[i]) dist * 0.03f else 0.55f + dist * 0.03f).coerceIn(0f, 0.8f)) * lit
            for (c in 0..2) b.put(p + 12 + c, ((1f + (data[o + 6 + c] - 1f) * k.coerceIn(0f, 1f)) * lum * 255f).toInt().coerceIn(0, 255).toByte())
            b.put(p + 15, (255f * lit).toInt().toByte())
        }
    }

    // 近处的大光尘：有真实的近大远小，从投影处涌出、掠过身边，再随花园成形散去
    private val RING_R = floatArrayOf(1.5f, 2.2f, 3.1f, 4.3f, 5.8f); private val RING_T = floatArrayOf(0.30f, -0.24f, 0.42f, -0.36f, 0.22f)     // 同 build_garden_extras.py
    private const val NM = 5200
    private var motes: com.example.secretgarden.scenes.subway.QuadParticles? = null
    private lateinit var mr: FloatArray
    private fun softDot(): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
        for (y in 0 until 32) for (x in 0 until 32) { val d = kotlin.math.hypot(x - 15.5f, y - 15.5f) / 16f; val a = (1f - d).coerceIn(0f, 1f); b.setPixel(x, y, android.graphics.Color.argb((a * a * 255).toInt(), 255, 255, 255)) } }
    private fun startMotes(parent: Entity) {
        motes = com.example.secretgarden.scenes.subway.QuadParticles(NM, softDot(), BlendingMode.ADD, Vector3(-20f, -10f, -20f), Vector3(30f, 20f, 20f), "intro_motes").also { parent.addChild(it.entity) }
    }
    private val mBusy = AtomicBoolean(false); private val mFresh = AtomicBoolean(false)
    /** 光带在后台线程算，主线程只提交 */
    private fun tickMotes(t: Float) {
        val m = motes ?: return
        if (mFresh.get()) { m.commit(); mFresh.set(false) }
        if (mBusy.compareAndSet(false, true)) pool.execute { try { moteFrame(m, t) } catch (e: Throwable) { Log.e(TAG, "motes", e) } finally { mBusy.set(false) } }
    }
    private fun moteFrame(m: com.example.secretgarden.scenes.subway.QuadParticles, t: Float) {
        if (mFresh.get()) return
        val fade = (1f - (t - (SPLAT_FADE_START - 0.6f)) / 1.6f).coerceIn(0f, 1f)
        for (i in 0 until NM) {
            val a = mr[i * 4]; val b = mr[i * 4 + 1]; val c = mr[i * 4 + 2]; val d = mr[i * 4 + 3]
            // 亮的大颗粒沿着和小粒子相同的五圈倾斜光环流动，成形时向内收拢
            val arm = i % 5; val shrink = 1f - 0.35f * smootherstep((t - 3f) / 4f)
            val rad = RING_R[arm] * (1f + (c - 0.5f) * 0.10f) * shrink; val az0 = a * 6.2832f
            val an = (0.9f + 0.35f * t) * (2.2f / (1.2f + RING_R[arm] * 0.3f)); val az = az0 - an
            m.x[i] = EX + rad * cos(az); m.z[i] = EZ + rad * sin(az)
            m.y[i] = EY + rad * (RING_T[arm] * sin(az0 + arm * 1.7f) + 0.05f + 0.035f * sin(4f * az0 + arm) + (b - 0.5f) * (b - 0.5f) * (if (b > 0.5f) 0.34f else -0.34f)) + 0.03f * sin(t * 0.9f + a * 30f)
            val ends = 1f
            m.size[i] = (0.007f + 0.022f * d * d * d * d) * (0.6f + 0.32f * RING_R[arm])
            m.r[i] = 1f; m.g[i] = 0.96f; m.b[i] = 0.82f
            m.a[i] = (0.25f + 0.45f * b) * (0.7f + 0.3f * sin(t * 2f + d * 40f)) * fade * ends * smootherstep((t - d * 1.2f) / 0.9f)
        }
        m.prepare(); mFresh.set(true)
    }

    private fun compute(t: Float, sway: Float, rise: Float) {
        if (fresh.get() || !busy.compareAndSet(false, true)) return
        val parts = 4; val left = java.util.concurrent.atomic.AtomicInteger(parts)
        for (j in 0 until parts) pool.execute {
            try { writeRange(n * j / parts, n * (j + 1) / parts, t, sway, rise) }
            finally { if (left.decrementAndGet() == 0) { fresh.set(true); busy.set(false) } }
        }
    }

    private fun setOpacity(e: Entity?, a: Float) { e?.components?.get(OpacityControllerComponent::class.java)?.opacity = a }

    internal fun tick(dt0: Float) {
        if (!running) return
        val dt = dt0.coerceAtMost(0.05f)
        clock += dt
        if (time < SPLAT_FADE_START || ready || waited > MAX_WAIT) time += dt else waited += dt
        val m = mesh ?: return
        val f0 = SPLAT_FADE_START; val m0 = f0 + MESH_DELAY
        val p0 = maxOf(f0 + SPLAT_FADE, m0 + MESH_FADE)
        val out = ((time - p0) / POINTS_FADE).coerceIn(0f, 1f)
        if (fresh.get()) { m.updateRawMeshVertexBuffer(0) { dst -> dst.put(view()); true }; fresh.set(false) }
        compute(time, clock, out); tickMotes(time)
        onProgress?.invoke(0.22f * (time / f0).coerceIn(0f, 1f) + 0.78f * ((time - f0) / (SPLAT_FADE + 0.8f)).coerceIn(0f, 1f))   // 粒子在暗处成形，花园出现时天才亮
        setOpacity(splat, ((time - f0) / SPLAT_FADE).coerceIn(0f, 1f))
        setOpacity(meshes, ((time - m0) / MESH_FADE).coerceIn(0f, 1f))
        mat?.setOpacity(1f - out)
        if (out >= 1f) {
            pointsEntity?.let { it.components[ModelComponent::class.java]?.isVisible = false; it.removeFromParent() }
            motes?.entity?.removeFromParent(); motes = null
            running = false; onProgress = null
            Log.i(TAG, "intro done at t=%.1f, waited %.1f s for the garden, real %.1f s".format(time, waited, clock))
        }
    }
}

class IntroSystem : System() {
    override fun update(context: SceneUpdateContext) = ParticleIntro.tick(context.deltaTime)
}
