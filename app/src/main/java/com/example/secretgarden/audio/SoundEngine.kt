package com.example.secretgarden.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 网页版 Web Audio 实时合成的原生移植（无外部音频文件），AudioTrack 立体声 22.05 kHz 流式输出。
 *  地铁：低频轰鸣（棕噪 + 低通）+ 车厢中频噪声 + 高频嘶声 + 轮轨"咔哒" + 隧道掠过声 + 报站（叮咚 + 打包录音）
 *  投影：风声（带通噪声）+ 鸟鸣 + 八音盒五声音阶琶音；双手锁定的"嘀"声与和弦
 *  预先合成的循环（tools/build_ambience.py）：花园的钢琴和颂钵、白天列车的风声和亮音
 * 所有调用都可在任意线程，事件通过队列交给音频线程。
 */
object SoundEngine {
    private const val TAG = "SoundEngine"
    private const val SR = 22050

    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var announcePcm: FloatArray? = null

    // 目标增益（主线程写，音频线程平滑跟随）
    @Volatile var masterTarget = 0f
    @Volatile var trainTarget = 1f
    @Volatile var natureTarget = 0f
    /** 花园背景音（溪流、风、鸟鸣、舒缓的音乐） */
    @Volatile var gardenTarget = 0f
    /** 白天地铁的音乐 */
    @Volatile var dayTarget = 0f
    @Volatile private var dayLoop: ShortArray? = null
    /** 花园里一点点钢琴 + 颂钵：跟着花园背景音的音量走，[calmMix] 是它相对背景音的比例；与 garden_loop 等长、同步播放（和弦对齐） */
    @Volatile var calmMix = 0.6f
    @Volatile private var calmLoop: ShortArray? = null
    /** 白天列车的风声和亮音（只在白天列车里打开；第二章房间里白天音乐照常、没有风）：再乘白天音乐的音量；与 day_loop 等长、同步播放 */
    @Volatile var airTarget = 0f
    @Volatile private var airLoop: ShortArray? = null
    private fun loadLoop(ctx: Context, asset: String): ShortArray {
        val b = java.nio.ByteBuffer.wrap(ctx.assets.open(asset).use { it.readBytes() }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.position(44); val s = ShortArray(b.remaining() / 2); b.asShortBuffer().get(s); return s
    }
    /** 回到白天地铁：后台读入音乐，读完即淡入 */
    fun enterDay(ctx: Context) {
        start(ctx); dayTarget = 0.9f
        if (dayLoop == null) Thread({ runCatching { val a = loadLoop(ctx, "audio/day_air.wav"); airLoop = a; dayLoop = loadLoop(ctx, "audio/day_loop.wav"); Log.i(TAG, "day music ready") }.onFailure { Log.e(TAG, "day music failed", it) } }, "day-audio").start()
    }
    /** 限幅：小声原样通过，接近满幅时平滑压住，放大音乐也不会破音 */
    private fun soft(x: Float): Float { val a = abs(x); return if (a < 0.6f) x else { val y = 0.6f + 0.4f * kotlin.math.tanh((a - 0.6f) / 0.4f); if (x < 0f) -y else y } }
    /** 0 = 正常，1 = 人在水下：所有声音变闷 */
    @Volatile var muffle = 0f
    /** 花园音效总音量 */
    @Volatile var fxGain = 1f
    @Volatile private var gardenLoop: ShortArray? = null       // 立体声交错
    private val fx = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
    private val lastFx = HashMap<String, Int>()

    /** 进入花园：后台读入背景音和音效，读完即淡入 */
    fun enterGarden(ctx: Context, gain: Float) {
        start(ctx); masterTarget = 0.9f; gardenTarget = gain; dayTarget = 0f
        if (gardenLoop == null) Thread({
            runCatching {
                for (n in ctx.assets.list("audio/garden").orEmpty()) if (n.endsWith(".wav") && !n.endsWith("_loop.wav")) fx[n.removeSuffix(".wav")] = loadWav(ctx, "audio/garden/$n")
                calmLoop = runCatching { loadLoop(ctx, "audio/garden/calm_loop.wav") }.onFailure { Log.e(TAG, "calm loop failed", it) }.getOrNull()
                val s = loadLoop(ctx, "audio/garden/garden_loop.wav"); gardenLoop = s
                Log.i(TAG, "garden audio ready: loop ${s.size / 2 / SR} s, ${fx.size} effects")
            }.onFailure { Log.e(TAG, "garden audio failed", it) }
        }, "garden-audio").start()
    }

    /** 播放花园音效；[name] 末尾不带编号时在 name1..nameN 里随机挑（不连续重复） */
    fun play(name: String, gain: Float = 1f, pan: Float = 0f, delaySec: Float = 0f) {
        val pcm = fx[name] ?: run {
            val n = (1..9).takeWhile { fx.containsKey("$name$it") }.size; if (n == 0) return
            var i = 1 + rnd.nextInt(n); if (n > 1 && i == lastFx[name]) i = i % n + 1
            lastFx[name] = i; fx["$name$i"]
        } ?: return
        pending += Clip(at(delaySec), pcm, gain * fxGain).also { it.pan = pan.coerceIn(-1f, 1f) }
    }

    private val pending = java.util.concurrent.ConcurrentLinkedQueue<Voice>()
    private val rnd = Random(7)

    // ---------------- 声音单元 ----------------
    private abstract class Voice(var start: Long) {     // start：采样序号
        abstract val bus: Int                               // 0 master, 1 train, 2 nature
        var pan = 0f
        abstract fun sample(i: Long): Float                 // i = 自 start 起的采样数；返回 NaN 表示结束
    }

    /** 正弦/三角波，10 ms 起音、指数衰减到 dec 秒；可选频率指数滑动 */
    private class Tone(start: Long, val f0: Float, val f1: Float, val glide: Float, val peak: Float, val dec: Float,
                       val tri: Boolean, override val bus: Int) : Voice(start) {
        private var ph = 0.0
        private val n = (dec * SR).toLong() + SR / 20
        private val k = ln(peak / 0.0005f) / dec
        override fun sample(i: Long): Float {
            if (i >= n) return Float.NaN
            val t = i.toFloat() / SR
            val f = if (glide > 0f && t < glide) f0 * exp(ln(f1 / f0) * t / glide) else if (glide > 0f) f1 else f0
            ph += 2.0 * PI * f / SR
            val env = if (t < 0.01f) peak * t / 0.01f else peak * exp(-k * (t - 0.01f))
            val s = if (tri) (2.0 / PI * kotlin.math.asin(sin(ph))).toFloat() else sin(ph).toFloat()
            return s * env
        }
    }

    /** 带通噪声冲击（轮轨、鸟鸣气声）：4 ms 起音、指数衰减 */
    private class NoiseHit(start: Long, f: Float, q: Float, val peak: Float, val dec: Float, override val bus: Int) : Voice(start) {
        private val bp = Biquad.bandpass(f, q)
        private val n = (dec * SR).toLong()
        private val k = ln(peak / 0.0005f) / dec
        private val r = Random(start)
        override fun sample(i: Long): Float {
            if (i >= n) return Float.NaN
            val t = i.toFloat() / SR
            val env = if (t < 0.004f) peak * t / 0.004f else peak * exp(-k * (t - 0.004f))
            return bp.run(r.nextFloat() * 2f - 1f) * env
        }
    }

    /** 隧道灯 / 会车掠过：带通中心 300→1300→260 Hz，增益 0→0.07→0，约 1.9 s */
    private class Whoosh(start: Long) : Voice(start) {
        override val bus = 1
        private val r = Random(start)
        private var bp = Biquad.bandpass(300f, 0.9f)
        override fun sample(i: Long): Float {
            val t = i.toFloat() / SR
            if (t > 1.9f) return Float.NaN
            if (i % 64L == 0L) {
                val f = if (t < 0.8f) 300f * exp(ln(1300f / 300f) * t / 0.8f) else 1300f * exp(ln(260f / 1300f) * (t - 0.8f) / 1.0f)
                bp.setBandpass(f.coerceIn(200f, 2000f), 0.9f)
            }
            val g = if (t < 0.7f) 0.07f * t / 0.7f else 0.07f * (1f - (t - 0.7f) / 1.2f).coerceAtLeast(0f)
            return bp.run(r.nextFloat() * 2f - 1f) * g
        }
    }

    /** 播放一段录音（单声道 22.05 kHz） */
    private class Clip(start: Long, val pcm: FloatArray, val gain: Float) : Voice(start) {
        override val bus = 0
        override fun sample(i: Long): Float = if (i >= pcm.size) Float.NaN else pcm[i.toInt()] * gain
    }

    /** 读 16 位单声道 WAV（采样率须为 [SR]） */
    private fun loadWav(ctx: Context, asset: String): FloatArray {
        val b = java.nio.ByteBuffer.wrap(ctx.assets.open(asset).use { it.readBytes() }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.position(12)
        while (true) {
            val id = b.int; val n = b.int
            if (id == 0x61746164) return FloatArray(n / 2) { b.short / 32768f }     // "data"
            b.position(b.position() + n)
        }
    }

    private class Biquad(var b0: Float, var b1: Float, var b2: Float, var a1: Float, var a2: Float) {
        private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f
        fun run(x: Float): Float { val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y }
        fun setBandpass(f: Float, q: Float) { val c = bandpass(f, q); b0 = c.b0; b1 = c.b1; b2 = c.b2; a1 = c.a1; a2 = c.a2 }
        companion object {
            fun bandpass(f: Float, q: Float): Biquad {
                val w = 2.0 * PI * f / SR; val al = sin(w) / (2 * q); val a0 = 1 + al
                return Biquad((al / a0).toFloat(), 0f, (-al / a0).toFloat(), (-2 * kotlin.math.cos(w) / a0).toFloat(), ((1 - al) / a0).toFloat())
            }
            fun lowpass(f: Float, q: Float = 0.707f): Biquad {
                val w = 2.0 * PI * f / SR; val al = sin(w) / (2 * q); val c = kotlin.math.cos(w); val a0 = 1 + al
                return Biquad(((1 - c) / 2 / a0).toFloat(), ((1 - c) / a0).toFloat(), ((1 - c) / 2 / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al) / a0).toFloat())
            }
            fun highpass(f: Float, q: Float = 0.707f): Biquad {
                val w = 2.0 * PI * f / SR; val al = sin(w) / (2 * q); val c = kotlin.math.cos(w); val a0 = 1 + al
                return Biquad(((1 + c) / 2 / a0).toFloat(), (-(1 + c) / a0).toFloat(), ((1 + c) / 2 / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al) / a0).toFloat())
            }
        }
    }

