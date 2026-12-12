package com.example.secretgarden.scenes.reality

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.secretgarden.scenes.garden.TapIcon
import com.example.secretgarden.scenes.subway.Geo
import com.example.secretgarden.scenes.subway.QuadParticles
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** 藏在角落低处的漩涡，远看只是一小团淡淡的光：中间透出秘密花园，外面几层旋臂一层比一层靠前，光点沿螺旋被吸进去。走近才完全张开。 */
internal class VortexGate(ctx: Context, parent: Entity, val at: Vector3) {
    companion object { const val NAME = "vortex_gate"; private const val R = .28f; private const val DOTS = 260; const val NEAR = 1.25f }
    private val root = Entity().also { it.setName(NAME) }
    private val spins = ArrayList<Pair<Entity, Float>>(); private val mats = ArrayList<com.pico.spatial.core.ecs.resource.UnlitMaterial>()
    private val view: com.pico.spatial.core.ecs.resource.UnlitMaterial
    private val dots: QuadParticles; private val rnd = Random(3); private val q = FloatArray(DOTS * 4) { rnd.nextFloat() }
    private val icon = TapIcon(parent, "捏一下 · 回秘密花园", com.example.secretgarden.Glass.Icon.FLOWER, .17f)
    private var t = 0f; private var open = 0f
    var near = false; private set
    var dist = 9f; private set

    init {
        view = Geo.textured(garden(ctx), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
        val g = DrawOrderGroup.create(); val v = ModelEntity(Geo.rect(Vector3(0f, 0f, -.05f), R * 1.35f, R * 1.35f), view); root.addChild(v); Geo.drawOrder(v, g, 20)
        val pal = listOf(intArrayOf(0x2F6B3A, 0x9CCB5C), intArrayOf(0x6FB24A, 0xFFE9A6), intArrayOf(0xF6A9B8, 0xFFF6DE))
        for (k in 0..2) { val m = Geo.textured(swirl(pal[k], 3 + k, k * 7 + 1), BlendingMode.TRANSPARENT).apply { setOpacity(0f) }; mats += m
            val w = R * 2f * (1.12f - .10f * k); val e = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), w, w), m); Geo.pose(e, Vector3(0f, 0f, -.03f + .035f * k)); root.addChild(e); spins += e to (.55f + .32f * k); Geo.drawOrder(e, g, 21 + k) }
        dots = QuadParticles(DOTS, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also { b -> b.isPremultiplied = false
            b.setPixels(IntArray(1024) { i -> val x = (i % 32 - 15.5f) / 16f; val y = (i / 32 - 15.5f) / 16f; Color.argb((255 * Geo.smooth(1f - hypot(x, y)).pow(1.4f)).toInt(), 255, 255, 255) }, 0, 32, 0, 0, 32, 32) },
            BlendingMode.TRANSPARENT, Vector3(-1f, -1f, -1f), Vector3(1f, 1f, 1f), "vortex_dots")
        root.addChild(dots.entity); Geo.drawOrder(dots.entity, g, 25); Geo.drawOrder(icon.entity, g, 30)
        root.components.set(InteractableComponent()); root.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(R * 1.8f, R * 1.8f, .06f))), PhysicsMaterialResource()))
        Geo.pose(root, at, s = .001f); parent.addChild(root)
    }
    fun owns(e: Entity?) = e != null && (e.getName() == NAME || e == icon.entity)

    private fun garden(ctx: Context): Bitmap { val src = Geo.bitmap(ctx, "reality/garden_view.jpg"); val n = src.width; val px = IntArray(n * n); src.getPixels(px, 0, n, 0, 0, n, n)
        for (i in px.indices) { val d = hypot((i % n + .5f) / n - .5f, (i / n + .5f) / n - .5f) * 2f; px[i] = (px[i] and 0xFFFFFF) or ((255 * Geo.smooth((1f - d) / .38f)).toInt() shl 24) }
        return Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also { it.isPremultiplied = false; it.setPixels(px, 0, n, 0, 0, n, n) } }

    /** 对数螺旋旋臂，边缘柔和，中心镂空 */
    private fun swirl(c: IntArray, arms: Int, seed: Int): Bitmap {
        val n = 512; val px = IntArray(n * n)
        for (i in px.indices) { val x = (i % n + .5f) / n * 2f - 1f; val y = (i / n + .5f) / n * 2f - 1f; val r = hypot(x, y).coerceAtLeast(.01f)
            val ph = atan2(y, x) * arms + ln(r) * (5.2f + .4f * arms) + .45f * sin(atan2(y, x) * 2f + seed) + .25f * sin(r * 19f + seed)
            val s = .5f + .5f * sin(ph); val fine = .5f + .5f * sin(ph * 3f + r * 14f + seed)
            val a = s.pow(2.6f) * (.62f + .38f * fine) * Geo.smooth((r - .30f) / .28f) * Geo.smooth((1f - r) / .42f) * .92f; val k = (s * .75f + fine * .25f)
            fun ch(sh: Int): Int { val p = c[0] shr sh and 255; val q = c[1] shr sh and 255; return (p + (q - p) * k).toInt().coerceIn(0, 255) }
            px[i] = Color.argb((a * 255).toInt(), ch(16), ch(8), ch(0)) }
        return Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888).also { it.isPremultiplied = false; it.setPixels(px, 0, n, 0, 0, n, n) }
    }

    fun tick(dt: Float, head: Vector3) {
        t += dt; dist = hypot(head.x - at.x, head.z - at.z)
        near = dist < (if (near) NEAR + .25f else NEAR)
        open += ((if (near) 1f else .40f) - open) * (dt * 1.8f).coerceAtMost(1f)
        val born = Geo.smooth(t / 2.5f); val yaw = atan2(head.x - at.x, head.z - at.z)
        Geo.pose(root, Vector3(at.x, at.y + .02f * sin(t * .8f), at.z), Quat(Vector3(0f, 1f, 0f), yaw), (born * open * (1f + .025f * sin(t * 1.7f))).coerceAtLeast(.001f))
        for ((e, w) in spins) Geo.tf(e).setQuaternion(Quat(Vector3(0f, 0f, 1f), (t * w) % (2f * PI.toFloat())))
        for (m in mats) m.setOpacity(born * (.10f + .90f * open)); view.setOpacity(born * Geo.smooth((open - .45f) / .5f) * .96f + born * .04f)
        for (i in 0 until DOTS) { val life = (t * (.10f + .12f * q[i * 4]) + q[i * 4 + 1]) % 1f; val r = R * (1.35f * (1f - life).pow(.8f) + .06f); val a = q[i * 4 + 2] * 6.283f + 5.5f * life * life + t * .5f
            dots.x[i] = cos(a) * r; dots.y[i] = sin(a) * r; dots.z[i] = .10f * (1f - life) + .06f * (q[i * 4 + 3] - .5f); dots.size[i] = (.004f + .008f * q[i * 4 + 3]) * (1f - .5f * life)
            dots.a[i] = born * Geo.smooth(life / .15f) * Geo.smooth((1f - life) / .25f) * (.15f + .7f * open); val w = q[i * 4]; dots.r[i] = 1f; dots.g[i] = .72f + .26f * w; dots.b[i] = .50f + .3f * (1f - w) }
        dots.upload()
        icon.tick(dt, if (near) Vector3(at.x + sin(yaw) * .16f, at.y + .30f, at.z + cos(yaw) * .16f) else null, head.x, head.z)
    }
}
