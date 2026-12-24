package com.directgames.play

import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController

/** The whole display for this window: Android's bars only show for a moment after a swipe from the edge. */
fun Window.whole() {
    decorView.windowInsetsController?.apply {
        systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsets.Type.systemBars())
    }
}
