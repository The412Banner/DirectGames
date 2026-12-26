package com.directgames.core

import android.content.Context
import android.os.Environment
import android.system.Os
import java.io.File

/**
 * The drives every game's Windows has besides its own C: (the owner's order, 2026-12-24): D: Downloads,
 * E: internal storage, F: the SD card, G: the game's folder, H: and on whatever else is plugged in.
 */
object Drives {
    class Drive(val letter: Char, val name: String, val folder: File)

    fun of(internal: File?, downloads: File, others: List<Pair<String, File>>, game: File?): List<Drive> = buildList {
        add(Drive('d', "Downloads", downloads))
        internal?.let { add(Drive('e', "Internal storage", it)) }
        val card = others.firstOrNull { it.first != "USB drive" }
        card?.let { add(Drive('f', "SD card", it.second)) }
        game?.let { add(Drive('g', "Game folder", it)) }
        // Z: is taken by Wine.
        others.filter { it !== card }.zip('h'..'y').forEach { (o, letter) -> add(Drive(letter, o.first, o.second)) }
    }

    fun of(context: Context, game: GameEntry): List<Drive> {
        val all = com.directgames.ui.storages(context)
        val internal = all.firstOrNull { it.name == "Internal storage" }?.dir ?: Environment.getExternalStorageDirectory()
        return of(
            internal, Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), all.filter { it.name != "Internal storage" }.map { it.name to it.dir },
            GameNames.folder(File(game.exe)) ?: File(game.exe).parentFile,
        )
    }

    /**
     * [f] as Wine itself names it: on the drive whose folder lies nearest. It does so for the folder a game works in,
     * and mod loaders leave everything out when the game's own path says something else.
     */
    fun path(f: File, drives: List<Drive>): String {
        val d = drives.filter { it.folder.path != "/" && f.path.startsWith(it.folder.path.trimEnd('/') + "/") }.maxByOrNull { it.folder.path.length } ?: return WindowsFolder.path(f)
        return "${d.letter.uppercase()}:" + f.path.removePrefix(d.folder.path.trimEnd('/')).replace('/', '\\')
    }

    /** Links, made anew at every start; they are never followed when a game's Windows is removed (Wipe.kt). */
    fun link(prefix: File, drives: List<Drive>) {
        for (d in drives) File(prefix, "dosdevices/${d.letter}:").let { it.delete(); Os.symlink(d.folder.path, it.path) }
    }
}
