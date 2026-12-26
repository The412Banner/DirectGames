package com.directgames.play

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.SurfaceHolder
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import com.directgames.core.*
import com.directgames.stores.CloudSaves
import com.directgames.stores.Engine
import com.directgames.stores.Launch
import com.directgames.stores.Shelf
import com.directgames.stores.Start
import com.directgames.stores.Ea
import com.directgames.stores.StoreId
import com.directgames.stores.Ubisoft
import com.directgames.ui.GameOverlay
import com.directgames.ui.LineMemory
import com.directgames.ui.ListPlace
import com.directgames.ui.Note
import com.directgames.ui.Picks
import com.directgames.ui.SteamPlace
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** One running game, full screen. */
class GameActivity : ComponentActivity() {
    companion object {
        private const val CLOSING = "Closing the game"

        /** Starts [game], or [program] in the game's Windows folder, or only its [desktop]. */
        fun open(context: Context, game: GameEntry, program: java.io.File? = null, desktop: Boolean = false, /** How a Steam game starts this time. */ how: String? = null, offline: Boolean = false) =
            context.startActivity(Intent(context, GameActivity::class.java).putExtra("how", how).putExtra("offline", offline).putExtra("game", game.id).putExtra("program", program?.path).putExtra("desktop", desktop))
    }

    var game by mutableStateOf<GameEntry?>(null); private set
    var loading by mutableStateOf(true); private set
    var menu by mutableStateOf(false)
    /** The menu opens again as it was left. */
    val picks = Picks()
    /** Of the Tasks tab: programs, performance or details. */
    var taskPage by mutableIntStateOf(0)
    val lines = List(7) { t -> LineMemory(Settings.menuLine(t)) }
    val places = List(7) { ListPlace() }
    var problem by mutableStateOf<String?>(null); private set
    var hudSize by mutableStateOf(Settings.hud); private set
    var limit by mutableStateOf(0); private set

    /** Only the game's Windows desktop is open. */
    val desktop get() = intent.getBooleanExtra("desktop", false)

