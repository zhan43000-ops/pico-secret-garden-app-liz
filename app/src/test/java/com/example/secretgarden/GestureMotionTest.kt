package com.example.secretgarden

import com.example.secretgarden.scenes.garden.GestureMotion
import com.example.secretgarden.scenes.garden.HandModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 章节手势演示：手模能读出来；四个动作整个周期里手的数量对、没有 NaN、都在格子附近 */
class GestureMotionTest {
    private val model = HandModel(File("src/main/assets/hints/hand.bin").readBytes())

    @Test fun modelLoads() {
        assertEquals(4933, model.nv); assertEquals(29472, model.idx.size); assertTrue(model.idx.all { it in 0 until model.nv })
        assertEquals(listOf(3, 1, 3, 3), listOf("Open", "Flat", "Pinch", "Grab").map { model.poses.getValue(it).size })
    }

    @Test fun everyGestureStaysInItsCell() {
        val m = GestureMotion(model)
        for (g in 0..3) {
            var t = 0f
            while (t < GestureMotion.period(g)) {
                m.frame(g, t, true)
                assertEquals("gesture $g hands", if (g < 2) 2 else 1, m.hands)
                val n = m.hands * m.nv
                for (k in 0 until n * 3) { val v = m.pos[k]; assertTrue("g$g t=$t NaN", v.isFinite()); assertTrue("g$g t=$t out of cell $v", kotlin.math.abs(v) < .25f) }
                for (k in 0 until n * 4) assertTrue(m.col[k].isFinite())
                assertTrue(m.dots.n > 0)
                if (g >= 2) assertTrue("g$g flowers", m.heads.n > 0)
                t += .1f
            }
        }
    }
}
