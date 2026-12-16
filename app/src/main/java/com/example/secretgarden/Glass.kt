package com.example.secretgarden

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.PathParser
import java.io.File

/**
 * 全 App 统一的提示样式：半透明磨砂玻璃（圆形 / 胶囊 / 圆角牌）+ 一圈细亮边 + 深墨绿线条图标。
 * SDK 没有实时背景模糊，这里用乳白渐变、外圈柔光和极淡的虹彩模拟磨砂质感。
 * 图标都是 24×24 的线条路径；改完运行 tools/export_icons.sh 重新导出 docs/icons。
 */
object Glass {
    const val INK = 0xFF14231A.toInt()
    const val INK2 = 0xD914231A.toInt()

    enum class Icon(val title: String, val d: String) {
        PINCH("捏一下", "M7.5 7a3 3 0 1 0 0 6a3 3 0 0 0 0 -6Z M10.5 10V5.2a1.4 1.4 0 0 1 2.8 0V10 M13.3 9.5V4.2a1.4 1.4 0 0 1 2.8 0V10 M16.1 9.8V6.2a1.4 1.4 0 0 1 2.8 0V14.5a6.5 6.5 0 0 1 -6.5 6.5c-2.4 0 -3.9 -1.5 -4.9 -4L6.6 12.9"),
        PALM("摊开手掌", "M7 12.8V6.5a1.5 1.5 0 0 1 3 0V11 M10 10.5V4.5a1.5 1.5 0 0 1 3 0V11 M13 10.5V5.5a1.5 1.5 0 0 1 3 0V12 M16 11V8a1.5 1.5 0 0 1 3 0v6.5a6.5 6.5 0 0 1 -6.5 6.5c-2.6 0 -4 -1 -5.4 -3L4 13.8a1.5 1.5 0 0 1 2.4 -1.8L7 12.8"),
        PADDLE("双手交替划动", "M7.5 5v13 M4 14.5l3.5 3.5l3.5 -3.5 M16.5 19V6 M13 9.5L16.5 6l3.5 3.5"),
        PUSH("掌心外推", "M12 14V4 M8.5 7.5L12 4l3.5 3.5 M5 14.5c2 2 4.3 3 7 3s5 -1 7 -3 M8 19.8c1.3 .5 2.6 .7 4 .7s2.7 -.2 4 -.7"),
        BOAT("上船", "M3 14.5h18l-2.4 4.3a2 2 0 0 1 -1.7 1H7.1a2 2 0 0 1 -1.7 -1Z M11.5 14.5V4 M11.5 4c3.6 1.4 5.8 3.9 6.3 7.5h-6.3"),
        OAR("划船", "M5 5l9.5 9.5 M13.2 16.2l3 -3l3.6 3.2a2 2 0 0 1 .1 2.9l-.6 .6a2 2 0 0 1 -2.9 -.1Z M3.5 6.5l3 -3 M3.5 19.5c1.2 -1 2.4 -1 3.6 0"),
        SWIM("游泳", "M2.5 17.5c1.6 -1.3 3.2 -1.3 4.8 0s3.2 1.3 4.7 0s3.2 -1.3 4.8 0s3.1 1.3 4.7 0 M5.5 13.2L10 8.6l5 4.6 M6.5 7l3.5 1.6 M17.8 7a1.9 1.9 0 1 0 0 3.8a1.9 1.9 0 0 0 0 -3.8Z"),
        TRAIN("回到列车", "M7.5 3h9A2.5 2.5 0 0 1 19 5.5v9a2.5 2.5 0 0 1 -2.5 2.5h-9A2.5 2.5 0 0 1 5 14.5v-9A2.5 2.5 0 0 1 7.5 3Z M5 10.5h14 M12 3v7.5 M8.6 13.8h.01 M15.4 13.8h.01 M8 17l-2 4 M16 17l2 4"),
        ROOM("回到房间", "M3.5 11.5L12 4l8.5 7.5 M6 9.5V20h12V9.5 M10 20v-5.5h4V20"),
        FLOWER("花 / 花园", "M7 4c2 .4 3.6 1.4 5 3c1.4 -1.6 3 -2.6 5 -3v5a5 5 0 0 1 -10 0Z M12 14v7 M12 20.5c-3 0 -5 -1.4 -5.5 -4c3 0 5 1.3 5.5 4Z M12 18.5c.4 -2.2 2 -3.4 4.6 -3.5c-.2 2.2 -1.8 3.4 -4.6 3.5Z"),
        VORTEX("漩涡", "M12 12a1.5 1.5 0 0 1 3 0a3 3 0 0 1 -6 0a4.5 4.5 0 0 1 9 0a6 6 0 0 1 -12 0a7.5 7.5 0 0 1 15 0"),
        TOSS("抛出去", "M4 19.5c.6 -7.5 5 -12.3 12.6 -12.6 M13.4 3.4l3.6 3.5l-3.4 3.6 M12.6 18.5h.01 M16 15.5h.01 M19.5 19h.01"),
        PLACE("轻轻放下", "M12 3v7.5 M8.8 7.6L12 10.8l3.2 -3.2 M6 14h12l-1.1 6a1.2 1.2 0 0 1 -1.2 1H8.3a1.2 1.2 0 0 1 -1.2 -1Z"),
        WAVE("挥动花束", "M4 17.5c3 -6 5 -6 8 -2.6s5 3.6 8 -2.6 M6 8.5h.01 M12 5.5h.01 M18 6.5h.01"),
        HAND("双手对齐", "M4 8V5.5A1.5 1.5 0 0 1 5.5 4H8 M16 4h2.5A1.5 1.5 0 0 1 20 5.5V8 M20 16v2.5a1.5 1.5 0 0 1 -1.5 1.5H16 M8 20H5.5A1.5 1.5 0 0 1 4 18.5V16 M12 8.5a3.5 3.5 0 1 0 0 7a3.5 3.5 0 0 0 0 -7Z"),
        CHECK("已对齐", "M5 12.5l4.6 4.6L19 7.5"),
        BYE("摆手", "M8 12.8V6.5a1.5 1.5 0 0 1 3 0V11 M11 10.5V4.5a1.5 1.5 0 0 1 3 0V11 M14 10.5V5.5a1.5 1.5 0 0 1 3 0V12 M17 11V8a1.5 1.5 0 0 1 3 0v6.5a6.5 6.5 0 0 1 -6.5 6.5c-2.6 0 -4 -1 -5.4 -3L5 13.8a1.5 1.5 0 0 1 2.4 -1.8L8 12.8 M4.6 3.2c-1.5 1.1 -2.3 2.6 -2.4 4.4 M21.6 18.2c1.1 -.9 1.8 -2 2 -3.4"),
    }
    private val paths = HashMap<Icon, Path>()

