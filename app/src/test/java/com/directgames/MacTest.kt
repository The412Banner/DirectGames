package com.directgames

import com.K1rAQu.Machlator.SteamRuntimePackage
import com.directgames.core.GameFinder
import com.directgames.core.Mac
import com.directgames.core.MacFixes
import com.directgames.core.Saves
import com.directgames.play.MacInput
import com.directgames.play.MacPad
import com.directgames.play.Screen
import com.directgames.play.Unhurried
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Games made for a Mac. */
class MacTest {
    @get:Rule val temp = TemporaryFolder()

    private fun program(vararg cpus: Int): ByteArray =
        if (cpus.size == 1) ByteBuffer.allocate(5000).order(ByteOrder.LITTLE_ENDIAN).putInt(0xFEEDFACF.toInt()).putInt(cpus[0]).putInt(0).putInt(2).array()
        else ByteBuffer.allocate(5000).putInt(0xCAFEBABE.toInt()).putInt(cpus.size).apply { for (c in cpus) putInt(c).putInt(0).putInt(4096).putInt(64).putInt(12) }.array()
    private val arm = 0x0100000C
    private val intel = 0x01000007

    private fun app(at: String, name: String, id: String, program: ByteArray): File = File(temp.root, at).apply {
        File(this, "Contents/MacOS").mkdirs()
        File(this, "Contents/MacOS/$name").writeBytes(program)
        File(this, "Contents/Info.plist").writeText("""<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict><key>CFBundleExecutable</key><string>$name</string><key>CFBundleIdentifier</key><string>$id</string><key>CFBundleName</key><string>${File(at).nameWithoutExtension}</string></dict></plist>""")
    }

    @Test fun `a Mac game is found and told from one that cannot run`() {
        val good = app("Games/Star Trail/Star Trail.app", "trail", "com.a.trail", program(arm, intel))
        app("Games/Star Trail/Crash Reporter.app", "crash", "com.a.crash", program(arm))
        app("Games/Old/Old.app", "old", "com.a.old", program(7))
        app("Games/Pentium/Pentium.app", "p", "com.a.p", program(intel))
        File(temp.root, "Games/Pc").mkdirs(); File(temp.root, "Games/Pc/pc.exe").writeText("MZ")
        val all = Mac.find(File(temp.root, "Games")).associate { it.name to Mac.problem(it) }
        assertEquals(setOf("Star Trail", "Old", "Pentium"), all.keys)
        assertEquals(Mac.TOO_OLD, all["Old"])
        assertNull(all["Pentium"])
        // Its code is translated; one that has both parts runs as it is.
        assertTrue(Mac.intel(Mac.main(File(temp.root, "Games/Pentium"))!!) && !Mac.intel(Mac.main(File(temp.root, "Games/Star Trail"))!!))
        // One picked by itself is that one alone, whatever lies beside it; also from a folder inside it.
        val older = app("Games/Star Trail/1.0/Star Trail.app", "trail", "com.a.trail", program(arm))
        assertEquals(2, Mac.find(File(temp.root, "Games/Star Trail")).size)
        for (f in listOf(good, File(good, "Contents"), File(good, "Contents/MacOS"))) assertEquals(listOf(File(good, "Contents/MacOS/trail")), Mac.find(f).map { it.executable })
        older.deleteRecursively()
        val b = Mac.main(File(temp.root, "Games/Star Trail"))!!
        assertEquals("com.a.trail", b.bundleId)
        assertEquals(good.path, Mac.bundle(b.executable!!)!!.path)
        // What lies in an .app is never taken for a Windows game.
        File(good, "Contents/Resources").mkdirs(); File(good, "Contents/Resources/setup game.exe").writeText("MZ")
        assertEquals(listOf("pc.exe"), GameFinder.find(File(temp.root, "Games")).filter { !it.mac }.map { it.exe.name })
    }

    @Test fun `games too large for the phone start with less, others as they are`() {
        val sixteen = 15_213; val twelve = 11_200; val eight = 7_400
        assertEquals(emptyMap<String, String>(), MacFixes.environment("com.remedygames.control-ue", eight, "SM8750"))
        assertEquals(mapOf("MACHLATOR_TEXTURE_MAX" to "256", "MACHLATOR_SPARSE_HEAPS" to "1"), MacFixes.environment("com.nacon.robocoproguecity", twelve, "SM8750"))
        assertEquals(emptyMap<String, String>(), MacFixes.environment("com.nacon.robocoproguecity", sixteen, "SM8750"))
        // Assassin's Creed Shadows saves with 16 GB as well, but keeps its memory whole there and puts its textures into it.
        assertEquals(mapOf("MACHLATOR_TEXTURE_MAX" to "256"), MacFixes.environment("com.ubisoft.assassinscreed.red", sixteen, ""))
        assertTrue(MacFixes.flags("com.ubisoft.AssassinsCreed.Red", sixteen) != 0 && MacFixes.flags("com.ubisoft.AssassinsCreed.Red", twelve) == 0 && MacFixes.flags("uk.co.hellogames.nms", twelve) == 0)
        assertEquals("1", MacFixes.environment("com.plaion.DeadIsland2.steam", sixteen, "")["MACHLATOR_TURNIP_NOLRZ"])
        assertEquals("1", MacFixes.environment("com.larian.bg3", sixteen, "sm8550-ab")["MACHLATOR_TURNIP_NOPREAMBLE"])
        assertNull(MacFixes.environment("com.larian.bg3", sixteen, "SM8975")["MACHLATOR_TURNIP_NOPREAMBLE"])
        assertTrue("-Xmx2048m" in MacFixes.environment("Project Zomboid", eight, "")["_JAVA_OPTIONS"]!! && "-Xmx" !in MacFixes.environment("Project Zomboid", sixteen, "")["_JAVA_OPTIONS"]!!)
    }

