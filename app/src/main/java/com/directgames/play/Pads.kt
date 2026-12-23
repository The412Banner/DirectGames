package com.directgames.play

import android.content.Context
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.directgames.core.Runner
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs

/**
 * Controllers for games: a shared page our XInput part (native/pads/xinput.c) reads. Each of the
 * four places has 64 bytes: connected, change counter, buttons, triggers, sticks, and the rumble
 * the game asks for.
 */
class Pads(private val context: Context) {
    private val page: MappedByteBuffer = RandomAccessFile(Runner.padsFile, "rw").use {
        it.channel.map(FileChannel.MapMode.READ_WRITE, 0, Runner.PADS_SIZE.toLong()).apply { order(ByteOrder.LITTLE_ENDIAN) }
    }
    private val devices = arrayOfNulls<Int>(4)
    private val buttons = IntArray(4)
    private val shown = IntArray(4)
    private val counters = IntArray(4)

    init { for (i in 0 until 256 step 4) page.putInt(i, 0) }

    private fun place(device: Int): Int {
        val known = devices.indexOf(device)
        if (known >= 0) return known
        val free = devices.indexOfFirst { it == null || InputDevice.getDevice(it) == null }
        if (free < 0) return -1
        devices[free] = device
        buttons[free] = 0
        page.putInt(free * 64, 1)
        return free
    }

    fun connect() {
        for (id in InputDevice.getDeviceIds()) if (isPad(InputDevice.getDevice(id))) place(id)
    }

    private fun changed(p: Int) = page.putInt(p * 64 + 4, ++counters[p])

    fun key(e: KeyEvent): Boolean {
        val bit = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> 0x1
            KeyEvent.KEYCODE_DPAD_DOWN -> 0x2
            KeyEvent.KEYCODE_DPAD_LEFT -> 0x4
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0x8
            KeyEvent.KEYCODE_BUTTON_START -> 0x10
            KeyEvent.KEYCODE_BUTTON_SELECT -> 0x20
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 0x40
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 0x80
            KeyEvent.KEYCODE_BUTTON_L1 -> 0x100
            KeyEvent.KEYCODE_BUTTON_R1 -> 0x200
            KeyEvent.KEYCODE_BUTTON_A -> 0x1000
            KeyEvent.KEYCODE_BUTTON_B -> 0x2000
            KeyEvent.KEYCODE_BUTTON_X -> 0x4000
            KeyEvent.KEYCODE_BUTTON_Y -> 0x8000
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2 -> 0
            else -> return false
        }
        val p = place(e.deviceId)
        if (p < 0) return true
        val down = e.action == KeyEvent.ACTION_DOWN
        if (bit == 0) {
            // Pads with real triggers report them as an axis; this is for those that do not.
            val device = e.device
            val axis = device?.motionRanges?.any { it.axis == MotionEvent.AXIS_LTRIGGER || it.axis == MotionEvent.AXIS_BRAKE } == true
            if (!axis) { page.put(p * 64 + (if (e.keyCode == KeyEvent.KEYCODE_BUTTON_L2) 10 else 11), if (down) -1 else 0); changed(p) }
            return true
        }
        buttons[p] = if (down) buttons[p] or bit else buttons[p] and bit.inv()
        write(p, buttons[p])
        return true
    }

    private fun write(p: Int, b: Int) {
        if (shown[p] == b) return
        shown[p] = b
        page.putShort(p * 64 + 8, b.toShort())
        changed(p)
    }

    fun motion(e: MotionEvent): Boolean {
        val p = place(e.deviceId)
        if (p < 0) return true
        fun stick(axis: Int): Int = (e.getAxisValue(axis) * 32767).toInt().coerceIn(-32768, 32767)
        fun trigger(a: Int, b: Int): Byte = (maxOf(e.getAxisValue(a), e.getAxisValue(b)) * 255).toInt().coerceIn(0, 255).toByte()
        val device = e.device
        fun has(axis: Int) = device?.getMotionRange(axis) != null
        val rx = if (has(MotionEvent.AXIS_Z)) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX
        val ry = if (has(MotionEvent.AXIS_RZ)) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY
        val at = p * 64
        page.put(at + 10, trigger(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE))
        page.put(at + 11, trigger(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS))
        page.putShort(at + 12, stick(MotionEvent.AXIS_X).toShort())
        page.putShort(at + 14, (-stick(MotionEvent.AXIS_Y)).coerceAtMost(32767).toShort())
        page.putShort(at + 16, stick(rx).toShort())
        page.putShort(at + 18, (-stick(ry)).coerceAtMost(32767).toShort())
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val hat = (if (hy < -0.5f) 1 else 0) or (if (hy > 0.5f) 2 else 0) or (if (hx < -0.5f) 4 else 0) or (if (hx > 0.5f) 8 else 0)
        write(p, buttons[p] or hat)
        changed(p)
        return true
    }

    private val rumble = IntArray(4)

    /** Called often: passes on the rumble a game wrote. */
    fun poll() {
        for (p in 0 until 4) {
            val want = page.getInt(p * 64 + 20)
            if (want == rumble[p]) continue
            rumble[p] = want
            val power = maxOf(want and 0xffff, want ushr 16 and 0xffff) / 257
            val device = devices[p]?.let { InputDevice.getDevice(it) }
            if (android.os.Build.VERSION.SDK_INT >= 31 && device != null && device.vibratorManager.vibratorIds.isNotEmpty()) {
                if (power < 3) device.vibratorManager.cancel() else device.vibratorManager.vibrate(CombinedVibration.createParallel(VibrationEffect.createOneShot(5000, power.coerceIn(1, 255))))
            } else {
                @Suppress("DEPRECATION") val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (power < 3) v.cancel() else v.vibrate(VibrationEffect.createOneShot(5000, power.coerceIn(1, 255)))
            }
        }
    }

    fun silence() {
        for (p in 0 until 4) page.putInt(p * 64 + 20, 0)
        poll()
    }

    companion object {
        fun isPad(d: InputDevice?) = d != null && !d.isVirtual &&
            (d.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || d.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK) &&
            d.motionRanges.any { it.axis == MotionEvent.AXIS_X && abs(it.min) > 0 }
    }
}
