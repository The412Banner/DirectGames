package com.directgames.core

import java.io.File
import java.io.IOException

/**
 * Microsoft's own versions of Windows parts some games insist on. Wine has its own version of nearly
 * all of them, so they are off until a game needs one, and downloaded only then.
 */
enum class WindowsPart(val title: String, val id: String, val bytes: Long, val sha256: String) {
    DIRECT3D("DirectX helpers", "direct3d", 31207067L, "149d55436e050bfa3fe8caf650cb97ddb2bc9fa99cd96869bd2bc4977b708fb5"),
    XAUDIO("XAudio and XACT", "xaudio", 2329991L, "2f80fd6242136b543ee2e1c8fb7daa9c0bcd0c318886ca502f84f456c83bbc43"),
    VCRUN2010("Visual C++ 2010", "vcrun2010", 1038731L, "9def7b4b5c31c839d155f05e372e0e9ce4968b57f815c1abf93b7735e7d0ceb7"),
    DIRECTSOUND("DirectSound", "directsound", 434853L, "72f0e880eef1387a55602ac02b07ef26778d23c2f70d931bd2d13e92f8dc99d4"),
    DIRECTSHOW("DirectShow (videos)", "directshow", 2209278L, "aa682b7ee6e5903e4571bfe5a8dc9b05d0a9f05cd860cfdc810f2ddd3745e9b4"),
    DIRECTMUSIC("DirectMusic", "directmusic", 337109L, "eb906732d14766641edfae0b2d722c36f4632de7fa321a5844037115b513b77e"),
    DIRECTPLAY("DirectPlay", "directplay", 429728L, "70eb81449230af66286f5b4d5922dca13057600c35d4cdfe91930e966c2386d9");

    val dir get() = File(Paths.files, "windows-parts/$id")
    val installed get() = File(dir, "ready").isFile

    /** File names in one of the two system folders. */
    fun files(folder: String): List<File> = File(dir, folder).listFiles().orEmpty().filter { it.isFile }

    /** The names Wine must take from us instead of its own. */
    fun overrides(): List<String> = (files("system32") + files("syswow64")).map { it.name.lowercase().removeSuffix(".dll") }.distinct()

    fun install(progress: (Float) -> Unit) {
        if (installed) return
        val file = File(Paths.files, "$id.part")
        try {
            Components.open("$SOURCE/$id.tzst").use { from -> file.outputStream().use { to ->
                val b = ByteArray(1 shl 16)
                var done = 0L
                while (true) { val n = from.read(b); if (n < 0) break; to.write(b, 0, n); done += n; progress(done.toFloat() / bytes) }
            } }
            if (Components.sha256(file) != sha256) throw IOException("The download is damaged")
            dir.deleteRecursively()
            file.inputStream().use { Archive.unpack(it, dir) }
            File(dir, "ready").writeText("1")
        } finally { file.delete() }
    }

    companion object {
        /**
         * What a game needs, read from its own files: every helper file that the program, or a .dll
         * beside it, names and that neither the game nor [has] brings. Microsoft's DirectX helpers are
         * taken whenever a game names one, because Wine's own versions draw some games wrongly.
         */
        fun needed(exe: File, has: (String) -> Boolean): Set<WindowsPart> {
            // Many games start through a small program that opens the real one deeper inside.
            val programs = listOf(exe) + exe.parentFile?.let { d -> GameFinder.programs(d, 4) }.orEmpty().filter { it != exe }.sortedByDescending { it.length() }.take(5)
            val beside = programs.mapNotNull { it.parentFile }.distinct().flatMap { d -> d.listFiles().orEmpty().filter { it.isFile && it.extension.equals("dll", true) } }
            val there = beside.map { it.name.lowercase() }.toSet()
            return (beside.take(120) + programs).flatMap { ExeInfo.imports(it) }.toSet().filter { it !in there }
                .mapNotNull { n -> bringing(n)?.takeIf { it == DIRECT3D || !has(n) } }.toSet()
        }

        /** A fixed state of the list, so that the checks above always match. */
        private const val SOURCE = "https://raw.githubusercontent.com/The412Banner/Bannerlator/2f5a352f7cb95f92ddb09180680c92b59c2ab5a8/app/src/main/assets/wincomponents"

        /** The part that brings a missing file, if one of ours does. */
        fun bringing(dll: String): WindowsPart? {
            val n = dll.lowercase()
            return when {
                n.startsWith("d3dx") || n.startsWith("d3dcompiler") || n.startsWith("d3dcsx") -> DIRECT3D
                n.startsWith("xaudio") || n.startsWith("x3daudio") || n.startsWith("xactengine") || n.startsWith("xapofx") -> XAUDIO
                n in setOf("msvcp100.dll", "msvcr100.dll", "vcomp100.dll", "atl100.dll") -> VCRUN2010
                n.startsWith("dpl") || n.startsWith("dpn") -> DIRECTPLAY
                n.startsWith("dm") || n == "dswave.dll" -> DIRECTMUSIC
                else -> null
            }
        }
    }
}
