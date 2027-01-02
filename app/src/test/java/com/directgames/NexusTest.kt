package com.directgames

import com.directgames.core.GameEntry
import com.directgames.core.Nexus
import com.directgames.core.Scrub
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** What the app asks Nexus Mods for, and what it makes of the answers. */
class NexusTest {
    private val before = Nexus.ask
    @After fun back() { Nexus.ask = before }

    @Test fun `games are the same under another way of writing`() {
        for ((a, b) in listOf("Need for Speed Carbon" to "Need for Speed: Carbon", "Grand Theft Auto 4" to "Grand Theft Auto IV", "Horizon Zero Dawn Complete Edition" to "Horizon Zero Dawn", "DEATHLOOP" to "Deathloop", "The Witcher 3: Wild Hunt" to "Witcher 3 - Wild Hunt", "Dragon's Dogma 2" to "Dragon’s Dogma 2")) assertTrue("$a, $b", Nexus.same(a, b))
        for ((a, b) in listOf("Left 4 Dead" to "Left 4 Dead 2", "Streets of Rage Remake" to "Streets of Rage 4", "Horizon Zero Dawn" to "Horizon Zero Dawn Remastered", "The" to "A")) assertFalse("$a, $b", Nexus.same(a, b))
    }

    @Test fun `the game is found by its name`() {
        val asked = ArrayList<String>()
        Nexus.ask = { _, t, _ -> val n = JSONObject(t!!).getJSONObject("variables").getJSONObject("f").getJSONArray("name").getJSONObject(0).getString("value"); asked += n
            """{"data":{"games":{"nodes":[${if (n == "Grand Theft Auto") """{"id":1,"name":"Grand Theft Auto V Enhanced","domainName":"e","modCount":1731},{"id":2,"name":"Grand Theft Auto V Legacy","domainName":"gta5","modCount":1444},{"id":3,"name":"Grand Theft Auto IV","domainName":"gta4","modCount":9}""" else ""}]}}}""" }
        assertEquals("gta4", Nexus.game("Grand Theft Auto 4")!!.domain); assertEquals("gta5", Nexus.game("Grand Theft Auto V™")!!.domain); assertNull(Nexus.game("Some Other Game"))
        // What the user has chosen is not asked for.
        asked.clear(); assertEquals(Nexus.Game(5, "sky", "The Elder Scrolls V: Skyrim"), Nexus.game(GameEntry("a", "x", "x", nexus = "5 sky The Elder Scrolls V: Skyrim"))); assertTrue(asked.isEmpty())
    }

    @Test fun `the site's links and keys are understood`() {
        val l = Nexus.link("nxm://cyberpunk2077/mods/107/files/99?key=aB_c%2B1&expires=1700000000&user_id=5")!!
        assertEquals(listOf("cyberpunk2077", 107, 99, "aB_c+1", "1700000000"), listOf(l.domain, l.mod, l.file, l.key, l.expires))
        for (bad in listOf("https://www.nexusmods.com/x/mods/1", "nxm://x/collections/abc", "nxm://x/mods/1/files/../2")) assertNull(bad, Nexus.link(bad))
        val key = "aW5kZXg" + "Ab1+/".repeat(20) + "==--Ab12" + "--" + "xYz9".repeat(5) + "=="
        assertEquals(listOf(key), Nexus.keys("Personal API Key\n$key\nhttps://www.nexusmods.com/settings/api-keys short"))
    }

    @Test fun `texts lose the site's marks`() {
        assertEquals("Big\nA & B\n• one", Nexus.plain("[size=5][b]Big[/b][/size]<br />A &amp; B<br />[*]one[img]https://x/y.png[/img]"))
    }

    @Test fun `the kind of a file is read from the file`() {
        fun of(vararg b: Int) = java.io.File.createTempFile("mod", "").let { f -> f.writeBytes(ByteArray(b.size) { b[it].toByte() }); Nexus.kind(f).also { f.delete() } }
        assertEquals(listOf("zip", "7z", "rar", null, null), listOf(of(0x50, 0x4b, 3, 4, 0), of(0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c), of(0x52, 0x61, 0x72, 0x21, 0x1a, 7), of(0x4d, 0x5a, 0), of()))
    }

    @Test fun `loading needs a key`() {
        Nexus.ask = { _, _, _ -> fail("nothing is to be asked"); "" }
        assertThrows(Nexus.SignedOut::class.java) { Nexus.address(Nexus.Link("x", 1, 2, null, null)) }
    }

    @Test fun nothingOfTheAccountStaysInALog() {
        fun c(s: String, strict: Boolean = false) = Scrub.line(s, strict)
        assertEquals("nxm://gtaiv/mods/1/files/2?<redacted:link>", c("nxm://gtaiv/mods/1/files/2?key=aB3-_x&expires=1767300000&user_id=123456"))
        assertEquals("loads https://cdn.example.com/110/2/Fix.7z?<redacted:link> now", c("loads https://cdn.example.com/110/2/Fix.7z?md5=abc&expires=17&user_id=123456 now"))
        assertEquals("https://www.nexusmods.com/users/<redacted:account>", c("https://www.nexusmods.com/users/123456"))
        assertEquals("https://www.nexusmods.com/gtaiv/mods/172", c("https://www.nexusmods.com/gtaiv/mods/172"))
        assertEquals("apikey: <redacted:token>", c("apikey: a+b/c=="))
        val key = "aBcDeFgHiJ0123456789+/aB==--QwErTyUiOp12==--ZxCvBnMqWeRtYu34=="
        assertEquals("took <redacted:token>", c("took $key"))
        Scrub.learn(listOf("Mod Friend", "zK9+/short=="))
        assertEquals("signed in: <redacted:account>, <redacted:account>", c("signed in: Mod Friend, zK9+/short=="))
        // The rules of DroidDeck that were missing here.
        assertEquals("Cookie: <redacted:token>", c("Cookie: a=b; c=d"))
        assertEquals("{\"access_token\":\"<redacted:token>\",\"expires_in\":5}", c("{\"access_token\":\"abcdef\",\"expires_in\":5}"))
        assertEquals("password=\"<redacted:token>\"", c("password=\"two words\""))
        assertEquals("wlan0 <redacted:mac> and 00:00:00:00:00:00", c("wlan0 a4:5e:60:c2:11:0f and 00:00:00:00:00:00"))
        assertEquals("android_id=<redacted:id> serial: <redacted:id>", c("android_id=9774d56d682e549c serial: R58M12345"))
        assertEquals("\"account_name\": \"<redacted:account>\" USERNAME=steamuser", c("\"account_name\": \"some one\" USERNAME=steamuser"))
        // What a log is read for stays.
        for (l in listOf("12:34:56.789 0x80070005 C:\\\\Program Files\\\\Game\\\\a.exe", "01-01 20:10:11.123  1234  5678 I DirectGames: 1280x720", "trace:file:open \"D:\\\\x?y\"", "GET https://api.example.com/v2/games 404")) assertEquals(l, c(l))
    }

    @Test fun hiddenUnlessTheDeviceIsForTesting() {
        val d = java.nio.file.Files.createTempDirectory("dg").toFile()
        try {
            Nexus.look(d); assertFalse(Nexus.shown)
            java.io.File(d, "nexus-test").writeText(""); Nexus.look(d); assertTrue(Nexus.shown)
        } finally { java.io.File(d, "nexus-test").delete(); d.delete(); Nexus.look(d) }
        assertFalse(Nexus.shown)
    }
}
