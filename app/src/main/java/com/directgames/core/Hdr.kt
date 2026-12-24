package com.directgames.core

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display

/** Real HDR for games that offer it (HDR10), on displays that can show it. */
object Hdr {
    private fun display(c: Context) = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    @Suppress("DEPRECATION")
    fun possible(c: Context) = runCatching { display(c)?.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true }.getOrDefault(false)

    fun on(c: Context) = Settings.hdr && possible(c)

    /** The display's brightness in nits: highest, highest average, lowest; all 0 without HDR. */
    fun nits(c: Context): FloatArray {
        val h = if (on(c)) display(c)?.hdrCapabilities else null
        // Some phones do not tell theirs.
        val most = h?.desiredMaxLuminance?.takeIf { it > 0 } ?: 600f
        return if (h == null) FloatArray(3) else floatArrayOf(most, h.desiredMaxAverageLuminance.takeIf { it > 0 } ?: most, h.desiredMinLuminance.coerceAtLeast(0f))
    }
}
