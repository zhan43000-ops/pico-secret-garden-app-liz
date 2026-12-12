package com.example.secretgarden.scenes.garden

import android.content.Context
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 读取 tools/build_garden_extras.py 生成的顶点色网格（由高斯垃圾转换而来；多个高斯实体叠在一起会画出黑影） */
object PaintedMesh {
    private const val STRIDE = 16
    fun load(ctx: Context, asset: String): Entity {
        val b = ByteBuffer.wrap(ctx.assets.open(asset).use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
        val nv = b.int; val ni = b.int; val head = b.position()
        val desc = RawMeshDescriptorBuilder()
            .streamLayout(RawMeshStreamLayout(0, 0, STRIDE))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
            .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
            .vertexCount(nv).indexCount(ni).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(false)
            .boundingBox(BoundingBox(Vector3(-1f, -1f, -1f), Vector3(1f, 1f, 1f)))
            .addSubMesh(0, ni, 0, "painted", PrimitiveType.TRIANGLES).build()
        val raw = RawMesh.create(desc)
        raw.populateVertexBuffer(0) { dst -> val d = b.duplicate(); d.position(head); d.limit(head + nv * STRIDE); dst.put(d); true }
        raw.populateIndicesBuffer { dst -> val d = b.duplicate(); d.position(head + nv * STRIDE); dst.put(d); true }
        val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply { setCullingMode(MaterialCullingMode.NONE); setApplyToneMapping(false) }
        return Entity().also { it.components[ModelComponent::class.java] = ModelComponent(MeshResource.createWithRawMesh(raw, asset), mat) }
    }
}
