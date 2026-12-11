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
import com.example.secretgarden.scenes.subway.Geo.add
import com.example.secretgarden.scenes.subway.Geo.mul
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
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
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * 地铁开场（网页 index.html 的原生重做；静态布局沿用 SubwayStagePreview/content/SubwayScene.kt）。
 * 单位 m，root 原点在脚下地面，+Y 上，-Z 向前，眼睛在 (0, EYE_Y, 0)；启动时按头显位置整体平移。
 *
 * 时间线：进入 → [handsDelay] 秒后出现双手引导 → 双手对齐、锁定确认 [lockDuration] →
 * 手绘手碎裂飘散 → 确认开始后第 [bookDelayAfterLock] 秒绘本在正中升起翻开 →
 * 第一章投影（池塘插画 ch1_a）+ 发光文字 → 轻触文字 → SceneDirector 切到粒子开场 / 花园。
 */
class SubwayScene(private val ctx: Context, cfg: SceneConfig) {
    companion object {
        private const val TAG = "SubwayScene"
        const val TEXT_NAME = "ch1_text"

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
        private const val TILT = 1.30f
    }

    private val eyeY = cfg.f("subway", "eyeY", 1.25f)
    private val handsDelay = cfg.f("subway", "handsDelay", 4f)
    private val bookDelay = cfg.f("subway", "bookDelayAfterLock", 9f)
    private val bookRise = cfg.f("subway", "bookRise", 1.8f)
    private val bookOpen = cfg.f("subway", "bookOpen", 1.6f)
    private val holoFade = cfg.f("subway", "holoFade", 1.6f)

    val root = Entity().also { it.setName("SubwayRoot") }
    private val eye = Vector3(0f, eyeY, 0f)
    private var k = 0.0012f
    private lateinit var refl: ReflectionHead
    private lateinit var hands: HandGuide
    private lateinit var book: Entity
    private lateinit var rightPage: Entity
    private lateinit var holo: Entity
    private lateinit var textMat: UnlitMaterial
    private val bookSpine = Vector3(0f, eyeY - 0.32f, -0.70f)
    private val u = Vector3(0f, cos(TILT), -sin(TILT))      // 书页"向上"方向（后倾）
    private val n = Vector3(0f, sin(TILT), cos(TILT))       // 书页法线

    private val hmd = HMDTrackingProvider()
    private var handTracker: HandTrackingProvider? = null
    private var onNext: () -> Unit = {}

    private var time = 0f
    private var lockAt = -1f
    private var bookT = -1f
    private var textReady = false
    private var readyAt = 0f
    private var autoSimDone = false
    private var tapped = false

    suspend fun mount(content: SpatialViewContent, next: () -> Unit) {
        onNext = next
        build()
        content.addEntity(root)
        // SpatialView 自身有原点偏移：先把根实体对齐到 Stage 世界原点（脚下地面），再按头显位置平移
        val o = root.convertPositionFrom(Vector3(0f, 0f, 0f), null)
        Geo.pose(root, o)
        runCatching { hmd.start() }.onFailure { Log.e(TAG, "hmd start failed", it) }
        handTracker = runCatching { HandTrackingProvider().also { it.start() } }.onFailure { Log.w(TAG, "hand tracking unavailable", it) }.getOrNull()
        val pose = withTimeoutOrNull(5000) { runCatching { hmd.dataFlow.first { it.hmdPose.position.y > 0.3f }.hmdPose.position }.getOrNull() }
        Log.i(TAG, "mounted; HMD position=$pose origin=$o")
        if (pose != null) Geo.pose(root, Vector3(o.x + pose.x, o.y + pose.y - eyeY, o.z + pose.z))
    }

    fun unmount(content: SpatialViewContent) {
        runCatching { hmd.stop() }; runCatching { handTracker?.stop() }
        runCatching { content.removeEntity(root) }
        runCatching { root.destroy(true) }
    }

