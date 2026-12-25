package com.directgames.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The exchangeable parts a game runs on. */
enum class PartType(val title: String, val catalogNames: Set<String>) {
    DRIVER("Graphics driver", setOf("Turnip", "GpuDriver")),
    DXVK("DirectX 8-11", setOf("DXVK")),
    VKD3D("DirectX 12", setOf("VKD3D")),
    FEX("FEXCore, Box64EC, Cross86", setOf("FEXCore", "Box64EC")),
    BOX64("Box64", setOf("WOWBox64", "WowBox64")),
    WINE("Wine", setOf("Proton", "Wine")),
}

data class Part(val type: PartType, val name: String, val dir: File, val ours: Boolean, val forMali: Boolean)

/** One entry of the community list. */
data class Offer(val type: PartType, val name: String, val url: String)

object Components {
    private const val INFO = "part.json"

    private val installed get() = File(Paths.components, "base.json")
    private fun bundled(context: Context) = context.assets.open("base/base.json").use { it.reader().readText() }

    /** For the page tests, which have no parts. */
    internal var pretend = false

    /** Whether the parts that came with this version of the app are in place. */
    fun ready(context: Context): Boolean = pretend || runCatching { installed.readText() == bundled(context) }.getOrDefault(false)
    fun isUpdate() = installed.isFile || File(Paths.components, "ready").exists()

    fun list(): List<Part> = PartType.entries.flatMap { list(it) }

    fun list(type: PartType): List<Part> = File(Paths.components, type.name.lowercase()).listFiles().orEmpty().mapNotNull { dir ->
        val info = runCatching { JSONObject(File(dir, INFO).readText()) }.getOrNull() ?: return@mapNotNull null
        Part(type, info.getString("name"), dir, info.optBoolean("ours"), info.optBoolean("mali"))
    }.sortedWith(compareByDescending<Part> { it.ours }.thenBy { it.name })

    /** What we suggest on this phone; null means the phone's own driver. */
    fun recommended(type: PartType, phone: Phone = Phone.current, phoneDriver: Boolean = !phone.wantsTurnip): Part? {
        val ours = list(type).filter { it.ours }
        return when (type) {
            PartType.DRIVER -> if (phone.wantsTurnip) ours.firstOrNull() else null
            // The newest DXVK asks for more than phone makers' drivers have.
            PartType.DXVK -> ours.firstOrNull { it.forMali == phoneDriver } ?: ours.firstOrNull()
            PartType.FEX -> ours.firstOrNull { it.engine == Engine.FEX }
            else -> ours.firstOrNull()
        }
    }

    /** The part a game uses: its own choice, then the user's general choice, then our suggestion. */
    fun chosen(type: PartType, own: String?, phoneDriver: Boolean = !Phone.current.wantsTurnip): Part? {
        val name = own ?: Settings.part(type)
        if (name == PHONE_DRIVER && type == PartType.DRIVER) return null
        return list(type).firstOrNull { it.name == name } ?: recommended(type, phoneDriver = phoneDriver)
    }

    const val PHONE_DRIVER = "Phone's own"
    /** For DirectX 12: games are not to find it. */
    const val NONE = "None"

    private val wineVersion = Regex("(\\d+)(?:\\.0)?-(\\d+(?:\\.\\d+)*)")

    /** The same Proton goes by "DroidDeck-Proton 11-19.1" and "11.0-19.1-arm64ec". */
    fun sameWine(a: String, b: String): Boolean {
        fun version(n: String) = wineVersion.find(n)?.let { it.groupValues[1] + "-" + it.groupValues[2] }
        fun pc(n: String) = "x86_64" in n
        return "GE" !in a && "GE" !in b && pc(a) == pc(b) && version(a) != null && version(a) == version(b)
    }

    fun remove(part: Part) {
        if (!part.ours) Wipe.folder(part.dir)
    }

    // ---- first start

