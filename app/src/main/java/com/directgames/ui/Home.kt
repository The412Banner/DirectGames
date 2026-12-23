package com.directgames.ui

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.core.*
import com.directgames.play.GameActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val pages = listOf("Games", "Saves", "Components", "Settings")

@Composable
fun Home(activity: MainActivity) {
    var ready by remember { mutableStateOf(Components.ready(activity)) }
    if (!ready) { Setup(activity) { ready = true }; return }

    var page by activity.page
    val visits by activity.visits
    var games by remember { mutableStateOf(Library.load()) }
    LaunchedEffect(visits) { games = withContext(Dispatchers.IO) { Library.load() } }
    fun reload() { games = Library.load() }
    var shown by remember { mutableStateOf<String?>(null) }
    val front = games.firstOrNull { it.id == shown } ?: games.firstOrNull()
    var adding by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<GameEntry?>(null) }
    BackHandler(page != 0) { page = 0 }

    fun files(then: () -> Unit) {
        if (Environment.isExternalStorageManager()) then()
        else activity.startActivity(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${activity.packageName}")))
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(front?.let { g -> g.art.takeIf { it.isFile } ?: g.picture() }.takeIf { page == 0 })
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > maxHeight
            Column(Modifier.fillMaxSize()) {
                if (wide) Tabs(page, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), bottom = false) { page = it }
                else Text("DirectGames", Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        0 -> if (wide) Shelf(games, front, { shown = it.id }, { files { adding = true } }, { GameActivity.open(activity, it) }, { options = it })
                        else Grid(games, { files { adding = true } }, { GameActivity.open(activity, it) }, { options = it }) { shown = it.id }
                        1 -> SavesPage(activity, games, { files(it) }) { reload() }
                        2 -> ComponentsPage(activity) { files(it) }
                        3 -> SettingsPage(activity)
                    }
                }
                if (!wide) Tabs(page, Modifier.padding(12.dp), bottom = true) { page = it }
            }
        }
    }
    if (adding) AddGame({ adding = false }) { reload() }
    options?.let { g -> GameOptions(activity, g, { options = null; reload() }) }
}

@Composable
private fun Tabs(page: Int, modifier: Modifier, bottom: Boolean, onPage: (Int) -> Unit) {
    Row(modifier.then(if (bottom) Modifier.fillMaxWidth() else Modifier).glass(RoundedCornerShape(28.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        pages.forEachIndexed { i, name ->
            Box(
                (if (bottom) Modifier.weight(1f) else Modifier).choice(RoundedCornerShape(24.dp)) { onPage(i) }
                    .then(if (i == page) Modifier.background(Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.35f), Indigo.copy(alpha = 0.35f)))) else Modifier)
                    .heightIn(min = 48.dp).padding(horizontal = if (bottom) 2.dp else 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text(name, color = Color.White.copy(alpha = if (i == page) 1f else 0.7f), fontWeight = if (i == page) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (bottom) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun Cover(game: GameEntry, modifier: Modifier, focus: FocusRequester? = null, onFocus: () -> Unit, onLong: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val picture = rememberPicture(game.picture(), 300)
    Box(
        modifier.onPreviewKeyEvent { e -> if (e.key == Key.ButtonX && e.type == KeyEventType.KeyUp) { onLong(); true } else false }
            .choice(shape, 1.07f, focus, onFocus, onLong, onClick = onClick).glass(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (picture != null && game.cover.isFile) Image(picture, game.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            if (picture != null) Image(picture, null, Modifier.fillMaxWidth(0.55f).aspectRatio(1f))
            Text(game.name, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AddCard(modifier: Modifier, focus: FocusRequester? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.choice(shape, 1.07f, focus, onClick = onClick).glass(shape).padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("+", style = MaterialTheme.typography.displaySmall, color = Cyan)
        Text("Add game", color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Portrait: covers in columns. */
@Composable
private fun Grid(games: List<GameEntry>, onAdd: () -> Unit, onPlay: (GameEntry) -> Unit, onOptions: (GameEntry) -> Unit, onFocus: (GameEntry) -> Unit) {
    LazyVerticalGrid(GridCells.Adaptive(130.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(games, key = { it.id }) { g -> Cover(g, Modifier.aspectRatio(2f / 3f), onFocus = { onFocus(g) }, onLong = { onOptions(g) }) { onPlay(g) } }
        item("add") { AddCard(Modifier.aspectRatio(2f / 3f), onClick = onAdd) }
    }
}

/** Landscape: the chosen game large, all covers on a shelf below. */
@Composable
private fun Shelf(games: List<GameEntry>, front: GameEntry?, onFocus: (GameEntry) -> Unit, onAdd: () -> Unit, onPlay: (GameEntry) -> Unit, onOptions: (GameEntry) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(games.isEmpty()) { runCatching { first.requestFocus() } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The title needs about 110 dp; on very low screens the shelf has the page to itself.
        val title = maxHeight > 230.dp
        val height: Dp = (maxHeight - (if (title) 128.dp else 0.dp) - 40.dp).coerceIn(90.dp, 330.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            if (title) Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp).verticalScroll(rememberScrollState()).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(front?.name ?: "Add your first game", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (front != null) { PillButton("Play", main = true) { onPlay(front) }; PillButton("Options") { onOptions(front) } }
                    else PillButton("Add game", main = true, onClick = onAdd)
                }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(games, key = { it.id }) { g -> Cover(g, Modifier.height(height).aspectRatio(2f / 3f), if (g.id == games.first().id) first else null, { onFocus(g) }, { onOptions(g) }) { onPlay(g) } }
                item("add") { AddCard(Modifier.height(height).aspectRatio(2f / 3f), if (games.isEmpty()) first else null, onAdd) }
            }
        }
    }
}

/** The first start: one button. */
@Composable
private fun Setup(activity: MainActivity, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var step by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    fun begin() {
        problem = null; progress = 0f; step = "Unpacking"
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Components.installBase(activity) { progress = it }
                    withContext(Dispatchers.Main) { progress = -1f; step = "Preparing Windows" }
                    val wine = Components.recommended(PartType.WINE) ?: error("Wine is missing")
                    val fex = Components.recommended(PartType.FEX) ?: error("The translator is missing")
                    WindowsFolder.makeTemplate(wine, fex)
                }
                onDone()
            } catch (e: Exception) {
                android.util.Log.e("DirectGames", "setup", e)
                problem = e.message ?: "Setup failed"; progress = null
            }
        }
    }
    // The first start waits for the button; after an update there is nothing to decide.
    LaunchedEffect(Unit) { if (Components.isUpdate()) begin() else runCatching { first.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        Backdrop(null)
        Column(Modifier.align(Alignment.Center).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("DirectGames", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = Color.White, textAlign = TextAlign.Center)
            Text(Phone.current.shortName, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            val p = progress
            if (p == null) PillButton("Set up for this phone", main = true, focus = first) { begin() }
            else {
                if (p >= 0) LinearProgressIndicator({ p }, Modifier.width(240.dp)) else LinearProgressIndicator(Modifier.width(240.dp))
                Text(step, color = Color.White)
            }
        }
    }
}
