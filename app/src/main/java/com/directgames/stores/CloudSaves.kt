package com.directgames.stores

import com.directgames.core.GameEntry
import com.directgames.core.Saves
import org.json.JSONObject
import java.io.File

/**
 * Saved games in the store's cloud: brought down before a game starts, up when it has ended. Only
 * when both sides have changed is the user asked. Nothing is ever deleted in the cloud, and what is
 * here is backed up before it is replaced.
 */
object CloudSaves {
    enum class Side { HERE, CLOUD, NEITHER }
    /** How it stands: when it was last in step, and what went wrong. */
    class State(val at: Long, val problem: String?, val both: Boolean)

    private fun file(g: GameEntry) = File(g.folder, "cloud.json")
    private fun read(g: GameEntry) = runCatching { JSONObject(file(g).readText()) }.getOrDefault(JSONObject())
    private fun write(g: GameEntry, how: JSONObject.() -> Unit) { file(g).apply { parentFile!!.mkdirs() }.writeText(read(g).apply(how).toString()) }

    fun possible(g: GameEntry) = g.origin != null && g.origin.store != StoreId.AMAZON && g.origin.store != StoreId.XBOX && g.origin.store != StoreId.EA
    fun on(g: GameEntry) = possible(g) && g.origin!!.options["cloud"] != "off"
    fun state(g: GameEntry): State? = if (!possible(g)) null else read(g).takeIf { !it.optBoolean("none") }?.let { State(it.optLong("at"), if (it.isNull("problem")) null else it.optString("problem").ifEmpty { null }, it.optBoolean("both")) }

    private fun ask(g: GameEntry, what: String): JSONObject {
        val r = Shelf.store(g.origin!!.store).ask(what, Launch.args(g).put("seen", read(g).opt("seen")), "saves") as JSONObject
        // A game without saves in the cloud is treated like one from no store.
        val none = r.optString("verdict") == "none"
        if (none != read(g).optBoolean("none")) write(g) { put("none", none) }
        if (none) return r
        if (what != "cloud_look" || r.optString("verdict") == "same") write(g) { put("seen", r.opt("seen")); put("at", System.currentTimeMillis()); put("both", false); remove("problem") }
        return r
    }

    fun down(g: GameEntry) { Saves.backUp(g, automatic = true); ask(g, "cloud_down") }
    fun up(g: GameEntry) { ask(g, "cloud_up") }

    /**
     * Brings both sides in step; [choose] gets the times of the newest saves here and there. Quiet
     * about what goes wrong, it is kept for the list of saves: a game starts without its cloud, too.
     */
    fun sync(g: GameEntry, choose: ((Long, Long) -> Side)?) {
        if (!on(g) || Shelf.store(g.origin!!.store).account == null) return
        try {
            val r = ask(g, "cloud_look")
            when (r.optString("verdict")) {
                "down" -> down(g)
                "up" -> up(g)
                "ask" -> if (choose == null) write(g) { put("both", true) } else when (choose(r.optLong("here"), r.optLong("there"))) { Side.HERE -> up(g); Side.CLOUD -> down(g); Side.NEITHER -> write(g) { put("both", true) } }
            }
        } catch (e: Exception) {
            android.util.Log.w("DirectGames", "cloud saves", e)
            write(g) { put("problem", (e as? StoreProblem)?.message ?: "No connection") }
        }
    }
}
