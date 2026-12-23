package com.directgames.core

import org.json.JSONObject

/** The user's general choices. Anything not set follows our suggestion. */
object Settings {
    private val data: JSONObject by lazy { runCatching { JSONObject(Paths.settings.readText()) }.getOrDefault(JSONObject()) }

    private fun set(key: String, value: Any?) {
        if (value == null) data.remove(key) else data.put(key, value)
        Paths.settings.writeText(data.toString())
    }

    fun part(type: PartType): String? = data.optString("part_${type.name}").ifEmpty { null }
    fun setPart(type: PartType, name: String?) = set("part_${type.name}", name)

    var size: String?
        get() = data.optString("size").ifEmpty { null }
        set(v) = set("size", v)

    var limit: Int
        get() = data.optInt("limit")
        set(v) = set("limit", v)

    var showFps: Boolean
        get() = data.optBoolean("fps", false)
        set(v) = set("fps", v)
}
