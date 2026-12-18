package com.example.secretgarden.scenes.subway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Log
import com.example.secretgarden.SceneConfig
import com.example.secretgarden.SceneDirector
import com.example.secretgarden.audio.SoundEngine
import com.example.secretgarden.scenes.reality.HeldBouquet
import com.example.secretgarden.scenes.subway.Geo.add
import com.example.secretgarden.scenes.subway.Geo.mul
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 地铁开场（网页 index.html 的原生重做；静态布局沿用 SubwayStagePreview/content/SubwayScene.kt）。
 * 单位 m，root 原点在脚下地面，+Y 上，-Z 向前，眼睛在 (0, EYE_Y, 0)；启动时按头显位置整体平移。
 *
 * 时间线（与网页一致）：
 *  "夜 行 列 车" 标题卡 → 车厢从黑暗中淡入 → 2.5 s 后报站"列车前方到站，秘密花园。"
 *  → [handsDelay] 秒后双手引导 → 对齐、锁定 → 碎裂飘散 → 锁定后第 [bookDelayAfterLock] 秒绘本升起翻开（阅读角度）
 *  → 第一章投影浮起（书本放平、略下沉；粒子从书页螺旋升起汇成池塘插画，光锥、花粉、花瓣、蝴蝶、发光文字）
 *  → 轻触文字 → 绘本放大飞向观者、粒子向上飘散、车厢变黑、"第 一 章" 标题 → SceneDirector 切到粒子开场 / 花园
 * 点右页（第二章）：书页轻摇，提示"第二章 尚未开启 · 敬请期待"。
 * 声音：轰鸣 / 轮轨 / 隧道掠过 / 报站 / 八音盒 / 鸟鸣 / 锁定提示（SoundEngine）。
 *
 * [day] = true：捡完花园里的垃圾后回到的白天车厢（用户给的画面，见 tools/day_subway）。
 *  没有乘客、反光人物和双手对位；窗外天空、树林是两层各自转动的圆筒；睁眼后面前出现捧花的手，
 *  真实右手与画中捧花的手对齐后，画面碎成光点，真手上出现跟随的立体花束（[HeldBouquet]，与第二章同一束），
 *  阳光光斑（[DayLight]）和窗外景色随列车水平后退；随后绘本再次从天而降、自动翻开，升起第二章投影；轻触文字 → [mount] 的 next 回调。
 */
class SubwayScene(private val ctx: Context, cfg: SceneConfig, val day: Boolean = false) {
    companion object {
        private const val TAG = "SubwayScene"

        // 全景弧面（与网页 curvePos 相同）
        private const val D = 1.4f
        private const val RH = 2.4f
        private const val RV = 1.8f
        private const val X0 = -1152f
        private const val Y0 = -421f
        private const val X1 = 3016f
        private const val Y1 = 1309f
        private const val CX = 1000f
        private const val CY = 632f

        // 书
        private const val BW = 0.33f
        private const val BH = 0.355f
        private const val BT = 0.034f
        private const val TILT = 1.30f          // 平放（投影时）
        private const val READ_TILT = 0.32f     // 阅读角度（刚翻开时）
    }

    private val eyeY = cfg.f("subway", "eyeY", 1.25f)
    private val eyesClosed = cfg.f("subway", "eyesClosed", 1.6f)
    private val eyesOpen = cfg.f("subway", "eyesOpen", 4.2f)
    private val handsDelay = cfg.f("subway", "handsDelay", 4f)
    private val bookDelay = cfg.f("subway", "bookDelayAfterLock", 9f)
    private val bookRise = cfg.f("subway", "bookFall", 2.8f)
    private val bookOpen = cfg.f("subway", "bookOpen", 1.6f)
    private val autoHolo = cfg.f("subway", "autoChapterAfterOpen", 1.2f)
    private val exitDur = cfg.f("subway", "exitDuration", 2.2f)

    val root = Entity().also { it.setName("SubwayRoot") }
    /** 标题卡、第一章标题：不受车厢淡入淡出影响，地铁卸载后由 SceneDirector 收走 */
    val overlay = Entity().also { it.setName("SubwayOverlay") }
    private val eye = Vector3(0f, eyeY, 0f)
    private var k = 0.0012f
    private lateinit var panoMat: UnlitMaterial
    private lateinit var panoEntity: Entity
    private lateinit var surroundMat: UnlitMaterial
    private val planeMats = ArrayList<UnlitMaterial>()
    /** 车厢画面（全景 + 四周补边 + 反光人物），以眼睛为中心整体放大 */
    private val carriage = Entity().also { it.setName("carriage") }
    private var panoScale = cfg.f("subway", "panoScale", 1.5f)
    // 头部可移动范围（米）：范围内正常有视差，超出后整个场景跟着头走，看不到画面边缘
    private var headX = cfg.f("subway", "headLimitX", 0.25f)
    private var headY = cfg.f("subway", "headLimitY", 0.2f)
    private var headZ = cfg.f("subway", "headLimitZ", 0.2f)
    private var origin = Vector3(0f, 0f, 0f)
    private var sceneYaw = 0f                // 场景正面朝向 = 睁眼前用户面朝的方向
    /** 整体下移，看画面时不用抬头：nearDrop = 双手 / 绘本 / 投影，carriageDrop = 车厢画面额外下移（m） */
    private var nearDrop = if (day) cfg.f("daySubway", "nearDrop", 0.17f) else cfg.f("subway", "nearDrop", 0.07f)
    private var carriageDrop = if (day) cfg.f("daySubway", "carriageDrop", 0.55f) else cfg.f("subway", "carriageDrop", 0.45f)
    /** 车厢画面整体往前推远（m）：面前留出空间，不拥挤 */
    private var carriageBack = if (day) cfg.f("daySubway", "carriageBack", 0.9f) else 0f
    private var offHeightT = 0f; private var settling = false      // 坐下 / 站起后，场景高度慢慢跟到新的眼睛高度
    private var slowFrame = false            // 卡顿帧之间头可能已经转了很多，不当作跳变
    private var lastYaw = 0f; private var lastHead: Vector3? = null
    private var anchor: Vector3? = null      // 睁眼前最后一刻的头部位置
    private var tuneT = 0f; private var tuneText = ""; private var headLogT = 0f
    private var refl: ReflectionHead? = null
    private var hands: HandGuide? = null
    // 白天：窗外两层圆筒 + 拿花的手
    private var skyRing: Entity? = null; private var treeRing: Entity? = null
    private val outsideMats = ArrayList<UnlitMaterial>()
    private var bouquet: HeldBouquet? = null
    private var light: DayLight? = null
    private val treeSpeed = cfg.f("daySubway", "treeSpeed", 9f)       // 窗外树林后退速度（度/秒）
    private val skySpeed = cfg.f("daySubway", "skySpeed", 0.4f)
    private val dayBookDelay = cfg.f("daySubway", "bookDelay", 7f)    // 花束到手后多久绘本落下
    private val dayHandsDelay = cfg.f("daySubway", "handsDelay", 1.5f)
    private lateinit var book: Entity
    private lateinit var rightPage: Entity
    private lateinit var haloMat: UnlitMaterial
    private lateinit var holo: HoloProjection
    private lateinit var dust: QuadParticles
    private val dustR = FloatArray(140 * 4)
    private val lids = Entity().also { it.setName("eyelids") }
    private lateinit var lidTop: Entity
    private lateinit var lidBottom: Entity
    private val bookMats = ArrayList<UnlitMaterial>()
    private var dark = 0f
    private lateinit var hintMat: UnlitMaterial
    private lateinit var hint: Entity
    private val bookSpine = if (day) Vector3(0f, eyeY - 0.30f, -0.86f) else Vector3(0f, eyeY - 0.32f, -0.70f)
    private val u = Vector3(0f, cos(TILT), -sin(TILT))      // 书页"向上"方向（平放时后倾）
    private val n = Vector3(0f, sin(TILT), cos(TILT))       // 书页法线

