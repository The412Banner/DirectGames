package com.directgames.core

import java.io.File
import java.util.Locale
import kotlin.math.ln

/** What DXVK can be told, as in Bannerlator: for all games, and for one. [usual] is ours. */
enum class DirectX(val title: String, val usual: String, vararg val choices: Pair<String, String>) {
    ASYNC("Async shaders", "on"),
    CACHE("Async shader cache", "on"),
    CAP("DXVK frame rate cap", "0", "0" to "Off", "30" to "30", "40" to "40", "45" to "45", "60" to "60", "90" to "90", "120" to "120"),
    FILTER("Anisotropic filtering", "0", "0" to "Game default", "2" to "2x", "4" to "4x", "8" to "8x", "16" to "16x"),
    SHARP("Texture sharpness", "0", "0" to "Game default", "auto" to "Auto", "-0.25" to "Sharper (-0.25)", "-0.5" to "Sharper (-0.5)", "-0.75" to "Sharper (-0.75)", "-1.0" to "Sharpest (-1.0)"),
    DDRAW("DirectDraw wrapper", "none", "none" to "None", "d7vk" to "D7VK", "cnc-ddraw" to "cnc-ddraw", "dd7to9" to "DirectX 7 to 9");

    val isSwitch get() = choices.isEmpty()
    fun name(v: String) = choices.firstOrNull { it.first == v }?.second ?: v
    /** What counts for [game]; without one, the general choice. */
    fun of(game: GameEntry?) = game?.directX?.get(this) ?: Settings.directX(this) ?: usual

    companion object {
        /** The folder of the chosen DirectDraw wrapper, null = Wine's own DirectDraw. */
        fun wrapper(game: GameEntry): File? = DDRAW.of(game).takeIf { it != "none" }?.let { File(Paths.files, "extras/ddraw/$it") }?.takeIf { File(it, "ddraw.dll").isFile }

        /** [picture] is what the game draws, [screen] what it is shown on. */
        fun environment(game: GameEntry, picture: Pair<Int, Int>, screen: Pair<Int, Int>): Map<String, String> = environment({ it.of(game) }, picture, screen)

        internal fun environment(of: (DirectX) -> String, picture: Pair<Int, Int>, screen: Pair<Int, Int>) = buildMap {
            // Finish drawing while new shaders are still being built, instead of stopping for each.
            if (of(ASYNC) == "on") put("DXVK_ASYNC", "1")
            if (of(CACHE) == "on") put("DXVK_GPLASYNCCACHE", "1")
            val config = ArrayList<String>()
            fun both(key: String, value: String) { config += "d3d9.$key = $value"; config += "d3d11.$key = $value" }
            of(CAP).takeIf { it != "0" }?.let { put("DXVK_FRAME_RATE", it); config += "dxgi.maxFrameRate = $it"; config += "d3d9.maxFrameRate = $it" }
            of(FILTER).takeIf { it != "0" }?.let { both("samplerAnisotropy", it) }
            val bias = of(SHARP).let { if (it == "auto") bias(picture, screen) else it.toFloatOrNull() ?: 0f }
            if (bias < 0) both("samplerLodBias", String.format(Locale.US, "%.2f", bias))
            if (config.isNotEmpty()) put("DXVK_CONFIG", config.joinToString("; "))
        }

        /** Textures as sharp as the picture will be once it is enlarged: AMD's advice for FSR 1. */
        fun bias(picture: Pair<Int, Int>, screen: Pair<Int, Int>): Float {
            fun Pair<Int, Int>.long() = maxOf(first, second).toFloat()
            fun Pair<Int, Int>.short() = minOf(first, second).toFloat()
            if (picture.short() <= 0) return 0f
            val scale = minOf(screen.long() / picture.long(), screen.short() / picture.short())
            return if (scale <= 1f) 0f else maxOf(-ln(scale) / ln(2f), -2f)
        }
    }
}
