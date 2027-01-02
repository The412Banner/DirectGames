package com.directgames

import android.app.Application
import android.content.res.Configuration
import com.directgames.core.Paths
import com.directgames.core.Updates
import com.directgames.core.Words
import com.directgames.stores.Downloads
import com.directgames.stores.Shelf
import com.directgames.ui.Sway

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Paths.init(this)
        Words.load(this)
        com.directgames.core.Phone.look(this)
        com.directgames.core.Nexus.look(filesDir)
        com.directgames.core.Fixes.read = { assets.open("fixes.txt").use { it.reader().readText() } }
        com.directgames.core.WindowsFolder.usual = { name -> if (name == null) assets.list("fonts").orEmpty().toList() else assets.open("fonts/$name") }
        // Where a Mac game runs there are no pages.
        if (":mac" in getProcessName() || ":retro" in getProcessName()) return
        // They keep what the pages show. Made by another thread while a page is being drawn, they
        // would not exist yet for that page, and it would crash.
        listOf(Shelf, Downloads, Updates, Sway, com.directgames.ports.Ports)
        com.directgames.core.MacImage.open(this)
        kotlin.concurrent.thread(name = "tidy", priority = Thread.MIN_PRIORITY) { com.directgames.core.Library.tidy(); runCatching { com.directgames.core.Move.tidy() }; runCatching { com.directgames.core.Saves.tidy() } }
    }

    /** The phone may be set to another language meanwhile. */
    override fun onConfigurationChanged(now: Configuration) { super.onConfigurationChanged(now); Words.load(this) }
}
