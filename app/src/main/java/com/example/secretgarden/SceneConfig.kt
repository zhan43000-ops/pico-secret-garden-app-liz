package com.example.secretgarden

import android.content.Context
import org.json.JSONObject

/** assets/scenes.json：场景顺序与各段时长（秒）。改节奏只改 json，不动代码。 */
class SceneConfig(private val js: JSONObject) {
    val order: List<String> = js.optJSONArray("order")?.let { a -> (0 until a.length()).map { a.getString(it) } }
        ?: listOf("subway", "intro", "garden")

    fun f(scene: String, key: String, def: Float): Float =
        js.optJSONObject(scene)?.optDouble(key, def.toDouble())?.toFloat() ?: def

    companion object {
        fun load(ctx: Context): SceneConfig = runCatching {
            SceneConfig(JSONObject(ctx.assets.open("scenes.json").bufferedReader().readText()))
        }.getOrElse { SceneConfig(JSONObject()) }
    }
}
