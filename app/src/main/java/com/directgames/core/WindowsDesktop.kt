package com.directgames.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What the desktop of a game's Windows needs beyond a game: file types, dark colours, the
 * wallpaper, a Start menu and icons, the way Bannerlator sets its containers up.
 */
object WindowsDesktop {
    /** 2: the shortcuts of 1 could not be read. */
    private const val VERSION = "2"
    private const val SYSTEM = "C:\\windows\\system32\\"

    /** Colours by Windows' names (Bannerlator's dark theme). */
    private val dark = mapOf(
        "ActiveBorder" to "48 48 48", "ActiveTitle" to "33 33 33", "Background" to "2 119 189", "ButtonAlternateFace" to "33 33 33", "ButtonDkShadow" to "0 0 0",
        "ButtonFace" to "33 33 33", "ButtonHilight" to "48 48 48", "ButtonLight" to "48 48 48", "ButtonShadow" to "0 0 0", "ButtonText" to "255 255 255",
        "GradientActiveTitle" to "33 33 33", "GradientInactiveTitle" to "33 33 33", "GrayText" to "117 117 117", "Hilight" to "2 136 209", "HilightText" to "255 255 255",
        "HotTrackingColor" to "2 136 209", "InactiveBorder" to "48 48 48", "InactiveTitle" to "33 33 33", "InactiveTitleText" to "117 117 117", "InfoText" to "255 255 255",
        "InfoWindow" to "43 43 43", "Menu" to "33 33 33", "MenuBar" to "48 48 48", "MenuHilight" to "2 136 209", "MenuText" to "255 255 255", "Scrollbar" to "48 48 48",
        "TitleText" to "255 255 255", "Window" to "48 48 48", "WindowFrame" to "0 0 0", "WindowText" to "255 255 255",
    )

    private val menu = mapOf(
        "Programs" to mapOf("Notepad" to "C:\\windows\\notepad.exe", "Wordpad" to "C:\\Program Files\\Windows NT\\Accessories\\wordpad.exe"),
        "System Tools" to mapOf(
            "Computer" to COMPUTER, "Task Manager" to SYSTEM + "taskmgr.exe", "Registry Editor" to "C:\\windows\\regedit.exe",
            "Command Prompt" to SYSTEM + "cmd.exe", "Wine Configuration" to SYSTEM + "winecfg.exe",
        ),
    )
    private const val COMPUTER = "C:\\windows\\wfm.exe"

    /** The programs of the Start menu, by name. */
    val tools: Map<String, String> = menu.values.flatMap { it.entries }.sortedBy { it.key }.associate { it.key to it.value }

    /** The file manager and what it needs: one copy for all games. */
    fun bring(prefix: File, files: File) {
        val windows = File(prefix, "drive_c/windows")
        for (f in files.listFiles().orEmpty()) File(windows, f.name).let { if (!it.isFile || java.nio.file.Files.isSymbolicLink(it.toPath())) Sharing.link(it, f) }
    }

    /**
     * Sets [prefix] up, once: what the user changes there later stays. [game] is the game's program
     * as Windows sees it, with its [name]; [files] holds the file manager; [drives] get icons by name.
     */
    fun prepare(prefix: File, files: File, name: String, game: String?, drives: List<Pair<String, String>> = emptyList()) {
        val windows = File(prefix, "drive_c/windows")
        bring(prefix, files)
        val desktop = File(prefix, "drive_c/users/Public/Desktop").apply { mkdirs() }
        if (game != null) File(desktop, plain(name) + ".lnk").writeBytes(link(game, game.substringBeforeLast('\\')))

        // The card of the last time may be another one now.
        val icons = File(prefix, "drives.txt")
        for (old in icons.takeIf { it.isFile }?.readLines().orEmpty()) File(desktop, old).delete()
        val now = drives.map { (title, drive) -> plain("$title (${drive.take(1)})") + ".lnk" to drive }
        for ((file, drive) in now) File(desktop, file).writeBytes(link(COMPUTER, arguments = drive, icon = SYSTEM + "shell32.dll", number = 8))
        icons.writeText(now.joinToString("\n") { it.first })

        val done = File(prefix, "desktop.txt")
        if (done.takeIf { it.isFile }?.readText() == VERSION) return
        if (!done.isFile) settings(prefix, windows)
        val start = File(prefix, "drive_c/ProgramData/Microsoft/Windows/Start Menu")
        for ((folder, items) in menu) for ((title, target) in items) File(start, "$folder/$title.lnk").apply { parentFile!!.mkdirs() }.writeBytes(link(target))
        File(desktop, "Computer.lnk").writeBytes(link(COMPUTER))
        done.writeText(VERSION)
    }

