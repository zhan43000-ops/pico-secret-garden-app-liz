package com.example.secretgarden.scenes.garden

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 12-11 leaf boat. work/export_meshes_pico.py bakes the boat into its own mesh "LB Leaf boat 0" (USD prim
 * LB_Leaf_boat_0) whose origin is the boat group origin in Blender (12.65, 5.90, 0.02). On load the mesh is moved
 * out of the static scene and becomes a direct child of the garden root, so it can follow the rider.
 * Board / leave: A or X on the controller, or a tap (trigger / pinch) on the boat, within BOARD_DIST of the boat.
 * On the boat the left stick moves at BOAT_SPEED over water cells of the walk map only; leaving puts the
 * rider on the nearest walkable cell (the boat stays where it was left).
 */
object Boat {
    private const val TAG = "GardenBoat"
    const val BOAT_SPEED = 1.8f          // m/s (walking is 0.6 m/s)
    const val EYE_ON_BOAT = 0.97f        // Blender z of the eye when seated (boat floor ~0.33 m + 0.75 m, raised so more of the bow is in view)
    /** seat: 0.35 m from the mast towards the bow (moved back from 0.55 so more of the bow shows; the sail stays behind the rider) */
    private const val SEAT = 0.35f
    private const val BOARD_DIST = 4f
    private const val LEAVE_DIST = 1.8f

    private var boat: Entity? = null
    private var collider: Entity? = null
    private var nearIcon: TapIcon? = null; private var farIcon: TapIcon? = null
    /** 小船上方的图标：4 米内"捏一下 上船"，更远时提示走近 */
    fun tickIcons(root: Entity, dt: Float, px: Float, py: Float) {
        if (!ready) return
        val n = nearIcon ?: TapIcon(root, "捏一下 · 上船", com.example.secretgarden.Glass.Icon.BOAT, 0.26f).also { nearIcon = it }; val f = farIcon ?: TapIcon(root, "走近后可上船", com.example.secretgarden.Glass.Icon.BOAT, 0.26f).also { farIcon = it }
        val d = hypot(px - x, py - y); val k = if (d > 0.1f) minOf(0.7f, d * 0.4f) / d else 0f
        val p = Vector3(x + (px - x) * k, z + 0.82f, -(y + (py - y) * k))
        n.tick(dt, if (!riding && d < BOARD_DIST - 0.2f) p else null, px, -py); f.tick(dt, if (!riding && d >= BOARD_DIST - 0.2f && d < 9f) p else null, px, -py)
    }
    private var q0: Quat = Quat.identity()
    /** boat centre = mast (Blender x, y); yaw (rad, CCW about Blender z): the bow points along (sin(-yaw)... ) i.e.
     *  bow direction = (-sin(yaw + PI), cos(yaw + PI)); at yaw 0 the bow is -y (south end, the mooring is north) */
    var x = 12.65f; var y = 5.90f; private var z = 0.02f; var yaw = 0f
    var riding = false; private set
    val ready get() = boat != null

    /** 离开花园：回到初始状态，下次进来重新 attach */
    fun reset() { boat = null; collider = null; nearIcon = null; farIcon = null; riding = false; yaw = 0f; x = 12.65f; y = 5.90f }

    /** 坐在船上时不再响应点船：低头看船头、划水时的捏合常会射中船身，以前会误下船、掉进水里。下船改为划向岸边（船头顶岸继续划约 1.5 秒）或手柄 A / X */
    fun isTarget(e: Entity?): Boolean = !riding && e != null && (e == collider || e == nearIcon?.entity)

