package com.example.secretgarden.scenes.garden

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import kotlin.math.sin

/**
 * 12-10 glow: PICO has no bloom, so the Blender (EEVEE bloom) glow of the fireflies and the pitcher lanterns is
 * rebuilt as 3 nested additive spheres per light (assets/glows.json from Blender: garden Y-up position, colour).
 * Fireflies drift and pulse gently.
 */
object Glows {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: kotlinx.coroutines.Job? = null
    fun stop() { job?.cancel(); job = null }
    fun start(ctx: Context, root: Entity) {
        val arr = runCatching { JSONArray(ctx.assets.open("garden/glows.json").bufferedReader().readText()) }.getOrElse { Log.e("GardenGlow", "no glows.json", it); return }
        class G(val e: Entity, val base: Vector3, val ph: Float, val ff: Boolean, val layers: List<UnlitMaterial>, val op: FloatArray)
        val gs = ArrayList<G>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val p = o.getJSONArray("pos"); val c = o.getJSONArray("color")
            val big = o.optBoolean("big"); val k = if (big) 2.5f else 1f
            val col = Color4(c.getDouble(0).toFloat().coerceAtMost(1f), c.getDouble(1).toFloat().coerceAtMost(1f), c.getDouble(2).toFloat().coerceAtMost(1f), 1f)
            val holder = Entity(); val base = Vector3(p.getDouble(0).toFloat(), p.getDouble(1).toFloat(), p.getDouble(2).toFloat())
            holder.components[TransformComponent::class.java]?.setPosition(base)
            val radii = floatArrayOf(0.025f * k, 0.06f * k, 0.13f * k); val op = floatArrayOf(0.7f, 0.22f, 0.07f)
            val mats = ArrayList<UnlitMaterial>()
            for (l in 0..2) runCatching {
                val m = UnlitMaterial.create(BlendingMode.ADD).apply { setBaseColor(col); setOpacity(op[l]); setDepthWrite(false); setApplyToneMapping(false) }
                val e = Entity(); e.components[ModelComponent::class.java] = ModelComponent(MeshResource.createSphere(radii[l]), m)
                holder.addChild(e); mats.add(m)
            }.onFailure { Log.e("GardenGlow", "glow layer failed", it) }
            root.addChild(holder); gs.add(G(holder, base, i * 1.7f, !big, mats, op))
        }
        Log.i("GardenGlow", "glows: ${gs.size}")
        job = scope.launch {
            var t = 0f
            while (true) {
                delay(50); t += 0.05f
                for (g in gs) {
                    val pulse = 0.75f + 0.25f * sin(t * (if (g.ff) 2.2f else 0.9f) + g.ph)
                    for (l in g.layers.indices) g.layers[l].setOpacity(g.op[l] * pulse)
                    if (g.ff) g.e.components[TransformComponent::class.java]?.setPosition(
                        Vector3(g.base.x + 0.05f * sin(t * 0.7f + g.ph), g.base.y + 0.04f * sin(t * 1.1f + g.ph * 2), g.base.z + 0.05f * sin(t * 0.5f + g.ph * 3)))
                }
            }
        }
    }
}
