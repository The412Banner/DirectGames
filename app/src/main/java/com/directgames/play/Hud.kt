package com.directgames.play

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import com.directgames.core.Settings
import com.winlator.star.core.GPUInformation
import com.winlator.star.ui.theme.AppThemeState
import com.winlator.star.widget.DisplayTimes
import com.winlator.star.widget.fusionhud.FusionHudView
import com.winlator.star.widget.fusionhud.FusionSize

/** Our FusionHUD (github.com/The412Banner/FusionHUD), fed with the times frames really appeared. */
class Hud(context: Context, gpu: String, wine: String, private var place: Pair<Float, Float>?, moved: (Float, Float) -> Unit) {
    private val times = DisplayTimes()
    val holder = FrameLayout(context)
    private val view: FusionHudView
    private var placed = false

    init {
        AppThemeState.setCurrentAccentArgb(0xFF22D3EE.toInt())
        GPUInformation.setRenderer(gpu)
        view = FusionHudView(context).apply {
            setFpsCounter(times)
            setGpuModel(gpu)
            setWineVersion(wine)
            setDisplayServer("Direct")
            setOnSizeCycledListener { Settings.hud = it }
            setOnLockChangedListener { Settings.hudLocked = it }
            setOnMovedListener { x, y -> placed = true; moved(x, y) }
        }
        holder.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        holder.clipChildren = false
        // Only a view that is on screen has a size to place it by.
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!placed && holder.width > 0 && view.width > 0) {
                placed = true
                place?.let { (x, y) -> view.x = seen(x, holder.width, view.width); view.y = seen(y, holder.height, view.height) }
            }
        }
        apply()
    }

    fun read(s: Screen.Stats) = times.set(if (s.made) s.shown else s.fps, s.frames, s.slowMs, s.slow01Ms, s.slow001Ms)

    /** To its place on a display that has been turned. */
    fun turn(to: Pair<Float, Float>?) { place = to ?: (0f to 0f); placed = false; view.requestLayout() }

    fun engine(label: String) = view.setEngineLabel(label)

    /** Shows the chosen size, or nothing. */
    fun apply() {
        val size = Settings.hud
        view.visibility = if (size == OFF) android.view.View.GONE else android.view.View.VISIBLE
        if (size != OFF) view.applyConfig(
            "hudStyle=fusion,hudEnabled=1,hudSize=$size,hudLocked=${if (Settings.hudLocked) 1 else 0},hudScale=${Settings.hudScale},showFPS=1,showLow001=1,fpsDecimal=1,showWrapper=0,hudOutline=40,hudOutlineAccent=1,hudOpacity=${Settings.hudOpacity}," +
                items.entries.joinToString(",") { (name, keys) -> keys.split(' ').joinToString(",") { "$it=${if (name in Settings.hudHidden) 0 else 1}" } }
        )
    }

    companion object {
        /** As it was, but never so far out that it cannot be caught again. */
        fun seen(at: Float, room: Int, size: Int): Float {
            val part = minOf(size / 2f, 96f)
            return at.coerceIn(part - size, maxOf(part - size, room - part))
        }

        const val OFF = "off"

        /** What can be shown or hidden, with FusionHUD's own names for it. */
        val items = linkedMapOf(
            "Graph" to "showFPSGraph",
            "Processor" to "showCPUUsage showCPULoad showPerCore",
            "Graphics" to "showGPULoad showGpuModel",
            "Memory" to "showRAM showVram showSwap",
            "Temperatures" to "showTemp showGpuTemp showBatteryTemp",
            "Power" to "showPower showBattery",
            "Network" to "showNet",
            "Clock" to "showClock showSession",
            "Details" to "showEngine showRenderer showResolution showProton showDxVer",
        )
        val sizes = listOf(OFF) + FusionSize.entries.map { it.token }
        fun name(token: String) = if (token == OFF) "Off" else FusionSize.from(token).label
    }
}
