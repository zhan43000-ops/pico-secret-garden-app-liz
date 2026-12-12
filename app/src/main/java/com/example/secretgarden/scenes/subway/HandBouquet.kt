package com.example.secretgarden.scenes.subway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.secretgarden.scenes.subway.Geo.add
import com.example.secretgarden.scenes.subway.Geo.mul
import com.example.secretgarden.scenes.subway.Geo.sub
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 真实右手握着的粒子花束。点云 subway/bouquet.dat 由 tools/day_subway/bouquet.py 从用户画面里的花束采样
 * （float32×7：x 右、y 沿花茎向上、z 向观者，单位 m，原点 = 握点；rgb；类别）。
 * 花茎跟随拳头方向，花面始终朝向观者；粒子分快慢两组跟手，移动时花束会柔软地拖出一点尾迹；另有光点从花上飘起。
 * 没有手部追踪（模拟器、手离开视野）时，花束停在身前偏右的位置。
 */
internal class HandBouquet(ctx: Context) {
    class Frame(val grip: Vector3, val up: Vector3)

    private companion object { const val SPARK = 360 }
    private val data: FloatArray
    private val n: Int
    private val q: QuadParticles
    val entity get() = q.entity
    private val rnd: FloatArray
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    @Volatile private var ready = false
    var formed = false; private set
    private var t = 0f; private var logT = 0f
    private var start = Vector3(0f, 0f, 0f)
    private class Follow(var grip: Vector3, var up: Vector3)
    private val fast = Follow(Vector3(0f, 0f, 0f), Vector3(0f, 1f, 0f)); private val slow = Follow(Vector3(0f, 0f, 0f), Vector3(0f, 1f, 0f))
    private var lost = 9f; private var last: Frame? = null

    init {
        val b = ByteBuffer.wrap(ctx.assets.open("subway/bouquet.dat").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        data = FloatArray(b.remaining()).also { b.get(it) }; n = data.size / 7
        val s = 48
        val dot = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); dot.isPremultiplied = false
        dot.setPixels(IntArray(s * s) { i ->
            val x = (i % s + 0.5f) / s - 0.5f; val y = (i / s + 0.5f) / s - 0.5f
            Color.argb((Geo.smooth((0.5f - sqrt(x * x + y * y)) / 0.2f) * 255).toInt(), 255, 255, 255) }, 0, s, 0, 0, s, s)
        q = QuadParticles(n + SPARK, dot, BlendingMode.TRANSPARENT, Vector3(-2f, -1f, -2f), Vector3(2f, 3f, 2f), "hand_bouquet")
        val r = Random(9); rnd = FloatArray((n + SPARK) * 4) { r.nextFloat() }
        for (i in 0 until n) { q.r[i] = lin(data[i * 7 + 3]); q.g[i] = lin(data[i * 7 + 4]); q.b[i] = lin(data[i * 7 + 5]) }   // 顶点色按线性空间处理
        for (i in n until n + SPARK) { val w = rnd[i * 4]; q.r[i] = 1f; q.g[i] = 0.86f + 0.12f * w; q.b[i] = 0.62f + 0.3f * w }
    }

    private fun lin(c: Float) = Math.pow(c.toDouble(), 2.0).toFloat()

    /** 手对齐后开始：粒子从画中花的位置 [from] 散开再聚到手上 */
    fun form(from: Vector3) {
        formed = true; t = 0f; start = from
        for (f in listOf(fast, slow)) { f.grip = from; f.up = Vector3(0f, 1f, 0f) }
    }

