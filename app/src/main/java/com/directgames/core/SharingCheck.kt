package com.directgames.core

import java.io.File

/**
 * Tries the sharing on a copy of a real game folder, on the phone, before a version is installed:
 * CLASSPATH=app.apk app_process / com.directgames.core.SharingCheck COPY PATTERN PATTERNS
 * Every file must read the same before and after.
 */
object SharingCheck {
    private fun files(d: File, at: String = ""): Map<String, String> = d.listFiles().orEmpty().flatMap { f ->
        val name = "$at/${f.name}"
        if (f.isDirectory && !java.nio.file.Files.isSymbolicLink(f.toPath())) files(f, name).entries.map { it.key to it.value }
        else if (f.isFile) listOf(name to java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) })
        else emptyList()
    }.toMap()

    private fun own(d: File): Long = d.listFiles().orEmpty().filter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }.sumOf { if (it.isDirectory) own(it) else it.length() }

    @JvmStatic fun main(a: Array<String>) {
        val game = File(a[0])
        val before = files(game)
        val size = own(game)
        val t = System.currentTimeMillis()
        Sharing.thin(game, File(a[1]), File(a[2]))
        Sharing.tidy(File(game, "drive_c"), File(a[2]))
        val ms = System.currentTimeMillis() - t
        val after = files(game)
        println("${if (before == after) "SAME" else "DIFFERENT"}: ${before.size} files, own ${size / 1048576} MB -> ${own(game) / 1048576} MB in $ms ms")
        for (k in before.keys + after.keys) if (before[k] != after[k]) println("  $k")
    }
}