    private fun settings(prefix: File, windows: File) {
        Registry(File(prefix, "system.reg")).set("Software\\Classes\\.exe", null, "exefile").set("Software\\Classes\\.txt", null, "txtfile").save()
        File(windows, "directgames.bmp").writeBytes(twoColours(0x01579b, 0x0277bd))
        Registry(File(prefix, "user.reg")).apply {
            for ((k, v) in dark) set("Control Panel\\Colors", k, v)
            // Wine draws its own wallpaper in place of one in exactly these two blues.
            set("Control Panel\\Desktop", "Wallpaper", "C:\\windows\\directgames.bmp")
        }.save()
    }

    /** A name Windows takes for a file. */
    private fun plain(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim(' ', '.').ifEmpty { "Game" }

    /** A picture whose upper half has one colour and whose lower half the other, 1280x720 in 115 KB. */
    private fun twoColours(top: Int, bottom: Int): ByteArray {
        val (w, h) = 1280 to 720
        val row = w / 8
        val b = ByteBuffer.allocate(62 + row * h).order(ByteOrder.LITTLE_ENDIAN)
        b.put('B'.code.toByte()).put('M'.code.toByte()).putInt(62 + row * h).putInt(0).putInt(62)
        b.putInt(40).putInt(w).putInt(h).putShort(1).putShort(1).putInt(0).putInt(row * h).putInt(0).putInt(0).putInt(2).putInt(2)
        b.putInt(top).putInt(bottom)
        // Bitmaps begin with the lowest line.
        repeat(row * (h / 2)) { b.put(-1) }
        return b.array()
    }

    private fun id(text: String): ByteArray {
        val p = text.split('-')
        val b = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(p[0].toLong(16).toInt()).putShort(p[1].toInt(16).toShort()).putShort(p[2].toInt(16).toShort())
        for (x in (p[3] + p[4]).chunked(2)) b.put(x.toInt(16).toByte())
        return b.array()
    }

    /** A Windows shortcut (.lnk) to [target], which begins with a drive letter; its icon is picture [number] in [icon]. */
    fun link(target: String, folder: String = "", arguments: String = "", icon: String = target, number: Int = 0): ByteArray {
        fun item(vararg parts: ByteArray): ByteArray {
            val n = parts.sumOf { it.size } + 2
            return byteArrayOf(n.toByte(), (n shr 8).toByte()) + parts.fold(ByteArray(0)) { a, x -> a + x }
        }
        // Names in the list of folders are in the old Windows code page.
        val ansi = charset("windows-1252")
        val list = item(byteArrayOf(0x1f, 0x50), id("20d04fe0-3aea-1069-a2d8-08002b30309d")) +
            item(byteArrayOf(0x2f), target.take(3).toByteArray(ansi), ByteArray(22)) +
            item(byteArrayOf(0x32), ByteArray(11), target.drop(3).toByteArray(ansi), ByteArray(1))
        val out = ByteArrayOutputStream()
        // It has a list of folders, an icon, text in UTF-16 and maybe a folder to start in.
        val flags = 0x01 or 0x40 or 0x80 or 0x100 or (if (folder.isEmpty()) 0 else 0x10) or (if (arguments.isEmpty()) 0 else 0x20)
        out.write(ByteBuffer.allocate(76).order(ByteOrder.LITTLE_ENDIAN).putInt(76).put(id("00021401-0000-0000-c000-000000000046")).putInt(flags).putInt(0x20).put(ByteArray(24)).putInt(0).putInt(number).putInt(1).array())
        // Unlike its items the list does not count the two bytes of its own length.
        out.write(list.size + 2 and 255); out.write(list.size + 2 shr 8); out.write(list + ByteArray(2))
        for (t in listOf(folder, arguments, icon)) if (t.isNotEmpty()) { out.write(t.length and 255); out.write(t.length shr 8); out.write(t.toByteArray(Charsets.UTF_16LE)) }
        return out.toByteArray()
    }
}
