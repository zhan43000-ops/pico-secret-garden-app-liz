package com.example.secretgarden

import android.content.Context
import android.util.Log
import com.example.secretgarden.audio.SoundEngine
import com.example.secretgarden.platform.HandPermission
import com.example.secretgarden.scenes.garden.BlockLoader
import com.example.secretgarden.scenes.garden.Boat
import com.example.secretgarden.scenes.garden.GardenScene
import com.example.secretgarden.scenes.garden.Interact
import com.example.secretgarden.scenes.reality.RealityScene
import com.example.secretgarden.scenes.intro.ParticleIntro
import com.example.secretgarden.scenes.subway.SubwayScene
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 场景导演：在同一个 Stage / SpatialView 里挂载、卸载各场景的根实体。
 * 流程：地铁开场 →（轻触第一章文字，地铁自己播放退场：绘本飞向观者、粒子飘散、变黑、"第 一 章"）
 *       → 粒子开场过渡（白色散点聚合成鸟门）→ 秘密花园。
 *
 * 花园里的垃圾全部捡完 → 弹窗 [ReturnPopup] → 闭眼 → 白天的地铁（SubwayScene day）→ 绘本再次落下，开启第二章。
 *
 * 轻触第二章文字 → 睁开眼是真实的房间（RealityScene，现实增强）→ 找到漩涡 → 再次进入花园（垃圾已捡完、花开着）→ 弹窗可回到房间。
 *
 * Stage 用 Mixed（见 AndroidManifest）：不会因为离开安全区而隐藏 3D 内容；
 * 外面包一层半径 [SKY_R] m、只画内表面（剔除 FRONT）的暗色天空球，看不到透视画面，效果接近全沉浸。
 * 拖拽笼：世界原点周围 6 块 10 m × 10 m × 1 cm 的隐形碰撞板拼成正方体，接收拖拽手势，
 *       把位移加到当前场景（地铁根实体 / 花园分块），用"山就我"的方式在模拟器里漫游。
 *
 * 调试（getExternalFilesDir 下的文件）：
 *   start     内容为 "garden" 时跳过地铁直接进花园；"day" 时直接进白天地铁；"real" 时直接进第二章
 *   autoplay  存在时自动模拟双手对齐、自动轻触第一章、自动点弹窗的"回到地铁"（模拟器截图用）
 */
object SceneDirector {
    private const val TAG = "SceneDirector"
    private const val SKY_R = 40f
    const val CAGE_NAME = "drag_cage"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    lateinit var cfg: SceneConfig
        private set
    private lateinit var app: Context
    private lateinit var content: SpatialViewContent
    var current: String = ""
        private set
    private var subway: SubwayScene? = null
    private var switching = false
    private var sky: Entity? = null
    private val cage = Entity().also { it.setName(CAGE_NAME) }
    /** 拖拽累计位移（m，Stage 坐标） */
    var shift = Vector3(0f, 0f, 0f)
        private set

    private fun exportIcons() {
        val tap = com.example.secretgarden.scenes.garden.TapIcon; val w = com.example.secretgarden.scenes.garden.WalkHint
        Glass.export(app, mapOf(
            "tap_board" to tap.bitmap("捏一下 · 上船", Glass.Icon.BOAT), "tap_boat_far" to tap.bitmap("走近后可上船", Glass.Icon.BOAT),
            "tap_vortex" to tap.bitmap("捏一下 · 回秘密花园", Glass.Icon.FLOWER), "tap_train" to tap.bitmap("捏一下 · 回到地铁", Glass.Icon.TRAIN),
            "tap_room" to tap.bitmap("捏一下 · 回到房间", Glass.Icon.ROOM), "tap_stay" to tap.bitmap("摊开手掌 · 再逛逛", Glass.Icon.PALM),
            "label_searching" to com.example.secretgarden.scenes.subway.handLabel("左手 识别中"), "label_aligning" to com.example.secretgarden.scenes.subway.handLabel("右手 对齐中 60%"), "label_done" to com.example.secretgarden.scenes.subway.handLabel("右手 ✓已对齐"),
            "card_garden" to com.example.secretgarden.scenes.garden.welcome(w.WELCOME), "card_chapter2" to com.example.secretgarden.scenes.garden.welcome(RealityScene.INTRO),
            "card_again" to com.example.secretgarden.scenes.garden.short(w.AGAIN), "card_dock" to com.example.secretgarden.scenes.garden.short(w.DOCK), "card_swim" to com.example.secretgarden.scenes.garden.short(w.SWIM), "card_boat" to com.example.secretgarden.scenes.garden.short(w.BOAT),
            "popup_return" to ReturnPopup.popup(false), "popup_room" to ReturnPopup.popup(true)))
    }

