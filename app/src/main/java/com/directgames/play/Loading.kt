package com.directgames.play

import java.io.File
import kotlin.math.exp

/**
 * How far a start has come, from 0 to 1. First comes the time until the game's window, measured
 * against the last start; then the shaders built, counted against the last start. It never goes back
 * and is full only when the game is there.
 */
class Loading(private val file: File, private val shaders: Boolean) {
    private val before = runCatching { file.readText().trim().split(' ').map { it.toLong() } }.getOrDefault(emptyList())
    private val usualMs = (before.getOrNull(0) ?: 8_000L).coerceIn(1_000L, 120_000L)
    private val usualBuilt = (before.getOrNull(1) ?: 0L).takeIf { it > 0 } ?: 600L
    private var windowMs = 0L
    private var now = 0f

    /** [ms] since the start, whether the game's picture [began], and shaders [built] so far. */
    fun at(ms: Long, began: Boolean, built: Int): Float {
        if (began && windowMs == 0L) windowMs = ms.coerceAtLeast(1)
        val start = if (windowMs > 0) 1f else ease(ms.toFloat() / usualMs)
        val f = if (shaders) 0.4f * start + (if (windowMs > 0) 0.6f * ease(built.toFloat() / usualBuilt) else 0f) else start
        now = maxOf(now, f.coerceAtMost(0.98f))
        return now
    }

    fun done(built: Int) {
        runCatching { file.parentFile?.mkdirs(); file.writeText("${windowMs.coerceAtLeast(1)} ${if (shaders) built else before.getOrNull(1) ?: 0}") }
    }

    companion object {
        /** Even up to four fifths, then slower and slower: what takes longer than last time still moves. */
        fun ease(x: Float) = if (x < 0.8f) x.coerceAtLeast(0f) else 1f - 0.2f * exp(-(x - 0.8f) / 0.2f)
    }
}
