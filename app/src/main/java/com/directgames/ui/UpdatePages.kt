package com.directgames.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.Updates
import com.directgames.core.Updates.State
import com.directgames.core.Words
import kotlinx.coroutines.delay

/** The app's own sign. */
@Composable
internal fun OwnSign(size: Int) = Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.24f).dp))) {
    // Android shows the middle two thirds of these pictures.
    Image(painterResource(R.drawable.icon_back), null, Modifier.fillMaxSize().scale(1.5f))
    Image(painterResource(R.drawable.icon_front), null, Modifier.fillMaxSize().scale(1.5f))
}

/** Where games that are loading are shown: a new version of the app. [small]: beside another one there is only room for the sign. */
@Composable
fun UpdatePill(small: Boolean, onOpen: () -> Unit, onList: () -> Unit) {
    if (!Updates.shown) return
    val s = Updates.state
    val calls = s == State.FOUND || s == State.READY
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.choice(shape, onClick = if (s == State.LOADING || s == State.PAUSED) onList else onOpen)
            .then(if (calls) Modifier.background(Cyan.copy(alpha = 0.22f)).border(1.dp, Cyan.copy(alpha = 0.9f), shape) else Modifier.glass(shape)).padding(horizontal = if (small) 9.dp else 12.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        OwnSign(22)
        if (small) return@Row
        Text(when (s) { State.FOUND -> "Update"; State.READY -> "Install"; State.FAILED -> "Download stopped"; State.PAUSED -> "Paused"; State.LOADING -> "${(Updates.part * 100).toInt()} %" }, color = Color.White, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        if (s == State.LOADING || s == State.PAUSED) LinearProgressIndicator({ Updates.part }, Modifier.width(56.dp).height(5.dp), gapSize = 0.dp, drawStopIndicator = {})
    }
}

/** The new version among what is loading. */
@Composable
internal fun UpdateRow(onOpen: () -> Unit) {
    val n = Updates.found?.takeIf { Updates.shown } ?: return
    val s = Updates.state
    LoadRow({ OwnSign(18) }, "DirectGames ${n.version}", if (s == State.FOUND || s == State.READY) null else Updates.part, when (s) {
        State.FOUND -> size(n.size)
        State.READY -> "Ready to install"
        State.FAILED -> Updates.says ?: "Download stopped"
        State.PAUSED -> Words.of("Paused") + " · " + of(n)
        State.LOADING -> (if (Updates.speed > 0) "${"%.1f".format(Updates.speed / 1e6)} MB/s · " else "") + of(n)
    }, s == State.FAILED, onOpen)
}

private fun of(n: Updates.New) = Words.of("{} of {}", Words.of(size(Updates.done)), Words.of(size(n.size)))

/** What is new in it, and the way to get it. [onList]: it is loading now. */
@Composable
fun UpdateSheet(activity: MainActivity, onClose: () -> Unit, onList: () -> Unit) {
    val n = Updates.found ?: return
    val s = Updates.state
    val main = remember { FocusRequester() }
    Sheet("DirectGames ${n.version}", onClose, bottom = {
        Text(if (s == State.READY) "Ready to install" else size(n.size), Modifier.weight(1f).padding(start = 8.dp).align(Alignment.CenterVertically), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        when (s) {
            State.FOUND -> { PillButton("Ignore") { Updates.ignore(); onClose() }; PillButton("Update", main = true, focus = main) { Updates.load(activity); onList() } }
            State.READY -> PillButton("Install", main = true, focus = main) { Updates.install(activity) }
            State.LOADING -> { PillButton("Stop and delete") { Updates.remove(); onClose() }; PillButton("Pause", main = true, focus = main) { Updates.pause(); onClose() } }
            State.PAUSED, State.FAILED -> { PillButton("Stop and delete") { Updates.remove(); onClose() }; PillButton("Go on", main = true, focus = main) { Updates.load(activity); onList() } }
        }
    }) {
        // There is nothing to choose above the buttons.
        LaunchedEffect(s) { repeat(10) { delay(60); if (runCatching { main.requestFocus() }.getOrDefault(false)) return@LaunchedEffect } }
        for ((version, lines) in n.news) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (n.news.size == 1) "What is new" else version, color = Cyan, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
            for (l in lines) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Name("•", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyMedium); Name(l, color = Color.White, style = MaterialTheme.typography.bodyMedium) }
        }
        Updates.says?.let { Text(it, Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}