    @Volatile private var clock = 0L      // 已输出的采样数
    private fun at(delaySec: Float) = clock + (delaySec * SR).toLong()

    // ---------------- 公共接口 ----------------
    fun start(ctx: Context) {
        if (running) return
        running = true
        masterTarget = 0.9f
        ensureVolume(ctx)
        thread = Thread({ loop() }, "SoundEngine").apply { priority = Thread.MAX_PRIORITY; start() }
        announcePcm = runCatching { loadWav(ctx, "audio/announce_zh.wav") }.onFailure { Log.e(TAG, "announce clip failed", it) }.getOrNull()
        Log.i(TAG, "started")
    }

    /** 启动时把媒体音量调到至少 11/15（头显调试时确认合适的音量）；用户已经调得更大就不动 */
    private fun ensureVolume(ctx: Context) = runCatching {
        val am = ctx.getSystemService(android.media.AudioManager::class.java) ?: return@runCatching
        val s = android.media.AudioManager.STREAM_MUSIC; val max = am.getStreamMaxVolume(s); val want = Math.round(max * 11f / 15f); val cur = am.getStreamVolume(s)
        if (cur < want) am.setStreamVolume(s, want, 0)
        Log.i(TAG, "media volume $cur -> ${maxOf(cur, want)} / $max")
    }.onFailure { Log.e(TAG, "set volume failed", it) }

