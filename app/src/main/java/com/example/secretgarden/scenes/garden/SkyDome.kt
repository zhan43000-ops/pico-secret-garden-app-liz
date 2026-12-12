package com.example.secretgarden.scenes.garden

import android.content.Context
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 天光穹顶：把整座花园罩住的圆球。粒子没盖到的空隙露出的是柔和天光和树影，而不是黑色。 */
class SkyDome(ctx: Context, center: Vector3) {
    private val mat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColorTexture(Geo.keptTexture(Geo.bitmap(ctx, "garden/sky_dome.jpg")))
        setCullingMode(MaterialCullingMode.NONE); setApplyToneMapping(false)
    }
    val entity = Entity().also { it.setName("sky_dome") }

    init {
        val nx = 64; val ny = 32; val r = 80f
        val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>()
        for (j in 0..ny) for (i in 0..nx) {
            val yaw = (i / nx.toFloat() * 2f - 1f) * PI.toFloat(); val pit = (0.5f - j / ny.toFloat()) * PI.toFloat()
            pos += Vector3(center.x + r * cos(pit) * sin(yaw), center.y + r * sin(pit), center.z - r * cos(pit) * cos(yaw))
            uv += Vector2(i / nx.toFloat(), 1f - j / ny.toFloat())
        }
        entity.components[ModelComponent::class.java] = ModelComponent(Geo.grid(pos, uv, nx, ny, "sky_dome"), mat)
        light(0f)
    }

    /** 0 = 开场时的暗夜（衔接地铁退场），1 = 天光全亮 */
    fun light(k: Float) {
        val s = Geo.smooth(k); fun m(a: Float) = a + (1f - a) * s
        mat.setBaseColor(Color4(m(0.07f), m(0.08f), m(0.09f), 1f))
    }
}
