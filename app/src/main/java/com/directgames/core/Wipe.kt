package com.directgames.core

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Deletes a folder and never leaves it. THE ONLY WAY to delete folders in this app.
 *
 * Kotlin's deleteRecursively() walks through links. A Windows folder holds links to the phone's
 * storage (dosdevices), and on 2026-12-23 that emptied the owner's /sdcard. Here a link is removed
 * and what it points to stays. Only folders inside the app's own files are accepted.
 */
object Wipe {
    fun folder(dir: File, inside: File = Paths.files) {
        val home = inside.canonicalFile.toPath()
        // The folder's parent is resolved, the folder itself is not: it may be a link.
        val at = File(dir.absoluteFile.parentFile!!.canonicalFile, dir.name).toPath()
        require(at.startsWith(home) && at != home) { "Not a folder of this app: $dir" }
        if (!Files.exists(at, LinkOption.NOFOLLOW_LINKS)) return
        // Without FOLLOW_LINKS a link is visited as a file.
        Files.walkFileTree(at, object : SimpleFileVisitor<Path>() {
            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult { Files.delete(f); return FileVisitResult.CONTINUE }
            override fun visitFileFailed(f: Path, e: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(d: Path, e: IOException?): FileVisitResult { runCatching { Files.delete(d) }; return FileVisitResult.CONTINUE }
        })
    }
}
