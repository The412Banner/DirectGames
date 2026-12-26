package com.directgames.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.directgames.MainActivity
import com.directgames.core.*
import com.directgames.play.GameActivity
import com.directgames.stores.Downloads
import com.directgames.stores.Ea
import com.directgames.stores.Owned
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import com.directgames.stores.Ubisoft
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val pages = listOf("Games", "Stores", "Saves", "Settings")

/** What the shelf shows. */
private const val ALL = "All"
private const val INSTALLED = "Installed"
private const val ANDROID = "Android"

/** The Xbox games, by how one has them. */
internal val XBOX: Map<String, (GameEntry, Owned?) -> Boolean> = linkedMapOf(
    ALL to { _, _ -> true }, "Owned" to { _, o -> o?.access == "owned" }, "Game Pass" to { _, o -> o?.access == "gamepass" }, INSTALLED to { g, _ -> g.exe.isNotEmpty() || g.streamed }, "Cloud" to { _, o -> o?.cloud != null },
)

@Composable
fun Home(activity: MainActivity) {
    var ready by remember { mutableStateOf(Components.ready(activity)) }
    if (!ready) { Setup(activity) { ready = true }; return }

    var page by activity.page
    val visits by activity.visits
    var games by remember { mutableStateOf(Library.load()) }
    LaunchedEffect(visits) { games = withContext(Dispatchers.IO) { Library.load() } }
    fun reload() { games = Library.load() }
    val signer = rememberCoroutineScope()
    var shown by remember { mutableStateOf<String?>(null) }
    // What the accounts own and what is installed make one library.
    LaunchedEffect(Unit) {
        Downloads.open(activity)
        Downloads.finished = { activity.runOnUiThread { reload() } }
        withContext(Dispatchers.IO) { Shelf.open(); if (Shelf.old) Shelf.refresh() }
    }
    var filter by remember { mutableStateOf(Settings.filter) }
    var search by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val owned = StoreId.entries.map { Shelf.owned[it] }
    // Streamed games stand with the installed ones, so that nobody has to look for them again.
    var pins by remember { mutableIntStateOf(0) }
    val mine = remember(games, owned, visits, pins) {
        val (kept, here) = Settings.streams to games.map { it.id }.toSet()
        (games + owned[StoreId.XBOX.ordinal].orEmpty().filter { it.cloud != null && Shelf.id(it) in kept && Shelf.id(it) !in here }.distinctBy(Shelf::id).map { o -> Shelf.entry(o).let { it.copy(lastPlayed = kept.getValue(it.id)) } })
            .sortedWith(compareByDescending<GameEntry> { it.lastPlayed }.thenBy { it.name.lowercase() })
    }
    val filters = remember(games, owned) {
        listOf(ALL) + (if (owned.any { !it.isNullOrEmpty() }) listOf(INSTALLED) else emptyList()) +
            StoreId.entries.filter { s -> !owned[s.ordinal].isNullOrEmpty() || games.any { it.origin?.store == s } }.map { it.name } + if (games.any { it.app != null } && games.any { it.app == null }) listOf(ANDROID) else emptyList()
    }
    if (filter !in filters) filter = ALL
    fun filter(to: String) { filter = to; Settings.filter = to; shown = null }
    var kind by remember { mutableStateOf(Settings.xbox) }
    val xbox = remember(mine, owned) {
        val all = owned[StoreId.XBOX.ordinal].orEmpty()
        val by = all.associateBy { it.app }
        val here = mine.filter { it.origin?.store == StoreId.XBOX }
        val ids = here.map { it.id }.toSet()
        (here + all.map(Shelf::entry).filter { it.id !in ids }).map { it to by[it.origin!!.app] }
    }
    val kinds = remember(xbox) { XBOX.map { (name, has) -> name to xbox.filter { (g, o) -> has(g, o) }.map { it.first.id }.toSet() }.toMap() }
    val list = remember(mine, owned, filter, search, if (filter == StoreId.XBOX.name) kind else "") {
        val here = mine.map { it.id }.toSet()
        val all = mine + if (filter == INSTALLED || filter == ANDROID) emptyList() else owned.filterNotNull().flatten().map(Shelf::entry).filter { it.id !in here }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
        all.filter { g -> (when (filter) { ALL, INSTALLED -> true; ANDROID -> g.app != null; else -> g.origin?.store?.name == filter && (filter != StoreId.XBOX.name || g.id in kinds[kind].orEmpty()) }) && (search.isBlank() || g.name.contains(search.trim(), true)) }
    }
    val cycle by activity.cycle
    var cycled by remember { mutableIntStateOf(cycle) }
    LaunchedEffect(cycle) { if (cycle != cycled) { cycled = cycle; if (page == 0) filter(filters[(filters.indexOf(filter) + 1) % filters.size]) } }
    val front = list.firstOrNull { it.id == shown } ?: list.firstOrNull()
    var installing by remember { mutableStateOf<Owned?>(null) }
    var loading by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(visits) { Updates.back(activity); withContext(Dispatchers.IO) { Updates.visit(activity) } }
    var friends by remember { mutableStateOf(false) }
    // The connection to Steam stands while the app is open.
    LaunchedEffect(visits, Shelf.accounts[StoreId.STEAM]) { activity.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { withContext(Dispatchers.IO) { Shelf.connect() }; delay(if (Shelf.steam == "online") 10_000 else 30_000) } } }
    var starting by remember { mutableStateOf<GameEntry?>(null) }
    var connection by remember { mutableStateOf(false) }
    /** A game that waits for the sign-in to EA or Ubisoft. */
    var waiting by remember { mutableStateOf<GameEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<GameEntry?>(null) }
    // The game whose page is open.
    var details by remember { mutableStateOf<String?>(null) }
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

    fun install(g: GameEntry) = if (Downloads.items.any { it.id == g.id }) loading = true else files { installing = Shelf.find(g) }
    fun stream(g: GameEntry) { Shelf.find(g)?.cloud?.let { com.directgames.play.StreamActivity.open(activity, g, it) } }

    fun asks(g: GameEntry) = if (Ea.on(g)) StoreId.EA else if (Ubisoft.on(g)) StoreId.UBISOFT else null
    fun play(g: GameEntry) {
        when {
            g.main == "Stream" -> stream(g)
            g.app != null -> if (!AndroidGames.open(activity, g)) Toast.makeText(activity, "${g.name} is no longer installed", Toast.LENGTH_LONG).show()
            g.exe.isEmpty() -> install(g)
            asks(g) != null -> asks(g)!!.let { s -> if (s in Shelf.accounts && Shelf.problems[s] == null) GameActivity.open(activity, g) else waiting = g }
            g.origin?.store == StoreId.STEAM && g.origin.options["start"].isNullOrEmpty() -> starting = g
            else -> GameActivity.open(activity, g)
        }
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            if (page == 0) Scene(front, wide, play = !adding && options == null && details == null && installing == null && !loading && starting == null) else Backdrop(null)
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = if (wide) 16.dp else 20.dp, end = 16.dp, top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    if (wide) TabRow(pages, page, fill = false, keys = 1) { page = it }
                    else Text("DirectGames", Modifier.padding(top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        UpdatePill(!wide && Downloads.items.isNotEmpty(), { updating = true }) { loading = true }
                        DownloadPill { loading = true }
                        Shelf.steam?.let { SteamSign(it, wide || Downloads.items.isEmpty() && !Updates.shown) { friends = true } }
                    }
                }
                if (page == 0 && (filters.size > 1 || search.isNotEmpty())) Filters(filters, filter, search, kind, kinds.mapValues { it.value.size }, { kind = it; Settings.xbox = it; shown = null }, { filter(it) }, { connection = true }, { if (search.isEmpty()) searching = true else search = "" })
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        0 -> key(filter, search) { Covers(list, front, wide, games.isEmpty() && filters.size == 1, { shown = it.id }, { files { adding = true } }, { play(it) }, { details = it.id }, { if (it.here) options = it }) }
                        1 -> StoresPage(activity) { s -> page = 0; filter(s.name) }
                        2 -> SavesPage(activity, games.filter { it.app == null }, { files(it) }) { reload() }
                        3 -> SettingsPage(activity) { files(it) }
                    }
                }
                if (!wide) TabRow(pages, page, Modifier.padding(12.dp)) { page = it }
            }
        }
    }
    if (adding) AddGame({ adding = false }) { reload() }
    details?.let { id ->
        val o = owned.filterNotNull().flatten().firstOrNull { Shelf.id(it) == id }
        val g = mine.firstOrNull { it.id == id } ?: o?.let(Shelf::entry)
        // It has been taken out of the library meanwhile.
        if (g == null) SideEffect { details = null }
        else DetailsPage(g, o, listOfNotNull(
            PageButton(g.main) { play(g) }, PageButton("Stream") { stream(g) }.takeIf { g.main != "Stream" && o?.cloud != null },
            PageButton("Install") { install(g) }.takeIf { g.main == "Stream" && o?.installs == true },
            PageButton(if (g.streamed) "Unpin" else "Pin") { Settings.streams = Settings.streams.let { if (g.streamed) it - g.id else it + (g.id to System.currentTimeMillis()) }; pins++ }.takeIf { !g.here && o?.cloud != null }, PageButton("Options", "X") { options = g }.takeIf { g.here },
        )) { details = null }
    }
    options?.let { g -> GameOptions(activity, g, { options = null; reload() }) { files(it) } }
    installing?.let { o -> InstallSheet(o) { installing = null } }
    if (loading) DownloadsSheet({ loading = false; updating = true }) { loading = false }
    if (updating) UpdateSheet(activity, { updating = false }) { updating = false; loading = true }
    if (friends) FriendsSheet { friends = false }
    if (connection) ConnectionSheet { connection = false }
    waiting?.let { g -> val s = asks(g)!!; SignInSheet(activity, s, { waiting = null }) { waiting = null; signer.launch(Dispatchers.IO) { Shelf.signedIn(s) }; GameActivity.open(activity, g) } }
    if (searching) TextSheet("Search", search, { searching = false }) { search = it; shown = null; searching = false }
    starting?.let { g -> StartSheet(activity, g, { starting = null }) { how, offline -> starting = null; reload(); GameActivity.open(activity, g, how = how, offline = offline) } }
}

