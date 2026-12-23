package com.directgames.core

import android.content.Context
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Starts a game and cleans up after it. */
class Runner private constructor(private val process: Process, private val env: Map<String, String>, private val wine: Part, val log: File) {
    fun isAlive() = process.isAlive

    /** Whether a program that is not one of Wine's own helpers is running. */
    fun gameRuns(): Boolean = processes(env.getValue("WINEPREFIX")).any { pid ->
        val name = runCatching { File("/proc/$pid/cmdline").readText().substringBefore('\u0000') }.getOrDefault("").replace('\\', '/').substringAfterLast('/').lowercase()
        name.endsWith(".exe") && name !in helpers
    }

    /** Which DirectX the game draws with, for the HUD. */
    fun engine(): String? {
        val maps = processes(env.getValue("WINEPREFIX")).map { runCatching { File("/proc/$it/maps").readText() }.getOrDefault("") }
        fun has(part: PartType, dll: String) = maps.any { "/components/${part.name.lowercase()}/" in it && "/$dll" in it && Regex("/components/${part.name.lowercase()}/[^\n]*/$dll").containsMatchIn(it) }
        return when {
            has(PartType.VKD3D, "d3d12core.dll") -> "D3D12"
            has(PartType.DXVK, "d3d11.dll") -> "D3D11"
            has(PartType.DXVK, "d3d10core.dll") -> "D3D10"
            has(PartType.DXVK, "d3d8.dll") -> "D3D8"
            has(PartType.DXVK, "d3d9.dll") -> "D3D9"
            maps.any { "winevulkan" in it } -> "Vulkan"
            else -> null
        }
    }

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

