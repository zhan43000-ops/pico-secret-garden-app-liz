package com.example.secretgarden.scenes.intro

import android.content.Context
import android.util.Log
import com.example.secretgarden.scenes.garden.*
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

private const val TAG = "ParticleIntro"

/**
 * Entry intro: white scattered points gather into the bird-gate scene, take on colour,
 * then the real splat fades in on top (same positions) and the points fade out.
 * Data: assets/entry_particles.bin, float32 x10 per point, Y-up: target xyz, start xyz, rgb, delay.
 */
object ParticleIntro {
    var ASSEMBLE = 3.0f      // seconds for the gather
    var WINDOW = 0.4f        // per-point flight time, as a fraction of ASSEMBLE
    var SPLAT_FADE_START = 2.9f
    var SPLAT_FADE = 0.8f    // splat 0 -> 1
    var POINTS_FADE = 0.5f   // points 1 -> 0 after the splat is fully in
    /** Debug: freeze with finished points + splat at 50% to check alignment. */
    var DEBUG_HOLD = false
    var probe: (() -> String)? = null

    private const val STRIDE = 16  // float3 position + ubyte4 colour
    private var n = 0
    private lateinit var data: FloatArray
    private var mesh: MeshResource? = null
    private var mat: UnlitMaterial? = null
    private var pointsEntity: Entity? = null
    private var splat: Entity? = null
    private var time = 0f
    private var running = false
    val isRunning: Boolean get() = running
    private lateinit var buf: ByteBuffer

    /** Builds the point entity (child of [parent]) and hides [splatEntity] until the fade. */
    fun start(ctx: Context, parent: Entity, splatEntity: Entity) {
        val bytes = ctx.assets.open("intro/entry_particles.bin").use { it.readBytes() }
        val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        data = FloatArray(fb.remaining()).also { fb.get(it) }
        n = data.size / 10
        buf = ByteBuffer.allocateDirect(n * STRIDE).order(ByteOrder.nativeOrder())

        var mn = floatArrayOf(1e9f, 1e9f, 1e9f); var mx = floatArrayOf(-1e9f, -1e9f, -1e9f)
        for (i in 0 until n) for (k in 0 until 3) for (o in intArrayOf(0, 3)) {
            val v = data[i * 10 + o + k]; if (v < mn[k]) mn[k] = v; if (v > mx[k]) mx[k] = v
        }
        val desc = RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .vertexCount(n).indexCount(n).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(true)
            .boundingBox(BoundingBox(Vector3(mn[0], mn[1], mn[2]), Vector3(mx[0], mx[1], mx[2])))
            .addSubMesh(0, n, 0, "points", PrimitiveType.POINTS)
            .build()
        val raw = RawMesh.create(desc)
        writeFrame(0f)
        raw.populateVertexBuffer(0) { dst -> buf.rewind(); dst.put(buf); true }
        raw.populateIndicesBuffer { dst ->
            val ib = dst.order(ByteOrder.nativeOrder()); for (i in 0 until n) ib.putInt(i); true
        }
        val m = MeshResource.createWithRawMesh(raw, "intro_points")
        val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            setApplyToneMapping(false); setOpacity(1f)
        }
        val e = Entity()
        e.components[ModelComponent::class.java] = ModelComponent(m, material)
        parent.addChild(e)

        splatEntity.components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
        mesh = m; mat = material; pointsEntity = e; splat = splatEntity
        time = 0f; running = true
        System.register(IntroSystem::class.java)
        Log.i(TAG, "intro started: $n points, vertexDynamic=${m.isDynamic()}")
    }

    private fun smootherstep(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * t * (t * (t * 6 - 15) + 10) }

    private fun writeFrame(t: Float) {
        val u = t / ASSEMBLE
        buf.rewind()
        for (i in 0 until n) {
            val b = i * 10
            val k = smootherstep((u - data[b + 9]) / WINDOW)
            buf.putFloat(data[b + 3] + (data[b] - data[b + 3]) * k)
            buf.putFloat(data[b + 4] + (data[b + 1] - data[b + 4]) * k)
            buf.putFloat(data[b + 5] + (data[b + 2] - data[b + 5]) * k)
            for (c in 6..8) buf.put(((1f + (data[b + c] - 1f) * k) * 255f).toInt().coerceIn(0, 255).toByte())
            buf.put(255.toByte())
        }
    }

    internal fun tick(dt: Float) {
        if (!running) return
        time += dt.coerceAtMost(0.05f)
        if (DEBUG_HOLD && time > ASSEMBLE + 0.2f) { splat?.components?.get(OpacityControllerComponent::class.java)?.opacity = 0.5f; return }
        val m = mesh ?: return
        if (time <= ASSEMBLE + 0.1f) {
            writeFrame(time)
            m.updateRawMeshVertexBuffer(0) { dst -> buf.rewind(); dst.put(buf); true }
        }
        val s = ((time - SPLAT_FADE_START) / SPLAT_FADE).coerceIn(0f, 1f)
        splat?.components?.get(OpacityControllerComponent::class.java)?.opacity = s
        val p = 1f - ((time - SPLAT_FADE_START - SPLAT_FADE) / POINTS_FADE).coerceIn(0f, 1f)
        mat?.setOpacity(p)
        if (p <= 0f) {
            pointsEntity?.let { it.components[ModelComponent::class.java]?.isVisible = false }
            running = false
            Log.i(TAG, "intro done at t=$time probe=${probe?.invoke()}")
        }
    }
}

class IntroSystem : System() {
    override fun update(context: SceneUpdateContext) = ParticleIntro.tick(context.deltaTime)
}
