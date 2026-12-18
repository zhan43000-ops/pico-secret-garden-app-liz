package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Log
import com.example.secretgarden.scenes.subway.Geo
import com.example.secretgarden.scenes.subway.QuadParticles
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * 章节牌下方的手势演示：一次只放一个，三维半透明手模循环演示动作；用户做出这个动作（由场景识别后调 [saw]）
 * 就亮一下、淡出，换下一个；全部做过后消失。迟迟没做的，[MAX_STEP] 秒后也换下一个，不会一直挡着。
 *
 * 第一章 [CH1]：0 双手交替滑动 → 向前走；1 双手掌心外推 → 向后退。
 * 第二章 [CH2]：2 左手捏取，向前抛 → 送出一朵花；3 右手大胆挥动花束 → 让花朵散开。
 * [head]、[yaw]：和章节牌一样，摆在开始时视线前方，章节牌正下方。
 */
class GestureGuide(head: Vector3, yaw: Float, private val steps: List<Int>) {
    companion object {
        val CH1 = listOf(0, 1); val CH2 = listOf(2, 3)
        private val TITLE = listOf("双手交替滑动", "双手掌心外推", "左手捏取，向前抛", "右手大胆挥动花束")
        private val SUB = listOf("向前走", "向后退", "送出一朵花", "让花朵散开")
        const val MAX_STEP = 60f
        private const val TAG = "GestureGuide"
        private var model: HandModel? = null
        private fun model(): HandModel? = model ?: runCatching {
            HandModel(com.example.secretgarden.platform.SpatialApplication.instance!!.assets.open("hints/hand.bin").use { it.readBytes() }) }
            .onFailure { Log.e(TAG, "hand.bin", it) }.getOrNull()?.also { model = it }
        private val LIN = IntArray(1025) { ((it / 1024f).pow(2.2f) * 255f + .5f).toInt() }
        private var dotBmp: Bitmap? = null; private var daisyBmp: Bitmap? = null; private var whiteBmp: Bitmap? = null; private var backBmp: Bitmap? = null
    }

