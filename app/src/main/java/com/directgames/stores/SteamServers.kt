package com.directgames.stores

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.directgames.core.Words
import org.json.JSONObject
import java.util.Locale

/** Where Steam's servers stand, which one is used, and how they and this network do. The engine does the work (places.rs). */
object SteamServers {
    class Place(val id: String, val country: String, val city: String) {
        /** "Germany, Frankfurt", the country in the language of the app. */
        val name: String get() = Locale("", country).getDisplayCountry(Words.locale).let { if (country in setOf("SG", "HK")) it else "$it, $city" }
    }

    var places by mutableStateOf(emptyList<Place>()); private set
    /** The place that was picked, "" = the fastest. */
    var chosen by mutableStateOf(""); private set
    /** The fastest of the last test and its time in milliseconds. */
    var fastest by mutableStateOf<Pair<String, Long>?>(null); private set
    /** Times of the last test; a place that is not in it did not answer. Null before the first test. */
    var times by mutableStateOf<Map<String, Long>?>(null); private set
    var testing by mutableStateOf(false); private set
    /** "open", "strict", "blocked"; "" = could not be said, null = not asked yet. */
    var network by mutableStateOf<String?>(null); private set
    var asking by mutableStateOf(false); private set

    /** For the tests' pictures: nobody is asked. */
    internal var pretend = false

    private fun ask(what: String, args: JSONObject = JSONObject()) = Shelf.store(StoreId.STEAM).ask(what, args, "servers")

    internal fun take(o: JSONObject) {
        places = o.getJSONArray("places").let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Place(it.getString("id"), it.getString("country"), it.getString("city")) } } }
        chosen = o.optString("chosen")
        fastest = o.optJSONObject("fastest")?.let { it.getString("id") to it.getLong("ms") }
    }

    internal fun took(o: JSONObject) { times = o.keys().asSequence().associateWith { o.getLong(it) } }
    internal fun says(n: String) { network = n }

    fun load() { if (!pretend) runCatching { take(ask("places") as JSONObject) } }

    fun test() {
        if (testing || pretend) return
        testing = true
        try { runCatching { took(ask("place_test") as JSONObject) }; load() } finally { testing = false }
    }

    fun testNetwork() {
        if (asking || pretend) return
        asking = true
        try { network = runCatching { ask("network_test") as? String }.getOrNull() ?: "" } finally { asking = false }
    }

    fun choose(id: String) {
        chosen = id
        if (!pretend) runCatching { ask("place", JSONObject().put("id", id)) }
    }
}
