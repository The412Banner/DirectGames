package com.directgames.core

import java.io.File
import java.io.IOException

/**
 * Microsoft's own versions of Windows parts some games insist on. Wine has its own version of nearly
 * all of them, so they are off until a game needs one, and downloaded only then.
 */
/** All are Microsoft's but [DOTNET]: Wine Mono, the free .NET Framework of the Wine project, with XNA inside; [PHYSX], NVIDIA's; and [ICU]. [sha256]: the pack's sum, or for what comes from Microsoft's installers the library that is taken out. */
enum class WindowsPart(val title: String, val id: String, val bytes: Long, val sha256: String) {
    DIRECT3D("DirectX helpers", "direct3d", 31207067L, "149d55436e050bfa3fe8caf650cb97ddb2bc9fa99cd96869bd2bc4977b708fb5"),
    XAUDIO("XAudio and XACT", "xaudio", 2329991L, "2f80fd6242136b543ee2e1c8fb7daa9c0bcd0c318886ca502f84f456c83bbc43"),
    VCRUN2010("Visual C++ 2010", "vcrun2010", 1038731L, "9def7b4b5c31c839d155f05e372e0e9ce4968b57f815c1abf93b7735e7d0ceb7"),
    DIRECTSOUND("DirectSound", "directsound", 434853L, "72f0e880eef1387a55602ac02b07ef26778d23c2f70d931bd2d13e92f8dc99d4"),
    DIRECTSHOW("DirectShow (videos)", "directshow", 2209278L, "aa682b7ee6e5903e4571bfe5a8dc9b05d0a9f05cd860cfdc810f2ddd3745e9b4"),
    DIRECTMUSIC("DirectMusic", "directmusic", 337109L, "eb906732d14766641edfae0b2d722c36f4632de7fa321a5844037115b513b77e"),
    DIRECTPLAY("DirectPlay", "directplay", 429728L, "70eb81449230af66286f5b4d5922dca13057600c35d4cdfe91930e966c2386d9"),
    // Of these only what Wine has nothing for: MFC, the windows of many launchers and some games.
    VCRUN2012("Visual C++ 2012", "vcrun2012", 13741568L, "mfc110"),
    VCRUN2013("Visual C++ 2013", "vcrun2013", 13710880L, "mfc120"),
    VCRUN2022("Visual C++ 2015-2022", "vcrun2022", 39589160L, "mfc140"),
    // Wine's own lacks what goes through a list that several threads use; for the games that do (Halo Infinite). 64-bit only.
    CONCRT("Visual C++ ConcRT", "concrt140", 25635768L, "concrt140"),
    // The version our Wine asks for (dlls/mscoree/metahost.c).
    DOTNET(".NET, XNA", "dotnet", 39590692L, "a16606ef0724202e6a6848ece6e0cbba64d11e2f11aefe744af1d93c6d9f99bb"),
    // NVIDIA's own installer. Older games bring only the part that looks for the rest.
    PHYSX("PhysX", "physx", 27152680L, "26d62c5c347c15cb27c3be92bf10706113511b48b28aecc09f61ee58b3b62778"),
    // The Unicode Consortium's own build of the version Wine's icu.dll, icuuc.dll and icuin.dll lead to; 64-bit, as are the launchers with Qt 6 that need it.
    ICU("ICU", "icu", 9891265L, "307ccbdbfd6ca2059b9277c5f8fc824989a289220e86e4467e664975ebcdee76");

