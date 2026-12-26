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

    /** Environment variables for every game; a game's own come after them. */
    var variables: String
        get() = data.optString("variables")
        set(v) = set("variables", v)

    /** Which cores games use (core/Cores.kt), null = left to the app; and whether Windows sees no others. */
    var cores: String?
        get() = data.optString("cores").ifEmpty { null }
        set(v) = set("cores", v)
    var coresSeen: Boolean
        get() = data.optBoolean("coresSeen", true)
        set(v) = set("coresSeen", v)

    var sync: String?
        get() = data.optString("sync").ifEmpty { null }
        set(v) = set("sync", v)

    /** General choices of presets (core/Presets.kt), and whether Box64 runs 32-bit programs. */
    fun preset(e: Engine): String? = data.optString("preset_${e.name}").ifEmpty { null }
    fun setPreset(e: Engine, id: String?) = set("preset_${e.name}", id)
    fun directX(d: DirectX): String? = data.optString("dx_${d.name}").ifEmpty { null }
    fun setDirectX(d: DirectX, v: String?) = set("dx_${d.name}", v)
    fun mali(m: Mali): String? = data.optString("mali_${m.name}").ifEmpty { null }
    fun setMali(m: Mali, v: String?) = set("mali_${m.name}", v)
    var boxed: Boolean
        get() = data.optBoolean("boxed")
        set(v) = set("boxed", v)

    /** FusionHUD's size, or "off". */
    var hud: String
        get() = data.optString("hud").ifEmpty { "pill" }
        set(v) = set("hud", v)

    var hudLocked: Boolean
        get() = data.optBoolean("hudLocked")
        set(v) = set("hudLocked", v)

    var hudScale: Int
        get() = data.optInt("hudScale", 80)
        set(v) = set("hudScale", v)

    var hudOpacity: Int
        get() = data.optInt("hudOpacity", 80)
        set(v) = set("hudOpacity", v)

    /** The parts of the HUD the user took away. */
    var hudHidden: Set<String>
        get() = data.optString("hudHidden").split(' ').filter { it.isNotEmpty() }.toSet()
        set(v) = set("hudHidden", v.joinToString(" ").ifEmpty { null })

    /** Strength of vibration in percent. */
    var vibration: Int
        get() = data.optInt("vibration", 100)
        set(v) = set("vibration", v)

    /** How far a stick must move before it counts, in percent. */
    var deadZone: Int
        get() = data.optInt("deadZone")
        set(v) = set("deadZone", v)

    /** How the app's pages stand: "auto", "landscape" or "portrait". Games are always sideways. */
    var orientation: String
        get() = data.optString("orientation").ifEmpty { "auto" }
        set(v) = set("orientation", v)

    /** Games may show HDR. */
    var hdr: Boolean
        get() = data.optBoolean("hdr")
        set(v) = set("hdr", v)

    /** The phone's keyboard comes up when a text box in Windows is touched. */
    var autoKeyboard: Boolean
        get() = data.optBoolean("autoKeyboard", true)
        set(v) = set("autoKeyboard", v)

    /** What the library shows: "All", "Installed", a store or "Android". */
    var filter: String
        get() = data.optString("filter").ifEmpty { "All" }
        set(v) = set("filter", v)

    /** Which of the Xbox games the library shows. */
    var xbox: String
        get() = data.optString("xbox").ifEmpty { "All" }
        set(v) = set("xbox", v)

    /** The version of the app the user does not want to be told of. */
    var ignored: String
        get() = data.optString("ignored")
        set(v) = set("ignored", v)
    /** Where new versions are looked for; only a test changes it, in the file. */
    val updates: String get() = data.optString("updates").ifEmpty { "The412Banner/DirectGames" }

    /** Friends at this store see the user; at Steam chat works only then. */
    fun online(s: com.directgames.stores.StoreId) = data.optBoolean(s.name.lowercase() + "Online")
    fun online(s: com.directgames.stores.StoreId, on: Boolean) = set(s.name.lowercase() + "Online", on)

    /** One of [Words.languages]; empty: the phone's. */
    var language: String
        get() = data.optString("language")
        set(v) = set("language", v)

    /** Achievements and messages come in as cards over the game. */
    var popups: Boolean
        get() = data.optBoolean("popups", true)
        set(v) = set("popups", v)

    /** A and B, X and Y change places. */
    var swapButtons: Boolean
        get() = data.optBoolean("swapButtons")
        set(v) = set("swapButtons", v)

    /** Buttons on the screen: "auto" = while no controller is connected, "on" or "off". */
    var touchButtons: String
        get() = data.optString("touchButtons").ifEmpty { "auto" }
        set(v) = set("touchButtons", v)

    /** The on-screen buttons of games without a choice of their own (play/Layout.kt); null = a controller's. */
    var layout: String?
        get() = data.optString("layout").ifEmpty { null }
        set(v) = set("layout", v)

    var touchSize: Int
        get() = data.optInt("touchSize", 100)
        set(v) = set("touchSize", v)

    var touchOpacity: Int
        get() = data.optInt("touchOpacity", 60)
        set(v) = set("touchOpacity", v)

    /** The screen moves the pointer like a laptop's touchpad. */
    var touchpad: Boolean
        get() = data.optBoolean("touchpad")
        set(v) = set("touchpad", v)

    /** Pointer speed in percent, wherever movement counts and not position. */
    var pointerSpeed: Int
        get() = data.optInt("pointerSpeed", 120)
        set(v) = set("pointerSpeed", v)

    var hudPlace: Pair<Float, Float>?
        get() = if (data.has("hudX")) data.optDouble("hudX").toFloat() to data.optDouble("hudY").toFloat() else null
        set(v) { set("hudX", v?.first?.toDouble()); set("hudY", v?.second?.toDouble()) }

    /** What is done with the picture of streams, and the streamed games kept with the installed ones: when each was played or added. */
    var streamLook: Look
        get() = Look.from(data.optJSONObject("streamLook"))
        set(v) = set("streamLook", v.takeIf { it != Look() }?.toJson())
    var streams: Map<String, Long>
        get() = data.optJSONObject("streams")?.let { o -> o.keys().asSequence().associateWith { o.optLong(it) } } ?: emptyMap()
        set(v) = set("streams", v.takeIf { it.isNotEmpty() }?.let { JSONObject(it) })

    /** Where the in-game menu was left: its tab, and the line used last in each tab. */
    var menuTab: Int
        get() = data.optInt("menuTab")
        set(v) = set("menuTab", v)

    fun menuLine(tab: Int): String? = data.optString("menuLine$tab").ifEmpty { null }
    fun setMenuLine(tab: Int, line: String) = set("menuLine$tab", line)

    /** Logs of every start, and where they go: Logs.DOCUMENTS, Logs.DOWNLOADS or a folder. */
    var logs: Boolean
        get() = data.optBoolean("logs", true)
        set(v) = set("logs", v)

    var logPlace: String
        get() = data.optString("logPlace").ifEmpty { Logs.DOCUMENTS }
        set(v) = set("logPlace", v)

    var autoBackup: Boolean
        get() = data.optBoolean("autoBackup", true)
        set(v) = set("autoBackup", v)

    /** Game art behind the library: "3d", "flat" or "off". */
    var art: String
        get() = data.optString("art").ifEmpty { "3d" }
        set(v) = set("art", v)

    /** How the library looks, sideways ([wide]) and upright. */
    fun gameLayout(wide: Boolean) = GameLayout.of(data.optString(if (wide) "gamesWide" else "gamesTall"))
    fun setGameLayout(wide: Boolean, v: GameLayout) = set(if (wide) "gamesWide" else "gamesTall", v.name.takeIf { v != GameLayout.SHELF })

    /** Whether a layout shows its bar of letters. */
    fun letters(l: GameLayout) = l.letters && data.optBoolean("letters${l.name}", true)
    fun setLetters(l: GameLayout, v: Boolean) = set("letters${l.name}", if (v) null else false)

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
