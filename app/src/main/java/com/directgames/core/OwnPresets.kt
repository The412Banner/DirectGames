package com.directgames.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One setting of a translator, in plain words. [usual]: what the translator does when nobody says. [names]: its values; without any it is on (1) or off (0). */
enum class Knob(val engine: Engine, val title: String, val id: String, val usual: String, /** Among the first, not under More. */ val first: Boolean, val what: String, val names: Map<String, String> = emptyMap()) {
    ORDER(Engine.FEX, "Strict memory order", "FEX_TSOENABLED", "1", true, "PC processors keep memory in a strict order, phones do not. Off is faster, but many games crash or hang."),
    VECTORS(Engine.FEX, "Strict order for vectors", "FEX_VECTORTSOENABLED", "0", true, "Also for the wide memory steps that graphics and sound code takes. Safer, but slower."),
    COPIES(Engine.FEX, "Strict order for copies", "FEX_MEMCPYSETTSOENABLED", "0", true, "Also while large pieces of memory are copied. Safer, but slower."),
    X87(Engine.FEX, "Fast x87 maths", "FEX_X87REDUCEDPRECISION", "0", true, "Old games calculate with 80 bits. On uses 64: much faster, but a few games then draw or move things wrong."),
    BLOCKS(Engine.FEX, "Large code blocks", "FEX_MULTIBLOCK", "1", true, "Translates more of the game at a time. Faster, but making the blocks can stutter."),
    HALF(Engine.FEX, "Half barriers", "FEX_HALFBARRIERTSOENABLED", "1", false, "A cheaper way to keep the order for memory at odd addresses. Faster, but a little less safe."),
    CHANGES(Engine.FEX, "Code that changes itself", "FEX_SMCCHECKS", "mtrack", false, "How the translator notices that a game has changed its own code. Copy protections need it.", linkedMapOf("mtrack" to "Usual", "full" to "Every time, slow", "none" to "Never, fastest")),
    HINTS(Engine.FEX, "Use the game's hints", "FEX_VOLATILEMETADATA", "1", false, "Newer 64-bit games say where the strict order is needed. Everywhere else it is left out, which is faster."),
    MONO(Engine.FEX, "Help for Unity games", "FEX_MONOHACKS", "1", false, "Handles what Unity's Mono does in a way of its own. Leave it on unless a Unity game crashes."),
    CLOCK(Engine.FEX, "Fine clock", "FEX_SMALLTSCSCALE", "1", false, "Makes the phone's clock look as fine as a PC's. Some games need it to run at the right speed."),
    HIDDEN(Engine.FEX, "Hide the emulator", "FEX_HIDEHYPERVISORBIT", "0", false, "The game does not see that its processor is not a real one. Only for games that have trouble with it."),
    SMALL(Engine.FEX, "Small code memory", "FEX_DISABLEL2CACHE", "1", false, "Keeps less translated code at hand. Saves memory, but can stutter."),
    GROWING(Engine.FEX, "Growing code memory", "FEX_DYNAMICL1CACHE", "1", false, "Starts small and grows when the game needs it. Saves memory, but can stutter."),

    BOX_ORDER(Engine.BOX64, "Strict memory order", "BOX64_DYNAREC_STRONGMEM", "0", true, "PC processors keep memory in a strict order, phones do not. Off is faster, but many games crash or hang.", linkedMapOf("0" to "Off", "1" to "Light", "2" to "Medium", "3" to "Full")),
    BOX_BLOCKS(Engine.BOX64, "Large code blocks", "BOX64_DYNAREC_BIGBLOCK", "2", true, "Translates more of the game at a time. Faster, but making the blocks can stutter.", linkedMapOf("0" to "Off", "1" to "Medium", "2" to "Large", "3" to "Largest")),
    FLAGS(Engine.BOX64, "Exact flags", "BOX64_DYNAREC_SAFEFLAGS", "1", true, "How exactly the processor's flags are kept from one part of the game to the next. More is safer, less is faster.", linkedMapOf("0" to "Off", "1" to "Usual", "2" to "Full")),
    ROUNDING(Engine.BOX64, "Fast rounding", "BOX64_DYNAREC_FASTROUND", "1", true, "Rounds numbers the phone's way. Faster, but a few games need it exact.", linkedMapOf("0" to "Off", "1" to "On", "2" to "Half")),
    NAN(Engine.BOX64, "Fast invalid numbers", "BOX64_DYNAREC_FASTNAN", "1", true, "Does not copy how a PC marks numbers that are none. Faster, and it seldom matters."),
    BOX_X87(Engine.BOX64, "Exact x87 maths", "BOX64_DYNAREC_X87DOUBLE", "0", false, "Old games calculate with 80 bits. Off uses 32 where it can, On always 64: closer to a PC, but slower.", linkedMapOf("0" to "Off", "1" to "On", "2" to "As the game asks")),
    FORWARD(Engine.BOX64, "Reach of code blocks", "BOX64_DYNAREC_FORWARD", "128", false, "How far ahead more code is taken into a block, in bytes. More can be faster and uses more memory.", linkedMapOf("0" to "Off", "128" to "128", "256" to "256", "512" to "512", "1024" to "1024")),
    // 2 does not work in Box64's form for 32-bit programs.
    RETURNS(Engine.BOX64, "Fast returns", "BOX64_DYNAREC_CALLRET", "1", false, "A shortcut when one part of the game calls another. Faster, but copy protections can fail."),
    WAIT(Engine.BOX64, "Wait for translated code", "BOX64_DYNAREC_WAIT", "1", false, "Off goes on slowly until a block is ready instead of waiting. Can help games that do very much at once."),
    LIGHT(Engine.BOX64, "Light barriers", "BOX64_DYNAREC_WEAKBARRIER", "1", false, "Makes the strict memory order cheaper. Faster, but a little less safe.", linkedMapOf("0" to "Off", "1" to "On", "2" to "Full")),
    KEEP(Engine.BOX64, "Keep changed code", "BOX64_DYNAREC_DIRTY", "0", false, "Goes on with translated code although something beside it has changed. Loads faster, but can crash.", linkedMapOf("0" to "Off", "1" to "On", "2" to "Full")),
    NATIVE(Engine.BOX64, "Phone's own flags", "BOX64_DYNAREC_NATIVEFLAGS", "1", false, "Leaves the flags to the phone's processor where that is possible. Faster."),
    AVX(Engine.BOX64, "AVX commands", "BOX64_AVX", "2", false, "Newer processor commands the game sees. Some games need them, others are faster without.", linkedMapOf("0" to "Off", "1" to "AVX", "2" to "AVX2")),
    PLAYER(Engine.BOX64, "Help for Unity games", "BOX64_UNITYPLAYER", "1", false, "Takes safer settings when it sees that a game is made with Unity."),
    LOW(Engine.BOX64, "Low addresses", "BOX64_MMAP32", "1", false, "Keeps memory where 32-bit code reaches it directly. Faster for 32-bit games.");

