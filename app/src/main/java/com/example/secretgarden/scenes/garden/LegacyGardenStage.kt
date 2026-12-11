package com.example.secretgarden.scenes.garden

import android.util.Log
import com.example.secretgarden.scenes.intro.ParticleIntro
import com.pico.spatial.core.math.Quat
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture

private const val TAG = "GardenLoadTest"

/** Keep false: occluder meshes exist (collision) but are never drawn. */
private const val OCCLUDER_DEPTH_ONLY = false

// Garden origin = bird gate. Shift the whole garden so the viewer stands at the gate, looking down the path.
private val GARDEN_OFFSET = Vector3(0f, 0f, 0f)

/** Chunk-streaming rehearsal (7 SPZ chunks, tour along the path). Takes precedence over INTRO. */
private const val CHUNKS = true
/** 12-07: three big blocks (Bird / Creek / Brush) all resident, BlockLoader. Used when CHUNKS is true. */
private const val BLOCKS = true

/** Entry intro test: bird splat only, mini viewpoint (scene x4 so a 1.6 m eye sits at 0.4 m garden height). */
private const val INTRO = true
/** true: assets are the Blender re-export from spatial_pico_fixed/ (already turned for PICO), so no turn in code. */
private const val SPLATS_PRE_FIXED = true
private const val MINI_SCALE = 1f
private const val SPZ_FLIP_DEFAULT = true
// entry camera / look direction in garden Y-up coords (Blender (x,y,z) -> (x,z,-y))
private var ENTRY_CAM = Vector3(0.05f, 0.9f, 1.96f)   // 12-07: bird garden at origin, eye 0.9 m
private var ENTRY_FWD = Vector3(-0.05f, 0f, -1.06f)

