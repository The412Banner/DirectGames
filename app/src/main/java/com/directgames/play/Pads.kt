package com.directgames.play

import android.content.Context
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.directgames.core.Paths
import com.directgames.core.Handling
import com.directgames.core.Settings
import com.winlator.star.inputcontrols.BannerinWriter
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Controllers. To a game they go through our Direct controller: each pad's state lies in a file the game's
 * XInput and DirectInput read straight from memory; vibration comes back as small local messages. To a game
 * that is streamed they go another [Way].
 */
class Pads(private val context: Context, private val way: Way = Direct) {
    /** Where the controllers' states go. Directions: 1 up, 2 right, 4 down, 8 left; a stick goes to the right and down. */
    interface Way {
        fun open(n: Int)
        fun tell(n: Int, buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float, l2: Float, r2: Float, directions: Int)
        fun close(n: Int, opened: Boolean)
    }

    private object Direct : Way {
        override fun open(n: Int) { BannerinWriter.nativeOpen(n, folder.path) }
        override fun tell(n: Int, buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float, l2: Float, r2: Float, directions: Int) { BannerinWriter.nativePublish(n, buttons, lx, ly, rx, ry, l2, r2, directions) }
        override fun close(n: Int, opened: Boolean) { if (opened) BannerinWriter.nativeUnplug(n); BannerinWriter.nativeRelease(n) }
    }

    companion object {
        const val PLACES = 4
        private const val PORT = 7957
        private val folder get() = File(Paths.run, "pads").apply { if (isFile) delete(); mkdirs() }

        /** Sets up the four places and says how a game finds them. Before the game starts. */
        fun environment(): Map<String, String> {
            val at = folder.path
            val ready = (0 until PLACES).filter { BannerinWriter.nativePrepare(at, it) }
            for (p in ready) BannerinWriter.nativeSetSlotIdentity(p, 3, 0x045e, 0x028e, 0x0114, "xbox360", "Controller (XBOX 360 For Windows)")
            BannerinWriter.nativeSetSessionControl(1, 0, 0, 1, 0)
            BannerinWriter.nativeSetDInputMode(1, 1)
            BannerinWriter.nativeSetFfMode(1)
            return mapOf("FAKE_EVDEV_MEMFD_PATHS" to ready.joinToString(";") { "$it=$at/pad$it" }, "BANNERIN_XINPUT_RUMBLE_PORT" to "$PORT")
        }

        fun isPad(d: InputDevice?) = d != null && !d.isVirtual &&
            (d.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || d.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK) &&
            d.motionRanges.any { it.axis == MotionEvent.AXIS_X && abs(it.min) > 0 }
    }

    private class State {
        var device: Int? = null
        var buttons = 0
        var keys = 0
        var hat = 0
        val axes = FloatArray(6)
        val triggers = Triggers()
        var vibrating = false
    }

    private val places = Array(PLACES) { State() }
    private val opened = BooleanArray(PLACES)
    /** The buttons on the screen; they play together with the first controller. */
    private var screen: PadState? = null

    private fun open(n: Int) { if (!opened[n]) { opened[n] = true; way.open(n) } }
    private val socket = if (way !== Direct) null else runCatching { DatagramSocket(PORT, InetAddress.getByName("127.0.0.1")) }.getOrNull()

    init { if (socket != null) thread(name = "vibration", isDaemon = true) { listen(socket) } }

    private fun place(device: Int): Int {
        places.indexOfFirst { it.device == device }.let { if (it >= 0) return it }
        val free = places.indexOfFirst { p -> p.device.let { it == null || InputDevice.getDevice(it) == null } }
        if (free < 0) return -1
        places[free] = State().apply { this.device = device }
        open(free)
        publish(free)
        return free
    }

    /** The state of the on-screen buttons; null when they are put away. */
    fun screen(s: PadState?) {
        if (s == null && screen == null) return
        screen = s
        open(0)
        publish(0)
    }