    private val hmd = HMDTrackingProvider()
    private var handTracker: HandTrackingProvider? = null
    private var onNext: () -> Unit = {}

    // 位置：base = Stage 原点 + 头显平移；shift = 拖拽笼的整体位移；sway = 车厢晃动
    private var base = Vector3(0f, 0f, 0f)
    var shift = Vector3(0f, 0f, 0f)

    enum class Phase { EYES, FREE, EXIT, DONE }
    var phase = Phase.EYES
        private set
    @Volatile private var built = false
    private var time = 0f
    private var phaseT = 0f
    private var freeT = 0f
    private var announced = false
    private var lockAt = -1f
    private var awayT = 0f; private var tickT = 0f      // 用户背对场景多久了（先启动 app 后戴头显时，画面会落在背后）
    private var bookT = -1f
    private var bookOpened = false
    private var tilt = READ_TILT
    private var drop = 0f
    private var page2Shake = 0f
    private var hintT = 0f
    private var autoSimDone = false
    private var tapped = false
    private var readyAt = -1f
    /** 自动播放时投影停留多久再自动点击（调试文件 taphold 可改，用于截图） */
    private val tapHold = SceneDirector.debugFile("taphold")?.toFloatOrNull() ?: 6f
    // 列车：轨缝颠簸、弯道侧倾、会车
    private var nextBump = 1.5f; private val bumps = ArrayList<Float>(); private var bumpY = 0f; private var bumpV = 0f
    private var lean = 0f; private var leanT = 0f; private var nextCurve = 14f
    private var passT = 8f; private var whooshed = false
    private var nextChirp = 0f

    suspend fun mount(content: SpatialViewContent, next: () -> Unit) {
        onNext = next
        build()
        built = true
        content.addEntity(root)
        content.addEntity(overlay)
        // SpatialView 自身有原点偏移：先把根实体对齐到 Stage 世界原点（脚下地面），再按头显位置平移
        val o = root.convertPositionFrom(Vector3(0f, 0f, 0f), null)
        base = o; origin = o; applyPose()
        poseLids(0f, null)
        // 花园里途中才会用到的贴图（开花特效、剧情字幕、小船图标）在地铁阶段提前建好，避免花园满载时新建贴图卡住主线程
        runCatching { com.example.secretgarden.scenes.garden.GardenBloom.prewarm(); com.example.secretgarden.Subtitle.prewarm(); com.example.secretgarden.scenes.garden.TapIcon.prewarm(); com.example.secretgarden.ReturnPopup.prewarm() }.onFailure { Log.e(TAG, "prewarm", it) }
        runCatching { hmd.start() }.onFailure { Log.e(TAG, "hmd start failed", it) }
        startHands()
        val pose = withTimeoutOrNull(3000) { runCatching { hmd.dataFlow.first { it.hmdPose.position.y > 0.3f }.hmdPose.position }.getOrNull() }
        Log.i(TAG, "mounted; HMD position=$pose origin=$o")
        if (pose != null) { followHead(pose, runCatching { hmd.latestData?.hmdPose?.rotation }.getOrNull()); applyPose() }
        SoundEngine.trainTarget = 1f; SoundEngine.natureTarget = 0f
        SoundEngine.start(ctx)
    }

    fun unmount(content: SpatialViewContent) {
        runCatching { hmd.stop() }; runCatching { handTracker?.stop() }
        runCatching { content.removeEntity(root) }
        runCatching { root.destroy(true) }
    }

    /** 有权限才启动手部追踪 */
    private suspend fun startHands() {
        if (handTracker != null || !com.example.secretgarden.platform.HandPermission.granted(ctx)) return
        handTracker = runCatching { HandTrackingProvider().also { it.start() } }.onFailure { Log.w(TAG, "hand tracking unavailable", it) }.getOrNull()
        Log.i(TAG, "hand tracking started=${handTracker != null}")
    }

    /** 以眼睛为不动点缩放：正前方看到的构图不变，画面更大更远，头移动时更不容易露边 */
    private fun poseCarriage() = Geo.pose(carriage, add(mul(eye, 1f - panoScale), Vector3(0f, -carriageDrop, -carriageBack)), s = panoScale)

    /** 头部水平朝向（弧度，向左转为正） */
    private fun yawOf(q: Quat): Float = atan2(2f * (q.x * q.z + q.w * q.y), 1f - 2f * (q.x * q.x + q.y * q.y))
    private fun wrap(a: Float): Float { val t = 2f * PI.toFloat(); return a - t * floor((a + PI.toFloat()) / t) }

    private fun followHead(h: Vector3, q: Quat?) {
        if (anchor == null && h.y < 0.3f) return
        val yaw = if (q != null) yawOf(q) else lastYaw
        // 长按手柄 / 系统重新定位时坐标会瞬间跳变：重新对准用户正面
        val l = lastHead
        val jumped = l != null && !slowFrame && (Geo.len(Geo.sub(h, l)) > 0.3f || abs(wrap(yaw - lastYaw)) > 0.5f)
        // 闭眼时一直对准当前头部位置和朝向（刚戴上、坐下还在调整），睁眼后固定
        val dtA = (time - tickT).coerceIn(0f, 0.1f); tickT = time
        awayT = if (abs(wrap(yaw - sceneYaw)) > 1.3f && abs(wrap(yaw - lastYaw)) < 0.02f) awayT + dtA else if (abs(wrap(yaw - sceneYaw)) < 1.1f) 0f else awayT
        val behind = awayT > 1.5f          // 看向 75 度以外并停住 1.5 秒：把场景转到用户正面
        if (behind) { awayT = 0f; Log.i(TAG, "facing away -> recentered, yaw=%.0f".format(Math.toDegrees(yaw.toDouble()))) }
        if (anchor == null || jumped || behind || (phase == Phase.EYES && phaseT < eyesClosed)) {
            anchor = Vector3(h.x, h.y, h.z); sceneYaw = yaw
            if (jumped) Log.i(TAG, "head pose jumped -> recentered, yaw=%.0f".format(Math.toDegrees(yaw.toDouble())))
        }
        lastHead = Vector3(h.x, h.y, h.z); lastYaw = yaw
        // 头的高度偏离 8 cm 以上并保持 0.8 秒（坐下、站起，不是点头）：整个场景平滑地跟到新高度
        val dy = h.y - anchor!!.y
        offHeightT = if (abs(dy) > 0.08f) offHeightT + dtA else 0f
        if (offHeightT > 0.8f && !settling) { settling = true; Log.i(TAG, "height changed %.2f m -> following".format(dy)) }
        if (settling) { anchor = anchor!!.let { Vector3(it.x, it.y + dy * (dtA * 2.5f).coerceAtMost(1f), it.z) }; if (abs(dy) < 0.015f) settling = false }
        val a = anchor!!
        fun over(d: Float, lim: Float) = d - d.coerceIn(-lim, lim)
        // 在场景自己的左右 / 前后方向上限制活动范围
        val c = cos(sceneYaw); val sn = sin(sceneYaw); val dx = h.x - a.x; val dz = h.z - a.z
        val ex = over(c * dx - sn * dz, headX); val ez = over(sn * dx + c * dz, headZ)
        base = Vector3(
            origin.x + a.x + c * ex + sn * ez,
            origin.y + a.y - eyeY - nearDrop + over(h.y - a.y, headY),
            origin.z + a.z - sn * ex + c * ez)
    }

