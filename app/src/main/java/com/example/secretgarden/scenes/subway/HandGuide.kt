package com.example.secretgarden.scenes.subway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.secretgarden.Glass
import com.example.secretgarden.scenes.subway.Geo.add
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * 双手引导（网页版 HANDS 段的原生重做）：
 * 身前约 35 cm、略低于视线处出现（跟着头走，手靠近后停住）手绘双手 + 动作捕捉风格骨架（21 个关节点、骨骼线、指尖方框、角框、扫描线）。
 * 真实双手（SDK 手部追踪的掌心）靠近画中手心约 19 cm 内并保持约 0.8 s 即对齐，久未对齐会自动放宽；
 * 模拟器上轻触任意一只手（或 autoplay）模拟对齐。
 * 对齐后锁定确认 [lockDur] 秒（暖色、角框收拢、指尖方框闪光、"✓ 已对齐"），随后手绘手拆成方块碎片从指尖开始飘散。
 */
internal class HandGuide(
    private val ctx: Context,
    private val eye: Vector3,
    private val lockDur: Float,
    private val shatterDur: Float,
    private val simAlign: Float,
    private val onLocked: () -> Unit,
    private val onDone: () -> Unit,
    /** 白天：左手 + 捧花的右手，只需右手（花）对齐 */
    private val day: Boolean = false,
) {
    companion object {
        const val NAME = "hand_guide"
        private const val HAND_H = 0.24f
        private const val HAND_NEAR = 0.20f     // 掌心离画中手心约 19 cm 内算对齐
        private val MINT = 0xFFD8F3E2.toInt()
        private val WARM = 0xFFFFE2A6.toInt()
        // 画中手 21 个关键点（像素）：腕 / 拇指 4 / 食指 4 / 中指 4 / 无名指 4 / 小指 4（与网页同）
        private val KP = mapOf(
            'l' to intArrayOf(130, 470, 300, 360, 350, 300, 385, 245, 420, 190, 290, 290, 315, 170, 335, 90, 352, 20, 235, 270, 260, 160, 275, 85, 290, 25,
                185, 285, 205, 170, 220, 100, 240, 45, 140, 330, 130, 250, 125, 200, 135, 160),
            'r' to intArrayOf(380, 470, 150, 360, 100, 310, 55, 260, 15, 210, 160, 270, 110, 160, 80, 95, 55, 40, 205, 260, 165, 150, 140, 80, 115, 15,
                245, 265, 215, 165, 195, 110, 180, 75, 280, 280, 265, 200, 250, 145, 240, 105),
        )
        // 白天画面（tools/day_subway 抠图，像素为 hand_day_*.png）
        private val KP_DAY = mapOf(
            'l' to intArrayOf(208, 544, 352, 464, 416, 368, 464, 304, 499, 269, 328, 304, 360, 208, 392, 144, 429, 83, 272, 288, 304, 192, 336, 128, 368, 72,
                216, 288, 240, 208, 272, 152, 293, 117, 168, 304, 184, 232, 208, 184, 224, 168),
            'r' to intArrayOf(448, 992, 416, 784, 352, 672, 288, 616, 224, 576, 384, 608, 304, 624, 224, 624, 248, 680, 400, 704, 304, 704, 208, 696, 272, 755,
                408, 784, 312, 776, 213, 776, 280, 813, 408, 856, 320, 848, 232, 840, 272, 861),
        )
        private const val DAY_PX = 0.00056f / 1.6f      // 抠图每像素对应的真实尺寸（m）
        private val BONES = intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 0, 5, 5, 6, 6, 7, 7, 8, 5, 9, 9, 10, 10, 11, 11, 12, 9, 13, 13, 14, 14, 15, 15, 16, 13, 17, 0, 17, 17, 18, 18, 19, 19, 20)
        private val TIPS = intArrayOf(4, 8, 12, 16, 20)
        private val PALM = intArrayOf(0, 5, 9, 13, 17)
    }

    enum class State { HIDDEN, IN, WAIT, LOCK, SHATTER, DONE }
    var state = State.HIDDEN
        private set

    val root = Entity().also { it.setName(NAME) }

    private inner class Hand(val k: Char) {
        val group = Entity().also { it.setName(NAME) }
        val img: Bitmap = Geo.bitmap(ctx, if (day) "subway/hand_day_$k.png" else "subway/hand_$k.png")
        val h = if (day) img.height * DAY_PX else HAND_H
        val w = h * img.width / img.height
        private val kps = (if (day) KP_DAY else KP)[k]!!
        val center = if (day) Vector3(if (k == 'l') -0.16f else 0.15f, eye.y - 0.10f + (if (k == 'l') 0f else 0.085f), -com.example.secretgarden.SceneDirector.cfg.f("daySubway", "handsDistance", 0.36f))
            else Vector3(if (k == 'l') -0.14f else 0.14f, eye.y - 0.09f, -com.example.secretgarden.SceneDirector.cfg.f("subway", "handsDistance", 0.32f))
        val palmLocal: Vector3          // 画中手心（root 坐标）
        val handMat = Geo.textured(img, BlendingMode.TRANSPARENT)
        val handEntity: Entity
        val overlayMat: UnlitMaterial
        val overlay: Entity
        val texMint: TextureResource
        val texWarm: TextureResource
        val scanMat = Geo.additive(Color4(0.85f, 0.95f, 0.89f, 1f), 0.45f)
        val scan: Entity
        val labelMat = Geo.textured(handLabel(""), BlendingMode.TRANSPARENT)
        val labelEntity: Entity
        var labelTxt = ""
        val shards = ArrayList<Shard>()
        var prog = 0f
        var near = 0f

        init {
            // 每只手正对眼睛（只绕竖直轴）
            val yaw = atan2(eye.x - center.x, eye.z - center.z)
            Geo.pose(group, center, Quat(Vector3(0f, 1f, 0f), yaw))
            handEntity = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), w, h), handMat).also { it.setName(NAME) }
            handEntity.components.set(InteractableComponent())
            handEntity.components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(w, h, 0.04f))), PhysicsMaterialResource()))
            group.addChild(handEntity)
            texMint = Geo.keptTexture(skeleton(MINT))
            texWarm = Geo.keptTexture(skeleton(WARM))
            overlayMat = Geo.textured(skeleton(MINT), BlendingMode.TRANSPARENT).apply { setBaseColorTexture(texMint); setOpacity(0.85f) }
            overlay = ModelEntity(Geo.rect(Vector3(0f, 0f, 0.004f), w * 1.12f, h * 1.12f), overlayMat)
            group.addChild(overlay)
            scan = ModelEntity(Geo.rect(Vector3(0f, 0f, 0f), w * 1.05f, 0.0025f), scanMat)
            group.addChild(scan)
            labelEntity = ModelEntity(Geo.rect(Vector3(0f, h / 2f + 0.045f, 0.006f), 0.16f, 0.03f), labelMat)
            group.addChild(labelEntity)
            val kp = kps
            var px = 0f; var py = 0f
            for (i in PALM) { px += kp[i * 2]; py += kp[i * 2 + 1] }
            palmLocal = toRoot(local(px / PALM.size, py / PALM.size))
            buildShards()
            root.addChild(group)
        }

        fun local(px: Float, py: Float) = Vector3((px / img.width - 0.5f) * w, (0.5f - py / img.height) * h, 0f)

        fun toRoot(v: Vector3): Vector3 {
            val yaw = atan2(eye.x - center.x, eye.z - center.z)
            val c = cos(yaw); val s = sin(yaw)
            return Vector3(center.x + c * v.x + s * v.z, center.y + v.y, center.z - s * v.x + c * v.z)
        }

        /** 骨架叠层：在比手图大 12% 的画布上画骨骼线、关节点、指尖方框、四角角框 */
        fun skeleton(color: Int): Bitmap {
            val sw = (img.width * 1.12f).toInt(); val sh = (img.height * 1.12f).toInt()
            val ox = (sw - img.width) / 2f; val oy = (sh - img.height) / 2f
            val b = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            val kp = kps
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 200; strokeWidth = 4f; style = Paint.Style.STROKE }
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 70; style = Paint.Style.FILL }
            for (i in BONES.indices step 2) {
                val a = BONES[i]; val c = BONES[i + 1]
                cv.drawLine(ox + kp[a * 2], oy + kp[a * 2 + 1], ox + kp[c * 2], oy + kp[c * 2 + 1], line)
            }
            for (i in 0 until 21) { cv.drawCircle(ox + kp[i * 2], oy + kp[i * 2 + 1], 13f, glow); cv.drawCircle(ox + kp[i * 2], oy + kp[i * 2 + 1], 6f, dot) }
            val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = 3f; style = Paint.Style.STROKE }
            for (t in TIPS) cv.drawRect(ox + kp[t * 2] - 16f, oy + kp[t * 2 + 1] - 16f, ox + kp[t * 2] + 16f, oy + kp[t * 2 + 1] + 16f, box)
            val cf = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = 6f; style = Paint.Style.STROKE }
            val L = 46f; val m = 6f
            for ((x, y, dx, dy) in listOf(floatArrayOf(m, m, 1f, 1f), floatArrayOf(sw - m, m, -1f, 1f), floatArrayOf(m, sh - m, 1f, -1f), floatArrayOf(sw - m, sh - m, -1f, -1f)).map { listOf(it[0], it[1], it[2], it[3]) }) {
                cv.drawLine(x, y, x + dx * L, y, cf); cv.drawLine(x, y, x, y + dy * L, cf)
            }
            return b
        }

        fun buildShards() {
            val nx = 9; val ny = 11
            val rnd = Random(if (k == 'l') 7 else 11)
            for (j in 0 until ny) for (i in 0 until nx) {
                val px0 = img.width * i / nx; val py0 = img.height * j / ny
                val px1 = img.width * (i + 1) / nx; val py1 = img.height * (j + 1) / ny
                // 跳过几乎透明的格子
                var opaque = 0
                for (sy in 0 until 4) for (sx in 0 until 4) {
                    val c = img.getPixel(px0 + (px1 - px0) * (sx * 2 + 1) / 8, py0 + (py1 - py0) * (sy * 2 + 1) / 8)
                    if (Color.alpha(c) > 40) opaque++
                }
                if (opaque < 3) continue
                val cw = (px1 - px0).toFloat() / img.width * w; val ch = (py1 - py0).toFloat() / img.height * h
                val c = local((px0 + px1) / 2f, (py0 + py1) / 2f)
                val mesh = Geo.rect(Vector3(0f, 0f, 0f), cw * 0.96f, ch * 0.96f,
                    px0.toFloat() / img.width, 1f - py1.toFloat() / img.height, px1.toFloat() / img.width, 1f - py0.toFloat() / img.height)
                val e = ModelEntity(mesh, handMat)
                val out = if (k == 'l') -1f else 1f
                shards += Shard(e, c,
                    Vector3(out * (0.03f + rnd.nextFloat() * 0.10f) + (rnd.nextFloat() - 0.5f) * 0.05f, 0.04f + rnd.nextFloat() * 0.12f, 0.02f + rnd.nextFloat() * 0.10f),
                    Vector3(rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f), 2f + rnd.nextFloat() * 5f,
                    (py0.toFloat() / img.height) * 0.55f + rnd.nextFloat() * 0.12f)   // 指尖（图片上方）先散
            }
        }

        fun setLabel(t: String) {
            if (t == labelTxt) return
            labelTxt = t; labelMat.setBaseColorTexture(TextureResource.create(handLabel(t)))
        }
    }

    private class Shard(val e: Entity, val p0: Vector3, val v: Vector3, axis: Vector3, val spin: Float, val delay: Float) {
        val axis: Vector3 = Geo.len(axis).let { l -> if (l < 1e-3f) Vector3(0f, 0f, 1f) else Geo.mul(axis, 1f / l) }
    }


    private val hands = listOf(Hand('l'), Hand('r'))
    private var t = 0f
    // 整组手相对头的位移与转角：跟着用户走，保证始终伸手够得到
    private var off: Vector3? = null; private var turn = 0f; private var waitT = 0f
    private fun out(p: Vector3): Vector3 { val o = off ?: Vector3(0f, 0f, 0f); val c = cos(turn); val s = sin(turn); return Vector3(c * p.x + s * p.z + o.x, p.y + o.y, -s * p.x + c * p.z + o.z) }
    private fun inn(p: Vector3): Vector3 { val o = off ?: Vector3(0f, 0f, 0f); val c = cos(turn); val s = sin(turn); val x = p.x - o.x; val z = p.z - o.z; return Vector3(c * x - s * z, p.y - o.y, s * x + c * z) }

    /** [head]：真实头部位置（root 坐标），[yaw]：相对场景正面的转角。手伸到附近后停住，不跟人抢 */
    fun follow(dt: Float, head: Vector3, yaw: Float) {
        if (state != State.IN && state != State.WAIT) return
        val goal = Geo.sub(head, eye); val o = off
        if (o == null) { off = goal; turn = yaw }
        else if (hands.none { it.near > 0.15f }) {
            val k = (dt * 3f).coerceAtMost(1f)
            if (Geo.len(Geo.sub(goal, o)) > 0.03f) off = add(o, Geo.mul(Geo.sub(goal, o), k))
            val d = atan2(sin(yaw - turn), cos(yaw - turn)); if (kotlin.math.abs(d) > 0.2f) turn += d * k
        }
        Geo.pose(root, off!!, Quat(Vector3(0f, 1f, 0f), turn))
    }

    private var simSince = -1f

    /** 放进场景的绘制顺序组（白天车厢是半透明的，不排序会盖住手）：手 n，骨架与标签 n+1 */
    fun order(g: com.pico.spatial.core.ecs.DrawOrderGroup, n: Int) {
        for (h in hands) {
            Geo.drawOrder(h.handEntity, g, n); for (s in h.shards) Geo.drawOrder(s.e, g, n)
            for (e in listOf(h.overlay, h.scan, h.labelEntity)) Geo.drawOrder(e, g, n + 1)
        }
    }

    fun show() {
        if (state != State.HIDDEN) return
        state = State.IN; t = 0f
        Geo.opacity(root, 0f)
    }

    /** 模拟对齐（点击手 / autoplay / 没有手部追踪时） */
    fun simulate() {
        if ((state == State.IN || state == State.WAIT) && simSince < 0f) simSince = t
    }

    /** 画中握花的位置（root 坐标），粒子花束从这里开始聚拢 */
    val grip: Vector3 get() = hands.last().let { out(it.toRoot(it.local((1062f - 870f) * 1.6f, (770f - 310f) * 1.6f))) }

    fun owns(e: Entity?): Boolean {
        var x = e
        while (x != null) { if (x.getName() == NAME) return true; x = x.getParent() }
        return false
    }

    /** palmL / palmR：真实掌心位置（root 坐标），没有追踪时为 null */
    fun tick(dt: Float, time: Float, palmL: Vector3?, palmR: Vector3?) {
        if (state == State.HIDDEN || state == State.DONE) return
        t += dt
        when (state) {
            State.IN -> { Geo.opacity(root, Geo.smooth(t / 0.9f)); if (t > 0.9f) state = State.WAIT; trackAndGuide(dt, time, palmL, palmR) }
            State.WAIT -> trackAndGuide(dt, time, palmL, palmR)
            State.LOCK -> lock(time)
            State.SHATTER -> shatter()
            else -> {}
        }
    }

    private var logT = 0f
    private fun trackAndGuide(dt: Float, time: Float, palmL: Vector3?, palmR: Vector3?) {
        logT += dt
        if (palmL != null || palmR != null) waitT += dt
        val reach = HAND_NEAR * (1f + 0.25f * Geo.smooth((waitT - 8f) / 10f))          // 8 秒还没对上就稍微放宽，最多约 24 cm
        if (logT > 1f) { logT = 0f; android.util.Log.i("HandGuide", "palmL=$palmL target=${out(hands[0].palmLocal)} palmR=$palmR target=${out(hands[1].palmLocal)} reach=$reach prog=${hands.map { it.prog }}") }
        val sim = if (simSince >= 0f) Geo.c01((t - simSince) / simAlign) else -1f
        for ((h, palm) in hands.zip(listOf(palmL, palmR))) {
            val target = if (palm != null) 1f - Geo.smooth((Geo.len(Geo.sub(inn(palm), h.palmLocal).let { Vector3(it.x, it.y, it.z * 0.65f) }) - reach * 0.6f) / reach) else 0f
            h.near += (target - h.near) * (dt * 6f).coerceAtMost(1f)
            h.prog = if (sim >= 0f) sim else if (h.prog >= 1f) 1f else if (h.near > 0.7f) (h.prog + dt * 1.25f).coerceAtMost(1f) else (h.prog - dt * 0.5f).coerceAtLeast(0f)
            val per = 2.4f
            val ph = (time % per) / per
            Geo.pose(h.scan, Vector3(0f, cos(ph * 2f * PI.toFloat()) * h.h * 0.47f, 0.005f))
            h.overlayMat.setOpacity(0.55f + 0.45f * h.near)
            h.handMat.setOpacity(1f - 0.65f * h.near)          // 真手靠近时画中的手变淡，露出真手
            h.setLabel((if (h.k == 'l') "左手" else "右手") + if (h.prog > 0.02f) " 对齐中 ${(h.prog * 10).toInt() * 10}%" else " 识别中")
        }
        if (if (day) hands.last().prog >= 1f else hands.all { it.prog >= 1f }) {
            state = State.LOCK; t = 0f
            for (h in hands) { h.overlayMat.setBaseColorTexture(h.texWarm); h.scanMat.setBaseColor(Color4(1f, 0.89f, 0.65f, 1f)) }
            onLocked()
        }
    }

    private fun lock(time: Float) {
        val lock = Geo.c01(t / (lockDur * 0.94f))
        for (h in hands) {
            // 角框从放大 1.25 收拢到 1.0；中段指尖方框闪光（叠层整体亮度脉冲）
            val s = 1.25f - 0.25f * Geo.easeOutCubic(lock / 0.45f)
            Geo.tf(h.overlay).setScaleVector(Vector3(s, s, 1f))
            val flash = exp(-((lock - 0.55f) / 0.08f).let { it * it })
            h.overlayMat.setOpacity((0.85f + 0.15f * flash).coerceAtMost(1f))
            val ph = Geo.c01(lock / 0.4f)
            Geo.pose(h.scan, Vector3(0f, (1f - 2f * ph) * h.h * 0.47f, 0.005f))
            h.scanMat.setOpacity(if (ph < 1f) 0.9f else 0f)
            h.setLabel((if (h.k == 'l') "左手" else "右手") + if (lock > 0.6f) " ✓已对齐" else " 对齐中 100%")
        }
        if (t > lockDur) {
            state = State.SHATTER; t = 0f
            for (h in hands) {
                h.handEntity.components[com.pico.spatial.core.ecs.ModelComponent::class.java]?.isVisible = false
                for (s in h.shards) { Geo.pose(s.e, s.p0); h.group.addChild(s.e) }
            }
        }
    }

    private fun shatter() {
        val ui = 1f - Geo.c01(t / 0.5f)
        for (h in hands) {
            h.overlayMat.setOpacity(0.85f * ui); h.labelMat.setOpacity(ui); h.scanMat.setOpacity(0f)
            h.handMat.setOpacity(0.35f + 0.65f * Geo.c01(t / 0.25f))
            for (s in h.shards) {
                val u = Geo.c01((t - s.delay) / (shatterDur - 0.7f).coerceAtLeast(0.3f))
                val e = Geo.easeOutCubic(u)
                val p = add(s.p0, Geo.mul(s.v, e * 1.6f), Vector3(0f, -0.02f * u * u, 0f))
                Geo.pose(s.e, p, Quat(s.axis, s.spin * u), (1f - 0.6f * u).coerceAtLeast(0.01f))
                Geo.opacity(s.e, 1f - Geo.smooth((u - 0.25f) / 0.75f))
            }
        }
        if (t > shatterDur + 0.2f) {
            state = State.DONE
            for (h in hands) h.group.removeFromParent()
            onDone()
        }
    }
}

/** 手上方的状态胶囊 */
internal fun handLabel(t: String): Bitmap {
    val b = Bitmap.createBitmap(512, 96, Bitmap.Config.ARGB_8888)
    if (t.isNotEmpty()) {
        val c = Canvas(b); val p = Glass.text(40f, true, align = Paint.Align.LEFT); val w = p.measureText(t)
        val l = (512f - w - 122f) / 2f
        Glass.panel(c, android.graphics.RectF(l, 9f, l + w + 122f, 87f), 39f, 8f, 2.5f)
        Glass.glyph(c, if (t.contains('✓')) Glass.Icon.CHECK else Glass.Icon.HAND, l + 50f, 48f, 44f, stroke = 1.9f); c.drawText(t.replace("✓", "").trim(), l + 84f, 62f, p)
    }
    return b
}
