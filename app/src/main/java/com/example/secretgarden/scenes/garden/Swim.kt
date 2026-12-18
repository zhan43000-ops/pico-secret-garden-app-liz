package com.example.secretgarden.scenes.garden

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.secretgarden.audio.SoundEngine
import com.example.secretgarden.scenes.subway.Geo
import com.example.secretgarden.scenes.subway.QuadParticles
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * 游泳：从岸边 / 船上跳下 → 入水（水花、水下一瞬间变蓝变闷、气泡）→ 浮出水面，眼睛高出水面约 36 cm。
 * 每划一下给一次推力，然后在水里滑行减速，身体随划水和水波起伏；靠近岸边自动爬上岸。
 * 坐标同 BlockLoader：x / y 水平，z 高度；水面高度 [SURFACE] = 河面网格 -0.02 再压低 waterDrop。
 */
class Swim(private val content: SpatialViewContent, root: Entity) {
    private val surface = -0.02f - BlockLoader.waterDrop
    var active = false; private set
    var x = 0f; private set
    var y = 0f; private set
    /** 眼睛高度 */
    var eyeZ = 0f; private set
    private var vx = 0f; private var vy = 0f
    private var t = 0f; private var z0 = 0f; private var splashed = false; private var surfaced = false
    private var surge = 0f                     // 划水时身体往上抬一下
    private var climb = -1f; private var cx = 0f; private var cy = 0f; private var cz = 0f; private var fx = 0f; private var fy = 0f; private var fz = 0f
    private val rnd = Random(4)

