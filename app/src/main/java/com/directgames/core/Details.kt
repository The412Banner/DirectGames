package com.directgames.core

import android.content.Context
import com.directgames.stores.Downloads
import com.directgames.stores.Offer
import com.directgames.stores.Owned
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import com.directgames.stores.objects
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * What the stores tell everybody about a game: Steam's, GOG's and Microsoft's public pages, asked without an
 * account. Kept for a month, so that a game's page is there at once. All of it off the main thread.
 */
object Details {
    data class Shot(val small: String, val full: String)
    /** [language]: the one the game would speak here, one of [Words.languages]. [controller]: "yes", "partly" or null. */
    data class Info(val text: String? = null, val genre: String? = null, val developer: String? = null, val year: String? = null, val language: String? = null, val controller: String? = null, val shots: List<Shot> = emptyList())
    class Known(val info: Info, val old: Boolean)

    /** The ways to a store and to the phone; tests put their own in place. */
    internal var offer: (Owned, String?) -> Offer = { o, l -> Shelf.store(o.store).offer(o, l) }
    internal var room: (Context) -> Pair<String, Long>? = { c -> com.directgames.ui.storages(c).map { it.name to Downloads.free(it.dir) }.maxByOrNull { it.second }?.takeIf { it.second > 0 } }

    private const val MONTH = 30L * 24 * 3600 * 1000
    private const val ROOM = 64L shl 20
    private val folder get() = File(Paths.files, "details")
    private fun file(game: GameEntry) = File(folder, "${game.id}.json")

    // ---- what is kept

    fun toJson(i: Info) = JSONObject().put("text", i.text).put("genre", i.genre).put("developer", i.developer).put("year", i.year).put("speaks", i.language).put("controller", i.controller)
        .put("shots", JSONArray(i.shots.map { JSONObject().put("small", it.small).put("full", it.full) }))

    fun from(o: JSONObject) = Info(some(o, "text"), some(o, "genre"), some(o, "developer"), some(o, "year"), some(o, "speaks"), some(o, "controller"), o.optJSONArray("shots").objects().map { Shot(it.optString("small"), it.optString("full")) }.filter { it.small.isNotEmpty() })

    /** Which game is asked for; another choice of the user makes what is kept old. */
    private fun source(game: GameEntry, owned: Owned?) = listOf(game.origin?.store?.name ?: "", game.origin?.app ?: "", steam(game, owned) ?: (game.title ?: game.name)).joinToString(":")

    fun known(game: GameEntry, owned: Owned?, language: String = Words.language, now: Long = System.currentTimeMillis()): Known? = runCatching {
        val o = JSONObject(file(game).readText())
        if (o.optString("of") != source(game, owned)) return null
        Known(from(o), o.optString("language") != language || now - o.optLong("at") !in 0..MONTH)
    }.getOrNull()

    /** Asks anew. Null: nobody knows the game. An exception: nobody could be asked. */
    fun load(game: GameEntry, owned: Owned?, language: String = Words.language, now: Long = System.currentTimeMillis()): Info? {
        val app = game.origin?.app.orEmpty()
        val number = steam(game, owned)
        val info = when {
            game.origin?.store == StoreId.XBOX -> atXbox(app, language) ?: number?.let { atSteam(it, language) }
            number != null -> atSteam(number, language) ?: if (game.origin?.store == StoreId.GOG) atGog(app, language) else null
            game.origin?.store == StoreId.GOG -> atGog(app, language)
            else -> Artwork.number(game.title ?: game.name, game.grid)?.let { atSteam(it, language) }
        } ?: return null
        folder.mkdirs()
        val next = File(folder, "${game.id}.new")
        next.writeText(toJson(info).put("of", source(game, owned)).put("language", language).put("at", now).toString())
        next.renameTo(file(game))
        tidy()
        return info
    }

    fun forget(game: GameEntry) { file(game).delete() }

    private fun steam(game: GameEntry, owned: Owned?): Int? = game.steam ?: owned?.steam ?: game.origin?.takeIf { it.store == StoreId.STEAM }?.app?.toIntOrNull()

    /** A screenshot as a file; null when it cannot be had. */
    fun picture(url: String): File? = runCatching {
        if (!url.startsWith("https://")) return null
        val f = File(folder, MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg")
        if (f.isFile) { f.setLastModified(System.currentTimeMillis()); return f }
        folder.mkdirs()
        f.takeIf { Artwork.save(url, it) }
    }.getOrNull()

    /** What was looked at longest ago goes first. Only files of this one folder. */
    internal fun tidy(room: Long = ROOM) {
        var sum = 0L
        for (f in folder.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }) { sum += f.length(); if (sum > room) f.delete() }
    }