    val entity = Entity().also { it.setName("gesture_guide") }
    private val rot = Quat(Vector3(0f, 1f, 0f), yaw)
    private val cell = Entity()
    private val md = model()
    private val main = GestureMotion(md); private val work = GestureMotion(md)
    private val pool: ExecutorService = Executors.newSingleThreadExecutor()
    private val hand: HandMesh? = md?.let { HandMesh(it) }
    private val dots = QuadParticles(200, dot(), BlendingMode.TRANSPARENT, Vector3(-.3f, -.3f, -.3f), Vector3(.3f, .3f, .3f), "gesture_dots")
    private val heads = QuadParticles(16, daisy(), BlendingMode.TRANSPARENT, Vector3(-.3f, -.3f, -.3f), Vector3(.3f, .3f, .3f), "gesture_daisy")
    private val backMat = Geo.textured(back(), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
    private val labels = (0..3).map { Geo.textured(label(TITLE[it], SUB[it]), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) } }
    private val labelE = labels.map { ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), .20f, .20f * 150f / 768f), it) }

    private var cur = 0; private var phase = 0; private var pt = 0f; private var t = 0f; private var anim = 0f
    private val done = HashSet<Int>(); private val acc = FloatArray(4)
    @Volatile private var busy = false; @Volatile private var ready = false

    init {
        // 章节牌在视线前 0.62 m、高 0.228 m、中心比眼睛高 6.5 cm；手势格（画布 Y=100 处）在牌下沿再往下 2.5 cm
        // 12-18 起章节牌整体推远 CARD_FAR 倍（字的视角大小不变），手势演示跟着推远、等比放大
        val f = CARD_FAR; val dist = .62f * f; val base = Vector3(head.x - sin(yaw) * dist, head.y - .118f * f, head.z - cos(yaw) * dist)
        Geo.pose(entity, base, rot, f); entity.addChild(cell)
        val bk = ModelEntity(Geo.rect(Vector3(0f, -.025f, -.07f), .25f, .21f), backMat); cell.addChild(bk)
        hand?.let { cell.addChild(it.entity) }
        listOf(dots, heads).forEach { p -> p.material.setDepthTest(false); cell.addChild(p.entity); p.setVisible(false) }
        labelE.forEach { e -> Geo.pose(e, Vector3(0f, -.112f, .01f)); cell.addChild(e) }
        Log.i(TAG, "steps=$steps hand=${md != null}")
    }

    /** 场景识别到用户做了第 [g] 个动作 */
    fun saw(g: Int) {
        if (g !in steps || !done.add(g)) return
        Log.i(TAG, "saw $g (showing ${steps.getOrNull(cur)})")
        if (steps.getOrNull(cur) == g && phase in 1..2) { phase = 3; pt = 0f; com.example.secretgarden.audio.SoundEngine.play("pickup", .35f) }
    }

    /** 持续的动作（例如划水走路）：累计 [need] 秒才算做到 */
    fun doing(g: Int, dt: Float, need: Float) { acc[g] += dt; if (acc[g] >= need) saw(g) }

    /** 返回 false 表示全部结束，可以移除 */
    fun tick(dt: Float): Boolean {
        t += dt; pt += dt
        when (phase) {
            0 -> if (t > 1.2f) { while (cur < steps.size && steps[cur] in done) cur++; if (cur >= steps.size) return finish(); phase = 1; pt = 0f; anim = 0f }
            1 -> if (pt > .6f) { phase = 2; pt = 0f }
            2 -> if (pt > MAX_STEP) { Log.i(TAG, "step ${steps[cur]} timed out"); phase = 3; pt = 0f }
            3 -> if (pt > .8f) { cur++; while (cur < steps.size && steps[cur] in done) cur++; if (cur >= steps.size) return finish(); phase = 1; pt = 0f; anim = 0f }
        }
        if (phase == 0) return true
        val g = steps[cur]
        val fade = when (phase) { 1 -> Geo.smooth(pt / .6f); 3 -> 1f - Geo.smooth(pt / .8f); else -> 1f }
        val pop = if (phase == 3) 1f + .06f * Geo.smooth(pt / .3f) else 1f
        Geo.pose(cell, Vector3(0f, 0f, 0f), null, pop)
        anim = (anim + dt) % (GestureMotion.period(g) * 10f)
        backMat.setOpacity(.55f * fade)
        labels.forEachIndexed { k, m -> m.setOpacity(if (k == g) fade else 0f) }
        // 光点和花在主线程算（很少）；手模在后台线程算好再提交
        main.frame(g, anim, false)
        val d = main.dots; for (k in 0 until dots.n) { if (k < d.n) { dots.x[k] = d.x[k]; dots.y[k] = d.y[k]; dots.z[k] = d.z[k]; dots.size[k] = d.d[k]
            dots.r[k] = d.r[k]; dots.g[k] = d.g[k]; dots.b[k] = d.b[k]; dots.a[k] = d.a[k] * fade } else dots.a[k] = 0f }
        val h = main.heads; for (k in 0 until heads.n) { if (k < h.n) { heads.x[k] = h.x[k]; heads.y[k] = h.y[k]; heads.z[k] = h.z[k] + .002f; heads.size[k] = h.d[k]; heads.rot[k] = h.rot[k]
            heads.r[k] = 1f; heads.g[k] = if (h.peach[k]) .80f else 1f; heads.b[k] = if (h.peach[k]) .70f else 1f; heads.a[k] = h.a[k] * fade } else heads.a[k] = 0f }
        dots.upload(); heads.upload(); dots.setVisible(true); heads.setVisible(true)
        hand?.let { hm ->
            if (ready) { hm.commit(); ready = false }
            if (!busy) { busy = true; val tt = anim; val ff = fade
                pool.execute { try { work.frame(g, tt, true); hm.write(work, ff); ready = true } catch (e: Throwable) { Log.e(TAG, "hand", e) } finally { busy = false } } }
        }
        return true
    }

    private fun finish(): Boolean { Log.i(TAG, "all done: $done"); dispose(); return false }
    fun dispose() { runCatching { pool.shutdown() } }

    /** 两只手的动态网格：位置 + 顶点色（含 alpha），白色贴图 × 顶点色 */
    private inner class HandMesh(m: HandModel) {
        private val nv = m.nv; private val buf = ByteBuffer.allocateDirect(2 * nv * 24).order(ByteOrder.nativeOrder())
        private val mesh: MeshResource
        val entity = Entity().also { it.setName("gesture_hand") }
        init {
            val idx = IntArray(m.idx.size * 2) { if (it < m.idx.size) m.idx[it] else m.idx[it - m.idx.size] + nv }
            val raw = RawMesh.create(RawMeshDescriptorBuilder()
                .streamLayout(RawMeshStreamLayout(0, 0, 24))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3, false, 0, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4, true, 12, 0))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, false, 16, 0))
                .vertexCount(2 * nv).indexCount(idx.size).indexType(MeshIndexSizeType.UNSIGNED_INT).isDynamic(true)
                .boundingBox(BoundingBox(Vector3(-.3f, -.3f, -.3f), Vector3(.3f, .3f, .3f)))
                .addSubMesh(0, idx.size, 0, "gesture_hand", PrimitiveType.TRIANGLES).build())
            for (i in 0 until 2 * nv) { buf.putFloat(i * 24 + 16, .5f); buf.putFloat(i * 24 + 20, .5f) }
            raw.populateVertexBuffer(0) { d -> buf.rewind(); d.put(buf); true }
            raw.populateIndicesBuffer { d -> val ib = d.order(ByteOrder.nativeOrder()); for (i in idx) ib.putInt(i); true }
            mesh = MeshResource.createWithRawMesh(raw, "gesture_hand")
            val mat = Geo.textured(white(), BlendingMode.TRANSPARENT).apply { setDepthTest(false) }
            entity.components[ModelComponent::class.java] = ModelComponent(mesh, mat)
        }
        /** 后台线程：把算好的手写进缓冲；没用到的第二只手全透明、缩成一点 */
        fun write(g: GestureMotion, fade: Float) {
            for (v in 0 until 2 * nv) {
                val o = v * 24
                if (v / nv < g.hands) { val k = v * 3; val c = v * 4
                    buf.putFloat(o, g.pos[k]); buf.putFloat(o + 4, g.pos[k + 1]); buf.putFloat(o + 8, g.pos[k + 2])
                    buf.put(o + 12, LIN[(g.col[c].coerceIn(0f, 1f) * 1024).toInt()].toByte()); buf.put(o + 13, LIN[(g.col[c + 1].coerceIn(0f, 1f) * 1024).toInt()].toByte())
                    buf.put(o + 14, LIN[(g.col[c + 2].coerceIn(0f, 1f) * 1024).toInt()].toByte()); buf.put(o + 15, (g.col[c + 3] * fade * 255f).toInt().coerceIn(0, 255).toByte())
                } else { buf.putFloat(o, 0f); buf.putFloat(o + 4, 0f); buf.putFloat(o + 8, 0f); buf.putInt(o + 12, 0) }
            }
        }
        fun commit() { mesh.updateRawMeshVertexBuffer(0) { d -> buf.rewind(); d.put(buf); true } }
    }

    private fun white() = whiteBmp ?: Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.also { whiteBmp = it }
    private fun dot() = dotBmp ?: Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also { b ->
        for (j in 0 until 32) for (i in 0 until 32) { val d = kotlin.math.hypot(i - 15.5f, j - 15.5f) / 16f
            b.setPixel(i, j, Color.argb((Geo.smooth((1f - d) / .6f) * 255).toInt(), 255, 255, 255)) } }.also { dotBmp = it }
    /** 雏菊：九片奶油色花瓣、琥珀色花心、外圈一点暖光 */
    private fun daisy() = daisyBmp ?: Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(64f, 64f, 62f, intArrayOf(0x55FFC469, 0x00FFC469), null, Shader.TileMode.CLAMP); c.drawCircle(64f, 64f, 62f, p); p.shader = null
        for (k in 0 until 9) { c.save(); c.rotate(k * 40f, 64f, 64f); p.color = 0xEEFFF3D2.toInt(); c.drawOval(64f - 7f, 64f - 44f, 64f + 7f, 64f - 6f, p); c.restore() }
        p.color = 0xFFF9B53E.toInt(); c.drawCircle(64f, 64f, 9f, p) }.also { daisyBmp = it }
    /** 手模背后一片很淡的深绿，亮的花园、房间里也看得清浅色的手 */
    private fun back() = backBmp ?: Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { b ->
        for (j in 0 until 128) for (i in 0 until 128) { val d = kotlin.math.hypot((i - 63.5f) / 64f, (j - 63.5f) / 64f)
            b.setPixel(i, j, Color.argb((Geo.smooth((1f - d) / .7f) * 230).toInt(), 0x0B, 0x2A, 0x24)) } }.also { backBmp = it }

    /** 标题（米白）+ 小字（金色，两侧短横线），宋体风格 */
    private fun label(title: String, sub: String): Bitmap = Bitmap.createBitmap(768, 150, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val serif = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val shadow = 0xAA06201B.toInt()
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serif; textSize = 54f; color = 0xFFFFFBE7.toInt(); textAlign = Paint.Align.CENTER; letterSpacing = .07f; setShadowLayer(10f, 0f, 2f, shadow) }
        c.drawText(title, 384f, 64f, t)
        val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL); textSize = 36f; color = 0xFFE5CC92.toInt(); textAlign = Paint.Align.CENTER; letterSpacing = .12f; setShadowLayer(8f, 0f, 2f, shadow) }
        c.drawText(sub, 384f, 124f, s)
        val w = s.measureText(sub) / 2f + 26f; val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99ECDCAA.toInt(); strokeWidth = 2.5f }
        c.drawLine(384f - w - 46f, 112f, 384f - w, 112f, line); c.drawLine(384f + w, 112f, 384f + w + 46f, 112f, line)
    }
}
