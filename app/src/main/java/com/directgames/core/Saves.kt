package com.directgames.core

import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Backups of saved games: plain .zip files in the phone's own storage, so they outlive the app.
 * "windows/" holds the places games save to in their Windows, "game/" a folder the user added.
 */
object Saves {
    data class Backup(val file: File, val automatic: Boolean) {
        val date: Long get() = file.lastModified()
    }

    private const val KEEP = 5
    private const val AUTO = " auto"

    private val root get() = File(Environment.getExternalStorageDirectory(), "DirectGames/Saves")

    fun folder(game: GameEntry) = File(root, game.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim(' ', '.').ifEmpty { game.id })

    fun list(game: GameEntry): List<Backup> = folder(game).listFiles().orEmpty().filter { it.extension.equals("zip", true) }
        .map { Backup(it, it.nameWithoutExtension.endsWith(AUTO)) }.sortedByDescending { it.date }

    private val skip = Regex("""(^|/)(Temp|Temporary Internet Files|INetCache|INetCookies|History|CrashDumps|D3DSCache|NVIDIA|AMD|dxvk-cache|ShaderCache|GPUCache|Code Cache|Package Cache|Microsoft)(/|$)|^GOG\.com/Galaxy/""", RegexOption.IGNORE_CASE)

    /** What is worth keeping: name in the backup to file. */
    fun files(windows: File, extra: File?): Map<String, File> {
        // Of drive C only these two hold saves; what Windows itself puts there is left out.
        val out = sortedMapOf<String, File>()
        fun add(dir: File, prefix: String) {
            fun walk(d: File) {
                for (f in d.listFiles().orEmpty()) {
                    // Links lead into Wine's or the phone's own folders.
                    if (Files.isSymbolicLink(f.toPath())) continue
                    val name = f.relativeTo(dir).path
                    if (skip.containsMatchIn(name)) continue
                    if (f.isDirectory) walk(f) else out["$prefix/$name"] = f
                }
            }
            walk(dir)
        }
        add(File(windows, "users"), "windows/users")
        add(File(windows, "ProgramData"), "windows/ProgramData")
        if (extra != null && extra.isDirectory) add(extra, "game")
        return out
    }

    private fun windows(game: GameEntry) = File(game.folder, "windows/drive_c")
    private fun extra(game: GameEntry) = game.saveFolder?.let { File(it) }

    private fun signature(files: Map<String, File>) = files.entries.joinToString("\n") { (n, f) -> "$n ${f.length()} ${f.lastModified()}" }.hashCode().toString(16) + "-" + files.size