    /** 真机实时调参：files/tune 写入 JSON，如 {"panoScale":1.6,"headLimitX":0.3}，半秒内生效 */
    private fun pollTune(dt: Float) {
        tuneT += dt; if (tuneT < 0.5f) return; tuneT = 0f
        val t = SceneDirector.debugFile("tune") ?: return
        if (t == tuneText) return
        tuneText = t
        runCatching {
            val j = org.json.JSONObject(t)
            panoScale = j.optDouble("panoScale", panoScale.toDouble()).toFloat().coerceIn(0.8f, 2.3f)
            headX = j.optDouble("headLimitX", headX.toDouble()).toFloat().coerceAtLeast(0f)
            headY = j.optDouble("headLimitY", headY.toDouble()).toFloat().coerceAtLeast(0f)
            headZ = j.optDouble("headLimitZ", headZ.toDouble()).toFloat().coerceAtLeast(0f)
            nearDrop = j.optDouble("nearDrop", nearDrop.toDouble()).toFloat()
            carriageDrop = j.optDouble("carriageDrop", carriageDrop.toDouble()).toFloat()
            carriageBack = j.optDouble("carriageBack", carriageBack.toDouble()).toFloat()
            poseCarriage()
            Log.i(TAG, "tune near=$nearDrop carriage=$carriageDrop panoScale=$panoScale head=$headX,$headY,$headZ")
        }.onFailure { Log.w(TAG, "bad tune file", it) }
    }

    private fun applyPose() {
        val sway = Vector3(0.003f * sin(time * 0.61f) + lean * 0.003f, bumpY * 0.8f, 0f)
        val p = add(base, shift, sway)
        val face = Quat(Vector3(0f, 1f, 0f), sceneYaw)
        Geo.pose(root, p, face.times(Quat(Vector3(0f, 0f, 1f), lean * 0.003f)))
        Geo.pose(overlay, add(base, shift), face)
    }

    // ---------------- 搭建 ----------------
    private suspend fun build() {
        var tStep = android.os.SystemClock.elapsedRealtime()
        // 每步之间让出主线程，避免启动时"没有响应"
        suspend fun step(name: String) { val now = android.os.SystemClock.elapsedRealtime(); Log.i(TAG, "build $name ${now - tStep} ms"); kotlinx.coroutines.delay(1); tStep = android.os.SystemClock.elapsedRealtime() }
        if (day) {
            Geo.preload(ctx, listOf("day_pano.webp", "day_sky.jpg", "day_trees.png", "day_light.png").map { "subway/$it" },
                listOf("day_surround.jpg", "hand_day_l.png", "hand_day_r.png", "book_page1.jpg", "book_page2.jpg", "book_cover.jpg", "ch2_a.jpg").map { "subway/$it" })
            step("preload")
            buildOutside(); step("outside")
        }
        else root.addChild(ModelEntity(MeshResource.createSphere(8f), Geo.solid(Color4(0.05f, 0.06f, 0.055f, 1f))))
        panoMat = if (day) Geo.textured(Geo.bitmapStraight(ctx, "subway/day_pano.webp"), BlendingMode.TRANSPARENT)      // 窗玻璃处透明
            else Geo.textured(Geo.bitmap(ctx, "subway/pano_full.jpg"), BlendingMode.OPAQUE)
        panoEntity = ModelEntity(panoMesh(), panoMat)
        carriage.addChild(panoEntity)
        surroundMat = Geo.textured(Geo.bitmap(ctx, if (day) "subway/day_surround.jpg" else "subway/pano_surround.jpg"), BlendingMode.OPAQUE)
        val surround = ModelEntity(surroundMesh(), surroundMat)
        carriage.addChild(surround)
        // 12-18 头显反馈：低头 / 抬头时看到的是补边球面的模糊贴图，"很明显是一张贴图"。
        // 全景画面平视时只覆盖约下 40°、上 42°；在全景下沿、上沿接上真正的地板和天花板（颜色取自全景边缘，带细缝和明暗，外圈渐隐到补边球面）
        val panoSrc = if (day) Geo.bitmapStraight(ctx, "subway/day_pano.webp") else Geo.bitmap(ctx, "subway/pano_full.jpg")
        val floor = ModelEntity(planeMesh(eye.y + curve(CX, Y1, k).y, false), Geo.textured(planeTex(edgeColor(panoSrc, false), false), BlendingMode.TRANSPARENT).also { planeMats += it })
        val ceiling = ModelEntity(planeMesh(eye.y + curve(CX, Y0, k).y, day), Geo.textured(planeTex(edgeColor(panoSrc, true), true), BlendingMode.TRANSPARENT).also { planeMats += it })
        carriage.addChild(floor); carriage.addChild(ceiling)
        root.addChild(carriage); poseCarriage()
        step("pano")
        if (day) {
            light = DayLight(ctx) { x, y -> add(eye, mul(curve(X0 + x / 4096f * (X1 - X0), Y0 + y / 1700f * (Y1 - Y0), k), 0.992f)) }.also { carriage.addChild(it.entity) }
            step("light"); bouquet = HeldBouquet(true)
            step("light+bouquet")
        } else {
        refl = ReflectionHead(ctx, eye) { rx, ry -> curve(rx, ry, k) }.also { carriage.addChild(it.entity) }
        step("reflection")
        }
        hands = HandGuide(ctx, eye,
            SceneDirector.cfg.f("subway", "lockDuration", 1.6f), SceneDirector.cfg.f("subway", "shatterDuration", 1.6f),
            SceneDirector.cfg.f("subway", "simAlign", 1.2f),
            onLocked = { lockAt = time; hands?.let { h -> bouquet?.let { b -> b.form(h.grip); root.addChild(b.entity) } }; SoundEngine.lock(); Log.i(TAG, "hands locked at t=$time") },
            onDone = { Log.i(TAG, "hands shattered at t=$time") }, day = day)
        step("hands")
        buildBook()
        step("book")
        holo = HoloProjection(ctx, 0f, if (day) 2 else 1)
        Geo.pose(holo.root, add(bookSpine, mul(n, BT / 2f)))
        step("holo")
        buildDust()
        buildOverlay()
        step("dust+overlay")
        // 绘制顺序：全景 → 车窗反光人头 → 投影粒子（否则半透明排序会让人头浮在粒子前面）
        val g = com.pico.spatial.core.ecs.DrawOrderGroup.create()
        if (day) {
            // 天空 → 树林 → 车厢（窗洞透明）→ 手 → 灰尘 → 投影 → 文字 → 提示 → 眼皮
            skyRing?.let { Geo.drawOrder(it, g, 0) }
            treeRing?.let { Geo.drawOrder(it, g, 1) }
            Geo.drawOrder(surround, g, 2)
            Geo.drawOrder(floor, g, 3); Geo.drawOrder(ceiling, g, 3)
            Geo.drawOrder(panoEntity, g, 4)
            light?.let { Geo.drawOrder(it.entity, g, 5) }
            Geo.drawOrder(dust.entity, g, 6)
            hands?.order(g, 9)
            bouquet?.let { Geo.drawOrder(it.entity, g, 11) }
            Geo.drawOrder(holo.root, g, 7)
            Geo.drawOrder(holo.text, g, 8)
            Geo.drawOrder(hint, g, 12)
            Geo.drawOrder(lids, g, 13)
            return
        }
        Geo.drawOrder(surround, g, 0)
        Geo.drawOrder(floor, g, 1); Geo.drawOrder(ceiling, g, 1)
        Geo.drawOrder(panoEntity, g, 2)
        refl?.let { Geo.drawOrder(it.entity, g, 3) }
        Geo.drawOrder(holo.root, g, 4)
        Geo.drawOrder(holo.text, g, 5)
    }

