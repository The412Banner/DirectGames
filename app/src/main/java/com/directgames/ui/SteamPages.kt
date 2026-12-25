package com.directgames.ui

import android.annotation.SuppressLint
import com.directgames.core.Words
import android.graphics.BitmapFactory
import android.util.LruCache
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.directgames.core.Components
import com.directgames.core.Settings
import com.directgames.stores.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val seen = LruCache<String, ImageBitmap>(300)

/** A small picture from the net; grey until it is there. */
@Composable
fun WebPicture(url: String?, size: Int, round: Boolean = false) {
    var picture by remember(url) { mutableStateOf(url?.let { seen.get(it) }) }
    LaunchedEffect(url) { if (picture == null && url?.startsWith("https://") == true) picture = withContext(Shelf.few) { runCatching { Components.open(url).use { BitmapFactory.decodeStream(it) }?.asImageBitmap() }.getOrNull()?.also { seen.put(url, it) } } }
    val shape = if (round) CircleShape else RoundedCornerShape(8.dp)
    Box(Modifier.size(size.dp).clip(shape).background(Color.White.copy(alpha = 0.1f))) { picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

/** The store whose friends, chats and achievements are shown. */
private val LocalStore = staticCompositionLocalOf { StoreId.STEAM }
private fun ask(store: StoreId, what: String, args: JSONObject = JSONObject()) = Shelf.store(store).ask(what, args)

/** What the store answers, asked anew whenever [key] changes; the old answer stays meanwhile. */
@Composable
private fun answer(what: String, args: JSONObject, vararg key: Any?): Pair<JSONArray?, String?> {
    var list by remember(what, args.toString()) { mutableStateOf<JSONArray?>(null) }
    var wrong by remember(what, args.toString()) { mutableStateOf<String?>(null) }
    val store = LocalStore.current
    LaunchedEffect(what, args.toString(), *key) {
        val r = withContext(Dispatchers.IO) { runCatching { ask(store, what, args) as JSONArray } }
        r.onSuccess { list = it; wrong = null }.onFailure { wrong = it.message ?: "No connection" }
    }
    return list to wrong
}

@Composable
private fun Waiting(list: JSONArray?, wrong: String?, none: String): Boolean {
    if (list == null) { if (wrong != null) Text(wrong, Modifier.padding(12.dp), color = Color.White) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); return false }
    if (list.length() == 0) { Text(none, Modifier.padding(12.dp), color = Color.White); return false }
    return true
}

private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k)

/** Where one is on a store's page: "" is its beginning. */
class SteamPlace(/** Where it begins; there is no way back from there. */ val root: String = "", val store: StoreId = StoreId.STEAM) { var at by mutableStateOf(root); var name by mutableStateOf("") }

/** Steam or GOG beside a game: friends and chat, achievements, Steam's guides. The same lines in the game's menu and in the app. */
@Composable
fun SteamLines(app: String?, place: SteamPlace) = CompositionLocalProvider(LocalStore provides place.store) {
    val at = place.at
    val store = place.store
    var news by remember { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val l = { s: StoreId, what: String, _: JSONObject -> if (s == store && (what == "friend" || what == "message")) news++ }
        Engine.listeners += l
        onDispose { Engine.listeners -= l }
    }
    if (at != place.root) Line("‹  " + when { at.startsWith("chat") -> place.name; at == "achievements" -> "Achievements"; at == "guides" -> "Guides"; else -> "Friends" }) { place.at = if (at.startsWith("chat")) "friends" else "" }
    when {
        at == "" -> {
            Line("Friends") { place.at = "friends" }
            if (app != null) Line("Achievements") { place.at = "achievements" }
            if (app != null && store == StoreId.STEAM) Line("Guides") { place.at = "guides" }
            var popups by remember { mutableStateOf(Settings.popups) }
            Line("Pop-ups", onOff(popups)) { popups = !popups; Settings.popups = popups }
        }
        at == "friends" -> Friends(news, { if (store == StoreId.GOG) Requests(news) { news++ } }) { id, name -> place.name = name; place.at = "chat$id" }
        at.startsWith("chat") -> Chat(at.removePrefix("chat"), news)
        app == null -> {}
        at == "achievements" -> Achievements(app)
        else -> Guides(app)
    }
}

/** The friends on their own, outside a game. */
@Composable
fun FriendsSheet(store: StoreId = StoreId.STEAM, onClose: () -> Unit) {
    val place = remember { SteamPlace("friends", store) }
    // GOG tells its news only to who listens.
    if (store == StoreId.GOG) DisposableEffect(Unit) {
        Shelf.few.asExecutor().execute { Galaxy.listen() }
        onDispose { Shelf.few.asExecutor().execute { Galaxy.quiet() } }
    }
    Sheet(Words.of("{} friends", store.title), onClose) { SteamLines(null, place) }
}

