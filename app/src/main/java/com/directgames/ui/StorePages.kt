package com.directgames.ui

import android.annotation.SuppressLint
import com.directgames.core.Nexus
import com.directgames.core.MacImage
import com.directgames.core.Words
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.GameEntry
import com.directgames.core.Updates
import com.directgames.ports.Ports
import com.directgames.stores.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.SynchronousQueue

val StoreId.picture get() = when (this) { StoreId.STEAM -> R.drawable.store_steam; StoreId.EPIC -> R.drawable.store_epic; StoreId.GOG -> R.drawable.store_gog; StoreId.AMAZON -> R.drawable.store_amazon; StoreId.XBOX -> R.drawable.store_xbox; StoreId.EA -> R.drawable.store_ea; StoreId.UBISOFT -> R.drawable.store_ubisoft; StoreId.ROCKSTAR -> R.drawable.store_rockstar }

fun size(bytes: Long) = when { bytes >= 10L shl 30 -> "${bytes / (1L shl 30)} GB"; bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toFloat()); else -> "${maxOf(1, bytes shr 20)} MB" }

/** What [look] finds out about a storage, which can take a moment; null until then, and again when one of the [keys] changes. */
@Composable
internal fun <T : Any> looked(vararg keys: Any?, look: () -> T): T? {
    val found = remember(*keys) { mutableStateOf<T?>(null) }
    LaunchedEffect(*keys) { found.value = withContext(Dispatchers.IO) { look() } }
    return found.value
}

/** What comes over the net, what it takes on the disk, and what is then left of the [free] bytes. [need]: more that has to be free for it; [back]: what is freed at the end. */
internal fun room(net: Long?, disk: Long, free: Long?, about: Boolean = false, need: Long = disk, back: Long = 0): String = listOfNotNull(
    net?.let { Words.of("Download: {}", Words.of(size(it))) },
    Words.of("On disk: {}", Words.of(size(disk)).let { if (about) Words.of("about {}", it) else it }),
    free?.let { if (need == 0L || it > need) Words.of("{} free afterwards", Words.of(size(it - disk + back))) else Words.of("Not enough space") },
).joinToString(" · ")

@Composable
internal fun Room(net: Long?, disk: Long, free: Long?, about: Boolean = false, need: Long = disk, back: Long = 0) = Text(
    room(net, disk, free, about, need, back), Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
    color = if (free != null && need > 0 && free <= need) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
)

/** The signs on a cover: the store, SD for a game on a card, and at the other end a cloud for one that can be streamed. */
@Composable
fun Tags(game: GameEntry, cloud: Boolean, modifier: Modifier = Modifier) {
    val card = game.onCard
    if (game.origin == null && game.app == null && !card && !cloud) return
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun tag(text: String?, picture: Int?) = Box(Modifier.background(Color(0xD90B0F1A), RoundedCornerShape(7.dp)).heightIn(min = 20.dp).widthIn(min = 20.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            if (picture != null) Image(painterResource(picture), null, Modifier.size(12.dp))
            if (text != null) Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
        }
        game.origin?.let { tag(null, it.store.picture) }
        if (game.app != null) tag("ANDROID", null)
        if (card) tag("SD", null)
        if (cloud) { Spacer(Modifier.weight(1f)); tag(null, R.drawable.cloud) }
    }
}

/** It lies on a memory card. */
val GameEntry.onCard get() = exe.startsWith("/storage/") && !exe.startsWith("/storage/emulated/")

