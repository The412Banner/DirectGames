package com.directgames.core

import android.content.Context
import com.directgames.stores.Ea
import com.directgames.stores.Galaxy
import com.directgames.stores.Start
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Starts a game and cleans up after it. */
class Runner private constructor(private val process: Process, private val env: Map<String, String>, private val wine: Part, val record: Logs.Run, /** What tells Wine the desktop, see [start]. */ private val desk: String, /** What the game runs with. */ val facts: List<Pair<String, String>>, private val game: String) {
    /** Where its sound can be taken for a television. */
    val sounds get() = env["DG_EARS"]?.let(::File)
    private val log get() = record.wine
    /** Easy Anti-Cheat's starter ends when the game runs, and Wine's desktop with it. */
    fun isAlive() = process.isAlive || wine.kind == Kind.LINUX && gameRuns()
    /** For another program in the same Windows. */
    fun toJson() = org.json.JSONObject().put("wine", Box64.starter(wine).path).put("env", org.json.JSONObject(env))

    /** Whether a program that is not one of Wine's own helpers is running. */
    fun gameRuns(without: Set<String> = emptySet()): Boolean = programs().any { it !in helpers && it !in without }

    /** Windows itself is still on its way: what it sets up first is at work, or its desktop is not there yet. */
    fun starting(): Boolean = programs().let { "wineboot.exe" in it || "explorer.exe" !in it }

    /** The game gets its controller from Steam's client. */
    val asksSteam get() = env["WN_STEAM_INPUT"] == "1"

    /** The names of all Windows programs that run in this Windows. */
    private fun programs() = names(env.getValue("WINEPREFIX"))

    private var looked = 0L
    private var spent = emptyMap<Int, Long>()

