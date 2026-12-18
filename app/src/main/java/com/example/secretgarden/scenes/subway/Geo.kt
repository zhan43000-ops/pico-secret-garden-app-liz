package com.example.secretgarden.scenes.subway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4

/** 地铁场景用的小工具：直接按坐标生成面片网格（纹理 v=0 在下方，模拟器实测），材质与变换辅助。 */
internal object Geo {
    private val N = Vector3(0f, 0f, 1f)
    private val T = Vector4(1f, 0f, 0f, 1f)

    /** 四边形：a 左下, b 右下, c 右上, d 左上；uv 依次给出 */
    fun quad(
        a: Vector3, b: Vector3, c: Vector3, d: Vector3,
        uv: List<Vector2> = listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f)),
        name: String = "quad",
    ): MeshResource = MeshResource.createWithMeshModel(
        MeshModel(listOf(a, b, c, d), listOf(0, 1, 2, 0, 2, 3), List(4) { N }, List(4) { T }, uv), null, name,
    )

    /** 以 c 为中心、平行于 XY 平面的矩形 */
    fun rect(c: Vector3, w: Float, h: Float, u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f) = quad(
        add(c, Vector3(-w / 2f, -h / 2f, 0f)), add(c, Vector3(w / 2f, -h / 2f, 0f)),
        add(c, Vector3(w / 2f, h / 2f, 0f)), add(c, Vector3(-w / 2f, h / 2f, 0f)),
        listOf(Vector2(u0, v0), Vector2(u1, v0), Vector2(u1, v1), Vector2(u0, v1)),
    )

    fun tri(a: Vector3, b: Vector3, c: Vector3): MeshResource = MeshResource.createWithMeshModel(
        MeshModel(listOf(a, b, c), listOf(0, 1, 2), List(3) { N }, List(3) { T },
            listOf(Vector2(0.5f, 0f), Vector2(0f, 1f), Vector2(1f, 1f))),
        null, "beam",
    )

    /** 规则网格（行优先，(nx+1)*(ny+1) 个点），用于贴在弧面上的面片 */
    fun grid(pos: List<Vector3>, uv: List<Vector2>, nx: Int, ny: Int, name: String): MeshResource {
        val idx = ArrayList<Int>()
        for (j in 0 until ny) for (i in 0 until nx) {
            val a = j * (nx + 1) + i; val b = a + 1; val c = a + nx + 1; val d = c + 1
            idx += listOf(a, c, b, b, c, d)
        }
        return MeshResource.createWithMeshModel(MeshModel(pos, idx, List(pos.size) { N }, List(pos.size) { T }, uv), null, name)
    }

    /** 任意三角形网格 */
    fun mesh(pos: List<Vector3>, uv: List<Vector2>, idx: List<Int>, name: String): MeshResource =
        MeshResource.createWithMeshModel(MeshModel(pos, idx, List(pos.size) { N }, List(pos.size) { T }, uv), null, name)

    fun add(vararg v: Vector3): Vector3 {
        var x = 0f; var y = 0f; var z = 0f
        for (e in v) { x += e.x; y += e.y; z += e.z }
        return Vector3(x, y, z)
    }

    fun mul(v: Vector3, k: Float) = Vector3(v.x * k, v.y * k, v.z * k)
    fun sub(a: Vector3, b: Vector3) = Vector3(a.x - b.x, a.y - b.y, a.z - b.z)
    fun len(v: Vector3) = kotlin.math.sqrt(v.x * v.x + v.y * v.y + v.z * v.z)

    fun solid(c: Color4) = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setBaseColor(c); setCullingMode(MaterialCullingMode.NONE); setApplyToneMapping(false)
    }

    private val preloaded = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    /** 在后台线程先把图片解码好，随后 [bitmap] / [bitmapStraight] 直接取用（取一次即释放缓存） */
    suspend fun preload(ctx: Context, straight: List<String>, plain: List<String>) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        for (a in straight) bitmapStraight(ctx, a).let { preloaded[a] = it }
        for (a in plain) bitmap(ctx, a).let { preloaded[a] = it }
    }

    fun bitmap(ctx: Context, asset: String): Bitmap =
        preloaded.remove(asset) ?: ctx.assets.open(asset).use { BitmapFactory.decodeStream(it) }!!

    /** 不预乘 alpha 的解码：SDK 按直通 alpha 混合，预乘过的半透明边缘会发灰发暗 */
    fun bitmapStraight(ctx: Context, asset: String): Bitmap =
        preloaded.remove(asset) ?: ctx.assets.open(asset).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = false }) }!!

    /** 会被反复换上换下的贴图：SDK 会自动释放没有材质在用的贴图，再次使用会崩溃，所以转为全局资源 */
    fun keptTexture(bmp: Bitmap): TextureResource = TextureResource.create(bmp).also { it.toGlobal() }

    /**
     * 共享贴图：花园途中才用到的图（开花特效、字幕、图标、地图）在地铁阶段用 [share] 提前建好并复用。
     * 12-18 头显无响应的原因：花园渲染满载时主线程新建贴图要等 GPU，一次能卡几秒到一分多钟。
     * 贴图默认跟着创建它的场景一起释放（地铁卸载后再用会闪退），所以共享贴图要转成全局（toGlobal），用前再检查是否仍有效。
     * 没有登记过的 Bitmap 仍然每次新建，和以前一样。
     */
    private val shared = java.util.IdentityHashMap<Bitmap, TextureResource>()
    fun share(bmp: Bitmap): TextureResource = synchronized(shared) {
        shared[bmp]?.takeIf { it.valid } ?: TextureResource.create(bmp).also { it.toGlobal(); shared[bmp] = it }
    }
    fun texture(bmp: Bitmap): TextureResource = synchronized(shared) { shared[bmp]?.takeIf { it.valid } } ?: TextureResource.create(bmp)

    fun textured(bmp: Bitmap, mode: BlendingMode) = UnlitMaterial.create(mode).apply {
        setBaseColorTexture(texture(bmp))
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
        setApplyToneMapping(false)
        if (mode != BlendingMode.OPAQUE) setDepthWrite(false)
    }

    fun additive(c: Color4, opacity: Float) = UnlitMaterial.create(BlendingMode.ADD).apply {
        setBaseColor(c); setOpacity(opacity)
        setCullingMode(MaterialCullingMode.NONE); setDepthWrite(false); setApplyToneMapping(false)
    }

    fun tf(e: Entity): TransformComponent =
        e.components[TransformComponent::class.java] ?: TransformComponent().also { e.components.set(it) }

    fun pose(e: Entity, p: Vector3, q: Quat? = null, s: Float? = null) {
        val t = tf(e)
        t.setPosition(p)
        if (q != null) t.setQuaternion(q)
        if (s != null) t.setScaleVector(Vector3(s, s, s))
    }

    fun opacity(e: Entity, a: Float) {
        val oc = e.components[OpacityControllerComponent::class.java]
        if (oc == null) e.components[OpacityControllerComponent::class.java] = OpacityControllerComponent(a) else oc.opacity = a
    }

    fun c01(x: Float) = x.coerceIn(0f, 1f)
    fun smooth(x: Float): Float { val t = c01(x); return t * t * (3 - 2 * t) }
    fun easeOutCubic(x: Float): Float { val t = 1 - c01(x); return 1 - t * t * t }
    fun easeInOut(x: Float): Float { val t = c01(x); return if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).let { it * it * it } / 2 }

    /** 同一 DrawOrderGroup 内按 order 绘制（小的先画）；递归作用于所有带模型的子实体 */
    fun drawOrder(e: com.pico.spatial.core.ecs.Entity, g: com.pico.spatial.core.ecs.DrawOrderGroup, order: Int) {
        if (e.components[com.pico.spatial.core.ecs.ModelComponent::class.java] != null)
            e.components.set(com.pico.spatial.core.ecs.DrawOrderGroupComponent(g, order))
        for (c in e.getChildren()) drawOrder(c, g, order)
    }
}
