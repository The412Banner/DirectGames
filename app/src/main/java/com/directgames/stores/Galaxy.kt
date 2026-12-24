package com.directgames.stores

import com.directgames.core.Components
import com.directgames.core.GameEntry
import com.directgames.core.Paths
import com.directgames.core.Registry
import com.directgames.core.Runner
import com.directgames.core.Sharing
import com.directgames.core.WindowsDesktop
import com.directgames.core.WindowsFolder
import com.directgames.core.WindowsPart
import com.directgames.core.Wipe
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/**
 * GOG's own client beside a game, for playing with others and achievements. It lies on the phone
 * once: a game's Windows holds links to it. The account is the one of the GOG store (see gog.rs).
 */
object Galaxy {
    private const val PROGRAM = "Program Files/GOG Galaxy"
    private const val DATA = "ProgramData/GOG.com/Galaxy"
    private const val CLIENT = "C:\\Program Files\\GOG Galaxy\\GalaxyClient.exe"
    const val TERMS = "https://support.gog.com/hc/articles/212632089"
    /** What runs of it beside the game. */
    val programs = setOf("galaxyclient.exe", "galaxyclientservice.exe", "galaxycommunication.exe", "galaxyupdater.exe", "galaxyoverlay.exe", "qtwebengineprocess.exe", "gog galaxy notifications renderer.exe", "crashreporter.exe")

    private val dir get() = File(Paths.files, "galaxy")
    private val mark get() = File(dir, "ready")
    val here get() = mark.isFile
    private fun drive(game: GameEntry) = File(game.folder, "windows/drive_c")
    private fun service(game: GameEntry) = File(game.folder, "windows/system.reg").let { it.isFile && "Services\\\\GalaxyClientService]" in it.readText(Charsets.ISO_8859_1) }

    fun on(game: GameEntry) = game.origin?.store == StoreId.GOG && game.origin.options["galaxy"] == "on"
    fun installed(game: GameEntry) = File(drive(game), "$PROGRAM/GalaxyClient.exe").isFile && service(game)

    /** Loads GOG's installer the first time and sets Galaxy up in [game]'s Windows. */
    fun install(game: GameEntry, says: (String) -> Unit, progress: (Float) -> Unit) {
        val part = WindowsPart.VCRUN2022
        if (!part.installed) { says(part.title); part.install(progress) }
        val setup = File(Paths.files, "galaxy-setup.exe")
        try {
            val found = File(drive(game), "$PROGRAM/GalaxyClient.exe").isFile
            val first = !here && !found
            if (first) { says("GOG Galaxy"); load(setup, progress) }
            says("Installing")
            progress(-1f)
            Runner.makeWindows(game, setOf(part))
            val c = drive(game)
            if (first) {
                // Links to one that was taken off the phone.
                for (at in listOf(PROGRAM, "$DATA/redists")) File(c, at).toPath().let { if (Files.isSymbolicLink(it)) Files.delete(it) }
                Runner.tool(game, listOf(WindowsFolder.path(setup), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/SP-"), 300)
                if (!File(c, "$PROGRAM/GalaxyClient.exe").isFile) throw IOException("GOG Galaxy did not install")
            }
            share(game)
            val version = mark.readText()
            Registry(File(game.folder, "windows/system.reg")).apply {
                for (k in listOf("Software\\", "Software\\Wow6432Node\\")) {
                    set("${k}GOG.com\\GalaxyClient", "clientExecutable", "GalaxyClient.exe").set("${k}GOG.com\\GalaxyClient", "version", version)
                    set("${k}GOG.com\\GalaxyClient\\paths", "client", CLIENT.substringBeforeLast('\\'))
                }
            }.save()
            // What GOG's installer does last: its service.
            if (!service(game)) Runner.tool(game, listOf(CLIENT, "/firstRun", "/installationSource=usedefault"), 90)
            if (!service(game)) throw IOException("GOG Galaxy did not install")
            File(c, "users/Public/Desktop").apply { mkdirs() }.let { File(it, "GOG GALAXY.lnk").writeBytes(WindowsDesktop.link(CLIENT, CLIENT.substringBeforeLast('\\'))) }
        } finally { setup.delete() }
    }

    private fun load(to: File, progress: (Float) -> Unit) {
        val w = Components.open("https://remote-config.gog.com/components/webinstaller?component_version=2.0.0").use { JSONObject(it.reader().readText()) }.getJSONObject("content").getJSONObject("windows")
        val size = w.getLong("size")
        val sum = MessageDigest.getInstance("MD5")
        var done = 0L
        Components.open(w.getString("downloadLink")).use { from -> to.outputStream().use { out ->
            val b = ByteArray(1 shl 17)
            while (true) { val n = from.read(b); if (n < 0) break; out.write(b, 0, n); sum.update(b, 0, n); done += n; progress((done.toFloat() / size).coerceAtMost(1f)) }
        } }
        if (sum.digest().joinToString("") { "%02x".format(it) } != w.getString("installerMd5")) throw IOException("The download is damaged")
    }

    /** What is the same in every game moves out of [game]'s Windows, or is dropped where it is here already. */
    private fun share(game: GameEntry) {
        dir.mkdirs()
        val c = drive(game)
        for ((name, at) in listOf("program" to PROGRAM, "redists" to "$DATA/redists")) {
            val own = File(c, at)
            val ours = File(dir, name)
            if (!Files.isSymbolicLink(own.toPath()) && own.isDirectory) if (here) Wipe.folder(own) else { Wipe.folder(ours); if (!own.renameTo(ours)) throw IOException("GOG Galaxy could not be moved") }
            own.parentFile!!.mkdirs()
            Sharing.link(own, ours)
        }
        if (!here) mark.writeText(Regex("GalaxyClient\\][^\\[]*\"version\"=\"([^\"]+)\"").find(File(game.folder, "windows/system.reg").readText(Charsets.ISO_8859_1))?.groupValues?.get(1) ?: "2.1.13.83")
    }

    /** Takes it off the phone. Games that had it on start without it. */
    fun remove() = Wipe.folder(dir)

    /** Galaxy opens its window where this says; it is another place on the desktop than in a game. */
    fun place(prefix: File, desktop: String) = Registry(File(prefix, "user.reg")).set("Software\\Wine\\Explorer", "Desktop", desktop).save()

    /** The end of what Galaxy has written so far, to know what is new. */
    class Watch(prefix: File) {
        private val log = File(prefix, "drive_c/$DATA/logs/GalaxyClient.log")
        private var at = log.length()
        private var text = ""
        /** True once the account is in, false when Galaxy asks for the password. */
        fun signedIn(): Boolean? {
            if (log.length() < at) at = 0
            if (log.isFile) log.inputStream().use { it.skip(at); val b = it.readBytes(); at += b.size; text += String(b, Charsets.ISO_8859_1) }
            return if (IN.containsMatchIn(text)) true else if (OUT.containsMatchIn(text)) false else null
        }
    }
    private val IN = Regex("Successfully signed in|Successfully Signed in", RegexOption.IGNORE_CASE)
    private val OUT = Regex("Showing login form")

    /** The command that starts it without its window. */
    val quiet = listOf(CLIENT, "/hideWindow")
}
