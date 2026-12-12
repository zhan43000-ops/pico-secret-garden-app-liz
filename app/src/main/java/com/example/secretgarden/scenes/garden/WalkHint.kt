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

/** 花园出现后在眼前停留片刻的手势提示；开始划水后就淡出 */
class WalkHint(head: Vector3, yaw: Float) {
    private val mat = Geo.textured(bitmap(), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
    val entity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), 0.72f, 0.72f * 360f / 1440f), mat).also {
        Geo.pose(it, Vector3(head.x - sin(yaw) * 1.1f, head.y - 0.12f, head.z - cos(yaw) * 1.1f), Quat(Vector3(0f, 1f, 0f), yaw))
    }
    private var a = 0f; private var t = 0f; private var leaving = false
    /** 返回 false 表示已经消失，可以移除 */
    fun tick(dt: Float, walking: Boolean): Boolean {
        t += dt
        if ((walking && t > 2f) || t > 16f) leaving = true
        a = (a + (if (leaving) -dt else dt) / 0.9f).coerceIn(0f, 1f)
        mat.setOpacity(Geo.smooth(a))
        return !(leaving && a <= 0f)
    }

    private fun bitmap(): Bitmap {
        val w = 1440; val h = 360; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), 90f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C0C1A10.toInt() })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("serif", Typeface.NORMAL); color = -1 }
        p.textSize = 76f; c.drawText("双手在身前交替划水，向前走", w / 2f, 112f, p)
        p.textSize = 62f; c.drawText("看向哪里，就走向哪里　·　捏一下，拾起垃圾", w / 2f, 206f, p)
        p.textSize = 44f; p.alpha = 215; c.drawText("Paddle with both hands to walk · Look to steer · Pinch to pick up", w / 2f, 294f, p)
        return b
    }
}