    /** One of Microsoft's own installers: the system folder its files are for, its address and sum. */
    private class Installer(val folder: String, val url: String, val sha256: String)
    private val installers get() = when (this) {
        VCRUN2012 -> listOf(
            Installer("system32", "https://download.microsoft.com/download/1/6/B/16B06F60-3B20-4FF2-B699-5E9B7962F9AE/VSU_4/vcredist_x64.exe", "681be3e5ba9fd3da02c09d7e565adfa078640ed66a0d58583efad2c1e3cc4064"),
            Installer("syswow64", "https://download.microsoft.com/download/1/6/B/16B06F60-3B20-4FF2-B699-5E9B7962F9AE/VSU_4/vcredist_x86.exe", "b924ad8062eaf4e70437c8be50fa612162795ff0839479546ce907ffa8d6e386"))
        VCRUN2013 -> listOf(
            Installer("system32", "https://download.visualstudio.microsoft.com/download/pr/10912041/cee5d6bca2ddbcd039da727bf4acb48a/vcredist_x64.exe", "a4bba7701e355ae29c403431f871a537897c363e215cafe706615e270984f17c"),
            Installer("syswow64", "https://download.visualstudio.microsoft.com/download/pr/10912113/5da66ddebb0ad32ebd4b922fd82e8e25/vcredist_x86.exe", "53b605d1100ab0a88b867447bbf9274b5938125024ba01f5105a9e178a3dcdbd"))
        CONCRT -> listOf(NEWEST)
        VCRUN2022 -> listOf(NEWEST,
            Installer("syswow64", "https://download.visualstudio.microsoft.com/download/pr/ced55bd0-7b56-4221-832d-ba87f2f40e8c/0C09F2611660441084CE0DF425C51C11E147E6447963C3690F97E0B25C55ED64/VC_redist.x86.exe", "0c09f2611660441084ce0df425c51c11e147e6447963c3690f97e0b25c55ed64"))
        else -> emptyList()
    }

    val dir get() = File(Paths.files, "windows-parts/$id")
    val installed get() = File(dir, "ready").isFile

    /** Where the finished pack is kept. */
    private val address get() = if (this == PHYSX) "https://us.download.nvidia.com/Windows/9.21.0713/PhysX_9.21.0713_SystemSoftware.exe" else if (this == DOTNET) "https://github.com/wine-mono/wine-mono/releases/download/$MONO/$MONO-x86.tar.xz" else if (this == ICU) "https://github.com/The412Banner/Nightlies/releases/download/directgames-parts/icu-68.2.tzst" else "$SOURCE/$id.tzst"

    /** File names in one of the two system folders. */
    fun files(folder: String): List<File> = File(dir, folder).listFiles().orEmpty().filter { it.isFile }

    /** The names Wine must take from us instead of its own. */
    fun overrides(): List<String> = (files("system32") + files("syswow64")).map { it.name.lowercase().removeSuffix(".dll") }.distinct()

    fun install(progress: (Float) -> Unit) {
        if (installed) return
        val file = File(Paths.files, "$id.part")
        var done = 0L
        fun once(url: String, sum: String) {
            Components.open(url).use { from -> file.outputStream().use { to ->
                val b = ByteArray(1 shl 16)
                while (true) { val n = from.read(b); if (n < 0) break; to.write(b, 0, n); done += n; progress((done.toFloat() / bytes).coerceAtMost(1f)) }
            } }
            if (Components.sha256(file) != sum) throw IOException("The download is damaged")
        }
        /** A connection may break; the next try begins the file anew. */
        fun get(url: String, sum: String, tries: Int = 3) {
            val before = done
            try { once(url, sum) } catch (e: IOException) {
                android.util.Log.w("DirectGames", "$title: ${e.javaClass.simpleName} ${e.message}")
                if (tries == 1) throw e
                done = before
                Thread.sleep(1500)
                get(url, sum, tries - 1)
            }
        }
        try {
            if (installers.isEmpty()) {
                get(address, sha256)
                Wipe.folder(dir)
                if (this == PHYSX) physX(file) else file.inputStream().use { Archive.unpack(it, dir) }
            } else {
                Wipe.folder(dir)
                for (i in installers) { get(i.url, i.sha256); take(file.readBytes(), sha256, File(dir, i.folder), if (this == CONCRT) 1 else 3) }
            }
            File(dir, "ready").writeText("1")
        } finally { file.delete() }
    }

