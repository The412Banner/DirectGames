package com.directgames.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.directgames.core.Paths
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.*
import com.directgames.core.GameEntry
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Pace
import com.directgames.core.Settings
import com.directgames.play.Hud
import kotlin.math.roundToInt

internal fun percents(vararg v: Int, off: Boolean = false) = v.map { Option(if (off && it == 0) "Off" else "$it %", it) }
private fun signed(vararg v: Int) = v.map { Option(if (it > 0) "+$it" else "$it", it) }
internal fun named(names: List<String>) = names.mapIndexed { i, n -> Option(n, i) }

/** Asks for the user's Lossless.dll. */
@Composable
fun LosslessPicker(onClose: () -> Unit, onPick: (java.io.File) -> Unit) {
    var choose by remember { mutableStateOf(StoreId.STEAM !in Shelf.accounts) }
    if (choose) { FilePicker("Choose a file", onClose, folder = false, accept = { it.extension.equals("dll", true) }, onPick = onPick); return }
    // Whoever owns Lossless Scaling at Steam need not look for the file.
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val to = java.io.File(Paths.run.apply { mkdirs() }, "Lossless.dll")
        val r = withContext(Dispatchers.IO) { runCatching { Shelf.store(StoreId.STEAM).ask("file", org.json.JSONObject().put("app", "993090").put("name", "Lossless.dll").put("to", to.path)); to } }
        r.onSuccess { onPick(it) }.onFailure { problem = it.message ?: "No connection" }
    }
    Sheet("Lossless.dll (Steam)", onClose, bottom = if (problem != null) ({ PillButton("Choose a file", main = true) { choose = true } }) else null) {
        val p = problem
        if (p != null) Text(p, Modifier.padding(12.dp), color = Color.White) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
    }
}

/** Frame generation. Only LSFG needs the user's file; [lossless] asks for it, [adding] = it is being taken in. */
@Composable
fun MadeLines(look: Look, adding: Boolean, lossless: () -> Unit, multipliers: List<Int> = listOf(2, 3, 4), set: (Look) -> Unit) {
    Pick("Frame generation", named(Look.MADE), look.made) { v ->
        set(look.copy(made = v))
        if (v == Look.LSFG && !Lossless.there && !adding) lossless()
    }
    if (look.made == Look.LSFG) Line("Lossless.dll", if (adding) "Adding…" else if (Lossless.there) "Added" else "Choose") { if (!adding) lossless() }
    if (look.made != 0) Pick("Multiplier", (multipliers + look.times).distinct().sorted().map { Option("×$it", it) }, look.times) { set(look.copy(times = it)) }
    if (look.made == Look.LSFG) Pick("LSFG version", named(Look.MODELS), look.model) { set(look.copy(model = it)) }
    if (look.made != 0 && look.made != Look.ZEROFG) Pick("Motion detail", percents(25, 50, 80, 100), look.detail) { set(look.copy(detail = it)) }
}

/** One of the user's own, the usual limits up to the display's rate; with frame generation only those it shows evenly. [general]: null offers no "Recommended". */
@Composable
fun LimitPick(limit: Int?, general: Int?, look: Look, hz: Int, rates: List<Float>, set: (Int?) -> Unit) {
    val usable = rates.filter { it.roundToInt() == hz }.ifEmpty { rates }
    val steps = if (look.making) Pace.steps(look.times, usable) else emptyList()
    val first = if (general != null) listOf(Option<Int?>("Recommended", null)) else emptyList()
    if (steps.isEmpty()) {
        val usual = Pace.limits(usable)
        // While it is being changed it stays the custom one, even when it passes a usual one.
        var changing by remember { mutableStateOf(false) }
        val own = limit != null && limit != 0 && (changing || limit !in usual)
        val now = if (limit == null || limit == 0) 60.coerceAtMost(usual.last()) else limit
        val custom = Option<Int?>("Custom", if (own) limit else -1, "$now FPS") { by -> changing = true; set((now + by).coerceIn(Pace.LOWEST, usual.last())) }
        Pick("Frame limit", listOf(custom) + first + Option<Int?>("Off", 0) + usual.map { Option<Int?>("$it FPS", it) }, limit, if (own) "$limit FPS" else null) { changing = false; set(if (it == -1) now else it) }
    }
    else Pick("Frame limit", first + steps.map { Option<Int?>(it.name, it.fps) }, limit?.let { Pace.step(it, look.times, usable)?.fps }) { set(it) }
}