    /** Unpacks the parts that come with the app. [progress] gets 0 to 1. */
    fun installBase(context: Context, progress: (Float) -> Unit) {
        val text = bundled(context)
        fun parse(t: String) = JSONArray(t).let { m -> (0 until m.length()).map { m.getJSONObject(it) } }
        // After an update only the parts that changed are unpacked again. A new name is a new folder too.
        fun key(e: JSONObject) = e.getString("sha256") + e.optString("name") + e.optString("dir")
        val old = runCatching { parse(installed.readText()).associate { it.getString("file") to key(it) } }.getOrDefault(emptyMap())
        val all = parse(text)
        val entries = all.filter { old[it.getString("file")] != key(it) || !target(it).isDirectory }
        val total = entries.sumOf { it.getLong("bytes") }.coerceAtLeast(1)
        var done = 0L
        for (e in entries) {
            val file = e.getString("file")
            val type = e.optString("type")
            val target = target(e)
            Wipe.folder(target)
            context.assets.open("base/$file").use { Archive.unpack(it, target) { n -> progress((done + n).toFloat() / total) } }
            if (type.isNotEmpty()) writeInfo(target, e.getString("name"), ours = true, mali = e.optBoolean("mali"))
            done += e.getLong("bytes")
            progress(done.toFloat() / total)
        }
        // Parts an earlier version brought under another name.
        val names = all.mapNotNull { it.optString("name").ifEmpty { null } }
        list().filter { it.ours && it.name !in names }.forEach { Wipe.folder(it.dir) }
        for (wine in list(PartType.WINE)) {
            // A Wine the user added gets our newest display part too.
            if (wine.ours) ScreenSizes.apply(File(wine.unix, "win32u.so")) else runCatching { addDisplayPart(wine.dir) }
            makeRunnable(wine.dir)
        }
        Box64.file.setExecutable(true, true)
        installed.writeText(text)
    }

    /** Where a part that comes with the app is unpacked to. */
    private fun target(e: JSONObject) = e.optString("type").let { if (it.isEmpty()) File(Paths.files, e.getString("dir")) else folder(PartType.valueOf(it), e.getString("name")) }

    private fun folder(type: PartType, name: String) =
        File(File(Paths.components, type.name.lowercase()), name.replace(Regex("[^A-Za-z0-9._+-]+"), "-").trim('-', '.').ifEmpty { "part" })

    private fun writeInfo(dir: File, name: String, ours: Boolean, mali: Boolean) =
        File(dir, INFO).writeText(JSONObject().put("name", name).put("ours", ours).put("mali", mali).toString())

    fun makeRunnable(wine: File) {
        File(wine, "bin").listFiles().orEmpty().forEach { it.setExecutable(true, true) }
        for (k in Kind.entries) File(wine, "lib/wine/${k.unix}").listFiles().orEmpty().forEach { it.setExecutable(true, true) }
    }

    // ---- downloads

    fun download(offer: Offer, progress: (Float) -> Unit): Part {
        val c = connect(offer.url)
        val size = c.contentLengthLong
        return c.inputStream.use { install(it, offer.name, offer.type) { n -> if (size > 0) progress(n.toFloat() / size) } }
    }

    fun open(url: String): InputStream = connect(url).inputStream

    private fun connect(url: String): HttpURLConnection {
        var at = URL(url)
        repeat(6) {
            val c = at.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            when (val code = c.responseCode) {
                200 -> return c
                301, 302, 303, 307, 308 -> {
                    at = URL(at, c.getHeaderField("Location") ?: throw IOException("Download failed"))
                    if (at.protocol != "https") throw IOException("Download failed")
                }
                else -> throw IOException("Download failed ($code)")
            }
        }
        throw IOException("Download failed")
    }

    // ---- import

