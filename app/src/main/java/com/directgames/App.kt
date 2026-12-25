package com.directgames

import android.app.Application
import android.content.res.Configuration
import com.directgames.core.Paths
import com.directgames.core.Words

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Paths.init(this)
        Words.load(this)
        kotlin.concurrent.thread(name = "tidy", priority = Thread.MIN_PRIORITY) { com.directgames.core.Library.tidy() }
    }

    /** The phone may be set to another language meanwhile. */
    override fun onConfigurationChanged(now: Configuration) { super.onConfigurationChanged(now); Words.load(this) }
}
