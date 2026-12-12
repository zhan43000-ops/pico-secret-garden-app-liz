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
 *   0 从地铁投影画面的位置爆开，铺满前后几米的空间并缓缓环绕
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

    fun start(ctx: Context, parent: Entity) {
        val bytes = ctx.assets.open("intro/entry_particles.bin").use { it.readBytes() }
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        data = FloatArray(fb.remaining()).also { fb.get(it) }
        n = data.size / 10
        buf = ByteBuffer.allocateDirect(n * STRIDE).order(ByteOrder.nativeOrder())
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
        raw.populateIndicesBuffer { dst -> val ib = dst.order(ByteOrder.nativeOrder()); for (i in 0 until n) ib.putInt(i); true }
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

    // 花园坐标里观者的眼睛，以及地铁投影画面所在的位置（眼前 1.2 m）：粒子从那里爆开，和投影离场接成一个动作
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
            val bu = (t - fr * 0.45f).coerceAtLeast(0f) / 1.9f; val e = if (bu >= 1f) 1f else 1f - (1f - bu) * (1f - bu) * (1f - bu) * (1f - bu)
            // 起点：投影画面那一片（1 m x 0.5 m）；展开到前后纵深的大空间；绕着观者缓缓旋转，近处转得快
            // 低差异序列铺满一个椭圆，没有条纹
            val qr = kotlin.math.sqrt(((i * 0.7548776662) % 1.0).toFloat()) * 0.55f; val qa = ((i * 0.5698402910) % 1.0).toFloat() * 6.28318f
            val gx = qr * cos(qa); val gy = qr * sin(qa) * 0.5f
            val ox = EX + FX * 1.2f - FZ * gx; val oy = EY - 0.05f + gy; val oz = EZ + FZ * 1.2f + FX * gx
            var sx = ox + (data[o + 3] - ox) * e; val sy = oy + (data[o + 4] - oy) * e; var sz = oz + (data[o + 5] - oz) * e
            val dx = sx - EX; val dz = sz - EZ; val dist = kotlin.math.sqrt(dx * dx + dz * dz)
            val an = (0.05f * t + 0.10f * e) * (1.6f / (0.8f + dist * 0.35f)) * (1f - k.coerceIn(0f, 1f)) * 0.6f
            val ca = cos(an); val sa = sin(an); sx = EX + ca * dx + sa * dz; sz = EZ - sa * dx + ca * dz
            val free = (1f - k).coerceIn(0f, 1f); val amp = 0.006f + 0.06f * free + rise * 0.12f
            b.putFloat(p, sx + (data[o] - sx) * k + amp * sin(sway * 1.1f + ph))
            b.putFloat(p + 4, sy + (data[o + 1] - sy) * k + amp * sin(sway * 0.8f + ph * 1.7f) + rise * rise * (0.25f + 0.5f * fr))
            b.putFloat(p + 8, sz + (data[o + 2] - sz) * k + amp * sin(sway * 0.9f + ph * 2.3f))
            // 近亮远暗，散开时也看得出前后
            val lum = 1f - free * (0.42f + dist * 0.05f).coerceIn(0f, 0.8f)
            for (c in 0..2) b.put(p + 12 + c, ((1f + (data[o + 6 + c] - 1f) * k.coerceIn(0f, 1f)) * lum * 255f).toInt().coerceIn(0, 255).toByte())
            b.put(p + 15, 255.toByte())
        }
    }

    // 近处的大光尘：有真实的近大远小，从投影处涌出、掠过身边，再随花园成形散去
    private const val NM = 420
    private var motes: com.example.secretgarden.scenes.subway.QuadParticles? = null
    private lateinit var mr: FloatArray
    private fun softDot(): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
        for (y in 0 until 32) for (x in 0 until 32) { val d = kotlin.math.hypot(x - 15.5f, y - 15.5f) / 16f; val a = (1f - d).coerceIn(0f, 1f); b.setPixel(x, y, android.graphics.Color.argb((a * a * 255).toInt(), 255, 255, 255)) } }
    private fun startMotes(parent: Entity) {
        val r = kotlin.random.Random(5); mr = FloatArray(NM * 4) { r.nextFloat() }
        motes = com.example.secretgarden.scenes.subway.QuadParticles(NM, softDot(), BlendingMode.ADD, Vector3(-20f, -10f, -20f), Vector3(30f, 20f, 20f), "intro_motes").also { parent.addChild(it.entity) }
    }
    private fun tickMotes(t: Float) {
        val m = motes ?: return
        val fade = (1f - (t - (SPLAT_FADE_START - 0.6f)) / 1.6f).coerceIn(0f, 1f)
        for (i in 0 until NM) {
            val a = mr[i * 4]; val b = mr[i * 4 + 1]; val c = mr[i * 4 + 2]; val d = mr[i * 4 + 3]
            val bu = ((t - d * 0.5f) / 2.2f).coerceIn(0f, 1f); val e = 1f - (1f - bu) * (1f - bu) * (1f - bu)
            val ang = (a - 0.5f) * 5.2f + (0.10f + 0.12f * c) * t; val rad = 0.55f + 4.2f * c * c
            val tx = EX + rad * (sin(ang) * -FZ + cos(ang) * FX); val tz = EZ + rad * (sin(ang) * FX + cos(ang) * FZ)
            val ty = EY + (b - 0.45f) * (0.7f + rad * 0.5f) + 0.05f * sin(t * 0.9f + a * 30f)
            val ox = EX + FX * 1.2f + (a - 0.5f) * 0.9f; val oy = EY - 0.05f + (b - 0.5f) * 0.45f; val oz = EZ + FZ * 1.2f
            m.x[i] = ox + (tx - ox) * e; m.y[i] = oy + (ty - oy) * e; m.z[i] = oz + (tz - oz) * e
            m.size[i] = 0.010f + 0.026f * d * d
            m.r[i] = 1f; m.g[i] = 0.96f; m.b[i] = 0.82f
            m.a[i] = (0.25f + 0.45f * b) * (0.7f + 0.3f * sin(t * 2f + d * 40f)) * fade * (t / 0.4f).coerceIn(0f, 1f)
        }
        m.upload()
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
