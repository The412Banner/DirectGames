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
class Start(val exe: File, val arguments: List<String>, val env: Map<String, String>, /** Another program in its place, as Windows names it, with its arguments. */ val instead: List<String>?, val overrides: List<String>)

object Launch {
    /** The game as the engine wants to know it. */
    fun args(game: GameEntry): JSONObject = game.origin!!.let { o ->
        JSONObject().put("app", o.app).put("version", o.version).put("options", JSONObject(o.options)).put("folder", o.options["folder"] ?: File(game.exe).parent).put("exe", game.exe)
            .put("prefix", File(game.folder, "windows").path).put("parts", File(Paths.files, "stores/parts").apply { mkdirs() }.path)
            .put("language", java.util.Locale.getDefault().toLanguageTag()).put("arguments", JSONArray(Runner.startOptions(game.arguments).second))
    }

    /** Lets the store get everything ready; what it has to load first comes through [Engine.watch] ("start"). */
    fun prepare(game: GameEntry): Start {
        val r = Shelf.store(game.origin!!.store).ask("prepare", args(game), "start") as JSONObject
        fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        val values = r.optJSONArray("registry").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.getJSONArray(it) } }
        for ((file, list) in values.groupBy { it.getString(0) }) Registry(File(game.folder, "windows/$file.reg")).apply { for (v in list) raw(v.getString(1), if (v.isNull(2)) null else v.getString(2), v.getString(3)) }.save()
        val env = r.optJSONArray("env").let { a -> if (a == null) emptyMap() else (0 until a.length()).associate { i -> a.getJSONArray(i).let { it.getString(0) to it.getString(1) } } }
        return Start(File(r.getString("exe")), strings(r.optJSONArray("arguments")), env, if (r.isNull("instead")) null else strings(r.optJSONArray("instead")), strings(r.optJSONArray("overrides")))
    }

    fun online(c: Context) = c.getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }
}
