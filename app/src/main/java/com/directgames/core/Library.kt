package com.directgames.core

import com.directgames.stores.Origin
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
    /** Environment variables of the user, one per line: NAME=value. */
    val variables: String = "",
    /** Null: found out from the game's files. */
    val windowsParts: Set<WindowsPart>? = null,
    /** A folder with saves outside the game's Windows, for games that write beside their .exe. */
    val saveFolder: String? = null,
    /** The game as Steam and SteamGridDB know it, once found. */
    val title: String? = null,
    val steam: Int? = null,
    val grid: Int? = null,
    /** When the art finder last looked. */
    val artDate: Long = 0,
    /** Pictures the user chose (or took away); the finder leaves them alone. */
    val ownArt: Set<Slot> = emptySet(),
    /** The preview: null finds one, empty is none, else a link or a file. */
    val clip: String? = null,
    /** Chosen while playing: vsync (0 = as the game wants, 1 = on, 2 = off), the picture's shape, OpenGL's frame graph. */
    val vsync: Int = 0,
    val shape: Int = 0,
    val graph: Boolean = false,
    /** Where the HUD was put in this game. */
    val hudPlace: Pair<Float, Float>? = null,
    /** Upscaling, frame generation and effects. */
    val look: Look = Look(),
    /** The driver that does them; null = the game's. */
    val lookDriver: String? = null,
    /** The display's refresh rate; 0 = the one that fits the frame rate. */
    val hz: Int = 0,
    /** The frame limit from before frame generation was switched on (-1 = the general one); it comes back afterwards. */
    val plainLimit: Int? = null,
    /** An Android app instead of a Windows program: its package name. */
    val app: String? = null,
    /** The on-screen buttons (play/Layout.kt); null = a controller's. */
    val layout: String? = null,
    /** The store it came from. */
    val origin: Origin? = null,
    /** How PC code is translated (core/Presets.kt), where it differs from the general choice. */
    val presets: Map<Engine, String> = emptyMap(),
    val boxed: Boolean? = null,
    /** DXVK's settings (core/DirectX.kt), where they differ from the general ones. */
    val directX: Map<DirectX, String> = emptyMap(),
    /** What is tried on a Mali phone (core/Mali.kt), where it differs. An empty text is a choice, too. */
    val mali: Map<Mali, String> = emptyMap(),
    /** Its own choices for buttons, touch and controller (core/Handling.kt). */
    val controls: Map<String, Any> = emptyMap(),
    /** The cores it uses (core/Cores.kt), and whether Windows sees no others; null = the general choice. */
    val cores: String? = null,
    val coresSeen: Boolean? = null,
) {
    val folder get() = File(Paths.games, id)
    val cover get() = File(Paths.covers, "$id.jpg")
    val art get() = File(Paths.covers, "$id-wide.jpg")
    val logo get() = File(Paths.covers, "$id-logo.png")
    val icon get() = File(Paths.covers, "$id.png")

    /** Other choices for the picture. The limits of frame generation end with it. */
    fun with(l: Look): GameEntry = when {
        look.made == 0 && l.made != 0 -> copy(look = l, plainLimit = limit ?: -1)
        look.made != 0 && l.made == 0 && plainLimit != null -> copy(look = l, limit = plainLimit.takeIf { it >= 0 }, plainLimit = null)
        else -> copy(look = l)
    }

    /** Not installed, but kept beside the installed ones because it is streamed (Settings.streams). */
    val streamed get() = exe.isEmpty() && app == null && lastPlayed > 0

    fun picture(): File? = listOf(cover, icon).firstOrNull { it.isFile }

    companion object {
        /** Picture sizes offered in the options. */
        val SIZES = listOf("854x480", "960x540", "1280x720", "1600x900", "1920x1080")
        const val DEFAULT_SIZE = "1280x720"
        val VSYNC = listOf("Game's choice", "On", "Off")
        val SHAPES = listOf("Whole", "Stretched", "Fill screen")
    }
}

object Library {
    fun load(): List<GameEntry> = runCatching {
        val a = JSONArray(Paths.library.readText())
        (0 until a.length()).map { read(a.getJSONObject(it)) }
    }.getOrDefault(emptyList()).sortedWith(compareByDescending<GameEntry> { it.lastPlayed }.thenBy { it.name.lowercase() })