/** All stores with their accounts. */
@Composable
fun StoresPage(activity: MainActivity, onGames: (StoreId) -> Unit) {
    val scope = rememberCoroutineScope()
    var signing by remember { mutableStateOf<StoreId?>(null) }
    var open by remember { mutableStateOf<StoreId?>(null) }
    var friends by remember { mutableStateOf<StoreId?>(null) }
    var connection by remember { mutableStateOf(false) }
    var nexus by remember { mutableStateOf(false) }
    Page {
        for (s in StoreId.entries) {
            val account = Shelf.accounts[s]
            Row(
                Modifier.fillMaxWidth().choice(RoundedCornerShape(16.dp), 1.015f) { if (account == null || Shelf.problems[s]?.startsWith("Sign in") == true) signing = s else open = s }
                    .background(Color.White.copy(alpha = 0.05f)).heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Image(painterResource(s.picture), null, Modifier.size(34.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                    val line = when { account == null || !s.sells -> Shelf.problems[s].takeIf { account != null }; Shelf.reading[s] == true -> "Looking…"; Shelf.problems[s] != null -> Shelf.problems[s]; else -> (Shelf.owned[s]?.size ?: 0).let { if (it == 1) "1 game" else "$it games" } }
                    if (line != null) Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (account == null) Text("Sign in", color = Cyan, fontWeight = FontWeight.SemiBold) else Text(account, Modifier.widthIn(max = 150.dp), color = Color(0xFF34D399), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                if (s == StoreId.STEAM && account != null) Cog { connection = true }
            }
        }
        if (Nexus.full) NexusRow { nexus = true }
    }
    if (nexus) NexusAccount(activity) { nexus = false }
    friends?.let { FriendsSheet(it) { friends = null } }
    if (connection) ConnectionSheet { connection = false }
    signing?.let { s -> SignInSheet(activity, s, { signing = null }) { signing = null; scope.launch(Dispatchers.IO) { Shelf.signedIn(s) } } }
    open?.let { s ->
        Sheet(s.title, { open = null }) {
            if (s.sells) Line("Games", "${Shelf.owned[s]?.size ?: 0}") { open = null; onGames(s) }
            if (s == StoreId.STEAM || s == StoreId.GOG) Line("Friends") { open = null; friends = s }
            if (s.sells) Line("Refresh") { open = null; scope.launch(Dispatchers.IO) { Shelf.refresh(s) } }
            Line("Sign out", warn = true) { open = null; scope.launch(Dispatchers.IO) { Shelf.signOut(s) } }
        }
    }
}

/** Signing in without leaving the app: Steam in a form of ours, the others on their own page in our panel. */
@Composable
fun SignInSheet(activity: MainActivity, id: StoreId, onClose: () -> Unit, onDone: () -> Unit) {
    if (id == StoreId.STEAM) { SteamSignIn(onClose, onDone); return }
    if (id == StoreId.XBOX) { XboxSignIn(onClose, onDone); return }
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val how by produceState<JSONObject?>(null) { value = withContext(Dispatchers.IO) { runCatching { Shelf.store(id).ask("sign_in") as JSONObject }.onFailure { problem = it.message }.getOrNull() } }
    Sheet(id.title, onClose, scroll = false) {
        val h = how
        when {
            problem != null -> Text(problem!!, Modifier.padding(12.dp), color = Color.White)
            h == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            else -> {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                var over by remember { mutableStateOf(false) }
                fun look(url: String, page: String?) {
                    if (over) return
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { Shelf.store(id).ask("signed", JSONObject().put("url", url).put("page", page)) == true } }
                        if (over) return@launch
                        r.onSuccess { if (it) { over = true; onDone() } }.onFailure { over = true; problem = it.message ?: "That did not work" }
                    }
                }
                StorePage(h.getString("url"), if (h.isNull("agent")) null else h.optString("agent").ifEmpty { null }, h.optBoolean("reads"), h.optString("script").ifEmpty { "document.body ? document.body.innerText : ''" }, Modifier.fillMaxWidth().heightIn(min = 420.dp).fillMaxHeight(0.92f).clip(RoundedCornerShape(16.dp)), { busy = it }, ::look)
            }
        }
    }
}

/** The browser's name without what marks it as a part of an app: Cloudflare and Google turn those away. From Bannerlator. */
private fun plainAgent(own: String) = own.replace(Regex(" Build/[^;)]*"), "").replace("; wv)", ")").replace(" Version/4.0", "")

/** What all sign-in pages need. The size matters: with "as large as its content" a page that wants to fill the view gets no height and stays empty. */
@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
private fun WebView.browser(agent: String?) {
    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
    settings.apply {
        javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true
        userAgentString = agent ?: plainAgent(userAgentString)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) WebSettingsCompat.setRequestedWithHeaderOriginAllowList(this, emptySet())
    }
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    setBackgroundColor(0xFF121828.toInt())
    isFocusableInTouchMode = true
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun StorePage(url: String, agent: String?, reads: Boolean, script: String, modifier: Modifier, onBusy: (Boolean) -> Unit, onPage: (String, String?) -> Unit, /** A browser of its own that remembers who is signed in; others forget. */ own: String? = null, /** How many seconds a page is read for. */ times: Int = 8) = AndroidView({ context ->
    val all = FrameLayout(context)
    val apart = own?.takeIf { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
    // Whoever was signed in here before is forgotten.
    if (own == null) {
        CookieManager.getInstance().removeAllCookies(null)
        android.webkit.WebStorage.getInstance().deleteAllData()
    }
    fun page(): WebView = WebView(context).apply {
        if (apart != null) { androidx.webkit.ProfileStore.getInstance().getOrCreateProfile(apart); WebViewCompat.setProfile(this, apart) }
        browser(agent)
        // "Sign in with Google" and the like open a window of their own, which lies on top here.
        settings.setSupportMultipleWindows(true); settings.javaScriptCanOpenWindowsAutomatically = true
        webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, result: android.os.Message): Boolean {
                val top = page()
                all.addView(top)
                (result.obj as WebView.WebViewTransport).webView = top
                result.sendToTarget()
                top.requestFocus()
                return true
            }
            // Not at once: the page is still at work.
            override fun onCloseWindow(v: WebView) { if (all.childCount > 1) all.post { all.removeView(v); v.destroy() } }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { onPage(r.url.toString(), null); return r.url.scheme?.startsWith("http") != true }
            override fun onPageStarted(v: WebView, u: String, icon: android.graphics.Bitmap?) { onBusy(true); onPage(u, null) }
            override fun onPageFinished(v: WebView, u: String) {
                onBusy(false)
                // A page may still be at work when it says that it is done.
                fun read(left: Int) { if (v.url == u) v.evaluateJavascript(script) { t -> onPage(u, runCatching { org.json.JSONTokener(t).nextValue() as String }.getOrNull()); if (left > 0) v.postDelayed({ if (v.isAttachedToWindow) read(left - 1) }, 1000) } }
                if (reads) read(times)
            }
        }
    }
    all.apply { addView(page().apply { loadUrl(url); requestFocus() }) }
}, modifier, onRelease = { all -> (0 until all.childCount).map { all.getChildAt(it) as WebView }.forEach { it.stopLoading(); all.removeView(it); it.destroy() } })

