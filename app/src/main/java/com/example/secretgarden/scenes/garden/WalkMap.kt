package com.example.secretgarden.scenes.garden

import android.content.Context
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 12-10 collision for free walking: assets/walkmap.bin, a 0.1 m grid over the garden (Blender x,y) with the ground
 * height and flags (1 walkable, 2 water, 4 steep, 8 obstacle).
 * 12-11 (work/interact/export_walkmap_1211.py + walkmap_post_1211.py): height = the VISIBLE splat ground (the collision
 * mesh was up to 0.5 m off), plants / rocks / big leaves block, no walking into empty space.
 * The walk route corridor is always walkable. Water is blocked (cross it by leaf boat, see Boat.kt).
 */
object WalkMap {
    private var nx = 0; private var ny = 0; private var x0 = 0f; private var y0 = 0f; private var cell = 0.1f
    private var z = FloatArray(0); private var f = ByteArray(0)
    val loaded get() = nx > 0

    fun load(ctx: Context) {
        runCatching {
            val b = ByteBuffer.wrap(ctx.assets.open("garden/walkmap.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val m = ByteArray(4); b.get(m); require(String(m) == "WMAP")
            nx = b.int; ny = b.int; x0 = b.float; y0 = b.float; cell = b.float
            z = FloatArray(nx * ny) { b.float }; f = ByteArray(nx * ny).also { b.get(it) }
            Log.i("GardenWalk", "walkmap $nx x $ny cell=$cell walkable=${f.count { it.toInt() and 1 != 0 }}")
        }.onFailure { Log.e("GardenWalk", "walkmap failed", it) }
    }

    private fun idx(x: Float, y: Float): Int? {
        val i = Math.round((x - x0) / cell); val j = Math.round((y - y0) / cell)
        return if (i in 0 until nx && j in 0 until ny) j * nx + i else null
    }
    fun walkable(x: Float, y: Float): Boolean = idx(x, y)?.let { f[it].toInt() and 1 != 0 } ?: false
    fun water(x: Float, y: Float): Boolean = idx(x, y)?.let { f[it].toInt() and 2 != 0 } ?: false
    /** ground height: average of the walkable cells around (smooth steps) */
    fun height(x: Float, y: Float): Float? {
        var s = 0f; var n = 0
        for (dj in -1..1) for (di in -1..1) idx(x + di * cell, y + dj * cell)?.let { k -> if (f[k].toInt() and 1 != 0 && !z[k].isNaN()) { s += z[k]; n++ } }
        return if (n > 0) s / n else null
    }
    /** nearest walkable cell centre within r metres: (x, y, z) or null */
    fun nearestWalkable(x: Float, y: Float, r: Float): FloatArray? {
        var best: FloatArray? = null; var bd = r
        val n = Math.ceil((r / cell).toDouble()).toInt()
        for (dj in -n..n) for (di in -n..n) {
            val px = x + di * cell; val py = y + dj * cell; val d = Math.hypot((di * cell).toDouble(), (dj * cell).toDouble()).toFloat()
            if (d < bd && walkable(px, py)) { val h = height(px, py) ?: continue; bd = d; best = floatArrayOf(px, py, h) }
        }
        return best
    }
    /** move from (x,y) by (dx,dy); blocked steps slide along x or y; height step limit 0.3 m. Returns new x,y,z or null */
    fun step(x: Float, y: Float, zNow: Float, dx: Float, dy: Float): FloatArray? {
        for ((ax, ay) in listOf(dx to dy, dx to 0f, 0f to dy)) {
            if (ax == 0f && ay == 0f) continue
            val nxp = x + ax; val nyp = y + ay
            // look a little ahead so the eye stays ~0.15 m off obstacles / water edges
            val l = Math.hypot(ax.toDouble(), ay.toDouble()).toFloat().coerceAtLeast(1e-4f)
            if (!walkable(nxp, nyp) || !walkable(nxp + ax / l * 0.15f, nyp + ay / l * 0.15f)) continue
            val h = height(nxp, nyp) ?: continue
            if (Math.abs(h - zNow) > 0.3f) continue
            return floatArrayOf(nxp, nyp, h)
        }
        return null
    }
}
