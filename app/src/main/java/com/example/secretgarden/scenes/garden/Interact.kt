package com.example.secretgarden.scenes.garden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.secretgarden.scenes.subway.Geo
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

    private class Item(val id: Int, val order: Int, val collider: Entity, var trash: Entity?, val beacon: Entity,
                       var flower: Entity?, var picked: Boolean = false, var done: Boolean = false)
    /** 全部垃圾捡完、最后一朵花长好后回调一次 */
    var onAllPicked: (() -> Unit)? = null
    /** 从第二章的漩涡回来：垃圾已经捡过，花直接开着 */
    var revisit = false
    private var job: kotlinx.coroutines.Job? = null

    /** 离开花园：停掉调试轮询，清空状态（实体随花园根实体一起销毁） */
    fun stop() { job?.cancel(); job = null; items.clear(); byCollider.clear(); onAllPicked = null; onPicked = null; icon = null; iconItem = null }

    private val items = ArrayList<Item>()
    private var total = 0
    private val byCollider = HashMap<Entity, Item>()

    /** used by the tap detector: only our trash colliders are tap targets */
    fun isTarget(e: Entity?): Boolean = e != null && (byCollider[e]?.picked == false || (e == icon?.entity && iconItem?.picked == false))

    /** 捡起一件后回调（已捡数, 总数） */
    var onPicked: ((Int, Int) -> Unit)? = null
    private var icon: TapIcon? = null; private var iconItem: Item? = null
    /** 最近的一件垃圾（3 米内）上方显示"捏一下 拾起" */
    fun tickIcon(root: Entity, dt: Float, px: Float, py: Float) {
        val ic = icon ?: TapIcon(root, "捏一下 · 拾起", 0.26f).also { icon = it }
        fun d(i: Item) = Geo.tf(i.collider).position.let { kotlin.math.hypot(it.x - px, it.z + py) }
        val n = items.filter { !it.picked }.minByOrNull { d(it) }?.takeIf { d(it) < 3f }
        if (n != null) iconItem = n
        ic.tick(dt, n?.let { Geo.tf(it.collider).position.let { c -> Vector3(c.x, c.y + 0.42f, c.z) } }, px, -py)
    }

    private fun v(a: org.json.JSONArray) = Vector3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

    fun start(ctx: Context, root: Entity) {
        val js = runCatching { JSONObject(ctx.assets.open("garden/interact.json").bufferedReader().readText()) }
            .getOrElse { Log.e(TAG, "no interact.json", it); return }
        val arr = js.getJSONArray("items")
        items.clear(); byCollider.clear()
        job = scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            total = arr.length()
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
                val trash = if (revisit) null else runCatching { if (isSplat) PaintedMesh.load(ctx, "garden/" + o.getString("trash").replace(".spz", ".bin")) else Entity.loadSuspend("asset://garden/" + o.getString("trash")) }.onFailure { Log.e(TAG, "trash $id failed", it) }.getOrNull()
                trash?.let { e ->
                    val p = v(o.getJSONArray("trash_pivot"))
                    Geo.pose(e, p); root.addChild(e)
                }
                val flower = runCatching { Entity.loadSuspend("asset://garden/" + o.getString("flower")) }.onFailure { Log.e(TAG, "flower $id failed", it) }.getOrNull()
                flower?.let { e ->
                    e.components[TransformComponent::class.java]?.apply { setPosition(v(o.getJSONArray("flower_pivot"))); setScaleVector(Vector3(0.001f, 0.001f, 0.001f)) }
                    e.enabled = false; root.addChild(e)
                }
                val it = Item(id, o.getInt("order"), col, trash, beacon(root, v(o.getJSONArray("trash_pivot"))), flower)
                if (revisit) { it.picked = true; it.done = true; it.beacon.enabled = false; col.components.remove(InteractableComponent::class.java); flower?.let { e -> Geo.tf(e).setScaleVector(Vector3(1f, 1f, 1f)); e.enabled = true } }
                items.add(it); byCollider[col] = it
            }
            Log.i(TAG, "ready: ${items.size} trash in ${SystemClock.elapsedRealtime() - t0} ms; next=${next()}")
            val ext = ctx.getExternalFilesDir(null)
            while (true) {        // debug hook: simulated tap
                delay(500)
                val f = java.io.File(ext, "pick")
                if (f.canRead()) { val id = runCatching { f.readText().trim().toIntOrNull() }.getOrNull(); f.delete(); items.firstOrNull { it.id == id }?.let { pick(it, "debug") } }
            }
        }
    }

    /** 垃圾上方的一小团暖光，远远就能看到该去哪里捡 */
    private fun beacon(root: Entity, p: Vector3): Entity {
        val e = Entity(); Geo.pose(e, Vector3(p.x, p.y + 0.45f, p.z)); root.addChild(e)
        for ((r, a) in listOf(0.010f to 0.5f, 0.018f to 0.2f, 0.030f to 0.09f, 0.048f to 0.04f, 0.070f to 0.02f)) {     // 多层叠出柔和光晕
            val m = Geo.additive(com.pico.spatial.core.math.Color4(1f, 0.8f, 0.42f, 1f), a)
            val s = Entity(); s.components[com.pico.spatial.core.ecs.ModelComponent::class.java] = com.pico.spatial.core.ecs.ModelComponent(com.pico.spatial.core.ecs.resource.MeshResource.createSphere(r), m); e.addChild(s)
        }
        return e
    }

    private fun next(): String = items.filter { !it.picked }.minByOrNull { it.order }?.let { "T${it.id}" } ?: "none (all picked)"

    fun onTap(e: Entity?) {
        val it = (if (e != null && e == icon?.entity) iconItem else e?.let { byCollider[it] }) ?: return
        pick(it, "tap")
    }

    /** 直接伸手抓：捏合位置（花园坐标）附近 35 cm 内有垃圾就捡起来 */
    fun grabAt(p: Vector3) {
        val it = items.filter { x -> !x.picked }.minByOrNull { x -> Geo.len(Geo.sub(Geo.tf(x.collider).position, p)) } ?: return
        if (Geo.len(Geo.sub(Geo.tf(it.collider).position, p)) < 0.35f) pick(it, "grab")
    }

    private fun pick(it: Item, how: String) {
        if (it.picked) return
        it.picked = true
        it.collider.components.remove(HoverEffectComponent::class.java)
        it.collider.components.remove(InteractableComponent::class.java)
        Log.i(TAG, "PICK T${it.id} by $how (order ${it.order}); picked=${items.count { x -> x.picked }}/${items.size} next=${next()}")
        com.example.secretgarden.audio.SoundEngine.apply { play("rustle", 0.9f); play("pickup", 0.7f, 0f, 0.15f); play("bloom", 0.9f, 0f, 0.5f) }     // 拨开枝叶 → 拾起 → 开花
        scope.launch {
            // trash shrinks away (0.4 s); splats cannot be scaled through the root, so they are just hidden
            val tr = it.trash
            it.beacon.enabled = false
            if (tr != null) {
                val tc = tr.components[TransformComponent::class.java]
                val n = 12
                for (k in 1..n) { val s = 1f - k / n.toFloat(); val q = s + 0.001f; tc?.setScaleVector(Vector3(q, q, q)); delay(33) }
            }
            tr?.enabled = false
            // flower grows from its base (1.6 s, ease-out with a small overshoot)
            val fl = it.flower ?: run { it.done = true; checkAll(); return@launch }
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
            Log.i(TAG, "FLOWER T${it.id} grown"); onPicked?.invoke(items.count { x -> x.picked }, items.size)
            it.done = true; checkAll()
        }
    }

    private fun checkAll() {
        if (items.isEmpty() || items.size < total || items.any { !it.done }) return
        Log.i(TAG, "ALL PICKED")
        val cb = onAllPicked; onAllPicked = null; cb?.invoke()
    }
}