/** GOG: somebody new by name, and who has asked. */
@Composable
private fun Requests(news: Int, onChange: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var says by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun go(done: String, what: String, args: JSONObject) {
        if (busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { ask(StoreId.GOG, what, args) } }
            busy = false
            r.onSuccess { says = done; name = ""; onChange() }.onFailure { says = it.message ?: "No connection" }
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    fun add() { val n = name.trim(); if (n.isNotEmpty()) { keyboard?.hide(); go(Words.of("Asked {}", n), "invite", JSONObject().put("name", n)) } }
    // The field only when it is wanted: with it in front the keyboard would come up by itself.
    var adding by remember { mutableStateOf(false) }
    Line("Add friend") { adding = !adding; says = null }
    if (adding) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("GOG name") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
        PillButton("Send request", main = true) { add() }
    }
    says?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = Color.White) }
    val (list, _) = answer("requests", JSONObject(), news)
    for (r in list.objects()) {
        Entry(r.text("avatar"), r.text("name"), "Wants to be your friend", Cyan, true, "Accept") { go("${r.text("name")} is your friend now", "accept", JSONObject().put("id", r.text("id"))) }
        Line(Words.of("Decline {}", r.text("name"))) { go("Declined", "decline", JSONObject().put("id", r.text("id"))) }
    }
}

@Composable
private fun Friends(news: Int, more: @Composable () -> Unit, onOpen: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    val store = LocalStore.current
    var online by remember { mutableStateOf(Settings.online(store)) }
    Line("Show me online", onOff(online)) { online = !online; Settings.online(store, online); scope.launch(Dispatchers.IO) { runCatching { ask(store, "social", JSONObject().put("on", online)) } } }
    more()
    val (list, wrong) = answer("friends", JSONObject(), news)
    if (!Waiting(list, wrong, "No friends yet")) return
    for (f in list.objects().take(150)) Entry(f.text("avatar"), f.text("name"), when (f.text("state")) { "game" -> f.text("game").ifEmpty { "In a game" }; "online" -> "Online"; "away" -> "Away"; else -> "Offline" },
        when (f.text("state")) { "game" -> Color(0xFF90BA3C); "online" -> Color(0xFF57CBDE); "away" -> Color(0xFF57CBDE).copy(alpha = 0.6f); else -> Color.White.copy(alpha = 0.45f) }, true, f.optInt("unread").let { if (it > 0) "$it" else null }) { onOpen(f.text("id"), f.text("name")) }
}

