package com.directgames.core

import org.json.JSONArray
import java.io.File
import java.io.IOException

/**
 * Presets as files. ".wbp" is what Winlator and the apps made from it write and read, so a preset goes both ways between them and here.
 * MiceWine's ".mwp" is read as well, and any text that names the settings.
 */
object PresetFiles {
    val kinds = setOf("wbp", "mwp", "txt", "json")
    private val folder get() = File(android.os.Environment.getExternalStorageDirectory(), "DirectGames/Presets")

    /** Theirs is read by cutting at these. */
    private fun plain(title: String) = title.replace(Regex("[:,|\\\\/*?\"<>\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().ifEmpty { "Preset" }

    internal fun text(p: OwnPresets.Own) = "ID:CUSTOM-1\nName:${plain(p.title)}\nEnvVars:${p.environment.entries.joinToString(" ") { "${it.key}=${it.value}" }}\n"

    /** Under the name Winlator gives such a file. */
    fun write(p: OwnPresets.Own, to: File = folder): File =
        File(to, "${if (p.engine == Engine.FEX) "fexcore" else "box64"}_${plain(p.title)}.wbp").also { it.parentFile!!.mkdirs(); it.writeText(text(p)) }

    private val value = Regex("\\b((?:FEX|BOX64)_[A-Z0-9_]+)\"?\\s*[=:]\\s*\"?([A-Za-z0-9_.+-]{1,40})(?![^\\s\",;}\\]])")
    /** What is not about how code is translated: files, folders, libraries, records of what happens. */
    private val not = Regex("LOG|DUMP|TRACE|PRELOAD|PATH|LIB|ROOTFS|THUNK|GDB|ARGS|ENV|PROFILE|STATS|CONFIG|BASH|SOCKET|SERVER|CROSS86")
    private val mice = listOf("MMAP32", "AVX", "SSE42", "DYNAREC_BIGBLOCK", "DYNAREC_STRONGMEM", "DYNAREC_WEAKBARRIER", "DYNAREC_PAUSE", "DYNAREC_X87DOUBLE", "DYNAREC_FASTNAN", "DYNAREC_FASTROUND",
        "DYNAREC_SAFEFLAGS", "DYNAREC_CALLRET", "DYNAREC_ALIGNED_ATOMICS", "DYNAREC_NATIVEFLAGS", "DYNAREC_WAIT", "DYNAREC_DIRTY", "DYNAREC_FORWARD")

    /** The preset in [f], not kept yet. Which translator it is for stands in its settings. */
    fun read(f: File): OwnPresets.Own {
        if (f.length() > 100_000) throw IOException(NONE)
        return read(f.nameWithoutExtension, f.readText())
    }

    internal fun read(file: String, text: String): OwnPresets.Own {
        val lines = text.removePrefix("\uFEFF").lines()
        var name = lines.firstOrNull { it.startsWith("Name:", true) }?.substringAfter(':')
        val all = if (lines[0].trim() == "box64Preset") runCatching { JSONArray(lines[1]) }.getOrElse { throw IOException(NONE) }.let { a ->
            name = a.optString(0)
            // ":" is what it writes for a setting nobody touched.
            mice.mapIndexedNotNull { i, n -> a.optString(i + 1).takeIf { it.isNotEmpty() && it != ":" }?.let { "BOX64_$n" to it } }.toMap()
        } else value.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
        val e = if (all.keys.count { it.startsWith("FEX_") } * 2 >= all.size) Engine.FEX else Engine.BOX64
        val values = all.filter { (k, _) -> k.startsWith(e.name + "_") && !not.containsMatchIn(k) }.mapValues { (k, v) ->
            val said = when (v.lowercase()) { "true" -> "1"; "false" -> "0"; else -> v }
            // More does not work in Box64's form for 32-bit programs.
            if (k == Knob.RETURNS.id && said == "2") "1" else said
        }
        if (values.isEmpty()) throw IOException(NONE)
        val title = (name?.trim()?.ifEmpty { null } ?: file.removePrefix("fexcore_").removePrefix("box64_").removePrefix("Box64-")).filter { !it.isISOControl() }.trim().take(36).ifEmpty { Words.of("Preset") }
        val taken = OwnPresets.of(e).map { it.title }.toSet()
        // The one of ours it is closest to.
        val from = Presets.all(e).maxByOrNull { p -> values.count { (k, v) -> p.environment[k] == v } - p.environment.count { (k, _) -> k !in values } } ?: Presets.usual(e)
        val new = OwnPresets.begin(e, from, if (title !in taken) title else (2..999).map { "$title $it" }.first { it !in taken })
        return OwnPresets.Own(new.id, new.title, values, e, from.id)
    }

    const val NONE = "This is no preset for FEX or Box64"
}