    fun stop() {
        running = false
    }

    /** 轮轨：两节车轮依次压过轨缝 */
    fun clack(strength: Float) {
        for ((dt, k) in listOf(0f to 1f, 0.11f to 0.8f)) {
            pending += NoiseHit(at(0.01f + dt), 1500f + rnd.nextFloat() * 500f, 1.2f, 0.09f * k * strength, 0.09f, 1)
            pending += Tone(at(0.01f + dt), 92f, 46f, 0.12f, 0.2f * k * strength, 0.16f, false, 1)
        }
    }

    fun whoosh() { pending += Whoosh(at(0f)) }

    /** 报站：叮咚 + 打包的中文录音（不依赖系统 TTS：部分头显的引擎自称支持中文却不出声） */
    fun announce() {
        for ((dt, f) in listOf(0f to 659.3f, 0.5f to 523.3f)) {
            pending += Tone(at(0.05f + dt), f, f, 0f, 0.12f, 1.4f, false, 0)
            pending += Tone(at(0.05f + dt), f * 2, f * 2, 0f, 0.025f, 0.8f, false, 0)
        }
        val pcm = announcePcm
        if (pcm != null) pending += Clip(at(1.5f), pcm, 0.75f)
        Log.i(TAG, "announce voice=${pcm != null} samples=${pcm?.size}")
    }

