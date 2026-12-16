package com.example.secretgarden.scenes.garden

import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 划水行走：读取头显追踪的手部关节，换算到以头为中心的第一视角（前后、上下），交给 [PaddleCore] 判定
 * 前进 / 后退 / 左转 / 右转。避开 PICO 手势：
 *  - 捏合（点击 / 拖动 / 抓取）时不算划水，松开后再等 0.4 秒；
 *  - 手停住且掌心正对着脸时不算（系统的 Home 手势：看着掌心再捏合）。
 * 另外提供"捏住"的位置，用来直接伸手抓起身边的垃圾。
 */
class HandWalk {
    private val tracker = HandTrackingProvider()
    private var started = false
    fun stop() { started = false; runCatching { tracker.stop() } }
    suspend fun start() { runCatching { tracker.start(); started = true }.onFailure { Log.e(TAG, "hand tracking failed", it) }; Log.i(TAG, "started=$started") }

    private class State { var blockedUntil = 0L; var pinching = false; var still = 0f; var why = "-"
        val wave = WaveCounter() }
    private val ls = State(); private val rs = State()
    val core = PaddleCore()
    /** 刚刚捏合的位置（世界坐标），取走后清空 */
    private var grab: Vector3? = null
    fun takeGrab(): Vector3? = grab.also { grab = null }
    /** 双手掌心和食指尖（世界坐标），用来碰到、扫开眼前的提示牌 */
    val touch = ArrayList<Vector3>()
    /** 有一只手五指张开、掌心朝上停住了多久（秒） */
    var palmUp = 0f; private set
    /** 摆手进度 0..1：张开的手左右摆过三下（每下横移 5 cm 以上）就满；不摆会慢慢退回 */
    var wave = 0f; private set
    private var upNow = false
    private var lastMode = ""; private var logT = 0L
    /** 地图用的单手状态（世界坐标）：0 左手、1 右手 */
    class Pose { var seen = false; var palm = Vector3(0f, 0f, 0f); var normal = Vector3(0f, 1f, 0f); var flat = false; var fist = false; var pinch = false; var grip = Vector3(0f, 0f, 0f) }
    val pose = arrayOf(Pose(), Pose())

