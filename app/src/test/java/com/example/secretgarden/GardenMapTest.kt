package com.example.secretgarden

import com.example.secretgarden.scenes.garden.GardenMap
import org.junit.Assert.assertEquals
import org.junit.Test

/** 地图投影：花园坐标（Blender x, y）→ 地图像素，与交接包 manifest 的起点、金点对得上 */
class GardenMapTest {
    @Test fun projection() {
        // 路线起点 (4.7465, 0.9003) ↔ manifest 白箭头初始锚点 (258, 569)
        assertEquals(258f, GardenMap.mapU(4.7465f), 2f); assertEquals(569f, GardenMap.mapV(0.9003f), 2f)
        // T2 碰撞体中心 x=13.790, y=5.297 ↔ 金点 (566.9, 419.9)
        assertEquals(566.9f, GardenMap.mapU(13.7904f), 1f); assertEquals(419.9f, GardenMap.mapV(5.2966f), 1f)
    }
}
