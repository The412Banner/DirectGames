package com.directgames.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.view.Display
import android.view.InputDevice
import com.directgames.play.Layout
import com.directgames.play.Pads
import java.io.File

/** Everything about the phone, the app and a game's choices that helps to understand a log. Nothing that names its owner. */
object Report {
    private fun read(p: String) = runCatching { File(p).readText().trim() }.getOrNull()
    private fun gb(b: Long) = "%.1f GB".format(b / 1073741824f)

    fun device(c: Context): String = buildString {
        fun put(name: String, value: Any?) { if (value != null && "$value".isNotBlank()) append(name).append(": ").append(value).append('\n') }
        val p = c.packageManager.getPackageInfo(c.packageName, 0)
        append("== App\n")
        put("DirectGames", "${p.versionName} (${p.longVersionCode})")
        put("Package", c.packageName)
        append("\n== Device\n")
        put("Device", listOf(Build.MANUFACTURER, Build.BRAND, Build.MODEL).flatMap { it.split(' ') }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.joinToString(" "))
        put("Chip", if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
        put("Android", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}, patch ${Build.VERSION.SECURITY_PATCH})")
        put("Build", Build.DISPLAY)
        put("Kernel", System.getProperty("os.version"))
        put("Graphics", Phone.current.gpu)
        val cores = (0 until Runtime.getRuntime().availableProcessors()).map { n -> read("/sys/devices/system/cpu/cpu$n/cpufreq/cpuinfo_max_freq")?.toLongOrNull()?.div(1000) }
        put("Processor", "${cores.size} cores: " + cores.groupBy { it }.entries.joinToString(" + ") { (f, l) -> "${l.size} x ${f ?: "?"} MHz" })
        // Older processors lack the atomic commands of ARMv8.1.
        put("Processor commands", runCatching { File("/proc/cpuinfo").useLines { l -> l.firstOrNull { it.startsWith("Features") } } }.getOrNull()?.substringAfter(':')?.trim())
        val m = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        put("Memory", "${gb(m.totalMem)}, free ${gb(m.availMem)}${if (m.lowMemory) ", LOW" else ""}")
        for (v in c.getSystemService(android.os.storage.StorageManager::class.java).storageVolumes) v.directory?.let { d -> runCatching { StatFs(d.path) }.getOrNull()?.let { s -> put(if (v.isRemovable) "Card" else "Storage", "${gb(s.totalBytes)}, free ${gb(s.availableBytes)}") } }
        val d = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        put("Display", d.mode.let { "${it.physicalWidth}x${it.physicalHeight} at ${it.refreshRate} Hz; can do " } + d.supportedModes.map { "%.2f".format(it.refreshRate) }.distinct().joinToString(", "))
        put("HDR", if (d.isHdr) "yes" else "no")
        heat(c).let { append(it) }
        val n = c.getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork) }
        put("Network", when { n == null -> "none"; n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"; n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "cable"; else -> "mobile" } + if (n?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) " with VPN" else "")
        put("Language", java.util.Locale.getDefault().toLanguageTag())
    }

    private fun heat(c: Context): String {
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val hot = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown").getOrNull(c.getSystemService(PowerManager::class.java).currentThermalStatus)
        return "Battery: ${b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)} %, ${(b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f} °C, ${if (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "plugged in" else "on battery"}\nHeat limit by Android: $hot\n"
    }

    fun choices(g: GameEntry): String = buildString {
        fun put(name: String, value: Any?) { append(name).append(": ").append(value ?: "as in the app").append('\n') }
        append("\n== Game\n")
        put("Name", g.name)
        put("File", g.exe + if (File(g.exe).isFile) " (${File(g.exe).length()} bytes, ${if (ExeInfo.is64Bit(File(g.exe)) == false) "32" else "64"} bit)" else "")
        put("Store", g.origin?.let { o -> "${o.store.title} ${o.app}, version ${o.version}, " + o.options.filterKeys { it in setOf("start", "input", "goldberg", "eos", "ovt", "offline", "cloud", "saves", "runtime", "language", "program", "redist") }.entries.joinToString(" ") } ?: "none")
        put("Picture size", g.size); put("Frame limit", g.limit); put("Refresh rate", if (g.hz == 0) "matches the game" else "${g.hz}")
        put("Vsync", GameEntry.VSYNC[g.vsync]); put("Shape", GameEntry.SHAPES[g.shape]); put("Picture", g.look)
        put("Parts of its own", g.parts.entries.joinToString { "${it.key.title}: ${it.value}" }.ifEmpty { "none" })
        put("Buttons", "${Layout.of(g.layout).name}, shown ${Handling.now.touchButtons}, touchpad ${Handling.now.touchpad}")
    }

    /** The controllers, keyboards and mice as Android sees them. */
    fun inputs(): String = "== Input devices\n" + InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { !it.isVirtual }.joinToString("\n") { d ->
        "${d.name} (%04x:%04x)%s".format(d.vendorId, d.productId, if (Pads.isPad(d)) ", controller" else "") + ", sources 0x${Integer.toHexString(d.sources)}" + (if (d.motionRanges.isEmpty()) "" else "\n    axes " + d.motionRanges.joinToString(" ") { "${it.axis}[${it.min}..${it.max}]" })
    } + "\n\nVibration ${Handling.now.vibration} %, dead zone ${Handling.now.deadZone} %, swapped ${Handling.now.swapButtons}\n"

    fun after(c: Context, began: Long, frames: Long, why: String): String =
        "== After the game\nPlayed: ${(System.currentTimeMillis() - began) / 1000} s\nFrames: $frames\nEnd: $why\n" + heat(c) + ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.let { "Memory free: ${gb(it.availMem)}\n" }

    /** The faults in Wine's log, each once, the most frequent first. */
    fun faults(log: File): String {
        val count = LinkedHashMap<String, Int>()
        val plain = Regex("^[0-9.]*:?(?:[0-9a-f]{4}:)*")
        runCatching { log.useLines { l -> for (x in l) if (":err:" in x || "err: " in x || "Unhandled" in x || "FORTIFY" in x || "import_dll" in x) count.merge(x.replace(plain, "").replace(Regex("0x[0-9a-fA-F]{5,}"), "0x..").take(300), 1, Int::plus) } }
        return count.entries.sortedByDescending { it.value }.take(80).joinToString("\n") { "${it.value} x ${it.key}" }.ifEmpty { "none" }
    }
}
