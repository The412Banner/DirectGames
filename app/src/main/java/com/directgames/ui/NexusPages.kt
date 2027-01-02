package com.directgames.ui

import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.Details
import com.directgames.core.GameEntry
import com.directgames.core.Mods
import com.directgames.core.Nexus
import com.directgames.core.NexusGet
import com.directgames.core.NexusSign
import com.directgames.core.Words
import com.directgames.stores.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The browser in which the user stays signed in at Nexus Mods; the stores' sign-ins do not touch it. */
private const val BROWSER = "nexus"

/** Below the stores: an account for mods. */
@Composable
internal fun NexusRow(onOpen: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Nexus.load(context) } }
    Row(
        Modifier.fillMaxWidth().choice(RoundedCornerShape(16.dp), 1.015f, onClick = onOpen).background(Color.White.copy(alpha = 0.05f)).heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Image(painterResource(R.drawable.store_nexus), null, Modifier.size(34.dp))
        Column(Modifier.weight(1f)) {
            Name(Nexus.TITLE, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("Mods for your games", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        val account = Nexus.account
        if (account == null) Text("Sign in", color = Cyan, fontWeight = FontWeight.SemiBold) else Name(account, Modifier.widthIn(max = 150.dp), color = Color(0xFF34D399), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun NexusAccount(activity: MainActivity, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    if (!Nexus.signedIn) { NexusSignIn(activity, onClose, onClose); return }
    Sheet(Nexus.TITLE, onClose) {
        Line("Sign out", warn = true) {
            onClose()
            scope.launch {
                withContext(Dispatchers.IO) { Nexus.signOut() }
                // The browser's own sign-in goes as well.
                runCatching { if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) androidx.webkit.ProfileStore.getInstance().deleteProfile(BROWSER) }
            }
        }
    }
}

/** Everything a page shows and what stands in its fields. */
private const val FIELDS = "(document.body ? document.body.innerText : '') + '\\n' + Array.from(document.querySelectorAll('input,textarea')).filter(x => x.type != 'password').map(x => x.value).join('\\n')"

/** Signing in on the site's own page inside the app, in the browser that later shows the download's page, too. Nothing on the page is read; the app only hears where it leads back to. */
@Composable
private fun NexusInside(activity: MainActivity, onClose: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(true) }
    var over by remember { mutableStateOf(false) }
    val page by produceState<String?>(null) { value = withContext(Dispatchers.IO) { runCatching { NexusSign.begin() }.getOrNull() } }
    fun back(link: String) {
        over = true; busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { NexusSign.finish(link); Nexus.load(activity) } }
            r.onSuccess { onDone() }.onFailure { Toast.makeText(activity, Words.of(it.message ?: "That did not work"), Toast.LENGTH_LONG).show(); onClose() }
        }
    }
    Sheet(Nexus.TITLE, onClose, scroll = false) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        page?.let { StorePage(it, null, false, "''", Modifier.fillMaxWidth().heightIn(min = 300.dp).weight(1f).clip(RoundedCornerShape(16.dp)), { b -> if (!over) busy = b }, { url, _ -> if (!over && url.startsWith(NexusSign.BACK + "?")) back(url) }, own = BROWSER) }
    }
}

/** Signing in with the phone's browser, which comes back by itself ([NexusBack]). */
@Composable
private fun NexusBrowser(activity: MainActivity, onClose: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    fun go() { scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { NexusSign.begin() } }.mapCatching { activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(it)).addCategory(android.content.Intent.CATEGORY_BROWSABLE)) }
        if (r.isFailure) Toast.makeText(activity, Words.of("That did not work"), Toast.LENGTH_LONG).show()
    } }
    LaunchedEffect(Nexus.signedIn) { if (Nexus.signedIn) onDone() }
    Sheet(Nexus.TITLE, onClose, bottom = { PillButton("Sign in", main = true) { go() } }) { Text("Mods for your games", Modifier.padding(12.dp), color = Color.White) }
}

