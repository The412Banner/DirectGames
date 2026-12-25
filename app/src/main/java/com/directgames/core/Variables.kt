package com.directgames.core

/** Environment variables that do something here, to choose from. Everything else can be written by hand. */
enum class Variable(val title: String, val id: String, val several: Boolean, /** In plain words, behind the "?". */ val what: String, vararg val values: String) {
    DXVK_HUD("DXVK display", "DXVK_HUD", true, "Shows numbers of DirectX 8 to 11 games on the picture.", "fps", "frametimes", "gpuload", "memory", "compiler", "version", "api", "pipelines", "drawcalls", "full"),
    TURNIP("Turnip options", "TU_DEBUG", true, "Switches of the Turnip graphics driver, for games with picture errors.", "sysmem", "gmem", "nolrz", "noubwc", "flushall", "nobin", "forcebin", "syncdraw"),
    VKD3D("DirectX 12 options", "VKD3D_CONFIG", true, "Switches for DirectX 12 games that crash or look wrong.", "nodxr", "single_queue", "force_host_cached", "no_staggered_submit", "skip_application_workarounds"),
    LEVEL("Highest DirectX 12 level", "VKD3D_FEATURE_LEVEL", false, "The newest DirectX 12 features the game sees. A lower level can help if it crashes at the start.", "11_0", "11_1", "12_0", "12_1", "12_2"),
    SHADERS("Highest shader model", "VKD3D_SHADER_MODEL", false, "The newest kind of shaders a DirectX 12 game sees. A lower one can help with crashes or missing objects.", "5_1", "6_0", "6_2", "6_4", "6_5", "6_6"),
    OPENGL("OpenGL version", "MESA_GL_VERSION_OVERRIDE", false, "The OpenGL version the game sees. For games that say it is too old.", "3.3", "4.3", "4.6", "3.3COMPAT", "4.6COMPAT"),
    OLD_OPENGL("Old OpenGL games", "MESA_EXTENSION_MAX_YEAR", false, "Hides OpenGL features newer than this year. Helps very old games that crash at the start.", "2001", "2003", "2005"),
    NO_ERRORS("OpenGL without error checks", "MESA_NO_ERROR", false, "OpenGL no longer checks the game for mistakes. A little faster, but a game with mistakes can crash.", "1"),
    FREE_LATER("Free memory later", "WINE_HEAP_DELAY_FREE", false, "Memory is given back a little later. Helps games that still use it afterwards and crash.", "1"),
    CLEAR("Clear new memory", "WINE_HEAP_ZERO_MEMORY", false, "New memory is always empty. Helps games that count on that and crash otherwise.", "1"),
    // On unless it is switched off.
    LARGE("More memory for 32-bit games", "WINE_LARGE_ADDRESS_AWARE", false, "32-bit games may use up to 4 GB; this is always on. 0 switches it off for games that crash with it.", "0"),
    RESOLUTIONS("Fewer screen resolutions", "PROTON_LIMIT_RESOLUTIONS", false, "The game sees only this many resolutions. Helps old games that crash with a long list.", "16", "32"),
    VIDEO("Videos without Direct3D", "WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", false, "Videos in the game are played without the graphics chip. Helps if they stay black or crash.", "1"),
    YIELD("Yield faster", "WINE_FAST_YIELD", false, "Waiting parts of the game make room for others sooner. Can help games that stutter.", "1"),
    BUFFER("Sound buffer (ms)", "BANNER_AUDIO_DIRECT_MS", false, "How much sound is prepared ahead. More stops crackling, less makes the sound come sooner.", "10", "20", "40", "60", "100"),
    EXCLUSIVE("Sound for this app only", "BANNER_AUDIO_DIRECT_EXCLUSIVE", false, "Asks Android for the sound output alone, so the sound comes sooner. Other apps can fall silent.", "1"),
    WINE_LOG("Wine log", "WINEDEBUG", false, "What Wine writes into the log. -all writes nothing, +relay writes everything and makes games very slow.", "-all", "warn+all", "+seh", "+relay"),
    DXVK_LOG("DXVK log", "DXVK_LOG_LEVEL", false, "How much DirectX 8 to 11 writes into the log. More makes games slower.", "none", "error", "warn", "info", "debug"),
    VKD3D_LOG("DirectX 12 log", "VKD3D_DEBUG", false, "How much DirectX 12 writes into the log. More makes games slower.", "none", "err", "fixme", "warn", "trace");

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }

        /** What the values mean that do not speak for themselves. */
        val meanings = mapOf(
            "fps" to "Frames per second", "frametimes" to "Time each frame takes", "gpuload" to "Load of the graphics chip", "memory" to "Graphics memory in use",
            "compiler" to "When shaders are being built", "version" to "Version of DXVK", "api" to "DirectX level of the game", "pipelines" to "Number of built shaders",
            "drawcalls" to "Draw commands per frame", "full" to "Everything",
            "sysmem" to "Draws straight into the main memory", "gmem" to "Draws in the chip's own fast memory first", "nolrz" to "No early check for hidden parts", "noubwc" to "No picture compression",
            "flushall" to "Empties all buffers again and again, slow", "nobin" to "Never sorts the picture into tiles first", "forcebin" to "Always sorts the picture into tiles first", "syncdraw" to "Waits after every draw command, very slow",
            "nodxr" to "No ray tracing", "single_queue" to "One queue for all work of the graphics chip", "force_host_cached" to "The processor reads graphics memory faster",
            "no_staggered_submit" to "Hands over work the old way", "skip_application_workarounds" to "No built-in fixes for single games",
        )

        /** The text of the user with one variable changed; null takes it away. What he wrote around it stays. */
        fun change(text: String, id: String, value: String?): String {
            val lines = text.lines().filter { it.isNotBlank() }
            val at = lines.indexOfLast { it.trim().substringBefore('=') == id && '=' in it }
            val rest = lines.filterIndexed { i, l -> i == at || !(l.trim().substringBefore('=') == id && '=' in l) }
            val here = rest.indexOfFirst { it.trim().substringBefore('=') == id && '=' in it }
            return when {
                value == null -> rest.filterIndexed { i, _ -> i != here }
                here < 0 -> rest + "$id=$value"
                else -> rest.mapIndexed { i, l -> if (i == here) "$id=$value" else l }
            }.joinToString("\n")
        }
    }
}
