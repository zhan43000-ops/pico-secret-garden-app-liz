package com.example.secretgarden.scenes.subway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import com.example.secretgarden.scenes.subway.Geo.add
import com.example.secretgarden.scenes.subway.Geo.mul
import com.example.secretgarden.scenes.subway.Geo.sub
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 车窗反光里的自己（网页版 reflHead 着色器的原生近似）。
 * refl_head.png 为 7×3 转面图（列：偏航 0°,15°…90°；行：抬头 / 平视 / 低头）。
 * 按头显偏航/俯仰选图，偏航为负时用左右镜像的图；换图时两层交叉淡化 + 轻缩放。
 * 网页里的球面变形（hwarp）在这里省略。
 */
internal class ReflectionHead(ctx: Context, eye: Vector3, curve: (Float, Float) -> Vector3) {
    companion object {
        // 网页常量：头像在全景图里的位置（像素）与缩放，q 坐标 0..300 为一格
        private const val HTX = 829.1f
        private const val HTY = 398.4f
        private const val HTS = 0.88f
        private const val COLS = 7
        private const val ROWS = 3
    }

    val entity = Entity()
    private val tex: Array<TextureResource>   // [mirror][row][col] 展平
    private val layers: List<Pair<Entity, UnlitMaterial>>
    private var front = 0
    private var shown = -1
    private var fadeT = 1f
    private var pulse = 1f
    // 二阶阻尼（同网页 k=55）
    private var y = 0f; private var vy = 0f; private var p = 0f; private var vp = 0f

    init {
        val src = Geo.bitmap(ctx, "subway/refl_head.png")
        val tw = src.width / COLS; val th = src.height / ROWS
        val list = ArrayList<TextureResource>()
        for (m in 0..1) for (r in 0 until ROWS) for (c in 0 until COLS) {
            var tile = Bitmap.createBitmap(src, c * tw, r * th, tw, th)
            if (m == 1) tile = Bitmap.createBitmap(tile, 0, 0, tw, th, Matrix().apply { preScale(-1f, 1f) }, true)
            list += TextureResource.create(glass(tile))
        }
        tex = list.toTypedArray()

        // 面片贴着全景弧面，略微向眼睛靠近 1 cm；网格中心为实体原点，便于缩放
        val size = 300f * HTS
        val center = curve(HTX + size / 2f, HTY + size / 2f)
        val n = 8
        val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>()
        for (j in 0..n) for (i in 0..n) {
            val fu = i / n.toFloat(); val fv = j / n.toFloat()
            val c = curve(HTX + fu * size, HTY + (1f - fv) * size)          // j=0 在下方
            val toEye = Geo.len(c)
            val pulled = mul(c, (toEye - 0.01f) / toEye)
            pos += sub(pulled, center)
            uv += Vector2(fu, fv)
        }
        Geo.pose(entity, add(eye, center))
        layers = (0..1).map {
            val mat = Geo.textured(tile0(), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
            val e = ModelEntity(Geo.grid(pos, uv, n, n, "refl_head"), mat)
            entity.addChild(e)
            e to mat
        }
        show(index(0f, 0f), immediate = true)
    }

    private fun tile0() = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    /** 玻璃反光：去饱和一半、偏绿、压暗；底部 30 px 渐隐（网页同款） */
    private fun glass(b: Bitmap): Bitmap {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        for (j in 0 until h) {
            val qy = j * 300f / h
            val fade = ((292f - qy) / 30f).coerceIn(0f, 1f) * 0.93f
            for (i in 0 until w) {
                val c = px[j * w + i]
                val a = Color.alpha(c) / 255f
                val r = Color.red(c) / 255f; val g = Color.green(c) / 255f; val bl = Color.blue(c) / 255f
                val l = 0.299f * r + 0.587f * g + 0.114f * bl
                fun ch(v: Float, tint: Float, add: Float) = (((v + l) / 2f) * tint * 0.86f + add).coerceIn(0f, 1f)
                px[j * w + i] = Color.argb(
                    (a * fade * 255).roundToInt(),
                    (ch(r, 0.80f, 0.03f) * 255).roundToInt(), (ch(g, 0.93f, 0.06f) * 255).roundToInt(), (ch(bl, 0.84f, 0.045f) * 255).roundToInt(),
                )
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** yaw：向右转为正（度）；pitch：抬头为正（度）。与网页 hPose 一致。 */
    private fun index(yaw: Float, pitch: Float): Int {
        val c = (abs(yaw).coerceAtMost(90f) / 15f).roundToInt().coerceIn(0, COLS - 1)
        val r = (1f - pitch / 25f).coerceIn(0f, 2f).roundToInt().coerceIn(0, ROWS - 1)
        val m = if (yaw < 0f) 1 else 0
        return (m * ROWS + r) * COLS + c
    }

    private fun show(i: Int, immediate: Boolean = false) {
        if (i == shown) return
        shown = i
        front = 1 - front
        layers[front].second.setBaseColorTexture(tex[i])
        if (immediate) { layers[front].second.setOpacity(1f); layers[1 - front].second.setOpacity(0f); fadeT = 1f }
        else { fadeT = 0f; pulse = 0.965f }
    }

    /** 0..1：整体亮度/不透明度（进入第一章时和车厢一起变暗） */
    var fade = 1f

    /** 进入第一章时隐藏（整体淡出的透明排序会让它透过投影画面） */
    fun hide() {
        for ((e, _) in layers) e.components[com.pico.spatial.core.ecs.ModelComponent::class.java]?.isVisible = false
    }

    /** targetYaw/targetPitch：头显当前朝向（度） */
    fun tick(dt: Float, targetYaw: Float, targetPitch: Float) {
        val k = 55f; val c = 2f * sqrt(k)
        vy += (k * (targetYaw.coerceIn(-90f, 90f) - y) - c * vy) * dt; y += vy * dt
        vp += (k * (targetPitch.coerceIn(-42f, 30f) - p) - c * vp) * dt; p += vp * dt
        show(index(y, p))
        if (fadeT < 1f) fadeT = (fadeT + dt / 0.18f).coerceAtMost(1f)
        layers[front].second.setOpacity(fadeT * fade)
        layers[1 - front].second.setOpacity((1f - fadeT) * fade)
        pulse += (1f - pulse) * (dt * 10f).coerceAtMost(1f)
        Geo.tf(entity).setScaleVector(Vector3(pulse, pulse, pulse))
    }
}