    /** 白天窗外：天空和树林各是一个绕着乘客的圆筒，转动就是景色后退；挂在 carriage 下随车厢一起放大 */
    private fun buildOutside() {
        fun ring(asset: String, mode: BlendingMode, r: Float, lo: Float, hi: Float, skirt: Boolean = false): Entity {
            val m = Geo.textured(Geo.bitmapStraight(ctx, asset), mode); outsideMats += m
            val e = Entity(); val seg = 24; val parts = 4              // 一圈 4 段，贴图左右相接
            for (s in 0 until parts) {
                val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>()
                for (j in 0..1) for (i in 0..seg) {
                    val a = (s + i / seg.toFloat()) / parts * 2f * PI.toFloat()
                    pos += Vector3(r * sin(a), r * (if (j == 0) hi else lo), -r * cos(a)); uv += Vector2(i / seg.toFloat(), 1f - j)
                }
                e.addChild(ModelEntity(Geo.grid(pos, uv, seg, 1, "outside"), m))
                if (!skirt) continue
                // 树脚以下用贴图底部上下镜像接着铺，站起来往下看也不会露出天空
                val p2 = ArrayList<Vector3>(); val u2 = ArrayList<Vector2>()
                for (j in 0..1) for (i in 0..seg) { val q = pos[seg + 1 + i]; p2 += Vector3(q.x, if (j == 0) q.y else r * (lo - 0.5f), q.z); u2 += Vector2(i / seg.toFloat(), j * 0.5f) }
                e.addChild(ModelEntity(Geo.grid(p2, u2, seg, 1, "outside"), m))
            }
            Geo.pose(e, eye); carriage.addChild(e); return e
        }
        skyRing = ring("subway/day_sky.jpg", BlendingMode.OPAQUE, 7.5f, -0.35f, 0.85f)
        treeRing = ring("subway/day_trees.png", BlendingMode.TRANSPARENT, 5.5f, -0.26f, 0.46f, skirt = true)
    }

    private fun tickDay(dt: Float) {
        skyRing?.let { Geo.tf(it).setQuaternion(Quat(Vector3(0f, 1f, 0f), Math.toRadians(((time * skySpeed) % 360f).toDouble()).toFloat())) }
        treeRing?.let { Geo.tf(it).setQuaternion(Quat(Vector3(0f, 1f, 0f), Math.toRadians(((time * treeSpeed) % 360f).toDouble()).toFloat())) }
        light?.tick(time * treeSpeed * 9f, (0.94f + 0.06f * sin(time * 0.8f)) * (1f - 0.45f * holo.dim))
        bouquet?.let { b -> if (b.formed) {
            b.tick(dt, time, handFrame(), eye, 0f)
            // 第二章文字出现后，手举到眼前时花束变淡，不挡字
            Geo.opacity(b.entity, 1f - 0.7f * holo.dim * Geo.smooth((b.top.y - (eye.y - 0.30f)) / 0.14f)) } }
    }