/** Xbox: Microsoft's pages, which talk with the engine while they are shown. */
@Composable
private fun XboxSignIn(onClose: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<JSONObject?>(null) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var part by remember { mutableFloatStateOf(0f) }
    var problem by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val l = { s: StoreId, what: String, o: JSONObject -> if (s == StoreId.XBOX && what == "page") scope.launch { when { o.has("open") -> page = o; o.has("run") -> view?.evaluateJavascript(o.getString("run"), null); else -> page = null } }; Unit }
        Engine.listeners += l
        Engine.watch("xbox-sign-in", object : Engine.Watcher { override fun at(done: Long, total: Long) { part = if (total > 0) done.toFloat() / total else 0f }; override fun says(what: String?) { if (what == null) part = 0f } })
        onDispose { Engine.listeners -= l; Engine.watch("xbox-sign-in", null); kotlin.concurrent.thread { Engine.halt("xbox-sign-in") } }
    }
    LaunchedEffect(again) {
        problem = null; page = null
        val r = withContext(Dispatchers.IO) { runCatching { Shelf.store(StoreId.XBOX).ask("log_in", JSONObject(), "xbox-sign-in") } }
        r.onSuccess { onDone() }.onFailure { if (it !is Stopped) problem = it.message }
    }
    Sheet("Xbox", onClose, scroll = false, bottom = if (problem != null) ({ PillButton("Again", main = true) { again++ } }) else null) {
        val p = page
        when {
            problem != null -> Text(problem!!, Modifier.padding(12.dp), color = Color.White)
            p == null -> if (part > 0f) LinearProgressIndicator({ part }, Modifier.fillMaxWidth().padding(16.dp)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            else -> key(p.optLong("session")) { TalkingPage(p, Modifier.fillMaxWidth().heightIn(min = 420.dp).fillMaxHeight(0.92f).clip(RoundedCornerShape(16.dp)), { view = it }) { text -> scope.launch(Dispatchers.IO) { runCatching { Shelf.store(StoreId.XBOX).ask("page", JSONObject().put("session", p.optLong("session")).put("text", text)) } } } }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
@Composable
private fun TalkingPage(p: JSONObject, modifier: Modifier, onView: (WebView?) -> Unit, onText: (String) -> Unit) = AndroidView({ context ->
    WebView(context).apply {
        if (p.optLong("session") <= 1) CookieManager.getInstance().removeAllCookies(null)
        browser(p.optString("agent").ifEmpty { null })
        val hosts = p.getJSONArray("hosts").let { a -> (0 until a.length()).map { a.getString(it) } }
        val from = hosts.map { "https://$it" }.toSet()
        WebViewCompat.addWebMessageListener(this, "dg", from) { _, message, _, main, _ -> if (main) message.data?.let(onText) }
        WebViewCompat.addDocumentStartJavaScript(this, p.getString("script"), from)
        webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.isForMainFrame && (r.url.scheme != "https" || r.url.host !in hosts) }
        val headers = p.optJSONObject("headers")
        loadUrl(p.getString("open"), headers?.keys()?.asSequence()?.associateWith { headers.optString(it) }.orEmpty())
        requestFocus()
        onView(this)
    }
}, modifier, onRelease = { onView(null); it.stopLoading(); it.destroy() })

/** Steam: a code for its phone app, or name and password. */
@Composable
private fun SteamSignIn(onClose: () -> Unit, onDone: () -> Unit) {
    val steam = Shelf.store(StoreId.STEAM)
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var guard by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        val l = { s: StoreId, what: String, data: JSONObject -> if (s == StoreId.STEAM) when (what) { "guard" -> { guard = data.optString("kind"); typed = data.optBoolean("typed"); if (data.optBoolean("again")) problem = "That code was wrong" }; "qr" -> picture = data.optString("url") } }
        Engine.listeners += l
        onDispose { Engine.listeners -= l; Engine.halt("steam-code"); Engine.halt("steam-name") }
    }
    LaunchedEffect(tab, again) {
        problem = null
        if (tab != 0) { withContext(Dispatchers.IO) { Engine.halt("steam-code") }; return@LaunchedEffect }
        picture = null
        val r = withContext(Dispatchers.IO) { runCatching { steam.ask("qr", JSONObject(), "steam-code") } }
        r.onSuccess { onDone() }.onFailure { if (it !is Stopped) problem = it.message }
    }
    fun send() {
        if (busy || name.isBlank() || password.isEmpty()) return
        busy = true; problem = null; guard = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { steam.ask("login", JSONObject().put("name", name.trim()).put("password", password), "steam-name") } }
            busy = false; guard = null
            r.onSuccess { onDone() }.onFailure { if (it !is Stopped) problem = it.message }
        }
    }
    fun answer() { val c = code.trim(); code = ""; guard = "sent"; typed = false; problem = null; scope.launch(Dispatchers.IO) { runCatching { steam.ask("guard", JSONObject().put("code", c)) } } }

    Sheet("Steam", onClose, tabs = listOf("Code", "Password"), tab = tab, onTab = { tab = it }, bottom = when {
        tab == 1 && (guard == "mail" || guard == "phone" || typed && guard == "app") -> ({ PillButton("Go on", main = true) { answer() } })
        tab == 1 && !busy -> ({ PillButton("Sign in", main = true) { send() } })
        problem != null -> ({ PillButton("Again", main = true) { again++ } })
        else -> null
    }) {
        @Composable fun field(value: String, label: String, secret: Boolean, last: Boolean, change: (String) -> Unit, done: () -> Unit) = OutlinedTextField(
            value, change, Modifier.fillMaxWidth().padding(horizontal = 6.dp), label = { Text(label) }, singleLine = true, visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii, imeAction = if (last) ImeAction.Done else ImeAction.Next), keyboardActions = KeyboardActions(onDone = { done() }),
        )
        if (tab == 0) {
            val rows by produceState<String?>(null, picture) { value = picture?.let { withContext(Dispatchers.IO) { Engine.code(it) } } }
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { rows?.let { Code(it) } ?: CircularProgressIndicator(Modifier.padding(70.dp)) }
            Text("Scan this with the Steam app", Modifier.fillMaxWidth(), color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        } else when (guard) {
            "phone" -> field(code, "Code from the Steam app", false, true, { code = it.uppercase() }) { answer() }
            "mail" -> field(code, "Code from Steam's e-mail", false, true, { code = it.uppercase() }) { answer() }
            "app" -> { Text("Confirm in the Steam app", Modifier.padding(12.dp), color = Color.White); if (typed) field(code, "Or its code", false, true, { code = it.uppercase() }) { answer() } }
            "sent" -> {}
            else -> { field(name, "Account name", false, false, { name = it }) {}; field(password, "Password", true, true, { password = it }) { send() } }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp))
        problem?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
    }
}

