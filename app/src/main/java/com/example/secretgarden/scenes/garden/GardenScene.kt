package com.example.secretgarden.scenes.garden

import android.content.Context
import android.util.Log
import com.example.secretgarden.scenes.intro.ParticleIntro
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2

/**
 * 秘密花园场景：天光穹顶 + BlockLoader
 * （粒子开场成形 → 合并后的高斯花园淡入 → 模型 → 发光和垃圾道具 → 自由行走）。
 */
object GardenScene {
    private const val TAG = "GardenScene"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    suspend fun mount(ctx: Context, content: SpatialViewContent, onGardenReady: () -> Unit) {
        val (head, yaw) = readHead()
        stopped = false
        runCatching {
            val dome = SkyDome(ctx, head)
            content.addEntity(dome.entity); domeEntity = dome.entity
            ParticleIntro.onProgress = dome::light
            if (java.io.File(ctx.getExternalFilesDir(null), "at").exists() || java.io.File(ctx.getExternalFilesDir(null), "nointro").exists()) dome.light(1f)
        }.onFailure { Log.e(TAG, "sky dome failed", it) }
        val root = Entity(); content.addEntity(root); rootEntity = root
        BlockLoader.start(ctx, content, root, head, yaw)
        scope.launch {
            delay(500)
            while (ParticleIntro.isRunning) delay(100)
            if (!stopped) onGardenReady()
        }
    }

    private var rootEntity: Entity? = null
    private var domeEntity: Entity? = null
    private var stopped = false

    /** 卸载整座花园，释放高斯和模型（回到地铁前调用） */
    fun unmount(content: SpatialViewContent) {
        stopped = true
        BlockLoader.stop(content)
        for (e in listOfNotNull(rootEntity, domeEntity)) { runCatching { content.removeEntity(e) }; runCatching { e.destroy(true) }.onFailure { Log.w(TAG, "destroy", it) } }
        rootEntity = null; domeEntity = null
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
