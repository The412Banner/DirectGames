package com.directgames

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View.MeasureSpec
import com.directgames.core.Paths
import com.directgames.core.Settings
import com.directgames.play.OnScreen
import com.directgames.play.Touch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the on-screen buttons, at rest and under two thumbs, for looking at. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w832dp-h468dp-land-xhdpi", application = android.app.Application::class)
class ButtonsPicture {
    @Test fun `at rest and in use`() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.applicationInfo.nativeLibraryDir = "/tmp"
        Paths.init(a)
        Settings.touchOpacity = 100
        val v = OnScreen(a, {}, Touch({ _, _, _, _ -> }, { _, _ -> }), { false }) {}
        val d = a.resources.displayMetrics.density
        val (w, h) = (832 * d).toInt() to (468 * d).toInt()
        fun lay() { v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); v.layout(0, 0, w, h) }
        a.setContentView(v); lay(); shadowOf(android.os.Looper.getMainLooper()).idle(); v.build(); lay()
        fun shot(name: String) {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(0xFF4A6072.toInt()); v.draw(this) }
            File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        shot("buttons")
        val at = com.directgames.play.controls(832f, 468f, 1f).associateBy { it.id }
        fun touch(action: Int, vararg p: Pair<Float, Float>) {
            val props = Array(p.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val places = Array(p.size) { i -> MotionEvent.PointerCoords().apply { x = p[i].first * d; y = p[i].second * d; pressure = 1f; size = 1f } }
            v.onTouchEvent(MotionEvent.obtain(0, 10, action, p.size, props, places, 0, 0, 1f, 1f, 0, 0, 0, 0))
        }
        val s = at.getValue("LS"); val b = at.getValue("B")
        touch(MotionEvent.ACTION_DOWN, s.x + 50 to s.y - 30)
        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), s.x + 50 to s.y - 30, b.x to b.y)
        touch(MotionEvent.ACTION_MOVE, s.x + 78 to s.y - 52, b.x to b.y)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        shot("buttons-used")
        val c = at.getValue("cross")
        touch(MotionEvent.ACTION_CANCEL, 0f to 0f)
        touch(MotionEvent.ACTION_DOWN, c.x + 40 to c.y)
        v.editing = true; lay()
        shot("buttons-move")
        v.editing = false; v.layout = com.directgames.play.Layout.of("keys"); lay()
        shot("buttons-keys")
    }
}