    // ---------------- 搭建 ----------------
    private fun build() {
        root.addChild(ModelEntity(MeshResource.createSphere(8f), Geo.solid(Color4(0.05f, 0.06f, 0.055f, 1f))))
        root.addChild(ModelEntity(panoMesh(), Geo.textured(Geo.bitmap(ctx, "subway/pano.jpg"), BlendingMode.OPAQUE)))
        refl = ReflectionHead(ctx, eye) { rx, ry -> curve(rx, ry, k) }
        root.addChild(refl.entity)
        hands = HandGuide(ctx, eye,
            SceneDirector.cfg.f("subway", "lockDuration", 1.6f), SceneDirector.cfg.f("subway", "shatterDuration", 1.6f),
            SceneDirector.cfg.f("subway", "simAlign", 1.2f),
            onLocked = { lockAt = time; Log.i(TAG, "hands locked at t=$time") },
            onDone = { Log.i(TAG, "hands shattered at t=$time") })
        buildBook()
        buildHolo()
    }

    /** 绘本：book 实体原点在书脊；右页绕书脊（u 轴）从合上（-π，封面朝上）翻到摊开（0）。 */
    private fun buildBook() {
        book = Entity().also { it.setName("book") }
        val top = mul(n, BT / 2f)
        val o = Vector3(0f, 0f, 0f)
        fun q(x0: Float, x1: Float, off: Vector3, mirror: Boolean = false): MeshResource {
            val uv = if (mirror) listOf(Vector2(1f, 0f), Vector2(0f, 0f), Vector2(0f, 1f), Vector2(1f, 1f))
            else listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f))
            return Geo.quad(
                add(off, Vector3(x0, 0f, 0f), mul(u, -BH / 2f)), add(off, Vector3(x1, 0f, 0f), mul(u, -BH / 2f)),
                add(off, Vector3(x1, 0f, 0f), mul(u, BH / 2f)), add(off, Vector3(x0, 0f, 0f), mul(u, BH / 2f)), uv)
        }
        val board = Geo.solid(Color4(0.32f, 0.27f, 0.2f, 1f))
        // 左半：书板 + 第一页
        book.addChild(ModelEntity(Geo.quad(
            add(o, Vector3(-BW - 0.012f, 0f, 0f), mul(u, -BH / 2f - 0.012f)), add(o, Vector3(0f, 0f, 0f), mul(u, -BH / 2f - 0.012f)),
            add(o, Vector3(0f, 0f, 0f), mul(u, BH / 2f + 0.012f)), add(o, Vector3(-BW - 0.012f, 0f, 0f), mul(u, BH / 2f + 0.012f))), board))
        book.addChild(ModelEntity(q(-BW, 0f, top), Geo.textured(Geo.bitmap(ctx, "subway/book_page1.jpg"), BlendingMode.OPAQUE)))
        // 右半：第二页 + 书板 + 封面（摊开时封面在下面，合上时翻到最上面）
        rightPage = Entity()
        rightPage.addChild(ModelEntity(q(0f, BW, add(top, mul(n, 0.001f))), Geo.textured(Geo.bitmap(ctx, "subway/book_page2.jpg"), BlendingMode.OPAQUE)))
        rightPage.addChild(ModelEntity(Geo.quad(
            Vector3(0f, 0f, 0f).let { add(it, mul(u, -BH / 2f - 0.012f)) }, add(Vector3(BW + 0.012f, 0f, 0f), mul(u, -BH / 2f - 0.012f)),
            add(Vector3(BW + 0.012f, 0f, 0f), mul(u, BH / 2f + 0.012f)), add(Vector3(0f, 0f, 0f), mul(u, BH / 2f + 0.012f))), board))
        rightPage.addChild(ModelEntity(q(0f, BW + 0.012f, mul(n, -0.004f), mirror = true), Geo.textured(Geo.bitmap(ctx, "subway/book_cover.jpg"), BlendingMode.OPAQUE)))
        book.addChild(rightPage)
        Geo.pose(rightPage, Vector3(0f, 0f, 0f), Quat(u, -PI.toFloat()))
    }

    /** 第一章投影：池塘插画 ch1_a（1272×720）+ 四道光束 + 发光文字（可轻触） */
    private fun buildHolo() {
        holo = Entity().also { it.setName("holo") }
        val top = add(bookSpine, mul(n, BT / 2f))
        fun h(x: Float, y: Float, z: Float) = add(top, Vector3(x, y, z))
        val pw = 1.0f
        val ph = pw * 720f / 1272f
        val pc = h(0f, 0.07f + ph / 2f, -0.5f)      // 底边与原布局一致
        val pic = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), pw, ph), Geo.textured(Geo.bitmap(ctx, "subway/ch1_a.jpg"), BlendingMode.OPAQUE))
        pic.setName(TEXT_NAME); Geo.pose(pic, pc)
        pic.components.set(InteractableComponent())
        pic.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(pw, ph, 0.03f))), PhysicsMaterialResource()))
        holo.addChild(pic)
        val apex = h(0f, 0.006f, 0f)
        val corners = listOf(
            add(pc, Vector3(-pw / 2f, -ph / 2f, 0f)), add(pc, Vector3(pw / 2f, -ph / 2f, 0f)),
            add(pc, Vector3(pw / 2f, ph / 2f, 0f)), add(pc, Vector3(-pw / 2f, ph / 2f, 0f)),
        )
        val beam = Geo.additive(Color4(1f, 0.9f, 0.65f, 1f), 0.10f)
        for (i in 0 until 4) holo.addChild(ModelEntity(Geo.tri(apex, corners[i], corners[(i + 1) % 4]), beam))
        val tw = 0.62f
        val th = tw * 560f / 1400f
        textMat = textMaterial()
        val text = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), tw, th), textMat)
        text.setName(TEXT_NAME); Geo.pose(text, h(0f, 0.16f, -0.22f))
        text.components.set(InteractableComponent())
        text.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(tw, th, 0.03f))), PhysicsMaterialResource()))
        holo.addChild(text)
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
        val idx = ArrayList<Int>()
        for (j in 0 until ny) for (i in 0 until nx) {
            val a = j * (nx + 1) + i; val b = a + 1; val c = a + nx + 1; val d = c + 1
            idx += listOf(a, c, b, b, c, d)
        }
        return MeshResource.createWithMeshModel(
            com.pico.spatial.core.ecs.resource.MeshModel(pos, idx, List(pos.size) { Vector3(0f, 0f, 1f) }, List(pos.size) { com.pico.spatial.core.math.Vector4(1f, 0f, 0f, 1f) }, uv),
            null, "pano")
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

    /** 网页同款发光文字：暖白楷体 + 柔光，背后一层很淡的墨绿薄纱 */
    private fun textMaterial(): UnlitMaterial {
        val w = 1400; val h = 560
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = RadialGradient(w / 2f, h / 2f, w * 0.48f, intArrayOf(0x57122616, 0x29122616, 0x00122616), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        })
        val kai = Typeface.create("serif", Typeface.NORMAL)
        fun line(txt: String, y: Float, size: Float, bold: Boolean, color: Int) {
            cv.drawText(txt, w / 2f, y, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = if (bold) Typeface.create(kai, Typeface.BOLD) else kai
                textSize = size; textAlign = Paint.Align.CENTER; this.color = color
                setShadowLayer(18f, 0f, 0f, 0xF2FFECB4.toInt())
            })
        }
        val ink = 0xFFFFFAEA.toInt()
        line("第一章", 72f, 42f, false, ink)
        line("不弃微末，常常播种", 176f, 92f, true, ink)
        line("其实，改变世界不一定需要做什么惊天动地的大事。", 268f, 58f, false, ink)
        line("有时，只是弯下腰，拾起一件被遗弃的东西，", 344f, 58f, false, ink)
        line("就能让一处土地重新焕发生机。", 420f, 58f, false, ink)
        line("—  轻触文字，走进花园深处  —", h - 34f, 40f, false, 0xF2FFE8AA.toInt())
        return Geo.textured(bmp, BlendingMode.TRANSPARENT)
    }

    // ---------------- 运行 ----------------
    fun onTap(e: Entity?) {
        if (hands.owns(e)) { hands.simulate(); return }
        var x = e; var isText = false
        while (x != null) { if (x.getName() == TEXT_NAME) { isText = true; break }; x = x.getParent() }
        if (isText && textReady && !tapped) {
            tapped = true
            Log.i(TAG, "chapter 1 tapped -> next scene")
            onNext()
        }
    }

    fun tick(dt0: Float) {
        val dt = dt0.coerceIn(0f, 0.05f)
        time += dt
        // 头显朝向 → 反光人物
        val q = runCatching { hmd.latestData?.hmdPose?.rotation }.getOrNull()
        if (q != null) {
            val fx = -2f * (q.x * q.z + q.w * q.y); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y)); val fy = -2f * (q.y * q.z - q.w * q.x)
            val yawLeft = Math.toDegrees(atan2(-fx, -fz).toDouble()).toFloat()
            val pitchUp = Math.toDegrees(asin(fy.coerceIn(-1f, 1f).toDouble())).toFloat()
            refl.tick(dt, -yawLeft, pitchUp)
        } else refl.tick(dt, 0f, 0f)

        // 双手引导
        if (time > handsDelay && hands.state == HandGuide.State.HIDDEN) {
            root.addChild(hands.root); hands.show()
            Log.i(TAG, "hands shown at t=$time tracker=${handTracker != null}")
        }
        if (SceneDirector.autoplay && !autoSimDone && time > handsDelay + 2.5f) { autoSimDone = true; hands.simulate() }
        hands.tick(dt, time, palm(true), palm(false))

        // 绘本：确认开始后 bookDelay 秒升起 → 翻开 → 投影与文字淡入
        if (lockAt >= 0f && bookT < 0f && time - lockAt >= bookDelay) {
            bookT = 0f
            Geo.opacity(book, 0f); root.addChild(book)
            Log.i(TAG, "book rising at t=$time")
        }
        if (bookT >= 0f) {
            bookT += dt
            val r = Geo.easeOutCubic(bookT / bookRise)
            Geo.pose(book, add(bookSpine, Vector3(0f, -0.28f * (1f - r), 0f)))
            Geo.opacity(book, Geo.smooth(bookT / (bookRise * 0.6f)))
            val o = Geo.easeInOut((bookT - bookRise) / bookOpen)
            Geo.pose(rightPage, Vector3(0f, 0f, 0f), Quat(u, -PI.toFloat() * (1f - o)))
            val ht = bookT - bookRise - bookOpen
            if (ht >= 0f) {
                if (holo.getParent() == null) { Geo.opacity(holo, 0f); root.addChild(holo) }
                Geo.opacity(holo, Geo.smooth(ht / holoFade))
                if (!textReady && ht >= holoFade) { textReady = true; readyAt = time; Log.i(TAG, "chapter 1 ready at t=$time") }
            }
            if (textReady) textMat.setOpacity(0.85f + 0.15f * sin(time * 1.6f))
        }
        if (SceneDirector.autoplay && textReady && !tapped && time - readyAt > 6f) {
            tapped = true; Log.i(TAG, "autoplay tap chapter 1"); onNext()
        }
    }

    /** 真实掌心（root 坐标）；没有手部追踪数据时为 null */
    private fun palm(left: Boolean): Vector3? = runCatching {
        val d = handTracker?.latestData ?: return null
        val hp = (if (left) d.left else d.right) ?: return null
        root.convertPositionFrom(hp.joint(HandJoint.Index.PALM).position, null)
    }.getOrNull()
}
