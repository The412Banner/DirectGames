package com.directgames.retro

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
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
import com.directgames.core.Logs
import com.directgames.core.Look
import com.directgames.core.Lossless
import com.directgames.core.Pace
import com.directgames.core.PartType
import com.directgames.core.Paths
import com.directgames.core.Phone
import com.directgames.core.Settings
import com.directgames.core.Words
import com.directgames.play.GameView
import com.directgames.play.Hud
import com.directgames.play.Keys
import com.directgames.play.Layout
import com.directgames.play.LayoutEditor
import com.directgames.play.OnScreen
import com.directgames.play.Pads
import com.directgames.play.PlayService
import com.directgames.play.Screen
import com.directgames.play.Touch
import com.directgames.play.whole
import com.directgames.ui.LineMemory
import com.directgames.ui.ListPlace
import com.directgames.ui.Picks
import com.directgames.ui.RetroOverlay
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A game for an old console, in a process of its own that ends with it: engines are not made to be started twice. */
class RetroScreen : ComponentActivity() {
    companion object {
        fun open(c: Context, game: RetroGame) = c.startActivity(Intent(c, RetroScreen::class.java).putExtra("game", game.id))
        private val SOCKET get() = Paths.name + ".retro"
        /** Lies there while a game runs; one that is left over tells of a crash. */
        val running get() = File(Paths.run, "retro")
        const val TABS = 6
        const val SLOTS = 5
        val LOOKS = listOf("Sharp", "Smooth", "Plain pixels", "Tube TV", "Handheld screen", "TV cable")
        val SHAPES = listOf("Console's", "Stretched", "Fill screen", "4:3", "16:9", "Whole pixels")
        /** How the display is held; null: across. */
        val TURNS = listOf("Auto" to "auto", "Landscape" to null, "Portrait" to "up")
        val SPEEDS = listOf(1f, 1.5f, 2f, 3f, 4f, 8f)
    }

    lateinit var game: RetroGame; private set
    var entry by mutableStateOf<GameEntry?>(null); private set
    lateinit var core: Core; private set
    var loading by mutableStateOf(true); private set
    var step by mutableStateOf(""); private set
    var progress by mutableFloatStateOf(0f); private set
    var problem by mutableStateOf<String?>(null); private set
    var leaving by mutableStateOf(false); private set
    var menu by mutableStateOf(false); private set
    /** Changes are for all games of the console, not only for this one. */
    var whole by mutableStateOf(false)
    val picks = Picks()
    val lines = List(TABS) { LineMemory(null) }
    val places = List(TABS) { ListPlace() }
    var tab by mutableIntStateOf(0)
    var hudSize by mutableStateOf(Settings.hud); private set
    var selected = false
    var lost by mutableIntStateOf(0); private set
    var editor by mutableStateOf<LayoutEditor?>(null); private set
    /** What the engine says about itself: settings, discs, buttons. */
    var about by mutableStateOf<JSONObject?>(null); private set
    var speed by mutableFloatStateOf(1f); private set
    /** Said for a moment. */
    var note by mutableStateOf<String?>(null); private set
    var saved by mutableIntStateOf(0); private set
    val logged get() = log != null

