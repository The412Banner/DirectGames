package com.directgames.play

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.directgames.ui.LimitQuick
import com.directgames.ui.LookQuicks
import com.directgames.ui.MacMenu
import com.directgames.ui.Numbers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.K1rAQu.Machlator.MacBundles
import com.K1rAQu.Machlator.MachlatorJni
import com.K1rAQu.Machlator.Rumble
import com.K1rAQu.Machlator.SteamOffline
import com.K1rAQu.Machlator.TextPrompts
import com.K1rAQu.Machlator.UiForms
import com.directgames.core.Components
import com.directgames.core.Cores
import com.directgames.core.GameEntry
import com.directgames.core.Handling
import com.directgames.core.Hdr
import com.directgames.core.Library
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Mac
import com.directgames.core.MacFixes
import com.directgames.core.Pace
import com.directgames.core.PartType
import com.directgames.core.Paths
import com.directgames.core.Phone
import com.directgames.core.Runner
import com.directgames.core.Settings
import com.directgames.stores.MacSteam
import com.directgames.ui.LineMemory
import com.directgames.ui.ListPlace
import com.directgames.ui.MacOverlay
import com.directgames.ui.Picks
import java.io.File
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A Mac game, in a process of its own that ends with it (AndroidManifest: ":mac"). What comes before and after is in [MacActivity]. */
class MacScreen : PlayScreen() {
    companion object {
        /** So long a game may take to save and end by itself. */
        private const val PATIENCE = 6_000L
        /** Of 100 ms each: half a minute, longer than an intro of another size is likely to last. */
        private const val LARGER = 300
        private val SOCKET get() = Paths.name + ".mac"
    }

    var game by mutableStateOf<GameEntry?>(null); private set
    /** Until its first picture. */
    var loading by mutableStateOf(true); private set
    var progress by mutableFloatStateOf(0f); private set
    var leaving by mutableStateOf(false); private set
    override var menu by mutableStateOf(false)
    override val picks = Picks()
    override val lines = List(5) { t -> LineMemory(Settings.menuLine(t)) }
    override val places = List(5) { ListPlace() }
    var hudSize by mutableStateOf(Settings.hud); private set
    var limit by mutableIntStateOf(0); private set
    override var selected = false
    override var lost by mutableIntStateOf(0); private set

    /** A window of the game's own is open; it lies where the keys are. */
    var asks by mutableStateOf(false); private set
    /** The game wants a line of text. */
    var asked by mutableStateOf<TextPrompts.Ask?>(null); private set
    /** The buttons are being changed. */
    var editor by mutableStateOf<LayoutEditor?>(null); private set

