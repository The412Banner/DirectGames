package com.directgames

import com.directgames.core.*
import com.directgames.play.Control
import com.directgames.play.Drawing
import com.directgames.play.Keys
import com.directgames.play.Kind
import com.directgames.play.Layout
import com.github.luben.zstd.ZstdOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class CoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun tar(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, data) in files) {
            val h = ByteArray(512)
            name.toByteArray().copyInto(h)
            "0000755".toByteArray().copyInto(h, 100)
            "%011o".format(data.size).toByteArray().copyInto(h, 124)
            h[156] = '0'.code.toByte()
            out.write(h); out.write(data); out.write(ByteArray((512 - data.size % 512) % 512))
        }
        out.write(ByteArray(1024))
        return ByteArrayOutputStream().also { z -> ZstdOutputStream(z).use { it.write(out.toByteArray()) } }.toByteArray()
    }

    @Test fun `packages unpack byte for byte`() {
        val a = ByteArray(1000) { it.toByte() }
        Archive.unpack(tar("x/a.bin" to a, "./b.bin" to ByteArray(512) { 7 }, "empty" to ByteArray(0)).inputStream(), temp.root)
        assertArrayEquals(a, File(temp.root, "x/a.bin").readBytes())
        assertEquals(512, File(temp.root, "b.bin").length())
        assertTrue(File(temp.root, "empty").isFile)
    }

    @Test fun `packages cannot write outside their folder`() {
        val dir = temp.newFolder("in")
        assertThrows(Archive.Bad::class.java) { Archive.unpack(tar("../evil" to ByteArray(3)).inputStream(), dir) }
        assertFalse(File(temp.root, "evil").exists())
        assertEquals(File(dir, "etc/x"), Archive.place(dir, "/etc/x"))
    }

    @Test fun `other files are refused`() {
        assertThrows(Archive.Bad::class.java) { Archive.unpack("hello there".byteInputStream(), temp.root) }
        assertThrows(Archive.Bad::class.java) { Archive.unpack(ByteArray(0).inputStream(), temp.root) }
    }

    @Test fun `community packages are recognised`() {
        File(temp.root, "profile.json").writeText("""{"type":"DXVK","versionName":"2.4.1","versionCode":0}""")
        assertEquals(PartType.DXVK to "2.4.1", Components.recognise(temp.root, "x"))
        File(temp.root, "profile.json").writeText("""{"type":"Box64","versionName":"1"}""")
        assertThrows(Archive.Bad::class.java) { Components.recognise(temp.root, "x") }
        File(temp.root, "profile.json").writeText("""{"type":"Box64EC","versionName":"0.4.5-x"}""")
        assertEquals(PartType.FEX to "Box64EC-0.4.5-x", Components.recognise(temp.root, "x"))
        File(temp.root, "profile.json").writeText("""{"type":"WOWBox64","versionName":"WOWBox64-0.4.4"}""")
        assertEquals(PartType.BOX64 to "WOWBox64-0.4.4", Components.recognise(temp.root, "x"))
        File(temp.root, "profile.json").delete()
        assertThrows(Archive.Bad::class.java) { Components.recognise(temp.root, "x") }
        File(temp.root, "meta.json").writeText("""{"name":"Turnip","libraryName":"a.so"}""")
        assertEquals(PartType.DRIVER to "Turnip", Components.recognise(temp.root, "x"))
    }

    @Test fun `presets are Bannerlator's`() {
        assertEquals("PERFORMANCE_TSO", Presets.usual(Engine.FEX).id)
        assertEquals(mapOf("FEX_TSOENABLED" to "1", "FEX_VECTORTSOENABLED" to "0", "FEX_MEMCPYSETTSOENABLED" to "0", "FEX_HALFBARRIERTSOENABLED" to "0", "FEX_X87REDUCEDPRECISION" to "1", "FEX_MULTIBLOCK" to "1"), Presets.usual(Engine.FEX).environment)
        assertEquals("EXTREME", Presets.usual(Engine.BOX64).id)
        assertEquals(mapOf("BOX64_DYNAREC_SAFEFLAGS" to "1", "BOX64_DYNAREC_FASTNAN" to "1", "BOX64_DYNAREC_FASTROUND" to "1", "BOX64_DYNAREC_X87DOUBLE" to "0", "BOX64_DYNAREC_BIGBLOCK" to "3", "BOX64_DYNAREC_STRONGMEM" to "0", "BOX64_DYNAREC_FORWARD" to "512",
            "BOX64_DYNAREC_CALLRET" to "1", "BOX64_DYNAREC_WAIT" to "1", "BOX64_AVX" to "0", "BOX64_UNITYPLAYER" to "0", "BOX64_MMAP32" to "1", "BOX64_DYNAREC_WEAKBARRIER" to "1", "BOX64_DYNAREC_DIRTY" to "1", "BOX64_DYNAREC_NATIVEFLAGS" to "0"), Presets.usual(Engine.BOX64).environment)
        assertEquals(11, Presets.all(Engine.FEX).size); assertEquals(10, Presets.all(Engine.BOX64).size)
        // Every one of Extreme-2's 32 settings is there.
        assertEquals(32, Presets.all(Engine.BOX64).first { it.id == "EXTREME_2" }.environment.size)
        for (e in Engine.entries) for (p in Presets.all(e)) assertTrue(p.id, p.environment.values.none { it.isEmpty() })
        assertEquals("DENUVO", Presets.pick(Engine.FEX, "DENUVO", "EXTREME").id)
        assertEquals("EXTREME", Presets.pick(Engine.FEX, null, "EXTREME").id)
        assertEquals("PERFORMANCE_TSO", Presets.pick(Engine.FEX, "gone", null).id)
    }

    @Test fun `a Wine of PC programs is told apart and runs in Box64`() {
        fun wine(name: String, vararg folders: String) = Part(PartType.WINE, name, temp.newFolder(name).also { d -> folders.forEach { File(d, "lib/wine/$it").mkdirs() } }, ours = false, forMali = false)
        assertEquals(com.directgames.core.Kind.ARM, wine("arm", "aarch64-unix", "aarch64-windows", "i386-windows").kind)
        val pc = wine("pc", "x86_64-unix", "x86_64-windows", "i386-windows")
        assertEquals(com.directgames.core.Kind.X86, pc.kind)
        assertEquals("x86_64-windows", pc.folders.first { it.first == "system32" }.second)
        assertFalse(Components.sameWine("DroidDeck-Proton 11-19.1", "DroidDeck-Proton-11.0-19.1-x86_64 (v21)"))
        assertTrue(Components.sameWine("DroidDeck-Proton 11-19.1", "DroidDeck-Proton-11.0-19.1-arm64ec (v21)"))
    }

    @Test fun `idle services stay off in Box64`() {
        val b = "\\\\"
        fun key(s: String, start: String) = "[System${b}ControlSet001${b}Services${b}$s] 1798122297\n#time=1\n\"Start\"=dword:0000000$start\n"
        val was = key("RpcSs", "3") + key("MountMgr", "0") + key("winebus", "2") + "[System${b}ControlSet001${b}Services${b}RpcSs${b}Security] 1\n\"Start\"=dword:00000003\n"
        assertEquals(was.replaceFirst("dword:00000003", "dword:00000004").replace("dword:00000002", "dword:00000004"), Box64.quiet(was))
    }

    @Test fun `saves change over to another Windows folder`() {
        val game = temp.newFolder("g"); val a = File(game, "windows-arm"); val b = File(game, "windows")
        File(a, "drive_c/users/xuser/Documents/s").apply { parentFile!!.mkdirs(); writeText("newer") }
        File(b, "drive_c/users/xuser/Documents/s").apply { parentFile!!.mkdirs(); writeText("older") }
        Saves.move(a, b)
        assertEquals("newer", File(b, "drive_c/users/xuser/Documents/s").readText())
        assertEquals("newer", File(a, "drive_c/users/xuser/Documents/s").readText())
        assertFalse(File(game, "move.zip").exists())
    }

    @Test fun `libraries are chosen by us, the game and the user`() {
        assertEquals("d3d11=n,b;mscoree=;d3dgear64=", Runner.overrides("d3d11=n,b;mscoree=", "TheCrew2.exe", null))
        assertEquals("d3d11=n,b;d3dgear64=;d3dgear64=n", Runner.overrides("d3d11=n,b", "TheCrew2_BE.exe", "d3dgear64=n;"))
        assertEquals("d3d11=n,b;version=n", Runner.overrides("d3d11=n,b", "GTAIV.exe", " version=n "))
        assertEquals("d3d11=n,b", Runner.overrides("d3d11=n,b", "GTAIV.exe", ""))
    }

    @Test fun `mod loaders beside a game are found`() {
        val d = temp.newFolder("mods")
        assertEquals(emptyList<String>(), Runner.besideGame(d)); assertEquals(emptyList<String>(), Runner.besideGame(null))
        for (n in listOf("DINPUT8.dll", "Version.DLL", "d3d9.dll", "game.exe")) File(d, n).writeText("x")
        assertEquals(listOf("version", "dinput8"), Runner.besideGame(d))
    }

    /** A cabinet with one folder, packed as Microsoft does: blocks of 32 KB that refer to the one before. */
    private fun cabinet(files: Map<String, ByteArray>): ByteArray {
        val all = files.values.fold(ByteArray(0)) { x, y -> x + y }
        val blocks = all.indices.step(32768).map { from ->
            val d = java.util.zip.Deflater(9, true)
            if (from > 0) d.setDictionary(all, from - 32768, 32768)
            val n = minOf(32768, all.size - from)
            d.setInput(all, from, n); d.finish()
            val b = ByteArray(40000); val c = d.deflate(b); n to "CK".toByteArray() + b.copyOf(c)
        }
        fun le(size: Int, v: Int) = ByteArray(size) { (v shr (8 * it)).toByte() }
        var table = ByteArray(0); var off = 0
        for ((n, d) in files) { table += le(4, d.size) + le(4, off) + le(2, 0) + ByteArray(6) + n.toByteArray() + 0; off += d.size }
        val data = 44 + table.size
        val body = blocks.fold(ByteArray(0)) { x, (n, c) -> x + le(4, 0) + le(2, c.size) + le(2, n) + c }
        return "MSCF".toByteArray() + le(4, 0) + le(4, data + body.size) + le(4, 0) + le(4, 44) + le(4, 0) + byteArrayOf(3, 1) + le(2, 1) + le(2, files.size) + le(2, 0) + le(4, 0) + le(4, data) + le(2, blocks.size) + le(2, 1) + table + body
    }

    @Test fun `libraries come out of Microsoft's installers`() {
        val big = ByteArray(100_000) { (it * 31 / 7 % 90).toByte() }
        val inner = cabinet(mapOf("mfc140.dll_arm64" to "arm".toByteArray(), "mfc140.dll_amd64" to big, "mfc140u.dll_amd64" to "u".toByteArray(), "mfc140enu.dll_amd64" to "e".toByteArray(), "mfc140deu.dll_amd64" to "d".toByteArray()))
        val exe = ByteArray(5000) { 7 } + cabinet(mapOf("a0" to "a setup file".toByteArray(), "a3" to inner)) + ByteArray(99)
        val to = File(temp.root, "vc")
        WindowsPart.take(exe, "mfc140", to)
        assertEquals(setOf("mfc140.dll", "mfc140u.dll", "mfc140enu.dll"), to.list()!!.toSet())
        assertArrayEquals(big, File(to, "mfc140.dll").readBytes())
        assertThrows(java.io.IOException::class.java) { WindowsPart.take(exe, "mfc120", File(temp.root, "none")) }
        // The real ones, where they lie at hand.
        val real = File("/tmp/vc/old")
        for ((f, n, bytes) in listOf(Triple("22x64", "mfc140", 5629600), Triple("22x86", "mfc140", 4853888), Triple("12x64", "mfc120", 5608096), Triple("11x86", "mfc110", 4421192))) File(real, "$f.exe").takeIf { it.isFile }?.let {
            val d = File(temp.root, f); WindowsPart.take(it.readBytes(), n, d); assertEquals(bytes.toLong(), File(d, "$n.dll").length()); assertEquals(3, d.list()!!.size)
        }
    }

    @Test fun `what an installer left out comes back`() {
        val pattern = File(temp.root, "pattern").apply { mkdirs() }
        val game = File(temp.root, "game").apply { mkdirs() }
        val wine = File(temp.root, "wine.dll").apply { writeText("wine") }
        java.nio.file.Files.createSymbolicLink(File(pattern, "a.dll").toPath(), wine.toPath())
        java.nio.file.Files.createSymbolicLink(File(pattern, "b.dll").toPath(), wine.toPath())
        File(pattern, "c.dll").writeText("pattern"); File(pattern, "c.ini").writeText("settings")
        File(game, "b.dll").writeText("the installer's")
        Sharing.mend(game, pattern)
        assertEquals("wine", File(game, "a.dll").readText()); assertEquals("the installer's", File(game, "b.dll").readText())
        assertEquals("pattern", File(game, "c.dll").readText()); assertFalse(File(game, "c.ini").exists())
    }

    @Test fun `DXVK is told what was chosen`() {
        val usual = DirectX.environment({ it.usual }, 1280 to 720, 1920 to 1080)
        assertEquals(mapOf("DXVK_ASYNC" to "1", "DXVK_GPLASYNCCACHE" to "1"), usual)
        val v = mapOf(DirectX.ASYNC to "off", DirectX.CACHE to "off", DirectX.CAP to "60", DirectX.FILTER to "16", DirectX.SHARP to "auto")
        // A phone held upright still shows the game sideways.
        assertEquals(mapOf("DXVK_FRAME_RATE" to "60", "DXVK_CONFIG" to "dxgi.maxFrameRate = 60; d3d9.maxFrameRate = 60; d3d9.samplerAnisotropy = 16; d3d11.samplerAnisotropy = 16; d3d9.samplerLodBias = -0.58; d3d11.samplerLodBias = -0.58"), DirectX.environment({ v[it] ?: it.usual }, 1280 to 720, 1080 to 1920))
        assertEquals(0f, DirectX.bias(1920 to 1080, 1920 to 1080), 0f)
        for (d in DirectX.entries) assertTrue(d.title, d.isSwitch || d.choices.any { it.first == d.usual })
    }

    @Test fun `saves can be laid over a new Windows`() {
        val c = temp.newFolder("one"); File(c, "users/xuser/Documents/a").apply { parentFile!!.mkdirs(); writeText("mine") }
        val zip = temp.newFile("over.zip"); Saves.write(Saves.files(c, null), "m", zip)
        val n = temp.newFolder("two"); File(n, "users/xuser/Desktop/new").apply { parentFile!!.mkdirs(); writeText("new") }
        Saves.restore(zip, n, null, clear = false)
        assertEquals("mine", File(n, "users/xuser/Documents/a").readText())
        assertTrue(File(n, "users/xuser/Desktop/new").isFile)
    }

    @Test fun `phones get the right parts`() {
        assertTrue(Phone("Adreno (TM) 830").wantsTurnip)
        assertEquals(830, Phone("Adreno (TM) 830").model)
        assertFalse(Phone("Adreno (TM) 512").wantsTurnip)
        assertEquals(Phone.Family.MALI, Phone("Mali-G57 MC2").family)
        assertEquals(925, Phone("Immortalis-G925 MC12").model)
        assertFalse(Phone("Mali-G57 MC2").wantsTurnip)
        assertFalse(Phone("Xclipse 940").wantsTurnip)
    }

    private fun game(path: String, size: Int) = File(temp.root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }

    @Test fun `the game is found among its helpers`() {
        game("DiRT Showdown/showdown.exe", 5000); game("DiRT Showdown/support/vcredist_x86.exe", 90000); game("DiRT Showdown/unins000.exe", 800)
        game("Big Game/launcher.exe", 90000); game("Big Game/bin/x64/BigGame.exe", 60000)
        game("Unreal One/UnrealOne/Binaries/Win64/UnrealOne-Win64-Shipping.exe", 9000); game("Unreal One/Engine/Extras/Redist/en-us/UE4PrereqSetup_x64.exe", 90000)
        game("Only Tools/setup.exe", 100); File(temp.root, "Empty").mkdirs()
        val found = GameFinder.find(temp.root).associate { it.name to it.exe.name }
        assertEquals(mapOf("DiRT Showdown" to "showdown.exe", "Big Game" to "BigGame.exe", "Unreal One" to "UnrealOne-Win64-Shipping.exe"), found)
        assertEquals("showdown.exe", GameFinder.find(File(temp.root, "DiRT Showdown")).single().exe.name)
    }

    @Test fun `a game can be kept from DirectX 12`() {
        assertEquals("d3d8,d3d11,dxgi=n,b;d3d12,d3d12core=;xinput1_3=n,b", Runner.without12("d3d8,d3d11,dxgi,d3d12,d3d12core=n,b;xinput1_3=n,b"))
    }

    @Test fun `start options keep quoted parts`() {
        assertEquals(listOf("-a", "b c", "-d"), Runner.split("""-a "b c"  -d"""))
        assertEquals(emptyList<String>(), Runner.split("  "))
    }

    @Test fun `keys match a PC keyboard`() {
        assertEquals(0x1e, Keys.scan(android.view.KeyEvent.KEYCODE_A))
        assertEquals(0x2c, Keys.scan(android.view.KeyEvent.KEYCODE_Z))
        assertEquals(0x11, Keys.scan(android.view.KeyEvent.KEYCODE_W))
        assertEquals(0x148, Keys.scan(android.view.KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(0x0b, Keys.scan(android.view.KeyEvent.KEYCODE_0))
    }

    @Test fun `version text is read`() {
        val head = { length: Int -> "\u0040${length.toChar()}\u0001" }
        val data = "${head(9)}ProductName\u0000\u0000Showdown\u0000".toByteArray(Charsets.UTF_16LE)
        assertEquals("Showdown", ExeInfo.versionText(data, "ProductName"))
        assertNull(ExeInfo.versionText(data, "Nothing"))
        // Streets of Rage Remake: an empty product name followed by the next entry.
        // Its entry says 36 bytes in all, 2 letters of text, and both are nothing.
        val empty = "\u0024\u0002\u0001ProductName\u0000\u0000\u0000\u00004\u0010\u0001ProductVersion\u0000".toByteArray(Charsets.UTF_16LE)
        assertNull(ExeInfo.versionText(empty, "ProductName"))
    }

    @Test fun `saves go out and come back`() {
        val c = temp.newFolder("drive_c")
        fun put(path: String, text: String) = File(c, path).apply { parentFile!!.mkdirs(); writeText(text) }
        put("users/xuser/Documents/My Games/A/save.dat", "one"); put("ProgramData/Steam/x/storage/s", "two")
        put("users/xuser/AppData/Local/Temp/junk", "no"); put("ProgramData/Microsoft/Windows/m", "no"); put("windows/system32/a.dll", "no")
        val extra = temp.newFolder("game").also { File(it, "SaveGame.sav").writeText("three") }
        val files = Saves.files(c, extra)
        assertEquals(setOf("windows/users/xuser/Documents/My Games/A/save.dat", "windows/ProgramData/Steam/x/storage/s", "game/SaveGame.sav"), files.keys)
        val zip = temp.newFile("b.zip")
        Saves.write(files, "mark", zip)
        put("users/xuser/Documents/My Games/A/save.dat", "changed"); put("users/xuser/Documents/later.dat", "later")
        File(extra, "holiday.jpg").writeText("mine"); File(extra, "SaveGame.sav").writeText("changed")
        Saves.restore(zip, c, extra)
        assertEquals("a file of the user's stays", "mine", File(extra, "holiday.jpg").readText())
        assertEquals("one", File(c, "users/xuser/Documents/My Games/A/save.dat").readText())
        assertFalse(File(c, "users/xuser/Documents/later.dat").exists())
        assertEquals("no", File(c, "ProgramData/Microsoft/Windows/m").readText())
        assertEquals("three", File(extra, "SaveGame.sav").readText())
    }

    @Test fun `a foreign zip does not touch the saves`() {
        val c = temp.newFolder("drive_c")
        val save = File(c, "users/x/save").apply { parentFile!!.mkdirs(); writeText("keep") }
        val zip = temp.newFile("evil.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("windows/users/../../../evil")); z.write(1); z.closeEntry() }
        assertThrows(Archive.Bad::class.java) { Saves.restore(zip, c, null) }
        assertEquals("keep", save.readText())
    }

    @Test fun `a missing file names the part that brings it`() {
        assertEquals(WindowsPart.DIRECT3D, WindowsPart.bringing("d3dx9_43.dll"))
        assertEquals(WindowsPart.XAUDIO, WindowsPart.bringing("XAudio2_7.dll"))
        assertEquals(WindowsPart.VCRUN2010, WindowsPart.bringing("MSVCR100.dll"))
        assertEquals(WindowsPart.VCRUN2022, WindowsPart.bringing("MFC140.dll"))
        assertEquals(WindowsPart.VCRUN2013, WindowsPart.bringing("mfc120u.dll"))
        assertNull(WindowsPart.bringing("OpenAL32.dll"))
    }

    /** A tiny but valid 32-bit program that names the given .dll files. */
    private fun program(vararg dlls: String): ByteArray {
        val b = java.nio.ByteBuffer.allocate(4096).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putShort(0, 0x5a4d); b.putInt(60, 64); b.putInt(64, 0x4550); b.putShort(70, 1); b.putShort(84, 224)
        b.putShort(88, 0x10b); b.putInt(88 + 96 + 8, 0x1000)
        val section = 88 + 224
        b.putInt(section + 8, 0x1000); b.putInt(section + 12, 0x1000); b.putInt(section + 16, 0x800); b.putInt(section + 20, 0x400)
        var text = 0x200
        dlls.forEachIndexed { i, n -> b.putInt(0x400 + i * 20 + 12, 0x1000 + text); n.toByteArray().forEachIndexed { k, c -> b.put(0x400 + text + k, c) }; text += n.length + 1 }
        return b.array()
    }

    @Test fun `triggers count by what they send`() {
        val a = FloatArray(6)
        // Says it can tell how far, sends presses only; the sticks move meanwhile.
        com.directgames.play.Triggers().apply {
            axes(0f, 0f); key(0, true); axes(0f, 0f); put(a); assertEquals(1f, a[4]); assertEquals(0f, a[5])
            key(1, true); key(0, false); put(a); assertEquals(0f, a[4]); assertEquals(1f, a[5])
            release(); put(a); assertEquals(0f, a[5])
        }
        // Sends both: how far it is pressed wins, and a press later on does not make it full.
        com.directgames.play.Triggers().apply {
            key(0, true); axes(0.3f, 0f); put(a); assertEquals(0.3f, a[4])
            axes(0f, 0f); put(a); assertEquals(0f, a[4])
            key(1, true); axes(0f, 0.1f); put(a); assertEquals(0.1f, a[5])
        }
    }

    @Test fun `a dot net program is known by its header`() {
        val plain = File(temp.root, "plain.exe").apply { writeBytes(program("KERNEL32.dll")) }
        val net = File(temp.root, "net.exe").apply { writeBytes(program("mscoree.dll").also { java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(88 + 96 + 14 * 8, 0x1100) }) }
        assertFalse(ExeInfo.isDotNet(plain)); assertTrue(ExeInfo.isDotNet(net)); assertFalse(ExeInfo.isDotNet(File(temp.root, "none.exe")))
        assertEquals(setOf(WindowsPart.DOTNET), WindowsPart.needed(net) { true })
        // A tool made with .NET beside a game does not make the game one.
        assertEquals(emptySet<WindowsPart>(), WindowsPart.needed(plain) { true })
        assertEquals("d3d9=n,b;tabtip.exe,mshtml=", Runner.withDotNet("d3d9=n,b;tabtip.exe,mscoree,mshtml="))
    }

    @Test fun `a game's needs are read from its files`() {
        val exe = File(temp.root, "game.exe").apply { writeBytes(program("KERNEL32.dll", "d3dx9_43.dll", "XAudio2_7.dll", "helper.dll")) }
        File(temp.root, "helper.dll").writeBytes(program("MSVCR100.dll", "dplayx.dll"))
        assertEquals(setOf("kernel32.dll", "d3dx9_43.dll", "xaudio2_7.dll", "helper.dll"), ExeInfo.imports(exe))
        // Wine has these two, so only DirectX's helpers and DirectPlay are left.
        assertEquals(setOf(WindowsPart.DIRECT3D, WindowsPart.DIRECTPLAY), WindowsPart.needed(exe) { it in setOf("xaudio2_7.dll", "msvcr100.dll", "d3dx9_43.dll") })
        File(temp.root, "d3dx9_43.dll").writeBytes(program())
        assertEquals(setOf(WindowsPart.DIRECTPLAY), WindowsPart.needed(exe) { it in setOf("xaudio2_7.dll", "msvcr100.dll") })
        assertEquals(emptySet<String>(), ExeInfo.imports(File(temp.root, "nothing.exe")))
        // A starter program: the real game lies deeper.
        val stub = File(temp.newFolder("Stub"), "Stub.exe").apply { writeBytes(program("KERNEL32.dll")) }
        File(stub.parentFile, "Stub/Binaries/Win64").mkdirs()
        File(stub.parentFile, "Stub/Binaries/Win64/Stub-Shipping.exe").writeBytes(program("xapofx1_5.dll"))
        assertEquals(setOf(WindowsPart.XAUDIO), WindowsPart.needed(stub) { false })
    }

    @Test fun `community lists give only what can work`() {
        val list = Repo.parse("""[{"type":"DXVK","verName":"dxvk-2.4.1","remoteUrl":"https://x/a.wcp"},{"type":"DXVK","verName":"dxvk-2.10","remoteUrl":"https://x/b.wcp"},
            {"type":"DXVK","verName":"bad","remoteUrl":"http://x/c.wcp"},{"type":"Box64","verName":"n","remoteUrl":"https://x/d"},{"type":"GpuDriver","verName":"T-Linux","remoteUrl":"https://x/e"},
            {"type":"GpuDriver","verName":"T","remoteUrl":"https://x/f"},{"type":"Proton","verName":"DroidDeck-Proton-11.0-19.1-arm64ec (v21)","remoteUrl":"https://x/g"},{"type":"Proton","verName":"Proton-9-x86_64","remoteUrl":"https://x/h"}]""")
        assertEquals(listOf("dxvk-2.10", "dxvk-2.4.1"), Repo.pick(list, PartType.DXVK).map { it.name })
        assertEquals(listOf("T"), Repo.pick(list, PartType.DRIVER).map { it.name })
        assertEquals(listOf("DroidDeck-Proton-11.0-19.1-arm64ec (v21)"), Repo.pick(list, PartType.WINE).map { it.name })
        val rel = Repo.releases("""[{"assets":[{"name":"DD-Turnip-v1.6.0.zip","browser_download_url":"https://x/1"},{"name":"notes.txt","browser_download_url":"https://x/2"}]}]""", Regex("""(?i)\.zip$"""))
        assertEquals(listOf("DD-Turnip-v1.6.0"), rel.map { it.name })
    }

    @Test fun `every kind has somewhere to come from`() {
        for (t in PartType.entries) for (gpu in listOf("Adreno (TM) 830", "Mali-G57 MC2")) assertTrue("$t $gpu", Repo.all.any { it.has(t, Phone(gpu)) })
    }

    @Test fun `titles are matched like a person would`() {
        assertEquals(1.0, GameNames.match("DiRT Showdown", "DIRT Showdown"), 0.0)
        assertTrue(GameNames.match("Dirt 3", "DiRT 3: Complete Edition") >= GameNames.SURE)
        assertTrue(GameNames.match("DOOM II", "Doom 2") >= GameNames.SURE)
        assertTrue(GameNames.match("HollowKnight", "Hollow Knight") >= GameNames.SURE)
        assertTrue(GameNames.match("Batman Arkham City GOTY", "Batman: Arkham City - Game of the Year Edition") >= GameNames.SURE)
        assertTrue(GameNames.match("Hades", "Hades II") < GameNames.SURE)
        assertTrue(GameNames.match("DiRT 3", "DiRT 2") < GameNames.SURE)
        assertTrue(GameNames.match("Crysis 3", "Crysis 3 Remastered") < GameNames.SURE)
        assertTrue(GameNames.match("Streets of Rage Remake", "Streets of Rage 4") < GameNames.SURE)
        assertEquals("The Witcher 3: Wild Hunt", GameNames.pick("The Witcher 3", listOf("The Witcher 2: Assassins of Kings", "The Witcher 3: Wild Hunt")) { it })
        assertNull(GameNames.pick("Batman", listOf("Batman: Arkham City", "Batman: Arkham Origins")) { it })
    }

    @Test fun `folder names become titles`() {
        assertEquals("Hollow Knight", GameNames.tidy("Hollow Knight [FitGirl Repack]"))
        assertEquals("Dead Cells", GameNames.tidy("Dead.Cells.v1.2.3-CODEX"))
        assertEquals("Insane 2", GameNames.tidy("Insane_2"))
        assertEquals("Left 4 Dead 2", GameNames.tidy("Left 4 Dead 2 v2.2.4.1"))
    }

    @Test fun `a game's files name it`() {
        val apps = temp.newFolder("steamapps")
        val exe = File(apps, "common/dirt 3/bin/win64/dirt3_game.exe").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        File(apps, "appmanifest_44320.acf").writeText("\"AppState\"\n{\n\t\"appid\"\t\t\"44320\"\n\t\"name\"\t\t\"DiRT 3\"\n\t\"installdir\"\t\t\"DiRT 3\"\n}")
        assertEquals(GameNames.Known(44320, listOf("DiRT 3", "dirt3 game")).steam, GameNames.known(exe, null).steam)
        assertEquals("DiRT 3", GameNames.known(exe, "Unity Player").names.first())
        val other = File(temp.root, "Games/Insane 2/Insane2.exe").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        File(other.parentFile, "steam_appid.txt").writeText("480")
        assertEquals(GameNames.Known(null, listOf("Insane 2")), GameNames.known(other, "Insane2"))
    }

    @Test fun `the game's folder is the whole game`() {
        fun file(path: String) = File(temp.root, path).also { it.parentFile!!.mkdirs(); it.writeText("x") }
        fun top(path: String) = GameNames.folder(file(path))!!.relativeTo(temp.root.absoluteFile).path
        file("Games/crypt/game/goggame-1432297044.info").writeText("{\"name\": \"Crypt of the NecroDancer\"}")
        assertEquals("Games/crypt/game", top("Games/crypt/game/NecroDancer64/NecroDancer.exe"))
        assertEquals("Crypt of the NecroDancer", GameNames.known(File(temp.root, "Games/crypt/game/NecroDancer64/NecroDancer.exe"), null).names.first())
        assertEquals("steamapps/common/Thing", top("steamapps/common/Thing/Thing64/Thing.exe"))
        file("Games/Old one/engine.dll")
        assertEquals("Games/Old one", top("Games/Old one/Program/old.exe"))
        assertEquals("Games/Old one", top("Games/Old one/Binaries/Win64/old.exe"))
        file("Games/loose.dll")
        assertEquals("Games/Insane 2", top("Games/Insane 2/Insane2.exe"))
        assertEquals("Games/Two/Super 64", top("Games/Two/Super 64/Super.exe"))
    }

    @Test fun `small screen sizes find their place in wine`() {
        val f = temp.newFile("win32u.so").apply { writeBytes(ByteArray(64) { 9 } + ScreenSizes.before + ByteArray(20)) }
        assertTrue(ScreenSizes.apply(f))
        assertArrayEquals(ScreenSizes.after, f.readBytes().copyOfRange(64, 64 + ScreenSizes.after.size))
        assertTrue(ScreenSizes.apply(f))
        f.writeBytes(ByteArray(500))
        assertFalse(ScreenSizes.apply(f))
        assertEquals(500, f.length())
    }

    @Test fun `deleting never leaves the folder`() {
        val outside = temp.newFolder("sdcard").also { File(it, "photo.jpg").writeText("dear"); File(it, "more").mkdirs(); File(it, "more/film.mp4").writeText("dearer") }
        val home = temp.newFolder("files")
        val dir = File(home, "windows/dosdevices").apply { mkdirs() }
        File(home, "windows/file").writeText("x")
        java.nio.file.Files.createSymbolicLink(File(dir, "d:").toPath(), outside.toPath())
        java.nio.file.Files.createSymbolicLink(File(dir, "z:").toPath(), File("/").toPath())
        java.nio.file.Files.createSymbolicLink(File(dir, "gone").toPath(), File("/nowhere").toPath())
        Wipe.folder(File(home, "windows"), home)
        assertFalse(File(home, "windows").exists())
        assertEquals("dear", File(outside, "photo.jpg").readText())
        assertEquals("dearer", File(outside, "more/film.mp4").readText())
        // A folder that is itself a link: only the link goes.
        java.nio.file.Files.createSymbolicLink(File(home, "link").toPath(), outside.toPath())
        Wipe.folder(File(home, "link"), home)
        assertTrue(File(outside, "photo.jpg").isFile && !File(home, "link").exists())
        for (wrong in listOf(outside, home, File(home, "../sdcard"))) assertThrows(IllegalArgumentException::class.java) { Wipe.folder(wrong, home) }
        assertTrue(File(outside, "photo.jpg").isFile)
    }

    @Test fun `nothing else deletes folders`() {
        val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" && it.name != "Wipe.kt" }.toList()
        assertTrue(sources.size > 10)
        for (f in sources) assertFalse(f.name, "deleteRecursively" in f.readText())
    }

    @Test fun `start options and variables`() {
        assertEquals(emptyMap<String, String>() to listOf("-windowed", "-name", "A B"), Runner.startOptions("""-windowed -name "A B""""))
        assertEquals(mapOf("DXVK_HUD" to "fps", "WINEDLLOVERRIDES" to "d3d9=n,b") to listOf("-dx11"), Runner.startOptions("""DXVK_HUD=fps WINEDLLOVERRIDES="d3d9=n,b" %command% -dx11"""))
        assertEquals(mapOf("A" to "1") to listOf("-x", "B=2"), Runner.startOptions("A=1 -x B=2"))
        assertEquals(mapOf("A" to "1", "B" to "x y"), Runner.variables("A=1\n  B=x y \nnonsense\n=3"))
        // Those of all games, then the game's own.
        assertEquals(mapOf("DXVK_HUD" to "0", "A" to "1", "WINEDLLOVERRIDES" to "x=n;x=b;y=n"), Runner.variables("DXVK_HUD=full\nWINEDLLOVERRIDES=x=n;", "DXVK_HUD=0\nA=1\nWINEDLLOVERRIDES=x=b;y=n"))
        assertEquals(mapOf("DXVK_HUD" to "full"), Runner.variables("DXVK_HUD=full", ""))
    }

    @Test fun `storages are called what they are`() {
        assertEquals("Internal storage", com.directgames.ui.storageName(false, "Internal shared storage"))
        assertEquals("SD card", com.directgames.ui.storageName(true, "android"))
        assertEquals("USB drive", com.directgames.ui.storageName(true, "SanDisk USB drive"))
        assertEquals("android", com.directgames.ui.storageName(true, "android", twice = true))
    }

    @Test fun `an engine's name is not a game's`() {
        for (n in listOf("LÖVE", "love", "Godot Engine", "Adobe Flash Player 32")) assertTrue(n, GameNames.isEngine(n))
        for (n in listOf("Balatro", "Lovely Planet", "Godotfather", "Gloverdose")) assertFalse(n, GameNames.isEngine(n))
        val exe = File(temp.newFolder("Games", "Balatro"), "Balatro.exe").apply { writeText("x") }
        assertEquals("Balatro", GameNames.known(exe, "LÖVE").names.first())
    }

    @Test fun `the loading bar only goes forward and learns`() {
        val f = File(temp.root, "start.txt")
        val first = com.directgames.play.Loading(f, true)
        val seen = (0..200).map { first.at(it * 100L, it >= 50, if (it < 50) 0 else (it - 50) * 20) }
        assertEquals(seen.sorted(), seen)
        assertTrue(seen.first() == 0f && seen.last() < 1f)
        first.done(3000)
        assertEquals("5000 3000", f.readText())
        // The next start takes the same: about two fifths at the picture, half the rest at half the shaders.
        val next = com.directgames.play.Loading(f, true)
        next.at(4900, false, 0)
        assertEquals(0.4f, next.at(5000, true, 0), 0.01f)
        assertEquals(0.7f, next.at(6000, true, 1500), 0.01f)
    }

    @Test fun `one Proton under two names`() {
        assertTrue(Components.sameWine("DroidDeck-Proton 11-19.1", "11.0-19.1-arm64ec"))
        for (n in listOf("11.0-14.1-arm64ec", "GE-Proton11-19.1", "11.0-3-arm64ec", "Wine 10")) assertFalse(n, Components.sameWine("DroidDeck-Proton 11-19.1", n))
    }

    @Test fun `games share what never changes and keep the rest`() {
        fun put(path: String, text: String) = File(temp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
        fun isLink(f: File) = java.nio.file.Files.isSymbolicLink(f.toPath())
        val wine = put("wine/a.dll", "from wine")
        val pattern = File(temp.root, "template/one")
        put("template/one/system.reg", "settings"); put("template/one/ready", "x")
        val big = put("template/one/drive_c/windows/winsxs/big.dll", "common")
        put("template/one/drive_c/windows/win.ini", "ini")
        File(pattern, "drive_c/windows/system32").mkdirs()
        Sharing.link(File(pattern, "drive_c/windows/system32/a.dll"), wine)

        val game = File(temp.root, "game")
        Sharing.copy(pattern, game)
        val mine = File(game, "drive_c/windows/winsxs/big.dll")
        val a = File(game, "drive_c/windows/system32/a.dll")
        assertTrue(isLink(mine) && isLink(a))
        assertFalse(isLink(File(game, "system.reg")) || isLink(File(game, "drive_c/windows/win.ini")) || File(game, "ready").exists())

        // An installer: nothing it writes reaches the common files.
        Sharing.loosen(File(game, "drive_c"), temp.root)
        assertFalse(isLink(mine) || isLink(a))
        a.writeText("from the installer")
        assertEquals("from wine", wine.readText())
        // Afterwards what is still the same is shared again, the new file stays.
        Sharing.thin(game, pattern, File(temp.root, "template"))
        assertTrue(isLink(mine))
        assertEquals("from the installer", a.readText())
        assertFalse(isLink(a))

        // Another Wine with its own pattern; then the first one goes.
        put("template/two/drive_c/windows/winsxs/big.dll", "common 2")
        Sharing.link(File(game, "drive_c/windows/winsxs/old.dll"), put("template/one/drive_c/windows/winsxs/old.dll", "only there"))
        Sharing.thin(game, File(temp.root, "template/two"), File(temp.root, "template"))
        assertEquals("common 2", mine.readText())
        Wipe.folder(pattern, temp.root)
        Sharing.tidy(File(game, "drive_c"), File(temp.root, "template"))
        assertFalse(isLink(File(game, "drive_c/windows/winsxs/old.dll")))
        assertEquals("settings", File(game, "system.reg").readText())
        assertFalse(big.exists())
    }

    @Test fun `a game follows to another Wine and leaves nothing of the old one behind`() {
        fun put(path: String, text: String) = File(temp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
        val (one, two) = listOf("one", "two").map { put("wine/$it/nls/c_1252.nls", "table") }
        val gone = put("wine/one/lib/winex11.drv", "x11")
        val dxvk = put("dxvk/d3d11.dll", "dxvk")
        Sharing.link(put("template/two/system32/c_1252.nls", ""), two)
        Sharing.link(put("template/two/system32/d3d11.dll", ""), put("wine/two/lib/d3d11.dll", "wine's"))
        val game = File(temp.root, "game")
        Sharing.link(put("game/system32/c_1252.nls", ""), one)
        Sharing.link(put("game/system32/winex11.drv", ""), gone)
        Sharing.link(put("game/system32/d3d11.dll", ""), dxvk)
        Wipe.folder(File(temp.root, "wine/one"), temp.root)

        val roots = arrayOf(File(temp.root, "template"), File(temp.root, "wine"))
        Sharing.thin(game, File(temp.root, "template/two"), *roots)
        Sharing.tidy(game, *roots)
        assertEquals("table", File(game, "system32/c_1252.nls").readText())
        assertEquals("dxvk", File(game, "system32/d3d11.dll").readText())
        assertFalse(java.nio.file.Files.exists(File(game, "system32/winex11.drv").toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
    }

    @Test fun `registry values are changed in place or added`() {
        val f = File(temp.root, "user.reg").apply { writeText("WINE REGISTRY Version 2\n\n[Control Panel\\\\Colors] 17\n#time=1\n\"Window\"=\"255 255 255\"\n\"Menu\"=\"1 1 1\"\n\n[Software] 5\n") }
        Registry(f).set("Control Panel\\Colors", "Window", "48 48 48").set("Control Panel\\Colors", "Hilight", "2 136 209").set("Software\\Classes\\.exe", null, "exefile").set("Control Panel\\Desktop", "Wallpaper", "C:\\a.bmp").save()
        assertEquals("WINE REGISTRY Version 2\n\n[Control Panel\\\\Colors] 17\n#time=1\n\"Hilight\"=\"2 136 209\"\n\"Window\"=\"48 48 48\"\n\"Menu\"=\"1 1 1\"\n\n[Software] 5\n\n[Software\\\\Classes\\\\.exe] 1\n@=\"exefile\"\n\n[Control Panel\\\\Desktop] 1\n\"Wallpaper\"=\"C:\\\\a.bmp\"\n", f.readText())
    }

    @Test fun `the desktop is set up once and the user's changes stay`() {
        fun put(path: String, text: String) = File(temp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
        put("w/system.reg", "WINE REGISTRY Version 2\n"); val user = put("w/user.reg", "WINE REGISTRY Version 2\n"); put("files/wfm.exe", "manager")
        val prefix = File(temp.root, "w"); File(prefix, "drive_c/windows").mkdirs()
        WindowsDesktop.prepare(prefix, File(temp.root, "files"), "Baldur's: Gate?", "D:\\bin\\game.exe")
        assertEquals("manager", File(prefix, "drive_c/windows/wfm.exe").readText())
        assertTrue("\"Window\"=\"48 48 48\"" in user.readText())
        val icon = File(prefix, "drive_c/users/Public/Desktop/Baldur's Gate.lnk").readBytes()
        assertEquals(76, icon[0].toInt())
        // The texts begin right after the list of folders, whose length does not count itself.
        val from = 78 + icon[76] + (icon[77].toInt() shl 8)
        assertEquals("D:\\bin", String(icon, from + 2, icon[from] * 2, Charsets.UTF_16LE))
        assertTrue("D:\\bin\\game.exe" in String(icon, Charsets.UTF_16LE) || "D:\\bin\\game.exe" in String(icon.drop(1).toByteArray(), Charsets.UTF_16LE))
        assertEquals(62L + 160 * 720, File(prefix, "drive_c/windows/directgames.bmp").length())
        user.writeText("mine")
        WindowsDesktop.prepare(prefix, File(temp.root, "files"), "A", null)
        assertEquals("mine", user.readText())
        // The phone's storages as they are now; the user's own icons stay.
        val icons = File(prefix, "drive_c/users/Public/Desktop"); File(icons, "Mine.lnk").writeText("x")
        WindowsDesktop.prepare(prefix, File(temp.root, "files"), "A", null, listOf("Game folder" to "D:\\", "SD card" to "F:\\"))
        assertTrue("F:\\" in String(File(icons, "SD card (F).lnk").readBytes(), Charsets.ISO_8859_1).replace("\u0000", ""))
        WindowsDesktop.prepare(prefix, File(temp.root, "files"), "A", null, listOf("Game folder" to "D:\\"))
        assertEquals(listOf("Baldur's Gate.lnk", "Computer.lnk", "Game folder (D).lnk", "Mine.lnk"), icons.list()!!.sorted())
    }

    @Test fun `every game has the same drives`() {
        fun said(others: List<Pair<String, File>>, game: File?) = Drives.of(File("/in"), File("/in/Download"), others, game).joinToString { "${it.letter}=${it.name}:${it.folder}" }
        assertEquals("d=Downloads:/in/Download, e=Internal storage:/in, f=SD card:/sd, g=Game folder:/sd/a, h=USB drive:/usb", said(listOf("USB drive" to File("/usb"), "SD card" to File("/sd")), File("/sd/a")))
        assertEquals("d=Downloads:/in/Download, e=Internal storage:/in, h=USB drive:/usb", said(listOf("USB drive" to File("/usb")), null))
    }

    @Test fun `what a game draws with has a name`() {
        assertEquals(listOf("Vulkan", "OpenGL", "D3D8", "D3D12", "DDraw", "D3D9"), listOf(0, 1, 8, 12, 107, 109).map(com.directgames.play.Screen.Stats::name))
    }

    private class Hand(pad: Boolean) {
        val out = ArrayList<String>()
        private val timers = ArrayList<Pair<Long, () -> Unit>>()
        private var now = 1000L
        private val touchpad = pad
        private val t = com.directgames.play.Touch({ f, x, y, w -> out += when (f) { 2 -> "press"; 4 -> "lift"; 8 -> "right"; 16 -> "right up"; 0x800 -> "wheel $w"; 1 -> "by ${x.toInt()},${y.toInt()}"; else -> "at ${x.toInt()},${y.toInt()}" } }, { ms, then -> timers += now + ms to then }, { 1f })
        fun rest(ms: Long) { now += ms; timers.filter { it.first <= now }.also { timers.removeAll(it.toSet()) }.forEach { it.second() } }
        fun down(x: Int, y: Int) = t.down(x.toFloat(), y.toFloat(), now, touchpad)
        fun move(x: Int, y: Int) = t.move(x.toFloat(), y.toFloat())
        fun second(x: Int, y: Int) = t.second(x.toFloat(), y.toFloat(), now)
        fun both(x: Int, y: Int, x2: Int, y2: Int) = t.move(x.toFloat(), y.toFloat(), x2.toFloat(), y2.toFloat(), 1080f)
        fun fewer(first: Boolean = false) = t.fewer(first, now)
        fun up() = t.up(now)
        fun said() = out.joinToString("; ").also { out.clear() }
    }

    @Test fun `far apart a second finger drags`() {
        val h = Hand(true)
        // At once, and by whichever of the two moves; a finger that trembles does not.
        h.down(100, 100); h.rest(60); h.second(900, 300); h.both(103, 100, 905, 303); assertEquals("", h.said())
        h.both(103, 100, 930, 303); h.both(103, 100, 970, 313); h.fewer(); h.up(); h.rest(50)
        assertEquals("press; by 40,10; lift", h.said())
        h.rest(1000); h.down(900, 100); h.second(200, 100); h.both(930, 100, 200, 100); h.both(950, 90, 200, 100); h.fewer(true); h.move(230, 100); h.up(); h.rest(50)
        assertEquals("press; by 20,-10; lift; by 30,0", h.said())
        val d = Hand(false)
        d.down(100, 100); d.rest(60); d.second(900, 300); d.both(100, 100, 930, 300); d.both(100, 100, 940, 300); d.fewer(); d.up()
        assertEquals("at 100,100; press; by 10,0; lift", d.said())
    }

    @Test fun `after a long press a second finger drags from anywhere`() {
        val h = Hand(true)
        h.down(100, 100); h.rest(500); h.second(200, 100); h.both(100, 100, 230, 100); h.both(100, 100, 240, 105); h.fewer(); h.up()
        assertEquals("press; by 10,5; lift", h.said())
    }

    @Test fun `a second finger that taps is the right button`() {
        for (wait in listOf(40L, 900L)) for (x in listOf(200, 900)) {
            val h = Hand(true)
            h.down(100, 100); h.rest(wait); h.second(x, 100); h.rest(60); h.both(101, 100, x + 3, 101); h.fewer(); h.rest(40); h.up(); h.rest(50)
            assertEquals("right; right up", h.said())
        }
        val d = Hand(false)
        d.down(100, 100); d.rest(600); d.second(300, 100); d.rest(60); d.fewer(); d.rest(50); d.up()
        assertEquals("at 100,100; press; lift; right; right up", d.said())
        // Lifted in the other order.
        val o = Hand(true)
        o.down(100, 100); o.rest(20); o.second(200, 100); o.rest(60); o.fewer(true); o.rest(20); o.up(); o.rest(50)
        assertEquals("right; right up", o.said())
    }

    @Test fun `close together two fingers turn the wheel`() {
        val h = Hand(true)
        h.down(100, 100); h.second(200, 100); h.both(100, 150, 200, 150); h.both(100, 190, 200, 190); h.fewer(); h.up(); h.rest(50)
        assertEquals("wheel 120; wheel 120", h.said())
        // Once it is the wheel it stays so, however far they go apart.
        h.rest(1000); h.down(100, 100); h.second(200, 100); h.both(100, 160, 200, 160); h.both(100, 160, 900, 160); h.fewer(); h.up()
        assertEquals("wheel 120", h.said())
    }

    @Test fun `two taps of a finger are a double click`() {
        val d = Hand(false)
        d.down(100, 100); d.rest(50); d.up(); d.rest(100); d.down(118, 90); d.move(119, 90); d.rest(40); d.up()
        assertEquals("at 100,100; press; lift; at 100,100; press; lift", d.said())
        d.rest(1000); d.down(118, 90); d.up()
        assertEquals("at 118,90; press; lift", d.said())
    }

    @Test fun `a touchpad clicks, drags and scrolls`() {
        val h = Hand(true)
        h.down(100, 100); h.rest(80); h.up(); h.rest(50)
        assertEquals("press; lift", h.said())
        // Tap and drag.
        h.rest(100); h.down(100, 100); h.move(130, 100); h.move(150, 110); h.up()
        assertEquals("press; by 30,0; by 20,10; lift", h.said())
        // Only moving.
        h.rest(1000); h.down(100, 100); h.move(160, 100); h.rest(600); h.up()
        assertEquals("by 60,0", h.said())
        // A long press holds the button too, once the finger moves.
        h.rest(1000); h.down(100, 100); h.rest(500); assertEquals("", h.said()); h.move(140, 100); h.up()
        assertEquals("press; by 40,0; lift", h.said())
    }

    @Test fun `direct touch holds the button while the finger stays`() {
        val h = Hand(false)
        h.down(10, 20); h.move(50, 60); h.up()
        assertEquals("at 10,20; press; at 50,60; lift", h.said())
    }

    private class Pad(w: Float = 832f, h: Float = 468f) {
        var last = com.directgames.play.PadState()
        var presses = 0
        var menus = 0
        val at = com.directgames.play.controls(w, h, 1f).associateBy { it.id }
        val f = com.directgames.play.Fingers(at.values.toList(), { last = it }, { presses++ }, { menus++ })
        fun down(id: Int, name: String) = at.getValue(name).let { f.down(id, it.x, it.y) }
        fun move(id: Int, name: String) = at.getValue(name).let { f.move(id, it.x, it.y) }
    }

    @Test fun `a finger slides from button to button`() {
        val p = Pad()
        assertTrue(p.down(0, "A"))
        assertEquals(1, p.last.buttons)
        p.move(0, "B")
        assertEquals(2, p.last.buttons)
        // Off all buttons nothing is held, and the next one is pressed again.
        p.f.move(0, 416f, 200f)
        assertEquals(0, p.last.buttons)
        p.move(0, "R1"); assertEquals(1 shl 5, p.last.buttons)
        p.move(0, "R2"); assertEquals(1f, p.last.axes[5], 0f); assertEquals(0, p.last.buttons)
        p.move(0, "cross"); p.f.move(0, p.at.getValue("cross").x + 40, p.at.getValue("cross").y)
        assertEquals(2, p.last.cross)
        p.f.move(0, p.at.getValue("cross").x + 30, p.at.getValue("cross").y + 30); assertEquals(6, p.last.cross)
        p.f.up(0)
        assertEquals(0, p.last.cross); assertEquals(0f, p.last.axes[5], 0f)
    }

    @Test fun `between two buttons both are pressed`() {
        val p = Pad()
        val (a, b) = p.at.getValue("A") to p.at.getValue("B")
        p.f.down(0, (a.x + b.x) / 2, (a.y + b.y) / 2)
        assertEquals(3, p.last.buttons)
    }

    @Test fun `a stick comes to the finger and goes home`() {
        val p = Pad()
        val s = p.at.getValue("LS")
        // Beside the stick, not on it.
        assertTrue(p.f.down(3, s.x + 80, s.y - 40))
        assertEquals(s.x + 80 to s.y - 40, p.f.middle("LS"))
        assertEquals(0f, p.last.axes[0], 0f)
        p.f.move(3, s.x + 80 + 300, s.y - 40)
        assertEquals(1f, p.last.axes[0], 0.001f); assertEquals(0f, p.last.axes[1], 0.001f)
        // A second thumb plays along.
        p.down(4, "A"); assertEquals(1, p.last.buttons); assertEquals(1f, p.last.axes[0], 0.001f)
        p.f.move(3, s.x + 80, s.y - 40 - s.r * com.directgames.play.Fingers.TRAVEL / 2)
        assertEquals(-0.5f, p.last.axes[1], 0.01f)
        p.f.up(3)
        assertNull(p.f.middle("LS")); assertEquals(0f, p.last.axes[1], 0f); assertEquals(1, p.last.buttons)
        // Far from everything the touch belongs to the game.
        assertFalse(p.f.down(5, 416f, 200f))
    }

    @Test fun `the menu key opens only for a finger that began there`() {
        val p = Pad()
        p.down(0, "START"); p.move(0, "menu"); p.f.up(0)
        assertEquals(0, p.menus)
        p.down(0, "menu"); assertEquals(0, p.menus); p.f.up(0)
        assertEquals(1, p.menus)
    }

    @Test fun `the buttons have room on every screen`() {
        for ((w, h) in listOf(832f to 468f, 640f to 360f, 960f to 432f, 1280f to 800f)) {
            val all = com.directgames.play.controls(w, h, 1f)
            for (c in all) assertTrue("${c.id} on $w x $h", c.x - c.r - c.wide >= 0 && c.x + c.r + c.wide <= w && c.y - c.r >= 0 && c.y + c.r <= h)
            for (a in all) for (b in all) if (a.id < b.id) assertTrue("${a.id} and ${b.id} on $w x $h", kotlin.math.hypot(maxOf(kotlin.math.abs(a.x - b.x) - a.wide - b.wide, 0f), a.y - b.y) > a.r + b.r)
        }
    }

    @Test fun `the HUD comes back where it was and stays in reach`() {
        assertEquals(498.7f, com.directgames.play.Hud.seen(498.7f, 1920, 1100), 0f)
        assertEquals(-9.6f, com.directgames.play.Hud.seen(-9.6f, 1080, 60), 0f)
        assertEquals(1824f, com.directgames.play.Hud.seen(5000f, 1920, 1100), 0f)
        assertEquals(-1004f, com.directgames.play.Hud.seen(-3000f, 1920, 1100), 0f)
        assertEquals(-30f, com.directgames.play.Hud.seen(-50f, 1080, 60), 0f)
    }

    @Test fun `frame limits fit the display evenly`() {
        val odin = listOf(120f, 60f)
        assertEquals(listOf(60, 30), Pace.steps(2, odin).map { it.fps })
        assertEquals(listOf(40, 20), Pace.steps(3, odin).map { it.fps })
        assertEquals(listOf(30), Pace.steps(4, odin).map { it.fps })
        assertEquals(listOf(72, 45, 30), Pace.steps(2, listOf(60.000004f, 90f, 144.0001f)).map { it.fps })
        // A limit chosen without frame generation goes to the next even one below.
        assertEquals(60, Pace.step(0, 2, odin)?.fps)
        assertEquals(30, Pace.step(40, 2, odin)?.fps)
        assertEquals(60, Pace.step(90, 2, odin)?.fps)
        assertEquals("40 → 120", Pace.step(40, 3, odin)?.name)
    }

    @Test fun `the usual limits end at what the display shows`() {
        assertEquals(listOf(30, 40, 60, 90, 120), Pace.limits(listOf(60f, 120.00001f)))
        assertEquals(listOf(30, 40, 60), Pace.limits(listOf(60f)))
        assertEquals(listOf(30, 40, 60, 90, 120, 144), Pace.limits(listOf(144f)))
    }

    @Test fun `screen effects are switched by name`() {
        for (e in Look.EFFECTS) assertEquals(setOf(e), Look().switch(e).effects)
        assertEquals(Look(), Look().switch("Old TV").switch("Old TV"))
        assertEquals(setOf("Smooth edges", "Cartoon"), Look(fxaa = true, toon = true).effects)
    }

    @Test fun `the refresh rate follows what is shown`() {
        val odin = listOf(120.00001f, 60.000004f)
        assertEquals(60.000004f, Pace.refresh(60, odin), 0f)
        assertEquals(60.000004f, Pace.refresh(30, odin), 0f)
        assertEquals(120.00001f, Pace.refresh(40, odin), 0f)
        assertEquals(120.00001f, Pace.refresh(0, odin), 0f)
        assertEquals(120.00001f, Pace.refresh(90, odin), 0f)
        assertEquals(59.94f, Pace.refresh(60, listOf(59.94f, 119.88f)), 0f)
    }

    @Test fun `the suggestion is what the game can hold`() {
        val odin = listOf(120f, 60f)
        assertEquals("40 ×3 → 120", Pace.suggest(50f, odin)?.full)
        assertEquals("60 ×2 → 120", Pace.suggest(59.2f, odin)?.full)
        assertEquals("60 ×2 → 120", Pace.suggest(200f, odin)?.full)
        assertEquals("30 ×4 → 120", Pace.suggest(33f, odin)?.full)
        assertNull(Pace.suggest(12f, odin))
    }

    @Test fun `limits, films and slow scenes do not make a game look slow`() {
        val odin = listOf(120f, 60f)
        val r = Pace.Reach()
        var now = 1L
        fun play(seconds: Int, fps: Float, limit: Int) = repeat(seconds * 10) { r.add(now, fps, limit); now += 100 }
        play(5, 50f, 0)
        assertEquals("40 ×3 → 120", Pace.suggest(r.best, odin)?.full)
        play(30, 127f, 0)
        play(600, 30f, 30)
        assertEquals("60 ×2 → 120", Pace.suggest(r.best, odin)?.full)
        play(60, 30f, 60)
        assertEquals("60 ×2 → 120", Pace.suggest(r.best, odin)?.full)
        // Really too slow for its limit.
        play(180, 45f, 60)
        assertEquals("40 ×3 → 120", Pace.suggest(r.best, odin)?.full)
    }

    @Test fun `the frame limit from before comes back after frame generation`() {
        val g = GameEntry("a", "A", "/a.exe", limit = 90)
        val on = g.with(Look(made = Look.WFG)).copy(limit = 30)
        assertEquals(30, on.with(Look(made = Look.LSFG, times = 4)).limit)
        assertEquals(g, on.with(Look()))
        assertEquals(null, GameEntry("a", "A", "/a.exe").with(Look(made = 1)).copy(limit = 30).with(Look()).limit)
    }

    @Test fun `a list rests with a whole line at the top`() {
        val P = com.directgames.ui.ListPlace
        val tops = (0..8).map { it * 54 }
        val height = 9 * 54 - 6
        assertEquals(0, P.end(tops, height, 500, 60))
        assertEquals(4 * 54, P.end(tops, height, 300, 60))
        // The first line has dropped its list down: no empty panel below the others.
        assertEquals(261 + 2 * 54 + 48 - 300, P.end(listOf(0, 261, 315, 369), 261 + 2 * 54 + 48, 300, 60))
        assertEquals(54, P.after(tops, 10))
        assertEquals(0, P.after(tops, 2))
        // A line near the bottom drops 165 down: it moves up, line first.
        assertEquals(3 * 54, P.show(tops, 0, 4 * 54, 4 * 54 + 213, 300))
        // Too tall to fit: its own line stays at the top.
        assertEquals(4 * 54, P.show(tops, 0, 4 * 54, 4 * 54 + 400, 300))
        assertEquals(54, P.show(tops, 3 * 54, 54, 54 + 48, 300))
        assertEquals(0, P.show(tops, 0, 54, 54 + 213, 300))
    }

    @Test fun `picture choices are kept`() {
        val l = Look(scaling = 4, sharpness = 75, fxaa = true, gamma = 120, made = Look.LSFG, times = 3, model = 2)
        assertEquals(l, Look.from(org.json.JSONObject(l.toJson().toString())))
        assertEquals(Look(), Look.from(null))
        assertEquals(0, Look().toJson().length())
        assertEquals(17, l.values().size)
        assertEquals(0f, l.values(made = 0)[13], 0f)
    }

    @Test fun `a keyboard and a mouse on the screen`() {
        var keys = emptySet<Int>()
        val turned = ArrayList<Pair<Float, Float>>()
        val all = com.directgames.play.keyControls(832f, 468f, 1f)
        val f = com.directgames.play.Fingers(all, { keys = it.keys }, look = { x, y -> turned += x to y })
        fun at(id: String) = all.first { it.id == id }
        // Two controls never cover each other.
        for (a in all) for (b in all) if (a.id < b.id) assertTrue("${a.id} and ${b.id}", kotlin.math.abs(a.x - b.x) > a.wide + b.wide + (a.r + b.r) * 0.8f || kotlin.math.abs(a.y - b.y) > (a.r + b.r) * 0.8f)
        assertTrue(f.down(1, at("WASD").x, at("WASD").y))
        f.move(1, at("WASD").x + 40, at("WASD").y - 40)
        assertEquals(setOf(0x11, 0x20), keys)
        // Shooting and aiming with one thumb; it does not slide on to another button.
        f.down(2, at("left").x, at("left").y)
        f.move(2, at("right").x, at("right").y)
        assertEquals(setOf(0x11, 0x20, com.directgames.play.Act.LEFT), keys)
        assertEquals(at("right").x - at("left").x, turned.single().first)
        f.up(2); f.up(1)
        assertTrue(keys.isEmpty())
        assertTrue(!f.down(3, 416f, 200f))
    }

    @Test fun `a layout with pictures is read and written as Bannerlator does`() {
        val b64 = java.util.Base64.getEncoder()
        fun png(t: String) = b64.encodeToString(t.toByteArray())
        fun button(icon: Int, more: String = "") = """{"type":"BUTTON","shape":"SQUARE","bindings":["KEY_E"],"scale":1,"x":0.2,"y":0.2,"toggleSwitch":false,"text":"","iconId":$icon$more}"""
        val text = """{"id":7,"name":"Pictures","format":"bannerlator.icpx","formatVersion":1,"minReaderVersion":1,"customAccentEnabled":true,"customAccentColor":-1638656,
            "customIcons":[{"id":101,"png":"${png("one")}"},{"id":200,"png":"${png("two")}"},{"id":102,"png":"${png("nobody's")}"},{"id":300,"png":"${png("too high")}"},{"id":103,"png":"%%"},{"id":104,"file":"../../../x"}],
            "elements":[${button(101, ""","customIconTintEnabled":false,"customIconAsButton":true""")},${button(-56)},${button(9)},${button(102 + 3)},${button(300)},${button(0)},
            {"type":"DYNAMIC_STICK","shape":"CIRCLE","bindings":["KEY_W","KEY_D","KEY_S","KEY_A"],"scale":1,"x":0.5,"y":0.5,"toggleSwitch":false,"text":"","iconId":101}]}"""
        val l = Layout.read(org.json.JSONObject(text), "x")
        // 200 was -56 while the number was one byte; what is missing, unused or out of range is left out.
        assertEquals(listOf(101, 200, 9, 0, 0, 0), l.items.dropLast(1).map { it.drawing.picture })
        assertEquals(setOf(101, 200), l.pictures.keys)
        assertEquals("two", String(l.pictures.getValue(200).bytes))
        assertEquals(0xFFE6FF00.toInt(), l.accent)
        // Bannerlator's way unless the file says otherwise: tinted, inside the button.
        assertEquals(Drawing(101, tint = false, bare = true), l.items[0].drawing)
        assertEquals(Drawing(200, tint = true, bare = false), l.items[1].drawing)
        assertTrue(l.items[0].drawing.alone && !l.items[1].drawing.alone && !l.items[2].drawing.alone && l.items[2].drawing.tinted)
        // Bannerlator draws no pictures on sticks, so its number there means nothing.
        assertEquals(0, l.items.last().drawing.picture)

        // Ours has them, under names of their own, and the number of every picture is one Bannerlator can find.
        val mine = l.with(l.items.dropLast(1) + l.items.last().copy(drawing = Drawing(200, 101)))
        val o = mine.toJson()
        val all = (0 until o.getJSONArray("elements").length()).map { o.getJSONArray("elements").getJSONObject(it) }
        assertEquals("bannerlator.icpx", o.getString("format"))
        assertEquals(setOf(101, 200), o.getJSONArray("customIcons").let { a -> (0 until a.length()).map { a.getJSONObject(it).getInt("id") } }.toSet())
        assertEquals(listOf(101, 200, 9, 0, 0, 0, 0), all.map { it.getInt("iconId") })
        val again = Layout.read(org.json.JSONObject(o.toString()), "x")
        assertEquals(mine.items.map { it.copy(area = null, radius = null) }, again.items.map { it.copy(area = null, radius = null) })
        assertEquals(mine.pictures, again.pictures)
        assertEquals(l.accent, again.accent)
        // A picture that got lost is not named, or Bannerlator would refuse the file.
        assertEquals(listOf(0, 200), Layout("x", "x", l.items.take(2), l.pictures - 101).toJson().getJSONArray("elements").let { a -> (0..1).map { a.getJSONObject(it).getInt("iconId") } })
        // Without pictures it stays a plain .icp.
        assertFalse(l.with(l.items.drop(2)).toJson().has("format"))
        // In our own folder the pictures are files beside it.
        val kept = mine.toJson(kept = true)
        assertFalse(kept.toString().contains(png("one")))
        assertEquals(mine.pictures, Layout.read(org.json.JSONObject(kept.toString()), "x").pictures)
    }

    @Test fun `a picture keeps its shape and its room on a button`() {
        fun c(kind: Kind, wide: Float, corner: Float, d: Drawing) = Control("x", kind, emptyList(), 0f, 0f, 30f, wide, corner = corner, drawing = d).fit(200, 100)
        fun near(w: Float, h: Float, now: Pair<Float, Float>) { assertEquals(w, now.first, 0.1f); assertEquals(h, now.second, 0.1f) }
        near(25f, 12.5f, c(Kind.BUTTON, 0f, 1f, Drawing(100)))
        near(20f, 10f, c(Kind.BUTTON, 0f, 1f, Drawing(100, bare = false)))
        near(20f, 10f, c(Kind.BUTTON, 0f, 1f, Drawing(9)))
        near(45f, 22.5f, c(Kind.BUTTON, 30f, 0.35f, Drawing(100)))
        near(22.5f, 11.25f, c(Kind.BUTTON, 30f, 0.35f, Drawing(9)))
        near(30f, 15f, c(Kind.STICK, 0f, 1f, Drawing(100, 101)))
        // A picture that does nothing lies over the cross, and a finger goes through it.
        val cross = com.directgames.play.Item(Kind.CROSS, com.directgames.play.Act.ARROWS, 0.2f, 0.7f)
        val all = Layout("x", "x", listOf(com.directgames.play.Item(Kind.BUTTON, emptyList(), 0.2f, 0.6f, drawing = Drawing(100)), cross)).controls(832f, 468f, 1f)
        assertEquals(listOf(Kind.CROSS, Kind.BUTTON, Kind.MENU), all.map { it.kind })
        var keys = emptySet<Int>()
        assertTrue(com.directgames.play.Fingers(all, { keys = it.keys }).down(1, 0.2f * 832, 0.6f * 468))
        assertEquals(setOf(com.directgames.play.Act.ARROWS[0]), keys)
    }

    @Test fun `a layout from Winlator is read, played and written again`() {
        val text = """{"id":8,"name":"Test","cursorSpeed":1,"groups":[{"name":"off","visible":false}],"customIcons":[{"id":"100","png":"aGk="}],"elements":[
            {"type":"D_PAD","shape":"CIRCLE","bindings":["KEY_W","KEY_D","KEY_S","KEY_A"],"scale":1,"x":0.1,"y":0.7,"toggleSwitch":false,"text":"","iconId":0},
            {"type":"BUTTON","shape":"RECT","bindings":["KEY_CTRL","NONE","NONE","NONE"],"scale":2,"x":0.9,"y":0.7,"toggleSwitch":true,"text":"","iconId":100,"combos":[[0,["KEY_UP"]]]},
            {"type":"DYNAMIC_STICK","shape":"CIRCLE","bindings":["GAMEPAD_LEFT_THUMB_UP","GAMEPAD_LEFT_THUMB_RIGHT","GAMEPAD_LEFT_THUMB_DOWN","GAMEPAD_LEFT_THUMB_LEFT"],"scale":1,"x":0.5,"y":0.5,"areaWidthRatio":0.3,"areaHeightRatio":0.6,"stickRadiusRatio":0.05},
            {"type":"RANGE_BUTTON","shape":"CIRCLE","bindings":["NONE","NONE","NONE","NONE"],"scale":0.85,"x":0.5,"y":0.06,"range":"FROM_0_TO_9"},
            {"type":"BUTTON","shape":"CIRCLE","bindings":["KEY_E"],"scale":1,"x":0.2,"y":0.2,"groupId":"off"},
            {"type":"BUTTON","shape":"CIRCLE","bindings":["SOMETHING_NEW"],"scale":1,"x":0.2,"y":0.2}]}"""
        val l = com.directgames.play.Layout.read(org.json.JSONObject(text), "x")
        assertEquals(7, l.items.size)
        assertTrue(l.pad)
        val b = l.items[1]
        assertEquals(listOf(0x1d, 0x148), b.acts)
        // Our own older files have the number as text; their pictures were always shown alone.
        assertEquals(com.directgames.play.Drawing(100, bare = true), b.drawing)
        assertEquals(listOf(2, 3, 4, 5), l.items.drop(3).map { it.acts.single() })
        val again = com.directgames.play.Layout.read(l.toJson(), "x")
        assertEquals(l.items.map { it.copy(area = null, radius = null) }, again.items.map { it.copy(area = null, radius = null) })
        assertEquals(l.pictures, again.pictures)
        // One tap keeps it pressed, the next lets go; the cross presses W and D together.
        var keys = emptySet<Int>()
        val all = l.controls(832f, 468f, 1f)
        val f = com.directgames.play.Fingers(all, { keys = it.keys })
        f.down(1, all[1].x, all[1].y); f.up(1)
        assertEquals(setOf(0x1d, 0x148), keys)
        f.down(2, all[0].x + 30, all[0].y - 30)
        assertEquals(setOf(0x1d, 0x148, 0x11, 0x20), keys)
        f.up(2); f.down(1, all[1].x, all[1].y); f.up(1)
        assertTrue(keys.isEmpty())
    }

    @Test fun `saves of other apps find their place`() {
        fun p(n: String) = com.directgames.core.Saves.place(n, "xuser")
        assertEquals("windows/users/xuser/Documents/My Games/A/1.sav", p("/drive_c/users/steamuser/Documents/My Games/A/1.sav"))
        assertEquals("windows/users/xuser/AppData/Local/A/1.sav", p("drive_c/users/xuser/AppData/Local/A/1.sav"))
        assertEquals("windows/users/Public/Documents/x", p("drive_c/users/Public/Documents/x"))
        assertEquals("windows/ProgramData/Steam/e/1/s", p("/drive_c/ProgramData/Steam/e/1/s"))
        // Packed anew, with a folder around it, or only the user's part.
        assertEquals("windows/users/xuser/Saved Games/A/s", p("My backup/drive_c/users/abc/Saved Games/A/s"))
        assertEquals("windows/users/xuser/AppData/Roaming/A/s", p("AppData\\Roaming\\A\\s"))
        assertNull(p("drive_c/users/xuser/Desktop/Game.lnk"))
        assertNull(p("readme.txt")); assertNull(p("drive_c/users/../../x")); assertNull(p("drive_c/windows/system.ini"))
    }

    @Test fun `logs keep five starts and no secrets`() {
        val d = java.nio.file.Files.createTempDirectory("logs").toFile()
        for (i in 1..7) java.io.File(d, "2026-12-2${i}_10-00-00").apply { mkdirs() }.resolve("wine.log").writeText("x")
        java.io.File(d, "mine").mkdirs()
        com.directgames.core.Logs.prune(d, 4)
        assertEquals(listOf("2026-12-24_10-00-00", "2026-12-25_10-00-00", "2026-12-26_10-00-00", "2026-12-27_10-00-00", "mine"), d.list()!!.sorted())
        d.deleteRecursively()
    }

    @Test fun `a network with dead IPv6 is noticed and only its games lose it`() {
        val here = java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        val open = java.net.InetSocketAddress("127.0.0.1", here.localPort)
        val shut = java.net.ServerSocket(0).use { java.net.InetSocketAddress("127.0.0.1", it.localPort) }
        assertTrue(Net.answers(listOf(shut, open), 1500)); assertFalse(Net.answers(listOf(shut), 500)); here.close()
        assertTrue(Net.outside(java.net.InetAddress.getByName("2606:4700::1"))); assertFalse(Net.outside(java.net.InetAddress.getByName("fe80::1"))); assertFalse(Net.outside(java.net.InetAddress.getByName("fd00::1"))); assertFalse(Net.outside(java.net.InetAddress.getByName("8.8.8.8")))
        assertEquals(emptyMap<String, String>(), Net.preload(mapOf("LD_PRELOAD" to "/a.so")))
        assertTrue(Net.preload(mapOf("DG_IPV4" to "1", "LD_PRELOAD" to "/a.so")) { File("/lib") }.getValue("LD_PRELOAD") == "/a.so:/lib/libdgnet4.so")
    }

    @Test fun `nothing personal stays in a log`() {
        val s = com.directgames.core.Scrub
        s.learn(listOf("SomePlayer", "x", null))
        s.own(listOf(java.net.InetAddress.getByName("2001:db8:12:34:5:6:7:8"), java.net.InetAddress.getByName("203.0.113.9"), java.net.InetAddress.getByName("192.168.1.5")))
        assertEquals("env appId=1 steamId=76561********5729 user=<redacted:account>", s.line("env appId=1 steamId=76561197960265729 user=someplayer"))
        assertEquals("token len=5 prefix=<redacted:token> suffix=<redacted:token>", s.line("token len=5 prefix=eyJhbGciOiJF suffix=SJ9.e30.AAAA"))
        assertEquals("Using JWT <redacted:jwt>", s.line("Using JWT 25484942796017334"))
        assertEquals("[U:1:****6789] ok", s.line("[U:1:23456789] ok"))
        assertEquals("saved to 'C:\\Steam/userdata/<redacted:account>/7/remotecache.vdf'", s.line("saved to 'C:\\Steam/userdata/23456789/7/remotecache.vdf'"))
        assertEquals("local state for user <redacted:account>", s.line("local state for user 23456789"))
        assertEquals("1", s.number("76561197960265729"))
        assertEquals("version 11.0.19.1 and 10.0.22631.1", s.line("version 11.0.19.1 and 10.0.22631.1"))
        assertEquals("mail <redacted:email>", s.line("mail a.b@c.example"))
        assertEquals("WN_STEAM_TOKEN=<redacted:token>", s.line("WN_STEAM_TOKEN=abcdefgh"))
        assertEquals("-AUTH_PASSWORD=<redacted:token> -x", s.line("-AUTH_PASSWORD=1234567890 -x"))
        assertEquals("from <redacted:ip> and <redacted:ip> to <redacted:home-ip>", s.line("from 2001:db8:12:34:aaaa::1 and 203.0.113.9 to 192.168.1.5"))
        assertEquals("{ \"nbf\": 1789586314, \"ip_subject\": \"<redacted:ip>\", \"ip_confirmer\": \"<redacted:ip>\" }", s.line("{ \"nbf\": 1789586314, \"ip_subject\": \"198.51.100.7\", \"ip_confirmer\": \"2001:db8:9::1\" }"))
        assertEquals("ip_subject\\\": \\\"<redacted:ip>\\\"", s.line("ip_subject\\\": \\\"198.51.100.7\\\""))
        // What a log is read for stays.
        val plain = "0184:err:ole:com_get_class_object class {77a1c827-fcd2-4689-8915-9d613cc5fa3e} not registered"
        assertEquals(plain, s.line(plain))
        assertEquals("EResult=5 cmp2-lax1.steamserver.net:27018 key=english Z:\\storage\\Games\\a.exe", s.line("EResult=5 cmp2-lax1.steamserver.net:27018 key=english Z:\\storage\\Games\\a.exe"))
        assertEquals("{<redacted:guid>}", s.line("{77a1c827-fcd2-4689-8915-9d613cc5fa3e}", strict = true))
    }

    @Test fun speedIsAskedForOnlyWhereItHelps() {
        val s = com.directgames.play.Speed
        assertTrue(s.supported("SM8750-AC") && s.supported("QTI CQ8725S") && !s.supported("SM8650"))
        val half = mapOf(1 to 0.48, 2 to 0.2)
        assertEquals(emptySet<Int>(), s.pick(emptySet(), half, s.least(97)))
        assertEquals(setOf(1), s.pick(emptySet(), half, s.least(35)))
        assertEquals("not known", 0.6, s.least(null), 0.0)
        // A half idle thread stays only if the game gets faster by it.
        fun after(fps: Float, share: Double) = com.directgames.play.Speed.Trial().let { t ->
            val busy = mapOf(1 to share)
            assertEquals("a game that just starts", if (share < 0.6) emptySet<Int>() else setOf(1), t.judge(setOf(1), setOf(1), busy, listOf(140f, 100f)))
            t.judge(setOf(1), setOf(1), busy, listOf(101f, 99f))
            repeat(2) { assertEquals(setOf(1), t.judge(setOf(1), emptySet(), busy, listOf(fps, fps))) }
            t.judge(setOf(1), emptySet(), busy, listOf(fps, fps)) to t.without(busy).size
        }
        assertEquals(setOf(1) to 1, after(120f, 0.5))
        assertEquals(emptySet<Int>() to 0, after(101f, 0.5))
        assertEquals("busy ones are not questioned", setOf(1) to 1, after(90f, 0.9))
        assertTrue(s.holds(118f, 120f, 0) && s.holds(59f, 120f, 0) && s.holds(45f, 120f, 45) && !s.holds(80f, 120f, 0) && !s.holds(0f, 120f, 0))
        assertEquals(setOf(1, 2), s.pick(emptySet(), mapOf(1 to 0.9, 2 to 0.7, 3 to 0.65, 4 to 0.1)))
        assertEquals(setOf(3), s.pick(setOf(3), mapOf(1 to 0.5, 3 to 0.2)))
    }

    @Test fun maliChoicesReachTheGame() {
        val chosen = mapOf(Mali.TEXTURES to "small", Mali.MEMORY to "2048", Mali.CARD to "10de:2187", Mali.HIDDEN to "VK_EXT_descriptor_buffer", Mali.STENCIL to "on")
        assertEquals(mapOf("DG_TEXTURES" to "small", "DG_MEMORY" to "2048", "DG_HIDE" to "VK_EXT_descriptor_buffer", "PANVK_STENCIL_LATE" to "1"), Mali.environment(Mali.entries) { chosen[it] ?: it.usual })
        assertEquals(emptyMap<String, String>(), Mali.environment(Mali.entries) { it.usual })
        assertEquals("dxgi.customVendorId = 10de; dxgi.customDeviceId = 2187; d3d9.customVendorId = 10de; d3d9.customDeviceId = 2187", Mali.card("10de:2187"))
        assertNull(Mali.card(""))
    }

    // ---- languages

    private fun words(name: String) = org.json.JSONObject(File("src/main/text/words/$name.json").readText()).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }

    @Test fun `every language has every text, with its gaps`() {
        val all = words("en").keys
        assertTrue(all.size > 600)
        val gap = Regex("\\{#?\\}")
        for (l in Words.languages.keys - "en") {
            val w = words(l)
            assertEquals("$l: missing " + (all - w.keys).take(5) + ", unknown " + (w.keys - all).take(5), all, w.keys)
            for ((k, v) in w) {
                assertTrue("$l: nothing for $k", v.isNotBlank())
                assertEquals("$l: $k -> $v", gap.findAll(k).map { it.value }.sorted().toList(), gap.findAll(v).map { it.value }.sorted().toList())
            }
        }
        assertEquals(Words.languages.keys, File("src/main/text/words").list()!!.map { it.removeSuffix(".json") }.toSet())
    }

    @Test fun `games of EA are known by what EA puts beside them`() {
        val d = kotlin.io.path.createTempDirectory("ea").toFile()
        fun game(exe: String, store: com.directgames.stores.StoreId?) = GameEntry("g", "G", File(d, exe).path, origin = store?.let { com.directgames.stores.Origin(it, "1", options = mapOf("start" to "lite")) })
        val steam = com.directgames.stores.StoreId.STEAM
        assertFalse(com.directgames.stores.Ea.on(game("other/a.exe", steam)))
        File(d, "nfs/__installer/Loc").mkdirs(); File(d, "nfs/__installer/InstallerData.xml").writeText("<game/>"); File(d, "nfs/bin").mkdirs()
        assertTrue(com.directgames.stores.Ea.on(game("nfs/bin/a.exe", steam)) && com.directgames.stores.Ea.on(game("nfs/b.exe", null)))
        assertFalse(com.directgames.stores.Ea.on(game("nfs/c.exe", com.directgames.stores.StoreId.EPIC)))
        // No Steam client in between.
        assertEquals("exe", com.directgames.stores.Ea.plain(game("nfs/b.exe", steam).origin!!).options["start"])
        val part = { n: String -> Part(PartType.WINE, n, d, true, false) }
        fun of(vararg e: Pair<String, String>) = com.directgames.stores.Ea.machine(part("w"), part("f"), mapOf(*e))
        assertEquals(of("FEX_A" to "1"), of("FEX_A" to "1", "FEX_DISKCACHE" to "1", "HOME" to "x"))
        assertNotEquals(of("FEX_A" to "1"), of("FEX_A" to "0"))
    }

    @Test fun `half a Windows is no pattern`() {
        val d = kotlin.io.path.createTempDirectory("whole").toFile()
        val wine = Part(PartType.WINE, "w", File(d, "wine"), true, false)
        fun fill(f: String) = File(d, "p/drive_c/windows/$f").apply { mkdirs() }.let { for (i in 0..100) File(it, "$i.dll").writeText("x") }
        File(d, "p").mkdirs(); for (r in listOf("system.reg", "user.reg")) File(d, "p/$r").writeText("x")
        fill("system32")
        assertFalse(WindowsFolder.whole(File(d, "p"), wine))
        fill("syswow64")
        assertTrue(WindowsFolder.whole(File(d, "p"), wine))
        File(d, "p/user.reg").delete()
        assertFalse(WindowsFolder.whole(File(d, "p"), wine))
    }

    @Test fun `every game's Windows is the same computer`() {
        val before = Identity.phone
        try {
            Identity.phone = "a1b2c3d4e5f60718"
            fun all() = Triple(Identity.number, Identity.installed, Identity.network)
            val k = all()
            // Written down on 2026-12-25: a later version may not change them, for each new computer counts.
            assertEquals("78fe43a4-f8ea-453a-9e74-6f82ad19473d 1734144317000 1c839a3559000ab7ea1f3e4020f07ec4", k.toList().joinToString(" "))
            assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(k.first))
            assertTrue(k.second in 1_704_067_200_000..1_735_689_600_000 && k.second % 1000 == 0L && k.third.length == 32)
            assertFalse(listOf(k.first, k.third).any { Identity.phone in it })
            Identity.phone = "another phone"
            assertTrue(all().toList().zip(k.toList()).none { it.first == it.second })
            Identity.phone = "a1b2c3d4e5f60718"
            assertEquals(k, all())
            // Two games, one of them from an earlier version.
            for (n in listOf("99999999-0000-4000-8000-000000000002", null)) {
                val d = kotlin.io.path.createTempDirectory("identity").toFile()
                File(d, "drive_c").mkdirs()
                val r = File(d, "system.reg").apply { writeText("WINE REGISTRY Version 2\n" + if (n == null) "" else "\n[Software\\\\Microsoft\\\\Cryptography] 1\n#time=1\n\"MachineGuid\"=\"$n\"\n") }
                Identity.give(d)
                assertEquals(1, Regex("MachineGuid").findAll(r.readText()).count())
                assertTrue("\"MachineGuid\"=\"${k.first}\"" in r.readText())
                File(d, "drive_c/new.txt").writeText("x"); Identity.date(d)
                assertEquals(k.second, File(d, "drive_c").lastModified())
            }
        } finally { Identity.phone = before }
    }

    @Test fun `letters find their games`() {
        assertEquals("##AEZ##", listOf("33 Immortals", "", "avowed", "Électrique", "Zoo", "龍", "™").map(Letters::of).joinToString(""))
        // Two installed games stand in front, out of order.
        val names = listOf("Zoo", "Balatro", "33 Immortals", "Absolum", "Avowed", "Éclair", "Halo", "Noita")
        fun at(c: Char) = Letters.find(names, 2, c)
        assertEquals(listOf(2, 3, 5, 5, 6, 7, 7), listOf('#', 'A', 'B', 'E', 'F', 'N', 'Z').map(::at))
        assertEquals(-1, Letters.find(names, 8, 'A'))
        assertEquals(GameLayout.SHELF, GameLayout.of("what a later version has"))
    }

    /** What the pages show has to be in the list; a new text without translations is noticed here. */
    @Test fun `every text of the pages is in the list`() {
        val all = words("en").keys
        val names = setOf("DirectGames", "Steam", "EA", "Ubisoft", "Xbox", "Android", "HDR", "HUD", "Mali", "FEXCore", "Box64", "SteamLite", "Steam Input", "Goldberg", "ColdClient", "Name", "SGSR 1.0", "SGSR HQ", "Lossless.dll (Steam)", "Lossless.dll")
        val call = Regex("(?:Line|Sheet|PillButton|Text|Pick|PickSome|Fold|Option|TextSheet|FilePicker|Heading)(?:<[^>]*>)?\\(\"((?:[^\"\\\\$]|\\\\.)*)\"")
        val missing = File("src/main/java/com/directgames/ui").listFiles()!!.filter { it.extension == "kt" }.flatMap { f -> call.findAll(f.readText()).map { it.groupValues[1] }.filter { t -> Regex("[A-Za-z]{3}").containsMatchIn(t) && t !in all && t !in names }.map { "${f.name}: $it" } }
        assertEquals(emptyList<String>(), missing)
        // The names of the phone's details.
        val device = File("src/main/java/com/directgames/core/DeviceInfo.kt").readText().substringAfter("object DeviceInfo")
        val labels = Regex("put\\(\"([^\"]+)\"|\"([^\"]+)\" to \\{").findAll(device).map { it.groupValues[1] + it.groupValues[2] }.toSet()
        assertTrue(labels.size > 50)
        assertEquals(emptyList<String>(), (labels + CpuCores.Tier.entries.map { it.label }).filter { it !in all && it !in names && it !in setOf("NPU", "ABI") })
    }

    // ---- the app's own updates

    private fun release(tag: String, body: String, vararg files: String, pre: Boolean = false, digest: String = "sha256:" + "ab".repeat(32)) = org.json.JSONObject().put("tag_name", tag).put("prerelease", pre).put("draft", false).put("body", body)
        .put("assets", org.json.JSONArray(files.map { org.json.JSONObject().put("name", it).put("size", 105).put("digest", digest).put("browser_download_url", "https://github.com/x/$it") }))

    @Test fun `newer versions of the app are found with what is new in each`() {
        val all = org.json.JSONArray(listOf(
            release("parts-1", "x", "base.json", pre = true),
            release("v0.10", "Some words.\n\n## Highlights\n\n- **Update** from inside [the app](https://x.y)\n- Two\n\n## What is new\n- long text", "DirectGames-0.10-PuBG.apk", "DirectGames-0.10.apk"),
            release("v0.9", "## Highlights\r\n- Nine\r\n", "DirectGames-0.9.apk"), release("v0.8", "No list here", "DirectGames-0.8.apk"), release("v0.11", "x", "DirectGames-0.11.apk", digest = ""), release("v0.12", "x", "DirectGames-0.12.apk", pre = true), release("v0.4", "## Highlights\n- Old", "DirectGames-0.4.apk"),
        )).toString()
        val n = Updates.read(all, "0.4")!!
        assertEquals("0.10" to "https://github.com/x/DirectGames-0.10.apk", n.version to n.url)
        assertEquals(listOf("0.10" to listOf("Update from inside the app", "Two"), "0.9" to listOf("Nine")), n.news)
        assertEquals("https://github.com/x/DirectGames-0.10-PuBG.apk", Updates.read(all, "0.4", "PuBG")!!.url)
        assertNull(Updates.read(all, "0.4", "Genshin")); assertNull(Updates.read(all, "0.10")); assertNull(Updates.read("[]", "0.4"))
        assertEquals(listOf(true, false, true, false, true), listOf("0.10" to "0.9", "0.9" to "0.10", "1.0" to "0.99", "0.5" to "0.5", "0.5.1" to "0.5").map { (a, b) -> Updates.newer(a, b) })
    }

    @Test fun `what single games need comes from the list`() {
        val t = Fixes.parse(File("src/main/text/fixes.txt").readText())
        fun game(name: String, steam: String? = null) = GameEntry("g", name, "/x/a.exe", origin = steam?.let { com.directgames.stores.Origin(com.directgames.stores.StoreId.STEAM, it) })
        assertEquals(listOf("cores 4"), Fixes.of(game("DiRT"), t)); assertEquals(4, Fixes.cores(listOf("cores 4")))
        assertEquals(listOf("cores 4"), Fixes.of(game("anything", "11440"), t))
        // DiRT Showdown is another game, and a Steam game goes by its number alone.
        assertEquals(emptyList<String>(), Fixes.of(game("DiRT Showdown"), t)); assertEquals(emptyList<String>(), Fixes.of(game("DiRT", "201700"), t))
        assertEquals(mapOf("OPENSSL_ia32cap" to "~0x20000000"), Fixes.variables(Fixes.of(game("Titanfall® 2"), t)))
        assertEquals(mapOf("WINEDLLOVERRIDES" to "ddraw=n,b"), Fixes.variables(Fixes.of(game("Arcanum"), t)))
        assertEquals(Sync.SERVER, Fixes.sync(Fixes.of(game("Call of Duty 2"), t)))
        assertEquals(mapOf("PROTON_LIMIT_RESOLUTIONS" to "32"), Fixes.variables(Fixes.of(game("NieR Automata"), t)))
        // Every line of the list is understood.
        val kinds = t.numbers.values.flatten().toSet()
        assertTrue(kinds.all { Fixes.variables(listOf(it)).isNotEmpty() || Fixes.cores(listOf(it)) != null || Fixes.sync(listOf(it)) != null })
        assertTrue(t.numbers.size > 110)
    }

    @Test fun `a game's own files tell what it needs`() {
        val root = temp.newFolder("games")
        fun seen(exe: String, vararg files: String, steam: String? = null, title: String = "x", arguments: List<String> = emptyList()): List<FileFix> {
            val dir = File(root, java.util.UUID.randomUUID().toString())
            for (f in files.toList() + exe) File(dir, f).apply { parentFile!!.mkdirs(); writeText("x") }
            return FileFix.of(FileFix.Seen(File(dir, exe), steam, title, arguments))
        }
        fun env(l: List<FileFix>) = FileFix.environment(l)
        fun arguments(l: List<FileFix>) = l.flatMap { it.arguments }
        assertEquals(emptyList<FileFix>(), seen("Game.exe", "data/a.pak", "steam_api64.dll"))
        assertEquals("0", env(seen("Game.exe", "CoreCLR.dll"))["FEX_X87REDUCEDPRECISION"])
        // A launcher with .NET in its own folder does not slow the game down.
        assertEquals(emptyMap<String, String>(), env(seen("Cyberpunk2077.exe", "launcher/coreclr.dll")))
        assertEquals("1", env(seen("Tower.exe", "Tower.pck", "data_tower/coreclr.dll"))["FEX_VECTORTSOENABLED"])
        assertEquals(mapOf("WINEDLLOVERRIDES" to "d3dgear64=d"), env(seen("TheCrew2.exe", "d3dgear64.dll")))
        assertEquals("libsentry.windows.release.x86_64=d", env(seen("A.exe", "A.pck", "libsentry.windows.release.x86_64.dll", "data_a/GodotSharp.dll"))["WINEDLLOVERRIDES"])
        assertEquals(emptyMap<String, String>(), env(seen("A.exe", "A.pck", "libsentry.windows.release.x86_64.dll", "data_a/GodotSharp.dll", "data_a/Sentry.Godot.dll")))
        assertEquals(mapOf("VKD3D_FEATURE_LEVEL" to "12_2"), env(seen("Hades2.exe")))
        // Both parts of this series have the same program name.
        assertEquals(emptyMap<String, String>(), env(seen("KingdomCome.exe", title = "Kingdom Come: Deliverance")))
        assertEquals("6_9", env(seen("KingdomCome.exe", title = "Kingdom Come: Deliverance II"))["VKD3D_SHADER_MODEL"])
        assertEquals("6_9", env(seen("KingdomCome.exe", steam = "1771300"))["VKD3D_SHADER_MODEL"])
        assertEquals(mapOf("FEX_X87REDUCEDPRECISION" to "0"), env(seen("BmLauncher.exe", "BatmanAC.exe")))
        assertEquals(mapOf("FEX_X87REDUCEDPRECISION" to "0"), env(seen("Ghost.exe", "Ghost/Binaries/Win64/PSPCSDKRuntimeInstaller.msi")))
        // The player's own word stays the only one.
        assertEquals(listOf("-d3d9"), arguments(seen("BatmanOrigins.exe"))); assertEquals(emptyList<String>(), arguments(seen("BatmanOrigins.exe", arguments = listOf("-D3D11"))))
        assertEquals(listOf("/WineDetectionEnabled:False"), arguments(seen("DD2.exe", steam = "2054970"))); assertEquals(emptyList<String>(), arguments(seen("DD2.exe", steam = "2054970", arguments = listOf("/winedetectionenabled:true"))))
        assertEquals(listOf("--accessibility", "disabled"), arguments(seen("SlayTheSpire2.exe"))); assertEquals(emptyList<String>(), arguments(seen("SlayTheSpire2.exe", arguments = listOf("--accessibility", "always"))))
        assertEquals(emptyList<String>(), arguments(seen("Bomb Rush Cyberfunk.exe", arguments = listOf("-job-worker-count=2"))))

        /** A program file with these sections and this content in the last one. */
        fun program(name: String, machine: Int, sections: List<String>, content: ByteArray) = File(root, name).apply {
            val b = java.nio.ByteBuffer.allocate(1024 + content.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.putShort(0, 0x5a4d); b.putInt(60, 64); b.putInt(64, 0x4550); b.putShort(68, machine.toShort()); b.putShort(70, sections.size.toShort())
            val wide = machine == 0x8664; b.putShort(84, 240); b.putShort(88, (if (wide) 0x20b else 0x10b).toShort())
            sections.forEachIndexed { i, s -> val at = 88 + 240 + 40 * i; s.toByteArray().forEachIndexed { k, c -> b.put(at + k, c) }; b.putInt(at + 16, content.size); b.putInt(at + 20, 1024) }
            content.forEachIndexed { i, c -> b.put(1024 + i, c) }
            writeBytes(b.array())
        }
        val disc = program("disc.exe", 0x14c, listOf(".text", ".cms_t"), ByteArray(8))
        assertEquals(mapOf("FEX_JITFEATURES" to "enablex87fip"), env(FileFix.of(FileFix.Seen(disc, null, "x", emptyList()))))
        val setup = program("setup.exe", 0x14c, listOf(".rsrc"), "....rDlPtS....".toByteArray())
        assertEquals("0", env(FileFix.ofInstaller(setup))["FEX_MULTIBLOCK"]); assertEquals(emptyList<FileFix>(), FileFix.ofInstaller(disc))
        // The text may lie across two pieces of the file.
        fun ssl(v: String) = program("ssl.dll", 0x8664, listOf(".rdata"), ByteArray((1 shl 20) - 1034) + "OpenSSL $v  3 May 2016".toByteArray() + ByteArray(5000))
        assertTrue(Programs.contains(ssl("1.0.2h"), FileFix.old)); assertFalse(Programs.contains(ssl("1.0.2q"), FileFix.old)); assertTrue(Programs.contains(ssl("1.0.2"), FileFix.old))

        // Code translated with a game's own values does not mix with other code.
        val usual = Presets.usual(Engine.FEX); val fex = Part(PartType.FEX, "FEX 2612", File("/c/FEX-2612"), true, false)
        val plain = Runner.codeFolder(root, fex, usual, root).name; val told = Runner.codeFolder(root, fex, usual, root, mapOf("FEX_X87REDUCEDPRECISION" to "0")).name
        assertEquals("code-FEX-2612", plain); assertTrue(told.startsWith("code-FEX-2612-game-"))
    }

    @Test fun `a game is started by the drive Wine names its folder with`() {
        val all = com.directgames.core.Drives.of(File("/storage/emulated/0"), File("/storage/emulated/0/Download"), listOf("SD card" to File("/storage/1234-5678")), File("/storage/emulated/0/PC/Games"))
        fun of(f: String) = Drives.path(File(f), all)
        assertEquals("G:\\GTA IV\\GTAIV.exe", of("/storage/emulated/0/PC/Games/GTA IV/GTAIV.exe")); assertEquals("D:\\a\\b.exe", of("/storage/emulated/0/Download/a/b.exe"))
        assertEquals("E:\\PC\\Gamesome\\c.exe", of("/storage/emulated/0/PC/Gamesome/c.exe")); assertEquals("F:\\d.exe", of("/storage/1234-5678/d.exe")); assertEquals("Z:\\data\\e.exe", of("/data/e.exe"))
        assertEquals(listOf("msiexec", "/i", "D:\\x.msi"), Runner.command(File("/x.msi"), "D:\\x.msi"))
    }

    @Test fun `games of Ubisoft are known by their loader`() {
        val d = temp.newFolder("ubi")
        fun game(name: String, file: String?) = File(d, name).apply { mkdirs(); file?.let { File(this, it).writeText("") } }.let { GameEntry("g", name, File(it, "a.exe").path, origin = com.directgames.stores.Origin(com.directgames.stores.StoreId.STEAM, "1")) }
        val on = { n: String, f: String? -> com.directgames.stores.Ubisoft.on(game(n, f)) }
        assertTrue(on("a", "upc_r2_loader64.dll") && on("b", "uplay_r1_loader.dll") && on("c", "ubiorbitapi_r2_loader64.dll")); assertFalse(on("d", "steam_api64.dll") || on("e", null) || on("f", "uplay_r1.dll"))
        assertEquals("exe", com.directgames.stores.Ubisoft.plain(game("a", null).origin!!).options["start"])
        assertEquals(listOf("-windowed", "/x"), com.directgames.stores.Ubisoft.own(listOf("-upc_steam_free_package_id", "62710", "-uplay_steam_mode", "-windowed", "-upc_ucs_mode", "/x")))
    }

    @Test fun `PhysX comes where a game has only its loader`() {
        assertTrue(WindowsPart.asksPhysX(setOf("physxloader.dll", "nxcooking.dll"))); assertFalse(WindowsPart.asksPhysX(setOf("physxloader.dll", "physxcore.dll")))
        assertTrue(WindowsPart.asksPhysX(setOf("physxloader64.dll", "physxcore.dll"))); assertFalse(WindowsPart.asksPhysX(setOf("a.dll")))
        assertEquals(WindowsPart.PHYSX, WindowsPart.bringing("PhysXLoader.dll"))
        val r = temp.newFile("physx.reg").apply { writeText("WINE REGISTRY Version 2\n\n[Software\\\\Wine] 1\n\"a\"=\"b\"\n") }
        WindowsFolder.physX(r, "Z:\\data\\physx\\Engine")
        val once = r.readText()
        assertEquals(2, Regex(Regex.escape("\"PhysXCore Path\"=\"Z:\\\\data\\\\physx\\\\Engine\"")).findAll(once).count())
        assertTrue("[Software\\\\Wow6432Node\\\\AGEIA Technologies]" in once); assertTrue("\"PhysX Version\"=dword:008c8b59" in once); assertTrue("\"a\"=\"b\"" in once)
        WindowsFolder.physX(r, "Z:\\data\\physx\\Engine"); assertEquals(once, r.readText())
    }

    @Test fun `cores are chosen by what they can do`() {
        fun cores(vararg mhz: Int) = mhz.mapIndexed { i, m -> CpuCores.Core(i, maxKhz = m * 1000L) }
        val odin = cores(3533, 3533, 3533, 3533, 3533, 3533, 4320, 4320)
        val mali = cores(2100, 2100, 2100, 2100, 3000, 3000, 3000, 3250)
        assertEquals((0..7).toList(), Cores.fast(odin)); assertEquals(listOf(4, 5, 6, 7), Cores.fast(mali))
        assertEquals(listOf(0, 1, 6, 7), Cores.fastest(odin, 4)); assertEquals(listOf(7), Cores.fastest(mali, 1))
        assertEquals((0..7).toList(), Cores.list(null, mali)); assertEquals((0..7).toList(), Cores.list(null, mali, 16))
        assertEquals(listOf(4, 5, 6, 7), Cores.list(null, mali, 0)); assertEquals((0..7).toList(), Cores.list(Cores.ALL, mali, 4))
        assertEquals(listOf(1, 6), Cores.list("6, 1,1,99", odin)); assertEquals((0..7).toList(), Cores.list("99", odin))
        val p = Cores.Plan(listOf(0, 1, 6, 7), true)
        assertEquals("c3" to "4:0,1,6,7", p.mask to p.topology)
        assertEquals(listOf("/system/bin/taskset", "c3"), Cores.before(p)); assertEquals(emptyList<String>(), Cores.before(null))
        assertEquals("0–3, 6, 7", Cores.says(listOf(0, 1, 2, 3, 6, 7))); assertEquals("0, 1, 5–7", Cores.says(listOf(0, 1, 5, 6, 7)))
    }

    @Test fun `a stream's pictures are counted`() {
        val t = com.directgames.play.FrameTimes(); val ms = 1_000_000L
        assertEquals(0f, t.stats(0).fps)
        for (i in 0 until 600) t.add(5_000 * ms + i * 1_000 * ms / 60)
        val end = 5_000 * ms + 599L * 1_000 * ms / 60
        t.stats(end, 1920, 1080).let { assertEquals(60f, it.fps, 0.2f); assertEquals(listOf(600L, 1920L, 1080L), listOf(it.frames, it.width.toLong(), it.height.toLong())); assertEquals(16.7f, it.slowMs, 0.1f); assertEquals(false, it.made) }
        // It stood still for three seconds: no picture is no speed, and the pause is no slow picture.
        assertEquals(0f, t.stats(end + 2_000 * ms).fps)
        t.add(end + 3_000 * ms); t.add(end + 3_050 * ms)
        t.stats(end + 3_050 * ms).let { assertEquals(20f, it.fps, 0.1f); assertEquals(50f, it.slow001Ms, 0.1f) }
        for (i in 0 until 20_000) t.add(end + 4_000 * ms + i * 8 * ms)
        assertEquals(125f, t.stats(end + 4_000 * ms + 19_999L * 8 * ms).fps, 0.5f)
    }

    @Test fun `a picture is only worked on when there is something to do`() {
        assertTrue(Look().idle); assertTrue(Look(sharpness = 80, times = 3, detail = 50, model = 2).idle)
        for (l in listOf(Look(made = Look.WFG), Look(scaling = 3), Look(sharpen = 25), Look(deband = 50), Look(crt = true), Look(gamma = 90), Look(saturation = 120))) assertFalse("$l", l.idle)
    }

    @Test fun `why a game did not start`() {
        val up = "esync: up and running.\n"; val deaf = "0104:err:direct:unix_init the DirectGames app does not answer\n"; val usual = "The game ended before it showed a picture"
        val ea = temp.newFolder("bf1").also { File(it, "EAAntiCheat.GameServiceLauncher.exe").writeText("x") }
        assertEquals("setting up Windows needs no screen", usual, Runner.why(up + deaf + up + "bf1.exe", temp.root))
        assertEquals("The screen did not answer", Runner.why(up + up + deaf, ea)); assertEquals("The screen did not answer", Runner.why(deaf, null))
        assertEquals("This game uses EA's anti-cheat, which does not work here", Runner.why(up + deaf + up, ea))
        assertTrue(Runner.why("import_dll Library foo.dll (which is needed by x)", ea).startsWith("The game needs foo.dll"))
    }

    @Test fun `presets go to other apps and come from them`() {
        val own = OwnPresets.Own("own-1", "Crysis: 3, fast|x", mapOf("FEX_TSOENABLED" to "0", "FEX_SMCCHECKS" to "full"), Engine.FEX, "STABILITY")
        assertEquals("ID:CUSTOM-1\nName:Crysis 3 fast x\nEnvVars:FEX_TSOENABLED=0 FEX_SMCCHECKS=full\n", PresetFiles.text(own))
        val file = PresetFiles.write(own, temp.newFolder("presets"))
        assertEquals("fexcore_Crysis 3 fast x.wbp", file.name)
        val back = PresetFiles.read(file)
        assertEquals(listOf("Crysis 3 fast x", own.environment, Engine.FEX), listOf(back.title, back.environment, back.engine)); assertNotEquals(own.id, back.id)
        // As Bannerlator writes Box64's, with what must not come along and a value that does not work here.
        val box = PresetFiles.read("box64_Fast", "ID:CUSTOM-4\r\nName:Fast\r\nEnvVars:BOX64_DYNAREC_BIGBLOCK=3 BOX64_DYNAREC_CALLRET=2 BOX64_AVX=2 BOX64_LD_PRELOAD=evil.so BOX64_PATH=/x BOX64_LOG=1 PATH=/y WINEDEBUG=1\r\n")
        assertEquals(listOf("Fast", mapOf("BOX64_DYNAREC_BIGBLOCK" to "3", "BOX64_DYNAREC_CALLRET" to "1", "BOX64_AVX" to "2"), Engine.BOX64), listOf(box.title, box.environment, box.engine))
        // Whole ones of ours are known again.
        for (e in listOf(Engine.FEX, Engine.BOX64)) for (p in Presets.all(e)) PresetFiles.read("x", PresetFiles.text(OwnPresets.begin(e, p, p.title))).let { r -> assertEquals(p.title, listOf(e, p.id), listOf(r.engine, r.from)); assertEquals(p.environment, r.environment) }
        val mice = PresetFiles.read("Box64-My", "box64Preset\n[\"My\",\"true\",\"2\",\":\",\"3\",\"1\",\"2\",\"0\",\"false\"]")
        assertEquals("My" to mapOf("BOX64_MMAP32" to "1", "BOX64_AVX" to "2", "BOX64_DYNAREC_BIGBLOCK" to "3", "BOX64_DYNAREC_STRONGMEM" to "1", "BOX64_DYNAREC_WEAKBARRIER" to "2", "BOX64_DYNAREC_PAUSE" to "0", "BOX64_DYNAREC_X87DOUBLE" to "0"), mice.title to mice.environment)
        assertEquals("tip" to mapOf("FEX_MULTIBLOCK" to "1", "FEX_TSOENABLED" to "0"), PresetFiles.read("tip", "try this:\n{\"FEX_MULTIBLOCK\": \"1\", \"FEX_TSOENABLED\": 0}").let { it.title to it.environment })
        for (t in listOf("", "hello", "Name:x\nEnvVars:", "box64Preset", "box64Preset\nx", "EnvVars:FEX_ROOTFS=/x FEX_OUTPUTLOG=stderr")) assertThrows(t, java.io.IOException::class.java) { PresetFiles.read("x", t) }
    }

    @Test fun `own presets are kept, and code translated with other values is not used again`() {
        val usual = Presets.usual(Engine.FEX)
        val made = OwnPresets.begin(Engine.FEX, usual, "Crysis 3")
        assertEquals(usual.environment to "PERFORMANCE_TSO", made.environment to made.from)
        val changed = OwnPresets.Own(made.id, made.title, made.environment + ("FEX_TSOENABLED" to "0"), made.engine, made.from)
        // A copy of a copy still began as one of ours.
        assertEquals("PERFORMANCE_TSO", OwnPresets.begin(Engine.FEX, changed, "x").from)
        val again = OwnPresets.read(OwnPresets.text(listOf(changed))).single()
        assertEquals(listOf(changed.id, changed.title, changed.environment, changed.engine, changed.from), listOf(again.id, again.title, again.environment, again.engine, again.from))
        assertEquals("Crysis 3 (own, from PERFORMANCE_TSO: FEX_TSOENABLED=0)", OwnPresets.says(changed)); assertEquals("Performance (TSO)", OwnPresets.says(usual))
        // Nothing but the translator's own settings, and never in the place of one of ours.
        assertEquals(setOf("FEX_X"), OwnPresets.read("""[{"id":"own-1","title":"t","engine":"FEX","from":"","values":{"FEX_X":"1","PATH":"/x","LD_PRELOAD":"y"}}]""").single().environment.keys)
        assertEquals(0, OwnPresets.read("""[{"id":"STABILITY","title":"t","engine":"FEX","from":"","values":{}},{"id":"own-2","title":"t","engine":"?","values":{}}]""").size)
        assertEquals("extreme", OwnPresets.mark(Presets.all(Engine.FEX).first { it.id == "EXTREME" })); assertNotEquals(OwnPresets.mark(made), OwnPresets.mark(changed))

        val caches = temp.newFolder("cache"); val outside = temp.newFolder("outside").also { File(it, "keep").writeText("x") }
        val fex = Part(PartType.FEX, "FEX 2612", File("/c/FEX-2612"), true, false)
        assertEquals("code-FEX-2612", Runner.codeFolder(caches, fex, usual, caches).name)
        val first = Runner.codeFolder(caches, fex, made, caches).also { File(it, "a").writeText("x"); java.nio.file.Files.createSymbolicLink(File(it, "link").toPath(), outside.toPath()) }
        val other = Runner.codeFolder(caches, fex, OwnPresets.begin(Engine.FEX, usual, "y"), caches)
        val second = Runner.codeFolder(caches, fex, changed, caches)
        assertEquals(setOf("code-FEX-2612", other.name, second.name), caches.list()!!.toSet()); assertNotEquals(first.name, second.name)
        assertTrue(File(outside, "keep").isFile)
    }

    @Test fun `every setting of a preset is explained in every language and knows our values`() {
        val all = words("en").keys
        assertEquals(emptyList<String>(), Knob.entries.flatMap { listOf(it.title, it.what) + it.names.values }.filter { Regex("[A-Za-z]{3}").containsMatchIn(it) && it !in all && it !in setOf("AVX", "AVX2") })
        assertEquals(emptyList<String>(), listOf("New", "Edit", "Yours").filter { it !in all })
        assertEquals(Knob.entries.size, Knob.entries.map { it.id }.toSet().size)
        for (e in Engine.entries) for (p in Presets.all(e)) for (k in Knob.of(e)) assertTrue("${p.id} ${k.id} ${k.of(p.environment)}", k.of(p.environment) in k.names.keys.ifEmpty { setOf("0", "1") })
        assertEquals(5 to 5, Knob.of(Engine.FEX).count { it.first } to Knob.of(Engine.BOX64).count { it.first }); assertEquals(0, Knob.of(Engine.CROSS86).size)
    }

    @Test fun `one variable changes and the others stay`() {
        val t = "A=1\n\nDXVK_HUD=fps\nmy note\nB=2"
        assertEquals("A=1\nDXVK_HUD=fps,api\nmy note\nB=2", Variable.change(t, "DXVK_HUD", "fps,api"))
        assertEquals("A=1\nmy note\nB=2", Variable.change(t, "DXVK_HUD", null))
        assertEquals("$t\nC=3".replace("\n\n", "\n"), Variable.change(t, "C", "3")); assertEquals("X=1", Variable.change("", "X", "1"))
        assertEquals("X=2", Variable.change("X=1\nX=5", "X", "2"))
        assertEquals(Variable.entries.size, Variable.entries.map { it.id }.toSet().size)
        // Each is explained, in every language, and so is every value that needs it.
        val all = words("en").keys
        assertEquals(emptyList<String>(), (Variable.entries.map { it.what } + Variable.meanings.values).filter { it !in all })
        assertEquals(emptyList<String>(), Variable.entries.filter { it.several }.flatMap { it.values.toList() }.filter { it !in Variable.meanings })
    }

    @Test fun `file managers see the games and nothing else`() {
        val top = java.nio.file.Files.createTempDirectory("app").toFile()
        val home = File(top, "files").apply { mkdirs() }
        val phone = File(top, "phone").apply { mkdirs(); File(this, "photo.jpg").writeText("mine") }
        val windows = File(home, "games/g1/windows/drive_c/windows").apply { mkdirs() }
        File(home, "shared/x.dll").apply { parentFile!!.mkdirs(); writeText("shared") }
        File(home, "stores/steam.vault").apply { parentFile!!.mkdirs(); writeText("secret") }
        File(home, "settings.json").writeText("{}")
        fun link(at: File, to: File) { at.parentFile!!.mkdirs(); java.nio.file.Files.createSymbolicLink(at.toPath(), to.toPath()) }
        link(File(windows, "x.dll"), File(home, "shared/x.dll"))
        link(File(home, "games/g1/windows/dosdevices/e:"), phone); link(File(windows, "out"), phone); link(File(windows, "photo.jpg"), File(phone, "photo.jpg")); link(File(windows, "vault"), File(home, "stores/steam.vault"))
        File(windows, "my.ini").writeText("a=1")
        assertEquals(listOf("games"), AppFiles.children(AppFiles.ROOT, home))
        assertEquals(listOf("games/g1/windows/drive_c"), AppFiles.children("games/g1/windows", home))
        val w = "games/g1/windows/drive_c/windows"
        assertEquals(listOf("$w/my.ini", "$w/x.dll"), AppFiles.children(w, home).filter { !it.endsWith("vault") })
        for (bad in listOf("stores/steam.vault", "settings.json", "games/../stores/steam.vault", "games/g1/windows/dosdevices/e:/photo.jpg", "$w/out", "$w/out/photo.jpg", "$w/photo.jpg", "$w/vault", "games//g1", "", "games/g1/nothing"))
            assertTrue(bad, runCatching { AppFiles.at(bad, home) }.exceptionOrNull() is java.io.FileNotFoundException)
        assertEquals("Balatro", AppFiles.name("games/g1") { "Balatro" }); assertEquals("Games", AppFiles.name("games") { null })
        // The app's own folders stay; what lies in them may go.
        assertEquals(listOf(false, false, false, true, false, true), listOf("top", "games", "games/g1", "games/g1/windows", "components/wine", "covers/a.jpg").map { AppFiles.free(it) })
        // Written to, a shared file becomes the game's own.
        AppFiles.own(AppFiles.at("$w/x.dll", home)).writeText("changed")
        assertEquals("shared", File(home, "shared/x.dll").readText()); assertEquals("changed", File(windows, "x.dll").readText())
        AppFiles.delete(AppFiles.at("games/g1/windows", home), home)
        assertTrue(!File(home, "games/g1/windows").exists() && File(phone, "photo.jpg").readText() == "mine" && File(home, "stores/steam.vault").isFile && File(home, "shared/x.dll").isFile)
        assertEquals("a (1).txt", AppFiles.fresh(phone.also { File(it, "a.txt").writeText("") }, "a.txt").name)
        Wipe.folder(top, top.parentFile!!)
    }

    @Test fun `every release since 0_5 says what is new in a few lines`() {
        for (f in File("../docs/releases").listFiles()!!.filter { it.extension == "md" && Updates.newer(it.nameWithoutExtension, "0.4") }) { val l = Updates.highlights(f.readText()); assertTrue(f.name, l.size in 1..6 && l.all { it.length <= 100 }) }
        assertEquals(6, File("../pack/variants").readLines().filter { it.matches(Regex("[A-Za-z-]+ [A-Za-z.]+")) }.size)
    }

    @Test fun `the phone's details are shared out in columns`() {
        val all = listOf(4, 6, 2, 9, 1).map { n -> DeviceInfo.Section("s$n", List(n) { "a" to "b" }) }
        assertEquals(listOf("s4 s6 s2 s9 s1"), com.directgames.ui.columns(all, 1).map { c -> c.joinToString(" ") { it.title } })
        assertEquals(listOf("s4 s2 s1", "s6 s9"), com.directgames.ui.columns(all, 2).map { c -> c.joinToString(" ") { it.title } })
        assertEquals("DirectGames device info\n\ns1\n  a: b\n", DeviceInfo.text(all.takeLast(1)))
    }

    @Test fun `texts are shown in the user's language`() {
        try {
            Words.take("de", """{"On":"An","Friends":"Freunde","{#} games":"Spiele: {#}","Remove {}?":"{} entfernen?","The game needs {}":"Das Spiel braucht {}","Syncing saves with {}":"Spielstände mit {} abgleichen","There is not enough space: {} more are needed, {} are free":"Platz fehlt: {} nötig, {} frei","{#} GB":"{#} GB","{#} min":"{#} Min.","Up":"Hoch","Options > Run installer":"Optionen > Installer","Left stick {}":"Linker Stick {}","up":"hoch"}""")
            for ((a, b) in listOf("On" to "An", "34 games" to "Spiele: 34", "‹  Friends" to "‹  Freunde", "Syncing saves with Epic (x) \$1" to "Spielstände mit Epic (x) \$1 abgleichen", "3.1 MB/s · 5 min" to "3.1 MB/s · 5 Min.", "Up + Up" to "Hoch + Hoch",
                "There is not enough space: 1.2 GB more are needed, 3 GB are free" to "Platz fehlt: 1.2 GB nötig, 3 GB frei", "The game needs x.dll\nOptions > Run installer" to "Das Spiel braucht x.dll\nOptionen > Installer", "Left stick up" to "Linker Stick hoch",
                "DOOM + DOOM II" to "DOOM + DOOM II", "Remove me?" to "Remove me?", "Heroes of Might" to "Heroes of Might", "" to "")) assertEquals(b, Words.of(a))
            assertEquals("Wine {} entfernen?", Words.of("Remove {}?", "Wine {}"))
            assertEquals("Gone: x", Words.of("Gone: {}", "x"))
        } finally { Words.take("en", "{}") }
        fun near(t: String) = Words.nearest(java.util.Locale.forLanguageTag(t))
        for ((a, b) in listOf("de-AT" to "de", "zh-Hant-TW" to "zh-TW", "zh-Hans-CN" to "zh-CN", "zh-Hant-HK" to "zh-HK", "zh" to "zh-CN", "pt-AO" to "pt-PT", "pt-BR" to "pt-BR", "es-MX" to "es-419", "es-ES" to "es", "nn-NO" to "nb", "id-ID" to "id", "in" to "id", "sr-RS" to "en", "en-GB" to "en")) assertEquals(a, b, near(a))
    }

    // ---- a game's page

    @Test fun `Steam's page of a game is read`() {
        fun page(languages: String, more: String = "") = """{"7":{"success":true,"data":{"name":"Racer","short_description":"Fahre &amp; gewinne &quot;alles&quot;.<br>Jetzt!","supported_languages":"$languages<br><strong>*<\/strong>languages with full audio support","developers":["Playground Games","B"],
            "genres":[{"id":"1","description":"Action"},{"id":"9","description":"Rennspiele"}],"categories":[{"id":2,"description":"x"},{"id":18,"description":"y"}],"release_date":{"coming_soon":false,"date":"8. Nov. 2021"}$more,
            "screenshots":[{"id":0,"path_thumbnail":"https:\/\/s\/a.600x338.jpg?t=1","path_full":"http:\/\/s\/a.1920x1080.jpg?t=1"},{"id":1,"path_thumbnail":"","path_full":""}]}}}"""
        val english = page("English<strong>*<\\/strong>, German<strong>*<\\/strong>, Portuguese - Brazil, Simplified Chinese")
        val i = Details.steam(page("Englisch, Deutsch"), english, 7, "de")!!
        assertEquals(Details.Info("Fahre & gewinne \"alles\". Jetzt!", "Rennspiele", "Playground Games", "2021", "de", "partly", listOf(Details.Shot("https://s/a.600x338.jpg?t=1", "https://s/a.1920x1080.jpg?t=1"))), i)
        assertEquals("yes", Details.steam(page("", ",\"controller_support\":\"full\""), null, 7, "de")!!.controller)
        // The nearest language, English when there is none.
        assertEquals(listOf("pt-BR", "zh-CN", "en", "en"), listOf("pt-PT", "zh-CN", "zh-TW", "fi").map { Details.steam(english, english, 7, it)!!.language })
        // What is missing stays out.
        assertEquals(Details.Info(), Details.steam("""{"7":{"success":true,"data":{"name":"x","release_date":{"coming_soon":true,"date":"2030"}}}}""", null, 7, "en"))
        assertEquals(null, Details.steam("""{"7":{"success":false}}""", null, 7, "en"))
        assertEquals("Action", Details.steam("""{"7":{"success":true,"data":{"genres":[{"id":"23","description":"Indie"},{"id":"1","description":"Action"}]}}}""", null, 7, "en")!!.genre)
        assertEquals("Indie", Details.steam("""{"7":{"success":true,"data":{"genres":[{"id":"23","description":"Indie"}]}}}""", null, 7, "en")!!.genre)
    }

    @Test fun `GOG's page of a game is read`() {
        val page = """{"overview":"<h4>Buy the other one<\/h4><p>A long <b>tale<\/b>.<\/p>","_embedded":{"product":{"globalReleaseDate":"2007-10-26T00:00:00+02:00","gogReleaseDate":"2011-05-09T23:00:00+02:00"},"tags":[{"name":"Rollenspiel"},{"name":"Action"}],"developers":[{"name":"CD PROJEKT RED"}],
            "features":[{"name":"x","id":"controller_support"}],"localizations":[{"_embedded":{"language":{"code":"cz","name":"Czech"},"localizationScope":{"type":"audio"}}},{"_embedded":{"language":{"code":"cn","name":"Chinese"}}},{"_embedded":{"language":{"code":"en","name":"English"}}},{"_embedded":{"language":{"code":"sb","name":"Serbian"}}}],
            "screenshots":[{"_links":{"self":{"href":"https://i/a_{formatter}.jpg","templated":true}}}]}}"""
        val list = """{"game":{"summary":{"*":"Star","en-US":"In English","de-DE":"Auf Deutsch"}}}"""
        assertEquals(Details.Info("Auf Deutsch", "Rollenspiel", "CD PROJEKT RED", "2007", "en", "yes", listOf(Details.Shot("https://i/a_product_card_screenshot_748.jpg", "https://i/a_1600.jpg"))), Details.gog(page, list, "de"))
        assertEquals("In English" to "cs", Details.gog(page, list, "cs")!!.let { it.text to it.language })
        assertEquals("A long tale.", Details.gog(page, null, "de")!!.text)
        assertEquals(Details.Info(), Details.gog("""{"_embedded":{}}""", "{}", "de")); assertEquals(null, Details.gog("{}", null, "de"))
    }

    @Test fun `Microsoft's page of a game is read`() {
        fun picture(kind: String, uri: String) = """{"ImagePurpose":"$kind","Uri":"$uri"}"""
        val page = """{"Products":[{"LocalizedProperties":[{"ShortDescription":"","ProductDescription":"Drive.\n\nFast.","DeveloperName":"Playground Games","Images":[${picture("Poster", "//i/p")},${picture("Screenshot", "//i/1")},${picture("Screenshot", "//i/1")},${picture("Screenshot", "//i/2")}]}],
            "MarketProperties":[{"OriginalReleaseDate":"2021-11-09T00:00:00.0000000Z"}],"Properties":{"Category":"Racing & flying"},"DisplaySkuAvailabilities":[{"Sku":{"Properties":{"HardwareProperties":{"MinimumHardware":["kbd"],"RecommendedHardware":["xgp"]},
            "Packages":[{"Languages":["fr-fr"],"PlatformDependencies":[{"PlatformName":"Windows.Xbox"}]},{"Languages":["en-au","de-at","sk"],"PlatformDependencies":[{"PlatformName":"Windows.Desktop"}]}]}}}]}]}"""
        assertEquals(Details.Info("Drive. Fast.", "Racing & flying", "Playground Games", "2021", "de", "yes", listOf(Details.Shot("https://i/1?q=90&w=600", "https://i/1?q=90&w=1920"), Details.Shot("https://i/2?q=90&w=600", "https://i/2?q=90&w=1920"))), Details.xbox(page, "de"))
        assertEquals("en", Details.xbox(page, "fr")!!.language)
        assertEquals(null, Details.xbox("""{"Products":[]}""", "de")); assertEquals(Details.Info(), Details.xbox("""{"Products":[{"LocalizedProperties":[{"DeveloperName":null}]}]}""", "de"))
    }

    @Test fun `descriptions become short plain texts`() {
        assertEquals("a < b & ü ’", Details.plain("<p>a &lt; b</p>\r\n<style>x{}</style>&#38; &#xFC;&nbsp;&rsquo;<img src=\"y\">")); assertEquals(null, Details.plain(" <br> ")); assertEquals("&what;", Details.plain("&what;"))
        assertEquals("One two. Three four.", Details.short("One two. Three four. Five six seven eight.", 30)); assertEquals("One two three…", Details.short("One two three, four five", 16)); assertEquals("short", Details.short("short"))
        assertEquals("一二三。", Details.short("一二三。四五六七八九", 8))
        for (i in listOf(Details.Info(), Details.Info("a", "b", "c", "2001", "de", "yes", listOf(Details.Shot("https://a", "https://b"))))) assertEquals(i, Details.from(org.json.JSONObject(Details.toJson(i).toString())))
    }

    @Test fun `a game's size is that of its own folder and leaves out what links lead to`() {
        val games = temp.newFolder("Games"); val other = temp.newFolder("photos").also { File(it, "big").writeBytes(ByteArray(5000)) }
        val exe = File(games, "Racer/bin/racer.exe").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        File(games, "Racer/data").writeBytes(ByteArray(100))
        java.nio.file.Files.createSymbolicLink(File(games, "Racer/link").toPath(), other.toPath())
        assertEquals(File(games, "Racer"), GameNames.own(exe)); assertEquals(110L, Details.bytes(GameNames.own(exe)!!))
        // Loose in a folder of many things it has no size of its own.
        assertEquals(null, GameNames.own(File(games, "racer.exe"))); assertEquals(null, GameNames.own(File("/storage/AAAA-BBBB/racer.exe"))); assertEquals(null, GameNames.own(File("/storage/emulated/0/racer.exe")))
    }

    @Test fun `what is said to a console`() {
        val S = com.directgames.play.Stream
        // A and Start, up and left; a stick up; a trigger half.
        val b = S.buttons(1 or (1 shl 7), 1 or 8)
        assertEquals(16 or 4 or 256 or 1024, b)
        val p = S.put(S.head(2, 7, 1.5, 1 + 23), listOf(0 to com.directgames.play.Stream.Pad(b, 0f, -1f, 0.5f, 0f, 0f, 1f)))
        assertEquals(14 + 1 + 23, p.remaining())
        assertEquals(listOf(2, 7), listOf(p.getShort(0).toInt(), p.getInt(2)))
        assertEquals(listOf(1, 0), listOf(p.get(14).toInt(), p.get(15).toInt()))
        assertEquals(listOf(b, 0, 32767, 16383, 0, 0, -1), (0 until 7).map { p.getShort(16 + it * 2).toInt() })
        assertEquals(listOf<Byte>(1, 0, 0, 0, 0, 0, 0, 1), (30 until 38).map { p.get(it) })
        val r = java.nio.ByteBuffer.wrap(byteArrayOf(128.toByte(), 0, 0, 1, 100, 50, 0, 0, 0xF4.toByte(), 1, 0, 0, 0))
        assertEquals(listOf(1, 65535, 32767, 500), S.rumble(r)!!.toList())
        assertEquals(null, S.rumble(java.nio.ByteBuffer.wrap(ByteArray(13))))
        val offer = S.offer("m=audio 9 X 111\r\na=fmtp:111 minptime=10;useinbandfec=1\r\nm=video 9 X 96 98 100\r\na=fmtp:98 level-asymmetry-allowed=1;profile-level-id=42e01f\r\na=fmtp:100 packetization-mode=1;profile-level-id=4d001f\r\n")
        assertTrue("useinbandfec=1; stereo=1" in offer && "m=video 9 X 100 96 98\r\n" in offer)
        val still = com.directgames.play.Stream.Pad(lx = 0.05f)
        assertTrue(still.news(null) && !still.news(still) && !still.copy(lx = 0.1f).news(still) && still.copy(buttons = 1).news(still) && still.copy(lx = 0.5f).news(still.copy(lx = 0.5f)))
    }
}
