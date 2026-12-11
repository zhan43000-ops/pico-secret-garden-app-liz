package com.example.secretgarden.scenes.garden

import android.content.Context
import android.util.Log
import com.example.secretgarden.scenes.intro.ParticleIntro
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2

/**
 * 秘密花园场景：与花园源项目 HomeStage 的 CHUNKS+BLOCKS 分支一致——暗色天空球 + BlockLoader
 * （先粒子开场聚合成鸟门，再依次常驻 Bird / Creek / Brush 三块，并沿 tour 漫游）。
 */
object GardenScene {
    private const val TAG = "GardenScene"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    suspend fun mount(ctx: Context, content: SpatialViewContent, onGardenReady: () -> Unit) {
        runCatching {
            val skyMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(0.035f, 0.06f, 0.07f, 1f))
                setCullingMode(MaterialCullingMode.FRONT)
            }
            val sky = Entity()
            sky.components[ModelComponent::class.java] = ModelComponent(MeshResource.createSphere(300f), skyMat)
            content.addEntity(sky)
        }.onFailure { Log.e(TAG, "sky failed", it) }
        val root = Entity(); content.addEntity(root)
        val (head, yaw) = readHead()
        BlockLoader.start(ctx, content, root, head, yaw)
        scope.launch {
            delay(500)
            while (ParticleIntro.isRunning) delay(100)
            onGardenReady()
        }
    }

    /** 真实头显位置与朝向（取不到时退回 1.6 m、yaw 0）。同花园源项目 HomeStage.readHead。 */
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
}
