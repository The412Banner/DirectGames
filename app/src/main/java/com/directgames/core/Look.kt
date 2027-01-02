package com.directgames.core

import org.json.JSONObject

/** What is done with a game's picture before it is shown. Nothing of it runs while all is off. */
data class Look(
    val scaling: Int = 0,
    val sharpness: Int = 50,
    val sharpen: Int = 0,
    val deband: Int = 0,
    val hdr: Boolean = false,
    val fxaa: Boolean = false,
    val toon: Boolean = false,
    val crt: Boolean = false,
    val ntsc: Boolean = false,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val gamma: Int = 100,
    val saturation: Int = 100,
    /** Pictures made in between: 0 = off, 1 = LSFG, 2 = WFG, 3 = Win-FG, 4 = ZeroFG. */
    val made: Int = 0,
    val times: Int = 2,
    /** How finely movement is looked at, in percent. */
    val detail: Int = 80,
    /** LSFG: 0 = automatic, 1 = 3.1, 2 = 4. */
    val model: Int = 0,
) {
    /** In the order native/dgscreen reads them. */
    fun values(made: Int = this.made) = floatArrayOf(
        scaling.toFloat(), sharpness.toFloat(), sharpen.toFloat(), deband.toFloat(), on(hdr), on(fxaa), on(toon), on(crt), on(ntsc),
        brightness.toFloat(), contrast.toFloat(), gamma / 100f, saturation.toFloat(), made.toFloat(), times.toFloat(), detail / 100f, model.toFloat(),
    )

    private fun on(b: Boolean) = if (b) 1f else 0f

    /** Only what differs from the start values, so the library stays small. */
    fun toJson() = JSONObject().apply {
        val d = Look()
        fun n(key: String, v: Int, usual: Int) { if (v != usual) put(key, v) }
        fun b(key: String, v: Boolean) { if (v) put(key, true) }
        n("scaling", scaling, d.scaling); n("sharpness", sharpness, d.sharpness); n("sharpen", sharpen, d.sharpen); n("deband", deband, d.deband)
        b("hdr", hdr); b("fxaa", fxaa); b("toon", toon); b("crt", crt); b("ntsc", ntsc)
        n("brightness", brightness, d.brightness); n("contrast", contrast, d.contrast); n("gamma", gamma, d.gamma); n("saturation", saturation, d.saturation)
        n("made", made, d.made); n("times", times, d.times); n("detail", detail, d.detail); n("model", model, d.model)
    }

    /** Pictures really are made: LSFG waits for the user's file. */
    val making get() = made != 0 && (made != LSFG || Lossless.there)

    /** There is nothing to do; what only counts together with something else does not matter. */
    val idle get() = !making && copy(made = 0, times = 2, detail = 80, model = 0, sharpness = 50) == Look()

    /** The screen effects that are on, by name. */
    val effects get() = EFFECTS.filterIndexed { i, _ -> listOf(fxaa, hdr, crt, ntsc, toon)[i] }.toSet()

    fun switch(effect: String) = when (EFFECTS.indexOf(effect)) {
        0 -> copy(fxaa = !fxaa)
        1 -> copy(hdr = !hdr)
        2 -> copy(crt = !crt)
        3 -> copy(ntsc = !ntsc)
        4 -> copy(toon = !toon)
        else -> this
    }

    companion object {
        const val LSFG = 1
        const val WFG = 2
        const val WINFG = 3
        const val ZEROFG = 4
        /** The upscalers by the numbers the native part knows them by. */
        val SCALING = linkedMapOf(0 to "Off", 3 to "SGSR", 8 to "SGSR HQ", 4 to "FSR", 7 to "NIS", 2 to "Sharp pixels")
        /** Those whose sharpness can be chosen. */
        val SHARPENING = setOf(3, 4, 7, 8)
        val EFFECTS = listOf("Smooth edges", "HDR look", "CRT screen", "Old TV", "Cartoon")
        val MADE = listOf("Off", "LSFG", "WFG", "Win-FG", "ZeroFG")
        val MODELS = listOf("Automatic", "LSFG 3.1", "LSFG 4")

        fun from(o: JSONObject?): Look {
            val d = Look()
            if (o == null) return d
            return Look(
                o.optInt("scaling").takeIf { it in SCALING } ?: 0, o.optInt("sharpness", d.sharpness), o.optInt("sharpen"), o.optInt("deband"),
                o.optBoolean("hdr"), o.optBoolean("fxaa"), o.optBoolean("toon"), o.optBoolean("crt"), o.optBoolean("ntsc"),
                o.optInt("brightness"), o.optInt("contrast"), o.optInt("gamma", d.gamma), o.optInt("saturation", d.saturation),
                o.optInt("made").coerceIn(0, ZEROFG), o.optInt("times", d.times).coerceIn(2, 4), o.optInt("detail", d.detail).coerceIn(25, 100), o.optInt("model").coerceIn(0, 2),
            )
        }
    }
}