/** The site's own pages: signing in, and then its page with the user's key, which is taken from there or from the clipboard. */
@Composable
internal fun NexusSignIn(activity: MainActivity, onClose: () -> Unit, onDone: () -> Unit) {
    if (NexusSign.ready) { if (NexusSign.inside) NexusInside(activity, onClose, onDone) else NexusBrowser(activity, onClose, onDone); return }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val tried = remember { HashSet<String>() }
    var over by remember { mutableStateOf(false) }
    fun take(text: String, asked: Boolean) {
        val keys = Nexus.keys(text).filter { asked || tried.add(it) }
        if (over || keys.isEmpty()) { if (asked) Toast.makeText(activity, Words.of("This is no key"), Toast.LENGTH_LONG).show(); return }
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { keys.any { Nexus.signIn(it) } } }
            if (over) return@launch
            if (r.getOrNull() == true) { over = true; onDone() } else if (asked) Toast.makeText(activity, Words.of(r.exceptionOrNull()?.message ?: "This is no key"), Toast.LENGTH_LONG).show()
        }
    }
    Sheet(Nexus.TITLE, onClose, scroll = false, bottom = {
        PillButton("Paste key", main = true) { take(activity.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty().trim(), true) }
    }) {
        Text("Sign in. Then ask for your Personal API Key at the end of the page, and copy it.", Modifier.padding(horizontal = 8.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        StorePage(Nexus.KEY_PAGE, null, true, FIELDS, Modifier.fillMaxWidth().heightIn(min = 300.dp).weight(1f).clip(RoundedCornerShape(16.dp)), { busy = it }, { url, page -> if (page != null && "nexusmods.com" in url) take(page, false) }, own = BROWSER, times = 900)
    }
}

/** What is being looked at, kept while other sheets lie on top. */
internal class NexusLook {
    var game by mutableStateOf<Nexus.Game?>(null)
    /** Looking for the game: null = at work, false = it has to be chosen. */
    var known by mutableStateOf<Boolean?>(null)
    var problem by mutableStateOf<String?>(null)
    var search by mutableStateOf("")
    var order by mutableStateOf(Nexus.Order.LIKED)
    var mods by mutableStateOf<List<Nexus.Mod>?>(null)
    var all by mutableIntStateOf(0)
    var mod by mutableStateOf<Nexus.Mod?>(null)
    var again by mutableIntStateOf(0)
}

/** A picture of the site, kept as a file. */
@Composable
private fun netPicture(url: String?, width: Int) = key(url) { val f by produceState<File?>(null) { value = url?.let { withContext(Shelf.few) { Details.picture(it) } } }; rememberPicture(f, width) }

private fun short(n: Int) = when { n >= 10_000_000 -> "${n / 1_000_000} M"; n >= 1_000_000 -> "${n / 1_000_000}.${n / 100_000 % 10} M"; n >= 10_000 -> "${n / 1000} K"; n >= 1000 -> "${n / 1000}.${n / 100 % 10} K"; else -> "$n" }

/** The second tab of a game's mods. [added]: those that are here. */
@Composable
internal fun NexusLines(look: NexusLook, game: GameEntry, added: List<Mods.Added>, onSearch: () -> Unit, onGame: () -> Unit) {
    LaunchedEffect(game.id, game.nexus, look.again) {
        if (look.game != null && look.again == 0) return@LaunchedEffect
        look.known = null; look.problem = null
        val r = withContext(Dispatchers.IO) { runCatching { Nexus.game(game) } }
        look.game = r.getOrNull(); look.problem = r.exceptionOrNull()?.message; look.known = look.game != null
    }
    val g = look.game
    LaunchedEffect(g, look.search, look.order) {
        if (g == null) return@LaunchedEffect
        look.mods = null; look.problem = null
        val r = withContext(Dispatchers.IO) { runCatching { Nexus.mods(g, look.search, look.order) } }
        look.mods = r.getOrNull()?.mods ?: emptyList(); look.all = r.getOrNull()?.all ?: 0; look.problem = r.exceptionOrNull()?.message
    }
    if (g == null) {
        if (look.problem != null) { Text(look.problem!!, Modifier.padding(12.dp), color = Color.White); Line("Again") { look.again++ } }
        else if (look.known == false) Text("Nexus Mods has no game with this name", Modifier.padding(12.dp), color = Color.White)
        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        if (look.known == false) Line("Choose the game") { onGame() }
        return
    }
    Line(g.name, Words.of("Change"), id = "game") { onGame() }
    Line("Search", look.search.ifEmpty { null }, id = "search") { if (look.search.isEmpty()) onSearch() else look.search = "" }
    Pick("Sort by", Nexus.Order.entries.map { Option(it.title, it) }, look.order) { look.order = it }
    val mods = look.mods
    if (mods == null) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); return }
    if (look.problem != null) Text(look.problem!!, Modifier.padding(12.dp), color = Color.White) else if (mods.isEmpty()) Text("No mods found", Modifier.padding(12.dp), color = Color.White)
    val here = added.mapNotNull { it.nexus?.optInt("mod") }.toSet()
    for (m in mods) ModRow(m, m.id in here) { look.mod = m }
    if (mods.size < look.all) {
        val scope = rememberCoroutineScope()
        var more by remember { mutableStateOf(false) }
        Line("More", if (more) "…" else null) {
            if (more) return@Line
            more = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { Nexus.mods(g, look.search, look.order, mods.size) } }
                more = false
                r.onSuccess { f -> look.mods = (mods + f.mods).distinctBy { it.id } }.onFailure { look.problem = it.message }
            }
        }
    }
}

