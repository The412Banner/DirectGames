package com.directgames.stores

import com.directgames.core.GameEntry
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The game stores, with the short name that stands on a game's cover. */
enum class StoreId(val title: String, val tag: String) {
    STEAM("Steam", "STEAM"), EPIC("Epic Games", "EPIC"), GOG("GOG", "GOG"), AMAZON("Amazon Games", "AMAZON"), XBOX("Xbox", "XBOX");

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

/** A game the account owns. [data] is for its store alone and is kept with it. */
data class Owned(
    val store: StoreId, val app: String, val title: String,
    /** Upright picture, wide picture, logo; the art finder fills in what a store does not have. */
    val cover: String? = null, val wide: String? = null, val logo: String? = null,
    /** The same game at Steam, if known; helps the art finder. */
    val steam: Int? = null,
    val data: JSONObject = JSONObject(),
) {
    fun toJson() = JSONObject().put("app", app).put("title", title).put("cover", cover).put("wide", wide).put("logo", logo).put("steam", steam).put("data", data)

    companion object {
        fun from(store: StoreId, o: JSONObject): Owned {
            fun s(k: String) = o.optString(k).ifEmpty { null }
            return Owned(store, o.getString("app"), o.getString("title"), s("cover"), s("wide"), s("logo"), o.optInt("steam").takeIf { it > 0 }, o.optJSONObject("data") ?: JSONObject())
        }
    }
}

/** Something that can be had with a game: a language or an extra (DLC, high-resolution pictures). */
data class Part(val id: String, val name: String, val bytes: Long = 0, val on: Boolean = false)

/** What an installation would be. [bytes] on disk and [download] over the net, without [extras]. */
class Offer(val version: String, val bytes: Long, val download: Long, val languages: List<Part> = emptyList(), val extras: List<Part> = emptyList())

/** What the user wants: the game's own [folder], a language and extras by their ids. */
class Wish(val folder: File, val language: String? = null, val extras: Set<String> = emptySet())

/** What came of it: the program to start, its fixed arguments, and the store's own choice of folder to start in. */
class Result(val version: String, val exe: File?, val arguments: String = "", val options: Map<String, String> = emptyMap())

/** One long job. The store tells how far it is; [check] ends it when the user has stopped it. */
abstract class Task {
    class Stopped : IOException("Stopped")
    @Volatile var stopped = false
    fun check() { if (stopped || Thread.currentThread().isInterrupted) throw Stopped() }
    /** [done] of [total] bytes on disk; the speed is worked out from it. */
    abstract fun at(done: Long, total: Long)
    /** Something else than loading: "Checking files", "Finishing". Null: loading again. */
    open fun says(what: String?) {}
}

/** How to sign in. */
sealed class SignIn {
    /**
     * The store's own page, shown in a panel of the app. [done] sees every address (and after loading the page's text,
     * when [reads]) and returns true once it has signed in; it runs off the main thread and may throw with a reason.
     */
    class Web(val url: String, val agent: String? = null, val reads: Boolean = false, val done: (url: String, page: String?) -> Boolean) : SignIn()
    /** Steam: name and password, or a code read by the phone app. */
    class Steam(
        val password: (name: String, password: String, guard: Guard) -> Unit,
        /** Gives addresses to show as a QR code until signed in; returns when that happened, throws when it failed. */
        val code: (show: (String) -> Unit, stopped: () -> Boolean) -> Unit,
    ) : SignIn()

    /** Asks for the code of a second step: "app" (typed), "mail" (typed), "phone" (confirmed there; the answer is ignored). Null: given up. */
    fun interface Guard { fun ask(kind: String): String? }
}

/** What a game is started with; a store may change all of it. */
class Launch(val game: GameEntry, val prefix: File, val env: MutableMap<String, String>, var exe: File, val arguments: MutableList<String>) {
    /** Windows paths of a program to start instead of [exe], with its arguments. */
    var instead: List<String>? = null
    /** DLLs that must be the ones lying beside the game ("name=n,b"). */
    val overrides = LinkedHashSet<String>()
    /** Called when the game is gone. */
    val after = ArrayList<() -> Unit>()
}

/** One saved file in a store's cloud, by its name there. */
data class CloudFile(val name: String, val modified: Long, val bytes: Long)

/** A store that keeps saves. [places] pairs folders of the game's Windows with the beginning of names in the cloud. */
interface Cloud {
    fun places(game: GameEntry, prefix: File): Map<String, File>
    /** Which files of a place belong there; all by default. */
    fun belongs(game: GameEntry, name: String): Boolean = true
    fun list(game: GameEntry): List<CloudFile>
    fun get(game: GameEntry, file: CloudFile, to: File)
    fun put(game: GameEntry, files: Map<String, File>)
}

/** One store. Everything here works on the calling thread, never the main one, and throws IOException with words for the user. */
interface Store {
    val id: StoreId
    /** The name of the account, null while nobody is signed in. Quick; may be asked on the main thread. */
    val account: String?
    fun signIn(): SignIn
    fun signOut()
    /** All games of the account, fresh from the store. */
    fun owned(): List<Owned>
    fun offer(game: Owned, language: String? = null): Offer
    /** Installs, goes on with a stopped installation, updates and repairs: brings [wish]'s folder to the newest version. */
    fun install(game: Owned, wish: Wish, task: Task): Result
    /** The newest version, to compare with the installed one; null when it cannot be told. */
    fun newest(game: Owned): String?
    /** Before the start: arguments, environment, files. */
    fun prepare(launch: Launch) {}
    val cloud: Cloud? get() = null
}

/** The user has to sign in again. */
class SignedOut(store: StoreId) : IOException("Sign in to ${store.title} again")

object Stores {
    /** Filled when the app starts; only what is built in appears. */
    var all: List<Store> = emptyList()
    operator fun get(id: StoreId): Store? = all.firstOrNull { it.id == id }
}
