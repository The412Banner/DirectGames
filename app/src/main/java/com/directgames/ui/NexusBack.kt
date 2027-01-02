package com.directgames.ui

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.directgames.core.Nexus
import com.directgames.core.NexusSign
import com.directgames.core.Words

/** The browser leads here after signing in at Nexus Mods. It shows nothing, and the app comes to the front as it was. */
class NexusBack : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val link = intent?.data?.toString(); intent?.data = null
        val app = applicationContext
        if (state == null && link != null && NexusSign.ready) kotlin.concurrent.thread(name = "nexus") {
            val r = runCatching { NexusSign.finish(link); Nexus.load(app) }
            r.onFailure { e -> app.mainExecutor.execute { Toast.makeText(app, Words.of(e.message ?: "That did not work"), Toast.LENGTH_LONG).show() } }
        }
        packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it) }
        finish()
    }
}
