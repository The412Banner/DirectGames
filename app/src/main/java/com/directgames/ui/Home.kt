package com.directgames.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import android.os.Environment
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlinx.coroutines.CancellationException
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
    // Finds the art of games that have none yet, one game after the other.
    LaunchedEffect(games.map { it.id }.toSet(), visits) {
        for (g in games.filter { Artwork.due(it) }) {
            if (runCatching { Artwork.find(g) }.onFailure { if (it is CancellationException) throw it; android.util.Log.w("DirectGames", "art for ${g.name}", it) }.isFailure) break
            reload()
        }
    }
    BackHandler(page != 0) { page = 0 }

    fun files(then: () -> Unit) {
        if (Environment.isExternalStorageManager()) then()
        else activity.startActivity(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${activity.packageName}")))
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            if (page == 0) Scene(front, wide, play = !adding && options == null) else Backdrop(null)
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                if (wide) TabRow(pages, page, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), fill = false) { page = it }
                else Text("DirectGames", Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        0 -> Shelf(games, front, wide, { shown = it.id }, { files { adding = true } }, { g ->
                            if (g.app == null) GameActivity.open(activity, g)
                            else if (!AndroidGames.open(activity, g)) Toast.makeText(activity, "${g.name} is no longer installed", Toast.LENGTH_LONG).show()
                        }, { options = it })
                        1 -> SavesPage(activity, games.filter { it.app == null }, { files(it) }) { reload() }
                        2 -> ComponentsPage(activity) { files(it) }
                        3 -> SettingsPage(activity)
                    }
                }
                if (!wide) TabRow(pages, page, Modifier.padding(12.dp)) { page = it }
            }
        }
    }
    if (adding) AddGame({ adding = false }) { reload() }
    options?.let { g -> GameOptions(activity, g, { options = null; reload() }) }
}

/** One cover. The chosen one stands forward and turns with the sway, its neighbours lean away from it. */
@Composable
private fun Cover(game: GameEntry, side: Int, modifier: Modifier, focus: FocusRequester? = null, onFocus: () -> Unit, onLong: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val picture = rememberPicture(game.picture(), 420, game.artDate)
    val deep = Settings.art == "3d" && moving()
    val lean by animateFloatAsState(if (!deep) 0f else side * -16f, tween(260), label = "lean")
    val near by animateFloatAsState(if (side == 0) 1f else 0.9f, if (moving()) tween(260) else snap(), label = "near")
    Box(
        modifier.graphicsLayer { cameraDistance = 9f * density; rotationY = lean + if (deep && side == 0) Sway.x * 7f else 0f; rotationX = if (deep && side == 0) Sway.y * -4f else 0f; scaleX = near; scaleY = near }
            .onPreviewKeyEvent { e -> if (e.key == Key.ButtonX && e.type == KeyEventType.KeyUp) { onLong(); true } else false }
            .choice(shape, 1.05f, focus, onFocus, onLong, onClick = onClick).glass(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (picture != null && game.cover.isFile) Image(picture, game.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            if (picture != null) Image(picture, null, Modifier.fillMaxWidth(0.55f).aspectRatio(1f))
            Text(game.name, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
        // A light that wanders over the front cover.
        if (deep && side == 0) Box(Modifier.fillMaxSize().drawBehind {
            val at = size.width * (0.5f + Sway.x * 0.6f)
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent), Offset(at - size.width * 0.5f, 0f), Offset(at + size.width * 0.5f, size.height)))
        })
    }
}

@Composable
private fun AddCard(modifier: Modifier, focus: FocusRequester? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.scale(0.9f).choice(shape, 1.05f, focus, onClick = onClick).glass(shape).padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("+", style = MaterialTheme.typography.displaySmall, color = Cyan)
        Text("Add game", color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The game's own logo, or its name in letters. */
@Composable
private fun Title(game: GameEntry?, wide: Boolean, height: Dp) {
    val logo = rememberPicture(game?.logo?.takeIf { it.isFile && Settings.art != "off" }, 640, game?.artDate)
    val side = if (wide) Alignment.CenterStart else Alignment.Center
    Box(Modifier.fillMaxWidth().height(height).floating(Settings.art == "3d" && moving(), 7f, 5f), contentAlignment = side) {
        if (logo != null) Image(logo, game?.name, Modifier.fillMaxHeight().widthIn(max = 340.dp), alignment = side, contentScale = ContentScale.Fit)
        else Text(game?.name ?: "Add your first game", style = if (height > 60.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = Color.White, textAlign = if (wide) TextAlign.Start else TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The chosen game large, all covers on a shelf below: the same page upright and sideways. */
@Composable
private fun Shelf(games: List<GameEntry>, front: GameEntry?, wide: Boolean, onFront: (GameEntry) -> Unit, onAdd: () -> Unit, onPlay: (GameEntry) -> Unit, onOptions: (GameEntry) -> Unit) {
    val first = remember { FocusRequester() }
    FocusFirst(first, games.isEmpty())
    val list = rememberLazyListState()
    val at = games.indexOfFirst { it.id == front?.id }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // On very low screens the shelf has the page to itself; the rest grows with the room there is.
        val title = maxHeight > 230.dp
        val logo: Dp = (maxHeight * 0.2f).coerceIn(44.dp, 110.dp)
        val cover: Dp = (if (wide) maxHeight - (if (title) logo + 76.dp else 0.dp) - 32.dp else maxHeight * 0.4f).coerceIn(90.dp, 320.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            if (title) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Title(front, wide, logo)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (front != null) { PillButton("Play", main = true) { onPlay(front) }; PillButton("Options") { onOptions(front) } }
                    else PillButton("Add game", main = true, onClick = onAdd)
                }
            }
            LazyRow(state = list, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(games, key = { _, g -> g.id }) { i, g ->
                    // A touch brings a game to the front, the next one starts it; the controller's focus has already done the first.
                    Cover(g, (i - at).coerceIn(-1, 1), Modifier.height(cover).aspectRatio(2f / 3f), if (i == 0) first else null, { onFront(g) }, { onFront(g); onOptions(g) }) { if (g.id == front?.id) onPlay(g) else onFront(g) }
                }
                item("add") { AddCard(Modifier.height(cover).aspectRatio(2f / 3f), if (games.isEmpty()) first else null, onAdd) }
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