/** A QR code from rows of 0 and 1. */
@Composable
private fun Code(rows: String) {
    val picture = remember(rows) {
        val l = rows.split('\n')
        val n = l.size + 4
        android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.WHITE)
            l.forEachIndexed { y, r -> r.forEachIndexed { x, c -> if (c == '1') setPixel(x + 2, y + 2, 0xFF0B0F1A.toInt()) } }
        }.asImageBitmap()
    }
    Image(picture, "QR code", Modifier.size(210.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
}

/** Where, in which language and with which extras a game is installed. */
@Composable
fun InstallSheet(wanted: Owned, onClose: () -> Unit) {
    var mac by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<String?>(null) }
    val game = remember(mac, release) { (if (mac) wanted.forMac() else wanted).on(release) }
    val releases by produceState(emptyList<Store.Release>(), mac) { value = withContext(Dispatchers.IO) { runCatching { Shelf.store(wanted.store).releases(if (mac) wanted.forMac() else wanted) }.onFailure { android.util.Log.w("DirectGames", "releases", it) }.getOrDefault(emptyList()) } }
    // Only offered when that version is known to run here.
    val both by produceState<String?>(null) { value = withContext(Dispatchers.IO) { runCatching { com.directgames.core.Details.mac(wanted) }.onFailure { android.util.Log.w("DirectGames", "mac version", it) }.getOrNull() } }
    val context = LocalContext.current
    val places = remember { storages(context) }
    var place by remember { mutableStateOf(places.maxByOrNull { Downloads.free(it.dir) } ?: places.first()) }
    var language by remember { mutableStateOf<String?>(null) }
    var extras by remember { mutableStateOf<Set<String>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableIntStateOf(0) }
    val offer by produceState<Pair<Any, Offer>?>(null, language, again, mac, release) {
        problem = null
        value = withContext(Dispatchers.IO) { runCatching { com.directgames.core.Details.offer(game, language) }.onFailure { problem = it.message ?: "No connection" }.getOrNull() }?.let { Triple(mac, language, release) to it } ?: value
    }
    val o = offer?.second
    // While another version or language is asked for, the numbers are still those of the one before.
    val now = offer?.first == Triple(mac, language, release)
    LaunchedEffect(o) { if (language == null && o != null) o.own()?.takeIf { l -> o.languages.none { it.on && it.id == l } }?.let { language = it } }
    val chosen = extras ?: o?.extras?.filter { it.on }?.map { it.id }?.toSet().orEmpty()
    val bytes = o?.disk(chosen) ?: 0
    val free = remember(place) { Downloads.free(place.dir) }
    val fits = bytes < free
    Sheet(game.title, onClose, part = o != null, bottom = {
        // Also when an offer is there: that of the language or version before.
        if (problem != null) PillButton("Again", main = true) { again++ }
        else if (o != null) {
            Text(if (!now) "" else Words.of(size(bytes)) + if (fits) "" else Words.of(", not enough space"), Modifier.weight(1f).padding(start = 8.dp).align(Alignment.CenterVertically), color = if (fits) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            PillButton("Install", main = true, enabled = fits && now) { Downloads.add(Downloads.Item(game, Downloads.folder(place.dir, game.title), language ?: o.languages.firstOrNull { it.on }?.id, chosen.toList(), update = false)); onClose() }
        }
    }) {
        when {
            problem != null -> Text(problem!!, Modifier.padding(12.dp), color = Color.White)
            o == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            else -> {
                both?.let { k -> Pick("Version", listOf(Option("Windows", false), Option(com.directgames.core.Details.macName(k), true)), mac) { mac = it; extras = null; release = null } }
                if (releases.size > 1) ReleasePick(releases, release) { release = it; extras = null }
                Pick("Where", places.map { Option(it.name, it, Words.of("{} free", Words.of(size(Downloads.free(it.dir))))) }, place) { place = it }
                if (now) Room(o.net(chosen), bytes, free)
                if (o.languages.size > 1) Pick("Language", o.languages.map { Option(it.name, it.id) }, language ?: o.languages.firstOrNull { it.on }?.id ?: o.languages[0].id) { language = it }
                if (o.extras.isNotEmpty()) PickSome("Extras", o.extras.map { Option(it.name, it.id, size(it.bytes)) }, chosen) { x -> extras = if (x in chosen) chosen - x else chosen + x }
            }
        }
    }
}

/** The small bar on every page while something is loading. */
@Composable
fun DownloadPill(modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val i = Downloads.current
    val j = Ports.current.takeIf { i == null }
    val m = MacImage.current.takeIf { i == null && j == null }
    // Nothing moves: what is waiting or has stopped.
    val still = if (i == null && j == null && m == null) Downloads.items.firstOrNull() ?: Ports.jobs.firstOrNull() ?: MacImage.jobs.firstOrNull() ?: return else null
    val part = i?.part ?: j?.part ?: m?.part ?: (still as? Downloads.Item)?.part ?: (still as? Ports.Job)?.part ?: (still as? MacImage)?.part ?: 0f
    val says = when {
        (still as? Downloads.Item)?.state == Downloads.State.FAILED || (still as? MacImage)?.state == MacImage.State.FAILED -> "Download stopped"
        (still as? Downloads.Item)?.state == Downloads.State.PAUSED || (still as? MacImage)?.state == MacImage.State.PAUSED -> "Paused"
        else -> "${(part * 100).toInt()} %"
    }
    Row(
        modifier.choice(RoundedCornerShape(20.dp), onClick = onOpen).glass(RoundedCornerShape(20.dp)).padding(horizontal = 14.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(says, color = Color.White, style = MaterialTheme.typography.labelLarge)
        LinearProgressIndicator({ part }, Modifier.width(72.dp).height(5.dp), gapSize = 0.dp, drawStopIndicator = {})
    }
}

/** The download list. */
@Composable
fun DownloadsSheet(onUpdate: () -> Unit, onClose: () -> Unit) {
    var task by remember { mutableStateOf<Ports.Job?>(null) }
    task?.let { j -> Sheet(j.title, { task = null }) { Line("Stop", warn = true) { Ports.stop(j); task = null } }; return }
    var image by remember { mutableStateOf<MacImage?>(null) }
    image?.takeIf { it in MacImage.jobs }?.let { m -> Sheet(m.title, { image = null }) { ImageChoices(m) { image = null } }; return }
    var open by remember { mutableStateOf<Downloads.Item?>(null) }
    open?.let { i ->
        Sheet(i.game.title, { open = null }) {
            when (i.state) {
                Downloads.State.LOADING, Downloads.State.WAITING -> Line("Pause") { Downloads.pause(i); open = null }
                else -> Line("Go on") { Downloads.resume(i); open = null }
            }
            if (Downloads.items.indexOf(i) > 0) Line("Load first") { Downloads.first(i); open = null }
            Line(if (Downloads.part(i)) "Stop and delete" else "Take off the list", warn = true) { Downloads.remove(i); open = null }
        }
        return
    }
    Sheet("Downloads", onClose) {
        if (Downloads.items.isEmpty() && !Updates.shown && Ports.jobs.isEmpty() && MacImage.jobs.isEmpty()) Text("Nothing is loading", Modifier.padding(12.dp), color = Color.White)
        UpdateRow(onUpdate)
        for (j in Ports.jobs) PortRow(j) { task = j }
        for (m in MacImage.jobs) LoadRow({ Drawn(R.drawable.program, 18) }, m.title, if (m.total > 0 || m.state == MacImage.State.LOADING) m.part else null, imageSays(m), m.state == MacImage.State.FAILED, percent = m.total > 0) { image = m }
        for (i in Downloads.items) {
            // Everything has arrived, but a slow card may take minutes to write down what is waiting.
            var still by remember(i.id) { mutableStateOf(false) }
            LaunchedEffect(i.done) { still = false; delay(3000); still = true }
            val line = i.says ?: when (i.state) {
                Downloads.State.LOADING -> if (still && i.part > 0.95f) (if (i.folder.path.startsWith("/storage/emulated")) "Finishing" else "Writing to the SD card") else if (i.speed > 0) "${"%.1f".format(i.speed / 1e6)} MB/s" + (i.minutes?.let { if (it < 60) " · $it min" else " · ${it / 60} h ${it % 60} min" } ?: "") else "Starting"
                Downloads.State.WAITING -> "Waiting"; Downloads.State.PAUSED -> "Paused"; else -> ""
            }
            LoadRow({ Image(painterResource(i.game.store.picture), null, Modifier.size(18.dp)) }, i.game.title, if (i.total > 0 || i.state == Downloads.State.LOADING) i.part else null,
                line + if (i.total > 0 && i.says == null) " · " + Words.of("{} of {}", Words.of(size(i.done)), Words.of(size(i.total))) else "", i.state == Downloads.State.FAILED, percent = i.total > 0) { open = i }
        }
    }
}

/** What can be done with a game that is being unpacked. */
@Composable
private fun ImageChoices(m: MacImage, onClose: () -> Unit) {
    when (m.state) {
        MacImage.State.LOADING, MacImage.State.WAITING -> Line("Pause") { m.pause(); onClose() }
        MacImage.State.PAUSED -> Line("Go on") { m.resume(); onClose() }
        MacImage.State.FAILED -> {}
    }
    Line("Stop and delete", warn = true) { m.remove(); onClose() }
}

internal fun imageSays(m: MacImage): String = m.problem?.let { Words.of(it) } ?: when (m.state) {
    MacImage.State.WAITING -> Words.of("Waiting"); MacImage.State.PAUSED -> Words.of("Paused"); MacImage.State.FAILED -> ""
    MacImage.State.LOADING -> if (m.speed > 0) "${"%.1f".format(m.speed / 1e6)} MB/s" else Words.of("Starting")
} + if (m.total > 0) " · " + Words.of("{} of {}", Words.of(size(m.done)), Words.of(size(m.total))) else ""

/** One thing that is loading: its name, how far it is and what it does. */
@Composable
internal fun LoadRow(sign: @Composable () -> Unit, title: String, part: Float?, line: String, wrong: Boolean, onClick: () -> Unit) = LoadRow(sign, title, part, line, wrong, true, onClick)

@Composable
internal fun LoadRow(sign: @Composable () -> Unit, title: String, part: Float?, line: String, wrong: Boolean, percent: Boolean, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().choice(RoundedCornerShape(14.dp), 1.015f, onClick = onClick).background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        sign()
        Text(title, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (percent && part != null) "${(part * 100).toInt()} %" else "", color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
    if (part != null) LinearProgressIndicator({ part }, Modifier.fillMaxWidth().height(5.dp), gapSize = 0.dp, drawStopIndicator = {})
    Text(line, color = if (wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2)
}

/** What a store offers for one of its installed games. */
@Composable
fun StoreLines(activity: MainActivity, game: GameEntry, onClose: () -> Unit, set: (Map<String, String>) -> Unit) {
    val scope = rememberCoroutineScope()
    val o = game.origin ?: return
    fun on(name: String, usual: Boolean) = o.options[name]?.let { it == "on" } ?: usual
    fun flip(name: String, usual: Boolean) = set(o.options + (name to if (on(name, usual)) "off" else "on"))
    var steam by remember { mutableStateOf<SteamPlace?>(null) }
    steam?.let { p -> Sheet(game.name, { steam = null }) { SteamLines(o.app, p) } }
    if (game.mac) {
        // The rest is about Windows.
        if (o.store == StoreId.STEAM) { Line("Start offline", onOff(on("offline", false))) { flip("offline", false) }; Line("Achievements") { steam = SteamPlace("achievements") }; Line("Guides") { steam = SteamPlace("guides") } }
        if (o.store == StoreId.EPIC) Line("Epic sign-in (EOS)", onOff(on("eos", true))) { flip("eos", true) }
        if (o.store == StoreId.GOG) Line("Achievements") { steam = SteamPlace("achievements", StoreId.GOG) }
    } else when (o.store) {
        StoreId.STEAM -> {
            val rockstar = Rockstar.on(game)
            if (rockstar) Pick("Start with", listOf(Option("Ask", "")) + Rockstar.ways.map { Option(it.second, it.first) }, Rockstar.way(o)) { set(o.options - "offline" + ("start" to it)) }
            else Pick("Start with", listOf(Option("Ask", ""), Option("SteamLite", "lite"), Option("Goldberg", "goldberg"), Option("Game .exe", "exe")), o.options["start"] ?: "") { set(o.options + ("start" to it)) }
            // Rockstar's sign-in needs a connection at every start.
            if (!rockstar && (o.options["start"].isNullOrEmpty() || o.options["start"] == "lite")) OfflineLine(activity, game, on("offline", false)) { flip("offline", false) }
            Pick("Steam Input", listOf(Option("Automatic", ""), Option("On", "on"), Option("Off", "off")), o.options["input"] ?: "") { set(o.options + ("input" to it)) }
            Pick("Goldberg", listOf(Option("Regular", "regular"), Option("Experimental", "experimental"), Option("ColdClient", "coldclient")), o.options["goldberg"] ?: "regular") { set(o.options + ("goldberg" to it)) }
            Line("Achievements") { steam = SteamPlace("achievements") }
            Line("Guides") { steam = SteamPlace("guides") }
        }
        StoreId.EPIC -> {
            Line("Epic sign-in (EOS)", onOff(on("eos", true))) { flip("eos", true) }
            if (on("eos", true)) {
                Line("Ownership token", onOff(on("ovt", false))) { flip("ovt", false) }
                Line("Start offline", onOff(on("offline", false))) { flip("offline", false) }
            }
        }
        StoreId.GOG -> {
            Line("GOG online", onOff(on("online", true))) { flip("online", true) }
            Line("Achievements") { steam = SteamPlace("achievements", StoreId.GOG) }
        }
        else -> {}
    }
    // Other things to start that came with the game: settings, a map editor.
    val programs = remember(o.options["programs"]) { Launch.programs(o) }
    if (programs.isNotEmpty()) Pick("Program", listOf(Option("Game", "")) + programs.map { Option(it.name, it.name) }, o.options["program"] ?: "") { set(o.options + ("program" to it)) }
    // Xbox games bring their saves to the cloud themselves.
    if (o.store == StoreId.XBOX) Line("Cloud saves", onOff(on("saves", false))) { flip("saves", false) }
    else if (o.store != StoreId.AMAZON) Line("Cloud saves", onOff(on("cloud", true))) { flip("cloud", true) }
    val owned = Shelf.find(game)
    fun load(what: Owned? = owned) {
        if (what == null) { Toast.makeText(activity, "Sign in to ${o.store.title} first", Toast.LENGTH_LONG).show(); return }
        Downloads.add(Downloads.Item(what, java.io.File(o.options["place"] ?: return), o.options["language"], o.options["extras"]?.split('\n').orEmpty(), update = true)); onClose()
    }
    val releases by produceState(emptyList<Store.Release>(), game.id) { if (owned != null && o.options["place"] != null) value = withContext(Dispatchers.IO) { runCatching { Shelf.store(o.store).releases(owned) }.onFailure { android.util.Log.w("DirectGames", "releases", it) }.getOrDefault(emptyList()) } }
    if (owned != null && (releases.size > 1 || owned.release != null && releases.isNotEmpty())) ReleasePick(releases, owned.release) { r ->
        // An older release may not read what a newer one has saved.
        if (r != owned.release) scope.launch { withContext(Dispatchers.IO) { runCatching { com.directgames.core.Saves.backUp(game, automatic = false) }.onFailure { android.util.Log.w("DirectGames", "backup", it) } }; load(owned.on(r)) }
    }
    var newest by remember { mutableStateOf<String?>(null) }
    Line("Update", newest) {
        if (owned == null) load() else { newest = "Looking…"; scope.launch {
            val v = withContext(Dispatchers.IO) { runCatching { Shelf.store(o.store).newest(owned) } }
            v.onFailure { newest = it.message }.onSuccess { if (it == null || it == o.version) newest = "Newest" else load() }
        } }
    }
    Line("Check files") { load() }
}

/** Older releases of a game and tests of the next one, as its developer has put them up. */
@Composable
private fun ReleasePick(all: List<Store.Release>, now: String?, onPick: (String?) -> Unit) =
    Pick("Release", all.map { Option(it.name ?: "Newest", it.name, it.description.take(40).ifEmpty { null }) }, now, value = now ?: "Newest", onPick = onPick)

/** Steam's own offline mode. Its client must have been signed in with this game once; until then a tap says so. */
@Composable
private fun OfflineLine(activity: MainActivity, game: GameEntry, on: Boolean, flip: () -> Unit) {
    val ready by produceState<Boolean?>(null, game.id) { value = withContext(Dispatchers.IO) { runCatching { Shelf.store(StoreId.STEAM).ask("offline", Launch.args(game)) == true }.getOrDefault(false) } }
    Line("Start offline", onOff(on && ready != false)) { if (on || ready == true) flip() else if (ready == false) Toast.makeText(activity, Words.of("Start this game online once first. After that it can also start offline"), Toast.LENGTH_LONG).show() }
}

/** Before the first game with Easy Anti-Cheat: what is fetched for it, and whose risk it is. */
@Composable
fun GuardSheet(game: GameEntry, onClose: () -> Unit, onStart: () -> Unit) {
    val guard = com.directgames.core.EasyAntiCheat
    val signed = StoreId.STEAM in Shelf.accounts
    // There is nothing to choose above the buttons, so the controller begins on them.
    val go = remember { FocusRequester() }
    Sheet(game.name, onClose, bottom = {
        PillButton("Cancel", focus = go.takeIf { !signed }) { onClose() }
        PillButton(if (guard.here) "Start" else "Download", main = true, enabled = signed, focus = go.takeIf { signed }) { guard.agreed(); onStart() }
    }) {
        FocusFirst(go, game.id)
        val color = androidx.compose.ui.graphics.Color.White
        Text("Easy Anti-Cheat", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = color, fontWeight = FontWeight.Bold)
        if (!guard.here) Text(Words.of("This game needs a download once: {}", Words.of(size(guard.SIZE))), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = color)
        Text("Playing online here is at your own risk.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = color)
        if (!signed) Text(Words.of("Sign in to {} first", "Steam"), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error)
    }
}

/** A Steam game asks once how it should start. */
@Composable
fun StartSheet(activity: MainActivity, game: GameEntry, onClose: () -> Unit, onStart: (String, Boolean, Boolean?) -> Unit) {
    val rockstar = remember { Rockstar.on(game) }
    // These ask for what is played today, so the answer is not kept by itself.
    val splits = remember { com.directgames.core.BattlEye.splits(game) }
    var how by remember { mutableStateOf(if (rockstar) Rockstar.way(game.origin!!).ifEmpty { "lite" } else "lite") }
    var keep by remember { mutableStateOf(!splits) }
    var offline by remember { mutableStateOf(!rockstar && game.origin?.options?.get("offline") == "on") }
    val guarded = remember { com.directgames.core.BattlEye.there(game) }
    var battleye by remember { mutableStateOf(com.directgames.core.BattlEye.on(game)) }
    fun start() {
        if (guarded && (keep || !splits)) com.directgames.core.Library.change(game.id) { it.copy(battleye = battleye) }
        if (keep) com.directgames.core.Library.change(game.id) { g -> g.copy(origin = g.origin?.copy(options = g.origin.options + ("start" to how) + ("offline" to if (offline) "on" else "off"))) }
        onStart(how, offline, battleye.takeIf { guarded })
    }
    Sheet(game.name, onClose, bottom = { PillButton("Start", main = true) { start() } }) {
        if (splits) {
            val (story, online) = com.directgames.core.BattlEye.modes.map { it.second }
            for ((id, name) in Rockstar.ways) Line(story, name, chosen = !battleye && how == id) { battleye = false; how = id }
            Line(online, "Steam", chosen = battleye) { battleye = true }
        } else if (rockstar) for ((id, name) in Rockstar.ways) Line(name, chosen = how == id) { how = id }
        else for ((id, name, note) in listOf(Triple("lite", "SteamLite", "Online"), Triple("goldberg", "Goldberg", "Offline"), Triple("exe", "Game .exe", "Without Steam"))) Line(name, if (id == "lite" && offline) "Offline" else note, chosen = how == id) { how = id }
        if (how == "lite" && !rockstar) OfflineLine(activity, game, offline) { offline = !offline }
        if (guarded && !splits) Line("BattlEye", onOff(battleye)) { battleye = !battleye }
        Line("Remember", onOff(keep)) { keep = !keep }
    }
}