    /** 鸟鸣：几声快速上滑的短音 */
    fun chirp() {
        val pan = rnd.nextFloat() * 1.6f - 0.8f; val base = 2400f + rnd.nextFloat() * 1400f; val n = 2 + rnd.nextInt(4)
        var w = 0f
        repeat(n) {
            pending += Tone(at(w), base * 0.85f, base * (1.25f + rnd.nextFloat() * 0.3f), 0.06f, 0.025f, 0.09f, false, 2).also { it.pan = pan }
            w += 0.07f + rnd.nextFloat() * 0.05f
        }
    }

    /** 投影升起：八音盒五声音阶琶音 */
    fun chapter() {
        val sc = floatArrayOf(523.3f, 587.3f, 659.3f, 784f, 880f, 1046.5f, 1174.7f)
        var i = rnd.nextInt(3)
        for (k in 0 until 8) {
            i = (i + if (rnd.nextFloat() < 0.65f) 1 else -1).coerceIn(0, sc.size - 1)
            val w = 0.6f + k * 0.24f + (rnd.nextFloat() - 0.5f) * 0.03f
            pending += Tone(at(w), sc[i], sc[i], 0f, 0.045f, 1.6f, false, 0)
            pending += Tone(at(w), sc[i] * 3, sc[i] * 3, 0f, 0.008f, 0.5f, false, 0)
        }
    }

    /** 双手锁定：指尖依次锁定的"嘀" + 一声和弦 */
    fun lock() {
        for (i in 0 until 5) pending += Tone(at(i * 0.09f), 1568f + i * 90, 1568f + i * 90, 0f, 0.02f, 0.12f, true, 0).also { it.pan = if (i % 2 == 1) 0.3f else -0.3f }
        for ((f, p, d) in listOf(Triple(1046.5f, 0.05f, 1.4f), Triple(1568f, 0.03f, 1.6f), Triple(2093f, 0.012f, 0.9f)))
            pending += Tone(at(0.62f), f, f, 0f, p, d, false, 0)
    }