    /** call after scene_visible.usdz was added to [root] */
    fun attach(scene: Entity, root: Entity) {
        val names = listOf("LB_Leaf_boat_0", "LB Leaf boat 0", "LB_Leaf_boat_0_mesh")
        val b = names.firstNotNullOfOrNull { n -> runCatching { scene.findEntity(n) }.getOrNull() }
        if (b == null) { Log.e(TAG, "boat mesh not found in scene_visible.usdz"); return }
        // pose relative to the garden root, then re-parent so the boat keeps exactly its Blender placement
        val p = b.convertPositionTo(Vector3(0f, 0f, 0f), root)
        q0 = b.convertRotationTo(Quat.identity(), root)
        b.removeFromParent(); root.addChild(b)
        b.components[TransformComponent::class.java]?.apply { setPosition(p); setQuaternion(q0) }
        x = p.x; y = -p.z; z = p.y; boat = b
        val col = Entity()
        col.components[CollisionComponent::class.java] = CollisionComponent(listOf(ShapeResource.createBox(Vector3(1.1f, 0.7f, 2.2f))), PhysicsMaterialResource())
        col.components[InteractableComponent::class.java] = InteractableComponent()
        col.components[HoverEffectComponent::class.java] = HoverEffectComponent()
        root.addChild(col); collider = col
        place()
        Log.i(TAG, "boat attached at x=$x y=$y z=$z")
    }

    private fun place() {
        val rot = Quat(Vector3(0f, 1f, 0f), yaw).times(q0)
        boat?.components[TransformComponent::class.java]?.apply { setPosition(Vector3(x, z, -y)); setQuaternion(rot) }
        collider?.components[TransformComponent::class.java]?.apply { setPosition(Vector3(x, z + 0.45f, -y)); setQuaternion(Quat(Vector3(0f, 1f, 0f), yaw)) }
    }

    fun near(px: Float, py: Float) = hypot(px - x, py - y) < BOARD_DIST

    private fun bow(): FloatArray = floatArrayOf(kotlin.math.sin(yaw), -kotlin.math.cos(yaw))
    private fun yawFor(tan: FloatArray): Float { val l = hypot(tan[0], tan[1]).coerceAtLeast(1e-4f); return atan2(tan[0] / l, -tan[1] / l) }
    /** rider pose: x, y, ground z (eye = z + 0.9), heading x, y */
    private fun rider(): FloatArray { val b = bow(); return floatArrayOf(x + b[0] * SEAT, y + b[1] * SEAT, EYE_ON_BOAT - BlockLoader.eye, b[0], b[1]) }

    /** board: the boat keeps its heading, the rider sits facing the bow. Null if too far */
    fun board(px: Float, py: Float): FloatArray? {
        if (!ready || riding || !near(px, py)) { Log.i(TAG, "board refused: ready=$ready riding=$riding dist=${hypot(px - x, py - y)}"); return null }
        riding = true; place()
        Log.i(TAG, "BOARD boat at x=$x y=$y yaw=${Math.toDegrees(yaw.toDouble())}")
        return rider()
    }

    /** leave onto the nearest walkable cell within LEAVE_DIST; null if there is no shore near */
    fun leave(): FloatArray? {
        if (!riding) return null
        val s = WalkMap.nearestWalkable(x, y, LEAVE_DIST) ?: run { Log.i(TAG, "leave refused: no shore within $LEAVE_DIST m of x=$x y=$y"); return null }
        riding = false
        Log.i(TAG, "LEAVE at x=$x y=$y -> shore ${s[0]},${s[1]}")
        return s
    }

    /** 附近没有岸时从船上下到水里（之后由 Swim 接手） */
    fun jumpOff() { riding = false; Log.i(TAG, "JUMP OFF at x=$x y=$y") }

    /** move the boat (and the rider) by (dx, dy) if the hull stays on water (centre and 1.0 m ahead of the move) */
    fun move(dx: Float, dy: Float): FloatArray? {
        val l = hypot(dx, dy).coerceAtLeast(1e-4f)
        for (deg in intArrayOf(0, 20, -20, 40, -40, 60, -60, 75, -75)) {          // 正前方是岸就贴着岸偏一点滑过去
            val a = Math.toRadians(deg.toDouble()); val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
            val ax = c * dx - s * dy; val ay = s * dx + c * dy; val nx = x + ax; val ny = y + ay
            if (!WalkMap.water(nx, ny) || !WalkMap.water(nx + ax / l * 1.0f, ny + ay / l * 1.0f)) continue
            x = nx; y = ny; place(); return rider()
        }
        return null
    }

    /** snap turn on the boat: the boat turns about its mast, the rider (on the seat) turns with it */
    fun turnTo(tan: FloatArray): FloatArray { yaw = yawFor(tan); place(); return rider() }
}
