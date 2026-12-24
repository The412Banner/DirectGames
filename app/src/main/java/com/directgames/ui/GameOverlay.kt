package com.directgames.ui

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.core.GameEntry
import com.directgames.core.Logs
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Pace
import com.directgames.core.Settings
import com.directgames.play.GameActivity
import com.directgames.play.Hud

/** What lies over a running game: the start picture, the menu, the frame counter. */
@Composable
fun GameOverlay(a: GameActivity) = AppTheme {
    Box(Modifier.fillMaxSize()) {
        val game = a.game
        if (a.loading || a.problem != null) {
            Backdrop(game?.art?.takeIf { it.isFile } ?: game?.picture())
            Column(Modifier.align(Alignment.Center).padding(24.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(game?.name ?: "", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                val problem = a.problem
                if (problem == null) {
                    // While the game closes there is nothing to measure.
                    if (a.leaving) LinearProgressIndicator(Modifier.width(240.dp))
                    else {
                        val full by animateFloatAsState(a.progress, tween(200), label = "loading")
                        LinearProgressIndicator({ full }, Modifier.width(240.dp).height(6.dp), gapSize = 0.dp, drawStopIndicator = {})
                    }
                    if (a.step.isNotEmpty()) Text(a.step, color = Color.White)
                } else {
                    Text(problem, textAlign = TextAlign.Center, color = Color.White)
                    val first = remember { FocusRequester() }
                    FocusFirst(first, a.lost)
                    DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
                    Row(Modifier.onFocusChanged { a.selected = it.hasFocus }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PillButton("Back", main = true, focus = first) { a.finish() }
                        a.log?.let { log -> PillButton("Share log") { Logs.share(a, log) } }
                    }
                }
            }
        }
        if (a.menu) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)))
            var tab by rememberSaveable { mutableIntStateOf(0) }
            // Settings are no Compose state; reading this redraws the lines after a change. They stay the
            // same lines, so the controller keeps its place.
            var version by remember { mutableIntStateOf(0) }
            val list = remember { FocusRequester() }
            val names = listOf("Game", "Picture", "Effects", "HUD", "Controls")
            val look = game?.look ?: Look()
            var picking by remember { mutableStateOf(false) }
            if (picking) LosslessPicker({ picking = false }) { f -> picking = false; a.lossless(f) { it?.let { w -> Toast.makeText(a, w, Toast.LENGTH_LONG).show() } } }
            FocusFirst(list, tab to a.lost)
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            Column(
                Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(12.dp).widthIn(max = 420.dp).fillMaxWidth()
                    .onPreviewKeyEvent { e ->
                        val step = shoulder(e)
                        if (step != 0 && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) tab = (tab + step + names.size) % names.size
                        step != 0
                    }
                    .onFocusChanged { a.selected = it.hasFocus }
                    .background(Color(0xF2121828), RoundedCornerShape(24.dp)).glass(RoundedCornerShape(24.dp), 0.6f).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(game?.name ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 6.dp))
                    Box(Modifier.size(48.dp).choice(RoundedCornerShape(50)) { a.menu = false }, contentAlignment = Alignment.Center) { Text("✕", color = Color.White) }
                }
                TabRow(names, tab) { tab = it }
                key(tab) {
                    Column(Modifier.weight(1f, fill = false).focusRequester(list).focusRestorer().focusGroup().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        version.let {
                            when (tab) {
                                0 -> {
                                    Line("Resume") { a.menu = false }
                                    Line("Keyboard") { a.keyboard() }
                                    Line("Quit game", warn = true) { a.quit() }
                                }
                                1 -> {
                                    LimitLine(a.limit, look, game?.hz ?: 0, a.rates) { a.choose(it) }
                                    if (look.made != 0) Pace.suggest(a.reached, a.rates)?.let { s ->
                                        if (a.reached > 0f && s != Pace.step(a.limit, look.times, a.rates)) Line("Suggested", s.full) { a.take(s) }
                                    }
                                    RefreshLine(game?.hz ?: 0, a.rates) { a.hz(it) }
                                    Line("Vsync", GameEntry.VSYNC[game?.vsync ?: 0]) { a.vsync(((game?.vsync ?: 0) + 1) % 3) }
                                    Line("Shape", GameEntry.SHAPES[game?.shape ?: 0]) { a.shape(((game?.shape ?: 0) + 1) % 3) }
                                    FrameLines(look, { picking = true }) { l -> if (l.made == Look.LSFG && !Lossless.there) picking = true else a.look(l) }
                                    if (a.openGl) Line("OpenGL FPS graph", onOff(game?.graph == true)) { a.graph(game?.graph != true) }
                                }
                                2 -> EffectLines(look) { a.look(it) }
                                3 -> {
                                    Line("Style", Hud.name(a.hudSize)) { a.nextHud() }
                                    if (a.hudSize != Hud.OFF) {
                                        fun changed() { a.redrawHud(); version++ }
                                        Line("Size", "${Settings.hudScale} %") { Settings.hudScale = next(Settings.hudScale, 60, 80, 100, 120, 140); changed() }
                                        Line("Opacity", "${Settings.hudOpacity} %") { Settings.hudOpacity = next(Settings.hudOpacity, 20, 40, 60, 80, 100); changed() }
                                        Line("Locked in place", onOff(Settings.hudLocked)) { Settings.hudLocked = !Settings.hudLocked; changed() }
                                        for (item in Hud.items.keys) Line(item, onOff(item !in Settings.hudHidden)) { Settings.hudHidden = Settings.hudHidden.let { if (item in it) it - item else it + item }; changed() }
                                    }
                                }
                                else -> {
                                    Line("Vibration", if (Settings.vibration == 0) "Off" else "${Settings.vibration} %") { Settings.vibration = next(Settings.vibration, 0, 50, 75, 100); version++ }
                                    Line("Stick dead zone", if (Settings.deadZone == 0) "Off" else "${Settings.deadZone} %") { Settings.deadZone = next(Settings.deadZone, 0, 5, 10, 15, 20); version++ }
                                    Line("Swap A/B and X/Y", onOff(Settings.swapButtons)) { Settings.swapButtons = !Settings.swapButtons; version++ }
                                    Line("Touch", if (Settings.touchpad) "Touchpad" else "Direct") { Settings.touchpad = !Settings.touchpad; version++ }
                                    Line("Pointer speed", "${Settings.pointerSpeed} %") { Settings.pointerSpeed = next(Settings.pointerSpeed, 60, 90, 120, 160, 200); version++ }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
