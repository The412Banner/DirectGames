package com.directgames

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View.MeasureSpec
import com.directgames.core.Paths
import com.directgames.core.Settings
import com.directgames.play.Act
import com.directgames.play.Fingers
import com.directgames.play.Kind
import com.directgames.play.Layout
import com.directgames.play.OnScreen
import com.directgames.play.PadState
import com.directgames.play.Touch
import com.directgames.retro.Consoles
import com.directgames.retro.RetroGames
import com.directgames.retro.RetroPad
import com.directgames.retro.Upright
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Old consoles with the phone held upright: the picture at the top, the console's own buttons below it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xhdpi", application = android.app.Application::class)
class UprightTest {
    private lateinit var a: Activity
    @Before fun start() { a = Robolectric.buildActivity(Activity::class.java).setup().get(); a.applicationInfo.nativeLibraryDir = "/tmp"; Paths.init(a); RetroGames.open(a) }

    @Test fun `no button lies on another, on the picture or beside the display`() {
        for (c in Consoles.all) for (core in c.cores) for ((w, h) in listOf(411f to 891f, 360f to 640f, 540f to 960f, 480f to 853f, 673f to 841f)) for (size in listOf(0.7f, 1f, 1.2f)) {
            val kit = Upright.of(c.id, core); val top = h - kit.room(w, size); val what = "${c.id} $core $w x $h, $size"
            val all = kit.controls(c.id, w, h, size, max(top, h / 3))
            for (b in all) {
                assertTrue("$what: ${b.id} beside the display", b.x - b.r - b.wide >= 0 && b.x + b.r + b.wide <= w && b.y + b.r <= h)
                assertTrue("$what: ${b.id} on the picture", b.y - b.r >= max(top, h / 3) - 0.5f)
            }
            for (i in all.indices) for (j in 0 until i) {
                val p = all[i]; val q = all[j]
                val apart = hypot(max(abs(p.x - q.x) - p.wide - q.wide, 0f), p.y - q.y)
                assertTrue("$what: ${p.id} on ${q.id}", apart >= p.r + q.r - 0.5f)
            }
            assertEquals(what, all.size, all.map { it.id }.toSet().size)
        }
        assertTrue("half a phone is left for the picture", Upright.of("gb").room(411f, 1f) < 891f / 2)
    }

    @Test fun `each button presses what its name says`() {
        for (c in Consoles.all) {
            var s = PadState()
            val all = Upright.of(c.id).controls(c.id, 411f, 891f, 1f, 400f); val f = Fingers(all, { s = it })
            for (b in all.filter { it.kind == Kind.BUTTON }) {
                assertTrue(f.down(1, b.x, b.y))
                val got = RetroPad.mask(RetroPad.map(c.id), s.buttons, s.cross, s.axes[4] > 0, s.axes[5] > 0)
                assertEquals("${c.id}: ${b.label}", 1 shl b.id.toInt(), got)
                f.up(1)
            }
        }
        // The user has put the A of a Game Boy on X: the button on the screen still is A.
        RetroGames.keys("gb", 1, RetroPad.NONE); RetroGames.keys("gb", 2, Consoles.A)
        assertEquals(listOf(Act.PAD + 2), Upright.of("gb").controls("gb", 411f, 891f, 1f, 400f).first { it.label == "A" }.acts)
        RetroGames.keys("gb", 1, null); RetroGames.keys("gb", 2, null)
    }

    @Test fun `pictures of it, and a finger on the picture`() {
        Settings.touchOpacity = 100
        val d = a.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        for ((id, shape) in listOf("gb" to 10f / 9, "gba" to 1.5f, "snes" to 4f / 3, "genesis" to 4f / 3, "ps2" to 4f / 3, "n64" to 4f / 3, "gamecube" to 4f / 3, "saturn" to 4f / 3, "nds" to 2f / 3, "psp" to 16f / 9, "virtualboy" to 12f / 7, "3do" to 4f / 3)) {
            val room = Upright.of(id).room(411f, 1f); val high = minOf(411f / shape, 891f - room)
            val v = OnScreen(a, {}, Touch({ _, _, _, _ -> }, { _, _ -> }), { false }) {}
            fun lay() { v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); v.layout(0, 0, w, h) }
            a.setContentView(v); lay(); shadowOf(android.os.Looper.getMainLooper()).idle()
            v.layout = Upright.layout(id, "") { high }; lay()
            assertTrue(v.layout.pad)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(Color.BLACK); val wide = high * shape * d; drawRect((w - wide) / 2, 0f, (w + wide) / 2, high * d, Paint().apply { color = 0xFF4A6072.toInt() }); v.draw(this) }
            File("build/shots").apply { mkdirs() }.resolve("upright-$id.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
            // What is no button goes to the console's own screen.
            val at = ArrayList<Triple<Float, Float, Boolean>>(); v.direct = { x, y, down -> at += Triple(x, y, down) }
            for (e in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)) v.onTouchEvent(MotionEvent.obtain(0, 10, e, w / 2f, 40f, 0))
            assertEquals(listOf(true, true, false), at.map { it.third }); assertEquals(w / 2f, at[0].first)
        }
    }

    @Test fun `a layout of the user's own keeps the console's names`() {
        val mine = Layout.copy(Upright.layout("ps2", "") { 400f }, 411f, 891f)
        try {
            val again = Layout.of(mine.id); assertTrue(again.own)
            assertTrue(again.items.map { it.label }.containsAll(listOf("✕", "○", "□", "△")))
            val now = again.controls(411f, 891f, 1f).filter { it.kind != Kind.MENU }; val was = Upright.of("ps2").controls("ps2", 411f, 891f, 1f, 400f).filter { it.kind != Kind.MENU }
            for (c in was) assertTrue(c.id, now.any { it.acts == c.acts && abs(it.x - c.x) < 1 && abs(it.y - c.y) < 1 && abs(it.r - c.r) < 1 })
        } finally { Layout.remove(mine) }
    }
}