    /** Makes a backup. Returns null when there is nothing to keep or nothing changed since the last one. */
    fun backUp(game: GameEntry, automatic: Boolean): Backup? {
        val files = files(windows(game), extra(game))
        val mark = signature(files)
        val last = list(game)
        if (files.isEmpty()) return null
        if (automatic && last.any { runCatching { ZipFile(it.file).use { z -> z.comment } }.getOrNull() == mark }) return null
        val dir = folder(game).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date())
        val file = File(dir, stamp + (if (automatic) AUTO else "") + ".zip")
        val temp = File(dir, "$stamp.tmp")
        try {
            write(files, mark, temp)
            if (!temp.renameTo(file)) throw IOException("The backup could not be written")
        } finally { temp.delete() }
        if (automatic) list(game).filter { it.automatic }.drop(KEEP).forEach { it.file.delete() }
        return Backup(file, automatic)
    }

    fun write(files: Map<String, File>, mark: String, to: File) = ZipOutputStream(to.outputStream().buffered(1 shl 16)).use { z ->
        z.setComment(mark)
        for ((name, f) in files) {
            z.putNextEntry(ZipEntry(name).apply { time = f.lastModified() })
            f.inputStream().use { it.copyTo(z, 1 shl 16) }
            z.closeEntry()
        }
    }

    /** The saves in one Windows folder of a game take the place of those in its other one. */
    fun move(from: File, to: File) {
        val files = files(File(from, "drive_c"), null)
        if (files.isEmpty()) return
        val temp = File(from.parentFile, "move.zip")
        try { write(files, "", temp); restore(temp, File(to, "drive_c"), null) } finally { temp.delete() }
    }

    // ---- games that are taken out

    private val kept get() = File(Paths.files, "kept.json")
    private fun keptOnes(): List<JSONObject> = runCatching { JSONArray(kept.readText()).let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }.getOrDefault(emptyList())
    private fun same(o: JSONObject, g: GameEntry) = o.optString("id") == g.id || g.exe.isNotEmpty() && o.optString("exe") == g.exe || o.optString("key") == GameNames.key(g.name)

    /** Before [game]'s Windows goes: its saves stay as a backup, and [giveBack] knows which. Throws when they cannot be kept. */
    @Synchronized fun keep(game: GameEntry) {
        val files = files(windows(game), extra(game))
        if (files.isEmpty()) return
        backUp(game, automatic = true)
        val mark = signature(files)
        val zip = list(game).firstOrNull { runCatching { ZipFile(it.file).use { z -> z.comment } }.getOrNull() == mark }?.file ?: throw IOException("The saves could not be kept")
        val o = JSONObject().put("id", game.id).put("exe", game.exe).put("key", GameNames.key(game.name)).put("file", zip.path).put("saveFolder", game.saveFolder)
        kept.writeText(JSONArray(keptOnes().filterNot { same(it, game) } + o).toString())
    }

    /** They are not wanted back. */
    @Synchronized fun forget(game: GameEntry) { if (kept.isFile) kept.writeText(JSONArray(keptOnes().filterNot { same(it, game) }).toString()) }

    /** [game] has just got a new Windows: the saves from before it was taken out come back. */
    @Synchronized fun giveBack(game: GameEntry) {
        val o = keptOnes().firstOrNull { same(it, game) } ?: return
        val zip = File(o.optString("file"))
        val own = o.optString("saveFolder").ifEmpty { null }?.let { File(it) }?.takeIf { it.parentFile?.isDirectory == true }
        runCatching { if (zip.isFile) { restore(zip, windows(game), extra(game) ?: own, clear = false); if (own != null && game.saveFolder == null) Library.change(game.id) { it.copy(saveFolder = own.path) } } }.onFailure { android.util.Log.w("DirectGames", "saves", it) }
        forget(game)
    }

    /** Marks a backup that came from another app: it is laid over what is there, nothing is removed first. */
    private const val FOREIGN = "other"

    /** The name of the user in [windows] (Wine's own choice). */
    private fun user(windows: File) = File(windows, "users").listFiles().orEmpty().filter { it.isDirectory && !it.name.equals("Public", true) }.let { l -> l.firstOrNull { File(it, "AppData").isDirectory } ?: l.firstOrNull() }?.name ?: "xuser"

    /**
     * Where a file from another app's backup belongs in ours; null = nowhere. Bannerlator, Winlator
     * and GameHub pack "drive_c/users/NAME/...", and people pack such folders anew in many ways.
     */
    fun place(name: String, user: String): String? {
        var p = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (p.isEmpty() || ".." in p) return null
        p.indexOfFirst { it.equals("drive_c", true) }.let { if (it >= 0) p = p.drop(it + 1) }
        val users = p.indexOfFirst { it.equals("users", true) }
        val data = p.indexOfFirst { it.equals("ProgramData", true) }
        val own = p.indexOfFirst { n -> listOf("AppData", "Documents", "My Documents", "Saved Games").any { n.equals(it, true) } }
        p = when {
            users >= 0 && p.size > users + 2 -> listOf("users", if (p[users + 1].equals("Public", true)) "Public" else user) + p.drop(users + 2)
            data >= 0 && p.size > data + 1 -> listOf("ProgramData") + p.drop(data + 1)
            own >= 0 && p.size > own + 1 -> listOf("users", user) + p.drop(own)
            else -> return null
        }
        if (p.last().substringAfterLast('.').lowercase() in setOf("lnk", "desktop", "url")) return null
        return "windows/" + p.joinToString("/")
    }

    /** Backups of this game that Bannerlator or Winlator left on the phone, the newest first. */
    fun others(game: GameEntry): List<File> {
        val down = File(Environment.getExternalStorageDirectory(), "Download")
        val names = listOfNotNull(game.name, game.title).map(GameNames::key).toSet()
        val own = File(down, "Bannerlator/game saves").listFiles().orEmpty().filter { GameNames.key(it.name) in names }.flatMap { it.listFiles().orEmpty().asList() }
        val sent = File(down, "Winlator/Backups/GameSaves").listFiles().orEmpty().filter { GameNames.key(it.nameWithoutExtension.replace(Regex("_\\d{10,}$"), "")) in names }
        return (own + sent).filter { it.extension.equals("zip", true) }.sortedByDescending { it.lastModified() }.take(5)
    }

    /** A backup the other apps can take in; it lies where Bannerlator looks for them. */
    fun export(game: GameEntry, backup: File): File {
        val to = File(Environment.getExternalStorageDirectory(), "Download/Winlator/Backups/GameSaves/${game.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")}_${System.currentTimeMillis()}.zip")
        to.parentFile!!.mkdirs()
        ZipFile(backup).use { from -> ZipOutputStream(to.outputStream().buffered(1 shl 16)).use { z ->
            for (e in from.entries()) if (!e.isDirectory && e.name.startsWith("windows/")) { z.putNextEntry(ZipEntry("drive_c/" + e.name.removePrefix("windows/")).apply { time = e.time }); from.getInputStream(e).use { it.copyTo(z, 1 shl 16) }; z.closeEntry() }
        } }
        return to
    }

    /** Puts a backup back. What is there now is backed up first, so this can be undone. */
    fun restore(game: GameEntry, backup: File) {
        // A game that has never been started gets its Windows now.
        if (!File(game.folder, "windows/system.reg").isFile) Runner.makeWindows(game)
        backUp(game, automatic = false)
        restore(backup, windows(game), extra(game))
    }

    /** Without [clear] it is laid over what is there. */
    fun restore(backup: File, windows: File, extra: File?, clear: Boolean = true) {
        ZipFile(backup).use { z ->
            // Everything is checked before anything is touched.
            val plan = z.entries().asSequence().filter { !it.isDirectory }.map { e ->
                val base = when { e.name.startsWith("windows/users/") || e.name.startsWith("windows/ProgramData/") -> windows; e.name.startsWith("game/") -> extra; else -> throw Archive.Bad("Not a DirectGames backup") }
                e to base?.let { Archive.place(it, e.name.substringAfter('/')) }
            }.toList()
            if (plan.isEmpty()) throw Archive.Bad("The backup is empty")
            // Only inside the game's own Windows. In a folder of the user nothing is ever deleted.
            if (clear && z.comment != FOREIGN) files(windows, null).values.forEach { it.delete() }
            for ((e, f) in plan) {
                if (f == null) continue
                f.parentFile?.mkdirs()
                z.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it, 1 shl 16) } }
                f.setLastModified(e.time)
            }
        }
    }

    /** Takes a backup file from elsewhere into the list. */
    fun take(game: GameEntry, from: File): Backup {
        val to = File(folder(game).apply { mkdirs() }, from.nameWithoutExtension.removeSuffix(AUTO) + ".zip")
        ZipFile(from).use { z ->
            val all = z.entries().asSequence().filter { !it.isDirectory }.toList()
            if (all.none { it.name.startsWith("windows/") || it.name.startsWith("game/") }) {
                val user = user(windows(game))
                val plan = all.mapNotNull { e -> place(e.name, user)?.let { it to e } }.distinctBy { it.first }
                if (plan.isEmpty()) throw Archive.Bad("No saves were found in this file")
                val made = File(to.parentFile, "${to.nameWithoutExtension} (imported).zip")
                val next = File(made.path + ".tmp")
                try {
                    ZipOutputStream(next.outputStream().buffered(1 shl 16)).use { o ->
                        o.setComment(FOREIGN)
                        for ((name, e) in plan) { o.putNextEntry(ZipEntry(name).apply { time = e.time }); z.getInputStream(e).use { it.copyTo(o, 1 shl 16) }; o.closeEntry() }
                    }
                    if (!next.renameTo(made)) throw IOException("The backup could not be written")
                } finally { next.delete() }
                return Backup(made, false)
            }
        }
        if (to.canonicalPath != from.canonicalPath) from.copyTo(to, overwrite = true)
        return Backup(to, false)
    }
}
