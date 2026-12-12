package com.example.secretgarden.scenes.reality

import android.content.Context
import android.util.Log
import com.example.secretgarden.platform.HandPermission
import com.example.secretgarden.scenes.subway.Geo
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.mesh.MeshAnchor
import com.pico.spatial.sense.mesh.MeshTrackingManager
import com.pico.spatial.sense.plane.PlaneAnchor
import com.pico.spatial.sense.plane.PlaneOrientation
import com.pico.spatial.sense.plane.PlaneTrackingManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 真实房间的表面，两个来源一起用：
 *  - 平面识别：地面、墙、桌面、柜子、屏幕…，边界整齐、带名称；
 *  - 空间网格：随着视线实时扫出来的三角网格，显示器、椅子、桌上较大的物体也有大致形状（杯子这类小东西扫不准，靠"轻轻放下"处理）。
 *没有授权或没识别到时，退回到 y = 0 的地面。
 */
internal class RealRoom(private val ctx: Context) {
    class Plane(val tri: List<Vector3>, val n: Vector3, val kind: PlaneOrientation, val label: String)
    class Hit(val p: Vector3, val n: Vector3, val label: String)
    @Volatile private var planes = emptyList<Plane>()
    /** 一块空间网格：三角形顶点（每 9 个数一个三角形）和包围盒 */
    private class Patch(val v: FloatArray, val lo: FloatArray, val hi: FloatArray, val label: String)
    private val mesh = java.util.concurrent.ConcurrentHashMap<java.util.UUID, Patch>()
    private var job: Job? = null; private var meshJob: Job? = null
    val patches get() = mesh.size
    val count get() = planes.size
    val floorY: Float get() = planes.filter { it.kind == PlaneOrientation.HORIZONTAL_UPWARD }.minOfOrNull { it.tri[0].y }?.takeIf { it < .4f } ?: 0f

