package com.example.secretgarden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
internal class ReturnPopup(private val content: SpatialViewContent, private val toRoom: Boolean, private val wave: () -> Float, private val onReturn: () -> Unit, private val onStay: () -> Unit) {
    companion object {
        /** 弹窗正在显示（地图这时不随手掌弹出，避免和"摆摆手 · 再逛逛"冲突） */
        @Volatile var showing = false
        private val cache = HashMap<Boolean, Bitmap>()
        /** 弹窗画面（缓存，贴图也只建一次）；[prewarm] 在地铁阶段提前建好，捡完垃圾弹窗时不再新建贴图卡住主线程 */
        fun panel(toRoom: Boolean): Bitmap = synchronized(cache) { cache.getOrPut(toRoom) { popup(toRoom) } }
        val ringBmp: Bitmap by lazy { Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { b -> val c = Canvas(b)
            c.drawCircle(128f, 128f, 124f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x59FFFFFF })
            c.drawCircle(128f, 128f, 120f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 5f }) } }
        fun prewarm() { Geo.share(panel(false)); Geo.share(panel(true)); Geo.share(ringBmp) }
        private val RET get() = RectF(220f, 10f, 620f, 410f)
        private val STAY get() = RectF(720f, 64f, 1028f, 372f)
        /** 弹窗画面：只有两个圆形图标（原来上面的文字卡片去掉了，花园里改成剧情字幕 [Subtitle.ALL_PICKED]） */
        fun popup(toRoom: Boolean): Bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            c.save(); c.translate(RET.left, RET.top); c.scale(400f / TapIcon.N, 400f / TapIcon.N); TapIcon.draw(c, if (toRoom) "捏一下 · 回到房间" else "捏一下 · 回到列车", if (toRoom) Glass.Icon.ROOM else Glass.Icon.TRAIN); c.restore()
            c.save(); c.translate(STAY.left, STAY.top); c.scale(STAY_S, STAY_S); TapIcon.draw(c, "摆摆手 · 再逛逛", Glass.Icon.BYE); c.restore()
        }
        const val W = 1200; const val H = 420; const val WM = 0.66f; const val DIST = 1.1f; const val STAY_S = 0.8f }

    private val head = HeadPose()
    private val root = Entity().also { it.setName("return_popup") }
    private val mat: UnlitMaterial
    private val px = WM / W
    private val origin: Vector3
    private var t = 0f; private var placed = false; private var chosen = false
    private var yaw = 0f; private var pos = Vector3(0f, 1.4f, 0f); private var following = false

    private val ringMat = Geo.textured(ringBmp, BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
    private val ring = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), 232f * STAY_S * WM / W, 232f * STAY_S * WM / W), ringMat)
    private var wait = true       // 弹窗出现前就在摆的不算，先停下再摆
    private var shown = 0f
    /** 剧情二｜完成拾取：字幕一直留到做出选择；图标等问句出来后再出现 */
    private val story: Subtitle? = if (toRoom) null else Subtitle(content, Subtitle.ALL_PICKED, Float.MAX_VALUE)

    init {
        showing = true
        mat = Geo.textured(draw(), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
        val panel = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), WM, H * px), mat)
        root.addChild(panel)
        button("popup_return", RET)
        // "再逛逛"不是按钮：张开手左右摆几下，图标后面的光盘随之长满就算选中
        Geo.pose(ring, Vector3((STAY.centerX() - W / 2f) * px, -(STAY.top + 138f * STAY_S - H / 2f) * px, 0.002f), s = 0.001f)
        root.addChild(ring); val g = DrawOrderGroup.create(); Geo.drawOrder(panel, g, 100); Geo.drawOrder(ring, g, 101)
        origin = root.convertPositionFrom(Vector3(0f, 0f, 0f), null)
        Geo.pose(root, Vector3(0f, -50f, 0f))
        content.addEntity(root)
    }

    private fun button(name: String, r: RectF) {
        val e = Entity(); e.setName(name)
        Geo.pose(e, Vector3((r.centerX() - W / 2f) * px, -(r.centerY() - H / 2f) * px, 0.012f))
        e.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(r.width() * px, r.height() * px, 0.03f))), PhysicsMaterialResource()))
        e.components.set(InteractableComponent()); e.components.set(HoverEffectComponent())
        root.addChild(e)
    }

    private fun draw(): Bitmap = panel(toRoom)

    fun tick(dt0: Float) {
        val dt = dt0.coerceIn(0f, 0.05f)
        val ok = head.read()
        if (!placed) { if (!ok && t < 1f) { t += dt; return }; placed = true; t = if (story != null) -(Subtitle.STEP * (Subtitle.ALL_PICKED.size - 1) + Subtitle.IN) else 0f; yaw = head.yaw; pos = head.pos }
        t += dt
        story?.tick(dt, head.pos, head.yaw)
        val two = 2f * PI.toFloat()
        var d = (head.yaw - yaw) % two; if (d > PI) d -= two; if (d < -PI) d += two
        val far = Geo.len(Geo.sub(head.pos, pos))
        if (abs(d) > 0.7f || far > 0.45f) following = true
        if (following) {
            val a = (dt * 3f).coerceAtMost(1f); yaw += d * a; pos = Geo.add(pos, Geo.mul(Geo.sub(head.pos, pos), a))
            if (abs(d) < 0.03f && far < 0.02f) following = false
        }
        val k = Geo.smooth(t / 0.6f)
        val w = wave(); if (w <= 0.01f) wait = false
        shown += ((if (wait || t < 1f) 0f else w) - shown) * (dt * 8f).coerceAtMost(1f)
        val f = if (shown > 0.97f) 1f else shown
        ringMat.setOpacity(if (f > 0f) k else 0f); Geo.tf(ring).setScaleVector(Vector3(f.coerceAtLeast(0.001f), f.coerceAtLeast(0.001f), 1f))
        if (f >= 1f) { choose(false); return }
        mat.setOpacity(k)
        Geo.pose(root, Geo.add(origin, pos, Vector3(-sin(yaw) * DIST, 0.07f - 0.05f * (1f - k) + 0.004f * sin(t * 1.2f), -cos(yaw) * DIST)),
            Quat(Vector3(0f, 1f, 0f), yaw), 0.92f + 0.08f * k)
    }

    /** 返回 true 表示点在弹窗上 */
    fun onTap(e: Entity?): Boolean {
        when (e?.getName()) { "popup_return" -> choose(true); else -> return false }
        return true
    }

    fun choose(back: Boolean) {
        if (chosen || t < 1f) return
        chosen = true; SoundEngine.lock(); story?.dismiss()
        if (back) onReturn() else { close(); onStay() }
    }

    fun close() { showing = false; story?.remove(); head.stop(); runCatching { content.removeEntity(root) }; runCatching { root.destroy(true) } }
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

    private var from = 0f
    suspend fun run(to: Float, sec: Float) {
        val n = (sec / 0.016f).toInt()
        for (i in 1..n) { place(); mat.setOpacity(from + (to - from) * Geo.smooth(i / n.toFloat())); delay(16) }
        from = to
    }

    fun remove() { head.stop(); runCatching { content.removeEntity(e) }; runCatching { e.destroy(true) } }
}
