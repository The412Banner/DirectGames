package com.directgames.core

import java.io.File

/** The user's own copy of Lossless Scaling. LSFG's shaders are read from it on the phone; the app brings none. */
object Lossless {
    private val folder get() = File(Paths.files, "lsfg")
    private val dll get() = File(folder, "Lossless.dll")
    private val shaders get() = File(folder, "shaders.cache")

    val there get() = dll.isFile

    private val native by lazy { System.loadLibrary("dgextra") }
    @JvmStatic private external fun prepare(dll: String, cache: String): Int
    private fun translate(dll: File, cache: File): Int { native; return prepare(dll.path, cache.path) }

    /** Takes [file] in after checking it. Returns what is wrong with it, or null. */
    @Synchronized fun add(file: File): String? {
        folder.mkdirs()
        val next = File(folder, "next.dll")
        val cache = File(folder, "next.cache")
        try {
            file.copyTo(next, overwrite = true)
            reason(translate(next, cache))?.let { return it }
            if (!next.renameTo(dll) || !cache.renameTo(shaders)) return "The file could not be kept"
            return null
        } catch (e: java.io.IOException) {
            return "The file could not be read"
        } finally {
            next.delete()
            cache.delete()
        }
    }

    /** The shaders ready for use, or null without a Lossless.dll. Takes a moment after an update of the app. */
    @Synchronized fun ready(): File? = shaders.takeIf { there && translate(dll, shaders) == 0 }

    private fun reason(status: Int) = when (status) {
        0 -> null
        3 -> "That is not a Windows file"
        4 -> "LSFG is not in this file"
        5 -> "LSFG's shaders could not be translated"
        6 -> "The shaders could not be written"
        else -> "The file could not be read"
    }
}
