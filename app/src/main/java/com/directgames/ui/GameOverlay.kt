package com.directgames.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.core.GameEntry
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Pace
import com.directgames.core.Settings
import com.directgames.play.GameActivity
import com.directgames.play.Hud
import com.directgames.stores.CloudSaves
import com.directgames.stores.StoreId

/** What lies over a running game: the start picture, the menu, the frame counter. */
@Composable
fun GameOverlay(a: GameActivity) = AppTheme {
    Box(Modifier.fillMaxSize()) {
        val game = a.game
        if (a.loading || a.problem != null) {
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            Backdrop(game?.art?.takeIf { it.isFile } ?: game?.picture())
            Column(Modifier.align(Alignment.Center).padding(24.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(game?.name ?: "", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                val problem = a.problem
                val question = a.question
                if (question != null) {
                    Text("Which saves?", color = Color.White)
                    val first = remember { FocusRequester() }
                    FocusFirst(first, a.lost)
                    Column(Modifier.widthIn(max = 420.dp).onFocusChanged { a.selected = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val newer = question.here > question.there
                        Line("This device", day(question.here), chosen = newer, focus = if (newer) first else null) { a.answer(CloudSaves.Side.HERE) }
                        Line("Cloud", day(question.there), chosen = !newer, focus = if (newer) null else first) { a.answer(CloudSaves.Side.CLOUD) }
                        Line("Decide later") { a.answer(CloudSaves.Side.NEITHER) }
                    }
                } else if (problem == null) {
                    // While the game closes there is nothing to measure.
                    if (a.leaving) LinearProgressIndicator(Modifier.width(240.dp))
                    else {
                        val full by animateFloatAsState(a.progress, tween(200), label = "loading")
                        LinearProgressIndicator({ full }, Modifier.width(240.dp).height(6.dp), gapSize = 0.dp, drawStopIndicator = {})
                    }
                    if (a.step.isNotEmpty()) Text(a.step, color = Color.White)
                    if (!a.leaving) {
                        val first = remember { FocusRequester() }
                        FocusFirst(first, a.lost)
                        PillButton("Cancel", Modifier.onFocusChanged { a.selected = it.hasFocus }, focus = first) { a.quit() }
                    }
                } else {
                    Text(problem, textAlign = TextAlign.Center, color = Color.White)
                    val first = remember { FocusRequester() }
                    FocusFirst(first, a.lost)
                    Row(Modifier.onFocusChanged { a.selected = it.hasFocus }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Read, and then out of the way by itself.
                        var left by remember(problem) { mutableIntStateOf(6) }
                        LaunchedEffect(problem) { while (left > 0) { kotlinx.coroutines.delay(1000); left-- }; a.finish() }
                        PillButton("Back ($left)", main = true, focus = first) { a.finish() }
                        if (a.logged) PillButton("Share log") { left = 60; a.shareLogs() }
                    }
                }
            }
        }
        a.editor?.let { e -> DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }; EditorPanel(e) }
        if (a.paused) {
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            if (a.covered) Backdrop(game?.art?.takeIf { it.isFile } ?: game?.picture()) else Box(Modifier.fillMaxSize().background(Color(0xAA000000)))
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(game?.name ?: "", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                Text("Paused", color = Color.White)
                val first = remember { FocusRequester() }
                FocusFirst(first, a.lost)
                Row(Modifier.onFocusChanged { a.selected = it.hasFocus }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton("Resume", main = true, focus = first) { a.resume() }
                    PillButton("Quit game") { a.quit() }
                }
            }
        }
        Notes(a.notes)
        if (a.menu) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)))
            val names = listOf("Game", "Frames", "Picture", "HUD", "Controls", "Tasks") + (game?.origin?.store?.takeIf { (it == StoreId.STEAM || it == StoreId.GOG) && !a.desktop }?.let { listOf(it.short) } ?: emptyList())
            var tab by remember { mutableIntStateOf(Settings.menuTab.coerceIn(names.indices)) }
            fun go(to: Int) { tab = to; Settings.menuTab = to; a.picks.open = null }
            // Settings are no Compose state; reading this redraws the lines after a change. They stay the
            // same lines, so the controller keeps its place.
            var version by remember { mutableIntStateOf(0) }
            val list = remember { FocusRequester() }
            val look = game?.look ?: Look()
            var picking by remember { mutableStateOf(false) }
            if (picking) LosslessPicker({ picking = false }) { f -> picking = false; a.lossless(f) { it?.let { w -> Toast.makeText(a, w, Toast.LENGTH_LONG).show() } } }
            FocusFirst(list, tab to a.lost, a.lines[tab].focus)
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            Column(
                // Hangs from the top, so that title and tabs stay put while the lines below come and go.
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp).widthIn(max = 470.dp).fillMaxWidth()
                    .onPreviewKeyEvent { e ->
                        val step = shoulder(e)
                        if (step != 0 && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) go((tab + step + names.size) % names.size)
                        step != 0
                    }
                    .onFocusChanged { a.selected = it.hasFocus }
                    .background(Color(0xF2121828), RoundedCornerShape(24.dp)).glass(RoundedCornerShape(24.dp), 0.6f).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The keyboard leaves little room; what one types into and what comes back need it.
                val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                if (!typing) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(game?.name ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 6.dp))
                    Box(Modifier.size(48.dp).choice(RoundedCornerShape(50)) { a.menu = false }, contentAlignment = Alignment.Center) { Text("✕", color = Color.White) }
                }
                if (!typing) TabRow(names, tab, keys = 1) { go(it) }
                key(tab) {
                    CompositionLocalProvider(LocalPicks provides a.picks, LocalLines provides a.lines[tab]) {
                        Lines(a.places[tab], Modifier.weight(1f, fill = false).focusRequester(list).focusRestorer().focusGroup()) {
                            version.let {
                                when (tab) {
                                    0 -> {
                                        Line("Resume") { a.menu = false }
                                        Line("Pause") { a.pause() }
                                        Line("Keyboard") { a.keyboard() }
                                        Line(if (a.desktop) "Close desktop" else "Quit game", warn = true) { a.quit() }
                                    }
                                    1 -> {
                                        LimitPick(a.limit, null, look, game?.hz ?: 0, a.rates) { a.choose(it ?: 0) }
                                        // Found when something changes, so that no line comes and goes by itself.
                                        val best = remember(look, a.limit, game?.hz) { if (look.making) Pace.suggest(a.reach.best, a.rates) else null }
                                        best?.let { s ->
                                            if (s != Pace.step(a.limit, look.times, a.rates)) Line("Suggested", s.full) { a.take(s) }
                                        }
                                        MadeLines(look, a.adding, { picking = true }) { a.look(it) }
                                        RefreshPick(game?.hz ?: 0, a.rates) { a.hz(it) }
                                        VsyncPick(game?.vsync ?: 0) { a.vsync(it) }
                                    }
                                    2 -> PictureLines(game?.shape ?: 0, look, { a.shape(it) }) { a.look(it) }
                                    3 -> {
                                        fun changed() { a.redrawHud(); version++ }
                                        Pick("Style", Hud.sizes.map { Option(Hud.name(it), it) }, a.hudSize) { a.chooseHud(it) }
                                        if (a.hudSize != Hud.OFF) {
                                            PickSome("Shows", Hud.items.keys.map { Option(it, it) }, Hud.items.keys - Settings.hudHidden) { item -> Settings.hudHidden = Settings.hudHidden.let { if (item in it) it - item else it + item }; changed() }
                                            Pick("Size", percents(60, 80, 100, 120, 140), Settings.hudScale) { Settings.hudScale = it; changed() }
                                            Pick("Opacity", percents(20, 40, 60, 80, 100), Settings.hudOpacity) { Settings.hudOpacity = it; changed() }
                                            Line("Locked in place", onOff(Settings.hudLocked)) { Settings.hudLocked = !Settings.hudLocked; changed() }
                                        }
                                        if (a.openGl) Line("OpenGL FPS graph", onOff(game?.graph == true)) { a.graph(game?.graph != true) }
                                    }
                                    4 -> {
                                        ControlLines(com.directgames.core.Handling.now, a.layout, true, version, { version++ }, { a.redrawButtons() }, { a.editLayout() }) { a.layout(it) }
                                    }
                                    5 -> {
                                        TaskTabs(listOf("Programs", "Performance", "Details"), a.taskPage) { a.taskPage = it; a.picks.open = null }
                                        when (a.taskPage) {
                                            0 -> TaskLines(game?.exe?.let { java.io.File(it).parentFile }, { a.tasks() }, { a.end(it) }) { a.start(it) }
                                            1 -> {
                                                var choosing by remember { mutableStateOf(false) }
                                                if (choosing) CoresSheet(a.game?.cores, a.game?.coresSeen ?: Settings.coresSeen, remember { a.automaticCores() }, { choosing = false }, { a.cores(it) }) { a.cores(it) }
                                                LoadPage(coresSay(a.game?.cores), a.coresUsed, { choosing = true }) { a.load() }
                                            }
                                            else -> FactLines(remember { a.facts() })
                                        }
                                    }
                                    else -> SteamLines(game?.origin?.app, a.steam)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
