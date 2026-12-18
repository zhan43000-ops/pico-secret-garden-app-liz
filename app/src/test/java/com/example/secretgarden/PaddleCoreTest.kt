package com.example.secretgarden

import com.example.secretgarden.scenes.garden.PaddleCore
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class PaddleCoreTest {
    private val w = 2 * PI.toFloat()
    private fun stroke(hz: Float, amp: Float, phase: Float, out: Float): (Float) -> PaddleCore.Sample? =
        { t -> PaddleCore.Sample(.35f + amp * .8f * cos(w * hz * t + phase), -.35f + amp * sin(w * hz * t + phase), out) }
    private val rest: (Float) -> PaddleCore.Sample? = { t -> PaddleCore.Sample(.3f + .001f * sin(t * 40), -.45f, -.1f) }
    private val gone: (Float) -> PaddleCore.Sample? = { null }

    /** 各模式占后 3 秒的比例 */
    private fun run(l: (Float) -> PaddleCore.Sample?, r: (Float) -> PaddleCore.Sample?, secs: Float = 5f): Map<String, Float> {
        val c = PaddleCore(); val dt = .011f; val m = HashMap<String, Float>(); var t = 0f
        while (t < secs) { t += dt; c.update(l(t), r(t), false, false, 10_000 + (t * 1000).toLong(), dt); if (t > secs - 3) m[c.mode] = (m[c.mode] ?: 0f) + dt / 3 }
        println(m); return m
    }
    private fun Map<String, Float>.mostly(k: String, v: Float = .9f) = assertTrue("$k: $this", (this[k] ?: 0f) > v)

    @Test fun forward() { for (hz in listOf(.6f, 1f, 1.6f)) run(stroke(hz, .07f, 0f, -.3f), stroke(hz, .07f, PI.toFloat(), -.3f)).mostly("walk") }
    @Test fun forwardBothTogether() = run(stroke(1f, .07f, 0f, 0f), stroke(1f, .07f, 0f, 0f)).mostly("walk")
    @Test fun backward() = run(stroke(1f, .07f, 0f, .85f), stroke(1f, .07f, PI.toFloat(), .85f)).mostly("back")
    @Test fun leftTurn() { run(stroke(1f, .07f, 0f, -.2f), rest).mostly("left"); run(stroke(1f, .07f, 0f, -.2f), gone).mostly("left") }
    @Test fun rightTurn() { run(rest, stroke(1f, .07f, 0f, -.2f)).mostly("right"); run(gone, stroke(1f, .07f, 0f, -.2f)).mostly("right") }
    /** 双手向前推出、掌心朝前、停住：后退；手收回到身前就停 */
    @Test fun pushHoldBack() { val push: (Float) -> PaddleCore.Sample? = { t -> PaddleCore.Sample(.48f + .002f * sin(t * 30), -.25f, .8f) }; run(push, push).mostly("back", .85f) }
    @Test fun pushReleaseStops() { val p: (Float) -> PaddleCore.Sample? = { t -> if (t < 2f) PaddleCore.Sample(.48f, -.25f, .8f) else PaddleCore.Sample(.25f, -.4f, .8f) }; run(p, p).mostly("idle", .95f) }
    /** 后退划水时一只手掌心只翻到 0.3：也要能后退 */
    @Test fun backwardOneHandLessOut() = run(stroke(1f, .07f, 0f, .7f), stroke(1f, .07f, PI.toFloat(), .3f)).mostly("back")
    @Test fun still() = run(rest, rest).mostly("idle", .99f)
    @Test fun reachOnce() = run(rest, { t -> PaddleCore.Sample(.3f + .2f * (t - 2).coerceIn(0f, 1f) - .2f * (t - 3.5f).coerceIn(0f, 1f), -.35f, 0f) }).mostly("idle", .99f)
    /** 双手划时一只手每秒丢 0.3 秒：不该变成转弯 */
    @Test fun dropouts() { val s = stroke(1f, .07f, 0f, -.3f); val m = run({ t -> if (t % 1f < .3f) null else s(t) }, stroke(1f, .07f, PI.toFloat(), -.3f)); m.mostly("walk", .8f); assertTrue(m["right"] == null && m["left"] == null) }
    /** 快速前划时掌心每秒翻出 0.3 秒：不该变成后退 */
    @Test fun palmFlicks() { val a = stroke(1.6f, .09f, 0f, 0f); val b = stroke(1.6f, .09f, PI.toFloat(), 0f); fun o(t: Float) = if (t % 1f < .3f) .9f else -.2f
        val m = run({ t -> a(t)!!.let { PaddleCore.Sample(it.f, it.u, o(t)) } }, { t -> b(t)!!.let { PaddleCore.Sample(it.f, it.u, o(t)) } }); m.mostly("walk"); assertTrue(m["back"] == null) }
}
