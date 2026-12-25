package com.directgames.stores

import android.content.Context
import com.directgames.core.GameEntry
import com.directgames.core.Paths
import com.directgames.core.Registry
import com.directgames.core.Sharing
import com.directgames.core.WindowsFolder
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

/**
 * GOG games sign in, meet other players and unlock achievements through GOG Galaxy. Here comet
 * (native/comet) answers in its place with the account of the GOG store, so nobody needs Galaxy.
 */
object Galaxy {
    private const val DATA = "ProgramData/GOG.com/Galaxy"
    private const val SERVICE = "System\\ControlSet001\\Services\\GalaxyCommunication"

    fun on(game: GameEntry) = game.origin?.store == StoreId.GOG && game.origin.options["online"] != "off"

    private val dir get() = File(Paths.files, "galaxy")
    private fun args() = JSONObject().put("folder", dir.path).put("language", com.directgames.core.Words.locale.toLanguageTag()).put("online", com.directgames.core.Settings.online(StoreId.GOG))

    /** Messages come in while the friends are open outside a game. */
    fun listen() { runCatching { Shelf.store(StoreId.GOG).ask("listen", args()) } }
    fun quiet() { runCatching { Shelf.store(StoreId.GOG).ask("quiet") } }

    /** Lets comet answer from now on, and gives [prefix] what [game] looks for before it asks. */
    fun start(context: Context, game: GameEntry, prefix: File) {
        val redist = File(Shelf.store(StoreId.GOG).ask("galaxy", args().put("app", game.origin!!.app)) as String)
        // GOG's libraries for playing with others: one copy for all games.
        val at = File(prefix, "drive_c/$DATA/redists")
        if (Files.isSymbolicLink(at.toPath()) || !at.exists()) { at.parentFile!!.mkdirs(); Sharing.link(at, redist) }
        // Games first look for Galaxy's Windows service and wake it. Wine's own spooler, which only waits, stands there under that name.
        val registry = File(prefix, "system.reg")
        val head = "[" + SERVICE.replace("\\", "\\\\") + "]"
        val there = registry.useLines(Charsets.ISO_8859_1) { l -> l.dropWhile { !it.startsWith(head, true) }.drop(1).takeWhile { !it.startsWith("[") }.any { "spoolsv.exe" in it } }
        if (!there) Registry(registry)
            .set(SERVICE, "DisplayName", "GalaxyCommunication").set(SERVICE, "ImagePath", "C:\\windows\\system32\\spoolsv.exe").set(SERVICE, "ObjectName", "LocalSystem")
            .raw(SERVICE, "ErrorControl", "dword:00000001").raw(SERVICE, "Start", "dword:00000003").raw(SERVICE, "Type", "dword:00000010").save()
        File(dir, "GalaxyCommunication.exe").delete()
    }
}
