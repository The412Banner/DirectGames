package com.directgames.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.directgames.core.Logs
import com.directgames.play.GameActivity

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
                if (problem == null) LinearProgressIndicator(Modifier.width(220.dp)) else {
                    Text(problem, textAlign = TextAlign.Center, color = Color.White)
                    val first = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PillButton("Back", main = true, focus = first) { a.finish() }
                        a.log?.let { log -> PillButton("Share log") { Logs.share(a, log) } }
                    }
                }
            }
        }
        if (a.showFps && !a.loading && a.problem == null) Text(
            "%.0f FPS  %.0f ms".format(a.fps, a.slow),
            Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            color = Cyan, style = MaterialTheme.typography.labelLarge,
        )
        if (a.menu) {
            Box(Modifier.fillMaxSize().background(Color(0x88000000)))
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            Column(
                Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(12.dp).widthIn(max = 320.dp).background(Color(0xF2121828), RoundedCornerShape(24.dp)).glass(RoundedCornerShape(24.dp), 0.6f).padding(14.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(game?.name ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, modifier = Modifier.padding(6.dp))
                Line("Resume", focus = first) { a.menu = false }
                Line("Frame limit", if (a.limit == 0) "Off" else "${a.limit}") { val steps = listOf(0, 30, 40, 60, 90, 120); a.choose(steps[(steps.indexOf(a.limit) + 1) % steps.size]) }
                Line("Show FPS", if (a.showFps) "On" else "Off") { a.toggleFps() }
                Line("Quit game", warn = true) { a.quit() }
            }
        }
    }
}
