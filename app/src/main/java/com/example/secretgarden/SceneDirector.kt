package com.example.secretgarden

import android.content.Context
import android.util.Log
import com.example.secretgarden.scenes.garden.GardenScene
import com.example.secretgarden.scenes.intro.ParticleIntro
import com.example.secretgarden.scenes.subway.SubwayScene
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 场景导演：在同一个 Stage / SpatialView 里挂载、卸载各场景的根实体，并做交叉淡入淡出。
 * 流程：地铁开场 →（轻触第一章文字）→ 粒子开场过渡 → 秘密花园。
 * 粒子开场与花园共享花园坐标系（粒子聚合成鸟门场景，随后花园分块常驻），所以 intro 由 GardenScene 启动。
 *
 * 调试（getExternalFilesDir 下的文件）：
 *   start     内容为 "garden" 时跳过地铁直接进花园
 *   autoplay  存在时自动模拟双手对齐、自动轻触第一章（模拟器截图用）
 */
object SceneDirector {
    private const val TAG = "SceneDirector"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var cfg: SceneConfig
        private set
    private lateinit var app: Context
    private lateinit var content: SpatialViewContent
    var current: String = ""
        private set
    private var subway: SubwayScene? = null
    private var switching = false

    suspend fun start(ctx: Context, c: SpatialViewContent) {
        app = ctx; content = c; cfg = SceneConfig.load(ctx)
        ParticleIntro.ASSEMBLE = cfg.f("intro", "assemble", ParticleIntro.ASSEMBLE)
        ParticleIntro.WINDOW = cfg.f("intro", "window", ParticleIntro.WINDOW)
        ParticleIntro.SPLAT_FADE_START = cfg.f("intro", "splatFadeStart", ParticleIntro.SPLAT_FADE_START)
        ParticleIntro.SPLAT_FADE = cfg.f("intro", "splatFade", ParticleIntro.SPLAT_FADE)
        ParticleIntro.POINTS_FADE = cfg.f("intro", "pointsFade", ParticleIntro.POINTS_FADE)
        System.register(DirectorSystem::class.java)
        val first = debugFile("start") ?: cfg.order.first()
        Log.i(TAG, "start order=${cfg.order} first=$first")
        if (first == "subway") mountSubway() else mountGarden()
    }

    fun debugFile(name: String): String? =
        runCatching { java.io.File(app.getExternalFilesDir(null), name).readText().trim() }.getOrNull()

    val autoplay: Boolean get() = runCatching { java.io.File(app.getExternalFilesDir(null), "autoplay").exists() }.getOrDefault(false)

    private suspend fun mountSubway() {
        current = "subway"
        val s = SubwayScene(app, cfg)
        subway = s
        s.mount(content) { requestNext() }
    }

    private suspend fun mountGarden() {
        current = "intro"
        GardenScene.mount(app, content) { current = "garden"; Log.i(TAG, "scene=garden") }
    }

    fun onTap(e: Entity?) {
        if (current == "subway") subway?.onTap(e)
        else if (e != null && com.example.secretgarden.scenes.garden.Boat.isTarget(e)) com.example.secretgarden.scenes.garden.BlockLoader.boatToggle = true   // 12-11 上/下叶子船
        else if (e != null && com.example.secretgarden.scenes.garden.Interact.isTarget(e)) com.example.secretgarden.scenes.garden.Interact.onTap(e)
    }

    /** 地铁 → 粒子开场：地铁根实体淡出并卸载，再挂载花园（花园先跑粒子开场）。 */
    fun requestNext() {
        if (switching || current != "subway") return
        switching = true
        scope.launch {
            val s = subway ?: return@launch
            val fade = cfg.f("transition", "subwayFadeOut", 1.6f)
            val root = s.root
            val oc = OpacityControllerComponent(1f)
            root.components[OpacityControllerComponent::class.java] = oc
            val t0 = android.os.SystemClock.elapsedRealtime()
            while (true) {
                val k = ((android.os.SystemClock.elapsedRealtime() - t0) / 1000f / fade).coerceIn(0f, 1f)
                root.components[OpacityControllerComponent::class.java]?.opacity = 1f - k * k * (3 - 2 * k)
                if (k >= 1f) break
                delay(16)
            }
            delay((cfg.f("transition", "blackHold", 0.4f) * 1000).toLong())
            s.unmount(content)
            subway = null
            Log.i(TAG, "subway unmounted -> intro")
            mountGarden()
            switching = false
        }
    }

    internal fun tick(dt: Float) {
        subway?.tick(dt)
    }
}

class DirectorSystem : System() {
    override fun update(context: SceneUpdateContext) = SceneDirector.tick(context.deltaTime)
}
