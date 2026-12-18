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
 *  - the flower: 12-15 grown in code by [GardenBloom] at flower_pivot, scaled to flower_height (the usdz flowers are no longer loaded).
 * Pickup order shown in the log is T2 -> T4 -> T3 -> T1 -> T6 -> T7 -> T5, but any trash can be picked.
 * Debug: file "pick" = "<id>" simulates a tap on that trash (read every 0.5 s, then deleted);
 *        file "bloomspeed" = playback rate of the flower growth (read once at start, e.g. 0.2 for slow motion).
 */
object Interact {
    private const val TAG = "GardenInteract"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private class Item(val id: Int, val order: Int, val collider: Entity, var trash: Entity?, val beacon: Entity,
                       val bloom: GardenBloom?, var picked: Boolean = false, var done: Boolean = false)
    /** 花的网格在这条后台线程上写（每帧重建，避免卡主线程） */
    private val pool by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    /** 用户在花园里的水平位置（来自 tickGlow），花开时朝向这里 */
    private var userX = 0f; private var userZ = 0f; private var lastT = -1f
    /** 调试：文件 "bloomspeed" = 倍速（例如 0.2 慢放，方便截图看生长过程） */
    /** 12-18 头显反馈：捡起到开花等太久（原来 3.5 秒才开、5.3 秒长好）。整段开花动画加快 1.7 倍：约 2 秒开花、3.1 秒长好 */
    private const val BLOOM_SPEED = 1.7f
    private var bloomSpeed = BLOOM_SPEED
    /** 全部垃圾捡完、最后一朵花长好后回调一次 */
    var onAllPicked: (() -> Unit)? = null
    /** 从第二章的漩涡回来：垃圾已经捡过，花直接开着 */
    var revisit = false
    private var job: kotlinx.coroutines.Job? = null

    /** 离开花园：停掉调试轮询，清空状态（实体随花园根实体一起销毁） */
    fun stop() { job?.cancel(); job = null; items.clear(); byCollider.clear(); onAllPicked = null; onPicked = null; glow = null }

    private val items = ArrayList<Item>()
    private var total = 0
    private val byCollider = HashMap<Entity, Item>()

    /** used by the tap detector: only our trash colliders are tap targets */
    fun isTarget(e: Entity?): Boolean = e != null && byCollider[e]?.picked == false

