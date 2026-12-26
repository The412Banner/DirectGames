package com.directgames.core

import java.io.File
import java.security.MessageDigest

/**
 * What tells one computer from another. Copy protections allow an account only a few computers a day, so
 * one phone has to be one computer: in every game's Windows, on every Wi-Fi, after an update and even after the
 * app was removed and installed again. Everything here is therefore made from the number Android gives this app
 * on this phone, never by chance or from the time. That number itself is not told to games.
 */
object Identity {
    private const val KEY = "Software\\Microsoft\\Cryptography"
    private const val NAME = "MachineGuid"
    private const val DAY = 86_400L

    /** Android's number, set at the app's start. */
    @Volatile internal var phone = ""

    private fun made(what: String) = MessageDigest.getInstance("SHA-256").digest("DirectGames/$what/$phone".toByteArray())
    private fun hex(b: List<Byte>) = b.joinToString("") { "%02x".format(it) }

    /** Windows' own number. */
    val number: String get() = made("windows").toMutableList().let { b ->
        b[6] = (b[6].toInt() and 0x0f or 0x40).toByte(); b[8] = (b[8].toInt() and 0x3f or 0x80).toByte()
        listOf(0..3, 4..5, 6..7, 8..9, 10..15).joinToString("-") { hex(b.slice(it)) }
    }

    /** The day Windows was installed, which Wine takes from the time of C:. A second in 2024. */
    val installed: Long get() = java.nio.ByteBuffer.wrap(made("installed")).long.let { (1_704_067_200L + Math.floorMod(it, 365 * DAY)) * 1000 }

    /** From this Wine makes the network card's address where Android hides the real one or gives one by chance (wine/fixes.py). */
    val network: String get() = hex(made("network").toList()).take(32)

    /** Only while no Wine runs in [prefix]. */
    fun give(prefix: File) {
        val r = File(prefix, "system.reg")
        if ("\"$NAME\"=\"$number\"" !in r.readText(Charsets.ISO_8859_1)) Registry(r).set(KEY, NAME, number).save()
        date(prefix)
    }

    /** Right before something looks: a game that writes to C: changes its time. */
    fun date(prefix: File) { File(prefix, "drive_c").setLastModified(installed) }
}
