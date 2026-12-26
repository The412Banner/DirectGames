package com.directgames.core

import java.io.File
import java.io.RandomAccessFile

/**
 * What a game needs that shows in its own files, or that is an option of the game itself. The rules are
 * DroidDeck's (droiddeck-game-env, GPL-3.0). Not taken over: those for its own screen part and for Proton's
 * scripts, which are not here, and those our usual settings already cover.
 */
class FileFix(val what: String, val environment: Map<String, String> = emptyMap(), val arguments: List<String> = emptyList()) {
    /** Its values for FEX: they count only while the user has not picked a preset. */
    val translator get() = environment.filterKeys { it.startsWith("FEX_") }

    /** A game: [files] lie beside it, [deeper] one folder further in; names in lower case. */
    internal class Seen(val exe: File, val number: String?, title: String, val arguments: List<String>) {
        val stem = exe.nameWithoutExtension.lowercase()
        val name = Fixes.plain(title)
        val files: Set<String>
        val deeper: Set<String>
        init {
            val here = exe.parentFile?.listFiles().orEmpty()
            files = here.map { it.name.lowercase() }.toSet()
            deeper = here.filter { it.isDirectory }.flatMap { it.list().orEmpty().toList() }.map { it.lowercase() }.toSet()
        }
        val all get() = files + deeper
        /** An Unreal game starts from outside; its own files lie in here. */
        val unreal by lazy { File(exe.parentFile, "${exe.nameWithoutExtension}/Binaries/Win64").listFiles().orEmpty().toList() }
        val godot get() = "$stem.pck" in files || "godotsharp.dll" in all
        fun has(vararg starts: String) = arguments.any { a -> starts.any { a.equals(it, true) || a.startsWith("$it=", true) || a.startsWith("$it:", true) } }
    }

    companion object {
        private val exact = mapOf("FEX_TSOENABLED" to "1", "FEX_VECTORTSOENABLED" to "1", "FEX_MEMCPYSETTSOENABLED" to "1", "FEX_HALFBARRIERTSOENABLED" to "1", "FEX_X87REDUCEDPRECISION" to "0")
        private val x87 = mapOf("FEX_X87REDUCEDPRECISION" to "0")
        private val level = mapOf("VKD3D_FEATURE_LEVEL" to "12_2")

        /** [arguments]: what the game is started with so far. */
        fun of(exe: File, game: GameEntry, arguments: List<String>): List<FileFix> =
            of(Seen(exe, game.origin?.takeIf { it.store == com.directgames.stores.StoreId.STEAM }?.app, game.title ?: game.name, arguments)) + openssl(exe, File(game.folder, "cache"))

        /** An installer the user picked. */
        fun ofInstaller(exe: File): List<FileFix> = if (Programs.isInno(exe)) listOf(FileFix("Inno Setup: exact translation", exact + ("FEX_MULTIBLOCK" to "0"))) else emptyList()

        internal fun of(g: Seen): List<FileFix> = listOfNotNull(
            // A launcher's .NET in a folder of its own does not count.
            FileFix(".NET: exact memory order", exact).takeIf { "coreclr.dll" in g.files || g.godot && "coreclr.dll" in g.deeper },
            FileFix("Bomb Rush Cyberfunk: one worker", arguments = listOf("-job-worker-count", "1")).takeIf { g.stem == "bomb rush cyberfunk" && !g.has("-job-worker-count") },
            // The part made for .NET fails without its library, so that one stays.
            g.all.filter { it.startsWith("libsentry.windows.") && it.endsWith(".dll") }.takeIf { it.isNotEmpty() && g.godot && ("coreclr.dll" in g.all || "godotsharp.dll" in g.all) && "sentry.godot.dll" !in g.all }
                ?.let { l -> FileFix("Godot: crash reporter off", libraries(l.sorted().map { it.removeSuffix(".dll") })) },
            FileFix("D3DGear recorder off", libraries(listOf("d3dgear64"))).takeIf { "d3dgear64.dll" in g.files },
            FileFix("Deep Rock Galactic (Xbox): ray tracing off", arguments = listOf("-noraytracing", "-ini:Engine:[/Script/Engine.RendererSettings]:r.RayTracing=False")).takeIf { g.stem == "fsd-wingdk-shipping" && !g.has("-raytracing", "-noraytracing") },
            FileFix("Dragon's Dogma 2: its path for Wine off", arguments = listOf("/WineDetectionEnabled:False")).takeIf { (g.number == "2054970" || g.name == "dragonsdogma2") && !g.has("/WineDetectionEnabled") },
            FileFix("Final Fantasy VII Rebirth: DirectX 12 level 12_2", level).takeIf { g.stem == "ff7rebirth" || g.stem == "ff7rebirth_" },
            FileFix("Hades II: DirectX 12 level 12_2", level).takeIf { g.stem == "hades2" },
            FileFix("Kingdom Come Deliverance II: DirectX 12 level 12_2", level + ("VKD3D_SHADER_MODEL" to "6_9")).takeIf { g.number == "1771300" || g.name == "kingdomcomedeliveranceii" },
            FileFix("Batman Arkham City: exact x87 maths", x87).takeIf { "batmanac.exe" in g.files },
            FileFix("Assassin's Creed: exact x87 maths", x87).takeIf { "assassinscreed_dx9.exe" in g.files || "assassinscreed_dx10.exe" in g.files },
            FileFix("PlayStation game: exact x87 maths", x87).takeIf { (g.all + g.unreal.map { it.name.lowercase() }).any { it in playstation } },
            FileFix("Batman Arkham Origins: DirectX 9", arguments = listOf("-d3d9")).takeIf { (g.number == "209000" || g.stem == "batmanorigins") && g.arguments.none { it.matches(Regex("[-/]?d3d(?:9|10|11)", RegexOption.IGNORE_CASE)) } },
            FileFix("Detroit Become Human: graphics card check", mapOf("force_vk_vendor" to "0x1002")).takeIf { g.number == "1222140" || g.stem == "detroitbecomehuman" },
            FileFix("Slay the Spire 2: screen reader part off", arguments = listOf("--accessibility", "disabled")).takeIf { g.stem == "slaythespire2" && !g.has("--accessibility") },
            // Without it the disc check reads a wrong value and ends the game.
            FileFix("SecuROM: x87 addresses kept", mapOf("FEX_JITFEATURES" to "enablex87fip")).takeIf { Programs.sections(g.exe).any { it.name in setOf(".cms_d", ".cms_t", ".securom") } },
        )

        private fun libraries(names: List<String>) = mapOf("WINEDLLOVERRIDES" to names.joinToString(";") { "$it=d" })
        private val playstation = setOf("install_pspc_sdk_runtime.bat", "pspcsdkruntimeinstaller.msi", "pspcsdkruntimemanager.msi")

        /** OpenSSL 1.0.2 to 1.0.2h crash with a processor's own SHA commands: it alone is told that there are none. */
        private fun openssl(exe: File, caches: File): List<FileFix> {
            val folders = listOf(exe.parentFile, File(exe.parentFile, "${exe.nameWithoutExtension}/Binaries/Win64"))
            val look = (listOf(exe) + folders.flatMap { d -> d.listFiles().orEmpty().filter { f -> f.name.lowercase().let { it == "libeay32.dll" || it == "libeay64.dll" || it.endsWith("-shipping.exe") } } }).distinct().filter { ExeInfo.is64Bit(it) == true }
            // Large files are read through once only.
            val mark = File(caches, "openssl")
            val stamp = look.joinToString("\n") { "${it.path} ${it.length()} ${it.lastModified()}" }
            val known = runCatching { mark.readText() }.getOrNull()?.takeIf { it.substringAfter('\n') == stamp }?.substringBefore('\n')
            val bad = known?.let { it == "1" } ?: look.any { Programs.contains(it, old) }.also { b -> runCatching { caches.mkdirs(); mark.writeText("${if (b) 1 else 0}\n$stamp") } }
            return if (bad) listOf(FileFix("Old OpenSSL: without SHA commands", mapOf("OPENSSL_ia32cap" to ":~0x20000000"))) else emptyList()
        }
        internal val old = Regex("OpenSSL 1\\.0\\.2[a-h]? {1,2}[0-9]{1,2} [A-Z][a-z]{2} 20[0-9]{2}")

        /** The environment of all of them together. */
        fun environment(l: List<FileFix>): Map<String, String> = LinkedHashMap<String, String>().apply {
            for (f in l) for ((k, v) in f.environment) put(k, if (k == "WINEDLLOVERRIDES" && k in this) "${get(k)};$v" else v)
        }
    }
}

