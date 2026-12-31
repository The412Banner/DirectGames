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
        // A settings file of the game's own, below its home: --es file REL --es set "\"key\": 1;..." (number after a key), the first copy is kept; --es restore 1 puts it back.
        if (g != null) intent.getStringExtra("file")?.let { rel ->
            val f = java.io.File(com.directgames.core.Mac.home(g), rel); val keep = java.io.File(f.path + ".keep")
            if (f.isFile) {
                if (!keep.isFile) f.copyTo(keep)
                if (intent.hasExtra("restore")) { keep.copyTo(f, overwrite = true); keep.delete() }
                else { var t = keep.readText(); intent.getStringExtra("set")?.split(';')?.filter { '=' in it }?.forEach { l -> val (n, v) = l.split('='); t = t.replace(Regex("(\"$n\"\\s*:\\s*)[^,\\n]+"), "$1$v") }; f.writeText(t) }
            }
            java.io.File("/sdcard/Download/.testdoor.txt").writeText("${f.path} ${f.isFile} ${keep.isFile}\n" + (if (f.isFile) f.readText() else com.directgames.core.Mac.home(g).walk().maxDepth(6).filter { it.isFile }.joinToString("\n")))
        }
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
