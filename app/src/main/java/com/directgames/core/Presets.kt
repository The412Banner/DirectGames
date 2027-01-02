package com.directgames.core

import java.io.File

/** How exactly PC code is translated: ready-made choices, the same ones and values as in Bannerlator. */
open class Preset(val id: String, val title: String, val environment: Map<String, String>)

/** The programs that translate. Each has its own settings; Box64 and its form for ARM Wine, Box64EC, share theirs. */
enum class Engine { FEX, BOX64, CROSS86 }

val Part.engine get() = when { File(dir, "system32/box64ec.dll").isFile || type == PartType.BOX64 -> Engine.BOX64; "cross86" in name.lowercase() -> Engine.CROSS86; else -> Engine.FEX }

object Presets {
    private fun fex(id: String, title: String, tso: Int, vector: Int, copies: Int, half: Int, x87: Int, blocks: Int, vararg more: Pair<String, String>) = Preset(id, title, mapOf(
        "FEX_TSOENABLED" to "$tso", "FEX_VECTORTSOENABLED" to "$vector", "FEX_MEMCPYSETTSOENABLED" to "$copies", "FEX_HALFBARRIERTSOENABLED" to "$half", "FEX_X87REDUCEDPRECISION" to "$x87", "FEX_MULTIBLOCK" to "$blocks",
    ) + more)

    // WinNative's.
    private val far = arrayOf("FEX_SMCCHECKS" to "none", "FEX_DISABLEL2CACHE" to "1", "FEX_DYNAMICL1CACHE" to "1", "FEX_DYNAMICL1CACHEINCREASECOUNTHEURISTIC" to "250", "FEX_DYNAMICL1CACHEDECREASECOUNTHEURISTIC" to "50")

    private val fex = listOf(
        fex("STABILITY", "Stability", 1, 1, 1, 1, 0, 0),
        fex("COMPATIBILITY", "Compatibility", 1, 1, 1, 1, 0, 1),
        fex("INTERMEDIATE", "Intermediate", 1, 0, 0, 1, 1, 1),
        fex("PERFORMANCE", "Performance", 0, 0, 0, 0, 1, 1),
        fex("PERFORMANCE_TSO", "Performance (TSO)", 1, 0, 0, 0, 1, 1),
        fex("EXTREME", "Extreme-wn", 0, 0, 0, 0, 1, 1, *far),
        fex("EXTREME_TSO", "Extreme (TSO)-wn", 1, 0, 0, 0, 1, 1, *far),
        // GameNative's.
        fex("EXTREME_GN", "Extreme-gn", 0, 0, 0, 0, 1, 1, "FEX_SMALLTSCSCALE" to "1", "FEX_VOLATILEMETADATA" to "1"),
        fex("DENUVO", "Denuvo", 0, 0, 0, 0, 1, 1, "FEX_SMCCHECKS" to "full", "FEX_HIDEHYPERVISORBIT" to "1"),
        // These two are WinlatorMali's (GunaCharanTeja).
        fex("PERFORMANCE_X87_OFF", "Performance (full x87)", 0, 0, 0, 0, 0, 1),
        fex("UNREAL_ENGINE_3", "Unreal Engine 3", 1, 1, 1, 1, 1, 0),
    )

    /** Values in the order of [names]; what follows are settings only some presets have. */
    private fun box(id: String, title: String, values: String, more: String = ""): Preset {
        fun name(n: String) = if (n in listOf("AVX", "UNITYPLAYER", "UNITY", "MMAP32", "DYNACACHE", "AES", "PCLMULQDQ", "SHAEXT", "SSE42", "SSE_FLUSHTO0", "X87_NO80BITS", "CPUTYPE", "MAXCPU", "DYNAREC")) "BOX64_$n" else "BOX64_DYNAREC_$n"
        return Preset(id, title, names.zip(values.split(' ')).associate { (n, v) -> name(n) to v } + more.split(' ').filter { it.isNotEmpty() }.associate { name(it.substringBefore('=')) to it.substringAfter('=') })
    }
    private val names = listOf("SAFEFLAGS", "FASTNAN", "FASTROUND", "X87DOUBLE", "BIGBLOCK", "STRONGMEM", "FORWARD", "CALLRET", "WAIT", "AVX", "UNITYPLAYER", "MMAP32")

