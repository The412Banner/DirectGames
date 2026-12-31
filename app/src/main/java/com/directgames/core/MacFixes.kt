package com.directgames.core

import java.io.File

/**
 * What single Mac games need to run well on a phone. The rules and their reasons are Machlator's (K1rAQu, MIT:
 * GameProfiles.kt), whose own app sets the same before a start. The user's variables for a game count more.
 */
object MacFixes {
    /**
     * A game that wants more memory than a phone has: [side] is the longest side of its textures, [sparse] whether its
     * memory for graphics is filled only where it is used (up to [sparseMb] of the phone's), [cold] whether what it does
     * not use goes to storage, [together] whether its textures lie in that memory. For phones with up to [upTo] MB.
     */
    private class Large(val side: Int, val sparse: Boolean = false, val cold: Boolean = false, val upTo: Int = 12 * 1024, val sparseMb: Int = upTo, val together: Boolean = false)

    private val large = mapOf(
        "com.nacon.robocoproguecity" to Large(256, sparse = true),
        // Assassin's Creed Shadows
        "com.ubisoft.assassinscreed.Red" to Large(256, sparse = true, upTo = 16 * 1024, sparseMb = 12 * 1024, together = true),
        // No Man's Sky
        "uk.co.hellogames.nms" to Large(512),
        "com.Facepunch-Studios-LTD.Rust" to Large(512, cold = true),
    )

    /** Chips with an Adreno 7xx, on which the ground of Baldur's Gate 3 flickers. */
    private val sevens = listOf("SM8450", "SM8475", "SM8550", "QCS8550", "QCM8550", "SG8275", "SM8635", "SM8650", "SM7475", "SM7550", "SM7675")

    private fun String.of(id: String) = startsWith(id, ignoreCase = true)
    /** A phone says a little less than it was sold with. */
    private fun need(id: String, memory: Int) = large.entries.firstOrNull { id.of(it.key) }?.value?.takeIf { memory in 1..it.upTo }

    /** For the game with this [id], on a phone with [memory] MB and this [chip]. */
    fun environment(id: String, memory: Int, chip: String): Map<String, String> = buildMap {
        need(id, memory)?.let { n ->
            put("MACHLATOR_TEXTURE_MAX", "${n.side}")
            if (n.sparse && memory <= n.sparseMb) put("MACHLATOR_SPARSE_HEAPS", "1")
            if (n.cold) put("MACHLATOR_COLD_MEMORY", "1")
        }
        // Dead Island 2 loses the graphics chip with Turnip's early depth test.
        if (id.of("com.plaion.DeadIsland2")) put("MACHLATOR_TURNIP_NOLRZ", "1")
        if (id.of("com.larian.bg3") && sevens.any { chip.of(it) }) put("MACHLATOR_TURNIP_NOPREAMBLE", "1")
        // Project Zomboid: the memory its Java asks for on a Mac cannot be had here.
        if (id.equals("Project Zomboid", ignoreCase = true)) put("_JAVA_OPTIONS", "-Xms512m ${if (memory in 1..8 * 1024) "-Xmx2048m " else ""}-XX:MaxGCPauseMillis=120 -XX:+UseStringDeduplication -XX:MinHeapFreeRatio=10 -XX:MaxHeapFreeRatio=20 -XX:ParallelGCThreads=6 -XX:ConcGCThreads=2")
    }

    // ---- the picture's size

    /**
     * Some games draw at a size of their own, whatever screen they are told of: Control makes 1920x1080 with every edge
     * smoothed four times out of itself, which was then shrunk to the 1280x720 chosen here. In one scene on an Adreno 850:
     * 18 pictures a second so, 50 at the chosen size without the smoothing (12-30).
     *
     * Before a start: no larger than [size]. What the user has set smaller stays, and so does smoothing once turned on
     * again. [mark] keeps what was set last. True when something was changed.
     */
    fun fit(id: String, home: File, size: Pair<Int, Int>, mark: File): Boolean {
        if (!id.of("com.remedygames.control")) return false
        val file = File(home, "Library/Application Support").listFiles().orEmpty().filter { it.name.of("com.remedygames.control") }.map { File(it, "renderer.ini") }.firstOrNull { it.isFile } ?: return false
        val before = file.readText()
        val last = runCatching { mark.readText().trim() }.getOrNull()
        val after = fit(before, size, last)
        if (after != before) { val new = File(file.path + ".new"); new.writeText(after); if (!new.renameTo(file)) { new.delete(); return false } }
        mark.writeText("${size.first}x${size.second}")
        return after != before
    }

    internal fun fit(text: String, size: Pair<Int, Int>, last: String?): String {
        fun line(name: String) = Regex("(\"$name\"\\s*:\\s*)(\\d+)")
        fun get(name: String) = line(name).find(text)?.groupValues?.get(2)?.toLongOrNull()
        var t = text
        for (kind in listOf("Output", "Render")) {
            val w = get("m_i${kind}ResolutionX") ?: continue; val h = get("m_i${kind}ResolutionY") ?: continue
            if (w * h > size.first.toLong() * size.second || "${w}x$h" == last) {
                t = line("m_i${kind}ResolutionX").replace(t) { it.groupValues[1] + size.first }
                t = line("m_i${kind}ResolutionY").replace(t) { it.groupValues[1] + size.second }
            }
        }
        if (last == null) t = line("m_eMSAAQuality").replace(t) { it.groupValues[1] + "0" }
        return t
    }

    /** MachlatorJni.EXP_HEAP_TEXTURES, for one whose textures go into its own memory. */
    fun flags(id: String, memory: Int): Int = if (need(id, memory)?.let { it.together && !(it.sparse && memory <= it.sparseMb) } == true) com.K1rAQu.Machlator.MachlatorJni.EXP_HEAP_TEXTURES else 0
}
