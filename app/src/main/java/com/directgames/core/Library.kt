package com.directgames.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class GameEntry(
    val id: String,
    val name: String,
    val exe: String,
    val arguments: String = "",
    val lastPlayed: Long = 0,
    /** Own choices of this game; a missing one follows the general setting. */
    val size: String? = null,
    val limit: Int? = null,
    val parts: Map<PartType, String> = emptyMap(),
    val sync: String? = null,
    /** Null: found out from the game's files. */
    val windowsParts: Set<WindowsPart>? = null,
    /** A folder with saves outside the game's Windows, for games that write beside their .exe. */
    val saveFolder: String? = null,
) {
    val folder get() = File(Paths.games, id)
    val cover get() = File(Paths.covers, "$id.jpg")
    val art get() = File(Paths.covers, "$id-wide.jpg")
    val icon get() = File(Paths.covers, "$id.png")

    fun picture(): File? = listOf(cover, icon).firstOrNull { it.isFile }

    companion object {
        /** Picture sizes offered in the options. */
        val SIZES = listOf("854x480", "960x540", "1280x720", "1600x900", "1920x1080")
        const val DEFAULT_SIZE = "1280x720"
    }
}

object Library {
    fun load(): List<GameEntry> = runCatching {
        val a = JSONArray(Paths.library.readText())
        (0 until a.length()).map { read(a.getJSONObject(it)) }
    }.getOrDefault(emptyList()).sortedWith(compareByDescending<GameEntry> { it.lastPlayed }.thenBy { it.name.lowercase() })

    private fun read(o: JSONObject): GameEntry {
        val parts = o.optJSONObject("parts") ?: JSONObject()
        return GameEntry(
            o.getString("id"), o.getString("name"), o.getString("exe"), o.optString("arguments"), o.optLong("played"),
            o.optString("size").ifEmpty { null }, if (o.has("limit")) o.getInt("limit") else null,
            PartType.entries.mapNotNull { t -> parts.optString(t.name).ifEmpty { null }?.let { t to it } }.toMap(),
            o.optString("sync").ifEmpty { null },
            o.optJSONArray("windowsParts")?.let { a -> (0 until a.length()).mapNotNull { i -> WindowsPart.entries.firstOrNull { it.id == a.optString(i) } } }?.toSet(),
            o.optString("saveFolder").ifEmpty { null },
        )
    }

    private fun save(games: List<GameEntry>) {
        val a = JSONArray()
        for (g in games) a.put(
            JSONObject().put("id", g.id).put("name", g.name).put("exe", g.exe).put("arguments", g.arguments).put("played", g.lastPlayed)
                .apply { g.size?.let { put("size", it) }; g.limit?.let { put("limit", it) }; g.sync?.let { put("sync", it) }; g.saveFolder?.let { put("saveFolder", it) } }
                .apply { g.windowsParts?.let { put("windowsParts", JSONArray(it.map { p -> p.id })) } }
                .put("parts", JSONObject().apply { g.parts.forEach { (t, n) -> put(t.name, n) } })
        )
        // Written beside the old file first, so a full disk cannot empty the library.
        val next = File(Paths.library.path + ".new")
        next.writeText(a.toString())
        next.renameTo(Paths.library)
    }

    @Synchronized fun put(game: GameEntry) = save(load().filter { it.id != game.id } + game)

    @Synchronized fun add(exe: File, name: String): GameEntry {
        load().firstOrNull { it.exe == exe.path }?.let { return it }
        val g = GameEntry("g" + System.currentTimeMillis().toString(36) + (exe.path.hashCode() and 0xffff).toString(36), name, exe.path)
        put(g)
        return g
    }

    @Synchronized fun remove(game: GameEntry, deleteSaves: Boolean) {
        save(load().filter { it.id != game.id })
        listOf(game.cover, game.art, game.icon).forEach { it.delete() }
        if (deleteSaves) game.folder.deleteRecursively()
    }
}

/** Finds the games in a folder the user picks. */
object GameFinder {
    data class Found(val name: String, val exe: File)

    private val helpers = Regex("""(unins|setup|install|redist|vcredist|vc_redist|dxsetup|directx|dotnet|crash|report|update|patch|config|settings|server|editor|tool|helper|benchmark_|cef|webview|easyanticheat|battleye|be?service|activation|register|unitycrash|uploader|physx|oalinst|7z|python|ffmpeg)""", RegexOption.IGNORE_CASE)

    fun isHelper(name: String) = helpers.containsMatchIn(name)

    /** One game per folder directly inside [root]; [root] itself counts when it holds a game. */
    fun find(root: File): List<Found> {
        val here = root.listFiles().orEmpty()
        val direct = here.filter { it.isFile && it.extension.equals("exe", true) && !isHelper(it.name) }
        if (direct.isNotEmpty()) return listOfNotNull(best(root, direct)?.let { Found(title(root, it), it) })
        return here.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
            .mapNotNull { dir -> best(dir, programs(dir, 4))?.let { Found(title(dir, it), it) } }
    }

    /** Programs in [dir] that are not installers or helpers. */
    fun programs(dir: File, depth: Int): List<File> {
        val out = ArrayList<File>()
        fun walk(d: File, left: Int) {
            for (f in d.listFiles().orEmpty()) {
                if (f.isDirectory) { if (left > 0 && !isHelper(f.name) && f.name != "Engine") walk(f, left - 1) }
                else if (f.extension.equals("exe", true) && !isHelper(f.name)) out += f
                if (out.size > 200) return
            }
        }
        walk(dir, depth)
        return out
    }

    private fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** The program that most looks like the game: named like the folder, close to its top, large. */
    fun best(dir: File, programs: List<File>): File? {
        val want = key(dir.name)
        return programs.maxByOrNull { f ->
            val name = key(f.nameWithoutExtension)
            val depth = f.path.removePrefix(dir.path).count { it == '/' } - 1
            var score = -8.0 * depth + Math.log((f.length() + 1).toDouble())
            if (name == want) score += 30 else if (name.length > 2 && (name in want || want in name)) score += 15
            if (name.isNotEmpty() && dir.name.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }.joinToString("") { it.take(1) }.lowercase() == name) score += 12
            if ("shipping" in name) score += 6
            if ("launcher" in name) score -= 10
            score
        }
    }

    private fun title(dir: File, exe: File): String {
        val folder = dir.name.replace('_', ' ').replace('.', ' ').trim()
        return if (folder.length > 2) folder else exe.nameWithoutExtension
    }
}
