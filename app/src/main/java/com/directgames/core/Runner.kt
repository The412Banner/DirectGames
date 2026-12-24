package com.directgames.core

import android.content.Context
import com.directgames.stores.Galaxy
import com.directgames.stores.Start
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Starts a game and cleans up after it. */
class Runner private constructor(private val process: Process, private val env: Map<String, String>, private val wine: Part, val record: Logs.Run) {
    private val log get() = record.wine
    fun isAlive() = process.isAlive
    /** For another program in the same Windows. */
    fun toJson() = org.json.JSONObject().put("wine", Box64.starter(wine).path).put("env", org.json.JSONObject(env))

    /** Whether a program that is not one of Wine's own helpers is running. */
    fun gameRuns(): Boolean = programs().any { it !in helpers }

    /** The names of all Windows programs that run in this Windows. */
    private fun programs() = processes(env.getValue("WINEPREFIX")).map { pid ->
        runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrDefault("").replace('\\', '/').substringAfterLast('/').lowercase()
    }.filter { it.endsWith(".exe") }

    /** The part that brings the file this start failed on. */
    fun missing(): WindowsPart? = Regex("import_dll Library (\\S+) \\(which is needed by").findAll(runCatching { log.readText() }.getOrDefault("")).firstNotNullOfOrNull { WindowsPart.bringing(it.groupValues[1]) }

    /** What the log says about a start that failed, in plain words. */
    fun reason(): String {
        val text = runCatching { log.readText() }.getOrDefault("")
        Regex("""import_dll Library (\S+) \(which is needed by""").find(text)?.let {
            val dll = it.groupValues[1]
            return "The game needs $dll" + (WindowsPart.bringing(dll)?.let { p -> "\nOptions > Windows components > ${p.title}" } ?: "\nOptions > Run installer")
        }
        if ("does not answer" in text) return "The screen did not answer"
        if ("driver refuses" in text) return "The graphics driver refused to start"
        return "The game ended before it showed a picture"
    }

    private var frozen = false

    /** While [still] says so, everything of the game stands still and needs no processor and no graphics chip. */
    @Synchronized fun freeze(still: () -> Boolean) {
        val to = still()
        if (to == frozen) return
        frozen = to
        val done = HashSet<Int>()
        // A program may start another one while the list is made.
        repeat(3) { processes(env.getValue("WINEPREFIX")).filter(done::add).ifEmpty { return }.forEach { android.os.Process.sendSignal(it, if (to) SIGSTOP else SIGCONT) } }
    }

