package com.directgames.core

import org.json.JSONArray
import java.io.IOException

/** A community collection of parts: a list file, or the releases of a GitHub project. */
class Repo(val title: String, private val types: Set<PartType>, private val lists: List<String> = emptyList(), private val releases: Pair<String, Regex>? = null, private val mali: Boolean = false, /** Only this one of the releases. */ private val tag: String? = null) {

    /** Drivers are for one kind of chip, and what is made for Mali phones is offered only there. */
    fun has(type: PartType, phone: Phone = Phone.current) = type in types && (phone.family == Phone.Family.MALI).let { here -> if (type == PartType.DRIVER) mali == here else !mali || here }

    /** Everything of [type] in this collection that can work here. */
    fun offers(type: PartType): List<Offer> {
        val all = lists.flatMap { url -> parse(Components.open(url).use { it.reader().readText() }) }.toMutableList()
        releases?.let { (project, name) -> all += releases(Components.open("https://api.github.com/repos/$project/releases" + if (tag == null) "?per_page=40" else "/tags/$tag").use { it.reader().readText() }.let { if (tag == null) it else "[$it]" }, name, types.first()) }
        return pick(all, type)
    }

    companion object {
        private val games = setOf(PartType.DXVK, PartType.VKD3D, PartType.FEX, PartType.BOX64, PartType.WINE)
        private const val NIGHTLIES = "https://raw.githubusercontent.com/The412Banner/Nightlies/refs/heads/main"
        private val zip = Regex("""(?i)\.zip$""")

        val all = listOf(
            Repo("Bannerlator", games, listOf("https://raw.githubusercontent.com/The412Banner/winlator-contents/main/contents.json")),
            Repo("Nightlies", games, listOf("$NIGHTLIES/nightlies_components.json")),
            Repo("StevenMXZ", games - PartType.WINE, listOf("https://raw.githubusercontent.com/StevenMXZ/Winlator-Contents/main/contents.json")),
            Repo("Arihany WCPHub", games - PartType.WINE, listOf("https://raw.githubusercontent.com/Arihany/WinlatorWCPHub/refs/heads/main/pack.json")),
            Repo("Box64EC (Nightlies)", setOf(PartType.FEX), releases = "The412Banner/Nightlies" to Regex("""(?i)^Box64EC-.*\.wcp$""")),
            Repo("Cross86", setOf(PartType.FEX), releases = "The412Banner/cross86" to Regex("""(?i)^Cross86-.*\.wcp$""")),
            Repo("Banners-Turnip", setOf(PartType.DRIVER), listOf("$NIGHTLIES/banners-turnip_drivers.json")),
            Repo("DroidDeck", setOf(PartType.DRIVER), releases = "Droid-Deck/Drivers" to Regex("""(?i)^DD-Turnip-v[0-9.]+\.zip$""")),
            Repo("Kimchi", setOf(PartType.DRIVER), listOf("$NIGHTLIES/kimchi_drivers.json")),
            Repo("StevenMXZ", setOf(PartType.DRIVER), listOf("$NIGHTLIES/stevenmxz_drivers.json")),
            Repo("MTR", setOf(PartType.DRIVER), listOf("$NIGHTLIES/mtr_drivers.json")),
            Repo("WinNative", setOf(PartType.DRIVER), releases = "WinNative-Emu/Drivers" to zip),
            Repo("whitebelyash", setOf(PartType.DRIVER), listOf("$NIGHTLIES/white_drivers.json")),
            Repo("Rutabaga", setOf(PartType.DRIVER), listOf("$NIGHTLIES/rutabaga_drivers.json")),
            Repo("zenithblue PanVK", setOf(PartType.DRIVER), releases = "zenithblue-oss/panvk-kbase-android" to Regex("""(?i)-adrenotools\.zip$"""), mali = true),
            Repo("FristOneRR PanVK", setOf(PartType.DRIVER), releases = "FristOneRR/FristOneRR-Panvk-Driver" to zip, mali = true),
            Repo("GunaCharanTeja PanVK", setOf(PartType.DRIVER), releases = "GunaCharanTeja/panvk-kbase-android" to Regex("""(?i)-adrenotools\.zip$"""), mali = true),
            // His projects for single handhelds hold the same driver for all.
            Repo("faux123 PanVK", setOf(PartType.DRIVER), releases = "faux123/panvk-faux123-driver-ace" to Regex("""(?i)universal.*\.zip$"""), mali = true),
            Repo("HonoVK", setOf(PartType.DRIVER), releases = "thehonored66-stack/HonoVK" to zip, mali = true),
            Repo("DanishSalute PanVK (Mali-G1)", setOf(PartType.DRIVER), releases = "DanishSalute/panvk-danishsalute-g1-ultra" to zip, mali = true),
            Repo("DXVK MaliBridge", setOf(PartType.DXVK), releases = "The412Banner/Nightlies" to Regex("""(?i)\.wcp$"""), mali = true, tag = "dxvk-malibridge"),
            Repo("DXML", setOf(PartType.DXVK), releases = "GunaCharanTeja/Orion-Packs" to Regex("""(?i)^dxwrapper_(dxml-.+)-[0-9a-f]{8}\.tzst$"""), mali = true),
        )

        fun of(type: PartType) = all.filter { it.has(type) }

        fun parse(text: String): List<Offer> {
            val list = JSONArray(text)
            return (0 until list.length()).mapNotNull { i ->
                val o = list.getJSONObject(i)
                val type = PartType.entries.firstOrNull { o.optString("type") in it.catalogNames } ?: return@mapNotNull null
                val url = o.optString("remoteUrl")
                if (url.startsWith("https://")) Offer(type, o.optString("verName").ifEmpty { url.substringAfterLast('/') }, url) else null
            }
        }

        fun releases(text: String, name: Regex, type: PartType = PartType.DRIVER): List<Offer> {
            val list = JSONArray(text)
            return (0 until list.length()).flatMap { i ->
                val assets = list.getJSONObject(i).getJSONArray("assets")
                (0 until assets.length()).map { assets.getJSONObject(it) }.mapNotNull { a ->
                    val m = name.find(a.getString("name")) ?: return@mapNotNull null
                    // What is in brackets is the name without its trimmings.
                    Offer(type, m.groupValues.getOrNull(1) ?: a.getString("name").removeSuffix(".zip").removeSuffix(".wcp"), a.getString("browser_download_url"))
                }
            }
        }

        /** Drivers for Linux programs, and Wine versions our display part does not know yet, cannot work. */
        private val otherDriver = Regex("""(?i)(linux|wayland|glibc)""")
        private val knownWine = Regex("""(?i)11\.0-19\.1.*(arm64ec|x86_64)""")

        fun pick(all: List<Offer>, type: PartType): List<Offer> {
            val mine = all.filter { it.type == type }.distinctBy { it.name }
            return when (type) {
                // Driver lists come newest first.
                PartType.DRIVER -> mine.filterNot { otherDriver.containsMatchIn(it.name) }
                PartType.WINE -> mine.filter { knownWine.containsMatchIn(it.name) }
                else -> mine.sortedWith { a, b -> compare(numbers(b.name), numbers(a.name)).takeIf { it != 0 } ?: a.name.compareTo(b.name) }
            }
        }

        private fun numbers(name: String) = Regex("""\d+""").findAll(name.replace(Regex("(?i)arm64ec|x86_64|sdk\\d+"), "")).map { it.value.take(9).toLong() }.toList()

        private fun compare(a: List<Long>, b: List<Long>): Int {
            for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i].compareTo(b[i])
            return a.size.compareTo(b.size)
        }
    }
}