    /**
     * [first]: the first place counts as plugged in from the start, whoever plays on it later. Steam's client gives
     * a game its controller layout once, before the game is there; a controller that comes after that gets none.
     */
    fun connect(first: Boolean = false) {
        for (id in InputDevice.getDeviceIds()) if (isPad(InputDevice.getDevice(id))) place(id)
        if (first) { open(0); publish(0) }
    }

    private fun publish(n: Int) {
        val p = places[n]
        val a = p.axes
        val t = screen.takeIf { n == 0 }
        // Of two sticks the one that is moved further counts.
        fun stick(at: Int) = calm(a[at], a[at + 1]).let { real -> t?.let { it.axes[at] to it.axes[at + 1] }?.takeIf { kotlin.math.hypot(it.first, it.second) > kotlin.math.hypot(real.first, real.second) } ?: real }
        val (lx, ly) = stick(0)
        val (rx, ry) = stick(2)
        val buttons = p.buttons or (t?.buttons ?: 0)
        way.tell(n, if (Handling.now.swapButtons) swapped(buttons) else buttons, lx, ly, rx, ry, maxOf(a[4], t?.axes?.get(4) ?: 0f), maxOf(a[5], t?.axes?.get(5) ?: 0f), p.keys or p.hat or (t?.cross ?: 0))
    }

    /** A stick near its middle counts as let go; beyond that it still reaches everything. */
    private fun calm(x: Float, y: Float): Pair<Float, Float> {
        val zone = Handling.now.deadZone / 100f
        val far = kotlin.math.hypot(x, y)
        if (zone <= 0f) return x to y
        if (far <= zone) return 0f to 0f
        val k = ((far - zone) / (1f - zone)).coerceAtMost(1f) / far
        return x * k to y * k
    }

    /** A with B and X with Y. */
    private fun swapped(b: Int) = (b and 0xf.inv()) or ((b and 0x5) shl 1) or ((b and 0xa) shr 1)