    private fun unit(v: Vector3): Vector3 { val l = Geo.len(v); return if (l < 1e-5f) Vector3(0f, 1f, 0f) else mul(v, 1f / l) }
    private fun cross(a: Vector3, b: Vector3) = Vector3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)

    fun tick(dt: Float, time: Float, hand: Frame?, eye: Vector3) {
        t += dt
        if (hand != null) { last = hand; lost = 0f } else lost += dt
        val target = if (lost < 0.6f) last!! else Frame(Vector3(0.24f, eye.y - 0.27f + 0.004f * sin(time), -0.50f), unit(Vector3(0.10f, 1f, 0.06f)))
        for ((f, sp) in listOf(fast to 16f, slow to 6f)) {
            val k = (dt * (if (lost < 0.6f) sp else 3f)).coerceAtMost(1f)
            f.grip = add(f.grip, mul(sub(target.grip, f.grip), k)); f.up = unit(add(f.up, mul(sub(target.up, f.up), k)))
        }
        logT += dt; if (logT > 2f) { logT = 0f; Log.i("HandBouquet", "tracked=${hand != null} grip=${fast.grip} up=${fast.up}") }
        if (ready) { q.commit(); ready = false }
        if (busy) return
        busy = true
        val a = axes(fast, eye); val b = axes(slow, eye); val tt = t
        worker.execute { try { write(a, b, tt, time); q.prepare(); ready = true } catch (e: Throwable) { Log.e("HandBouquet", "update failed", e) } finally { busy = false } }
    }

    /** 握点、右、上、朝向观者 */
    private fun axes(f: Follow, eye: Vector3): FloatArray {
        var right = cross(f.up, sub(eye, f.grip)); if (Geo.len(right) < 0.02f) right = Vector3(1f, 0f, 0f); right = unit(right)
        val fwd = cross(right, f.up)
        return floatArrayOf(f.grip.x, f.grip.y, f.grip.z, right.x, right.y, right.z, f.up.x, f.up.y, f.up.z, fwd.x, fwd.y, fwd.z)
    }

    private fun write(a: FloatArray, b: FloatArray, t: Float, time: Float) {
        for (i in 0 until n + SPARK) {
            val r0 = rnd[i * 4]; val r1 = rnd[i * 4 + 1]; val r2 = rnd[i * 4 + 2]; val r3 = rnd[i * 4 + 3]
            val spark = i >= n; val s = (if (spark) ((i - n) * 131) % n else i) * 7
            var x = data[s]; var y = data[s + 1]; var z = data[s + 2]
            // 越靠花头越软：随手移动滞后更多，并随风轻摆
            val top = Geo.c01((y + 0.02f) / 0.28f); val lag = top * (0.35f + 0.65f * r2)
            x += sin(time * 1.3f + y * 9f) * 0.004f * top + sin(time * 2.1f + r0 * 40f) * 0.0009f
            y += sin(time * 1.7f + r1 * 40f) * 0.0009f
            var alpha = 1f; var size = 0.0030f + 0.0014f * r1
            if (spark) {
                val f0 = time * (0.10f + 0.12f * r1) + r3; val f = f0 - floor(f0)
                x += (r0 - 0.5f) * 0.10f * f + sin(time + r2 * 20f) * 0.012f * f; y += 0.02f + 0.14f * f; z += (r2 - 0.3f) * 0.08f * f
                alpha = Geo.smooth(f / 0.15f) * (1f - f) * 0.85f * Geo.smooth((t - 1.4f) / 1f); size = 0.0022f + 0.003f * r0
            } else {
                val e = Geo.easeInOut((t - 0.1f - r2 * 0.9f) / 1.3f); val m = 1f - e           // 散开 → 聚成花束
                x += ((r0 - 0.5f) * 0.5f + sin(r3 * 6.28f + e * 4f) * 0.05f) * m; y += ((r1 - 0.4f) * 0.5f) * m; z += (r3 * 0.25f) * m
                alpha = Geo.smooth(t / 0.5f) * (0.55f + 0.45f * e); size *= 1f + 0.8f * m
            }
            fun c(k: Int): Float {
                val u = a[k] + a[3 + k] * x + a[6 + k] * y + a[9 + k] * z; val v = b[k] + b[3 + k] * x + b[6 + k] * y + b[9 + k] * z
                return u + (v - u) * lag
            }
            q.x[i] = c(0); q.y[i] = c(1); q.z[i] = c(2); q.size[i] = size; q.a[i] = alpha
        }
    }
}
