package com.directgames.play

/** When the last pictures came, for the HUD: counted as native/dgscreen does it for games. */
class FrameTimes {
    private val at = LongArray(10_000)
    private var count = 0L

    @Synchronized fun add(time: Long) { at[(count++ % at.size).toInt()] = time }

    /** Pictures in the last second, all of them, and in milliseconds how long the slowest 1 %, 0.1 % and 0.01 % took on average. */
    @Synchronized fun stats(now: Long = System.nanoTime(), width: Int = 0, height: Int = 0): Screen.Stats {
        val kept = minOf(count, at.size.toLong()).toInt()
        val times = LongArray(kept) { at[((count - kept + it) % at.size).toInt()] }
        val out = FloatArray(21)
        val recent = times.count { now - it < 1_000_000_000L }
        if (recent > 1) out[2] = (recent - 1) * 1e9f / (times.last() - times[kept - recent]).coerceAtLeast(1)
        val gaps = LongArray((kept - 1).coerceAtLeast(0)) { times[it + 1] - times[it] }.apply { sort() }
        // While nothing came for long, the stream stood still.
        val end = gaps.indexOfFirst { it >= 2_000_000_000L }.let { if (it < 0) gaps.size else it }
        fun slow(part: Int): Float { val n = (end / part).coerceAtLeast(1); var sum = 0L; for (i in (end - n).coerceAtLeast(0) until end) sum += gaps[i]; return if (end == 0) 0f else sum / 1e6f / minOf(n, end) }
        out[3] = slow(100); out[10] = slow(1000); out[11] = slow(10_000)
        out[4] = count.toFloat(); out[5] = width.toFloat(); out[6] = height.toFloat(); out[12] = out[2]
        return Screen.Stats(out)
    }
}
