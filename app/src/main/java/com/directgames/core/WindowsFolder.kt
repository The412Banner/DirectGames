package com.directgames.core

import android.system.Os
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** A game's own Windows folder. Wine's files are linked into it, so it stays small. */
object WindowsFolder {
    private val directX = listOf("d3d8.dll", "d3d9.dll", "d3d10core.dll", "d3d11.dll", "dxgi.dll", "d3d12.dll", "d3d12core.dll")
    /** Our Direct controller stands in for these. */
    val pads = listOf("xinput1_1.dll", "xinput1_2.dll", "xinput1_3.dll", "xinput1_4.dll", "xinput9_1_0.dll", "xinputuap.dll", "dinput.dll", "dinput8.dll")
    private val fex = listOf("libarm64ecfex", "libwow64fex")

    /** Goes up when our video part has to be set up again. */
    private const val VIDEO = "video1"

    private fun template(wine: Part) = File(Paths.template, wine.dir.name)

    /** Makes the pattern all folders are copied from: Wine sets one up, then its copies become links. */
    fun makeTemplate(wine: Part, translator: Part) {
        val dir = template(wine)
        // Another build of the same Wine needs a new pattern.
        val mark = wine.dir.name + " " + File(wine.dir, "lib/wine/aarch64-unix/ntdll.so").length() + " " + File(wine.dir, "lib/wine/aarch64-unix/win32u.so").length() + " " + VIDEO
        if (File(dir, "ready").takeIf { it.isFile }?.readText() == mark) return
        Wipe.folder(dir)
        val windows = File(dir, "drive_c/windows")
        File(windows, "system32").mkdirs()
        linkTranslator(dir, wine, translator)
        val env = Runner.environment(dir, wine, driver = null)
        val log = File(Paths.run.apply { mkdirs() }, "template.log")
        val boot = ProcessBuilder(File(wine.dir, "bin/wine").path, "wineboot", "-i").redirectErrorStream(true).redirectOutput(log)
        boot.environment().apply { clear(); putAll(env) }
        val p = boot.start()
        if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroyForcibly(); throw java.io.IOException("Wine did not start") }
        Runner.server(env, wine, "-w").waitFor(30, TimeUnit.SECONDS)
        if (!File(dir, "system.reg").isFile) throw java.io.IOException("Wine did not start")
        // Wine makes drives into the phone's storage by itself; the pattern keeps none.
        File(dir, "dosdevices").listFiles().orEmpty().filter { it.name != "c:" }.forEach { it.delete() }
        share(File(windows, "system32"), File(wine.dir, "lib/wine/aarch64-windows"))
        share(File(windows, "syswow64"), File(wine.dir, "lib/wine/i386-windows"))
        for (d in listOf("system32", "syswow64")) share(File(windows, d), File(wine.dir, "share/wine/nls"))
        // Wine compares this with its own files and would set the folder up again after every update.
        File(dir, ".update-timestamp").writeText("disable\n")
        File(dir, "user.reg").appendText(
            "\n[Software\\\\Wine\\\\Drivers]\n\"Graphics\"=\"direct\"\n\"Audio\"=\"directaudio\"\n" +
                READ_VIDEOS + "\n[Software\\\\Wine\\\\WineDbg]\n\"ShowCrashDialog\"=dword:00000000\n"
        )
        File(dir, "ready").writeText(mark)
    }

    private fun share(copies: File, originals: File) {
        for (f in copies.listFiles().orEmpty()) {
            val o = File(originals, f.name)
            if (f.isFile && o.isFile && !Files.isSymbolicLink(f.toPath()) && f.length() == o.length() && same(f, o)) link(f, o)
        }
    }

    /** Fills [into] as far as the stream goes. */
    private fun java.io.InputStream.readFully(into: ByteArray): Int {
        var at = 0
        while (at < into.size) { val n = read(into, at, into.size - at); if (n < 0) break; at += n }
        return at
    }

    private fun same(a: File, b: File): Boolean = a.inputStream().use { x ->
        b.inputStream().use { y ->
            val p = ByteArray(1 shl 16)
            val q = ByteArray(1 shl 16)
            var equal = true
            var n = 1
            while (equal && n > 0) {
                n = x.readFully(p)
                equal = n == y.readFully(q) && (0 until n).all { p[it] == q[it] }
            }
            equal
        }
    }

    private fun link(at: File, to: File) {
        at.delete()
        Os.symlink(to.path, at.path)
    }

    /** Brings [game]'s folder in line with its chosen parts, creating it when needed. */
    fun prepare(game: GameEntry, wine: Part, translator: Part, dxvk: Part?, vkd3d: Part?, windowsParts: Set<WindowsPart>): File {
        makeTemplate(wine, translator)
        val dir = File(game.folder, "windows")
        val usedWine = File(game.folder, "wine.txt")
        if (!File(dir, "system.reg").isFile) {
            Wipe.folder(dir)
            copy(template(wine), dir)
            File(game.folder, "video.txt").writeText(VIDEO)
        } else if (usedWine.takeIf { it.isFile }?.readText() != wine.dir.name) {
            // Another Wine: its files are linked in, the game's own files and saves stay.
            relink(dir, wine)
        }
        usedWine.writeText(wine.dir.name)
        for ((folder, builtin) in listOf("system32" to "aarch64-windows", "syswow64" to "i386-windows")) {
            val d = File(dir, "drive_c/windows/$folder")
            for (name in directX) {
                val part = if (name.startsWith("d3d12")) vkd3d else dxvk
                val from = part?.let { File(it.dir, "$folder/$name") }?.takeIf { it.isFile } ?: File(wine.dir, "lib/wine/$builtin/$name")
                val at = File(d, name)
                if (from.isFile) link(at, from) else at.delete()
            }
            // Helper files many games expect to find; a game's own copy beside its .exe still comes first.
            for (f in File(Paths.files, "extras/$folder").listFiles().orEmpty()) File(d, f.name).let { if (!it.isFile || Files.isSymbolicLink(it.toPath())) link(it, f) }
            // Microsoft's own parts, where this game has them switched on; Wine's own otherwise.
            for (p in WindowsPart.entries.filter { it.installed }) for (f in p.files(folder)) {
                val own = File(wine.dir, "lib/wine/$builtin/${f.name}")
                if (p in windowsParts) link(File(d, f.name), f) else if (own.isFile) link(File(d, f.name), own) else File(d, f.name).delete()
            }
            for (name in pads) File(Paths.files, "pads/$folder/$name").takeIf { it.isFile }?.let { link(File(d, name), it) }
            // It passes keyboard and mouse on to Wine's own DirectInput, under these names.
            for (name in listOf("dinput", "dinput8")) File(wine.dir, "lib/wine/$builtin/$name.dll").takeIf { it.isFile }?.let { own ->
                val at = File(d, "bannerin_wine_$name.dll")
                if (at.length() != own.length()) own.copyTo(at, overwrite = true)
            }
        }
        linkTranslator(dir, wine, translator)
        drives(dir)
        // Without these Wine offers games 60 Hz only. (The first name is misleading: "Y" switches it off.)
        val registry = File(dir, "user.reg")
        if ("EmulateModeset" !in registry.readText()) registry.appendText("\n[Software\\\\Wine\\\\X11 Driver]\n\"EmulateModelist\"=\"Y\"\n\"EmulateModeset\"=\"N\"\n")
        videos(game, dir, wine)
        return dir
    }

    /** Has Wine read video files itself (with FFmpeg), instead of with GStreamer, which is not here. */
    private const val READ_VIDEOS = "\n[Software\\\\Wine\\\\MediaFoundation]\n\"DisableGstByteStreamHandler\"=dword:00000001\n"

    /** Games set up before our video part came get it now; this takes a few seconds, once. */
    private fun videos(game: GameEntry, dir: File, wine: Part) {
        val done = File(game.folder, "video.txt")
        if (done.takeIf { it.isFile }?.readText() == VIDEO) return
        val registry = File(dir, "user.reg")
        if ("DisableGstByteStreamHandler" !in registry.readText()) registry.appendText(READ_VIDEOS)
        val env = Runner.environment(dir, wine, driver = null) - "DG_SOCKET" + ("WINEDEBUG" to "-all")
        for ((folder, builtin) in listOf("system32" to "aarch64-windows", "syswow64" to "i386-windows")) {
            val dll = File(wine.dir, "lib/wine/$builtin/winegstreamer.dll")
            if (!dll.isFile) return
            link(File(dir, "drive_c/windows/$folder/winegstreamer.dll"), dll)
            val b = ProcessBuilder(File(wine.dir, "bin/wine").path, "C:\\windows\\$folder\\regsvr32.exe", "/s", "winegstreamer.dll").redirectErrorStream(true).redirectOutput(File(Paths.run, "video.log"))
            b.environment().apply { clear(); putAll(env) }
            val p = b.start()
            if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        Runner.server(env, wine, "-k").waitFor(5, TimeUnit.SECONDS)
        Runner.server(env, wine, "-w").waitFor(10, TimeUnit.SECONDS)
        done.writeText(VIDEO)
    }

    private fun relink(dir: File, wine: Part) {
        for ((folder, builtin) in listOf("system32" to "aarch64-windows", "syswow64" to "i386-windows")) {
            val d = File(dir, "drive_c/windows/$folder")
            for (o in File(wine.dir, "lib/wine/$builtin").listFiles().orEmpty()) {
                val at = File(d, o.name)
                if (Files.isSymbolicLink(at.toPath())) link(at, o)
            }
        }
    }

    private fun linkTranslator(dir: File, wine: Part, translator: Part) {
        for (name in fex) {
            link(File(dir, "drive_c/windows/system32/$name.dll"), File(translator.dir, "system32/$name.dll"))
            val unix = File(translator.dir, "aarch64-unix/$name.so")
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

    private fun copy(from: File, to: File) {
        to.mkdirs()
        for (f in from.listFiles().orEmpty()) {
            val t = File(to, f.name)
            when {
                Files.isSymbolicLink(f.toPath()) -> Os.symlink(Os.readlink(f.path), t.path)
                f.isDirectory -> copy(f, t)
                f.name != "ready" -> f.copyTo(t)
            }
        }
    }

    /** The Windows form of an Android path. */
    fun path(f: File) = "Z:" + f.path.replace('/', '\\')
}
