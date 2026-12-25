package com.directgames.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.view.Display
import android.view.InputDevice
import com.directgames.play.Pads
import java.io.File
import java.util.Locale

/**
 * Everything about the phone, for the user to look at and to copy. After Bannerlator's device details,
 * which come from DroidDeck (GPL-3.0; by The412Banner, Kurt Himebauch, Danbro007, ASEbrahim, openMali, MaxsTechReview).
 */
object DeviceInfo {
    /** For tests. */
    internal var pretend: List<Section>? = null

    class Section(val title: String, val rows: List<Pair<String, String>>)

    /** All sections that have something in them. Asks files and the driver: off the main thread. One that fails leaves the others. */
    fun collect(c: Context): List<Section> = pretend ?: listOf<Pair<String, MutableList<Pair<String, String>>.() -> Unit>>(
        "Chip" to { chip() }, "Graphics chip" to { graphics() }, "NPU" to { npu() }, "Processor" to { processor() }, "Memory" to { memory(c) }, "Storage" to { storage(c) }, "Display" to { display(c) }, "Battery" to { battery(c) },
        "System" to { system(c) }, "Controllers" to { controllers() }, "The phone's own Vulkan driver" to { vulkan(c) }, "Installed in DirectGames" to { parts() },
    ).mapNotNull { (title, fill) -> Section(title, buildList { runCatching { fill() }.onFailure { android.util.Log.w("DirectGames", title, it) } }).takeIf { it.rows.isNotEmpty() } }

    /** For a report: always in English. */
    fun text(all: List<Section>) = "DirectGames device info\n" + all.joinToString("") { s -> "\n${s.title}\n" + s.rows.joinToString("") { "  ${it.first}: ${it.second}\n" } }

