package com.directgames.core

import android.os.Environment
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

    private val skip = Regex("""(^|/)(Temp|Temporary Internet Files|INetCache|INetCookies|History|CrashDumps|D3DSCache|NVIDIA|AMD|dxvk-cache|ShaderCache|GPUCache|Code Cache|Package Cache|Microsoft)(/|$)""", RegexOption.IGNORE_CASE)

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

    /** Puts a backup back. What is there now is backed up first, so this can be undone. */
    fun restore(game: GameEntry, backup: File) {
        if (!File(game.folder, "windows/system.reg").isFile) throw IOException("Start the game once first")
        backUp(game, automatic = false)
        restore(backup, windows(game), extra(game))
    }

    fun restore(backup: File, windows: File, extra: File?) {
        ZipFile(backup).use { z ->
            // Everything is checked before anything is touched.
            val plan = z.entries().asSequence().filter { !it.isDirectory }.map { e ->
                val base = when { e.name.startsWith("windows/users/") || e.name.startsWith("windows/ProgramData/") -> windows; e.name.startsWith("game/") -> extra; else -> throw Archive.Bad("Not a DirectGames backup") }
                e to base?.let { Archive.place(it, e.name.substringAfter('/')) }
            }.toList()
            if (plan.isEmpty()) throw Archive.Bad("The backup is empty")
            // Only inside the game's own Windows. In a folder of the user nothing is ever deleted.
            files(windows, null).values.forEach { it.delete() }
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
        ZipFile(from).use { z -> if (z.entries().asSequence().none { it.name.startsWith("windows/") || it.name.startsWith("game/") }) throw Archive.Bad("Not a DirectGames backup") }
        val to = File(folder(game).apply { mkdirs() }, from.nameWithoutExtension.removeSuffix(AUTO) + ".zip")
        if (to.canonicalPath != from.canonicalPath) from.copyTo(to, overwrite = true)
        return Backup(to, false)
    }
}
