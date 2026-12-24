package com.directgames.core

import java.io.File

/**
 * What a Wine is made of. ARM Wine runs by itself and translates only the game; in it FEXCore, Box64EC
 * or Cross86 has its place. One made of PC programs runs inside Box64 (native/box64) as a whole.
 */
enum class Kind(val unix: String, val windows: String) { ARM("aarch64-unix", "aarch64-windows"), X86("x86_64-unix", "x86_64-windows") }

val Part.kind get() = if (File(dir, "lib/wine/${Kind.X86.unix}").isDirectory && !File(dir, "lib/wine/${Kind.ARM.unix}").isDirectory) Kind.X86 else Kind.ARM
val Part.unix get() = File(dir, "lib/wine/${kind.unix}")
/** Its Windows folders with the folder of [Part.dir] their files come from. */
val Part.folders get() = listOf("system32" to kind.windows, "syswow64" to "i386-windows")

/** How to start a program of this Wine's own (wine, wineserver). */
fun Part.program(name: String): List<String> = File(dir, "bin/$name").path.let { if (kind == Kind.X86) listOf(Box64.file.path, it) else listOf(it) }

object Box64 {
    const val NAME = "Box64 0.4.5"
    val file get() = File(Paths.files, "box64/box64")

    fun environment(wine: Part) = mapOf(
        "BOX64_NOBANNER" to "1", "BOX64_LOG" to "0", "BOX64_NORCFILES" to "1",
        "BOX64_PATH" to File(wine.dir, "bin").path,
        "BOX64_LD_LIBRARY_PATH" to listOf(wine.unix.path, File(Paths.files, "box64").path).joinToString(":"),
    ) + Presets.usual(Engine.BOX64).environment

    /** For those that take a single program to start: a file that starts [wine]. */
    fun starter(wine: Part): File = if (wine.kind == Kind.ARM) File(wine.dir, "bin/wine") else File(Paths.run.apply { mkdirs() }, "wine-x86.sh").apply {
        writeText("#!/system/bin/sh\nexec ${wine.program("wine").joinToString(" ") { "'$it'" }} \"$@\"\n"); setExecutable(true, true)
    }

    /** Services of Windows no game needs; each takes its time inside Box64. Bannerlator leaves out the same. */
    private val idle = listOf("BITS", "Eventlog", "HTTP", "LanmanServer", "NDIS", "PlugPlay", "RpcSs", "scardsvr", "Schedule", "Spooler", "StiSvc", "TermService", "winebus", "winehid", "winebth", "wineusb", "Winmgmt", "wuauserv").map { it.lowercase() }.toSet()

    fun quiet(system: File) = system.writeText(quiet(system.readText(Charsets.ISO_8859_1)), Charsets.ISO_8859_1)

    internal fun quiet(text: String): String {
        val service = Regex("""^\[System\\\\(?:CurrentControlSet|ControlSet001)\\\\Services\\\\([^\\\]]+)]""", RegexOption.IGNORE_CASE)
        var on = false
        return text.split('\n').joinToString("\n") { l ->
            if (l.startsWith("[")) { on = service.find(l)?.let { it.groupValues[1].lowercase() in idle } == true; l }
            else if (on && l.startsWith("\"Start\"=")) "\"Start\"=dword:00000004" else l
        }
    }
}
