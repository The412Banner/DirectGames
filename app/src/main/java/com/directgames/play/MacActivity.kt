package com.directgames.play

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.K1rAQu.Machlator.MacBundles
import com.K1rAQu.Machlator.SteamOffline
import com.directgames.core.GameEntry
import com.directgames.core.Library
import com.directgames.core.Logs
import com.directgames.core.Mac
import com.directgames.core.Paths
import com.directgames.core.Saves
import com.directgames.core.Settings
import com.directgames.stores.CloudSaves
import com.directgames.stores.Launch
import com.directgames.stores.MacSteam
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import com.directgames.ui.MacDoor
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Before and after a Mac game: its parts, its saves, its log. The game itself runs in [MacScreen], a process of its
 * own, because its engine can start only once in one. This screen waits below, and Android brings it back even
 * when it had to end the app meanwhile.
 */
class MacActivity : ComponentActivity() {
    companion object {
        fun open(c: Context, game: GameEntry) = c.startActivity(Intent(c, MacActivity::class.java).putExtra("game", game.id))
        private const val PLAYING = "playing"
        private const val BEGAN = "began"
        private const val LOG = "log"
        private const val CLOSING = "Closing the game"
    }

    lateinit var game: GameEntry; private set
    var step by mutableStateOf(""); private set
    var progress by mutableFloatStateOf(0f); private set
    var problem by mutableStateOf<String?>(null); private set
    var question by mutableStateOf<GameActivity.Question?>(null); private set
    fun answer(s: CloudSaves.Side) { question?.answer?.complete(s); question = null }
    var selected = false
    var lost by mutableIntStateOf(0); private set
    val logged get() = log != null

    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var ending = false
    private var playing = false
    private var began = 0L
    private var log: String? = null
    private val back = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { returned() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        game = Library.load().firstOrNull { it.id == intent.getStringExtra("game") } ?: run { finish(); return }
        com.directgames.core.Move.screens[this] = game.id
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        setContent { MacDoor(this) }
        if (state?.getBoolean(PLAYING) == true) { playing = true; began = state.getLong(BEGAN); log = state.getString(LOG); step = CLOSING }
        else thread(name = "mac") { prepare() }
    }

