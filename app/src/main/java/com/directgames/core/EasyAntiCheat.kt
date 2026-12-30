package com.directgames.core

import com.directgames.stores.Engine as Stores
import com.directgames.stores.Owned
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Easy Anti-Cheat the way its makers and Valve meant it for systems like this one: Valve's "Proton
 * EasyAntiCheat Runtime" and a game whose maker has switched it on for Linux. Nothing of it is changed.
 *
 * Its starter looks into the game's process as only a real Linux can be asked to; so the game runs in x86-64
 * Wine for Linux with a small Linux around it, translated by FEX (native/fexlinux). It also looks at the game's
 * parent, so our own starter (native/extra/parent.c) stays until everything has ended.
 */
object EasyAntiCheat {
    /** This file lies in the folder of a Wine that is made for Linux. */
    const val MARK = "linux.txt"
    private const val RUNTIME = "1826330"

    // ---- its Linux: Wine, a few libraries and FEX in one package, fetched when a game asks for it the first time

    private val linux get() = File(Paths.files, "linux")
    /** native/fexlinux/pack.sh makes it; another version is replaced. */
    private const val VERSION = "2"
    private const val ADDRESS = "https://github.com/The412Banner/Nightlies/releases/download/directgames-parts/linux-$VERSION.tar.zst"
    private const val SUM = "91d7a9444ef7be2109f0db1dba9c84571a46cd16c787837ade25195715ae2dbb"
    /** Bytes to fetch. */
    const val SIZE = 135627975L
    private const val FOLDER = "Wine-11.0-19.12-Linux"
    /** Under this name a game has it; it stands in no list to pick from. */
    const val WINE = "DroidDeck-Proton 11-19.12 x86-64 Linux"
    val here get() = runCatching { File(linux, "version").readText().trim() == VERSION }.getOrDefault(false)
    val wine get() = if (here) Part(PartType.WINE, WINE, File(linux, FOLDER), true, false) else null

    @Synchronized private fun install(progress: (Float) -> Unit) {
        if (here) return
        val new = File(Paths.files, "linux.new")
        try {
            Wipe.folder(new)
            val sum = java.security.MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(Components.open(ADDRESS), sum).use { from ->
                Archive.unpack(from, new) { progress((it.toFloat() / SIZE).coerceAtMost(1f)) }
                val rest = ByteArray(1 shl 16); while (from.read(rest) >= 0) Unit
            }
            if (sum.digest().joinToString("") { "%02x".format(it) } != SUM) throw IOException("The download is damaged")
            for (f in File(new, "fex/bin").listFiles().orEmpty()) { place(f, Paths.name); f.setExecutable(true, true) }
            Wipe.folder(linux)
            if (!new.renameTo(linux)) throw IOException("Not enough space")
        } finally { Wipe.folder(new) }
    }

    /** A Linux program names its loader by the full path, so FEX is told where it lies in this copy of the app. */
    internal fun place(f: File, name: String) { val b = f.readBytes(); if (place(b, name)) f.writeBytes(b) }
    private fun place(b: ByteArray, name: String): Boolean {
        val from = "/data/data/com.directgames${"/".repeat(32)}files/".toByteArray()
        val to = "/data/data/$name".padEnd(from.size - 6, '/').toByteArray() + "files/".toByteArray()
        if (to.size != from.size) throw IOException("$name is too long")
        var n = 0; var i = 0
        while (i <= b.size - from.size) if (b[i] == from[0] && from.indices.all { b[i + it] == from[it] }) { to.copyInto(b, i); n++; i += from.size } else i++
        return n > 0
    }

    // ---- the games

    private val runtime get() = File(Paths.files, "stores/parts/eac")
    private val ready get() = File(runtime, "v2/lib64/easyanticheat_x64.so").isFile

    private val seen = ConcurrentHashMap<String, Boolean>()
    /** Whether the game brings it: its folder lies beside the program or in one of the three folders above. */
    fun there(game: GameEntry): Boolean = game.app == null && game.exe.isNotEmpty() && seen.getOrPut(game.exe) {
        generateSequence(File(game.exe).parentFile) { it.parentFile }.take(4).any { File(it, "EasyAntiCheat/Settings.json").isFile }
    }

