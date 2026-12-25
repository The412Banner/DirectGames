package com.directgames.core

/** Environment variables that do something here, to choose from. Everything else can be written by hand. */
enum class Variable(val title: String, val id: String, val several: Boolean, vararg val values: String) {
    DXVK_HUD("DXVK display", "DXVK_HUD", true, "fps", "frametimes", "gpuload", "memory", "compiler", "version", "api", "pipelines", "drawcalls", "full"),
    TURNIP("Turnip options", "TU_DEBUG", true, "noconform", "sysmem", "gmem", "nolrz", "noubwc", "flushall", "nobin", "forcebin", "syncdraw"),
    VKD3D("DirectX 12 options", "VKD3D_CONFIG", true, "nodxr", "single_queue", "no_upload_hvv", "small_vram_rebar", "force_host_cached", "no_staggered_submit", "skip_application_workarounds"),
    LEVEL("Highest DirectX 12 level", "VKD3D_FEATURE_LEVEL", false, "11_0", "11_1", "12_0", "12_1", "12_2"),
    SHADERS("Highest shader model", "VKD3D_SHADER_MODEL", false, "5_1", "6_0", "6_2", "6_4", "6_5", "6_6"),
    OPENGL("OpenGL version", "MESA_GL_VERSION_OVERRIDE", false, "3.3", "4.3", "4.6", "3.3COMPAT", "4.6COMPAT"),
    OLD_OPENGL("Old OpenGL games", "MESA_EXTENSION_MAX_YEAR", false, "2001", "2003", "2005"),
    NO_ERRORS("OpenGL without error checks", "MESA_NO_ERROR", false, "1"),
    FREE_LATER("Free memory later", "WINE_HEAP_DELAY_FREE", false, "1"),
    CLEAR("Clear new memory", "WINE_HEAP_ZERO_MEMORY", false, "1"),
    LARGE("More memory for 32-bit games", "WINE_LARGE_ADDRESS_AWARE", false, "1", "0"),
    RESOLUTIONS("Fewer screen resolutions", "PROTON_LIMIT_RESOLUTIONS", false, "16", "32"),
    VIDEO("Videos without Direct3D", "WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", false, "1"),
    YIELD("Yield faster", "WINE_FAST_YIELD", false, "1"),
    BUFFER("Sound buffer (ms)", "BANNER_AUDIO_DIRECT_MS", false, "10", "20", "40", "60", "100"),
    EXCLUSIVE("Sound for this app only", "BANNER_AUDIO_DIRECT_EXCLUSIVE", false, "1"),
    WINE_LOG("Wine log", "WINEDEBUG", false, "-all", "warn+all", "+seh", "+relay"),
    DXVK_LOG("DXVK log", "DXVK_LOG_LEVEL", false, "none", "error", "warn", "info", "debug"),
    VKD3D_LOG("DirectX 12 log", "VKD3D_DEBUG", false, "none", "err", "fixme", "warn", "trace");

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }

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
