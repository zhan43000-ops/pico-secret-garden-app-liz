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
        /** 画一个 [N]×[N] 的图标（左上角在画布原点）；弹窗里的按钮也用它，保证样式一致 */
        fun draw(c: Canvas, label: String) {
            val n = N; val m = n / 2f
            fun paint(col: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; textAlign = Paint.Align.CENTER }
            c.drawCircle(m, 140f, 118f, paint(0xB3122016.toInt()))
            c.drawCircle(m, 140f, 122f, paint(0xFFFFE2A0.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = 8f })
            c.drawCircle(m, 140f, 134f, paint(0x66FFE2A0).apply { style = Paint.Style.STROKE; strokeWidth = 5f })
            c.drawText("🤏", m, 186f, paint(-1).apply { textSize = 128f })
            c.drawRoundRect(14f, 290f, n - 14f, 374f, 42f, 42f, paint(0xB3122016.toInt()))
            val p = paint(-1).apply { typeface = Typeface.create("serif", Typeface.BOLD); textSize = if (label.length > 7) 44f else 52f }
            while (p.measureText(label) > n - 64f) p.textSize -= 1f
            c.drawText(label, m, 350f, p)
        }
    }
}
