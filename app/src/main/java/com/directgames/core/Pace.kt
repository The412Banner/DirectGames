package com.directgames.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** Which frame rates fit the display evenly, so that every picture stays on it equally long. */
object Pace {
    /** The game draws [fps], [times] as many pictures are shown, on a display running at [hz]. */
    data class Step(val fps: Int, val times: Int, val hz: Int) {
        val name get() = if (times == 1) "$fps FPS" else "$fps → ${fps * times}"
        val full get() = if (times == 1) name else "$fps ×$times → ${fps * times}"
    }

    private const val LOWEST = 20

    /** [hz] is a whole multiple of [shown]; 59.94 counts as 60. */
    private fun even(hz: Float, shown: Int): Boolean {
        val n = (hz / shown).roundToInt()
        return n >= 1 && abs(hz - n * shown) <= 0.01f * hz
    }

    /** The usual limits, up to what the display can show. */
    fun limits(rates: List<Float>): List<Int> = (rates.maxOrNull() ?: 60f).roundToInt().let { top -> listOf(30, 40, 60, 90, 120, 144, 165).filter { it < top } + top }

    /** The steps for a multiplier: each refresh rate shared out evenly, fastest first. */
    fun steps(times: Int, rates: List<Float>): List<Step> = rates.map { it.roundToInt() }.distinct().filter { it % times == 0 && it / times >= LOWEST }
        .map { Step(it / times, times, it) }.distinctBy { it.fps }.sortedByDescending { it.fps }

    /** The step in force: the user's limit where it is even, else the next one below it; 0 = the fastest. */
    fun step(limit: Int, times: Int, rates: List<Float>): Step? = steps(times, rates).let { s -> if (limit == 0) s.firstOrNull() else s.firstOrNull { it.fps <= limit } ?: s.lastOrNull() }

    /** The slowest refresh rate that [shown] pictures a second fit evenly; without one, or without a limit, the fastest. */
    fun refresh(shown: Int, rates: List<Float>): Float = rates.filter { shown > 0 && even(it, shown) }.minOrNull() ?: rates.maxOrNull() ?: 60f

    /**
     * What a game can do: the best ten seconds of the last two minutes, so that a film at 30 or a
     * slow scene does not count for it. A game held at its limit may well be able to do more, as
     * it did before.
     */
    class Reach {
        var best = 0f; private set
        private val recent = ArrayDeque<Float>()
        private var since = 0L
        private var sum = 0f
        private var count = 0

        fun add(now: Long, fps: Float, limit: Int) {
            if (since == 0L) since = now
            sum += fps; count++
            if (best == 0f) best = fps
            if (now - since < 10_000) return
            val mean = sum / count
            since = now; sum = 0f; count = 0
            if (limit > 0 && mean >= limit * 0.97f) { best = maxOf(best, limit.toFloat()); return }
            recent += mean
            if (recent.size > 12) recent.removeFirst()
            best = recent.max()
        }
    }

    /** The best step for a game that reaches [fps]: as many frames of its own as it can hold, then as many shown as possible. */
    fun suggest(fps: Float, rates: List<Float>): Step? = (2..4).flatMap { steps(it, rates) }.filter { it.fps <= fps * 1.03f }
        .maxWithOrNull(compareBy<Step> { it.fps }.thenBy { it.hz })
}