    /** Ends the game and everything it started. */
    fun stop() {
        runCatching { server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS) }
        process.destroy()
        killLeftovers(env.getValue("WINEPREFIX"))
    }

    companion object {
        const val PADS_SIZE = 512
        val padsFile get() = File(Paths.run, "pads")
        const val SOCKET = "com.directgames.screen"

        fun environment(prefix: File, wine: Part, driver: File?): Map<String, String> {
            val home = File(Paths.run, "home").apply { mkdirs() }
            val temp = File(Paths.run, "tmp").apply { mkdirs() }
            val helpers = File(Paths.files, "helpers")
            val names = File(Paths.run, "lib").apply { mkdirs() }
            val vulkan = File(names, "libvulkan.so.1")
            val ours = File(Paths.libraries, "libdgvk.so")
            if (runCatching { android.system.Os.readlink(vulkan.path) }.getOrNull() != ours.path) {
                vulkan.delete()
                android.system.Os.symlink(ours.path, vulkan.path)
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
                put("PATH", File(wine.dir, "bin").path + ":/system/bin")
                put("LD_LIBRARY_PATH", listOf(names.path, helpers.path, "/system/lib64").joinToString(":"))
                put("FONTCONFIG_PATH", helpers.path)
                put("WINEPREFIX", prefix.path)
                put("WINEDEBUG", "fixme-all,err+all,-ntoskrnl")
                put("WINEDLLOVERRIDES", "d3d8,d3d9,d3d10core,d3d11,dxgi,d3d12,d3d12core=n,b;" + WindowsFolder.pads.joinToString(",") { it.removeSuffix(".dll") } + "=n,b;winemenubuilder.exe,tabtip.exe,mscoree,mshtml=")
                putAll(Sync.ESYNC.environment)
                put("HODLL", "libwow64fex.dll")
                put("DG_SOCKET", SOCKET)
                driver?.let { put("DG_DRIVER", it.path) }
                put("DG_PADS", WindowsFolder.path(padsFile))
                put("TU_DEBUG", "noconform,sysmem")
                put("FEX_TSOENABLED", "1")
                put("FEX_VECTORTSOENABLED", "0")
                put("FEX_MEMCPYSETTSOENABLED", "0")
                put("FEX_HALFBARRIERTSOENABLED", "0")
                put("FEX_X87REDUCEDPRECISION", "1")
                put("FEX_MULTIBLOCK", "1")
                put("DXVK_LOG_LEVEL", "warn")
                put("DXVK_LOG_PATH", "none")
                put("VKD3D_DEBUG", "err")
                // Certificates and time zone come from Android.
                put("SSL_CERT_DIR", "/system/etc/security/cacerts")
                put("TZ", java.util.TimeZone.getDefault().id)
                put("ANDROID_ROOT", "/system")
                put("ANDROID_DATA", "/data")
            }
        }

        fun server(env: Map<String, String>, wine: Part, option: String): Process {
            val b = ProcessBuilder(File(wine.dir, "bin/wineserver").path, option)
            b.environment().apply { clear(); putAll(env) }
            return b.start()
        }

        /** Starts [game], or [program] (an installer the user picked) in the game's Windows. */
        fun start(context: Context, game: GameEntry, program: File? = null, extra: Set<WindowsPart> = emptySet()): Runner {
            val exe = program ?: File(game.exe)
            if (!exe.isFile) throw IOException("The game's file is gone. Is the SD card in?")
            fun part(t: PartType) = Components.chosen(t, game.parts[t])
            val wine = part(PartType.WINE) ?: throw IOException("Wine is missing")
            val fex = part(PartType.FEX) ?: throw IOException("The translator is missing")
            val driver = part(PartType.DRIVER)
            val dxvk = part(PartType.DXVK)
            val vkd3d = part(PartType.VKD3D)
            Paths.run.mkdirs()
            val windowsParts = (windowsParts(game) + extra).filter { it.installed }.toSet()
            val prefix = WindowsFolder.prepare(game, wine, fex, dxvk, vkd3d, windowsParts)
            java.io.RandomAccessFile(padsFile, "rw").use { it.setLength(PADS_SIZE.toLong()) }

            val env = environment(prefix, wine, driver?.let { Components.driverFile(it.dir) }).toMutableMap()
            val caches = File(game.folder, "cache").apply { mkdirs() }
            env["MESA_SHADER_CACHE_DIR"] = caches.path
            env["DXVK_STATE_CACHE_PATH"] = WindowsFolder.path(caches)
            env["VKD3D_SHADER_CACHE_PATH"] = WindowsFolder.path(caches)
            val size = size(game)
            val sync = Sync.of(game)
            env -= Sync.names
            env += sync.environment
            val own = windowsParts.flatMap { it.overrides() }
            if (own.isNotEmpty()) env["WINEDLLOVERRIDES"] = own.joinToString(",") + "=n,b;" + env["WINEDLLOVERRIDES"]
            // Finish drawing while new shaders are still being built, instead of stopping for each.
            env["DXVK_ASYNC"] = "1"
            env["DXVK_GPLASYNCCACHE"] = "1"

            val logs = Paths.logs(context).apply { mkdirs() }
            logs.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(19).forEach { it.delete() }
            val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
            val log = File(logs, "${game.name.replace(Regex("[^A-Za-z0-9 ._-]"), "")} $stamp.txt")
            log.writeText(
                "DirectGames ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}\n" +
                    "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}, ${Phone.current.gpu}\n" +
                    "Wine: ${wine.name}\nDriver: ${driver?.name ?: Components.PHONE_DRIVER}\nDXVK: ${dxvk?.name}\nVKD3D: ${vkd3d?.name}\nTranslator: ${fex.name}\nSync: ${sync.title}\nWindows components: ${windowsParts.joinToString { it.title }.ifEmpty { "Wine's own" }}\n" +
                    "Program: ${exe.path} ${if (program == null) game.arguments else ""}\nSize: $size\n\n"
            )
            val what = when {
                exe.extension.equals("msi", true) -> listOf("msiexec", "/i", WindowsFolder.path(exe))
                exe.extension.equals("bat", true) || exe.extension.equals("cmd", true) -> listOf("cmd", "/c", WindowsFolder.path(exe))
                else -> listOf(WindowsFolder.path(exe)) + if (program == null) split(game.arguments) else emptyList()
            }
            val command = listOf(File(wine.dir, "bin/wine").path, "explorer", "/desktop=dg,$size") + what
            val b = ProcessBuilder(command).directory(exe.parentFile).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
            b.environment().apply { clear(); putAll(env) }
            return Runner(b.start(), env, wine, log)
        }

        /** The Windows components a game gets: the user's choice, or what its files ask for. */
        fun windowsParts(game: GameEntry): Set<WindowsPart> {
            game.windowsParts?.let { return it }
            val wine = Components.chosen(PartType.WINE, game.parts[PartType.WINE]) ?: return emptySet()
            val exe = File(game.exe)
            val builtin = if (ExeInfo.is64Bit(exe) == false) "i386-windows" to "syswow64" else "aarch64-windows" to "system32"
            return WindowsPart.needed(exe) { File(wine.dir, "lib/wine/${builtin.first}/$it").isFile || File(Paths.files, "extras/${builtin.second}/$it").isFile }
        }

        fun size(game: GameEntry) = game.size ?: Settings.size ?: GameEntry.DEFAULT_SIZE

        /** Splits arguments at spaces, keeping "quoted parts" together. */
        fun split(text: String): List<String> = Regex("\"([^\"]*)\"|(\\S+)").findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()

        private val helpers = setOf("explorer.exe", "services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "rpcss.exe", "lsass.exe", "tabtip.exe", "wineboot.exe", "conhost.exe", "start.exe", "spoolsv.exe", "wineserver.exe")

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