    private lateinit var view: GameView
    private lateinit var glass: SurfaceView
    private lateinit var hud: Hud
    private lateinit var buttons: OnScreen
    private lateinit var cover: ComposeView
    private lateinit var pad: RetroPad
    private var pads: Pads? = null
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var log: Logs.Run? = null
    @Volatile private var alive = false
    @Volatile private var over = false
    private var began = 0L
    private val stats = FloatArray(16)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Made here, before anything draws: made by two threads at once, it ended the first drawing with an error.
        com.directgames.stores.Shelf.pictures
        RetroGames.open(this)
        val g = RetroGames.games.firstOrNull { it.id == intent.getStringExtra("game") }
        if (g == null || state != null) { finish(); return }
        game = g; core = RetroGames.core(g)
        val e = RetroGames.entry(g); entry = e
        turnTo(turnNow)
        Handling.now = Handling.kept(e.controls) { m -> keep { it.copy(controls = m) } }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        view = GameView(this).apply {
            isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { synchronized(way) { surface = h.surface }; if (alive && lens == null) Retro.surface(h.surface) }
                override fun surfaceDestroyed(h: SurfaceHolder) { synchronized(way) { surface = null }; if (alive && lens == null) Retro.surface(null) }
            })
            setOnTouchListener { _, ev -> touch(ev); true }
        }
        glass = SurfaceView(this).apply {
            visibility = View.GONE; setZOrderMediaOverlay(true)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { val waits = synchronized(way) { pane = Pane(h.surface, width, height); if (lens != null) Screen.surface(h.surface, width, height); lens == null }; if (waits) route() }
                override fun surfaceDestroyed(h: SurfaceHolder) = synchronized(way) { pane = null; if (lens != null) Screen.surface(null, 0, 0) }
            })
        }
        pad = RetroPad(g).apply { chord = { b -> if (b and (1 shl 5) != 0) { ui.post { fast() }; true } else false } }
        buttons = OnScreen(this, { s -> if (inGame && buttons.layout.pad) pads?.screen(s) }, finger, { !buttons.layout.pad }, {}) { open() }
        buttons.layout = Layout.of(e.layout); buttons.visibility = View.GONE
        buttons.direct = { x, y, down -> point(x - view.left, y - view.top, down) }
        cover = ComposeView(this).apply { setContent { RetroOverlay(this@RetroScreen) } }
        hud = Hud(this, Phone.current.shortName, g.system.title, e.hudPlace ?: Settings.hudPlace) { x, y -> if (upright) RetroGames.value("app", "hudUp", "$x $y") else { Settings.hudPlace = x to y; keep { it.copy(hudPlace = x to y) } } }
        hud.holder.visibility = View.GONE
        val now = display?.mode
        modes = display?.supportedModes.orEmpty().filter { it.physicalWidth == now?.physicalWidth && it.physicalHeight == now.physicalHeight }
        getSystemService(DisplayManager::class.java).registerDisplayListener(watcher, ui)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            for (v in listOf(view, glass)) addView(v, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, android.view.Gravity.CENTER))
            addView(buttons, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(hud.holder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) { stood(r - l, b - t); turned(r - l, b - t); post { fit(); post { if (working) route() } } } }
        })
        runCatching { startForegroundService(Intent(this, RetroService::class.java).putExtra("name", g.name)) }
        pads = Pads(this, pad).apply { connect() }
        thread(name = "retro") { play() }
    }

    // ---- the engine

    private fun say(what: String, f: Float = 0f) = ui.post { step = what; progress = f }

    private fun play() {
        val g = game
        var why: String? = null
        try {
            if (!RetroEngines.here(core)) { say(Words.of("Getting {}", core.title)); RetroEngines.get(core) { f -> ui.post { progress = f } } }
            RetroGames.missing(g.system).takeIf { it.isNotEmpty() }?.let { m -> throw IOException(Words.of("{} needs a BIOS file: {}", g.system.title, m.joinToString { b -> b.name.substringAfterLast('/').let { if (it == "*") "PS2 BIOS" else it } })) }
            say("")
            val file = RetroEngines.prepare(g)
            if (leaving) { ui.post { finish() }; return }
            val e = entry ?: return
            Logs.sort(Consoles.all.map { it.title }.toSet())
            val run = Logs.begin(this, e, "${g.system.title}\nEngine: ${core.title} (${core.id})\nFile: ${g.file}\nSettings: ${chosen()}\n" + about(g, file), g.system.title)
            log = run
            Paths.run.mkdirs(); running.writeText(g.name)
            began = System.currentTimeMillis(); RetroGames.played(g.id)
            Retro.load()
            run.dir?.let { d -> Retro.log(File(d, "engine.log").path); Screen.log(File(d, "screen.log").path) }
            val set = chosen()
            val driver = RetroGames.driver(g.system, core)?.let { Components.driverFile(it.dir)?.path }.orEmpty()
            alive = true
            ui.post { surface?.let { s -> thread { waitRunning(); route(true) } } ?: thread { waitRunning(); route(true) } }
            why = Retro.run(RetroEngines.file(core).path, file.path, RetroGames.system.path, RetroGames.saves(g.console).path, g.plain, set.entries.joinToString("\n") { "${it.key}\t${it.value}" }, driver, if (driver.isEmpty()) core.draws else 2, Retro.language(Words.language), RetroGames.value(g.console, "latency")?.toIntOrNull() ?: 64, device(0))
        } catch (t: Throwable) {
            android.util.Log.e("DirectGames", "retro", t)
            why = (t as? IOException)?.message ?: "The game did not start"
        }
        alive = false; over = true
        gone(why)
    }

    private fun waitRunning() { val end = System.currentTimeMillis() + 30_000; val s = FloatArray(16); while (!over && System.currentTimeMillis() < end) { Retro.stats(s); if (s[0] != 0f) return; Thread.sleep(20) } }

    private fun gone(why: String?) {
        running.delete()
        if (began > 0 && Settings.autoBackup) runCatching { RetroSaves.played(game) }.onFailure { android.util.Log.w("DirectGames", "backup", it) }
        log?.let { runCatching { Logs.end(this, it, entry!!, stats[3].toLong(), why ?: if (leaving) "closed by the user" else "by itself") } }
        ui.post {
            stopService(Intent(this, RetroService::class.java))
            hud.holder.visibility = View.GONE
            if (why != null && !leaving) { step = ""; loading = false; problem = why } else end()
        }
    }
    /** The process goes with everything the engine has opened. */
    fun end() { finish(); ui.postDelayed({ Process.killProcess(Process.myPid()) }, 250) }

    fun quit() {
        if (leaving) return
        release(); menu = false; leaving = true
        hud.holder.visibility = View.GONE
        if (!alive) { ui.postDelayed({ end() }, 200); return }
        thread(name = "retro-quit") {
            if (saves) store(AUTO)
            Retro.stop()
            val until = System.currentTimeMillis() + 6000
            while (!over && System.currentTimeMillis() < until) Thread.sleep(30)
            // Its saves are written; an engine that does not find its end is ended with the process.
            if (!over) { runCatching { running.delete() }; log?.let { l -> runCatching { Logs.end(this, l, entry!!, stats[3].toLong(), "closed by the user, the engine did not end by itself") } }; ui.post { stopService(Intent(this, RetroService::class.java)); end() } }
        }
    }

    fun shareLogs() {
        val l = log ?: return; val d = l.dir ?: return
        thread {
            if (alive) Logs.soFar(l)
            runCatching { Logs.pack(this, d.parentFile!!) }.onSuccess { f -> ui.post { Logs.share(this, f) } }.onFailure { android.util.Log.w("DirectGames", "share", it); ui.post { tell("That did not work") } }
            if (alive) Retro.log(File(d, "engine.log").path)
        }
    }

    /** What a black screen most often comes from: a file that is not whole, a console file that is missing or another one, an old engine. */
    private fun about(g: RetroGame, file: File): String = runCatching {
        val e = RetroEngines.file(core)
        "What the engine gets: ${file.name}, ${file.length()} bytes" + (if (g.discs.size > 1) ", ${g.discs.size} discs: " + g.discs.joinToString { File(it).let { d -> "${d.name} ${d.length()}" } } else "") + "\n" +
            "Engine file: ${e.length()} bytes, ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(RetroEngines.date(core)))}\n" +
            "Graphics driver: ${RetroGames.driver(g.system, core)?.name ?: Components.PHONE_DRIVER}\n" +
            "BIOS: " + (if (g.system.bios.isEmpty()) "this console needs none" else g.system.bios.joinToString { b -> RetroGames.at(b)?.let { "${it.name} (${it.length()} bytes)" } ?: (b.name.substringAfterLast('/') + if (b.needed) " MISSING" else " not there, not needed") }) + "\n"
    }.getOrElse { "" }

    // ---- what is done with the picture (as in play/MacScreen.kt)

    private val way = Any()
    @Volatile private var surface: Surface? = null
    @Volatile private var lens: Surface? = null
    private class Pane(val surface: Surface, val width: Int, val height: Int)
    private var pane: Pane? = null
    @Volatile private var working = false
    private var lensSize = 0 to 0

    /** The size the engine's picture has when something is still to be done with it: its own, or the display's when it is only to be moved. */
    private fun drawn(): Pair<Int, Int> {
        val (w, h) = view.width to view.height
        val l = entry?.look ?: Look()
        if (l.scaling == 0 || stats[4] <= 0) return maxOf(w, 64) to maxOf(h, 64)
        // An upscaler starts from what the console has drawn, in the shape it is shown.
        val high = stats[5].toInt().coerceIn(144, maxOf(h, 144)); return ((high * w.toFloat() / maxOf(h, 1)).roundToInt() / 2 * 2).coerceAtLeast(64) to high / 2 * 2
    }

    private fun route(first: Boolean = false) {
        val l = entry?.look ?: return
        val hz = display?.refreshRate ?: 60f
        val shown = shown
        runCatching { worker.execute { synchronized(way) {
            if (!alive) return@synchronized
            if (l.idle || leaving) { straight(first); return@synchronized }
            val size = drawn()
            if (lens != null && size != lensSize) straight(false)
            if (lens == null) {
                val to = pane ?: run { if (first) surface?.let { Retro.surface(it) }; ui.post { glass.visibility = View.VISIBLE }; return@synchronized }
                Retro.surface(null)
                lens = if (Screen.start(SOCKET, size.first, size.second, hz, Hdr.nits(this))) Screen.video(SOCKET, size.first, size.second) else null
                val now = lens
                if (now == null) { Screen.stop(); surface?.let { Retro.surface(it) }; return@synchronized }
                lensSize = size
                Screen.surface(to.surface, to.width, to.height); working = true
                Retro.surface(now)
            }
            Screen.refresh(hz, shown)
            Retro.order(Retro.ONCE, if (l.making) 1f else 0f, "")
            val shaders = if (l.made == Look.LSFG) runCatching { Lossless.ready() }.getOrNull() else null
            Screen.look(l.values(if (l.made == Look.LSFG && shaders == null) 0 else l.made), shaders?.path, Components.chosen(PartType.DRIVER, entry?.lookDriver)?.let { Components.driverFile(it.dir) }?.path)
        } } }
    }

    private fun straight(show: Boolean) {
        val old = lens
        if (old != null) { Retro.order(Retro.ONCE, 0f, "")
            Retro.surface(null); lens = null; working = false; Screen.surface(null, 0, 0); Screen.endVideo(); Screen.stop(); old.release() }
        if (old != null || show) surface?.takeIf { it.isValid }?.let { Retro.surface(it) }
        ui.post { if (lens == null) glass.visibility = View.GONE }
    }

    private var shape = 0f
    val shapeNow get() = RetroGames.value(game.id, "shape")?.toIntOrNull() ?: RetroGames.value(game.console, "shape")?.toIntOrNull() ?: 0
    fun shape(v: Int) { put("shape", "$v"); fit() }
    val lookNow get() = RetroGames.value(game.id, "look")?.toIntOrNull() ?: RetroGames.value(game.console, "look")?.toIntOrNull() ?: 0
    fun surfaceLook(v: Int) { put("look", "$v"); Retro.order(Retro.LOOK, v.toFloat(), "") }
    private fun put(name: String, v: String?) { if (whole) { RetroGames.value(game.console, name, v); RetroGames.value(game.id, name, null) } else RetroGames.value(game.id, name, v) }

    // ---- held upright: the picture at the top, the buttons below it

    var upright by mutableStateOf(false); private set
    val turnNow get() = RetroGames.value(game.id, "turn") ?: RetroGames.value(game.console, "turn")
    fun turn(v: String?) { put("turn", v ?: if (!whole && RetroGames.value(game.console, "turn") != null) "across" else null); turnTo(v) }
    private fun turnTo(v: String?) { requestedOrientation = when (v) { "auto" -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER; "up" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE } }
    private val dp get() = resources.displayMetrics.density
    /** Where the picture ends, in dp. */
    private var end = 0f

    private fun buttonsNow(): Layout = if (!upright) Layout.of(entry?.layout) else ownUp?.let { Layout.of(it) }?.takeIf { it.id != Layout.PAD } ?: Upright.layout(game.console, core.id) { end }
    private val ownUp get() = RetroGames.value(game.id, "buttonsUp") ?: RetroGames.value(game.console, "buttonsUp")

    private val hudUp get() = RetroGames.value("app", "hudUp")?.split(' ')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    private var hudAt = -1f

    private fun stood(w: Int, h: Int) {
        val now = h > w; if (now == upright) return
        upright = now; release(); pads?.screen(null)
        buttons.layout = buttonsNow()
        hudAt = -1f
        if (!now) hud.turn(entry?.hudPlace ?: Settings.hudPlace) else hudUp?.let { hud.turn(it) }
    }

    private fun fit() {
        val box = view.parent as? View ?: return
        val w = box.width
        if (w <= 0 || box.height <= 0) return
        val top = if (upright) box.rootWindowInsets?.displayCutout?.safeInsetTop ?: 0 else 0
        // A controller needs no room; on the screen the buttons get theirs first.
        val room = if (upright && buttons.visibility == View.VISIBLE) (Upright.of(game.console, core.id).room(w / dp, Handling.now.touchSize / 100f) * dp).roundToInt() else 0
        val h = (box.height - top - room).coerceAtLeast(box.height / 3)
        val a = when (shapeNow) { 3 -> 4f / 3; 4 -> 16f / 9; else -> shape.takeIf { it > 0.1f } ?: (4f / 3) }
        val to = when (shapeNow) {
            1 -> w to h
            2 -> if (w > h * a) w to (w / a).roundToInt() else (h * a).roundToInt() to h
            5 -> { val lines = stats[5].toInt().coerceAtLeast(1); val k = (h / lines).coerceAtLeast(1); val high = lines * k; minOf(w, (high * a).roundToInt()) to minOf(h, high) }
            else -> if (w > h * a) (h * a).roundToInt() to h else w to (w / a).roundToInt()
        }
        val at = if (upright) android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.CENTER
        for (v in listOf(view, glass)) (v.layoutParams as FrameLayout.LayoutParams).let { p -> if (p.width != to.first || p.height != to.second || p.gravity != at || p.topMargin != top) v.layoutParams = p.apply { width = to.first; height = to.second; gravity = at; topMargin = top } }
        val low = (top + to.second) / dp
        if (upright && low != end) { end = low; buttons.build() } else end = low
        // Its own place upright: below the picture where the buttons leave room, else in the corner.
        if (upright && hudUp == null) { val y = if (box.height - top - to.second - room > 84 * dp) top + to.second + 8 * dp else top + 4 * dp; if (y != hudAt) { hudAt = y; hud.turn(4 * dp to y) } }
    }

    // ---- choices

    private fun keep(how: (GameEntry) -> GameEntry) {
        val now = entry?.let(how) ?: return
        entry = now; val all = whole
        runCatching { worker.execute { RetroGames.keep(game, now, all) } }
    }
    fun look(l: Look) { keep { it.with(l) }; pace(); route() }
    fun hz(v: Int) { keep { it.copy(hz = v) }; pace(); route() }

    var adding by mutableStateOf(false); private set
    fun lossless(file: File, then: (String?) -> Unit) { adding = true; thread(name = "lossless") { val wrong = Lossless.add(file); ui.post { adding = false; then(wrong); if (wrong == null) { pace(); route() } } } }
    fun chooseHud(size: String) { hudSize = size; Settings.hud = size; hud.apply() }
    fun redrawHud() = hud.apply()

    /** A setting of the engine, while it runs. Null: as it was. */
    fun set(s: Setting, v: String?) {
        val value = v ?: core.start[s.key] ?: s.standard
        if (whole) { RetroGames.set(game.console, core, s.key, v); RetroGames.set(game.id, core, s.key, null) } else RetroGames.set(game.id, core, s.key, v)
        if (alive) Retro.set(s.key, value)
        read()
    }
    /** Whether the engine says that a change needs a new start. */
    fun later(s: Setting) = Regex("restart", RegexOption.IGNORE_CASE).containsMatchIn(s.name)
    fun now(key: String, standard: String) = chosen()[key] ?: standard

    private var wide = true
    /** The two screens of a DS beside each other on a wide display, unless the user has said how. */
    private fun chosen(): Map<String, String> {
        val all = RetroGames.settings(game, core); if (core.id != "melondsds") return all
        return listOf("top-bottom", "left-right").let { if (wide) it.reversed() else it }.mapIndexed { i, v -> "melonds_screen_layout${i + 1}" to v }.toMap() + all
    }
    private fun turned(w: Int, h: Int) { val now = w > h; if (now == wide) return; wide = now; if (alive && core.id == "melondsds") for (n in 1..2) "melonds_screen_layout$n".let { k -> chosen()[k]?.let { Retro.set(k, it) } } }

    private fun read() { if (alive) thread { runCatching { val t = Retro.about(); RetroGames.about(core, t); val o = JSONObject(t); ui.post { about = o } } } }

    private var modes = emptyList<Display.Mode>()
    val rates get() = modes.map { it.refreshRate }.ifEmpty { listOf(60f) }
    private var shown = 60f

    /** The display's rate for what the console draws, with the pictures made in between. */
    private fun pace() {
        val e = entry ?: return
        val fps = stats[7].takeIf { it > 10 } ?: 60f
        shown = fps * if (e.look.making) e.look.times else 1
        val usable = modes.filter { it.refreshRate.roundToInt() == e.hz }.map { it.refreshRate }.ifEmpty { rates }
        val want = usable.filter { r -> (r / shown).let { it > 0.98f && kotlin.math.abs(it - it.roundToInt()) < 0.02f } }.minOrNull() ?: usable.filter { it > shown * 0.98f }.maxOrNull() ?: usable.max()
        window.attributes = window.attributes.apply { preferredDisplayModeId = modes.firstOrNull { it.refreshRate == want }?.modeId ?: 0 }
    }

    private val watcher = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { val d = this@RetroScreen.display?.takeIf { it.displayId == id } ?: return; if (working) { Screen.refresh(d.refreshRate, shown); Screen.turn(d.rotation) } }
    }

    // ---- saved states

    private val states get() = RetroGames.states(game.console)
    val saves get() = about?.optBoolean("states") == true
    fun state(slot: String) = File(states, "${game.plain}.$slot")
    fun picture(slot: String) = File(states, "${game.plain}.$slot.jpg")
    var slot by mutableIntStateOf(1)

    private fun store(name: String): Boolean {
        val f = state(name)
        val ppm = File(cacheDir, "state.ppm")
        val ok = Retro.done(Retro.SAVE, 0f, f.path, 15_000)
        if (ok && Retro.done(Retro.SHOT, 0f, ppm.path)) runCatching { ppm(ppm)?.let { b -> picture(name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) } } }
        ppm.delete()
        return ok
    }
    fun save(n: Int) { slot = n; thread { val ok = store("$n"); ui.post { saved++; tell(if (ok) Words.of("Saved in slot {#}", "$n") else Words.of("This could not be saved")) } } }
    fun load(name: String) { close(); thread { val ok = Retro.done(Retro.LOAD, 0f, state(name).path, 15_000); ui.post { tell(if (ok) Words.of("Loaded") else Words.of("This could not be loaded")) } } }

    private fun ppm(f: File): Bitmap? {
        val b = f.readBytes(); var at = 0
        fun word(): String { while (b[at].toInt().toChar().isWhitespace()) at++; val s = at; while (!b[at].toInt().toChar().isWhitespace()) at++; return String(b, s, at - s) }
        if (word() != "P6") return null
        val w = word().toInt(); val h = word().toInt(); word(); at++
        val px = IntArray(w * h) { i -> val o = at + i * 3; 0xff000000.toInt() or (b[o].toInt() and 0xff shl 16) or (b[o + 1].toInt() and 0xff shl 8) or (b[o + 2].toInt() and 0xff) }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private val hush = Runnable { note = null }
    fun tell(t: String) { note = t; ui.removeCallbacks(hush); ui.postDelayed(hush, 2200) }

    // ---- playing

    fun speed(v: Float) { speed = v; Retro.order(Retro.SPEED, v, "") }
    private var quick = RetroGames.value("app", "quick")?.toFloatOrNull() ?: 3f
    val quickNow get() = quick
    fun quick(v: Float) { quick = v; RetroGames.value("app", "quick", "$v"); if (speed != 1f) speed(v) }
    /** Fast forward on and off. */
    fun fast() { speed(if (speed == 1f) quick else 1f); tell(if (speed == 1f) Words.of("Normal speed") else "▶▶ ${speed.let { if (it % 1 == 0f) "${it.toInt()}" else "$it" }}x") }
    fun disc(n: Int) { close(); thread { val ok = Retro.done(Retro.DISC, n.toFloat(), "", 10_000); ui.post { tell(if (ok) Words.of("Disc {#}", "${n + 1}") else Words.of("The disc could not be changed")); read() } } }
    fun reset() { close(); Retro.order(Retro.RESET, 0f, "") }
    fun volume(v: Int) { RetroGames.value("app", "volume", "$v"); Retro.order(Retro.VOLUME, v / 100f, "") }
    val volumeNow get() = RetroGames.value("app", "volume")?.toIntOrNull() ?: 100
    fun latency(v: Int) { RetroGames.value(game.console, "latency", "$v"); Retro.order(Retro.LATENCY, v.toFloat(), "") }
    val latencyNow get() = RetroGames.value(game.console, "latency")?.toIntOrNull() ?: 64
    val cheatsNow get() = RetroGames.value(game.id, "cheats").orEmpty()
    fun cheats(text: String) { RetroGames.value(game.id, "cheats", text.trim().ifEmpty { null }); Retro.order(Retro.CHEATS, 0f, text.trim()) }
    fun value(name: String, v: String?) { RetroGames.value(game.console, name, v); pad.again() }
    fun device(port: Int) = RetroGames.device(game.system, core.id, game.id, port)
    fun device(port: Int, id: Int) { RetroGames.value(game.id, "device$port", "$id"); Retro.order(Retro.DEVICE, port.toFloat(), "$id") }
    fun keys(ours: Int, theirs: Int?) { RetroGames.keys(game.console, ours, theirs); pad.again() }

    // ---- again and again

    private var label = ""
    private var round = 0
    private var rumbled = IntArray(4)
    private var firstSeen = false
    private val tick = object : Runnable { override fun run() { if (alive) runCatching { watch() }; if (!leaving && !over) ui.postDelayed(this, 50) } }
    init { ui.post { ui.post(tick) } }

    private fun watch() {
        Retro.stats(stats)
        if (stats[0] == 0f) return
        if (stats[6] > 0.1f && kotlin.math.abs(stats[6] - shape) > 0.002f) { shape = stats[6]; fit(); if (working) route() }
        if (loading && stats[8] > 2) {
            loading = false; hud.holder.visibility = View.VISIBLE
            pace(); route(); Retro.order(Retro.LOOK, lookNow.toFloat(), ""); Retro.order(Retro.VOLUME, volumeNow / 100f, "")
            for (p in 1..3) device(p).takeIf { it != 1 }?.let { Retro.order(Retro.DEVICE, p.toFloat(), "$it") }
            if (cheatsNow.isNotEmpty()) Retro.order(Retro.CHEATS, 0f, cheatsNow)
            if (RetroGames.value(game.console, "resume") == "on" && state(AUTO).isFile) ui.postDelayed({ thread { if (Retro.done(Retro.LOAD, 0f, state(AUTO).path, 15_000)) ui.post { tell(Words.of("Going on where you stopped")) } } }, 700)
            ui.postDelayed({ read() }, 1500)
        }
        if (round++ % 2 == 0) {
            val made = if (working) Screen.stats().takeIf { it.frames > 0 } else null
            // How fast the console runs; how many different pictures a second it draws is the engine's affair.
            hud.read(made?.takeIf { it.made } ?: Screen.Stats(FloatArray(21).also { it[1] = 1f; it[2] = stats[1]; it[3] = stats[2]; it[4] = stats[3]; it[5] = stats[4]; it[6] = stats[5]; it[10] = stats[2]; it[11] = stats[2]; it[12] = stats[1] }))
            val l = when (stats[10].toInt()) { 2 -> "Vulkan"; 1 -> "OpenGL"; else -> core.title } + if (made?.made == true) " + ${Look.MADE[entry?.look?.made ?: 0]}" else ""
            if (l != label) { label = l; hud.engine(l) }
            Retro.message()?.let { if (it.length < 160) tell(it) }
            showButtons()
        }
        for (p in 0..3) { val r = Retro.rumble(p); if (r != rumbled[p] || r != 0 && round % 20 == 0) { rumbled[p] = r; if (inGame) pads?.vibrate(p, r ushr 16, r and 0xffff, if (r == 0) 0 else 1200) } }
        pads?.gyro(inGame && front, display?.rotation ?: 0, null)
    }

    // ---- away

    private var front = false
    override fun onResume() { super.onResume(); front = true; settle() }
    override fun onPause() { super.onPause(); front = false; release(); settle() }
    /** The console stands still while the menu is open or another app is in front. */
    private fun settle() { if (alive) Retro.order(if (front && !menu && editor == null) Retro.RESUME else Retro.PAUSE, 0f, "") }

    private var keeping: Thread? = null
    /** Android may end the game while another app is in front, so where it stands is saved first. */
    override fun onStop() { super.onStop(); if (alive && saves && !leaving) keeping = thread(name = "retro-keep") { store(AUTO) } }

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(watcher) }
        pads?.close()
        super.onDestroy()
        if (isFinishing && !leaving && !over && alive) { keeping?.join(4000); Retro.stop(); val until = System.currentTimeMillis() + 2500; while (!over && System.currentTimeMillis() < until) Thread.sleep(20); running.delete(); Process.killProcess(Process.myPid()) }
    }
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) window.whole() }

    // ---- input

    private val inGame get() = alive && !menu && !loading && !leaving && editor == null && problem == null
    private fun release() { pads?.release(); if (::buttons.isInitialized) buttons.release(); if (alive) Retro.pointer(0f, 0f, false) }
    fun open() { release(); menu = true; read(); settle() }
    fun close() { picks.open = null; menu = false; settle() }
    fun menuInFront(open: Boolean) { view.isFocusable = !open; view.isFocusableInTouchMode = !open; if (open) cover.requestFocus() else { selected = false; view.requestFocus() } }

    private fun showButtons() {
        val want = editor != null || inGame && when (Handling.now.touchButtons) { "on" -> true; "off" -> false; else -> InputDevice.getDeviceIds().none { Pads.isPad(InputDevice.getDevice(it)) } }
        if (want == (buttons.visibility == View.VISIBLE)) return
        if (!want) { buttons.release(); pads?.screen(null) }
        buttons.visibility = if (want) View.VISIBLE else View.GONE
        if (upright) { fit(); view.post { if (working) route() } }
    }
    fun redrawButtons() { if (upright) fit(); buttons.build() }
    /** Upright has buttons of its own. */
    val layout get() = if (upright) ownUp ?: Layout.PAD else entry?.layout
    fun layout(id: String?) { release(); pads?.screen(null); if (upright) put("buttonsUp", id ?: Layout.PAD) else keep { it.copy(layout = id) }; buttons.layout = buttonsNow() }
    fun editLayout() {
        menu = false
        val (w, h) = buttons.sizeDp; val l = buttons.layout
        if (!l.own && w > 0) layout(Layout.copy(l, w, h).id)
        editor = LayoutEditor(buttons) { editor = null; showButtons(); settle() }
        showButtons(); settle()
    }

    private var select = false
    private var start = false
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (leaving) return true
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) select = down
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_START) start = down
        if (inGame && select && start) { select = false; start = false; open(); return true }
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) { if (!down) { if (inGame) open() else if (menu) close() }; return true }
        if (!inGame) {
            editor?.let { ed -> if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B) { if (!down) ed.done(); return true } }
            if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B || menu && e.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (!down) { if (menu) { if (picks.open != null) picks.open = null else close() } else if (problem != null) end() else quit() }
                return true
            }
            if (!selected && Pads.isPad(e.device)) { if (down && e.repeatCount == 0) { cover.requestFocus(); lost++ }; return true }
            return super.dispatchKeyEvent(e)
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER -> return super.dispatchKeyEvent(e)
            KeyEvent.KEYCODE_BACK -> { if (!down) open(); return true }
        }
        if (Pads.isPad(e.device) && pads?.key(e) == true) return true
        if (e.repeatCount > 0) return true
        RetroKeys.of(e.keyCode)?.let { k -> Retro.key(k, e.unicodeChar, down); RetroKeys.pad[e.keyCode]?.let { b -> typed = if (down) typed or (1 shl b) else typed and (1 shl b).inv(); Retro.pad(0, typed, 0f, 0f, 0f, 0f, 0f, 0f) }; return true }
        return super.dispatchKeyEvent(e)
    }
    /** What a keyboard holds down of the pad's buttons. */
    private var typed = 0

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (inGame && e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) return pads?.motion(e) ?: true
        return super.dispatchGenericMotionEvent(e)
    }

    private val finger = Touch({ _, _, _, _ -> }, { ms, then -> ui.postDelayed(then, ms) }) { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    private var pointing = false
    /** From the picture's own corner. A finger that came down beside it is none. */
    private fun point(x: Float, y: Float, down: Boolean) {
        if (!inGame || view.width <= 0) { pointing = false; return }
        val px = x / view.width; val py = y / view.height
        if (down && !pointing && (px !in 0f..1f || py !in 0f..1f)) return
        if (!down && !pointing) return
        pointing = down
        Retro.pointer(px.coerceIn(0f, 1f), py.coerceIn(0f, 1f), down)
    }

    /** A finger on the picture is one on the console's own screen, or a light gun's shot. */
    private fun touch(e: MotionEvent) {
        point(e.x, e.y, e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL)
    }
}

