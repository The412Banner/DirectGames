package com.directgames.play

import android.view.Surface

/** The native screen engine (native/dgscreen). */
object Screen {
    init { System.loadLibrary("dgscreen") }

    @JvmStatic external fun start(socket: String, width: Int, height: Int, hz: Float, nits: FloatArray): Boolean
    @JvmStatic external fun stop()
    /** The engine's messages go to the game's log. */
    @JvmStatic external fun log(file: String)
    @JvmStatic external fun surface(surface: Surface?, width: Int, height: Int)
    @JvmStatic external fun pointer(flags: Int, x: Float, y: Float, wheel: Int)
    @JvmStatic external fun key(scan: Int, flags: Int)
    @JvmStatic external fun text(unit: Int)
    @JvmStatic external fun close()
    @JvmStatic external fun limit(fps: Float)
    /** 0 = whole picture, 1 = stretched, 2 = filling the display. */
    @JvmStatic external fun shape(shape: Int)
    /** How the phone is held (Display.getRotation): our own pictures are drawn turned to suit the display. */
    @JvmStatic external fun turn(quarters: Int)
    /** The phone's clipboard holds a text; the text itself goes over only when Windows wants it. */
    @JvmStatic external fun offer()
    @JvmStatic external fun paste(text: String)
    /** The text copied last in Windows. */
    @JvmStatic external fun copied(): String?
    /** Vsync: 0 = as the game wants, 1 = on, 2 = off. [graph]: OpenGL's own frame graph. */
    @JvmStatic external fun options(vsync: Int, graph: Boolean)
    /** Upscaling, effects and frame generation (Look.values); LSFG's shaders; the driver file, null = the phone's own. */
    @JvmStatic external fun look(values: FloatArray, shaders: String?, driver: String?)
    /** The display's refresh rate, and how many pictures a second will be shown (0 = any number). */
    @JvmStatic external fun refresh(hz: Float, shown: Float)
    @JvmStatic external fun stats(out: FloatArray)
    /** A stream takes a game's place in the engine that was started as [socket]: the surface its pictures are to be drawn into; null where that cannot be. */
    @JvmStatic external fun video(socket: String, width: Int, height: Int): Surface?
    /** Nothing draws into that surface any more. */
    @JvmStatic external fun endVideo()

    /** Windows' own numbers for mouse and keyboard events. */
    const val MOVE = 0x1
    const val LEFT_DOWN = 0x2
    const val LEFT_UP = 0x4
    const val RIGHT_DOWN = 0x8
    const val RIGHT_UP = 0x10
    const val MIDDLE_DOWN = 0x20
    const val MIDDLE_UP = 0x40
    /** The two side buttons; which one goes where the wheel does. */
    const val SIDE_DOWN = 0x80
    const val SIDE_UP = 0x100
    const val WHEEL = 0x800
    const val ABSOLUTE = 0x8000
    const val KEY_EXTENDED = 0x1
    const val KEY_UP = 0x2

    class Stats(private val v: FloatArray) {
        val games get() = v[1].toInt()
        val fps get() = v[2]
        val slowMs get() = v[3]
        val frames get() = v[4].toLong()
        val width get() = v[5].toInt()
        val height get() = v[6].toInt()
        val relative get() = v[7] != 0f
        val firstMs get() = v[8].toLong()
        val windows get() = v[9] != 0f
        val slow01Ms get() = v[10]
        val slow001Ms get() = v[11]
        val shown get() = v[12]
        /** Shaders being built at the moment, and built since the start. */
        val building get() = v[13].toInt()
        val built get() = v[14].toInt()
        /** What the game draws with, as the number native/dgvk/src/api.rs gives it. */
        val api get() = v[15].toInt()
        val openGl get() = api == 1
        val hdr get() = v[17] != 0f
        /** Changes when a text box is taken (above 0) or left. */
        val typing get() = v[18].toInt()
        /** How often Windows wanted the phone's text, and how often a text was copied in Windows. */
        val wanted get() = v[19].toInt()
        val copies get() = v[20].toInt()

        companion object {
            /** The name of what a game draws with. */
            fun name(api: Int) = when (val d = api % 100) { 0 -> "Vulkan"; 1 -> "OpenGL"; 2 -> "DXVK"; 7 -> if (api < 100) "D3D7" else "DDraw"; else -> "D3D$d" }
        }
        /** Pictures are being made in between. */
        val made get() = v[16] != 0f
    }

    fun stats() = Stats(FloatArray(21).also { stats(it) })
}
