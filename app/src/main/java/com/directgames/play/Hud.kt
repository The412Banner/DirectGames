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
class Hud(context: Context, gpu: String, wine: String) {
    private val times = DisplayTimes()
    val holder = FrameLayout(context)
    private val view: FusionHudView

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
            setOnMovedListener { x, y -> Settings.hudPlace = x to y }
        }
        holder.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        holder.clipChildren = false
        view.post { Settings.hudPlace?.let { (x, y) -> view.x = x.coerceIn(0f, maxOf(0f, (holder.width - view.width).toFloat())); view.y = y.coerceIn(0f, maxOf(0f, (holder.height - view.height).toFloat())) } }
        apply()
    }

    fun read(s: Screen.Stats) = times.set(s.fps, s.frames, s.slowMs, s.slow01Ms, s.slow001Ms)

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
