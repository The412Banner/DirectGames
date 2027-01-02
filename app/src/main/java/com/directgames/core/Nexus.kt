package com.directgames.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Nexus Mods: finding, loading and keeping up to date what people share there. Looking around needs no account; loading
 * does. Members who pay get their files at once; for everybody else the site gives a link ("nxm") when its own button was
 * pressed there, so its page is shown for that.
 */
object Nexus {
    const val TITLE = "Nexus Mods"
    const val SITE = "https://www.nexusmods.com"
    /** Where the site shows the user's own key. */
    const val KEY_PAGE = "$SITE/settings/api-keys"
    private const val DATA = "https://api.nexusmods.com/v2/graphql"
    private const val OLD = "https://api.nexusmods.com/v1"

    /** [domain]: the game's name in the site's addresses. */
    data class Game(val id: Int, val domain: String, val name: String, val mods: Int = 0) { override fun toString() = "$id $domain $name" }
    class Mod(val id: Int, val name: String, val about: String, val author: String, val version: String, val loads: Int, val likes: Int, val small: String?, val picture: String?, val updated: String)
    /** One file of a mod. [main]: what most people want. */
    class Pack(val id: Int, val name: String, val version: String, val kind: String, val bytes: Long, val date: Long, val about: String, val file: String) { val main get() = kind == "MAIN" }
    class Needs(val name: String, val mod: Int?, val note: String)
    class Found(val mods: List<Mod>, val all: Int)
    /** What its button on the site hands over. */
    class Link(val domain: String, val mod: Int, val file: Int, val key: String?, val expires: String?)

    enum class Order(val title: String, val by: String) { LIKED("Most liked", "endorsements"), LOADED("Most downloaded", "downloads"), NEW("Newest", "createdAt"), UPDATED("Updated lately", "updatedAt") }

    class SignedOut : IOException("Sign in again")

    /** Only tests change it: address, sent text, headers. */
    internal var ask: (String, String?, Map<String, String>) -> String = ::connect

    /** On the developer's devices, see [look]. */
    var shown = false; internal set
    /** Whether mods are loaded inside the app, which needs a sign-in. Nexus Mods wants apps registered for that; until then everybody else looks around here and loads with the phone's browser ([NexusGet]). */
    val full get() = shown || NexusSign.ready

    /** On the developer's own devices a file says that it is shown for testing. It lies where only the app and root can write, and stays when the app is updated. */
    fun look(files: File) { shown = File(files, "nexus-test").isFile }

    // ---- who is signed in

    private var version = ""
    private val vault get() = NexusSign
    var account by mutableStateOf<String?>(null); private set
    var pays by mutableStateOf(false); private set

    /** Reads what is kept; not for the main thread. */
    fun load(c: android.content.Context? = null) { c?.let { version = it.packageManager.getPackageInfo(it.packageName, 0).versionName.orEmpty() }; val v = vault.read(); account = v.optString("name").takeIf { it.isNotEmpty() && v.has(if (NexusSign.ready) "access" else "key") }; pays = v.optBoolean("pays") }
    val signedIn get() = account != null
    /** What must not be in a log: the name, the key and what a sign-in gave. */
    fun own(): List<String> = vault.read().let { v -> listOf("name", "key", "access", "refresh").map { v.optString(it) } }.filter { it.isNotEmpty() }

    /** Keys are long and have no spaces; [text] may be all of a page. The newer ones consist of three parts. */
    fun keys(text: String): List<String> = Regex("""[A-Za-z0-9+/=_-]{60,600}""").findAll(text).map { it.value }.filter { k -> k.any { it.isDigit() } && k.any { it.isUpperCase() } && k.any { it.isLowerCase() } }.distinct().sortedByDescending { "--" in it }.take(4).toList()

    /** Takes the user's key if the site knows it. Only for testers, as long as the app is not registered. */
    fun signIn(key: String): Boolean {
        val o = try { JSONObject(ask("$OLD/users/validate.json", null, mapOf("apikey" to key))) } catch (_: SignedOut) { return false }
        vault.write(JSONObject().put("key", key).put("name", o.getString("name")).put("pays", o.optBoolean("is_premium")))
        load(); return true
    }

    fun signOut() { if (NexusSign.ready) NexusSign.out() else vault.write(JSONObject()); load() }

    // ---- looking around

