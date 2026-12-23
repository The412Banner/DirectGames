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

    var sync: String?
        get() = data.optString("sync").ifEmpty { null }
        set(v) = set("sync", v)

    /** FusionHUD's size, or "off". */
    var hud: String
        get() = data.optString("hud").ifEmpty { "pill" }
        set(v) = set("hud", v)

    var hudLocked: Boolean
        get() = data.optBoolean("hudLocked")
        set(v) = set("hudLocked", v)

    var hudPlace: Pair<Float, Float>?
        get() = if (data.has("hudX")) data.optDouble("hudX").toFloat() to data.optDouble("hudY").toFloat() else null
        set(v) { set("hudX", v?.first?.toDouble()); set("hudY", v?.second?.toDouble()) }

    var autoBackup: Boolean
        get() = data.optBoolean("autoBackup", true)
        set(v) = set("autoBackup", v)

    /** Game art behind the library: "3d", "flat" or "off". */
    var art: String
        get() = data.optString("art").ifEmpty { "3d" }
        set(v) = set("art", v)

    /** Trailers behind the chosen game. */
    var previews: Boolean
        get() = data.optBoolean("previews")
        set(v) = set("previews", v)

    var previewSound: Boolean
        get() = data.optBoolean("previewSound")
        set(v) = set("previewSound", v)

    var previewWifi: Boolean
        get() = data.optBoolean("previewWifi", true)
        set(v) = set("previewWifi", v)
}
