package com.directgames

import com.directgames.core.Nexus
import com.directgames.core.NexusGet
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Files that were loaded with the phone's browser are found among the downloads. */
class NexusGetTest {
    @get:Rule val temp = TemporaryFolder()
    private val before = NexusGet.places
    private lateinit var d: File
    @Before fun begin() { d = temp.newFolder("Download"); NexusGet.places = { listOf(d) + d.listFiles()!!.filter { it.isDirectory } } }
    @After fun back() { NexusGet.places = before }

    private val game = Nexus.Game(5, "sky", "Skyrim")
    private fun pack(id: Int, bytes: Long, file: String = "a.zip") = Nexus.Pack(id, "P$id", "1.$id", "MAIN", bytes, 100L + id, "", file)
    private fun mod(id: Int) = Nexus.Mod(id, "Better \"Sky\"", "", "", "", 0, 0, null, null, "")
    private fun put(name: String, size: Int, head: String = "PK\u0003\u0004") = File(d, name).apply { parentFile!!.mkdirs(); writeText(head + "x".repeat(size - head.length)) }
    private fun waits(vararg p: Nexus.Pack, old: String? = null) = NexusGet.begin("g1", game, mod(172), p[0], p.toList(), old)
    private fun found(w: NexusGet.Wait) = NexusGet.find(w)?.let { "${it.file.name} ${it.pack?.id}" }

    @Test fun `the new file is taken, by its size or the number in its name`() {
        put("old.zip", 50); put("Other-9-1-1700000000.zip", 60)
        val w = waits(pack(1, 100), pack(2, 200)); assertNull(found(w))
        put("photo.zip", 70); assertNull("not of this mod", found(w))
        put("something without an ending", 100); assertEquals("something without an ending 1", found(w))
        put("Sky HD-172-1-2-1700000000.zip", 200); assertEquals("the one that was asked for first", "something without an ending 1", found(w))
    }

    @Test fun `another file of the mod counts, too`() {
        val w = waits(pack(1, 100), pack(2, 200))
        put("Sky HD-172-1-2-1700000000.zip", 200); assertEquals("Sky HD-172-1-2-1700000000.zip 2", found(w))
        d.listFiles()!!.forEach { it.delete() }
        // Of a size nobody knows: it may still be written to.
        put("Sky HD-172-1-2-1700000000.zip", 90); assertEquals("Sky HD-172-1-2-1700000000.zip null", found(w)); assertFalse(NexusGet.find(w)!!.whole)
    }

    @Test fun `what is still loading is left alone`() {
        val w = waits(pack(1, 100))
        for (n in listOf("Sky-172-1-1700000000.zip.crdownload", ".pending-1-Sky-172-1-1700000000.zip", "Sky-172-1-1700000000.zip.part")) put(n, 100)
        put("Sky-172-1-1700000001.zip", 100, "\u0000\u0000\u0000\u0000"); assertNull(found(w))
    }

    @Test fun `the same file from an earlier time is taken at once`() {
        put("Sky-172-1-1-1700000000.zip", 100); assertEquals("Sky-172-1-1-1700000000.zip 1", found(waits(pack(1, 100))))
        // The older version of a mod is not.
        assertNull(found(waits(pack(3, 300), old = "1")))
        // In a folder of the browser.
        put("Browser/x.7z", 300, "7z\u00bc\u00af"); val w = waits(pack(3, 300)); assertNull("was there, and nothing says what it is", found(w)); put("Browser/y.zip", 300); assertEquals("y.zip 3", found(w))
    }

    @Test fun `it is still known when the app was ended meanwhile`() {
        put("old.zip", 50); val w = waits(pack(1, 100), pack(2, 200), old = "3"); val r = NexusGet.read(NexusGet.text(w))
        assertEquals(listOf("g1", game, 172, "Better \"Sky\"", "3", w.at, w.known), listOf(r.game, r.g, r.mod, r.name, r.old, r.at, r.known))
        assertEquals(listOf(1, 2), r.others.map { it.id }); assertEquals(listOf<Any>(1, "P1", "1.1", 100L, 101L), listOf(r.pack.id, r.pack.name, r.pack.version, r.pack.bytes, r.pack.date))
        assertNull(NexusGet.read(NexusGet.text(waits(pack(1, 1)))).old)
        assertEquals("https://www.nexusmods.com/sky/mods/172?tab=files&file_id=1", NexusGet.page(r))
    }

    @Test fun `programs are not taken`() { assertThrows(java.io.IOException::class.java) { waits(pack(1, 1, "setup.exe")) } }
}