    suspend fun start(ctx: Context, c: SpatialViewContent) {
        app = ctx; content = c; cfg = SceneConfig.load(ctx)
        if (debugFile("icons") != null) withContext(Dispatchers.Default) { exportIcons() }
        ParticleIntro.ASSEMBLE = cfg.f("intro", "assemble", ParticleIntro.ASSEMBLE)
        ParticleIntro.WINDOW = cfg.f("intro", "window", ParticleIntro.WINDOW)
        ParticleIntro.SPLAT_FADE_START = cfg.f("intro", "splatFadeStart", ParticleIntro.SPLAT_FADE_START)
        ParticleIntro.SPLAT_FADE = cfg.f("intro", "splatFade", ParticleIntro.SPLAT_FADE)
        ParticleIntro.MESH_DELAY = cfg.f("intro", "meshDelay", ParticleIntro.MESH_DELAY)
        ParticleIntro.MESH_FADE = cfg.f("intro", "meshFade", ParticleIntro.MESH_FADE)
        ParticleIntro.POINTS_FADE = cfg.f("intro", "pointsFade", ParticleIntro.POINTS_FADE)
        System.register(DirectorSystem::class.java)
        addSky(); addCage()
        val first = debugFile("start") ?: cfg.order.first()
        Log.i(TAG, "start order=${cfg.order} first=$first")
        // 等用户回答手部权限弹窗再开场（最多 2 分钟），否则开场动画会在弹窗后面播完
        val t0 = android.os.SystemClock.elapsedRealtime()
        while ((!HandPermission.granted(app) || !autoplay) && !HandPermission.answered && android.os.SystemClock.elapsedRealtime() - t0 < 120000) delay(100)
        Log.i(TAG, "hand permission granted=${HandPermission.granted(app)}")
        when (first) { "subway" -> mountSubway(); "day" -> mountDaySubway(); "real" -> mountReality(); else -> mountGarden() }
    }

    fun debugFile(name: String): String? =
        runCatching { java.io.File(app.getExternalFilesDir(null), name).readText().trim() }.getOrNull()

    val autoplay: Boolean get() = runCatching { java.io.File(app.getExternalFilesDir(null), "autoplay").exists() }.getOrDefault(false)

