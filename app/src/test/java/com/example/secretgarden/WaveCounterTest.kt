package com.example.secretgarden

import com.example.secretgarden.scenes.garden.WaveCounter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class WaveCounterTest {
    private val dt = 1f / 72f

    @Test fun threeSwingsFill() {
        val w = WaveCounter(); var t = 0f
        // 振幅 8 cm、每秒 1.5 个来回：约 1 秒摆满
        while (t < 1.2f) { w.step(true, 0.08f * sin(t * 1.5f * 6.2832f), dt); t += dt }
        assertTrue("value=${w.value}", w.value > 0.95f)
    }

    @Test fun jitterAndStillHandDoNothing() {
        val w = WaveCounter(); var t = 0f
        while (t < 3f) { w.step(true, 0.003f * sin(t * 40f), dt); t += dt }
        assertEquals(0f, w.value, 1e-6f)
    }

    @Test fun slowDriftDoesNotCount() {
        val w = WaveCounter(); var t = 0f
        while (t < 3f) { w.step(true, 0.04f * t, dt); t += dt }   // 0.04 m/s 慢慢移
        assertEquals(0f, w.value, 1e-6f)
    }
}