@Composable
fun LegacyGardenStage() {
    val ctx = LocalContext.current.applicationContext
    SpatialView(
        // 12-10: tap (controller trigger / hand pinch) on a trash collider -> Interact (trash -> flower)
        modifier = Modifier.pointerInput(Unit) {
            // 12-11: a tap on the leaf boat boards / leaves it (same as A / X)
            detectSpatialTapGesture(ctx, TargetEntity.any { Interact.isTarget(it) || Boat.isTarget(it) }) { v ->
                Log.i(TAG, "tap target=${v.targetEntity} kind=${v.interactionKind}")
                if (Boat.isTarget(v.targetEntity)) BlockLoader.boatToggle = true else Interact.onTap(v.targetEntity)
            }
        },
        initial = { content, _ ->
            if (CHUNKS) {
                runCatching {
                    val skyMat = com.pico.spatial.core.ecs.resource.UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.OPAQUE).apply {
                        setBaseColor(com.pico.spatial.core.math.Color4(0.035f, 0.06f, 0.07f, 1f))
                        setCullingMode(com.pico.spatial.core.ecs.resource.MaterialCullingMode.FRONT)
                    }
                    val sky = Entity()
                    sky.components[ModelComponent::class.java] = ModelComponent(com.pico.spatial.core.ecs.resource.MeshResource.createSphere(300f), skyMat)
                    content.addEntity(sky)
                }.onFailure { Log.e(TAG, "sky failed", it) }
                val root = Entity(); content.addEntity(root)
                val (head, yaw) = readHead()
                if (BLOCKS) BlockLoader.start(ctx, content, root, head, yaw) else ChunkStreamer.start(ctx, content, root, head, yaw)
                return@SpatialView
            }
            if (INTRO) {
                // Sky: Full stage shows only virtual content, so give it a dark teal dome (seen from inside).
                runCatching {
                    val skyMat = com.pico.spatial.core.ecs.resource.UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.OPAQUE).apply {
                        setBaseColor(com.pico.spatial.core.math.Color4(0.035f, 0.06f, 0.07f, 1f))
                        setCullingMode(com.pico.spatial.core.ecs.resource.MaterialCullingMode.FRONT)
                    }
                    val sky = Entity()
                    sky.components[ModelComponent::class.java] = ModelComponent(com.pico.spatial.core.ecs.resource.MeshResource.createSphere(300f), skyMat)
                    content.addEntity(sky)
                }.onFailure { Log.e(TAG, "sky failed", it) }
                val root = Entity()
                val eyeOv = runCatching { java.io.File(ctx.getExternalFilesDir(null), "eye").readText().trim().split(",").map { it.trim().toFloat() } }
                    .getOrNull()?.let { Vector3(it[0], it[1], it[2]) }
                // debug: files/cam = "x,y,z,lookX,lookY,lookZ" in garden Y-up coords
                runCatching { java.io.File(ctx.getExternalFilesDir(null), "cam").readText().trim().split(",").map { it.trim().toFloat() } }.getOrNull()?.let {
                    ENTRY_CAM = Vector3(it[0], it[1], it[2]); ENTRY_FWD = Vector3(it[3] - it[0], it[4] - it[1], it[5] - it[2])
                    Log.i(TAG, "cam override $ENTRY_CAM fwd $ENTRY_FWD")
                }
                // Eye pose in scene coordinates via a camera anchor (more reliable than the HMD provider's frame).
                val camAnchor = com.pico.spatial.core.ecs.AnchorEntity(com.pico.spatial.core.ecs.anchor.AnchorTarget.createCameraTarget())
                val ref = Entity(); content.addEntity(ref); content.addEntity(camAnchor)
                var eyeScene: Vector3? = null; var eyeRot: Quat? = null
                repeat(60) {
                    if (eyeScene == null) {
                        val p = runCatching { camAnchor.convertPositionTo(Vector3(0f, 0f, 0f), ref) }.getOrNull()
                        if (p != null && (p.x != 0f || p.y != 0f || p.z != 0f)) { eyeScene = p; eyeRot = runCatching { camAnchor.convertRotationTo(Quat.identity(), ref) }.getOrNull() }
                        else delay(50)
                    }
                }
                Log.i(TAG, "camera anchor eye=$eyeScene rot=$eyeRot")
                ParticleIntro.probe = { "anchorEye=${runCatching { camAnchor.convertPositionTo(Vector3(0f, 0f, 0f), ref) }.getOrNull()} anchorLocal=${camAnchor.components[TransformComponent::class.java]?.position}" }
                placeAtHead(root, eyeOv ?: eyeScene, eyeRot)
                // debug: extra vertical offset from files/dy (meters), to probe the eye height
                runCatching { java.io.File(ctx.getExternalFilesDir(null), "dy").readText().trim().toFloat() }.getOrNull()?.let { dy ->
                    root.components[TransformComponent::class.java]?.let { t -> t.setPosition(Vector3(t.position.x, t.position.y + dy, t.position.z)) }
                    Log.i(TAG, "debug dy=$dy")
                }
                content.addEntity(root)
                try {
                    val bird = Entity.loadSuspend("asset://garden/01_Bird_garden.spz")
                    // SPZ_FLIP: PICO reads our SPZ with Y and Z flipped (RDF vs RUB), so turn it 180 deg about X.
                    val ext = ctx.getExternalFilesDir(null)
                    val flip = when { java.io.File(ext, "flip0").exists() -> false; java.io.File(ext, "flip1").exists() -> true; else -> SPZ_FLIP_DEFAULT }
                    ParticleIntro.DEBUG_HOLD = java.io.File(ext, "hold").exists()
                    Log.i(TAG, "spz flip=$flip hold=${ParticleIntro.DEBUG_HOLD}")
                    if (flip || SPLATS_PRE_FIXED) placeSplat(bird, root) else bird.components[TransformComponent::class.java]?.apply {
                        val rt = root.components[TransformComponent::class.java]!!
                        setPosition(rt.position); setScaleVector(rt.scaleVector); setQuaternion(rt.quaternion)
                    }
                    content.addEntity(bird)
                    ParticleIntro.start(ctx, root, bird)
                } catch (t: Throwable) {
                    Log.e(TAG, "intro failed", t)
                }
                return@SpatialView
            }
            val root = Entity()
            root.components[TransformComponent::class.java]?.setPosition(GARDEN_OFFSET)
            content.addEntity(root)
            val assets = ctx.assets.list("")?.toSet() ?: emptySet()
            val names = listOf("01_Bird_garden.spz", "03_Creek_garden.spz", "Brush_Splat_15000.spz", "scene_visible.usdz").filter { it in assets }
            for (name in names) {
                try {
                    val e = Entity.loadSuspend("asset://garden/$name")
                    if (name.endsWith(".spz")) { placeSplat(e, root); content.addEntity(e) } else root.addChild(e)
                    Log.i(TAG, "loaded $name")
                } catch (t: Throwable) {
                    Log.e(TAG, "FAILED $name", t)
                }
            }
            try {
                val occ = Entity.loadSuspend("asset://garden/scene_occluders.usdz")
                val stats = setupOccluders(occ)
                root.addChild(occ)
                Log.i(TAG, "occluders: models=${stats.first} visibleModels=${stats.second} collisions=${stats.third}")
            } catch (t: Throwable) {
                Log.e(TAG, "FAILED scene_occluders.usdz", t)
            }
        }
    )
}

/** Real HMD position and yaw (falls back to 1.6 m, yaw 0). */
private suspend fun readHead(): Pair<Vector3, Float> {
    var head = Vector3(0f, 1.6f, 0f); var headYaw = 0f
    try {
        val hmd = HMDTrackingProvider(); hmd.start()
        var pose: com.pico.spatial.tracking.hmd.HMDPose? = null
        repeat(100) {
            if (pose == null) {
                val p = hmd.latestData?.hmdPose
                val real = p != null && (p.position.x != 0f || p.position.y != 0f || p.position.z != 0f || p.rotation.w != 1f)
                if (real) pose = p else delay(50)
            }
        }
        pose?.let { p ->
            head = p.position
            val q = p.rotation
            val fx = -2f * (q.x * q.z + q.w * q.y); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y))
            headYaw = atan2(-fx, -fz)
        }
        Log.i(TAG, "readHead pos=$head yawDeg=${Math.toDegrees(headYaw.toDouble())} found=${pose != null}")
        hmd.stop()
    } catch (t: Throwable) { Log.e(TAG, "HMD pose unavailable, using default", t) }
    return head to headYaw
}

