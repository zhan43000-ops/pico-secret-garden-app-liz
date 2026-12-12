package com.example.secretgarden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.example.secretgarden.audio.SoundEngine
import com.example.secretgarden.scenes.garden.TapIcon
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** 头部位置与水平朝向（Stage 坐标）；取不到时用上一次的值 */
internal class HeadPose {
    private val hmd = runCatching { HMDTrackingProvider().also { it.start() } }.getOrNull()
    var pos = Vector3(0f, 1.4f, 0f); var yaw = 0f
    fun read(): Boolean {
        val p = runCatching { hmd?.latestData?.hmdPose }.getOrNull() ?: return false
        if (p.position.y < 0.3f) return false
        val q = p.rotation
        pos = Vector3(p.position.x, p.position.y, p.position.z)
        yaw = atan2(2f * (q.x * q.z + q.w * q.y), 1f - 2f * (q.x * q.x + q.y * q.y))
        return true
    }
    fun stop() { runCatching { hmd?.stop() } }
}

/** 垃圾全部捡完后的弹窗：面向用户浮在眼前约 1 m，转身走开时会慢慢跟过来 */
internal class ReturnPopup(private val content: SpatialViewContent, private val onReturn: () -> Unit, private val onStay: () -> Unit) {
    private companion object { const val W = 1200; const val H = 790; const val WM = 0.66f; const val DIST = 0.95f }
    private val head = HeadPose()
    private val root = Entity().also { it.setName("return_popup") }
    private val mat: UnlitMaterial
    private val px = WM / W
    private val origin: Vector3
    private var t = 0f; private var placed = false; private var chosen = false
    private var yaw = 0f; private var pos = Vector3(0f, 1.4f, 0f); private var following = false

    init {
        mat = Geo.textured(draw(), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
        val panel = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), WM, H * px), mat)
        root.addChild(panel)
        Geo.drawOrder(panel, DrawOrderGroup.create(), 100)
        button("popup_return", RET); button("popup_stay", STAY)
        origin = root.convertPositionFrom(Vector3(0f, 0f, 0f), null)
        Geo.pose(root, Vector3(0f, -50f, 0f))
        content.addEntity(root)
    }

    private val RET get() = RectF(168f, 396f, 552f, 780f)
    private val STAY get() = RectF(648f, 396f, 1032f, 780f)

    private fun button(name: String, r: RectF) {
        val e = Entity(); e.setName(name)
        Geo.pose(e, Vector3((r.centerX() - W / 2f) * px, -(r.centerY() - H / 2f) * px, 0.012f))
        e.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(r.width() * px, r.height() * px, 0.03f))), PhysicsMaterialResource()))
        e.components.set(InteractableComponent()); e.components.set(HoverEffectComponent())
        root.addChild(e)
    }

    /** 样式和花园里的提示牌、"捏一下 · 拾起"图标一致 */
    private fun draw(): Bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val song = Typeface.create("serif", Typeface.NORMAL)
        c.drawRoundRect(RectF(0f, 0f, W.toFloat(), 350f), 90f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3122016.toInt() })
        fun line(s: String, y: Float, size: Float, alpha: Int = 255) = c.drawText(s, W / 2f, y, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = -1; this.alpha = alpha; typeface = song; textSize = size; textAlign = Paint.Align.CENTER })
        line("花园重新焕发了生机", 112f, 72f)
        line("被遗落的东西都已拾起，列车正在等你回去", 204f, 52f)
        line("The garden is alive again · Your train is waiting", 288f, 38f, 215)
        for ((r, label) in listOf(RET to "捏一下 · 回到地铁", STAY to "捏一下 · 再逛逛")) { c.save(); c.translate(r.left, r.top); TapIcon.draw(c, label); c.restore() }
    }

    fun tick(dt0: Float) {
        val dt = dt0.coerceIn(0f, 0.05f)
        val ok = head.read()
        if (!placed) { if (!ok && t < 1f) { t += dt; return }; placed = true; t = 0f; yaw = head.yaw; pos = head.pos }
        t += dt
        val two = 2f * PI.toFloat()
        var d = (head.yaw - yaw) % two; if (d > PI) d -= two; if (d < -PI) d += two
        val far = Geo.len(Geo.sub(head.pos, pos))
        if (abs(d) > 0.7f || far > 0.45f) following = true
        if (following) {
            val a = (dt * 3f).coerceAtMost(1f); yaw += d * a; pos = Geo.add(pos, Geo.mul(Geo.sub(head.pos, pos), a))
            if (abs(d) < 0.03f && far < 0.02f) following = false
        }
        val k = Geo.smooth(t / 0.6f)
        mat.setOpacity(k)
        Geo.pose(root, Geo.add(origin, pos, Vector3(-sin(yaw) * DIST, -0.08f - 0.05f * (1f - k) + 0.004f * sin(t * 1.2f), -cos(yaw) * DIST)),
            Quat(Vector3(0f, 1f, 0f), yaw), 0.92f + 0.08f * k)
    }

    /** 返回 true 表示点在弹窗上 */
    fun onTap(e: Entity?): Boolean {
        when (e?.getName()) { "popup_return" -> choose(true); "popup_stay" -> choose(false); else -> return false }
        return true
    }

    fun choose(back: Boolean) {
        if (chosen || t < 0.3f) return
        chosen = true; SoundEngine.lock()
        if (back) onReturn() else { close(); onStay() }
    }

    fun close() { head.stop(); runCatching { content.removeEntity(root) }; runCatching { root.destroy(true) } }
}

/** 包住头部的黑色小球：透明度渐变 = 闭眼，用来遮住场景切换 */
internal class FadeSphere(private val content: SpatialViewContent) {
    private val head = HeadPose()
    private val mat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setBaseColor(Color4(0.008f, 0.012f, 0.012f, 1f)); setOpacity(0f); setCullingMode(MaterialCullingMode.NONE); setDepthWrite(false); setApplyToneMapping(false)
    }
    private val e = Entity().also { it.setName("fade"); it.addChild(ModelEntity(MeshResource.createSphere(0.45f), mat)) }
    private val origin = e.convertPositionFrom(Vector3(0f, 0f, 0f), null)

    init { Geo.drawOrder(e, DrawOrderGroup.create(), 200); place(); content.addEntity(e) }

    private fun place() { head.read(); Geo.pose(e, Geo.add(origin, head.pos)) }

    suspend fun run(to: Float, sec: Float) {
        val n = (sec / 0.016f).toInt()
        for (i in 1..n) { place(); mat.setOpacity(to * Geo.smooth(i / n.toFloat())); delay(16) }
    }

    fun remove() { head.stop(); runCatching { content.removeEntity(e) }; runCatching { e.destroy(true) } }
}