    /** 绘本：book 实体原点在书脊；右页绕书脊（u 轴）从合上（-π，封面朝上）翻到摊开（0）。 */
    private fun buildBook() {
        book = Entity().also { it.setName("book") }
        val top = mul(n, BT / 2f)
        fun q(x0: Float, x1: Float, off: Vector3, mirror: Boolean = false): MeshResource {
            val uv = if (mirror) listOf(Vector2(1f, 0f), Vector2(0f, 0f), Vector2(0f, 1f), Vector2(1f, 1f))
            else listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))
            return Geo.quad(
                add(off, Vector3(x0, 0f, 0f), mul(u, -BH / 2f)), add(off, Vector3(x1, 0f, 0f), mul(u, -BH / 2f)),
                add(off, Vector3(x1, 0f, 0f), mul(u, BH / 2f)), add(off, Vector3(x0, 0f, 0f), mul(u, BH / 2f)), uv)
        }
        fun board(x0: Float, x1: Float) = Geo.quad(
            add(Vector3(x0, 0f, 0f), mul(u, -BH / 2f - 0.012f)), add(Vector3(x1, 0f, 0f), mul(u, -BH / 2f - 0.012f)),
            add(Vector3(x1, 0f, 0f), mul(u, BH / 2f + 0.012f)), add(Vector3(x0, 0f, 0f), mul(u, BH / 2f + 0.012f)))
        val boardMat = Geo.solid(Color4(0.36f, 0.29f, 0.2f, 1f)).also { it.setCullingMode(MaterialCullingMode.NONE) }
        val edgeMat = Geo.solid(Color4(0.94f, 0.9f, 0.8f, 1f)).also { it.setCullingMode(MaterialCullingMode.NONE) }
        bookMats += boardMat; bookMats += edgeMat
        // 书页厚度：外侧三边的米白色纸边（书板与书页之间）
        fun edges(x0: Float, x1: Float, outer: Float): List<MeshResource> {
            fun side(a: Vector3, b: Vector3) = Geo.quad(a, b, add(b, top), add(a, top))
            val lo = mul(u, -BH / 2f); val hi = mul(u, BH / 2f)
            return listOf(
                side(add(Vector3(outer, 0f, 0f), lo), add(Vector3(outer, 0f, 0f), hi)),
                side(add(Vector3(x0, 0f, 0f), hi), add(Vector3(x1, 0f, 0f), hi)),
                side(add(Vector3(x0, 0f, 0f), lo), add(Vector3(x1, 0f, 0f), lo)))
        }
        // 书背后的暖色光晕（投影亮起后变淡）
        haloMat = Geo.textured(Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).drawRect(0f, 0f, 256f, 256f, Paint().apply {
                shader = RadialGradient(128f, 128f, 128f, intArrayOf(0x4DFFF0CD, 0x00FFF0CD), null, Shader.TileMode.CLAMP) })
        }, BlendingMode.ADD).apply { setOpacity(0.55f) }
        book.addChild(ModelEntity(Geo.quad(
            add(Vector3(-0.55f, 0f, 0f), mul(u, -0.45f), mul(n, -0.06f)), add(Vector3(0.55f, 0f, 0f), mul(u, -0.45f), mul(n, -0.06f)),
            add(Vector3(0.55f, 0f, 0f), mul(u, 0.45f), mul(n, -0.06f)), add(Vector3(-0.55f, 0f, 0f), mul(u, 0.45f), mul(n, -0.06f))), haloMat))
        // 左半：书板 + 第一章页
        book.addChild(ModelEntity(board(-BW - 0.012f, 0f), boardMat))
        book.addChild(ModelEntity(q(-BW, 0f, top), Geo.textured(Geo.bitmap(ctx, "subway/book_page1.jpg"), BlendingMode.OPAQUE).also { bookMats += it }))
        for (m in edges(-BW, 0f, -BW)) book.addChild(ModelEntity(m, edgeMat))
        // 右半：第二章页 + 书板 + 封面（摊开时封面在下面，合上时翻到最上面）
        rightPage = Entity()
        rightPage.addChild(ModelEntity(q(0f, BW, add(top, mul(n, 0.001f))), Geo.textured(Geo.bitmap(ctx, "subway/book_page2.jpg"), BlendingMode.OPAQUE).also { bookMats += it }))
        for (m in edges(0f, BW, BW)) rightPage.addChild(ModelEntity(m, edgeMat))
        rightPage.addChild(ModelEntity(board(0f, BW + 0.012f), boardMat))
        rightPage.addChild(ModelEntity(q(0f, BW + 0.012f, mul(n, -0.004f), mirror = true), Geo.textured(Geo.bitmap(ctx, "subway/book_cover.jpg"), BlendingMode.OPAQUE).also { bookMats += it }))
        book.addChild(rightPage)
        Geo.pose(rightPage, Vector3(0f, 0f, 0f), Quat(u, -PI.toFloat()))
        // 两页的点击区域
        for ((name, cx) in listOf("page1" to -BW / 2f, "page2" to BW / 2f)) {
            val hit = Entity().also { it.setName(name) }
            Geo.pose(hit, add(top, Vector3(cx, 0f, 0f)), Quat(Vector3(1f, 0f, 0f), -TILT))
            hit.components.set(InteractableComponent())
            hit.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(BW, BH, 0.02f))), PhysicsMaterialResource()))
            book.addChild(hit)
        }
    }

    /** 车厢里缓慢飘浮的灰尘（网页 dust） */
    private fun buildDust() {
        val r = Random(5)
        for (i in dustR.indices) dustR[i] = r.nextFloat()
        dust = QuadParticles(140, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).drawRect(0f, 0f, 32f, 32f, Paint().apply { shader = RadialGradient(16f, 16f, 16f, if (day) 0xFFFFF0C0.toInt() else 0xFFD1F0DB.toInt(), if (day) 0x00FFF0C0 else 0x00D1F0DB, Shader.TileMode.CLAMP) })
        }, BlendingMode.ADD, Vector3(-2f, 0f, -2f), Vector3(2f, 2.5f, 1f), "dust")
        root.addChild(dust.entity)
    }

    private fun buildOverlay() {
        // 眼皮：上下两片黑色、边缘柔和带弧度，贴在眼前跟随头部；开场时闭着，像睁眼一样慢慢张开
        val lid = lidTex()
        val lm = Geo.textured(lid, BlendingMode.TRANSPARENT)
        val w = 1.6f; val h = 0.9f
        lidTop = ModelEntity(Geo.quad(Vector3(-w / 2, 0f, 0f), Vector3(w / 2, 0f, 0f), Vector3(w / 2, h, 0f), Vector3(-w / 2, h, 0f),
            listOf(Vector2(0f, 1f), Vector2(1f, 1f), Vector2(1f, 0f), Vector2(0f, 0f))), lm)
        lidBottom = ModelEntity(Geo.quad(Vector3(-w / 2, -h, 0f), Vector3(w / 2, -h, 0f), Vector3(w / 2, 0f, 0f), Vector3(-w / 2, 0f, 0f),
            listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))), lm)
        lids.addChild(lidTop); lids.addChild(lidBottom)
        overlay.addChild(lids)
        // 提示条（第二章未开启等）
        hintMat = Geo.textured(Bitmap.createBitmap(1024, 96, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b); com.example.secretgarden.Glass.panel(c, android.graphics.RectF(150f, 10f, 874f, 84f), 37f, 8f, 2.5f)
            c.drawText(if (day) "第二章 场景制作中  ·  敬请期待" else "第二章 尚未开启  ·  敬请期待", 512f, 61f, com.example.secretgarden.Glass.text(40f, true))
        }, BlendingMode.TRANSPARENT).apply { setOpacity(0f) }
        hint = ModelEntity(Geo.rect(add(eye, Vector3(0f, -0.52f, -0.75f)), 0.42f, 0.04f), hintMat)
        overlay.addChild(hint)
    }

    /** 眼皮贴图：v=0 是眼皮边缘（弧形、柔和），往外全黑 */
    private fun lidTex(): Bitmap {
        val w = 256; val h = 256; val px = IntArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            val x = i / (w - 1f) * 2f - 1f
            val v = j / (h - 1f)                         // 0 = 边缘一侧
            val arc = 0.16f * x * x                      // 眼角处眼皮更"包"一点
            val a = Geo.smooth((v - arc) / 0.22f)
            px[j * w + i] = android.graphics.Color.argb((a * 255).toInt(), 2, 3, 3)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** open 0..1：眼睛睁开程度；q 为头显朝向（null 时朝前） */
    private fun poseLids(open: Float, q: Quat?) {
        // 眼皮挂在已转向的 overlay 下，先抵消场景朝向再跟头
        Geo.pose(lids, add(eye, Vector3(0f, nearDrop, 0f)), if (q != null) Quat(Vector3(0f, 1f, 0f), -sceneYaw).times(q) else Quat(Vector3(0f, 1f, 0f), 0f))
        val gap = open * 0.62f                           // 0.25 m 处，0.62 已超出视野
        Geo.pose(lidTop, Vector3(0f, gap - 0.02f, -0.25f))
        Geo.pose(lidBottom, Vector3(0f, -gap + 0.02f, -0.25f))
        // 12-18 修：以前把"隐藏"设在没有模型的父节点上，上下两片黑色眼皮其实一直留着，停在睁眼那一刻的位置：
        // 低头看到下眼皮（黑屏），抬头看到上眼皮（白天车厢顶上一块黑）。睁开后直接关掉整组眼皮
        lids.enabled = open < 1f
    }

    /** 睁眼曲线：先闭眼听声音 → 微微睁开 → 眨一下 → 慢慢完全睁开 */
    private fun eyeCurve(t: Float): Float {
        val s0 = eyesClosed
        return when {
            t < s0 -> 0f
            t < s0 + 1.1f -> 0.22f * Geo.easeInOut((t - s0) / 1.1f)
            t < s0 + 1.5f -> 0.22f - 0.14f * Geo.easeInOut((t - s0 - 1.1f) / 0.4f)
            else -> 0.08f + 0.92f * Geo.easeInOut((t - s0 - 1.5f) / (eyesOpen - 1.5f))
        }
    }

    private fun panoMesh(): MeshResource {
        // 求 K：让图6（宽 2000）左右边缘落在 ±45.5°
        var lo = 0.0003f; var hi = 0.004f
        repeat(60) {
            k = (lo + hi) / 2f
            val p = curve(2000f, CY, k)
            if (atan2(p.x, -p.z) > Math.toRadians(45.5).toFloat()) hi = k else lo = k
        }
        val nx = 160; val ny = 60
        val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>()
        for (j in 0..ny) for (i in 0..nx) {
            val fu = i / nx.toFloat(); val fv = j / ny.toFloat()
            pos += add(eye, curve(X0 + fu * (X1 - X0), Y0 + fv * (Y1 - Y0), k))
            uv += Vector2(fu, 1f - fv)
        }
        return Geo.grid(pos, uv, nx, ny, "pano")
    }

    /** 全景上沿 / 下沿一圈的平均颜色（不透明像素） */
    private fun edgeColor(b: Bitmap, top: Boolean): Int {
        val h = b.height; val rows = (h * 0.025f).toInt().coerceAtLeast(2); var r = 0L; var g = 0L; var bl = 0L; var n = 0L
        for (j in 0 until rows) { val y = if (top) j else h - 1 - j
            for (x in 0 until b.width step 8) { val c = b.getPixel(x, y); if (android.graphics.Color.alpha(c) < 200) continue
                r += android.graphics.Color.red(c); g += android.graphics.Color.green(c); bl += android.graphics.Color.blue(c); n++ } }
        if (n == 0L) return android.graphics.Color.rgb(120, 125, 115)
        return android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
    }

    /** 地板 / 天花板贴图：底色 + 细缝 + 轻微颗粒，越往外越暗，最外圈渐隐（与补边球面衔接） */
    private fun planeTex(c: Int, ceiling: Boolean): Bitmap {
        val n = 512; val px = IntArray(n * n); val rnd = java.util.Random(if (ceiling) 7 else 3)
        val r0 = android.graphics.Color.red(c); val g0 = android.graphics.Color.green(c); val b0 = android.graphics.Color.blue(c)
        for (j in 0 until n) for (i in 0 until n) {
            val u = i / (n - 1f) * 2f - 1f; val v = j / (n - 1f) * 2f - 1f; val d = kotlin.math.sqrt(u * u + v * v)
            var k = (if (ceiling) 1.06f - 0.22f * d else 1.0f - 0.30f * d) + (rnd.nextFloat() - 0.5f) * 0.035f
            // 地板：沿车厢方向的接缝；天花板：灯板分格
            if (ceiling) { if (i % 96 < 2 || j % 128 < 2) k *= 0.90f } else if (j % 40 < 1) k *= 0.93f
            // 贴图第 0 行是 uv 的 v=1（身后），正前方在 v=+1 一侧。
            // 只铺在全景覆盖的扇区里（正前方约 ±82°）：55° 起渐隐，侧面和身后仍是补边球面（12-18 头显：整圆铺满时侧后方是一大片灰盘 + 暗圈，像出了 bug）
            val ang = Math.toDegrees(kotlin.math.atan2(u.toDouble(), v.toDouble())).toFloat().let { kotlin.math.abs(it) }
            val a = (1f - Geo.smooth((d - 0.72f) / 0.26f)) * (1f - Geo.smooth((ang - 55f) / 25f))
            px[j * n + i] = android.graphics.Color.argb((a * 255).toInt().coerceIn(0, 255), (r0 * k).toInt().coerceIn(0, 255), (g0 * k).toInt().coerceIn(0, 255), (b0 * k).toInt().coerceIn(0, 255))
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    /**
     * 水平圆盘（车厢局部坐标，绕全景设计眼位 [eye]），半径 2.9 m（补边球面 3.2 m 以内）。
     * [skipWindows]：白天天花板在正前方 ±75° 只铺内圈（半径 1.5 m），以免挡住透过车窗看到的天空
     */
    private fun planeMesh(y: Float, skipWindows: Boolean): MeshResource {
        val seg = 72; val radii = floatArrayOf(0f, 0.5f, 1.0f, 1.5f, 2.0f, 2.45f, 2.9f); val R = radii.last()
        val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>(); val idx = ArrayList<Int>()
        for (r in radii) for (i in 0..seg) { val a = i / seg.toFloat() * 2f * PI.toFloat() - PI.toFloat()
            val x = r * sin(a); val z = -r * cos(a)
            pos += Vector3(eye.x + x, y, eye.z + z); uv += Vector2(0.5f + x / (2f * R), 0.5f + z / (2f * R)) }
        for (ri in 0 until radii.size - 1) for (i in 0 until seg) {
            val mid = abs((i + 0.5f) / seg * 360f - 180f)          // 与正前方的夹角
            if (mid > 82f) continue                                  // 全景之外不铺
            if (skipWindows && radii[ri] >= 1.5f && mid < 75f) continue
            val a = ri * (seg + 1) + i; val b = a + seg + 1
            idx += listOf(a, b, a + 1, a + 1, b, b + 1)
        }
        return Geo.mesh(pos, uv, idx, "plane")
    }

    /** 包住全身的补边球面（半径 3.2 m，在全景外面），贴图是经纬图 */
    private fun surroundMesh(): MeshResource {
        val nx = 72; val ny = 36; val r = 3.2f
        val pos = ArrayList<Vector3>(); val uv = ArrayList<Vector2>()
        for (j in 0..ny) for (i in 0..nx) {
            val fu = i / nx.toFloat(); val fv = j / ny.toFloat()
            val yaw = (fu * 2f - 1f) * PI.toFloat(); val pit = (0.5f - fv) * PI.toFloat()
            pos += add(eye, Vector3(r * cos(pit) * sin(yaw), r * sin(pit), -r * cos(pit) * cos(yaw)))
            uv += Vector2(fu, 1f - fv)
        }
        if (day) {
            // 全景弧面后面开洞，透过车窗才能看到外面转动的景色
            val idx = ArrayList<Int>()
            for (j in 0 until ny) for (i in 0 until nx) {
                val yaw = abs((i + 0.5f) / nx * 360f - 180f); val pit = 90f - (j + 0.5f) / ny * 180f
                if (yaw < 70f && pit > -14f && pit < 28f) continue
                val a = j * (nx + 1) + i; val c = a + nx + 1
                idx += listOf(a, c, a + 1, a + 1, c, c + 1)
            }
            return Geo.mesh(pos, uv, idx, "surround")
        }
        return Geo.grid(pos, uv, nx, ny, "surround")
    }

    private fun curve(rx: Float, ry: Float, k: Float): Vector3 {
        val s = (rx - CX) * k
        val hgt = -(ry - CY) * k
        val p = s / RH
        val x = RH * sin(p)
        var z = (RH - D) - RH * cos(p)
        val q = hgt / RV
        val y = RV * sin(q)
        z += RV * (1 - cos(q))
        return Vector3(x, y, z)
    }

    // ---------------- 交互 ----------------
    fun onTap(e: Entity?) {
        if (phase != Phase.FREE) return
        hands?.let { h -> if (h.owns(e)) { h.simulate(); return } }
        if (holo.owns(e)) { choose(); return }
        var x = e
        while (x != null) {
            when (x.getName()) {
                "page1" -> { if (!day && bookOpened && holo.state == HoloProjection.State.OFF) showChapter(); return }
                "page2" -> { if (day) { if (bookOpened && holo.state == HoloProjection.State.OFF) showChapter() } else if (bookOpened) { page2Shake = 0.5f; hintT = 2.5f }; return }
            }
            x = x.getParent()
        }
    }

    /** 在眼前下方显示几秒提示条 */
    fun showHint() { hintT = 2.5f }

    private fun showChapter() {
        if (holo.state != HoloProjection.State.OFF) return
        if (holo.root.getParent() == null) root.addChild(holo.root)
        holo.rise(); SoundEngine.chapter()
        if (!day) com.example.secretgarden.scenes.intro.ParticleIntro.preload(ctx)
        Log.i(TAG, "chapter ${if (day) 2 else 1} projection rising at t=$time")
    }

    /** 轻触发光文字 → 进入第一章 */
    private fun choose() {
        if (tapped || !holo.textReady) return
        if (day) {
            // 文字闪一下，由导演闭眼、切到真实房间（见 SceneDirector.onChapter2）
            if (hintT > 0f) return
            Log.i(TAG, "chapter 2 tapped"); tapped = true; holo.pulse(); SoundEngine.lock(); onNext(); return
        }
        tapped = true
        Log.i(TAG, "chapter 1 tapped -> exit sequence")
        holo.leave(); SoundEngine.chapter()
        phase = Phase.EXIT; phaseT = 0f
        // 投影挂到 overlay 上：车厢卸载后粒子继续飘散，和花园的粒子开场叠在一起
        root.removeChild(holo.root); overlay.addChild(holo.root)
        Geo.pose(holo.root, add(bookSpine, mul(n, BT / 2f)))
    }

    // ---------------- 每帧 ----------------
    fun tick(dt0: Float) {
        if (!built) return
        val dt = dt0.coerceIn(0f, 0.05f)
        slowFrame = dt0 > 0.05f
        time += dt; phaseT += dt
        trainMotion(dt)
        pollTune(dt)
        runCatching { hmd.latestData?.hmdPose?.position }.getOrNull()?.let { h ->
            followHead(h, runCatching { hmd.latestData?.hmdPose?.rotation }.getOrNull())
            headLogT += dt
            if (headLogT > 2f) { headLogT = 0f; anchor?.let { a -> Log.i(TAG, "head offset x=%.2f y=%.2f z=%.2f sceneYaw=%.0f headYaw=%.0f".format(h.x - a.x, h.y - a.y, h.z - a.z, Math.toDegrees(sceneYaw.toDouble()), Math.toDegrees(lastYaw.toDouble()))) } }
        }
        applyPose()

        // 反光人物跟随头显
        val q = runCatching { hmd.latestData?.hmdPose?.rotation }.getOrNull()
        if (q != null) {
            val fx = -2f * (q.x * q.z + q.w * q.y); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y)); val fy = -2f * (q.y * q.z - q.w * q.x)
            val yawLeft = Math.toDegrees(atan2(-fx, -fz).toDouble()).toFloat()
            val pitchUp = Math.toDegrees(asin(fy.coerceIn(-1f, 1f).toDouble())).toFloat()
            refl?.tick(dt, -Math.toDegrees(wrap(Math.toRadians(yawLeft.toDouble()).toFloat() - sceneYaw).toDouble()).toFloat(), pitchUp)
        } else refl?.tick(dt, 0f, 0f)
        if (day) tickDay(dt)

        updateDust()
        when (phase) {
            Phase.EYES -> {
                poseLids(eyeCurve(phaseT), q)
                if (phaseT >= eyesClosed + eyesOpen) {
                    poseLids(1f, q)
                    phase = Phase.FREE; phaseT = 0f
                    Log.i(TAG, "eyes open, carriage visible at t=$time")
                }
            }
            Phase.FREE -> free(dt)
            Phase.EXIT -> exit(dt)
            Phase.DONE -> {}
        }
        // 投影亮起时车厢稍暗、轰鸣减半、风声和鸟鸣出现
        val e = (1f - 0.32f * holo.dim) * (1f - dark)
        for (m in outsideMats) m.setBaseColor(Color4(e, e, e, 1f))
        panoMat.setBaseColor(Color4(e, e, e, 1f)); surroundMat.setBaseColor(Color4(e, e, e, 1f)); for (m in planeMats) m.setBaseColor(Color4(e, e, e, 1f))
        if (phase != Phase.EXIT && phase != Phase.DONE) {
            SoundEngine.trainTarget = (if (day) 0.45f else 1f) * (1f - 0.5f * holo.dim)
            if (day) SoundEngine.dayTarget = 0.9f
            SoundEngine.airTarget = if (day) 0.7f else 0f          // 白天：窗外呼呼的风和亮音
            SoundEngine.natureTarget = if (day) 0.6f + 0.4f * holo.dim else holo.dim
            if ((day || holo.dim > 0.5f) && time > nextChirp) { SoundEngine.chirp(); nextChirp = time + 1.4f + Random.nextFloat() * 3f }
        }
        if (hintT > 0f) { hintT -= dt; hintMat.setOpacity(Geo.smooth(hintT / 0.5f).coerceAtMost(Geo.smooth((2.5f - hintT) / 0.3f))) }
    }

    private fun trainMotion(dt: Float) {
        if (time > nextBump) { bumps += time; bumps += time + 0.11f; nextBump = time + 1.05f + Random.nextFloat() * 0.35f
            SoundEngine.clack(0.8f + 0.4f * Random.nextFloat()) }
        while (bumps.isNotEmpty() && bumps[0] <= time) { bumps.removeAt(0); bumpV -= 0.006f }
        bumpV += (-180f * bumpY - 14f * bumpV) * dt; bumpY += bumpV * dt
        passT -= dt; if (passT < 0f) { passT = 10f + Random.nextFloat() * 12f; whooshed = false }
        if (!day && !whooshed && passT < 1.7f) { whooshed = true; SoundEngine.whoosh() }
        if (time > nextCurve) { leanT = if (leanT != 0f) 0f else if (Random.nextBoolean()) -1f else 1f; nextCurve = time + if (leanT != 0f) 4f + Random.nextFloat() * 3f else 10f + Random.nextFloat() * 10f }
        lean += (leanT - lean) * (dt * 0.5f).coerceAtMost(1f)
    }

    private fun free(dt: Float) {
        freeT += dt
        if (!day && !announced && freeT > 2.5f) { announced = true; SoundEngine.announce() }
        // 双手引导
        hands?.let { hands ->
        if (freeT > (if (day) dayHandsDelay else handsDelay) && hands.state == HandGuide.State.HIDDEN) {
            root.addChild(hands.root); hands.show()
            Log.i(TAG, "hands shown at t=$time tracker=${handTracker != null}")
        }
        if (SceneDirector.autoplay && !autoSimDone && hands.state == HandGuide.State.WAIT && freeT > handsDelay + 2.5f) { autoSimDone = true; hands.simulate() }
        // 手刚被追踪丢时 hmd 也可能为空：沿用上一次头部位置
        lastHead?.let { h -> runCatching { hands.follow(dt, root.convertPositionFrom(h, null), wrap(lastYaw - sceneYaw)) } }
        hands.tick(dt, time, palm(true), palm(false))
        }

        // 绘本：锁定后 bookDelay 秒升起（easeOutBack）→ 翻开（阅读角度）→ 投影时放平、略下沉
        if (bookT < 0f && lockAt >= 0f && time - lockAt >= (if (day) dayBookDelay else bookDelay)) {
            bookT = 0f; root.addChild(book)
            Log.i(TAG, "book rising at t=$time")
        }
        if (bookT >= 0f) {
            bookT += dt
            val rise = (bookT / bookRise).coerceIn(0f, 1f)
            val open = Geo.easeInOut((bookT - bookRise) / bookOpen)
            if (!bookOpened && bookT >= bookRise + bookOpen) { bookOpened = true; Log.i(TAG, "book open at t=$time") }
            if (bookOpened && holo.state == HoloProjection.State.OFF && bookT >= bookRise + bookOpen + autoHolo) showChapter()
            val flat = holo.state != HoloProjection.State.OFF
            tilt += ((if (flat) TILT else READ_TILT) - tilt) * (dt * 2.4f).coerceAtMost(1f)
            drop += ((if (flat) 0f else 0.10f) - drop) * (dt * 2.4f).coerceAtMost(1f)
            poseBook(rise, open, 1f, 0f)
            val falling = 1f - Geo.smooth(bookT / bookRise)
            haloMat.setOpacity((0.55f + 0.1f * sin(time * 1.2f) + 0.5f * falling) * (1f - (if (flat) 0.7f else 0f)))
        }
        if (page2Shake > 0f) page2Shake -= dt
        holo.tick(dt, time)
        if (holo.textReady && readyAt < 0f) { readyAt = time; Log.i(TAG, "chapter ${if (day) 2 else 1} ready at t=$time") }
        if (SceneDirector.autoplay && readyAt >= 0f && !tapped && time - readyAt > tapHold) { Log.i(TAG, "autoplay tap chapter ${if (day) 2 else 1}"); choose() }
    }

    /** 书本位姿：rise 0..1（升起），open 0..1（翻开），scale 放大，toHead 0..1（飞向观者） */
    private fun poseBook(rise: Float, open: Float, scale: Float, toHead: Float) {
        val bob = sin(time * 1.1f) * 0.008f * (if (holo.state != HoloProjection.State.OFF) 0.4f else 1f)
        // 从天而降：像一片叶子一样从头顶上方缓缓飘落，左右轻摆、慢慢减速，最后轻轻停住
        val f = 1f - Geo.easeOutCubic(rise)
        val swing = sin(rise * PI.toFloat() * 2.5f) * f
        var p = add(bookSpine, Vector3(swing * 0.09f, f * 1.5f + drop + bob, -f * 0.25f))
        if (toHead > 0f) p = add(p, mul(Geo.sub(eye, p), toHead * 0.55f))
        val shake = if (page2Shake > 0f) sin(page2Shake * 60f) * 0.004f * page2Shake * 2f else 0f
        // 几何按平放（TILT）生成；绕 X 轴转 (TILT - tilt) 回到当前倾角，并带一点摇摆
        val qx = Quat(Vector3(1f, 0f, 0f), (TILT - tilt) + f * 0.35f)
        val qy = Quat(Vector3(0f, 1f, 0f), sin(time * 0.7f) * 0.02f + f * 0.6f)
        val qz = Quat(Vector3(0f, 0f, 1f), sin(time * 0.9f) * 0.01f - swing * 0.28f)
        Geo.pose(book, add(p, Vector3(shake, 0f, 0f)), qy.times(qx).times(qz), scale.coerceAtLeast(0.001f))
        Geo.pose(rightPage, Vector3(0f, 0f, 0f), Quat(u, -PI.toFloat() * (1f - open) * 0.985f))
    }

    private fun exit(dt: Float) {
        // 投影粒子散开飘向观者；车厢、绘本、反光一起慢慢变暗（改颜色而不是整体透明，避免排序穿帮）
        // exitDur 后交给导演挂花园：粒子还在飘，花园的粒子开场接着聚合
        holo.tick(dt, time)
        poseBook(1f, 1f, 1f, 0f)
        dark = Geo.smooth(phaseT / exitDur)
        val c = 1f - dark
        for (m in bookMats) m.setBaseColor(Color4(c, c, c, 1f))
        refl?.fade = c
        haloMat.setOpacity(0.15f * c)
        SoundEngine.trainTarget = 0.5f * c
        SoundEngine.natureTarget = 1f
        if (phaseT >= exitDur) {
            phase = Phase.DONE
            Log.i(TAG, "exit done at t=$time -> next scene")
            onNext()
        }
    }

    /** 地铁卸载后继续让投影粒子飘散（由 SceneDirector 每帧调用）；返回 true 表示已飘散完 */
    fun tickLeftover(dt: Float, nextVisible: Boolean): Boolean {
        if (nextVisible) holo.handOff()
        time += dt
        holo.tick(dt.coerceIn(0f, 0.05f), time)
        return holo.finished
    }

    private fun updateDust() {
        for (i in 0 until 140) {
            val a = dustR[i * 4]; val b = dustR[i * 4 + 1]; val c = dustR[i * 4 + 2]; val s = dustR[i * 4 + 3]
            var x = (a - 0.5f) * 3.6f + sin(time * 0.13f + s * 40f) * 0.12f + time * 0.012f * (s - 0.3f)
            x = x + 1.8f - floor((x + 1.8f) / 3.6f) * 3.6f - 1.8f
            dust.x[i] = x
            dust.y[i] = eyeY - 0.6f + b * 1.3f + sin(time * 0.21f + s * 17f) * 0.08f
            dust.z[i] = -0.35f - c * 1.0f
            dust.size[i] = 0.004f + s * 0.005f
            dust.a[i] = (0.5f + 0.5f * sin(time * 0.7f + s * 30f)) * 0.16f * 2.5f * (1f - dark)
        }
        dust.upload()
    }

    private fun easeOutBack(x: Float): Float { val c1 = 1.4f; val c3 = c1 + 1f; return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2) }

    /** 真实掌心（root 坐标）；没有手部追踪数据时为 null */
    private val freshL = com.example.secretgarden.HandFresh(); private val freshR = com.example.secretgarden.HandFresh()
    private fun palm(left: Boolean): Vector3? = runCatching {
        val d = handTracker?.latestData ?: return null
        val hp = (if (left) freshL.check(d.left) else freshR.check(d.right)) ?: return null
        root.convertPositionFrom(hp.joint(HandJoint.Index.PALM).position, null)
    }.getOrNull()

    /** 真实右手的拳心与花茎方向（root 坐标） */
    private fun handFrame(): HeldBouquet.Frame? = runCatching {
        HeldBouquet.frame(freshR.check(handTracker?.latestData?.right) ?: return null) { root.convertPositionFrom(it, null) }
    }.getOrNull()

    @Suppress("unused") private fun unused() = abs(0f) + MaterialCullingMode.NONE.ordinal
}
