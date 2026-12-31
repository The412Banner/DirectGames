package com.directgames

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.directgames.core.HomeScreen
import com.directgames.core.Settings
import com.directgames.play.whole
import com.directgames.ui.AppTheme
import com.directgames.ui.Home
import com.directgames.ui.PAGES

class MainActivity : ComponentActivity() {
    /** The chosen page: games, stores, ports, saves, settings. */
    val page = mutableIntStateOf(0)
    /** Goes up every time the app comes back, so that lists are read again. */
    val visits = mutableIntStateOf(0)

    /** The open tab inside a page, moved with L2 and R2. */
    val turn = mutableIntStateOf(0)

    /** Goes up with Y: the next filter of the library. */
    val cycle = mutableIntStateOf(0)

    /** The game (and its name) whose sign on the home screen was tapped, until it is started. */
    val asked = mutableStateOf<Pair<String, String>?>(null)

    /** Opened again from the recent apps, the same wish comes along once more; it was for then. */
    private fun wish(i: Intent) { if (i.action == HomeScreen.PLAY && i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) i.getStringExtra("game")?.let { asked.value = it to i.getStringExtra("name").orEmpty() } }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); wish(i) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // A game is open: it comes back as it was, rather than being ended for another one.
        if (!isTaskRoot && intent.action == HomeScreen.PLAY) { finish(); return }
        if (state == null) wish(intent)
        // Opened once by an installer and now by its icon: Android would lay a second one over the open game.
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) { finish(); return }
        enableEdgeToEdge()
        turn()
        setContent { AppTheme { Home(this) } }
    }

    /** Turns the pages the way the user wants them. */
    fun turn() {
        requestedOrientation = when (Settings.orientation) { "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    override fun onResume() {
        super.onResume()
        com.directgames.core.Settings.reload()
        visits.intValue++
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) window.whole()
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_BUTTON_L1 -> page.intValue = (page.intValue + PAGES - 1) % PAGES
            KeyEvent.KEYCODE_BUTTON_R1 -> page.intValue = (page.intValue + 1) % PAGES
            KeyEvent.KEYCODE_BUTTON_Y -> cycle.intValue++
            KeyEvent.KEYCODE_BUTTON_L2 -> turn.intValue--
            KeyEvent.KEYCODE_BUTTON_R2 -> turn.intValue++
            else -> return super.onKeyDown(code, e)
        }
        return true
    }
}