/** A line with a picture and two rows of text. */
@Composable
private fun Entry(picture: String?, title: String, below: String, tint: Color, round: Boolean, badge: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().choice(RoundedCornerShape(14.dp), 1.015f, onClick = onClick).background(Color.White.copy(alpha = 0.05f)).heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    WebPicture(picture, 40, round)
    Column(Modifier.weight(1f)) {
        Text(title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (below.isNotEmpty()) Text(below, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
    if (badge != null) Text(badge, Modifier.background(Cyan, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp), color = Night, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun Chat(id: String, news: Int) {
    val scope = rememberCoroutineScope()
    val store = LocalStore.current
    var said by remember { mutableIntStateOf(0) }
    var text by remember(id) { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    fun send() {
        val t = text.trim(); if (t.isEmpty()) return
        text = ""
        scope.launch { val r = withContext(Dispatchers.IO) { runCatching { ask(store, "say", JSONObject().put("id", id).put("text", t)) } }; wrong = r.exceptionOrNull()?.message; if (r.isFailure) text = t; said++ }
    }
    val (list, problem) = answer("chat", JSONObject().put("id", id), news, said)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Message") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }))
        PillButton("Send", main = true) { send() }
    }
    wrong?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error) }
    // The newest stands right below the field, so nothing has to be scrolled to.
    if (Waiting(list, problem, "No messages yet")) for (m in list.objects().takeLast(60).reversed()) {
        val mine = m.optBoolean("mine")
        Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
            Text(m.text("text"), Modifier.widthIn(max = 300.dp).background(if (mine) Cyan.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 7.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Achievements(app: String) {
    val (list, wrong) = answer("achievements", JSONObject().put("app", app).put("language", Words.locale.toLanguageTag()))
    if (!Waiting(list, wrong, "This game has none")) return
    val all = list.objects()
    val (have, open) = all.partition { it.optLong("time") > 0 }
    var shown by remember { mutableIntStateOf(40) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(Words.of("{} of {}", "${have.size}", "${all.size}"), color = Color.White, fontWeight = FontWeight.Bold)
        LinearProgressIndicator({ have.size / all.size.toFloat() }, Modifier.fillMaxWidth().height(5.dp), gapSize = 0.dp, drawStopIndicator = {})
    }
    val sorted = have.sortedByDescending { it.optLong("time") } + open
    for (a in sorted.take(shown)) {
        val got = a.optLong("time") > 0
        val hidden = !got && a.optBoolean("hidden")
        Entry(if (got) a.text("icon") else a.text("gray").ifEmpty { a.text("icon") }, a.text("name"), (if (hidden) "Hidden" else a.text("text")) + if (a.isNull("percent")) "" else "  ·  ${"%.1f".format(a.optDouble("percent"))} %",
            MaterialTheme.colorScheme.onSurfaceVariant, false, if (got) "✓" else null) {}
    }
    if (sorted.size > shown) Line("More") { shown += 60 }
}

@Composable
private fun Guides(app: String) {
    var open by remember { mutableStateOf<JSONObject?>(null) }
    val (list, wrong) = answer("guides", JSONObject().put("app", app))
    if (Waiting(list, wrong, "No guides for this game")) for (g in list.objects()) Entry(g.text("picture"), g.text("title"), listOf(if (g.isNull("rating")) "" else "★ ${g.optInt("rating")}", g.text("author")).filter { it.isNotEmpty() }.joinToString("  ·  "), MaterialTheme.colorScheme.onSurfaceVariant, false) { open = g }
    open?.let { g -> Sheet(g.text("title"), { open = null }, scroll = false) {
        val page by produceState<Result<JSONObject>?>(null, g) { value = withContext(Dispatchers.IO) { runCatching { ask(StoreId.STEAM, "guide", JSONObject().put("id", g.opt("id"))) as JSONObject } } }
        val p = page
        when {
            p == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            p.isFailure -> Text(p.exceptionOrNull()?.message ?: "No connection", Modifier.padding(12.dp), color = Color.White)
            else -> Reader(p.getOrThrow().optString("html"))
        }
    } }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Reader(html: String) = AndroidView({ c ->
    WebView(c).apply {
        settings.javaScriptEnabled = false
        setBackgroundColor(0xFF121828.toInt())
        webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true }
        loadDataWithBaseURL("https://steamcommunity.com/", "<meta name=viewport content='width=device-width'><style>body{background:#121828;color:#e6edf7;font:15px/1.5 sans-serif;margin:6px;overflow-wrap:anywhere}img{max-width:100%;height:auto;border-radius:8px}a{color:#22d3ee}table{max-width:100%}</style>$html", "text/html", "utf-8", null)
    }
}, Modifier.fillMaxWidth().fillMaxHeight(0.9f).clip(RoundedCornerShape(16.dp)), onRelease = { it.destroy() })

/** Something that happened while a game runs: an achievement ([earned]), a message. */
class Note(val title: String, val text: String, val picture: String?, val earned: Boolean = false)

private val Gold = Color(0xFFE8B652)

/** Cards that come in at the top right, below the numbers, and leave by themselves; several stand below each other. */
@Composable
fun BoxScope.Notes(notes: MutableList<Note>) {
    if (notes.isEmpty()) return
    Column(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(top = 64.dp, end = 14.dp).widthIn(max = 320.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The rest waits until there is room.
        for (n in notes.take(3)) key(n) { Card(n) { notes.remove(n) } }
    }
}

@Composable
private fun Card(n: Note, onGone: () -> Unit) {
    val here = remember { Animatable(0f) }
    LaunchedEffect(n) {
        here.animateTo(1f, tween(320, easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.15f)))
        delay(if (n.earned) 4600 else 4000)
        here.animateTo(0f, tween(280))
        onGone()
    }
    val tint = if (n.earned) Gold else Cyan
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.graphicsLayer { alpha = here.value.coerceIn(0f, 1f); translationX = (1f - here.value) * 60.dp.toPx() }
            .background(Brush.verticalGradient(listOf(Color(0xF71A2234), Color(0xF7101626))), shape).border(1.dp, tint.copy(alpha = 0.55f), shape).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (n.earned || n.picture != null) Box(Modifier.border(1.5.dp, tint.copy(alpha = 0.8f), RoundedCornerShape(10.dp)).padding(2.dp)) { WebPicture(n.picture, 44) }
        Column(Modifier.weight(1f, fill = false)) {
            if (n.earned) Text("Achievement unlocked", color = Gold, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
            Text(n.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (n.text.isNotEmpty()) Text(n.text, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}
