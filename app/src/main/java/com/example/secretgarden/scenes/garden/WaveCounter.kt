package com.example.secretgarden.scenes.garden

import kotlin.math.abs

/**
 * 摆手识别（"再逛逛"）：张开的手举在身前左右来回摆。每摆一下（横移 5 cm 以上、最快超过 0.2 m/s，
 * 以换方向或停住为一下的结束）进度加 0.34，三下就满；不摆时每秒退回 0.3。
 */
class WaveCounter {
    var value = 0f; private set
    private var x = Float.NaN; private var dir = 0f; private var run = 0f; private var peak = 0f

    /** [ok]：这一帧手是张开、举起的；[lat]：手相对头部向右的横向位置（米） */
    fun step(ok: Boolean, lat: Float, dt: Float) {
        value = (value - dt * 0.3f).coerceAtLeast(0f)
        if (!ok || dt <= 0f) { x = Float.NaN; run = 0f; peak = 0f; dir = 0f; return }
        if (x.isNaN()) { x = lat; return }
        val dx = lat - x; x = lat; val v = abs(dx) / dt
        if (abs(dx) > 0.002f && dx * dir < 0f) { count(); dir = if (dx > 0f) 1f else -1f }       // 换方向 = 摆完一下
        else if (dir == 0f && abs(dx) > 0.002f) dir = if (dx > 0f) 1f else -1f
        run += dx; peak = maxOf(peak, v)
        if (v < 0.04f && abs(run) >= 0.05f) count()                                              // 摆到头停住也算一下
    }

    private fun count() { if (abs(run) >= 0.05f && peak > 0.2f) value = (value + 0.34f).coerceAtMost(1f); run = 0f; peak = 0f }
}
