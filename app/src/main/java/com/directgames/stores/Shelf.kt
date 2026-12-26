package com.directgames.stores

import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.directgames.core.GameEntry
import com.directgames.core.Paths
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** What the accounts own, kept on the phone so that the library is there at once and without a connection. */
object Shelf {
    val stores = StoreId.entries.map { Store(it) }
    fun store(id: StoreId) = stores[id.ordinal]

    /** Who is signed in where; read off the main thread once, then kept up to date. */
    val accounts = mutableStateMapOf<StoreId, String>()
    val owned = mutableStateMapOf<StoreId, List<Owned>>()
    /** The stores being read at the moment, and what went wrong last. */
    val reading = mutableStateMapOf<StoreId, Boolean>()
    val problems = mutableStateMapOf<StoreId, String>()
    /** Goes up when a picture has arrived. */
    var pictures by mutableIntStateOf(0); private set
    private var opened by mutableStateOf(false)

    private fun file(id: StoreId) = File(Paths.files, "stores/${id.name.lowercase()}-games.json")

    /** Reads what is known; quick. Off the main thread. */
    @Synchronized fun open() {
        if (opened) return
        for (s in stores) {
            // For tests: a sign-in put here from outside (which only the owner's root can do) is sealed and removed.
            File(Paths.files, "stores/${s.id.name.lowercase()}.bring").takeIf { it.isFile }?.let { f -> runCatching { Vault(s.id.name.lowercase()).write(JSONObject(f.readText())) }; f.delete() }
            // Without a kept sign-in the engine need not even be loaded.
            if (!File(Paths.files, "stores/${s.id.name.lowercase()}.vault").isFile) continue
            s.account?.let { accounts[s.id] = it }
            owned[s.id] = runCatching { JSONArray(file(s.id).readText()).objects().map { Owned(s.id, it) } }.getOrDefault(emptyList())
        }
        opened = true
    }

    /** The lists are from an earlier day. */
    val old get() = stores.any { it.id in accounts && System.currentTimeMillis() - file(it.id).lastModified() > 6 * 3600_000L } ||
        // From before the app knew of streaming.
        owned[StoreId.XBOX]?.let { l -> l.isNotEmpty() && l.none { it.json.optJSONObject("data")?.has("cloud") == true } } == true

    /** For pictures: a few at a time. */
    val few = Dispatchers.IO.limitedParallelism(5)

    /** Asks the stores anew. Off the main thread. */
    fun refresh(only: StoreId? = null) {
        for (s in stores) if ((only == null || s.id == only) && s.id in accounts) {
            reading[s.id] = true
            try {
                val list = s.owned().sortedBy { it.title.lowercase() }
                file(s.id).apply { parentFile!!.mkdirs() }.writeText(JSONArray(list.map { it.json }).toString())
                owned[s.id] = list
                problems.remove(s.id)
            } catch (e: SignedOut) { problems[s.id] = e.message ?: "" }
            catch (e: Exception) { problems[s.id] = e.message ?: "No connection" }
            finally { reading.remove(s.id) }
        }
    }

    fun signedIn(id: StoreId) { store(id).account?.let { accounts[id] = it }; refresh(id) }

    fun signOut(id: StoreId) {
        runCatching { store(id).signOut() }
        accounts.remove(id); owned.remove(id); problems.remove(id)
        file(id).delete()
    }

    /** The name a store's game has in the library, installed or not, so that its pictures stay with it. */
    fun id(o: Owned) = "own-${o.store.name.lowercase()}-" + o.app.replace(Regex("[^A-Za-z0-9._-]"), "_")

    /** A game that is not installed, as the shelf shows it. */
    fun entry(o: Owned) = GameEntry(id(o), o.title, "", steam = o.steam, origin = Origin(o.store, o.app))

    fun find(game: GameEntry): Owned? = game.origin?.let { g -> owned[g.store]?.firstOrNull { it.app == g.app } }

    // ---- Steam's connection

    /** "online", "offline", "connecting" or "game" (Steam's own client has the account); null: not signed in. */
    var steam by mutableStateOf<String?>(null); private set

    private var fixed = false
    internal fun pretend(state: String) { steam = state; fixed = true }

    /** Off the main thread. */
    fun connect() {
        if (fixed) return
        if (StoreId.STEAM !in accounts) { steam = null; return }
        val s = store(StoreId.STEAM)
        val now = runCatching { s.ask("status") as? String }.getOrNull()
        if (now != "offline") { steam = now; return }
        steam = "connecting"
        steam = runCatching { s.ask("connect") as? String }.getOrNull() ?: "offline"
    }

    // ---- pictures

    private val tried = ConcurrentHashMap.newKeySet<String>()

    /** Fetches the store's own pictures of [game], the large ones only when [all]. Off the main thread. */
    fun fetch(game: GameEntry, all: Boolean) {
        val o = find(game) ?: return
        for ((url, to) in listOf(o.cover to game.cover) + if (all) listOf(o.wide to game.art, o.logo to game.logo) else emptyList()) {
            if (url == null || to.isFile || !tried.add(url)) continue
            runCatching {
                val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 20_000 }
                if (c.responseCode != 200) return@runCatching
                Paths.covers.mkdirs()
                val next = File(to.path + ".new")
                c.inputStream.use { i -> next.outputStream().use { i.copyTo(it) } }
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(next.path, it) }
                if (size.outWidth > 0 && next.renameTo(to)) pictures++ else next.delete()
            }.onFailure { tried.remove(url) }
        }
    }
}
