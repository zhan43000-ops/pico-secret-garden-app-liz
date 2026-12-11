package com.example.secretgarden.scenes.subway

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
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
import kotlin.math.cos
import kotlin.math.sin

/**
 * 网页版 THREE.Points + ShaderMaterial 的原生替代：每颗粒子是一张贴着圆点 / 花瓣贴图的小方片，
 * 位置、大小、旋转、颜色（含 alpha）由 CPU 每帧写进动态顶点缓冲（同 ParticleIntro 的做法）。
 * 方片在局部 XY 平面内（朝 +Z，即朝向观者），因为投影整体正对着坐着的乘客。
 */
internal class QuadParticles(
    val n: Int,
    texture: Bitmap,
    blending: BlendingMode,
    bboxMin: Vector3,
    bboxMax: Vector3,
    name: String,
) {
    private companion object { const val STRIDE = 24 }   // float3 位置 + ubyte4 颜色 + float2 uv

    /** 每颗粒子的写入参数（tick 前由调用方填满） */
    val x = FloatArray(n); val y = FloatArray(n); val z = FloatArray(n)
    val size = FloatArray(n); val rot = FloatArray(n); val squash = FloatArray(n) { 1f }
    val r = FloatArray(n) { 1f }; val g = FloatArray(n) { 1f }; val b = FloatArray(n) { 1f }; val a = FloatArray(n)
    val u0 = FloatArray(n); val v0 = FloatArray(n); val u1 = FloatArray(n) { 1f }; val v1 = FloatArray(n) { 1f }

    val material: UnlitMaterial = Geo.textured(texture, blending)
    val entity = Entity()
    private val buf: ByteBuffer = ByteBuffer.allocateDirect(n * 4 * STRIDE).order(ByteOrder.nativeOrder())
    private val mesh: MeshResource

    init {
        val desc = RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 16, 0))
            .vertexCount(n * 4).indexCount(n * 6).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(true)
            .boundingBox(BoundingBox(bboxMin, bboxMax))
            .addSubMesh(0, n * 6, 0, name, PrimitiveType.TRIANGLES)
            .build()
        val raw = RawMesh.create(desc)
        write()
        raw.populateVertexBuffer(0) { dst -> buf.rewind(); dst.put(buf); true }
        raw.populateIndicesBuffer { dst ->
            val ib = dst.order(ByteOrder.nativeOrder())
            for (i in 0 until n) { val k = i * 4; ib.putInt(k); ib.putInt(k + 1); ib.putInt(k + 2); ib.putInt(k); ib.putInt(k + 2); ib.putInt(k + 3) }
            true
        }
        mesh = MeshResource.createWithRawMesh(raw, name)
        entity.components[ModelComponent::class.java] = ModelComponent(mesh, material)
    }

    private fun write() {
        buf.rewind()
        for (i in 0 until n) {
            val h = size[i] * 0.5f
            val c = cos(rot[i]) * h; val s = sin(rot[i]) * h
            val sq = squash[i]
            val cr = (r[i].coerceIn(0f, 1f) * 255f).toInt().toByte(); val cg = (g[i].coerceIn(0f, 1f) * 255f).toInt().toByte()
            val cb = (b[i].coerceIn(0f, 1f) * 255f).toInt().toByte(); val ca = (a[i].coerceIn(0f, 1f) * 255f).toInt().toByte()
            // 四角：(-1,-1) (1,-1) (1,1) (-1,1)，先在 x 方向压扁（翻面效果）再旋转
            for (k in 0 until 4) {
                val lx = (if (k == 1 || k == 2) 1f else -1f) * sq
                val ly = if (k >= 2) 1f else -1f
                buf.putFloat(x[i] + lx * c - ly * s); buf.putFloat(y[i] + lx * s + ly * c); buf.putFloat(z[i])
                buf.put(cr); buf.put(cg); buf.put(cb); buf.put(ca)
                buf.putFloat(if (k == 1 || k == 2) u1[i] else u0[i]); buf.putFloat(if (k >= 2) v1[i] else v0[i])
            }
        }
    }

    /** 把当前参数推到 GPU */
    /** 后台线程：把粒子数组写进顶点缓冲（不碰引擎） */
    fun prepare() = write()

    /** 主线程：把已写好的缓冲交给引擎 */
    fun commit() {
        mesh.updateRawMeshVertexBuffer(0) { dst -> buf.rewind(); dst.put(buf); true }
    }

    fun upload() {
        write()
        mesh.updateRawMeshVertexBuffer(0) { dst -> buf.rewind(); dst.put(buf); true }
    }

    fun setVisible(v: Boolean) { entity.components[ModelComponent::class.java]?.isVisible = v }
}
