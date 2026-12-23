package com.directgames.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lets Wine offer the small screen sizes old games ask for.
 *
 * Wine's own desktop has a fixed list of sizes (win32u, get_screen_sizes) that starts at 640x480. A
 * game drawn at 320x240 then sits small in the middle of a black picture. Four very wide sizes no
 * phone shows give their places in that list to four small ones. In source form:
 * {2880,1620} -> {400,300}, {3200,1800} -> {512,384}, {1920,800} -> {640,400}, {3840,1600} -> {320,240}.
 */
object ScreenSizes {
    private val swap = mapOf((2880 to 1620) to (400 to 300), (3200 to 1800) to (512 to 384), (1920 to 800) to (640 to 400), (3840 to 1600) to (320 to 240))
    private val list = listOf(800 to 600, 1024 to 768, 1600 to 1200, 1280 to 720, 1600 to 900, 1920 to 1080, 2560 to 1440, 2880 to 1620, 3200 to 1800,
        1280 to 800, 1440 to 900, 1680 to 1050, 1920 to 1200, 2560 to 1600, 1440 to 960, 1920 to 1280, 2560 to 1080, 1920 to 800, 3840 to 1600, 1280 to 1024)

    fun bytes(sizes: List<Pair<Int, Int>>): ByteArray =
        ByteBuffer.allocate(8 * sizes.size).order(ByteOrder.LITTLE_ENDIAN).apply { sizes.forEach { putInt(it.first).putInt(it.second) } }.array()

    val before = bytes(list)
    val after = bytes(list.map { swap[it] ?: it })

    /** Where [what] begins in [data], when it is there exactly once. */
    private fun find(data: ByteArray, what: ByteArray): Int {
        var found = -1
        for (i in 0..data.size - what.size step 4) if (data[i] == what[0] && what.indices.all { data[i + it] == what[it] }) { if (found >= 0) return -1; found = i }
        return found
    }

    /** Changes Wine's win32u.so; false when its list looks different, and then nothing is changed. */
    fun apply(win32u: File): Boolean {
        val data = win32u.readBytes()
        val at = find(data, before)
        if (at < 0) return find(data, after) >= 0
        after.copyInto(data, at)
        val next = File(win32u.path + ".new")
        next.writeBytes(data)
        next.setExecutable(true, true)
        return next.renameTo(win32u)
    }
}
