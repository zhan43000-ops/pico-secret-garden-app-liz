package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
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

/** 漂在可互动物体上方的圆形图标（捏合手势 + 一行字），始终朝向用户，可以直接对着它捏 */
class TapIcon(root: Entity, label: String, private val size: Float) {
    private val mat = Geo.textured(bitmap(label), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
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

    private fun bitmap(label: String): Bitmap = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), label) }

    companion object {
        const val N = 384
        const val PINCH = 0; const val PALM = 1
        private const val CREAM = 0xFFFFF6DE.toInt()
        private const val GOLD = 0xFFFFE2A0.toInt()

        /** 手势图形，中心 (cx, cy)，[s] 为缩放；PINCH = 拇指食指相触，PALM = 手掌摊开 */
        fun glyph(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = CREAM }
            c.save(); c.translate(cx, cy); c.scale(s, s)
            fun st(w: Float, vararg v: Float) { p.strokeWidth = w; c.drawLine(v[0], v[1], v[2], v[3], p) }
            fun q(w: Float, vararg v: Float) { p.strokeWidth = w; c.drawPath(android.graphics.Path().apply { moveTo(v[0], v[1]); quadTo(v[2], v[3], v[4], v[5]) }, p) }
            if (kind == PINCH) {
                st(22f, 0f, 16f, 16f, 14f); st(24f, 0f, 32f, 14f, 32f)
                q(11f, -4f, 12f, -16f, -22f, -31f, -1f); q(11f, -2f, 36f, -30f, 34f, -32f, 7f)
                st(11f, 3f, 4f, 1f, -40f); st(11f, 14f, 4f, 19f, -36f); st(11f, 22f, 8f, 34f, -22f)
                p.color = 0xFFFFD278.toInt(); st(4f, -42f, -4f, -49f, -8f); st(4f, -43f, 5f, -51f, 6f); st(4f, -38f, -13f, -43f, -20f)
            } else {
                st(22f, -16f, 14f, 16f, 14f); st(24f, -14f, 32f, 14f, 32f)
                st(11f, -21f, 8f, -29f, -26f); st(11f, -7f, 4f, -10f, -40f); st(11f, 8f, 4f, 9f, -38f); st(11f, 21f, 8f, 27f, -24f); st(11f, 20f, 32f, 44f, 10f)
            }
            c.restore()
        }

        /** 画一个 [N]×[N] 的图标（左上角在画布原点）；弹窗里的按钮也用它，保证样式一致 */
        fun draw(c: Canvas, label: String, kind: Int = PINCH) {
            val n = N; val m = n / 2f
            fun paint(col: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; textAlign = Paint.Align.CENTER }
            c.drawCircle(m, 144f, 124f, paint(0xC7122016.toInt()))
            c.drawCircle(m, 144f, 126f, paint(GOLD).apply { style = Paint.Style.STROKE; strokeWidth = 5f })
            glyph(c, kind, m + (if (kind == PINCH) 8f else -2f), 148f, 1.75f)
            c.drawRoundRect(14f, 294f, n - 14f, 376f, 41f, 41f, paint(0xC7122016.toInt()))
            val p = paint(-1).apply { typeface = Typeface.create("serif", Typeface.BOLD); textSize = 50f }
            while (p.measureText(label) > n - 64f) p.textSize -= 1f
            c.drawText(label, m, 352f, p)
        }
    }
}
