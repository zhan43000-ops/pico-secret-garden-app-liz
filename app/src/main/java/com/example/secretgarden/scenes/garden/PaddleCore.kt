package com.example.secretgarden.scenes.garden

import kotlin.math.hypot

/**
 * 划水判定（纯计算，不依赖引擎，见 PaddleCoreTest）。输入是每只手在头部坐标里的位置（前、上）和掌心朝前的程度：
 *  - 双手交替（或一起）划          -> 前进
 *  - 双手划、掌心朝外（推开的样子）-> 后退
 *  - 双手向前伸直、掌心朝前、停住不动（"推开"的姿势保持住）-> 后退（真机上划着推太难，保持姿势更容易）
 *  - 只有一只手在划，另一只手停着  -> 朝那一侧转
 */
class PaddleCore {
    /** [palmOut]：掌心法线的朝前分量，1 = 掌心正对前方，-1 = 正对自己 */
    class Sample(val f: Float, val u: Float, val palmOut: Float)

    class Hand {
        var af = 0f; var au = 0f; var has = false        // 拖尾锚点
        var mf = 0f; var mu = 0f                          // 上次换向时的划动方向
        var lf = 0f; var lu = 0f; var speed = 0f; var out = 0f
        val marks = ArrayDeque<Long>(); var seen = 0L; var half = false
        fun reset() { has = false; speed = 0f; marks.clear(); mf = 0f; mu = 0f }
    }
    val left = Hand(); val right = Hand()

    /** 行走力度，-1（后退）..1（前进），已平滑 */
    var power = 0f; private set
    /** 转向，-1（右）..1（左），已平滑 */
    var turn = 0f; private set
    var mode = "idle"; private set
    /** 累计划动次数：每划出完整的一下加一，用来给游泳 / 划船加速和配水声；[strokeSide] 1 左 -1 右 */
    var strokes = 0; private set
    var strokeSide = 0; private set
    private var back = false; private var outT = 0f; private var soloSince = 0L; private var soloSide = 0; private var pushT = 0f

    private fun track(h: Hand, s: Sample?, blocked: Boolean, now: Long, dt: Float) {
        while (h.marks.isNotEmpty() && now - h.marks.first() > WINDOW) h.marks.removeFirst()
        if (blocked) { h.reset(); return }
        if (s == null) { if (now - h.seen > 500) h.reset(); return }     // 手短暂离开视野，半秒内接得上就不清零
        if (!h.has) { h.has = true; h.af = s.f; h.au = s.u; h.lf = s.f; h.lu = s.u; h.seen = now; h.out = s.palmOut; return }
        if (now - h.seen > 120) { h.af += s.f - h.lf; h.au += s.u - h.lu; h.lf = s.f; h.lu = s.u }     // 追踪刚恢复：跳变不算划动
        h.seen = now
        h.out += (s.palmOut - h.out) * (dt * 4f).coerceAtMost(1f)
        val v = hypot(s.f - h.lf, s.u - h.lu) / dt.coerceAtLeast(0.004f); h.lf = s.f; h.lu = s.u
        if (v < 5f) h.speed += (v - h.speed) * (dt * 5f).coerceAtMost(1f)
        val df = s.f - h.af; val du = s.u - h.au; val l = hypot(df, du)
        if (l > STROKE) {
            val x = df / l; val y = du / l
            h.af = s.f - x * STROKE; h.au = s.u - y * STROKE
            if (h.mf == 0f && h.mu == 0f) { h.mf = x; h.mu = y }
            else if (x * h.mf + y * h.mu < -0.3f) { h.mf = x; h.mu = y; h.marks.addLast(now); h.half = !h.half; if (h.half) { strokes++; strokeSide = if (h === left) 1 else -1 } }
        }
    }

    /** 这只手"停着"：看得见且几乎不动，或者已经放下一会儿 */
    private fun resting(h: Hand, now: Long) = h.marks.isEmpty() && (if (now - h.seen < 120) h.speed < 0.15f else now - h.seen > 1000)

    fun update(l: Sample?, r: Sample?, lBlocked: Boolean, rBlocked: Boolean, now: Long, dt: Float) {
        track(left, l, lBlocked, now, dt); track(right, r, rBlocked, now, dt)
        val a = left.marks.size; val b = right.marks.size
        val last = maxOf(left.marks.lastOrNull() ?: 0L, right.marks.lastOrNull() ?: 0L)
        val walking = mode == "walk" || mode == "back"
        // 单手：一只手连续划、另一只停着，持续 0.25 秒才算，避免双手划时偶尔丢一只手就误转
        val side = if (!lBlocked && !rBlocked) (if (a >= 2 && resting(right, now)) 1 else if (b >= 2 && resting(left, now)) -1 else 0) else 0
        if (side != soloSide) { soloSide = side; soloSince = now }
        val solo = side != 0 && now - soloSince > 250
        val both = (a > 0 && b > 0 && a + b >= 3) || (walking && now - last < 900 && a + b >= 1)
        // 双手向前推出并停住：两只手都看得见、伸到前方 PUSH_F 以外、掌心朝前、几乎不动，保持 0.3 秒就后退，手收回来就停
        val pushing = l != null && r != null && !lBlocked && !rBlocked && l.f > PUSH_F && r.f > PUSH_F && left.out > 0.45f && right.out > 0.45f && left.speed < 0.45f && right.speed < 0.45f
        pushT = if (pushing) pushT + dt else 0f
        if (pushT > 0.3f) { mode = "back"; back = true }
        else if (solo && now - last < 700) mode = if (side > 0) "left" else "right"
        else if (both && side == 0) {
            // 两只手都要掌心朝外；前进途中要持续 0.6 秒才改成后退，快速划水时掌心偶尔翻一下不算
            // 放宽：两只手都略朝外、平均明显朝外就算（真机上常有一只手只翻到 0.2~0.3）；前进中改后退要 0.45 秒
            val lo = minOf(left.out, right.out); val avg = (left.out + right.out) * 0.5f; val isOut = lo > 0.22f && avg > 0.4f
            outT = if (isOut) outT + dt else 0f
            if (!walking) back = isOut else if (back && avg < 0.15f) back = false else if (!back && outT > 0.45f) back = true
            mode = if (back) "back" else "walk"
        } else if (!(side != 0 && walking && now - last < 400)) mode = "idle"
        val sp = (left.speed + right.speed) * 0.5f
        val want = when (mode) { "walk" -> (0.35f + sp * 0.75f).coerceIn(0.4f, 1f); "back" -> if (pushT > 0.3f) -0.55f else -(0.3f + sp * 0.5f).coerceIn(0.35f, 0.7f); else -> 0f }
        val wantTurn = when (mode) { "left" -> (0.45f + left.speed * 0.6f).coerceAtMost(1f); "right" -> -(0.45f + right.speed * 0.6f).coerceAtMost(1f); else -> 0f }
        power += (want - power) * (dt * 4.5f).coerceAtMost(1f); if (want == 0f && power * power < 4e-4f) power = 0f
        turn += (wantTurn - turn) * (dt * 5f).coerceAtMost(1f); if (wantTurn == 0f && turn * turn < 4e-4f) turn = 0f
    }

    private companion object { const val STROKE = 0.035f; const val WINDOW = 1600L; const val PUSH_F = 0.40f }
}
