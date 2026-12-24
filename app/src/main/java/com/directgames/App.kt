package com.directgames

import android.app.Application
import com.directgames.core.Paths

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Paths.init(this)
        kotlin.concurrent.thread(name = "tidy", priority = Thread.MIN_PRIORITY) { com.directgames.core.Library.tidy() }
    }
}