    private fun data(query: String, vararg v: Pair<String, Any?>): JSONObject {
        val o = JSONObject(ask(DATA, JSONObject().put("query", query).put("variables", JSONObject().apply { for ((k, x) in v) put(k, x) }).toString(), emptyMap()))
        return o.optJSONObject("data") ?: throw IOException("Nexus Mods does not answer")
    }
    private fun JSONArray?.each() = (0 until (this?.length() ?: 0)).map { this!!.getJSONObject(it) }
    private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k).trim()
    private fun order(by: String, down: Boolean = true) = JSONArray().put(JSONObject().put(by, JSONObject().put("direction", if (down) "DESC" else "ASC")))
    private fun only(v: Any, op: String = "EQUALS") = JSONArray().put(JSONObject().put("value", v).put("op", op))

    fun games(name: String): List<Game> = data("query(\$f:GamesSearchFilter,\$s:[GamesSearchSort!]){games(filter:\$f,sort:\$s,count:30){nodes{id name domainName modCount}}}",
        "f" to JSONObject().put("name", only(name.trim(), "WILDCARD")), "s" to order("mods")).getJSONObject("games").optJSONArray("nodes").each().map { Game(it.getInt("id"), it.getString("domainName"), it.text("name"), it.optInt("modCount")) }

    private val roman = mapOf("i" to "1", "ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9", "x" to "10", "xi" to "11", "xii" to "12", "xiii" to "13", "xiv" to "14", "xv" to "15", "xvi" to "16")
    private val extra = setOf("the", "a", "of", "and", "edition", "complete", "definitive", "ultimate", "deluxe", "gold", "goty", "game", "year", "enhanced", "legacy", "special", "anniversary", "directors", "cut", "standard", "premium", "legendary", "tm", "r")
    private fun words(name: String) = name.lowercase().replace("’", "").replace("'", "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.map { roman[it] ?: it }
    /** Two names for one game: numbers written either way, and no edition. */
    internal fun same(a: String, b: String): Boolean { val (x, y) = words(a) to words(b); return x == y || (x - extra).let { it.isNotEmpty() && it == y - extra } }

    /** The site's name for a game called [name]; null when none is surely the same. */
    fun game(name: String): Game? {
        val plain = name.replace(Regex("[™®©]"), " ").trim()
        // The site looks for the words as they stand: first all, then those before a colon, a number or an edition.
        val parts = plain.split(Regex("[^\\p{L}\\p{N}'’]+")).filter { it.isNotEmpty() }
        val short = parts.takeWhile { w -> w.lowercase().let { it !in extra - setOf("the", "a", "of", "and") && it !in roman && it.toIntOrNull() == null } }
        for (t in listOf(plain, parts.joinToString(" "), short.joinToString(" "), parts.take(2).joinToString(" ")).filter { it.length > 2 }.distinct()) games(t).filter { same(it.name, plain) }.maxWithOrNull(compareBy({ words(it.name) == words(plain) }, { "Legacy" in it.name }, { it.mods }))?.let { return it }
        return null
    }

    /** The game the user has chosen, or the one that is surely meant. */
    fun game(g: GameEntry): Game? = g.nexus?.split(' ', limit = 3)?.takeIf { it.size == 3 }?.let { (i, d, n) -> Game(i.toIntOrNull() ?: return@let null, d, n) } ?: listOfNotNull(g.title, g.name).distinct().firstNotNullOfOrNull { game(it) }

    const val PAGE = 20

    fun mods(g: Game, search: String, order: Order, from: Int = 0): Found {
        val f = JSONObject().put("gameDomainName", only(g.domain)).put("adultContent", only(false)).put("status", only("published"))
        if (search.isBlank()) return list(f, order, from)
        // First as it was typed, then each word in any form.
        return list(JSONObject("$f").put("name", only(search.trim(), "WILDCARD")), order, from).takeIf { it.all > 0 } ?: list(f.put("nameStemmed", only(search.trim(), "MATCHES")), order, from)
    }

    private fun list(f: JSONObject, order: Order, from: Int): Found {
        val o = data("query(\$f:ModsFilter,\$s:[ModsSort!],\$n:Int,\$o:Int){mods(filter:\$f,sort:\$s,count:\$n,offset:\$o){totalCount nodes{$FIELDS}}}", "f" to f, "s" to order(order.by), "n" to PAGE, "o" to from).getJSONObject("mods")
        return Found(o.optJSONArray("nodes").each().map(::mod), o.optInt("totalCount"))
    }

    private const val FIELDS = "modId name summary author version downloads endorsements thumbnailUrl pictureUrl updatedAt"
    private fun mod(o: JSONObject) = Mod(o.getInt("modId"), plain(o.text("name")), plain(o.text("summary")), o.text("author"), o.text("version"), o.optInt("downloads"), o.optInt("endorsements"), o.text("thumbnailUrl").ifEmpty { null }, o.text("pictureUrl").ifEmpty { null }, o.text("updatedAt").take(10))

    fun one(g: Game, id: Int): Mod? = data("query(\$m:ID!,\$g:ID!){mod(modId:\$m,gameId:\$g){$FIELDS}}", "m" to id, "g" to g.id).optJSONObject("mod")?.let(::mod)

    private val kinds = listOf("MAIN", "UPDATE", "OPTIONAL", "MISCELLANEOUS")
    class Page(val files: List<Pack>, val needs: List<Needs>, val about: String)

    fun page(g: Game, mod: Int): Page {
        val o = data("query(\$m:ID!,\$g:ID!){modFiles(modId:\$m,gameId:\$g){fileId name version category sizeInBytes date description uri} mod(modId:\$m,gameId:\$g){description modRequirements{nexusRequirements{nodes{modId modName gameId notes externalRequirement}}}}}", "m" to mod, "g" to g.id)
        val m = o.optJSONObject("mod")
        return Page(packs(o.optJSONArray("modFiles")), m?.optJSONObject("modRequirements")?.optJSONObject("nexusRequirements")?.optJSONArray("nodes").each().map { Needs(plain(it.text("modName")), it.text("modId").toIntOrNull()?.takeIf { _ -> !it.optBoolean("externalRequirement") && it.text("gameId") == "${g.id}" }, plain(it.text("notes"))) }.filter { it.name.isNotEmpty() }, plain(m?.text("description").orEmpty()))
    }

    private fun packs(a: JSONArray?) = a.each().filter { it.text("category") in kinds }.map { Pack(it.getInt("fileId"), plain(it.text("name")), it.text("version"), it.text("category"), it.text("sizeInBytes").toLongOrNull() ?: 0, it.optLong("date"), plain(it.text("description")), it.text("uri")) }
        .sortedWith(compareBy<Pack> { kinds.indexOf(it.kind) }.thenByDescending { it.date })

    /** Texts of the site without its marks: HTML and its own [b]ones[/b]. */
    internal fun plain(t: String): String = t.replace(Regex("(?i)<br ?/?>|\\[/?(line|center|list)]"), "\n").replace(Regex("(?i)\\[\\*]"), "• ").replace(Regex("(?is)\\[(img|youtube)[^]]*].*?\\[/\\1]"), "").replace(Regex("<[^>]{1,200}>|\\[/?[a-zA-Z]{1,8}(=[^]]{0,300})?]"), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace(Regex("[ \\t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()

    // ---- loading

    /** The site's page on which its button for [pack] stands. */
    fun button(g: Game, mod: Int, pack: Int) = "$SITE/${g.domain}/mods/$mod?tab=files&file_id=$pack&nmm=1"

    /** nxm://game/mods/1/files/2?key=...&expires=... */
    fun link(url: String): Link? = Regex("""^nxm://([a-z0-9_]+)/mods/(\d{1,9})/files/(\d{1,9})(?:\?(.*))?$""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.let { (_, d, m, f, q) ->
        val v = q.split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 } }.associate { it[0] to java.net.URLDecoder.decode(it[1], "UTF-8") }
        Link(d.lowercase(), m.toInt(), f.toInt(), v["key"], v["expires"])
    }

    /** Asks as the user who is signed in, and once more if the sign-in had to be renewed. */
    private fun known(what: (Map<String, String>) -> String): String {
        if (!NexusSign.ready) return what(mapOf("apikey" to vault.read().optString("key").ifEmpty { throw SignedOut() }))
        fun show(t: String) = mapOf("Authorization" to "Bearer $t")
        val t = NexusSign.token()
        return try { what(show(t)) } catch (_: SignedOut) { what(show(NexusSign.token(refused = t))) }
    }

    /** Where the file lies; without [Link.key] only for those who pay. */
    fun address(l: Link): String {
        val more = if (l.key != null && l.expires != null) "?key=${java.net.URLEncoder.encode(l.key, "UTF-8")}&expires=${java.net.URLEncoder.encode(l.expires, "UTF-8")}" else ""
        val a = JSONArray(known { ask("$OLD/games/${l.domain}/mods/${l.mod}/files/${l.file}/download_link.json$more", null, it) })
        return (0 until a.length()).map { a.getJSONObject(it).getString("URI") }.firstOrNull { it.startsWith("https://") } ?: throw IOException("Nexus Mods gave no file")
    }

    /** Loads [pack] and puts it into the game. [stop] is asked all the time. */
    fun install(exe: File, g: Game, mod: Mod, pack: Pack, l: Link, old: Mods.Added? = null, stop: () -> Boolean, at: (Float) -> Unit) {
        if (pack.file.endsWith(".exe", true)) throw IOException("This kind of file cannot be used here")
        val room = File(Paths.files, "nexus").apply { mkdirs() }
        // One that was left behind when the app was ended.
        room.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }
        val to = File(room, "mod")
        var here = to
        try {
            if (room.usableSpace < pack.bytes + 50_000_000) throw IOException("Not enough space")
            fetch(address(l), to, pack.bytes, stop, at)
            at(1f)
            // Newer files of the site have no ending in their name, so the file itself is asked.
            here = File(room, "mod." + (kind(to) ?: throw IOException("This kind of file cannot be used here")))
            if (!to.renameTo(here)) throw IOException("That did not work")
            put(exe, g, mod.id, mod.name, pack, here, old)
        } finally { to.delete(); here.delete() }
    }

    /** Puts [f], which is [pack] of a mod, into the game, and writes down where it came from. */
    fun put(exe: File, g: Game, mod: Int, name: String, pack: Pack, f: File, old: Mods.Added?) {
        Mods.add(exe, f, name, JSONObject().put("game", g.domain).put("id", g.id).put("mod", mod).put("file", pack.id).put("version", pack.version).put("date", pack.date).put("name", pack.name))
        // The one before goes only when the new one is in its place.
        if (old != null) Mods.remove(exe, old)
    }

    /** What kind of archive [f] is, read from its first bytes. */
    internal fun kind(f: File): String? = f.inputStream().use { i -> val b = ByteArray(8); val n = i.read(b); String(b, 0, maxOf(n, 0), Charsets.ISO_8859_1) }.let { h -> when { h.startsWith("PK") -> "zip"; h.startsWith("7z\u00bc\u00af") -> "7z"; h.startsWith("Rar!") -> "rar"; else -> null } }

    internal class Stopped : IOException("Stopped")

    private fun fetch(url: String, to: File, bytes: Long, stop: () -> Boolean, at: (Float) -> Unit) {
        Components.open(url.replace(" ", "%20")).use { from -> to.outputStream().use { out ->
            val b = ByteArray(1 shl 16); var n = 0L
            while (true) { if (stop()) throw Stopped(); val k = from.read(b); if (k < 0) break; out.write(b, 0, k); n += k; if (bytes > 0) at((n.toFloat() / bytes).coerceAtMost(1f)) }
            if (bytes > 0 && n != bytes) throw IOException("The download is damaged")
        } }
    }

    /** A newer file of an added mod, or null. */
    fun newer(a: Mods.Added): Pair<Mod, Pack>? {
        val n = a.nexus ?: return null
        val g = Game(n.getInt("id"), n.getString("game"), "")
        val o = data("query(\$m:ID!,\$g:ID!){modFiles(modId:\$m,gameId:\$g){fileId name version category sizeInBytes date description uri} mod(modId:\$m,gameId:\$g){$FIELDS}}", "m" to n.getInt("mod"), "g" to g.id)
        val all = packs(o.optJSONArray("modFiles"))
        // While the one that is here is still offered, it is not old, even if the mod has other files.
        if (all.any { it.id == n.getInt("file") }) return null
        val p = all.filter { it.date > n.optLong("date") }.let { l -> l.firstOrNull { it.name == n.optString("name") } ?: l.firstOrNull { it.main } } ?: return null
        return mod(o.optJSONObject("mod") ?: return null) to p
    }

    /** The site asks programs to say who they are. */
    internal fun names() = mapOf("User-Agent" to "DirectGames/$version (Android)", "Application-Name" to "DirectGames", "Application-Version" to version)

    private fun connect(url: String, text: String?, headers: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            for ((k, v) in names() + headers) c.setRequestProperty(k, v)
            if (text != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(text.toByteArray()) } }
            return when (val code = c.responseCode) {
                200, 201 -> c.inputStream.use { it.readBytes().decodeToString() }
                401 -> throw SignedOut()
                403 -> throw IOException("Nexus Mods does not give this file away here")
                429 -> throw IOException("Nexus Mods asks to wait a while")
                else -> throw IOException("Nexus Mods does not answer ($code)")
            }
        } catch (e: java.net.UnknownHostException) { throw IOException("No connection", e) } catch (e: java.net.SocketTimeoutException) { throw IOException("No connection", e) } finally { c.disconnect() }
    }
}