    /**
     * Which of Steam's games it is. Steam gives this to what it starts, and that is the start of Easy Anti-Cheat;
     * it starts the game past Windows, and Windows' variables are lost on that way (kernelbase/process.c of that
     * Wine says so). Those of the whole Wine are not. Without them Steam's part in the game says there is no Steam
     * (Dead by Daylight: "Steam offline"); VRChat knows its own number.
     */
    fun steam(o: com.directgames.stores.Origin?): Map<String, String> = if (o?.store != com.directgames.stores.StoreId.STEAM) emptyMap() else mapOf("SteamAppId" to o.app, "SteamGameId" to o.app, "SteamOverlayGameId" to o.app)

    /** The driver that comes with it is Turnip, for Adreno 600 and newer. */
    fun on(game: GameEntry): Boolean = Phone.current.wantsTurnip && there(game)

    private val told get() = File(Paths.files, "stores/parts/eac.txt")
    /** The user is asked before the first game of this kind, and when there is something to fetch. */
    fun asks(game: GameEntry): Boolean = on(game) && (!here || !told.isFile)
    fun agreed() { told.parentFile!!.mkdirs(); told.writeText("1") }

    fun with(game: GameEntry): GameEntry = if (on(game)) game.copy(parts = game.parts + (PartType.WINE to wine!!.name)) else game

    /** Gets what is missing: its Linux once, and the runtime from Steam, as Steam itself would; that one is looked after every few days. */
    fun bring(online: Boolean, at: (String, Float) -> Unit) {
        if (!here) { at("Easy Anti-Cheat", 0f); install { at("Easy Anti-Cheat", it) } }
        val note = File(runtime, ".directgames.json")
        if (ready && (!online || System.currentTimeMillis() - note.lastModified() < 3 * 86_400_000L)) return
        val steam = Shelf.store(StoreId.STEAM)
        if (steam.account == null) { if (ready) return; throw IOException("Sign in to Steam first") }
        at("Easy Anti-Cheat", 0f)
        Stores.watch("eac", object : Stores.Watcher { override fun at(done: Long, total: Long) = at("Easy Anti-Cheat", if (total > 0) done.toFloat() / total else 0f); override fun says(what: String?) {} })
        try {
            steam.install(Owned(StoreId.STEAM, JSONObject().put("app", RUNTIME).put("title", "Proton EasyAntiCheat Runtime").put("data", JSONObject().put("os", "linux").put("port", true))), runtime.apply { mkdirs() }, null, emptyList(), "eac")
            note.setLastModified(System.currentTimeMillis())
        } catch (e: Exception) {
            // What is here still works, most of the time.
            if (!ready) throw e
            android.util.Log.w("DirectGames", "eac", e)
        } finally { Stores.watch("eac", null) }
        if (!ready) throw IOException("Easy Anti-Cheat could not be loaded: Steam")
    }

    /** A program for x86-64 Linux at [path], with a parent that stays; Wine's server needs none and is waited for. */
    fun start(before: List<String>, path: String): List<String> =
        (if (path.endsWith("/wineserver")) emptyList() else listOf(File(Paths.libraries, "libdgparent.so").path)) + before + File(linux, "fex/bin/FEX").path + path

    /**
     * Sound: Wine for Linux cannot reach Android's. Its driver hands everything to this helper
     * (The412Banner/directaudio, "relay"). It carries the game's mark, so it stops and ends with the game.
     */
    fun sound(env: Map<String, String>, log: File) {
        val at = File(env.getValue("XDG_RUNTIME_DIR"), "directaudio-relay").apply { delete() }
        runCatching {
            val b = ProcessBuilder(File(Paths.libraries, "libdirectaudiorelay.so").path, "--socket", at.path).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            b.environment().apply { clear(); put("PATH", "/system/bin"); put("WINEPREFIX", env.getValue("WINEPREFIX")) }
            b.start()
            val until = System.currentTimeMillis() + 2000
            while (!at.exists() && System.currentTimeMillis() < until) Thread.sleep(20)
        }.onFailure { android.util.Log.w("DirectGames", "sound", it) }
    }

