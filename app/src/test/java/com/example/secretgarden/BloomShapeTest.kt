package com.example.secretgarden

import com.example.secretgarden.scenes.garden.BloomOut
import com.example.secretgarden.scenes.garden.BloomShape
import com.example.secretgarden.scenes.garden.BloomSpecies
import com.example.secretgarden.scenes.garden.bloomNormals
import com.example.secretgarden.scenes.reality.VertBuf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 花园开花：每一种花在整个时间轴上点数不变、没有 NaN、索引不越界，长成后的高度合理 */
class BloomShapeTest {
    @Test fun everySpeciesBuildsStableMeshOverTimeline() {
        for ((i, sp) in BloomSpecies.all.withIndex()) {
            val shape = BloomShape(sp, 100 + i * 13); shape.toUser = floatArrayOf(.6f, 0f, .8f)
            val o = BloomOut(); shape.build(o, 0f)
            val n = o.n; val ix = o.ix.toIntArray(); assertTrue(n > 500); assertTrue(ix.all { it in 0 until n })
            val b = VertBuf(n); o.buf = b; o.first = false
            var top = 0f
            for (t in listOf(0f, .3f, 1f, 2f, 2.7f, 3.3f, 3.8f, 4.5f, 5.3f, 6.5f, 7.5f, 99f)) {
                shape.build(o, t); assertEquals("species $i t=$t vertex count", n, o.n)
                bloomNormals(b, n, ix)
                assertTrue("species $i t=$t NaN", b.p.all { it.isFinite() } && b.m.all { it.isFinite() } && b.c.all { it in 0f..1f })
                top = (0 until n).maxOf { b.p[it * 3 + 1] }
            }
            assertTrue("species $i top=$top", top > sp.stem * .85f && top < sp.stem * 1.6f)
        }
    }
}
