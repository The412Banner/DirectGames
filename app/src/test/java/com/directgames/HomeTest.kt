package com.directgames

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.directgames.core.*
import com.directgames.stores.*
import com.directgames.ui.AppTheme
import com.directgames.ui.GameOptions
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The library with games of all stores, the stores' page and the sheets around them, upright and sideways. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class HomeTest(private val name: String, private val screen: String) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun screens() = listOf(arrayOf("wide", "w832dp-h468dp-land-xhdpi"), arrayOf("tall", "w400dp-h860dp-port-xhdpi")).filter { System.getProperty("screen") in setOf(null, it[0]) }
    }

    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var scene: ActivityScenario<MainActivity>

    private fun art(to: File, w: Int, h: Int, a: Int, b: Int) {
        to.parentFile!!.mkdirs()
        val p = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(p).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP) })
        to.outputStream().use { p.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private var watch: Thread? = null

    /** Now and then a test never ends; then this says where it stands. */
    private fun watch() {
        watch = Thread {
            try { Thread.sleep(60_000) } catch (_: InterruptedException) { return@Thread }
val main = Thread.getAllStackTraces().keys.first { it.name.startsWith("SDK") }
            val seen = HashMap<String, Int>()
            repeat(1500) { main.stackTrace.map { "$it" }.filter { "directgames" in it || "compose" in it && "test" !in it }.toSet().forEach { seen.merge(it, 1, Int::plus) }; Thread.sleep(4) }
            File("build/shots").apply { mkdirs() }.resolve("stuck-$name.txt").writeText(seen.entries.sortedByDescending { it.value }.joinToString("\n") { "${it.value} ${it.key}" } + "\n\n" + main.stackTrace.joinToString("\n"))
        }.apply { isDaemon = true; start() }
    }

    @Before fun fill() {
        watch()
        RuntimeEnvironment.setQualifiers(screen)
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        app.applicationInfo.nativeLibraryDir = "/tmp"
        Paths.init(app)
        Settings.art = "flat"
        Settings.filter = "All"; Settings.xbox = "All"
        Components.pretend = true
        Artwork.pretend = { throw java.io.IOException("no net") }
        Details.offer = { _, _ -> throw java.io.IOException("no store") }
        val here = listOf(GameEntry("g1", "DiRT Showdown", "/storage/AAAA-BBBB/Games/dirt/showdown.exe", lastPlayed = 3, origin = Origin(StoreId.STEAM, "201700"), artDate = Long.MAX_VALUE),
            GameEntry("g2", "Streets of Rage Remake", "/storage/emulated/0/sorr/SorR.exe", lastPlayed = 2, artDate = Long.MAX_VALUE), GameEntry("a1", "Some Android game", "", app = "x.y", lastPlayed = 1, artDate = Long.MAX_VALUE))
        for (g in here) Library.put(g)
        art(here[0].cover, 200, 300, 0xFFB91C1C.toInt(), 0xFFF59E0B.toInt()); art(here[1].cover, 200, 300, 0xFF1D4ED8.toInt(), 0xFF22D3EE.toInt())
        fun own(s: StoreId, vararg t: String) {
            // Read a moment ago, so that nobody is asked.
            File(Paths.files, "stores/${s.name.lowercase()}-games.json").apply { parentFile!!.mkdirs(); writeText("[]") }
            Shelf.accounts[s] = "player"; Shelf.owned[s] = t.mapIndexed { i, n -> Owned(s, JSONObject().put("app", "$i").put("title", n)) } }
        own(StoreId.STEAM, "Half-Life", "Portal 2", "Brawlhalla"); own(StoreId.EPIC, "Alan Wake"); own(StoreId.GOG, "Citadel", "ELDERBORN"); own(StoreId.XBOX, "Balatro", "Forza Horizon 5", "Halo 5")
        Shelf.owned[StoreId.XBOX] = Shelf.owned[StoreId.XBOX]!!.zip(listOf("""{"content":"x","access":"gamepass","cloud":null}""", """{"content":"y","access":"owned","cloud":"C5"}""", """{"access":"gamepass","cloud":"H5"}""")) { o, d -> Owned(StoreId.XBOX, o.json.put("data", JSONObject(d))) }
        for (l in Shelf.owned.values) for ((i, o) in l.withIndex()) art(Shelf.entry(o).cover, 200, 300, 0xFF4C1D95.toInt() + i * 0x2000, 0xFF111827.toInt())
        Shelf.pretend("online")
        Downloads.items.clear()
        scene = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun close() { watch?.interrupt(); Artwork.pretend = null; scene.close(); Shelf.accounts.clear(); Shelf.owned.clear(); Downloads.items.clear() }

    private fun shot(what: String) = scene.onActivity { a ->
        // Sheets are windows of their own; the last one lies on top.
        val views = Class.forName("android.view.WindowManagerGlobal").run { val g = getMethod("getInstance").invoke(null); @Suppress("UNCHECKED_CAST") (getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<android.view.View>) }
        val v0 = a.window.decorView
        val b = Bitmap.createBitmap(v0.width, v0.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        views.forEachIndexed { i, v -> if (i > 0) c.drawColor(0x99000000.toInt()); v.draw(c) }
        File("build/shots").apply { mkdirs() }.resolve("home-$name-$what.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** A store that is not chosen shows only its sign. */
    private fun store(name: String) { rule.onAllNodes((hasContentDescription(w(name)) or hasText(w(name))) and hasClickAction()).onFirst().performClick(); rule.waitForIdle() }

    @Test fun `all pages`() {
        shot("games")
        rule.onNodeWithContentDescription("GOG").assertExists()
        store("Epic")
        shot("epic")
        // What is not installed is installed from its page.
        rule.onAllNodesWithText("Install").assertCountEquals(0)
        rule.onNodeWithText("Details").performClick(); rule.waitForIdle(); rule.onNodeWithText("Install").assertExists(); press(android.view.KeyEvent.KEYCODE_BACK)
        rule.onAllNodesWithText("Stores").onFirst().performClick(); rule.waitForIdle(); shot("stores")
        rule.onNodeWithText("Steam").performClick(); rule.waitForIdle(); shot("stores-steam")
        rule.onNodeWithText("Friends").assertExists()
    }

    @Test fun `ports to Android are found, explained and offered`() {
        fun port(id: String, name: String, downloads: Long, text: String, needs: List<com.directgames.ports.PortCatalog.DataNeed>, vararg makers: String, dual: Boolean = false) = com.directgames.ports.PortCatalog.Port(id, name, name, emptyList(), "pc", "recomp", text, null, emptyList(),
            makers.map { com.directgames.ports.PortCatalog.Apk("$it/$id", null, "https://x.y/a.apk", "a.apk", 48_000_000, null, "v1.2", "2026-12-01T10:00:00Z", "org.$it.$id", setOf("aa"), dualScreen = dual, downloads = downloads, rating = 4.5) }, needs, emptyList(), 26, true, emptySet(), listOf("recompa"), downloads, "2026-11-01", "https://github.com/x/$id")
        fun need(text: String, path: String? = null) = com.directgames.ports.PortCatalog.DataNeed("data", "Game files", text, if (path != null) com.directgames.ports.PortCatalog.Delivery.SHARED_FOLDER else com.directgames.ports.PortCatalog.Delivery.IN_APP_PICKER, path, null, true)
        val all = listOf(port("halflife", "Half-Life", 129_000, "Runs **Half-Life** natively. Sign in to Steam for the files. Steam Cloud saves and controllers work. Achievements are not supported.", listOf(need("Copy the folder `valve` to `xash`.", "xash")), "alice", "bob", dual = true),
            port("wake", "Alan Wake", 8_000, "A recompilation with touch controls.", listOf(need("Choose the game's folder in the app."))), port("skyrim", "The Elder Scrolls V: Skyrim", 90_000, "Bethesda's game on Android.", listOf(need(""))))
        val ports = com.directgames.ports.Ports
        val was = ports.load
        ports.load = { _, _ -> all }
        fun wait(text: String) = rule.waitUntil(8_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        try {
            rule.onAllNodesWithText("Recomps").onFirst().performClick(); wait("Skyrim"); settle(); shot("ports")
            assertEquals(setOf("halflife", "wake"), ports.found.keys)
            rule.onNodeWithText("Your games").performClick(); rule.waitForIdle()
            rule.onNodeWithText("The Elder Scrolls V: Skyrim").assertDoesNotExist(); shot("ports-yours")
            rule.onAllNodesWithText("Half-Life").onFirst().performClick(); wait("Not installed"); settle(); shot("ports-setup")
            rule.onNodeWithText("Install · ", substring = true).assertExists()
            // The app's own folder is where the files go, from Steam where the account has the game.
            rule.onNodeWithText("The app's folder").assertExists(); rule.onNodeWithText("Download from Steam").assertExists()
            rule.onNodeWithText("What works").performClick(); rule.waitForIdle(); shot("ports-works")
            for (x in listOf("Steam sign-in", "Achievements", "In the app itself", "With DirectGames", "Save folder")) rule.onNodeWithText(x).assertExists()
            rule.onNodeWithText("No").assertExists()
            rule.onNodeWithText("About").performClick(); rule.waitForIdle(); shot("ports-about"); rule.onNodeWithText("Recompa").assertExists()
            press(android.view.KeyEvent.KEYCODE_BACK)
            // A game says that there is one.
            rule.onAllNodesWithText("Games").onFirst().performClick(); rule.waitForIdle(); store("Epic")
            rule.onNodeWithText("Details").performClick(); rule.waitForIdle(); shot("ports-details")
            rule.onNodeWithText("Android port").performClick(); wait("Choose the game's folder"); shot("ports-from-game")
        } finally { ports.load = was; ports.list = emptyList(); ports.found = emptyMap(); ports.installed = emptyMap() }
    }

    @Test fun `Xbox drops down its kinds, and a game says how it is played`() {
        fun chip() = rule.onNode(hasClickAction() and (hasContentDescription("Xbox") or (hasText("Xbox", substring = true) and hasText("▾", substring = true)))).performClick().also { rule.waitForIdle() }
        fun page(game: String, vararg has: String) {
            rule.onNodeWithContentDescription(game).run { performScrollTo(); performClick() }; rule.waitForIdle()
            rule.onNodeWithText("Details").performClick(); rule.waitForIdle()
            for (b in listOf("Stream", "Install", "Play")) rule.onAllNodesWithText(b).filter(hasClickAction()).run { val n = fetchSemanticsNodes().size; assertEquals("$game: $b", b in has, n > 0) }
            shot("xbox-" + game.substringBefore(' ').lowercase())
            press(android.view.KeyEvent.KEYCODE_BACK)
        }
        chip()
        shot("xbox-kinds")
        for ((k, n) in listOf("Owned" to 1, "Game Pass" to 2, "Installed" to 0, "Cloud" to 2)) rule.onNode(hasText(k) and hasText("$n") and hasClickAction()).assertExists()
        rule.onNode(hasText("Cloud") and hasText("2")).performClick(); rule.waitForIdle()
        rule.onNodeWithText("Xbox: Cloud", substring = true).assertExists()
        rule.onNodeWithContentDescription("Balatro").assertDoesNotExist()
        page("Forza Horizon 5", "Stream", "Install")
        page("Halo 5", "Stream")
        chip(); rule.onNode(hasText("Game Pass") and hasText("2")).performClick(); rule.waitForIdle()
        page("Balatro", "Install")
        assertEquals("Game Pass", Settings.xbox)
        // A stream can be kept with the installed games.
        chip(); rule.onNode(hasText("Cloud") and hasText("2")).performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Halo 5").run { performScrollTo(); performClick() }; rule.waitForIdle()
        rule.onNodeWithText("Details").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Pin").performClick(); rule.waitForIdle(); shot("xbox-pinned")
        rule.onNodeWithText("Unpin").assertExists(); assertEquals(1, Settings.streams.size)
        press(android.view.KeyEvent.KEYCODE_BACK)
        // Upright the chosen store has pushed it out of sight.
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Installed")); rule.waitForIdle()
        rule.onAllNodesWithText("Installed").onFirst().performClick(); rule.waitForIdle(); shot("xbox-kept")
        rule.onNodeWithContentDescription("Halo 5").assertExists(); rule.onNodeWithContentDescription("Forza Horizon 5").assertDoesNotExist()
        Settings.streams = emptyMap()
    }

    /** Sixty streamed games of many letters, and wide pictures for the first ones. */
    private fun many() {
        val names = listOf("33 Immortals", "9 Kings") + (0 until 58).map { i -> "${'A' + i * 26 / 58}${listOf("bsolum", "vowed", "quarium of the Old Kings", "round")[i % 4]} ${i + 1}" }
        val all = names.mapIndexed { i, n -> Owned(StoreId.XBOX, JSONObject().put("app", "m$i").put("title", n).put("data", JSONObject("""{"content":"x","access":"gamepass","cloud":${if (i % 5 == 4) "null" else "\"C$i\""}}"""))) }
        Shelf.owned[StoreId.XBOX] = all
        for ((i, o) in all.withIndex()) art(Shelf.entry(o).cover, 200, 300, android.graphics.Color.HSVToColor(floatArrayOf(i * 47f % 360, 0.7f, 0.8f)), 0xFF111827.toInt())
        for (i in 0..12) Shelf.entry(all[i]).art.writeBytes(scenery(1280, 720, i))
        Library.load().first { it.id == "g1" }.art.writeBytes(scenery(1920, 620, 1)); Library.load().first { it.id == "g2" }.art.writeBytes(scenery(1920, 620, 2))
        rule.waitForIdle()
    }

    private fun layout(name: String) { rule.onNodeWithContentDescription("Layout").performClick(); rule.waitForIdle(); rule.onNodeWithText(name).performClick(); rule.waitForIdle(); rule.onNodeWithText("✕").performClick(); rule.waitForIdle() }

    @Test fun `the library has five layouts`() {
        many()
        try {
            rule.onNodeWithContentDescription("Layout").performClick(); rule.waitForIdle(); shot("layouts")
            for (l in GameLayout.entries) rule.onNodeWithText(l.title).assertExists()
            // Only what the phone is held like now changes.
            rule.onNodeWithText("Rows").performClick(); rule.waitForIdle()
            assertEquals(listOf(GameLayout.ROWS, GameLayout.SHELF), listOf(name == "wide", name != "wide").map(Settings::gameLayout))
            rule.onNodeWithText("A–Z").assertDoesNotExist()
            rule.onNodeWithText(if (name == "wide") "Portrait" else "Landscape").performClick(); rule.waitForIdle(); shot("layouts-other")
            rule.onNodeWithText("A–Z").assertExists()
            rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
            for (l in GameLayout.entries) {
                val n = l.name.lowercase()
                layout(l.title); settle(); shot("$n-all")
                for (t in listOf("Play", "Options", "Details")) if (t != "Options" || name == "wide" || l != GameLayout.WALL) fits(t)
                store("Xbox"); press(android.view.KeyEvent.KEYCODE_BACK); settle(); shot("$n-xbox")
                rule.onAllNodesWithText("Stream").onFirst().assertIsDisplayed()
                rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("All")); rule.waitForIdle()
                rule.onAllNodesWithText("All").onFirst().performClick(); rule.waitForIdle()
            }
        } finally { for (w in listOf(true, false)) Settings.setGameLayout(w, GameLayout.SHELF) }
    }

    @Test fun `letters bring the games`() {
        many()
        try {
            store("Xbox"); press(android.view.KeyEvent.KEYCODE_BACK)
            for (l in listOf(GameLayout.SHELF, GameLayout.WALL, GameLayout.LIST)) {
                layout(l.title)
                rule.onNodeWithText("M").performClick(); rule.waitForIdle(); settle(); shot("letter-${l.name.lowercase()}")
                assertTrue(l.title, rule.onAllNodes(hasText("M", substring = true) or hasContentDescription("M", substring = true)).fetchSemanticsNodes().size > 1)
                // The triggers go on from there.
                rule.runOnUiThread { scene.onActivity { it.turn.intValue++ } }; rule.waitForIdle(); settle()
                val now = Shelf.owned[StoreId.XBOX]!!.map { it.title }.filter { it.startsWith("N") }.min()
                rule.waitUntil(5_000) { rule.onAllNodes(hasText(now) or hasContentDescription(now)).fetchSemanticsNodes().isNotEmpty() }
                // Without them, for this layout alone.
                rule.onNodeWithContentDescription("Layout").performClick(); rule.waitForIdle(); rule.onNodeWithText("A–Z").performClick(); rule.waitForIdle(); rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
                assertEquals(false, Settings.letters(l)); rule.onNodeWithText("Q").assertDoesNotExist(); shot("letterless-${l.name.lowercase()}")
            }
        } finally { for (l in GameLayout.entries) Settings.setLetters(l, true); for (w in listOf(true, false)) Settings.setGameLayout(w, GameLayout.SHELF) }
    }

    @Test fun `the showcase with a controller`() {
        many()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        try {
            // The page takes over how it is used when it opens.
            scene.close(); scene = ActivityScenario.launch(MainActivity::class.java); rule.waitForIdle()
            fun where() = rule.onAllNodes(isFocused()).fetchSemanticsNodes().map { n -> n.config.map { (k, v) -> "${k.name}=$v" }.filter { "Text=" in it || "Description" in it } }.toString()
            fun on(n: String) = runCatching { rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and hasContentDescription(n)).fetchSemanticsNodes().isNotEmpty() } }.onFailure { shot("showcase-lost"); throw AssertionError("the focus is not on $n but ${where()}") }
            on("DiRT Showdown")
            layout("Showcase")
            on("DiRT Showdown")
            press(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); settle(); on("Streets of Rage Remake"); shot("showcase-next")
            press(android.view.KeyEvent.KEYCODE_DPAD_DOWN); rule.onNodeWithText("Play").assertIsFocused()
            press(android.view.KeyEvent.KEYCODE_DPAD_UP); on("Streets of Rage Remake")
            press(android.view.KeyEvent.KEYCODE_DPAD_LEFT); settle(); on("DiRT Showdown")
            press(android.view.KeyEvent.KEYCODE_DPAD_LEFT); settle(); on("DiRT Showdown")
            press(android.view.KeyEvent.KEYCODE_DPAD_CENTER); rule.onNodeWithText("SteamLite").assertExists(); press(android.view.KeyEvent.KEYCODE_BACK)
            // The others keep it, too, when they change and when a letter is jumped to.
            for (l in listOf(GameLayout.WALL, GameLayout.LIST, GameLayout.ROWS, GameLayout.SHELF)) {
                layout(l.title); val name = if (l == GameLayout.LIST) hasText("DiRT Showdown") else hasContentDescription("DiRT Showdown")
                runCatching { rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and name).fetchSemanticsNodes().isNotEmpty() } }.onFailure { throw AssertionError("$l: the focus is on ${where()}") }
                if (!l.letters) continue
                scene.onActivity { it.turn.intValue++ }; rule.waitForIdle(); settle()
                val first = if (l == GameLayout.LIST) hasText("33 Immortals") else hasContentDescription("33 Immortals")
                runCatching { rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and first).fetchSemanticsNodes().isNotEmpty() } }.onFailure { throw AssertionError("$l, next letter: the focus is on ${where()}") }
                scene.onActivity { it.turn.intValue-- }; rule.waitForIdle(); settle()
            }
        } finally { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(true); for (w in listOf(true, false)) Settings.setGameLayout(w, GameLayout.SHELF) }
    }

    private fun speaks(l: String) { com.directgames.core.Words.take(l, File("src/main/text/words/$l.json").readText()); rule.waitForIdle() }
    private fun w(t: String) = com.directgames.core.Words.of(t)

    @Test fun `the pages in other languages`() {
        try {
            for (l in listOf("de", "ar", "ja", "ru")) {
                speaks(l)
                // The settings have a tab with the same name; the pages stand above it sideways and below it upright.
                rule.onAllNodesWithText(w("Games")).run { if (name == "tall") onLast() else onFirst() }.performClick(); rule.waitForIdle(); shot("$l-games")
                rule.onNodeWithText(w("Options")).performClick(); rule.waitForIdle(); shot("$l-options")
                val title = rule.onAllNodesWithText("DiRT Showdown").onLast().fetchSemanticsNode().boundsInRoot.center.x; val cross = rule.onNodeWithText("✕").fetchSemanticsNode().boundsInRoot.center.x
                assertEquals("$l: read from its own side", l == "ar", cross < title)
                rule.onAllNodesWithText(w("Store")).onFirst().performClick(); rule.waitForIdle(); shot("$l-options-store")
                rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
                rule.onAllNodesWithText(w("Settings")).onFirst().performClick(); rule.waitForIdle(); rule.onNodeWithText(w("App")).performClick(); rule.waitForIdle(); shot("$l-settings")
                rule.onNodeWithText(w("Language")).assertExists()
                rule.onNodeWithText(w("Device")).performClick(); rule.waitForIdle(); shot("$l-device")
                rule.onNodeWithText(w("Storage")).assertExists()
                rule.onNodeWithText(w("Controls")).performClick(); rule.waitForIdle(); shot("$l-controls")
            }
        } finally { com.directgames.core.Words.take("en", "{}") }
    }

    /** As on an AYN Odin 3 Portal. */
    private val phone = listOf(
        "Chip" to "Name=Snapdragon 8 Elite|Model=CQ8725S|Maker=QTI|Platform=sun|Hardware=qcom|Board=sun|SoC id=706 · SUN", "Graphics chip" to "Name=Adreno 830|Family=Adreno 8xx|Kernel name=Adreno830v2|Clock range=160 – 1100 MHz|Load=3 %|Temperature=41 °C|Driver for games=Turnip AIO 20261216-r2",
        "NPU" to "Name=Qualcomm Hexagon v79", "Processor" to "Cores=8|Prime=2 × Oryon · 1.02 GHz – 4.32 GHz|Performance=6 × Oryon · 0.38 GHz – 3.53 GHz|ABI=arm64-v8a", "Memory" to "Total=15.1 GB|Free=9.2 GB|Swap=4.0 GB|Page size=4 KB",
        "Storage" to "Internal storage=452.3 GB · 106.4 GB free|SD card=953.6 GB · 80.1 GB free", "Display" to "Resolution=1920 × 1080|Refresh rates=60, 120 Hz|HDR=HDR10, HLG|Brightest=420 nits", "Battery" to "Level=81 %|Plugged in=yes|Temperature=31 °C|Heat=Normal",
        "The phone's own Vulkan driver" to "Name=Adreno (TM) 830|API version=1.3.284|Driver=Qualcomm Technologies Inc. Adreno Vulkan Driver 512.800.72|Driver build=a5cbd7ebd9, I46ff5fc46f, 1740492483|PC textures (BC)=yes|VK_EXT_graphics_pipeline_library=yes|VK_KHR_ray_tracing_pipeline=no",
    ).map { (t, r) -> com.directgames.core.DeviceInfo.Section(t, r.split("|").map { it.substringBefore("=") to it.substringAfter("=") }) }

    @Test fun `the servers of a game are chosen by people, time and map`() {
        val dir = File(Paths.files, "csgo").apply { File(this, "csgo/maps").mkdirs(); File(this, "csgo.exe").writeText("MZ") }
        art(File(dir, "csgo/maps/de_dust2.jpg"), 320, 180, 0xFFD9B36C.toInt(), 0xFF6A8CB0.toInt()); art(File(dir, "csgo/maps/de_mirage.jpg"), 320, 180, 0xFFC98B4A.toInt(), 0xFF7EA7D0.toInt())
        val g = GameEntry("own-steam-4465480", "Counter-Strike: Global Offensive", File(dir, "csgo.exe").path, origin = Origin(StoreId.STEAM, "4465480", options = mapOf("place" to dir.path)))
        fun s(n: Int, name: String, map: String, players: Int, max: Int, bots: Int = 0, secure: Boolean = true, locked: Boolean = false) = JSONObject().put("at", "1.2.3.$n:27015").put("join", "1.2.3.$n:27015").put("name", name).put("map", map).put("players", players).put("bots", bots).put("max", max).put("ms", 0).put("secure", secure).put("locked", locked)
        val all = listOf(s(1, "\uD83D\uDD25\uD83D\uDD25 Elite.LeagueCs.Ro \u2605", "de_mirage", 22, 40), s(2, "Optix-9 Deathmatch", "de_dust2", 8, 64, 8), s(3, "ArcaneGame #1 Public", "workshop/125/de_dust2_xmas", 13, 40), s(4, "Invented", "de_mirage", 255, 255), s(5, "With a password", "de_mirage", 5, 10, locked = true), s(6, "BLACKDOLPHIN.NET #3", "surf_kitsune", 13, 40, secure = false), s(7, "Silent", "de_nuke", 9, 20))
        val times = mapOf(1 to 109, 2 to 38, 3 to 144, 6 to 71)
        val list = ServerList(g) { what, a -> if (what == "game_servers") { assertEquals(dir.path, a.getString("folder")); JSONObject().put("servers", org.json.JSONArray(all)) } else JSONObject().apply { a.getJSONArray("at").let { l -> (0 until l.length()).map(l::getString) }.forEach { at -> val n = at.substringAfter("1.2.3.").substringBefore(':').toIntOrNull(); times[n]?.let { ms -> put(at, all.first { it.getString("at") == at }.let { o -> JSONObject(o.toString()).put("ms", ms) }) } } } }
        var joined: GameServer? = null
        Settings.servers = emptySet(); Settings.serverRoom = false; Settings.serverPeople = false
        // Played on yesterday, and not in Steam's list today.
        Settings.keptServers = org.json.JSONArray(); KeptServers.keep(g.id, GameServer("9.9.9.9:27015", "9.9.9.9:27015", "Yesterday's", "de_dust2", 12, 0, 32, 40, true), 1000)
        scene.onActivity { a -> a.setContent { com.directgames.ui.AppTheme { com.directgames.ui.ServersPage(g, {}, list) { joined = it } } } }
        rule.waitUntil(10_000) { !list.loading && list.all != null && rule.onAllNodesWithText("109 ms").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        shot("servers")
        // No passwords, nothing impossible; who does not answer stays as Steam has it. Without the signs that are to draw the eye.
        rule.onNodeWithText("Elite.LeagueCs.Ro").assertExists(); rule.onNodeWithText("Invented").assertDoesNotExist(); rule.onNodeWithText("With a password").assertDoesNotExist(); rule.onNodeWithText("Silent").assertExists()
        rule.onNodeWithText("Optix-9 Deathmatch").assertExists()
        rule.onNodeWithText("Not empty").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(Settings.serverPeople)
        rule.onNodeWithText("Optix-9 Deathmatch").assertDoesNotExist()
        rule.onNodeWithText("Not empty").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Not full").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(Settings.serverRoom)
        rule.onNodeWithText("Near me").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Optix-9 Deathmatch").assertExists(); rule.onNodeWithText("BLACKDOLPHIN.NET #3").assertExists(); rule.onNodeWithText("Elite.LeagueCs.Ro").assertDoesNotExist()
        rule.onNodeWithText("Optix-9 Deathmatch").performTouchInput { longClick() }; rule.waitForIdle()
        assertEquals(setOf("own-steam-4465480|1.2.3.2:27015"), Settings.servers)
        rule.onNodeWithText("All").performScrollTo().performClick(); rule.waitForIdle()
        shot("servers-all")
        rule.onNodeWithText("History").performScrollTo().performClick(); rule.waitForIdle(); shot("servers-history")
        rule.onNodeWithText("Yesterday's").assertExists(); rule.onNodeWithText("Elite.LeagueCs.Ro").assertDoesNotExist()
        rule.onNodeWithText("All").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Map").performScrollTo().performClick(); rule.waitForIdle(); shot("servers-maps")
        rule.onAllNodesWithText("Dust II").onLast().performClick(); rule.waitForIdle()
        rule.onNodeWithText("ArcaneGame #1 Public").assertDoesNotExist()
        rule.onNodeWithText("Optix-9 Deathmatch").performClick(); rule.waitForIdle()
        assertEquals("1.2.3.2:27015", joined?.join)
        assertEquals(setOf("1.2.3.2:27015", "9.9.9.9:27015"), KeptServers.played(g.id).keys)
        Settings.servers = emptySet(); Settings.keptServers = org.json.JSONArray()
    }

    @Test fun `a server's star is left of it for a controller`() {
        val touch = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        touch.setInTouchMode(false)
        try {
            scene.close(); scene = ActivityScenario.launch(MainActivity::class.java); rule.waitForIdle()
            val g = GameEntry("own-steam-4465480", "Counter-Strike: Global Offensive", File(Paths.files, "csgo/csgo.exe").path, origin = Origin(StoreId.STEAM, "4465480", options = mapOf("place" to File(Paths.files, "csgo").path)))
            fun s(n: Int, name: String) = JSONObject().put("at", "1.2.3.$n:27015").put("name", name).put("map", "de_dust2").put("players", 30 - n).put("max", 40).put("ms", 40)
            val list = ServerList(g) { what, _ -> if (what == "game_servers") JSONObject().put("servers", org.json.JSONArray(listOf(s(1, "First"), s(2, "Second"), s(3, "Third")))) else JSONObject() }
            Settings.servers = emptySet(); Settings.keptServers = org.json.JSONArray(); Settings.serverRoom = false; Settings.serverPeople = false
            var joined: GameServer? = null
            scene.onActivity { a -> a.setContent { com.directgames.ui.AppTheme { com.directgames.ui.ServersPage(g, {}, list) { joined = it } } } }
            fun on(m: SemanticsMatcher) = runCatching { rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and m).fetchSemanticsNodes().isNotEmpty() } }.onFailure { shot("servers-lost"); throw AssertionError("the focus is not there") }
            on(hasText("First"))
            press(android.view.KeyEvent.KEYCODE_DPAD_DOWN); on(hasText("Second"))
            press(android.view.KeyEvent.KEYCODE_DPAD_LEFT); on(hasContentDescription("Favorites")); shot("servers-star")
            press(android.view.KeyEvent.KEYCODE_DPAD_CENTER); assertEquals(setOf("own-steam-4465480|1.2.3.2:27015"), Settings.servers); assertEquals(null, joined)
            // From star to star, and back to the server beside it.
            press(android.view.KeyEvent.KEYCODE_DPAD_DOWN); on(hasContentDescription("Favorites"))
            press(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); on(hasText("Third"))
            press(android.view.KeyEvent.KEYCODE_DPAD_CENTER); assertEquals("1.2.3.3:27015", joined?.join)
        } finally { touch.setInTouchMode(true); Settings.servers = emptySet(); Settings.keptServers = org.json.JSONArray() }
    }

    @Test fun `servers are remembered for their star or for having been played on`() {
        Settings.servers = emptySet(); Settings.keptServers = org.json.JSONArray()
        val kept = KeptServers
        fun s(n: Int) = GameServer("1.1.1.$n:1", "1.1.1.$n:1", "S$n", "de_dust2", 5, 0, 32, 20, true)
        kept.keep("g", s(0), 5); kept.keep("other", s(0), 7)
        for (n in 1..45) kept.keep("g", s(n), 100L + n)
        assertEquals(40, kept.of("g").size); assertEquals(1, kept.of("other").size)
        assertFalse("the oldest went", s(0).join in kept.played("g"))
        Settings.servers = setOf("g|1.1.1.50:1"); kept.keep("g", s(50)); assertEquals(41, kept.of("g").size); assertFalse("starred, not played", "1.1.1.50:1" in kept.played("g"))
        kept.keep("g", s(50), 900); assertEquals(900L, kept.played("g")["1.1.1.50:1"])
        kept.keep("g", s(50)); assertEquals("its star does not change when it was played on", 900L, kept.played("g")["1.1.1.50:1"])
        Settings.servers = emptySet(); kept.keep("g", s(51)); assertFalse(kept.of("g").any { it.first.join == "1.1.1.51:1" })
        Settings.keptServers = org.json.JSONArray()
    }

    @Test fun `the language and the phone's details`() {
        rule.onAllNodesWithText("Settings").onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Device").performClick(); rule.waitForIdle(); shot("device")
        com.directgames.core.DeviceInfo.pretend = phone
        rule.onNodeWithText("Device info").performClick(); rule.waitForIdle()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Processor").fetchSemanticsNodes().isNotEmpty() }
        val chip = rule.onNodeWithText("Chip").getUnclippedBoundsInRoot(); val graphics = rule.onNodeWithText("Graphics chip").getUnclippedBoundsInRoot()
        if (name == "wide") { assertEquals("side by side", chip.top.value, graphics.top.value, 1f); assertTrue(graphics.left > chip.right) } else assertTrue("one below the other", graphics.top > chip.bottom)
        shot("device-info")
        rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
        rule.onNodeWithText("App").performClick(); rule.waitForIdle(); shot("settings-app")
        rule.onNodeWithText("Language").performClick(); rule.waitForIdle(); shot("language")
        try {
            rule.onNodeWithText("Deutsch").performScrollTo().performClick(); rule.waitForIdle()
            assertEquals("de", com.directgames.core.Settings.language)
            rule.onNodeWithText("Sprache").assertExists()
            rule.onNodeWithText(w("Device")).performClick(); rule.waitForIdle()
            rule.onNodeWithText(w("Device info")).performClick(); rule.waitForIdle()
            rule.waitUntil(10_000) { rule.onAllNodesWithText(w("Processor")).fetchSemanticsNodes().isNotEmpty() }
            shot("de-device-info")
        } finally { com.directgames.core.Settings.language = ""; com.directgames.core.Words.take("en", "{}"); com.directgames.core.DeviceInfo.pretend = null }
    }

    @Test fun `a new version of the app shows itself where games are loading`() {
        val u = com.directgames.core.Updates
        fun now(s: com.directgames.core.Updates.State) { u.state = s; rule.waitForIdle() }
        try {
            u.found = com.directgames.core.Updates.New("0.5", "", 104_960_257, "", listOf("0.5" to listOf("Update from inside the app", "Versions with other names, for phones that hold games back", "Faster on Mali phones")))
            now(com.directgames.core.Updates.State.FOUND); shot("update")
            rule.onNodeWithText("Update").performClick(); rule.waitForIdle(); shot("update-open")
            for (t in listOf("DirectGames 0.5", "What is new", "Faster on Mali phones", "Ignore")) rule.onNodeWithText(t).assertExists()
            rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
            u.done = 45_000_000; u.speed = 12_400_000; now(com.directgames.core.Updates.State.LOADING)
            rule.onNodeWithText("42 %").performClick(); rule.waitForIdle(); shot("update-loading")
            rule.onNodeWithText("Downloads").assertExists()
            rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
            // Beside a game that is loading both have to fit.
            val o = Shelf.owned[StoreId.GOG]!!
            Downloads.items += Downloads.Item(o[0], File("/x/a"), null, emptyList(), false).apply { state = Downloads.State.PAUSED }
            rule.waitForIdle(); shot("update-both")
            rule.onNodeWithText("Paused").assertIsDisplayed()
            Downloads.items.clear(); now(com.directgames.core.Updates.State.READY)
            rule.onNodeWithText("Install").performClick(); rule.waitForIdle(); shot("update-ready")
            rule.onNodeWithText("Ready to install").assertExists()
            rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
            now(com.directgames.core.Updates.State.FOUND)
            rule.onNodeWithText("Update").performClick(); rule.waitForIdle(); rule.onNodeWithText("Ignore").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Update").assertDoesNotExist()
        } finally { u.found = null; u.done = 0; u.speed = 0 }
    }

    private fun until(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `mods have their place in a game's options`() {
        val dir = File(Paths.files.parentFile, "carbon").apply { deleteAll(); mkdirs() }
        val exe = File(dir, "nfsc.exe").apply { writeText("x") }
        val g = GameEntry("g9", "Need for Speed Carbon", exe.path, lastPlayed = 9, artDate = Long.MAX_VALUE)
        scene.onActivity { a -> a.setContent { AppTheme { GameOptions(a, g, {}) { it() } } } }; Library.put(g); rule.waitForIdle()
        until("None"); rule.onNodeWithText("Mods").performClick(); until("No mods found"); shot("mods-none")
        rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
        for (n in listOf("dinput8.dll", "version.dll", "scripts/Widescreen.asi")) File(dir, n).apply { parentFile!!.mkdirs(); writeText("x") }
        com.directgames.core.Mods.add(exe, File(dir.parentFile, "Carbon HD.zip").also { f -> java.util.zip.ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("tracks/a.bun")); z.write(1) } })
        rule.onNodeWithText("Mods").performClick(); until("dinput8.dll"); until("Carbon HD")
        rule.onNodeWithText("version.dll").performScrollTo().performClick(); rule.waitUntil(10_000) { File(dir, "version.dll.off").isFile }; until("Off"); shot("mods")
        rule.onNodeWithText("Use mods").performScrollTo().performClick(); rule.waitUntil(10_000) { !File(dir, "dinput8.dll").exists() && !File(dir, "scripts/Widescreen.asi").exists() }
        rule.waitForIdle(); rule.onNodeWithText("Use mods").performScrollTo().performClick(); rule.waitUntil(10_000) { File(dir, "dinput8.dll").isFile && File(dir, "scripts/Widescreen.asi").isFile }; assertFalse(File(dir, "version.dll").exists())
        rule.onNodeWithText("Carbon HD").performScrollTo().performClick(); until("Use this mod"); shot("mod-added"); rule.onNodeWithText("Remove").performClick(); until("Remove Carbon HD?"); rule.onNodeWithText("Remove").performClick(); rule.waitUntil(10_000) { !File(dir, "tracks").exists() }
        rule.onNodeWithText("✕").performClick(); until("3 found"); shot("options-mods")
    }

    private fun File.deleteAll() { listFiles()?.forEach { if (it.isDirectory) it.deleteAll() else it.delete() }; delete() }

    @Test fun `mods of Nexus Mods can be looked through without an account`() {
        val dir = File(Paths.files.parentFile, "carbon").apply { deleteAll(); mkdirs() }
        val g = GameEntry("g9", "Need for Speed Carbon", File(dir, "nfsc.exe").apply { writeText("x") }.path, lastPlayed = 9, artDate = Long.MAX_VALUE)
        val asked = java.util.Collections.synchronizedList(ArrayList<String>()); val before = Nexus.ask; val places = com.directgames.core.NexusGet.places
        fun mod(i: Int, n: String) = """{"modId":$i,"name":"$n","summary":"Widescreen, new textures and a longer view.","author":"Somebody","version":"1.$i","downloads":${i * 12345},"endorsements":${i * 321},"thumbnailUrl":null,"pictureUrl":null,"updatedAt":"2026-12-0${i}T10:00:00Z"}"""
        Nexus.ask = { url, text, _ ->
            val t = text.orEmpty(); asked += "$url $t"
            if ("games(" in t) """{"data":{"games":{"nodes":[{"id":3972,"name":"Need for Speed: Carbon","domainName":"needforspeedcarbon","modCount":55}]}}}"""
            else if ("modFiles" in t) """{"data":{"modFiles":[{"fileId":7,"name":"Redux full","version":"3.0","category":"MAIN","sizeInBytes":"734003200","date":1700000000,"description":"Everything","uri":"redux.7z"},{"fileId":6,"name":"Old","version":"2","category":"OLD_VERSION","sizeInBytes":"1","date":1,"description":"","uri":"o.zip"}],"mod":{"description":"[b]Redux[/b]<br />All &amp; more","modRequirements":{"nexusRequirements":{"nodes":[{"modId":"2","modName":"Mod Menu","gameId":"3972","notes":"","externalRequirement":false}]}}}}}"""
            else """{"data":{"mods":{"totalCount":3,"nodes":[${mod(1, "Need for Speed Carbon Redux")},${mod(2, "Mod Menu")}]}}}"""
        }
        Nexus.shown = false
        try {
            Library.put(g); scene.onActivity { a -> a.setContent { AppTheme { GameOptions(a, g, {}) { it() } } } }; rule.waitForIdle()
            rule.onNodeWithText("Mods").performClick(); until("No mods found"); rule.onNodeWithText("Nexus Mods").performClick(); until("Need for Speed Carbon Redux"); shot("nexus")
            rule.onNodeWithText("Need for Speed: Carbon").assertExists(); rule.onNodeWithText("More").assertExists(); assertTrue(asked.none { "adultContent\":[{\"value\":false" !in it && "mods(filter" in it })
            rule.onNodeWithText("Need for Speed Carbon Redux").performClick(); until("Redux full 3.0"); shot("nexus-mod"); rule.onNodeWithText("Mod Menu").assertExists(); rule.onNodeWithText("Redux\nAll & more").assertExists(); rule.onAllNodesWithText("Old", substring = true).assertCountEquals(0)
            // Loaded with the phone's browser: the app finds the file and installs it.
            val down = File(dir.parentFile, "down").apply { deleteAll(); mkdirs() }; com.directgames.core.NexusGet.places = { listOf(down) }
            rule.onNodeWithText("Redux full 3.0").performScrollTo().performClick(); until("Download the file on the page that opens, then come back. The app installs it by itself."); shot("nexus-get")
            var opened: String? = null
            rule.waitUntil(10_000) { scene.onActivity { a -> org.robolectric.Shadows.shadowOf(a.application).nextStartedActivity?.let { opened = it.dataString } }; opened != null }; assertEquals("https://www.nexusmods.com/needforspeedcarbon/mods/1?tab=files&file_id=7", opened)
            java.util.zip.ZipOutputStream(File(down, "Redux-1-3-0-1700000000.zip").outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("scripts/redux.asi")); z.write(5) }
            rule.waitUntil(20_000) { File(dir, "scripts/redux.asi").isFile }; until("Need for Speed Carbon Redux"); rule.onNodeWithText("Use mods").assertExists(); shot("nexus-there")
            val a = com.directgames.core.Mods.added(File(dir, "nfsc.exe")).single(); assertEquals(listOf(7, 1), listOf(a.nexus!!.getInt("file"), a.nexus!!.getInt("mod")))
        } finally { Nexus.ask = before; com.directgames.core.NexusGet.places = places }
    }

    @Test fun `a search without a result leads back to the games`() {
        fun search(t: String) { rule.onAllNodesWithContentDescription("Search").onFirst().performClick(); rule.waitForIdle(); rule.onNode(hasSetTextAction()).performTextReplacement(t); rule.onNodeWithText("Done").performClick(); rule.waitForIdle() }
        search("need for speed"); shot("nothing-found")
        rule.onNodeWithText("Nothing found for “need for speed”").assertIsDisplayed(); rule.onNodeWithText("Search all my stores").assertDoesNotExist()
        rule.onNodeWithText("Show all games").performClick(); rule.waitForIdle(); rule.onNodeWithText("Show all games").assertDoesNotExist(); rule.onAllNodesWithText("DiRT Showdown").onFirst().assertExists()
        // Among the installed ones only; the stores have it.
        rule.onNodeWithText("Installed").performClick(); rule.waitForIdle(); search("brawl"); shot("nothing-found-installed")
        rule.onNodeWithText("Search all my stores").performClick(); rule.waitForIdle(); rule.onAllNodesWithText("Brawlhalla").onFirst().assertExists()
    }

    @Test fun `a new driver says so for seven seconds`() {
        val r = com.directgames.core.Recommended
        try {
            r.news = "Banners B"; rule.waitForIdle(); rule.onNodeWithText("Driver updated").assertIsDisplayed(); shot("driver-updated")
            rule.mainClock.advanceTimeBy(6_000); rule.waitForIdle(); rule.onNodeWithText("Driver updated").assertIsDisplayed()
            rule.mainClock.advanceTimeBy(1_500); rule.waitForIdle(); rule.onNodeWithText("Driver updated").assertDoesNotExist(); assertNull(r.news)
            // A tap takes it away at once.
            r.news = "Banners C"; rule.waitForIdle(); rule.onNodeWithText("Driver updated").performClick(); rule.waitForIdle(); rule.onNodeWithText("Driver updated").assertDoesNotExist()
        } finally { r.news = null }
    }

    @Test fun `the cog beside Steam opens its servers`() {
        SteamServers.pretend = true
        SteamServers.take(JSONObject("""{"chosen":"","fastest":{"id":"fra1","ms":38},"places":[{"id":"iad1","country":"US","city":"Virginia"},{"id":"fra1","country":"DE","city":"Frankfurt"},{"id":"lhr1","country":"GB","city":"London"},{"id":"sgp1","country":"SG","city":"Singapore"},{"id":"dxb1","country":"AE","city":"Dubai"},{"id":"tyo1","country":"JP","city":"Tokyo"},{"id":"lim1","country":"PE","city":"Lima"}]}"""))
        SteamServers.took(JSONObject("""{"iad1":126,"fra1":38,"lhr1":57,"sgp1":171,"tyo1":264}""")); SteamServers.says("open")
        rule.onNodeWithContentDescription("Steam connection").assertDoesNotExist()
        store("Steam"); shot("cog")
        rule.onNodeWithContentDescription("Steam connection").performClick(); rule.waitForIdle(); shot("connection")
        for (t in listOf("Test servers", "Test network", "Good for online games", "Frankfurt, 38 ms")) rule.onNodeWithText(t).assertExists()
        rule.onNodeWithText("Server").performClick(); rule.waitForIdle(); shot("connection-servers")
        rule.onNodeWithText("Germany, Frankfurt").assertExists(); rule.onAllNodesWithText("No answer").onFirst().assertExists()
        rule.onNodeWithText("Japan, Tokyo").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("tyo1", SteamServers.chosen)
        rule.onNodeWithText("Japan, Tokyo").assertExists(); shot("connection-chosen")
        SteamServers.says("strict")
        try { speaks("de"); shot("connection-de") } finally { com.directgames.core.Words.take("en", "{}"); SteamServers.choose("") }
        rule.waitForIdle()
        rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("Stores").onFirst().performClick(); rule.waitForIdle(); shot("stores-cog")
        rule.onNodeWithContentDescription("Steam connection").assertExists()
    }

    @Test fun `a Steam game asks how to start`() {
        rule.onNodeWithText("Play").performClick(); rule.waitForIdle()
        shot("start")
        for (t in listOf("SteamLite", "Goldberg", "Game .exe", "Remember")) rule.onNodeWithText(t).assertExists()
    }

    @Test fun `a Rockstar game from Steam asks for Steam or Rockstar only`() {
        val exe = File(Paths.files, "gta/PlayGTAV.exe").apply { parentFile!!.mkdirs(); writeText("x") }
        File(exe.parentFile, "title.rgl").writeText("x")
        // "exe" is no way for these: it asks as if nothing was chosen.
        Library.change("g1") { it.copy(exe = exe.path, origin = Origin(StoreId.STEAM, "271590", options = mapOf("start" to "exe", "offline" to "on"))) }
        Shelf.accounts[StoreId.ROCKSTAR] = "player"
        try {
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle(); shot("start-rockstar")
            for (t in listOf("Rockstar only", "Remember")) rule.onNodeWithText(t).assertExists()
            for (t in listOf("SteamLite", "Goldberg", "Game .exe", "Start offline", "BattlEye")) rule.onNodeWithText(t).assertDoesNotExist()
            rule.onNodeWithText("Rockstar only").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Start").performClick(); rule.waitForIdle()
            assertEquals("goldberg" to "off", Library.load().first { it.id == "g1" }.origin!!.options.let { it["start"] to it["offline"] })
        } finally { Shelf.accounts.remove(StoreId.ROCKSTAR); exe.parentFile!!.deleteRecursively() }
    }

    @Test fun `GTA V asks for Story Mode or GTA Online`() {
        val exe = File(Paths.files, "gta5/PlayGTAV.exe").apply { parentFile!!.mkdirs(); writeText("x") }
        File(exe.parentFile, "title.rgl").writeText("x"); File(exe.parentFile, "BattlEye").mkdirs(); File(exe.parentFile, "BattlEye/BEClient_x64.dll").writeText("x")
        // How it starts was chosen before; what is played is asked all the same.
        Library.change("g1") { it.copy(exe = exe.path, origin = Origin(StoreId.STEAM, "271590", options = mapOf("start" to "goldberg"))) }
        Shelf.accounts[StoreId.ROCKSTAR] = "player"
        try {
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle(); shot("start-gta-story")
            for (t in listOf("GTA Online", "Rockstar only")) rule.onNodeWithText(t).assertExists(); rule.onAllNodesWithText("Story Mode").assertCountEquals(2)
            rule.onNodeWithText("BattlEye").assertDoesNotExist()
            rule.onNodeWithText("GTA Online").performClick(); rule.waitForIdle(); shot("start-gta-online")
            rule.onNodeWithText("Start").performClick(); rule.waitForIdle()
            // Asked again the next time, unless it is to be remembered.
            assertEquals(null, Library.load().first { it.id == "g1" }.battleye)
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Remember").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Start").performClick(); rule.waitForIdle()
            assertEquals(false to "goldberg", Library.load().first { it.id == "g1" }.let { it.battleye to it.origin!!.options["start"] })
        } finally { Shelf.accounts.remove(StoreId.ROCKSTAR); exe.parentFile!!.deleteRecursively() }
    }

    @Test fun `a game with BattlEye asks for that, too`() {
        val exe = File(Paths.files, "unt/Unturned_BE.exe").apply { parentFile!!.mkdirs(); writeText("x") }
        File(exe.parentFile, "BattlEye").mkdirs(); File(exe.parentFile, "BattlEye/BEClient_x64.dll").writeText("x")
        Library.change("g1") { it.copy(exe = exe.path, origin = Origin(StoreId.STEAM, "304930")) }
        try {
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle(); shot("start-battleye")
            rule.onNodeWithText("BattlEye").assertExists().performClick(); rule.waitForIdle()
            rule.onNodeWithText("Start").performClick(); rule.waitForIdle()
            assertEquals(false, Library.load().first { it.id == "g1" }.battleye)
        } finally { exe.parentFile!!.deleteRecursively() }
    }

    @Test fun `a game is put on the home screen and started from there`() {
        val c = ApplicationProvider.getApplicationContext<android.app.Application>()
        val app = org.robolectric.Shadows.shadowOf(c)
        val pins = c.getSystemService(android.content.pm.ShortcutManager::class.java)
        fun options() { rule.onNodeWithText("Options").performClick(); rule.waitForIdle() }
        fun next() = generateSequence { app.nextStartedActivity }.firstOrNull { it.component?.className == "com.directgames.play.GameActivity" }?.getStringExtra("game")
        fun nothing() { rule.waitForIdle(); Thread.sleep(500); rule.waitForIdle(); assertEquals(null, next()) }
        fun starts(id: String) { var now: String? = null; rule.waitUntil(8_000) { now = now ?: next(); now != null }; assertEquals(id, now) }
        org.robolectric.Shadows.shadowOf(pins).setIsRequestPinShortcutSupported(false)
        options(); rule.onNodeWithText("Add to home screen").assertDoesNotExist(); rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
        org.robolectric.Shadows.shadowOf(pins).setIsRequestPinShortcutSupported(true)
        options(); rule.onNodeWithText("Add to home screen").performScrollTo().performClick()
        rule.waitUntil(5_000) { pins.pinnedShortcuts.isNotEmpty() }
        val sign = pins.pinnedShortcuts.single()
        assertEquals("DiRT Showdown", sign.shortLabel.toString()); assertEquals("g1", sign.intent!!.getStringExtra("game")); assertEquals(MainActivity::class.java.name, sign.intent!!.component!!.className)
        rule.onNodeWithText("✕").performClick(); nothing()
        // The app was closed.
        val tap = HomeScreen.intent(c, Library.load().first { it.id == "g2" })
        scene.close(); scene = ActivityScenario.launch(tap)
        starts("g2")
        // It has been started; coming back to the app does not start it again.
        scene.recreate(); nothing()
        // The app was open, on another page.
        scene.onActivity { it.page.intValue = 5; org.robolectric.util.ReflectionHelpers.callInstanceMethod<Any?>(android.app.Activity::class.java, it, "onNewIntent", org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.content.Intent::class.java, tap)) }
        starts("g2"); scene.onActivity { assertEquals(0, it.page.intValue) }
        // Opened again from the recent apps.
        scene.close(); scene = ActivityScenario.launch(android.content.Intent(tap).addFlags(android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)); nothing()
        // The game is gone.
        Library.remove(Library.load().first { it.id == "g2" }, deleteSaves = false)
        scene.close(); scene = ActivityScenario.launch(tap)
        rule.waitUntil(8_000) { org.robolectric.shadows.ShadowToast.getTextOfLatestToast() == "Streets of Rage Remake is no longer installed" }; nothing()
    }

    @Test fun `a game added by hand starts without a sign-in at Ubisoft or EA`() {
        val exe = File(Paths.files, "crew/TheCrew2.exe").apply { parentFile!!.mkdirs(); writeText("x") }
        File(exe.parentFile, "uplay_r1_loader64.dll").writeText("x")
        File(exe.parentFile, "__Installer/LOC").mkdirs(); File(exe.parentFile, "__Installer/installerdata.xml").writeText("<game/>")
        Library.change("g1") { it.copy(exe = exe.path, origin = null) }
        val app = org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
        val known = listOf(StoreId.UBISOFT, StoreId.EA).associateWith { Shelf.accounts.remove(it) }
        try {
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            while (app.nextStartedActivity != null) Unit
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle()
            assertEquals("com.directgames.play.GameActivity", app.nextStartedActivity?.component?.className)
            // The switch is off until its user wants it; then Play asks. EA goes first where both are found.
            for (s in listOf("EA", "Ubisoft")) {
                scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
                // The library is read again in the background; without this the page of before could open.
                Thread.sleep(300); rule.waitForIdle()
                rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
                rule.onNodeWithText("$s sign-in").performScrollTo().performClick(); rule.waitForIdle(); shot("sign-in-$s")
                assertTrue(Library.load().first { it.id == "g1" }.account)
                rule.onNodeWithText("$s sign-in").performClick(); rule.waitForIdle()
                assertEquals(false, Library.load().first { it.id == "g1" }.account)
                rule.onNodeWithText(if (s == "EA") "Ubisoft sign-in" else "EA sign-in").assertDoesNotExist()
                rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
                // The next time only Ubisoft's part is there, in a game of another name.
                val other = File(Paths.files, "crew/bin/a.exe").apply { parentFile!!.mkdirs(); writeText("x") }
                File(other.parentFile, "upc_r2_loader64.dll").writeText("x"); File(exe.parentFile, "__Installer").deleteRecursively()
                Library.change("g1") { it.copy(exe = other.path) }
            }
            Library.change("g1") { it.copy(account = true) }
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle()
            assertEquals(null, app.nextStartedActivity)
            shot("sign-in-asked")
            rule.onAllNodesWithText("✕").onFirst().performClick(); rule.waitForIdle()
            // A game without such a part has no such line.
            val plain = File(Paths.files, "crew/plain/b.exe").apply { parentFile!!.mkdirs(); writeText("x") }
            Library.change("g1") { it.copy(exe = plain.path, account = false) }
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Start options").assertExists()
            for (s in listOf("EA", "Ubisoft")) rule.onNodeWithText("$s sign-in").assertDoesNotExist()
        } finally { known.forEach { (s, a) -> a?.let { Shelf.accounts[s] = it } }; exe.parentFile!!.deleteRecursively() }
    }

    @Test fun `a game with Easy Anti-Cheat asks once, and Download starts it`() {
        val exe = File(Paths.files, "rl/Game.exe").apply { parentFile!!.mkdirs(); writeText("x") }
        File(exe.parentFile, "EasyAntiCheat").mkdirs(); File(exe.parentFile, "EasyAntiCheat/Settings.json").writeText("{}")
        Library.change("g1") { it.copy(exe = exe.path, origin = Origin(StoreId.EPIC, "Sugar")) }
        val app = org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
        com.directgames.core.Phone.pretend = com.directgames.core.Phone("Adreno (TM) 830")
        fun next() = generateSequence { app.nextStartedActivity }.map { it.component?.className }.toList()
        try {
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle()
            // Without Steam there is nowhere to get Valve's part from.
            Shelf.accounts.remove(StoreId.STEAM)
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle(); shot("eac-no-steam")
            rule.onNodeWithText("Download").assertIsNotEnabled(); rule.onNodeWithText("Sign in to Steam first").assertExists()
            rule.onNodeWithText("Cancel").performClick(); rule.waitForIdle()
            Shelf.accounts[StoreId.STEAM] = "player"; next()
            rule.onNodeWithText("Play").performClick(); rule.waitForIdle(); shot("eac")
            rule.onNodeWithText("Playing online here is at your own risk.").assertExists()
            rule.onNodeWithText("Download").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Playing online here is at your own risk.").assertDoesNotExist()
            assertTrue("com.directgames.play.GameActivity" in next())
        } finally { com.directgames.core.Phone.pretend = null; Shelf.accounts.remove(StoreId.STEAM); File(Paths.files, "stores/parts/eac.txt").delete(); exe.parentFile!!.deleteRecursively() }
    }

    @Test fun `options of a store's game`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle(); shot("options")
        rule.onAllNodesWithText("Store").onFirst().performClick(); rule.waitForIdle(); shot("options-store")
        rule.onNodeWithText("Check files").assertExists()
    }

    @Test fun `every setting of a game is in one of five tabs`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        fun tap(t: String) { rule.onAllNodesWithText(t).onLast().performScrollTo().performClick(); rule.waitForIdle() }
        fun turn(t: String) { rule.onNodeWithText(t).performClick(); rule.waitForIdle() }
        fun has(vararg t: String) = t.forEach { rule.onAllNodesWithText(it).onLast().assertExists() }
        has("Saves", "Storage", "Start options", "Remove")
        tap("Name and art"); settle(); shot("options-game"); has("Name", "Cover", "Background", "Logo", "Preview")
        // A sheet in between, and the group is open as before.
        tap("Name"); rule.onNodeWithText("Done").assertExists(); press(android.view.KeyEvent.KEYCODE_BACK); has("Cover", "Preview")
        tap("Tools"); has("Open desktop", "Run installer", "Use recommended")
        turn("Screen"); shot("options-screen"); has("Picture size", "Orientation", "Shape", "Upscaling", "Screen effects", "Sharpen", "Smooth colours", "Colours", "Frame limit", "Frame generation", "Vsync")
        turn("System"); for (g in listOf("Graphics", "DirectX", "Windows", "Processor")) tap(g)
        settle(); shot("options-system-open"); has("Graphics driver", "Effects driver", "Graphics card games see", "DirectX 8-11", "DirectX 12", "Wine", "Windows components", "Environment variables", "PC code translator", "Sync", "Processor cores")
        // What differs from the usual says so.
        rule.onAllNodesWithText("Changed").assertCountEquals(0)
        tap("DirectX 8-11"); tap("Async shaders"); press(android.view.KeyEvent.KEYCODE_BACK); rule.onAllNodesWithText("Changed").assertCountEquals(1)
        Library.change("g1") { it.copy(directX = emptyMap()) }
    }

    @Test fun `every setting of the app is in one of five tabs`() {
        rule.onAllNodesWithText("Settings").onFirst().performClick(); rule.waitForIdle()
        fun has(vararg t: String) = t.forEach { rule.onNodeWithText(it).assertExists() }
        has("Orientation", "Layout", "Game art", "Previews", "Language"); shot("settings-app-tab")
        rule.onAllNodesWithText("Games").run { if (name == "tall") onFirst() else onLast() }.performClick(); rule.waitForIdle(); shot("settings-games")
        has("Game orientation", "Picture size", "Frame limit", "HUD", "Sync", "Processor cores", "Environment variables", "Back up saves after playing")
        rule.onNodeWithText("Components").performClick(); rule.waitForIdle(); has("Graphics driver", "Wine", "PC code translator")
        rule.onNodeWithText("Device").performClick(); rule.waitForIdle(); has("Storage", "Device info", "Logs", "Check for updates")
    }

    @Test fun `a game that has run has its logs in its own menu`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Tools").performClick(); rule.waitForIdle(); rule.onNodeWithText("Run installer").assertExists()
        rule.onNodeWithText("Share log").assertDoesNotExist()
        for (g in Library.load()) File(com.directgames.core.Logs.root, "${g.name}/current/info.txt").apply { parentFile!!.mkdirs(); writeText("== App\n") }
        rule.onAllNodesWithText("Store").onFirst().performClick(); rule.waitForIdle()
        // The group is still open when its tab is shown again.
        rule.onNodeWithText("Game").performClick(); rule.waitForIdle(); shot("options-log")
        rule.onNodeWithText("Share log").performScrollTo().assertIsDisplayed()
    }

    @Test fun `saves, settings and downloads`() {
        val o = Shelf.owned[StoreId.GOG]!!
        Downloads.items += Downloads.Item(o[0], File("/x/a"), null, emptyList(), false).apply { state = Downloads.State.PAUSED }
        Downloads.items += Downloads.Item(o[1], File("/x/b"), null, emptyList(), false).apply { state = Downloads.State.PAUSED }
        rule.waitForIdle()
        rule.onAllNodesWithText("Saves").onFirst().performClick(); rule.waitForIdle(); shot("saves")
        rule.onAllNodesWithText("Settings").onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Controls").performClick(); rule.waitForIdle(); shot("controls")
        rule.onNodeWithText("Make my own").assertExists()
        // The lines move, the tabs above them do not.
        val before = rule.onNodeWithText("Components").getUnclippedBoundsInRoot()
        rule.onNodeWithText("Swap A/B and X/Y").performScrollTo(); rule.waitForIdle(); shot("controls-end")
        rule.onNodeWithText("Swap A/B and X/Y").assertIsDisplayed()
        assertEquals(before, rule.onNodeWithText("Components").getUnclippedBoundsInRoot())
        rule.onNodeWithText("Device").performClick(); rule.waitForIdle(); rule.onNodeWithText("Record logs").assertDoesNotExist()
        rule.onNodeWithText("Logs").performClick(); rule.waitForIdle(); shot("logs")
        for (t in listOf("Record logs", "Save logs in", "Share logs")) rule.onNodeWithText(t).assertExists()
        rule.onNodeWithText("Components").performClick(); rule.waitForIdle(); shot("components")
        rule.onNodeWithText("Paused").performClick(); rule.waitForIdle(); shot("downloads")
        assertEquals(2, Downloads.items.size)
    }

    @Test fun `a game that is taken out leaves nothing but its saves`() {
        fun windows(id: String) = File(Paths.games, "$id/windows/drive_c/users/xuser/Documents/save").apply { parentFile!!.mkdirs(); writeText(id) }
        val game = Library.load().first { it.id == "g2" }
        windows("g2"); File(game.folder, "cache/x").apply { parentFile!!.mkdirs(); writeText("y") }
        Library.remove(game, deleteSaves = false)
        assertEquals(false, game.folder.exists()); assertEquals(false, game.cover.exists())
        assertEquals(1, Saves.list(game).size)
        // Added again, it gets a new number; its saves find it all the same.
        val again = game.copy(id = "g9"); Library.put(again)
        Saves.giveBack(again)
        assertEquals("g2", File(again.folder, "windows/drive_c/users/xuser/Documents/save").readText())
        Library.remove(again, deleteSaves = true); Library.put(again); Saves.giveBack(again)
        assertEquals(false, again.folder.exists())
        // What an earlier version left behind goes at the start; games that are there stay.
        windows("old"); windows("g1"); File(Paths.games, "g5.gone/x").mkdirs()
        Library.tidy()
        assertEquals(listOf("g1"), Paths.games.list()!!.toList())
        val list = Paths.library.readText(); Paths.library.writeText("broken"); Library.tidy()
        assertEquals("an unreadable list deletes nothing", listOf("g1"), Paths.games.list()!!.toList())
        Paths.library.writeText(list)
    }

    @Test fun `the list of games outlives a phone that goes off while it is written`() {
        val all = Library.load().map { it.id }.toSet(); val one = Library.load().first()
        Library.put(one)
        File(Paths.games, "g1/windows").mkdirs()
        for (bad in listOf("", "\u0000\u0000\u0000", "[{\"id\":\"g1\"")) {
            Paths.library.writeText(bad)
            assertEquals("read from its copy", all, Library.load().map { it.id }.toSet())
            Library.put(one)
            assertEquals("whole again after a change", all.size, org.json.JSONArray(Paths.library.readText()).length())
        }
        // The copy can be older than the list was: the folder of a game it does not know stays.
        File(Paths.games, "newer/windows").mkdirs(); Library.tidy()
        assertEquals(true, File(Paths.games, "newer/windows").isDirectory)
        // Neither can be read: a game added now must not make the others count as taken out.
        File(Paths.games, "g1/windows").mkdirs()
        File(Paths.library.path + ".lost").delete()
        Paths.library.writeText(""); File(Paths.library.path + ".bak").delete()
        assertEquals(0, Library.load().size)
        Library.add(File(Paths.files, "new.exe"), "New"); Library.tidy()
        assertEquals(true, File(Paths.games, "g1/windows").isDirectory)
        assertEquals(1, Library.load().size)
    }

    @Test fun `changes to the list of games wait for each other`() {
        val played = Library.load().first { it.id == "g1" }.lastPlayed
        val at = (0 until 8).map { n -> kotlin.concurrent.thread { repeat(5) { Library.change("g1") { g -> g.copy(lastPlayed = g.lastPlayed + 1) }; Library.add(File("/x/$n-$it.exe"), "N") } } }
        at.forEach { it.join() }
        assertEquals(40, Library.load().count { it.name == "N" })
        assertEquals(played + 40, Library.load().first { it.id == "g1" }.lastPlayed)
        assertEquals("the same in the copy", Paths.library.readText(), File(Paths.library.path + ".bak").readText())
    }

    @Test fun `up and down stay in their column when the next row is out of sight`() {
        val all = (0 until 90).map { "Game %02d".format(it) }
        Shelf.owned[StoreId.EPIC] = all.mapIndexed { i, n -> Owned(StoreId.EPIC, JSONObject().put("app", "e$i").put("title", n)) }
        for (w in listOf(true, false)) Settings.setGameLayout(w, GameLayout.WALL)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        try {
            store("Epic"); scene.close(); scene = ActivityScenario.launch(MainActivity::class.java); rule.waitForIdle()
            fun now() = rule.onAllNodes(isFocused()).fetchSemanticsNodes().firstNotNullOfOrNull { n -> Regex("Game \\d\\d").find(n.config.toString())?.value?.takeLast(2)?.toInt() }
            fun go(key: Int): Int { val was = now(); press(key); runCatching { rule.waitUntil(3_000) { now().let { it != null && it != was } } }; settle(); return now() ?: -1 }
            rule.waitUntil(5_000) { now() == 0 }
            assertEquals(1, go(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)); assertEquals(2, go(android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
            val wide = go(android.view.KeyEvent.KEYCODE_DPAD_DOWN) - 2
            assertTrue("$wide in a row", wide > 2)
            for (row in 2..8) assertEquals("down, row $row", 2 + row * wide, go(android.view.KeyEvent.KEYCODE_DPAD_DOWN))
            for (row in 7 downTo 1) assertEquals("up, row $row", 2 + row * wide, go(android.view.KeyEvent.KEYCODE_DPAD_UP))
            // Another game comes in before the chosen one, which moves on by one place.
            Shelf.owned[StoreId.EPIC] = listOf(Owned(StoreId.EPIC, JSONObject().put("app", "new").put("title", "A new one"))) + Shelf.owned[StoreId.EPIC]!!
            rule.waitForIdle(); settle(); assertEquals(2 + wide, now())
            for (row in 2..8) assertEquals("down after a new one, row $row", 2 + row * wide, go(android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        } finally { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(true); for (w in listOf(true, false)) Settings.setGameLayout(w, GameLayout.SHELF) }
    }

    @Test fun `a game has controls of its own`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("Controls").onFirst().performClick(); rule.waitForIdle(); shot("options-controls")
        rule.onNodeWithText("Swap A/B and X/Y").performScrollTo().performClick(); rule.waitForIdle()
        val now = Library.load().first { it.id == "g1" }
        assertEquals(mapOf<String, Any>("swapButtons" to true), now.controls)
        assertEquals(true, Handling.of(now).swapButtons); assertEquals(false, Settings.swapButtons)
        // What it has no choice for follows the app.
        Settings.vibration = 50; assertEquals(50, Handling.of(now).vibration); Settings.vibration = 100
        rule.onNodeWithText("Swap A/B and X/Y").performClick(); rule.waitForIdle()
        assertEquals(emptyMap<String, Any>(), Library.load().first { it.id == "g1" }.controls)
    }

    @Test fun `DXVK's settings have their own sheet`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        rule.onNodeWithText("System").performClick(); rule.waitForIdle(); shot("options-system")
        rule.onNodeWithText("DirectX").performClick(); rule.waitForIdle(); shot("options-system-directx")
        rule.onNodeWithText("DirectX 8-11").performScrollTo().performClick(); rule.waitForIdle(); shot("directx")
        rule.onNodeWithText("Async shaders").performClick(); rule.waitForIdle()
        assertEquals("off", DirectX.ASYNC.of(Library.load().first { it.id == "g1" }))
        assertEquals("on", DirectX.ASYNC.of(null))
        rule.onNodeWithText("Async shaders").performClick(); rule.waitForIdle()
        assertEquals(emptyMap<DirectX, String>(), Library.load().first { it.id == "g1" }.directX)
    }

    @Test fun `the translator has two tabs`() {
        for ((t, n, f) in listOf(Triple("fex", "FEX 2612", "libarm64ecfex"), Triple("fex", "Box64EC 0.4.5", "box64ec"), Triple("fex", "Cross86 0.1.0", "libarm64ecfex"), Triple("box64", "WowBox64 0.4.6", "wowbox64")))
            File(Paths.components, "$t/$n/system32/$f.dll").apply { parentFile!!.mkdirs(); writeText("x"); File(parentFile!!.parentFile, "part.json").writeText("""{"name":"$n","ours":true}""") }
        rule.onAllNodesWithText("Settings").onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Components").performClick(); rule.waitForIdle()
        rule.onNodeWithText("PC code translator").performScrollTo().performClick(); rule.waitForIdle(); shot("translator")
        rule.onNodeWithText("Cross86 0.1.0").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("Cross86 0.1.0", Settings.part(PartType.FEX))
        rule.onNodeWithText("WowBox64").performClick(); rule.waitForIdle(); shot("translator-wowbox64")
        rule.onNodeWithText("Use for 32-bit games").performClick(); rule.waitForIdle()
        assertEquals(true, Settings.boxed)
        Settings.boxed = false; Settings.setPart(PartType.FEX, null)
    }

    @Test fun `a game gets a preset of its own`() {
        File(Paths.components, "fex/FEX 2612/system32/libarm64ecfex.dll").apply { parentFile!!.mkdirs(); writeText("x"); File(parentFile!!.parentFile, "part.json").writeText("""{"name":"FEX 2612","ours":true}""") }
        fun mine() = OwnPresets.of(com.directgames.core.Engine.FEX).singleOrNull()
        fun of() = Library.load().first { it.id == "g1" }.presets[com.directgames.core.Engine.FEX]
        fun tap(text: String) { rule.onAllNodesWithText(text).onLast().performClick(); rule.waitForIdle() }
        fun far(text: String) { rule.onAllNodesWithText(text).onLast().performScrollTo().performClick(); rule.waitForIdle() }
        for (p in OwnPresets.all()) OwnPresets.drop(p.id)
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        rule.onNodeWithText("System").performClick(); rule.waitForIdle()
        far("PC code translator"); tap("Preset"); shot("preset-list")
        tap("New"); shot("preset-new")
        rule.onAllNodesWithText("Remove").assertCountEquals(0)
        far("Strict memory order"); far("More"); far("Code that changes itself"); shot("preset-more")
        tap("Every time, slow")
        assertEquals("nothing counts before it is saved", null to null, mine() to of())
        rule.onAllNodesWithText("?").onFirst().performScrollTo().performClick(); rule.waitForIdle(); shot("preset-why")
        rule.onNodeWithText("FEX_TSOENABLED").assertExists(); tap("✕")
        tap("Save")
        assertEquals(listOf("DiRT Showdown", "0", "full", mine()?.id), listOf(mine()?.title, mine()?.environment?.get("FEX_TSOENABLED"), mine()?.environment?.get("FEX_SMCCHECKS"), of()))
        assertEquals("own", Presets.of(com.directgames.core.Engine.FEX, Library.load().first { it.id == "g1" }).id.take(3))
        tap("Preset"); shot("preset-own"); tap("Import"); shot("preset-import"); tap("✕")
        tap("Preset"); tap("Edit"); shot("preset-edit"); tap("Share")
        assertEquals("FEX_TSOENABLED=0" to true, File(android.os.Environment.getExternalStorageDirectory(), "DirectGames/Presets/fexcore_DiRT Showdown.wbp").readText().let { t -> t.substringAfter("EnvVars:").substringBefore(' ') to ("FEX_SMCCHECKS=full" in t) })
        // Another start brings its own values.
        far("Starts from"); far("Stability"); tap("Save")
        assertEquals(Presets.all(com.directgames.core.Engine.FEX).first { it.id == "STABILITY" }.environment, mine()?.environment)
        tap("Preset"); tap("Edit"); tap("Remove"); shot("preset-remove"); tap("Remove")
        assertEquals(null, mine()); assertEquals("PERFORMANCE_TSO", Presets.of(com.directgames.core.Engine.FEX, Library.load().first { it.id == "g1" }).id)
        rule.onNodeWithText("Preset").assertExists()
    }

    @Test fun `only a Mali phone has a Mali sheet`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        rule.onNodeWithText("System").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Graphics").performClick(); rule.waitForIdle(); rule.onNodeWithText("Graphics driver").assertExists()
        rule.onAllNodesWithText("Mali").assertCountEquals(0)
        assertEquals(false, Presets.offered(com.directgames.core.Engine.BOX64, null).any { "Mali" in it.title })
        Phone.pretend = Phone("Mali-G68 MC4")
        try {
            rule.onNodeWithText("Game").performClick(); rule.waitForIdle()
            rule.onNodeWithText("System").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Mali").performScrollTo().performClick(); rule.waitForIdle(); shot("mali")
            rule.onNodeWithText("Textures").performClick(); rule.waitForIdle()
            rule.onNodeWithText("Small").performClick(); rule.waitForIdle()
            assertEquals(mapOf(Mali.TEXTURES to "small"), Library.load().first { it.id == "g1" }.mali)
            assertEquals(mapOf("DG_TEXTURES" to "small"), Mali.environment(Library.load().first { it.id == "g1" }, null))
            // PanVK's own settings are for PanVK drivers.
            rule.onAllNodesWithText("Tile memory").assertCountEquals(0)
        } finally { Phone.pretend = null }
    }

    @Test fun `a game is told of another graphics card`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle()
        rule.onNodeWithText("System").performClick(); rule.waitForIdle()
        fun tap(t: String) { rule.onNodeWithText(t).performScrollTo().performClick(); rule.waitForIdle() }
        fun card() = Library.load().first { it.id == "g1" }.card
        tap("Graphics"); tap("Graphics card games see"); tap("NVIDIA"); tap("GeForce RTX 3070"); shot("card")
        assertEquals("10de:2484", card())
        // "As in the app" says the same behind it.
        rule.onAllNodesWithText("The phone's own chip").onLast().performScrollTo().performClick(); rule.waitForIdle(); assertEquals("", card())
        tap("As in the app"); assertEquals(null, card())
    }

    // ---- a game's page

    private fun views() = Class.forName("android.view.WindowManagerGlobal").run { val g = getMethod("getInstance").invoke(null); @Suppress("UNCHECKED_CAST") (getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<android.view.View>) }
    private fun press(key: Int) { scene.onActivity { val v = views().last(); for (a in 0..1) v.dispatchKeyEvent(android.view.KeyEvent(a, key)) }; rule.waitForIdle() }
    private fun comes(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Hills under a sun. */
    private fun scenery(w: Int, h: Int, n: Int) = java.io.ByteArrayOutputStream().also { out ->
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val sky = listOf(0xFF38BDF8, 0xFFF97316, 0xFF6366F1, 0xFF14B8A6)[n % 4].toInt()
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), sky, 0xFFFDE68A.toInt(), Shader.TileMode.CLAMP) })
        c.drawCircle(w * 0.7f, h * 0.35f, h * 0.12f, Paint().apply { color = 0xFFFFFFFF.toInt() })
        for (i in 0..5) c.drawCircle(w * (i * 0.22f), h * 1.25f, h * (0.5f + 0.07f * ((i + n) % 3)), Paint().apply { color = (0xFF14532D + (i % 3) * 0x101808).toInt() })
        b.compress(Bitmap.CompressFormat.PNG, 90, out)
    }.toByteArray()

    private var asked = ArrayList<String>()
    private fun answers() {
        val shots = (1..5).joinToString(",") { """{"id":$it,"path_thumbnail":"https://s/$it.600x338.jpg","path_full":"https://s/$it.1920x1080.jpg"}""" }
        val page = """{"NUMBER":{"success":true,"data":{"short_description":"When the wife of the best-selling writer Alan Wake disappears on their vacation, his search turns up pages from a thriller he doesn’t even remember writing.","supported_languages":"English<strong>*</strong>, German, French","developers":["Remedy Entertainment"],"genres":[{"id":"1","description":"Action"}],"controller_support":"full","release_date":{"coming_soon":false,"date":"16 Feb, 2012"},"screenshots":[$shots]}}}"""
        asked = ArrayList()
        Artwork.pretend = { u ->
            synchronized(asked) { asked += u }
            when {
                "appdetails" in u -> page.replace("NUMBER", Regex("appids=(\\d+)").find(u)!!.groupValues[1]).byteInputStream()
                u.startsWith("https://s/2") -> null
                u.startsWith("https://s/") -> (if ("600x338" in u) scenery(600, 338, u[10] - '0') else scenery(1920, 1080, u[10] - '0')).inputStream()
                else -> """{"data":[],"items":[]}""".byteInputStream()
            }
        }
        Details.offer = { _, _ -> com.directgames.stores.Offer("1", 8_600_000_000, 5_000_000_000, emptyList(), emptyList()) }
        Details.room = { "Internal storage" to (212L shl 30) }
    }

    /** The text is there as a whole, inside the window that is on top. */
    private fun fits(what: String) {
        val n = rule.onAllNodesWithText(what, useUnmergedTree = true).onLast().assertIsDisplayed()
        val at = n.fetchSemanticsNode().boundsInWindow
        val room = rule.onAllNodes(isRoot()).fetchSemanticsNodes().maxOf { it.size.width }
        assertTrue("$what $at in $room", at.left >= 0 && at.right <= room)
        val lines = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
        n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(lines) }
        assertTrue("$what is cut off", lines.isNotEmpty() && lines.none { l -> (0 until l.lineCount).any(l::isLineEllipsized) })
    }

    /** The first screenshots have come and are drawn. */
    private fun pictures() {
        rule.waitUntil(10_000) { File(Paths.files, "details").listFiles().orEmpty().count { it.extension == "jpg" } >= 2 }
        settle()
    }
    /** From the file to the page it takes a few steps. */
    private fun settle() = repeat(5) { Thread.sleep(200); rule.waitForIdle() }

    /** Alan Wake of Epic, not installed, with a wide picture of its own. */
    private fun waking() {
        answers()
        val o = Owned(StoreId.EPIC, JSONObject().put("app", "0").put("title", "Alan Wake").put("steam", 108710))
        Shelf.owned[StoreId.EPIC] = listOf(o)
        Shelf.entry(o).art.writeBytes(scenery(1920, 620, 0))
        val sign = Bitmap.createBitmap(640, 220, Bitmap.Config.ARGB_8888)
        Canvas(sign).drawText("ALAN WAKE", 0f, 150f, Paint().apply { color = 0xFFFFFFFF.toInt(); textSize = 112f; isFakeBoldText = true })
        Shelf.entry(o).logo.outputStream().use { sign.compress(Bitmap.CompressFormat.PNG, 90, it) }
        rule.waitForIdle()
        store("Epic")
        // Its logo, and below that its cover.
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Alan Wake").fetchSemanticsNodes().size == 2 }
        rule.onAllNodesWithContentDescription("Alan Wake").onLast().performClick(); rule.waitForIdle()
        comes("Remedy Entertainment"); comes(w("8.0 GB"))
        pictures()
    }

    @Test fun `the sizes stand where the place is chosen`() {
        // The page alone, on a phone with one storage.
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.storage.StorageManager::class.java)).addStorageVolume(
            org.robolectric.shadows.StorageVolumeBuilder("primary", app.filesDir, "Phone", android.os.Process.myUserHandle(), android.os.Environment.MEDIA_MOUNTED).setIsPrimary(true).build())
        val extra = com.directgames.stores.Part("x", "More levels", 2L shl 30, true, 1L shl 30)
        Details.offer = { _, _ -> com.directgames.stores.Offer("1", 20L shl 30, 11L shl 30, emptyList(), listOf(extra)) }
        scene.onActivity { a -> a.setContent { com.directgames.ui.InstallSheet(Owned(StoreId.EPIC, JSONObject().put("app", "0").put("title", "Alan Wake"))) {} } }
        comes("Where"); settle(); shot("sizes-store")
        rule.onNodeWithText("Download: 12 GB · On disk: 22 GB · ", substring = true).assertExists()
        rule.onNodeWithText("Extras").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("More levels", useUnmergedTree = true).onLast().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Download: 11 GB · On disk: 20 GB · ", substring = true).assertExists()
    }

    /** A phone with a card, and games on both; [body] gets the two. */
    private fun stored(body: (File, File) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val top = java.nio.file.Files.createTempDirectory("stored").toFile()
        val (phone, card) = File(top, "phone") to File(top, "card")
        val manager = org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.storage.StorageManager::class.java))
        for ((n, d) in listOf("primary" to phone, "AAAA-BBBB" to card)) { d.mkdirs(); manager.addStorageVolume(org.robolectric.shadows.StorageVolumeBuilder(n, d, n, android.os.Process.myUserHandle(), android.os.Environment.MEDIA_MOUNTED).setIsPrimary(d == phone).setIsRemovable(d == card).build()) }
        fun blocks(gb: Int) = gb * (1 shl 18)
        org.robolectric.shadows.ShadowStatFs.registerStats(phone, blocks(486), blocks(74), blocks(74)); org.robolectric.shadows.ShadowStatFs.registerStats(card, blocks(990), blocks(83), blocks(83))
        fun game(id: String, name: String, place: File, gb: Double, own: Boolean, colour: Int) {
            val dir = File(place, if (own) "DirectGames/Games/$name" else "Winlator/Games/$name")
            File(dir, "game.exe").apply { parentFile!!.mkdirs(); writeText("MZ") }
            // Files with a size and nothing in them.
            java.io.RandomAccessFile(File(dir, "data.pak"), "rw").use { it.setLength((gb * (1L shl 30)).toLong()) }
            val g = GameEntry(id, name, File(dir, "game.exe").path, lastPlayed = 1, artDate = Long.MAX_VALUE, origin = if (own) Origin(StoreId.STEAM, id, options = mapOf("place" to dir.path)) else null)
            Library.put(g); art(g.cover, 200, 300, colour, 0xFF111827.toInt())
            fun kept(path: String, mb: Int) = java.io.RandomAccessFile(File(g.folder, path).apply { parentFile!!.mkdirs() }, "rw").use { it.setLength(mb.toLong() shl 20) }
            kept("cache/driver-x/a", (gb * 9).toInt() + 3); kept("windows/user.reg", 20)
        }
        for (g in listOf("g1", "g2")) Library.load().firstOrNull { it.id == g }?.let { Library.remove(it, true) }
        game("s1", "STAR WARS Jedi: Survivor", phone, 140.0, true, 0xFFB91C1C.toInt()); game("s2", "Grand Theft Auto V Legacy", card, 130.0, true, 0xFF15803D.toInt()); game("s3", "Halo Infinite", phone, 73.0, true, 0xFF1D4ED8.toInt())
        game("s4", "Titanfall 2", card, 72.0, false, 0xFFEA580C.toInt()); game("s5", "Brawlhalla", phone, 0.003, true, 0xFF9333EA.toInt())
        for ((i, n) in listOf("2026-12-28 auto", "2026-12-29 auto", "2026-12-29").withIndex()) File(Saves.folder(Library.load().first { it.id == "s5" }).apply { mkdirs() }, "$n.zip").let { z -> Saves.write(mapOf("windows/users/x/a" to File(phone, "DirectGames/Games/Brawlhalla/game.exe")), "m$i", z); z.setLastModified(1_790_000_000_000 + i) }
        scene.onActivity { it.visits.intValue++ }; rule.waitForIdle()
        try { body(phone, card) } finally { Move.current = null; Wipe.folder(top, top.parentFile!!) }
    }

    @Test fun `the storage page says what takes how much`() = stored { _, _ ->
        rule.onAllNodesWithText("Settings").onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Device").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Storage").performClick(); comes("Internal · 140 GB"); comes("SD · 130 GB"); settle(); shot("storage-games")
        rule.onNodeWithText("74 GB free of 486 GB").assertExists(); rule.onNodeWithText("83 GB free of 990 GB").assertExists()
        // The largest first.
        fun top(t: String) = rule.onNodeWithText(t).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("STAR WARS Jedi: Survivor") < top("Grand Theft Auto V Legacy") && top("Grand Theft Auto V Legacy") < top("Halo Infinite"))
        rule.onAllNodesWithText("App").onLast().performClick(); comes("Saved code and shaders"); rule.waitUntil(15_000) { rule.onAllNodesWithText("…").fetchSemanticsNodes().isEmpty() }; settle(); shot("storage-app")
        for (t in listOf("Wine, drivers and other parts", "Save backups", "Windows folders of the games", "Game art")) rule.onNodeWithText(t).assertExists()
        rule.onNodeWithText("Saved code and shaders").performClick(); comes("Clear all"); shot("storage-code")
        rule.onNodeWithText("Halo Infinite").performClick(); rule.waitForIdle(); shot("storage-code-clear")
        val code = Library.load().associate { it.id to File(it.folder, "cache") }
        rule.onNodeWithText("Clear").performClick(); comes("Wine, drivers and other parts")
        assertEquals(listOf(false, true, true), listOf("s3", "s1", "s2").map { code[it]!!.exists() }); assertTrue(File(Paths.games, "s3/windows/user.reg").isFile)
        rule.onNodeWithText("Windows folders of the games").performClick(); rule.waitForIdle(); rule.onNodeWithText("Titanfall 2").assertExists(); press(android.view.KeyEvent.KEYCODE_BACK)
        rule.onNodeWithText("Wine, drivers and other parts").performClick(); rule.waitForIdle(); shot("storage-parts"); press(android.view.KeyEvent.KEYCODE_BACK)
        // A game's own sheet, the same as in its menu. One added by hand stays where the user has put it.
        rule.onAllNodesWithText("Games").onLast().performClick(); comes("Titanfall 2")
        rule.onNodeWithText("Titanfall 2").performScrollTo().performClick(); comes("Titanfall 2  ·  Storage"); comes("SD card · 72 GB"); settle(); shot("storage-by-hand")
        rule.onNodeWithText("Remove").assertExists(); rule.onNodeWithText("Where").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("Internal storage").assertCountEquals(0)
    }

    @Test fun `a game is moved to the card, and its backups are cleared`() = stored { phone, card ->
        fun of() = Library.load().first { it.id == "s5" }
        val was = File(phone, "DirectGames/Games/Brawlhalla"); val now = File(card, "DirectGames/Games/Brawlhalla")
        fun open() { scene.onActivity { a -> a.setContent { com.directgames.ui.AppTheme { com.directgames.ui.GameStorageSheet(a, of(), {}, {}, {}) } } }; comes("Brawlhalla  ·  Storage"); settle() }
        open(); shot("storage-game")
        rule.onNodeWithText("Where").performClick(); rule.waitForIdle(); settle(); shot("storage-where")
        rule.onNodeWithText("SD card").performClick(); comes("Move to SD card?"); shot("storage-move")
        rule.onNodeWithText("Keep").performClick(); comes("Where"); assertTrue(was.isDirectory)
        // While it is on its way.
        scene.onActivity { Move.current = Move.Job(of(), was, now).apply { done = 1L shl 30; total = 3L shl 30 } }; comes("Moving"); shot("storage-moving")
        rule.onNodeWithText("1.0 GB of 3.0 GB").assertExists()
        assertTrue(runCatching { Library.remove(of(), true) }.isFailure)
        rule.onNodeWithText("Stop").performClick(); assertTrue(Move.current!!.stopped); scene.onActivity { Move.current = null }; comes("Where")
        rule.onNodeWithText("Where").performClick(); rule.waitForIdle(); rule.onNodeWithText("SD card").performClick(); comes("Move to SD card?")
        rule.onNodeWithText("Move").performClick(); rule.waitUntil(20_000) { shadows(); Move.current == null }; settle()
        assertEquals(listOf(File(now, "game.exe").path, now.path), of().let { listOf(it.exe, it.origin!!.options["place"]) })
        assertEquals("MZ", File(now, "game.exe").readText()); assertEquals(setOf("game.exe", "data.pak"), now.list()!!.toSet()); assertFalse(was.exists()); assertFalse(File(Paths.files, "stores/moving.json").exists())
        comes("SD card"); shot("storage-moved")
        // Automatic backups go; the one made by hand only when it is asked for.
        rule.onNodeWithText("Save backups").performClick(); rule.waitForIdle(); shot("storage-backups")
        rule.onNodeWithText("Clear").performClick(); comes("Where"); settle()
        assertEquals(listOf("2026-12-29.zip"), Saves.list(of()).map { it.file.name })
        rule.onNodeWithText("Uninstall").performClick(); comes("Uninstall Brawlhalla?"); shot("storage-uninstall")
    }
    private fun shadows() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

    @Test fun `a language that could not be asked for can be asked for again`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.storage.StorageManager::class.java)).addStorageVolume(
            org.robolectric.shadows.StorageVolumeBuilder("primary", app.filesDir, "Phone", android.os.Process.myUserHandle(), android.os.Environment.MEDIA_MOUNTED).setIsPrimary(true).build())
        var down = true
        val languages = listOf(com.directgames.stores.Part("en", "English", 0, true), com.directgames.stores.Part("fi", "Finnish", 0, false))
        Details.offer = { _, l -> if (l == "fi" && down) throw java.io.IOException("No connection") else com.directgames.stores.Offer("1", 20L shl 30, 11L shl 30, languages, emptyList()) }
        scene.onActivity { a -> a.setContent { com.directgames.ui.InstallSheet(Owned(StoreId.EPIC, JSONObject().put("app", "0").put("title", "Alan Wake"))) {} } }
        comes("Where"); settle(); rule.onAllNodesWithText("Again").assertCountEquals(0)
        rule.onNodeWithText("Language").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("Finnish", useUnmergedTree = true).onLast().performClick(); comes("No connection"); settle()
        rule.onAllNodesWithText("Install").assertCountEquals(0)
        down = false; rule.onNodeWithText("Again").performClick(); comes("Where"); settle()
        rule.onNodeWithText("Install").assertIsEnabled(); rule.onAllNodesWithText("Again").assertCountEquals(0)
    }

    @Test fun `a port's files say what they take as a folder and as an archive`() {
        val dir = File("build/games/sorr").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val exe = File(dir, "SorR.exe").apply { writeBytes(ByteArray(15 shl 20).also { java.util.Random(1).nextBytes(it) }) }
        java.io.RandomAccessFile(File(dir, "levels.pak"), "rw").use { it.setLength(45L shl 20) }
        Library.change("g2") { it.copy(exe = exe.path) }
        val need = com.directgames.ports.PortCatalog.DataNeed("data", "Game files", "Choose the game in the app.", com.directgames.ports.PortCatalog.Delivery.IN_APP_PICKER, null, null, true)
        val port = com.directgames.ports.PortCatalog.Port("sorr", "Streets of Rage Remake", "Streets of Rage Remake", emptyList(), "pc", "recomp", "On Android.", null, emptyList(),
            listOf(com.directgames.ports.PortCatalog.Apk("alice/sorr", null, "https://x.y/a.apk", "a.apk", 48_000_000, null, "v1.2", "2026-12-01T10:00:00Z", "org.alice.sorr", setOf("aa"))), listOf(need), emptyList(), 26, true, emptySet(), listOf("recompa"), 5, "2026-11-01", "https://github.com/x/sorr")
        val ports = com.directgames.ports.Ports
        val was = ports.load
        ports.load = { _, _ -> listOf(port) }
        try {
            rule.onAllNodesWithText("Recomps").onFirst().performClick(); comes("Files are here")
            rule.onAllNodesWithText("Files are here").onFirst().performClick(); comes("New folder"); settle()
            rule.waitUntil(8_000) { rule.onAllNodesWithText("On disk: 60 MB", substring = true).fetchSemanticsNodes().isNotEmpty() }; shot("sizes-port")
            rule.onAllNodesWithText("New folder").onFirst().run { performScrollTo(); performClick() }; settle(); shot("sizes-port-list")
            rule.onNodeWithText("about 15 MB", useUnmergedTree = true).assertExists(); rule.onAllNodesWithText("60 MB", useUnmergedTree = true).onFirst().assertExists()
            rule.onAllNodesWithText("ZIP file").onFirst().performClick(); settle(); shot("sizes-port-zip")
            rule.waitUntil(8_000) { rule.onAllNodesWithText("On disk: about 15 MB", substring = true).fetchSemanticsNodes().isNotEmpty() }
        } finally { ports.load = was; ports.list = emptyList(); ports.found = emptyMap(); ports.installed = emptyMap(); dir.deleteRecursively() }
    }

    @Test fun `old consoles stand on a shelf when the user wants it`() {
        val dir = File("build/games/roms").absoluteFile.apply { deleteRecursively(); mkdirs() }
        try {
            for ((c, names) in listOf("nds" to listOf("Mario Kart DS", "Tetris DS"), "nes" to listOf("Contra"), "gamecube" to listOf("Metroid Prime"), "ps2" to listOf("Okami"))) for (n in names)
                File(dir, "$c/$n.${mapOf("nds" to "nds", "nes" to "nes", "gamecube" to "rvz", "ps2" to "iso")[c]}").apply { parentFile!!.mkdirs(); writeText(n) }
            com.directgames.retro.RetroGames.add(dir); com.directgames.retro.RetroGames.look()
            rule.onAllNodesWithText("Retro").onFirst().performClick(); comes("Nintendo DS"); settle(); shot("retro-page")
            rule.onAllNodesWithText("Open").assertCountEquals(0)
            rule.onNodeWithContentDescription("Layout").performClick(); comes("Open"); settle(); shot("retro-shelf")
            assertTrue(Settings.retroShelf)
            rule.onNodeWithText("Sony  ·  2000  ·  1 game").assertIsDisplayed()
            for (t in listOf("Open", "Settings")) fits(t)
            // A touch brings one to the front, the next one opens it.
            rule.onNodeWithTag("consoles").performScrollToNode(hasText("Nintendo DS")); rule.waitForIdle()
            rule.onAllNodesWithText("Nintendo DS").onLast().performClick(); rule.waitForIdle(); settle(); shot("retro-shelf-ds")
            rule.onNodeWithText("Nintendo  ·  2004  ·  2 games").assertIsDisplayed()
            rule.onAllNodesWithText("Tetris DS").assertCountEquals(0)
            // A picture of the user's own.
            val own = File(dir, "own.png"); art(own, 1280, 720, 0xFFB91C1C.toInt(), 0xFFF59E0B.toInt())
            assertTrue(com.directgames.retro.RetroArt.own("nds", com.directgames.core.Slot.BACKGROUND, own)); settle(); shot("retro-shelf-own")
            assertTrue(com.directgames.retro.RetroArt.own("nds", com.directgames.core.Slot.BACKGROUND, null)); assertFalse(com.directgames.retro.RetroArt.own("nds", com.directgames.core.Slot.BACKGROUND).exists())
            rule.onAllNodesWithText("Nintendo DS").onLast().performTouchInput { longClick() }; rule.waitForIdle()
            rule.onNodeWithText("Art").performClick(); rule.waitForIdle(); rule.onNodeWithText("Background").assertExists(); shot("retro-art"); press(android.view.KeyEvent.KEYCODE_BACK)
            rule.onNodeWithText("Open").performClick(); comes("Tetris DS")
            press(android.view.KeyEvent.KEYCODE_BACK); comes("Open")
            rule.onNodeWithContentDescription("Layout").performClick(); rule.waitForIdle(); rule.onAllNodesWithText("Open").assertCountEquals(0); assertFalse(Settings.retroShelf)
        } finally { Settings.retroShelf = false; com.directgames.retro.RetroGames.folders.forEach { com.directgames.retro.RetroGames.remove(it) }; dir.deleteRecursively() }
    }

    @Test fun `a game that is not installed opens its page`() {
        waking(); shot("page")
        rule.onNodeWithText("Download").assertExists(); rule.onNodeWithText("4.7 GB").assertExists()
        for (t in listOf("Action", "2012", "Size", "Free", "Language", "Controller", "Yes")) rule.onNodeWithText(t).assertExists()
        rule.onAllNodesWithText("Epic").onLast().assertIsDisplayed()
        rule.onAllNodesWithText("Where").assertCountEquals(0)
        for (t in listOf("Install", "Remedy Entertainment")) fits(t)
        // A picture that cannot be had leaves no gap.
        val shots = rule.onAllNodesWithContentDescription("Screenshot")
        shots.onFirst().performScrollTo().performClick(); rule.waitForIdle()
        rule.waitUntil(10_000) { synchronized(asked) { asked.any { "s/1.1920" in it } } }; settle(); shot("page-large")
        scene.onActivity { val v = views().last(); val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); assertTrue("the screenshot is drawn", b.getPixel(v.width / 2, v.height / 2) and 0xFFFFFF > 0x202020) }
        press(android.view.KeyEvent.KEYCODE_BACK)
        rule.onNodeWithText("Remedy Entertainment").assertExists()
        rule.onNodeWithText("Controller").performScrollTo(); rule.waitForIdle(); shot("page-end")
        rule.onNodeWithText("Controller").assertIsDisplayed()
        // While it is loading the button leads to the downloads.
        Downloads.items += Downloads.Item(Shelf.owned[StoreId.EPIC]!![0], File("/x/a"), null, emptyList(), false).apply { state = Downloads.State.PAUSED }
        rule.waitForIdle()
        rule.onAllNodesWithText("Downloads").onLast().performScrollTo().performClick(); rule.waitForIdle(); shot("page-downloads")
        rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("Remedy Entertainment").assertCountEquals(0)
        // Known now, it needs nobody.
        Artwork.pretend = { throw java.io.IOException("no net") }
        rule.onAllNodesWithText("Details").onFirst().performClick(); rule.waitForIdle(); comes("Remedy Entertainment")
        press(android.view.KeyEvent.KEYCODE_BACK)
        rule.onAllNodesWithText("Remedy Entertainment").assertCountEquals(0)
    }

    @Test fun `an installed game has Details beside Play`() {
        answers()
        val exe = File("build/games/dirt/showdown.exe").absoluteFile.apply { parentFile!!.mkdirs() }
        java.io.RandomAccessFile(exe, "rw").use { it.setLength(3L shl 30) }
        val g = Library.change("g1") { it.copy(exe = exe.path, steam = 201700) }!!
        g.art.writeBytes(scenery(1920, 620, 1))
        try {
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED); scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED); rule.waitForIdle()
            Thread.sleep(300); rule.waitForIdle(); Thread.sleep(500); rule.waitForIdle(); shot("installed")
            rule.onNodeWithText("Details").performClick(); rule.waitForIdle(); comes("3.0 GB"); comes("2012"); pictures(); shot("page-installed")
            for (t in listOf("Play", "Options")) fits(t)
            rule.onAllNodesWithText("Options").onLast().performClick(); rule.waitForIdle(); shot("page-options")
            rule.onNodeWithText("✕").performClick(); rule.waitForIdle()
            rule.onAllNodesWithText("Play").onLast().performClick(); rule.waitForIdle(); shot("page-play")
            rule.onNodeWithText("SteamLite").assertExists()
        } finally { exe.delete() }
    }

    @Test fun `an added game nobody knows has a page, too`() {
        answers()
        rule.onAllNodesWithContentDescription("Streets of Rage Remake").onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Details").performClick(); rule.waitForIdle(); comes("Free"); shot("page-added")
        rule.waitUntil(10_000) { synchronized(asked) { asked.any { "storesearch" in it } } }
        for (t in listOf("Play", "Options")) fits(t)
        for (t in listOf("Size", "Language", "Controller", "Screenshot")) rule.onAllNodesWithText(t).assertCountEquals(0)
    }

    @Test fun `the page in other languages`() {
        try {
            val all = listOf("de", "el", "ar")
            for (l in all) {
                speaks(l); shot("$l-installed"); for (t in listOf("Play", "Options", "Details")) fits(w(t))
                rule.onAllNodesWithText(w("Details")).onFirst().performClick(); rule.waitForIdle(); for (t in listOf("Play", "Options")) fits(w(t)); press(android.view.KeyEvent.KEYCODE_BACK)
            }
            for (l in all) { speaks(l); waking(); shot("$l-page"); fits(w("Install")); press(android.view.KeyEvent.KEYCODE_BACK) }
        } finally { com.directgames.core.Words.take("en", "{}") }
    }

    @Test fun `the page on a small phone`() {
        scene.close()
        RuntimeEnvironment.setQualifiers(if (name == "wide") "w640dp-h360dp-land-xhdpi" else "w360dp-h640dp-port-xhdpi")
        scene = ActivityScenario.launch(MainActivity::class.java); rule.waitForIdle()
        shot("small-installed"); for (t in listOf("Play", "Options", "Details")) fits(t)
        waking(); shot("small-page"); fits("Install")
        rule.onNodeWithText("Controller").performScrollTo(); rule.waitForIdle(); shot("small-page-end"); fits("Controller")
    }

    @Test fun `the page with a controller`() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        try {
            waking()
            rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and hasText("Install")).fetchSemanticsNodes().isNotEmpty() }; shot("page-focus")
            press(android.view.KeyEvent.KEYCODE_DPAD_DOWN); rule.onAllNodesWithContentDescription("Screenshot").onFirst().assertIsFocused()
            press(android.view.KeyEvent.KEYCODE_DPAD_DOWN); rule.onNodeWithText("Controller").assertIsDisplayed(); shot("page-focus-end")
            press(android.view.KeyEvent.KEYCODE_DPAD_UP); rule.mainClock.advanceTimeBy(500); rule.waitForIdle(); rule.onAllNodesWithText("Install").onLast().assertIsFocused().assertIsDisplayed()
            press(android.view.KeyEvent.KEYCODE_DPAD_UP); rule.onNodeWithContentDescription("Back").assertIsFocused()
            press(android.view.KeyEvent.KEYCODE_BUTTON_R1); rule.onNodeWithText("Controller").assertIsDisplayed()
        } finally { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(true) }
    }

    @Test fun `what is known about a game is kept for a month`() {
        answers()
        val g = GameEntry("x1", "Alan Wake", "", steam = 108710)
        assertEquals(null, Details.known(g, null, "de"))
        val i = Details.load(g, null, "de", now = 1_000)!!
        assertEquals("Remedy Entertainment" to "de", i.developer to i.language)
        fun old(language: String = "de", days: Int = 0) = Details.known(g, null, language, 1_000 + days * 86_400_000L)!!.let { assertEquals(i, it.info); it.old }
        assertEquals(listOf(false, false, true, true), listOf(old(), old(days = 29), old(days = 31), old("fr")))
        // Another game was chosen for the entry.
        assertEquals(null, Details.known(g.copy(steam = 5), null, "de", 1_000))
        // Without a connection what was known stays.
        Artwork.pretend = { throw java.io.IOException("no net") }
        assertTrue(runCatching { Details.load(g, null, "de") }.isFailure); assertEquals(false, old())
        // The pictures looked at longest ago go first; a link is taken away, not what it leads to.
        val dir = File(Paths.files, "details"); val mine = File(Paths.files, "mine.jpg").apply { writeBytes(ByteArray(100)) }
        for (n in 1..4) File(dir, "$n.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(System.currentTimeMillis() - n * 100_000L) }
        java.nio.file.Files.createSymbolicLink(File(dir, "9.jpg").toPath(), mine.toPath()); mine.setLastModified(1)
        Details.tidy(3_500 + File(dir, "x1.json").length())
        assertEquals(listOf("1.jpg", "2.jpg", "3.jpg", "x1.json"), dir.list()!!.filter { it != "4.jpg" }.sorted()); assertTrue(mine.isFile)
        Details.forget(g); assertEquals(null, Details.known(g, null, "de"))
    }
}
