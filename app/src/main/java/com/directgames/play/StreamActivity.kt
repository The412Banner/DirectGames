package com.directgames.play

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import com.directgames.core.GameEntry
import com.directgames.core.Handling
import com.directgames.core.Library
import com.directgames.core.Paths
import com.directgames.core.Words
import com.directgames.stores.Engine
import com.directgames.stores.Origin
import com.directgames.stores.Shelf
import com.directgames.stores.Stopped
import com.directgames.stores.StoreId
import com.directgames.ui.StreamOverlay
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A game that runs on one of Microsoft's consoles, full on this screen. */
class StreamActivity : ComponentActivity(), Stream.Told {
    companion object {
        /** So long it goes on while another app is in front; the console itself gives up not much later. */
        private const val AWAY = 3 * 60_000L

        /** [app]: which of the store's products is streamed, a game's edition for the console. */
        fun open(c: Context, game: GameEntry, app: String) = c.startActivity(Intent(c, StreamActivity::class.java).putExtra("game", game.id).putExtra("name", game.name).putExtra("app", app))
    }

    lateinit var game: GameEntry; private set
    /** What is being done until the game is there, and how far. */
    var step by mutableStateOf(""); private set
    var progress by mutableFloatStateOf(0f); private set
    var problem by mutableStateOf<String?>(null); private set
    var playing by mutableStateOf(false); private set
    /** The connection falters. */
    var falters by mutableStateOf<String?>(null); private set
    var facts by mutableStateOf(""); private set
    var menu by mutableStateOf(false)
    /** See [GameActivity]. */
    var selected = false
    var lost by mutableIntStateOf(0); private set

    private class Picture(c: Context) : SurfaceView(c) {
        var shape = 16f / 9
            set(v) { if (field != v) { field = v; requestLayout() } }
        override fun onMeasure(w: Int, h: Int) {
            val (most, high) = MeasureSpec.getSize(w) to MeasureSpec.getSize(h)
            val width = minOf(most, (high * shape).toInt())
            setMeasuredDimension(width, if (width < most) high else minOf(high, (width / shape).toInt()))
        }
    }

