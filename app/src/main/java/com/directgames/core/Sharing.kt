package com.directgames.core

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * What games have in common lies on the phone once. A game's own Windows folder holds links to it,
 * and as files only what is really its own: settings, saves, and whatever an installer put there.
 */
object Sharing {
    /** Files of Windows itself that no program writes to. Text, settings and users' files are always the game's own. */
    private val fixed = setOf("dll", "exe", "sys", "drv", "ocx", "cpl", "acm", "ax", "tlb", "nls", "msstyles", "ttf", "com")

    fun fixed(f: File) = f.extension.lowercase() in fixed

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())
    private fun target(f: File) = Files.readSymbolicLink(f.toPath()).toString()

    fun link(at: File, to: File) {
        Files.deleteIfExists(at.toPath())
        Files.createSymbolicLink(at.toPath(), to.toPath())
    }

    /** Copies the [pattern] to [to]: links stay links, fixed files become links to the pattern. */
    fun copy(pattern: File, to: File) {
        to.mkdirs()
        for (f in pattern.listFiles().orEmpty()) {
            val t = File(to, f.name)
            when {
                isLink(f) -> Files.createSymbolicLink(t.toPath(), Files.readSymbolicLink(f.toPath()))
                // Neither our note nor what the Wine that made the pattern left open.
                f.name == "ready" || f.name == ".wineserver" || !f.isDirectory && !f.isFile -> {}
                f.isDirectory -> copy(f, t)
                fixed(f) -> link(t, f)
                else -> f.copyTo(t)
            }
        }
    }

    /**
     * Makes a [game] folder as small as it can be: what is the same as in the [pattern] becomes a
     * link, links into another pattern or another Wine (below one of [roots]) lead to this one's. A
     * file the game has in another version stays.
     */
    fun thin(game: File, pattern: File, vararg roots: File) {
        for (f in pattern.listFiles().orEmpty()) {
            val at = File(game, f.name)
            if (!Files.exists(at.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
            if (isLink(f)) {
                // Wine's own file: linked there already, linked to a Wine used before, or a copy of it after an installer ran.
                val o = File(target(f))
                if (isLink(at)) { if (target(at) != o.path && o.isFile && below(target(at), roots)) link(at, o) }
                else if (o.isFile && same(at, o)) link(at, o)
            } else if (f.isDirectory) {
                if (at.isDirectory && !isLink(at)) thin(at, f, *roots)
            } else if (fixed(f)) {
                if (isLink(at)) { if (target(at) != f.path && below(target(at), roots)) link(at, f) }
                else if (same(at, f)) link(at, f)
            }
        }
    }

    /** Brings back what is missing in [folder] of what the [pattern] has: installers that fail halfway leave holes. */
    fun mend(folder: File, pattern: File) {
        val there = folder.list().orEmpty().toHashSet()
        for (name in pattern.list().orEmpty()) if (name !in there) File(pattern, name).let { f ->
            if (isLink(f)) Files.createSymbolicLink(File(folder, name).toPath(), Files.readSymbolicLink(f.toPath())) else if (f.isFile && fixed(f)) link(File(folder, name), f)
        }
    }

    private fun below(path: String, roots: Array<out File>) = roots.any { path.startsWith(it.path + "/") }

    /** Takes away links to something below [roots] that is gone. */
    fun tidy(game: File, vararg roots: File) {
        for (f in game.listFiles().orEmpty()) {
            if (isLink(f)) { if (!f.exists() && below(target(f), roots)) Files.delete(f.toPath()) }
            else if (f.isDirectory) tidy(f, *roots)
        }
    }

    /**
     * Gives a [game] folder files of its own in place of links to those [below]: before an
     * installer runs, which might write through a link into what all games use.
     */
    fun loosen(game: File, below: File) {
        for (f in game.listFiles().orEmpty()) {
            if (isLink(f)) {
                val o = File(target(f))
                if (!o.path.startsWith(below.path + "/") || !o.isFile) continue
                val own = File(f.path + ".own")
                o.copyTo(own, overwrite = true)
                Files.delete(f.toPath())
                own.renameTo(f)
            } else if (f.isDirectory) loosen(f, below)
        }
    }

    fun same(a: File, b: File): Boolean {
        if (!a.isFile || !b.isFile || a.length() != b.length()) return false
        a.inputStream().use { x -> b.inputStream().use { y ->
            val p = ByteArray(1 shl 16)
            val q = ByteArray(1 shl 16)
            while (true) {
                val n = fill(x, p)
                if (n != fill(y, q)) return false
                for (i in 0 until n) if (p[i] != q[i]) return false
                if (n < p.size) return true
            }
        } }
    }

    private fun fill(s: java.io.InputStream, into: ByteArray): Int {
        var at = 0
        while (at < into.size) { val n = s.read(into, at, into.size - at); if (n < 0) break; at += n }
        return at
    }
}
