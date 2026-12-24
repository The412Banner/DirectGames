package com.directgames

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableIntStateOf
import com.directgames.core.Settings
import com.directgames.ui.AppTheme
import com.directgames.ui.Home

class MainActivity : ComponentActivity() {
    /** The chosen page: games, stores, saves, settings. */
    val page = mutableIntStateOf(0)
    /** Goes up every time the app comes back, so that lists are read again. */
    val visits = mutableIntStateOf(0)

    /** The open tab inside a page, moved with L2 and R2. */
    val turn = mutableIntStateOf(0)

    /** Goes up with Y: the next filter of the library. */
    val cycle = mutableIntStateOf(0)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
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
        visits.intValue++
        // Back from a sideways game: have Android place its buttons anew.
        window.decorView.postDelayed({ window.attributes = window.attributes; window.decorView.requestApplyInsets() }, 300)
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_BUTTON_L1 -> page.intValue = (page.intValue + 3) % 4
            KeyEvent.KEYCODE_BUTTON_R1 -> page.intValue = (page.intValue + 1) % 4
            KeyEvent.KEYCODE_BUTTON_Y -> cycle.intValue++
            KeyEvent.KEYCODE_BUTTON_L2 -> turn.intValue--
            KeyEvent.KEYCODE_BUTTON_R2 -> turn.intValue++
            else -> return super.onKeyDown(code, e)
        }
        return true
    }
}
