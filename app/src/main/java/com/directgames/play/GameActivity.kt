package com.directgames.play

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.directgames.core.*
import com.directgames.retro.Upright
import com.directgames.stores.CloudSaves
import com.directgames.stores.Engine
import com.directgames.stores.Launch
import com.directgames.stores.Shelf
import com.directgames.stores.Start
import com.directgames.stores.Ea
import com.directgames.stores.Rockstar
import com.directgames.stores.StoreId
import com.directgames.stores.Ubisoft
import com.directgames.ui.GameOverlay
import com.directgames.ui.LineMemory
import com.directgames.ui.ListPlace
import com.directgames.ui.Note
import com.directgames.ui.Picks
import com.directgames.ui.LimitQuick
import com.directgames.ui.LookQuicks
import com.directgames.ui.MenuBody
import com.directgames.ui.Numbers
import com.directgames.ui.SteamPlace
import com.directgames.ui.Toast
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** One running game, full screen. */
class GameActivity : PlayScreen() {
    companion object {
        private const val CLOSING = "Closing the game"
        private const val LONG_MS = 240_000L

        /** Starts [game], or [program] in the game's Windows folder, or only its [desktop]. */
        fun open(context: Context, game: GameEntry, program: java.io.File? = null, desktop: Boolean = false, /** How a Steam game starts this time. */ how: String? = null, offline: Boolean = false, battleye: Boolean? = null, /** The server it is to join. */ join: String? = null) =
            if (com.directgames.core.Move.moves(game.id)) android.widget.Toast.makeText(context, com.directgames.core.Words.of("The game is being moved"), android.widget.Toast.LENGTH_LONG).show()
            else if (game.mac) MacActivity.open(context, game) else context.startActivity(Intent(context, GameActivity::class.java).putExtra("how", how).apply { battleye?.let { putExtra("battleye", it) } }.putExtra("offline", offline).putExtra("join", join).putExtra("game", game.id).putExtra("program", program?.path).putExtra("desktop", desktop))
    }

    var game by mutableStateOf<GameEntry?>(null); private set
    var loading by mutableStateOf(true); private set
    /** The first start of a game that stays black for minutes says so, also over its black picture. */
    var longStart by mutableStateOf(false); private set
    private var longUntil = 0L
    private fun begun(g: GameEntry) = java.io.File(Runner.caches(g), "begun.txt")
    /** Another driver builds them anew: in this Wine it comes with the package. */
    private fun begunWith(g: GameEntry) = EasyAntiCheat.driver + " " + (g.parts[PartType.DRIVER] ?: "")
    private fun longStarted() { if (longStart) { longStart = false; game?.let { g -> runCatching { begun(g).apply { parentFile?.mkdirs() }.writeText(begunWith(g)) } } } }
    override var menu by mutableStateOf(false)
    /** The menu opens again as it was left. */
    override val picks = Picks()
    /** Of the Tasks tab: programs, performance or details. */
    var taskPage by mutableIntStateOf(0)
    override val lines = List(8) { t -> LineMemory(Settings.menuLine(t)) }
    override val places = List(8) { ListPlace() }
    var problem by mutableStateOf<String?>(null); private set
    var hudSize by mutableStateOf(Settings.hud); private set
    var limit by mutableStateOf(0); private set

    /** Only the game's Windows desktop is open. */
    val desktop get() = intent.getBooleanExtra("desktop", false)

