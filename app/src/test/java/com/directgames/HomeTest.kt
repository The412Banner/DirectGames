package com.directgames

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.directgames.core.*
import com.directgames.stores.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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
                rule.onAllNodesWithText(w("Settings")).onFirst().performClick(); rule.waitForIdle(); shot("$l-settings")
                rule.onNodeWithText(w("Device")).performClick(); rule.waitForIdle(); shot("$l-device")
                rule.onNodeWithText(w("Language")).assertExists()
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
        rule.onNodeWithText("Language").performClick(); rule.waitForIdle(); shot("language")
        try {
            rule.onNodeWithText("Deutsch").performScrollTo().performClick(); rule.waitForIdle()
            assertEquals("de", com.directgames.core.Settings.language)
            rule.onNodeWithText("Sprache").assertExists()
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

    @Test fun `options of a store's game`() {
        rule.onNodeWithText("Options").performClick(); rule.waitForIdle(); shot("options")
        rule.onAllNodesWithText("Store").onFirst().performClick(); rule.waitForIdle(); shot("options-store")
        rule.onNodeWithText("Check files").assertExists()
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
        rule.onNodeWithText("Logs").performClick(); rule.waitForIdle(); shot("logs")
        rule.onNodeWithText("Record logs").assertExists()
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
        rule.onNodeWithText("DirectX 8-11").performScrollTo().performClick(); rule.waitForIdle(); shot("directx")
        rule.onNodeWithText("Async shaders").performClick(); rule.waitForIdle()
        assertEquals("off", DirectX.ASYNC.of(Library.load().first { it.id == "g1" }))
        assertEquals("on", DirectX.ASYNC.of(null))
        rule.onNodeWithText("Async shaders").performClick(); rule.waitForIdle()
        assertEquals(emptyMap<DirectX, String>(), Library.load().first { it.id == "g1" }.directX)
    }

    @Test fun `the translator has two tabs`() {
        for ((t, n, f) in listOf(Triple("fex", "FEX 2612", "libarm64ecfex"), Triple("fex", "Box64EC 0.4.5", "box64ec"), Triple("fex", "Cross86 0.1.0", "libarm64ecfex"), Triple("box64", "Box64 0.4.4", "wowbox64")))
            File(Paths.components, "$t/$n/system32/$f.dll").apply { parentFile!!.mkdirs(); writeText("x"); File(parentFile!!.parentFile, "part.json").writeText("""{"name":"$n","ours":true}""") }
        rule.onAllNodesWithText("Settings").onFirst().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Components").performClick(); rule.waitForIdle()
        rule.onNodeWithText("PC code translator").performScrollTo().performClick(); rule.waitForIdle(); shot("translator")
        rule.onNodeWithText("Cross86 0.1.0").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("Cross86 0.1.0", Settings.part(PartType.FEX))
        rule.onNodeWithText("Box64").performClick(); rule.waitForIdle(); shot("translator-box64")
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

    @Test fun `a game that is not installed opens its page`() {
        waking(); shot("page")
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
