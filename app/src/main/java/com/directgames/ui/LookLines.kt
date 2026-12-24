package com.directgames.ui

import androidx.compose.runtime.Composable
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Pace
import kotlin.math.roundToInt

/** The value after [now], starting over after the last. */
internal fun next(now: Int, vararg steps: Int) = steps[(steps.indexOf(now) + 1) % steps.size]

private fun percent(v: Int) = if (v == 0) "Off" else "$v %"
private fun signed(v: Int) = if (v > 0) "+$v" else "$v"

/** Asks for the user's Lossless.dll. */
@Composable
fun LosslessPicker(onClose: () -> Unit, onPick: (java.io.File) -> Unit) = FilePicker("Choose Lossless.dll", onClose, folder = false, accept = { it.extension.equals("dll", true) }, onPick = onPick)

/** Enlargement and frame generation; [lossless] is asked for when LSFG has no file yet. */
@Composable
fun FrameLines(look: Look, lossless: () -> Unit, set: (Look) -> Unit) {
    Line("Upscaling", Look.SCALING[look.scaling]) { set(look.copy(scaling = next(look.scaling, *Look.SCALING.keys.toIntArray()))) }
    if (look.scaling == 4 || look.scaling == 7 || look.scaling == 3 || look.scaling == 8) Line("Sharpness", "${look.sharpness} %") { set(look.copy(sharpness = next(look.sharpness, 0, 25, 50, 75, 100))) }
    Line("Frame generation", Look.MADE[look.made]) { set(look.copy(made = (look.made + 1) % Look.MADE.size)) }
    if (look.made != 0) {
        Line("Multiplier", "×${look.times}") { set(look.copy(times = next(look.times, 2, 3, 4))) }
        Line("Motion detail", "${look.detail} %") { set(look.copy(detail = next(look.detail, 25, 50, 80, 100))) }
    }
    if (look.made == Look.LSFG) {
        Line("LSFG version", Look.MODELS[look.model]) { set(look.copy(model = (look.model + 1) % Look.MODELS.size)) }
        Line("Lossless.dll", if (Lossless.there) "Added" else "Choose") { lossless() }
    }
}

/** With frame generation only the limits that fit the display evenly are offered. */
@Composable
fun LimitLine(limit: Int, look: Look, hz: Int, rates: List<Float>, set: (Int) -> Unit) {
    val usable = rates.filter { it.roundToInt() == hz }.ifEmpty { rates }
    val steps = if (look.made == 0) emptyList() else Pace.steps(look.times, usable)
    if (steps.isEmpty()) {
        Line("Frame limit", if (limit == 0) "Off" else "$limit") { set(next(limit, 0, 30, 40, 60, 90, 120)) }
    } else {
        val now = Pace.step(limit, look.times, usable)
        Line("Frame limit", (now ?: steps[0]).name) { set(steps[(steps.indexOf(now) + 1) % steps.size].fps) }
    }
}

@Composable
fun RefreshLine(hz: Int, rates: List<Float>, set: (Int) -> Unit) {
    val all = listOf(0) + rates.map { it.roundToInt() }.distinct().sortedDescending()
    if (all.size > 2) Line("Refresh rate", if (hz == 0) "Matches the game" else "$hz Hz") { set(all[(all.indexOf(hz) + 1) % all.size]) }
}

@Composable
fun EffectLines(look: Look, set: (Look) -> Unit) {
    Line("Sharpen", percent(look.sharpen)) { set(look.copy(sharpen = next(look.sharpen, 0, 25, 50, 75, 100))) }
    Line("Smooth edges", onOff(look.fxaa)) { set(look.copy(fxaa = !look.fxaa)) }
    Line("Smooth colours", percent(look.deband)) { set(look.copy(deband = next(look.deband, 0, 50, 100, 150, 200))) }
    Line("HDR look", onOff(look.hdr)) { set(look.copy(hdr = !look.hdr)) }
    Line("Brightness", signed(look.brightness)) { set(look.copy(brightness = next(look.brightness, 0, 5, 10, 15, 20, 30, -20, -15, -10, -5))) }
    Line("Contrast", signed(look.contrast)) { set(look.copy(contrast = next(look.contrast, 0, 5, 10, 15, 20, 30))) }
    Line("Gamma", "%.1f".format(look.gamma / 100f)) { set(look.copy(gamma = next(look.gamma, 100, 110, 120, 140, 160, 70, 80, 90))) }
    Line("Colour", "${look.saturation} %") { set(look.copy(saturation = next(look.saturation, 100, 110, 120, 140, 160, 0, 60, 80))) }
    Line("CRT screen", onOff(look.crt)) { set(look.copy(crt = !look.crt)) }
    Line("Old TV", onOff(look.ntsc)) { set(look.copy(ntsc = !look.ntsc)) }
    Line("Cartoon", onOff(look.toon)) { set(look.copy(toon = !look.toon)) }
    if (look.copy(scaling = 0, sharpness = 50, made = 0, times = 2, detail = 80, model = 0) != Look()) Line("All off") {
        set(Look(scaling = look.scaling, sharpness = look.sharpness, made = look.made, times = look.times, detail = look.detail, model = look.model))
    }
}
