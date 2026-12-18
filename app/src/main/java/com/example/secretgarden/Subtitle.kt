package com.example.secretgarden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 剧情字幕：没有卡片底板，几行宋体白字浮在视线下方，一行接一行淡入，读完后一起淡出。
 * 跟着头走：转头超过约 30 度时慢慢转过来，不会一直贴在脸上。
 *
 * [hold] = null：按字数自动停留；Float.MAX_VALUE：一直留着，直到 [dismiss]（例如等用户做选择）。
 * 每帧调 [tick]（头的位置、水平朝向，朝向约定同 HeadPose / WalkHint：前方 = (-sin yaw, -cos yaw)），返回 false 表示已结束、可以移除。
 */
internal class Subtitle(private val content: SpatialViewContent, private val lines: List<String>, hold: Float? = null) {
    companion object {
        const val DIST = 1.0f; const val DROP = 0.20f; const val WIDTH = 0.86f
        private const val PW = 1600; private const val PH = 116; private const val GAP = 0.052f
        const val STEP = 0.9f; const val IN = 0.7f; const val OUT = 0.9f
        /** 剧情一｜抵达码头 */
        val DOCK = listOf("欢迎来到码头。", "花园里散落着人们留下的垃圾，", "走近它，捏一下就能拾起，让它重新开出花来。", "你可以乘着叶子船，渡过眼前的小溪，", "也可以纵身跃入水中，游向对岸。")
        /** 剧情二｜完成拾取 */
        val ALL_PICKED = listOf("谢谢你，拾起了秘密花园里所有的垃圾。", "列车即将到站，", "你想回到列车上了吗？")
        /** 剧情三｜发现通道 */
        val PASSAGE = listOf("咦，你似乎发现了一条熟悉的通道。", "穿过这里，就能再次回到秘密花园。")

        /** 一行字：米白色宋体，四周一圈柔和的暗影，亮背景上也读得清 */
        private val lineCache = HashMap<String, Bitmap>()
        /** 地铁阶段提前画好剧情字幕并建好贴图，花园里弹字幕时不再新建 */
        fun prewarm() { for (s in DOCK + ALL_PICKED + PASSAGE) Geo.share(line(s)) }
        fun line(s: String): Bitmap = synchronized(lineCache) { lineCache.getOrPut(s) { draw(s) } }
        private fun draw(s: String): Bitmap = Bitmap.createBitmap(PW, PH, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); textSize = 62f; textAlign = Paint.Align.CENTER; letterSpacing = .06f }
            p.color = Color.argb(0, 0, 0, 0); p.setShadowLayer(22f, 0f, 0f, Color.argb(170, 4, 18, 14)); repeat(2) { c.drawText(s, PW / 2f, 80f, p) }
            p.color = Color.rgb(0xFF, 0xFB, 0xEF); p.setShadowLayer(6f, 0f, 2f, Color.argb(200, 3, 14, 11)); c.drawText(s, PW / 2f, 80f, p)
        }
    }

    private val root = Entity().also { it.setName("story_subtitle") }
    private val mats: List<UnlitMaterial> = lines.map { Geo.textured(line(it), BlendingMode.TRANSPARENT).apply { setOpacity(0f); setDepthTest(false) } }
    private val rows: List<ModelEntity> = mats.map { ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), WIDTH, WIDTH * PH / PW), it) }
    private val stay = hold ?: (2.6f + 0.16f * lines.sumOf { it.length }).coerceIn(4f, 11f)
    private val shownAt = STEP * (lines.size - 1) + IN
    private var t = -0.3f; private var out = -1f
    private var yaw = 0f; private var pos = Vector3(0f, 1.4f, 0f); private var placed = false; private var following = false
    val done get() = out >= OUT

    init {
        val g = DrawOrderGroup.create()
        rows.forEachIndexed { i, e -> root.addChild(e); Geo.drawOrder(e, g, 400 + i) }
        content.addEntity(root)
    }

    fun dismiss() { if (out < 0f) out = 0f }

    fun tick(dt0: Float, head: Vector3, headYaw: Float): Boolean {
        val dt = dt0.coerceIn(0f, 0.05f)
        if (!placed) { placed = true; yaw = headYaw; pos = head }
        t += dt
        if (out < 0f && stay < Float.MAX_VALUE / 2 && t > shownAt + stay) out = 0f
        if (out >= 0f) out += dt
        if (done) { remove(); return false }
        // 转头超过 30 度、或人走开 0.4 m 以上：字幕慢慢跟过来
        val two = 2f * PI.toFloat(); var d = (headYaw - yaw) % two; if (d > PI) d -= two; if (d < -PI) d += two
        val far = Geo.len(Geo.sub(head, pos))
        if (!following && (abs(d) > 0.52f || far > 0.4f)) following = true
        if (following) { val a = (dt * 2.5f).coerceAtMost(1f); yaw += d * a; pos = Geo.add(pos, Geo.mul(Geo.sub(head, pos), a)); if (abs(d) < 0.03f && far < 0.02f) following = false }
        val fade = if (out >= 0f) 1f - Geo.smooth(out / OUT) else 1f
        val n = rows.size
        rows.forEachIndexed { i, e ->
            val k = Geo.smooth((t - i * STEP) / IN)
            mats[i].setOpacity(k * fade)
            Geo.pose(e, Vector3(0f, ((n - 1) / 2f - i) * GAP - 0.012f * (1f - k), 0f))
        }
        Geo.pose(root, Vector3(pos.x - sin(yaw) * DIST, pos.y - DROP, pos.z - cos(yaw) * DIST), Quat(Vector3(0f, 1f, 0f), yaw))
        return true
    }

    fun remove() { runCatching { content.removeEntity(root) }; runCatching { root.destroy(true) } }
}