    /** The Windows programs that run, in the order in which they came. */
    @Synchronized fun tasks(): List<Task> {
        val now = System.nanoTime()
        val hundredths = (now - looked) / 1e7 * Runtime.getRuntime().availableProcessors()
        val used = HashMap<Int, Long>()
        val all = processes(env.getValue("WINEPREFIX")).sorted().mapNotNull { pid ->
            val name = runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrDefault("").replace('\\', '/').substringAfterLast('/')
            if (!name.endsWith(".exe", true)) return@mapNotNull null
            val time = runCatching { File("/proc/$pid/stat").readText().substringAfterLast(") ").split(' ').let { it[11].toLong() + it[12].toLong() } }.getOrNull() ?: return@mapNotNull null
            val memory = runCatching { File("/proc/$pid/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toLong() / 1024 }.getOrDefault(0)
            used[pid] = time
            Task(pid, name, memory, spent[pid]?.let { ((time - it) / hundredths).toFloat().coerceIn(0f, 1f) }, name.lowercase() in helpers)
        }
        looked = now
        spent = used
        return all
    }

    private var lookedAtCores = 0L
    private var threads = emptyMap<Int, Long>()

    /** How much of each core the game and this app use, from 0 to 1; null at the first look. Android tells apps no more than that. */
    @Synchronized fun cores(count: Int): FloatArray? {
        val now = System.nanoTime()
        val hundredths = (now - lookedAtCores) / 1e7f
        val used = HashMap<Int, Long>()
        val sums = FloatArray(count)
        for (pid in processes(env.getValue("WINEPREFIX")) + android.os.Process.myPid()) for (t in File("/proc/$pid/task").list().orEmpty()) {
            // proc(5): fields 14 and 15 are the time in hundredths of a second, 39 is the core it was on last.
            val f = runCatching { File("/proc/$pid/task/$t/stat").readText().substringAfterLast(") ").split(' ') }.getOrNull() ?: continue
            val time = (f.getOrNull(11)?.toLongOrNull() ?: continue) + (f.getOrNull(12)?.toLongOrNull() ?: 0)
            val id = t.toIntOrNull() ?: continue
            used[id] = time
            val core = f.getOrNull(36)?.toIntOrNull() ?: continue
            if (core in sums.indices) sums[core] += (time - (threads[id] ?: if (lookedAtCores == 0L) time else 0L)).toFloat()
        }
        val first = lookedAtCores == 0L
        lookedAtCores = now
        threads = used
        return if (first) null else FloatArray(count) { (sums[it] / hundredths).coerceIn(0f, 1f) }
    }

    /** The cores it was started on, or has been put on since. */
    @Volatile var plan: Cores.Plan? = null

    /** Puts everything that runs on these cores (null: on all). Also after a pause: Android may have moved it. */
    fun pin(to: Cores.Plan?) {
        plan = to
        val mask = to?.mask ?: Cores.Plan(CpuCores.read().map { it.index }, false).mask
        for (pid in processes(env.getValue("WINEPREFIX"))) runCatching { ProcessBuilder("/system/bin/taskset", "-ap", mask, "$pid").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null"))).start().waitFor(2, TimeUnit.SECONDS) }
    }

    /** Starts another program on the running game's desktop. */
    fun start(what: List<String>) {
        val prefix = File(env.getValue("WINEPREFIX"))
        WindowsDesktop.bring(prefix, File(Paths.files, "extras/windows"))
        val file = what.firstOrNull { it.startsWith("Z:\\") }?.let { File(it.substring(2).replace('\\', '/')) }
        val b = ProcessBuilder(wine.program("wine", Cores.before(plan)) + "explorer" + desk + what).directory(file?.parentFile?.takeIf { it.isDirectory } ?: prefix).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
        b.environment().apply { clear(); putAll(env) }
        b.start()
    }

    /** Ends one program at once, as Windows' own task manager does. */
    fun end(t: Task) { if (t.pid in processes(env.getValue("WINEPREFIX"))) android.os.Process.killProcess(t.pid) }

    /** What every program does right now: the time it has used, its memory, and the threads that have worked most. For the logs: it tells a game that waits from one that is busy. */
    fun doing(): String {
        // utime and stime are in hundredths of a second (proc(5), fields 14 and 15); the name before them may hold anything.
        fun stat(f: File) = runCatching { f.readText().let { t -> Triple(t.substringAfter('(').substringBeforeLast(')'), t.substringAfterLast(") ").split(' '), 0) } }.getOrNull()
        fun List<String>.seconds() = ((getOrNull(11)?.toLongOrNull() ?: 0) + (getOrNull(12)?.toLongOrNull() ?: 0)) / 100.0
        return processes(env.getValue("WINEPREFIX")).joinToString("") { pid ->
            val p = stat(File("/proc/$pid/stat")) ?: return@joinToString ""
            val name = runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrDefault("").replace('\\', '/').substringAfterLast('/').ifEmpty { p.first }
            val memory = runCatching { File("/proc/$pid/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toLong() / 1024 }.getOrDefault(0)
            val head = String.format(java.util.Locale.US, "%s: %.1f s of processor time, %d MB, %s threads\n", name, p.second.seconds(), memory, p.second.getOrNull(17))
            if (name.lowercase() in helpers) head
            // Its first thread is usually the game's own, so that one always.
            else head + File("/proc/$pid/task").listFiles().orEmpty().mapNotNull { t -> stat(File(t, "stat"))?.let { t.name to it } }.sortedByDescending { if (it.first == "$pid") 1e9 else it.second.second.seconds() }.take(12).joinToString("") { (t, s) -> String.format(java.util.Locale.US, "    %s %s %.1f s %s\n", s.first, s.second.first(), s.second.seconds(), waits(pid, t)) }
        }
    }

    /**
     * What the busiest program's threads did for two seconds, for a game that is very slow: how long each ran, and what
     * it waited in when it did not. Says whether the processor is the reason, or a wait.
     */
    fun slow(): String {
        fun ran(pid: Int) = File("/proc/$pid/task").listFiles().orEmpty().mapNotNull { t -> 
            // Not every kernel keeps the exact time; the other one goes in steps of ten milliseconds.
            (runCatching { File(t, "schedstat").readText().substringBefore(' ').toLong() / 1e6 }.getOrNull()
                ?: runCatching { File(t, "stat").readText().substringAfterLast(") ").split(' ').let { (it[11].toLong() + it[12].toLong()) * 10.0 } }.getOrNull())?.let { t.name to it }
        }.toMap()
        val pid = processes(env.getValue("WINEPREFIX")).maxByOrNull { p -> runCatching { File("/proc/$p/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toLong() }.getOrDefault(0) } ?: return ""
        val before = ran(pid)
        val seen = HashMap<String, HashMap<String, Int>>()
        val began = System.nanoTime()
        var rounds = 0
        while (System.nanoTime() - began < 2_000_000_000) {
            for (t in before.keys) {
                val state = runCatching { File("/proc/$pid/task/$t/stat").readText().substringAfterLast(") ").take(1) }.getOrNull() ?: continue
                seen.getOrPut(t) { HashMap() }.merge(if (state == "R") "running" else waits(pid, t).ifEmpty { state }, 1, Int::plus)
            }
            rounds++
            Thread.sleep(15)
        }
        val ms = (System.nanoTime() - began) / 1e6
        val after = ran(pid)
        return "$rounds looks in ${ms.toInt()} ms\n" + before.keys.map { it to (after[it] ?: 0.0) - (before[it] ?: 0.0) }.sortedByDescending { it.second }.take(16).joinToString("") { (t, d) ->
            val name = runCatching { File("/proc/$pid/task/$t/comm").readText().trim() }.getOrDefault("?")
            String.format(java.util.Locale.US, "%s %s: ran %.0f ms; ", name, t, d) + seen[t].orEmpty().entries.sortedByDescending { it.value }.take(4).joinToString(", ") { "${it.key} ${it.value * 100 / rounds.coerceAtLeast(1)} %" } + "\n"
        }
    }

    /** What a thread waits in: a game that stands still for ever says so here. */
    private fun waits(pid: Int, thread: String): String = runCatching {
        val f = File("/proc/$pid/task/$thread/syscall").readText().trim().split(' ')
        val call = f[0].toIntOrNull() ?: return f[0]
        val a = f.drop(1).map { it.removePrefix("0x").toULong(16).toLong() }
        // A length of time in the program's memory.
        fun span(at: Long) = runCatching {
            val b = java.nio.ByteBuffer.wrap(ByteArray(16)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            java.io.RandomAccessFile("/proc/$pid/mem", "r").use { it.seek(at); it.readFully(b.array()) }
            " for ${b.getLong(0) * 1000 + b.getLong(8) / 1_000_000} ms at most"
        }.getOrDefault(" for a time")
        fun file(fd: Int) = runCatching { android.system.Os.readlink("/proc/$pid/fd/$fd").substringAfterLast('/') }.getOrDefault("?")
        when (call) {
            73 -> "ppoll " + runCatching {
                val n = a[1].toInt().coerceIn(0, 6)
                val b = java.nio.ByteBuffer.wrap(ByteArray(n * 8)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                java.io.RandomAccessFile("/proc/$pid/mem", "r").use { it.seek(a[0]); it.readFully(b.array()) }
                (0 until n).joinToString(" ") { file(b.getInt(it * 8)) } + (if (a[1] > n) " and ${a[1] - n} more" else "") + if (a[2] == 0L) " for ever" else span(a[2])
            }.getOrDefault("")
            63, 212, 207 -> "read " + file(a[0].toInt())
            29 -> "ioctl " + file(a[0].toInt())
            98 -> "futex " + java.lang.Long.toHexString(a[0]) + if (a[3] == 0L) " for ever" else if (a[1].toInt() and 0x7f != 0) " until a time" else span(a[3])
            else -> calls[call] ?: "call $call"
        }
    }.getOrDefault("")

    /** The part that brings the file this start failed on. */
    fun missing(): WindowsPart? {
        val text = runCatching { log.readText() }.getOrDefault("")
        return Regex("import_dll Library (\\S+) \\(which is needed by").findAll(text).firstNotNullOfOrNull { WindowsPart.bringing(it.groupValues[1]) }
            ?: WindowsPart.DOTNET.takeIf { NO_DOTNET in text } ?: WindowsPart.ICU.takeIf { WindowsPart.noIcu in text }
    }

    /** The game did not end, it fell over. */
    fun crashed(): Boolean = fell(runCatching { log.readText() }.getOrDefault(""))

    /** What the log says about a start that failed, in plain words. */
    fun reason(place: File? = null) = why(runCatching { log.readText() }.getOrDefault(""), place)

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

    private var stopped = false

    /** Ends the game and everything it started. Only once: later it would hit the same game started anew. */
    @Synchronized fun stop() {
        if (stopped) return
        stopped = true
        freeze { false }
        runCatching { server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS) }
        process.destroy()
        killLeftovers(env.getValue("WINEPREFIX"))
    }

    companion object {
        private const val SIGCONT = 18

        /** The newest start; its game may still be ending. */
        @Volatile private var last: Runner? = null

        private fun names(prefix: String) = processes(prefix).map { pid ->
            runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrDefault("").replace('\\', '/').substringAfterLast('/').lowercase()
        }.filter { it.endsWith(".exe") }

        private const val SIGSTOP = 19
        val SOCKET get() = Paths.name + ".screen"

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
                put("LC_ALL", Words.locale.let { "${it.language}_${it.country.ifEmpty { "US" }}.UTF-8" })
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
                when (wine.kind) { Kind.X86 -> putAll(Box64.environment(wine)); Kind.LINUX -> {}; Kind.ARM -> putAll(Presets.usual(Engine.FEX).environment) }
                // OpenGL games: our own OpenGL (wine/opengl), with its work on a second core.
                put("WINE_USE_EGL", "1")
                put("mesa_glthread", "true")
                // Not on a third one: that is slower here, and Wine cannot catch a fault on it, so some
                // games just disappeared (found in Bannerlator with Wizardry).
                put("GALLIUM_THREAD", "0")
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
                put("DG_NETWORK_ID", Identity.network)
                put("ANDROID_ROOT", "/system")
                put("ANDROID_DATA", "/data")
                if (wine.kind == Kind.LINUX) EasyAntiCheat.environment(this)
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
            // Without it the game runs all the same, and that is how nobody saw for a week that it was never there.
            runCatching { val p = b.start(); if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() != 0) android.util.Log.w("DirectGames", "guard: Wine's server ended with ${p.exitValue()}") }.onFailure { android.util.Log.w("DirectGames", "guard", it) }
        }

        fun server(env: Map<String, String>, wine: Part, option: String): Process {
            val b = ProcessBuilder(wine.program("wineserver") + option)
            b.environment().apply { clear(); putAll(env) }
            return b.start()
        }

        /** Starts [game], or [program] (an installer the user picked) in the game's Windows, or only its [desktop]. */
        fun start(context: Context, game: GameEntry, program: File? = null, extra: Set<WindowsPart> = emptySet(), desktop: Boolean = false, say: (String) -> Unit = {}, ready: (() -> Start)? = null): Runner {
            // Closed a moment ago and started again: the old one ends first.
            last?.takeIf { it.game == game.id }?.stop()
            val exe = program ?: File(game.exe)
            if (!exe.isFile && !desktop) throw IOException("The game's file is gone. Is the SD card in?")
            fun part(t: PartType) = Components.chosen(t, game.parts[t])
            val wine = part(PartType.WINE) ?: throw IOException("Wine is missing")
            val fex = part(PartType.FEX) ?: throw IOException("The translator is missing")
            val driver = part(PartType.DRIVER)
            val box64 = part(PartType.BOX64)
            val dxvk = Components.directX(PartType.DXVK, game.parts[PartType.DXVK], wine, phoneDriver = driver == null)
            val vkd3d = Components.directX(PartType.VKD3D, game.parts[PartType.VKD3D], wine)
            Paths.run.mkdirs()
            val windowsParts = (windowsParts(game) + extra).filter { it.installed }.toSet()
            val prefix = WindowsFolder.prepare(game, wine, fex, box64, dxvk, vkd3d, windowsParts)
            val drives = Drives.of(context, game).also { Drives.link(prefix, it) }
            Identity.give(prefix)
            val tiny = File(prefix, "user.reg").let { f -> Registry(f).run { dropTiny().also { if (it) save() } } }
            if (program != null || desktop && wine.kind.pc) WindowsFolder.loosen(game)
            // The store of the game has its say as soon as the game's Windows is there.
            val store = ready?.invoke()
            // Without a connection or a sign-in the game starts all the same.
            if (Galaxy.on(game) && program == null && com.directgames.stores.Launch.online(context)) runCatching { Galaxy.start(context, game, prefix) }.onFailure { android.util.Log.w("DirectGames", "gog", it) }

            val env = environment(prefix, wine, driver?.let { Components.driverFile(it.dir) }).toMutableMap()
            val caches = caches(game).apply { mkdirs() }
            if (driver != null) { env += Shaders.environment(caches, driver); if (wine.kind != Kind.LINUX) env += Shaders.recording(game, caches) }
            Shaders.tidy(caches, driver, Components.list(PartType.FEX).map { it.dir.name }.toSet())
            // For the phone's own driver our Vulkan part does it.
            if (driver == null) env["DG_SHADERS"] = caches.path
            val preset = Presets.of(Engine.FEX, game)
            val pc = wine.kind.pc
            val own32 = !pc && Presets.boxed(game) && box64 != null
            if (own32) env["HODLL"] = "wowbox64.dll"
            // FEX's settings always: it helps out where Box64EC has nothing for 32-bit programs.
            for (e in if (pc) setOf(Engine.BOX64) else setOf(Engine.FEX, fex.engine) + if (own32) setOf(Engine.BOX64) else emptySet()) env += Presets.of(e, game).environment
            if (own32) env += Presets.strict32(game.presets[Engine.BOX64], Settings.preset(Engine.BOX64))
            val guarded = pc && program == null && !desktop && BattlEye.on(game)
            if (guarded) env += BattlEye.environment(game)
            // What the game's own files tell. A preset the user picked counts more.
            val seen = if (desktop) emptyList() else if (program != null) FileFix.ofInstaller(program) else FileFix.of(store?.exe ?: exe, game, store?.arguments ?: startOptions(game.arguments).second) +
                if (tiny) listOf(FileFix("Unity: a saved picture of a few pixels dropped")) else emptyList()
            val shown = FileFix.environment(seen)
            val told = if (!pc && preset === Presets.usual(Engine.FEX)) shown.filterKeys { it.startsWith("FEX_") } else emptyMap()
            env += told
            // Translated program code, too; it fits only the translator that made it, and how it was told to.
            if (!pc) {
            env["FEX_DISKCACHE"] = "1"
            env["FEX_DISKCACHEPATH"] = WindowsFolder.path(codeFolder(caches, fex, preset, told = told)) + "\\"
            env["FEX_DISKCACHEMAXFILESIZE"] = "1073741824"
            }
            env["DXVK_STATE_CACHE_PATH"] = WindowsFolder.path(caches)
            // DirectX 12 starts all over when it finds another driver's file, so each driver has its own.
            env["VKD3D_SHADER_CACHE_PATH"] = WindowsFolder.path(Shaders.twelve(caches, driver).apply { mkdirs() })
            val size = size(game)
            val sync = Sync.of(game)
            val waiting = if (wine.kind == Kind.LINUX) Sync.linux(game, Fixes.of(game)) else sync.title to sync.environment
            env -= Sync.names
            env += waiting.second
            env += com.directgames.play.Pads.environment()
            env += Net.environment(context)
            if (wine.kind == Kind.LINUX) EasyAntiCheat.network(context, env)
            val own = windowsParts.flatMap { it.overrides() }
            if (WindowsPart.DOTNET in windowsParts) env["WINEDLLOVERRIDES"] = withDotNet(env.getValue("WINEDLLOVERRIDES"))
            if (own.isNotEmpty()) env["WINEDLLOVERRIDES"] = own.joinToString(",") + "=n,b;" + env["WINEDLLOVERRIDES"]
            val screen = context.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
            env += DirectX.environment(game, size.split('x').let { it[0].toInt() to it[1].toInt() }, screen.width() to screen.height())
            env += Mali.environment(game, driver)
            if (driver != null) env += PackedPictures.environment()
            // What a very slow game waits for (native/dgvk/src/slow.rs); Turnip is known well enough.
            if (!Phone.current.wantsTurnip || driver == null) env["DG_WATCH"] = "1"
            // Games then find no DirectX 12 and take 11, if they can.
            val no12 = (game.parts[PartType.VKD3D] ?: Settings.part(PartType.VKD3D)) == Components.NONE
            if (no12) env["WINEDLLOVERRIDES"] = without12(env.getValue("WINEDLLOVERRIDES"))
            val card = GraphicsCard.of(game)
            card?.let { env += it.environment() }
            GraphicsCard.file(env["DXVK_CONFIG"], card, File((store?.exe ?: exe).parentFile, "dxvk.conf").takeIf { it.isFile && it.length() < 100_000 }?.let { runCatching { it.readText() }.getOrNull() })
                ?.let { t -> env["DXVK_CONFIG_FILE"] = WindowsFolder.path(File(caches, "dxvk.conf").apply { writeText(t) }) }
            DirectX.wrapper(game)?.let { env["WINEDLLOVERRIDES"] = "ddraw=n,b;" + env["WINEDLLOVERRIDES"]; env["CNC_DDRAW_CONFIG_FILE"] = "C:\\windows\\syswow64\\ddraw.ini" }

            if (guarded) env["WINEDLLOVERRIDES"] = BattlEye.LIBRARIES + ";" + env["WINEDLLOVERRIDES"]
            // A mod loader or wrapper lies beside the game under the name of one of Windows' own files.
            val beside = besideGame((store?.exe ?: exe).parentFile)
            if (beside.isNotEmpty()) env["WINEDLLOVERRIDES"] = beside.joinToString(",") + "=n,b;" + env["WINEDLLOVERRIDES"]
            // Microsoft's own finds no controller in Wine (Rocket League and Portal 2 bring it). Put aside as NAME.own, ours is
            // found instead. Where it stays (the Linux Wine has none of ours), Wine's is taken. What comes later counts.
            val stays = microsoftPads((store?.exe ?: exe).parentFile).filter { wine.kind == Kind.LINUX || !it.renameTo(File(it.path + ".own")) }
            if (stays.isNotEmpty()) env["WINEDLLOVERRIDES"] = env["WINEDLLOVERRIDES"] + ";xinput1_3=b"

            // Our Vulkan part offers it, and DXVK then tells games.
            if (Hdr.on(context)) { env["DG_HDR"] = "1"; env["DXVK_HDR"] = "1" }

            store?.let { s ->
                env += s.env
                if (s.overrides.isNotEmpty()) env["WINEDLLOVERRIDES"] = s.overrides.joinToString(";") + ";" + env["WINEDLLOVERRIDES"]
            }
            if (wine.kind == Kind.LINUX) env += EasyAntiCheat.steam(game.origin)
            // What is known about this game; the user's own word comes later and counts more.
            val fixes = Fixes.of(game)
            val listed = Fixes.variables(fixes)
            val known = shown.filterKeys { !it.startsWith("FEX_") } + listed + listOfNotNull(listOfNotNull(shown["WINEDLLOVERRIDES"], listed["WINEDLLOVERRIDES"]).joinToString(";").ifEmpty { null }?.let { "WINEDLLOVERRIDES" to it })
            env += known - "WINEDLLOVERRIDES"
            known["WINEDLLOVERRIDES"]?.let { env["WINEDLLOVERRIDES"] = "$it;" + env["WINEDLLOVERRIDES"] }
            val plan = Cores.plan(game)
            if (plan != null && plan.seen) env["WINE_CPU_TOPOLOGY"] = plan.topology
            val (typed, plain) = startOptions(game.arguments)
            val arguments = (store?.arguments ?: plain) + seen.flatMap { it.arguments }
            // The user's say about libraries comes on top of ours instead of in its place.
            val mine = variables(Settings.variables, game.variables) + typed
            env += mine - "WINEDLLOVERRIDES"
            if (wine.kind != Kind.LINUX) env += Net.preload(env)
            // Its sound for a television. Box64 finds Android's sound by itself, so there it has no hold.
            if (wine.kind != Kind.X86) env["DG_EARS"] = com.directgames.beam.Tap.place.path
            if (wine.kind == Kind.ARM) env += com.directgames.beam.Tap.preload(env)
            env["WINEDLLOVERRIDES"] = overrides(env["WINEDLLOVERRIDES"], exe.name, mine["WINEDLLOVERRIDES"])

            val record = Logs.begin(
                context, game,
                "DirectGames ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}\n" +
                    "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}, ${Phone.current.gpu}\n" +
                    "Wine: ${wine.name}\nDriver: ${if (wine.kind == Kind.LINUX) "for Linux, " + EasyAntiCheat.driver else driver?.name ?: Components.PHONE_DRIVER}\nDXVK: ${dxvk?.name}${Components.insteadOf(PartType.DXVK, game.parts[PartType.DXVK], dxvk)}${card?.let { "\nGraphics card games see: ${it.name}" } ?: ""}\nVKD3D: ${if (no12) Components.NONE else vkd3d?.name + Components.insteadOf(PartType.VKD3D, game.parts[PartType.VKD3D], vkd3d)}\nTranslator: ${if (wine.kind == Kind.LINUX) "FEX, the one of the anti-cheat Wine" else if (pc) "${Box64.NAME}, ${OwnPresets.says(Presets.of(Engine.BOX64, game))}" else "${fex.name}, ${OwnPresets.says(Presets.of(fex.engine, game))}"}\n32-bit programs: ${if (pc) "the same" else if (own32) "${box64!!.name}, ${OwnPresets.says(Presets.of(Engine.BOX64, game))}" else if (fex.engine == Engine.BOX64) "FEX, ${OwnPresets.says(preset)}" else "the same"}\nSync: ${waiting.first}\nNetwork: ${if ("DG_GATEWAY" in env) "route known" else "route not known"}${if (env["DG_IPV4"] == "1") ", IPv4 only" else ""}\nCores: ${plan?.let { "${Cores.says(it.cores)}${if (it.seen) ", the only ones Windows sees" else ""}" } ?: "all"}\nKnown about the game: ${(fixes + seen.map { if (it.translator.isNotEmpty() && told.isEmpty()) "${it.what} (not taken: the preset was picked)" else it.what }).joinToString().ifEmpty { "nothing" }}\nFrom the game's folder: ${beside.joinToString().ifEmpty { "nothing" }}\nDirectX: ${DirectX.entries.joinToString { "${it.title} ${it.name(it.of(game))}" }}\n${if (Mali.here) "Mali: ${Mali.entries.filter { it.of(game) != it.usual }.joinToString { "${it.title} ${it.of(game)}" }.ifEmpty { "as usual" }}\n" else ""}Windows components: ${windowsParts.joinToString { it.title }.ifEmpty { "Wine's own" }}\n" +
                    "Program: ${if (desktop) "none, the desktop was opened" else "${exe.path} ${if (program == null) game.arguments else ""}"}\nVariables: ${mine.entries.joinToString(" ")}\nSize: $size\n\n"
            )
            val log = record.wine
            record.dir?.let { d ->
                if (mine["WINEDEBUG"] == null) env["WINEDEBUG"] = "err+all,fixme+all,-ntoskrnl,fixme-keyboard,+loaddll,+timestamp"
                env["DXVK_LOG_PATH"] = WindowsFolder.path(d)
            }
            val ubisoft = com.directgames.stores.Ubisoft.on(game) && program == null && !desktop
            val launcher = com.directgames.stores.Rockstar.on(game) && program == null && !desktop
            // Steam would start the game's own caller of Rockstar's launcher, which finds none.
            if (launcher && mine["WN_STEAM_DIRECT_EXE"] == null) env["WN_STEAM_DIRECT_EXE"] = "1"
            val rockstar = if (launcher) com.directgames.stores.Rockstar.start(context, game, store?.exe ?: exe, store?.instead != null, arguments, record.dir?.let { File(it, "rockstar.log") }, say) else null
            val what = when {
                rockstar != null -> rockstar
                ubisoft -> com.directgames.stores.Ubisoft.start(context, game, store?.exe ?: exe, store?.dir ?: exe.parentFile!!, arguments, prefix, record.dir?.let { File(it, "ubisoft.log") }, say)
                // Steam's client starts the game, not we: what the game's own files ask for has to reach it by way of SteamLite. The user's own is in there already.
                store?.instead != null -> store.instead.also { steamWords(env["WN_STEAM_USER_ARGS"], seen.flatMap { it.arguments })?.let { env["WN_STEAM_USER_ARGS"] = it } }
                exe.extension.lowercase() in setOf("msi", "bat", "cmd") -> command(exe, Drives.path(exe, drives))
                else -> (store?.exe ?: exe).let { command(it, if (com.directgames.stores.Ea.on(game)) WindowsFolder.path(it) else Drives.path(it, drives)) } + if (program == null) arguments else emptyList()
            }
            // By this name Wine knows the desktop that has a taskbar and a Start menu.
            val desk = "/desktop=${if (desktop) "shell" else WindowsFolder.GAMES},$size"
            val command = wine.program("wine", Cores.before(plan)) + "explorer" + desk + if (desktop) listOf("C:\\windows\\stay.exe") else what
            if (desktop) {
                val own = drives.firstOrNull { it.letter == 'g' }?.folder
                val seen = own?.let { exe.path.removePrefix(it.path + "/") }?.takeIf { it != exe.path && exe.isFile }?.let { "G:\\" + it.replace('/', '\\') }
                WindowsDesktop.prepare(prefix, File(Paths.files, "extras/windows"), game.name, seen, drives.map { it.name to "${it.letter.uppercase()}:\\" })
            }
            val ea = Ea.on(game) && program == null && !desktop
            if (ea) Ea.achievements(game, store?.exe ?: exe, record.dir?.let { File(it, "ea.log") })
            if (ea) env += Ea.start(context, game, store?.exe ?: exe, prefix, Ea.machine(wine, fex, env), record.dir?.let { File(it, "ea.log") }) { questions ->
                say("Preparing Windows")
                guard(env, wine)
                Identity.date(prefix)
                run(Ea.questions(questions), prefix, env, wine, log)
                // It writes the registry when it ends, and what comes next is written there, too.
                server(env, wine, "-k").waitFor(10, TimeUnit.SECONDS)
                server(env, wine, "-w").waitFor(10, TimeUnit.SECONDS)
            }
            if (wine.kind == Kind.LINUX && !desktop) EasyAntiCheat.sound(env, log)
            guard(env, wine)
            store?.setup?.takeIf { it.isNotEmpty() }?.let { runOnce(File(game.folder, "setup.txt"), it, store.dir, env, wine, log) }
            if (ea) {
                val p = ProcessBuilder(wine.program("wine") + Ea.sleeper).directory(prefix).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
                p.environment().apply { clear(); putAll(env - "DG_SOCKET") }
                p.start()
                val until = System.currentTimeMillis() + 45_000
                while (System.currentTimeMillis() < until && names(prefix.path).none { it == "origin.exe" }) Thread.sleep(100)
            }
            val b = ProcessBuilder(command).directory(store?.instead?.firstOrNull()?.takeIf { it.startsWith("C:\\") }?.let { File(prefix, "drive_c/" + it.substring(3).substringBeforeLast('\\').replace('\\', '/')) }?.takeIf { it.isDirectory } ?: (store?.dir ?: exe.parentFile)?.takeIf { it.isDirectory } ?: prefix).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            b.environment().apply { clear(); putAll(env) }
            val facts = listOfNotNull(
                (if (desktop) null else store?.exe ?: exe)?.let { "Program" to listOfNotNull(it.name, ExeInfo.machine(it)).joinToString(" · ") },
                "Proton" to "${wine.name} · ${if (pc) "x86-64" else "ARM64EC"}",
                "Translator" to if (pc) "${Box64.NAME} · ${Presets.of(Engine.BOX64, game).title}" else "${fex.name} · ${Presets.of(fex.engine, game).title}" + if (own32) "\n${box64!!.name} (32 bit)" else "",
                "Graphics driver" to (driver?.name ?: Components.PHONE_DRIVER),
                "DirectX 8-11" to (dxvk?.name ?: "None"),
                "DirectX 12" to if (no12) Components.NONE else vkd3d?.name ?: "None",
                "Sync" to waiting.first,
                "Processor cores" to (plan?.let { "${it.cores.size} · ${Cores.says(it.cores)}" } ?: "All"),
                if (fixes.isEmpty()) null else "Automatic fixes" to fixes.joinToString("\n") { f -> Variable.of(f.substringBefore('='))?.title ?: f.substringBefore('=') },
                "Windows components" to windowsParts.joinToString { it.title }.ifEmpty { "None" },
            )
            Identity.date(prefix)
            return Runner(b.start(), env, wine, record, desk, facts, game.id).also { it.plan = plan; last = it }
        }

        /** A store's own setup of the game (registry entries and the like): once in each Windows, out of sight. */
        private fun runOnce(done: File, all: List<List<String>>, dir: File, env: Map<String, String>, wine: Part, log: File) {
            val mark = all.toString().hashCode().toString(16)
            if (done.takeIf { it.isFile }?.readText() == mark) return
            for (c in all) {
                run(listOf(if (c[0].startsWith("/")) WindowsFolder.path(File(c[0])) else c[0]) + c.drop(1), dir, env, wine, log)
            }
            done.writeText(mark)
        }

        /** Runs a Windows program out of sight until it ends. */
        private fun run(what: List<String>, dir: File, env: Map<String, String>, wine: Part, log: File) {
            val b = ProcessBuilder(wine.program("wine") + what).directory(dir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            b.environment().apply { clear(); putAll(env - "DG_SOCKET") }
            val p = b.start()
            if (!p.waitFor(120, TimeUnit.SECONDS)) p.destroyForcibly()
        }

        /** Sets up [game]'s Windows without starting anything. */
        fun makeWindows(game: GameEntry) {
            fun part(t: PartType) = Components.chosen(t, game.parts[t])
            val wine = part(PartType.WINE) ?: throw IOException("Wine is missing")
            val fex = part(PartType.FEX) ?: throw IOException("The translator is missing")
            Paths.run.mkdirs()
            WindowsFolder.prepare(game, wine, fex, part(PartType.BOX64), Components.directX(PartType.DXVK, game.parts[PartType.DXVK], wine, phoneDriver = part(PartType.DRIVER) == null), Components.directX(PartType.VKD3D, game.parts[PartType.VKD3D], wine), windowsParts(game).filter { it.installed }.toSet())
        }

        /** Pictures a start may have shown and still count as failed, if the game fell over: some show one before they load what is missing. */
        private const val FEW = 60L
        private val FELL = Regex("Unhandled (?:page fault|exception)")
        internal fun fell(text: String) = FELL.containsMatchIn(text)

        /** Whether a start that ended after [frames] pictures came to nothing. */
        internal fun failed(frames: Long, crashed: Boolean) = frames == 0L || frames < FEW && crashed
        /** Whether a start with [frames] pictures so far has gone well. */
        internal fun wentWell(frames: Long) = frames >= FEW

        /** Components a start was seen to miss, and with which the next one ran. No file of the game says so beforehand. */
        internal fun learned(folder: File): Set<WindowsPart> =
            runCatching { File(folder, LEARNED).readLines() }.getOrDefault(emptyList()).mapNotNull { l -> WindowsPart.entries.firstOrNull { it.id == l.trim() } }.toSet()
        internal fun learn(folder: File, parts: Set<WindowsPart>) {
            val all = learned(folder) + parts
            if (parts.isNotEmpty() && all != learned(folder)) runCatching { File(folder, LEARNED).writeText(all.joinToString("\n") { it.id }) }
        }
        private const val LEARNED = "components.txt"

        /** The Windows components a game gets: the user's choice, or what its files ask for and what earlier starts have shown. */
        fun windowsParts(game: GameEntry): Set<WindowsPart> {
            game.windowsParts?.let { return it }
            val wine = Components.chosen(PartType.WINE, game.parts[PartType.WINE]) ?: return emptySet()
            val exe = File(game.exe)
            val builtin = if (ExeInfo.is64Bit(exe) == false) "i386-windows" to "syswow64" else wine.kind.windows to "system32"
            return WindowsPart.needed(exe) { File(wine.dir, "lib/wine/${builtin.first}/$it").isFile || File(Paths.files, "extras/${builtin.second}/$it").isFile } + learned(game.folder)
        }

        /** The files Bannerlator's "Prefer game-folder DLLs" is for, where a game brings them; graphics ones are DXVK's. */
        internal fun besideGame(dir: File?): List<String> {
            val here = dir?.list().orEmpty().map { it.lowercase() }.toSet()
            return listOf("version", "winmm", "dinput", "dinput8", "dsound", "xinput1_3", "msacm32", "dbghelp", "winhttp").filter { "$it.dll" in here && !(it == "xinput1_3" && microsofts(File(dir, "$it.dll"))) }
        }

        /** Microsoft's controller file where a game brings it: beside the program, or in the bin folders below, as Valve's games do. */
        internal fun microsoftPads(dir: File?): List<File> {
            fun File.named(vararg names: String) = listFiles().orEmpty().filter { f -> names.any { f.name.equals(it, true) } }
            val bins = dir?.named("bin").orEmpty()
            val folders = listOfNotNull(dir) + bins + bins.flatMap { it.named("win64", "win32", "x64") }
            return folders.flatMap { it.named("xinput1_3.dll") }.filter(::microsofts)
        }

        /** An original of Microsoft's, not a mod or wrapper under its name: it says so in its description. */
        internal fun microsofts(f: File): Boolean = f.isFile && f.length() in 1..300_000 && runCatching { "Microsoft Corporation".toList().joinToString("\u0000") in String(f.readBytes(), Charsets.ISO_8859_1) }.getOrDefault(false)

        /** [ours] with what is known about the program [exe] and what the user wants; of two for one name Wine takes the later. */
        internal fun without12(ours: String) = ours.replace(",d3d12,d3d12core=n,b", "=n,b;d3d12,d3d12core=")

        private val GAMES_OWN = Regex("(?i)^(steam_api|galaxy|eossdk|uplay_|ubiorbitapi|bink|fmod|mss32|oo2core)")

        /** What Wine says when a .NET program is started without .NET. */
        internal fun why(text: String, place: File?): String {
            // Of several missing files one of the game's own says most: no installer brings it.
            Regex("""import_dll Library (\S+) \(which is needed by""").findAll(text).toList().let { all -> all.firstOrNull { GAMES_OWN.containsMatchIn(it.groupValues[1]) } ?: all.firstOrNull() }?.let {
                val dll = it.groupValues[1]
                // No installer of Microsoft brings these; without them the copy is not whole.
                if (GAMES_OWN.containsMatchIn(dll)) return "The game needs $dll\nThe game's files are missing"
                return "The game needs ${if (WindowsPart.bringing(dll) == WindowsPart.DOTNET) ".NET" else dll}" + (WindowsPart.bringing(dll)?.let { p -> "\nOptions > Windows components > ${p.title}" } ?: "\nOptions > Run installer")
            }
            if (NO_DOTNET in text) return "The game needs .NET\nOptions > Windows components > ${WindowsPart.DOTNET.title}"
            if (WindowsPart.noIcu in text) return "The game needs ${WindowsPart.ICU.title}\nOptions > Windows components > ${WindowsPart.ICU.title}"
            // Setting up Windows, which ran before the game with a server of its own, needs no screen.
            if ("app does not answer" in text.substringAfterLast("up and running.")) return "The screen did not answer"
            if ("driver refuses" in text) return "The graphics driver refused to start"
            if (place?.let { File(it, "EAAntiCheat.GameServiceLauncher.exe").isFile } == true) return "This game uses EA's anti-cheat, which does not work here"
            return "The game ended before it showed a picture"
        }

        private const val NO_DOTNET = "mscoree.dll not found"

        /** Wine's part that starts .NET is switched off otherwise, for it would ask for a download of its own. */
        internal fun withDotNet(ours: String) = ours.replace(",mscoree,mshtml=", ",mshtml=")

        internal fun overrides(ours: String?, exe: String, users: String?): String = listOfNotNull(
            ours,
            // The Crew 2 brings D3DGear, a recorder whose hook ends the game at its first picture (as in Bannerlator).
            "d3dgear64=".takeIf { exe.lowercase() in setOf("thecrew2.exe", "thecrew2_be.exe") },
            users?.trim()?.trim(';')?.ifEmpty { null },
        ).joinToString(";")

        fun caches(game: GameEntry) = File(game.folder, "cache")

        /** Where translated code of this translator and preset is kept; [told]: what a game needs besides it. A preset of the user's that was changed starts a new one, and the old goes. */
        internal fun codeFolder(caches: File, fex: Part, preset: Preset, inside: File = Paths.files, told: Map<String, String> = emptyMap()): File {
            val start = "code-" + fex.dir.name
            val dir = File(caches, start + if (told.isNotEmpty()) "-game-" + OwnPresets.short(told) else if (preset === Presets.usual(Engine.FEX)) "" else "-" + OwnPresets.mark(preset))
            if (preset is OwnPresets.Own) caches.listFiles().orEmpty().filter { it.name.startsWith("$start-${preset.id}-") && it.name != dir.name }.forEach { Wipe.folder(it, inside) }
            return dir.apply { mkdirs() }
        }

        /** The game has left a list of its shaders. */
        fun knowsShaders(game: GameEntry) = caches(game).listFiles().orEmpty().any { it.name.endsWith(".dxvk-cache") && it.length() > 4096 }

        fun size(game: GameEntry) = game.size ?: unsaid(game)
        /** The size where the game has none of its own: that of all games, unless this one needs more. */
        fun unsaid(game: GameEntry): String {
            val all = Settings.size ?: usual(game)
            fun sides(s: String) = s.split('x').map { it.toInt() }
            return Fixes.size(Fixes.of(game))?.takeIf { l -> sides(l).zip(sides(all)).any { it.first > it.second } } ?: all
        }
        /** What suits the screen: wide, or 4:3 where a wide picture would leave much of it black. */
        fun usual(game: GameEntry? = null) = if (Phone.square || game?.mac != true && turn(game) == "up") GameEntry.DEFAULT_TALL else GameEntry.DEFAULT_SIZE
        fun turn(game: GameEntry?) = game?.turn ?: Settings.gameTurn

        private val variable = Regex("([A-Za-z_][A-Za-z0-9_]*)=(.*)")

        /** NAME=value, one per line; anything else is passed over. */
        /** [own] goes before [all]; of the libraries both count, and for the same one [own]. */
        internal fun variables(all: String, own: String): Map<String, String> {
            val (a, b) = variables(all) to variables(own)
            val name = "WINEDLLOVERRIDES"
            return a + b + (if (name in a && name in b) mapOf(name to a[name]!!.trim(';') + ";" + b[name]) else emptyMap())
        }

        fun variables(text: String): Map<String, String> = text.lines().mapNotNull { variable.matchEntire(it.trim()) }.associate { it.groupValues[1] to it.groupValues[2].trim().removeSurrounding("\"") }

        /** Start options as Steam takes them too: NAME=value %command% -option. */
        fun startOptions(text: String): Pair<Map<String, String>, List<String>> {
            val all = split(text)
            val first = all.indexOf("%command%")
            val before = if (first >= 0) all.take(first) else all.takeWhile { variable.matches(it) }
            return before.mapNotNull { variable.matchEntire(it) }.associate { it.groupValues[1] to it.groupValues[2] } to all.drop(if (first >= 0) first + 1 else before.size)
        }

        /** Whether Windows can run it. */
        fun runs(f: File) = f.extension.lowercase() in setOf("exe", "msi", "bat", "cmd")

        fun command(f: File, path: String = WindowsFolder.path(f)) = when (f.extension.lowercase()) { "msi" -> listOf("msiexec", "/i"); "bat", "cmd" -> listOf("cmd", "/c"); else -> emptyList() } + path

        /** Splits arguments at spaces, keeping "quoted parts" together. */
        fun split(text: String): List<String> = Regex("(?:[^\\s\"]|\"[^\"]*\"?)+").findAll(text).map { it.value.replace("\"", "") }.toList()

        /** The start options as SteamLite takes them, in one line: those it has already, then [more]. Null: none at all. */
        internal fun steamWords(given: String?, more: List<String>): String? =
            (listOfNotNull(given?.takeIf { it.isNotBlank() }) + more.map { if (' ' in it) "\"$it\"" else it }).joinToString(" ").ifEmpty { null }

        /** Stay when the game is gone, and have nothing of the game to save. */
        val beside = setOf("steam.exe", "steamservice.exe", "steamwebhelper.exe", "steamerrorreporter.exe", "steamerrorreporter64.exe", "crashpad_handler.exe", "unitycrashhandler64.exe", "unitycrashhandler32.exe", "unitycrashhandler.exe")

        /** Linux's numbers for calls that wait (arm64). */
        private val calls = mapOf(22 to "epoll", 72 to "pselect", 101 to "sleep", 115 to "sleep", 124 to "yield", 133 to "sigsuspend", 137 to "sigtimedwait", 260 to "wait", 95 to "wait")

        private val helpers = setOf("explorer.exe", "services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "rpcss.exe", "lsass.exe", "tabtip.exe", "wineboot.exe", "conhost.exe", "start.exe", "spoolsv.exe", "wineserver.exe", "stay.exe", "galaxycommunication.exe", "origin.exe")

        /** Every process of ours that works in [prefix]. */
        private fun processes(prefix: String): List<Int> {
            val mark = "WINEPREFIX=$prefix"
            return File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.filter { pid ->
                pid != android.os.Process.myPid() && runCatching { File("/proc/$pid/environ").readText() }.getOrNull()?.split('\u0000')?.contains(mark) == true
            }
        }

        /** Something of [game] is still running. */
        fun lives(game: GameEntry) = processes(File(game.folder, "windows").path).isNotEmpty()

        fun killLeftovers(prefix: String) = processes(prefix).forEach { android.os.Process.killProcess(it) }
    }
}

/** A Windows program that runs. [memory] in MB; [busy]: its share of the whole processor, null at the first look; [own]: a part of Windows itself. */
class Task(val pid: Int, val name: String, val memory: Long, val busy: Float?, val own: Boolean) {
    /** It has a window to switch to. */
    var window = false
}

/** How busy the phone is; shares from 0 to 1, memory in MB, null where the phone does not tell. */
class Load(
    val busy: Float?, val heat: Int?, val cores: List<Core>, val chip: String, val chipBusy: Float?, val chipMhz: Int?, val chipHeat: Int?,
    /** What the game's programs take, all apps together, and what there is. */
    val game: Long, val used: Long, val total: Long,
) {
    class Core(val busy: Float?, val mhz: Int)
}