    private fun sub(a: Vector3, b: Vector3) = Vector3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun dot(a: Vector3, b: Vector3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun len(a: Vector3) = sqrt(dot(a, a))

    private fun sample(st: State, h: PaddleCore.Hand, p: HandPose?, isLeft: Boolean, head: Vector3, yaw: Float, now: Long, dt: Float): PaddleCore.Sample? {
        val ps = pose[if (isLeft) 0 else 1]
        if (p == null) { st.pinching = false; st.why = "lost"; ps.seen = false; ps.flat = false; ps.fist = false; ps.pinch = false; return null }
        st.why = "ok"
        fun j(i: HandJoint.Index) = p.joint(i).position
        val thumb = j(HandJoint.Index.THUMB_TIP); val index = j(HandJoint.Index.INDEX_TIP)
        val gap = len(sub(thumb, index))
        if (!st.pinching && gap < 0.018f) { st.pinching = true; grab = Vector3((thumb.x + index.x) / 2, (thumb.y + index.y) / 2, (thumb.z + index.z) / 2) }
        else if (st.pinching && gap > 0.035f) st.pinching = false
        if (st.pinching) { st.blockedUntil = now + 400; st.why = "pinch" }
        // 掌心法线：腕→食指根 × 腕→小指根（左右手镜像）
        val w = j(HandJoint.Index.WRIST); val a = sub(j(HandJoint.Index.INDEX_PROXIMAL), w); val b = sub(j(HandJoint.Index.LITTLE_PROXIMAL), w)
        var n = Vector3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
        if (isLeft) n = Vector3(-n.x, -n.y, -n.z)
        val nl = len(n).coerceAtLeast(1e-6f)
        touch += j(HandJoint.Index.PALM); touch += index
        fun open(tip: HandJoint.Index, base: HandJoint.Index) = len(sub(j(tip), w)) > 1.45f * len(sub(j(base), w))
        if (!st.pinching && gap > 0.05f && n.y / nl > 0.72f && h.speed < 0.25f && open(HandJoint.Index.INDEX_TIP, HandJoint.Index.INDEX_PROXIMAL) &&
            open(HandJoint.Index.MIDDLE_TIP, HandJoint.Index.MIDDLE_PROXIMAL) && open(HandJoint.Index.RING_TIP, HandJoint.Index.RING_PROXIMAL)) upNow = true
        // 地图：手掌摊平（掌心朝上或朝向自己、四指伸直）、握拳（三指指尖收回到指根以内）、捏合
        fun curled(tip: HandJoint.Index, base: HandJoint.Index) = len(sub(j(tip), w)) < 1.12f * len(sub(j(base), w))
        ps.seen = true; ps.palm = j(HandJoint.Index.PALM); ps.normal = Vector3(n.x / nl, n.y / nl, n.z / nl); ps.pinch = st.pinching
        ps.grip = Vector3((thumb.x + index.x) / 2, (thumb.y + index.y) / 2, (thumb.z + index.z) / 2)
        ps.flat = !st.pinching && gap > 0.045f && n.y / nl > 0.55f && open(HandJoint.Index.INDEX_TIP, HandJoint.Index.INDEX_PROXIMAL) &&
            open(HandJoint.Index.MIDDLE_TIP, HandJoint.Index.MIDDLE_PROXIMAL) && open(HandJoint.Index.RING_TIP, HandJoint.Index.RING_PROXIMAL)
        ps.fist = curled(HandJoint.Index.INDEX_TIP, HandJoint.Index.INDEX_PROXIMAL) && curled(HandJoint.Index.MIDDLE_TIP, HandJoint.Index.MIDDLE_PROXIMAL) &&
            curled(HandJoint.Index.RING_TIP, HandJoint.Index.RING_PROXIMAL)
        val palm = j(HandJoint.Index.PALM); val toHead = sub(head, palm)
        st.wave.step(!st.pinching && gap > 0.045f && open(HandJoint.Index.INDEX_TIP, HandJoint.Index.INDEX_PROXIMAL) &&
            open(HandJoint.Index.MIDDLE_TIP, HandJoint.Index.MIDDLE_PROXIMAL) && open(HandJoint.Index.RING_TIP, HandJoint.Index.RING_PROXIMAL) && palm.y > head.y - 0.45f,
            (palm.x - head.x) * cos(yaw) - (palm.z - head.z) * sin(yaw), dt)
        if (h.speed < 0.12f && dot(n, toHead) / (nl * len(toHead)).coerceAtLeast(1e-6f) > 0.8f) st.still += dt else st.still = 0f
        if (st.still > 0.4f) { st.why = "palm"; st.blockedUntil = maxOf(st.blockedUntil, now + 100) }
        val d = sub(palm, head)
        val f = -sin(yaw) * d.x - cos(yaw) * d.z; val u = d.y
        if (f < 0.03f || f > 0.8f || u < -0.8f || u > 0.3f) { st.why = "zone"; return null }     // 手垂在身侧 = 没在划
        return PaddleCore.Sample(f, u, (-sin(yaw) * n.x - cos(yaw) * n.z) / nl)
    }

    /** 每帧调用，结果在 [core] 的 power / turn */
    fun update(head: Vector3, yaw: Float, now: Long, dt: Float) {
        if (!started) return
        touch.clear(); upNow = false
        val d = runCatching { tracker.latestData }.getOrNull()
        val l = sample(ls, core.left, d?.left, true, head, yaw, now, dt); val r = sample(rs, core.right, d?.right, false, head, yaw, now, dt)
        palmUp = if (upNow) palmUp + dt else (palmUp - dt * 3f).coerceAtLeast(0f)
        if (d?.left == null) ls.wave.step(false, 0f, dt); if (d?.right == null) rs.wave.step(false, 0f, dt)
        wave = maxOf(ls.wave.value, rs.wave.value)
        core.update(l, r, now < ls.blockedUntil, now < rs.blockedUntil, now, dt)
        if (core.mode != lastMode || now - logT > (if (core.mode == "idle") 4000 else 1000)) {
            if (core.mode != "idle" || lastMode != "idle" || ls.why != "lost" || rs.why != "lost")
                Log.i(TAG, "${core.mode} power=%.2f turn=%.2f marks=%d/%d speed=%.2f/%.2f palmOut=%.2f/%.2f L=${ls.why} R=${rs.why}".format(core.power, core.turn,
                    core.left.marks.size, core.right.marks.size, core.left.speed, core.right.speed, core.left.out, core.right.out))
            lastMode = core.mode; logT = now
        }
    }

    private companion object { const val TAG = "HandWalk" }
}