    // ---------------- 音频线程 ----------------
    private fun loop() {
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SR).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(minBuf, SR / 10 * 8))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track.play()
        val frames = 512
        val out = FloatArray(frames * 2)
        val voices = ArrayList<Voice>()
        val r = Random(3)
        // 持续层
        var brown = 0f
        val rumbleLp = Biquad.lowpass(140f); val midBp = Biquad.bandpass(420f, 0.6f); val hiHp = Biquad.highpass(3200f)
        val windBp = Biquad.bandpass(900f, 0.5f)
        var master = 0f; var train = 1f; var nature = 0f; var garden = 0f; var muf = 0f; var ml = 0f; var mr = 0f; var loopAt = 0; var dayAt = 0; var dayG = 0f; var airG = 0f; var lastLog = 0L
        val smooth = 1f - exp(-1f / (SR * 0.6f))
        var lfoPh = 0.0
        try {
            while (running) {
                while (true) { val v = pending.poll() ?: break; voices += v }
                for (f in 0 until frames) {
                    val n = clock + f
                    master += (masterTarget - master) * smooth; train += (trainTarget - train) * smooth; nature += (natureTarget - nature) * smooth
                    lfoPh += 2.0 * PI / SR
                    val w = r.nextFloat() * 2f - 1f
                    brown = (brown + 0.02f * w) / 1.02f
                    val rumble = rumbleLp.run(brown * 3.5f) * (0.5f + 0.12f * sin(lfoPh * 0.07).toFloat())
                    val mid = midBp.run(w) * (0.04f + 0.01f * sin(lfoPh * 0.13).toFloat())
                    val hiss = hiHp.run(w) * 0.005f
                    if (n % 64L == 0L) windBp.setBandpass(900f + 380f * sin(lfoPh * 0.18).toFloat(), 0.5f)
                    val wind = windBp.run(r.nextFloat() * 2f - 1f) * 0.022f
                    var l = (rumble + mid + hiss) * train + wind * nature
                    var rr = l
                    val it = voices.iterator()
                    while (it.hasNext()) {
                        val v = it.next()
                        if (n < v.start) continue
                        val s = v.sample(n - v.start)
                        if (s.isNaN()) { it.remove(); continue }
                        val g = when (v.bus) { 1 -> train; 2 -> nature; else -> 1f }
                        val pl = sqrt((1f - v.pan) / 2f); val pr = sqrt((1f + v.pan) / 2f)
                        l += s * g * pl * 1.414f; rr += s * g * pr * 1.414f
                    }
                    gardenLoop?.let { g ->
                        garden += (gardenTarget - garden) * smooth * 0.35f         // 约 3 秒淡入
                        l += g[loopAt] / 32768f * garden; rr += g[loopAt + 1] / 32768f * garden
                        calmLoop?.let { b -> if (loopAt + 1 < b.size) { val k = garden * calmMix; l += b[loopAt] / 32768f * k; rr += b[loopAt + 1] / 32768f * k } }
                        loopAt += 2; if (loopAt >= g.size) loopAt = 0
                    }
                    dayLoop?.let { g ->
                        dayG += (dayTarget - dayG) * smooth * 0.35f
                        l += g[dayAt] / 32768f * dayG; rr += g[dayAt + 1] / 32768f * dayG
                        airLoop?.let { a -> airG += (airTarget - airG) * smooth * 0.35f; if (dayAt + 1 < a.size) { val k = dayG * airG; l += a[dayAt] / 32768f * k; rr += a[dayAt + 1] / 32768f * k } }
                        dayAt += 2; if (dayAt >= g.size) dayAt = 0
                    }
                    muf += (muffle - muf) * 0.0006f
                    if (muf > 0.001f) { val k = 1f - 0.955f * muf; ml += (l - ml) * k; mr += (rr - mr) * k; l = ml * (1f + muf * 0.5f); rr = mr * (1f + muf * 0.5f) } else { ml = l; mr = rr }
                    out[f * 2] = soft(l * master); out[f * 2 + 1] = soft(rr * master)
                }
                clock += frames
                if (clock - lastLog > SR * 10L) { lastLog = clock; var e = 0f; for (x in out) e += x * x
                    Log.i(TAG, "level %.1f dB garden=%.2f day=%.2f train=%.2f".format(db(sqrt(e / out.size)), garden, dayG, train)) }
                track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "audio loop failed", t)
        } finally {
            runCatching { track.stop(); track.release() }
        }
    }

    private fun db(x: Float) = 20f * kotlin.math.log10(abs(x) + 1e-9f)
}
