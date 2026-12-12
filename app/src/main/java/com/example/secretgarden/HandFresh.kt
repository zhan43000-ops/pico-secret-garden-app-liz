package com.example.secretgarden

import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose

/**
 * 手离开追踪范围后，系统仍会一直返回最后一次的手部数据（不为 null）。
 * 真实的手每帧都有细微抖动，读数完全不变超过 [HOLD] 毫秒就当作没有追踪到。每只手各用一个实例。
 */
internal class HandFresh {
    private companion object { const val HOLD = 250L; const val STILL = 0.00002f }
    private var p: Vector3? = null; private var q: Vector3? = null; private var t = 0L
    var stale = false; private set

    fun check(h: HandPose?): HandPose? {
        if (h == null) { stale = true; return null }
        val now = android.os.SystemClock.uptimeMillis(); val a = h.joint(HandJoint.Index.PALM).position; val b = h.joint(HandJoint.Index.INDEX_TIP).position; val p0 = p; val q0 = q
        if (p0 == null || q0 == null || Geo.len(Geo.sub(a, p0)) > STILL || Geo.len(Geo.sub(b, q0)) > STILL) { p = Vector3(a.x, a.y, a.z); q = Vector3(b.x, b.y, b.z); t = now }
        stale = now - t > HOLD
        return if (stale) null else h
    }
}