    private val box64 = listOf(
        box("STABILITY", "Stability", "2 0 0 1 0 2 128 0 0 0 1 0"),
        box("COMPATIBILITY", "Compatibility", "2 0 0 1 0 1 128 0 1 0 1 0"),
        box("INTERMEDIATE", "Intermediate", "2 1 0 1 1 0 128 1 1 0 0 1"),
        box("PERFORMANCE", "Performance", "1 1 1 0 3 0 512 1 1 0 0 1"),
        box("PERFORMANCE_MALI", "Performance (Mali)", "0 1 0 0 3 0 512 1 1 0 0 1", "WEAKBARRIER=1 NATIVEFLAGS=0"),
        box("EXTREME", "Extreme", "1 1 1 0 3 0 512 1 1 0 0 1", "WEAKBARRIER=1 DIRTY=1 NATIVEFLAGS=0"),
        box("EXTREME_2", "Extreme-2", "1 1 2 0 3 0 1024 1 1 0 0 1", "DYNAREC=1 SEP=1 WEAKBARRIER=2 ALIGNED_ATOMICS=0 DF=1 DIRTY=0 NATIVEFLAGS=1 PAUSE=0 NOARCH=0 VOLATILE_METADATA=1 DYNACACHE=0 AES=1 PCLMULQDQ=1 SHAEXT=1 SSE42=1 SSE_FLUSHTO0=0 X87_NO80BITS=0 CPUTYPE=0 MAXCPU=0 UNITY=0"),
        box("UNITY", "Unity", "1 1 1 0 3 1 512 1 0 2 0 0", "NATIVEFLAGS=0"),
        box("UNITY_MONO_BLEEDING_EDGE", "Unity Mono Bleeding Edge", "1 1 1 0 0 1 512 1 0 0 0 0", "NATIVEFLAGS=0"),
        box("DENUVO", "Denuvo", "2 0 0 1 0 3 512 0 0 0 1 0", "NATIVEFLAGS=0"),
    )

    /** Cross86 knows these by itself. */
    private val cross86 = listOf("default" to "Default", "performance" to "Performance", "compat" to "Compatibility", "strict" to "Strict").map { (id, title) -> Preset(id, title, mapOf("CROSS86_PRESET" to id)) }

    /** Those offered on this phone, the user's own first, and the one in use. */
    fun offered(e: Engine, now: String?) = OwnPresets.of(e) + all(e).filter { it.id != "PERFORMANCE_MALI" || Mali.here || it.id == now }
    /** Ours. */
    fun all(e: Engine) = when (e) { Engine.FEX -> fex; Engine.BOX64 -> box64; Engine.CROSS86 -> cross86 }
    fun usual(e: Engine) = all(e).first { it.id == when (e) { Engine.FEX -> "PERFORMANCE_TSO"; Engine.BOX64 -> "EXTREME"; Engine.CROSS86 -> "default" } }

    /** The game's own choice, then the general one, then ours. */
    fun of(e: Engine, game: GameEntry?) = pick(e, game?.presets?.get(e), Settings.preset(e))
    internal fun pick(e: Engine, own: String?, general: String?) = (OwnPresets.of(e) + all(e)).let { l -> l.firstOrNull { it.id == own } ?: l.firstOrNull { it.id == general } } ?: usual(e)

    /**
     * WowBox64, for a game's 32-bit programs, and Box64 under the x86-64 Wine keep memory in a PC's strict order, unless a preset was picked by hand. Without it
     * programs with many threads stand still at some point: each waits for another, and the wake-up was missed. Its levels
     * 1 to 3 only make that rarer, and 4 needs 0.4.6. It costs about 2 %. FEX has the same switched on (FEX_TSOENABLED).
     */
    internal fun strict(own: String?, general: String?) = if (own == null && general == null) mapOf("BOX64_DYNAREC_STRONGMEM" to "4") else emptyMap()

    /** Whether WowBox64 runs the game's 32-bit programs; otherwise what runs the 64-bit ones does. */
    fun boxed(game: GameEntry?) = game?.boxed ?: Settings.boxed
}
