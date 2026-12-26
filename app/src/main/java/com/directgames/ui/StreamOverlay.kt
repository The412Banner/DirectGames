package com.directgames.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import com.directgames.core.Handling
import com.directgames.core.Settings
import com.directgames.play.StreamActivity

/** What lies over a streamed game: the way to it, and its menu. */
@Composable
fun StreamOverlay(a: StreamActivity) = AppTheme {
    Box(Modifier.fillMaxSize()) {
        val game = a.game
        val problem = a.problem
        if (!a.playing || problem != null) {
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            Backdrop(game.art.takeIf { it.isFile } ?: game.picture())
            Column(Modifier.align(Alignment.Center).padding(24.dp).onFocusChanged { a.selected = it.hasFocus }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(game.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                val first = remember { FocusRequester() }
                FocusFirst(first, a.lost to problem)
                if (problem == null) {
                    if (a.progress > 0) LinearProgressIndicator({ a.progress }, Modifier.width(240.dp)) else LinearProgressIndicator(Modifier.width(240.dp))
                    Text(a.step, color = Color.White, textAlign = TextAlign.Center)
                    PillButton("Cancel", focus = first) { a.quit() }
                } else {
                    Text(problem, color = Color.White, textAlign = TextAlign.Center)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { PillButton("Try again", main = true, focus = first) { a.begin() }; PillButton("Back") { a.quit() } }
                }
            }
        } else a.falters?.let { Text(it, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp).background(Color(0xF2121828), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 8.dp), color = Color.White) }
        if (a.menu) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)))
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            val names = listOf("Game", "Frames", "Picture", "HUD", "Controls")
            var tab by remember { mutableIntStateOf(Settings.menuTab.coerceIn(names.indices)) }
            fun go(to: Int) { tab = to; Settings.menuTab = to; a.picks.open = null }
            // As in GameOverlay.
            var version by remember { mutableIntStateOf(0) }
            val list = remember { FocusRequester() }
            var picking by remember { mutableStateOf(false) }
            if (picking) LosslessPicker({ picking = false }) { f -> picking = false; a.lossless(f) { it?.let { w -> Toast.makeText(a, w, Toast.LENGTH_LONG).show() } } }
            FocusFirst(list, tab to a.lost, a.lines[tab].focus)
            Column(
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp).widthIn(max = 470.dp).fillMaxWidth()
                    .onPreviewKeyEvent { e -> val step = shoulder(e); if (step != 0 && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) go((tab + step + names.size) % names.size); step != 0 }
                    .onFocusChanged { a.selected = it.hasFocus }
                    .background(Color(0xF2121828), RoundedCornerShape(24.dp)).glass(RoundedCornerShape(24.dp), 0.6f).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(game.name, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.size(48.dp).choice(RoundedCornerShape(50)) { a.close() }, contentAlignment = Alignment.Center) { Text("✕", color = Color.White) }
                }
                TabRow(names, tab, keys = 1) { go(it) }
                key(tab) {
                    CompositionLocalProvider(LocalPicks provides a.picks, LocalLines provides a.lines[tab]) {
                        Lines(a.places[tab], Modifier.weight(1f, fill = false).focusRequester(list).focusRestorer().focusGroup()) {
                            version.let {
                                when (tab) {
                                    0 -> {
                                        Line("Resume") { a.close() }
                                        Line("Xbox button") { a.guide() }
                                        Line("Connection", a.facts.ifEmpty { "…" }) {}
                                        Line("Quit game", warn = true) { a.quit() }
                                    }
                                    1 -> MadeLines(a.look, a.adding, { picking = true }, a.multipliers) { a.look(it) }
                                    2 -> PictureLines(null, a.look, {}) { a.look(it) }
                                    3 -> HudLines(a.hudSize, { a.chooseHud(it) }) { a.redrawHud(); version++ }
                                    else -> PadLines(Handling.now, { version++ }) { a.redrawButtons() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
