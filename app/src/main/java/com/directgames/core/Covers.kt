package com.directgames.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/** A game's pictures: its own icon at once, a cover from Steam's public store search if there is one. */
object Covers {
    fun make(game: GameEntry, exe: File) {
        Paths.covers.mkdirs()
        ExeInfo.read(exe)?.icon?.let { icon ->
            BitmapFactory.decodeByteArray(icon, 0, icon.size)?.let { b -> game.icon.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        runCatching { fetch(game) }
    }

    private fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun fetch(game: GameEntry) {
        val term = URLEncoder.encode(game.name, "UTF-8")
        val found = JSONObject(Components.open("https://store.steampowered.com/api/storesearch/?term=$term&l=english&cc=US").use { it.reader().readText() }).getJSONArray("items")
        val want = key(game.name)
        // Only a real match: a wrong cover is worse than the icon.
        val id = (0 until found.length()).map { found.getJSONObject(it) }.firstOrNull { key(it.getString("name")) == want }
            ?: (0 until found.length()).map { found.getJSONObject(it) }.firstOrNull { val k = key(it.getString("name")); k.startsWith(want) || want.startsWith(k) }
            ?: return
        val base = "https://shared.steamstatic.com/store_item_assets/steam/apps/${id.getInt("id")}"
        save("$base/library_600x900.jpg", game.cover)
        runCatching { save("$base/library_hero.jpg", game.art) }
    }

    private fun save(url: String, to: File) {
        val data = Components.open(url).use { it.readBytes() }
        BitmapFactory.decodeByteArray(data, 0, data.size) ?: return
        to.writeBytes(data)
    }
}