/** Looks into program files. */
internal object Programs {
    class Section(val name: String, val at: Long, val size: Long)

    fun sections(f: File): List<Section> = runCatching {
        RandomAccessFile(f, "r").use { r ->
            fun short(at: Long): Int { r.seek(at); return r.read() or (r.read() shl 8) }
            fun int(at: Long): Long { r.seek(at); return (0..3).sumOf { r.read().toLong() shl (8 * it) } }
            if (short(0) != 0x5a4d) return emptyList()
            val pe = int(60)
            if (int(pe) != 0x4550L) return emptyList()
            val table = pe + 24 + short(pe + 20)
            (0 until short(pe + 6)).map { i ->
                val s = ByteArray(8).also { r.seek(table + 40L * i); r.readFully(it) }
                Section(String(s, Charsets.ISO_8859_1).trimEnd('\u0000'), int(table + 40L * i + 20), int(table + 40L * i + 16))
            }
        }
    }.getOrDefault(emptyList())

    /** An installer made with Inno Setup: older ones say so near the start, newer ones in their resources. */
    fun isInno(f: File): Boolean = runCatching {
        RandomAccessFile(f, "r").use { r ->
            val head = ByteArray(0x34).also { r.readFully(it) }
            if (head[0].toInt() != 'M'.code || head[1].toInt() != 'Z'.code) return false
            if (String(head, 0x30, 4, Charsets.ISO_8859_1) == "Inno") return true
            if (ExeInfo.is64Bit(f) != false) return false
            val s = sections(f).firstOrNull { it.name == ".rsrc" } ?: return false
            val b = ByteArray(minOf(s.size, 4L shl 20, r.length() - s.at).toInt()).also { r.seek(s.at); r.readFully(it) }
            String(b, Charsets.ISO_8859_1).let { "rDlPtS" in it || "nS5W7dT\u0083\u00aa\u001b\u000fj" in it }
        }
    }.getOrDefault(false)

    /** Whether an OpenSSL version text that fits [text] stands in the file. */
    fun contains(f: File, text: Regex): Boolean = runCatching {
        val first = "OpenSSL 1.0.2".toByteArray()
        f.inputStream().use { s ->
            val b = ByteArray(1 shl 20)
            var kept = 0
            while (true) {
                val n = s.read(b, kept, b.size - kept)
                if (n <= 0) return false
                val end = kept + n
                var i = 0
                while (i <= end - first.size) {
                    if (b[i] == first[0] && first.indices.all { b[i + it] == first[it] } && text.matchesAt(String(b, i, minOf(48, end - i), Charsets.ISO_8859_1), 0)) return true
                    i++
                }
                kept = minOf(64, end)
                System.arraycopy(b, end - kept, b, 0, kept)
            }
            @Suppress("UNREACHABLE_CODE") false
        }
    }.getOrDefault(false)
}
