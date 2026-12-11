package com.example.secretgarden.scenes.garden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.secretgarden.scenes.intro.ParticleIntro
import android.view.Choreographer
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Chunk-streaming rehearsal.
 * The garden is split into 7 SPZ chunks (assets/chunk_N.spz, exported by work/chunks/export_chunks.py).
 * Only the chunk the eye is in plus its neighbours are loaded; others are removed from the scene.
 * Tour mode moves the garden past a still head along the entry -> trunk -> Path A route at eye height.
 *
 * Coordinates: garden Y-up = Blender (x, z, -y). Route data in chunks_route.json is Blender (x, y[, z]).
 * Debug files in getExternalFilesDir: notour, speed (m/s), zone (stand at that zone, no tour).
 */
object ChunkStreamer {
    private const val TAG = "GardenChunks"
    private const val EYE = 0.9f
    /** zone -> zones to keep loaded */
    private val NB = mapOf(
        0 to listOf(0, 1), 1 to listOf(0, 1, 2), 2 to listOf(1, 2, 3, 4), 3 to listOf(2, 3),
        4 to listOf(2, 4, 5), 5 to listOf(4, 5, 6),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val loaded = HashMap<Int, Entity>()
    private val loading = HashSet<Int>()
    private val counts = HashMap<Int, Int>()
    /** chunk -> its SPZ origin in garden coords (chunks are re-centred so the entity origin sits inside the chunk) */
    private val offsets = HashMap<Int, Vector3>()
    private val zoneOf = HashMap<Entity, Int>()
    /** Like placeSplat, but the splat's origin is the chunk centre: world = root * offset. */
    private fun place(e: Entity, root: Entity) {
        val o = offsets[zoneOf[e] ?: -1]
        if (o == null) { placeSplat(e, root); return }
        val rt = root.components[TransformComponent::class.java] ?: return
        val q = rt.quaternion
        // v' = v + 2w(u x v) + 2 u x (u x v), u = (q.x, q.y, q.z)
        val cx = q.y * o.z - q.z * o.y; val cy = q.z * o.x - q.x * o.z; val cz = q.x * o.y - q.y * o.x
        val w = Vector3(o.x + 2 * (q.w * cx + q.y * cz - q.z * cy), o.y + 2 * (q.w * cy + q.z * cx - q.x * cz), o.z + 2 * (q.w * cz + q.x * cy - q.y * cx))
        e.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(rt.position.x + w.x, rt.position.y + w.y, rt.position.z + w.z)); setScaleVector(rt.scaleVector); setQuaternion(q)
        }
    }
    private var frames = 0
    private const val AHEAD = 15f
    private const val BEHIND = 6f

    fun start(ctx: Context, content: SpatialViewContent, root: Entity, head: Vector3, headYaw: Float) {
        val js = JSONObject(ctx.assets.open("garden/chunks_route.json").bufferedReader().readText())
        val rp = js.getJSONArray("route_pts"); val rz = js.getJSONArray("route_zone")
        val routeX = FloatArray(rp.length()) { rp.getJSONArray(it).getDouble(0).toFloat() }
        val routeY = FloatArray(rp.length()) { rp.getJSONArray(it).getDouble(1).toFloat() }
        val routeZ = IntArray(rz.length()) { rz.getInt(it) }
        val zs = js.getJSONArray("zones")
        for (i in 0 until zs.length()) zs.getJSONObject(i).let { z ->
            counts[z.getInt("id")] = z.getInt("count")
            z.optJSONArray("offset")?.let { o -> offsets[z.getInt("id")] = Vector3(o.getDouble(0).toFloat(), o.getDouble(1).toFloat(), o.getDouble(2).toFloat()) }
        }
        val tj = js.getJSONArray("tour")
        val tour = Array(tj.length()) { i -> tj.getJSONArray(i).let { floatArrayOf(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat()) } }
        val cum = FloatArray(tour.size); for (i in 1 until tour.size) cum[i] = cum[i - 1] + hypot(tour[i][0] - tour[i - 1][0], tour[i][1] - tour[i - 1][1])
        val total = cum.last()

        val ext = ctx.getExternalFilesDir(null)
        val touring = !java.io.File(ext, "notour").exists()
        val speed = runCatching { java.io.File(ext, "speed").readText().trim().toFloat() }.getOrNull() ?: 1.0f
        val fixedZone = runCatching { java.io.File(ext, "zone").readText().trim().toInt() }.getOrNull()
        Log.i(TAG, "start tour=$touring speed=$speed fixedZone=$fixedZone tourLen=$total head=$head yawDeg=${Math.toDegrees(headYaw.toDouble())}")

        fun zoneAt(bx: Float, by: Float): Int {
            var best = 0; var bd = Float.MAX_VALUE
            for (i in routeX.indices) { val d = (routeX[i] - bx).let { it * it } + (routeY[i] - by).let { it * it }; if (d < bd) { bd = d; best = i } }
            return routeZ[best]
        }
        /** Blender point at arc length s on the tour, plus the tangent. */
        fun tourAt(s: Float): Pair<FloatArray, FloatArray> {
            var i = 1; while (i < tour.size - 1 && cum[i] < s) i++
            val a = tour[i - 1]; val b = tour[i]; val seg = (cum[i] - cum[i - 1]).coerceAtLeast(1e-4f)
            val t = ((s - cum[i - 1]) / seg).coerceIn(0f, 1f)
            return floatArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t) to floatArrayOf(b[0] - a[0], b[1] - a[1])
        }
        var yawSmooth: Float? = null
        val yaw0 = java.io.File(ext, "yaw0").exists()
        /** Put garden point (Blender bx,by,bz + eye) at the head, garden tangent (dx,dy) facing the head's forward. */
        fun placeEye(p: FloatArray, tan: FloatArray, snap: Boolean) {
            val cam = Vector3(p[0], p[2] + EYE, -p[1])
            val gardenYaw = atan2(-tan[0], tan[1])             // fwd garden = (dx, 0, -dy); yaw = atan2(-fx, -fz)
            var a = if (yaw0) 0f else headYaw - gardenYaw
            val prev = yawSmooth
            if (prev != null && !snap) { var d = a - prev; while (d > Math.PI) d -= (2 * Math.PI).toFloat(); while (d < -Math.PI) d += (2 * Math.PI).toFloat(); a = prev + d * 0.06f }
            yawSmooth = a
            val c = cos(a); val s = sin(a)
            val rx = c * cam.x + s * cam.z; val rz = -s * cam.x + c * cam.z
            root.components[TransformComponent::class.java]?.apply {
                setScaleVector(Vector3(1f, 1f, 1f)); setQuaternion(Quat(Vector3(0f, 1f, 0f), a))
                setPosition(Vector3(head.x - rx, head.y - cam.y, head.z - rz))
            }
            for (e in loaded.values) place(e, root)
        }

        /** Zones within [s - BEHIND, s + AHEAD] metres of the tour (prefetch ahead, keep a little behind). */
        fun windowZones(s: Float): List<Int> {
            val out = HashSet<Int>(); var k = (s - BEHIND).coerceAtLeast(0f)
            while (k <= (s + AHEAD).coerceAtMost(total)) { val p = tourAt(k).first; out += zoneAt(p[0], p[1]); k += 0.5f }
            if (5 in out) out += 6          // far backdrop rides with the river end
            return out.sorted()
        }
        val forced = runCatching { java.io.File(ext, "chunks").readText().trim().split(",").map { it.trim().toInt() } }.getOrNull()
        fun wantSet(needIn: List<Int>) {
            val need = forced ?: needIn
            for (z in need) if (z !in loaded && z !in loading) {
                loading += z
                scope.launch {
                    val t0 = SystemClock.elapsedRealtime()
                    try {
                        val e = Entity.loadSuspend("asset://garden/chunk_$z.spz")
                        zoneOf[e] = z; place(e, root); content.addEntity(e); loaded[z] = e
                        Log.i(TAG, "LOAD chunk_$z (${counts[z]} splats) in ${SystemClock.elapsedRealtime() - t0} ms; live=${loaded.keys.sorted()} splats=${loaded.keys.sumOf { counts[it] ?: 0 }}")
                    } catch (t: Throwable) { Log.e(TAG, "FAILED chunk_$z", t) } finally { loading -= z }
                }
            }
            for (z in loaded.keys.toList()) if (z !in need) {
                loaded.remove(z)?.let { content.removeEntity(it) }
                Log.i(TAG, "UNLOAD chunk_$z; live=${loaded.keys.sorted()} splats=${loaded.keys.sumOf { counts[it] ?: 0 }}")
            }
        }

        // frame counter (app main-thread frames: a proxy for hitches while chunks load)
        val cb = object : Choreographer.FrameCallback { override fun doFrame(n: Long) { frames++; Choreographer.getInstance().postFrameCallback(this) } }
        Choreographer.getInstance().postFrameCallback(cb)

        scope.launch {
            var zone = -1
            var s = 0f
            if (fixedZone != null) {
                // stand at the first tour point inside that zone
                var k = 0f; while (k < total && zoneAt(tourAt(k).first[0], tourAt(k).first[1]) != fixedZone) k += 0.25f
                s = k.coerceAtMost(total)
            }
            val (p0, t0) = tourAt(s); placeEye(p0, t0, true)
            zone = zoneAt(p0[0], p0[1])
            // Opening: entrance chunk alone, white particles gather into it, then the neighbours stream in.
            var meshesReady = java.io.File(ext, "nomesh").exists()
            if (!meshesReady) scope.launch {
                try {
                    val t1 = SystemClock.elapsedRealtime()
                    val m = Entity.loadSuspend("asset://garden/scene_visible.usdz"); root.addChild(m)
                    // Meshes carry emission (~70% of base colour) to sit with the self-lit splats; one soft key light adds shape.
                    runCatching {
                        val li = runCatching { java.io.File(ext, "light").readText().trim().toFloat() }.getOrNull() ?: 1.0f
                        val sun = Entity()
                        sun.components[com.pico.spatial.core.ecs.DirectionalLightComponent::class.java] =
                            com.pico.spatial.core.ecs.DirectionalLightComponent(com.pico.spatial.core.math.Color4(1f, 0.96f, 0.88f, 1f), li)
                        sun.components[TransformComponent::class.java]?.setQuaternion(
                            Quat(Vector3(0f, 1f, 0f), 0.6f).times(Quat(Vector3(1f, 0f, 0f), -0.9f)))
                        root.addChild(sun); Log.i(TAG, "key light intensity=$li")
                    }.onFailure { Log.e(TAG, "light failed", it) }
                    Log.i(TAG, "meshes loaded (scene_visible.usdz) in ${SystemClock.elapsedRealtime() - t1} ms")
                } catch (t: Throwable) { Log.e(TAG, "FAILED scene_visible.usdz", t) } finally { meshesReady = true }
            }
            val intro = fixedZone == null && zone == 0 && !java.io.File(ext, "nointro").exists()
            if (intro) {
                try {
                    val t1 = SystemClock.elapsedRealtime()
                    val e = Entity.loadSuspend("asset://garden/chunk_0.spz")
                    zoneOf[e] = 0; place(e, root); content.addEntity(e); loaded[0] = e
                    Log.i(TAG, "LOAD chunk_0 for intro in ${SystemClock.elapsedRealtime() - t1} ms")
                    ParticleIntro.start(ctx, root, e)
                    while (ParticleIntro.isRunning) delay(100)
                    Log.i(TAG, "intro finished")
                } catch (t: Throwable) { Log.e(TAG, "intro failed", t) }
            }
            var win = if (touring && fixedZone == null) windowZones(s) else (NB[zone] ?: listOf(zone))
            wantSet(win); Log.i(TAG, "ZONE $zone at s=$s window=$win")
            while (loading.isNotEmpty() || !meshesReady) delay(100)
            Log.i(TAG, "ready, tour starts")
            delay(if (intro) 800 else 3000)
            var last = SystemClock.elapsedRealtime(); var lastLog = last; var lastFrames = frames
            while (true) {
                delay(33)
                val now = SystemClock.elapsedRealtime(); val dt = (now - last) / 1000f; last = now
                if (touring && fixedZone == null) {
                    if (s < total) {
                        s = (s + speed * dt).coerceAtMost(total)
                        if (s >= total) Log.i(TAG, "TOUR END (holding at the end of the route)")
                    }
                    val (p, t) = tourAt(s); placeEye(p, t, yawSmooth == null)
                    val z = zoneAt(p[0], p[1])
                    if (z != zone) {
                        val missing = (NB[z] ?: listOf(z)).filter { it !in loaded }.let { l -> l.filter { it == z } }
                        Log.i(TAG, "ZONE $zone -> $z at s=${"%.1f".format(s)} pos=(${"%.2f".format(p[0])}, ${"%.2f".format(p[1])}) ownChunkReady=${missing.isEmpty()}"); zone = z
                    }
                    val w = windowZones(s); if (w != win) { win = w; wantSet(w) }
                }
                if (now - lastLog >= 2000) {
                    val fps = (frames - lastFrames) * 1000f / (now - lastLog); lastFrames = frames; lastLog = now
                    val rt = Runtime.getRuntime()
                    Log.i(TAG, "STAT s=${"%.1f".format(s)} zone=$zone live=${loaded.keys.sorted()} splats=${loaded.keys.sumOf { counts[it] ?: 0 }} uiFps=${"%.0f".format(fps)} heapMB=${(rt.totalMemory() - rt.freeMemory()) / 1048576} nativeMB=${android.os.Debug.getNativeHeapAllocatedSize() / 1048576}")
                }
            }
        }
    }
}
