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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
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
import com.directgames.stores.Rockstar
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import com.directgames.stores.Ubisoft
import kotlinx.coroutines.delay
import com.directgames.ports.PortSaves
import com.directgames.ports.Ports
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val pages = listOf("Games", "Stores", "Recomps", "Retro", "Saves", "Settings")
internal const val PAGES = 6
internal const val RECOMPS = 2
internal const val RETRO = 3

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
    // Who is signed in is known.
    var opened by remember { mutableStateOf(false) }
    // What the accounts own and what is installed make one library.
    LaunchedEffect(Unit) {
        Downloads.open(activity)
        Downloads.finished = { activity.runOnUiThread { reload() } }
        Move.ended = { _, problem -> reload(); if (problem != null) Toast.makeText(activity, problem, Toast.LENGTH_LONG).show() }
        Ports.open(activity); PortPlay.init(activity)
        withContext(Dispatchers.IO) { Shelf.open() }
        opened = true
        withContext(Dispatchers.IO) { if (Shelf.old) Shelf.refresh() }
    }
    LaunchedEffect(visits) { Ports.look(); PortPlay.back() }
    // The ports whose own page is open, and what is looked for among all.
    var port by remember { mutableStateOf<String?>(null) }
    var ports by remember { mutableStateOf("") }
    val portView = remember { PortView() }
    val retro = remember { RetroView() }
    var retros by remember { mutableStateOf("") }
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
    // So many at the start of the list are installed or kept.
    val (list, own) = remember(mine, owned, filter, search, if (filter == StoreId.XBOX.name) kind else "") {
        val here = mine.map { it.id }.toSet()
        val all = mine + if (filter == INSTALLED || filter == ANDROID) emptyList() else owned.filterNotNull().flatten().map(Shelf::entry).filter { it.id !in here }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
        all.filter { g -> (when (filter) { ALL, INSTALLED -> true; ANDROID -> g.app != null; else -> g.origin?.store?.name == filter && (filter != StoreId.XBOX.name || g.id in kinds[kind].orEmpty()) }) && (search.isBlank() || g.name.contains(search.trim(), true)) }.let { l -> l to l.count { it.id in here } }
    }
    val clouds = remember(owned) { owned[StoreId.XBOX.ordinal].orEmpty().filter { it.cloud != null }.map(Shelf::id).toSet() }
    val cycle by activity.cycle
    var cycled by remember { mutableIntStateOf(cycle) }
    LaunchedEffect(cycle) { if (cycle != cycled) { cycled = cycle; if (page == 0) filter(filters[(filters.indexOf(filter) + 1) % filters.size]) } }
    val front = list.firstOrNull { it.id == shown } ?: list.firstOrNull()
    // The large picture of a game that is not installed comes when one stays with it.
    LaunchedEffect(front?.id) { val g = front; if (g != null && g.exe.isEmpty() && g.origin != null && Settings.art != "off" && !g.art.isFile) { delay(500); withContext(Shelf.few) { Shelf.fetch(g, true) } } }
    var looks by remember { mutableIntStateOf(0) }
    var layouts by remember { mutableStateOf(false) }
    var back by remember { mutableIntStateOf(0) }
    var installing by remember { mutableStateOf<Owned?>(null) }
    var loading by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(visits) { Updates.back(activity); withContext(Dispatchers.IO) { Updates.visit(activity); com.directgames.core.Recommended.look(activity) } }
    var friends by remember { mutableStateOf(false) }
    // The connection to Steam stands while the app is open.
    LaunchedEffect(visits, Shelf.accounts[StoreId.STEAM]) { activity.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { withContext(Dispatchers.IO) { Shelf.connect() }; delay(if (Shelf.steam == "online") 10_000 else 30_000) } } }
    // A store that did not answer is asked again by itself, less and less often.
    LaunchedEffect(visits) { activity.repeatOnLifecycle(Lifecycle.State.STARTED) { var wait = 15_000L; while (true) { delay(wait); wait = if (withContext(Dispatchers.IO) { Shelf.again() }) minOf(wait * 2, 300_000L) else 15_000L } } }
    var starting by remember { mutableStateOf<GameEntry?>(null) }
    var guarded by remember { mutableStateOf<GameEntry?>(null) }
    var connection by remember { mutableStateOf(false) }
    /** A game that waits for the sign-in to EA or Ubisoft. */
    var waiting by remember { mutableStateOf<GameEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<GameEntry?>(null) }
    // The game whose page is open.
    var details by remember { mutableStateOf<String?>(null) }
    // A game's page says whether there is a port of it, from what was read before: nobody loads lists he has never asked for.
    LaunchedEffect(details) { if (details != null && Ports.list.isEmpty()) Ports.refresh(offline = true) }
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

    fun asks(g: GameEntry) = if (Ea.on(g)) StoreId.EA else if (Ubisoft.on(g)) StoreId.UBISOFT else if (Rockstar.on(g)) StoreId.ROCKSTAR else null
    fun signed(g: GameEntry, s: StoreId) { if (s == StoreId.ROCKSTAR && (BattlEye.asks(g) || g.battleye != true && Rockstar.way(g.origin!!).isEmpty())) starting = g else GameActivity.open(activity, g) }
    /** [agreed]: the user has just said yes to what Easy Anti-Cheat needs; it is fetched with the start. */
    fun play(g: GameEntry, agreed: Boolean = false) {
        when {
            !agreed && g.main != "Stream" && EasyAntiCheat.asks(g) -> guarded = g
            g.main == "Stream" -> stream(g)
            g.app != null && PortSaves.of(g.app) != null -> PortPlay.start(g.name, g.app)
            g.app != null -> if (!AndroidGames.open(activity, g)) Toast.makeText(activity, "${g.name} is no longer installed", Toast.LENGTH_LONG).show()
            g.exe.isEmpty() -> install(g)
            g.mac -> GameActivity.open(activity, g)
            asks(g) != null -> asks(g)!!.let { s -> if (s in Shelf.accounts && Shelf.problems[s] == null) signed(g, s) else waiting = g }
            g.origin?.store == StoreId.STEAM && g.origin.options["start"].isNullOrEmpty() -> starting = g
            else -> GameActivity.open(activity, g)
        }
    }

    // From its sign on the home screen: what the Play button does, with its questions.
    val asked by activity.asked
    LaunchedEffect(asked, opened) {
        val (id, name) = asked ?: return@LaunchedEffect
        if (!opened) return@LaunchedEffect
        activity.asked.value = null
        val g = Library.load().firstOrNull { it.id == id }
        if (g == null) Toast.makeText(activity, Words.of("{} is no longer installed", name), Toast.LENGTH_LONG).show() else { page = 0; play(g) }
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            val layout = remember(looks, wide, page) { Settings.gameLayout(wide) }
            val plays = !adding && options == null && details == null && installing == null && !loading && starting == null && guarded == null && !layouts
            if (page == 0) Scene(front, wide, plays, layout) else if (page == RETRO) RetroScene(retro, retros, wide) else Backdrop(null)
            // Sideways there is room for the tabs and the stores in one line.
            val beside = wide && maxWidth >= 880.dp
            val chips = @Composable { modifier: Modifier ->
                if (page == 0) Filters(filters, filter, search, if (search.isEmpty() && filter == INSTALLED) own else list.size, kind, kinds.mapValues { it.value.size }, modifier, { kind = it; Settings.xbox = it; shown = null }, { filter(it) }, { connection = true }, { layouts = true }, { if (search.isEmpty()) searching = true else search = "" })
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = if (wide) 16.dp else 20.dp, end = 16.dp, top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    if (wide) TabRow(pages, page, fill = false, keys = 1, side = if (beside) 9.dp else 16.dp) { page = it }
                    else Text("DirectGames", Modifier.padding(top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
                    if (beside) Box(Modifier.weight(1f).padding(start = 2.dp)) { chips(Modifier) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        UpdatePill(!wide && (Downloads.items.isNotEmpty() || Ports.jobs.isNotEmpty() || com.directgames.core.MacImage.jobs.isNotEmpty()), { updating = true }) { loading = true }
                        DownloadPill { loading = true }
                        Shelf.steam?.let { SteamSign(it, !beside && (wide || Downloads.items.isEmpty() && Ports.jobs.isEmpty() && com.directgames.core.MacImage.jobs.isEmpty() && !Updates.shown)) { friends = true } }
                    }
                }
                if (!beside) chips(Modifier)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        0 -> key(filter, search, if (filter == StoreId.XBOX.name) kind else "", layout) {
                            val g = Games(list, own, front, wide, clouds, filter == ALL && search.isEmpty(), if (games.isEmpty() && filters.size == 1) "Add your first game" else "No games found", plays,
                                { shown = it.id }, { files { adding = true } }, { play(it) }, { details = it.id }, { if (it.here) options = it })
                            GamesPage(g, layout, remember(looks) { Settings.letters(layout) }, activity.turn.intValue, back)
                        }
                        1 -> StoresPage(activity) { s -> page = 0; filter(s.name) }
                        RECOMPS -> RecompsPage(portView, ports, { ports = "" }, { searching = true }) { port = it }
                        RETRO -> RetroPage(activity, retro, retros, { retros = "" }, { searching = true }) { files(it) }
                        4 -> SavesPage(activity, games.filter { it.app == null }, { files(it) }) { reload() }
                        5 -> SettingsPage(activity) { files(it) }
                    }
                }
                if (!wide) TabRow(pages, page, Modifier.padding(12.dp)) { page = it }
            }
        }
    }
    if (layouts) GameLayoutSheet(androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }, { looks++ }) { layouts = false; back++ }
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
            Ports.of(g).let { all -> PageButton(if (all.size > 1) "Android ports" else "Android port") { if (all.size == 1) port = all[0].id else { ports = g.name; portView.only = all.map { it.id }.toSet(); portView.filter = PortFilter.ALL; details = null; page = RECOMPS } }.takeIf { all.isNotEmpty() } },
        )) { details = null }
    }
    port?.let { id -> Ports.list.firstOrNull { it.id == id }?.let { p -> PortSheet(activity, p, { files(it) }) { port = null } } }
    PortPlay.Question()
    options?.let { g -> GameOptions(activity, g, { options = null; reload() }) { files(it) } }
    installing?.let { o -> InstallSheet(o) { installing = null } }
    if (loading) DownloadsSheet({ loading = false; updating = true }) { loading = false }
    if (updating) UpdateSheet(activity, { updating = false }) { updating = false; loading = true }
    if (friends) FriendsSheet { friends = false }
    if (connection) ConnectionSheet { connection = false }
    waiting?.let { g -> val s = asks(g)!!; SignInSheet(activity, s, { waiting = null }) { waiting = null; signer.launch(Dispatchers.IO) { Shelf.signedIn(s) }; signed(g, s) } }
    if (searching && page == RETRO) TextSheet("Search", retros, { searching = false }) { retros = it; searching = false }
    else if (searching && page == RECOMPS) TextSheet("Search", if (portView.only == null) ports else "", { searching = false }) { ports = it; portView.only = null; searching = false }
    else if (searching) TextSheet("Search", search, { searching = false }) { search = it; shown = null; searching = false }
    guarded?.let { g -> GuardSheet(g, { guarded = null }) { guarded = null; play(g, agreed = true) } }
    starting?.let { g -> StartSheet(activity, g, { starting = null }) { how, offline, battleye -> starting = null; reload(); GameActivity.open(activity, g, how = how, offline = offline, battleye = battleye) } }
}

