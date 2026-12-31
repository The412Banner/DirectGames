package com.directgames.core

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Icon
import com.directgames.MainActivity
import com.directgames.R

/** A game's own sign on the phone's home screen. It opens the app, which starts the game as its Play button does. */
object HomeScreen {
    const val PLAY = "com.directgames.PLAY"

    private fun manager(c: Context) = c.getSystemService(ShortcutManager::class.java)
    /** Some home screens take none. */
    fun takes(c: Context) = runCatching { manager(c)?.isRequestPinShortcutSupported == true }.getOrDefault(false)

    fun intent(c: Context, g: GameEntry): Intent = Intent(c, MainActivity::class.java).setAction(PLAY).putExtra("game", g.id).putExtra("name", g.name)

    /** Android asks the user where to put it. Reads a picture: off the main thread. */
    fun add(c: Context, g: GameEntry) = runCatching {
        val name = g.name.ifBlank { "DirectGames" }
        manager(c)!!.requestPinShortcut(ShortcutInfo.Builder(c, "game-${g.id}").setShortLabel(name).setLongLabel(name).setIcon(icon(c, g)).setIntent(intent(c, g)).build(), null)
    }.getOrDefault(false)

    private fun icon(c: Context, g: GameEntry): Icon = g.picture()?.let(::read)?.let { Icon.createWithAdaptiveBitmap(square(it)) } ?: Icon.createWithResource(c, R.mipmap.icon)

    private fun read(f: java.io.File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var step = 1
        while (minOf(o.outWidth, o.outHeight) / (step * 2) >= SIZE) step *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = step })
    }

    private const val SIZE = 432

    /** A cover fills it, cut to its middle. A small sign stays whole: the outer sixth is the home screen's to cut off. */
    internal fun square(from: Bitmap): Bitmap {
        val to = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val whole = from.width == from.height
        val side = minOf(from.width, from.height)
        val edge = if (whole) SIZE / 5 else 0
        Canvas(to).apply {
            drawColor(Color.rgb(0x15, 0x1C, 0x2E))
            drawBitmap(from, Rect((from.width - side) / 2, (from.height - side) / 2, (from.width + side) / 2, (from.height + side) / 2), Rect(edge, edge, SIZE - edge, SIZE - edge), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return to
    }
}
