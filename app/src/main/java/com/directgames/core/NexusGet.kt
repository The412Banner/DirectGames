package com.directgames.core

import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Mods for everybody without signing in inside the app: the file is loaded on Nexus Mods' own page in the phone's
 * browser, and the app finds it among the downloads. What is waited for is written down, as Android may end the app
 * while the browser is open.
 */
object NexusGet {
    /** [known]: what lay there before, with its size. [old]: the home of the added mod it takes the place of. */
    class Wait(val game: String, val g: Nexus.Game, val mod: Int, val name: String, val pack: Nexus.Pack, val others: List<Nexus.Pack>, val known: Map<String, Long>, val at: Long, val old: String?)

    private const val PATIENCE = 3600_000L
    private val note get() = File(Paths.files, "nexus-wait.json")
    /** Only tests change these. */
    internal var places: () -> List<File> = { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).let { d -> listOf(d) + d.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") } } }
    internal var now: () -> Long = System::currentTimeMillis

    /** The page with the site's download of [pack]. */
    fun page(w: Wait) = "${Nexus.SITE}/${w.g.domain}/mods/${w.mod}?tab=files&file_id=${w.pack.id}"

    fun begin(game: String, g: Nexus.Game, mod: Nexus.Mod, pack: Nexus.Pack, others: List<Nexus.Pack>, old: String?): Wait {
        if (pack.file.endsWith(".exe", true)) throw IOException("This kind of file cannot be used here")
        return Wait(game, g, mod.id, mod.name, pack, others, files().associate { it.path to it.length() }, now(), old).also { w -> runCatching { note.writeText(text(w)) } }
    }

    /** What is still waited for in [game]. */
    fun left(game: String): Wait? = runCatching { read(note.readText()) }.getOrNull()?.takeIf { it.game == game && now() - it.at in 0..PATIENCE }
    fun end() { note.delete() }

    /** While they are written, browsers give files another ending or hide them. */
    private val unfinished = setOf("crdownload", "opdownload", "part", "partial", "download", "tmp", "temp", "uc", "dltemp")
    private fun files() = places().flatMap { it.listFiles().orEmpty().toList() }.filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() !in unfinished && it.length() > 0 }

    class Found(val file: File, /** Which of the mod's files it is, told by its size. */ val pack: Nexus.Pack?) { val whole get() = pack != null; override fun toString() = "${file.path} ${file.length()}" }

    /** The file that was loaded for [w]: one that is new and has the mod's number in its name or the size of one of its files; or the very same one from an earlier time. */
    fun find(w: Wait): Found? {
        val all = (listOf(w.pack) + w.others).distinctBy { it.id }
        val number = Regex("-${w.mod}-")
        return files().mapNotNull { f ->
            val size = f.length(); val named = number.containsMatchIn(f.name)
            val pack = all.firstOrNull { it.bytes > 0 && it.bytes == size }
            val new = w.known[f.path] != size
            if (if (new) !named && pack == null else !named || pack?.id != w.pack.id) return@mapNotNull null
            if (runCatching { Nexus.kind(f) }.getOrNull() == null) return@mapNotNull null
            Found(f, pack)
        }.maxByOrNull { (if (it.pack?.id == w.pack.id) 4 else 0) + (if (it.whole) 2 else 0) + if (number.containsMatchIn(it.file.name)) 1 else 0 }
    }

    private fun json(p: Nexus.Pack) = JSONObject().put("id", p.id).put("name", p.name).put("version", p.version).put("kind", p.kind).put("bytes", p.bytes).put("date", p.date).put("file", p.file)
    private fun pack(o: JSONObject) = Nexus.Pack(o.getInt("id"), o.getString("name"), o.getString("version"), o.getString("kind"), o.getLong("bytes"), o.getLong("date"), "", o.getString("file"))
    internal fun text(w: Wait) = JSONObject().put("game", w.game).put("g", JSONObject().put("id", w.g.id).put("domain", w.g.domain).put("name", w.g.name)).put("mod", w.mod).put("name", w.name).put("pack", json(w.pack)).put("others", JSONArray(w.others.map(::json)))
        .put("known", JSONObject(w.known)).put("at", w.at).put("old", w.old).toString()
    internal fun read(t: String): Wait = JSONObject(t).let { o ->
        val g = o.getJSONObject("g"); val k = o.getJSONObject("known"); val a = o.getJSONArray("others")
        Wait(o.getString("game"), Nexus.Game(g.getInt("id"), g.getString("domain"), g.getString("name")), o.getInt("mod"), o.getString("name"), pack(o.getJSONObject("pack")), (0 until a.length()).map { pack(a.getJSONObject(it)) }, k.keys().asSequence().associateWith { k.getLong(it) }, o.getLong("at"), o.optString("old").ifEmpty { null })
    }
}
