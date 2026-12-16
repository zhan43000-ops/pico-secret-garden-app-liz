package com.example.secretgarden.scenes.reality

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.atan2
import kotlin.math.sin

/**
 * 第二章种下花之后，花上方冒出一个开心的表情（😊🤩😄🥰🥳😍🤗 随机），弹一下、慢慢往上飘，然后淡出消失（约 2.2 秒）。
 * 始终朝向看它的人；[wait] 秒后才出现（等花开）。坐标为 Stage 世界坐标。
 */
internal class JoyPop(private val root: Entity, private val at: Vector3, private val size: Float, private var wait: Float) {
    companion object {
        private const val LIFE = 2.2f
        private val FACES = listOf("😊", "🤩", "😄", "🥰", "🥳", "😍", "🤗")
        private val cache = HashMap<String, Bitmap>()
        private fun bitmap(face: String) = cache.getOrPut(face) {
            Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { b ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 196f; textAlign = Paint.Align.CENTER }
                Canvas(b).drawText(face, 128f, 128f - (p.ascent() + p.descent()) / 2f, p)
            }
        }
    }
    private val mat = Geo.textured(bitmap(FACES.random()), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
    private val entity: Entity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), size, size), mat).also { it.enabled = false; root.addChild(it) }
    private var t = 0f

    /** 返回 false = 已结束并移除 */
    fun tick(dt: Float, head: Vector3): Boolean {
        if (wait > 0f) { wait -= dt; return true }
        if (!entity.enabled) entity.enabled = true
        t += dt
        if (t >= LIFE) { runCatching { root.removeChild(entity); entity.destroy(true) }; return false }
        val k = (t / .38f).coerceAtMost(1f); val pop = if (k < 1f) 1f + 2.4f * (k - 1f) * (k - 1f) * (k - 1f) + 1.4f * (k - 1f) * (k - 1f) else 1f          // 弹出时略微过冲
        val s = pop.coerceAtLeast(.001f) * (1f + .04f * sin(t * 7f))
        val p = Vector3(at.x + .02f * sin(t * 2.3f), at.y + .26f * Geo.easeOutCubic(t / LIFE), at.z)
        mat.setOpacity(Geo.smooth(t / .15f) * Geo.smooth((LIFE - t) / .55f))
        Geo.pose(entity, p, Quat(Vector3(0f, 1f, 0f), atan2(head.x - p.x, head.z - p.z)), s)
        return true
    }

    fun dispose() { runCatching { root.removeChild(entity); entity.destroy(true) } }
}
