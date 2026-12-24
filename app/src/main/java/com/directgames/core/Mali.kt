package com.directgames.core

/**
 * What can be tried on phones with a Mali graphics chip; on others nothing of it is shown or used.
 * The first four our own Vulkan part does for any driver, the rest only PanVK drivers know, and not
 * all of them. After Bannerlator and the read-me of FristOneRR's driver.
 */
enum class Mali(val title: String, private val variable: String, val usual: String, vararg val choices: Pair<String, String>, val panvk: Boolean = false) {
    /** How textures packed for a PC get to a chip that cannot read them (native/dgvk/src/textures.rs). */
    TEXTURES("Textures", "DG_TEXTURES", "", "" to "Automatic", "small" to "Small", "plain" to "Best picture", "cpu" to "By the processor"),
    MEMORY("Graphics memory", "DG_MEMORY", "", "" to "Automatic", "512" to "512 MB", "1024" to "1 GB", "2048" to "2 GB", "3072" to "3 GB", "4096" to "4 GB", "6144" to "6 GB"),
    CARD("Graphics card games see", "", "", "" to "Automatic", "10de:2187" to "GeForce GTX 1650 SUPER", "10de:13c2" to "GeForce GTX 970", "10de:06c0" to "GeForce GTX 480", "8086:3e91" to "Intel UHD 630"),
    HIDDEN("Hidden driver features", "DG_HIDE", ""),
    STENCIL("Fix black triangles", "PANVK_STENCIL_LATE", "off", panvk = true),
    GEOMETRY("Geometry memory", "PANVK_POLY_HEAP_MB", "", "" to "Automatic", "32" to "32 MB", "64" to "64 MB", "128" to "128 MB", "256" to "256 MB", panvk = true),
    TILES("Tile memory", "PANVK_TILER_HEAP_MB", "", "" to "Automatic", "64" to "64 MB", "128" to "128 MB", "256" to "256 MB", "1024" to "1 GB", panvk = true),
    JOBS("Job size", "PANVK_ATOM_STRIDE", "", "" to "Automatic", "56" to "56", "64" to "64", panvk = true);

    val isSwitch get() = usual == "off"
    /** What counts for [game]; without one, the general choice. */
    fun of(game: GameEntry?) = game?.mali?.get(this) ?: Settings.mali(this) ?: usual

    companion object {
        val here get() = Phone.current.family == Phone.Family.MALI
        fun isPanvk(driver: Part?) = driver?.name?.contains("panvk", true) == true
        /** Those that do something with [driver]. */
        fun with(driver: Part?) = entries.filter { !it.panvk || isPanvk(driver) }

        /** Driver features games can do without, by the names of their extensions. */
        val features = listOf(
            "Pipeline libraries" to "VK_EXT_graphics_pipeline_library", "Dynamic state 3" to "VK_EXT_extended_dynamic_state3", "Descriptor buffers" to "VK_EXT_descriptor_buffer",
            "Dynamic rendering" to "VK_KHR_dynamic_rendering", "Host image copy" to "VK_EXT_host_image_copy",
        )

        fun environment(game: GameEntry?, driver: Part?) = if (here) environment(with(driver)) { it.of(game) } else emptyMap()

        internal fun environment(all: List<Mali>, of: (Mali) -> String) = buildMap {
            for (m in all) of(m).takeIf { it != m.usual && m != CARD }?.let { put(m.variable, if (m.isSwitch) "1" else it) }
        }

        /** The card is DXVK's to tell, which answers for DirectX 12 as well. */
        fun card(game: GameEntry?): String? = if (here) card(CARD.of(game)) else null
        internal fun card(ids: String): String? = ids.takeIf { ':' in it }?.split(':')?.let { (v, d) -> listOf("dxgi", "d3d9").joinToString("; ") { "$it.customVendorId = $v; $it.customDeviceId = $d" } }
    }
}