/** It can be played now. */
internal val GameEntry.here get() = exe.isNotEmpty() || app != null
/** What its main button does. */
internal val GameEntry.main get() = if (here) "Play" else if (Downloads.items.any { it.id == id }) "Downloads" else if (origin?.store == StoreId.XBOX && Shelf.find(this)?.cloud != null) "Stream" else "Install"

/** Whether Steam is connected. */
@Composable
private fun SteamSign(state: String, word: Boolean, onClick: () -> Unit) = Row(
    Modifier.choice(RoundedCornerShape(20.dp), onClick = onClick).glass(RoundedCornerShape(20.dp)).padding(horizontal = 12.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val said = when (state) { "online" -> "Online"; "game" -> "In a game"; "connecting" -> "Connecting"; else -> "Offline" }
    Box {
        Image(painterResource(com.directgames.R.drawable.store_steam), if (word) null else Words.of(said), Modifier.size(22.dp))
        Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(11.dp).background(Night, CircleShape).padding(2.dp).background(when (state) { "online" -> Color(0xFF34D399); "game" -> Color(0xFF90BA3C); "connecting" -> Color(0xFFFFD04D); else -> Color(0xFF8A94A6) }, CircleShape))
    }
    if (word) Text(said, color = Color.White, style = MaterialTheme.typography.labelLarge)
}

