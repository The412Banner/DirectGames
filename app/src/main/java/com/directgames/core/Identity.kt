package com.directgames.core

import java.io.File

/**
 * What tells one computer from another, the same in every game's Windows and for as long as the app is
 * installed. Copy protections allow only a few computers a day, and each game's Windows would be another one:
 * Windows' own number, and the day it was installed, which Wine takes from the time of C:. A game that writes
 * something there would change it. The network card's address: see Runner.networkId.
 */
object Identity {
    private const val KEY = "Software\\Microsoft\\Cryptography"
    private const val NAME = "MachineGuid"

    internal class Known(val number: String, val installed: Long)

    /** Made once. Windows folders from before have the pattern's number, so that one stays. */
    @Synchronized internal fun known(pattern: File, file: File = File(Paths.files, "identity")): Known {
        runCatching { file.readLines().let { Known(it[0], it[1].toLong()) } }.getOrNull()?.takeIf { it.number.length == 36 && it.installed > 0 }?.let { return it }
        val k = Known(number(File(pattern, "system.reg")) ?: java.util.UUID.randomUUID().toString(), System.currentTimeMillis() / 1000 * 1000)
        val next = File(file.path + ".new")
        next.writeText("${k.number}\n${k.installed}\n")
        next.renameTo(file)
        return k
    }

    private fun number(registry: File): String? = runCatching { registry.useLines(Charsets.ISO_8859_1) { l -> l.firstNotNullOfOrNull { Regex("\"$NAME\"=\"([0-9A-Fa-f-]{36})\"").find(it)?.groupValues?.get(1) } } }.getOrNull()

    /** Only while no Wine runs in [prefix]. */
    fun give(prefix: File, k: Known) {
        val r = File(prefix, "system.reg")
        if (number(r)?.equals(k.number, true) != true) Registry(r).set(KEY, NAME, k.number).save()
        date(prefix, k)
    }

    /** Right before something looks. */
    fun date(prefix: File, k: Known) { File(prefix, "drive_c").setLastModified(k.installed) }
}