@Composable
private fun ModRow(m: Nexus.Mod, here: Boolean, onOpen: () -> Unit) {
    val lines = LocalLines.current
    Row(
        Modifier.fillMaxWidth().choice(RoundedCornerShape(14.dp), 1.015f, onFocus = { lines?.used("mod ${m.id}") }, onClick = onOpen).background(if (here) Cyan.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f)).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f))) { netPicture(m.small ?: m.picture, 240)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
        Column(Modifier.weight(1f)) {
            Name(m.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Name(m.about.replace('\n', ' '), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Name("${m.author}   ♥ ${short(m.likes)}   ↓ ${short(m.loads)}", color = Color.White.copy(alpha = 0.6f), maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
        if (here) Text("✓", Modifier.padding(end = 6.dp), color = Cyan, fontWeight = FontWeight.Bold)
    }
}

/** One mod: what it is, what it needs, and its files. */
@Composable
internal fun NexusModSheet(g: Nexus.Game, m: Nexus.Mod, added: List<Mods.Added>, onClose: () -> Unit, onOther: (Nexus.Mod) -> Unit, onInstall: (Nexus.Pack, List<Nexus.Pack>) -> Unit) {
    val scope = rememberCoroutineScope()
    var again by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var whole by remember(m.id) { mutableStateOf(false) }
    val page by produceState<Nexus.Page?>(null, m.id, again) { problem = null; value = withContext(Dispatchers.IO) { runCatching { Nexus.page(g, m.id) }.onFailure { problem = it.message }.getOrNull() } }
    Sheet(m.name, onClose, part = page != null, width = 640.dp) {
        m.picture?.let { p -> Box(Modifier.fillMaxWidth().aspectRatio(16f / 7f).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f))) { netPicture(p, 900)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } } }
        Name("${m.author}   ♥ ${short(m.likes)}   ↓ ${short(m.loads)}   ${m.updated}", Modifier.padding(horizontal = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Name(m.about, Modifier.padding(horizontal = 6.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        val p = page
        if (p == null) { if (problem != null) { Text(problem!!, Modifier.padding(12.dp), color = Color.White); Line("Again") { again++ } } else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); return@Sheet }
        Heading("Files")
        if (p.files.isEmpty()) Text("No files", Modifier.padding(horizontal = 12.dp), color = Color.White)
        for (f in p.files) {
            val here = added.any { it.nexus?.optInt("file") == f.id }
            Line(listOf(f.name, f.version).filter { it.isNotEmpty() && (it == f.name || it !in f.name) }.joinToString(" "), if (here) "Installed" else size(f.bytes), chosen = here, id = "file ${f.id}", note = f.about.lineSequence().firstOrNull { it.isNotBlank() }) { if (!here) onInstall(f, p.files) }
        }
        if (p.needs.isNotEmpty()) {
            Heading("Needs these")
            for (n in p.needs) Line(n.name, if (added.any { it.nexus?.optInt("mod") == n.mod && n.mod != null }) "Installed" else null, id = "needs ${n.name} ${n.mod}", note = n.note.replace('\n', ' ').ifEmpty { null }) {
                val id = n.mod ?: return@Line
                scope.launch { withContext(Dispatchers.IO) { runCatching { Nexus.one(g, id) }.getOrNull() }?.let(onOther) }
            }
        }
        if (p.about.isNotEmpty()) {
            Heading("About")
            Name(if (whole) p.about else p.about.take(600).let { if (it.length < p.about.length) "$it…" else it }, Modifier.padding(horizontal = 6.dp), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
            if (!whole && p.about.length > 600) Line("More", id = "about") { whole = true }
        }
    }
}

/** For members who do not pay: the site's page with its button, until it hands over the link. */
@Composable
internal fun NexusButtonSheet(g: Nexus.Game, mod: Nexus.Mod, pack: Nexus.Pack, onClose: () -> Unit, onLink: (Nexus.Link) -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    Sheet(mod.name, onClose, scroll = false, width = 720.dp) {
        Text("Tap the slow download on this page. The app does the rest.", Modifier.padding(horizontal = 8.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        StorePage(Nexus.button(g, mod.id, pack.id), null, false, "''", Modifier.fillMaxWidth().heightIn(min = 300.dp).weight(1f).clip(RoundedCornerShape(16.dp)), { busy = it }, { url, _ ->
            val l = Nexus.link(url)
            if (!over && l != null && l.mod == mod.id) { over = true; onLink(l) }
        }, own = BROWSER)
    }
}

/** Opens [url] in the phone's browser. */
internal fun browse(activity: MainActivity, url: String) {
    runCatching { activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(android.content.Intent.CATEGORY_BROWSABLE)) }
        .onFailure { Toast.makeText(activity, Words.of("That did not work"), Toast.LENGTH_LONG).show() }
}

/** Waits for the file that is loaded in the phone's browser, and hands it over once it is complete. */
@Composable
internal fun NexusGetSheet(activity: MainActivity, w: NexusGet.Wait, onClose: () -> Unit, onFile: (File, Nexus.Pack) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(w) {
        var last = ""; var same = 0
        while (true) {
            val f = withContext(Dispatchers.IO) { runCatching { NexusGet.find(w) }.getOrNull() }
            // One whose size is not known may still be written to.
            same = if (f != null && "$f" == last) same + 1 else 0; last = "$f"
            if (f != null && !picking && (f.whole || same >= 4)) { onFile(f.file, f.pack ?: w.pack); return@LaunchedEffect }
            kotlinx.coroutines.delay(1000)
        }
    }
    if (picking) { FilePicker("Choose a file", { picking = false }, folder = false, accept = Mods::fits) { f -> onFile(f, w.pack) }; return }
    Sheet(w.name, onClose, bottom = { PillButton("Choose a file") { picking = true }; PillButton("Open", main = true) { browse(activity, NexusGet.page(w)) } }) {
        Text("Download the file on the page that opens, then come back. The app installs it by itself.", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Color.White)
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
    }
}

/** Choosing the game where its name is not the site's. */
@Composable
internal fun NexusGameSheet(start: String, onClose: () -> Unit, onPick: (Nexus.Game) -> Unit) {
    var name by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(true) }
    val list by produceState<List<Nexus.Game>?>(null, name) { value = null; val n = name ?: return@produceState; value = withContext(Dispatchers.IO) { runCatching { Nexus.games(n) }.getOrDefault(emptyList()) } }
    if (asking) { TextSheet("Choose the game", name ?: start, { if (name == null) onClose() else asking = false }) { if (it.isNotBlank()) name = it.trim(); asking = false; if (it.isBlank()) onClose() }; return }
    Sheet("Choose the game", onClose, part = list != null) {
        Line("Search", name) { asking = true }
        val l = list
        if (l == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) else if (l.isEmpty()) Text("No games found", Modifier.padding(12.dp), color = Color.White)
        for (g in l.orEmpty()) Line(g.name, "${g.mods}", id = "game ${g.id}") { onPick(g) }
    }
}
