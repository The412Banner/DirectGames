package com.directgames.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The pictures a game can have. */
enum class Slot(val title: String) { COVER("Cover"), BACKGROUND("Background"), LOGO("Logo") }

/** Finds games by name and their pictures, at Steam and at SteamGridDB. */
object Artwork {
    /** A game as the two sites know it. Steam no longer lists games that left its shop; SteamGridDB does. */
    data class Match(val title: String, val steam: Int?, val grid: Int?, val year: String? = null)
    data class Picture(val url: String, val small: String, val from: String)

    private const val GRID = "https://www.steamgriddb.com/api/v2"
    /** Bannerlator's key, made for our apps. */
    private const val GRID_KEY = "cf89227f12c773bb1117b6b109ae1659"
    private const val FILES = "https://shared.steamstatic.com/store_item_assets/"

    // ---- asking

    /** The answer, null when there is none (404), an exception when nobody could be asked. */
    internal fun ask(url: String): String? = connect(url)?.use { it.reader().readText() }

    /** Tests answer here instead of the net. */
    internal var pretend: ((String) -> java.io.InputStream?)? = null

    private fun connect(url: String): java.io.InputStream? {
        pretend?.let { return it(url) }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "DirectGames")
        if (url.startsWith(GRID)) c.setRequestProperty("Authorization", "Bearer $GRID_KEY")
        return when (val code = c.responseCode) {
            in 200..299 -> c.inputStream
            400, 403, 404 -> null
            else -> throw IOException("$code")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    /** The entries of [name] in the answer; none when there is no answer. */
    private fun list(url: String, name: String): List<JSONObject> = ask(url)?.let { JSONObject(it).optJSONArray(name) }.objects()

    // ---- which game

    private fun atGrid(name: String): List<Match> = list("$GRID/search/autocomplete/${enc(name)}", "data").map {
        val date = it.optLong("release_date")
        Match(it.optString("name"), null, it.optInt("id"), if (date > 0) java.text.SimpleDateFormat("yyyy", java.util.Locale.US).format(java.util.Date(date * 1000)) else null)
    }

    private fun atSteam(name: String): List<Match> = list("https://store.steampowered.com/api/storesearch/?term=${enc(name)}&l=english&cc=US", "items")
        .filter { it.optString("type", "app") == "app" }.map { Match(it.optString("name"), it.optInt("id"), null) }

    /** For the user's own search: both sites, the same game once. */
    fun search(name: String): List<Match> {
        val grid = runCatching { atGrid(name) }
        val steam = runCatching { atSteam(name) }
        if (grid.isFailure && steam.isFailure) throw grid.exceptionOrNull()!!
        val out = LinkedHashMap<String, Match>()
        for (m in grid.getOrDefault(emptyList()) + steam.getOrDefault(emptyList())) out.merge(GameNames.key(m.title), m) { a, b -> a.copy(steam = a.steam ?: b.steam, grid = a.grid ?: b.grid) }
        return out.values.sortedByDescending { GameNames.match(name, it.title) }.take(25)
    }

    /** Fills in the other site's number for the game. */
    private fun complete(m: Match): Match {
        if (m.steam != null && m.grid != null) return m
        if (m.grid != null) {
            val d = ask("$GRID/games/id/${m.grid}?platformdata=steam")?.let { JSONObject(it).optJSONObject("data") }
            return m.copy(steam = d?.optJSONObject("external_platform_data")?.optJSONArray("steam").objects().firstOrNull()?.optString("id")?.toIntOrNull())
        }
        val d = m.steam?.let { ask("$GRID/games/steam/$it") }?.let { JSONObject(it).optJSONObject("data") } ?: return m
        return m.copy(title = m.title.ifEmpty { d.optString("name") }, grid = d.optInt("id").takeIf { it > 0 })
    }

    /** Steam's number of the game called [name], or null when that is not certain. [grid]: its number at SteamGridDB. */
    internal fun number(name: String, grid: Int?): Int? {
        if (grid != null) runCatching { complete(Match(name, null, grid)).steam }.getOrNull()?.let { return it }
        return GameNames.pick(name, atSteam(plain(name))) { it.title }?.steam
    }

    /** A name as the sites like to be asked for it. */
    private fun plain(name: String) = name.replace(Regex("[^\\p{L}\\p{N}' ]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** The game its own files and name point to, or null when that is not certain. */
    fun identify(game: GameEntry, exe: File): Match? {
        val known = if (game.app != null) GameNames.Known(null, emptyList()) else GameNames.known(exe, ExeInfo.read(exe)?.product)
        known.steam?.let { id -> complete(Match("", id, null)).let { if (it.grid != null) return it } }
        for (name in (listOf(game.name) + known.names).distinctBy(GameNames::key)) {
            val plain = plain(name)
            GameNames.pick(name, atGrid(plain)) { it.title }?.let { return complete(it) }
            GameNames.pick(name, atSteam(plain)) { it.title }?.let { return complete(it) }
        }
        return known.steam?.let { Match(game.name, it, null) }
    }

    // ---- which pictures

    /** The pictures Steam lists for a game, by their name there. */
    private fun steamFiles(app: Int): Map<String, String> {
        val input = """{"ids":[{"appid":$app}],"context":{"language":"english","country_code":"US"},"data_request":{"include_assets":true}}"""
        val a = ask("https://api.steampowered.com/IStoreBrowseService/GetItems/v1?input_json=${enc(input)}")
            ?.let { JSONObject(it).optJSONObject("response")?.optJSONArray("store_items").objects().firstOrNull()?.optJSONObject("assets") } ?: return emptyMap()
        val form = a.optString("asset_url_format").takeIf { "\${FILENAME}" in it } ?: return emptyMap()
        return a.keys().asSequence().filter { a.optString(it).endsWith(".jpg") || a.optString(it).endsWith(".png") }.associateWith { FILES + form.replace("\${FILENAME}", a.getString(it)) }
    }

    private fun grid(id: Int, what: String, query: String): List<Picture> = list("$GRID/$what/game/$id?types=static&nsfw=false&humor=false$query", "data")
        // English and wordless ones first, their order kept.
        .sortedBy { if (it.optString("language", "en") in setOf("en", "", "null")) 0 else 1 }
        .map { Picture(it.optString("url"), it.optString("thumb"), "SteamGridDB") }.filter { it.url.startsWith("https") }

    /** Everything there is for [slot], the best first. */
    fun choices(m: Match, slot: Slot): List<Picture> {
        val steam = m.steam?.let { runCatching { steamFiles(it) }.getOrDefault(emptyMap()) } ?: emptyMap()
        fun at(vararg names: String) = names.mapNotNull { steam[it] }.map { Picture(it, it, "Steam") }
        fun grid(what: String, query: String) = m.grid?.let { grid(it, what, query) }.orEmpty()
        return when (slot) {
            Slot.COVER -> at("library_capsule_2x", "library_capsule") + grid("grids", "&dimensions=600x900,660x930") + at("hero_capsule_2x", "hero_capsule")
            // The blurred style is made for menus, not for looking at.
            Slot.BACKGROUND -> at("library_hero_2x", "library_hero") + grid("heroes", "&dimensions=3840x1240&styles=alternate,material") + grid("heroes", "&styles=alternate,material") + at("page_background", "main_capsule_2x", "header_2x", "header")
            Slot.LOGO -> m.steam?.takeIf { steam.isNotEmpty() }?.let { listOf(Picture("${FILES}steam/apps/$it/logo.png", "${FILES}steam/apps/$it/logo.png", "Steam")) }.orEmpty() + grid("logos", "&styles=official,white,custom")
        }.distinctBy { it.url }
    }

    fun file(game: GameEntry, slot: Slot) = when (slot) { Slot.COVER -> game.cover; Slot.BACKGROUND -> game.art; Slot.LOGO -> game.logo }

    private fun isPicture(f: File): Boolean = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }.outWidth > 0

    /** Puts a picture in place; false when it is not there or not a picture. */
    fun save(url: String, to: File): Boolean {
        Paths.covers.mkdirs()
        val next = File(to.path + ".new")
        val from = if (url.startsWith("http")) connect(url) ?: return false else File(url).inputStream()
        from.use { i -> next.outputStream().use { i.copyTo(it) } }
        return if (isPicture(next)) next.renameTo(to) else { next.delete(); false }
    }

    /** The smaller copy the chooser shows. */
    fun preview(url: String): Bitmap? = connect(url)?.use { BitmapFactory.decodeStream(it) }

    private fun icon(game: GameEntry, exe: File) {
        if (game.icon.isFile) return
        Paths.covers.mkdirs()
        val data = ExeInfo.read(exe)?.icon ?: return
        BitmapFactory.decodeByteArray(data, 0, data.size)?.let { b -> game.icon.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    /**
     * Finds the game and all pictures the user did not choose. [match]: the user said which game
     * it is. Returns the entry as saved; throws when there is no connection, so it is tried again.
     */
    suspend fun find(game: GameEntry, match: Match? = null): GameEntry = withContext(Dispatchers.IO) {
        val exe = File(game.exe)
        if (game.app == null) runCatching { icon(game, exe) }
        val m = if (match != null) complete(match)
            else if (game.grid != null || game.steam != null) Match(game.title ?: game.name, game.steam, game.grid)
            else identify(game, exe)
        if (m != null) coroutineScope {
            Slot.entries.filter { it !in game.ownArt && (match != null || !file(game, it).isFile) }.map { slot -> async {
                // Of the first few that exist, the first that is a real picture.
                val ok = choices(m, slot).take(4).any { runCatching { save(it.url, file(game, slot)) }.getOrDefault(false) }
                if (!ok && match != null) file(game, slot).delete()
            } }.awaitAll()
        }
        val title = m?.title?.let(GameNames::clean)?.takeIf { it.isNotEmpty() }
        // The user may have changed the entry meanwhile: only our own fields are written.
        Library.change(game.id) { now ->
            now.copy(name = title?.takeIf { GameNames.key(it) == GameNames.key(now.name) } ?: now.name, title = title, steam = m?.steam, grid = m?.grid, artDate = System.currentTimeMillis())
        } ?: game
    }

    private const val WEEK = 7L * 24 * 3600 * 1000

    /** Whether the finder should look (again) for this game by itself. */
    fun due(game: GameEntry, now: Long = System.currentTimeMillis()) =
        Slot.entries.any { it !in game.ownArt && !file(game, it).isFile } && now - game.artDate > WEEK

    // ---- trailers

    data class Clip(val title: String, val url: String)
    private val clips = HashMap<Int, List<Clip>>()

    /** The game's trailers at Steam; an exception when Steam could not be asked. */
    fun clips(steam: Int): List<Clip> {
        synchronized(clips) { clips[steam]?.let { return it } }
        val data = JSONObject(ask("https://store.steampowered.com/api/appdetails?appids=$steam&cc=US&l=english&filters=movies") ?: throw IOException("busy")).optJSONObject("$steam")?.optJSONObject("data")
        val list = data?.optJSONArray("movies").objects().mapNotNull { m ->
            val url = listOf(m.optString("hls_h264"), m.optJSONObject("mp4")?.optString("480").orEmpty(), m.optJSONObject("mp4")?.optString("max").orEmpty()).firstOrNull { it.isNotEmpty() } ?: return@mapNotNull null
            Clip(m.optString("name").ifEmpty { "Trailer" }, url.replaceFirst("http://", "https://"))
        }
        synchronized(clips) { clips[steam] = list }
        return list
    }

    /** The clip to play behind a game: the user's, else one that shows the game being played, else the first. */
    fun clip(game: GameEntry): String? = when {
        game.clip == "" -> null
        game.clip != null -> game.clip
        else -> game.steam?.let(::clips)?.let { l -> (l.firstOrNull { it.title.contains("gameplay", true) } ?: l.firstOrNull())?.url }
    }
}