    private fun read(o: JSONObject): GameEntry {
        val parts = o.optJSONObject("parts") ?: JSONObject()
        val exe = File(o.getString("exe"))
        // Versions before 0.4 could read a name wrongly.
        val name = o.getString("name").let { n -> if (o.has("app")) n else if (n.any { it < ' ' } || n.endsWith("ProductVersion") || GameNames.isEngine(n)) GameNames.folder(exe)?.name?.let(GameNames::tidy) ?: exe.nameWithoutExtension else n }
        return GameEntry(
            o.getString("id"), name, o.getString("exe"), o.optString("arguments"), o.optLong("played"),
            o.optString("size").ifEmpty { null }, if (o.has("limit")) o.getInt("limit") else null,
            PartType.entries.mapNotNull { t -> parts.optString(t.name).ifEmpty { null }?.let { t to it } }.toMap(),
            o.optString("sync").ifEmpty { null }, o.optString("variables"),
            o.optJSONArray("windowsParts")?.let { a -> (0 until a.length()).mapNotNull { i -> WindowsPart.entries.firstOrNull { it.id == a.optString(i) } } }?.toSet(),
            o.optString("saveFolder").ifEmpty { null },
            o.optString("title").ifEmpty { null }, o.optInt("steam").takeIf { it > 0 }, o.optInt("grid").takeIf { it > 0 }, o.optLong("artDate"),
            o.optString("ownArt").split(' ').mapNotNull { n -> Slot.entries.firstOrNull { it.name == n } }.toSet(),
            if (o.has("clip")) o.getString("clip") else null,
            o.optInt("vsync").coerceIn(0, 2), o.optInt("shape").coerceIn(0, 2), o.optBoolean("graph"),
            if (o.has("hudX")) o.optDouble("hudX", 0.0).toFloat() to o.optDouble("hudY", 0.0).toFloat() else null,
            Look.from(o.optJSONObject("look")), o.optString("lookDriver").ifEmpty { null }, o.optInt("hz"),
            if (o.has("plainLimit")) o.getInt("plainLimit") else null,
            o.optString("app").ifEmpty { null }, layout = o.optString("layout").ifEmpty { if (o.optBoolean("keys")) "keys" else null }, origin = Origin.from(o.optJSONObject("origin")),
            presets = o.optJSONObject("presets")?.let { p -> Engine.entries.mapNotNull { e -> p.optString(e.name).ifEmpty { null }?.let { e to it } }.toMap() } ?: emptyMap(),
            boxed = if (o.has("boxed")) o.getBoolean("boxed") else null,
            controls = o.optJSONObject("controls")?.let { c -> c.keys().asSequence().associateWith { c.get(it) } } ?: emptyMap(),
            directX = o.optJSONObject("directX")?.let { p -> DirectX.entries.mapNotNull { d -> p.optString(d.name).ifEmpty { null }?.let { d to it } }.toMap() } ?: emptyMap(),
            cores = o.optString("cores").ifEmpty { null }, coresSeen = if (o.has("coresSeen")) o.getBoolean("coresSeen") else null,
            mali = o.optJSONObject("mali")?.let { p -> Mali.entries.filter { p.has(it.name) }.associateWith { p.optString(it.name) } } ?: emptyMap(),
        )
    }

