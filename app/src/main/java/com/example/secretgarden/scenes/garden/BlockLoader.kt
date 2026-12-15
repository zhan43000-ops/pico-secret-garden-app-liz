package com.example.secretgarden.scenes.garden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.secretgarden.scenes.intro.ParticleIntro
import android.view.Choreographer
import com.example.secretgarden.audio.SoundEngine
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GaussianSplattingComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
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
 *   perf    "0" / "1" -> GaussianSplattingComponent.enablePerformanceMode (default on with one merged block)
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
    /** 眼睛离地高度（m）。源项目定的是 0.9；12-12 真机上用户觉得偏高，降低做出"迷你"感（scenes.json garden.eyeHeight） */
    @Volatile var eye = 0.65f
    /** 划水行走的最高速度（m/s）：步行 / 坐船 */
    var paddleSpeed = 0.7f; var paddleBoatSpeed = 1.2f
    /** 12-11 user: walk slowly, the leaf boat faster */
    const val WALK_SPEED = 0.2f   // 12-11 user: 3x slower than 0.6
    /** set by a tap on the boat (HomeStage) or the A / X button; handled in the walk loop */
    @Volatile var boatToggle = false
    /** secret-garden-app：捏住拖动 = 在花园里水平行走（Stage 坐标累计位移，m）；高度始终贴着地面，不随拖动升降 */
    private var dragX = 0f; private var dragZ = 0f
    fun drag(dx: Float, dz: Float) { dragX += dx; dragZ += dz }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val loaded = LinkedHashMap<String, Entity>()
    private val offsets = HashMap<Entity, Vector3>()
    private var frames = 0
    private var job: kotlinx.coroutines.Job? = null
    /** 置 true 时收起眼前的提示牌（弹窗出现时避免重叠） */
    var hideHint = false
    /** 对着提示牌捏了一下 */
    var tapHint = false
    /** 单手摊开、掌心朝上已经保持的秒数（弹窗用） */
    var palmUp = 0f; private set
    private val cleanups = ArrayList<() -> Unit>()      // 直接加到 content 里的东西（提示牌、水花）和手势追踪，离开花园时收走
    private var frameCb: Choreographer.FrameCallback? = null

    /** 离开花园：停掉行走循环和追踪，卸载高斯（其余实体由 GardenScene 随根实体销毁） */
    fun stop(content: SpatialViewContent) {
        job?.cancel(); job = null
        frameCb?.let { Choreographer.getInstance().removeFrameCallback(it) }; frameCb = null
        cleanups.forEach { f -> runCatching { f() }.onFailure { Log.w(TAG, "cleanup", it) } }; cleanups.clear(); hideHint = false
        Interact.stop(); Glows.stop(); Boat.reset()
        for (e in loaded.values) { runCatching { content.removeEntity(e) }; runCatching { e.destroy(true) }.onFailure { Log.w(TAG, "destroy splats", it) } }
        loaded.clear(); offsets.clear()
        dragX = 0f; dragZ = 0f; boatToggle = false
        Log.i(TAG, "stopped, garden unloaded")
    }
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

    /** 水面网格再压低一些，避免盖住岸边和水里的粒子 */
    var waterDrop = 0.12f
    private const val TURN_SPEED = 0.75f   // 单手划水转身，约 43 度/秒
    private fun lowerWater(scene: Entity, root: Entity) {
        val w = listOf("LB_River_surface__gap_fill__0", "River_surface", "LB_River_surface_(gap_fill)_0").firstNotNullOfOrNull { n -> runCatching { scene.findEntity(n) }.getOrNull() }
        if (w == null) { fun dump(e: Entity, d: Int) { Log.i(TAG, "node ${" ".repeat(d)}${e.getName()}"); if (d < 4) for (c in e.getChildren()) dump(c, d + 1) }; dump(scene, 0); Log.e(TAG, "river surface not found"); return }
        val parent = w.getParent() ?: return
        val a = parent.convertPositionFrom(Vector3(0f, 0f, 0f), root); val b = parent.convertPositionFrom(Vector3(0f, -waterDrop, 0f), root)
        w.components[TransformComponent::class.java]?.let { t -> val p = t.position; t.setPosition(Vector3(p.x + b.x - a.x, p.y + b.y - a.y, p.z + b.z - a.z)) }
        Log.i(TAG, "water lowered by $waterDrop m")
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
        // 12-12 真机：关闭性能模式时 GPU 占满，系统 8 秒后强制结束 App（gpu recovery 0x00A00100）。
        // 以前因为两块高斯重叠会画出黑色剪影才关闭；现在合并成一块，默认打开（调试文件 perf=0 可关闭）。
        val perf = dbg("perf")?.let { it == "1" } ?: (use.size <= 1)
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
        var headY = head.y          // 站起 / 坐下时跟着变，保持视角高度
        fun placeEye(p: FloatArray, tan: FloatArray, snap: Boolean) {
            val cam = Vector3(p[0], p[2] + eye, -p[1])
            val gardenYaw = atan2(-tan[0], tan[1])
            var a = headYaw - gardenYaw
            val prev = yawSmooth
            if (prev != null && !snap) { var d = a - prev; while (d > Math.PI) d -= (2 * Math.PI).toFloat(); while (d < -Math.PI) d += (2 * Math.PI).toFloat(); a = prev + d * 0.06f }
            yawSmooth = a
            val c = cos(a); val s = sin(a)
            val rx = c * cam.x + s * cam.z; val rz = -s * cam.x + c * cam.z
            root.components[TransformComponent::class.java]?.apply {
                setScaleVector(Vector3(1f, 1f, 1f)); setQuaternion(Quat(Vector3(0f, 1f, 0f), a))
                setPosition(Vector3(head.x - rx, headY - cam.y, head.z - rz))
            }
            for (e in offsets.keys) place(e, root)   // blocks + trash splats
        }
        suspend fun load(b: B, hide: (Entity) -> Unit): Entity? {
            val t0 = SystemClock.elapsedRealtime()
            return try {
                val e = Entity.loadSuspend("asset://garden/${b.file}")
                e.components[GaussianSplattingComponent::class.java]?.let { gc ->
                    gc.enablePerformanceMode = perf; e.components[GaussianSplattingComponent::class.java] = gc }
                hide(e); offsets[e] = b.offset; place(e, root); content.addEntity(e); loaded[b.name] = e
                Log.i(TAG, "LOAD ${b.name} (${b.count} splats) in ${SystemClock.elapsedRealtime() - t0} ms; live=${loaded.keys} splats=${use.filter { it.name in loaded }.sumOf { it.count }} perfMode=${e.components[GaussianSplattingComponent::class.java]?.enablePerformanceMode}")
                e
            } catch (t: Throwable) { Log.e(TAG, "FAILED ${b.name}", t); null }
        }

        val cb = object : Choreographer.FrameCallback { override fun doFrame(n: Long) { frames++; Choreographer.getInstance().postFrameCallback(this) } }
        Choreographer.getInstance().postFrameCallback(cb); frameCb = cb

        job = scope.launch {
            var s = sFix ?: 0f
            if (at != null) placeEye(floatArrayOf(at[0], at[1], 0f), floatArrayOf(at[2], at[3]), true)
            else { val (p0, t0) = tourAt(s); placeEye(p0, t0, true) }
            val intro = at == null && s < 1f && !java.io.File(ext, "nointro").exists()
            fun hide(e: Entity) { if (intro) e.components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f) }
            if (intro) ParticleIntro.start(ctx, root)
            // 花园先以透明度 0 加载好，交给 ParticleIntro 按顺序淡入：粒子成形之前不会露出任何模型
            for (b in use) load(b, ::hide)
            var scene: Entity? = null
            if (!java.io.File(ext, "nomesh").exists()) try {
                val t1 = SystemClock.elapsedRealtime()
                val m = Entity.loadSuspend("asset://garden/scene_visible.usdz"); hide(m); root.addChild(m); scene = m
                lowerWater(m, root)
                Log.i(TAG, "meshes loaded in ${SystemClock.elapsedRealtime() - t1} ms")
            } catch (t: Throwable) { Log.e(TAG, "FAILED meshes", t) }
            if (intro) {
                ParticleIntro.reveal(loaded.values.firstOrNull(), scene)
                while (ParticleIntro.isRunning) delay(50)
                for (e in loaded.values + listOfNotNull(scene)) e.components.remove(OpacityControllerComponent::class.java)
                Log.i(TAG, "intro finished")
            }
            scene?.let { m -> runCatching { Boat.attach(m, root) }.onFailure { Log.e(TAG, "boat attach failed", it) } }
            Log.i(TAG, "ready, all blocks resident: ${loaded.keys} splats=${use.filter { it.name in loaded }.sumOf { it.count }}")
            if (!java.io.File(ext, "nointeract").exists()) Interact.start(ctx, root)
            if (!java.io.File(ext, "noglow").exists()) Glows.start(ctx, root)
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
            kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { runCatching { ctl.stop() }; runCatching { hmd?.stop() } }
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
            val hands = HandWalk(); scope.launch { hands.start() }; cleanups += { hands.stop() }
            // 地图：摊开手掌浮现，握拳收起，另一只手捏住拖到右上角（GardenMap.kt）
            val map = runCatching { GardenMap(ctx).also { content.addEntity(it.entity) } }.onFailure { Log.e(TAG, "map", it) }.getOrNull(); var mapForce: String? = null
            cleanups += { map?.let { runCatching { content.removeEntity(it.entity) } } }
            var hint: WalkHint? = if (at == null) WalkHint(Vector3(head.x, headY, head.z), headYawNow() ?: headYaw, if (Interact.revisit) WalkHint.AGAIN else WalkHint.WELCOME, if (Interact.revisit) 10f else 30f).also { content.addEntity(it.entity) } else null
            cleanups += { hint?.let { content.removeEntity(it.entity) }; hint = null }
            // 章节牌下方的手势演示：向前走、向后退，做到了就换下一个（从漩涡回来时不再演示）
            var guide: GestureGuide? = if (hint != null && !Interact.revisit) GestureGuide(Vector3(head.x, headY, head.z), headYawNow() ?: headYaw, GestureGuide.CH1).also { content.addEntity(it.entity) } else null
            cleanups += { guide?.let { it.dispose(); content.removeEntity(it.entity) }; guide = null }
            var boarded = 0L; var ashore = 0L; var ashorePrev = 0L
            /** 原地转身（左为正，弧度）；坐船时船头一起转 */
            fun rotate(a: Float) { val g = atan2(-tan[0], tan[1]) + a; tan = floatArrayOf(-sin(g), cos(g)); if (Boat.riding) Boat.turnTo(tan).let { pos = floatArrayOf(it[0], it[1], it[2]) } }
            var dbgPaddle: FloatArray? = null; var dockShown = false; var strokesSeen = 0; var dbgStrokeT = 0f
            val swim = Swim(content, root); cleanups += { swim.dispose() }; var edge = 0L; var edgePrev = 0L; var walked = 0f; var foot = 1f; var lastRustle = 0L
            fun showHint(lines: List<String>) { hint?.let { h -> content.removeEntity(h.entity) }
                hmd?.latestData?.hmdPose?.position?.let { hp -> hint = WalkHint(hp, headYawNow() ?: headYaw, lines).also { content.addEntity(it.entity) } } }
            Interact.onPicked = { k, n -> showHint(listOf(if (k < n) "开出了一朵花　已拾起 $k / $n" else "花园重新焕发了生机　$n / $n", if (k < n) "还有 ${n - k} 件，在草木间等你" else "谢谢你弯下腰，拾起了它们", if (k < n) "A flower bloomed · ${n - k} more to find" else "The garden is alive again")) }
            fun startSwim(dx: Float, dy: Float) { swim.dive(pos[0], pos[1], pos[2] + eye, dx, dy); showHint(WalkHint.SWIM) }
            /** 自由移动：到边界时贴着边滑动，不会卡死；走到水边继续往前就跳下去游泳；坐船只在水面上走，遇岸贴着岸滑 */
            fun go(dx: Float, dy: Float, now: Long) {
                if (swim.active) return
                if (Boat.riding) {
                    val r = Boat.move(dx, dy)
                    if (r != null) { ashore = 0L; pos = floatArrayOf(r[0], r[1], r[2]) }
                    else {          // 船头顶着岸：继续往岸上划 1.5 秒就下船
                        if (ashore == 0L || now - ashorePrev > 400) ashore = now
                        ashorePrev = now
                        if (now - ashore > 1500 && now - boarded > 3000) Boat.leave()?.let { pos = floatArrayOf(it[0], it[1], it[2]); ashore = 0L }
                    }
                } else {
                    val nx = (pos[0] + dx).coerceIn(2.5f, 32f); val ny = (pos[1] + dy).coerceIn(-0.5f, 20f)
                    if (WalkMap.water(nx, ny)) {           // 水边：继续往前划 0.7 秒才跳下去；只是擦边就贴着岸走，不会误落水
                        if (edge == 0L || now - edgePrev > 400) edge = now
                        edgePrev = now
                        if (now - edge > 700) { edge = 0L; startSwim(dx, dy); return }
                        for (deg in intArrayOf(25, -25, 50, -50, 75, -75)) { val a = Math.toRadians(deg.toDouble()); val c = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
                            val qx = pos[0] + (c * dx - sn * dy) * 0.6f; val qy = pos[1] + (sn * dx + c * dy) * 0.6f
                            if (!WalkMap.water(qx, qy)) { pos = floatArrayOf(qx.coerceIn(2.5f, 32f), qy.coerceIn(-0.5f, 20f), (WalkMap.height(qx, qy) ?: pos[2]).coerceIn(0f, 1.2f)); break } }
                        return
                    }
                    // 脚步声：每走 0.42 m 一步；穿过植物时有枝叶声
                    walked += hypot(nx - pos[0], ny - pos[1])
                    if (walked > 0.42f) { walked = 0f; foot = -foot; SoundEngine.play("step", 0.55f, foot * 0.25f)
                        if (!WalkMap.walkable(nx, ny) && now - lastRustle > 900) { lastRustle = now; SoundEngine.play("rustle", 0.4f, foot * 0.5f) } }
                    pos = floatArrayOf(nx, ny, (WalkMap.height(nx, ny) ?: pos[2]).coerceIn(0f, 1.2f))
                }
            }
            var zEye = pos[2]; var lastBoatDbg = 0L; var lastTune = 0L
            delay(if (intro) 800 else 3000)
            var last = SystemClock.elapsedRealtime(); var lastLog = last; var lastFrames = frames
            while (true) {
                delay(11)
                val now = SystemClock.elapsedRealtime(); val dt = ((now - last) / 1000f).coerceAtMost(0.06f); last = now      // 休眠或卡顿后不补走，避免瞬移
                if (touring && s < total) {
                    s = (s + speed * dt).coerceAtMost(total)
                    if (s >= total) Log.i(TAG, "TOUR END (dock)")
                    val (p, t) = tourAt(s); placeEye(p, t, false); pos = p; tan = t
                } else {
                    if (now - lastStickRead > 500) { lastStickRead = now
                        dbgStick = dbg("stick")?.split(",")?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray()
                        dbgPaddle = dbg("paddle")?.split(",")?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 2 }?.toFloatArray()
                        mapForce = dbg("map") }
                    val sx = dbgStick?.get(0) ?: lx; val sy = dbgStick?.get(1) ?: ly; val tr = dbgStick?.get(2) ?: rx
                    var moved = false
                    if (swim.active) {
                        val lh = hmd?.latestData?.hmdPose?.position
                        swim.tick(dt, lh ?: Vector3(head.x, headY, head.z), headYawNow() ?: headYaw)
                        pos = floatArrayOf(swim.x, swim.y, swim.eyeZ - eye + (if (swim.afloat && lh != null) (headY - lh.y).coerceIn(0f, 0.3f) else 0f));      // 低头时视线也不会没入水面
                        zEye = pos[2]; moved = true
                        if (!swim.active) { pos = floatArrayOf(swim.x, swim.y, WalkMap.height(swim.x, swim.y) ?: 0.1f); zEye = pos[2] }
                    } else swim.idle(dt)
                    Boat.tickIcons(root, dt, pos[0], pos[1]); Interact.tickGlow(android.os.SystemClock.uptimeMillis() % 1000000 / 1000f, pos[0], pos[1])
                    // 码头尽头 / 小船旁边：提示可以坐船或游泳，离开 4 米后再来会重新提示
                    if (!swim.active && !Boat.riding) {
                        val de = tour.last(); val dd = minOf(hypot(pos[0] - de[0], pos[1] - de[1]), hypot(pos[0] - Boat.x, pos[1] - Boat.y) - 0.6f)
                        if (!dockShown && dd < 1.5f) { dockShown = true; showHint(WalkHint.DOCK); Log.i(TAG, "dock hint") } else if (dockShown && dd > 4f) dockShown = false
                    }
                    if (dragX != 0f || dragZ != 0f) {          // 拖动场景 = 人朝反方向走；水面上也可以过去
                        val c = cos(yawSmooth ?: 0f); val sn = sin(yawSmooth ?: 0f); val dx = dragX; val dz = dragZ; dragX = 0f; dragZ = 0f
                        if (swim.active) swim.push(-(c * dx - sn * dz) * 1.2f, (sn * dx + c * dz) * 1.2f) else go(-(c * dx - sn * dz), sn * dx + c * dz, now); moved = true
                    }
                    // 划水行走：朝眼睛看的方向；边走边把视线方向慢慢转到身体正前方，坐着也能转弯
                    hmd?.latestData?.hmdPose?.position?.let { hp ->
                        val yawNow = headYawNow() ?: headYaw
                        hands.update(hp, yawNow, now, dt)
                        val pw = dbgPaddle?.get(0) ?: hands.core.power; val tw = dbgPaddle?.get(1) ?: hands.core.turn
                        var stroke = hands.core.strokes != strokesSeen; strokesSeen = hands.core.strokes
                        if (dbgPaddle != null) { dbgStrokeT += dt; stroke = dbgStrokeT > 0.55f; if (stroke) dbgStrokeT = 0f }
                        if (tw != 0f) { rotate(tw * TURN_SPEED * dt); moved = true }
                        guide?.let { gd -> if (pw > 0f) gd.doing(0, dt, 1.0f) else if (pw < 0f) gd.doing(1, dt, 0.5f)
                            if (!gd.tick(dt)) { content.removeEntity(gd.entity); guide = null } }
                        if (pw != 0f) {
                            var off = yawNow - headYaw; while (off > Math.PI) off -= (2 * Math.PI).toFloat(); while (off < -Math.PI) off += (2 * Math.PI).toFloat()
                            if (dbgPaddle != null) off = 0f
                            val over = off - off.coerceIn(-0.26f, 0.26f)           // 看向 15 度以外，身体（船头）跟着转过去
                            if (over != 0f && pw > 0f) rotate((over * 1.4f).coerceIn(-0.6f, 0.6f) * pw * dt)
                            // 走路朝眼睛看的方向；坐船朝船头方向
                            val g = atan2(-tan[0], tan[1]) + (if (Boat.riding) 0f else off)
                            if (!swim.active) { val v = (if (Boat.riding) paddleBoatSpeed else paddleSpeed) * pw * dt; go(-sin(g) * v, cos(g) * v, now); moved = true }
                            else if (stroke) swim.stroke(-sin(g), cos(g), if (pw > 0f) 0.55f + 0.45f * pw else -0.45f, hands.core.strokeSide)
                        } else if (stroke && swim.active) SoundEngine.play("stroke", 0.5f, if (tw > 0f) -0.5f else 0.5f)
                        if (stroke && Boat.riding) SoundEngine.play("stroke", 0.6f, hands.core.strokeSide * -0.5f)
                        hands.takeGrab()?.let { gp -> Interact.grabAt(root.convertPositionFrom(gp, null)) }
                        palmUp = hands.palmUp
                        map?.let { m -> var off = yawNow - headYaw; while (off > Math.PI) off -= (2 * Math.PI).toFloat(); while (off < -Math.PI) off += (2 * Math.PI).toFloat()
                            m.tick(dt, hands.pose, hp, hmd.latestData?.hmdPose?.rotation, Interact.pickedIds(), pos[0], pos[1], atan2(-tan[0], tan[1]) + (if (Boat.riding) 0f else off),
                                com.example.secretgarden.ReturnPopup.showing, mapForce) }
                        if (hideHint) { hideHint = false; hint?.let { content.removeEntity(it.entity) }; hint = null }
                        hint?.let { h -> if (tapHint) h.dismiss(); if (!h.tick(dt, hands.touch)) { content.removeEntity(h.entity); hint = null } }; tapHint = false
                    }
                    hmd?.latestData?.hmdPose?.position?.y?.let { y ->      // 坐下 / 站起超过 12 cm 时视角高度跟回来，小幅点头弯腰保留
                        val over = (y - headY) - (y - headY).coerceIn(-0.12f, 0.12f)
                        if (y > 0.3f && abs(over) > 0.002f) { headY += over * minOf(1f, dt * 3f); moved = true }
                    }
                    if (now - lastTune > 500) { lastTune = now
                        dbg("tune")?.let { t -> runCatching { JSONObject(t) }.getOrNull() }?.let { t -> val v = t.optDouble("eyeHeight", eye.toDouble()).toFloat()
                            if (v != eye) { eye = v; moved = true; Log.i(TAG, "tune eyeHeight=$eye") } } }
                    if (now - lastBoatDbg > 500) { lastBoatDbg = now
                        java.io.File(ext, "boat").takeIf { it.exists() }?.let { f -> val v = f.readText().trim(); f.delete()
                            if ((v == "on") != Boat.riding) boatToggle = true } }
                    if (boatToggle) { boatToggle = false
                        val r = if (Boat.riding) Boat.leave().also { l -> if (l != null) SoundEngine.play("step", 0.7f) else { val t = tan; Boat.jumpOff(); startSwim(-t[1], t[0]) } }
                                else Boat.board(pos[0], pos[1])?.also { boarded = now; if (swim.active) { swim.stop(); SoundEngine.play("climb", 0.8f) } else SoundEngine.play("stroke", 0.7f) }
                        if (r != null) { pos = floatArrayOf(r[0], r[1], r[2]); zEye = r[2]; if (r.size >= 5) tan = floatArrayOf(r[3], r[4]); moved = true
                            if (Boat.riding) showHint(WalkHint.BOAT) } }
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
                        go((fx * sy + fy * sx) / mag * v, (fy * sy - fx * sx) / mag * v, now); moved = true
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
