package com.example.secretgarden.scenes.garden

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Log
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 花园地图（design/garden-map 定稿交接包）：地形 + 七个金点（未拾起的垃圾）+ 白箭头（自己的位置和朝向）+ 下方七个花位（已拾起几件）。
 *
 * 交互：
 * - 任意一只手摊平（四指伸直、掌心朝上）停 0.35 秒 → 地图浮现在这只手掌上方，跟着手走；
 * - 托着地图的那只手握拳 → 地图淡出；手放下但没握拳，地图留在原处悬浮，任意一只手在面前握拳也会收起；
 * - 另一只手在地图上捏住 → 地图跟着这只手，松开后飞到视野右上角，以后跟着头走；再摊开手掌会回到手上；
 * - 位置、朝向每帧更新；拾起一件，对应金点消失、下方空位开出一朵花（按 ID，重复拾起不叠加）。
 *
 * 画布 1140 × 936（manifest.json），地形 1140 × 766 在上，花条 1140 × 170 在下。
 * 花园坐标（Blender x, y，z 朝上）→ 地图像素：u = 98 + 34 x，v = 600 − 34 y。
 */
class GardenMap(ctx: Context) {
    companion object {
        private const val TAG = "GardenMap"
        private const val CW = 1140f; private const val CH = 936f
        /** 托在手上时的宽度（米）；停到右上角时缩小 */
        const val W = 0.26f; private const val DOCK_SCALE = 0.62f
        private val SPOTS = mapOf(2 to floatArrayOf(566.873f, 419.914f), 4 to floatArrayOf(582.666f, 401.796f), 3 to floatArrayOf(606.292f, 371.418f),
            1 to floatArrayOf(629.099f, 286.113f), 6 to floatArrayOf(620.745f, 201.883f), 7 to floatArrayOf(965.136f, 181.085f), 5 to floatArrayOf(730.74f, 671.309f))
        fun mapU(x: Float) = 98f + 34f * x
        fun mapV(y: Float) = 600f - 34f * y
    }
    enum class Mode { HIDDEN, PALM, FLOAT, HELD, DOCK }

