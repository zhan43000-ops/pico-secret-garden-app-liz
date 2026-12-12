package com.example.secretgarden.scenes.garden

import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 划水行走：双手在身前交替（或一起）划动就向前走，划得快走得快，停手就停；方向 = 眼睛看的方向。
 * 用的是头显追踪的手部关节，换算到以头为中心的第一视角（前后、上下）。
 * 判定：两只手都在身前区域内来回划，1.6 秒内合计换向 ≥ 3 次，且左右手都换过向。单手挥动、伸手指点、拿东西都不会触发。
 * 避开 PICO 手势：
 *  - 捏合（点击 / 拖动 / 抓取）时不算划水，松开后再等 0.4 秒；
 *  - 手停住且掌心正对着脸时不算（系统的 Home 手势：看着掌心再捏合）。
 * 另外提供"捏住"的位置，用来直接伸手抓起身边的垃圾。
 */
class HandWalk {
    private val tracker = HandTrackingProvider()
    private var started = false
    suspend fun start() { runCatching { tracker.start(); started = true }.onFailure { Log.e(TAG, "hand tracking failed", it) }; Log.i(TAG, "started=$started") }

    private class Hand {
        var af = 0f; var au = 0f; var has = false           // 拖尾锚点（头部坐标：前、上）
        var mf = 0f; var mu = 0f                             // 上次换向时的划动方向
        var lf = 0f; var lu = 0f; var speed = 0f
        val marks = ArrayDeque<Long>()
        var blockedUntil = 0L; var pinching = false; var why = "-"; var seen = 0L
        var still = 0f
        fun reset() { has = false; speed = 0f; marks.clear(); mf = 0f; mu = 0f }
    }
    private val left = Hand(); private val right = Hand()
    /** 0..1 的行走力度（已平滑） */
    var power = 0f; private set
    /** 刚刚捏合的位置（世界坐标），取走后清空 */
    private var grab: Vector3? = null
    fun takeGrab(): Vector3? = grab.also { grab = null }
    private var wasActive = false
    private var logT = 0L

    private fun sub(a: Vector3, b: Vector3) = Vector3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun dot(a: Vector3, b: Vector3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun len(a: Vector3) = sqrt(dot(a, a))

    private fun track(h: Hand, p: HandPose?, isLeft: Boolean, head: Vector3, yaw: Float, now: Long, dt: Float) {
        while (h.marks.isNotEmpty() && now - h.marks.first() > WINDOW) h.marks.removeFirst()
        // 第一视角：手划到低处会短暂离开摄像头视野，半秒内接得上就不清零
        if (p == null) { h.pinching = false; h.why = "lost"; if (now - h.seen > 500) h.reset(); return }
        h.why = "ok"
        fun j(i: HandJoint.Index) = p.joint(i).position
        val thumb = j(HandJoint.Index.THUMB_TIP); val index = j(HandJoint.Index.INDEX_TIP)
        val gap = len(sub(thumb, index))
        if (!h.pinching && gap < 0.018f) { h.pinching = true; grab = Vector3((thumb.x + index.x) / 2, (thumb.y + index.y) / 2, (thumb.z + index.z) / 2) }
        else if (h.pinching && gap > 0.035f) h.pinching = false
        if (h.pinching) h.blockedUntil = now + 400
        // 掌心法线：腕→食指根 × 腕→小指根（左右手镜像）
        val w = j(HandJoint.Index.WRIST); val a = sub(j(HandJoint.Index.INDEX_PROXIMAL), w); val b = sub(j(HandJoint.Index.LITTLE_PROXIMAL), w)
        var n = Vector3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
        if (isLeft) n = Vector3(-n.x, -n.y, -n.z)
        val palm = j(HandJoint.Index.PALM); val toHead = sub(head, palm)
        // 划水时掌心本来就大多朝着自己，所以只在手几乎停住、掌心正对着脸时才让给系统 Home 手势
        if (h.speed < 0.12f && dot(n, toHead) / (len(n) * len(toHead)).coerceAtLeast(1e-6f) > 0.8f) h.still += dt else h.still = 0f
        val d = sub(palm, head)
        val f = -sin(yaw) * d.x - cos(yaw) * d.z; val u = d.y
        if (now < h.blockedUntil || f < 0.03f || f > 0.8f || u < -0.8f || u > 0.3f) { h.why = if (now < h.blockedUntil) "pinch" else "zone f=%.2f u=%.2f".format(f, u); h.reset(); return }
        if (!h.has) { h.has = true; h.af = f; h.au = u; h.lf = f; h.lu = u; h.seen = now; return }
        if (now - h.seen > 120) { h.af += f - h.lf; h.au += u - h.lu; h.lf = f; h.lu = u }     // 追踪刚恢复：位置跳变不算划动
        h.seen = now
        val v = hypot(f - h.lf, u - h.lu) / dt.coerceAtLeast(0.004f); h.lf = f; h.lu = u
        if (v < 5f) h.speed += (v - h.speed) * (dt * 5f).coerceAtMost(1f)
        if (h.still > 0.4f) { h.why = "palm"; return }
        val df = f - h.af; val du = u - h.au; val l = hypot(df, du)
        if (l > STROKE) {
            val x = df / l; val y = du / l
            h.af = f - x * STROKE; h.au = u - y * STROKE
            if (h.mf == 0f && h.mu == 0f) { h.mf = x; h.mu = y }
            else if (x * h.mf + y * h.mu < -0.3f) { h.mf = x; h.mu = y; h.marks.addLast(now) }
        }
    }

    /** 每帧调用；返回当前力度 0..1 */
    fun update(head: Vector3, yaw: Float, now: Long, dt: Float): Float {
        if (!started) return 0f
        val d = runCatching { tracker.latestData }.getOrNull()
        track(left, d?.left, true, head, yaw, now, dt); track(right, d?.right, false, head, yaw, now, dt)
        val last = maxOf(left.marks.lastOrNull() ?: 0L, right.marks.lastOrNull() ?: 0L)
        val enough = left.marks.isNotEmpty() && right.marks.isNotEmpty() && left.marks.size + right.marks.size >= 3
        // 一旦走起来，只要还在划就继续，不要求每一下都完整
        val active = enough || (wasActive && now - last < 900 && left.marks.size + right.marks.size >= 1)
        val want = if (active) (0.35f + (left.speed + right.speed) * 0.5f * 0.75f).coerceIn(0.4f, 1f) else 0f
        power += (want - power) * (dt * (if (want > power) 4f else 5f)).coerceAtMost(1f)
        if (power < 0.02f && want == 0f) power = 0f
        if (active != wasActive || (active && now - logT > 1000)) { logT = now
            Log.i(TAG, "paddle active=$active power=%.2f marks=%d/%d speed=%.2f/%.2f".format(power, left.marks.size, right.marks.size, left.speed, right.speed)) }
        else if (now - logT > 2000 && (left.why != "lost" || right.why != "lost")) { logT = now
            Log.i(TAG, "idle L=${left.why} %.2f m/s marks=%d  R=${right.why} %.2f m/s marks=%d".format(left.speed, left.marks.size, right.speed, right.marks.size)) }
        wasActive = active
        return power
    }

    private companion object { const val TAG = "HandWalk"; const val STROKE = 0.035f; const val WINDOW = 1600L }
}