    /** Installs any package we know. Nothing changes when the file turns out to be unusable. */
    fun install(input: InputStream, fallbackName: String, wanted: PartType, progress: (Long) -> Unit = {}): Part {
        val temp = File(Paths.files, "import").also { Wipe.folder(it) }
        try {
            Archive.unpack(input, temp, progress)
            val root = rootOf(temp)
            val (type, name) = recognise(root, fallbackName)
            if (type != wanted) throw Archive.Bad("This file is for \"${type.title}\"")
            check(type, root)
            val target = folder(type, name)
            if (list(type).any { it.ours && it.dir == target }) throw Archive.Bad("Already part of the app")
            Wipe.folder(target)
            target.parentFile?.mkdirs()
            if (!root.renameTo(target)) throw IOException("Not enough space")
            // Bannerlator's layers bring a ready Windows folder; ours is made here.
            if (type == PartType.WINE) { makeRunnable(target); target.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("prefixPack") }.forEach { it.delete() } }
            writeInfo(target, name, ours = false, mali = false)
            return Part(type, name, target, ours = false, forMali = false)
        } finally {
            Wipe.folder(temp)
        }
    }

    /** Some packages put everything into one more folder. */
    private fun rootOf(dir: File): File {
        val inside = dir.listFiles().orEmpty()
        return if (inside.size == 1 && inside[0].isDirectory) inside[0] else dir
    }

    fun recognise(root: File, fallback: String): Pair<PartType, String> {
        val profile = File(root, "profile.json")
        if (profile.isFile) {
            val o = JSONObject(profile.readText())
            val type = PartType.entries.firstOrNull { o.optString("type") in it.catalogNames } ?: throw Archive.Bad("DirectGames has no use for \"${o.optString("type")}\"")
            val name = o.optString("versionName").ifEmpty { fallback }
            // These packages give only their number.
            return type to if (o.optString("type") == "Box64EC" && !name.startsWith("box64ec", true)) "Box64EC-$name" else name
        }
        val meta = File(root, "meta.json")
        if (meta.isFile) return PartType.DRIVER to JSONObject(meta.readText()).optString("name").ifEmpty { fallback }
        // Bare files, as Winlator and its kin pack them for themselves.
        if (File(root, "system32/d3d11.dll").isFile && File(root, "system32/dxgi.dll").isFile) return PartType.DXVK to fallback
        throw Archive.Bad("Not a package DirectGames knows")
    }

    private fun check(type: PartType, root: File) {
        fun need(vararg names: String) = names.forEach { if (!File(root, it).isFile) throw Archive.Bad("Incomplete package: $it is missing") }
        when (type) {
            PartType.DRIVER -> if (driverFile(root) == null) throw Archive.Bad("No 64-bit driver inside")
            PartType.DXVK -> { need("system32/d3d11.dll", "syswow64/d3d11.dll", "system32/dxgi.dll", "syswow64/dxgi.dll"); same(root, "dxgi.dll") }
            PartType.VKD3D -> { need("system32/d3d12.dll", "syswow64/d3d12.dll"); same(root, "d3d12.dll") }
            PartType.FEX -> if (!File(root, "system32/box64ec.dll").isFile) need("system32/libwow64fex.dll", "system32/libarm64ecfex.dll")
            PartType.BOX64 -> need("system32/wowbox64.dll")
            PartType.WINE -> addDisplayPart(root)
        }
    }

    /** A 32-bit file where a 64-bit one belongs would only fail later, without a reason. */
    private fun same(root: File, name: String) {
        if (ExeInfo.is64Bit(File(root, "system32/$name")) != true || ExeInfo.is64Bit(File(root, "syswow64/$name")) != false) throw Archive.Bad("Wrong kind of files inside")
    }

    /** The driver's own file, checked to be for this processor. */
    fun driverFile(dir: File): File? {
        val named = runCatching { JSONObject(File(dir, "meta.json").readText()).optString("libraryName") }.getOrNull()
        val candidates = listOfNotNull(named?.takeIf { it.isNotEmpty() && '/' !in it }?.let { File(dir, it) }) + dir.listFiles().orEmpty().filter { it.name.endsWith(".so") }
        return candidates.firstOrNull { f ->
            f.isFile && runCatching {
                RandomAccessFile(f, "r").use { r ->
                    val h = ByteArray(20)
                    r.readFully(h)
                    h[0].toInt() == 0x7f && h[1] == 'E'.code.toByte() && h[4].toInt() == 2 && h[18].toInt() and 0xff == 183
                }
            }.getOrDefault(false)
        }
    }

    /** Gives an imported Wine our display part, if we built one for exactly this Wine. */
    private fun addDisplayPart(root: File) {
        val kind = Part(PartType.WINE, "", root, ours = false, forMali = false).kind
        val unix = File(root, "lib/wine/${kind.unix}")
        val win32u = File(unix, "win32u.so")
        if (!win32u.isFile) throw Archive.Bad("This Wine isn't supported yet")
        val parts = File(Paths.files, "winedirect").listFiles().orEmpty()
        // Which of our display parts fits is noted, because win32u.so changes below.
        val note = File(root, "display.txt")
        val known = note.takeIf { it.isFile }?.readText()
        val match = parts.firstOrNull { if (known != null) it.name == known else sha256(win32u) in File(it, "wine.txt").readText() } ?: throw Archive.Bad("This Wine isn't supported yet")
        for (sub in listOf(kind.unix, kind.windows, "i386-windows"))
            File(match, sub).listFiles().orEmpty().forEach { it.copyTo(File(root, "lib/wine/$sub/${it.name}"), overwrite = true) }
        ScreenSizes.apply(win32u)
        note.writeText(match.name)
    }

    fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
}