    val entity = Entity().also { it.setName("garden_map") }
    private val body = Entity()
    private val k = W / CW
    private val terrain = bmp(ctx, "map/terrain.png"); private val spot = bmp(ctx, "map/spot.png")
    private val flowers = (0..7).map { bmp(ctx, "map/flowers-$it.png") }
    private val group = DrawOrderGroup.create()
    private var baseE: ModelEntity? = null; private var baseMat = Geo.textured(compose(emptySet()), BlendingMode.TRANSPARENT)
    private val arrowMat = Geo.textured(bmp(ctx, "map/player.png") ?: Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888), BlendingMode.TRANSPARENT)
    private val pivot = Entity()
    private var shown: Set<Int>? = null

    var mode = Mode.HIDDEN; private set
    private var holder = -1           // 托着地图的手（0 左 1 右）
    private var flatT = FloatArray(2); private var fistT = FloatArray(2); private val latch = BooleanArray(2)   // 收起后手要先放下/合拢，再摊开才重新出现
    private var alpha = 0f; private var scale = 1f
    private var pos = Vector3(0f, 0f, 0f); private var rot = Quat(Vector3(0f, 1f, 0f), 0f)
    private var cool = 0f

    init {
        entity.addChild(body)
        setBase(emptySet())
        body.addChild(pivot)
        // 箭头 80 × 96，锚点 (40, 55)：图心在锚点上方 7 px
        val arrow = ModelEntity(Geo.rect(Vector3(0f, 7f * k, 0.002f), 80f * k, 96f * k), arrowMat); pivot.addChild(arrow); Geo.drawOrder(arrow, group, 301)
        baseMat.setOpacity(0f); arrowMat.setOpacity(0f); arrowMat.setDepthTest(false)
        entity.enabled = false
    }

    private fun bmp(ctx: Context, p: String): Bitmap? = runCatching { ctx.assets.open(p).use { BitmapFactory.decodeStream(it) } }.onFailure { Log.e(TAG, p, it) }.getOrNull()

    /** 地形 + 还没拾起的金点 + 花条（N = 拾起的不同物件数） */
    private fun compose(picked: Set<Int>): Bitmap = Bitmap.createBitmap(CW.toInt(), CH.toInt(), Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b)
        terrain?.let { c.drawBitmap(it, 0f, 0f, null) }
        spot?.let { s -> for ((id, p) in SPOTS) if (id !in picked) c.drawBitmap(s, p[0] - 16f, p[1] - 16f, null) }
        flowers[picked.count { it in SPOTS.keys }.coerceIn(0, 7)]?.let { c.drawBitmap(it, 0f, 766f, null) }
    }

    private fun setBase(picked: Set<Int>) {
        if (shown == picked) return
        val a = alpha
        if (shown != null) baseMat = Geo.textured(compose(picked), BlendingMode.TRANSPARENT)
        baseMat.setDepthTest(false); baseMat.setOpacity(a)
        baseE?.let { body.removeChild(it) }
        baseE = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), W, W * CH / CW), baseMat).also { body.addChild(it); Geo.drawOrder(it, group, 300) }
        shown = picked; Log.i(TAG, "progress ${picked.sorted()} (${picked.size}/7)")
    }

    /**
     * 每帧调用。[head]、[headRot] 头的世界位姿；[x]、[y] 自己在花园里的位置，[heading] 花园里的朝向（弧度，0 = 朝 +y，左转为正）；
     * [blocked] 为 true 时不从手掌弹出（例如"回到地铁"弹窗在等摊手）；[force] 调试：palm / float / dock / off
     */
    fun tick(dt: Float, hands: Array<HandWalk.Pose>, head: Vector3, headRot: Quat?, picked: Set<Int>, x: Float, y: Float, heading: Float, blocked: Boolean, force: String?) {
        setBase(picked)
        cool = (cool - dt).coerceAtLeast(0f)
        // —— 白箭头：位置（限制在地形范围内）、朝向 ——
        val u = mapU(x).coerceIn(20f, CW - 20f); val v = mapV(y).coerceIn(20f, 746f)
        Geo.pose(pivot, Vector3((u - CW / 2f) * k, (CH / 2f - v) * k, 0f), Quat(Vector3(0f, 0f, 1f), heading))

        // —— 手势 ——
        for (i in 0..1) { val h = hands[i]
            flatT[i] = if (h.seen && h.flat) flatT[i] + dt else 0f
            fistT[i] = if (h.seen && h.fist) fistT[i] + dt else 0f
            if (!h.seen || (!h.flat && flatT[i] == 0f)) latch[i] = false }
        val inFront = { h: HandWalk.Pose -> val d = Geo.sub(h.palm, head); Geo.len(d) < 0.75f && d.y > -0.65f }
        when (force) {
            "off" -> if (mode != Mode.HIDDEN) hide("debug")
            "palm", "float" -> if (mode != Mode.PALM && mode != Mode.FLOAT) { mode = Mode.FLOAT; holder = -1; pos = ahead(head, headRot, 0.50f, -0.04f, 0f); rot = facing(pos, head) }
            "dock" -> if (mode != Mode.DOCK) mode = Mode.DOCK
        }
        if (force == null) {
            // 摊开手掌：出现 / 从别处回到这只手上
            if (!blocked && cool <= 0f && mode != Mode.HELD) for (i in 0..1) if (flatT[i] > 0.35f && !latch[i] && (mode != Mode.PALM || holder != i) && inFront(hands[i])) {
                if (mode == Mode.HIDDEN) { pos = Geo.add(hands[i].palm, Vector3(0f, 0.05f, 0f)); rot = facing(pos, head); scale = 0.85f; com.example.secretgarden.audio.SoundEngine.play("pickup", 0.3f) }
                mode = Mode.PALM; holder = i; Log.i(TAG, "on palm ${if (i == 0) "L" else "R"}"); break }
            when (mode) {
                Mode.PALM -> { val h = hands[holder]
                    if (h.seen && h.fist && fistT[holder] > 0.2f) hide("fist")
                    else if (!h.seen || (!h.flat && flatT[holder] == 0f && Geo.len(Geo.sub(h.palm, pos)) > 0.35f)) { mode = Mode.FLOAT; Log.i(TAG, "float") } }
                Mode.FLOAT -> for (i in 0..1) if (fistT[i] > 0.25f && inFront(hands[i])) { hide("fist"); break }
                else -> {}
            }
            // 另一只手捏住地图：拿起来，松开后停到右上角
            if (mode == Mode.PALM || mode == Mode.FLOAT) for (i in 0..1) { if (mode == Mode.PALM && i == holder) continue
                val h = hands[i]; if (!h.seen || !h.pinch) continue
                if (near(h.grip)) { mode = Mode.HELD; holder = i; Log.i(TAG, "grabbed by ${if (i == 0) "L" else "R"}"); com.example.secretgarden.audio.SoundEngine.play("rustle", 0.35f); break } }
            if (mode == Mode.HELD) { val h = hands[holder]; if (!h.seen || !h.pinch) { mode = Mode.DOCK; latch.fill(true); Log.i(TAG, "dock (top-right)") } }
        }

        // —— 目标位姿 ——
        var tp = pos; var tr = rot; var ts = 1f
        when (mode) {
            Mode.PALM -> { val h = hands[holder]; if (h.seen) { tp = Geo.add(h.palm, Vector3(0f, 0.15f, 0f), Geo.mul(dirTo(h.palm, head), 0.02f)); tr = facing(tp, head) } }
            Mode.FLOAT -> {}
            Mode.HELD -> { val h = hands[holder]; tp = Geo.add(h.grip, Vector3(0f, -0.02f, 0f)); tr = facing(tp, head); ts = 0.9f }
            Mode.DOCK -> { tp = ahead(head, headRot, 0.55f, 0.13f, 0.20f); tr = headRot ?: facing(tp, head); ts = DOCK_SCALE }
            Mode.HIDDEN -> {}
        }
        val a = if (mode == Mode.HELD) 1f else (dt * (if (mode == Mode.DOCK) 7f else 10f)).coerceAtMost(1f)
        pos = Geo.add(pos, Geo.mul(Geo.sub(tp, pos), a)); rot = slerp(rot, tr, a); scale += (ts - scale) * (dt * 8f).coerceAtMost(1f)
        alpha = if (mode == Mode.HIDDEN) (alpha - dt * 3f).coerceAtLeast(0f) else (alpha + dt * 3f).coerceAtMost(1f)
        entity.enabled = alpha > 0f
        if (alpha > 0f) { val s = scale * (0.9f + 0.1f * Geo.smooth(alpha)); Geo.pose(entity, pos, rot, s) }
        baseMat.setOpacity(alpha); arrowMat.setOpacity(alpha)
    }

    private fun hide(why: String) { if (mode == Mode.HIDDEN) return; Log.i(TAG, "hide ($why)"); mode = Mode.HIDDEN; holder = -1; latch.fill(true); cool = 0.8f }

    /** 捏合点离地图面 8 cm 以内、落在地图范围（外扩 4 cm）里 */
    private fun near(p: Vector3): Boolean {
        val l = entity.convertPositionFrom(p, null); val s = scale.coerceAtLeast(0.1f)
        return abs(l.x) < W / 2f + 0.04f / s && abs(l.y) < W * CH / CW / 2f + 0.04f / s && abs(l.z) < 0.08f / s
    }

    private fun dirTo(a: Vector3, b: Vector3): Vector3 { val d = Geo.sub(b, a); val l = Geo.len(d).coerceAtLeast(1e-4f); return Geo.mul(d, 1f / l) }
    /** 头前方 [f] 米、上 [up] 米、右 [right] 米（随头转动） */
    private fun ahead(head: Vector3, q: Quat?, f: Float, up: Float, right: Float): Vector3 =
        if (q == null) Geo.add(head, Vector3(right, up, -f)) else Geo.add(head, rotate(q, Vector3(right, up, -f)))
    /** 让 +Z 朝向头，保持竖直 */
    private fun facing(p: Vector3, head: Vector3): Quat {
        val f = dirTo(p, head); val yaw = kotlin.math.atan2(f.x, f.z); val pitch = -kotlin.math.asin(f.y.coerceIn(-1f, 1f))
        return Quat(Vector3(0f, 1f, 0f), yaw).times(Quat(Vector3(1f, 0f, 0f), pitch))
    }
    private fun rotate(q: Quat, v: Vector3): Vector3 {
        val cx = q.y * v.z - q.z * v.y; val cy = q.z * v.x - q.x * v.z; val cz = q.x * v.y - q.y * v.x
        return Vector3(v.x + 2 * (q.w * cx + q.y * cz - q.z * cy), v.y + 2 * (q.w * cy + q.z * cx - q.x * cz), v.z + 2 * (q.w * cz + q.x * cy - q.y * cx))
    }
    private fun slerp(a: Quat, b: Quat, t: Float): Quat {
        var bx = b.x; var by = b.y; var bz = b.z; var bw = b.w
        if (a.x * bx + a.y * by + a.z * bz + a.w * bw < 0f) { bx = -bx; by = -by; bz = -bz; bw = -bw }
        val x = a.x + (bx - a.x) * t; val y = a.y + (by - a.y) * t; val z = a.z + (bz - a.z) * t; val w = a.w + (bw - a.w) * t
        val l = sqrt(x * x + y * y + z * z + w * w).coerceAtLeast(1e-6f)
        return Quat(x / l, y / l, z / l, w / l)
    }
}
