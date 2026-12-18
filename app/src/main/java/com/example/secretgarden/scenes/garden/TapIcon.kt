package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import com.example.secretgarden.Glass
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.atan2
import kotlin.math.sin

/** 漂在可互动物体上方的磨砂白圆图标（细金锁边）（下面一行字），始终朝向用户，可以直接对着它捏。样式见 [Glass] */
class TapIcon(root: Entity, label: String, icon: Glass.Icon, private val size: Float) {
    private val mat = Geo.textured(bitmap(label, icon), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
    val entity: Entity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), size, size), mat)
    private var a = 0f; private var t = 0f; private var hit = false

    init { entity.enabled = false; root.addChild(entity) }

    /** [p]：图标位置（花园坐标 Y 向上），null = 隐藏；[ex]/[ez]：用户所在位置 */
    fun tick(dt: Float, p: Vector3?, ex: Float, ez: Float) {
        t += dt; a = (a + (if (p != null) dt else -dt) / 0.5f).coerceIn(0f, 1f)
        if ((a > 0f) != entity.enabled) entity.enabled = a > 0f
        val on = p != null && a > 0.5f
        if (on != hit) { hit = on
            if (on) { entity.components.set(InteractableComponent()); entity.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(size, size, 0.05f))), PhysicsMaterialResource())) }
            else { entity.components.remove(InteractableComponent::class.java); entity.components.remove(CollisionComponent::class.java) } }
        if (a <= 0f) return
        mat.setOpacity(Geo.smooth(a) * (0.88f + 0.12f * sin(t * 3f)))
        if (p != null) Geo.pose(entity, Vector3(p.x, p.y + 0.02f * sin(t * 2f), p.z), Quat(Vector3(0f, 1f, 0f), atan2(ex - p.x, ez - p.z)), 1f + 0.05f * sin(t * 3f))
    }

    companion object {
        const val N = 384
        private val cache = HashMap<Pair<String, Glass.Icon>, Bitmap>()
        fun bitmap(label: String, icon: Glass.Icon): Bitmap = synchronized(cache) { cache.getOrPut(label to icon) { Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), label, icon) } } }
        /** 地铁阶段提前建好小船图标的贴图 */
        fun prewarm() { Geo.share(bitmap("捏一下 · 上船", Glass.Icon.BOAT)); Geo.share(bitmap("走近后可上船", Glass.Icon.BOAT)) }

        /** 画一个 [N]×[N] 的图标（左上角在画布原点）；弹窗里的按钮也用它，保证样式一致 */
        fun draw(c: Canvas, label: String, icon: Glass.Icon) {
            val m = N / 2f
            Glass.frost(c, RectF(m - 116f, 22f, m + 116f, 254f), 116f, 3f); Glass.glyph(c, icon, m, 138f, 116f * 1.08f)
            val p = Glass.text(44f, true); while (p.measureText(label) > N - 92f) p.textSize -= 1f
            val w = p.measureText(label) / 2f + 34f
            Glass.frost(c, RectF(m - w, 286f, m + w, 364f), 39f, 2.5f); c.drawText(label, m, 325f - (p.ascent() + p.descent()) / 2f, p)
        }
    }
}
