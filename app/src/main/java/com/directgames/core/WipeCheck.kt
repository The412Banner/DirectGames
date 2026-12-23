package com.directgames.core

import java.io.File
import java.nio.file.Files

/**
 * Proves on the phone itself that deleting never leaves its folder, before a version is installed:
 * CLASSPATH=app.apk app_process / com.directgames.core.WipeCheck EMPTY_FOLDER
 */
object WipeCheck {
    @JvmStatic fun main(a: Array<String>) {
        val at = File(a[0])
        check(at.isDirectory && at.list()!!.isEmpty()) { "Give an empty folder" }
        val outside = File(at, "outside/deep").apply { mkdirs() }
        File(outside, "photo").writeText("dear")
        val home = File(at, "app").apply { mkdirs() }
        val drives = File(home, "windows/dosdevices").apply { mkdirs() }
        Files.createSymbolicLink(File(drives, "d:").toPath(), File(at, "outside").toPath())
        Files.createSymbolicLink(File(drives, "z:").toPath(), at.toPath())
        Files.createSymbolicLink(File(home, "link").toPath(), File(at, "outside").toPath())
        File(home, "windows/file").writeText("x")
        Wipe.folder(File(home, "windows"), home)
        Wipe.folder(File(home, "link"), home)
        val refused = runCatching { Wipe.folder(File(at, "outside"), home) }.isFailure
        val good = File(outside, "photo").let { it.isFile && it.readText() == "dear" } && home.list()!!.isEmpty() && refused
        println(if (good) "SAFE" else "NOT SAFE")
    }
}
