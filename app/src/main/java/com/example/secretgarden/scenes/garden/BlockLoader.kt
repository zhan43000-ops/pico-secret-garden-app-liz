package com.example.secretgarden.scenes.garden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.secretgarden.scenes.intro.ParticleIntro
import android.view.Choreographer
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GaussianSplattingComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 12-07 three-block rehearsal: Bird / Creek / Brush, each one SPZ (<= 1M splats), all resident at once
 * (the final app shows the whole garden together; after the dock the user may go anywhere by leaf boat).
 * assets/blocks.json: blocks[{name, file, offset (garden Y-up), count}], tour (Blender x,y,z: entrance -> dock).
 * Debug files in getExternalFilesDir:
 *   blocks  "bird,creek,brush"  which blocks to load (default: all with default=true)
 *   perf    "1" -> GaussianSplattingComponent.enablePerformanceMode = true (default false: black artefacts)
 *   spin    extra yaw (deg) per block about its own origin (debug)
 *   at      "x,y,dx,dy" Blender standpoint + look direction (no tour)
 *   s       arc length on the tour to stand at (no tour)
 *   notour, nointro, nomesh, speed
 *   free    skip the tour: stand at the entrance and walk with the thumbsticks at once
 *   stick   "lx,ly,rx" debug thumbstick values (emulator), applied until the file is removed
 * 12-10 free walking (after the tour, or with "free"): left stick = move (forward follows the view heading,
 * x strafes), right stick x = snap turn 30 deg. Height follows the nearest point of the walk route.
 * 12-11 free walking is the default (the old automatic tour only with the debug file "tour"): walk WALK_SPEED,
 * height = walk map (visible ground, smoothed), A / X or a tap on the leaf boat = board / leave (Boat.kt,
 * BOAT_SPEED over water). Debug file "boat" = "on" / "off" does the same as the button.
 */
object BlockLoader {
    private const val TAG = "GardenBlocks"
    private const val EYE = 0.9f
    /** 12-11 user: walk slowly, the leaf boat faster */
    const val WALK_SPEED = 0.2f   // 12-11 user: 3x slower than 0.6
    /** set by a tap on the boat (HomeStage) or the A / X button; handled in the walk loop */
    @Volatile var boatToggle = false
    /** secret-garden-app 拖拽笼：整体平移花园（m，Stage 坐标），由 SceneDirector 写入 */
    @Volatile var dragShift = Vector3(0f, 0f, 0f)
    @Volatile var dragDirty = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val loaded = LinkedHashMap<String, Entity>()
    private val offsets = HashMap<Entity, Vector3>()
    private var frames = 0
    /** debug: extra yaw (deg) of each splat block about its own origin (file "spin") */
    var spinDeg = 0f

