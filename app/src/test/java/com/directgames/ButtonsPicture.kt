package com.directgames

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import android.view.View.MeasureSpec
import com.directgames.core.Paths
import com.directgames.core.Settings
import com.directgames.play.Drawing
import com.directgames.play.Layout
import com.directgames.play.LayoutEditor
import com.directgames.play.OnScreen
import com.directgames.play.Picture
import com.directgames.play.Touch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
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

    @Test fun `pictures of the user and of shared layouts`() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.applicationInfo.nativeLibraryDir = "/tmp"
        Paths.init(a)
        Settings.touchOpacity = 100; Settings.touchSize = 100
        fun png(w: Int, h: Int, colour: Int) = ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        // Small ones stay byte for byte, large ones shrink and keep their shape, others are refused.
        val red = png(200, 200, Color.RED)
        assertArrayEquals(red, Picture.small(red)!!.bytes)
        val large = Picture.decode(Picture.small(png(1600, 800, Color.GREEN))!!.bytes)
        assertEquals(512 to 256, large.width to large.height)
        assertEquals(null, Picture.small("no picture".toByteArray()))

        fun b64(b: ByteArray) = java.util.Base64.getEncoder().encodeToString(b)
        fun button(icon: Int, x: Double, tint: Boolean, alone: Boolean) = """{"type":"BUTTON","shape":"CIRCLE","bindings":["GAMEPAD_BUTTON_A"],"scale":2,"x":$x,"y":0.3,"toggleSwitch":false,"text":"","iconId":$icon,"customIconTintEnabled":$tint,"customIconAsButton":$alone}"""
        val text = """{"id":1,"name":"Shared","customAccentEnabled":true,"customAccentColor":-65281,"customIcons":[{"id":100,"png":"${b64(red)}"},{"id":150,"png":"${b64(png(1600, 800, Color.GREEN))}"},{"id":151,"png":"${b64("broken".toByteArray())}"}],
            "elements":[${button(100, 0.1, false, true)},${button(100, 0.3, true, true)},${button(150, 0.5, false, false)},${button(7, 0.7, false, false)},${button(151, 0.9, false, true)},
            {"type":"STICK","shape":"CIRCLE","bindings":["GAMEPAD_LEFT_THUMB_UP","GAMEPAD_LEFT_THUMB_RIGHT","GAMEPAD_LEFT_THUMB_DOWN","GAMEPAD_LEFT_THUMB_LEFT"],"scale":1.5,"x":0.2,"y":0.75,"toggleSwitch":false,"text":"","iconId":0,"stickBaseIconId":150,"stickKnobIconId":100,"customIconTintEnabled":false}]}"""
        val taken = Layout.take(Layout.small(Layout.read(org.json.JSONObject(text), "look")))
        val l = Layout.of(taken.id)
        assertEquals(setOf(100, 150), l.pictures.keys)
        assertEquals(2, Picture.all().size)

        val d = a.resources.displayMetrics.density
        val (w, h) = (832 * d).toInt() to (468 * d).toInt()
        val v = OnScreen(a, {}, Touch({ _, _, _, _ -> }, { _, _ -> }), { false }) {}
        a.setContentView(v)
        fun lay() { v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); v.layout(0, 0, w, h); shadowOf(android.os.Looper.getMainLooper()).idle() }
        lay(); v.layout = l; lay()
        fun shot(name: String): Bitmap { val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(0xFF4A6072.toInt()); v.draw(this) }; File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }; return b }
        val still = shot("buttons-pictures")
        fun at(b: Bitmap, x: Double, y: Double) = b.getPixel((x * w).toInt(), (y * h).toInt())
        assertEquals(listOf(Color.RED, Color.MAGENTA, Color.GREEN, Color.MAGENTA), listOf(0.1, 0.3, 0.5, 0.7).map { at(still, it, 0.3) })
        // A stick: the cap in the middle, the dish left and right of it.
        assertEquals(Color.RED, at(still, 0.2, 0.75)); assertEquals(Color.GREEN, at(still, 0.125, 0.75))
        // Pressed it looks different.
        v.onTouchEvent(MotionEvent.obtain(0, 10, MotionEvent.ACTION_DOWN, 0.1f * w, 0.3f * h, 0)); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNotEquals(Color.RED, at(shot("buttons-pictures-used"), 0.1, 0.3))
        v.release()

        // The editor puts a picture on and takes it away; what nobody shows any more goes with the last layout.
        val e = LayoutEditor(v) {}
        assertEquals(100, e.number(Picture(red)))
        val blue = e.number(Picture.small(png(64, 64, Color.BLUE))!!.keep())!!
        assertEquals(101, blue)
        e.change(3) { it.copy(drawing = Drawing(blue)) }; lay()
        assertEquals(Color.BLUE, at(shot("buttons-pictures-edit"), 0.7, 0.3))
        assertEquals(blue, Layout.of(l.id).items[3].drawing.picture)
        e.change(3) { it.copy(drawing = Drawing()) }
        e.done()
        assertEquals(2, Picture.all().size)
        Layout.remove(Layout.of(l.id))
        assertEquals(0, Picture.all().size)
    }
}
