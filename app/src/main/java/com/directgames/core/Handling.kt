package com.directgames.core

/**
 * How a game is played: buttons on the screen, touch, controller. A game follows the app in all it
 * has no choice of its own for ([own]; null = these are the app's).
 */
class Handling private constructor(own: Map<String, Any>?, private val keep: (Map<String, Any>) -> Unit) {
    private val own = own?.toMutableMap()

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> get(key: String, app: T): T = own?.get(key)?.takeIf { it::class == app::class } as T? ?: app
    /** What is the same as in the app is not kept, so that it follows. */
    private fun <T : Any> set(key: String, v: T, app: T, general: () -> Unit) {
        val own = own ?: return general()
        if (v == app) own -= key else own[key] = v
        keep(own.toMap())
    }

    var touchButtons: String
        get() = get("touchButtons", Settings.touchButtons)
        set(v) = set("touchButtons", v, Settings.touchButtons) { Settings.touchButtons = v }
    var touchSize: Int
        get() = get("touchSize", Settings.touchSize)
        set(v) = set("touchSize", v, Settings.touchSize) { Settings.touchSize = v }
    var touchOpacity: Int
        get() = get("touchOpacity", Settings.touchOpacity)
        set(v) = set("touchOpacity", v, Settings.touchOpacity) { Settings.touchOpacity = v }
    var touchpad: Boolean
        get() = get("touchpad", Settings.touchpad)
        set(v) = set("touchpad", v, Settings.touchpad) { Settings.touchpad = v }
    var autoKeyboard: Boolean
        get() = get("autoKeyboard", Settings.autoKeyboard)
        set(v) = set("autoKeyboard", v, Settings.autoKeyboard) { Settings.autoKeyboard = v }
    var pointerSpeed: Int
        get() = get("pointerSpeed", Settings.pointerSpeed)
        set(v) = set("pointerSpeed", v, Settings.pointerSpeed) { Settings.pointerSpeed = v }
    var vibration: Int
        get() = get("vibration", Settings.vibration)
        set(v) = set("vibration", v, Settings.vibration) { Settings.vibration = v }
    var deadZone: Int
        get() = get("deadZone", Settings.deadZone)
        set(v) = set("deadZone", v, Settings.deadZone) { Settings.deadZone = v }
    var swapButtons: Boolean
        get() = get("swapButtons", Settings.swapButtons)
        set(v) = set("swapButtons", v, Settings.swapButtons) { Settings.swapButtons = v }

    companion object {
        val app = Handling(null) {}
        /** What counts in the game that runs, or whose buttons are being arranged. */
        @Volatile var now = app

        fun of(game: GameEntry?): Handling = if (game == null) app else Handling(game.controls) { m -> Library.change(game.id) { it.copy(controls = m) } }
    }
}