    /** Ends the game and everything it started. */
    fun stop() {
        freeze { false }
        runCatching { server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS) }
        process.destroy()
        killLeftovers(env.getValue("WINEPREFIX"))
    }

    companion object {
        private const val SIGCONT = 18
        private const val SIGSTOP = 19
        const val SOCKET = "com.directgames.screen"

        fun environment(prefix: File, wine: Part, driver: File?): Map<String, String> {
            val home = File(Paths.run, "home").apply { mkdirs() }
            val temp = File(Paths.run, "tmp").apply { mkdirs() }
            val helpers = File(Paths.files, "helpers")
            val names = File(Paths.run, "lib").apply { mkdirs() }
            // Wine finds our parts under the names it knows.
            for ((name, part) in listOf("libvulkan.so.1" to "libdgvk.so", "libSDL2-2.0.so" to "libdgpads.so")) {
                val link = File(names, name)
                val ours = File(Paths.libraries, part)
                if (runCatching { android.system.Os.readlink(link.path) }.getOrNull() != ours.path) {
                    link.delete()
                    android.system.Os.symlink(ours.path, link.path)
                }
            }
            val fonts = File(helpers, "fonts.conf")
            fonts.writeText(
                "<?xml version=\"1.0\"?><!DOCTYPE fontconfig SYSTEM \"fonts.dtd\"><fontconfig><dir>/system/fonts</dir>" +
                    "<cachedir>${File(temp, "fonts").path}</cachedir></fontconfig>"
            )
            return buildMap {
                put("HOME", home.path)
                put("USER", "player")
                put("TMPDIR", temp.path)
                // Windows then speaks the phone's language, and games that ask it do, too.
                put("LC_ALL", java.util.Locale.getDefault().let { "${it.language}_${it.country.ifEmpty { "US" }}.UTF-8" })
                put("PATH", File(wine.dir, "bin").path + ":/system/bin")
                put("LD_LIBRARY_PATH", listOf(names.path, helpers.path, "/system/lib64").joinToString(":"))
                put("FONTCONFIG_PATH", helpers.path)
                put("WINEPREFIX", prefix.path)
                put("WINEDEBUG", "fixme-all,err+all,-ntoskrnl")
                put("WINEDLLOVERRIDES", "d3d8,d3d9,d3d10core,d3d11,dxgi,d3d12,d3d12core=n,b;" + WindowsFolder.pads.joinToString(",") { it.removeSuffix(".dll") } + "=n,b;winemenubuilder.exe,tabtip.exe,mscoree,mshtml=")
                putAll(Sync.ESYNC.environment)
                if (wine.kind == Kind.ARM) put("HODLL", "libwow64fex.dll")
                put("DG_SOCKET", SOCKET)
                driver?.let { put("DG_DRIVER", it.path) }
                put("TU_DEBUG", "noconform,sysmem")
                if (wine.kind == Kind.X86) putAll(Box64.environment(wine)) else putAll(Presets.usual(Engine.FEX).environment)
                // OpenGL games: our own OpenGL (wine/opengl), with its work on a second core.
                put("WINE_USE_EGL", "1")
                put("mesa_glthread", "true")
                // Its frame graph; our Vulkan part tells it when to show.
                put("GALLIUM_HUD", ".x4.y10.w96.h30fps")
                // Many games read controllers through SDL. Its own raw way gets nothing under Wine in
                // some of them (Balatro); this leads it to XInput, our direct way.
                put("SDL_JOYSTICK_RAWINPUT", "0")
                put("DXVK_LOG_LEVEL", "info")
                put("DXVK_LOG_PATH", "none")
                put("VKD3D_DEBUG", "info")
                // Certificates and time zone come from Android.
                put("SSL_CERT_DIR", "/system/etc/security/cacerts")
                put("TZ", java.util.TimeZone.getDefault().id)
                put("ANDROID_ROOT", "/system")
                put("ANDROID_DATA", "/data")
            }
        }

        /**
         * Starts Wine's server ahead of Wine, with our guard in it (native/extra/share.c): what a program
         * does to a file all games use then stays in its own Windows. Under Box64 the guard has no hold.
         */
        private fun guard(env: Map<String, String>, wine: Part) {
            if (wine.kind != Kind.ARM) return
            val b = ProcessBuilder(wine.program("wineserver"))
            b.environment().apply { clear(); putAll(env); put("DG_SHARED", Paths.files.path); put("LD_PRELOAD", File(Paths.libraries, "libdgshare.so").path) }
            runCatching { b.start().waitFor(5, TimeUnit.SECONDS) }.onFailure { android.util.Log.w("DirectGames", "guard", it) }
        }

        fun server(env: Map<String, String>, wine: Part, option: String): Process {
            val b = ProcessBuilder(wine.program("wineserver") + option)
            b.environment().apply { clear(); putAll(env) }
            return b.start()
        }

        /** Starts [game], or [program] (an installer the user picked) in the game's Windows, or only its [desktop]. */
        fun start(context: Context, game: GameEntry, program: File? = null, extra: Set<WindowsPart> = emptySet(), desktop: Boolean = false, ready: (() -> Start)? = null, says: (String) -> Unit = {}): Runner {
            val exe = program ?: File(game.exe)
            if (!exe.isFile && !desktop) throw IOException("The game's file is gone. Is the SD card in?")
            fun part(t: PartType) = Components.chosen(t, game.parts[t])
            val wine = part(PartType.WINE) ?: throw IOException("Wine is missing")
            val fex = part(PartType.FEX) ?: throw IOException("The translator is missing")
            val driver = part(PartType.DRIVER)
            val box64 = part(PartType.BOX64)
            val dxvk = Components.chosen(PartType.DXVK, game.parts[PartType.DXVK], phoneDriver = driver == null)
            val vkd3d = part(PartType.VKD3D)
            Paths.run.mkdirs()
            val galaxy = Galaxy.on(game) && Galaxy.here && Galaxy.installed(game)
            val windowsParts = (windowsParts(game) + extra).filter { it.installed }.toSet()
            val prefix = WindowsFolder.prepare(game, wine, fex, box64, dxvk, vkd3d, windowsParts)
            val drives = Drives.of(context, game).also { Drives.link(prefix, it) }
            if (program != null || desktop && wine.kind == Kind.X86) WindowsFolder.loosen(game)
            // The store of the game has its say as soon as the game's Windows is there.
            val store = ready?.invoke()
            // On the desktop the user starts Galaxy himself; its sign-in is there, too.
            if (galaxy && desktop) runCatching { com.directgames.stores.Launch.prepare(game) }
            if (galaxy) Galaxy.place(prefix, if (desktop) "shell" else "dg")

            val env = environment(prefix, wine, driver?.let { Components.driverFile(it.dir) }).toMutableMap()
            val caches = caches(game).apply { mkdirs() }
            // Turnip keeps finished shaders by itself, but on Android only when told to.
            env["MESA_SHADER_CACHE_DIR"] = caches.path
            env["MESA_SHADER_CACHE_DISABLE"] = "false"
            env["MESA_SHADER_CACHE_MAX_SIZE"] = "1G"
            // For the phone's own driver our Vulkan part does it.
            if (driver == null) env["DG_SHADERS"] = caches.path
            val preset = Presets.of(Engine.FEX, game)
            val pc = wine.kind == Kind.X86
            val own32 = !pc && Presets.boxed(game) && box64 != null
            if (own32) env["HODLL"] = "wowbox64.dll"
            // FEX's settings always: it helps out where Box64EC has nothing for 32-bit programs.
            for (e in if (pc) setOf(Engine.BOX64) else setOf(Engine.FEX, fex.engine) + if (own32) setOf(Engine.BOX64) else emptySet()) env += Presets.of(e, game).environment
            // Translated program code, too; it fits only the translator that made it, and how it was told to.
            if (!pc) {
            env["FEX_DISKCACHE"] = "1"
            env["FEX_DISKCACHEPATH"] = WindowsFolder.path(File(caches, "code-" + fex.dir.name + if (preset === Presets.usual(Engine.FEX)) "" else "-" + preset.id.lowercase()).apply { mkdirs() }) + "\\"
            env["FEX_DISKCACHEMAXFILESIZE"] = "1073741824"
            }
            env["DXVK_STATE_CACHE_PATH"] = WindowsFolder.path(caches)
            // DirectX 12 starts all over when it finds another driver's file, so each driver has its own.
            env["VKD3D_SHADER_CACHE_PATH"] = WindowsFolder.path(File(caches, "dx12-" + (driver?.dir?.name ?: "phone")).apply { mkdirs() })
            val size = size(game)
            val sync = Sync.of(game)
            env -= Sync.names
            env += sync.environment
            env += com.directgames.play.Pads.environment()
            val own = windowsParts.flatMap { it.overrides() }
            if (own.isNotEmpty()) env["WINEDLLOVERRIDES"] = own.joinToString(",") + "=n,b;" + env["WINEDLLOVERRIDES"]
            val screen = context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
            env += DirectX.environment(game, size.split('x').let { it[0].toInt() to it[1].toInt() }, screen.width() to screen.height())
            env += Mali.environment(game, driver)
            Mali.card(game)?.let { env["DXVK_CONFIG"] = listOfNotNull(env["DXVK_CONFIG"], it).joinToString("; ") }
            DirectX.wrapper(game)?.let { env["WINEDLLOVERRIDES"] = "ddraw=n,b;" + env["WINEDLLOVERRIDES"]; env["CNC_DDRAW_CONFIG_FILE"] = "C:\\windows\\syswow64\\ddraw.ini" }

            // A mod loader or wrapper lies beside the game under the name of one of Windows' own files.
            val beside = besideGame((store?.exe ?: exe).parentFile)
            if (beside.isNotEmpty()) env["WINEDLLOVERRIDES"] = beside.joinToString(",") + "=n,b;" + env["WINEDLLOVERRIDES"]

            // Our Vulkan part offers it, and DXVK then tells games.
            if (Hdr.on(context)) { env["DG_HDR"] = "1"; env["DXVK_HDR"] = "1" }

            store?.let { s ->
                env += s.env
                if (s.overrides.isNotEmpty()) env["WINEDLLOVERRIDES"] = s.overrides.joinToString(";") + ";" + env["WINEDLLOVERRIDES"]
            }
            val (typed, plain) = startOptions(game.arguments)
            val arguments = store?.arguments ?: plain
            // The user's say about libraries comes on top of ours instead of in its place.
            val mine = variables(game.variables) + typed
            env += mine - "WINEDLLOVERRIDES"
            env["WINEDLLOVERRIDES"] = overrides(env["WINEDLLOVERRIDES"], exe.name, mine["WINEDLLOVERRIDES"])

            val record = Logs.begin(
                context, game,
                "DirectGames ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}\n" +
                    "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}, ${Phone.current.gpu}\n" +
                    "Wine: ${wine.name}\nDriver: ${driver?.name ?: Components.PHONE_DRIVER}\nDXVK: ${dxvk?.name}\nVKD3D: ${vkd3d?.name}\nTranslator: ${if (pc) "${Box64.NAME}, ${Presets.of(Engine.BOX64, game).title}" else "${fex.name}, ${Presets.of(fex.engine, game).title}"}\n32-bit programs: ${if (pc) "the same" else if (own32) "${box64!!.name}, ${Presets.of(Engine.BOX64, game).title}" else if (fex.engine == Engine.BOX64) "FEX, ${preset.title}" else "the same"}\nSync: ${sync.title}\nFrom the game's folder: ${beside.joinToString().ifEmpty { "nothing" }}\nDirectX: ${DirectX.entries.joinToString { "${it.title} ${it.name(it.of(game))}" }}\n${if (Mali.here) "Mali: ${Mali.entries.filter { it.of(game) != it.usual }.joinToString { "${it.title} ${it.of(game)}" }.ifEmpty { "as usual" }}\n" else ""}Windows components: ${windowsParts.joinToString { it.title }.ifEmpty { "Wine's own" }}\n" +
                    "Program: ${exe.path} ${if (program == null) game.arguments else ""}\nVariables: ${(variables(game.variables) + typed).entries.joinToString(" ")}\nSize: $size\n\n"
            )
            val log = record.wine
            record.dir?.let { d ->
                if (typed["WINEDEBUG"] == null && variables(game.variables)["WINEDEBUG"] == null) env["WINEDEBUG"] = "err+all,fixme+all,-ntoskrnl,fixme-keyboard,+loaddll,+timestamp"
                env["DXVK_LOG_PATH"] = WindowsFolder.path(d)
            }
            val what = when {
                store?.instead != null -> store.instead
                exe.extension.equals("msi", true) -> listOf("msiexec", "/i", WindowsFolder.path(exe))
                exe.extension.equals("bat", true) || exe.extension.equals("cmd", true) -> listOf("cmd", "/c", WindowsFolder.path(exe))
                else -> listOf(WindowsFolder.path(store?.exe ?: exe)) + if (program == null) arguments else emptyList()
            }
            // By this name Wine knows the desktop that has a taskbar and a Start menu.
            val command = wine.program("wine") + "explorer" + if (desktop) listOf("/desktop=shell,$size", "C:\\windows\\stay.exe") else listOf("/desktop=dg,$size") + what
            if (desktop) {
                val own = drives.firstOrNull { it.letter == 'g' }?.folder
                val seen = own?.let { exe.path.removePrefix(it.path + "/") }?.takeIf { it != exe.path && exe.isFile }?.let { "G:\\" + it.replace('/', '\\') }
                WindowsDesktop.prepare(prefix, File(Paths.files, "extras/windows"), game.name, seen, drives.map { it.name to "${it.letter.uppercase()}:\\" })
            }
            guard(env, wine)
            store?.setup?.takeIf { it.isNotEmpty() }?.let { runOnce(File(game.folder, "setup.txt"), it, store.dir, env, wine, log) }
            if (galaxy && !desktop && program == null) return beside(prefix, command, env, wine, size, record, (store?.dir ?: exe.parentFile)!!, says)
            val b = ProcessBuilder(command).directory(store?.instead?.firstOrNull()?.takeIf { it.startsWith("C:\\") }?.let { File(prefix, "drive_c/" + it.substring(3).substringBeforeLast('\\').replace('\\', '/')) }?.takeIf { it.isDirectory } ?: (store?.dir ?: exe.parentFile)?.takeIf { it.isDirectory } ?: prefix).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            b.environment().apply { clear(); putAll(env) }
            return Runner(b.start(), env, wine, record)
        }

        /** Starts GOG Galaxy, waits until the account is in, then the game in the same Windows. */
        private fun beside(prefix: File, game: List<String>, env: Map<String, String>, wine: Part, size: String, record: Logs.Run, dir: File, says: (String) -> Unit): Runner {
            fun run(command: List<String>, at: File) = ProcessBuilder(command).directory(at).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(record.wine)).also { it.environment().apply { clear(); putAll(env) } }.start()
            says("Starting GOG Galaxy")
            // This one keeps the desktop open, whoever comes and goes on it.
            Sharing.link(File(prefix, "drive_c/windows/stay.exe"), File(Paths.files, "extras/windows/stay.exe"))
            val explorer = wine.program("wine") + "explorer" + "/desktop=dg,$size"
            val r = Runner(run(explorer + "C:\\windows\\stay.exe", prefix), env, wine, record)
            // Two that open the desktop at the same time get in each other's way.
            val open = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < open && r.isAlive() && "stay.exe" !in r.programs()) Thread.sleep(100)
            val watch = Galaxy.Watch(prefix)
            run(explorer + Galaxy.quiet, prefix)
            val until = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < until && r.isAlive() && watch.signedIn() == null) Thread.sleep(250)
            says("")
            run(game, dir)
            return r
        }

        /** Runs one program in [game]'s Windows out of sight and waits for everything it started. */
        fun tool(game: GameEntry, command: List<String>, seconds: Long) {
            val wine = Components.chosen(PartType.WINE, game.parts[PartType.WINE]) ?: throw IOException("Wine is missing")
            val prefix = File(game.folder, "windows")
            val env = environment(prefix, wine, null) - "DG_SOCKET"
            val log = File(Paths.run.apply { mkdirs() }, "tool.log")
            guard(env, wine)
            val b = ProcessBuilder(wine.program("wine") + command).directory(prefix).redirectErrorStream(true).redirectOutput(log)
            b.environment().apply { clear(); putAll(env) }
            val p = b.start()
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) p.destroyForcibly()
            // Services end by themselves; whatever does not is ended, and the registry is written.
            val end = server(env, wine, "-w")
            if (!end.waitFor(15, TimeUnit.SECONDS)) { end.destroy(); server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS); server(env, wine, "-w").waitFor(10, TimeUnit.SECONDS) }
            killLeftovers(prefix.path)
        }

        /** A store's own setup of the game (registry entries and the like): once in each Windows, out of sight. */
        private fun runOnce(done: File, all: List<List<String>>, dir: File, env: Map<String, String>, wine: Part, log: File) {
            val mark = all.toString().hashCode().toString(16)
            if (done.takeIf { it.isFile }?.readText() == mark) return
            for (c in all) {
                val program = if (c[0].startsWith("/")) WindowsFolder.path(File(c[0])) else c[0]
                val b = ProcessBuilder(wine.program("wine") + program + c.drop(1)).directory(dir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
                b.environment().apply { clear(); putAll(env - "DG_SOCKET") }
                val p = b.start()
                if (!p.waitFor(120, TimeUnit.SECONDS)) p.destroyForcibly()
            }
            done.writeText(mark)
        }

        /** Sets up [game]'s Windows without starting anything. */
        fun makeWindows(game: GameEntry) {
            fun part(t: PartType) = Components.chosen(t, game.parts[t])
            val wine = part(PartType.WINE) ?: throw IOException("Wine is missing")
            val fex = part(PartType.FEX) ?: throw IOException("The translator is missing")
            Paths.run.mkdirs()
            WindowsFolder.prepare(game, wine, fex, part(PartType.BOX64), Components.chosen(PartType.DXVK, game.parts[PartType.DXVK], phoneDriver = part(PartType.DRIVER) == null), part(PartType.VKD3D), windowsParts(game).filter { it.installed }.toSet())
        }

        /** The Windows components a game gets: the user's choice, or what its files ask for. */
        fun windowsParts(game: GameEntry): Set<WindowsPart> {
            game.windowsParts?.let { return it }
            val wine = Components.chosen(PartType.WINE, game.parts[PartType.WINE]) ?: return emptySet()
            val exe = File(game.exe)
            val builtin = if (ExeInfo.is64Bit(exe) == false) "i386-windows" to "syswow64" else wine.kind.windows to "system32"
            return WindowsPart.needed(exe) { File(wine.dir, "lib/wine/${builtin.first}/$it").isFile || File(Paths.files, "extras/${builtin.second}/$it").isFile }
        }

        /** The files Bannerlator's "Prefer game-folder DLLs" is for, where a game brings them; graphics ones are DXVK's. */
        internal fun besideGame(dir: File?): List<String> {
            val here = dir?.list().orEmpty().map { it.lowercase() }.toSet()
            return listOf("version", "winmm", "dinput", "dinput8", "dsound", "xinput1_3", "msacm32", "dbghelp", "winhttp").filter { "$it.dll" in here }
        }

        /** [ours] with what is known about the program [exe] and what the user wants; of two for one name Wine takes the later. */
        internal fun overrides(ours: String?, exe: String, users: String?): String = listOfNotNull(
            ours,
            // The Crew 2 brings D3DGear, a recorder whose hook ends the game at its first picture (as in Bannerlator).
            "d3dgear64=".takeIf { exe.lowercase() in setOf("thecrew2.exe", "thecrew2_be.exe") },
            users?.trim()?.trim(';')?.ifEmpty { null },
        ).joinToString(";")

        fun caches(game: GameEntry) = File(game.folder, "cache")

        /** The game has left a list of its shaders. */
        fun knowsShaders(game: GameEntry) = caches(game).listFiles().orEmpty().any { it.name.endsWith(".dxvk-cache") && it.length() > 4096 }

        fun size(game: GameEntry) = game.size ?: Settings.size ?: GameEntry.DEFAULT_SIZE

        private val variable = Regex("([A-Za-z_][A-Za-z0-9_]*)=(.*)")

        /** NAME=value, one per line; anything else is passed over. */
        fun variables(text: String): Map<String, String> = text.lines().mapNotNull { variable.matchEntire(it.trim()) }.associate { it.groupValues[1] to it.groupValues[2].trim().removeSurrounding("\"") }

        /** Start options as Steam takes them too: NAME=value %command% -option. */
        fun startOptions(text: String): Pair<Map<String, String>, List<String>> {
            val all = split(text)
            val first = all.indexOf("%command%")
            val before = if (first >= 0) all.take(first) else all.takeWhile { variable.matches(it) }
            return before.mapNotNull { variable.matchEntire(it) }.associate { it.groupValues[1] to it.groupValues[2] } to all.drop(if (first >= 0) first + 1 else before.size)
        }

        /** Splits arguments at spaces, keeping "quoted parts" together. */
        fun split(text: String): List<String> = Regex("(?:[^\\s\"]|\"[^\"]*\"?)+").findAll(text).map { it.value.replace("\"", "") }.toList()

        private val helpers = setOf("explorer.exe", "services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "rpcss.exe", "lsass.exe", "tabtip.exe", "wineboot.exe", "conhost.exe", "start.exe", "spoolsv.exe", "wineserver.exe", "stay.exe") + Galaxy.programs

        /** Every process of ours that works in [prefix]. */
        private fun processes(prefix: String): List<Int> {
            val mark = "WINEPREFIX=$prefix"
            return File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.filter { pid ->
                pid != android.os.Process.myPid() && runCatching { File("/proc/$pid/environ").readText() }.getOrNull()?.split('\u0000')?.contains(mark) == true
            }
        }

        fun killLeftovers(prefix: String) = processes(prefix).forEach { android.os.Process.killProcess(it) }
    }
}