    private fun MutableList<Pair<String, String>>.put(name: String, value: Any?) { val v = value?.toString()?.trim(); if (!v.isNullOrEmpty() && v != Build.UNKNOWN) add(name to v) }
    private fun read(p: String) = runCatching { File(p).readText().trim().ifEmpty { null } }.getOrNull()
    private fun prop(n: String) = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, n) as String }.getOrDefault("")
    private fun size(b: Long) = if (b >= 1L shl 30) String.format(Locale.US, "%.1f GB", b / 1073741824.0) else "${b shr 20} MB"
    private fun ghz(khz: Long) = String.format(Locale.US, "%.2f GHz", khz / 1e6)
    private fun yes(b: Boolean) = if (b) "yes" else "no"

    // ---- names

    private val chips = mapOf(
        "SM8150" to "Snapdragon 855", "SM8250" to "Snapdragon 865", "SM8250-AC" to "Snapdragon 870", "SM8350" to "Snapdragon 888", "SM8450" to "Snapdragon 8 Gen 1", "SM8475" to "Snapdragon 8+ Gen 1",
        "SM8550" to "Snapdragon 8 Gen 2", "QCS8550" to "Snapdragon 8 Gen 2", "SM8650" to "Snapdragon 8 Gen 3", "SM8635" to "Snapdragon 8s Gen 3", "SM8735" to "Snapdragon 8s Gen 4", "SM8750" to "Snapdragon 8 Elite",
        "SM8750P" to "Snapdragon 8 Elite", "SM8850" to "Snapdragon 8 Elite Gen 5", "SM8975" to "Snapdragon 8 Elite Extreme Gen 6", "SM7325" to "Snapdragon 778G", "SM7450" to "Snapdragon 7 Gen 1", "SM7550" to "Snapdragon 7 Gen 3",
        "SM7675" to "Snapdragon 7+ Gen 3", "SM6375" to "Snapdragon 695", "SG8350P" to "Snapdragon G3 Gen 3", "CQ7790S" to "Dragonwing Q-7790", "CQ8725S" to "Dragonwing Q-8750",
    )
    private val npus = mapOf("SM8550" to 73, "QCS8550" to 73, "SM8635" to 73, "SM8650" to 75, "SM8735" to 75, "SG8350P" to 75, "SM8750" to 79, "SM8750P" to 79, "CQ8725S" to 79, "SM8850" to 81, "SM8975" to 85)

    internal fun model(): String = listOf(prop("ro.soc.model"), prop("ro.vendor.qti.soc_model"), if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "").map { it.trim() }.firstOrNull { it.isNotEmpty() && it != Build.UNKNOWN } ?: ""
    internal fun chipName(model: String) = model.uppercase().removePrefix("QTI ").trim().let { chips[it] ?: chips[it.substringBefore('-')] }

    // ---- sections

    private fun MutableList<Pair<String, String>>.chip() {
        val m = model()
        put("Name", chipName(m)); put("Model", m)
        if (Build.VERSION.SDK_INT >= 31) put("Maker", Build.SOC_MANUFACTURER)
        put("Platform", prop("ro.board.platform")); put("Hardware", Build.HARDWARE); put("Board", Build.BOARD)
        put("SoC id", listOfNotNull(read("/sys/devices/soc0/soc_id"), read("/sys/devices/soc0/machine")).joinToString(" · ")); put("Family", read("/sys/devices/soc0/family"))
    }

    private fun MutableList<Pair<String, String>>.npu() { val m = model().uppercase(); put("Name", (npus[m] ?: npus[m.substringBefore('-')])?.let { "Qualcomm Hexagon v$it" }) }

    private fun MutableList<Pair<String, String>>.graphics() {
        val p = Phone.current
        val k = "/sys/class/kgsl/kgsl-3d0"
        put("Name", p.shortName)
        if (p.family == Phone.Family.ADRENO && p.model > 0) put("Family", "Adreno ${p.model / 100}xx")
        put("Kernel name", read("$k/gpu_model")); put("Kernel chip id", read("$k/gpu_chipid") ?: read("$k/chipid"))
        fun mhz(l: List<Long>) = l.filter { it > 0 }.takeIf { it.isNotEmpty() }?.let { "${it.min() / 1_000_000} – ${it.max() / 1_000_000} MHz" }
        val steps = { f: String -> read(f)?.split(Regex("\\s+"))?.mapNotNull { it.toLongOrNull() }.orEmpty() }
        val node = File("/sys/class/devfreq").listFiles()?.firstOrNull { f -> f.name.lowercase().let { n -> ("gpu" in n || "mali" in n || "kgsl-3d" in n) && listOf("bus", "bw", "memlat").none { it in n } } }
        put("Clock range", mhz(steps("$k/gpu_available_frequencies")) ?: node?.let { mhz(steps("$it/available_frequencies")) ?: mhz(steps("$it/min_freq") + steps("$it/max_freq")) })
        put("Load", read("$k/gpu_busy_percentage")?.let { it.removeSuffix("%").trim() + " %" })
        put("Temperature", read("$k/temp")?.toLongOrNull()?.let { "${if (it > 1000) it / 1000 else it} °C" })
        put("Driver for games", Components.chosen(PartType.DRIVER, null)?.name ?: Components.PHONE_DRIVER)
    }

    private fun MutableList<Pair<String, String>>.processor() {
        val cores = CpuCores.read()
        put("Cores", cores.size)
        for (c in CpuCores.clusters(cores)) put(c.tier.label, listOfNotNull("${c.cores.size} × ${c.name ?: "CPU"}", if (c.maxKhz > 0) (if (c.minKhz > 0) ghz(c.minKhz) + " – " else "") + ghz(c.maxKhz) else null).joinToString(" · "))
        put("ABI", Build.SUPPORTED_ABIS.joinToString(", "))
    }

    private fun MutableList<Pair<String, String>>.memory(c: Context) {
        val m = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        put("Total", size(m.totalMem)); put("Free", size(m.availMem))
        val swap = runCatching { File("/proc/meminfo").readLines().firstOrNull { it.startsWith("SwapTotal") }?.filter { it.isDigit() }?.toLong() }.getOrNull() ?: 0
        if (swap > 0) put("Swap", size(swap * 1024))
        put("Page size", "${android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) / 1024} KB")
    }

    private fun MutableList<Pair<String, String>>.storage(c: Context) {
        for (v in c.getSystemService(android.os.storage.StorageManager::class.java).storageVolumes) v.directory?.let { d -> runCatching { StatFs(d.path) }.getOrNull()?.let { s ->
            put(if (v.isRemovable) "SD card" else "Internal storage", "${size(s.totalBytes)} · ${size(s.availableBytes)} free") } }
    }

    @Suppress("DEPRECATION")
    private fun MutableList<Pair<String, String>>.display(c: Context) {
        val d = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        put("Resolution", d.mode.let { "${maxOf(it.physicalWidth, it.physicalHeight)} × ${minOf(it.physicalWidth, it.physicalHeight)}" })
        put("Refresh rates", d.supportedModes.map { Math.round(it.refreshRate) }.distinct().sorted().joinToString(", ") + " Hz")
        val h = d.hdrCapabilities
        val names = mapOf(1 to "Dolby Vision", 2 to "HDR10", 3 to "HLG", 4 to "HDR10+")
        put("HDR", h?.supportedHdrTypes?.toList()?.mapNotNull { names[it] }?.joinToString(", ")?.ifEmpty { null } ?: "no")
        if (h != null && h.desiredMaxLuminance > 0) put("Brightest", "${h.desiredMaxLuminance.toInt()} nits")
    }

    private fun MutableList<Pair<String, String>>.battery(c: Context) {
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        put("Level", "${b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)} %")
        put("Plugged in", yes(b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0))
        put("Temperature", "${b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10} °C")
        val left = c.getSystemService(BatteryManager::class.java).getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
        if (left > 100_000 && level >= 10) put("Capacity", "≈ ${left / 10 / level / 100 * 100} mAh")
        put("Heat", listOf("Normal", "Warm", "Hot", "Very hot", "Too hot", "Too hot", "Too hot").getOrNull(c.getSystemService(PowerManager::class.java).currentThermalStatus))
    }

    private fun MutableList<Pair<String, String>>.system(c: Context) {
        put("Device", listOf(Build.MANUFACTURER, Build.MODEL).flatMap { it.split(' ') }.distinctBy { it.lowercase() }.joinToString(" "))
        put("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        put("Security patch", Build.VERSION.SECURITY_PATCH); put("Kernel", System.getProperty("os.version")); put("Build", Build.DISPLAY)
        put("DirectGames", c.packageManager.getPackageInfo(c.packageName, 0).let { "${it.versionName} (${it.longVersionCode})" + if (c.packageName == "com.directgames") "" else " · " + c.packageName })
        put("Language", listOf(Words.languages[Words.language], Locale.getDefault().toLanguageTag()).joinToString(" · "))
    }

    private fun MutableList<Pair<String, String>>.controllers() {
        for (d in InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { Pads.isPad(it) }.distinctBy { it.descriptor }) put("Controller", "${d.name} · " + String.format(Locale.US, "%04x:%04x", d.vendorId, d.productId))
    }

    /** The driver's answers stay the same as long as the app runs. */
    private val driver by lazy { System.loadLibrary("dgextra"); vulkan().orEmpty().lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') } }

    private fun MutableList<Pair<String, String>>.vulkan(c: Context) {
        val v = runCatching { driver }.getOrDefault(emptyMap())
        put("Error", v["error"]); put("Name", v["device"]); put("API version", v["api"]); put("Loader version", v["loader"])
        put("Driver", listOfNotNull(v["driver_name"], v["driver_version"]).joinToString(" "))
        put("Driver build", v["driver_info"]?.replace(Regex("(?i)^driver build:\\s*"), "")); put("Conformance", v["conformance"])
        put("Vendor / device id", listOfNotNull(v["vendor_id"], v["device_id"]).joinToString(" / "))
        put("Graphics memory", v["device_heap_mb"]?.toLongOrNull()?.let { size(it shl 20) }); put("Largest texture", v["max_image_2d"])
        put("Extensions", v["extension_count"])
        put("PC textures (BC)", v["texture_bc"]); put("Geometry shaders", v["geometry_shader"]); put("Tessellation", v["tessellation_shader"])
        for ((k, x) in v) if (k.startsWith("ext.")) put(k.removePrefix("ext."), x)
        val android = c.packageManager.systemAvailableFeatures.associate { it.name to it.version }
        android[PackageManager.FEATURE_VULKAN_HARDWARE_VERSION]?.let { put("Certified for Android", "${it shr 22}.${(it shr 12) and 0x3ff}.${it and 0xfff}") }
    }

    private fun MutableList<Pair<String, String>>.parts() { for (t in PartType.entries) put(t.title, Components.list(t).joinToString(", ") { it.name }) }

    /** The phone's driver in lines of name=value (native/extra/vkinfo.c). */
    @JvmStatic private external fun vulkan(): String?
}