/** It can be played now. */
private val GameEntry.here get() = exe.isNotEmpty() || app != null
/** What its main button does. */
private val GameEntry.main get() = if (here) "Play" else if (Downloads.items.any { it.id == id }) "Downloads" else if (origin?.store == StoreId.XBOX && Shelf.find(this)?.cloud != null) "Stream" else "Install"

/** Whether Steam is connected. */
@Composable
private fun SteamSign(state: String, word: Boolean, onClick: () -> Unit) = Row(
    Modifier.choice(RoundedCornerShape(20.dp), onClick = onClick).glass(RoundedCornerShape(20.dp)).padding(horizontal = 12.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Box {
        Image(painterResource(com.directgames.R.drawable.store_steam), "Steam", Modifier.size(22.dp))
        Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(11.dp).background(Night, CircleShape).padding(2.dp).background(when (state) { "online" -> Color(0xFF34D399); "game" -> Color(0xFF90BA3C); "connecting" -> Color(0xFFFFD04D); else -> Color(0xFF8A94A6) }, CircleShape))
    }
    if (word) Text(when (state) { "online" -> "Online"; "game" -> "In a game"; "connecting" -> "Connecting"; else -> "Offline" }, color = Color.White, style = MaterialTheme.typography.labelLarge)
}

/** The stores and kinds of games to choose from, and the search. */
@Composable
private fun Filters(all: List<String>, now: String, search: String, kind: String, kinds: Map<String, Int>, onKind: (String) -> Unit, onPick: (String) -> Unit, onCog: () -> Unit, onSearch: () -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(now) { state.animateScrollToItem(all.indexOf(now).let { if (it < 2) 0 else it }) }
    @Composable fun chip(name: String, picture: Int?, on: Boolean, onClick: () -> Unit) = Row(
        Modifier.choice(RoundedCornerShape(50), onClick = onClick).background(if (on) Cyan else Color.White.copy(alpha = 0.12f)).height(38.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (picture != null) Image(painterResource(picture), null, Modifier.size(16.dp))
        Text(name, color = if (on) Color(0xFF00252C) else Color.White, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, style = MaterialTheme.typography.labelLarge)
    }
    var open by remember { mutableStateOf(false) }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (all.size > 1) item("key") { if (showsKeys()) KeySign("Y") }
        items(all, key = { it }) { f ->
            val s = StoreId.of(f)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s == StoreId.XBOX) Box {
                    chip(s.short + (if (f == now && kind != ALL) ": " + Words.of(kind) else "") + "  ▾", s.picture, f == now) { onPick(f); open = true }
                    Kinds(open, kind, kinds, { open = false }) { open = false; onKind(it) }
                } else chip(s?.short ?: f, s?.picture, f == now) { onPick(f) }
                if (s == StoreId.STEAM && f == now) Cog(onClick = onCog)
            }
        }
        item("search") { chip(if (search.isEmpty()) "Search" else "$search  ✕", null, search.isNotEmpty(), onSearch) }
    }
}

