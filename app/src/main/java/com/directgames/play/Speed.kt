package com.directgames.play

import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import com.winlator.star.widget.gpu.KgslGpuFallback
import kotlin.math.abs

/**
 * What Android is told so that it gives a game its full speed.
 *
 * The state (starting, being played, neither) lets the phone's own game mode do its part. The hints
 * name the game's busiest threads, at most two, and say that they are late: Android then raises
 * their processor speed. That ends while the game holds its frame rate, when the phone saves power
 * and when it is too hot. While the graphics chip has room to spare it is the processor that holds the
 * game back, often through threads that wait for each other and so look half idle; then those count too, as long as the game really gets faster by it.
 *
 * The hints come from DroidDeck (GPL-3.0, session/GameThreadHints.kt) by kmnkv1, Tapuuk and xlulx,
 * by way of Bannerlator. As there they are for the Snapdragon 8 Elite.
 */
class Speed(private val context: Context, private val fps: () -> Float, private val hz: () -> Float, private val limit: () -> Int) {
    enum class State { NONE, STARTING, PLAYING }

    private var state = State.NONE
    private var worker: Thread? = null

    fun tell(s: State) {
        if (s == state) return
        state = s
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            context.getSystemService(GameManager::class.java)?.setGameState(GameState(s == State.STARTING, if (s == State.PLAYING) GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE else GameState.MODE_NONE))
        }.onFailure { Log.w(TAG, "state", it) }
        worker?.interrupt()
        worker = null
        if (s != State.PLAYING || Build.VERSION.SDK_INT < 31 || !supported(Build.SOC_MODEL)) return
        val hints = context.getSystemService(PerformanceHintManager::class.java) ?: return
        val power = context.getSystemService(PowerManager::class.java)
        worker = Thread({ run(hints, power) }, "speed").apply { isDaemon = true; start() }
    }

    private fun run(hints: PerformanceHintManager, power: PowerManager) {
        val scanner = Scanner()
        var session: PerformanceHintManager.Session? = null
        var chosen = emptySet<Int>()
        val rates = ArrayDeque<Float>()
        var heldFor = 0
        var round = 0
        val trial = Trial()
        try {
            while (true) {
                if (round++ % 20 == 0) {
                    val busy = trial.without(scanner.sample())
                    rates += fps()
                    if (rates.size > 3) rates.removeFirst()
                    val holds = rates.size == 3 && holds(rates.average().toFloat(), hz(), limit())
                    heldFor = if (holds) heldFor + 1 else 0
                    val next = when {
                        power.isPowerSaveMode || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL || heldFor >= 10 -> emptySet()
                        holds -> pick(chosen, busy.filterKeys { it in chosen })
                        else -> pick(chosen, busy, least(gpu()))
                    }.let { trial.judge(it, it - chosen, busy, rates.takeLast(2)) }
                    if (next != chosen) {
                        session?.close()
                        session = if (next.isEmpty()) null else runCatching { hints.createHintSession(next.toIntArray(), TARGET) }.onFailure { Log.w(TAG, "hints", it) }.getOrNull()
                        chosen = if (session == null) emptySet() else next
                        Log.i(TAG, "faster: " + chosen.joinToString { "${name("/proc/$it/comm")} ${((busy[it] ?: 0.0) * 100).toInt()}%" }.ifEmpty { "nothing" } + " (${rates.average().toInt()} fps)")
                    }
                }
                session?.reportActualWorkDuration(TARGET * 3 / 2)
                Thread.sleep(50)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Log.w(TAG, "hints", e)
        } finally {
            session?.close()
        }
    }

    /** Half idle threads are only tried: without a gain after three seconds they are left alone again. */
    internal class Trial {
        private val useless = HashSet<Int>()
        private var threads = emptySet<Int>()
        private var before = 0f
        private var rounds = 0

        fun without(busy: Map<Int, Double>) = busy.filterKeys { it !in useless }

        /** [new]: those of [chosen] that had no hint so far. [rates]: the frame rate of the last two seconds. */
        fun judge(chosen: Set<Int>, new: Set<Int>, busy: Map<Int, Double>, rates: List<Float>): Set<Int> {
            val half = new.filter { (busy[it] ?: 0.0) < BUSY }.toSet()
            val rate = rates.average().toFloat()
            if (half.isNotEmpty()) {
                // As a game starts its rate jumps about: nothing to compare with yet.
                if (rates.size < 2 || abs(rates[0] - rates[1]) > 0.05f * rate) return chosen - half
                threads = half; before = rate; rounds = 0
                return chosen
            }
            if (threads.isEmpty() || ++rounds < 3) return chosen
            val tried = threads
            threads = emptySet()
            if (rate >= before * 1.04f || !chosen.containsAll(tried)) return chosen
            useless += tried
            return chosen - tried
        }
    }

    /** How busy each thread of the busiest programs is, from 0 to 1. */
    private class Scanner {
        private val ticks = Os.sysconf(OsConstants._SC_CLK_TCK).toDouble()
        private var last = 0L
        private var programs = emptyMap<Int, Long>()
        private var threads = emptyMap<Int, Long>()
        private var before = emptyMap<Int, Double>()

        fun sample(): Map<Int, Double> {
            val now = System.nanoTime()
            val seconds = (now - last) / 1e9
            last = now
            val all = numbers("/proc").filter { it != Process.myPid() }.mapNotNull { p -> used("/proc/$p/stat")?.let { p to it } }.toMap()
            val top = all.mapValues { (p, t) -> t - (programs[p] ?: t) }.filterValues { it > 0 }.entries.sortedByDescending { it.value }.take(3)
            programs = all
            val each = HashMap<Int, Long>()
            val busy = HashMap<Int, Double>()
            for ((p, _) in top) for (t in numbers("/proc/$p/task")) {
                val n = used("/proc/$p/task/$t/stat") ?: continue
                each[t] = n
                threads[t]?.let { val now = (n - it) / ticks / seconds; busy[t] = before[t]?.let { b -> (now + b) / 2 } ?: now }
            }
            threads = each
            before = busy
            return busy
        }

        private fun numbers(folder: String) = File(folder).list().orEmpty().mapNotNull { it.toIntOrNull() }
        private fun used(file: String): Long? = runCatching { File(file).readText().substringAfterLast(") ").split(' ').let { it[11].toLong() + it[12].toLong() } }.getOrNull()
    }

    companion object {
        private const val TAG = "DirectGames speed"
        private const val TARGET = 10_000_000L
        /** A thread that is worth it in any case. */
        internal const val BUSY = 0.6

        internal fun supported(chip: String) = chip.trim().uppercase().removePrefix("QTI ").let { it.startsWith("SM8750") || it.startsWith("CQ8725S") }

        /** The game is as fast as the display, half of it and so on, or as fast as it may be. */
        internal fun holds(fps: Float, hz: Float, limit: Int): Boolean =
            fps >= 10 && ((1..4).map { hz / it } + limit.toFloat()).any { it > 0 && abs(fps - it) < 0.08f * it }

        /** How busy the graphics chip is, in percent. */
        private fun gpu(): Int? = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").readText().filter(Char::isDigit).toInt() }.getOrNull()
            // Most phones keep that from apps.
            ?: runCatching { KgslGpuFallback.busyPercent() }.getOrNull()

        /** From which share of its time on a thread counts as busy. */
        internal fun least(gpu: Int?) = if (gpu != null && gpu < 80) 0.35 else BUSY

        internal fun pick(chosen: Set<Int>, busy: Map<Int, Double>, least: Double = BUSY): Set<Int> =
            busy.entries.filter { (t, share) -> share >= if (t in chosen) 0.15 else least }
                .sortedWith(compareByDescending<Map.Entry<Int, Double>> { it.key in chosen }.thenByDescending { it.value })
                .take(2).map { it.key }.toSet()

        private fun name(file: String) = runCatching { File(file).readText().trim() }.getOrDefault("?")
    }
}
