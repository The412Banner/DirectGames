package com.directgames.core

import org.json.JSONObject
import java.io.File

/** Works out which game a program belongs to, and whether two titles mean the same game. No network. */
object GameNames {
    /** What the game's own files say. [names] are the titles worth looking up, the surest first. */
    data class Known(val steam: Int?, val names: List<String>)

    // ---- titles

    /** Words an edition adds without making it another game. A remaster is another game. */
    private val edition = setOf("the", "a", "edition", "goty", "definitive", "deluxe", "complete", "enhanced", "ultimate", "gold", "collection", "anniversary", "directors", "cut", "legendary", "digital", "premium", "standard", "tm")
    private val tags = setOf("fitgirl", "dodi", "codex", "plaza", "skidrow", "rune", "empress", "flt", "tenoke", "reloaded", "elamigos", "razor1911", "hoodlum", "gog", "repack", "repacks", "goldberg", "ankergames", "steamrip", "onlinefix", "gload", "win64", "win32", "x64", "x86", "windows", "portable", "build", "shipping")
    private val roman = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9", "xi" to "11", "xii" to "12", "xiii" to "13", "xiv" to "14", "xv" to "15", "xvi" to "16")

    fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** The words of a title that tell games apart: numbers as digits, edition words left out. */
    fun words(title: String): List<String> {
        // "HollowKnight" is two words, "DiRT 3" is not three.
        val spaced = if (title.any { it.isWhitespace() || it == '_' }) title else title.replace(Regex("(?<=[a-z])(?=[A-Z][a-z])"), " ")
        val all = spaced.replace("'", "").replace("’", "").lowercase().replace(Regex("(?<=\\p{L})(?=\\d)|(?<=\\d)(?=\\p{L})"), " ")
            .replace(Regex("game of the year"), " ").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            .mapIndexed { i, w -> if (i > 0) roman[w] ?: w else w }
        return all.filter { it !in edition }.ifEmpty { all }
    }

    private fun numbers(w: List<String>) = w.filter { it.all(Char::isDigit) }

    /** From 0 (another game) to 1 (the same title). [SURE] and above is the same game. */
    fun match(want: String, got: String): Double {
        if (key(want).isEmpty() || key(got).isEmpty()) return 0.0
        if (key(want) == key(got)) return 1.0
        val a = words(want)
        val b = words(got)
        if (a.joinToString("") == b.joinToString("")) return 0.95
        // "Hades" is not "Hades II", and "DiRT 2" is not "DiRT 3".
        if (numbers(a) != numbers(b)) return 0.1
        val both = a.toSet().intersect(b.toSet()).size
        return 0.8 * (0.7 * both / b.toSet().size + 0.3 * both / a.toSet().size)
    }

    const val SURE = 0.9

    /**
     * The one title in [found] that is the game called [want], or null. "The Witcher 3" may be
     * "The Witcher 3: Wild Hunt" when nothing else fits; "Batman" alone could be any of them.
     */
    fun <T> pick(want: String, found: List<T>, title: (T) -> String): T? {
        found.maxByOrNull { match(want, title(it)) }?.let { if (match(want, title(it)) >= SURE) return it }
        val w = words(want).joinToString("")
        val longer = found.filter { t -> title(t).split(Regex(":| - | – ")).let { it.size > 1 && words(it[0]).joinToString("") == w } }
        return longer.singleOrNull()
    }

    /** A folder's or file's name as a title: no brackets, versions or release tags. */
    fun tidy(raw: String): String {
        var s = raw.replace(Regex("\\[[^\\]]*\\]|\\([^)]*\\)|\\{[^}]*\\}"), " ").replace('_', ' ')
        s = s.replace(Regex("(?i)\\bv\\d+(\\.\\d+)*\\w*|\\b\\d+(\\.\\d+)+\\b"), " ")
        if (!raw.contains(' ')) s = s.replace('.', ' ')
        val words = s.split(Regex("\\s+")).filter { it.isNotEmpty() && it.lowercase().trim('-', '+') !in tags }
        return words.joinToString(" ").trim(' ', '-', '+', '.').ifEmpty { raw.trim() }
    }

    /** A title fit to show: no trademark signs, no control characters. */
    fun clean(s: String) = s.replace(Regex("[™®©]|(?i)\\((tm|r|c)\\)"), "").filter { it >= ' ' }.replace(Regex("\\s+"), " ").trim()

    // ---- files

    private val inner = setOf("bin", "bin32", "bin64", "binaries", "win32", "win64", "x86", "x64", "x86_64", "amd64", "retail", "shipping", "release", "system")
    private val shelves = setOf("games", "game", "download", "downloads", "desktop", "documents", "common", "steamapps", "program files", "program files (x86)", "0", "emulated", "storage", "")

