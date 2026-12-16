package com.example.secretgarden.scenes.reality

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.secretgarden.HeadPose
import com.example.secretgarden.SceneDirector
import com.example.secretgarden.audio.SoundEngine
import com.example.secretgarden.platform.HandPermission
import com.example.secretgarden.scenes.garden.WalkHint
import com.example.secretgarden.scenes.intro.ParticleIntro
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 第二章：现实增强。看到的是头显拍到的真实房间，右手握着花束。
 *  - 左手捏住 = 从花束里取一朵；甩手松开 = 抛出去，轻轻松开 = 插在原处（杯子里、屏幕上）；挥动右手 = 一次撒出三朵；
 *  - 花落在真实的地面、墙、桌面上，就在那里长出一丛花（有的马上开，有的要等一等）；
 *  - 第一丛花开后，角落里悄悄出现漩涡；走近捏一下，回到秘密花园。
 * 调试文件 toss："x,y,z"（相对视线的右 / 上 / 前速度，m/s）抛一朵；"show" 眼前摆一排花；"gate" 直接把漩涡放到眼前。
 */
internal class RealityScene(private val ctx: Context, private val content: SpatialViewContent, private val onGate: () -> Unit) {
    private class Seed(val p: Vector3, val n: Vector3, val seed: Int, val kind: Int, val solo: Float = 0f)
    companion object {
        private const val TAG = "Reality"; private const val MAX = 36
        private val planted = ArrayList<Seed>()          // 回过花园再回来，种下的花还在
        val INTRO = listOf("第二章　常常期待，有时收获", "试试把你在秘密花园里收获的花朵，", "分享给身边的人吧。", "赠人玫瑰，手有余香。",
            "左手捏住，抛出去", "落在哪里，哪里就长出花丛", "捏住，轻轻松手", "一枝花插在那里：杯子里、屏幕上", "挥动右手的花束", "一次撒出几朵")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val pool = Executors.newSingleThreadExecutor()
    private val root = Entity().also { it.setName("reality") }
    private val head = HeadPose(); private val room = RealRoom(ctx)
    private val air = AirFlowers(pool); private val clusters = ArrayList<Cluster>()
    private val bouquet = RoomBouquet(pool)
    private var hands: HandTrackingProvider? = null
    private var gate: VortexGate? = null; private var hint: WalkHint? = null; var tapHint = false
    private var story: com.example.secretgarden.Subtitle? = null
    /** 章节牌下方的手势演示：抛花、挥花束 */
    private var guide: com.example.secretgarden.scenes.garden.GestureGuide? = null
    private var time = 0f; private var ready = false; private var blooms = 0; private var gateAt = Float.MAX_VALUE; private var told = false
    private val rnd = Random(SystemClock.elapsedRealtime()); private var dbgT = 0f; private var logT = 0f

    private class Track { var p: Vector3? = null; var v = Vector3(0f, 0f, 0f)
        fun add(n: Vector3?, dt: Float) { val o = p; if (n == null) { p = null; v = Vector3(0f, 0f, 0f) } else { if (o != null && dt > 0f) v = Geo.add(Geo.mul(v, .62f), Geo.mul(Geo.sub(n, o), .38f / dt)); p = n } } }
    private val left = Track(); private val right = Track(); private var pinching = false; private var held: AirFlowers.Fly? = null; private val swing = SwingDetector(); private val queue = ArrayDeque<Seed>(); private var queueT = 0f
    private val joys = ArrayList<JoyPop>(); private var joyAt = -9f
    private val touch = ArrayList<Vector3>(); private val freshL = com.example.secretgarden.HandFresh(); private val freshR = com.example.secretgarden.HandFresh()

    suspend fun mount() {
        Geo.pose(root, root.convertPositionFrom(Vector3(0f, 0f, 0f), null))          // 子实体坐标 = Stage 坐标
        root.addChild(air.entity); root.addChild(bouquet.entity); content.addEntity(root)
        if (HandPermission.granted(ctx)) hands = runCatching { HandTrackingProvider().also { it.start() } }.onFailure { Log.e(TAG, "hands", it) }.getOrNull()
        room.start(scope); SoundEngine.airTarget = 0f
        head.read(); for (s in planted) grow(s, true)
        if (planted.isNotEmpty()) gateAt = 4f
        ready = true; Log.i(TAG, "mounted planted=${planted.size} hands=${hands != null}")
    }

    fun unmount() {
        ready = false; scope.cancel(); room.stop(); runCatching { hands?.stop() }; head.stop(); pool.shutdown()
        hint?.let { runCatching { content.removeEntity(it.entity) } }; hint = null
        story?.remove(); story = null
        joys.forEach { it.dispose() }; joys.clear()
        guide?.let { it.dispose(); runCatching { content.removeEntity(it.entity) } }; guide = null
        runCatching { content.removeEntity(root) }; runCatching { root.destroy(true) }
    }

    fun onTap(e: Entity?) {
        val g = gate ?: return
        if (g.owns(e) && g.near) { Log.i(TAG, "gate entered"); SoundEngine.chapter(); onGate() }
    }

    private fun say(l: List<String>, sec: Float = 8f) { hint?.let { content.removeEntity(it.entity) }; hint = WalkHint(head.pos, head.yaw, l, sec).also { content.addEntity(it.entity) } }

    private fun grow(s: Seed, old: Boolean) {
        val wait = if (!old && blooms > 1 && rnd.nextFloat() < .3f) 5f + 6f * rnd.nextFloat() else 0f
        val c = Cluster(s.p, s.n, s.seed, s.kind, wait, { p -> old || s.solo > 0f || room.supported(p, s.n) }, pool, old, s.solo, unit(Vector3(head.pos.x - s.p.x, 0f, head.pos.z - s.p.z))); clusters += c; root.addChild(c.entity)
        if (clusters.count { !it.gone } > MAX) clusters.first().leave()
    }

    private fun land(f: AirFlowers.Fly, h: RealRoom.Hit) {
        f.on = false; val s = Seed(h.p, h.n, rnd.nextInt(), f.sp); air.burst(h.p, h.n, 9); planted += s; if (planted.size > MAX) planted.removeAt(0)
        queue.addLast(s); blooms++; if (blooms == 1) hint?.dismiss()
        val d = Geo.sub(h.p, head.pos); val pan = ((d.x * cos(head.yaw) - d.z * sin(head.yaw)) / Geo.len(d).coerceAtLeast(.3f)).coerceIn(-.8f, .8f)
        SoundEngine.play("rustle", .5f, pan); SoundEngine.play("bloom", .8f, pan, 1.6f); cheer(h.p, pan, 1.9f)
        Log.i(TAG, "planted #$blooms on ${h.label} at ${h.p}")
        if (blooms == 1 && gate == null) gateAt = time + 12f
        if (blooms == 3) air.guide = gate?.at
    }

    /** 轻轻松手：花就插在松手的地方（杯子、笔筒、屏幕上沿…），下面有表面时茎一直伸到那里 */
    private fun place(f: AirFlowers.Fly) {
        f.on = false; val below = room.hit(f.p, Geo.add(f.p, Vector3(0f, -.16f, 0f))); val len = below?.let { (f.p.y - it.p.y).coerceAtLeast(.05f) } ?: .11f
        val s = Seed(Vector3(f.p.x, f.p.y - len, f.p.z), Vector3(0f, 1f, 0f), rnd.nextInt(), f.sp, len); planted += s; if (planted.size > MAX) planted.removeAt(0)
        grow(s, false); blooms++; if (blooms == 1) { hint?.dismiss(); if (gate == null) gateAt = time + 12f }
        air.burst(f.p, s.n, 5); SoundEngine.play("bloom", .6f, 0f, .9f); cheer(f.p, 0f, 1.2f); Log.i(TAG, "placed #$blooms at ${f.p} below=${below?.label} stem=$len")
    }

    /** 种下花、花开之后：上方冒出一个开心的表情，配一声轻的钢琴和弦与鼓点。一次撒几朵只冒一个 */
    private fun cheer(p: Vector3, pan: Float, delay: Float) {
        if (time - joyAt < 2.5f) return; joyAt = time
        val d = Geo.len(Geo.sub(p, head.pos)); val size = (.13f + .05f * d).coerceAtMost(.32f)
        joys += JoyPop(root, Vector3(p.x, p.y + .30f + .05f * d, p.z), size, delay); SoundEngine.play("joy", .55f, pan, delay)
    }

    private fun toss(p: Vector3, v: Vector3) { air.take()?.let { it.p = p; it.v = v; SoundEngine.play("pickup", .45f) } }

    private fun readHands(dt: Float): Pair<Vector3, Vector3>? {
        touch.clear(); val d = runCatching { hands?.latestData }.getOrNull()
        fun j(h: HandPose, i: HandJoint.Index) = h.joint(i).position
        val l = freshL.check(d?.left); val r = freshR.check(d?.right)
        for (h in listOfNotNull(l, r)) { touch += j(h, HandJoint.Index.PALM); touch += j(h, HandJoint.Index.INDEX_TIP) }
        // 左手：捏 = 取花，松开 = 按手的速度抛出
        if (l == null) { left.add(null, dt); pinching = false; held?.let { it.held = false; it.v = Vector3(0f, 0f, 0f) }; held = null }
        else {
            val a = j(l, HandJoint.Index.THUMB_TIP); val b = j(l, HandJoint.Index.INDEX_TIP); val gap = Geo.len(Geo.sub(a, b)); val mid = Geo.mul(Geo.add(a, b), .5f); left.add(mid, dt)
            if (!pinching && gap < .020f) { pinching = true; val o = Geo.sub(mid, head.pos)          // 手垂在腿上、贴着身体时不算取花
                if (gate?.near != true && o.y > -.62f && kotlin.math.hypot(o.x, o.z) > .16f) held = air.take()?.also { it.held = true; SoundEngine.play("pickup", .5f, -.3f) } }
            else if (pinching && gap > .038f) { pinching = false; held?.let { f -> f.held = false; f.t = 0f
                val sp = Geo.len(left.v); f.v = Geo.mul(left.v, if (sp > 4f) 5.6f / sp else 1.4f); Log.i(TAG, "release speed=$sp"); if (sp < .45f) place(f); guide?.saw(2) }; held = null }
            held?.let { it.p = Geo.add(mid, Vector3(0f, .02f, 0f)) }
        }
        // 右手：花束；甩一下（看花束顶端的速度，手腕一抖也算）就撒出几朵
        if (r == null) { right.add(null, dt); swing.step(false, 0f, 0f, 0f, dt); return null }
        val palm = j(r, HandJoint.Index.PALM); val ax = Geo.sub(j(r, HandJoint.Index.INDEX_PROXIMAL), j(r, HandJoint.Index.LITTLE_PROXIMAL)); val al = Geo.len(ax); right.add(palm, dt)
        if (al < .01f) { swing.step(false, 0f, 0f, 0f, dt); return null }
        val up = Geo.mul(ax, 1f / al); val grip = Geo.mul(Geo.add(palm, j(r, HandJoint.Index.MIDDLE_INTERMEDIATE)), .5f); val tip = Geo.add(grip, Geo.mul(up, .22f))
        if (swing.step(true, tip.x, tip.y, tip.z, dt) && time > 3f) { val v = Vector3(swing.outX, swing.outY, swing.outZ); val sp = Geo.len(v); val k = if (sp > 3.5f) 3.5f / sp else 1f
            repeat(3) { toss(bouquet.top, Geo.add(Geo.mul(v, k * (.8f + .3f * rnd.nextFloat())), Vector3((rnd.nextFloat() - .5f) * .9f, .3f + .5f * rnd.nextFloat(), (rnd.nextFloat() - .5f) * .9f))) }
            Log.i(TAG, "swing tip=%.2f m/s".format(sp)); guide?.saw(3) }
        return grip to up
    }

    private fun debug() {
        SceneDirector.debugFile("toss")?.let { s -> java.io.File(ctx.getExternalFilesDir(null), "toss").delete(); val v = s.split(",").mapNotNull { it.trim().toFloatOrNull() }; if (v.size == 3) {
            guide?.saw(2); val c = cos(head.yaw); val n = sin(head.yaw); toss(Geo.add(head.pos, Vector3(-n * .4f, -.25f, -c * .4f)), Vector3(c * v[0] - n * v[2], v[1], -n * v[0] - c * v[2])) } }
        SceneDirector.debugFile("show")?.let { java.io.File(ctx.getExternalFilesDir(null), "show").delete(); hint?.dismiss()      // 眼前摆一排花看质感
            for (k in -2..2) { val a = head.yaw - k * .34f; grow(Seed(Vector3(head.pos.x - sin(a) * .85f, head.pos.y - .16f, head.pos.z - cos(a) * .85f), Vector3(0f, 1f, 0f), 100 + k, (k + 2) * 3 + 1), false) } }
        SceneDirector.debugFile("gate")?.let { java.io.File(ctx.getExternalFilesDir(null), "gate").delete(); if (gate == null) openGate(Vector3(head.pos.x - sin(head.yaw) * 1.5f, head.pos.y - .1f, head.pos.z - cos(head.yaw) * 1.5f)) else onGate() }
    }
    private fun openGate(p: Vector3) { gate = VortexGate(ctx, root, p); if (blooms >= 3) air.guide = p; SoundEngine.play("bloom", .7f); ParticleIntro.preload(ctx); Log.i(TAG, "vortex open at $p") }

    fun tick(dt0: Float) {
        if (!ready) return
        val dt = dt0.coerceIn(0f, .05f); val ok = head.read(); if (!ok && time <= 0f) return
        if (time == 0f) { Log.i(TAG, "first frame head=${head.pos} yaw=${head.yaw}") }
        val shown = time > 2.2f; time += dt
        if (!shown && time > 2.2f && blooms == 0 && planted.isEmpty()) { say(INTRO, 30f)
            guide = com.example.secretgarden.scenes.garden.GestureGuide(head.pos, head.yaw, com.example.secretgarden.scenes.garden.GestureGuide.CH2).also { content.addEntity(it.entity) } }
        guide?.let { g -> if (!g.tick(dt)) { content.removeEntity(g.entity); guide = null } }
        val frame = readHands(dt); bouquet.tick(dt, time, frame, head.pos, head.yaw)
        for (f in air.thrown) if (f.on && !f.held) {
            f.t += dt; val drag = 1f - .9f * dt; f.v = Vector3(f.v.x * drag, f.v.y * drag - 2.6f * dt, f.v.z * drag)          // 花很轻：落得慢
            val n = Geo.add(f.p, Geo.mul(f.v, dt)); val h = if (f.t > .08f) room.hit(f.p, n) else null
            if (h != null) { f.p = h.p; land(f, h) } else { f.p = n; if (f.t > 8f) f.on = false }
        }
        queueT -= dt; if (queueT <= 0f && queue.isNotEmpty()) { queueT = .12f; grow(queue.removeFirst(), false) }          // 一次撒三朵时错开长，避免卡顿
        air.tick(dt, time, head.pos, head.yaw, room.floorY)
        joys.removeAll { !it.tick(dt, head.pos) }
        val it = clusters.iterator(); while (it.hasNext()) { val c = it.next(); c.tick(dt, time); if (c.gone) { root.removeChild(c.entity); c.entity.destroy(true); it.remove() } }
        if (gate == null && time > gateAt) openGate(room.corner(head.pos, head.yaw))
        gate?.let { g -> g.tick(dt, head.pos); SoundEngine.gardenTarget = .9f * Geo.smooth((3f - g.dist) / 2f)          // 越靠近漩涡，越听得见花园
            // 剧情三｜发现通道：第一次走近漩涡（2 m 内），或在 5 m 内正眼看向它（约 22 度以内）
            if (!told) { val d = Geo.sub(g.at, head.pos); val l = kotlin.math.hypot(d.x, d.z).coerceAtLeast(.01f)
                val look = (-sin(head.yaw) * d.x - cos(head.yaw) * d.z) / l
                if (g.dist < 2f || (g.dist < 5f && look > .93f)) { told = true; hint?.dismiss(); story?.remove()
                    story = com.example.secretgarden.Subtitle(content, com.example.secretgarden.Subtitle.PASSAGE); Log.i(TAG, "story: passage (dist=${g.dist})") } } }
        story?.let { st -> if (!st.tick(dt, head.pos, head.yaw)) story = null }
        hint?.let { h -> if (tapHint) h.dismiss(); if (!h.tick(dt, touch)) { content.removeEntity(h.entity); hint = null } }; tapHint = false
        dbgT += dt; if (dbgT > .5f) { dbgT = 0f; debug() }
        logT += dt; if (logT > 5f) { logT = 0f; Log.i(TAG, "dt=%.1fms planes=${room.count} mesh=${room.patches} clusters=${clusters.size} gate=${gate?.dist} right=${if (freshR.stale) "lost" else right.p?.let { Geo.sub(it, head.pos) }}".format(dt0 * 1000)) }
    }
}
