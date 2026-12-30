package com.directgames.stores

import android.app.Service
import android.content.Intent
import com.directgames.core.Library
import java.io.File
import kotlin.concurrent.thread

/**
 * ONLY IN A TEST BUILD, never merged. Signs in to Steam as for a game's start and runs a script beside it, without the
 * screen: `am start-service -n com.directgames/.stores.SteamBrowserTest --es app 291550 --es script /data/local/tmp/hs/run.sh --es seconds 25`.
 * Started by the owner of the phone alone (not exported). The sign-in goes only into the environment of that script.
 */
class SteamBrowserTest : Service() {
    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val out = File("/data/local/tmp/hs/app.txt")
        thread(name = "steam browser test") {
            runCatching {
                val entry = Library.load().first { it.origin?.store == StoreId.STEAM && it.origin.app == i!!.getStringExtra("app") }
                val s = Launch.prepare(entry)
                val b = ProcessBuilder("/system/bin/sh", i!!.getStringExtra("script"), i.getStringExtra("seconds") ?: "25", i.getStringExtra("url") ?: "").redirectErrorStream(true).redirectOutput(out)
                b.environment().putAll(s.env.filterKeys { it.startsWith("WN_") })
                val r = b.start().waitFor()
                out.appendText("\nscript ended with $r\n")
            }.onFailure { runCatching { out.appendText("\n$it\n") }; android.util.Log.w("DirectGames", "steam browser test", it) }
            stopSelf(id)
        }
        return START_NOT_STICKY
    }
}