    // ---- sizes

    private val sizes = ConcurrentHashMap<String, Long>()
    /** The size measured last. */
    fun size(game: GameEntry): Long? = sizes[game.id + game.exe]

    /** The bytes a game takes or would take, as the installation counts them; null when that is not known. [go]: false stops counting. */
    fun measure(game: GameEntry, owned: Owned?, go: () -> Boolean = { true }): Long? {
        val n = if (game.exe.isNotEmpty()) place(game)?.let { bytes(it, go) } else if (game.app == null && owned != null) {
            val first = offer(owned, null)
            val o = first.own()?.takeIf { l -> first.languages.none { it.on && it.id == l } }?.let { offer(owned, it) } ?: first
            o.bytes + o.extras.filter { it.on }.sumOf { it.bytes }
        } else null
        return n?.takeIf { it > 0 && go() }?.also { sizes[game.id + game.exe] = it }
    }

    private fun place(game: GameEntry): File? = (game.origin?.options?.get("place")?.let(::File) ?: GameNames.own(File(game.exe)))?.takeIf { it.isDirectory }

    /** Everything below [dir]. Links are not followed. */
    internal fun bytes(dir: File, go: () -> Boolean = { true }): Long {
        var sum = 0L
        fun on() = if (go()) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult { if (a.isRegularFile) sum += a.size(); return on() }
            override fun visitFileFailed(f: Path, e: IOException) = on()
            override fun postVisitDirectory(d: Path, e: IOException?) = on()
        })
        return sum
    }

    // ---- texts

    private fun some(o: JSONObject?, k: String) = if (o == null || o.isNull(k)) null else o.optString(k).trim().ifEmpty { null }
    private val signs = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "bdquo" to "„", "laquo" to "«", "raquo" to "»", "ndash" to "–", "mdash" to "—", "hellip" to "…", "trade" to "™", "reg" to "®", "copy" to "©", "eacute" to "é", "uuml" to "ü", "ouml" to "ö", "auml" to "ä", "szlig" to "ß")

    /** A description as plain text, without the headings that praise something else. */
    internal fun plain(html: String?): String? = html.orEmpty()
        .replace(Regex("(?is)<(script|style|h[1-6])\\b.*?</\\1\\s*>"), " ").replace(Regex("(?i)</?(b|i|u|em|strong|span|a|font)\\b[^>]*>"), "").replace(Regex("<[^>]*>"), " ")
        .replace(Regex("&(#[xX]?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")) { m ->
            val s = m.groupValues[1]
            val code = if (s.startsWith("#x", true)) s.drop(2).toIntOrNull(16) else if (s.startsWith("#")) s.drop(1).toIntOrNull() else null
            code?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: signs[s] ?: m.value
        }.replace(Regex("[\\s\\u00a0]+"), " ").trim().ifEmpty { null }

    /** The first sentences of a long text. */
    internal fun short(text: String?, most: Int = 320): String? {
        if (text == null || text.length <= most) return text
        val start = text.take(most)
        val end = Regex("[.!?](?= )|[。！？]").findAll(start).lastOrNull()?.range?.last ?: -1
        return if (end > most / 3) start.take(end + 1) else start.substringBeforeLast(' ').trimEnd(',', ';', ':', ' ') + "…"
    }

    private fun year(date: String?) = date?.let { Regex("(?<!\\d)(19|20)\\d\\d(?!\\d)").find(it)?.value }

    /** Of the languages a game has, the one it would speak here: the app's, a near one, English, any. */
    internal fun speaks(all: Collection<String>, language: String): String? {
        val near = mapOf("zh-HK" to "zh-TW", "zh-TW" to "zh-HK", "es" to "es-419", "es-419" to "es", "pt-BR" to "pt-PT", "pt-PT" to "pt-BR")
        return listOfNotNull(language, near[language], "en").firstOrNull { it in all } ?: all.firstOrNull()
    }

    /** Names of languages like "de-at" as this app has them. */
    internal fun ours(tags: Collection<String>): List<String> = tags.mapNotNull { t -> Words.nearest(Locale.forLanguageTag(t)).takeIf { it != "en" || t.startsWith("en", true) } }.distinct()

    // ---- Steam

    /** Steam's word for a language, and how its English lists call it. */
    private val steam = mapOf(
        "en" to ("english" to "English"), "ar" to ("arabic" to "Arabic"), "bg" to ("bulgarian" to "Bulgarian"), "cs" to ("czech" to "Czech"), "da" to ("danish" to "Danish"), "de" to ("german" to "German"), "el" to ("greek" to "Greek"),
        "es" to ("spanish" to "Spanish - Spain"), "es-419" to ("latam" to "Spanish - Latin America"), "fi" to ("finnish" to "Finnish"), "fr" to ("french" to "French"), "hi" to ("english" to "Hindi"), "hu" to ("hungarian" to "Hungarian"),
        "id" to ("indonesian" to "Indonesian"), "it" to ("italian" to "Italian"), "ja" to ("japanese" to "Japanese"), "ko" to ("koreana" to "Korean"), "ms" to ("malay" to "Malay"), "nb" to ("norwegian" to "Norwegian"), "nl" to ("dutch" to "Dutch"),
        "pl" to ("polish" to "Polish"), "pt-BR" to ("brazilian" to "Portuguese - Brazil"), "pt-PT" to ("portuguese" to "Portuguese - Portugal"), "ro" to ("romanian" to "Romanian"), "ru" to ("russian" to "Russian"), "sv" to ("swedish" to "Swedish"),
        "th" to ("thai" to "Thai"), "tr" to ("turkish" to "Turkish"), "uk" to ("ukrainian" to "Ukrainian"), "vi" to ("vietnamese" to "Vietnamese"), "zh-CN" to ("schinese" to "Simplified Chinese"), "zh-HK" to ("tchinese" to "Traditional Chinese"), "zh-TW" to ("tchinese" to "Traditional Chinese"),
    )

    private fun atSteam(app: Int, language: String): Info? {
        val name = steam[language]?.first ?: "english"
        fun page(l: String, more: String = "") = Artwork.ask("https://store.steampowered.com/api/appdetails?appids=$app&cc=US&l=$l$more")
        val own = page(name) ?: return null
        // The names of languages are only certain in English.
        return steam(own, if (name == "english") own else runCatching { page("english", "&filters=basic") }.getOrNull(), app, language)
    }

    /** Kinds that nearly every game has; a more telling one is preferred. */
    private val vague = listOf(setOf("23", "4", "37", "29", "70"), setOf("1", "25"))

    internal fun steam(own: String, english: String?, app: Int, language: String): Info? {
        fun data(t: String?) = t?.let { JSONObject(it).optJSONObject("$app") }?.takeIf { it.optBoolean("success") }?.optJSONObject("data")
        val d = data(own) ?: return null
        val genres = d.optJSONArray("genres").objects()
        val genre = genres.firstOrNull { g -> vague.none { g.optString("id") in it } } ?: genres.firstOrNull { it.optString("id") !in vague[0] } ?: genres.firstOrNull()
        val kinds = d.optJSONArray("categories").objects().map { it.optInt("id") }
        val list = data(english)?.let { some(it, "supported_languages") }.orEmpty().substringBefore("<br").replace(Regex("<[^>]*>|\\*"), "").split(',').map { it.trim() }
        return Info(
            short(plain(some(d, "short_description"))), plain(genre?.let { some(it, "description") }), plain(d.optJSONArray("developers")?.optString(0)),
            d.optJSONObject("release_date")?.takeIf { !it.optBoolean("coming_soon") }?.let { year(some(it, "date")) },
            speaks(steam.filterValues { it.second in list || it.second == "Portuguese - Portugal" && "Portuguese" in list }.keys, language),
            when { d.optString("controller_support") == "full" || 28 in kinds -> "yes"; d.optString("controller_support") == "partial" || 18 in kinds -> "partly"; else -> null },
            shots(d.optJSONArray("screenshots").objects().map { it.optString("path_thumbnail") to it.optString("path_full") }),
        )
    }

    private fun shots(all: List<Pair<String, String>>) = all.map { (a, b) -> Shot(a.replaceFirst("http://", "https://"), b.replaceFirst("http://", "https://")) }.filter { it.small.startsWith("https://") && it.full.startsWith("https://") }.distinct().take(12)

    // ---- GOG

    private fun atGog(app: String, language: String): Info? {
        if (app.isEmpty() || !app.all(Char::isDigit)) return null
        val page = Artwork.ask("https://api.gog.com/v2/games/$app?locale=${gog[language] ?: language}") ?: return null
        return gog(page, runCatching { Artwork.ask("https://gamesdb.gog.com/platforms/gog/external_releases/$app") }.getOrNull(), language)
    }

    /** The languages GOG's pages are in. */
    private val gog = mapOf("en" to "en-US", "de" to "de-DE", "fr" to "fr-FR", "pl" to "pl-PL", "ru" to "ru-RU", "ja" to "ja-JP", "ko" to "ko-KR", "it" to "it-IT", "es" to "es-ES")
    /** Its own short names for languages, where they are not the usual ones. */
    private val gogNames = mapOf("cz" to "cs", "br" to "pt-BR", "pt" to "pt-PT", "cn" to "zh-CN", "zh" to "zh-TW", "jp" to "ja", "gk" to "el", "bl" to "bg", "es_mx" to "es-419", "no" to "nb")

    /** [page]: the game's page in the shop; [list]: GOG's list of all games, which has a summary. */
    internal fun gog(page: String, list: String?, language: String): Info? {
        val o = JSONObject(page)
        val e = o.optJSONObject("_embedded") ?: return null
        val summary = list?.let { JSONObject(it).optJSONObject("game")?.optJSONObject("summary") }?.let { s -> s.keys().asSequence().firstOrNull { it.equals(gog[language] ?: language, true) }?.let { some(s, it) } ?: some(s, "en-US") ?: some(s, "*") }
        val languages = e.optJSONArray("localizations").objects().mapNotNull { it.optJSONObject("_embedded")?.optJSONObject("language")?.let { l -> some(l, "code") } }.distinct()
        return Info(
            short(plain(summary) ?: plain(some(o, "overview") ?: some(o, "description"))),
            e.optJSONArray("tags").objects().firstOrNull()?.let { plain(some(it, "name")) }, e.optJSONArray("developers").objects().firstOrNull()?.let { plain(some(it, "name")) },
            e.optJSONObject("product")?.let { year(some(it, "globalReleaseDate") ?: some(it, "gogReleaseDate")) },
            speaks(ours(languages.map { gogNames[it] ?: it }), language),
            if (e.optJSONArray("features").objects().any { it.optString("id") == "controller_support" }) "yes" else null,
            shots(e.optJSONArray("screenshots").objects().mapNotNull { it.optJSONObject("_links")?.optJSONObject("self")?.let { l -> some(l, "href") } }.filter { "{formatter}" in it }.map { it.replace("{formatter}", "product_card_screenshot_748") to it.replace("{formatter}", "1600") }),
        )
    }

    // ---- Xbox

    private fun atXbox(app: String, language: String): Info? {
        if (!app.matches(Regex("[A-Za-z0-9]{12}"))) return null
        val names = listOf(language, language.substringBefore('-'), "en-us", "neutral").distinct().joinToString(",")
        return Artwork.ask("https://displaycatalog.mp.microsoft.com/v7.0/products?bigIds=$app&market=US&languages=$names")?.let { xbox(it, language) }
    }

    internal fun xbox(answer: String, language: String): Info? {
        val p = JSONObject(answer).optJSONArray("Products").objects().firstOrNull() ?: return null
        val l = p.optJSONArray("LocalizedProperties").objects().firstOrNull() ?: return null
        val builds = p.optJSONArray("DisplaySkuAvailabilities").objects().mapNotNull { it.optJSONObject("Sku")?.optJSONObject("Properties") }
        fun texts(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }
        val packs = builds.flatMap { it.optJSONArray("Packages").objects() }
        val pc = packs.filter { b -> b.optJSONArray("PlatformDependencies").objects().any { it.optString("PlatformName") == "Windows.Desktop" } }.ifEmpty { packs }
        val hardware = builds.mapNotNull { it.optJSONObject("HardwareProperties") }.flatMap { texts(it.optJSONArray("MinimumHardware")) + texts(it.optJSONArray("RecommendedHardware")) }
        return Info(
            short(plain(some(l, "ShortDescription")) ?: plain(some(l, "ProductDescription"))), plain(p.optJSONObject("Properties")?.let { some(it, "Category") }), plain(some(l, "DeveloperName")),
            p.optJSONArray("MarketProperties").objects().firstOrNull()?.let { year(some(it, "OriginalReleaseDate")) },
            speaks(ours(pc.flatMap { texts(it.optJSONArray("Languages")) }), language),
            if ("xgp" in hardware) "yes" else null,
            // The same pictures are there once for the PC and once for the console.
            shots(l.optJSONArray("Images").objects().filter { it.optString("ImagePurpose") == "Screenshot" }.map { it.optString("Uri").let { u -> if (u.startsWith("//")) "https:$u" else u } }.filter { it.startsWith("https://") }.distinct().map { "$it?q=90&w=600" to "$it?q=90&w=1920" }),
        )
    }
}
