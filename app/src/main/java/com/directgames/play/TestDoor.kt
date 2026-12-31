package com.directgames.play

import android.app.Activity
import android.os.Bundle
import com.directgames.core.Library
import com.directgames.core.PartType

/**
 * TEST BUILDS ONLY, not for main: starts a Mac game with other variables, for adb (the manifest lets nobody else in).
 * am start --display N -n com.directgames/.play.TestDoor --es game NAME [--es variables "A=1;B=2"] [--es driver NAME] [--es size 1280x720]
 */
class TestDoor : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val name = intent.getStringExtra("game") ?: ""
        val g = Library.load().firstOrNull { it.id == name || it.name.startsWith(name) }
        if (intent.hasExtra("list")) Library.load().forEach { android.util.Log.i("TestDoor", "${it.id} | ${it.name} | ${it.exe} | ${it.variables} | ${it.parts[PartType.DRIVER]} | ${it.size}") }
        else if (g != null) Library.change(g.id) { e ->
            var r = e
            intent.getStringExtra("variables")?.let { v -> r = r.copy(variables = v.replace(';', '\n')) }
            intent.getStringExtra("driver")?.let { d -> r = r.copy(parts = if (d.isEmpty()) r.parts - PartType.DRIVER else r.parts + (PartType.DRIVER to d)) }
            intent.getStringExtra("size")?.let { s -> r = r.copy(size = s.ifEmpty { null }) }
            r
        }?.let { if (!intent.hasExtra("only")) MacActivity.open(this, it) }
        finish()
    }
}
