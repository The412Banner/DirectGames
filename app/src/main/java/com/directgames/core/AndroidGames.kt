package com.directgames.core

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File

/** Games that are ordinary Android apps. They only stand in the library; Android runs them. */
object AndroidGames {
    data class App(val id: String, val name: String, val game: Boolean)

    /** Everything that can be opened, by name. */
    fun all(context: Context): List<App> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo }.filter { it.packageName != context.packageName }.distinctBy { it.packageName }
            .map { App(it.packageName, it.applicationInfo.loadLabel(pm).toString().trim(), isGame(it.applicationInfo)) }
            .sortedBy { it.name.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun isGame(a: ApplicationInfo) = a.category == ApplicationInfo.CATEGORY_GAME || a.flags and ApplicationInfo.FLAG_IS_GAME != 0

    fun icon(context: Context, id: String, size: Int): Bitmap? = runCatching {
        val d = context.packageManager.getApplicationIcon(id)
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, size, size); d.draw(Canvas(it)) }
    }.getOrNull()

    /** Puts [app] into the library with its own icon; the art finder looks for the rest by name. */
    fun add(context: Context, app: App) {
        val game = Library.add(app)
        Paths.covers.mkdirs()
        if (!game.icon.isFile) icon(context, app.id, 256)?.let { b -> game.icon.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    /** Opens it. False: it is no longer there. */
    fun open(context: Context, game: GameEntry): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(game.app ?: return false) ?: return false
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Library.change(game.id) { it.copy(lastPlayed = System.currentTimeMillis()) }
            true
        } catch (e: ActivityNotFoundException) { false }
    }
}
