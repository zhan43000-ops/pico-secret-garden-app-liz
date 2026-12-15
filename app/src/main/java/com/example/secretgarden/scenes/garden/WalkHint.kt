package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.example.secretgarden.Glass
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
 *  - 章节牌：第一章 [WELCOME]（进入花园）、第二章（RealityScene.INTRO）。12-15 起直接用设计稿
 *    assets/hints/chapter1.png、chapter2.png（design/chapter-gestures 交接包）；读不到图时退回代码绘制的旧版；
 *  - 三行文字的短提示（水边、上船、游泳、拾起进度）。
 * 手碰到或从上面扫过，就朝手扫的方向滑走消失；对着它捏一下也会消失；没人理会时到 [maxSecs] 自己淡出。
 */
class WalkHint(head: Vector3, yaw: Float, private val lines: List<String>, private val maxSecs: Float = 8f) {
    companion object {
        const val NAME = "walk_hint"
        /** 章节标题、两行介绍、英文；之后每两项是一条操作：手势 → 作用 */
        val WELCOME = listOf("第一章　不弃微末，常常播种", "秘密花园，可以是生活中随处可见的花园角落。", "列车再次把我们带到这里。这一次，换个视角，重新探索它吧。", "记得拾起人类遗落在草木间的东西。",
            "双手交替划动", "向前走　（只划一只手：转向那一侧）", "双手掌心外推", "向后退", "靠近后捏一下", "拾起脚边的遗落物")
        val AGAIN = listOf("又回到了秘密花园", "你种下的花，还开着", "Welcome back · Your flowers are still in bloom")
        val DOCK = listOf("走到水边了：可以坐船，也可以游泳", "捏一下叶子船 · 上船　　继续向前划 · 跳进水里", "Pinch the leaf boat to board · Keep paddling forward to dive in")
        val SWIM = listOf("双手一下一下划水，向前游", "只划一只手 · 转向　　游向岸边 · 上岸", "Stroke to swim · One hand to turn · Swim to the shore to get out")
        val BOAT = listOf("双手划水，小船向前", "只划一只手，船头转向那一侧　·　捏一下小船上岸", "Paddle to row · One hand to turn · Pinch the boat to leave")
    }
    private val welcome = lines.size > 3
    /** 设计稿章节牌（1600×730，透明圆角） */
    private val card: Bitmap? = if (!welcome) null else when {
        lines[0].startsWith("第一章") -> cardAsset("hints/chapter1.png")
        lines[0].startsWith("第二章") -> cardAsset("hints/chapter2.png")
        else -> null }
    private val wm = if (card != null) 0.50f else if (welcome) 0.44f else 0.40f; private val dist = if (welcome) 0.62f else 0.66f
    private val mat = Geo.textured(card ?: if (welcome) welcomeBitmap() else shortBitmap(), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) }
    private val hm = if (card != null) wm * card.height / card.width else wm * (if (welcome) 900f else 360f) / 1440f
    private val rot = Quat(Vector3(0f, 1f, 0f), yaw)
    private val base = Vector3(head.x - sin(yaw) * dist, head.y + (if (card != null) 0.065f else if (welcome) 0.03f else -0.03f), head.z - cos(yaw) * dist)
    private val right = Vector3(cos(yaw), 0f, -sin(yaw))
    val entity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), wm, hm), mat).also {
        it.setName(NAME); Geo.pose(it, base, rot)
        if (welcome) { it.components.set(InteractableComponent()); it.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(wm, hm, 0.02f))), PhysicsMaterialResource())) }
    }
    private var a = 0f; private var t = 0f; private var leaving = false; private var slide = 0f; private var dir = 0f
    private var lastX = FloatArray(4) { Float.NaN }; private val sweep = FloatArray(4)
    fun dismiss(d: Float = 0f) { if (!leaving) { leaving = true; dir = d; android.util.Log.i("WalkHint", "dismissed dir=$d t=$t") } }

    /** [touch]：双手掌心、食指尖（世界坐标）。返回 false 表示已经消失，可以移除 */
    fun tick(dt: Float, touch: List<Vector3>): Boolean {
        t += dt
        if (t > maxSecs) leaving = true
        // 要真的"扫"过去才收起：手在牌面前横向连续移动 12 cm 以上、速度超过 0.45 m/s；只是碰到、手停在前面不算。
        // 章节牌至少留 2.5 秒，先让人看一眼
        if (!leaving && t > (if (welcome) 2.5f else 1.2f)) touch.forEachIndexed { i, w -> if (i < 4) {
            val l = entity.convertPositionFrom(w, null)
            val inside = abs(l.x) < wm / 2f + 0.03f && abs(l.y) < hm / 2f + 0.03f && abs(l.z) < 0.09f
            if (inside && !lastX[i].isNaN()) { val dx = l.x - lastX[i]; val v = dx / dt.coerceAtLeast(0.005f)
                if (abs(v) < 0.08f || sweep[i] * dx < 0f) sweep[i] = 0f          // 停下或换方向就重新算
                sweep[i] += dx
                if (abs(sweep[i]) > 0.12f && abs(v) > 0.45f) dismiss(if (sweep[i] > 0f) 1f else -1f) }
            else if (!inside) sweep[i] = 0f
            lastX[i] = if (inside) l.x else Float.NaN } }
        a = (a + (if (leaving) -dt / 0.45f else dt / 0.8f)).coerceIn(0f, 1f)
        if (leaving && dir != 0f) { slide += dir * dt * 0.7f; Geo.pose(entity, Vector3(base.x + right.x * slide, base.y, base.z + right.z * slide), rot) }
        mat.setOpacity(Geo.smooth(a))
        return !(leaving && a <= 0f)
    }

    private fun welcomeBitmap() = welcome(lines)
    private fun shortBitmap() = short(lines)
}