    // 水花 / 水珠 / 气泡（面向观者）与水面波纹（平躺）
    private val ND = 150; private val NR = 14
    private val drops = QuadParticles(ND, dot(), BlendingMode.TRANSPARENT, Vector3(-6f, -6f, -6f), Vector3(6f, 6f, 6f), "swim_drops")
    private val dv = FloatArray(ND * 3); private val life = FloatArray(ND); private val span = FloatArray(ND) { 1f }; private val bub = BooleanArray(ND); private var nd = 0
    private val rings = QuadParticles(NR, ring(), BlendingMode.TRANSPARENT, Vector3(-60f, -60f, -1f), Vector3(60f, 60f, 1f), "swim_rings")
    private val rAge = FloatArray(NR) { 9f }; private val rMax = FloatArray(NR) { 1f }; private var nr = 0; private var ringT = 0f
    private val veilMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(0.05f, 0.30f, 0.32f, 1f)); setCullingMode(MaterialCullingMode.NONE); setDepthWrite(false); setDepthTest(false); setApplyToneMapping(false); setOpacity(0f) }
    private val veil = ModelEntity(MeshResource.createSphere(0.30f), veilMat)
    private var veilA = 0f; private var alive = false

    init {
        // 平躺：局部 (x, y) → 花园 (x, 水面, -y)
        Geo.pose(rings.entity, Vector3(0f, surface + 0.012f, 0f), Quat(Vector3(1f, 0f, 0f), -PI.toFloat() / 2)); root.addChild(rings.entity)
        content.addEntity(drops.entity); veil.enabled = false; content.addEntity(veil)
        drops.setVisible(false); rings.setVisible(false)
    }

    fun dive(px: Float, py: Float, eye: Float, dx: Float, dy: Float) {
        val l = hypot(dx, dy).coerceAtLeast(1e-5f)
        active = true; t = 0f; splashed = false; surfaced = false; climb = -1f; x = px; y = py; z0 = eye; eyeZ = eye; vx = dx / l * 1.7f; vy = dy / l * 1.7f; surge = 0f
        Log.i(TAG, "DIVE at x=%.2f y=%.2f".format(x, y))
    }

    /** 离开花园：收走直接加在 content 里的水花和水下罩子 */
    fun dispose() { stop(); content.removeEntity(drops.entity); content.removeEntity(veil) }

    fun stop() { active = false; SoundEngine.muffle = 0f }

    /** 一次划水的推力（方向为单位向量，[k] 负数为向后） */
    fun stroke(dx: Float, dy: Float, k: Float, side: Int) {
        if (!surfaced || climb >= 0f) return
        vx += dx * 0.65f * k; vy += dy * 0.65f * k          // 真机上划水推力偏弱：0.42 → 0.65，最高速 1.15 → 1.5 m/s
        val s = hypot(vx, vy); if (s > 1.5f) { vx *= 1.5f / s; vy *= 1.5f / s }
        surge = 1f
        SoundEngine.play("stroke", 0.9f, side * -0.5f)
        // 划水那一侧的手边溅起小水花和波纹
        val ox = x + dx * 0.45f - dy * 0.28f * side; val oy = y + dy * 0.45f + dx * 0.28f * side
        ripple(ox, oy, 0.7f); pendingSpray = side
    }
    fun push(dx: Float, dy: Float) { if (surfaced && climb < 0f) { vx += dx * 1.2f; vy += dy * 1.2f } }
    private var pendingSpray = 0

    private fun ripple(px: Float, py: Float, size: Float) { val i = nr; nr = (nr + 1) % NR; rAge[i] = 0f; rMax[i] = size; rings.x[i] = px; rings.y[i] = py; rings.z[i] = i * 0.0004f }
    private fun emit(px: Float, py: Float, pz: Float, sx: Float, sy: Float, sz: Float, size: Float, secs: Float, bubble: Boolean) {
        val i = nd; nd = (nd + 1) % ND; drops.x[i] = px; drops.y[i] = py; drops.z[i] = pz; dv[i * 3] = sx; dv[i * 3 + 1] = sy; dv[i * 3 + 2] = sz; drops.size[i] = size; life[i] = 0f; span[i] = secs; bub[i] = bubble
        drops.r[i] = 0.86f; drops.g[i] = 0.96f; drops.b[i] = 0.97f
    }

    private fun lookZ(a: Float, b: Float, k: Float) = a + (b - a) * Geo.smooth(k)

    /** [head]：头的真实位置（世界坐标），水花和水下罩子跟着它；[yaw]：朝向 */
    fun tick(dt: Float, head: Vector3, yaw: Float) {
        t += dt
        val float = surface + FLOAT          // 浮在水面时眼睛的高度
        if (climb >= 0f) {                    // 爬上岸
            climb += dt / 1.0f; val k = Geo.smooth(climb)
            x = fx + (cx - fx) * k; y = fy + (cy - fy) * k; eyeZ = fz + (cz - fz) * Geo.smooth(climb * 1.25f)
            if (climb >= 1f) { x = cx; y = cy; stop(); Log.i(TAG, "ASHORE at x=%.2f y=%.2f".format(x, y)) }
        } else {
            val jump = JUMP
            if (t < jump) eyeZ = z0 + 0.9f * t - (z0 + 0.9f * jump - surface) / (jump * jump) * t * t      // 跃起再落下，0.55 秒时眼睛到水面
            else if (t < 2.0f) {
                if (!splashed) { splashed = true; SoundEngine.play("splash", 1f); SoundEngine.play("under", 0.8f, 0f, 0.15f); SoundEngine.muffle = 1f; splashBurst(head, yaw); ripple(x, y, 2.6f); ripple(x + 0.1f, y, 1.6f) }
                val u = t - jump
                eyeZ = if (u < 0.35f) surface - 0.2f * Geo.smooth(u / 0.35f).let { 1f - (1f - it) * (1f - it) } else lookZ(surface - 0.2f, float, (u - 0.38f) / 0.8f)
                if (u < 0.8f && rnd.nextFloat() < dt * 34f) bubble(head, yaw)
                if (!surfaced && u > 0.75f) { surfaced = true; SoundEngine.muffle = 0f; SoundEngine.play("climb", 0.5f); ripple(x, y, 1.2f); Log.i(TAG, "SURFACE at x=%.2f y=%.2f".format(x, y)) }
            } else {
                surge *= exp(-dt * 2.6f)
                eyeZ += (float + 0.012f * sin(t * 1.7f) + 0.006f * sin(t * 2.9f) + 0.04f * surge - eyeZ) * (dt * 5f).coerceAtMost(1f)
            }
            val drag = exp(-dt * (if (surfaced) 0.95f else 1.3f)); vx *= drag; vy *= drag
            move(vx * dt, vy * dt)
            ringT += dt * (0.4f + hypot(vx, vy) * 1.6f); if (surfaced && ringT > 1f) { ringT = 0f; ripple(x - vx * 0.2f, y - vy * 0.2f, 0.9f) }
        }
        if (pendingSpray != 0) { val s = pendingSpray; pendingSpray = 0
            val rx = cos(yaw); val rz = -sin(yaw); val ax = -sin(yaw); val az = -cos(yaw)
            repeat(14) { val o = -s * (0.16f + rnd.nextFloat() * 0.16f); val f = 0.42f + rnd.nextFloat() * 0.2f
                emit(head.x + rx * o + ax * f, head.y - FLOAT, head.z + rz * o + az * f, rx * o * 1.5f + ax * rnd.nextFloat() * 0.7f, 0.5f + rnd.nextFloat() * 0.7f, rz * o * 1.5f + az * rnd.nextFloat() * 0.7f, 0.006f + rnd.nextFloat() * 0.010f, 0.6f, false) } }
        effects(dt, head)
    }

    /** 上岸 / 上船后让剩下的波纹和水珠播完 */
    fun idle(dt: Float) { if (alive) effects(dt, null) }

    private fun move(dx: Float, dy: Float) {
        val l = hypot(dx, dy); if (l < 1e-5f) return
        val nx = x + dx; val ny = y + dy
        if (!surfaced || (WalkMap.water(nx, ny) && WalkMap.water(nx + dx / l * 0.25f, ny + dy / l * 0.25f))) { x = nx.coerceIn(2.5f, 33f); y = ny.coerceIn(-2f, 20.5f); return }
        // 前方 1 米内有能站的地方 → 上岸
        if (t > 3.5f && hypot(vx, vy) > 0.15f) for (k in 3..10) { val px = x + dx / l * k * 0.1f; val py = y + dy / l * k * 0.1f
            if (WalkMap.walkable(px, py)) { val h = WalkMap.height(px, py) ?: continue; if (h > 1.2f) break
                climb = 0f; fx = x; fy = y; fz = eyeZ; cx = px; cy = py; cz = h + BlockLoader.eye; vx = 0f; vy = 0f; SoundEngine.play("climb", 1f); SoundEngine.play("step", 0.7f, 0f, 0.7f); return } }
        for (deg in intArrayOf(30, -30, 60, -60, 80, -80)) {           // 上不去的岸：贴着滑
            val a = Math.toRadians(deg.toDouble()); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat(); val ax = c * dx - s * dy; val ay = s * dx + c * dy
            if (WalkMap.water(x + ax, y + ay) && WalkMap.water(x + ax + ax / l * 0.2f, y + ay + ay / l * 0.2f)) { x += ax; y += ay; return }
        }
        if (!WalkMap.water(x, y)) { WalkMap.nearestWalkable(x, y, 3f)?.let { climb = 0f; fx = x; fy = y; fz = eyeZ; cx = it[0]; cy = it[1]; cz = it[2] + BlockLoader.eye }; return }
        vx *= 0.9f; vy *= 0.9f
    }

    private fun splashBurst(head: Vector3, yaw: Float) {
        repeat(90) { val a = rnd.nextFloat() * 6.2832f; val r = 0.25f + rnd.nextFloat() * 0.35f; val o = 0.5f + rnd.nextFloat() * 1.3f
            emit(head.x + cos(a) * r, head.y - 0.05f, head.z + sin(a) * r, cos(a) * o, 0.9f + rnd.nextFloat() * 1.9f, sin(a) * o, 0.008f + rnd.nextFloat() * 0.022f, 0.9f + rnd.nextFloat() * 0.4f, false) }
    }
    private fun bubble(head: Vector3, yaw: Float) {
        val a = yaw + (rnd.nextFloat() - 0.5f) * 1.6f; val r = 0.5f + rnd.nextFloat() * 0.7f
        emit(head.x - sin(a) * r, head.y - 0.45f + rnd.nextFloat() * 0.4f, head.z - cos(a) * r, 0f, 0.35f + rnd.nextFloat() * 0.35f, 0f, 0.006f + rnd.nextFloat() * 0.018f, 1.3f, true)
    }

    private fun effects(dt: Float, head: Vector3?) {
        var any = false
        for (i in 0 until ND) {
            if (life[i] >= span[i] || span[i] <= 0f) { drops.a[i] = 0f; continue }
            any = true; life[i] += dt; val k = life[i] / span[i]
            if (bub[i]) dv[i * 3] = 0.08f * sin(life[i] * 9f + i) else dv[i * 3 + 1] -= 5.2f * dt
            drops.x[i] += dv[i * 3] * dt; drops.y[i] += dv[i * 3 + 1] * dt; drops.z[i] += dv[i * 3 + 2] * dt
            drops.a[i] = (if (bub[i]) 0.5f else 0.8f) * (1f - k) * Geo.c01(k * 12f)
        }
        for (i in 0 until NR) {
            rAge[i] += dt; val k = rAge[i] / 2.4f
            if (k >= 1f) { rings.a[i] = 0f; continue }
            any = true; rings.size[i] = 0.12f + 2f * rMax[i] * (1f - (1f - k) * (1f - k)); rings.a[i] = 0.42f * (1f - k) * (1f - k); rings.r[i] = 0.85f; rings.g[i] = 0.97f; rings.b[i] = 0.95f
        }
        val under = active && climb < 0f && eyeZ < surface - 0.01f
        veilA += ((if (under) 0.62f else 0f) - veilA) * (dt * (if (under) 14f else 6f)).coerceAtMost(1f)
        if (veilA > 0.01f && head != null) { veil.enabled = true; Geo.tf(veil).setPosition(head); veilMat.setOpacity(veilA) } else veil.enabled = false
        if (any || alive) { drops.setVisible(any); rings.setVisible(any); drops.upload(); rings.upload() }
        alive = any
    }

    /** 已经浮在水面上（不在入水、上岸过程中） */
    val afloat get() = active && surfaced && climb < 0f

    private companion object {
        const val FLOAT = 0.36f      // 浮在水面时眼睛离水面的高度（浮力）
        const val JUMP = 0.55f
        const val TAG = "GardenSwim"
        fun dot(): Bitmap = tex { d, _ -> Geo.smooth((1f - d) / 0.45f) }
        /** 两圈细波纹 */
        fun ring(): Bitmap = tex(256) { d, _ -> (exp(-((d - 0.90f) / 0.035f).let { it * it }) + 0.45f * exp(-((d - 0.68f) / 0.04f).let { it * it })).coerceAtMost(1f) }
        fun tex(n: Int = 32, f: (Float, Float) -> Float): Bitmap = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also { b ->
            val c = (n - 1) / 2f; for (j in 0 until n) for (i in 0 until n) { val d = hypot(i - c, j - c) / (n / 2f); b.setPixel(i, j, Color.argb((f(d, 0f).coerceIn(0f, 1f) * 255).toInt(), 255, 255, 255)) } }
    }
}