    /** Every version old games ask for, and what looks for them. What only works on an NVIDIA card stays out. */
    private fun physX(installer: File) {
        dir.mkdirs()
        Seven.unpack(installer.path, "PhysX/files/", "Common/\nEngine/v", dir.path)
        for (f in File(dir, "Common").listFiles().orEmpty()) File(dir, if ("64" in f.name) "system32" else "syswow64").let { it.mkdirs(); if (!f.renameTo(File(it, f.name))) throw IOException("Not enough space") }
        File(dir, "Common").delete()
        // The installer gives this one another name.
        for (v in File(dir, "Engine").listFiles().orEmpty()) File(v, "NxCooking.dll").takeIf { it.isFile }?.renameTo(File(v, "PhysXCooking.dll"))
        if (!File(dir, "syswow64/PhysXLoader.dll").isFile || !File(dir, "Engine/v2.8.1/PhysXCore.dll").isFile) throw IOException("The installer holds something else")
    }

    companion object {
        /** Where its versions lie; one copy for all games. */
        val physX get() = File(PHYSX.dir, "Engine")
        /** A game that brings PhysX's loader but not the rest needs it from Windows. */
        internal fun asksPhysX(there: Set<String>) = listOf("", "64").any { "physxloader$it.dll" in there && "physxcore$it.dll" !in there }

        private val NEWEST = Installer("system32", "https://download.visualstudio.microsoft.com/download/pr/ced55bd0-7b56-4221-832d-ba87f2f40e8c/CC0FF0EB1DC3F5188AE6300FAEF32BF5BEEBA4BDD6E8E445A9184072096B713B/VC_redist.x64.exe", "cc0ff0eb1dc3f5188ae6300faef32bf5beeba4bdd6e8e445a9184072096b713b")

        private const val MONO = "wine-mono-10.4.1"

        /** One copy for all games; each game's Windows is told where it lies. */
        val mono get() = File(DOTNET.dir, MONO)

        /**
         * What a game needs, read from its own files: every helper file that the program, or a .dll
         * beside it, names and that neither the game nor [has] brings. Microsoft's DirectX helpers are
         * taken whenever a game names one, because Wine's own versions draw some games wrongly; and of
         * ICU Wine has only the names, which end a program that needs what is behind them.
         */
        fun needed(exe: File, has: (String) -> Boolean): Set<WindowsPart> {
            // Many games start through a small program that opens the real one deeper inside.
            val programs = listOf(exe) + exe.parentFile?.let { d -> GameFinder.programs(d, 4) }.orEmpty().filter { it != exe }.sortedByDescending { it.length() }.take(5)
            val beside = programs.mapNotNull { it.parentFile }.distinct().flatMap { d -> d.listFiles().orEmpty().filter { it.isFile && it.extension.equals("dll", true) } }
            val there = beside.map { it.name.lowercase() }.toSet()
            val named = (beside.take(120) + programs).associate { it.name.lowercase() to ExeInfo.imports(it) }
            val all = named.values.flatten().toSet()
            // A game may be no .NET program itself but load a helper that is one (Hades, its error reporter).
            // Only one that another file asks for by name: what merely lies there may never be used.
            // Slay the Spire 2 brings a .NET of its own, which loads the game's sts2.dll by Windows' way, and that asks for this one. Its folder
            // for it is not looked into above, and trying again with .NET is only for games that never showed a picture: with Vulkan it shows one.
            val net = ExeInfo.isDotNet(exe) || exe.name.equals("SlayTheSpire2.exe", true) || named.any { (n, i) -> NET in i && n in all }
            return all.filter { it !in there && it != CONCRT_DLL }.mapNotNull { n -> bringing(n)?.takeIf { it != DOTNET && (it == DIRECT3D || it == ICU || !has(n)) } }.toSet() + setOfNotNull(DOTNET.takeIf { net }, PHYSX.takeIf { asksPhysX(there) },
                CONCRT.takeIf { CONCRT_DLL !in there && named.any { (n, i) -> CONCRT_DLL in i } && programs.any { ExeInfo.is64Bit(it) == true && walks(it) } })
        }

        private const val CONCRT_DLL = "concrt140.dll"

        /** Whether [exe] goes through such a list: it then names the function for it. */
        internal fun walks(exe: File): Boolean = walkers.getOrPut("${exe.path} ${exe.length()} ${exe.lastModified()}") { reads(exe) }
        /** Read once: a large program takes a moment, and a start asks several times. */
        private val walkers = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        private fun reads(exe: File): Boolean = runCatching {
            val name = "_Concurrent_queue_iterator_base_v4@".toByteArray()
            exe.inputStream().use { s ->
                val b = ByteArray(1 shl 20); var kept = 0
                while (true) {
                    val n = s.read(b, kept, b.size - kept); if (n < 0) break
                    val end = kept + n
                    var i = 0
                    while (i <= end - name.size) { if (b[i] == name[0] && name.indices.all { b[i + it] == name[it] }) return true; i++ }
                    kept = minOf(end, name.size - 1); System.arraycopy(b, end - kept, b, 0, kept)
                }
                false
            }
        }.getOrDefault(false)

        /** A fixed state of the list, so that the checks above always match. */
        private const val SOURCE = "https://raw.githubusercontent.com/The412Banner/Bannerlator/2f5a352f7cb95f92ddb09180680c92b59c2ab5a8/app/src/main/assets/wincomponents"

        /** From one of Microsoft's installers: the libraries whose names are [name], with a "u" or in English. */
        internal fun take(installer: ByteArray, name: String, to: File, least: Int = 3) {
            // "mfc140u.dll_amd64" in new ones, "F_CENTRAL_mfc120u_x64" in older ones.
            val wanted = Regex("(?:F_CENTRAL_)?($name(?:u|enu)?)(?:\\.dll)?_(?:amd64|x64|x86)")
            var found = 0
            for (at in Cabinet.find(installer)) for (inner in Cabinet.read(installer, at) { _, head -> head.startsWith("MSCF") }.values) {
                for ((n, data) in Cabinet.read(inner) { n, _ -> wanted.matches(n) }) wanted.matchEntire(n)?.let { m -> to.mkdirs(); File(to, m.groupValues[1] + ".dll").writeBytes(data); found++ }
            }
            if (found < least) throw IOException("The installer holds something else")
        }

        /** What Wine says when a program needs ICU and only the names are there. */
        internal val noIcu = Regex(""""icu(?:uc|in)?\.dll" failed to initialize""")

        /** What every .NET library needs first. */
        private const val NET = "mscoree.dll"

        /** The part that brings a missing file, if one of ours does. */
        fun bringing(dll: String): WindowsPart? {
            val n = dll.lowercase()
            return when {
                n.startsWith("d3dx") || n.startsWith("d3dcompiler") || n.startsWith("d3dcsx") -> DIRECT3D
                n.startsWith("xaudio") || n.startsWith("x3daudio") || n.startsWith("xactengine") || n.startsWith("xapofx") -> XAUDIO
                n in setOf("msvcp100.dll", "msvcr100.dll", "vcomp100.dll", "atl100.dll") -> VCRUN2010
                n in setOf("mfc110.dll", "mfc110u.dll") -> VCRUN2012
                n in setOf("mfc120.dll", "mfc120u.dll") -> VCRUN2013
                n in setOf("mfc140.dll", "mfc140u.dll") -> VCRUN2022
                n == CONCRT_DLL -> CONCRT
                n.startsWith("dpl") || n.startsWith("dpn") -> DIRECTPLAY
                n.startsWith("physxloader") -> PHYSX
                n in setOf("icu.dll", "icuuc.dll", "icuin.dll") -> ICU
                n == NET -> DOTNET
                n.startsWith("dm") || n == "dswave.dll" -> DIRECTMUSIC
                else -> null
            }
        }
    }
}