    @Test fun `Control draws no larger than what is shown`() {
        fun ini(w: Int, h: Int, rw: Int, rh: Int, edges: Int) = "{\n\t\"m_iOutputResolutionX\": $w,\n\t\"m_iOutputResolutionY\": $h,\n\t\"m_iRenderResolutionX\": $rw,\n\t\"m_iRenderResolutionY\": $rh,\n\t\"m_eMSAAQuality\": $edges,\n\t\"m_bFilmGrain\": true\n}"
        val home = temp.newFolder("home"); val mark = File(temp.root, "fitted.txt")
        assertFalse(MacFixes.fit("com.remedygames.control-ue", home, 1280 to 720, mark))
        val file = File(home, "Library/Application Support/com.remedygames.control-ue/renderer.ini").apply { parentFile!!.mkdirs(); writeText(ini(1920, 1080, 1920, 1080, 2)) }
        assertFalse(MacFixes.fit("com.other", home, 1280 to 720, mark))
        assertTrue(MacFixes.fit("com.remedygames.control-ue", home, 1280 to 720, mark))
        assertEquals(ini(1280, 720, 1280, 720, 0), file.readText())
        assertFalse(MacFixes.fit("com.remedygames.control-ue", home, 1280 to 720, mark))
        // Another size chosen in the app: it goes along. What the user made smaller, and the edges once wanted again, stay.
        assertTrue(MacFixes.fit("com.remedygames.control-ue", home, 1600 to 900, mark))
        assertEquals(ini(1600, 900, 1600, 900, 0), file.readText())
        file.writeText(ini(1600, 900, 960, 540, 2))
        assertFalse(MacFixes.fit("com.remedygames.control-ue", home, 1600 to 900, mark))
        assertEquals(ini(1600, 900, 960, 540, 2), file.readText())
    }

    @Test fun `saves of a Mac game go out and come back`() {
        val home = temp.newFolder("home")
        fun put(path: String, text: String) = File(home, path).apply { parentFile!!.mkdirs(); writeText(text) }
        put("Library/Application Support/A/save.dat", "one"); put("Library/Preferences/com.a.plist", "p"); put("Library/Caches/A/big", "no"); put("Library/Logs/x.log", "no")
        val files = Saves.mac(home)
        assertEquals(setOf("mac/Library/Application Support/A/save.dat", "mac/Library/Preferences/com.a.plist"), files.keys)
        val zip = temp.newFile("b.zip")
        Saves.write(files, "mark", zip)
        put("Library/Application Support/A/save.dat", "changed"); put("Library/Application Support/A/later", "later")
        Saves.restore(zip, temp.newFolder("none"), null, home = home)
        assertEquals("one", File(home, "Library/Application Support/A/save.dat").readText())
        assertFalse(File(home, "Library/Application Support/A/later").exists())
        assertEquals("no", File(home, "Library/Caches/A/big").readText())
        // In a Windows game's place it has nothing to offer, and nothing is touched.
        val c = temp.newFolder("c"); File(c, "users/x/Documents").mkdirs(); File(c, "users/x/Documents/s").writeText("mine")
        Saves.restore(zip, c, null)
        assertEquals("mine", File(c, "users/x/Documents/s").readText())
    }

    @Test fun `a game keeps the release it was asked for in`() {
        val g = com.directgames.stores.Owned(com.directgames.stores.StoreId.STEAM, org.json.JSONObject().put("app", "1520").put("data", org.json.JSONObject().put("own", 1)))
        assertNull(g.release); assertSame(g, g.on(null))
        val old = g.forMac().on("legacy")
        assertEquals(listOf("legacy", "true", "1"), listOf(old.release, "${old.mac}", old.json.getJSONObject("data").get("own").toString()))
        assertNull(old.on(null).release); assertTrue(old.on(null).mac)
        assertNull(g.on("public").release)
        // The other stores have no such thing.
        assertNull(com.directgames.stores.Owned(com.directgames.stores.StoreId.EPIC, org.json.JSONObject().put("app", "x")).on("legacy").release)
    }