@Composable
fun RefreshPick(hz: Int, rates: List<Float>, set: (Int) -> Unit) {
    val all = rates.map { it.roundToInt() }.distinct().sortedDescending()
    if (all.size > 1) Pick("Refresh rate", listOf(Option("Matches the game", 0)) + all.map { Option("$it Hz", it) }, hz) { set(it) }
}

/** The HUD, the same one over games and streams. */
@Composable
fun HudLines(size: String, choose: (String) -> Unit, changed: () -> Unit) {
    Pick("Style", Hud.sizes.map { Option(Hud.name(it), it) }, size) { choose(it) }
    if (size == Hud.OFF) return
    PickSome("Shows", Hud.items.keys.map { Option(it, it) }, Hud.items.keys - Settings.hudHidden) { item -> Settings.hudHidden = Settings.hudHidden.let { if (item in it) it - item else it + item }; changed() }
    Pick("Size", percents(60, 80, 100, 120, 140), Settings.hudScale) { Settings.hudScale = it; changed() }
    Pick("Opacity", percents(20, 40, 60, 80, 100), Settings.hudOpacity) { Settings.hudOpacity = it; changed() }
    Line("Locked in place", onOff(Settings.hudLocked)) { Settings.hudLocked = !Settings.hudLocked; changed() }
}

@Composable
fun VsyncPick(v: Int, set: (Int) -> Unit) = Pick("Vsync", named(GameEntry.VSYNC), v) { set(it) }

/** Shape (null: it cannot be chosen), enlargement, screen effects and colours. */
@Composable
fun PictureLines(shape: Int?, look: Look, setShape: (Int) -> Unit, set: (Look) -> Unit) {
    if (shape != null) Pick("Shape", named(GameEntry.SHAPES), shape) { setShape(it) }
    Pick("Upscaling", Look.SCALING.map { (id, name) -> Option(name, id) }, look.scaling) { set(look.copy(scaling = it)) }
    if (look.scaling in Look.SHARPENING) Pick("Sharpness", percents(0, 25, 50, 75, 100), look.sharpness) { set(look.copy(sharpness = it)) }
    PickSome("Screen effects", Look.EFFECTS.map { Option(it, it) }, look.effects) { set(look.switch(it)) }
    Pick("Sharpen", percents(0, 25, 50, 75, 100, off = true), look.sharpen) { set(look.copy(sharpen = it)) }
    Pick("Smooth colours", percents(0, 50, 100, 150, 200, off = true), look.deband) { set(look.copy(deband = it)) }
    Fold("Colours", if (look.brightness == 0 && look.contrast == 0 && look.gamma == 100 && look.saturation == 100) "Normal" else "Changed") {
        Pick("Brightness", signed(-20, -10, -5, 0, 5, 10, 20, 30), look.brightness) { set(look.copy(brightness = it)) }
        Pick("Contrast", signed(0, 5, 10, 15, 20, 30), look.contrast) { set(look.copy(contrast = it)) }
        Pick("Gamma", listOf(70, 80, 90, 100, 110, 120, 140, 160).map { Option("%.1f".format(it / 100f), it) }, look.gamma) { set(look.copy(gamma = it)) }
        Pick("Saturation", percents(0, 60, 80, 100, 110, 120, 140, 160), look.saturation) { set(look.copy(saturation = it)) }
    }
}