/** The stores and kinds of games to choose from; beside them, always in sight, the search and the layouts. Only the chosen store says its name, and how many games there are ([count]). */
@Composable
private fun Filters(all: List<String>, now: String, search: String, count: Int, kind: String, kinds: Map<String, Int>, modifier: Modifier, onKind: (String) -> Unit, onPick: (String) -> Unit, onCog: () -> Unit, onLayout: () -> Unit, onSearch: () -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(now) { state.animateScrollToItem(all.indexOf(now).let { if (it < 3) 0 else it }) }
    @Composable fun chip(name: String?, picture: Int?, on: Boolean, said: String? = null, more: String? = null, tint: Boolean = false, onClick: () -> Unit) = Row(
        Modifier.choice(RoundedCornerShape(50), onClick = onClick).background(if (on) Cyan else Color(0xA8101A2C)).height(38.dp).widthIn(min = 38.dp).padding(horizontal = if (name == null) 10.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        val ink = if (on) Color(0xFF00252C) else Color.White
        if (picture != null) Image(painterResource(picture), said?.let { Words.of(it) }, Modifier.size(17.dp), colorFilter = if (tint) androidx.compose.ui.graphics.ColorFilter.tint(ink) else null)
        if (name != null) Text(name, color = ink, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        if (more != null) Name(more, color = ink.copy(alpha = 0.7f), maxLines = 1, style = MaterialTheme.typography.labelMedium)
    }
    var open by remember { mutableStateOf(false) }
    Row(modifier.padding(end = 12.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f, fill = false), state = state, contentPadding = PaddingValues(start = 14.dp, top = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (all.size > 1) item("key") { if (showsKeys()) KeySign("Y") }
            if (all.size > 1) items(all, key = { it }) { f ->
                val s = StoreId.of(f)
                val on = f == now
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s == StoreId.XBOX) Box {
                        chip(if (on) s.short + (if (kind != ALL) ": " + Words.of(kind) else "") else null, s.picture, on, s.short.takeIf { !on }, "$count  ▾".takeIf { on }) { onPick(f); open = true }
                        Kinds(open, kind, kinds, { open = false }) { open = false; onKind(it) }
                    } else chip(if (on || s == null) s?.short ?: f else null, s?.picture, on, s?.short.takeIf { !on }, "$count".takeIf { on }) { onPick(f) }
                    if (s == StoreId.STEAM && on) Cog(onClick = onCog)
                }
            }
        }
        chip(if (search.isEmpty()) null else "$search  ✕", com.directgames.R.drawable.search.takeIf { search.isEmpty() }, search.isNotEmpty(), "Search", tint = true, onClick = onSearch)
        chip(null, com.directgames.R.drawable.view, false, "Layout", tint = true, onClick = onLayout)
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

/** The game's own logo, or its name in letters. */
@Composable
internal fun Title(game: GameEntry?, wide: Boolean, height: Dp, none: String) {
    val logo = rememberPicture(game?.logo?.takeIf { it.isFile && Settings.art != "off" }, 640, game?.artDate)
    val side = if (wide) Alignment.CenterStart else Alignment.Center
    Box(Modifier.fillMaxWidth().height(height).floating(Settings.art == "3d" && moving(), 7f, 5f), contentAlignment = side) {
        if (logo != null) Image(logo, game?.name, Modifier.fillMaxHeight().widthIn(max = 340.dp), alignment = side, contentScale = ContentScale.Fit)
        else Text(game?.name ?: none, Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter), style = if (height > 60.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, color = Color.White, textAlign = if (wide) TextAlign.Start else TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
