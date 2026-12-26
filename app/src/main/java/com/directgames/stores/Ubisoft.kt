package com.directgames.stores

import android.content.Context
import com.directgames.core.GameEntry
import com.directgames.core.Paths
import com.directgames.core.Registry
import com.directgames.core.WindowsFolder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Ubisoft's games look for Ubisoft Connect before they start. Here the store engine
 * (native/stores/src/shop/ubisoft) answers them with the user's Ubisoft account, whichever store the
 * game is from; native/ubi opens the way to it inside of Windows and starts the game.
 */
object Ubisoft {
    private val known = ConcurrentHashMap<String, Boolean>()
    /** The part of a game that looks for Ubisoft Connect. */
    private val loader = Regex("(?:upc_r2|uplay_r[12]|ubiorbitapi_r2)_loader(?:64)?\\.dll", RegexOption.IGNORE_CASE)

    fun on(game: GameEntry): Boolean = game.app == null && game.exe.isNotEmpty() && known.getOrPut(game.exe) { File(game.exe).parentFile?.list().orEmpty().any { loader.matches(it) } }

    /** Ubisoft's part done by us, the game needs no Steam. */
    fun plain(o: Origin) = if (o.store == StoreId.STEAM) o.copy(options = o.options + ("start" to "exe")) else o

    private val store get() = Shelf.store(StoreId.UBISOFT)

    /** What Steam and others tell Ubisoft Connect about themselves; without it a game takes the plain way. */
    internal fun own(arguments: List<String>): List<String> = buildList {
        val left = arguments.iterator()
        while (left.hasNext()) { val a = left.next(); if (a.startsWith("-upc_", true) || a.startsWith("-uplay_", true)) { if (a.contains("_id", true) && '=' !in a && left.hasNext()) left.next() } else add(a) }
    }

    /** Gets the files and the ticket, puts what the game looks for into its Windows, and answers from now on. Gives the program to start instead. */
    fun start(context: Context, game: GameEntry, exe: File, folder: File, arguments: List<String>, prefix: File, log: File?, say: (String) -> Unit): List<String> {
        if (store.account == null) throw IOException("Sign in to Ubisoft first")
        if (!Launch.online(context)) throw IOException("No connection to the store")
        val root = game.origin?.let { Launch.place(game) } ?: folder
        val args = JSONObject().put("exe", WindowsFolder.path(exe)).put("root", WindowsFolder.path(root)).put("title", game.title ?: game.name).put("prefix", prefix.path)
            .put("parts", File(Paths.files, "stores/parts").apply { mkdirs() }.path).put("user", File(prefix, "drive_c/users").list().orEmpty().firstOrNull { !it.equals("Public", true) } ?: "xuser")
            .put("language", com.directgames.core.Words.locale.let { if (it.country.isEmpty()) "en-US" else "${it.language}-${it.country}" }).put("log", log?.path ?: "")
        Engine.watch("ubisoft", object : Engine.Watcher { override fun at(done: Long, total: Long) {}; override fun says(what: String?) { say(what ?: "") } })
        val r = try { store.ask("begin", args, "ubisoft") as JSONObject } catch (e: SignedOut) { Shelf.problems[StoreId.UBISOFT] = e.message ?: ""; throw e } finally { Engine.watch("ubisoft", null) }
        fun JSONArray.lists() = (0 until length()).map { getJSONArray(it) }
        for ((file, list) in r.getJSONArray("registry").lists().groupBy { it.getString(0) }) Registry(File(prefix, "$file.reg")).apply { for (v in list) raw(v.getString(1), v.getString(2), v.getString(3)) }.save()
        // Windows wants a program with a name of its kind.
        val helper = File(prefix, "drive_c/windows/dgubi.exe")
        File(Paths.libraries, "libdgubi.so").copyTo(helper, overwrite = true)
        return listOf("C:\\windows\\dgubi.exe", r.getInt("port").toString(), r.getString("key"), WindowsFolder.path(folder), WindowsFolder.path(exe)) + own(arguments)
    }

    fun ended() { runCatching { store.ask("ended") } }
}