    private lateinit var view: Picture
    private lateinit var buttons: OnScreen
    private lateinit var cover: ComposeView
    private val ui = Handler(Looper.getMainLooper())
    private val store get() = Shelf.store(StoreId.XBOX)
    private val alive = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var stream: Stream? = null
    private var pads: Pads? = null
    @Volatile private var ending = false
    /** Goes up with each try, so that an earlier one has no say any more. */
    @Volatile private var turn = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val id = intent.getStringExtra("game"); val app = intent.getStringExtra("app")
        if (id == null || app == null) { finish(); return }
        val here = Library.load().firstOrNull { it.id == id }
        game = here ?: GameEntry(id, intent.getStringExtra("name") ?: "", "", origin = Origin(StoreId.XBOX, app))
        Handling.now = Handling.of(here)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        view = Picture(this).apply {
            isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { stream?.screen(h.surface) }
                override fun surfaceDestroyed(h: SurfaceHolder) { stream?.screen(null) }
            })
        }
        buttons = OnScreen(this, { s -> if (inGame) pads?.screen(s) }, Touch({ _, _, _, _ -> }, { _, _ -> }) {}, { true }) { open() }
        // Keys and a mouse are nothing for a console.
        buttons.layout = Layout.of(here?.layout).takeIf { it.pad } ?: Layout.of(Layout.PAD)
        buttons.visibility = View.GONE
        cover = ComposeView(this).apply { setContent { StreamOverlay(this@StreamActivity) } }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(view, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, android.view.Gravity.CENTER))
            addView(buttons, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })
        startForegroundService(Intent(this, PlayService::class.java).putExtra("name", game.name).putExtra("stream", true))
        alive.scheduleWithFixedDelay({ if (playing && !ending) runCatching { store.ask("stream_alive") } }, 30, 30, TimeUnit.SECONDS)
        ui.post(tick)
        begin()
    }

    private val tick = object : Runnable {
        override fun run() {
            showButtons()
            if (menu) stream?.facts { f -> ui.post { facts = f } }
            ui.postDelayed(this, 1000)
        }
    }

    fun begin() {
        val now = ++turn
        problem = null; playing = false; falters = null; step = ""; progress = 0f
        val app = intent.getStringExtra("app")!!
        thread(name = "stream") {
            Engine.watch("stream", object : Engine.Watcher {
                override fun at(done: Long, total: Long) { ui.post { progress = if (total > 0) done.toFloat() / total else 0f } }
                override fun says(what: String?) { ui.post { step = what ?: ""; progress = 0f } }
            })
            var s: Stream? = null
            try {
                Shelf.open()
                val library = File(store.ask("stream_library", JSONObject().put("parts", File(Paths.files, "stores/parts").apply { mkdirs() }.path), "stream") as String)
                val l = Words.locale.let { if (it.country.isNotEmpty()) it else android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLocale(it)).toLocale() }
                store.ask("stream_start", JSONObject().put("app", app).put("title", game.name).put("language", "${l.language}-${l.country}").put("minutes", TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000), "stream")
                if (ending || now != turn) throw Stopped()
                ui.post { step = "Connecting…" }
                s = Stream(applicationContext, this)
                stream = s
                ui.post {
                    if (view.holder.surface?.isValid == true) s.screen(view.holder.surface)
                    pads?.close()
                    pads = Pads(this, s).apply { connect() }
                }
                s.connect(library) { what, args -> store.ask(what, args, "stream") }
            } catch (e: Throwable) {
                android.util.Log.w("DirectGames", "stream of ${game.name}", e)
                if (stream === s) stream = null
                s?.close()
                runCatching { store.ask("stream_stop") }
                if (!ending && now == turn) ui.post { step = ""; problem = if (e is java.io.IOException && e !is Stopped) e.message else "The connection could not be made" }
            } finally { Engine.watch("stream", null) }
        }
    }

    override fun size(width: Int, height: Int) { if (width > 0 && height > 0) ui.post { view.shape = width.toFloat() / height } }
    override fun rumble(n: Int, strong: Int, weak: Int, ms: Int) { ui.post { if (inGame) pads?.vibrate(n, strong, weak, ms) } }
    override fun state(problem: String?, over: Boolean) {
        ui.post {
            when {
                ending || this.problem != null -> {}
                over -> stop(problem)
                else -> { falters = problem; if (problem == null) { playing = true; step = "" } }
            }
        }
    }

    /** Lets go of the console; [why] is said to the user. */
    private fun stop(why: String?) {
        menu = false; playing = false; problem = why
        val s = stream
        stream = null
        thread(name = "stream-end") { s?.close(); runCatching { store.ask("stream_stop") } }
    }

    fun quit() { if (ending) return; ending = true; Engine.halt("stream"); stop(null); finish() }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        alive.shutdownNow()
        if (::game.isInitialized) { if (!ending) { ending = true; Engine.halt("stream"); stop(null) }; pads?.close(); stopService(Intent(this, PlayService::class.java)) }
        super.onDestroy()
    }

    // ---- away

    private val left = Runnable { if (playing) stop("The game was ended because the app was not in front") }
    override fun onStop() { super.onStop(); pads?.release(); stream?.mute(true); ui.postDelayed(left, AWAY) }
    override fun onStart() { super.onStart(); ui.removeCallbacks(left); stream?.mute(false) }
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) window.whole() }

    // ---- input

    private val inGame get() = playing && !menu && problem == null

    fun open() { buttons.release(); pads?.release(); menu = true }
    fun close() { menu = false }
    /** The console's own menu. */
    fun guide() { close(); stream?.guide() }

    private fun showButtons() {
        val want = inGame && when (Handling.now.touchButtons) { "on" -> true; "off" -> false; else -> InputDevice.getDeviceIds().none { Pads.isPad(InputDevice.getDevice(it)) } }
        if (want == (buttons.visibility == View.VISIBLE)) return
        if (!want) { buttons.release(); pads?.screen(null) }
        buttons.visibility = if (want) View.VISIBLE else View.GONE
    }
    fun redrawButtons() = buttons.build()

    /** Like [GameActivity.menuInFront]. */
    fun menuInFront(open: Boolean) {
        view.isFocusable = !open; view.isFocusableInTouchMode = !open
        if (open) cover.requestFocus() else { selected = false; view.requestFocus() }
        showButtons()
    }

    private var select = false
    private var start = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) select = down
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_START) start = down
        if (inGame && select && start) { select = false; start = false; open(); return true }
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) { if (!down) { if (inGame) open() else if (menu) close() }; return true }
        if (!inGame) {
            if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                if (!down) { if (menu) { if (picks.open != null) picks.open = null else close() } else quit() }
                return true
            }
            if (!selected && Pads.isPad(e.device)) { if (down && e.repeatCount == 0) { cover.requestFocus(); lost++ }; return true }
            return super.dispatchKeyEvent(e)
        }
        if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (!down) open(); return true }
        if (Pads.isPad(e.device) && (e.repeatCount > 0 || pads?.key(e) == true)) return true
        return super.dispatchKeyEvent(e)
    }

    val picks = com.directgames.ui.Picks()

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (inGame && e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) return pads?.motion(e) ?: true
        return super.dispatchGenericMotionEvent(e)
    }
}
