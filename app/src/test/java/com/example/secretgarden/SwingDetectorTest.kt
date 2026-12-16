package com.example.secretgarden

import com.example.secretgarden.scenes.reality.SwingDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos

class SwingDetectorTest {
    private val dt = 1f / 72f

    /** 花束顶端沿 -Z（向前）甩出 [dist] 米，用时 [dur] 秒（余弦加速再减速），前后各静止一会；[drop] 里的帧号没追踪到。返回出手次数 */
    private fun flick(d: SwingDetector, dist: Float, dur: Float, drop: Set<Int> = emptySet(), lead: Float = .3f, tail: Float = .4f): Int {
        var n = 0; var t = 0f; var i = 0
        while (t < lead + dur + tail) {
            val k = ((t - lead) / dur).coerceIn(0f, 1f); val z = -dist * (1f - cos(PI.toFloat() * k)) / 2f
            if (d.step(i !in drop, 0f, 1.2f, z, dt)) n++
            t += dt; i++
        }
        return n
    }

    @Test fun wristFlickThrowsOnceForward() {
        val d = SwingDetector()
        assertEquals(1, flick(d, .30f, .15f))          // 峰值约 3.1 m/s：手腕一抖
        assertTrue("outZ=${d.outZ}", d.outZ < -2f); assertTrue(kotlin.math.abs(d.outX) < .1f)
    }

    @Test fun ordinaryMovesDoNotThrow() {
        assertEquals(0, flick(SwingDetector(), .40f, .8f))          // 抬手、伸手：约 0.8 m/s
        assertEquals(0, flick(SwingDetector(), .12f, .12f))         // 小幅抖一下：约 1.6 m/s
    }

    @Test fun trackingJumpIsIgnored() {
        val d = SwingDetector(); var n = 0
        for (i in 0 until 60) if (d.step(true, 0f, 1.2f, if (i == 30) -.3f else 0f, dt)) n++          // 单帧跳 30 cm 又跳回
        assertEquals(0, n)
    }

    @Test fun droppedFramesMidSwingStillThrow() {
        // 0.3 s 前导静止 ≈ 21 帧；甩动中间丢两帧
        assertEquals(1, flick(SwingDetector(), .30f, .15f, drop = setOf(24, 25)))
    }

    @Test fun cooldownBetweenFlicks() {
        val d = SwingDetector()
        assertEquals(1, flick(d, .30f, .15f, tail = .1f)); assertEquals(0, flick(d, .30f, .15f, lead = .05f, tail = .1f))          // 0.3 s 内再甩：冷却中
        assertEquals(1, flick(d, .30f, .15f, lead = .8f))
    }
}
