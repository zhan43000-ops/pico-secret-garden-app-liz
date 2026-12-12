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
import kotlin.math.sin

private const val TAG = "ParticleIntro"

/**
 * 粒子开场（节点严格按顺序）：
 *   1 白色散点由近到远聚合，鸟门、小径、灯笼、花丛、小船都先由粒子成形；天光微亮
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

    private val pool = Executors.newFixedThreadPool(3)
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

    private fun writeRange(from: Int, to: Int, t: Float, sway: Float, rise: Float) {
        val u = t / ASSEMBLE
        val b = buf.duplicate().order(ByteOrder.nativeOrder())
        for (i in from until to) {
            val o = i * 10; val p = i * STRIDE
            val k = smootherstep((u - data[o + 9]) / WINDOW)
            val ph = i * 0.618f; val amp = 0.006f + 0.05f * (1f - k) + rise * 0.12f
            b.putFloat(p, data[o + 3] + (data[o] - data[o + 3]) * k + amp * sin(sway * 1.1f + ph))
            b.putFloat(p + 4, data[o + 4] + (data[o + 1] - data[o + 4]) * k + amp * sin(sway * 0.8f + ph * 1.7f) + rise * rise * (0.25f + 0.5f * (ph % 1f)))
            b.putFloat(p + 8, data[o + 5] + (data[o + 2] - data[o + 5]) * k + amp * sin(sway * 0.9f + ph * 2.3f))
            for (c in 0..2) b.put(p + 12 + c, ((1f + (data[o + 6 + c] - 1f) * k) * 255f).toInt().coerceIn(0, 255).toByte())
            b.put(p + 15, 255.toByte())
        }
    }

    private fun compute(t: Float, sway: Float, rise: Float) {
        if (fresh.get() || !busy.compareAndSet(false, true)) return
        val parts = 3; val left = java.util.concurrent.atomic.AtomicInteger(parts)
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
        compute(time, clock, out)
        onProgress?.invoke(0.22f * (time / f0).coerceIn(0f, 1f) + 0.78f * ((time - f0) / (SPLAT_FADE + 0.8f)).coerceIn(0f, 1f))   // 粒子在暗处成形，花园出现时天才亮
        setOpacity(splat, ((time - f0) / SPLAT_FADE).coerceIn(0f, 1f))
        setOpacity(meshes, ((time - m0) / MESH_FADE).coerceIn(0f, 1f))
        mat?.setOpacity(1f - out)
        if (out >= 1f) {
            pointsEntity?.let { it.components[ModelComponent::class.java]?.isVisible = false; it.removeFromParent() }
            running = false; onProgress = null
            Log.i(TAG, "intro done at t=%.1f, waited %.1f s for the garden, real %.1f s".format(time, waited, clock))
        }
    }
}

class IntroSystem : System() {
    override fun update(context: SceneUpdateContext) = ParticleIntro.tick(context.deltaTime)
}
