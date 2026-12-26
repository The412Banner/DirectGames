package com.directgames.core

import android.system.Os
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A game's own Windows folder. What all games have in common is linked into it (see Sharing), so it stays small. */
object WindowsFolder {
    private val directX = listOf("d3d8.dll", "d3d9.dll", "d3d10core.dll", "d3d11.dll", "dxgi.dll", "d3d12.dll", "d3d12core.dll")
    /** Our Direct controller stands in for these. */
    val pads = listOf("xinput1_1.dll", "xinput1_2.dll", "xinput1_3.dll", "xinput1_4.dll", "xinput9_1_0.dll", "xinputuap.dll", "dinput.dll", "dinput8.dll")
    private val wrapped = listOf("ddraw.dll", "ddraw_.dll", "ddraw.ini", "dxwrapper.dll")
    private val fex = listOf("libarm64ecfex", "libwow64fex")

    /** Goes up when our video part has to be set up again. */
    private const val VIDEO = "video1"

    private fun template(wine: Part) = File(Paths.template, wine.dir.name)

    /** Makes the pattern all folders are copied from: Wine sets one up, then its copies become links. */
    fun makeTemplate(wine: Part, translator: Part) {
        val dir = template(wine)
        // Another build of the same Wine needs a new pattern.
        val mark = wine.dir.name + " " + File(wine.unix, "ntdll.so").length() + " " + File(wine.unix, "win32u.so").length() + " " + VIDEO
        if (File(dir, "ready").takeIf { it.isFile }?.readText() == mark && whole(dir, wine)) return
        Wipe.folder(dir)
        val windows = File(dir, "drive_c/windows")
        File(windows, "system32").mkdirs()
        if (wine.kind == Kind.ARM) linkTranslator(dir, wine, translator) else File(windows, "syswow64").mkdirs()
        val env = Runner.environment(dir, wine, driver = null)
        val log = File(Paths.run.apply { mkdirs() }, "template.log")
        val boot = ProcessBuilder(wine.program("wine") + listOf("wineboot", "-i")).redirectErrorStream(true).redirectOutput(log)
        boot.environment().apply { clear(); putAll(env) }
        val p = boot.start()
        if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroyForcibly(); throw java.io.IOException("Wine did not start") }
        Runner.server(env, wine, "-w").waitFor(30, TimeUnit.SECONDS)
        if (!File(dir, "system.reg").isFile) throw java.io.IOException("Wine did not start")
        if (wine.kind == Kind.X86) Box64.quiet(File(dir, "system.reg"))
        // Wine makes drives into the phone's storage by itself; the pattern keeps none.
        File(dir, "dosdevices").listFiles().orEmpty().filter { it.name != "c:" }.forEach { it.delete() }
        share(File(windows, "system32"), File(wine.dir, "lib/wine/${wine.kind.windows}"))
        share(File(windows, "syswow64"), File(wine.dir, "lib/wine/i386-windows"))
        for (d in listOf("system32", "syswow64")) share(File(windows, d), File(wine.dir, "share/wine/nls"))
        // Wine compares this with its own files and would set the folder up again after every update.
        File(dir, ".update-timestamp").writeText("disable\n")
        File(dir, "user.reg").appendText(
            "\n[Software\\\\Wine\\\\Drivers]\n\"Graphics\"=\"direct\"\n\"Audio\"=\"directaudio\"\n" +
                READ_VIDEOS + "\n[Software\\\\Wine\\\\WineDbg]\n\"ShowCrashDialog\"=dword:00000000\n"
        )
        // Wine may give up halfway and say nothing; every new game would then be made from a broken pattern.
        if (!whole(dir, wine)) { Wipe.folder(dir); throw java.io.IOException("Windows could not be set up") }
        File(dir, "ready").writeText(mark)
    }

    /** Both halves of Windows are there, with their files. */
    internal fun whole(dir: File, wine: Part) = listOf("system.reg", "user.reg").all { File(dir, it).isFile } && wine.folders.all { (folder, _) -> (File(dir, "drive_c/windows/$folder").list()?.size ?: 0) > 100 }

    private fun share(copies: File, originals: File) {
        for (f in copies.listFiles().orEmpty()) {
            val o = File(originals, f.name)
            if (f.isFile && o.isFile && !Files.isSymbolicLink(f.toPath()) && Sharing.same(f, o)) link(f, o)
        }
    }

    private fun link(at: File, to: File) {
        at.delete()
        Os.symlink(to.path, at.path)
    }

    /** Brings [game]'s folder in line with its chosen parts, creating it when needed. */
    fun prepare(game: GameEntry, wine: Part, translator: Part, box64: Part?, dxvk: Part?, vkd3d: Part?, windowsParts: Set<WindowsPart>): File {
        makeTemplate(wine, translator)
        val dir = File(game.folder, "windows")
        val pattern = template(wine)
        val usedWine = File(game.folder, "wine.txt")
        // The Wine's name comes first; the rest says which build of it, and that the folder is thin.
        turn(game, wine.kind)
        val now = wine.dir.name + "\n" + File(pattern, "ready").readText() + "\nshared2"
        if (!File(dir, "system.reg").isFile) {
            Wipe.folder(dir)
            Sharing.copy(pattern, dir)
            File(game.folder, "video.txt").writeText(VIDEO)
            Saves.giveBack(game)
        } else if (usedWine.takeIf { it.isFile }?.readText() != now) {
            // Another Wine, an installer before this, or a folder from a version before 0.7.5: the
            // common files are linked in, the game's own files and saves stay.
            relink(dir, wine)
            val wines = File(Paths.components, "wine")
            Sharing.thin(dir, pattern, Paths.template, wines)
            Sharing.tidy(File(dir, "drive_c"), Paths.template, wines)
        }
        come?.let { come = null; if (it.isDirectory) Saves.move(it, dir) }
        usedWine.writeText(now)
        dropPatterns()
        for ((folder, builtin) in wine.folders) {
            val d = File(dir, "drive_c/windows/$folder").apply { mkdirs() }
            Sharing.mend(d, File(pattern, "drive_c/windows/$folder"))
            for (name in directX) {
                val part = if (name.startsWith("d3d12")) vkd3d else dxvk
                val from = part?.let { File(it.dir, "$folder/$name") }?.takeIf { it.isFile } ?: File(wine.dir, "lib/wine/$builtin/$name")
                val at = File(d, name)
                if (from.isFile) link(at, from) else at.delete()
            }
            // Helper files many games expect to find; a game's own copy beside its .exe still comes first.
            for (f in File(Paths.files, "extras/$folder").listFiles().orEmpty()) File(d, f.name).let { if (!it.isFile || Files.isSymbolicLink(it.toPath()) || Sharing.same(it, f)) link(it, f) }
            // Microsoft's own parts, where this game has them switched on; Wine's own otherwise.
            for (p in WindowsPart.entries.filter { it.installed }) for (f in p.files(folder)) {
                val own = File(wine.dir, "lib/wine/$builtin/${f.name}")
                val at = File(d, f.name)
                // A file the game's own installer brought is not a link, and stays.
                if (p in windowsParts) link(at, f) else if (at.isFile && !Files.isSymbolicLink(at.toPath())) continue else if (own.isFile) link(at, own) else at.delete()
            }
            if (folder == "syswow64") {
                // Old games' DirectDraw: a wrapper where one is chosen. D7VK hands on to Wine's own what it leaves out.
                val own = File(wine.dir, "lib/wine/$builtin/ddraw.dll")
                val was = File(d, "ddraw.dll")
                // One a game's own installer brought stays.
                if (!was.exists() || Files.isSymbolicLink(was.toPath())) {
                    for (name in wrapped) File(d, name).delete()
                    if (own.isFile) link(was, own)
                    DirectX.wrapper(game)?.let { w ->
                        for (f in w.listFiles().orEmpty()) if (f.extension == "ini") f.copyTo(File(d, f.name), overwrite = true) else link(File(d, f.name), f)
                        if (own.isFile) link(File(d, "ddraw_.dll"), own)
                    }
                }
            }
            for (name in pads) File(Paths.files, "pads/${if (wine.kind == Kind.X86 && folder == "system32") "x86_64" else folder}/$name").takeIf { it.isFile }?.let { link(File(d, name), it) }
            // It passes keyboard and mouse on to Wine's own DirectInput, under these names.
            for (name in listOf("dinput", "dinput8")) File(wine.dir, "lib/wine/$builtin/$name.dll").takeIf { it.isFile }?.let { own ->
                // One copy for all games. It has to be a file of its own: Wine takes two names of one file for one library.
                val shared = File(Paths.shared, "${wine.dir.name}/$folder/$name.dll")
                if (!Sharing.same(shared, own)) own.copyTo(shared, overwrite = true)
                link(File(d, "bannerin_wine_$name.dll"), shared)
            }
        }
        if (wine.kind == Kind.ARM) {
            linkTranslator(dir, wine, translator)
            box64?.let { link(File(dir, "drive_c/windows/system32/wowbox64.dll"), File(it.dir, "system32/wowbox64.dll")) }
            val ec = File(translator.dir, "system32/box64ec.dll")
            if (ec.isFile) link(File(dir, "drive_c/windows/system32/box64ec.dll"), ec)
            // Wine reads here what translates 64-bit programs.
            File(dir, "system.reg").let { r -> if ("\"box64ec.dll\"" in r.readText(Charsets.ISO_8859_1) != ec.isFile) Registry(r).set("Software\\Microsoft\\Wow64\\amd64", null, if (ec.isFile) "box64ec.dll" else "libarm64ecfex.dll").save() }
        }
        drives(dir)
        // Without these Wine offers games 60 Hz only. (The first name is misleading: "Y" switches it off.)
        val registry = File(dir, "user.reg")
        if ("EmulateModeset" !in registry.readText()) registry.appendText("\n[Software\\\\Wine\\\\X11 Driver]\n\"EmulateModelist\"=\"Y\"\n\"EmulateModeset\"=\"N\"\n")
        // Windows takes two taps within half a second for a double click; with a finger that opens things by accident.
        if ("\"DoubleClickSpeed\"=\"$DOUBLE_CLICK\"" !in registry.readText()) Registry(registry).set("Control Panel\\Mouse", "DoubleClickSpeed", DOUBLE_CLICK).save()
        videos(game, dir, wine)
        if (WindowsPart.DOTNET in windowsParts) dotNet(dir, wine)
        if (WindowsPart.PHYSX in windowsParts) physX(File(dir, "system.reg"))
        return dir
    }

    /**
     * A Windows of ARM programs is none for PC programs, and the other way round. A game that changes
     * from one kind of Wine to the other gets a second folder; the first stays for the way back, and
     * its saves come along.
     */
    private fun turn(game: GameEntry, kind: Kind) {
        val dir = File(game.folder, "windows")
        val note = File(game.folder, "kind.txt")
        val was = note.takeIf { it.isFile }?.readText()?.let { n -> Kind.entries.firstOrNull { it.name == n } } ?: Kind.ARM
        if (was == kind) return
        fun other(k: Kind) = File(game.folder, "windows-" + k.name.lowercase())
        if (File(dir, "system.reg").isFile) { Wipe.folder(other(was)); if (!dir.renameTo(other(was))) throw java.io.IOException("Not enough space") }
        other(kind).let { if (it.isDirectory) it.renameTo(dir) }
        File(game.folder, "wine.txt").delete()
        note.writeText(kind.name)
        come = other(was)
    }
    /** The Windows a game has just been taken out of. */
    private var come: File? = null

    private const val DOUBLE_CLICK = "300"

    /** Has Wine read video files itself (with FFmpeg), instead of with GStreamer, which is not here. */
    private const val READ_VIDEOS = "\n[Software\\\\Wine\\\\MediaFoundation]\n\"DisableGstByteStreamHandler\"=dword:00000001\n"

    /** Games set up before our video part came get it now; this takes a few seconds, once. */
    private fun videos(game: GameEntry, dir: File, wine: Part) {
        val done = File(game.folder, "video.txt")
        if (done.takeIf { it.isFile }?.readText() == VIDEO) return
        val registry = File(dir, "user.reg")
        if ("DisableGstByteStreamHandler" !in registry.readText()) registry.appendText(READ_VIDEOS)
        val env = Runner.environment(dir, wine, driver = null) - "DG_SOCKET" + ("WINEDEBUG" to "-all")
        for ((folder, builtin) in wine.folders) {
            val dll = File(wine.dir, "lib/wine/$builtin/winegstreamer.dll")
            if (!dll.isFile) return
            link(File(dir, "drive_c/windows/$folder/winegstreamer.dll"), dll)
            val b = ProcessBuilder(wine.program("wine") + listOf("C:\\windows\\$folder\\regsvr32.exe", "/s", "winegstreamer.dll")).redirectErrorStream(true).redirectOutput(File(Paths.run, "video.log"))
            b.environment().apply { clear(); putAll(env) }
            val p = b.start()
            if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        Runner.server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS)
        Runner.server(env, wine, "-w").waitFor(10, TimeUnit.SECONDS)
        done.writeText(VIDEO)
    }

    /** Tells this Windows where PhysX lies, as NVIDIA's installer does. */
    internal fun physX(registry: File, at: String = path(WindowsPart.physX)) {
        if ("\"PhysXCore Path\"=\"${at.replace("\\", "\\\\")}\"" in registry.readText(Charsets.ISO_8859_1)) return
        val r = Registry(registry)
        for (key in listOf("Software\\Wow6432Node\\AGEIA Technologies", "Software\\AGEIA Technologies"))
            r.set(key, "PhysXCore Path", at).set(key, "HwSelection", "GPU").raw(key, "PhysX Version", "dword:%08x".format(9210713))
        r.save()
    }

    /** Tells this Windows where .NET lies, and once has its own installer enter what programs look for. */
    private fun dotNet(dir: File, wine: Part) {
        val registry = File(dir, "user.reg")
        val at = path(WindowsPart.mono)
        if ("\"RuntimePath\"=\"${at.replace("\\", "\\\\")}\"" !in registry.readText(Charsets.ISO_8859_1)) Registry(registry).set("Software\\Wine\\Mono", "RuntimePath", at).save()
        // Lies in this Windows itself: a new one has to be told again.
        val done = File(dir, "dotnet.txt")
        if (done.takeIf { it.isFile }?.readText() == WindowsPart.mono.name) return
        val env = Runner.environment(dir, wine, driver = null).let { it - "DG_SOCKET" + mapOf("WINEDEBUG" to "err+all", "WINEDLLOVERRIDES" to Runner.withDotNet(it.getValue("WINEDLLOVERRIDES"))) }
        val b = ProcessBuilder(wine.program("wine") + listOf("C:\\windows\\system32\\msiexec.exe", "/i", path(File(WindowsPart.mono, "support/winemono-support.msi")), "/qn")).redirectErrorStream(true).redirectOutput(File(Paths.run, "dotnet.log"))
        b.environment().apply { clear(); putAll(env) }
        val p = b.start()
        val ended = p.waitFor(90, TimeUnit.SECONDS)
        if (!ended) p.destroyForcibly()
        android.util.Log.i("DirectGames", ".NET entered: ${if (ended) p.exitValue().toString() else "no end"}")
        Runner.server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS)
        Runner.server(env, wine, "-w").waitFor(10, TimeUnit.SECONDS)
        // Most games run without it, so it is not tried again and again.
        done.writeText(WindowsPart.mono.name)
    }

    private fun relink(dir: File, wine: Part) {
        for ((folder, builtin) in wine.folders) {
            val d = File(dir, "drive_c/windows/$folder")
            for (o in File(wine.dir, "lib/wine/$builtin").listFiles().orEmpty()) {
                val at = File(d, o.name)
                if (Files.isSymbolicLink(at.toPath())) link(at, o)
            }
        }
    }

    private fun linkTranslator(dir: File, wine: Part, translator: Part) {
        for (name in fex) {
            // Box64EC has no part for 32-bit programs; FEX's is used.
            val from = if (File(translator.dir, "system32/$name.dll").isFile) translator else Components.recommended(PartType.FEX) ?: translator
            link(File(dir, "drive_c/windows/system32/$name.dll"), File(from.dir, "system32/$name.dll"))
            val unix = File(from.dir, "aarch64-unix/$name.so")
            val at = File(wine.dir, "lib/wine/aarch64-unix/$name.so")
            if (unix.isFile) link(at, unix) else at.delete()
        }
    }

    private fun drives(dir: File) {
        val devices = File(dir, "dosdevices").apply { mkdirs() }
        // Wine's own guess for the drives points into other apps' folders.
        devices.listFiles().orEmpty().forEach { it.delete() }
        fun drive(letter: String, to: String) { val f = File(devices, "$letter:"); f.delete(); Os.symlink(to, f.path) }
        drive("c", "../drive_c")
        drive("z", "/")
    }

    /** Before an installer runs: this game gets files of its own, so nothing it changes reaches other games. */
    fun loosen(game: GameEntry) {
        File(game.folder, "wine.txt").let { it.writeText(it.readText().lineSequence().first() + "\nloose") }
        Sharing.loosen(File(game.folder, "windows/drive_c"), Paths.files)
    }

    /** Patterns of Wines that are gone, once no game uses them any more. */
    private fun dropPatterns() {
        val used = Components.list(PartType.WINE).map { it.dir.name } +
            Paths.games.listFiles().orEmpty().mapNotNull { g -> File(g, "wine.txt").takeIf { it.isFile }?.useLines { it.firstOrNull() } }
        for (p in listOf(Paths.template, Paths.shared).flatMap { it.listFiles().orEmpty().asList() }) if (p.isDirectory && p.name !in used) Wipe.folder(p)
    }

    /** The Windows form of an Android path. */
    fun path(f: File) = "Z:" + f.path.replace('/', '\\')
}
