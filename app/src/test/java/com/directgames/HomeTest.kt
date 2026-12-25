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
        Settings.filter = "All"
        Components.pretend = true
        val here = listOf(GameEntry("g1", "DiRT Showdown", "/storage/AAAA-BBBB/Games/dirt/showdown.exe", lastPlayed = 3, origin = Origin(StoreId.STEAM, "201700"), artDate = Long.MAX_VALUE),
            GameEntry("g2", "Streets of Rage Remake", "/storage/emulated/0/sorr/SorR.exe", lastPlayed = 2, artDate = Long.MAX_VALUE), GameEntry("a1", "Some Android game", "", app = "x.y", lastPlayed = 1, artDate = Long.MAX_VALUE))
        for (g in here) Library.put(g)
        art(here[0].cover, 200, 300, 0xFFB91C1C.toInt(), 0xFFF59E0B.toInt()); art(here[1].cover, 200, 300, 0xFF1D4ED8.toInt(), 0xFF22D3EE.toInt())
        fun own(s: StoreId, vararg t: String) {
            // Read a moment ago, so that nobody is asked.
            File(Paths.files, "stores/${s.name.lowercase()}-games.json").apply { parentFile!!.mkdirs(); writeText("[]") }
            Shelf.accounts[s] = "player"; Shelf.owned[s] = t.mapIndexed { i, n -> Owned(s, JSONObject().put("app", "$i").put("title", n)) } }
        own(StoreId.STEAM, "Half-Life", "Portal 2", "Brawlhalla"); own(StoreId.EPIC, "Alan Wake"); own(StoreId.GOG, "Citadel", "ELDERBORN"); own(StoreId.XBOX, "Balatro")
        for (l in Shelf.owned.values) for ((i, o) in l.withIndex()) art(Shelf.entry(o).cover, 200, 300, 0xFF4C1D95.toInt() + i * 0x2000, 0xFF111827.toInt())
        Shelf.pretend("online")
        Downloads.items.clear()
        scene = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }
    @After fun close() { watch?.interrupt(); scene.close(); Shelf.accounts.clear(); Shelf.owned.clear(); Downloads.items.clear() }

    private fun shot(what: String) = scene.onActivity { a ->
        // Sheets are windows of their own; the last one lies on top.
        val views = Class.forName("android.view.WindowManagerGlobal").run { val g = getMethod("getInstance").invoke(null); @Suppress("UNCHECKED_CAST") (getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<android.view.View>) }
        val v0 = a.window.decorView
        val b = Bitmap.createBitmap(v0.width, v0.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        views.forEachIndexed { i, v -> if (i > 0) c.drawColor(0x99000000.toInt()); v.draw(c) }
        File("build/shots").apply { mkdirs() }.resolve("home-$name-$what.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test fun `all pages`() {
        shot("games")
        rule.onAllNodesWithText("GOG").onFirst().assertExists()
        rule.onAllNodesWithText("Epic").onFirst().performClick(); rule.waitForIdle()
        shot("epic")
        rule.onNodeWithText("Install").assertExists()
        rule.onAllNodesWithText("Stores").onFirst().performClick(); rule.waitForIdle(); shot("stores")
        rule.onNodeWithText("Steam").performClick(); rule.waitForIdle(); shot("stores-steam")
        rule.onNodeWithText("Friends").assertExists()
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
        rule.onAllNodesWithText("Steam").onFirst().performClick(); rule.waitForIdle(); shot("cog")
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
}