    @Test fun `the store is asked once a month for a Mac version`() {
        val usual = com.directgames.core.Details.askMac
        try {
            val kept = File(temp.root, "details/mac.json")
            fun game(s: com.directgames.stores.StoreId, app: String) = com.directgames.stores.Owned(s, org.json.JSONObject().put("app", app))
            val asked = ArrayList<String>()
            com.directgames.core.Details.askMac = { o -> asked += o.app; if (o.app == "3") throw java.io.IOException("no net"); if (o.app == "1") "intel" else "" }
            fun mac(app: String, now: Long, s: com.directgames.stores.StoreId = com.directgames.stores.StoreId.STEAM) = runCatching { com.directgames.core.Details.mac(game(s, app), kept, now, can = true) }.getOrDefault("lost")
            val month = 31L * 24 * 3600 * 1000
            assertEquals(listOf("intel", "intel", null, null), listOf(mac("1", 5), mac("1", 6), mac("2", 5), mac("2", 6)))
            assertEquals(listOf("1", "2"), asked)
            // An answer that did not come is no answer, and an old one is asked for again.
            assertEquals(listOf("lost", "lost", "intel"), listOf(mac("3", 5), mac("3", 6), mac("1", 5 + month)))
            assertEquals(listOf("1", "2", "3", "3", "1"), asked)
            // Stores without games for a Mac are not asked.
            assertNull(mac("1", 5, com.directgames.stores.StoreId.XBOX)); assertEquals(5, asked.size)
        } finally { com.directgames.core.Details.askMac = usual }
    }

    @Test fun `a tap lets the game see the pointer before the click`() {
        var clock = 1000L
        val plans = ArrayList<Pair<Long, () -> Unit>>()
        val said = ArrayList<Pair<Long, Int>>()
        val t = Unhurried({ f, _, _, _ -> said += clock to f }, { ms, then -> plans += clock + ms to then }, { clock })
        fun until(end: Long) { while (true) { val p = plans.filter { it.first <= end }.minByOrNull { it.first } ?: break; plans -= p; clock = p.first; p.second() }; clock = end }
        val place = Screen.MOVE or Screen.ABSOLUTE
        // A quick tap: all at once from the finger, one after the other for the game.
        t.take(place, 10f, 20f, 0); t.take(Screen.LEFT_DOWN, 0f, 0f, 0); t.take(place, 11f, 20f, 0); t.take(Screen.LEFT_UP, 0f, 0f, 0)
        until(2000)
        assertEquals(listOf(1000L to place, 1060L to Screen.LEFT_DOWN, 1060L to place, 1100L to Screen.LEFT_UP), said)
        // Where the pointer is already nothing has to be waited for, and a drag follows the finger.
        said.clear(); t.take(place, 11f, 20f, 0); t.take(Screen.LEFT_DOWN, 0f, 0f, 0); clock = 2100; t.take(place, 50f, 20f, 0); t.take(Screen.LEFT_UP, 0f, 0f, 0)
        assertEquals(listOf(2000L to place, 2000L to Screen.LEFT_DOWN, 2100L to place, 2100L to Screen.LEFT_UP), said)
        assertTrue(plans.isEmpty())
    }

    @Test fun `a game that simply leaves has not crashed`() {
        assertNull(Mac.told(android.app.ApplicationExitInfo.REASON_EXIT_SELF, 0)!!.problem)
        assertEquals("by itself, with 3", Mac.told(android.app.ApplicationExitInfo.REASON_EXIT_SELF, 3)!!.why)
        assertEquals(Mac.NO_MEMORY, Mac.told(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, 0)!!.problem)
        assertNull(Mac.told(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, 11))
    }

    @Test fun `keys and buttons are the Mac's`() {
        assertEquals(listOf(13, 0, 1, 2, 53, 49, 36, 56, 126, 124, 122, 111), listOf(0x11, 0x1e, 0x1f, 0x20, 0x01, 0x39, 0x1c, 0x2a, 0x148, 0x14d, 0x3b, 0x58).map(MacInput::code))
        assertNull(MacInput.code(0x7f))
        // A, Select, Start, L3 and up with left.
        assertEquals((1 shl 0) or (1 shl 13) or (1 shl 12) or (1 shl 6) or (1 shl 8) or (1 shl 10), MacPad.buttons((1 shl 0) or (1 shl 6) or (1 shl 7) or (1 shl 8), 1 or 8))
    }

    @Test fun `Valve's client is taken only when it is what Valve says`() {
        val sum = "a".repeat(64)
        fun list(file: String, sha: String) = """"linuxarm64" { "version" "1794536281" "bins_androidarm64_linuxarm64" { "file" "$file" "size" "18000000" "sha2" "$sha" } }"""
        assertEquals("https://client-update.steamstatic.com/bins.zip.1", SteamRuntimePackage.parse(list("bins.zip.1", sum))!!.url)
        assertNull(SteamRuntimePackage.parse(list("../x", sum)))
        assertNull(SteamRuntimePackage.parse(list("x.zip", "12")))
    }
}
