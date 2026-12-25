package com.directgames.core

import android.content.Context
import java.io.File

/** Where everything lives inside the app's own folder. */
object Paths {
    lateinit var files: File private set
    /** The name this app is installed under; there are several (pack/variants), and two may run side by side. */
    lateinit var name: String private set
    lateinit var libraries: File private set

    fun init(context: Context) {
        files = context.filesDir
        name = context.packageName
        libraries = File(context.applicationInfo.nativeLibraryDir)
    }

    val components get() = File(files, "components")
    val template get() = File(files, "template")
    /** Files made for all games of one Wine. */
    val shared get() = File(files, "shared")
    val games get() = File(files, "games")
    val library get() = File(files, "library.json")
    val settings get() = File(files, "settings.json")
    val run get() = File(files, "run")
    val covers get() = File(files, "covers")
    /** Logs stay where the user can reach them. */
    fun logs(context: Context) = File(context.getExternalFilesDir(null) ?: files, "logs")
}
