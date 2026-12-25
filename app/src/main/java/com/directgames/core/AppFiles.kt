package com.directgames.core

import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * What file managers see of the app's own files (FilesProvider), by paths like "games/<id>/windows".
 * Sign-ins and settings are not among them. Links that lead elsewhere are neither shown nor followed:
 * a game's Windows holds some to the whole phone (dosdevices).
 */
object AppFiles {
    /** The folders at the top, with the names shown for them, and whether they may be changed. */
    private val tops = linkedMapOf("games" to ("Games" to true), "covers" to ("Art" to true), "layouts" to ("Layouts" to true), "components" to ("Components" to false))
    const val ROOT = "top"

    /** The place of [id]; anything that is not to be seen does not exist. */
    fun at(id: String, home: File = Paths.files): File {
        val parts = id.split('/')
        if (parts[0] !in tops || parts.any { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }) throw FileNotFoundException(id)
        var f = home
        for ((i, p) in parts.withIndex()) {
            f = File(f, p)
            val link = Files.isSymbolicLink(f.toPath())
            // Below a link is somewhere else; and a link itself only counts for a file of the app.
            if (link && (i < parts.size - 1 || !ours(f, home))) throw FileNotFoundException(id)
        }
        if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) throw FileNotFoundException(id)
        return f
    }

    /** Where the files lie that games share; a link to anything else, such as the sign-ins, is not followed. */
    private val shared = listOf("shared", "components", "template", "extras", "helpers", "windows-parts", "pads", "winedirect")
    private fun ours(link: File, home: File): Boolean {
        if (!link.isFile) return false
        val (to, base) = link.canonicalFile.toPath() to home.canonicalFile.toPath()
        return shared.any { to.startsWith(base.resolve(it)) }
    }

    fun children(id: String, home: File = Paths.files): List<String> {
        if (id == ROOT) return tops.keys.filter { File(home, it).isDirectory }
        val dir = at(id, home)
        return dir.list().orEmpty().filter { n -> runCatching { at("$id/$n", home) }.isSuccess && !(n == "dosdevices" || n == ".wineserver") }.sorted().map { "$id/$it" }
    }

    fun name(id: String, games: (String) -> String?): String {
        val parts = id.split('/')
        return when {
            parts.size == 1 -> tops[id]?.first ?: id
            parts.size == 2 && parts[0] == "games" -> games(parts[1]) ?: parts[1]
            else -> parts.last()
        }
    }

    /** Whether something may be put into this folder. */
    fun open(id: String) = id != ROOT && tops[id.substringBefore('/')]?.second == true && !(id == "games")
    /** Whether it may be changed, renamed or deleted: not the folders the app needs. */
    fun free(id: String) = open(id) && id.count { it == '/' } >= (if (id.startsWith("games/")) 2 else 1)

    fun below(parent: String, child: String) = parent == ROOT || child.startsWith("$parent/")

    /** Ready to be written to. A file all games share becomes this game's own first, so that the others keep theirs. */
    fun own(f: File): File {
        if (!Files.isSymbolicLink(f.toPath())) return f
        val copy = File(f.path + ".own")
        f.copyTo(copy, overwrite = true)
        Files.delete(f.toPath())
        check(copy.renameTo(f)) { "The file could not be written" }
        return f
    }

    /** Folders by Wipe, which never leaves them; of a link only the link. */
    fun delete(f: File, home: File = Paths.files) {
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) Wipe.folder(f, home) else Files.delete(f.toPath())
    }

    /** A name that is still free there: "a (1).txt". */
    fun fresh(dir: File, name: String): File {
        val n = name.replace('/', '_').ifBlank { "New" }.let { if (it == "." || it == "..") "New" else it }
        val (base, end) = if ('.' in n.drop(1)) n.substringBeforeLast('.') to "." + n.substringAfterLast('.') else n to ""
        return generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) n else "$base ($it)$end") }.first { !Files.exists(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    }
}