    private fun place(e: Entity, root: Entity) {
        val o = offsets[e] ?: return
        val rt = root.components[TransformComponent::class.java] ?: return
        val q = rt.quaternion
        val cx = q.y * o.z - q.z * o.y; val cy = q.z * o.x - q.x * o.z; val cz = q.x * o.y - q.y * o.x
        val w = Vector3(o.x + 2 * (q.w * cx + q.y * cz - q.z * cy), o.y + 2 * (q.w * cy + q.z * cx - q.x * cz), o.z + 2 * (q.w * cz + q.x * cy - q.y * cx))
        e.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(rt.position.x + w.x, rt.position.y + w.y, rt.position.z + w.z)); setScaleVector(rt.scaleVector)
            setQuaternion(if (spinDeg != 0f) q.times(Quat(Vector3(0f, 1f, 0f), Math.toRadians(spinDeg.toDouble()).toFloat())) else q)
        }
    }

    fun start(ctx: Context, content: SpatialViewContent, root: Entity, head: Vector3, headYaw: Float) {
        val js = JSONObject(ctx.assets.open("garden/blocks.json").bufferedReader().readText())
        val bj = js.getJSONArray("blocks")
        data class B(val name: String, val file: String, val offset: Vector3, val count: Int, val def: Boolean)
        val blocks = (0 until bj.length()).map { i -> bj.getJSONObject(i).let { b -> val o = b.getJSONArray("offset")
            B(b.getString("name"), b.getString("file"), Vector3(o.getDouble(0).toFloat(), o.getDouble(1).toFloat(), o.getDouble(2).toFloat()), b.getInt("count"), b.optBoolean("default", true)) } }
        val tj = js.getJSONArray("tour")
        val tour = Array(tj.length()) { i -> tj.getJSONArray(i).let { floatArrayOf(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat()) } }
        val cum = FloatArray(tour.size); for (i in 1 until tour.size) cum[i] = cum[i - 1] + hypot(tour[i][0] - tour[i - 1][0], tour[i][1] - tour[i - 1][1])
        val total = cum.last()

        val ext = ctx.getExternalFilesDir(null)
        fun dbg(n: String) = runCatching { java.io.File(ext, n).readText().trim() }.getOrNull()
        val want = dbg("blocks")?.split(",")?.map { it.trim() }
        val use = blocks.filter { if (want != null) it.name in want else it.def }
        spinDeg = dbg("spin")?.toFloat() ?: 0f
        // 12-07: performance mode draws overlapping blocks as black silhouettes on PICO -> off by default ("perf"=1 to enable)
        val perf = dbg("perf")?.let { it == "1" } ?: false
        val at = dbg("at")?.split(",")?.map { it.trim().toFloat() }
        val sFix = dbg("s")?.toFloat()
        val free = java.io.File(ext, "free").exists()
        val touring = at == null && sFix == null && !free && java.io.File(ext, "tour").exists() && !java.io.File(ext, "notour").exists()
        val speed = dbg("speed")?.toFloat() ?: 1.0f
        Log.i(TAG, "start blocks=${use.map { it.name }} spin=$spinDeg perf=$perf at=$at s=$sFix tour=$touring len=$total")

        fun tourAt(s: Float): Pair<FloatArray, FloatArray> {
            var i = 1; while (i < tour.size - 1 && cum[i] < s) i++
            val a = tour[i - 1]; val b = tour[i]; val seg = (cum[i] - cum[i - 1]).coerceAtLeast(1e-4f)
            val t = ((s - cum[i - 1]) / seg).coerceIn(0f, 1f)
            return floatArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t) to floatArrayOf(b[0] - a[0], b[1] - a[1])
        }
        var yawSmooth: Float? = null
        fun placeEye(p: FloatArray, tan: FloatArray, snap: Boolean) {
            val cam = Vector3(p[0], p[2] + EYE, -p[1])
            val gardenYaw = atan2(-tan[0], tan[1])
            var a = headYaw - gardenYaw
            val prev = yawSmooth
            if (prev != null && !snap) { var d = a - prev; while (d > Math.PI) d -= (2 * Math.PI).toFloat(); while (d < -Math.PI) d += (2 * Math.PI).toFloat(); a = prev + d * 0.06f }
            yawSmooth = a
            val c = cos(a); val s = sin(a)
            val rx = c * cam.x + s * cam.z; val rz = -s * cam.x + c * cam.z
            root.components[TransformComponent::class.java]?.apply {
                setScaleVector(Vector3(1f, 1f, 1f)); setQuaternion(Quat(Vector3(0f, 1f, 0f), a))
                setPosition(Vector3(head.x - rx + dragShift.x, head.y - cam.y + dragShift.y, head.z - rz + dragShift.z))
            }
            for (e in offsets.keys) place(e, root)   // blocks + trash splats
        }
        suspend fun load(b: B): Entity? {
            val t0 = SystemClock.elapsedRealtime()
            return try {
                val e = Entity.loadSuspend("asset://garden/${b.file}")
                e.components[GaussianSplattingComponent::class.java]?.let { gc ->
                    gc.enablePerformanceMode = perf; e.components[GaussianSplattingComponent::class.java] = gc }
                offsets[e] = b.offset; place(e, root); content.addEntity(e); loaded[b.name] = e
                Log.i(TAG, "LOAD ${b.name} (${b.count} splats) in ${SystemClock.elapsedRealtime() - t0} ms; live=${loaded.keys} splats=${use.filter { it.name in loaded }.sumOf { it.count }} perfMode=${e.components[GaussianSplattingComponent::class.java]?.enablePerformanceMode}")
                e
            } catch (t: Throwable) { Log.e(TAG, "FAILED ${b.name}", t); null }
        }

        val cb = object : Choreographer.FrameCallback { override fun doFrame(n: Long) { frames++; Choreographer.getInstance().postFrameCallback(this) } }
        Choreographer.getInstance().postFrameCallback(cb)

        scope.launch {
            var s = sFix ?: 0f
            if (at != null) placeEye(floatArrayOf(at[0], at[1], 0f), floatArrayOf(at[2], at[3]), true)
            else { val (p0, t0) = tourAt(s); placeEye(p0, t0, true) }
            var meshesReady = java.io.File(ext, "nomesh").exists()
            if (!meshesReady) scope.launch {
                try {
                    val t1 = SystemClock.elapsedRealtime()
                    val m = Entity.loadSuspend("asset://garden/scene_visible.usdz"); root.addChild(m)
                    Log.i(TAG, "meshes loaded in ${SystemClock.elapsedRealtime() - t1} ms")
                    runCatching { Boat.attach(m, root) }.onFailure { Log.e(TAG, "boat attach failed", it) }
                } catch (t: Throwable) { Log.e(TAG, "FAILED meshes", t) } finally { meshesReady = true }
            }
            val bird = use.firstOrNull { it.name == "bird" }
            val intro = bird != null && at == null && s < 1f && !java.io.File(ext, "nointro").exists()
            if (intro) {
                load(bird!!)?.let { e -> ParticleIntro.start(ctx, root, e); while (ParticleIntro.isRunning) delay(100); Log.i(TAG, "intro finished") }
            }
            for (b in use) if (b.name !in loaded) load(b)       // one after another: no decode spikes on top of each other
            while (!meshesReady) delay(100)
            Log.i(TAG, "ready, all blocks resident: ${loaded.keys} splats=${use.filter { it.name in loaded }.sumOf { it.count }}")
            if (!java.io.File(ext, "noglow").exists()) Glows.start(ctx, root)
            if (!java.io.File(ext, "nointeract").exists())             Interact.start(ctx, root) { e, off ->
                // every splat must have performance mode off (on = overlapping splats drawn as black silhouettes)
                e.components[GaussianSplattingComponent::class.java]?.let { gc -> gc.enablePerformanceMode = perf; e.components[GaussianSplattingComponent::class.java] = gc }
                offsets[e] = off; place(e, root); content.addEntity(e) }
            // controller thumbsticks
            var lx = 0f; var ly = 0f; var rx = 0f; var btnLatch = false
            val ctl = ControllerTrackingProvider()
            runCatching {
                Log.i(TAG, "controller start=${ctl.start()} support=${ctl.supportState}")
                ctl.addControllerActionListener { d -> d.left.thumbstickValue.let { lx = it.x; ly = it.y }; rx = d.right.thumbstickValue.x
                    val b = d.right.aButtonPressed || d.left.xButtonPressed
                    if (b && !btnLatch) boatToggle = true
                    btnLatch = b }
            }.onFailure { Log.e(TAG, "controller provider failed", it) }
            // 12-11: live head yaw (same convention as HomeStage.readHead) for head-relative walking
            val hmd = runCatching { HMDTrackingProvider().also { it.start() } }.onFailure { Log.e(TAG, "hmd provider failed", it) }.getOrNull()
            fun headYawNow(): Float? = runCatching {
                val q = hmd?.latestData?.hmdPose?.rotation ?: return@runCatching null
                if (q.w == 1f && q.x == 0f && q.y == 0f && q.z == 0f) return@runCatching null
                val fx = -2f * (q.x * q.z + q.w * q.y); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y))
                atan2(-fx, -fz)
            }.getOrNull()
            // free-walk state (Blender x,y and heading tangent)
            var pos: FloatArray = if (at != null) floatArrayOf(at[0], at[1], 0f) else tourAt(s).first
            var tan: FloatArray = if (at != null) floatArrayOf(at[2], at[3]) else tourAt(s).second
            WalkMap.load(ctx); var lastBlockLog = 0L
            var turnLatch = false; var lastStickRead = 0L; var dbgStick: FloatArray? = null
            fun groundZ(x: Float, y: Float): Float { var best = Float.MAX_VALUE; var z = 0f; for (p in tour) { val d = hypot(p[0] - x, p[1] - y); if (d < best) { best = d; z = p[2] } }; return z }
            if (at != null) WalkMap.height(pos[0], pos[1])?.let { pos = floatArrayOf(pos[0], pos[1], it) }
            var zEye = pos[2]; var lastBoatDbg = 0L
            delay(if (intro) 800 else 3000)
            var last = SystemClock.elapsedRealtime(); var lastLog = last; var lastFrames = frames
            while (true) {
                delay(33)
                val now = SystemClock.elapsedRealtime(); val dt = (now - last) / 1000f; last = now
                if (touring && s < total) {
                    s = (s + speed * dt).coerceAtMost(total)
                    if (s >= total) Log.i(TAG, "TOUR END (dock)")
                    val (p, t) = tourAt(s); placeEye(p, t, false); pos = p; tan = t
                } else {
                    if (now - lastStickRead > 500) { lastStickRead = now
                        dbgStick = dbg("stick")?.split(",")?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray() }
                    val sx = dbgStick?.get(0) ?: lx; val sy = dbgStick?.get(1) ?: ly; val tr = dbgStick?.get(2) ?: rx
                    var moved = false
                    if (dragDirty) { dragDirty = false; moved = true }
                    if (now - lastBoatDbg > 500) { lastBoatDbg = now
                        java.io.File(ext, "boat").takeIf { it.exists() }?.let { f -> val v = f.readText().trim(); f.delete()
                            if ((v == "on") != Boat.riding) boatToggle = true } }
                    if (boatToggle) { boatToggle = false
                        val r = if (Boat.riding) Boat.leave() else Boat.board(pos[0], pos[1])
                        if (r != null) { pos = floatArrayOf(r[0], r[1], r[2]); zEye = r[2]; if (r.size >= 5) tan = floatArrayOf(r[3], r[4]); moved = true } }
                    if (abs(tr) > 0.7f && !turnLatch) {        // snap turn 30 deg (right = clockwise seen from above)
                        turnLatch = true
                        val a = Math.toRadians(if (tr > 0) -30.0 else 30.0); val c = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
                        tan = floatArrayOf(c * tan[0] - sn * tan[1], sn * tan[0] + c * tan[1]); moved = true
                        Log.i(TAG, "TURN ${if (tr > 0) "right" else "left"} heading=(${"%.2f".format(tan[0])},${"%.2f".format(tan[1])})")
                    } else if (abs(tr) < 0.3f) turnLatch = false
                    val mag = hypot(sx, sy)
                    if (mag > 0.15f) {
                        // 12-11 user: forward = where the head looks now (not the route heading set at the last snap turn).
                        // The root maps garden heading g to world yaw g + (headYaw - gardenYaw(tan)), so the head now looks
                        // along garden yaw gardenYaw(tan) + (yawNow - headYaw).
                        val g = atan2(-tan[0], tan[1]) + (headYawNow() ?: headYaw) - headYaw
                        val fx = -sin(g); val fy = cos(g)
                        val v = (if (Boat.riding) Boat.BOAT_SPEED else WALK_SPEED) * dt * minOf(1f, mag)
                        // forward (fx,fy) * stick y + right (fy,-fx) * stick x, normalised
                        val nx = pos[0] + (fx * sy + fy * sx) / mag * v; val ny = pos[1] + (fy * sy - fx * sx) / mag * v
                        if (Boat.riding) {
                            val r = Boat.move(nx - pos[0], ny - pos[1])
                            if (r != null) { pos = floatArrayOf(r[0], r[1], r[2]); moved = true } else if (now - lastBlockLog > 1000) { lastBlockLog = now
                                Log.i(TAG, "BOAT BLOCKED at x=${"%.2f".format(pos[0])} y=${"%.2f".format(pos[1])} (shore: press A / X to leave)") }
                        } else if (WalkMap.loaded) {
                            val r = WalkMap.step(pos[0], pos[1], pos[2], nx - pos[0], ny - pos[1])
                            if (r != null) { pos = r; moved = true } else if (now - lastBlockLog > 1000) { lastBlockLog = now
                                Log.i(TAG, "BLOCKED at x=${"%.2f".format(pos[0])} y=${"%.2f".format(pos[1])} ${if (WalkMap.water(nx, ny)) "(water: take the leaf boat)" else "(obstacle)"}") }
                        } else { pos = floatArrayOf(nx, ny, groundZ(nx, ny)); moved = true }
                    }
                    if (Boat.riding && turnLatch && moved) Boat.turnTo(tan).let { r -> pos = floatArrayOf(r[0], r[1], r[2]) }
                    // smooth the eye height (splat ground is a little noisy): ~0.15 s time constant
                    val zT = pos[2]; val zNew = zEye + (zT - zEye) * minOf(1f, dt * 7f)
                    if (abs(zNew - zEye) > 1e-4f) { zEye = zNew; moved = true }
                    if (moved) placeEye(floatArrayOf(pos[0], pos[1], zEye), tan, true)
                }
                if (now - lastLog >= 2000 && !touring) Log.i(TAG, "POS headDeg=${headYawNow()?.let { "%.0f".format(Math.toDegrees((it - headYaw).toDouble())) }} x=${"%.2f".format(pos[0])} y=${"%.2f".format(pos[1])} z=${"%.2f".format(pos[2])} boat=${Boat.riding} boatDist=${"%.1f".format(hypot(pos[0] - Boat.x, pos[1] - Boat.y))}")
                if (now - lastLog >= 2000) {
                    val fps = (frames - lastFrames) * 1000f / (now - lastLog); lastFrames = frames; lastLog = now
                    Log.i(TAG, "STAT s=${"%.1f".format(s)} uiFps=${"%.0f".format(fps)} nativeMB=${android.os.Debug.getNativeHeapAllocatedSize() / 1048576}")
                }
            }
        }
    }
}