internal const val AUTO = "auto"

/** Android's keys by the numbers engines give them, and a pad for who has only a keyboard. */
object RetroKeys {
    fun of(code: Int): Int? = when (code) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 97 + code - KeyEvent.KEYCODE_A
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 48 + code - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 282 + code - KeyEvent.KEYCODE_F1
        KeyEvent.KEYCODE_ENTER -> 13; KeyEvent.KEYCODE_ESCAPE -> 27; KeyEvent.KEYCODE_SPACE -> 32; KeyEvent.KEYCODE_DEL -> 8; KeyEvent.KEYCODE_TAB -> 9
        KeyEvent.KEYCODE_DPAD_UP -> 273; KeyEvent.KEYCODE_DPAD_DOWN -> 274; KeyEvent.KEYCODE_DPAD_RIGHT -> 275; KeyEvent.KEYCODE_DPAD_LEFT -> 276
        KeyEvent.KEYCODE_SHIFT_RIGHT -> 303; KeyEvent.KEYCODE_SHIFT_LEFT -> 304; KeyEvent.KEYCODE_CTRL_RIGHT -> 305; KeyEvent.KEYCODE_CTRL_LEFT -> 306
        KeyEvent.KEYCODE_MINUS -> 45; KeyEvent.KEYCODE_EQUALS -> 61; KeyEvent.KEYCODE_COMMA -> 44; KeyEvent.KEYCODE_PERIOD -> 46; KeyEvent.KEYCODE_SLASH -> 47
        else -> null
    }
    val pad = mapOf(
        KeyEvent.KEYCODE_DPAD_UP to Consoles.UP, KeyEvent.KEYCODE_DPAD_DOWN to Consoles.DOWN, KeyEvent.KEYCODE_DPAD_LEFT to Consoles.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Consoles.RIGHT,
        KeyEvent.KEYCODE_X to Consoles.A, KeyEvent.KEYCODE_Z to Consoles.B, KeyEvent.KEYCODE_S to Consoles.X, KeyEvent.KEYCODE_A to Consoles.Y, KeyEvent.KEYCODE_Q to Consoles.L, KeyEvent.KEYCODE_W to Consoles.R,
        KeyEvent.KEYCODE_ENTER to Consoles.START, KeyEvent.KEYCODE_SHIFT_RIGHT to Consoles.SELECT, KeyEvent.KEYCODE_SPACE to Consoles.SELECT,
    )
}

/** [PlayService] for the game's own process. */
class RetroService : PlayService() { override val screen: Class<*> get() = RetroScreen::class.java }
