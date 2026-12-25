package com.directgames.stores

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.directgames.core.GameEntry
import com.directgames.core.Library
import com.directgames.core.Paths
import com.directgames.core.Wipe
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** The one download list for the games of all stores: one game at a time, in order; it outlives the app. */
object Downloads {
    enum class State { WAITING, LOADING, PAUSED, FAILED, DONE }

    class Item(val game: Owned, val folder: File, val language: String?, val extras: List<String>, /** An update or a repair of what is installed. */ val update: Boolean) {
        val id = Shelf.id(game)
        var state by mutableStateOf(State.WAITING)
        var done by mutableLongStateOf(0); internal set
        var total by mutableLongStateOf(0); internal set
        /** Bytes a second over the last seconds. */
        var speed by mutableLongStateOf(0); internal set
        /** "Checking files", or what went wrong. */
        var says by mutableStateOf<String?>(null); internal set
        val part get() = if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
        /** Minutes that are left at this speed, null while unknown. */
        val minutes get() = if (speed > 0 && total > done) ((total - done) / speed / 60).toInt() + 1 else null

        fun toJson() = JSONObject().put("store", game.store.name).put("game", game.json).put("folder", folder.path).put("language", language).put("extras", JSONArray(extras)).put("update", update)
            .put("state", if (state == State.LOADING) State.WAITING.name else state.name).put("done", done).put("total", total)
    }

    val items = mutableStateListOf<Item>()
    val current get() = items.firstOrNull { it.state == State.LOADING }
    val busy get() = items.any { it.state == State.LOADING || it.state == State.WAITING }
    /** Told on finishing, with the library's new entry. */
    var finished: ((GameEntry) -> Unit)? = null

    private val file get() = File(Paths.files, "stores/downloads.json")
    private var worker: Thread? = null
    private lateinit var app: Context