    fun key(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val bit = when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> 0
            KeyEvent.KEYCODE_BUTTON_B -> 1
            KeyEvent.KEYCODE_BUTTON_X -> 2
            KeyEvent.KEYCODE_BUTTON_Y -> 3
            KeyEvent.KEYCODE_BUTTON_L1 -> 4
            KeyEvent.KEYCODE_BUTTON_R1 -> 5
            KeyEvent.KEYCODE_BUTTON_SELECT -> 6
            KeyEvent.KEYCODE_BUTTON_START -> 7
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 8
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 9
            KeyEvent.KEYCODE_BUTTON_MODE -> 12
            else -> -1
        }
        val direction = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 2
            KeyEvent.KEYCODE_DPAD_DOWN -> 4
            KeyEvent.KEYCODE_DPAD_LEFT -> 8
            else -> 0
        }
        val trigger = when (e.keyCode) { KeyEvent.KEYCODE_BUTTON_L2 -> 4; KeyEvent.KEYCODE_BUTTON_R2 -> 5; else -> -1 }
        if (bit < 0 && direction == 0 && trigger < 0) return false
        val n = place(e.deviceId)
        if (n < 0) return true
        val p = places[n]
        when {
            bit >= 0 -> p.buttons = if (down) p.buttons or (1 shl bit) else p.buttons and (1 shl bit).inv()
            direction != 0 -> p.keys = if (down) p.keys or direction else p.keys and direction.inv()
            else -> { p.triggers.key(trigger - 4, down); p.triggers.put(p.axes) }
        }
        publish(n)
        return true
    }

    fun motion(e: MotionEvent): Boolean {
        val n = place(e.deviceId)
        if (n < 0) return true
        val p = places[n]
        val device = e.device
        fun has(axis: Int) = device?.getMotionRange(axis) != null
        p.axes[0] = e.getAxisValue(MotionEvent.AXIS_X)
        p.axes[1] = e.getAxisValue(MotionEvent.AXIS_Y)
        p.axes[2] = e.getAxisValue(if (has(MotionEvent.AXIS_Z)) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX)
        p.axes[3] = e.getAxisValue(if (has(MotionEvent.AXIS_RZ)) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY)
        p.triggers.axes(maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)), maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)))
        p.triggers.put(p.axes)
        val x = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val y = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        p.hat = (if (y < -0.5f) 1 else 0) or (if (x > 0.5f) 2 else 0) or (if (y > 0.5f) 4 else 0) or (if (x < -0.5f) 8 else 0)
        publish(n)
        return true
    }

    /** Lets go of everything, so that no button stays pressed while the menu is open. */
    fun release() {
        for ((n, p) in places.withIndex()) if (p.device != null) { if (p.vibrating) vibrate(n, 0, 0, 0); p.buttons = 0; p.keys = 0; p.hat = 0; p.axes.fill(0f); p.triggers.release(); publish(n) }
    }

    fun close() {
        socket?.close()
        for ((n, p) in places.withIndex()) { if (p.vibrating) vibrate(n, 0, 0, 0); way.close(n, opened[n]) }
    }

    // ---- vibration

    private fun listen(s: DatagramSocket) {
        val packet = DatagramPacket(ByteArray(64), 64)
        while (!s.isClosed) {
            if (runCatching { s.receive(packet) }.isFailure) return
            // Kind 14, "BXR1", place, strong, weak, milliseconds.
            if (packet.length < 12) continue
            val b = ByteBuffer.wrap(packet.data, 0, packet.length).order(ByteOrder.LITTLE_ENDIAN)
            if (b.get().toInt() != 14 || b.int != 0x31525842) continue
            val n = b.get().toInt() and 0xff
            if (n < PLACES) vibrate(n, b.short.toInt() and 0xffff, b.short.toInt() and 0xffff, b.short.toInt() and 0xffff)
        }
    }

    private fun effect(power: Int, ms: Int) = VibrationEffect.createOneShot(ms.coerceIn(20, 10_000).toLong(), (power / 257).coerceIn(1, 255))

    /** Both motors from 0 to 65535. */
    fun vibrate(n: Int, fullStrong: Int, fullWeak: Int, ms: Int) {
        val strong = fullStrong * Handling.now.vibration / 100
        val weak = fullWeak * Handling.now.vibration / 100
        val p = places[n]
        val device = p.device?.let { InputDevice.getDevice(it) }
        val stop = strong < 512 && weak < 512
        p.vibrating = !stop
        if (android.os.Build.VERSION.SDK_INT >= 31 && device != null && device.vibratorManager.vibratorIds.isNotEmpty()) {
            val m = device.vibratorManager
            val ids = m.vibratorIds
            when {
                stop -> m.cancel()
                // Two motors: the left one is the strong one.
                ids.size >= 2 -> m.vibrate(CombinedVibration.startParallel().apply {
                    if (strong >= 512) addVibrator(ids[0], effect(strong, ms))
                    if (weak >= 512) addVibrator(ids[1], effect(weak, ms))
                }.combine())
                else -> m.vibrate(CombinedVibration.createParallel(effect(maxOf(strong, weak), ms)))
            }
        } else {
            @Suppress("DEPRECATION") val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (stop) v.cancel() else v.vibrate(effect(maxOf(strong, weak), ms))
        }
    }
}

/**
 * The two triggers of a controller. Some send how far they are pressed, some only that they are, and
 * some say they do the first and then do the second (Retroid's, by a setting of the device). So what
 * counts is what arrives: the presses, until a trigger has shown that it can do more.
 */
internal class Triggers {
    private val now = FloatArray(2)
    private var fine = false

    fun axes(left: Float, right: Float) {
        if (!fine && maxOf(left, right) < 0.02f) return
        fine = true
        now[0] = left; now[1] = right
    }

    fun key(which: Int, down: Boolean) { if (!fine) now[which] = if (down) 1f else 0f }
    fun release() = now.fill(0f)
    fun put(into: FloatArray) { into[4] = now[0]; into[5] = now[1] }
}