private fun cardAsset(path: String): Bitmap? = runCatching {
    com.example.secretgarden.platform.SpatialApplication.instance!!.assets.open(path).use { android.graphics.BitmapFactory.decodeStream(it) } }
    .onFailure { android.util.Log.e("WalkHint", "card $path", it) }.getOrNull()

private fun fit(c: Canvas, s: String, x: Float, y: Float, w: Float, p: Paint) { while (p.measureText(s) > w) p.textSize -= 1f; c.drawText(s, x, y, p) }

/** 主：章节名和介绍，大字；次：三行操作说明，每行前面一个圆形手势图标 */
internal fun welcome(lines: List<String>): Bitmap {
    val w = 1440f; val h = 900f; val b = Bitmap.createBitmap(1440, 900, Bitmap.Config.ARGB_8888); val c = Canvas(b)
    Glass.panel(c, RectF(20f, 16f, w - 20f, h - 24f), 92f, 18f)
    fit(c, lines[0], w / 2f, 146f, w - 200f, Glass.text(88f, true))
    fit(c, lines[1], w / 2f, 240f, w - 200f, Glass.text(52f)); fit(c, lines[2], w / 2f, 316f, w - 200f, Glass.text(52f))
    fit(c, lines[3], w / 2f, 384f, w - 200f, Glass.text(34f, color = Glass.INK2))
    c.drawRect(120f, 428f, w - 120f, 430f, Paint().apply { color = 0x4014231A })
    for (k in 0 until 3) {
        val y = 510f + k * 112f
        Glass.round(c, Glass.iconFor(lines[4 + k * 2]), 172f, y, 48f, 6f)
        fit(c, lines[4 + k * 2], 252f, y + 16f, 350f, Glass.text(46f, true, align = Paint.Align.LEFT))
        fit(c, lines[5 + k * 2], 640f, y + 15f, w - 740f, Glass.text(42f, align = Paint.Align.LEFT))
    }
    c.drawText("用手扫开，开始探索", w / 2f, 846f, Glass.text(32f, color = Glass.INK2))
    return b
}

internal fun short(lines: List<String>): Bitmap {
    val w = 1440f; val b = Bitmap.createBitmap(1440, 360, Bitmap.Config.ARGB_8888); val c = Canvas(b)
    Glass.panel(c, RectF(20f, 16f, w - 20f, 336f), 160f, 18f)
    Glass.round(c, Glass.iconFor(lines[0] + lines[1].takeIf { "漩涡" in it }.orEmpty()), 180f, 176f, 112f, 10f)
    val x = 820f; val m = 980f
    fit(c, lines[0], x, 134f, m, Glass.text(66f, true)); fit(c, lines[1], x, 214f, m, Glass.text(46f)); fit(c, lines[2], x, 280f, m, Glass.text(33f, color = Glass.INK2))
    return b
}
