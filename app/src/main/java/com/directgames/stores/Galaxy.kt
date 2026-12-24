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
        val setup = File(Paths.files, "galaxy-setup.exe")
        try {
            val found = File(drive(game), "$PROGRAM/GalaxyClient.exe").isFile
            val first = !here && !found
            if (first) { says("GOG Galaxy"); load(setup, progress) }
            says("Installing")
            progress(-1f)
            Runner.makeWindows(game)
            val c = drive(game)
            if (first) {
                // Links to one that was taken off the phone.
                for (at in listOf(PROGRAM, "$DATA/redists")) File(c, at).toPath().let { if (Files.isSymbolicLink(it)) Files.delete(it) }
                Runner.tool(game, listOf(WindowsFolder.path(setup), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/SP-"), 300)
                if (!File(c, "$PROGRAM/GalaxyClient.exe").isFile) throw IOException("GOG Galaxy did not install")
            }
            runtime(File(c, PROGRAM), progress)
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

    /**
     * Microsoft's own Visual C++ files beside Galaxy's programs, for Galaxy alone: with Wine's its
     * connection to its helper breaks (an exception inside another one), and Wine has no mfc140u.
     */
    private fun runtime(program: File, progress: (Float) -> Unit) {
        val to = listOf(program, File(program.parentFile!!.parentFile, "$DATA/redists"))
        if (to.all { File(it, "vcruntime140.dll").isFile && File(it, "mfc140u.dll").isFile }) return
        val all = Components.open("https://download.visualstudio.microsoft.com/download/pr/c5d455ba-0384-409f-a5c4-c8faba4b0205/7ACA0477C32519E54D888102ECF02495C8C05F83D61858A73BF75958DDC29835/VC_redist.x64.exe").use { it.readBytes() }
        if (MessageDigest.getInstance("SHA-256").digest(all).joinToString("") { "%02x".format(it) } != "7aca0477c32519e54d888102ecf02495c8c05f83d61858a73bf75958ddc29835") throw IOException("The download is damaged")
        for (d in to) WindowsPart.take(all, RUNTIME, d, "amd64")
        progress(-1f)
    }

    internal const val RUNTIME = "(?:msvcp|vcruntime|concrt|vccorlib|mfc)140(?:_[a-z0-9_]+?)?"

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

    /** Listens to what Galaxy writes from now on. */
    class Watch(prefix: File) {
        private class Tail(private val log: File) {
            private var at = log.length()
            private var text = ""
            fun has(what: String): Boolean {
                if (log.length() < at) at = 0
                if (log.isFile) log.inputStream().use { it.skip(at); val b = it.readBytes(); at += b.size; text = (text + String(b, Charsets.ISO_8859_1)).takeLast(200_000) }
                return what in text
            }
        }
        private val logs = File(prefix, "drive_c/$DATA/logs")
        private val client = Tail(File(logs, "GalaxyClient.log"))
        private val helper = Tail(File(logs, "CommunicationService.log"))
        /** True once games can ask for the account, false when Galaxy wants the password. */
        fun signedIn(): Boolean? = if (helper.has("Succeeded to sign in")) true else if (client.has("Showing login form")) false else null
    }

    /** The command that starts it without its window. */
    val quiet = listOf(CLIENT, "/hideWindow")
}
