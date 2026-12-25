package com.directgames.core

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings as Android
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.directgames.stores.Downloads
import com.directgames.stores.LoadService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * New versions of the app itself, read from the releases of its repository: which there are, what is new
 * in them (the list under "Highlights" in a release's text), how large the file is and its fingerprint.
 * Nothing else has to be kept anywhere for it. While the repository cannot be seen, nothing is found.
 */
object Updates {
    enum class State { FOUND, LOADING, PAUSED, FAILED, READY }

    /** [news]: what each version brings that the user does not have yet, the newest first. */
    class New(val version: String, val url: String, val size: Long, val sum: String, val news: List<Pair<String, List<String>>>)

    var found by mutableStateOf<New?>(null); internal set
    var state by mutableStateOf(State.FOUND); internal set
    var done by mutableLongStateOf(0); internal set
    /** Bytes a second over the last seconds. */
    var speed by mutableLongStateOf(0); internal set
    /** What went wrong. */
    var says by mutableStateOf<String?>(null); internal set
    /** The version the user does not want to hear of. */
    var ignored by mutableStateOf(""); private set

    /** Whether the pages show it: an ignored version only once the user has taken it after all. */
    val shown get() = found.let { it != null && (it.version != ignored || state != State.FOUND) }
    val loading get() = state == State.LOADING
    val part get() = found?.let { if (it.size > 0) (done.toDouble() / it.size).toFloat().coerceIn(0f, 1f) else 0f } ?: 0f

    // ---- what there is

    /** Whether version [a] is newer than [b]: 0.10 comes after 0.9. */
    internal fun newer(a: String, b: String): Boolean {
        val (x, y) = listOf(a, b).map { v -> v.split('.').map { it.toIntOrNull() ?: 0 } }
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
        return false
    }

    /** The lines under "Highlights" of a release's text, without its signs for bold and links. */
    internal fun highlights(text: String): List<String> = text.lines().map { it.trim() }.dropWhile { !it.matches(Regex("#+\\s*Highlights", RegexOption.IGNORE_CASE)) }.drop(1).takeWhile { !it.startsWith("#") }
        .filter { it.startsWith("- ") || it.startsWith("* ") }.map { l -> l.drop(2).replace(Regex("\\[([^]]*)]\\([^)]*\\)"), "$1").replace(Regex("\\*\\*|`"), "").trim() }.filter { it.isNotEmpty() }.take(6)

    /** What GitHub lists of the releases, against the version that is here. */
    internal fun read(json: String, have: String, variant: String = ""): New? {
        class R(val version: String, val text: String, val file: JSONObject)
        val a = JSONArray(json)
        val all = (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }.mapNotNull { o ->
            val version = Regex("v?(\\d+(\\.\\d+)+)").matchEntire(o.optString("tag_name"))?.groupValues?.get(1) ?: return@mapNotNull null
            val files = o.optJSONArray("assets") ?: return@mapNotNull null
            val file = (0 until files.length()).map { files.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith((if (variant.isEmpty()) version else "$version-$variant") + ".apk") && it.optString("digest").startsWith("sha256:") && it.optString("browser_download_url").startsWith("https://") } ?: return@mapNotNull null
            R(version, o.optString("body"), file)
        }.filter { newer(it.version, have) }.sortedWith { p, q -> if (newer(p.version, q.version)) -1 else if (newer(q.version, p.version)) 1 else 0 }
        val top = all.firstOrNull() ?: return null
        return New(top.version, top.file.getString("browser_download_url"), top.file.getLong("size"), top.file.getString("digest").removePrefix("sha256:").lowercase(), all.map { it.version to highlights(it.text) }.filter { it.second.isNotEmpty() })
    }

    private val dir get() = File(Paths.files, "update")
    private val list get() = File(dir, "releases.json")
    /** Named by its fingerprint; it has this name only once that is right. */
    private fun ready(n: New) = File(dir, "${n.sum}.apk")
    private fun unfinished(n: New) = File(dir, "${n.sum}.part")
    /** Which of pack/variants this app is; nothing for the plain one. */
    fun variant(c: Context) = c.packageManager.getApplicationInfo(c.packageName, android.content.pm.PackageManager.GET_META_DATA).metaData?.getString("variant").orEmpty().removePrefix("v:")
    private fun have(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty()

    private const val EVERY = 6 * 3600_000L
    private var opened = false

    /** What was known when the app went away; and a look for something newer when the last one was long ago. Off the main thread. */
    fun visit(c: Context) {
        if (Components.pretend) return
        synchronized(this) {
            if (!opened) {
                opened = true
                ignored = Settings.ignored
                take(c, runCatching { read(list.readText(), have(c), variant(c)) }.getOrNull())
            }
        }
        if (System.currentTimeMillis() - list.lastModified() !in 0..EVERY) runCatching { look(c) }
    }

    /** Asks now. True: there is a newer version. */
    fun look(c: Context): Boolean {
        val con = connect("https://api.github.com/repos/${Settings.updates}/releases?per_page=20", 0)
        val text = con.inputStream.use { it.reader().readText() }
        val n = read(text, have(c), variant(c))
        dir.mkdirs(); list.writeText(text)
        synchronized(this) { take(c, n) }
        return found != null
    }

    private fun take(c: Context, n: New?) {
        // What is loading goes on, also when something newer has come meanwhile.
        if (loading || n != null && n.sum == found?.sum) return
        // Files of other versions, and of the one that runs now.
        dir.listFiles().orEmpty().filter { it != list && (n == null || it != ready(n) && it != unfinished(n)) }.forEach { it.delete() }
        found = n; says = null; speed = 0
        done = if (n == null) 0 else if (ready(n).isFile) n.size else unfinished(n).length()
        state = when { n == null -> State.FOUND; ready(n).isFile -> State.READY; done > 0 -> State.PAUSED; else -> State.FOUND }
    }

    fun ignore() { found?.let { ignored = it.version; Settings.ignored = it.version } }

    /** Only https, all the way; [from]: the bytes that are here already. */
    private fun connect(url: String, from: Long): HttpURLConnection {
        var at = URL(url)
        repeat(6) {
            if (at.protocol != "https") throw IOException("Download failed")
            val c = (at.openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = false; setRequestProperty("User-Agent", "DirectGames"); if (from > 0) setRequestProperty("Range", "bytes=$from-") }
            when (val code = c.responseCode) {
                200, 206 -> return c
                301, 302, 303, 307, 308 -> at = URL(at, c.getHeaderField("Location") ?: throw IOException("Download failed"))
                else -> throw IOException("Download failed ($code)")
            }
        }
        throw IOException("Download failed")
    }

    // ---- loading

    @Volatile private var stop = false

    fun load(c: Context) {
        val n = found ?: return
        if (loading) return
        val app = c.applicationContext
        state = State.LOADING; says = null; stop = false
        app.startForegroundService(Intent(app, LoadService::class.java))
        thread(name = "update") {
            var wrong: String? = null
            try { fetch(n) } catch (e: Exception) { android.util.Log.w("DirectGames", "update", e); wrong = (e as? Bad)?.message ?: "Download stopped" }
            speed = 0
            says = wrong
            state = if (wrong != null) State.FAILED else if (stop) State.PAUSED else State.READY
            // Android wants a service to be up before it is stopped.
            Thread.sleep(1500)
            if (!loading && !Downloads.busy) app.stopService(Intent(app, LoadService::class.java))
        }
    }

    fun pause() { stop = true }

    fun remove() {
        val n = found ?: return
        thread { stop = true; while (loading) Thread.sleep(50); unfinished(n).delete(); ready(n).delete(); done = 0; says = null; state = State.FOUND }
    }

    private class Bad(why: String) : Exception(why)

    private fun fetch(n: New) {
        val to = unfinished(n).apply { parentFile!!.mkdirs() }
        // The file, and once more as much while Android installs it.
        if (Downloads.free(dir) < n.size * 2 - to.length()) throw Bad("Not enough space")
        var tries = 0
        while (!stop && to.length() < n.size) try {
            val had = to.length()
            val c = connect(n.url, had)
            RandomAccessFile(to, "rw").use { f ->
                if (c.responseCode == 206) f.seek(had) else f.setLength(0)
                val seen = ArrayDeque<Pair<Long, Long>>()
                val b = ByteArray(1 shl 16)
                c.inputStream.use { i -> while (!stop) {
                    val r = i.read(b); if (r < 0) break
                    f.write(b, 0, r); done = f.filePointer; tries = 0
                    if (done > n.size) throw Bad("The update is damaged")
                    val now = SystemClock.elapsedRealtime()
                    if (seen.isEmpty() || now - seen.last().first >= 250) { seen.addLast(now to done); while (seen.size > 2 && now - seen.first().first > 6000) seen.removeFirst() }
                    seen.first().let { (t, d) -> if (now - t > 900) speed = (done - d) * 1000 / (now - t) }
                } }
            }
            if (!stop && to.length() == had && ++tries > 3) throw IOException("nothing came")
        } catch (e: IOException) { if (++tries > 4) throw e; Thread.sleep(1000L * tries) }
        if (stop) return
        if (sum(to) != n.sum) { to.delete(); done = 0; throw Bad("The update is damaged") }
        if (!to.renameTo(ready(n))) throw Bad("Not enough space")
    }

    internal fun sum(f: File): String {
        val m = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val r = i.read(b); if (r < 0) break; m.update(b, 0, r) } }
        return m.digest().joinToString("") { "%02x".format(java.util.Locale.US, it) }
    }

    // ---- installing

    private var asked = false
    private const val ANSWER = ".UPDATE"

    /** Hands the file to Android, which asks the user and then starts the app anew. The first time it sends the user to the switch that allows it. */
    fun install(a: Activity) {
        val n = found ?: return
        if (!a.packageManager.canRequestPackageInstalls()) {
            asked = true
            a.startActivity(Intent(Android.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
            return
        }
        asked = false
        says = null
        thread(name = "install") {
            runCatching {
                val f = ready(n)
                if (!f.isFile || sum(f) != n.sum) { f.delete(); done = 0; state = State.FOUND; throw Bad("The update is damaged") }
                hear(a.applicationContext)
                val i = a.packageManager.packageInstaller
                i.mySessions.forEach { runCatching { i.abandonSession(it.sessionId) } }
                val id = i.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(a.packageName); setSize(f.length()) })
                i.openSession(id).use { s ->
                    s.openWrite("DirectGames", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o, 1 shl 16) }; s.fsync(o) }
                    val back = Intent(a.packageName + ANSWER).setPackage(a.packageName)
                    s.commit(PendingIntent.getBroadcast(a, 5, back, PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
                }
            }.onFailure { android.util.Log.w("DirectGames", "install", it); says = (it as? Bad)?.message ?: "The update could not be installed" }
        }
    }

    /** The user is back from Android's switch. */
    fun back(a: Activity) { if (asked && a.packageManager.canRequestPackageInstalls()) install(a) else asked = false }

    private var ear: BroadcastReceiver? = null

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun hear(app: Context) {
        if (ear != null) return
        ear = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    @Suppress("DEPRECATION") PackageInstaller.STATUS_PENDING_USER_ACTION -> i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    // The user has thought better of it.
                    PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                    else -> { android.util.Log.w("DirectGames", "install: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)); says = "The update could not be installed" }
                }
            }
        }.also { if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(it, IntentFilter(app.packageName + ANSWER), Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(it, IntentFilter(app.packageName + ANSWER)) }
    }
}
