package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 眼前的提示牌。两种：
 *  - [WELCOME]：进入花园时的章节介绍（主）+ 操作说明（次，三行带图标）；
 *  - 三行文字的短提示（水边、上船、游泳、拾起进度）。
 * 手碰到或从上面扫过，就朝手扫的方向滑走消失；对着它捏一下也会消失；没人理会时到 [maxSecs] 自己淡出。
 */
class WalkHint(head: Vector3, yaw: Float, private val lines: List<String>, private val maxSecs: Float = 8f) {
    companion object {
        const val NAME = "walk_hint"
        /** 章节标题、两行介绍、英文；之后每两项是一条操作：手势 → 作用 */
        val WELCOME = listOf("第一章　秘密花园", "这里曾经开满了花，后来被人遗忘。", "把遗落在草木间的东西一件件拾起，花会再开。", "Pick up what was left behind, and the garden will bloom again.",
            "双手交替划动", "向前走　（只划一只手：转向那一侧）", "双手掌心外推", "向后退", "靠近后捏一下", "拾起脚边的遗落物")
        val AGAIN = listOf("又回到了秘密花园", "你种下的花，还开着", "Welcome back · Your flowers are still in bloom")
        val DOCK = listOf("走到水边了：可以坐船，也可以游泳", "捏一下叶子船 · 上船　　继续向前划 · 跳进水里", "Pinch the leaf boat to board · Keep paddling forward to dive in")
        val SWIM = listOf("双手一下一下划水，向前游", "只划一只手 · 转向　　游向岸边 · 上岸", "Stroke to swim · One hand to turn · Swim to the shore to get out")
        val BOAT = listOf("双手划水，小船向前", "只划一只手，船头转向那一侧　·　捏一下小船上岸", "Paddle to row · One hand to turn · Pinch the boat to leave")
    }
    private val welcome = lines.size > 3
    private val wm = if (welcome) 0.44f else 0.40f; private val dist = if (welcome) 0.62f else 0.66f
    private val mat = Geo.textured(if (welcome) welcomeBitmap() else shortBitmap(), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
    private val hm = wm * (if (welcome) 900f else 360f) / 1440f
    private val rot = Quat(Vector3(0f, 1f, 0f), yaw)
    private val base = Vector3(head.x - sin(yaw) * dist, head.y - (if (welcome) -0.03f else 0.03f), head.z - cos(yaw) * dist)
    private val right = Vector3(cos(yaw), 0f, -sin(yaw))
    val entity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), wm, hm), mat).also {
        it.setName(NAME); Geo.pose(it, base, rot)
        if (welcome) { it.components.set(InteractableComponent()); it.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(wm, hm, 0.02f))), PhysicsMaterialResource())) }
    }
    private var a = 0f; private var t = 0f; private var leaving = false; private var slide = 0f; private var dir = 0f
    private var lastX = FloatArray(4) { Float.NaN }
    fun dismiss(d: Float = 0f) { if (!leaving) { leaving = true; dir = d; android.util.Log.i("WalkHint", "dismissed dir=$d t=$t") } }

    /** [touch]：双手掌心、食指尖（世界坐标）。返回 false 表示已经消失，可以移除 */
    fun tick(dt: Float, touch: List<Vector3>): Boolean {
        t += dt
        if (t > maxSecs) leaving = true
        if (!leaving && t > 1.2f) touch.forEachIndexed { i, w -> if (i < 4) {
            val l = entity.convertPositionFrom(w, null)
            if (abs(l.x) < wm / 2f + 0.03f && abs(l.y) < hm / 2f + 0.03f && abs(l.z) < 0.09f) dismiss(if (lastX[i].isNaN()) 0f else ((l.x - lastX[i]) / dt.coerceAtLeast(0.005f)).coerceIn(-1f, 1f))
            lastX[i] = l.x } }
        a = (a + (if (leaving) -dt / 0.45f else dt / 0.8f)).coerceIn(0f, 1f)
        if (leaving && dir != 0f) { slide += dir * dt * 0.7f; Geo.pose(entity, Vector3(base.x + right.x * slide, base.y, base.z + right.z * slide), rot) }
        mat.setOpacity(Geo.smooth(a))
        return !(leaving && a <= 0f)
    }

    private fun paint(size: Float, bold: Boolean = false, color: Int = -1, align: Paint.Align = Paint.Align.CENTER) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = align; typeface = Typeface.create("serif", if (bold) Typeface.BOLD else Typeface.NORMAL); this.color = color; textSize = size }
    private fun fit(c: Canvas, s: String, x: Float, y: Float, w: Float, p: Paint) { while (p.measureText(s) > w) p.textSize -= 1f; c.drawText(s, x, y, p) }

    /** 主：章节名和介绍，大字；次：操作说明，小一号、放在下面颜色更深的一栏 */
    private fun welcomeBitmap(): Bitmap {
        val w = 1440f; val h = 900f; val b = Bitmap.createBitmap(1440, 900, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val all = android.graphics.RectF(0f, 0f, w, h); val clip = android.graphics.Path().apply { addRoundRect(all, 80f, 80f, android.graphics.Path.Direction.CW) }
        c.save(); c.clipPath(clip)
        c.drawColor(0xD0122016.toInt()); c.drawRect(0f, 488f, w, h, paint(1f, color = 0x66060D08)); c.restore()
        fit(c, lines[0], w / 2f, 148f, w - 160f, paint(98f, true, 0xFFFFE9B8.toInt()))
        c.drawRect(w / 2f - 60f, 186f, w / 2f + 60f, 190f, paint(1f, color = 0xB3FFE2A0.toInt()))
        fit(c, lines[1], w / 2f, 278f, w - 160f, paint(58f)); fit(c, lines[2], w / 2f, 360f, w - 160f, paint(58f))
        fit(c, lines[3], w / 2f, 432f, w - 160f, paint(36f, color = 0xB3FFFFFF.toInt()))
        for (k in 0 until 3) {
            val y = 572f + k * 100f
            fit(c, lines[4 + k * 2], 150f, y, 380f, paint(48f, true, 0xFFFFE2A0.toInt(), Paint.Align.LEFT))
            fit(c, lines[5 + k * 2], 560f, y, w - 640f, paint(46f, color = 0xEBFFFFFF.toInt(), align = Paint.Align.LEFT))
        }
        c.drawText("用手扫开，开始探索", w / 2f, 866f, paint(34f, color = 0x99FFFFFF.toInt()))
        return b
    }

    private fun shortBitmap(): Bitmap {
        val w = 1440f; val b = Bitmap.createBitmap(1440, 360, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawRoundRect(0f, 0f, w, 360f, 80f, 80f, paint(1f, color = 0xC0122016.toInt()))
        fit(c, lines[0], w / 2f, 124f, w - 120f, paint(76f, true, 0xFFFFE9B8.toInt()))
        fit(c, lines[1], w / 2f, 216f, w - 120f, paint(54f))
        fit(c, lines[2], w / 2f, 294f, w - 120f, paint(36f, color = 0xB3FFFFFF.toInt()))
        return b
    }
}