    private lateinit var view: GameView
    private var hud: Hud? = null
    @Volatile private var engine: String? = null
    private lateinit var cover: ComposeView
    private lateinit var buttons: OnScreen
    private var pads: Pads? = null
    @Volatile private var runner: Runner? = null
    @Volatile private var ending = false
    /** How it went, for the log. */
    @Volatile private var ended = "closed by the user"
    /** The game is being closed. */
    var leaving by mutableStateOf(false); private set
    /** The game stands still until the user goes on with it. */
    @Volatile private var still = false
    var paused by mutableStateOf(false); private set
    /** The game's last picture is gone, as its surface was. */
    var covered by mutableStateOf(false); private set
    /** Another app is in front, or the display is off. */
    private var away = false
    private val speed by lazy { Speed(this, { Screen.stats().fps }, { display?.refreshRate ?: 0f }) { allowed } }
    private var relative = false
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val entry = Library.load().firstOrNull { it.id == intent.getStringExtra("game") }?.let { g -> val how = intent.getStringExtra("how"); if (how == null) g else g.copy(origin = g.origin?.copy(options = g.origin.options + ("start" to how) + ("offline" to if (intent.getBooleanExtra("offline", false)) "on" else "off"))) }
        if (entry == null) { finish(); return }
        game = entry
        Handling.now = Handling.of(entry)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        view = GameView(this).apply {
            isFocusable = true
            // The game draws its own pointer.
            pointerIcon = PointerIcon.getSystemIcon(this@GameActivity, PointerIcon.TYPE_NULL)
            isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) {}
                override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                    this@GameActivity.getDisplay()?.let { Screen.turn(it.rotation) }
                    Screen.surface(h.surface, width, height)
                }
                override fun surfaceDestroyed(h: SurfaceHolder) = Screen.surface(null, 0, 0)
            })
            setOnTouchListener { _, e -> touch(e); true }
            setOnGenericMotionListener { _, e -> mouse(e) }
            setOnCapturedPointerListener { _, e -> captured(e); true }
        }
        buttons = OnScreen(this, { s -> if (inGame && buttons.layout.pad) pads?.screen(s) }, finger, { relative || Handling.now.touchpad || !buttons.layout.pad }, { keyboard() }) { buttons.release(); menu = true }
        buttons.layout = Layout.of(entry.layout)
        buttons.visibility = View.GONE
        cover = ComposeView(this).apply { setContent { GameOverlay(this@GameActivity) } }
        val counter = Hud(this, Phone.current.shortName, Components.chosen(PartType.WINE, entry.parts[PartType.WINE])?.name ?: "", entry.hudPlace ?: Settings.hudPlace) { x, y ->
            // Each game keeps its own place; a new game starts with the last one.
            Settings.hudPlace = x to y
            keep { it.copy(hudPlace = x to y) }
        }
        counter.holder.visibility = View.GONE
        hud = counter
        setContentView(FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(buttons, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(counter.holder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })
        view.requestFocus()

        val (w, h) = Runner.size(entry).split('x').map { it.toInt() }
        val now = display?.mode
        modes = display?.supportedModes.orEmpty().filter { it.physicalWidth == now?.physicalWidth && it.physicalHeight == now.physicalHeight }
        val hz = rates.max()
        if (!Screen.start(Runner.SOCKET, w, h, hz, Hdr.nits(this))) { problem = "The screen could not be started"; loading = false; return }
        limit = entry.limit ?: Settings.limit
        getSystemService(DisplayManager::class.java).registerDisplayListener(watcher, ui)
        clip.addPrimaryClipChangedListener(clipChanged)
        pace()
        Screen.shape(entry.shape)
        Screen.options(entry.vsync, entry.graph)
        applyLook(entry)
        if (entry.origin?.store == StoreId.STEAM || entry.origin?.store == StoreId.GOG) Engine.listeners += news
        startForegroundService(Intent(this, PlayService::class.java).putExtra("name", entry.name))
        thread(name = "game") { play(entry) }
        ui.post(tick)
    }

    /** What is being downloaded, and how far the start or the download has come. */
    var step by mutableStateOf(""); private set
    var progress by mutableStateOf(0f); private set

    /** What could not be brought, said when the game then does not start. */
    @Volatile private var lacks: String? = null

    /** Gets [parts] that are not there yet. Without a connection the game starts without them. */
    private fun fetch(parts: Set<WindowsPart>) {
        lacks = null
        for (p in parts.filter { !it.installed }) {
            runCatching { p.install { f -> ui.post { step = p.title; progress = f } } }.onFailure { android.util.Log.w("DirectGames", "component", it); lacks = "${p.title} could not be loaded: ${(it as? java.io.IOException)?.message ?: it.javaClass.simpleName}" }
        }
        ui.post { step = ""; progress = 0f }
    }

    /** Both the saves here and those in the cloud are new: the user says which count. */
    class Question(val here: Long, val there: Long) { internal val answer = java.util.concurrent.CompletableFuture<CloudSaves.Side>() }
    var question by mutableStateOf<Question?>(null); private set
    fun answer(s: CloudSaves.Side) { question?.answer?.complete(s); question = null }

    private fun saves(entry: GameEntry, choose: Boolean) {
        if (!CloudSaves.on(entry) || !Launch.online(this)) return
        ui.post { step = "Syncing saves with ${entry.origin!!.store.title}" }
        CloudSaves.sync(entry, if (choose) { h, t -> val q = Question(h, t); ui.post { question = q }; q.answer.get() } else null)
        ui.post { step = if (leaving) CLOSING else "" }
    }

    /** What the game's store does before the start: saves, its own helpers, the arguments. */
    private fun ready(entry: GameEntry): Start {
        saves(entry, true)
        Engine.watch("start", object : Engine.Watcher {
            override fun at(done: Long, total: Long) { ui.post { fetching = true; progress = if (total > 0) done.toFloat() / total else 0f } }
            override fun says(what: String?) { ui.post { step = what ?: "" } }
        })
        try { return Launch.prepare(entry).also { s ->
            if (ending) throw java.io.IOException("Stopped")
            s.note?.let { n -> ui.post { notes += Note(n, "", null) } } } } finally {
            Engine.watch("start", null)
            ui.post { step = ""; fetching = false; startedAt = System.currentTimeMillis() }
        }
    }
    private var fetching = false

    /** What Steam has to say while the game runs. */
    val notes = androidx.compose.runtime.mutableStateListOf<Note>()
    val steam by lazy { SteamPlace(store = game?.origin?.store ?: StoreId.STEAM) }
    private fun chime() {
        runCatching { android.media.MediaPlayer.create(this, com.directgames.R.raw.unlocked, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(), 0)?.apply { setVolume(0.6f, 0.6f); setOnCompletionListener { it.release() }; start() } }
    }
    /** Why Steam would not have it. */
    @Volatile private var refused: String? = null
    private val news = { s: StoreId, what: String, o: org.json.JSONObject ->
        if (s == game?.origin?.store || s == StoreId.UBISOFT) ui.post { when (what) {
            "achievement" -> if (Settings.popups) { notes += Note(o.optString("name"), o.optString("text"), o.optString("icon"), earned = true); chime() }
            "message" -> if (!menu && Settings.popups) notes += Note(o.optString("name"), o.optString("text"), null)
            "start" -> if (!leaving) { if (o.optBoolean("wrong")) refused = o.optString("text"); if (loading) step = o.optString("text") }
        } }
        Unit
    }

    private fun missing(r: Runner) = r.missing() != null

    private fun play(entry: GameEntry, extra: Set<WindowsPart> = emptySet()) {
        try {
            fetch(Runner.windowsParts(entry) + extra)
            if (ending) { ui.post { finish() }; return }
            val began = System.currentTimeMillis()
            val shaders = Runner.knowsShaders(entry)
            val fresh = Loading(java.io.File(Runner.caches(entry), "start.txt"), shaders)
            ui.post { bar = fresh; known = shaders; startedAt = began; fullAt = 0L; pictureAt = 0L; built = 0 }
            if (!desktop) Library.change(entry.id) { it.copy(lastPlayed = began) }
            val program = intent.getStringExtra("program")?.let { java.io.File(it) }
            val r = Runner.start(this, entry, program, extra, desktop, { t -> ui.post { step = t } }, if (entry.origin != null && program == null && !desktop) ({ ready(entry) }) else null)
            runner = r
            ui.post { coresUsed = r.plan?.cores }
            Screen.log(r.record.screen.path)
            ui.post { pads = Pads(this).apply { connect(first = r.asksSteam) } }
            if (ending) r.stop()
            // Wine's desktop stays open when the game is gone, so the game itself is watched.
            var quiet = 0
            // Kept here: the count goes with the game's window.
            var frames = 0L
            while (r.isAlive() && quiet < 5) {
                Thread.sleep(1000)
                if (still) continue
                val s = Screen.stats()
                frames = maxOf(frames, s.frames)
                val early = System.currentTimeMillis() - began < 8_000
                quiet = if (early || s.windows || r.gameRuns()) 0 else quiet + 1
            }
            val shown = frames > 0
            if (shown || ending) ui.post { closing() }
            val why = refused ?: lacks?.takeIf { missing(r) } ?: r.reason(java.io.File(entry.exe).parentFile)
            if (entry.origin?.store == StoreId.XBOX && entry.origin.options["saves"] == "on" && !desktop && program == null) {
                ui.post { step = "Syncing saves with Xbox" }
                runCatching { Shelf.store(StoreId.XBOX).ask("saves", Launch.args(entry).put("wine", r.toJson().get("wine")).put("env", r.toJson().get("env")), "saves") }.onFailure { android.util.Log.w("DirectGames", "saves", it) }
                ui.post { step = CLOSING }
            }
            val missing = r.missing()
            r.stop()
            if (entry.origin?.store == StoreId.GOG) runCatching { Shelf.store(StoreId.GOG).ask("ended") }
            if (Ea.on(entry)) Ea.ended()
            if (Ubisoft.on(entry)) Ubisoft.ended()
            Logs.end(this, r.record, entry, frames, if (ending) ended else if (shown) "by itself" else why)
            // The log names a file we can bring: get it and try once more.
            if (!shown && !ending && !desktop && missing != null && missing !in extra && missing !in Runner.windowsParts(entry)) {
                runner = null
                play(entry, extra + missing)
                return
            }
            if (entry.origin != null && program == null && !desktop) {
                if (entry.origin.store == StoreId.XBOX || entry.origin.store == StoreId.STEAM) runCatching { Shelf.store(entry.origin.store).ask("ended", Launch.args(entry)) }
                if (shown) saves(entry, false)
            }
            if (Settings.autoBackup && program == null && !desktop) ui.post { step = "Backing up saves" }
            if (Settings.autoBackup && program == null && !desktop) runCatching { Saves.backUp(entry, automatic = true) }.onFailure { android.util.Log.w("DirectGames", "backup", it) }
            ui.post {
                if (ending || shown || program != null || desktop) finish() else { problem = why; loading = false }
            }
        } catch (e: Exception) {
            android.util.Log.e("DirectGames", "start", e)
            if (Ea.on(entry)) Ea.ended()
            if (Ubisoft.on(entry)) Ubisoft.ended()
            if (entry.origin != null && entry.origin.store in setOf(StoreId.STEAM, StoreId.XBOX, StoreId.GOG)) runCatching { Shelf.store(entry.origin.store).ask("ended", Launch.args(entry)) }
            if (runner == null && !ending) Logs.failed(this, entry, e)
            // What Android says about files ("symlink failed: ENOENT") helps nobody; it stands in the log.
            val said = e.message?.takeIf { e is java.io.IOException && e !is java.nio.file.FileSystemException } ?: if (runner == null) "Windows could not be set up" else "The game did not start"
            ui.post { if (ending) finish() else { problem = said; loading = false } }
        }
    }

    fun tasks() = runner?.tasks().orEmpty()
    private val metrics by lazy { com.winlator.star.widget.HudMetrics(applicationContext) }
    fun load(): com.directgames.core.Load {
        val s = metrics.snapshot()
        val n = maxOf(s.perCoreClockMhz.size, Runtime.getRuntime().availableProcessors())
        val cores = runner?.cores(n)
        return com.directgames.core.Load(
            cores?.average()?.toFloat(), s.cpuTempC, List(n) { com.directgames.core.Load.Core(cores?.get(it), s.perCoreClockMhz.getOrElse(it) { 0 }) },
            Phone.current.shortName, s.gpuPercent?.let { it / 100f }, s.gpuClockMhz, s.gpuTempC,
            tasks().sumOf { it.memory }, s.ramUsedBytes shr 20, s.ramTotalBytes shr 20,
        )
    }
    /** The cores the running game is on, null = all. */
    var coresUsed by mutableStateOf<List<Int>?>(null); private set
    fun automaticCores() = game?.copy(cores = null)?.let { com.directgames.core.Cores.plan(it)?.cores } ?: com.directgames.core.CpuCores.read().map { it.index }
    /** Another choice of cores counts at once; what Windows sees changes with the next start. */
    fun cores(choice: String?) = keepCores { it.copy(cores = choice) }
    fun cores(seen: Boolean) = keepCores { it.copy(coresSeen = seen) }
    private fun keepCores(how: (GameEntry) -> GameEntry) {
        val g = how(game ?: return)
        game = g
        val plan = com.directgames.core.Cores.plan(g)
        coresUsed = plan?.cores
        writer.execute { Library.change(g.id, how); runner?.pin(plan) }
    }
    /** What the game runs with. */
    fun facts(): List<Pair<String, String>> {
        val s = Screen.stats()
        val screen = window.decorView.let { "${it.width} × ${it.height}" }
        return listOfNotNull(
            if (s.games > 0) "Draws with" to Screen.Stats.name(s.api) + if (s.hdr) " HDR" else "" else null,
            "Resolution" to (if (s.width > 0) "${s.width} × ${s.height} → " else "") + "$screen · ${Math.round(display?.refreshRate ?: 0f)} Hz",
        ) + runner?.facts.orEmpty()
    }
    fun start(what: List<String>) {
        menu = false
        runner?.let { r -> thread(name = "task") { runCatching { r.start(what) }.onFailure { android.util.Log.w("DirectGames", "task", it) } } }
    }
    fun end(t: com.directgames.core.Task) { runner?.let { r -> thread(name = "task") { r.end(t) } } }

    /** Hands over what is known about this start. */
    fun shareLogs() {
        val r = runner?.record ?: return
        thread(name = "logs") { runCatching { r.dir?.parentFile?.let { Logs.pack(this, it) } ?: Logs.copy(this, r.wine) }.onSuccess { f -> ui.post { Logs.share(this, f) } } }
    }
    val logged get() = runner != null

    private val tick = object : Runnable {
        override fun run() {
            val s = Screen.stats()
            hud?.read(s)
            if (s.fps > 0 && !paused) reach.add(System.currentTimeMillis(), s.fps, allowed)
            openGl = s.openGl
            engine = if (s.games > 0) Screen.Stats.name(s.api) + (if (s.hdr) " HDR" else "") else null
            exchange(s)
            if (loading && !ending && !leaving) bar?.let { l ->
                val now = System.currentTimeMillis()
                val there = s.games > 0 || s.windows
                if (fetching || question != null) startedAt = now
                else if (fullAt == 0L) {
                    progress = l.at(now - startedAt, there, s.built)
                    if (there && !preparing(s)) { l.done(s.built); progress = 1f; fullAt = now }
                } else if (now - fullAt >= 250) { loading = false; step = ""; if (!desktop) hud?.holder?.visibility = View.VISIBLE }
            }
            speed.tell(if (paused || leaving || ending || problem != null) Speed.State.NONE else if (loading) Speed.State.STARTING else Speed.State.PLAYING)
            // What was still starting when the user left.
            if (away) pause()
            showButtons()
            // On the desktop there is nothing to count until a game runs in it.
            if (desktop && !loading && !paused) hud?.holder?.visibility = if (s.games > 0) View.VISIBLE else View.GONE
            engine?.let { e ->
                val label = if (s.made) "$e + ${Look.MADE[game?.look?.made ?: 0]}" else e
                if (label != shownEngine) { shownEngine = label; hud?.engine(label) }
            }
            relative = s.relative
            // A game that turns the view with the mouse gets all of it; the menu gets it back.
            val hold = relative && inGame && hasMouse()
            if (hold != view.hasPointerCapture()) { if (hold) view.requestPointerCapture() else view.releasePointerCapture() }
            if (!away || !paused) ui.postDelayed(this, 100)
        }
    }

    /** Stops the game where it is. One that is only starting goes on until it has started. */
    fun pause() {
        if (paused || loading || leaving || ending || problem != null || runner == null) return
        pads?.release()
        buttons.release()
        menu = false
        paused = true
        covered = away
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hud?.holder?.visibility = View.GONE
        hold(true)
    }

    fun resume() {
        if (!paused) return
        paused = false
        covered = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!desktop) hud?.holder?.visibility = View.VISIBLE
        hold(false)
    }

    private fun hold(on: Boolean) {
        still = on
        game?.let { PlayService.paused(this, it.name, on) }
        val r = runner ?: return
        writer.execute { r.freeze { still } }
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing || game == null) return
        away = true
        pause()
        covered = paused
    }

    override fun onStart() {
        super.onStart()
        if (!away) return
        away = false
        // Android puts an app that comes back on all cores again.
        runner?.let { r -> r.plan?.let { p -> writer.execute { r.pin(p) } } }
        ui.removeCallbacks(tick)
        ui.post(tick)
    }

    private var typing = 0
    private var wanted = 0
    private var copies = 0
    /** The user has just touched something; a game may also turn typing on by itself. */
    private var pressedAt = 0L
    /** The keyboard came up by itself. */
    private var called = false

    /** Text boxes and the clipboard. */
    private fun exchange(s: Screen.Stats) {
        if (s.typing != typing) {
            typing = s.typing
            if (typing > 0) { if (Handling.now.autoKeyboard && inGame && !view.typing && !hasKeys() && System.currentTimeMillis() - pressedAt < 1500) { keyboard(); called = true } }
            else if (called) { called = false; view.typing = false; getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0) }
        }
        if (s.wanted != wanted) { wanted = s.wanted; clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.let { Screen.paste(it.toString()) } }
        if (s.copies != copies) {
            copies = s.copies
            Screen.copied()?.takeIf { it.isNotEmpty() }?.let { clip.setPrimaryClip(ClipData.newPlainText("", it)); offered = clip.primaryClipDescription?.timestamp ?: 0 }
        }
    }

    private val clip get() = getSystemService(ClipboardManager::class.java)
    private var offered = 0L

    /** Windows learns that the phone has a text. The text is read only when somebody pastes it. */
    private fun offerClip() {
        val d = runCatching { clip.primaryClipDescription }.getOrNull() ?: return
        if (d.timestamp == offered || !d.hasMimeType("text/*")) return
        offered = d.timestamp
        Screen.offer()
    }
    private val clipChanged = ClipboardManager.OnPrimaryClipChangedListener { offerClip() }

    private var bar: Loading? = null
    private var known = false
    private var startedAt = 0L
    private var fullAt = 0L
    private var built = 0
    private var builtAt = 0L
    private var pictureAt = 0L

    /**
     * What a game has used before is built anew right at its start, for this driver, from the lists
     * DXVK keeps. The loading screen stays until that is done, so it does not make the game stutter.
     */
    private fun preparing(s: Screen.Stats): Boolean {
        val now = System.currentTimeMillis()
        if (pictureAt == 0L) { pictureAt = now; builtAt = now }
        if (s.built != built) { built = s.built; builtAt = now }
        // The first time there is no list yet, and a game that builds all the time must not wait for ever.
        if (!known || now - pictureAt > 60_000) return false
        return s.building > 0 || now - builtAt < 800
    }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Everything chosen in the menu counts at once and stays with the game. */
    private fun keep(how: (GameEntry) -> GameEntry) {
        val now = game?.let(how) ?: return
        game = now
        writer.execute { Library.change(now.id, how) }
    }

    fun choose(fps: Int) { limit = fps; keep { it.copy(limit = fps) }; pace() }
    fun hz(v: Int) { keep { it.copy(hz = v) }; pace() }

    /** The suggestion, taken as a whole. */
    fun take(s: Pace.Step) {
        limit = s.fps
        keep { it.with(it.look.copy(times = s.times)).copy(limit = s.fps) }
        pace()
        game?.let(::applyLook)
    }

    private var modes = emptyList<Display.Mode>()
    val rates get() = modes.map { it.refreshRate }.ifEmpty { listOf(60f) }

    /** What the game can do, for the suggestion. */
    val reach = Pace.Reach()

    /** The frame limit, the pictures made in between and the refresh rate, made to fit each other. */
    private fun pace() {
        val g = game ?: return
        val fixed = modes.filter { it.refreshRate.roundToInt() == g.hz }
        val usable = fixed.map { it.refreshRate }.ifEmpty { rates }
        val making = g.look.making
        val step = if (making) Pace.step(limit, g.look.times, usable) else null
        val fps = step?.fps ?: limit
        val shown = if (step != null) fps * step.times else fps
        allowed = fps
        Screen.limit(fps.toFloat())
        val want = Pace.refresh(shown, usable)
        window.attributes = window.attributes.apply { preferredDisplayModeId = modes.firstOrNull { it.refreshRate == want }?.modeId ?: 0 }
        this.shown = shown
        Screen.refresh(display?.refreshRate ?: want, shown.toFloat())
    }

    private var shown = 0
    /** The frame limit in force, 0 = none. */
    private var allowed = 0
    private val watcher = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { this@GameActivity.getDisplay()?.takeIf { it.displayId == id }?.let { Screen.refresh(it.refreshRate, shown.toFloat()); Screen.turn(it.rotation) } }
    }
    fun vsync(v: Int) { keep { it.copy(vsync = v) }; game?.let { Screen.options(it.vsync, it.graph) } }
    fun graph(on: Boolean) { keep { it.copy(graph = on) }; game?.let { Screen.options(it.vsync, it.graph) } }
    /** Upscaling, effects and frame generation, changed at once. */
    fun look(l: Look) { keep { it.with(l) }; limit = game?.limit ?: Settings.limit; pace(); game?.let(::applyLook) }

    private fun applyLook(g: GameEntry) = writer.execute {
        val shaders = if (g.look.made == Look.LSFG) runCatching { Lossless.ready() }.getOrNull() else null
        val made = if (g.look.made == Look.LSFG && shaders == null) 0 else g.look.made
        val driver = Components.chosen(PartType.DRIVER, g.lookDriver ?: g.parts[PartType.DRIVER])
        Screen.look(g.look.values(made), shaders?.path, driver?.let { Components.driverFile(it.dir) }?.path)
    }

    /** Takes the user's Lossless.dll in, which needs a few seconds; LSFG then starts by itself. */
    fun lossless(file: java.io.File, then: (String?) -> Unit) {
        adding = true
        thread(name = "lossless") {
            val wrong = Lossless.add(file)
            ui.post { adding = false; then(wrong); if (wrong == null) game?.let { look(it.look) } }
        }
    }

    var adding by mutableStateOf(false); private set

    fun shape(v: Int) { keep { it.copy(shape = v) }; Screen.shape(v) }

    /** The running game draws with OpenGL. */
    var openGl by mutableStateOf(false); private set
    private var shownEngine: String? = null

    fun chooseHud(size: String) {
        hudSize = size
        Settings.hud = size
        hud?.apply()
    }

    fun redrawHud() = hud?.apply()

    /** The on-screen buttons are shown at the moment. */
    var touching by mutableStateOf(false); private set

    private fun showButtons() {
        val want = !loading && !paused && problem == null && (arranging || !menu) && !(desktop && !arranging) && when (Handling.now.touchButtons) {
            "on" -> true
            "off" -> false
            else -> InputDevice.getDeviceIds().none { Pads.isPad(InputDevice.getDevice(it)) } && !(hasMouse() && hasKeys())
        }
        if (want != (buttons.visibility == View.VISIBLE)) {
            if (!want) buttons.release()
            buttons.visibility = if (want) View.VISIBLE else View.GONE
        }
        val used = want || menu && touching && Handling.now.touchButtons != "off"
        if (used != touching) { touching = used; if (!used) pads?.screen(null) }
    }

    fun redrawButtons() = buttons.build()

    /** Which buttons are on the screen in this game. */
    val layout get() = game?.layout
    fun layout(id: String?) { buttons.release(); pads?.screen(null); keep { it.copy(layout = id) }; buttons.layout = Layout.of(id) }

    /** The buttons are being changed. */
    var editor by mutableStateOf<LayoutEditor?>(null); private set
    private val arranging get() = editor != null

    fun editLayout() {
        menu = false
        val (w, h) = buttons.sizeDp
        val l = Layout.of(game?.layout)
        if (!l.own && w > 0) layout(Layout.copy(l, w, h).id)
        editor = LayoutEditor(buttons) { editor = null; showButtons() }
        showButtons()
    }

    fun keyboard() {
        menu = false
        menuInFront(false)
        view.requestFocus()
        view.typing = true
        called = false
        getSystemService(InputMethodManager::class.java).let { it.restartInput(view); it.showSoftInput(view, 0) }
    }

    private fun closing() {
        menu = false
        leaving = true
        loading = true
        step = CLOSING
        hud?.holder?.visibility = View.GONE
    }

    fun quit() {
        answer(CloudSaves.Side.NEITHER)
        Engine.takeIf { game?.origin != null }?.halt("start")
        ending = true
        still = false
        paused = false
        closing()
        thread(name = "quit") {
            val r = runner
            r?.freeze { false }
            r?.record?.dir?.let { d -> runCatching { java.io.File(d, "programs.txt").writeText("When it was closed\n\n" + r.doing()) } }
            // First politely, so that the game can save.
            Screen.close()
            ui.post { hud?.holder?.visibility = View.GONE }
            // One that goes on drawing does not mean to end (it may ask first). One that draws nothing any
            // more is on its way: it writes its settings and saves, often after its window has gone.
            val t = System.currentTimeMillis()
            fun since() = System.currentTimeMillis() - t
            var frames = -1L; var drew = 0L
            // One that has stood still before already is not waited for that long.
            val most = if (Screen.stats().fps > 0) 10_000 else 4_000
            while (r != null && since() < most && r.gameRuns(Runner.beside)) {
                val n = Screen.stats()
                if (n.games > 0 && n.frames != frames) { frames = n.frames; drew = since() }
                if (since() > 2500 && since() - drew < 700) break
                Thread.sleep(100)
            }
            if (r != null) ended = String.format(java.util.Locale.US, "closed by the user, %s after %.1f s", if (r.gameRuns(Runner.beside)) "stopped" else "ended by itself", since() / 1000.0)
            r?.stop()
            // The game's own thread now makes the automatic backup and closes this screen.
            if (r == null) ui.post { finish() }
        }
    }

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        Engine.listeners -= news
        writer.shutdown()
        pads?.close()
        ending = true
        still = false
        speed.tell(Speed.State.NONE)
        question?.answer?.complete(CloudSaves.Side.NEITHER)
        runner?.let { r -> thread { r.stop() } }
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(watcher)
        clip.removePrimaryClipChangedListener(clipChanged)
        if (game != null) Screen.stop()
        stopService(Intent(this, PlayService::class.java))
        super.onDestroy()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) { window.whole(); offerClip() }
    }

    // ---- input

    private val inGame get() = !menu && !paused && problem == null && editor == null && !loading

    /** Something in the menu is selected; [lost] goes up when a button finds nothing selected. */
    var selected = false
    var lost by mutableIntStateOf(0); private set

    /**
     * While the menu is open the game's view must not take the buttons: after a screenshot or a
     * touch Android gives them to the first view that wants them.
     */
    fun menuInFront(open: Boolean) {
        view.isFocusable = !open
        view.isFocusableInTouchMode = !open
        if (open) cover.requestFocus() else {
            selected = false
            view.requestFocus()
            lines.forEachIndexed { t, l -> l.last?.let { if (it != Settings.menuLine(t)) Settings.setMenuLine(t, it) } }
        }
    }

    private var select = false
    private var start = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) select = down
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_START) start = down
        if (inGame && select && start) {
            // Let the game see both buttons go up before the menu takes over.
            pads?.release()
            select = false; start = false
            menu = true
            return true
        }
        // The button in the middle of a controller; games hardly ever hear of it.
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (!down && inGame) { pads?.release(); menu = true } else if (!down && menu) { picks.open = null; menu = false; view.requestFocus() }
            return true
        }
        if (!inGame) {
            if (loading && problem == null && (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B)) {
                if (!down && !leaving) { if (question != null) answer(CloudSaves.Side.NEITHER) else quit() }
                return true
            }
            editor?.let { ed -> if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B) { if (e.action == KeyEvent.ACTION_UP) ed.done(); return true } }
            if (menu && down && e.repeatCount == 0 && (e.keyCode == KeyEvent.KEYCODE_BUTTON_B || e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                if (picks.open != null) picks.open = null else { menu = false; view.requestFocus() }
                return true
            }
            if (paused && (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B)) { if (e.action == KeyEvent.ACTION_UP) resume(); return true }
            // A touch or a screenshot takes the selection away; the next button brings it back to the same line.
            if (!selected && Pads.isPad(e.device)) {
                if (down && e.repeatCount == 0) { cover.requestFocus(); lost++ }
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER -> return super.dispatchKeyEvent(e)
            KeyEvent.KEYCODE_BACK -> {
                // Some mice send "back" for their second button.
                if (e.source and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE) return true
                if (e.action == KeyEvent.ACTION_UP) { pads?.release(); menu = true }
                return true
            }
        }
        if (e.repeatCount == 0 && Pads.isPad(e.device) && pads?.key(e) == true) return true
        return Keys.send(e) || super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (inGame && e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) return pads?.motion(e) ?: true
        return super.dispatchGenericMotionEvent(e)
    }

    private fun hasKeys() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let { d -> !d.isVirtual && d.isExternal && d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true }
    private fun hasMouse() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let { d -> !d.isVirtual && d.sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE } == true }

    private val finger = Touch(Screen::pointer, { ms, then -> ui.postDelayed(then, ms) }) { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    private fun touch(e: MotionEvent) {
        pressedAt = System.currentTimeMillis()
        if (e.source and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE) { mouse(e); return }
        finger.touch(e, relative || Handling.now.touchpad, minOf(view.width, view.height).toFloat())
    }

    private fun mouse(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_HOVER_ENTER -> Screen.pointer(Screen.MOVE or Screen.ABSOLUTE, e.x, e.y, 0)
            else -> buttons(e)
        }
        return true
    }

    private fun captured(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_MOVE) Screen.pointer(Screen.MOVE, e.x, e.y, 0) else buttons(e)
    }

    private fun buttons(e: MotionEvent) {
        val down = e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS
        when (e.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> when (e.actionButton) {
                MotionEvent.BUTTON_PRIMARY -> Screen.pointer(if (down) Screen.LEFT_DOWN else Screen.LEFT_UP, 0f, 0f, 0)
                MotionEvent.BUTTON_SECONDARY -> Screen.pointer(if (down) Screen.RIGHT_DOWN else Screen.RIGHT_UP, 0f, 0f, 0)
                MotionEvent.BUTTON_BACK, MotionEvent.BUTTON_FORWARD -> Screen.pointer(if (down) Screen.SIDE_DOWN else Screen.SIDE_UP, 0f, 0f, if (e.actionButton == MotionEvent.BUTTON_BACK) 1 else 2)
                MotionEvent.BUTTON_TERTIARY -> Screen.pointer(if (down) Screen.MIDDLE_DOWN else Screen.MIDDLE_UP, 0f, 0f, 0)
            }
            MotionEvent.ACTION_SCROLL -> Screen.pointer(Screen.WHEEL, 0f, 0f, (e.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120).toInt())
        }
    }
}