/**
 * Put the garden entry viewpoint exactly at the user's eyes, facing where the user faces.
 * Do not assume the stage origin is the floor or the eye: read the real HMD pose.
 */
private suspend fun placeAtHead(root: Entity, eyeOverride: Vector3? = null, eyeRot: Quat? = null) {
    val cam = Vector3(ENTRY_CAM.x * MINI_SCALE, ENTRY_CAM.y * MINI_SCALE, ENTRY_CAM.z * MINI_SCALE)
    var head = Vector3(0f, 1.6f, 0f); var headYaw = 0f
    try {
        val hmd = HMDTrackingProvider(); hmd.start()
        var pose: com.pico.spatial.tracking.hmd.HMDPose? = null
        // The first samples can be an all-zero placeholder: wait (up to 5 s) for a real pose.
        repeat(100) {
            if (pose == null) {
                val p = hmd.latestData?.hmdPose
                val real = p != null && (p.position.x != 0f || p.position.y != 0f || p.position.z != 0f || p.rotation.w != 1f)
                if (real) pose = p else delay(50)
            }
        }
        pose?.let { p ->
            head = p.position
            val q = p.rotation   // forward = q * (0,0,-1)
            val fx = -2f * (q.x * q.z + q.w * q.y); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y))
            headYaw = atan2(-fx, -fz)
        }
        Log.i(TAG, "HMD pose: pos=$head yawDeg=${Math.toDegrees(headYaw.toDouble())} found=${pose != null}")
        hmd.stop()
    } catch (t: Throwable) { Log.e(TAG, "HMD pose unavailable, using default", t) }
    if (eyeOverride != null) {
        head = eyeOverride
        headYaw = eyeRot?.let { q -> val fx = -2f * (q.x * q.z + q.w * q.y); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y)); atan2(-fx, -fz) } ?: 0f
        Log.i(TAG, "eye used $head yawDeg=${Math.toDegrees(headYaw.toDouble())}")
    }
    val gardenYaw = atan2(-ENTRY_FWD.x, -ENTRY_FWD.z)
    val a = headYaw - gardenYaw
    val c = cos(a); val s = sin(a)
    val rx = c * cam.x + s * cam.z; val rz = -s * cam.x + c * cam.z   // rotate cam about +Y by a
    root.components[TransformComponent::class.java]?.apply {
        setScaleVector(Vector3(MINI_SCALE, MINI_SCALE, MINI_SCALE))
        setQuaternion(Quat(Vector3(0f, 1f, 0f), a))
        setPosition(Vector3(head.x - rx, head.y - cam.y, head.z - rz))
    }
    Log.i(TAG, "garden placed: rootPos=(${head.x - rx}, ${head.y - cam.y}, ${head.z - rz}) yawOffsetDeg=${Math.toDegrees(a.toDouble())}")
}

/**
 * Orientation fix for every garden splat (Bird, Creek, Brush, trash splats).
 * PICO reads our exported SPZ rotated 180 deg about Z (x and y negated) - verified on the emulator,
 * where the particle cloud (our own Y-up data) lines up with the splat only after this turn.
 * Splats also ignore their parent's transform, so the splat gets the parent's world transform directly
 * and must be added to the scene as a top-level entity.
 */
fun placeSplat(splat: Entity, parent: Entity) {
    val rt = parent.components[TransformComponent::class.java]
    val pos = rt?.position ?: Vector3(0f, 0f, 0f)
    val rot = rt?.quaternion ?: Quat.identity()
    val scl = rt?.scaleVector ?: Vector3(1f, 1f, 1f)
    splat.components[TransformComponent::class.java]?.apply {
        setPosition(pos); setScaleVector(scl)
        setQuaternion(if (SPLATS_PRE_FIXED) rot else rot.times(Quat(Vector3(0f, 0f, 1f), Math.PI.toFloat())))
    }
}

/** returns (modelCount, stillVisibleCount, collisionCount). stillVisibleCount must be 0. */
private fun setupOccluders(root: Entity): Triple<Int, Int, Int> {
    var models = 0; var visible = 0; var cols = 0
    fun walk(e: Entity) {
        val model = e.components[ModelComponent::class.java]
        if (model != null) {
            models++
            try {
                e.components[CollisionComponent::class.java] =
                    CollisionComponent(listOf(ShapeResource.createStaticMesh(model.mesh)), PhysicsMaterialResource())
                cols++
            } catch (t: Throwable) {
                Log.e(TAG, "collision failed on entity", t)
            }
            if (!OCCLUDER_DEPTH_ONLY) model.isVisible = false
            if (model.isVisible) visible++
        }
        for (c in e.getChildren()) walk(c)
    }
    walk(root)
    return Triple(models, visible, cols)
}
