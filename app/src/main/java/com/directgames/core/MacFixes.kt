package com.directgames.core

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

    /** MachlatorJni.EXP_HEAP_TEXTURES, for one whose textures go into its own memory. */
    fun flags(id: String, memory: Int): Int = if (need(id, memory)?.let { it.together && !(it.sparse && memory <= it.sparseMb) } == true) com.K1rAQu.Machlator.MachlatorJni.EXP_HEAP_TEXTURES else 0
}
