package com.directgames.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * What a start of a game leaves for finding faults, all behind one switch. Every game has a folder:
 * "current" is the newest start, the ones before it lie beside it under their date.
 */
object Logs {
    /** One start. [dir] is null while nothing is recorded; then only a small file inside the app says why a start failed. */
    class Run(val wine: File, val screen: File, val dir: File?, val began: Long)

    private const val KEEP = 5
    private const val NOW = "current"
    private const val INFO = "info.txt"
    private fun stamp(t: Long) = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(t))
    private val stamped = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}")

    const val DOCUMENTS = "documents"
    const val DOWNLOADS = "downloads"
    val root: File get() = when (val p = Settings.logPlace) {
        DOCUMENTS -> File(Environment.getExternalStorageDirectory(), "Documents")
        DOWNLOADS -> File(Environment.getExternalStorageDirectory(), "Download")
        else -> File(p)
    }.let { File(it, "DirectGames/logs") }

    private fun folder(game: GameEntry) = File(root, game.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim(' ', '.').ifEmpty { game.id })

    fun begin(context: Context, game: GameEntry, info: String): Run {
        val began = System.currentTimeMillis()
        // Earlier versions kept them where nobody looks.
        Paths.logs(context).listFiles().orEmpty().forEach { it.delete() }
        if (Settings.logs) runCatching {
            val home = folder(game)
            val now = File(home, NOW)
            if (File(now, INFO).isFile) { crash(context, now); clean(context, game, now); now.renameTo(File(home, stamp(File(now, INFO).lastModified()))) }
            prune(home, KEEP - 1)
            now.mkdirs()
            File(now, INFO).writeText(Report.device(context) + Report.choices(game) + "\n== Start\n" + info)
            runCatching { File(now, "controller.txt").writeText(Report.inputs()) }
            // Asks the phone a lot; the game does not wait for it.
            kotlin.concurrent.thread(name = "device") { runCatching { device(context, now) } }
            return Run(File(now, "wine.log"), File(now, "screen.log"), now, began)
        }.onFailure { android.util.Log.w("DirectGames", "logs", it) }
        val f = File(Paths.run.apply { mkdirs() }, "last.txt").apply { writeText(info) }
        return Run(f, f, null, began)
    }

    /** A start that failed before the game's own log began: what went wrong, and what Wine said while Windows was set up. */
    fun failed(context: Context, game: GameEntry, e: Throwable) {
        val run = begin(context, game, "It did not come to a start.\n")
        runCatching {
            run.wine.appendText(android.util.Log.getStackTraceString(e) + "\n" + File(Paths.run, "template.log").let { if (it.isFile) "== Setting up Windows\n" + it.readText().takeLast(60_000) else "" })
            end(context, run, game, 0, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun device(context: Context, dir: File) = File(dir, "device.txt").writeText(DeviceInfo.text(DeviceInfo.collect(context)))

    /** Only folders this app has named are ever removed, with the plain files in them. */
    fun prune(home: File, keep: Int) {
        for (d in home.listFiles().orEmpty().filter { it.isDirectory && stamped.matches(it.name) }.sortedByDescending { it.name }.drop(keep)) { d.listFiles().orEmpty().forEach { it.delete() }; d.delete() }
    }

    /** The logs of a game that is taken out. */
    fun remove(game: GameEntry) {
        val home = folder(game)
        prune(home, 0)
        File(home, NOW).takeIf { File(it, INFO).isFile }?.let { d -> d.listFiles().orEmpty().forEach { it.delete() }; d.delete() }
        // Goes only when it is empty.
        home.delete()
    }

    /** After the game: what others have written about it, and then everything is cleaned. */
    fun end(context: Context, run: Run, game: GameEntry, frames: Long, why: String) {
        val dir = run.dir ?: return
        fun put(name: String, make: () -> String) { runCatching { File(dir, name).writeText(make()) }.onFailure { File(dir, name).writeText("not available: ${it.javaClass.simpleName}") } }
        put("result.txt") { Report.after(context, run.began, frames, why) }
        put("faults.txt") { Report.faults(run.wine) }
        val c = File(game.folder, "windows/drive_c")
        for (f in listOf(File(c, "wn-launcher.log")) + File(c, "Program Files (x86)/Steam/logs").listFiles().orEmpty()) if (f.isFile && f.length() > 0 && f.lastModified() >= run.began) runCatching { f.copyTo(File(dir, if (f.name.startsWith("wn-")) "steam-lite.log" else "steam-${f.nameWithoutExtension.removeSuffix("_log")}.log"), overwrite = true) }
        android(run.began, File(dir, "android.log"))
        clean(context, game, dir)
    }

    /** Android's own log of this app since [from]. */
    private fun android(from: Long, to: File) = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-T", SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(from))).redirectErrorStream(true).redirectOutput(to).start()
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroy()
    }

    private const val CLEAN = ".clean"
    /** Goes up when [Scrub] learns something new, so that older logs are cleaned again. */
    private const val RULES = "2"

    /** Runs every file through [Scrub]; a mark says that it has been done. */
    private fun clean(context: Context, game: GameEntry?, dir: File) {
        com.directgames.stores.Shelf.run { open(); Scrub.learn(accounts.values) }
        Scrub.learnAddresses(context)
        if (game != null) Scrub.learnSteam(File(game.folder, "windows"))
        // SteamLite names the account it signs in with.
        File(dir, "steam-lite.log").takeIf { it.isFile }?.let { f -> runCatching { Scrub.learn(Regex("\\b(?:user|account)=([^\\s,)<]+)").findAll(f.readText()).map { it.groupValues[1] }.toList()) } }
        val mark = File(dir, CLEAN)
        val since = if (runCatching { mark.readText() }.getOrNull() == RULES) mark.lastModified() else 0L
        for (f in dir.listFiles().orEmpty()) if (f.isFile && f.name != CLEAN && (since == 0L || f.lastModified() > since)) Scrub.file(f)
        mark.writeText(RULES)
    }

    /** How the app itself ended, if it did during that start. */
    private fun crash(context: Context, dir: File) = runCatching {
        val began = File(dir, INFO).lastModified()
        val ends = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 16)
            .filter { it.timestamp >= began && it.processName == context.packageName && it.reason !in setOf(ApplicationExitInfo.REASON_EXIT_SELF, ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_PACKAGE_UPDATED) }
        if (ends.isNotEmpty()) File(dir, "crash.txt").writeText(ends.joinToString("\n\n") { e -> "${stamp(e.timestamp)} reason ${e.reason} status ${e.status} importance ${e.importance}\n${e.description ?: ""}\n" + runCatching { e.traceInputStream?.use { it.readBytes().filter { b -> b in 9..126 }.toByteArray().toString(Charsets.US_ASCII).take(400_000) } }.getOrNull().orEmpty() })
    }

    /** Games there are logs of, the last played first. */
    fun games(): List<File> = root.listFiles().orEmpty().filter { d -> d.isDirectory && d.listFiles().orEmpty().any { it.name == NOW || stamped.matches(it.name) } }.sortedByDescending { File(it, "$NOW/$INFO").lastModified() }

    /** All logs of one game in one .zip. Off the main thread. */
    fun pack(context: Context, game: File): File {
        val now = File(game, NOW)
        if (File(now, INFO).isFile) crash(context, now)
        // Also what a crash has left as it was.
        for (d in game.listFiles().orEmpty().filter { it.isDirectory && (it.name == NOW || stamped.matches(it.name)) }) clean(context, Library.load().firstOrNull { folder(it) == game }, d)
        val out = File(context.cacheDir, "logs").apply { mkdirs(); listFiles().orEmpty().forEach { it.delete() } }
        val zip = File(out, "${game.name} logs ${stamp(System.currentTimeMillis())}.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            for (d in game.listFiles().orEmpty().filter { it.isDirectory && (it.name == NOW || stamped.matches(it.name)) }) for (f in d.listFiles().orEmpty().filter { it.isFile && it.name != CLEAN }) { z.putNextEntry(ZipEntry("${game.name}/${d.name}/${f.name}").apply { time = f.lastModified() }); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
        }
        return zip
    }

    /** The app without a game: its own log, how it last ended, the phone. */
    fun packApp(context: Context): File {
        val dir = File(context.cacheDir, "app-log").apply { mkdirs(); listFiles().orEmpty().forEach { it.delete() } }
        File(dir, INFO).writeText(Report.device(context) + "\n" + Report.inputs())
        runCatching { device(context, dir) }
        android(System.currentTimeMillis() - 24 * 3600_000L, File(dir, "android.log"))
        // Of the last time Windows was set up.
        runCatching { File(Paths.run, "template.log").takeIf { it.isFile }?.copyTo(File(dir, "windows.log")) }
        File(dir, INFO).setLastModified(System.currentTimeMillis() - 7 * 24 * 3600_000L)
        crash(context, dir)
        clean(context, null, dir)
        val out = File(context.cacheDir, "logs").apply { mkdirs(); listFiles().orEmpty().forEach { it.delete() } }
        return File(out, "DirectGames app logs ${stamp(System.currentTimeMillis())}.zip").also { zip -> ZipOutputStream(zip.outputStream().buffered()).use { z -> for (f in dir.listFiles().orEmpty().filter { it.name != CLEAN }) { z.putNextEntry(ZipEntry("app/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } } }
    }

    /** One small file instead, while nothing is recorded. */
    fun copy(context: Context, log: File): File = File(File(context.cacheDir, "logs").apply { mkdirs(); listFiles().orEmpty().forEach { it.delete() } }, "DirectGames log.txt").also { log.copyTo(it, overwrite = true); runCatching { com.directgames.stores.Shelf.run { open(); Scrub.learn(accounts.values) }; Scrub.learnAddresses(context) }; Scrub.file(it) }

    /** A copy of [file] where [share] may hand it out. */
    fun lend(context: Context, file: File): File = File(File(context.cacheDir, "logs").apply { mkdirs(); listFiles().orEmpty().forEach { it.delete() } }, file.name).also { file.copyTo(it, overwrite = true) }

    fun share(context: Context, file: File, title: String = "Share logs") {
        val uri = Uri.parse("content://${context.packageName}.logs/${Uri.encode(file.name)}")
        val send = Intent(Intent.ACTION_SEND).setType(if (file.extension == "zip") "application/zip" else "text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, title))
    }
}

/** Lets another app read exactly the file the user shares. */
class LogProvider : ContentProvider() {
    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw java.io.FileNotFoundException()
        return File(context!!.cacheDir, "logs").listFiles().orEmpty().firstOrNull { it.name == name } ?: throw java.io.FileNotFoundException()
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = if (uri.lastPathSegment?.endsWith(".zip") == true) "application/zip" else "text/plain"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun query(uri: Uri, columns: Array<String>?, s: String?, a: Array<String>?, o: String?) =
        file(uri).let { f -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf(f.name, f.length())) } }
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
