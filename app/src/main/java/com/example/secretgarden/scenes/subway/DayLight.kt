package com.example.secretgarden.scenes.subway

import android.content.Context
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 白天车厢里的阳光光斑：贴在座椅和车窗两侧墙面上的一层加色网格，贴图左右循环，
 * 每帧移动 UV，让树影和阳光随列车前进向后扫过。[at] 把全景像素换成弧面位置。
 */
internal class DayLight(ctx: Context, at: (Float, Float) -> Vector3) {
    private companion object { const val STRIDE = 24; const val TILE = 2048f; const val TOP = 740f; const val TH = 816f }
    private val px = ArrayList<FloatArray>()             // 全景 x, y, 边缘淡出
    private val pos = ArrayList<Vector3>()
    private val buf: ByteBuffer
    private val mesh: MeshResource
    val entity = Entity().also { it.setName("day_light") }

    init {
        val idx = ArrayList<Int>()
        fun patch(x0: Float, x1: Float, y0: Float, y1: Float, nx: Int, ny: Int, fade: Float) {
            val b = px.size
            for (j in 0..ny) for (i in 0..nx) {
                val x = x0 + (x1 - x0) * i / nx; val y = y0 + (y1 - y0) * j / ny
                px += floatArrayOf(x, y, if (fade <= 0f) 1f else Geo.smooth(minOf(x - x0, x1 - x) / fade)); pos += at(x, y)
            }
            for (j in 0 until ny) for (i in 0 until nx) { val a = b + j * (nx + 1) + i; val c = a + nx + 1; idx.addAll(listOf(a, c, a + 1, a + 1, c, c + 1)) }
        }
        patch(905f, 3300f, 1152f, 1552f, 48, 10, 40f)       // 座椅
        patch(880f, 1382f, 740f, 1152f, 12, 10, 60f)        // 左墙
        patch(2806f, 3300f, 740f, 1152f, 12, 10, 40f)       // 右墙
        buf = ByteBuffer.allocateDirect(px.size * STRIDE).order(ByteOrder.nativeOrder())
        write(0f, 1f)
        val raw = RawMesh.create(RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 16, 0))
            .vertexCount(px.size).indexCount(idx.size).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(true)
            .boundingBox(BoundingBox(Vector3(-4f, -1f, -4f), Vector3(4f, 4f, 4f)))
            .addSubMesh(0, idx.size, 0, "day_light", PrimitiveType.TRIANGLES).build())
        raw.populateVertexBuffer(0) { d -> buf.rewind(); d.put(buf); true }
        raw.populateIndicesBuffer { d -> val ib = d.order(ByteOrder.nativeOrder()); for (i in idx) ib.putInt(i); true }
        mesh = MeshResource.createWithRawMesh(raw, "day_light")
        val bmp = Geo.bitmapStraight(ctx, "subway/day_light.png")
        val mat = Geo.textured(bmp, BlendingMode.ADD)
        mat.setBaseColorTextureParameter(MaterialTextureParameter(TextureResource.create(bmp), MaterialTextureSampler().also {
            it.sWrapMode = SamplerWrapMode.REPEAT; it.tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE }, 0))
        entity.components[ModelComponent::class.java] = ModelComponent(mesh, mat)
    }

    private fun write(scroll: Float, k: Float) {
        for (i in px.indices) {
            val p = px[i]; val v = pos[i]; val o = i * STRIDE
            buf.putFloat(o, v.x); buf.putFloat(o + 4, v.y); buf.putFloat(o + 8, v.z)
            buf.putInt(o + 12, -1); buf.put(o + 15, (p[2] * k * 255f).toInt().coerceIn(0, 255).toByte())
            buf.putFloat(o + 16, p[0] / TILE + scroll); buf.putFloat(o + 20, 1f - (p[1] - TOP) / TH)
        }
    }

    /** scrollPx：光斑向左后退的累计距离（全景像素）；k：亮度 */
    fun tick(scrollPx: Float, k: Float) {
        write((scrollPx % TILE) / TILE, k)
        mesh.updateRawMeshVertexBuffer(0) { d -> buf.rewind(); d.put(buf); true }
    }
}