    override fun onDestroy() { com.directgames.core.Move.screens -= this; super.onDestroy() }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean(PLAYING, playing); out.putLong(BEGAN, began); out.putString(LOG, log)
    }

    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) window.whole() }

    private fun say(what: String, f: Float = 0f) = ui.post { step = what; progress = f }

    private fun prepare() {
        try {
            if (!Mac.supported) throw IOException("Mac games need Android 12")
            val app = Mac.bundle(File(game.exe)) ?: throw IOException("The game's files are missing")
            val b = MacBundles.inspect(app) ?: throw IOException("The game's files are missing")
            Mac.problem(b)?.let { throw IOException(it) }
            if (!Mac.ready) { say("Mac support"); Mac.install(this) { f -> ui.post { progress = f } } }
            // Android may have started the app just for this.
            Shelf.open()
            Saves.giveBack(game)
            saves(true)
            val size = com.directgames.core.Runner.size(game).split('x').map { it.toInt() }
            runCatching { com.directgames.core.MacFixes.fit(b.bundleId, Mac.home(game), size[0] to size[1], File(Mac.data(game), "fitted.txt")) }.onFailure { android.util.Log.w("DirectGames", "fit", it) }
            val args = signIn()
            val steam = steam()
            val player = if (steam) 0L else SteamOffline.steamId(Mac.data(game).apply { mkdirs() }, me())
            if (ending) return
            val run = Logs.begin(this, game, "A Mac game\nBundle: ${app.path}\nIdentifier: ${b.bundleId}, version ${b.version}\nEngine: ${b.engine.ifEmpty { "unknown" }}, processors ${b.arch.describe()}${if (Mac.intel(b)) ", translated" else ""}\nMachlator ${Mac.VERSION.take(7)}\nDriver: ${com.directgames.core.Components.chosen(com.directgames.core.PartType.DRIVER, game.parts[com.directgames.core.PartType.DRIVER])?.name ?: com.directgames.core.Components.PHONE_DRIVER}\nSize: ${com.directgames.core.Runner.size(game)}\nSteam: ${if (!MacSteam.on(game)) "not used" else if (steam) "online" else note ?: "offline"}\n")
            val file = run.dir?.let { File(it, "engine.log") } ?: File(Paths.run, "engine.log")
            Mac.begin()
            ui.post {
                if (ending) return@post
                playing = true; began = run.began; log = run.dir?.path; step = ""
                back.launch(Intent(this, MacScreen::class.java).putExtra("game", game.id).putExtra("log", file.path).putExtra("args", args.toTypedArray()).putExtra("steam", steam).putExtra("player", player))
            }
            Library.change(game.id) { it.copy(lastPlayed = run.began) }
        } catch (e: Exception) {
            android.util.Log.w("DirectGames", "mac", e)
            val said = e.message?.takeIf { e is IOException && e !is java.nio.file.FileSystemException } ?: "The game did not start"
            ui.post { if (!ending) { step = ""; problem = said } }
        }
    }

    /** Whether Steam's client is there for the game. Without it a game starts as it does with Steam offline. */
    private fun steam(): Boolean {
        if (!MacSteam.on(game) || StoreId.STEAM !in Shelf.accounts || !Launch.online(this)) return false
        say("Starting Steam")
        val r = runCatching { MacSteam.start(this, game, { ending }) { f -> ui.post { progress = f } } }.onFailure { android.util.Log.w("DirectGames", "mac steam", it); note = it.message; MacSteam.end(this) }
        say("")
        return r.isSuccess
    }
    /** Games without Steam's client name their saves after the player as well. */
    private fun me(): Long? = if (game.origin?.store != StoreId.STEAM || StoreId.STEAM !in Shelf.accounts) null
        else runCatching { (Shelf.store(StoreId.STEAM).ask("launch") as JSONObject).optString("id").toLongOrNull()?.takeIf { it > 0 } }.getOrNull()

    /** Why Steam was not there, for the log. */
    private var note: String? = null

    /** Epic's games are told at their start who plays. Without it they start all the same. */
    private fun signIn(): List<String> {
        if (game.origin?.store != StoreId.EPIC || game.origin?.options?.get("eos") == "off" || !Launch.online(this)) return emptyList()
        return runCatching { (Shelf.store(StoreId.EPIC).ask("prepare", Launch.args(game), "start") as JSONObject).optJSONArray("arguments").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) } } }
            .onFailure { android.util.Log.w("DirectGames", "epic", it) }.getOrDefault(emptyList())
    }

    private fun saves(choose: Boolean) {
        if (!CloudSaves.on(game) || !Launch.online(this)) return
        say("Syncing saves with ${CloudSaves.keeper(game).title}")
        CloudSaves.sync(game, if (choose) { h, t -> val q = GameActivity.Question(h, t); ui.post { question = q }; q.answer.get() } else null)
        say("")
    }

    /** The game is over, whatever way: by itself, by the user, or because Android wanted its memory. */
    private fun returned() {
        if (!playing) return
        playing = false
        Settings.reload()
        step = CLOSING
        val said = Mac.end()
        thread(name = "mac-end") {
            val end = said ?: Mac.left(this, began)
            game = Library.load().firstOrNull { it.id == game.id } ?: game
            Shelf.open()
            val dir = log?.let { File(it) }
            if (MacSteam.on(game)) { MacSteam.end(this); dir?.let(MacSteam::addLog) }
            val why = end?.why ?: "it was ended from outside, or it crashed"
            if (dir != null) runCatching { Logs.end(this, Logs.Run(File(dir, "engine.log"), File(dir, "screen.log"), dir, began), game, end?.frames ?: 0, why) }.onFailure { android.util.Log.w("DirectGames", "logs", it) }
            val shown = end == null || end.frames > 0
            if (shown) saves(false)
            if (shown && Settings.autoBackup) { say("Backing up saves"); runCatching { Saves.backUp(game, automatic = true) }.onFailure { android.util.Log.w("DirectGames", "backup", it) } }
            ui.post {
                val wrong = end?.problem ?: if (end == null) "The game has crashed" else null
                if (wrong == null) finish() else { step = ""; problem = wrong }
            }
        }
    }

    fun shareLogs() {
        val dir = log?.let { File(it).parentFile } ?: return
        thread(name = "logs") { runCatching { Logs.pack(this, dir) }.onSuccess { f -> ui.post { Logs.share(this, f) } } }
    }

    fun quit() { ending = true; answer(CloudSaves.Side.NEITHER); finish() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            if (e.action == KeyEvent.ACTION_UP && step != CLOSING) { if (question != null) answer(CloudSaves.Side.NEITHER) else quit() }
            return true
        }
        if (!selected && Pads.isPad(e.device)) { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) lost++; return true }
        return super.dispatchKeyEvent(e)
    }
}
