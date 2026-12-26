package com.directgames.stores

import android.content.Context
import android.net.ConnectivityManager
import com.directgames.core.GameEntry
import com.directgames.core.Paths
import com.directgames.core.Registry
import com.directgames.core.Runner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What a store changes about the start of one of its games. */
class Start(val exe: File, val arguments: List<String>, val env: Map<String, String>, /** Another program in its place, as Windows names it, with its arguments. */ val instead: List<String>?, val overrides: List<String>, /** Where it starts. */ val dir: File, /** What has to run once before. */ val setup: List<List<String>>, /** Something the user should know. */ val note: String? = null)

object Launch {
    /** The game as the engine wants to know it. */
    fun args(game: GameEntry): JSONObject = game.origin!!.let { if (Ea.on(game)) Ea.plain(it) else if (Ubisoft.on(game)) Ubisoft.plain(it) else it }.let { o ->
        val other = programs(o).firstOrNull { it.name == o.options["program"] }
        JSONObject().put("app", o.app).put("version", o.version).put("options", JSONObject(o.options)).put("folder", place(game).path).put("exe", other?.let { File(place(game), it.exe).path } ?: game.exe)
            .put("prefix", File(game.folder, "windows").path).put("parts", File(Paths.files, "stores/parts").apply { mkdirs() }.path)
            .put("language", com.directgames.core.Words.locale.toLanguageTag()).put("arguments", JSONArray((if (other != null) Runner.split(other.arguments) else emptyList()) + Runner.startOptions(game.arguments).second))
    }

    class Program(val name: String, val exe: String, val arguments: String, val folder: String?)

    /** What else a store's game can start. */
    fun programs(o: Origin): List<Program> = runCatching { JSONArray(o.options["programs"] ?: "[]").objects().filter { it.optString("name").isNotEmpty() && it.optString("exe").isNotEmpty() }.map { Program(it.getString("name"), it.getString("exe"), it.optString("arguments"), it.optString("folder").takeIf { f -> f.isNotEmpty() && f != "null" }) } }.getOrDefault(emptyList())

    /** The folder the store has put the game in. */
    fun place(game: GameEntry) = File(game.origin?.options?.get("place") ?: File(game.exe).parent!!)

    /** Lets the store get everything ready; what it has to load first comes through [Engine.watch] ("start"). */
    fun prepare(game: GameEntry): Start {
        val r = Shelf.store(game.origin!!.store).ask("prepare", args(game), "start") as JSONObject
        fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        val values = r.optJSONArray("registry").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.getJSONArray(it) } }
        for ((file, list) in values.groupBy { it.getString(0) }) Registry(File(game.folder, "windows/$file.reg")).apply { for (v in list) raw(v.getString(1), if (v.isNull(2)) null else v.getString(2), v.getString(3)) }.save()
        val env = r.optJSONArray("env").let { a -> if (a == null) emptyMap() else (0 until a.length()).associate { i -> a.getJSONArray(i).let { it.getString(0) to it.getString(1) } } }
        val o = game.origin
        val exe = File(r.getString("exe"))
        val dir = (programs(o).firstOrNull { it.name == o.options["program"] }?.folder ?: o.options["folder"])?.let { File(place(game), it.replace('\\', '/')) }?.takeIf { it.isDirectory && exe.startsWith(place(game)) } ?: exe.parentFile!!
        val setup = runCatching { JSONArray(o.options["setup"] ?: "[]").objects().map { s -> (listOf(File(place(game), s.getString("program")).path) + strings(s.optJSONArray("arguments"))).map { it.replace("{folder}", com.directgames.core.WindowsFolder.path(place(game))) } } }.getOrDefault(emptyList())
        return Start(exe, strings(r.optJSONArray("arguments")), env, if (r.isNull("instead")) null else strings(r.optJSONArray("instead")), strings(r.optJSONArray("overrides")), dir, setup, r.optJSONObject("options")?.optString("note")?.takeIf { it.isNotEmpty() && it != "null" })
    }

    fun online(c: Context) = c.getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }
}