    private lateinit var view: GameView
    private lateinit var buttons: OnScreen
    private lateinit var arrow: Arrow
    private lateinit var input: MacInput
    private lateinit var pad: MacPad
    private var pads: Pads? = null
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    /** The size the game draws at. */
    private var points = 1280 to 720
    @Volatile private var started = false
    /** The engine is gone; nothing of it may be asked any more. */
    @Volatile private var over = false
    @Volatile private var loaded = false
    private val alive get() = loaded && !over
    @Volatile private var frames = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Made here, before anything draws: made by two threads at once, it ended the first drawing with an error.
        com.directgames.stores.Shelf.pictures
        // Made anew by Android after the process had gone: there is no game to come back to.
        val entry = Library.load().firstOrNull { it.id == intent.getStringExtra("game") }
        if (entry == null || state != null) { finish(); return }
        game = entry
        Handling.now = Handling.of(entry)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        points = Runner.size(entry).split('x').map { it.toInt() }.let { it[0] to it[1] }
        view = GameView(this).apply {
            isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
            pointerIcon = PointerIcon.getSystemIcon(this@MacScreen, PointerIcon.TYPE_NULL)
            holder.setFixedSize(points.first, points.second)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) = synchronized(way) { surface = h.surface; if (!started) begin(entry, h.surface) else show() }
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) = synchronized(way) { surface = h.surface }
                override fun surfaceDestroyed(h: SurfaceHolder) = synchronized(way) { surface = null; if (lens == null && alive) MachlatorJni.nativeSurfaceLost(); Unit }
            })
            setOnTouchListener { _, e -> touch(e); true }
            setOnGenericMotionListener { _, e -> mouse(e) }
            setOnCapturedPointerListener { _, e -> captured(e); true }
        }
        glass = SurfaceView(this).apply {
            visibility = View.GONE
            setZOrderMediaOverlay(true)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                    val waits = synchronized(way) { pane = Pane(h.surface, width, height); if (lens != null) Screen.surface(h.surface, width, height); lens == null }
                    if (waits) route()
                }
                override fun surfaceDestroyed(h: SurfaceHolder) = synchronized(way) { pane = null; if (lens != null) Screen.surface(null, 0, 0) }
            })
        }
        arrow = Arrow(this)
        input = MacInput({ view.width to view.height }, points) { x, y -> arrow.at(view.x + x * view.width, view.y + y * view.height) }
        Inputs.taker = input
        pad = MacPad(input, { arrow.used = true }) { r, ms -> ui.postDelayed(r, ms) }
        buttons = OnScreen(this, { s -> if (inGame && buttons.layout.pad) pads?.screen(s) }, finger, { locked || Handling.now.touchpad || !buttons.layout.pad }, { keyboard() }) { open() }
        buttons.layout = Layout.of(entry.layout)
        buttons.visibility = View.GONE
        val counter = Hud(this, Phone.current.shortName, "Mac", entry.hudPlace ?: Settings.hudPlace) { x, y -> Settings.hudPlace = x to y; keep { it.copy(hudPlace = x to y) } }
        counter.holder.visibility = View.GONE; hud = counter
        getSystemService(DisplayManager::class.java).registerDisplayListener(watcher, ui)
        lay(FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, android.view.Gravity.CENTER))
            addView(glass, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, android.view.Gravity.CENTER))
            addView(arrow, FrameLayout.LayoutParams(arrow.side, arrow.side))
            addView(buttons, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(counter.holder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) fit(r - l, b - t) }
        }, listOf(UiForms.host(this) { on -> asks = on; if (on) { menu = false; release() }; showButtons() })) { MacOverlay(this) }
        modes = readModes()
        limit = entry.limit ?: Settings.limit
        runCatching { startForegroundService(Intent(this, MacService::class.java).putExtra("name", entry.name)) }
        pace()
        ui.post(tick)
    }

    /** The picture's shape: whole, stretched, or filling the display with its edges cut off. */
    private fun fit(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val (pw, ph) = points
        val (a, b) = w.toFloat() / pw to h.toFloat() / ph
        val k = when (game?.shape) { 1 -> null; 2 -> maxOf(a, b); else -> minOf(a, b) }
        val own = GameEntry.ratio(game?.shape)
        val to = if (own != null) { if (w > h * own) (h * own).roundToInt() to h else w to (w / own).roundToInt() } else if (k == null) w to h else (pw * k).roundToInt() to (ph * k).roundToInt()
        for (v in listOf(view, glass)) v.layoutParams = v.layoutParams.apply { width = to.first; height = to.second }
        view.post { if (view.width > 0) input.place() }
    }
    /** See [GameActivity.size]. */
    fun size(v: String?) { keep { it.copy(size = v) }; com.directgames.ui.Toast.makeText(this, "Counts from the next start of the game", com.directgames.ui.Toast.LENGTH_LONG).show() }
    fun shape(v: Int) { keep { it.copy(shape = v) }; (view.parent as View).let { fit(it.width, it.height) } }

    // ---- the engine

    private fun begin(entry: GameEntry, s: Surface) {
        started = true
        val app = Mac.bundle(File(entry.exe))
        val hz = second.display?.refreshRate ?: 60f
        thread(name = "mac-game") {
            try {
                val b = app?.let { MacBundles.inspect(it) } ?: throw java.io.IOException("The game's files are missing")
                val intel = Mac.intel(b)
                MachlatorJni.load(Mac.dir, intel)
                loaded = true
                if (intel) MachlatorJni.nativeSetIntelLibraries(Mac.old.path)
                ui.post { focus(); hide() }
                val e = MachlatorJni
                e.nativeSetFpsLimit(limit)
                e.nativeSetGameScreenRate(modes.maxOfOrNull { it.refreshRate } ?: hz)
                e.nativeSetThermalGuard(false)
                e.nativeSetCompileMode(1)
                e.nativeSetLowLatency(false)
                e.nativeSetPipelinesNoWait(true)
                e.nativeSetPresentUnlocked(false)
                e.nativeSetGameFg(0)
                e.nativeSetMtlfxUpscaler(2)
                e.nativeSetPresentUpscaler(0, 80)
                e.nativeSetScreenFill(2)
                e.nativeSetAdpf(1)
                e.nativeSetReportedMemoryMb(0)
                e.nativeSetDiscordStub(true)
                val steam = intent.getBooleanExtra("steam", false)
                if (steam) { for ((k, v) in MacSteam.environment(entry)) android.system.Os.setenv(k, v, true); MacSteam.hold(applicationContext) }
                // A game of one's own library that finds no Steam is to start all the same.
                e.nativeSetSteamDrmFree(!steam && entry.origin != null, intent.getLongExtra("player", 0), SteamOffline.language(java.util.Locale.getDefault()))
                e.nativeSetHdrOutput(false)
                e.nativeSetGameGamepad(true)
                e.nativeSetMacAddress(Mac.network)
                e.nativeSetHostNet(true)
                e.nativeSetSocName(Phone.current.shortName)
                // The small cores need up to four times as long to keep an Intel processor's order of memory, the large ones nothing (measured with core/MacSpeed).
                (if (intel) Cores.plan(entry, limit = 0) else Cores.plan(entry))?.let { p -> e.nativeSetCpuAffinity(p.cores.fold(0L) { m, c -> m or (1L shl c) }) }
                Rumble.to = { strong, weak, ms -> ui.post { if (inGame) pads?.vibrate(0, strong * 257, weak * 257, ms) } }
                e.nativeSetVibrator(true)
                e.attachUrlOpener(this)
                UiForms.attach()
                TextPrompts.show = { a -> ui.post { asked = a; if (a != null) release() } }
                e.nativeSetTextPromptSink(true)
                b.launch?.let { l -> e.nativeSetLaunchScript(l.args.toTypedArray(), l.env.map { "${it.key}=${it.value}" }.toTypedArray(), l.workDir) }
                intent.getStringArrayExtra("args")?.takeIf { it.isNotEmpty() }?.let { e.nativeSetStoreArgs(it) }
                e.nativeSetPlayerArgs(Runner.split(entry.arguments).toTypedArray())
                val memory = (android.app.ActivityManager.MemoryInfo().also { getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem shr 20).toInt()
                e.nativeSetUserEnv((MacFixes.environment(b.bundleId, memory, android.os.Build.SOC_MODEL) + Runner.variables(entry.variables)).map { "${it.key}=${it.value}" }.toTypedArray())
                ui.post { pads = Pads(this, pad, keys = PadKeys.ToGame({ arrow.used = true }) { if (inGame) keyboard() }).apply { connect() } }
                val driver = Components.chosen(PartType.DRIVER, entry.parts[PartType.DRIVER])?.let { Components.driverFile(it.dir) }
                val data = Mac.data(entry).apply { mkdirs() }
                val code = e.nativeRunGame(
                    s, points.first, points.second, b.dataRoot.path, data.path, intent.getStringExtra("log") ?: "", 0, false, false, false,
                    driver?.parent ?: "", driver?.name ?: "", "", /* TEST ONLY */ Runner.variables(entry.variables)["DG_TURBO"]?.toIntOrNull() ?: 0, 2, /* TEST ONLY */ Runner.variables(entry.variables)["DG_DIAG"] == "1", "", "", "", 0, 50, true, hz, MacFixes.flags(b.bundleId, memory), false,
                    e.nativeProfileForBundle(b.bundleId), b.appDir.path, b.executable!!.path, b.bundleId,
                )
                // What was wrong with the graphics is a stored number; it may still be asked.
                val gpu = if (code != 0) e.nativeGetGpuProblem() else 0
                over = true
                gone(if (code == 0) "by itself" else "by itself, with $code", if (frames > 0) null else if (gpu != 0) "The graphics driver lacks something this game needs" else "The game did not start")
            } catch (t: Throwable) {
                android.util.Log.e("DirectGames", "mac game", t)
                over = true
                gone("$t", (t as? java.io.IOException)?.message ?: "The game did not start")
            }
        }
    }

    /** Told to [MacActivity], and then this process goes with everything the engine has opened. */
    private fun gone(why: String, problem: String?) {
        Mac.ended(frames, why, problem.takeIf { !leaving })
        ui.post { stopService(Intent(this, MacService::class.java)); setResult(RESULT_OK); finish(); ui.postDelayed({ Process.killProcess(Process.myPid()) }, 300) }
    }

    fun quit() {
        if (leaving) return
        release()
        menu = false; leaving = true
        hide()
        hudOn = false
        ui.postDelayed({ gone("closed by the user, stopped", null) }, PATIENCE + 6_000)
        thread(name = "mac-quit") {
            val t = System.currentTimeMillis()
            fun since() = System.currentTimeMillis() - t
            var done = false
            // A game may take the whole process with it when it leaves.
            Mac.ended(frames, "closed by the user", null)
            if (alive) runCatching {
                MachlatorJni.nativeRequestQuit()
                while (!over && since() < PATIENCE && MachlatorJni.nativeQuitState() != 2) Thread.sleep(50)
                done = !over && MachlatorJni.nativeQuitState() == 2
                val then = System.currentTimeMillis()
                while (!over && done && System.currentTimeMillis() - then < 1000) Thread.sleep(50)
                if (!over) MachlatorJni.nativeShutdown()
            }
            if (!over) gone(String.format(java.util.Locale.US, "closed by the user, %s after %.1f s", if (done) "ended by itself" else "stopped", since() / 1000.0), null)
        }
    }

    // ---- what is done with the picture

    /**
     * The game draws straight onto the screen, which is the quickest. While something is to be done with its pictures
     * it draws into [lens] instead and native/dgscreen takes them, as with a stream. Guarded by [way].
     */
    private val way = Any()
    private var surface: Surface? = null
    @Volatile private var lens: Surface? = null
    private class Pane(val surface: Surface, val width: Int, val height: Int)
    /**
     * Where our own part draws, in the display's full size: a view of its own over the game's. The game's one is
     * enlarged by Android from the game's size and stays so while nobody draws into it, which enlarged ours twice.
     */
    private lateinit var glass: SurfaceView
    private var pane: Pane? = null
    @Volatile private var working = false

    /** Hands the engine the surface it is to draw on. */
    private fun show() { if (alive) (lens ?: surface?.takeIf { it.isValid })?.let { MachlatorJni.nativeSurfaceAvailable(it) } }

    private fun route() {
        val g = game ?: return
        val l = g.look
        val hz = second.display?.refreshRate ?: 60f
        val shown = shown
        runCatching { worker.execute { synchronized(way) {
            if (!alive || loading) return@synchronized
            if (l.idle || leaving) { straight(); return@synchronized }
            if (lens == null) {
                val (pw, ph) = points
                // It says so when it is there.
                val to = pane ?: run { ui.post { glass.visibility = View.VISIBLE }; return@synchronized }
                MachlatorJni.nativeSurfaceLost()
                lens = if (Screen.start(SOCKET, pw, ph, hz, Hdr.nits(this))) Screen.video(SOCKET, pw, ph) else null
                if (lens == null) { Screen.stop(); show(); return@synchronized }
                Screen.surface(to.surface, to.width, to.height)
                working = true
                show()
            }
            Screen.refresh(hz, shown.toFloat())
            val shaders = if (l.made == Look.LSFG) runCatching { Lossless.ready() }.getOrNull() else null
            Screen.look(l.values(if (l.made == Look.LSFG && shaders == null) 0 else l.made), shaders?.path, Components.chosen(PartType.DRIVER, g.lookDriver ?: g.parts[PartType.DRIVER])?.let { Components.driverFile(it.dir) }?.path)
        } } }
    }

    private fun straight() {
        lens?.let { old ->
            MachlatorJni.nativeSurfaceLost()
            lens = null; working = false
            Screen.surface(null, 0, 0); Screen.endVideo(); Screen.stop()
            old.release()
            show()
        }
        // Asked for and no longer wanted, it goes too.
        ui.post { if (lens == null) glass.visibility = View.GONE }
    }

    // ---- choices, kept with the game

    private fun keep(how: (GameEntry) -> GameEntry) {
        val now = game?.let(how) ?: return
        game = now
        runCatching { worker.execute { Library.change(now.id, how) } }
    }

    private var modes = emptyList<Display.Mode>()
    val rates get() = modes.map { it.refreshRate }.ifEmpty { listOf(60f) }
    private var shown = 0

    /** The frame limit, the pictures made in between and the refresh rate, made to fit each other. */
    private fun pace() {
        val g = game ?: return
        val usable = modes.filter { it.refreshRate.roundToInt() == g.hz }.map { it.refreshRate }.ifEmpty { rates }
        val step = if (g.look.making) Pace.step(limit, g.look.times, usable) else null
        val fps = step?.fps ?: limit
        shown = if (step != null) fps * step.times else fps
        if (alive) MachlatorJni.nativeSetFpsLimit(fps)
        val want = Pace.refresh(shown, usable)
        prefer(modes.firstOrNull { it.refreshRate == want }?.modeId ?: 0)
    }

    // ---- the other screen (PlayScreen.kt)

    override val gameView: View get() = view
    override fun closeMenu() = close()
    override val deck get() = Deck.of(game?.deck)
    override fun deck(all: List<Big>) = keep { it.copy(deck = Deck.text(all)) }
    override var secondOwn: String?
        get() = game?.second
        set(v) = keep { it.copy(second = v) }
    override fun pad(s: PadState?) { if (inGame || s == null) pads?.screen(s) }
    override fun typeHere() = keyboard()
    override fun point(flags: Int, x: Float, y: Float, wheel: Int) { if (alive) { arrow.used = true; input.pointer(flags, x, y, wheel) } }
    override val busy get() = loading || leaving || asked != null || editor != null
    override val art get() = game?.let { it.art.takeIf { f -> f.isFile } ?: it.picture() }
    private var fps = 0f
    override fun reading() = (if (working) Screen.stats().takeIf { it.frames > 0 } else null)?.let { (if (it.made) it.shown else it.fps) to it.slowMs } ?: (fps to 0f)
    private val metrics by lazy { com.winlator.star.widget.HudMetrics(applicationContext) }
    override fun numbers() = Numbers.of(metrics.snapshot())
    @Composable override fun MenuHere(modifier: Modifier) = MacMenu(this, modifier, beside = true)
    @Composable override fun Switches(row: RowScope, more: (String) -> Unit) = with(row) {
        val g = game
        val look = g?.look ?: Look()
        val usable = modes.filter { it.refreshRate.roundToInt() == g?.hz }.map { it.refreshRate }.ifEmpty { rates }
        LimitQuick(if (look.making) Pace.steps(look.times, usable).map { it.fps } else listOf(0) + Pace.limits(usable), if (look.making) Pace.step(limit, look.times, usable)?.fps ?: 0 else limit, { more("Frames") }) { choose(it) }
        LookQuicks(look, more) { look(it) }
    }
    override fun moved() {
        super.moved()
        modes = readModes()
        pace()
        second.display?.let { d -> if (alive) MachlatorJni.nativeSetDisplayRate(d.refreshRate); if (working) Screen.turn(d.rotation) }
        route()
        if (inGame) menuInFront(false) else if (menu) { menuPlace.requestFocus(); lost++ }
    }

    fun choose(fps: Int) { limit = fps; keep { it.copy(limit = fps) }; pace(); route() }
    fun hz(v: Int) { keep { it.copy(hz = v) }; pace(); route() }
    fun look(l: Look) { keep { it.with(l) }; limit = game?.limit ?: Settings.limit; pace(); route() }

    var adding by mutableStateOf(false); private set
    fun lossless(file: File, then: (String?) -> Unit) {
        adding = true
        thread(name = "lossless") { val wrong = Lossless.add(file); ui.post { adding = false; then(wrong); if (wrong == null) { pace(); route() } } }
    }

    fun chooseHud(size: String) { hudSize = size; Settings.hud = size; hud?.apply() }
    fun redrawHud() = hud?.apply()

    private val watcher = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            val d = second.display?.takeIf { it.displayId == id } ?: return
            if (alive) MachlatorJni.nativeSetDisplayRate(d.refreshRate)
            if (working) { Screen.refresh(d.refreshRate, shown.toFloat()); Screen.turn(d.rotation) }
        }
    }

    // ---- again and again

    private var locked = false
    private var label = ""
    private val counts = LongArray(5)
    private val steps = IntArray(5)
    /** What the engine says of the last picture: MachlatorJni.nativeGetPictureState. */
    private val state = IntArray(7)
    /** How often in a row the game's picture was larger than what is shown of it. */
    private var larger = 0
    /** Once for each game: only its own settings can change that. */
    private fun sayLarger() {
        val told = File(Mac.data(game ?: return), "larger.txt")
        if (told.exists()) return
        runCatching { told.writeText("told") }
        com.directgames.ui.Toast.makeText(this, "This game draws a larger picture than the size chosen. A lower resolution in its own settings makes it faster.", com.directgames.ui.Toast.LENGTH_LONG).show()
    }
    private var round = 0
    private var pictures = 0

    private val tick = object : Runnable {
        override fun run() {
            if (alive) runCatching { look() }
            if (!leaving) ui.postDelayed(this, 100)
        }
    }

    private var pacedAt = 0L
    private var paced = 0L
    /** How fast the game drew, every ten seconds, beside the engine's log. */
    private fun noteSpeed() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (pacedAt == 0L) { pacedAt = now; paced = frames }
        if (now - pacedAt < 10_000) return
        val line = java.lang.String.format(java.util.Locale.US, "screen: last %d s: game %.1f a second at %dx%d, %d pictures so far%s\n", (now - pacedAt) / 1000, (frames - paced) * 1000f / (now - pacedAt), points.first, points.second, frames, if (inGame && front) "" else " (menu open or not in front)")
        pacedAt = now; paced = frames
        val dir = intent.getStringExtra("log")?.let { File(it).parentFile } ?: return
        if (com.directgames.core.Settings.logs) thread(name = "pace") { runCatching { File(dir, "screen.log").appendText(line) } }
    }

    private fun look() {
        val e = MachlatorJni
        e.nativeGetPerfStats(counts)
        frames = counts[1]
        val fps = counts[0] / 10f
        this.fps = fps
        dress()
        val mode = e.nativeGetCursorMode()
        locked = mode == MacInput.LOCKED
        if (loading) {
            e.nativeGetStartupProgress(steps)
            progress = if (steps[2] > 0) steps[1].toFloat() / steps[2] else 0f
            // The first pictures of many games are black.
            if (frames > 3 && ++pictures > 5 || UiForms.isShown) { loading = false; hudOn = true; route() }
        }
        if (round++ % 10 == 0) pad.plain = when (Handling.now.padAsKeys) { "on" -> false; "off" -> true; else -> frames < 300 || e.nativeGameReadsControllers() }
        // Many games draw at a size of their own, whatever the screen they are told of.
        e.nativeGetPictureState(state)
        val drawn = if (state[1] > 0 && state[2] > 0) state[1] to state[2] else points
        if (!loading && drawn.first.toLong() * drawn.second > points.first.toLong() * points.second * 5 / 4) { if (++larger == LARGER) sayLarger() } else larger = 0
        val made = if (working) Screen.stats().takeIf { it.frames > 0 } else null
        noteSpeed()
        hud?.read(made ?: Screen.Stats(FloatArray(21).also { it[1] = 1f; it[2] = fps; it[3] = if (fps > 0) 1000 / fps else 0f; it[4] = frames.toFloat(); it[5] = drawn.first.toFloat(); it[6] = drawn.second.toFloat(); it[12] = fps }))
        val l = "Metal" + if (made?.made == true) " + ${Look.MADE[game?.look?.made ?: 0]}" else ""
        if (l != label) { label = l; hud?.engine(l) }
        arrow.visibility = if (inGame && !locked && arrow.used && !e.nativeIsCursorHidden()) View.VISIBLE else View.GONE
        showButtons()
        pads?.gyro(inGame && front, display?.rotation ?: 0) { x, y -> arrow.used = true; input.pointer(Screen.MOVE, x.toFloat(), y.toFloat(), 0) }
        val hold = locked && inGame && hasMouse() && !second.swapped
        if (hold != view.hasPointerCapture()) { if (hold) view.requestPointerCapture() else view.releasePointerCapture() }
    }

    // ---- away

    private var front = false
    override fun onResume() { super.onResume(); front = true; focus() }
    override fun onPause() { super.onPause(); front = false; release(); focus() }
    /** Most games pause by themselves when their window is no longer the one in front. */
    private fun focus() { if (alive) MachlatorJni.nativeSetAppFocused(front) }
    private var hidden = false
    /** Out of sight it is silent and stands still, as Windows games are. One that is ending is left its last pictures. */
    private fun hide() { if (alive) MachlatorJni.nativeSetScreenHidden(when { !hidden -> MachlatorJni.HIDDEN_NO; leaving -> MachlatorJni.HIDDEN_ENDING; loading -> MachlatorJni.HIDDEN_SILENT; else -> MachlatorJni.HIDDEN_STILL }) }
    override fun onStop() { super.onStop(); hidden = true; hide() }
    override fun onStart() { super.onStart(); hidden = false; hide() }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (alive) MachlatorJni.nativeTrimMemory(level) }

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(watcher)
        pads?.close()
        super.onDestroy()
        // Swept away while it was being played.
        if (started && isFinishing && !leaving && !over) { Mac.ended(frames, "closed from outside", null); Process.killProcess(Process.myPid()) }
    }

    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) window.whole() else pads?.release() }

    // ---- input

    private val inGame get() = alive && !menu && !loading && !leaving && !UiForms.isShown && asked == null && editor == null

    private fun release() { pads?.release(); if (::buttons.isInitialized) buttons.release() }
    fun open() { release(); menu = true }
    fun close() { picks.open = null; menu = false }

    override fun menuInFront(open: Boolean) {
        keysTo(open)
        if (!open) {
            selected = false
            lines.forEachIndexed { t, l -> l.last?.let { if (it != Settings.menuLine(t)) Settings.setMenuLine(t, it) } }
        }
    }

    fun keyboard() {
        menu = false
        menuInFront(false)
        writes?.typing = true
        getSystemService(InputMethodManager::class.java).let { it.restartInput(hand); it.showSoftInput(hand, 0) }
    }

    private fun showButtons() {
        val want = !second.far && (editor != null || inGame && when (Handling.now.touchButtons) { "on" -> true; "off" -> false; else -> InputDevice.getDeviceIds().none { Pads.isPad(InputDevice.getDevice(it)) } && !(hasMouse() && hasKeys()) })
        if (want == (buttons.visibility == View.VISIBLE)) return
        if (!want) { buttons.release(); pads?.screen(null) }
        buttons.visibility = if (want) View.VISIBLE else View.GONE
    }
    fun redrawButtons() = buttons.build()
    val layout get() = game?.layout
    fun layout(id: String?) { release(); pads?.screen(null); keep { it.copy(layout = id) }; buttons.layout = Layout.of(id) }

    fun editLayout() {
        menu = false
        val (w, h) = buttons.sizeDp
        val l = Layout.of(game?.layout)
        if (!l.own && w > 0) layout(Layout.copy(l, w, h).id)
        editor = LayoutEditor(buttons) { editor = null; showButtons() }
        showButtons()
    }

    private var select = false
    private var start = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (leaving) return true
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) select = down
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_START) start = down
        if (inGame && select && start) { select = false; start = false; open(); return true }
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) { if (!down) { if (inGame || UiForms.isShown && !menu) open() else if (menu) close() }; return true }
        if (!inGame) {
            editor?.let { ed -> if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B) { if (!down) ed.done(); return true } }
            // The page that asks sees to its keys itself.
            if (asked != null) return super.dispatchKeyEvent(e)
            // A window of the game's own is worked like any page.
            if (UiForms.isShown && !menu) { if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (!down) open(); return true }; return super.dispatchKeyEvent(e) }
            if (sheetThere) return second.press(e)
            if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B || menu && e.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (!down) { if (menu) { if (picks.open != null) picks.open = null else close() } else quit() }
                return true
            }
            if (!selected && Pads.isPad(e.device)) { if (down && e.repeatCount == 0) { menuPlace.requestFocus(); lost++ }; return true }
            if (menuThere(e)) return second.press(e)
            return super.dispatchKeyEvent(e)
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER -> return super.dispatchKeyEvent(e)
            KeyEvent.KEYCODE_BACK -> { if (e.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE && !down) open(); return true }
        }
        if (Pads.isPad(e.device) && pads?.key(e) == true) return true
        if (e.repeatCount > 0) return true
        return Keys.send(e) || super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (inGame && e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) return pads?.motion(e) ?: true
        return super.dispatchGenericMotionEvent(e)
    }

    private fun hasKeys() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let { d -> !d.isVirtual && d.isExternal && d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true }
    private fun hasMouse() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let { d -> !d.isVirtual && d.sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE } == true }

    private val touched = Unhurried({ f, x, y, w -> if (alive) input.pointer(f, x, y, w) }, { ms, then -> ui.postDelayed(then, ms) })
    private val finger = Touch(touched::take, { ms, then -> ui.postDelayed(then, ms) }) { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    private fun touch(e: MotionEvent) {
        if (!inGame) return
        if (e.source and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE) { mouse(e); return }
        val pad = locked || Handling.now.touchpad
        arrow.used = pad
        finger.touch(e, pad, minOf(view.width, view.height).toFloat())
    }

    private fun mouse(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE || !inGame) return false
        arrow.used = true
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_HOVER_ENTER -> input.pointer(Screen.MOVE or Screen.ABSOLUTE, e.x, e.y, 0)
            else -> clicks(e)
        }
        return true
    }

    private fun captured(e: MotionEvent) { if (inGame) { if (e.actionMasked == MotionEvent.ACTION_MOVE) input.pointer(Screen.MOVE, e.x, e.y, 0) else clicks(e) } }

    private fun clicks(e: MotionEvent) {
        val down = e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS
        fun send(on: Int, off: Int, which: Int = 0) = input.pointer(if (down) on else off, 0f, 0f, which)
        when (e.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> when (e.actionButton) {
                MotionEvent.BUTTON_PRIMARY -> send(Screen.LEFT_DOWN, Screen.LEFT_UP)
                MotionEvent.BUTTON_SECONDARY -> send(Screen.RIGHT_DOWN, Screen.RIGHT_UP)
                MotionEvent.BUTTON_TERTIARY -> send(Screen.MIDDLE_DOWN, Screen.MIDDLE_UP)
                MotionEvent.BUTTON_BACK -> send(Screen.SIDE_DOWN, Screen.SIDE_UP, 1)
                MotionEvent.BUTTON_FORWARD -> send(Screen.SIDE_DOWN, Screen.SIDE_UP, 2)
            }
            MotionEvent.ACTION_SCROLL -> input.pointer(Screen.WHEEL, 0f, 0f, (e.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120).toInt())
        }
    }

    /** The Mac's own pointer is drawn by its system, not by the game. */
    private class Arrow(c: Context) : View(c) {
        private val dp = resources.displayMetrics.density
        val side = (20 * dp).toInt()
        /** Something else than a finger on the spot moves it. */
        var used = false
        private val path = Path().apply { moveTo(1f, 1f); lineTo(1f, 16f); lineTo(4.6f, 12.6f); lineTo(7f, 18f); lineTo(9.4f, 17f); lineTo(7.1f, 11.8f); lineTo(12f, 11.4f); close() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.4f; strokeJoin = Paint.Join.ROUND }
        init { visibility = GONE; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        fun at(x: Float, y: Float) { translationX = x - dp; translationY = y - dp }
        override fun onDraw(c: Canvas) {
            c.scale(dp, dp)
            paint.style = Paint.Style.FILL; paint.color = android.graphics.Color.WHITE; c.drawPath(path, paint)
            paint.style = Paint.Style.STROKE; paint.color = 0xFF101418.toInt(); c.drawPath(path, paint)
        }
    }
}

/** [PlayService] for the game's own process. */
class MacService : PlayService()
