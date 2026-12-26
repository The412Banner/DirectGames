package com.directgames.play

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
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
import com.directgames.core.Components
import com.directgames.core.GameEntry
import com.directgames.core.Handling
import com.directgames.core.Hdr
import com.directgames.core.Library
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Pace
import com.directgames.core.PartType
import com.directgames.core.Paths
import com.directgames.core.Phone
import com.directgames.core.Settings
import com.directgames.core.Words
import com.directgames.stores.Engine
import com.directgames.stores.Origin
import com.directgames.stores.Shelf
import com.directgames.stores.Stopped
import com.directgames.stores.StoreId
import com.directgames.ui.LineMemory
import com.directgames.ui.ListPlace
import com.directgames.ui.StreamOverlay
import com.directgames.ui.Toast
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A game that runs on one of Microsoft's consoles, full on this screen. */
class StreamActivity : ComponentActivity(), Stream.Told {
    companion object {
        /** So long it goes on while another app is in front; the console itself gives up not much later. */
        private const val AWAY = 3 * 60_000L
        private val SOCKET get() = Paths.name + ".stream"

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
    /** The picture's size, how many come, and the way there and back. */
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

    val lines = List(5) { t -> LineMemory(Settings.menuLine(t)) }
    val places = List(5) { ListPlace() }

    private lateinit var view: Picture
    private lateinit var hud: Hud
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
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) = synchronized(way) { surface = h.surface; if (lens != null) Screen.surface(h.surface, width, height) else stream?.screen(h.surface); Unit }
                override fun surfaceDestroyed(h: SurfaceHolder) = synchronized(way) { surface = null; if (lens != null) Screen.surface(null, 0, 0) else stream?.screen(null); Unit }
            })
        }
        buttons = OnScreen(this, { s -> if (inGame) pads?.screen(s) }, Touch({ _, _, _, _ -> }, { _, _ -> }) {}, { true }) { open() }
        // Keys and a mouse are nothing for a console.
        buttons.layout = Layout.of(here?.layout).takeIf { it.pad } ?: Layout.of(Layout.PAD)
        buttons.visibility = View.GONE
        cover = ComposeView(this).apply { setContent { StreamOverlay(this@StreamActivity) } }
        hud = Hud(this, Phone.current.shortName, "", Settings.hudPlace) { x, y -> Settings.hudPlace = x to y }
        hud.holder.visibility = View.GONE
        val now = display?.mode
        modes = display?.supportedModes.orEmpty().filter { it.physicalWidth == now?.physicalWidth && it.physicalHeight == now.physicalHeight }
        getSystemService(DisplayManager::class.java).registerDisplayListener(watcher, ui)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(view, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, android.view.Gravity.CENTER))
            addView(buttons, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(hud.holder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })
        startForegroundService(Intent(this, PlayService::class.java).putExtra("name", game.name).putExtra("stream", true))
        alive.scheduleWithFixedDelay({ if (playing && !ending) runCatching { store.ask("stream_alive") } }, 30, 30, TimeUnit.SECONDS)
        ui.post(tick)
        begin()
    }

    private val tick = object : Runnable {
        private var round = 0
        override fun run() {
            showButtons()
            val s = stream
            val shown = playing && problem == null
            hud.holder.visibility = if (shown) View.VISIBLE else View.GONE
            if (s != null && shown && (menu || hudSize != Hud.OFF)) {
                val (w, h) = size
                val came = s.times.stats(width = w, height = h)
                if (came.fps > 1) fps = maxOf(came.fps, fps)
                val seen = if (working) Screen.stats() else came
                hud.read(if (seen.frames > 0) seen else came)
                if (round++ % 4 == 0) s.delay { ms -> ui.post { delay = ms } }
                facts = listOfNotNull("$w × $h".takeIf { w > 0 }, "${came.fps.roundToInt()} FPS", "$delay ms".takeIf { delay > 0 }).joinToString(" · ")
                val label = "Xbox" + (if (seen.made) " + ${Look.MADE[look.made]}" else "") + if (delay > 0) " · $delay ms" else ""
                if (label != told) { told = label; hud.engine(label) }
            }
            ui.postDelayed(this, 250)
        }
    }
    private var told = ""
    private var delay = 0
    /** The most pictures a second that came. */
    private var fps = 0f

    // ---- the HUD, and what is done with the picture

    var hudSize by mutableStateOf(Settings.hud); private set
    fun chooseHud(size: String) { hudSize = size; Settings.hud = size; hud.apply() }
    fun redrawHud() = hud.apply()

    /** The same for all streams. */
    var look by mutableStateOf(Settings.streamLook); private set
    var adding by mutableStateOf(false); private set
    private var modes = emptyList<Display.Mode>()
    /** How often the pictures can be multiplied on this display. A stream at 30 leaves more room than one at 60. */
    val multipliers: List<Int> get() {
        val comes = if (fps in 1f..45f) 30 else 60
        return listOf(2, 3, 4).filter { it * comes <= (modes.maxOfOrNull { m -> m.refreshRate } ?: 60f) * 1.03f }.ifEmpty { listOf(2) }
    }

    fun look(l: Look) { look = l; Settings.streamLook = l; route() }

    /** See [GameActivity.lossless]. */
    fun lossless(file: File, then: (String?) -> Unit) {
        adding = true
        thread(name = "lossless") { val wrong = Lossless.add(file); ui.post { adding = false; then(wrong); if (wrong == null) route() } }
    }

    /**
     * The decoder draws straight onto the screen, which is the quickest. While something is to be done with
     * the pictures it draws into [lens] instead, and native/dgscreen takes them like those of a game.
     * All of that is guarded by [way].
     */
    private val way = Any()
    private var surface: Surface? = null
    private var lens: Surface? = null
    @Volatile private var working = false
    @Volatile private var size = 0 to 0
    private val worker = Executors.newSingleThreadExecutor()

    private fun attach(s: Stream) = synchronized(way) { s.screen(lens ?: surface?.takeIf { it.isValid }) }

    private fun route() {
        val l = look
        val shown = if (l.making) (if (fps in 1f..45f) 30 else 60) * l.times else 0
        val rates = modes.map { it.refreshRate }
        val want = if (shown > 0) modes.firstOrNull { it.refreshRate == Pace.refresh(shown, rates) }?.modeId ?: 0 else 0
        if (window.attributes.preferredDisplayModeId != want) window.attributes = window.attributes.apply { preferredDisplayModeId = want }
        val hz = display?.refreshRate ?: 60f
        val (w, h) = view.width to view.height
        runCatching { worker.execute { synchronized(way) {
            val s = stream
            if (l.idle || s == null || ending || !playing) { straight(); return@synchronized }
            if (lens == null) {
                val (sw, sh) = size.takeIf { it.first > 0 } ?: (1920 to 1080)
                lens = if (Screen.start(SOCKET, sw, sh, hz, Hdr.nits(this))) Screen.video(SOCKET, sw, sh) else null
                if (lens == null) { Screen.stop(); ui.post { Toast.makeText(this, "That did not work", Toast.LENGTH_LONG).show() }; return@synchronized }
                surface?.let { Screen.surface(it, w, h) }
                working = true
            }
            Screen.refresh(hz, shown.toFloat())
            val shaders = if (l.made == Look.LSFG) runCatching { Lossless.ready() }.getOrNull() else null
            Screen.look(l.values(if (l.made == Look.LSFG && shaders == null) 0 else l.made), shaders?.path, Components.chosen(PartType.DRIVER, null)?.let { Components.driverFile(it.dir) }?.path)
            s.screen(lens)
        } } }
    }

    /** Back to the quick way. */
    private fun straight() {
        val old = lens ?: return
        stream?.screen(surface?.takeIf { it.isValid })
        lens = null; working = false
        Screen.endVideo(); Screen.stop()
        old.release()
    }

    private val watcher = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (working) this@StreamActivity.display?.takeIf { it.displayId == id }?.let { Screen.refresh(it.refreshRate, if (look.making) 60f * look.times else 0f) } }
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
                    attach(s)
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

    override fun size(width: Int, height: Int) { if (width > 0 && height > 0) { size = width to height; ui.post { view.shape = width.toFloat() / height } } }
    override fun rumble(n: Int, strong: Int, weak: Int, ms: Int) { ui.post { if (inGame) pads?.vibrate(n, strong, weak, ms) } }
    override fun state(problem: String?, over: Boolean) {
        ui.post {
            when {
                ending || this.problem != null -> {}
                over -> stop(problem)
                else -> { falters = problem; if (problem == null) began() }
            }
        }
    }

    private fun began() {
        if (playing) return
        playing = true; step = ""
        // From now on it stands with the installed games.
        Settings.streams = Settings.streams + (game.id to System.currentTimeMillis())
        route()
    }

    /** Lets go of the console; [why] is said to the user. */
    private fun stop(why: String?) {
        menu = false; playing = false; problem = why
        val s = stream
        stream = null
        thread(name = "stream-end") {
            s?.close()
            synchronized(way) { straight() }
            runCatching { store.ask("stream_stop") }
        }
    }

    fun quit() { if (ending) return; ending = true; Engine.halt("stream"); stop(null); finish() }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        alive.shutdownNow(); worker.shutdown()
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(watcher)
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
