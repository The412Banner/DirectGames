package com.directgames.core

import java.io.File

/** Which cores of the processor a game may use, and whether Windows is told so. */
object Cores {
    /** Choices beside a list like "0,1,6": left to the app, all, or those that are not much slower than the fastest. */
    const val ALL = "all"
    const val FAST = "fast"
    /** Cores under this share of the fastest one's speed are slow ones (as in Bannerlator). */
    private const val FAST_PERCENT = 70

    /** [cores] in rising order. [seen]: Windows knows of these only. */
    class Plan(val cores: List<Int>, val seen: Boolean) {
        val mask get() = cores.fold(0L) { m, c -> m or (1L shl c) }.toString(16)
        /** For Wine: how many, and which they are. */
        val topology get() = "${cores.size}:${cores.joinToString(",")}"
    }

    private fun speed(c: CpuCores.Core) = if (c.maxKhz > 0) c.maxKhz else c.capacity.toLong()

    fun fast(all: List<CpuCores.Core>): List<Int> {
        val top = all.maxOfOrNull(::speed) ?: 0
        return all.filter { speed(it) * 100 >= top * FAST_PERCENT }.map { it.index }.sorted()
    }

    /** The [n] fastest. */
    fun fastest(all: List<CpuCores.Core>, n: Int): List<Int> = all.sortedWith(compareByDescending(::speed).thenBy { it.index }).take(n).map { it.index }.sorted()

    /** What a choice means on this phone; never nothing. */
    fun list(choice: String?, all: List<CpuCores.Core>, limit: Int? = null): List<Int> {
        val every = all.map { it.index }.sorted()
        return when (choice) {
            null -> when (limit) { null -> every; 0 -> fast(all); else -> fastest(all, limit) }
            ALL -> every
            FAST -> fast(all)
            else -> choice.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in every }.distinct().sorted()
        }.ifEmpty { every }
    }

    /** Null: all of them, nothing has to be done. The game's own choice comes first, then the general one, then what is known about the game. */
    fun plan(game: GameEntry, all: List<CpuCores.Core> = CpuCores.read(), limit: Int? = Fixes.cores(Fixes.of(game))): Plan? {
        val l = list(game.cores ?: Settings.cores, all, limit)
        return if (l.size == all.size) null else Plan(l, game.coresSeen ?: Settings.coresSeen)
    }

    /** "0–3, 6" */
    fun says(cores: List<Int>): String {
        val out = ArrayList<String>()
        var i = 0
        while (i < cores.size) {
            var j = i
            while (j + 1 < cores.size && cores[j + 1] == cores[j] + 1) j++
            out += if (j - i >= 2) "${cores[i]}–${cores[j]}" else cores.subList(i, j + 1).joinToString(", ")
            i = j + 1
        }
        return out.joinToString(", ")
    }

    /** How fast a core runs now, in kHz; 0 = the phone does not say. */
    fun now(core: Int): Long = runCatching { File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq").readText().trim().toLong() }.getOrDefault(0)

    /** Put before a command: it and all it starts stay on these cores. */
    fun before(plan: Plan?): List<String> = if (plan == null) emptyList() else listOf("/system/bin/taskset", plan.mask)
}