/** What drops down from Xbox. */
@Composable
private fun Kinds(open: Boolean, now: String, all: Map<String, Int>, onClose: () -> Unit, onPick: (String) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    DropdownMenu(open, onClose, Modifier.width(260.dp).onPreviewKeyEvent { e -> if (e.key == Key.ButtonB) { if (e.type == KeyEventType.KeyUp) onClose(); true } else false },
        offset = androidx.compose.ui.unit.DpOffset(0.dp, 6.dp), shape = shape, containerColor = Color(0xFA242937), border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
        Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, n) in all) Line(name, "$n", chosen = name == now, focus = if (name == now) first else null) { onPick(name) }
        }
    }
}

/** One cover. The chosen one stands forward and turns with the sway, its neighbours lean away from it. */
@Composable
private fun Cover(game: GameEntry, side: Int, modifier: Modifier, focus: FocusRequester? = null, onFocus: () -> Unit, onLong: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val picture = rememberPicture(game.picture(), 420, game.artDate)
    val deep = Settings.art == "3d" && moving()
    // The store's own picture comes when the cover does.
    LaunchedEffect(game.id) { if (game.origin != null && !game.cover.isFile) { delay(150); withContext(Shelf.few) { Shelf.fetch(game, false) } } }
    val lean by animateFloatAsState(if (!deep) 0f else side * -16f, tween(260), label = "lean")
    val near by animateFloatAsState(if (side == 0) 1f else 0.9f, if (moving()) tween(260) else snap(), label = "near")
    Box(
        modifier.graphicsLayer { cameraDistance = 9f * density; rotationY = lean + if (deep && side == 0) Sway.x * 7f else 0f; rotationX = if (deep && side == 0) Sway.y * -4f else 0f; scaleX = near; scaleY = near }
            .onPreviewKeyEvent { e -> if (e.key == Key.ButtonX && e.type == KeyEventType.KeyUp) { onLong(); true } else false }
            .choice(shape, 1.05f, focus, onFocus, onLong, onClick = onClick).glass(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (picture != null && game.cover.isFile) Image(picture, game.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (game.here || game.streamed) 1f else 0.45f)
        else Column(Modifier.fillMaxSize().padding(10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            if (picture != null) Image(picture, null, Modifier.fillMaxWidth(0.55f).aspectRatio(1f))
            Text(game.name, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
        Tags(game, Modifier.align(Alignment.BottomStart).padding(7.dp))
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
internal fun Title(game: GameEntry?, wide: Boolean, height: Dp, none: String) {
    val logo = rememberPicture(game?.logo?.takeIf { it.isFile && Settings.art != "off" }, 640, game?.artDate)
    val side = if (wide) Alignment.CenterStart else Alignment.Center
    Box(Modifier.fillMaxWidth().height(height).floating(Settings.art == "3d" && moving(), 7f, 5f), contentAlignment = side) {
        if (logo != null) Image(logo, game?.name, Modifier.fillMaxHeight().widthIn(max = 340.dp), alignment = side, contentScale = ContentScale.Fit)
        else Text(game?.name ?: none, style = if (height > 60.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = Color.White, textAlign = if (wide) TextAlign.Start else TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The chosen game large, all covers on a shelf below: the same page upright and sideways. */
@Composable
private fun Covers(games: List<GameEntry>, front: GameEntry?, wide: Boolean, new: Boolean, onFront: (GameEntry) -> Unit, onAdd: () -> Unit, onPlay: (GameEntry) -> Unit, onDetails: (GameEntry) -> Unit, onOptions: (GameEntry) -> Unit) {
    val first = remember { FocusRequester() }
    FocusFirst(first, games.isEmpty())
    val list = rememberLazyListState()
    val at = games.indexOfFirst { it.id == front?.id }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { e -> if (e.key == Key.ButtonStart && front != null) { if (e.type == KeyEventType.KeyUp) onDetails(front); true } else false }) {
        // On very low screens the shelf has the page to itself; the rest grows with the room there is.
        val title = maxHeight > 230.dp
        val logo: Dp = (maxHeight * 0.2f).coerceIn(44.dp, 110.dp)
        val cover: Dp = (if (wide) maxHeight - (if (title) logo + 76.dp else 0.dp) - 32.dp else maxHeight * 0.4f).coerceIn(90.dp, 320.dp)
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
            if (title) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Title(front, wide, logo, if (new) "Add your first game" else "No games found")
                Row(
                    Modifier.onPreviewKeyEvent { e -> if (e.key == Key.ButtonX && front != null) { if (e.type == KeyEventType.KeyUp) onOptions(front); true } else false },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (front != null) {
                        // What is not installed is installed from its page, where its size and the rest stand.
                        val first = front.main.takeIf { it != "Install" }
                        if (first != null) PillButton(first, main = true) { onPlay(front) }
                        if (front.here) PillButton("Options", sign = "X") { onOptions(front) }
                        PillButton("Details", main = first == null, sign = "Start") { onDetails(front) }
                    }
                    else PillButton("Add game", main = true, onClick = onAdd)
                }
            }
            LazyRow(state = list, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(games, key = { _, g -> g.id }) { i, g ->
                    // A touch brings a game to the front, the next one starts it or, when it is not installed, opens its page; the controller's focus has already done the first.
                    Cover(g, (i - at).coerceIn(-1, 1), Modifier.height(cover).aspectRatio(2f / 3f), if (i == 0) first else null, { onFront(g) }, { onFront(g); onOptions(g) }) { if (g.id != front?.id) onFront(g) else if (g.here) onPlay(g) else onDetails(g) }
                }
                item("add") { AddCard(Modifier.height(cover).aspectRatio(2f / 3f), if (games.isEmpty()) first else null, onAdd) }
            }
        }
    }
}

/** The first start: the language, then one button. */
@Composable
internal fun Setup(activity: MainActivity, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var step by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    var language by rememberSaveable { mutableStateOf(!Components.isUpdate() && Settings.language.isEmpty()) }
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
    LaunchedEffect(language) { if (Components.isUpdate()) begin() else if (!language) runCatching { first.requestFocus() } }
    if (language) LanguageSheet { language = false }
    Box(Modifier.fillMaxSize()) {
        Backdrop(null)
        Column(Modifier.align(Alignment.Center).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("DirectGames", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = Color.White, textAlign = TextAlign.Center)
            Text(Phone.current.shortName, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            val p = progress
            if (p == null) {
                PillButton("Set up for this phone", main = true, focus = first) { begin() }
                PillButton(Words.languages[Words.language] ?: "English") { language = true }
                if (problem != null) PillButton("Share log") { scope.launch { runCatching { withContext(Dispatchers.IO) { Logs.packApp(activity) } }.onSuccess { Logs.share(activity, it) } } }
            } else {
                if (p >= 0) LinearProgressIndicator({ p }, Modifier.width(240.dp)) else LinearProgressIndicator(Modifier.width(240.dp))
                Text(step, color = Color.White)
            }
        }
    }
}