    /** 图标中心 (cx, cy)，边长 [size] 像素 */
    fun glyph(c: Canvas, icon: Icon, cx: Float, cy: Float, size: Float, color: Int = INK, stroke: Float = 1.5f) {
        val p = paths.getOrPut(icon) { PathParser.createPathFromPathData(icon.d)!! }
        c.save(); c.translate(cx - size / 2f, cy - size / 2f); c.scale(size / 24f, size / 24f)
        c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color })
        c.restore()
    }

    /** 一块磨砂玻璃；[glow]：外圈柔光宽度（四周要留出这么多空白） */
    fun panel(c: Canvas, r: RectF, radius: Float, glow: Float = 12f, rim: Float = 3f) {
        val shape = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
        fun a() = Paint(Paint.ANTI_ALIAS_FLAG)
        c.save(); c.clipOutPath(shape)
        c.drawPath(shape, a().apply { color = 0x59FFFFFF; setShadowLayer(glow, 0f, 0f, 0x73FFFFFF) })
        c.drawPath(shape, a().apply { color = 0x10000000; setShadowLayer(glow * .7f, 0f, glow * .35f, 0x3D0A1A12) }); c.restore()
        c.drawPath(shape, a().apply { shader = LinearGradient(r.left, r.top, r.left + r.width() * .35f, r.bottom, intArrayOf(0xD6FFFFFF.toInt(), 0xB3F6FAF6.toInt(), 0xC7FFFFFF.toInt()), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP) })
        c.save(); c.clipPath(shape)
        // 右下角一抹极淡的虹彩，像光穿过玻璃边
        val g = minOf(r.width(), r.height()) * .9f
        c.drawCircle(r.right - g * .25f, r.bottom - g * .15f, g, a().apply { shader = RadialGradient(r.right - g * .25f, r.bottom - g * .15f, g,
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x1CFFD9C2, 0x1CE6F5B8, 0x1CBFE3FF, 0x00FFFFFF), floatArrayOf(0f, .62f, .72f, .80f, .88f, 1f), Shader.TileMode.CLAMP) })
        c.restore()
        val i = rim / 2f
        c.drawRoundRect(RectF(r.left + i, r.top + i, r.right - i, r.bottom - i), radius - i, radius - i, a().apply { style = Paint.Style.STROKE; strokeWidth = rim
            shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(0xFFFFFFFF.toInt(), 0x66FFFFFF, 0xD9FFFFFF.toInt()), null, Shader.TileMode.CLAMP) })
    }

    /**
     * 动作指引图标用的磨砂白牌：半透明乳白底、细细的颗粒感、几乎没有反光，外圈一道细金锁边（配色取自章节提示牌的金边）。
     */
    fun frost(c: Canvas, r: RectF, radius: Float, rim: Float = 3f) {
        val shape = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }
        fun a() = Paint(Paint.ANTI_ALIAS_FLAG)
        // 很淡的投影，让白牌在亮处也看得出边界
        c.save(); c.clipOutPath(shape)
        c.drawPath(shape, a().apply { color = 0x01000000; setShadowLayer(rim * 3f, 0f, rim, 0x33302410) }); c.restore()
        c.drawPath(shape, a().apply { shader = LinearGradient(r.left, r.top, r.left, r.bottom, intArrayOf(0xDEFFFFFF.toInt(), 0xCCFFFEFA.toInt(), 0xD1FCF9F1.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP) })
        c.save(); c.clipPath(shape)
        // 磨砂颗粒：固定种子的细小明暗点
        val rnd = java.util.Random(7); val dots = (r.width() * r.height() / 18f).toInt().coerceAtMost(30000)
        val lite = a().apply { color = 0x38FFFFFF }; val dark = a().apply { color = 0x096B5A3A }
        for (k in 0 until dots) { val x = r.left + rnd.nextFloat() * r.width(); val y = r.top + rnd.nextFloat() * r.height(); c.drawCircle(x, y, .9f + rnd.nextFloat() * .9f, if (k % 3 == 0) dark else lite) }
        c.restore()
        // 细金锁边 + 内侧一道极细的白线
        val i = rim / 2f
        c.drawRoundRect(RectF(r.left + i, r.top + i, r.right - i, r.bottom - i), radius - i, radius - i, a().apply { style = Paint.Style.STROKE; strokeWidth = rim
            shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(0xFFF6E3A8.toInt(), 0xFFC9A55E.toInt(), 0xFFE9CC86.toInt(), 0xFFB8924F.toInt()), floatArrayOf(0f, .4f, .7f, 1f), Shader.TileMode.CLAMP) })
        val j = rim * 1.6f
        c.drawRoundRect(RectF(r.left + j, r.top + j, r.right - j, r.bottom - j), radius - j, radius - j, a().apply { style = Paint.Style.STROKE; strokeWidth = rim * .35f; color = 0x66FFFFFF })
    }

    /** 圆形图标 */
    fun round(c: Canvas, icon: Icon, cx: Float, cy: Float, radius: Float, glow: Float = radius * .12f) {
        panel(c, RectF(cx - radius, cy - radius, cx + radius, cy + radius), radius, glow, (radius * .024f).coerceAtLeast(2f)); glyph(c, icon, cx, cy, radius * 1.08f)
    }

    fun text(size: Float, bold: Boolean = false, color: Int = INK, align: Paint.Align = Paint.Align.CENTER) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = align; typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL); this.color = color; textSize = size }

    /** 按提示文字里的关键词选图标 */
    fun iconFor(s: String): Icon = when {
        "抛" in s -> Icon.TOSS; "轻轻" in s -> Icon.PLACE; "挥" in s -> Icon.WAVE; "外推" in s -> Icon.PUSH; "交替" in s -> Icon.PADDLE
        "漩涡" in s || "房间里" in s -> Icon.VORTEX; "坐船" in s || "上船" in s -> Icon.BOAT; "小船" in s -> Icon.OAR; "游" in s -> Icon.SWIM
        "捏" in s -> Icon.PINCH; else -> Icon.FLOWER
    }

    /** 调试：files/icons 存在时，把所有图标和提示牌按实际画法存成 PNG（tools/export_icons.sh 用） */
    fun export(ctx: Context, extra: Map<String, Bitmap>) {
        val dir = File(ctx.getExternalFilesDir(null), "icons_out").also { it.mkdirs() }
        fun save(n: String, b: Bitmap) = File(dir, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (i in Icon.values()) save("icon_" + i.name.lowercase(), Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).also { round(Canvas(it), i, 256f, 256f, 216f) })
        for ((n, b) in extra) save(n, b)
        File(dir, "done").writeText("ok"); android.util.Log.i("Glass", "icons exported to $dir")
    }
}