    fun start(scope: CoroutineScope) {
        if (!HandPermission.spatial(ctx)) { Log.w(TAG, "no spatial data permission: floor only"); return }
        runCatching { PlaneTrackingManager.start() }.onFailure { Log.e(TAG, "plane tracking", it); return }
        job = scope.launch { while (true) {
            runCatching { PlaneTrackingManager.loadAllAnchors().mapNotNull { a -> runCatching { convert(a) }.getOrNull() } }.onSuccess { l ->
                if (l.size != planes.size) Log.i(TAG, "planes=${l.size} ${l.groupingBy { it.label }.eachCount()}"); planes = l }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Log.w(TAG, "load planes: $it") }
            delay(1500) } }
        runCatching { MeshTrackingManager.start() }.onFailure { Log.e(TAG, "mesh tracking", it); return }
        meshJob = scope.launch(Dispatchers.Default) {
            runCatching { for (a in MeshTrackingManager.loadAllAnchors()) patch(a)?.let { mesh[a.anchorUUID] = it } }.onFailure { Log.w(TAG, "load mesh: $it") }
            var n = 0
            MeshTrackingManager.anchorUpdates().collect { u -> runCatching { if (u.event == AnchorUpdate.Event.REMOVED) mesh.remove(u.anchor.anchorUUID) else patch(u.anchor)?.let { mesh[u.anchor.anchorUUID] = it } }
                if (n++ % 200 == 0) Log.i(TAG, "mesh patches=${mesh.size} triangles=${mesh.values.sumOf { it.v.size / 9 }} ${mesh.values.groupingBy { it.label }.eachCount()}") }
        }
    }
    private fun patch(a: MeshAnchor): Patch? {
        val t = a.transform; val q = t.rotation.toQuat(); val o = t.position; val v = a.vertices.map { Geo.add(o, rot(q, it)) }; val id = a.indices; val n = id.size / 3 * 3; if (n == 0) return null
        val out = FloatArray(n * 3); val lo = floatArrayOf(9e9f, 9e9f, 9e9f); val hi = floatArrayOf(-9e9f, -9e9f, -9e9f)
        for (i in 0 until n) { val p = v.getOrNull(id[i]) ?: return null; val c = floatArrayOf(p.x, p.y, p.z); for (k in 0..2) { out[i * 3 + k] = c[k]; if (c[k] < lo[k]) lo[k] = c[k]; if (c[k] > hi[k]) hi[k] = c[k] } }
        return Patch(out, lo, hi, a.semantics.map { it.name }.distinct().sorted().take(3).joinToString("+"))
    }
    /** 线段与空间网格的最近交点（Möller–Trumbore） */
    private fun meshHit(a: Vector3, d: Vector3, max: Float): Triple<Float, Vector3, String>? {
        var bt = max; var bn: Vector3? = null; var bl = ""; val s = floatArrayOf(a.x, a.y, a.z); val e = floatArrayOf(a.x + d.x, a.y + d.y, a.z + d.z)
        for (p in mesh.values) {
            if ((0..2).any { minOf(s[it], e[it]) > p.hi[it] || maxOf(s[it], e[it]) < p.lo[it] }) continue
            val v = p.v; var i = 0
            while (i < v.size) {
                val e1x = v[i + 3] - v[i]; val e1y = v[i + 4] - v[i + 1]; val e1z = v[i + 5] - v[i + 2]; val e2x = v[i + 6] - v[i]; val e2y = v[i + 7] - v[i + 1]; val e2z = v[i + 8] - v[i + 2]
                val px = d.y * e2z - d.z * e2y; val py = d.z * e2x - d.x * e2z; val pz = d.x * e2y - d.y * e2x; val det = e1x * px + e1y * py + e1z * pz
                if (abs(det) > 1e-12f) { val f = 1f / det; val tx = a.x - v[i]; val ty = a.y - v[i + 1]; val tz = a.z - v[i + 2]; val u = (tx * px + ty * py + tz * pz) * f
                    if (u >= 0f && u <= 1f) { val qx = ty * e1z - tz * e1y; val qy = tz * e1x - tx * e1z; val qz = tx * e1y - ty * e1x; val w = (d.x * qx + d.y * qy + d.z * qz) * f
                        if (w >= 0f && u + w <= 1f) { val t = (e2x * qx + e2y * qy + e2z * qz) * f; if (t >= 0f && t < bt) { bt = t; bl = p.label; bn = Vector3(e1y * e2z - e1z * e2y, e1z * e2x - e1x * e2z, e1x * e2y - e1y * e2x) } } } }
                i += 9
            }
        }
        val n = unit(bn ?: return null)
        return Triple(bt, if (n.y > .75f || n.y < -.75f) Vector3(0f, if (n.y > 0) 1f else -1f, 0f) else if (abs(n.y) < .35f) unit(Vector3(n.x, 0f, n.z)) else n, bl)          // 网格有起伏，接近水平 / 竖直的摆正
    }
    /** 表面上的点 [p] 附近真的有东西托着吗（花丛不会长到桌子外面的半空中） */
    fun supported(p: Vector3, n: Vector3): Boolean = (planes.isEmpty() && mesh.isEmpty()) || hit(Geo.add(p, Geo.mul(n, .05f)), Geo.add(p, Geo.mul(n, -.04f))) != null
    fun stop() { job?.cancel(); meshJob?.cancel(); job = null; if (HandPermission.spatial(ctx)) { runCatching { PlaneTrackingManager.stop() }; runCatching { MeshTrackingManager.stop() } } }

    private fun convert(a: PlaneAnchor): Plane? {
        val t = a.transform; val q = t.rotation.toQuat(); val o = t.position; val v = a.vertices.map { Geo.add(o, rot(q, it)) }
        if (v.size < 3) return null
        val tri = a.indices.filter { it in v.indices }.map { v[it] }.let { it.take(it.size / 3 * 3) }
        if (tri.size < 3) return null
        var n = unit(cross(Geo.sub(tri[1], tri[0]), Geo.sub(tri[2], tri[0])))
        if (a.planeOrientation == PlaneOrientation.HORIZONTAL_UPWARD && n.y < 0 || a.planeOrientation == PlaneOrientation.HORIZONTAL_DOWNWARD && n.y > 0) n = Geo.mul(n, -1f)
        return Plane(tri, n, a.planeOrientation, a.semantics.name)
    }
    private fun rot(q: Quat, v: Vector3): Vector3 { val u = Vector3(q.x, q.y, q.z); val c = cross(u, v); val d = cross(u, c); return Geo.add(v, Geo.mul(c, 2f * q.w), Geo.mul(d, 2f)) }

    private fun inTri(p: Vector3, a: Vector3, b: Vector3, c: Vector3, n: Vector3, e: Float): Boolean {
        val s = floatArrayOf(dot(cross(Geo.sub(b, a), Geo.sub(p, a)), n), dot(cross(Geo.sub(c, b), Geo.sub(p, b)), n), dot(cross(Geo.sub(a, c), Geo.sub(p, c)), n))
        return s.all { it >= -e } || s.all { it <= e } }
    fun contains(pl: Plane?, p: Vector3): Boolean = pl == null || (0 until pl.tri.size step 3).any { inTri(p, pl.tri[it], pl.tri[it + 1], pl.tri[it + 2], pl.n, .0005f) }

    /** 从 a 飞到 b 的这一小段有没有碰到真实表面；法线总是朝着飞来的一侧 */
    fun hit(a: Vector3, b: Vector3): Hit? {
        var best: Hit? = null; var bt = 2f; val d = Geo.sub(b, a)
        for (pl in planes) { val dn = dot(d, pl.n); if (abs(dn) < 1e-6f) continue
            val t = dot(Geo.sub(pl.tri[0], a), pl.n) / dn; if (t < 0f || t > 1f || t >= bt) continue
            val p = Geo.add(a, Geo.mul(d, t)); if (!contains(pl, p)) continue
            best = Hit(p, if (dn < 0f) pl.n else Geo.mul(pl.n, -1f), pl.label); bt = t }
        meshHit(a, d, 1f)?.let { (t, n, l) -> val len = Geo.len(d); if (best == null || (bt - t) * len > .06f) best = Hit(Geo.add(a, Geo.mul(d, t)), if (dot(d, n) < 0f) n else Geo.mul(n, -1f), "mesh:$l") }          // 两者几乎重合时用更平整的平面
        if (best == null && b.y < floorY) { val f = floorY; val t = if (abs(d.y) < 1e-6f) 1f else ((f - a.y) / d.y).coerceIn(0f, 1f); best = Hit(Vector3(a.x + d.x * t, f, a.z + d.z * t), Vector3(0f, 1f, 0f), "floor(default)") }
        return best
    }

    /** 漩涡藏身处：优先找两面墙的夹角，其次是背后的墙，都没有就在用户身后 1.9 m */
    fun corner(head: Vector3, yaw: Float): Vector3 {
        val y = floorY + .42f; val w = planes.filter { it.kind == PlaneOrientation.VERTICAL }; var best: Vector3? = null; var score = -9f
        fun inward(p: Plane): Vector3 { val n = unit(Vector3(p.n.x, 0f, p.n.z)); return if (dot(Geo.sub(head, p.tri[0]), n) > 0) n else Geo.mul(n, -1f) }
        fun near(p: Plane, x: Float, z: Float): Boolean { val u = Vector3(-p.n.z, 0f, p.n.x); val s = p.tri.map { it.x * u.x + it.z * u.z }; return x * u.x + z * u.z in s.min() - .35f..s.max() + .35f }
        for (i in w.indices) for (j in i + 1 until w.size) {
            val a = inward(w[i]); val b = inward(w[j]); val det = a.x * b.z - a.z * b.x; if (abs(det) < .5f) continue
            val da = dot(a, w[i].tri[0]) - a.y * w[i].tri[0].y; val db = dot(b, w[j].tri[0]) - b.y * w[j].tri[0].y
            val x = (da * b.z - db * a.z) / det; val z = (a.x * db - b.x * da) / det; if (!near(w[i], x, z) || !near(w[j], x, z)) continue
            val m = unit(Geo.add(a, b)); val p = Vector3(x + m.x * .36f, y, z + m.z * .36f); val dx = p.x - head.x; val dz = p.z - head.z; val l = kotlin.math.hypot(dx, dz)
            if (l < 1.1f || l > 5f) continue
            val s = -(dx * -sin(yaw) + dz * -cos(yaw)) / l - .12f * l          // 越靠背后、越近越好
            if (s > score) { score = s; best = p }
        }
        best?.let { Log.i(TAG, "vortex in wall corner $it"); return it }
        val back = yaw + 2.6f; val from = Vector3(head.x, y, head.z); val to = Vector3(head.x - sin(back) * 1.9f, y, head.z - cos(back) * 1.9f); val h = hit(from, to)
        return (if (h == null) to else Geo.add(h.p, Geo.mul(h.n, .25f))).also { Log.i(TAG, "vortex behind user $it (wall=${h != null})") }
    }
    private companion object { const val TAG = "RealRoom" }
}
