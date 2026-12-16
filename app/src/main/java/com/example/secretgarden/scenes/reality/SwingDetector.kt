package com.example.secretgarden.scenes.reality

import kotlin.math.sqrt

/**
 * 右手甩花束 → 撒花。看的是**花束顶端**的速度，不是掌心：甩整束花多半是手腕一抖，掌心几乎不动、花头却甩得很快。
 *  - 追踪偶尔丢一两帧（快速挥动时常见）不清零，丢超过 [GAP] 秒才重来；
 *  - 单帧跳得离谱（> [JUMP] m/s）当作追踪跳变，不算；
 *  - 快过 [FAST] m/s 持续 [HOLD] 秒以上，在甩动结束（慢下来）或甩够 [LONG] 秒时出手一次，
 *    出手速度取这一甩里最快的那一刻；之后冷却 [COOL] 秒。
 * 纯计算，不依赖 SDK，便于单元测试。
 */
internal class SwingDetector {
    companion object { const val FAST = 1.7f; const val HOLD = .03f; const val LONG = .16f; const val GAP = .12f; const val JUMP = 14f; const val COOL = .8f }
    private var px = 0f; private var py = 0f; private var pz = 0f; private var has = false; private var gap = 0f
    private var vx = 0f; private var vy = 0f; private var vz = 0f
    private var fast = 0f; private var wait = 0f; private var peak = 0f
    /** 出手速度（m/s，世界坐标），[step] 返回 true 时有效 */
    var outX = 0f; private set
    var outY = 0f; private set
    var outZ = 0f; private set
    /** 当前（平滑后）的顶端速度，日志用 */
    val speed get() = sqrt(vx * vx + vy * vy + vz * vz)

    /** [x]/[y]/[z]：本帧花束顶端位置；[seen] = false 表示这帧没追踪到手。返回 true = 这一帧出手 */
    fun step(seen: Boolean, x: Float, y: Float, z: Float, dt: Float): Boolean {
        wait -= dt
        if (!seen) { gap += dt; if (gap > GAP) reset(); return false }
        if (!has) { px = x; py = y; pz = z; has = true; gap = 0f; return false }
        val span = (gap + dt).coerceAtLeast(1e-4f); gap = 0f
        val ix = (x - px) / span; val iy = (y - py) / span; val iz = (z - pz) / span; px = x; py = y; pz = z
        if (sqrt(ix * ix + iy * iy + iz * iz) > JUMP) { fast = 0f; peak = 0f; return false }
        vx = vx * .4f + ix * .6f; vy = vy * .4f + iy * .6f; vz = vz * .4f + iz * .6f
        val s = speed
        if (s > FAST) {
            fast += span
            if (s > peak) { peak = s; outX = vx; outY = vy; outZ = vz }
            if (fast >= LONG) return fire()
            return false
        }
        val was = fast >= HOLD; fast = 0f
        if (was) return fire()
        peak = 0f; return false
    }

    private fun fire(): Boolean { val ok = wait <= 0f; fast = 0f; peak = 0f; if (ok) wait = COOL; return ok }
    private fun reset() { has = false; vx = 0f; vy = 0f; vz = 0f; fast = 0f; peak = 0f }
}
