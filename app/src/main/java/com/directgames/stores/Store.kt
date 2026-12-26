package com.directgames.stores

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The game stores, with the short name that stands on a game's cover. */
enum class StoreId(val title: String, val short: String = title) {
    STEAM("Steam"), EPIC("Epic Games", "Epic"), GOG("GOG"), AMAZON("Amazon Games", "Amazon"), XBOX("Xbox"),
    /** Only accounts so far: for games from other stores that ask for these, see [Ea] and [Ubisoft]. */
    EA("EA"), UBISOFT("Ubisoft");

    /** Has games of its own here. */
    val sells get() = this != EA && this != UBISOFT

    val tag get() = name

    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } }
}

/** Where an installed game came from; part of its library entry. [options]: the user's choices for this store. */
data class Origin(val store: StoreId, val app: String, val version: String = "", val options: Map<String, String> = emptyMap()) {
    fun toJson() = JSONObject().put("store", store.name).put("app", app).put("version", version).put("options", JSONObject(options))

    companion object {
        fun from(o: JSONObject?): Origin? {
            val s = StoreId.of(o?.optString("store")) ?: return null
            val all = o!!.optJSONObject("options") ?: JSONObject()
            return Origin(s, o.optString("app"), o.optString("version"), all.keys().asSequence().associateWith { all.optString(it) })
        }
    }
}

/** A game the account owns, as the engine describes it; [json] goes back to it unchanged. */
class Owned(val store: StoreId, val json: JSONObject) {
    val app: String = json.optString("app")
    val title: String = json.optString("title")
    private fun s(k: String) = if (json.isNull(k)) null else json.optString(k).ifEmpty { null }
    val cover get() = s("cover")
    val wide get() = s("wide")
    val logo get() = s("logo")
    val steam get() = json.optInt("steam").takeIf { it > 0 }
    val key get() = "${store.name}:$app"
    private val more = json.optJSONObject("data")
    /** For Xbox: "owned" or "gamepass", and which product is streamed, if any is. */
    val access: String = more?.optString("access") ?: ""
    val cloud: String? = more?.optString("cloud")?.takeIf { it.isNotEmpty() && it != "null" }
    /** Some Xbox games are for consoles only. */
    val installs = store != StoreId.XBOX || more == null || !more.isNull("content")
}

/** A language or an extra. */
data class Part(val id: String, val name: String, val bytes: Long, val on: Boolean)
/** What an installation would be: bytes on disk and over the net, without the extras. */
class Offer(val version: String, val bytes: Long, val download: Long, val languages: List<Part>, val extras: List<Part>) {
    /** The phone's language, if the game has it: stores write "german", "de" or "de-DE". */
    fun own(l: java.util.Locale = com.directgames.core.Words.locale): String? {
        val names = listOf(l.toLanguageTag(), l.language, l.getDisplayLanguage(java.util.Locale.ENGLISH)).map { it.lowercase() }
        return names.firstNotNullOfOrNull { n -> languages.firstOrNull { it.id.lowercase() == n || it.name.lowercase() == n } }?.id ?: languages.firstOrNull { it.id.lowercase().startsWith(names[1] + "-") }?.id
    }
}

/** Something did not work; the message is for the user. */
open class StoreProblem(message: String) : IOException(message)
class SignedOut(val store: StoreId) : StoreProblem("Sign in to ${store.title} again")
class Stopped : StoreProblem("Stopped")

/**
 * One store. All of it is done by the Rust engine (native/stores/src/shop); here is only the way there.
 * Everything but [account] talks to the net: never on the main thread.
 */
class Store(val id: StoreId) {
    /** [job] names a long piece of work, see [Engine.watch]. */
    fun ask(what: String, args: JSONObject = JSONObject(), job: String = ""): Any? {
        val a = JSONObject(Engine.call(id.name, what, args.toString(), job) ?: throw StoreProblem("The store part of the app had a fault"))
        if (a.has("wrong")) throw when (a.optString("kind")) { "signed_out" -> SignedOut(id); "stopped" -> Stopped(); else -> StoreProblem(a.getString("wrong")) }
        return a.opt("ok").takeIf { it != JSONObject.NULL }
    }

    /** The name of the account, null while nobody is signed in. */
    val account: String? get() = runCatching { ask("account") as? String }.getOrNull()
    fun signOut() { ask("sign_out") }
    fun owned(): List<Owned> = (ask("owned") as JSONArray).objects().map { Owned(id, it) }

    fun offer(game: Owned, language: String? = null): Offer {
        val o = ask("offer", JSONObject().put("game", game.json).put("language", language)) as JSONObject
        fun parts(k: String) = o.optJSONArray(k).objects().map { Part(it.getString("id"), it.getString("name"), it.optLong("bytes"), it.optBoolean("on")) }
        return Offer(o.optString("version"), o.optLong("bytes"), o.optLong("download"), parts("languages"), parts("extras"))
    }

    /** Brings the folder to the newest version, whatever is there now. Answers version, exe, arguments, options. */
    fun install(game: Owned, folder: File, language: String?, extras: Collection<String>, job: String) =
        ask("install", JSONObject().put("game", game.json).put("folder", folder.path).put("language", language).put("extras", JSONArray(extras)), job) as JSONObject

    fun newest(game: Owned): String? = ask("newest", JSONObject().put("game", game.json)) as? String
}

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