    @Synchronized fun open(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        items += runCatching { JSONArray(file.readText()).objects().mapNotNull { o ->
            val store = StoreId.of(o.optString("store")) ?: return@mapNotNull null
            Item(Owned(store, o.getJSONObject("game")), File(o.getString("folder")), if (o.isNull("language")) null else o.optString("language").ifEmpty { null }, o.optJSONArray("extras").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) } }, o.optBoolean("update")).apply {
                // What was loading when the app went away waits for the user's word.
                state = State.valueOf(o.getString("state")).let { if (it == State.WAITING) State.PAUSED else it }
                done = o.optLong("done"); total = o.optLong("total")
            }
        } }.getOrDefault(emptyList()).filter { it.state != State.DONE }
        if (going.isFile) thread(name = "going", priority = Thread.MIN_PRIORITY) { goOn() }
    }

    @Synchronized private fun save() { runCatching { file.apply { parentFile!!.mkdirs() }.writeText(JSONArray(items.filter { it.state != State.DONE }.map { it.toJson() }).toString()) } }

    fun add(item: Item) {
        items.firstOrNull { it.id == item.id }?.let { old -> if (old.state == State.LOADING) return; items.remove(old) }
        items += item
        save(); start()
    }

    fun pause(i: Item) { if (i.state == State.LOADING) { i.says = "Stopping"; thread { Engine.halt(i.id) } } else if (i.state == State.WAITING) { i.state = State.PAUSED; save() } }
    fun resume(i: Item) { if (i.state == State.PAUSED || i.state == State.FAILED) { i.state = State.WAITING; i.says = null; save(); start() } }
    /** Takes it off the list, and what is loaded of a game that is not installed goes, too. */
    fun remove(i: Item) {
        items.remove(i); save()
        thread(name = "take off") {
            if (at === i) { Engine.halt(i.id); while (at === i) Thread.sleep(100) }
            if (part(i)) wipe(i.folder)
        }
    }
    @Volatile private var at: Item? = null

    /** Folders that are being deleted, noted so that an interrupted deletion goes on at the next start. */
    private val going get() = File(Paths.files, "stores/going.txt")
    @Synchronized private fun going(how: (List<String>) -> List<String>) = how(going.takeIf { it.isFile }?.readLines().orEmpty().filter { it.isNotEmpty() }).also { l -> if (l.isEmpty()) going.delete() else going.apply { parentFile!!.mkdirs() }.writeText(l.joinToString("\n")) }

    /** Deletes a game folder this list has made. Takes a while. */
    fun wipe(folder: File) {
        require(ours(folder))
        going { it - folder.path + folder.path }
        Wipe.folder(folder, folder.parentFile!!)
        going { it - folder.path }
    }

    private fun goOn() {
        for (p in going { it }) File(p).let { d ->
            // What was installed there again meanwhile stays.
            if (ours(d) && Library.load().none { within(it, d) } && items.none { it.folder == d }) runCatching { wipe(d) } else going { it - p }
        }
    }

    /** Whether [i]'s folder holds nothing but an unfinished download. */
    fun part(i: Item) = !i.update && ours(i.folder) && i.folder.isDirectory && Library.load().none { it.id == i.id || within(it, i.folder) } && items.none { it !== i && it.folder == i.folder }
    private fun within(g: GameEntry, dir: File) = g.exe.startsWith(dir.path + "/")
    private fun ours(dir: File) = dir.parentFile?.path?.endsWith("/DirectGames/Games") == true && dir.name.isNotEmpty() && dir.name != ".."
    fun first(i: Item) { val at = items.indexOf(i); if (at > 0) { items.removeAt(at); items.add(0, i); save() } }

    fun folder(volume: File, title: String) = File(volume, "DirectGames/Games/" + title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "").replace(Regex("\\s+"), " ").trim(' ', '.').ifEmpty { "Game" })

    /** The folder of an installed game that this list has made, and nothing else. */
    fun ours(game: GameEntry): File? = game.origin?.options?.get("place")?.let { File(it) }?.takeIf { d -> ours(d) && d.isDirectory && Library.load().none { it.id != game.id && within(it, d) } }

    @Synchronized private fun start() {
        if (worker?.isAlive == true) return
        app.startForegroundService(Intent(app, LoadService::class.java))
        worker = thread(name = "downloads") {
            while (true) { load(items.firstOrNull { it.state == State.WAITING } ?: break) }
            // Android wants a service to be up before it is stopped, also when there was next to nothing to load.
            Thread.sleep(1500)
            if (!com.directgames.core.Updates.loading) app.stopService(Intent(app, LoadService::class.java))
            synchronized(this) { worker = null }
            if (items.any { it.state == State.WAITING }) start()
        }
    }

    private fun load(i: Item) {
        at = i
        i.state = State.LOADING; i.says = null; i.speed = 0
        save()
        // The speed is what the last seconds brought, so it neither jumps nor lags for long.
        val seen = ArrayDeque<Pair<Long, Long>>()
        Engine.watch(i.id, object : Engine.Watcher {
            override fun at(done: Long, total: Long) {
                val now = SystemClock.elapsedRealtime()
                synchronized(seen) {
                    if (seen.isEmpty() || now - seen.last().first >= 250) { seen.addLast(now to done); while (seen.size > 2 && now - seen.first().first > 6000) seen.removeFirst() }
                    val (t, b) = seen.first()
                    if (now - t > 900) i.speed = ((done - b).coerceAtLeast(0) * 1000 / (now - t))
                }
                i.done = done; i.total = total
            }
            override fun says(what: String?) { i.says = what }
        })
        try {
            // Its old files may still be on their way out.
            while (i.folder.path in going { it }) { i.says = "Deleting old files"; Thread.sleep(300) }
            i.says = null
            i.folder.mkdirs()
            val r = Shelf.store(i.game.store).install(i.game, i.folder, i.language, i.extras, i.id)
            finish(i, r)
            i.state = State.DONE
            items.remove(i)
        } catch (e: Stopped) { if (i in items) { i.state = State.PAUSED; i.says = null } }
        catch (e: Exception) { i.state = State.FAILED; i.says = e.message ?: "That did not work" }
        finally { Engine.watch(i.id, null); i.speed = 0; save(); at = null }
    }

    private fun finish(i: Item, r: JSONObject) {
        val options = r.optJSONObject("options")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty()
        val exe = r.optString("exe").takeIf { it.isNotEmpty() && it != "null" }?.let { File(i.folder, it) } ?: com.directgames.core.GameFinder.find(i.folder).firstOrNull()?.exe ?: throw StoreProblem("The game is loaded, but its program was not found")
        val old = Library.load().firstOrNull { it.id == i.id }
        val origin = Origin(i.game.store, i.game.app, r.optString("version"), (old?.origin?.options ?: emptyMap()) + options + mapOf("place" to i.folder.path) + (i.language?.let { mapOf("language" to it) } ?: emptyMap()) + if (i.extras.isEmpty()) emptyMap() else mapOf("extras" to i.extras.joinToString("\n")))
        val entry = old?.copy(exe = exe.path, origin = origin) ?: GameEntry(i.id, i.game.title, exe.path, r.optString("arguments"), steam = i.game.steam, origin = origin)
        Library.put(entry)
        finished?.invoke(entry)
    }

    /** Free bytes where [folder] would lie. */
    fun free(folder: File): Long {
        var d: File? = folder
        while (d != null && !d.isDirectory) d = d.parentFile
        return d?.let { runCatching { app.getSystemService(StorageManager::class.java).run { getAllocatableBytes(getUuidForPath(it)) } }.getOrDefault(it.usableSpace).coerceAtMost(it.usableSpace) } ?: 0
    }
}