    private fun save(games: List<GameEntry>) {
        val a = JSONArray()
        for (g in games) a.put(
            JSONObject().put("id", g.id).put("name", g.name).put("exe", g.exe).put("arguments", g.arguments).put("played", g.lastPlayed)
                .apply { if (g.variables.isNotEmpty()) put("variables", g.variables); g.size?.let { put("size", it) }; g.limit?.let { put("limit", it) }; g.sync?.let { put("sync", it) }; g.saveFolder?.let { put("saveFolder", it) } }
                .apply { g.windowsParts?.let { put("windowsParts", JSONArray(it.map { p -> p.id })) } }
                .apply { g.title?.let { put("title", it) }; g.steam?.let { put("steam", it) }; g.grid?.let { put("grid", it) }; g.clip?.let { put("clip", it) } }
                .apply { if (g.vsync != 0) put("vsync", g.vsync); if (g.shape != 0) put("shape", g.shape); if (g.graph) put("graph", true); g.layout?.let { put("layout", it) }; g.hudPlace?.let { (x, y) -> put("hudX", x.toDouble()); put("hudY", y.toDouble()) } }
                .apply { if (g.look != Look()) put("look", g.look.toJson()); g.lookDriver?.let { put("lookDriver", it) }; if (g.hz != 0) put("hz", g.hz); g.plainLimit?.let { put("plainLimit", it) }; g.app?.let { put("app", it) }; g.origin?.let { put("origin", it.toJson()) } }
                .apply { if (g.presets.isNotEmpty()) put("presets", JSONObject().apply { g.presets.forEach { (e, id) -> put(e.name, id) } }); g.boxed?.let { put("boxed", it) }; if (g.controls.isNotEmpty()) put("controls", JSONObject(g.controls)); if (g.directX.isNotEmpty()) put("directX", JSONObject().apply { g.directX.forEach { (d, v) -> put(d.name, v) } }); if (g.mali.isNotEmpty()) put("mali", JSONObject().apply { g.mali.forEach { (m, v) -> put(m.name, v) } }) }
                .apply { g.cores?.let { put("cores", it) }; g.coresSeen?.let { put("coresSeen", it) } }
                .put("artDate", g.artDate).put("ownArt", g.ownArt.joinToString(" ") { it.name })
                .put("parts", JSONObject().apply { g.parts.forEach { (t, n) -> put(t.name, n) } })
        )
        // Written beside the old file first, so a full disk cannot empty the library.
        val next = File(Paths.library.path + ".new")
        next.writeText(a.toString())
        next.renameTo(Paths.library)
    }

    @Synchronized fun put(game: GameEntry) = save(load().filter { it.id != game.id } + game)

    /** Changes one entry as it is now on disk, so that two changes at once do not undo each other. */
    @Synchronized fun change(id: String, how: (GameEntry) -> GameEntry): GameEntry? = load().firstOrNull { it.id == id }?.let(how)?.also { put(it) }

    @Synchronized fun add(exe: File, name: String): GameEntry {
        load().firstOrNull { it.exe == exe.path }?.let { return it }
        val g = GameEntry("g" + System.currentTimeMillis().toString(36) + (exe.path.hashCode() and 0xffff).toString(36), name, exe.path)
        put(g)
        return g
    }

    @Synchronized fun add(app: AndroidGames.App): GameEntry {
        load().firstOrNull { it.app == app.id }?.let { return it }
        val g = GameEntry("a" + System.currentTimeMillis().toString(36) + (app.id.hashCode() and 0xffff).toString(36), app.name, "", app = app.id)
        put(g)
        return g
    }

    /**
     * Takes a game out, with its Windows, caches, pictures and logs. Its saves stay as a backup and
     * come back should the game ever return, unless [deleteSaves]. Throws, and changes nothing, when
     * the saves cannot be kept. Takes a moment.
     */
    fun remove(game: GameEntry, deleteSaves: Boolean) {
        if (deleteSaves) Saves.forget(game) else Saves.keep(game)
        synchronized(this) { save(load().filter { it.id != game.id }) }
        listOf(game.cover, game.art, game.logo, game.icon).forEach { it.delete() }
        runCatching { Logs.remove(game); Details.forget(game) }
        clear(game.folder)
    }

    /** By its new name an interrupted removal is finished at the next start. */
    private fun clear(dir: File) {
        if (!dir.exists()) return
        val gone = File(dir.path + GONE)
        Wipe.folder(if (dir.renameTo(gone)) gone else dir)
    }
    private const val GONE = ".gone"

    /** Folders of games that are no longer in the library, which versions before this one left behind. */
    fun tidy() {
        for (d in Paths.games.listFiles().orEmpty()) runCatching {
            if (d.name.endsWith(GONE)) { Wipe.folder(d); return@runCatching }
            // Only when the list can really be read is a missing name a removed game.
            val a = JSONArray(Paths.library.readText())
            if (a.length() == 0 || (0 until a.length()).any { a.getJSONObject(it).getString("id") == d.name }) return@runCatching
            val was = GameEntry(d.name, d.name, "")
            Saves.keep(was)
            clear(d)
        }.onFailure { android.util.Log.w("DirectGames", "tidy", it) }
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
        val folder = GameNames.tidy(dir.name)
        return if (folder.length > 1) folder else GameNames.tidy(exe.nameWithoutExtension)
    }
}