    /** A Linux program looks for the network's names in files; Android has none, and the network may be another one today. */
    fun network(context: android.content.Context, env: Map<String, String>) {
        val etc = File(linux, "root/etc")
        File(etc, "resolv.conf").writeText(Net.resolver(Net.servers(context), env["DG_IPV4"] == "1"))
        File(etc, "hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
        for (path in RENEWED) File(linux, path).let { f ->
            val program = f.parentFile!!.name == "bin"
            renew(f, context.assets.open("linux/${f.name}").use { it.readBytes() }.also { if (program) place(it, Paths.name) }, program)
        }
    }

    /**
     * Newer than in the package (wine/fixes.py, workflow fexwine). Wine's list of network cards: the old one never answered
     * on phones that keep strictly to Android's rules, and Steam waited for ever (native/fexlinux/addresses.c). And lists
     * that several threads add to: Halo Infinite got one's unfinished part and crashed. And FEX (workflow fexlinux, then
     * as native/fexlinux/pack.sh does it): Steam's browser took half a minute for its first page.
     */
    private val RENEWED = listOf("$FOLDER/lib/wine/x86_64-unix/nsiproxy.so", "$FOLDER/lib/wine/x86_64-windows/concrt140.dll", "fex/bin/FEX")

    internal fun renew(f: File, new: ByteArray, program: Boolean = false) {
        if (f.length() == new.size.toLong() && f.readBytes().contentEquals(new)) return
        val beside = File(f.path + ".new").apply { writeBytes(new); if (program) setExecutable(true, true) }
        if (!beside.renameTo(f)) throw IOException("${f.name}: not written")
    }

    /** What is Android's in the surroundings goes, and the small Linux comes. */
    fun environment(env: MutableMap<String, String>) {
        for (n in listOf("LD_LIBRARY_PATH", "LD_PRELOAD", "SSL_CERT_DIR", "WINE_USE_EGL", "GALLIUM_HUD")) env.remove(n)
        val fex = File(linux, "fex")
        val room = File(linux, "room").apply { for (d in listOf("tmp", "shm")) File(this, d).mkdirs() }
        val own = File(linux, "home").apply { for (d in listOf("data", "config")) File(this, d).mkdirs() }
        File(fex, "share/fex-emu/ThunksDB.json").takeIf { it.isFile }?.copyTo(File(own, "config/ThunksDB.json"), overwrite = true)
        // Linux programs know the computer by this; it stays the same, as everything a game can ask for.
        File(linux, "root/etc/machine-id").let { f -> val id = Identity.network + "\n"; if (runCatching { f.readText() }.getOrNull() != id) f.writeText(id) }
        val bridge = File(own, "bridge.json").apply { writeText("{\"ThunksDB\":{\"Vulkan\":1}}") }
        env += mapOf(
            "PATH" to env.getValue("PATH").substringBefore(':') + ":/usr/bin:/bin",
            "LC_ALL" to "C.UTF-8", "LANG" to "C.UTF-8",
            "FEX_ROOTFS" to File(linux, "root").path, "FEX_SILENTLOG" to "1",
            "FEX_APP_DATA_LOCATION" to File(own, "data").path + "/", "FEX_APP_CONFIG_LOCATION" to File(own, "config").path + "/",
            "FEX_THUNKHOSTLIBS" to File(fex, "lib/fex-emu/HostThunks").path, "FEX_THUNKGUESTLIBS" to File(fex, "share/fex-emu/GuestThunks").path, "FEX_THUNKCONFIG" to bridge.path,
            "DG_ROOM" to room.path, "XDG_RUNTIME_DIR" to File(room, "tmp").path,
            // The same driver, made for Linux.
            "DG_DRIVER" to File(fex, "lib/libvulkan_freedreno.so").path,
            "PROTON_EAC_RUNTIME" to runtime.path,
        )
    }
}