    /** 捡起一件后回调（已捡数, 总数） */
    var onPicked: ((Int, Int) -> Unit)? = null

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
                // 花：用代码长出来（GardenBloom），根部在原来那朵花的位置，整体放大到原来的花高
                val fp = v(o.getJSONArray("flower_pivot")); val tp = v(o.getJSONArray("trash_pivot"))
                val sp = BloomSpecies.all[(id - 1).mod(BloomSpecies.all.size)]
                val bloom = runCatching { GardenBloom(sp, 100 + id * 13, fp, (o.optDouble("flower_height", 1.2).toFloat() / sp.stem).coerceIn(.8f, 3f), Geo.sub(tp, fp), pool).also { root.addChild(it.entity) } }
                    .onFailure { Log.e(TAG, "bloom $id failed", it) }.getOrNull()
                val it = Item(id, o.getInt("order"), col, trash, beacon(root, tp, o.getJSONArray("collider_size").let { maxOf(it.getDouble(0), it.getDouble(2)) < 0.7 }), bloom)
                if (revisit) { it.picked = true; it.done = true; it.beacon.enabled = false; col.components.remove(InteractableComponent::class.java); bloom?.start(grown = true) }
                items.add(it); byCollider[col] = it
            }
            Log.i(TAG, "ready: ${items.size} trash in ${SystemClock.elapsedRealtime() - t0} ms; next=${next()}")
            val ext = ctx.getExternalFilesDir(null)
            bloomSpeed = runCatching { java.io.File(ext, "bloomspeed").readText().trim().toFloat() }.getOrNull()?.coerceIn(0.05f, 4f) ?: BLOOM_SPEED
            while (true) {        // debug hook: simulated tap
                delay(500)
                val f = java.io.File(ext, "pick")
                if (f.canRead()) { val id = runCatching { f.readText().trim().toIntOrNull() }.getOrNull(); f.delete(); items.firstOrNull { it.id == id }?.let { pick(it, "debug") } }
            }
        }
    }

    /** 垃圾上方的一小团暖光，远远就能看到该去哪里捡；[small]：小件混在植物里容易漏看，光更大更亮 */
    private fun beacon(root: Entity, p: Vector3, small: Boolean): Entity {
        val w = if (small) 0.34f else 0.22f
        val e = com.pico.spatial.core.ecs.ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), w, w), glow ?: Geo.textured(glowBitmap(), com.pico.spatial.core.ecs.resource.BlendingMode.ADD).also { glow = it })
        Geo.pose(e, Vector3(p.x, p.y + 0.45f, p.z)); root.addChild(e); return e
    }
    private var glow: com.pico.spatial.core.ecs.resource.UnlitMaterial? = null
    private fun glowBitmap(): android.graphics.Bitmap { val n = 128; val px = IntArray(n * n) { i ->
        val d = kotlin.math.hypot((i % n - 63.5f) / 64f, (i / n - 63.5f) / 64f); val f = Geo.smooth(1f - d)          // 加法混合：颜色已乘亮度，边缘为纯黑
        val a = (0.42f * kotlin.math.exp(-d * d * 7f) + 0.95f * kotlin.math.exp(-d * d * 90f)) * f
        android.graphics.Color.rgb((255 * a).toInt().coerceAtMost(255), (214 * a).toInt().coerceAtMost(255), (128 * a).toInt().coerceAtMost(255)) }
        return android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888) }

    /** 光晕始终正对用户，轻轻呼吸；(px, py) 为用户在花园里的位置 */
    fun tickGlow(time: Float, px: Float, py: Float) {
        // 顺便推进花的生长动画（用户在花园坐标里的位置是 (px, -py)）
        userX = px; userZ = -py; val dt = if (lastT < 0f) 0f else (time - lastT).coerceIn(0f, 0.06f) * bloomSpeed; lastT = time
        for (it in items) it.bloom?.tick(dt, time, userX, userZ)
        for (it in items) if (it.beacon.enabled) { val q = Geo.tf(it.beacon).position
        Geo.pose(it.beacon, q, com.pico.spatial.core.math.Quat(Vector3(0f, 1f, 0f), kotlin.math.atan2(px - q.x, -py - q.z)), 1f + 0.10f * kotlin.math.sin(time * 1.8f + it.id)) } }

    /** 已拾起的垃圾编号（地图用：对应金点隐藏，计数 = 下方开了几朵花） */
    fun pickedIds(): Set<Int> = items.filter { it.picked }.map { it.id }.toSet()
    private fun next(): String = items.filter { !it.picked }.minByOrNull { it.order }?.let { "T${it.id}" } ?: "none (all picked)"

    fun onTap(e: Entity?) {
        val it = e?.let { byCollider[it] } ?: return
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
        com.example.secretgarden.audio.SoundEngine.apply { play("rustle", 0.9f); play("pickup", 0.7f, 0f, 0.15f); play("bloom", 0.9f, 0f, BloomTime.BLOOM / bloomSpeed - 0.1f) }     // 拨开枝叶 → 拾起 → 花瓣打开时
        it.bloom?.start(grown = false)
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
            // 花由 GardenBloom 在 tickGlow 里长：花瓣开始打开时报进度，开好后才算这一件完成
            val b = it.bloom ?: run { onPicked?.invoke(items.count { x -> x.picked }, items.size); it.done = true; checkAll(); return@launch }
            val w0 = SystemClock.elapsedRealtime()          // 万一动画没有推进（帧循环停了），按真实时间兜底
            suspend fun until(s: Float) { while (b.t < s && SystemClock.elapsedRealtime() - w0 < (s * 1000 / bloomSpeed).toLong() + 3000) delay(50) }
            until(BloomTime.BLOOM + 0.3f)
            onPicked?.invoke(items.count { x -> x.picked }, items.size)
            until(BloomTime.BLOOM + BloomTime.BLOOM_LEN)
            Log.i(TAG, "FLOWER T${it.id} grown")
            it.done = true; checkAll()
        }
    }

    private fun checkAll() {
        if (items.isEmpty() || items.size < total || items.any { !it.done }) return
        Log.i(TAG, "ALL PICKED")
        val cb = onAllPicked; onAllPicked = null; cb?.invoke()
    }
}