    private lateinit var view: GameView
    override val gameView: View get() = view
    override val sounds get() = runner?.sounds
    @Volatile private var engine: String? = null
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
    private val speed by lazy { Speed(this, { Screen.stats().fps }, { second.display?.refreshRate ?: 0f }) { allowed } }
    private var relative = false
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val entry = Library.load().firstOrNull { it.id == intent.getStringExtra("game") }?.let { if (intent.hasExtra("battleye")) it.copy(battleye = intent.getBooleanExtra("battleye", false)) else it }
            ?.let { g -> val how = intent.getStringExtra("how"); if (how == null) g else g.copy(origin = g.origin?.copy(options = g.origin.options + ("start" to how) + ("offline" to if (intent.getBooleanExtra("offline", false)) "on" else "off"))) }
            ?.let { g -> intent.getStringExtra("join")?.let { s -> runCatching { com.directgames.stores.ServerJoin.with(g, s) }.onFailure { android.util.Log.w("DirectGames", "join", it) }.getOrNull() } ?: g }
        if (entry == null) { finish(); return }
        game = entry
        longStart = !desktop && Fixes.long(Fixes.of(entry)) && runCatching { begun(entry).readText() }.getOrNull() != begunWith(entry)
        com.directgames.core.Move.screens[this] = entry.id
        Handling.now = Handling.of(entry)
        turnTo()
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
                    second.display?.let { Screen.turn(it.rotation) }
                    Screen.surface(h.surface, width, height)
                }
                override fun surfaceDestroyed(h: SurfaceHolder) = Screen.surface(null, 0, 0)
            })
            setOnTouchListener { _, e -> touch(e); true }
            setOnGenericMotionListener { _, e -> mouse(e) }
            setOnCapturedPointerListener { _, e -> captured(e); true }
        }
        buttons = OnScreen(this, { s -> if (inGame && buttons.layout.pad) pads?.screen(s) }, finger, { relative || Handling.now.touchpad || !buttons.layout.pad }, { keyboard() }) { pads?.release(); buttons.release(); menu = true }
        buttons.layout = Layout.of(entry.layout)
        buttons.other = { layout(if (buttons.layout.pad) Layout.KEYS else Layout.PAD) }
        buttons.visibility = View.GONE
        val counter = Hud(this, Phone.current.shortName, Components.chosen(PartType.WINE, entry.parts[PartType.WINE])?.name ?: "", entry.hudPlace ?: Settings.hudPlace) { x, y ->
            // Each game keeps its own place; a new game starts with the last one.
            if (upright) Settings.hudUp = x to y
            else { Settings.hudPlace = x to y; keep { it.copy(hudPlace = x to y) } }
        }
        counter.holder.visibility = View.GONE
        hud = counter
        lay(FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(buttons, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(counter.holder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) { stood(r - l, b - t); post { fit() } } }
        }) { GameOverlay(this) }
        view.requestFocus()

        val (w, h) = points
        modes = readModes()
        val hz = rates.max()
        if (!Screen.start(Runner.SOCKET, w, h, hz, Hdr.nits(this))) { problem = "The screen could not be started"; loading = false; return }
        limit = entry.limit ?: Settings.limit
        getSystemService(DisplayManager::class.java).registerDisplayListener(watcher, ui)
        clip.addPrimaryClipChangedListener(clipChanged)
        pace()
        Screen.shape(pressed(entry.shape))
        Screen.enlarge(!desktop)
        options(entry)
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

    /** Shaders are being built before the start; the user may not want to wait. */
    var skips by mutableStateOf(false); private set
    @Volatile private var skipped = false
    fun skip() { skipped = true; skips = false }

    /** After a new driver a game's shaders are built before it starts, not while it is played. */
    private fun shaders(entry: GameEntry) {
        val driver = Components.chosen(PartType.DRIVER, entry.parts[PartType.DRIVER]) ?: return
        skipped = false
        ui.post { bar = null }
        try {
            com.directgames.core.Shaders.prepare(entry, Runner.caches(entry), driver) { f -> ui.post { skips = !skipped; step = "Preparing shaders"; progress = f }; !skipped && !ending }
        } catch (e: Exception) { android.util.Log.w("DirectGames", "shaders", e) }
        ui.post { skips = false; step = ""; progress = 0f }
    }

    /** Both the saves here and those in the cloud are new: the user says which count. */
    class Question(val here: Long, val there: Long) { internal val answer = java.util.concurrent.CompletableFuture<CloudSaves.Side>() }
    var question by mutableStateOf<Question?>(null); private set
    fun answer(s: CloudSaves.Side) { question?.answer?.complete(s); question = null }

    private fun saves(entry: GameEntry, choose: Boolean) {
        if (!CloudSaves.on(entry) || !Launch.online(this)) return
        ui.post { step = "Syncing saves with ${CloudSaves.keeper(entry).title}" }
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
    override val shop get() = game?.takeIf { !desktop && (it.origin?.store == StoreId.STEAM || it.origin?.store == StoreId.GOG) }?.let { com.directgames.ui.StorePage(steam, it.origin!!.app, it.name) }
    private fun chime() {
        runCatching { android.media.MediaPlayer.create(this, com.directgames.R.raw.unlocked, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(), 0)?.apply { setVolume(0.6f, 0.6f); setOnCompletionListener { it.release() }; start() } }
    }
    /** Why Steam would not have it. */
    @Volatile private var refused: String? = null
    private val news = { s: StoreId, what: String, o: org.json.JSONObject ->
        // The card comes at once; Steam is told beside it.
        if (s == StoreId.EA && what == "achievement") game?.let { g -> thread(name = "earned") { Ea.earned(g, o.optString("id")) } }
        if (s == game?.origin?.store || s == StoreId.UBISOFT || s == StoreId.EA) ui.post { when (what) {
            "achievement" -> if (Settings.popups) { notes += Note(o.optString("name"), o.optString("text"), o.optString("icon"), earned = true); chime() }
            "message" -> if (!menu && Settings.popups) notes += Note(o.optString("name"), o.optString("text"), null)
            "start" -> if (!leaving) { if (o.optBoolean("wrong")) refused = o.optString("text"); if (loading) step = o.optString("text") }
        } }
        Unit
    }

    private fun missing(r: Runner) = r.missing() != null

    private fun play(chosen: GameEntry, extra: Set<WindowsPart> = emptySet()) {
        var entry = chosen
        try {
            if (com.directgames.core.BattlEye.on(chosen)) {
                com.directgames.core.BattlEye.bring(Launch.online(this)) { t, f -> ui.post { step = t; progress = f } }
                ui.post { step = ""; progress = 0f }
                entry = com.directgames.core.BattlEye.with(chosen)
            }
            if (com.directgames.core.EasyAntiCheat.on(chosen)) {
                com.directgames.core.EasyAntiCheat.bring(Launch.online(this)) { t, f -> ui.post { step = t; progress = f } }
                ui.post { step = ""; progress = 0f }
                entry = com.directgames.core.EasyAntiCheat.with(chosen)
                slow = true
            }
            fetch(Runner.windowsParts(entry) + extra)
            if (ending) { ui.post { finish() }; return }
            if (intent.getStringExtra("program") == null && !desktop) shaders(entry)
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
            val writer = java.util.concurrent.Executors.newSingleThreadExecutor { t -> Thread(t, "controller log").apply { isDaemon = true } }
            val trace = r.record.dir?.let { d ->
                fun put(t: String) = writer.execute { runCatching { java.io.File(d, "controller.txt").appendText(t + "\n") } }
                put("\n== What the game was handed")
                PadTrace(::put)
            }
            // The buttons on the screen are there before the game is, too: some games look for a controller only once, at their start.
            // Those of a start before this one would keep the place the game's vibration is sent to.
            ui.post { pads?.close(); pads = Pads(this, trace = trace, keys = PadKeys.ToGame { if (inGame) keyboard() }).apply { connect(first = r.asksSteam || buttons.layout.pad && touchButtons()) } }
            if (intent.hasExtra("join") && intent.getStringExtra("join") != null) thread(name = "join", isDaemon = true) { runCatching { com.directgames.stores.ServerJoin.knock(entry, { runner === r && !ending }, { still || menu || away }) } }
            if (ending) r.stop()
            // Wine's desktop stays open when the game is gone, so the game itself is watched.
            val watch = com.directgames.core.StartWatch()
            var over = false
            var again = false
            // Kept here: the count goes with the game's window.
            var frames = 0L
            // The screen keeps the count of the start before this one until the game shows something.
            val old = Screen.stats().let { if (it.games == 0) it.frames else 0L }
            var learned = extra.isEmpty() || program != null || desktop
            var unseen = 0L; var hides = 0
            while (r.isAlive() && !over) {
                Thread.sleep(1000)
                if (still) continue
                val s = Screen.stats()
                // It draws, but has made its window small before anything was to be seen. There is no taskbar to bring it back.
                // Black windows it paints meanwhile do not count.
                hides = if (s.firstMs == 0L && !s.windows && s.hidden > unseen) hides + 1 else 0
                unseen = s.hidden
                if (hides == 4 && !ending && !desktop && program == null && com.directgames.core.DirectX.hides(entry)) { again = true; break }
                if (s.games > 0 || s.frames != old) frames = maxOf(frames, s.frames)
                // With what the start before this one was missing it runs. From now on the game gets it at once.
                if (!learned && Runner.wentWell(frames)) { learned = true; Runner.learn(entry.folder, extra) }
                val early = System.currentTimeMillis() - began < 8_000
                over = watch.over(s.windows || r.gameRuns(), r.starting(), early)
            }
            android.util.Log.i("DirectGames", "start: $watch")
            // The log names a file we can bring: get it and try once more.
            val missing = r.missing()
            val lacking = missing?.takeIf { !again && !ending && !desktop && Runner.failed(frames, r.crashed()) && it !in extra && it !in Runner.windowsParts(entry) }
            val shown = frames > 0 && !again && lacking == null
            if (shown || ending) ui.post { closing() }
            val why = if (again) "it has hidden its window; once more with another DirectDraw" else refused ?: lacks?.takeIf { missing(r) } ?: r.reason(java.io.File(entry.exe).parentFile)
            if (entry.origin?.store == StoreId.XBOX && entry.origin.options["saves"] == "on" && !desktop && program == null) {
                ui.post { step = "Syncing saves with Xbox" }
                runCatching { Shelf.store(StoreId.XBOX).ask("saves", Launch.args(entry).put("wine", r.toJson().get("wine")).put("env", r.toJson().get("env")), "saves") }.onFailure { android.util.Log.w("DirectGames", "saves", it) }
                ui.post { step = CLOSING }
            }
            r.stop()
            if (entry.origin?.store == StoreId.GOG) runCatching { Shelf.store(StoreId.GOG).ask("ended") }
            if (Ea.on(entry)) Ea.ended()
            if (Ubisoft.on(entry)) Ubisoft.ended()
            if (Rockstar.on(entry)) Rockstar.ended(entry)
            trace?.end(android.os.SystemClock.elapsedRealtime())
            writer.shutdown()
            runCatching { writer.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) }
            if (shown && !desktop && program == null) Components.chosen(PartType.DRIVER, entry.parts[PartType.DRIVER])?.let { d -> runCatching { com.directgames.core.Shaders.played(Runner.caches(entry), d) }.onFailure { android.util.Log.w("DirectGames", "shaders", it) } }
            Logs.end(this, r.record, entry, frames, if (ending) ended else if (shown) "by itself" else why)
            if (again && !ending) {
                runner = null
                play(entry, extra)
                return
            }
            if (lacking != null && !ending) {
                runner = null
                // It may have shown a picture already, and the loading screen was gone. Without [bar] it stays until the new start has its own.
                ui.post { menu = false; loading = true; hudOn = false; bar = null }
                play(entry, extra + lacking)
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
            if (Rockstar.on(entry)) Rockstar.ended(entry)
            if (entry.origin != null && entry.origin.store in setOf(StoreId.STEAM, StoreId.XBOX, StoreId.GOG)) runCatching { Shelf.store(entry.origin.store).ask("ended", Launch.args(entry)) }
            if (runner == null && !ending) Logs.failed(this, entry, e)
            // What Android says about files ("symlink failed: ENOENT") helps nobody; it stands in the log.
            val said = e.message?.takeIf { e is java.io.IOException && e !is java.nio.file.FileSystemException } ?: if (runner == null) "Windows could not be set up" else "The game did not start"
            ui.post { if (ending) finish() else { problem = said; loading = false } }
        }
    }

    fun tasks() = runner?.tasks().orEmpty().onEach { it.window = Screen.windowed(it.pid) }
    private val metrics by lazy { com.winlator.star.widget.HudMetrics(applicationContext) }
    fun load() = load(metrics.snapshot())
    private fun load(s: com.winlator.star.widget.HudMetrics.Snapshot): com.directgames.core.Load {
        val n = maxOf(s.perCoreClockMhz.size, Runtime.getRuntime().availableProcessors())
        val cores = runner?.cores(n)
        return com.directgames.core.Load(
            cores?.average()?.toFloat(), s.cpuTempC, List(n) { com.directgames.core.Load.Core(cores?.get(it), s.perCoreClockMhz.getOrElse(it) { 0 }) },
            Phone.current.shortName, s.gpuPercent?.let { it / 100f }, s.gpuClockMhz, s.gpuTempC,
            tasks().sumOf { it.memory }, s.ramUsedBytes shr 20, s.ramTotalBytes shr 20,
        )
    }
    // ---- held upright: the picture at the top, the buttons below it (as in retro/RetroScreen.kt)

    var upright by mutableStateOf(false); private set
    /** The size the game was started with. */
    private val points by lazy { Runner.size(game!!).split('x').map { it.toInt() }.let { it[0] to it[1] } }
    private val dp get() = resources.displayMetrics.density
    /** Where the picture ends, in dp. */
    private var end = 0f
    private var hudAt = -1f

    fun turn(v: String?) { keep { it.copy(turn = v) }; turnTo() }
    private fun turnTo() { requestedOrientation = when (Runner.turn(game)) { "auto" -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER; "up" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE } }

    private fun buttonsNow(): Layout = if (!upright) Layout.of(game?.layout) else when (val l = game?.layoutUp) { null, Layout.PAD -> Upright.pc { end }; Layout.KEYS -> Upright.pcKeys { end }; else -> Layout.of(l).takeIf { it.own } ?: Upright.pc { end } }

    private fun stood(w: Int, h: Int) {
        val now = h > w; if (now == upright) return
        upright = now
        pads?.release(); buttons.release(); pads?.screen(null)
        buttons.layout = buttonsNow()
        if (now) buttons.picture = view
        hudAt = -1f
        if (!now) hud?.turn(game?.hudPlace ?: Settings.hudPlace) else Settings.hudUp?.let { hud?.turn(it) }
    }

    private fun fit() {
        val w = stage.width; val h = stage.height
        if (w <= 0 || h <= 0) return
        val p = view.layoutParams as FrameLayout.LayoutParams
        val ratio = GameEntry.ratio(game?.shape)
        if (!upright) {
            val (a, b) = if (ratio == null) MATCH_PARENT to MATCH_PARENT else if (w > h * ratio) (h * ratio).roundToInt() to h else w to (w / ratio).roundToInt()
            if (p.width != a || p.height != b || p.topMargin != 0) view.layoutParams = p.apply { width = a; height = b; topMargin = 0; gravity = Gravity.CENTER }
            buttons.picture = if (ratio == null) null else view
            return
        }
        val top = stage.rootWindowInsets?.displayCutout?.safeInsetTop ?: 0
        // A controller needs no room; on the screen the buttons get theirs first.
        val size = Handling.now.touchSize / 100f
        val room = if (buttons.visibility == View.VISIBLE) ((if (buttons.layout.pad) Upright.pc.room(w / dp, size) else keysUpRoom(w / dp, size)) * dp).roundToInt() else 0
        val free = (h - top - room).coerceAtLeast(h / 3)
        val a = ratio ?: if (game?.shape == 0) points.first.toFloat() / points.second else null
        val whole = if (a == null) free else (w / a).roundToInt()
        val high = minOf(whole, free)
        val wide = if (a != null && whole > free) (free * a).roundToInt() else w
        if (p.width != wide || p.height != high || p.topMargin != top) view.layoutParams = p.apply { width = wide; height = high; topMargin = top; gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        val low = (top + high) / dp
        if (low != end) { end = low; buttons.build() }
        // Its own place upright: below the picture where the buttons leave room, else in the corner.
        if (Settings.hudUp == null) { val shown = buttons.visibility == View.VISIBLE; val y = if ((!shown || buttons.layout.pad) && Upright.gap((h - top - high - room) / dp, shown) > 84) top + high + 8 * dp else top + 4 * dp; if (y != hudAt) { hudAt = y; hud?.turn(4 * dp to y) } }
    }

    // ---- the other screen

    override fun closeMenu() { menu = false }
    override val deck get() = Deck.of(game?.deck)
    override fun deck(all: List<Big>) = keep { it.copy(deck = Deck.text(all)) }
    override var secondOwn: String?
        get() = game?.second
        set(v) = keep { it.copy(second = v) }
    override fun pads() = pads
    override val gameName get() = game?.name.orEmpty()
    override fun pad(s: PadState?) { if (inGame || s == null) pads?.screen(s) }
    override fun typeHere() = keyboard()
    override val busy get() = loading || problem != null || editor != null || tuner != null
    override val halted get() = paused
    override fun goOn() = resume()
    override val art get() = game?.let { it.art.takeIf { f -> f.isFile } ?: it.picture() }
    override fun reading() = Screen.stats().let { (if (it.made) it.shown else it.fps) to it.slowMs }
    override fun numbers(): Numbers { val s = metrics.snapshot(); return Numbers.of(s, load(s).busy) }
    @Composable override fun MenuHere(modifier: Modifier) = MenuBody(this, modifier, beside = true)
    @Composable override fun Switches(row: RowScope, more: (String) -> Unit) = with(row) {
        LimitQuick(limits(), allowed, { more("Frames") }) { choose(it) }
        LookQuicks(game?.look ?: Look(), more) { look(it) }
    }

    /** The frame limits that make sense now, "none" first where there may be none. */
    fun limits(): List<Int> {
        val g = game ?: return listOf(0)
        val usable = rates.filter { it.roundToInt() == g.hz }.ifEmpty { rates }
        return if (g.look.making) Pace.steps(g.look.times, usable).map { it.fps } else listOf(0) + Pace.limits(usable)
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
        val screen = view.let { "${it.width} × ${it.height}" }
        return listOfNotNull(
            if (s.games > 0) "Draws with" to Screen.Stats.name(s.api) + if (s.hdr) " HDR" else "" else null,
            "Resolution" to (if (s.width > 0) "${s.width} × ${s.height} → " else "") + "$screen · ${Math.round(second.display?.refreshRate ?: 0f)} Hz",
        ) + runner?.facts.orEmpty()
    }
    fun start(what: List<String>) {
        menu = false
        runner?.let { r -> thread(name = "task") { runCatching { r.start(what) }.onFailure { android.util.Log.w("DirectGames", "task", it) } } }
    }
    /** Shows the program instead of the menu. */
    fun front(t: com.directgames.core.Task) { Screen.front(t.pid); closeMenu() }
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
            crawls(s)
            if (s.fps > 0 && !paused) reach.add(System.currentTimeMillis(), s.fps, allowed)
            openGl = s.openGl
            drawing = s.games > 0
            engine = if (s.games > 0) Screen.Stats.name(s.api) + (if (s.hdr) " HDR" else "") else null
            exchange(s)
            if (loading && !ending && !leaving) bar?.let { l ->
                val now = System.currentTimeMillis()
                // A game with a long start shows an empty window first. One that stays may have something to say.
                val there = s.games > 0 && (!slow || s.frames > 1) || s.windows && (!slow || now - startedAt > 120_000)
                if (fetching || question != null) startedAt = now
                else if (fullAt == 0L) {
                    progress = l.at(now - startedAt, there, s.built)
                    if (there && !preparing(s)) { l.done(s.built); progress = 1f; fullAt = now }
                } else if (now - fullAt >= 100) { loading = false; step = ""; longUntil = now + LONG_MS; if (!desktop) hudOn = true }
            }
            if (longStart && !loading && System.currentTimeMillis() > longUntil) longStarted()
            speed.tell(if (paused || leaving || ending || problem != null) Speed.State.NONE else if (loading) Speed.State.STARTING else Speed.State.PLAYING)
            // What was still starting when the user left.
            if (away) pause()
            showButtons()
            // On the desktop there is nothing to count until a game runs in it.
            if (desktop && !loading && !paused) hudOn = s.games > 0
            dress()
            engine?.let { e ->
                val label = if (s.made) "$e + ${Look.MADE[game?.look?.made ?: 0]}" else e
                if (label != shownEngine) { shownEngine = label; hud?.engine(label) }
            }
            relative = s.relative
            pads?.gyro(inGame && !away && !leaving && !ending, display?.rotation ?: 0) { x, y -> Screen.pointer(Screen.MOVE, x.toFloat(), y.toFloat(), 0) }
            // A game that turns the view with the mouse gets all of it; the menu gets it back.
            val hold = relative && inGame && hasMouse() && !second.swapped
            if (hold != view.hasPointerCapture()) { if (hold) view.requestPointerCapture() else view.releasePointerCapture() }
            if (!away || !paused) ui.postDelayed(this, 100)
        }
    }

    /** Since when the game has been very slow, and how often the log has got a look at it. */
    private var slowSince = 0L
    private var slowLooks = 0
    private val opened = System.currentTimeMillis()

    /** A game that crawls for eight seconds gets its threads looked at for the log, three times at most. */
    private fun crawls(s: Screen.Stats) {
        val now = System.currentTimeMillis()
        if (s.games == 0 || s.fps >= 5 || s.frames < 30 || !inGame || paused || loading) { slowSince = now; return }
        if (now - slowSince < 8000 || slowLooks >= 3) return
        slowSince = now + 20_000
        slowLooks++
        val r = runner ?: return
        val dir = r.record?.dir ?: return
        thread(name = "slow") { runCatching { java.io.File(dir, "slow.txt").appendText("== ${(now - opened) / 1000} s after the start, ${"%.1f".format(java.util.Locale.US, s.fps)} pictures a second\n" + r.slow() + "\n") } }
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
        hudOn = false
        hold(true)
    }

    fun resume() {
        if (!paused) return
        paused = false
        covered = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!desktop) hudOn = true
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
            if (typing > 0) { if (Handling.now.autoKeyboard && inGame && writes?.typing != true && !hasKeys() && System.currentTimeMillis() - pressedAt < 1500) { keyboard(); called = true } }
            else if (called) { called = false; writes?.typing = false; getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(hand.windowToken, 0) }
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
    /** Easy Anti-Cheat comes before the game, and takes its time. */
    @Volatile private var slow = false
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
        return s.building > 0 || bar?.few != true && now - builtAt < 800
    }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { t -> Thread(t, "controller log").apply { isDaemon = true } }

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
        game?.let(::options)
        game?.let(::applyLook)
    }

    override fun moved() {
        super.moved()
        modes = readModes()
        pace()
        if (inGame) menuInFront(false) else if (menu) { menuPlace.requestFocus(); lost++ }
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
        prefer(modes.firstOrNull { it.refreshRate == want }?.modeId ?: 0)
        this.shown = shown
        Screen.refresh(second.display?.refreshRate ?: want, shown.toFloat())
    }

    private var shown = 0
    /** The frame limit in force, 0 = none. */
    private var allowed = 0
    private val watcher = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { second.display?.takeIf { it.displayId == id }?.let { Screen.refresh(it.refreshRate, shown.toFloat()); Screen.turn(it.rotation) } }
    }
    /** With pictures made in between, a game's own vsync only costs: one that misses 60 falls to 30 at once. The app keeps the time then. */
    private fun options(g: GameEntry) = Screen.options(if (g.vsync == 0 && g.look.making) 2 else g.vsync, g.graph)
    fun vsync(v: Int) { keep { it.copy(vsync = v) }; game?.let(::options) }
    fun graph(on: Boolean) { keep { it.copy(graph = on) }; game?.let(::options) }
    /** Upscaling, effects and frame generation, changed at once. */
    fun look(l: Look) { keep { it.with(l) }; limit = game?.limit ?: Settings.limit; pace(); game?.let(::options); game?.let(::applyLook) }

    private fun applyLook(g: GameEntry) = writer.execute {
        val shaders = if (g.look.made == Look.LSFG) runCatching { Lossless.ready() }.getOrNull() else null
        val made = if (g.look.made == Look.LSFG && shaders == null) 0 else g.look.made
        val driver = Components.chosen(PartType.DRIVER, g.lookDriver ?: g.parts[PartType.DRIVER])
        PackedPictures.here(g)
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

    fun shape(v: Int) { keep { it.copy(shape = v) }; Screen.shape(pressed(v)); fit() }
    /** The view has the shape then, and the picture fills it. */
    private fun pressed(shape: Int) = if (GameEntry.ratio(shape) != null) 1 else shape
    /** Counts from the next start: Windows' display keeps its size while a game runs. */
    fun size(v: String?) { keep { it.copy(size = v) }; Toast.makeText(this, "Counts from the next start of the game", Toast.LENGTH_LONG).show() }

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

    /** Something draws; on the desktop that is a game started there. */
    private var drawing = false

    private val connected = Steady()
    private fun touchButtons() = OnScreen.wanted(Handling.now.touchButtons, connected.now(InputDevice.getDeviceIds().any { Pads.isPad(InputDevice.getDevice(it)) } || hasMouse() && hasKeys()))

    private fun showButtons() {
        val want = !second.far && !loading && !paused && problem == null && tuner == null && (arranging || !menu && OnScreen.fits(desktop, drawing)) && touchButtons()
        if (want != (buttons.visibility == View.VISIBLE)) {
            if (!want) buttons.release()
            buttons.visibility = if (want) View.VISIBLE else View.GONE
            // While the menu is open the picture stays as it is.
            if (upright && !menu) fit()
        }
        val used = want || menu && touching && Handling.now.touchButtons != "off"
        if (used != touching) { touching = used; if (!used) pads?.screen(null) }
    }

    fun redrawButtons() { if (upright) fit(); buttons.build() }

    /** Which buttons are on the screen in this game. */
    val layout get() = if (upright) game?.layoutUp ?: Layout.PAD else game?.layout
    fun layout(id: String?) { buttons.release(); pads?.screen(null); keep { if (upright) it.copy(layoutUp = id) else it.copy(layout = id) }; buttons.layout = buttonsNow(); if (upright) fit() }

    /** The buttons are being changed. */
    var editor by mutableStateOf<LayoutEditor?>(null); private set
    private val arranging get() = editor != null

    /** The game is being measured for aiming with the phone (Gyro.kt). */
    var tuner by mutableStateOf<Tuner?>(null); private set
    var tunerStep by mutableStateOf(Tuner.Step.READY); private set
    /** How far the app has come by itself, 0 to 1. */
    var tunerPart by mutableFloatStateOf(0f); private set
    private var watchedFrom = 0L
    private var tunerAt = 0L

    fun measureGyro() {
        menu = false
        pads?.release(); buttons.release()
        tunerStep = Tuner.Step.READY
        tuner = Tuner(Handling.now.gyro == "mouse")
        tunerPart = 0f
        showButtons()
        tunerAt = 0L
        ui.post(measuring)
    }

    private val measuring = object : Runnable {
        private var owed = 0f
        override fun run() {
            val t = tuner ?: return
            val now = android.os.SystemClock.uptimeMillis()
            if (away || paused || ending || leaving) { stopMeasuring(); return }
            val watch = tunerStep == Tuner.Step.WATCH
            val x = if (watch) watched(now) else t.drive(now)
            if (tuner == null) return
            if (Handling.now.gyro == "mouse") {
                if (tunerAt > 0) owed += x * Tuner.PACE * (now - tunerAt) / 1000f
                val n = owed.toInt(); owed -= n
                if (n != 0) Screen.pointer(Screen.MOVE, n.toFloat(), 0f, 0)
                pads?.force(if (watch || t.running) 0f else null)
            } else pads?.force(if (watch || t.running) x else null)
            tunerAt = now
            if (tunerStep != Tuner.Step.WATCH && tunerStep != Tuner.Step.DONE) tunerStep = t.step
            ui.postDelayed(this, 8)
        }
    }

    /** What the app sees in the pictures; when that is not enough, the player is asked. */
    private fun watched(now: Long): Float {
        val v = FloatArray(8)
        Screen.turning(v)
        tunerPart = v[1]
        val how = Handling.now
        if (v[2] == 1f) {
            if (how.gyro == "mouse") how.gyroSteps = (Tuner.PACE / v[4] * 100).roundToInt().coerceAtLeast(1)
            else { how.gyroSkip = (v[3] * 100).roundToInt(); how.gyroTop = v[4].roundToInt().coerceAtLeast(1); how.gyroCurve = (v[5] * 100).roundToInt() }
            endWatching()
            tunerStep = Tuner.Step.DONE
            return 0f
        }
        // An HDR game's pictures do not come by.
        if (v[2] > 1f || v[7] == 0f && now - watchedFrom > 3000) { endWatching(); tuner?.press(now); tunerStep = tuner?.step ?: Tuner.Step.FAILED; return 0f }
        return v[0]
    }

    private fun endWatching() { Screen.turner(0); game?.let(::applyLook) }

    /** A, or a touch anywhere. */
    fun markGyro() {
        val t = tuner ?: return
        if (tunerStep == Tuner.Step.DONE || tunerStep == Tuner.Step.FAILED) { stopMeasuring(); return }
        if (tunerStep == Tuner.Step.WATCH) return
        if (tunerStep == Tuner.Step.READY) {
            Screen.turner(if (Handling.now.gyro == "mouse") 2 else 1)
            game?.let(::applyLook)
            watchedFrom = android.os.SystemClock.uptimeMillis()
            tunerStep = Tuner.Step.WATCH
            return
        }
        t.press(android.os.SystemClock.uptimeMillis())
        tunerStep = t.step
        if (t.step != Tuner.Step.DONE) return
        val how = Handling.now
        if (how.gyro == "mouse") how.gyroSteps = (t.steps * 100).roundToInt().coerceAtLeast(1)
        else { how.gyroSkip = (t.dead * 100).roundToInt(); how.gyroTop = t.top.roundToInt().coerceAtLeast(1); how.gyroCurve = (t.curve * 100).roundToInt() }
        pads?.force(null)
    }

    fun stopMeasuring() { if (tunerStep == Tuner.Step.WATCH) endWatching(); pads?.force(null); tuner = null; showButtons(); hand.requestFocus() }

    fun editLayout() {
        menu = false
        val (w, h) = buttons.sizeDp
        val l = buttons.layout
        if (!l.own && w > 0) layout(Layout.copy(l, w, h).id)
        editor = LayoutEditor(buttons) { editor = null; showButtons() }
        showButtons()
    }

    fun keyboard() {
        menu = false
        menuInFront(false)
        hand.requestFocus()
        writes?.typing = true
        called = false
        getSystemService(InputMethodManager::class.java).let { it.restartInput(hand); it.showSoftInput(hand, 0) }
    }

    private fun closing() {
        menu = false
        leaving = true
        loading = true
        step = CLOSING
        hudOn = false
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
            ui.post { hudOn = false }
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
        com.directgames.core.Move.screens -= this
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
        // What is let go from now on another window hears of.
        if (focus) { window.whole(); offerClip() } else pads?.release()
    }

    // ---- input

    private val inGame get() = !menu && !paused && problem == null && editor == null && tuner == null && !loading

    /** Something in the menu is selected; [lost] goes up when a button finds nothing selected. */
    override var selected = false
    override var lost by mutableIntStateOf(0); private set

    /**
     * While the menu is open the game's view must not take the buttons: after a screenshot or a
     * touch Android gives them to the first view that wants them.
     */
    override fun menuInFront(open: Boolean) {
        keysTo(open)
        if (!open) {
            selected = false
            lines.forEachIndexed { t, l -> l.last?.let { if (it != Settings.menuLine(t)) Settings.setMenuLine(t, it) } }
        }
    }

    private var select = false
    private var start = false

    /** Whether the last press of "back" began in the game. One that closed the menu ends in the game, too, and would open it again. */
    private var backInGame = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (down && e.keyCode == KeyEvent.KEYCODE_BACK) backInGame = inGame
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
            if (!down && inGame) { pads?.release(); menu = true } else if (!down && menu) { picks.open = null; menu = false; hand.requestFocus() }
            return true
        }
        if (!inGame) {
            if (loading && problem == null && (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B)) {
                if (!down && !leaving) { if (question != null) answer(CloudSaves.Side.NEITHER) else quit() }
                return true
            }
            if (tuner != null) {
                if (e.keyCode == KeyEvent.KEYCODE_VOLUME_UP || e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e)
                if (down && e.repeatCount == 0) when (e.keyCode) {
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> markGyro()
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> stopMeasuring()
                }
                return true
            }
            editor?.let { ed -> if (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B) { if (e.action == KeyEvent.ACTION_UP) ed.done(); return true } }
            if (sheetThere) return second.press(e)
            if (menu && down && e.repeatCount == 0 && (e.keyCode == KeyEvent.KEYCODE_BUTTON_B || e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                if (picks.open != null) picks.open = null else { menu = false; hand.requestFocus() }
                return true
            }
            if (paused && (e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_BUTTON_B)) { if (e.action == KeyEvent.ACTION_UP) resume(); return true }
            // A touch or a screenshot takes the selection away; the next button brings it back to the same line.
            if (!selected && Pads.isPad(e.device)) {
                if (down && e.repeatCount == 0) { menuPlace.requestFocus(); lost++ }
                return true
            }
            if (menuThere(e)) return second.press(e)
            return super.dispatchKeyEvent(e)
        }
        if (down) longRead()
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER -> return super.dispatchKeyEvent(e)
            KeyEvent.KEYCODE_BACK -> {
                // Some mice send "back" for their second button.
                if (e.source and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE) return true
                if (!down && backInGame) { pads?.release(); menu = true }
                return true
            }
        }
        if (Pads.isPad(e.device) && pads?.key(e) == true) return true
        return Keys.send(e) || super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (inGame && e.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK && e.action == MotionEvent.ACTION_MOVE) return pads?.motion(e) ?: true
        return super.dispatchGenericMotionEvent(e)
    }

    private fun hasKeys() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let { d -> !d.isVirtual && d.isExternal && d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true }
    private fun hasMouse() = InputDevice.getDeviceIds().any { InputDevice.getDevice(it)?.let { d -> !d.isVirtual && d.sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE } == true }

    private val finger = Touch(Screen::pointer, { ms, then -> ui.postDelayed(then, ms) }) { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }

    /** A key or a finger takes the text away, but not before it can have been read. */
    private fun longRead() { if (longStart && !loading && System.currentTimeMillis() > longUntil - LONG_MS + 15_000) longStarted() }

    private fun touch(e: MotionEvent) {
        longRead()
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