    fun of(environment: Map<String, String>) = environment[id] ?: usual

    companion object { fun of(e: Engine) = entries.filter { it.engine == e } }
}

/** The user's own presets: copies of ours, changed. All games share them. */
object OwnPresets {
    /** [from]: the one of ours it began as. */
    class Own(id: String, title: String, environment: Map<String, String>, val engine: Engine, val from: String) : Preset(id, title, environment)

    private const val START = "own-"
    private val file get() = File(Paths.files, "presets.json")
    private var kept: List<Own>? = null

    @Synchronized fun all(): List<Own> = kept ?: runCatching { read(file.readText()) }.getOrDefault(emptyList()).also { kept = it }
    fun of(e: Engine) = all().filter { it.engine == e }

    /** A new one beside [from]; nothing is kept yet. */
    fun begin(e: Engine, from: Preset, title: String) = Own(START + java.util.UUID.randomUUID().toString().take(8), title, from.environment, e, (from as? Own)?.from ?: from.id)

    @Synchronized fun keep(p: Own) = write(all().let { l -> if (l.any { it.id == p.id }) l.map { if (it.id == p.id) p else it } else l + p })
    /** Games that used it go back to the general choice (Presets.pick). */
    @Synchronized fun drop(id: String) = write(all().filter { it.id != id })

    private fun write(l: List<Own>) {
        // Beside the old file first: the app may be ended at any moment.
        val next = File(file.path + ".new")
        next.writeText(text(l)); check(next.renameTo(file))
        kept = l
    }

    internal fun text(l: List<Own>): String = JSONArray(l.map { JSONObject().put("id", it.id).put("title", it.title).put("engine", it.engine.name).put("from", it.from).put("values", JSONObject(it.environment)) }).toString()

    internal fun read(text: String): List<Own> = JSONArray(text).let { a -> (0 until a.length()).mapNotNull { i ->
        val o = a.getJSONObject(i)
        val e = Engine.entries.firstOrNull { it.name == o.optString("engine") } ?: return@mapNotNull null
        val v = o.optJSONObject("values") ?: return@mapNotNull null
        // Only what belongs to the translator, whatever stands in the file.
        val values = v.keys().asSequence().filter { it.startsWith(e.name + "_") }.associateWith { v.getString(it) }
        Own(o.getString("id"), o.getString("title"), values, e, o.optString("from")).takeIf { it.id.startsWith(START) }
    } }

    /** What tells translated code made with this preset from other code: changed values, other code. */
    fun mark(p: Preset): String = if (p !is Own) p.id.lowercase() else "${p.id}-${short(p.environment)}"
    fun short(values: Map<String, String>) = java.security.MessageDigest.getInstance("SHA-256").digest(values.toSortedMap().toString().toByteArray()).take(4).joinToString("") { "%02x".format(it) }

    /** What the log tells about it. */
    fun says(p: Preset) = if (p !is Own) p.title else "${p.title} (own, from ${p.from}: ${Presets.all(p.engine).firstOrNull { it.id == p.from }.let { o -> p.environment.filter { (k, v) -> o?.environment?.get(k) != v } }.entries.joinToString(" ").ifEmpty { "unchanged" }})"
}
