package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.cos
import kotlin.math.sin

/** 花园出现后（和上船后）在眼前停留片刻的手势提示；看过一会儿并开始划水后淡出 */
class WalkHint(head: Vector3, yaw: Float, private val lines: List<String> = WALK, private val maxSecs: Float = 22f, private val minSecs: Float = 7f) {
    companion object {
        /** 进入花园：先说要做什么 */
        val TASK = listOf("欢迎来到秘密花园", "寻找发着暖光的垃圾，走近后伸手捏一下，把它拾起", "拾起的地方会开出一朵花　·　Pick up the litter, grow a flower")
        val WALK = listOf("双手交替划水 · 前进　　掌心朝外推 · 后退", "只划左手 · 左转　　只划右手 · 右转", "Paddle: forward · Palms out: back · One hand: turn")
        val DOCK = listOf("走到水边了：可以坐船，也可以游泳", "捏一下叶子船 · 上船　　继续向前划 · 跳进水里", "Pinch the leaf boat to board · Keep paddling forward to dive in")
        val SWIM = listOf("双手一下一下划水，向前游", "只划一只手 · 转向　　游向岸边 · 上岸", "Stroke to swim · One hand to turn · Swim to the shore to get out")
        val BOAT = listOf("双手划水，小船向前", "只划一只手，船头转向那一侧　·　捏一下小船上岸", "Paddle to row · One hand to turn · Pinch the boat to leave")
    }
    private val rows = (lines.size + 2) / 3            // 每三行一段：两行中文 + 一行英文
    private val mat = Geo.textured(bitmap(), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
    val entity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), 0.62f, 0.62f * 360f * rows / 1440f), mat).also {
        Geo.pose(it, Vector3(head.x - sin(yaw) * 0.9f, head.y - 0.04f, head.z - cos(yaw) * 0.9f), Quat(Vector3(0f, 1f, 0f), yaw))
    }
    private var a = 0f; private var t = 0f; private var leaving = false
    /** 返回 false 表示已经消失，可以移除 */
    fun tick(dt: Float, walking: Boolean): Boolean {
        t += dt
        if ((walking && t > minSecs) || t > maxSecs) leaving = true
        a = (a + (if (leaving) -dt else dt) / 0.9f).coerceIn(0f, 1f)
        mat.setOpacity(Geo.smooth(a))
        return !(leaving && a <= 0f)
    }

    private fun bitmap(): Bitmap {
        val w = 1440; val h = 360 * rows; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), 90f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C0C1A10.toInt() })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("serif", Typeface.NORMAL); color = -1 }
        for (k in 0 until rows) { c.save(); c.translate(0f, k * 345f); section(c, p, w, lines.subList(k * 3, k * 3 + 3)); c.restore()
            if (k > 0) { p.alpha = 90; p.strokeWidth = 3f; c.drawLine(180f, k * 345f + 8f, w - 180f, k * 345f + 8f, p) } }
        return b
    }
    private fun section(c: Canvas, p: Paint, w: Int, lines: List<String>) {
        p.alpha = 255
        p.textSize = 64f; while (p.measureText(lines[0]) > w - 100) p.textSize -= 2f; c.drawText(lines[0], w / 2f, 112f, p)
        p.textSize = 58f; while (p.measureText(lines[1]) > w - 100) p.textSize -= 2f; c.drawText(lines[1], w / 2f, 206f, p)
        p.textSize = 40f; while (p.measureText(lines[2]) > w - 100) p.textSize -= 1f; p.alpha = 215; c.drawText(lines[2], w / 2f, 294f, p)
    }
}
