package com.example.secretgarden.scenes.garden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 12-10 trash -> flower. assets/interact.json (work/interact/export_interact.py): 7 items, each with
 *  - an invisible tap target (box collider, garden Y-up coords, child of the garden root),
 *  - the trash (usdz mesh child of root, or a small SPZ placed like the blocks: splats ignore parents),
 *  - the flower (usdz, pivot at its base, hidden until the trash is picked up; then it grows in place).
 * Pickup order shown in the log is T2 -> T4 -> T3 -> T1 -> T6 -> T7 -> T5, but any trash can be picked.
 * Debug: file "pick" = "<id>" simulates a tap on that trash (read every 0.5 s, then deleted).
 */
object Interact {
    private const val TAG = "GardenInteract"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private class Item(val id: Int, val order: Int, val collider: Entity, var trash: Entity?, val trashIsSplat: Boolean,
                       var flower: Entity?, var picked: Boolean = false)
    private val items = ArrayList<Item>()
    private val byCollider = HashMap<Entity, Item>()

    /** used by the tap detector: only our trash colliders are tap targets */
    fun isTarget(e: Entity?): Boolean = e != null && byCollider[e]?.picked == false

    private fun v(a: org.json.JSONArray) = Vector3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

    /** addSplat: place a splat entity at root * offset (BlockLoader keeps it placed when the root moves) */
    fun start(ctx: Context, root: Entity, addSplat: (Entity, Vector3) -> Unit) {
        val js = runCatching { JSONObject(ctx.assets.open("garden/interact.json").bufferedReader().readText()) }
            .getOrElse { Log.e(TAG, "no interact.json", it); return }
        val arr = js.getJSONArray("items")
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getInt("id")
                val col = Entity()
                col.components[TransformComponent::class.java]?.setPosition(v(o.getJSONArray("collider_center")))
                val sz = v(o.getJSONArray("collider_size"))
                // a little larger than the trash so it is easy to hit with the ray
                val box = Vector3(maxOf(sz.x * 1.2f, 0.3f), maxOf(sz.y * 1.2f, 0.3f), maxOf(sz.z * 1.2f, 0.3f))
                col.components[CollisionComponent::class.java] = CollisionComponent(listOf(ShapeResource.createBox(box)), PhysicsMaterialResource())
                col.components[InteractableComponent::class.java] = InteractableComponent()
                col.components[HoverEffectComponent::class.java] = HoverEffectComponent()
                root.addChild(col)

                val isSplat = o.getString("trash_kind") == "spz"
                val trash = runCatching { Entity.loadSuspend("asset://garden/" + o.getString("trash")) }.onFailure { Log.e(TAG, "trash $id failed", it) }.getOrNull()
                trash?.let { e ->
                    val p = v(o.getJSONArray("trash_pivot"))
                    if (isSplat) addSplat(e, p) else { e.components[TransformComponent::class.java]?.setPosition(p); root.addChild(e) }
                }
                val flower = runCatching { Entity.loadSuspend("asset://garden/" + o.getString("flower")) }.onFailure { Log.e(TAG, "flower $id failed", it) }.getOrNull()
                flower?.let { e ->
                    e.components[TransformComponent::class.java]?.apply { setPosition(v(o.getJSONArray("flower_pivot"))); setScaleVector(Vector3(0.001f, 0.001f, 0.001f)) }
                    e.enabled = false; root.addChild(e)
                }
                val it = Item(id, o.getInt("order"), col, trash, isSplat, flower)
                items.add(it); byCollider[col] = it
            }
            Log.i(TAG, "ready: ${items.size} trash in ${SystemClock.elapsedRealtime() - t0} ms; next=${next()}")
            val ext = ctx.getExternalFilesDir(null)
            while (true) {        // debug hook: simulated tap
                delay(500)
                val f = java.io.File(ext, "pick")
                if (f.exists()) { val id = f.readText().trim().toIntOrNull(); f.delete(); items.firstOrNull { it.id == id }?.let { pick(it, "debug") } }
            }
        }
    }

    private fun next(): String = items.filter { !it.picked }.minByOrNull { it.order }?.let { "T${it.id}" } ?: "none (all picked)"

    fun onTap(e: Entity?) {
        val it = e?.let { byCollider[it] } ?: return
        pick(it, "tap")
    }

    private fun pick(it: Item, how: String) {
        if (it.picked) return
        it.picked = true
        it.collider.components.remove(HoverEffectComponent::class.java)
        it.collider.components.remove(InteractableComponent::class.java)
        Log.i(TAG, "PICK T${it.id} by $how (order ${it.order}); picked=${items.count { x -> x.picked }}/${items.size} next=${next()}")
        scope.launch {
            // trash shrinks away (0.4 s); splats cannot be scaled through the root, so they are just hidden
            val tr = it.trash
            if (tr != null && !it.trashIsSplat) {
                val tc = tr.components[TransformComponent::class.java]
                val n = 12
                for (k in 1..n) { val s = 1f - k / n.toFloat(); val q = s + 0.001f; tc?.setScaleVector(Vector3(q, q, q)); delay(33) }
            }
            tr?.enabled = false
            // flower grows from its base (1.6 s, ease-out with a small overshoot)
            val fl = it.flower ?: return@launch
            fl.enabled = true
            val fc = fl.components[TransformComponent::class.java]
            val n = 48
            for (k in 1..n) {
                val t = k / n.toFloat()
                val c1 = 1.70158f; val c3 = c1 + 1f
                val s = (1f + c3 * Math.pow((t - 1).toDouble(), 3.0).toFloat() + c1 * (t - 1) * (t - 1)).coerceAtLeast(0.001f)
                fc?.setScaleVector(Vector3(s, s, s)); delay(33)
            }
            fc?.setScaleVector(Vector3(1f, 1f, 1f))
            Log.i(TAG, "FLOWER T${it.id} grown")
        }
    }
}
