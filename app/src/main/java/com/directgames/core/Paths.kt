package com.directgames.core

import android.content.Context
import java.io.File

/** Where everything lives inside the app's own folder. */
object Paths {
    lateinit var files: File private set
    /** The name this app is installed under; there are several (pack/variants), and two may run side by side. */
    lateinit var name: String private set
    lateinit var libraries: File private set
    /** When this version came onto the phone. */
    var updated = 0L; private set

    @android.annotation.SuppressLint("HardwareIds")
    fun init(context: Context) {
        files = context.filesDir
        name = context.packageName
        libraries = File(context.applicationInfo.nativeLibraryDir)
        updated = runCatching { context.packageManager.getPackageInfo(name, 0).lastUpdateTime }.getOrDefault(0)
        // It belongs to this app on this phone and is the same after a new installation.
        Identity.phone = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)?.takeIf { it.isNotBlank() } ?: File(files, "identity").let { f ->
            runCatching { f.readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString().also { id -> f.writeText(id) }
        }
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