    /** Mixed 模式下遮住透视画面的天空球（花园挂载后由花园自己的天光穹顶接管） */
    private fun addSky() {
        runCatching {
            val m = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(0.02f, 0.025f, 0.022f, 1f)); setCullingMode(MaterialCullingMode.FRONT); setApplyToneMapping(false)
            }
            val e = Entity(); e.setName("director_sky")
            e.components[ModelComponent::class.java] = ModelComponent(MeshResource.createSphere(SKY_R), m)
            content.addEntity(e); sky = e
        }.onFailure { Log.e(TAG, "sky failed", it) }
    }

    private fun addCage() {
        runCatching {
            val o = cage.convertPositionFrom(Vector3(0f, 0f, 0f), null)   // Stage 世界原点
            (cage.components[TransformComponent::class.java] ?: TransformComponent().also { cage.components.set(it) }).setPosition(o)
            val h = 5f; val s = 10f; val th = 0.01f
            for ((p, size) in listOf(
                Vector3(h, 0f, 0f) to Vector3(th, s, s), Vector3(-h, 0f, 0f) to Vector3(th, s, s),
                Vector3(0f, h, 0f) to Vector3(s, th, s), Vector3(0f, -h, 0f) to Vector3(s, th, s),
                Vector3(0f, 0f, h) to Vector3(s, s, th), Vector3(0f, 0f, -h) to Vector3(s, s, th))) {
                val wall = Entity(); wall.setName(CAGE_NAME)
                (wall.components[TransformComponent::class.java] ?: TransformComponent().also { wall.components.set(it) }).setPosition(p)
                wall.components.set(InteractableComponent())
                wall.components.set(CollisionComponent(listOf(ShapeResource.createBox(size)), PhysicsMaterialResource()))
                cage.addChild(wall)
            }
            content.addEntity(cage)
            Log.i(TAG, "drag cage at $o")
        }.onFailure { Log.e(TAG, "cage failed", it) }
    }

    fun isCage(e: Entity?): Boolean = e?.getName() == CAGE_NAME

    private val emulator = android.os.Build.HARDWARE.let { it == "ranchu" || it == "goldfish" }

    /** 拖拽笼收到的位移（m）。乘以 scenes.json 的 drag.gain 后加到当前场景。 */
    fun onDrag(dx: Float, dy: Float, dz: Float) {
        // 真机上车厢不允许被拖动：捏手误触会把画面拖偏、露出边缘（模拟器里仍用拖拽代替走动）
        if (current == "subway" && !emulator) return
        val g = cfg.f("drag", "gain", 2f)
        if (current == "garden") { val k = cfg.f("garden", "dragGain", 1.2f); BlockLoader.drag(dx * k, dz * k); return }      // 花园里只水平走动，高度贴地
        shift = Vector3(shift.x + dx * g, shift.y + dy * g, shift.z + dz * g)
        subway?.shift = shift
    }

    private suspend fun mountSubway() {
        current = "subway"
        val s = SubwayScene(app, cfg)
        subway = s
        s.shift = shift
        s.mount(content) { requestNext() }
    }

    private suspend fun mountGarden() {
        current = "intro"
        BlockLoader.eye = cfg.f("garden", "eyeHeight", BlockLoader.eye)
        BlockLoader.paddleSpeed = cfg.f("garden", "paddleSpeed", BlockLoader.paddleSpeed)
        BlockLoader.paddleBoatSpeed = cfg.f("garden", "paddleBoatSpeed", BlockLoader.paddleBoatSpeed)
        BlockLoader.waterDrop = cfg.f("garden", "waterDrop", BlockLoader.waterDrop)
        // 花园一开始（粒子还在聚合时）背景音就淡入，地铁声淡出
        SoundEngine.fxGain = cfg.f("garden", "fxGain", 1f)
        SoundEngine.trainTarget = 0f; SoundEngine.natureTarget = 0f; SoundEngine.enterGarden(app, cfg.f("garden", "musicGain", 0.8f))
        GardenScene.mount(app, content) {
            current = "garden"; Log.i(TAG, "scene=garden")
            // 先让"花园重新焕发了生机"停留几秒，再弹窗
            if (Interact.revisit) scope.launch { delay((cfg.f("reality", "backAsk", 45f) * 1000).toLong()); showPopup() }
            else Interact.onAllPicked = { scope.launch { delay(4500); showPopup() } }
        }
        sky?.let { runCatching { content.removeEntity(it) } }; sky = null   // 花园有自己的天空
    }

    private var popup: ReturnPopup? = null

    /** 全部垃圾捡完：在用户面前弹出"回到地铁"；选"再逛逛"则收起，过 [popupAgain] 秒再问一次 */
    private fun showPopup() {
        if (current != "garden" || popup != null || switching) return
        Log.i(TAG, "all litter picked -> popup")
        BlockLoader.hideHint = true
        SoundEngine.chapter()
        popup = ReturnPopup(content, Interact.revisit, palmUp = { BlockLoader.palmUp }, onReturn = { returnToSubway() }, onStay = {
            popup = null
            scope.launch { delay((cfg.f("daySubway", "popupAgain", 60f) * 1000).toLong()); showPopup() }
        })
        if (autoplay) scope.launch { delay(4000); popup?.choose(true) }
    }

    /** 花园 → 白天地铁：眼前渐黑（闭眼）→ 卸载花园 → 搭好车厢 → 由车厢的睁眼动画接上 */
    private fun returnToSubway() {
        if (switching || current != "garden") return
        switching = true; current = "returning"
        scope.launch {
            SoundEngine.gardenTarget = 0f; SoundEngine.muffle = 0f
            val fade = FadeSphere(content)
            val toRoom = Interact.revisit
            fade.run(1f, 1.4f)
            popup?.close(); popup = null
            GardenScene.unmount(content)
            if (toRoom) { Interact.revisit = false; delay(300); mountReality(); fade.run(0f, 1.6f); fade.remove(); switching = false; return@launch }
            addSky()
            Log.i(TAG, "garden unmounted -> day subway")
            delay(300)
            mountDaySubway()
            delay(200)
            fade.remove()
            switching = false
        }
    }

    private suspend fun mountDaySubway() {
        shift = Vector3(0f, 0f, 0f)
        val s = SubwayScene(app, cfg, day = true)
        subway = s
        s.mount(content) { onChapter2(s) }
        SoundEngine.trainTarget = 0.45f; SoundEngine.natureTarget = 0.6f; SoundEngine.masterTarget = 0.9f; SoundEngine.enterDay(app)
        current = "subway"
        Log.i(TAG, "scene=day subway")
    }

    private var reality: RealityScene? = null

    /** 轻触第二章文字：闭眼 → 收走车厢 → 睁眼，看到的是头显拍到的真实房间 */
    private fun onChapter2(s: SubwayScene) {
        if (switching || current != "subway") return
        switching = true; current = "returning"
        scope.launch {
            val fade = FadeSphere(content)
            fade.run(1f, 1.3f)
            s.unmount(content); subway = null
            mountReality()
            delay(250)
            fade.run(0f, 1.8f); fade.remove()
            switching = false
        }
    }

    private suspend fun mountReality() {
        sky?.let { runCatching { content.removeEntity(it) } }; sky = null          // 撤掉天空球，露出透视画面
        shift = Vector3(0f, 0f, 0f)
        SoundEngine.enterGarden(app, 0f); SoundEngine.enterDay(app); SoundEngine.trainTarget = 0f; SoundEngine.natureTarget = 0f
        val r = RealityScene(app, content) { enterVortex() }
        r.mount(); reality = r; current = "reality"
        Log.i(TAG, "scene=reality")
    }

    /** 漩涡 → 秘密花园：闭眼后由花园自己的粒子开场接上 */
    private fun enterVortex() {
        if (switching || current != "reality") return
        switching = true; current = "returning"
        scope.launch {
            val fade = FadeSphere(content); fade.run(1f, 1.2f)
            reality?.unmount(); reality = null
            addSky(); Interact.revisit = true
            mountGarden()
            fade.run(0f, 1f); fade.remove()
            switching = false
        }
    }

    fun onTap(e: Entity?) {
        if (isCage(e)) return
        popup?.let { if (it.onTap(e)) return }
        if (e?.getName() == com.example.secretgarden.scenes.garden.WalkHint.NAME) { BlockLoader.tapHint = true; reality?.tapHint = true; return }
        if (current == "reality") { reality?.onTap(e); return }
        if (current == "subway") subway?.onTap(e)
        else if (e != null && Boat.isTarget(e)) BlockLoader.boatToggle = true   // 12-11 上/下叶子船
        else if (e != null && Interact.isTarget(e)) Interact.onTap(e)
    }

    /** 地铁退场播完（车厢已变暗，投影粒子正在飘散）→ 卸载地铁、挂载花园（花园先跑粒子开场），粒子飘完后收走。 */
    fun requestNext() {
        if (switching || current != "subway" || subway?.day == true) return
        switching = true
        scope.launch {
            val s = subway ?: return@launch
            s.unmount(content)
            subway = null
            Log.i(TAG, "subway unmounted -> intro")
            // 投影粒子继续向四周飘散、变白、绕着观者转；花园的粒子亮起来之后它们才淡出，中间没有黑屏
            val t0 = android.os.SystemClock.elapsedRealtime(); var last = t0; var logged = false
            launch { mountGarden() }
            while (true) {
                val now = android.os.SystemClock.elapsedRealtime()
                val lit = ParticleIntro.elapsed > 0.9f || now - t0 > 12000
                if (lit && !logged) { logged = true; Log.i(TAG, "hand-off to garden particles after ${now - t0} ms") }
                if (s.tickLeftover((now - last) / 1000f, lit)) break
                last = now
                delay(16)
            }
            runCatching { content.removeEntity(s.overlay) }; runCatching { s.overlay.destroy(true) }
            switching = false
        }
    }

    internal fun tick(dt: Float) {
        popup?.tick(dt)
        subway?.tick(dt)
        reality?.tick(dt)
    }
}

class DirectorSystem : System() {
    override fun update(context: SceneUpdateContext) = SceneDirector.tick(context.deltaTime)
}