    /**
     * The game's folder: above "Binaries/Win64" and the like. It becomes a drive (Drives.kt), and nothing lies above
     * a drive: a program started in "NecroDancer64" that wants "../data" finds it only if the folder here is the right one.
     */
    fun folder(exe: File): File? {
        val own = exe.absoluteFile.parentFile
        val above = generateSequence(own) { it.parentFile }.take(4).toList()
        // GOG's list of a game lies at its top; Steam keeps every game in a folder of "common".
        above.firstOrNull { d -> d.list().orEmpty().any { it.startsWith("goggame-") && it.endsWith(".info") } }?.let { return it }
        above.firstOrNull { it.parentFile?.name.equals("common", true) }?.let { return it }
        var d = own
        repeat(3) { if (d != null && d!!.name.lowercase() in inner) d = d!!.parentFile }
        if (exe.name.contains("-Shipping", true) && File(d?.parentFile, "Engine").isDirectory) d = d?.parentFile
        // Parts of a program right above: this is only one of the game's folders.
        val up = d?.parentFile
        if (d == own && up != null && up.name.lowercase() !in shelves && up.list().orEmpty().any { it.endsWith(".dll", true) }) return up
        return d
    }

    /** The folder that holds this game and nothing else, or null when it lies loose among other things. */
    fun own(exe: File): File? = folder(exe)?.takeIf { it.name.lowercase() !in shelves && it.parentFile?.path != "/storage" && it.parentFile?.parentFile != null }

    private fun small(f: File) = runCatching { if (f.isFile && f.length() < 256 * 1024) f.readText().removePrefix("\uFEFF") else null }.getOrNull()
    private fun vdf(text: String, key: String) = Regex("\"$key\"\\s+\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)

    /** Names that say what a program does, not which game it is. */
    private val junk = Regex("(?i)launcher|redirector|bootstrap|loader|goldberg|\\bgse\\b|unity|unreal|crash|setup|install|nw\\.?js|electron|project ?name|microsoft|game ?maker|runtime")

    /** Some games are only an engine's own program with their files added, and carry its name. */
    private val engine = Regex("(?i)l[oöÖ]ve( ?2d)?|godot( engine)?|ren'?py|rpg ?maker.*|adobe (flash|air).*|(flash|macromedia) .*player.*|java.*|openjdk.*|python|mono|monogame|sdl2?|unity ?player|unreal ?engine|wolf ?rpg.*|game")

    fun isEngine(name: String) = engine.matches(name.trim())

    fun known(exe: File, product: String?): Known {
        val top = folder(exe)
        val dirs = generateSequence(exe.absoluteFile.parentFile) { if (it == top) null else it.parentFile }.take(5).toList()
        var steam: Int? = null
        val names = ArrayList<String>()

        // Steam's own list of installed games names the folder and the game.
        if (top?.parentFile?.name.equals("common", true)) top?.parentFile?.parentFile?.listFiles().orEmpty().filter { it.name.startsWith("appmanifest_") }.forEach { f ->
            val text = small(f) ?: return@forEach
            if (vdf(text, "installdir").equals(top!!.name, true)) { steam = vdf(text, "appid")?.toIntOrNull(); vdf(text, "name")?.let { names += it } }
        }
        for (d in dirs) {
            if (steam == null) steam = listOf("steam_appid.txt", "steam_settings/steam_appid.txt").firstNotNullOfOrNull { small(File(d, it))?.trim()?.takeWhile(Char::isDigit)?.toIntOrNull() }
            if (steam == null) steam = d.listFiles().orEmpty().filter { it.extension.equals("ini", true) }.sortedBy { it.name }.firstNotNullOfOrNull { f -> small(f)?.let { Regex("(?im)^\\s*appid\\s*=\\s*(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() } }
            d.listFiles().orEmpty().filter { it.name.startsWith("goggame-") && it.extension == "info" }.forEach { f ->
                runCatching { JSONObject(small(f)!!).getString("name") }.getOrNull()?.let { names += it }
            }
        }
        // 480 is Valve's test game, used as a stand-in.
        if (steam == 480 || steam == 0) steam = null
        val folder = top?.name?.takeIf { it.lowercase() !in shelves }?.let(::tidy)
        val said = product?.let(::clean)?.takeIf { it.length in 2..80 && !junk.containsMatchIn(it) && !isEngine(it) }
        // The program often spells it "Insane2" where the folder says "Insane 2".
        if (said != null && !(folder != null && key(folder) == key(said))) names += said
        if (folder != null) names += folder
        names += tidy(exe.nameWithoutExtension)
        return Known(steam, names.map(::clean).filter { key(it).length > 1 }.distinctBy(::key))
    }
}
