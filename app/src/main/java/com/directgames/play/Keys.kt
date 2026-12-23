package com.directgames.play

import android.view.KeyEvent

/** From Android's keys to a PC keyboard's scan codes; 0x100 marks the "extended" ones. */
object Keys {
    private val extra = mapOf(
        KeyEvent.KEYCODE_DPAD_UP to 0x148, KeyEvent.KEYCODE_DPAD_DOWN to 0x150, KeyEvent.KEYCODE_DPAD_LEFT to 0x14b, KeyEvent.KEYCODE_DPAD_RIGHT to 0x14d,
        KeyEvent.KEYCODE_INSERT to 0x152, KeyEvent.KEYCODE_FORWARD_DEL to 0x153, KeyEvent.KEYCODE_MOVE_HOME to 0x147, KeyEvent.KEYCODE_MOVE_END to 0x14f,
        KeyEvent.KEYCODE_PAGE_UP to 0x149, KeyEvent.KEYCODE_PAGE_DOWN to 0x151, KeyEvent.KEYCODE_CTRL_RIGHT to 0x11d, KeyEvent.KEYCODE_ALT_RIGHT to 0x138,
        KeyEvent.KEYCODE_NUMPAD_ENTER to 0x11c, KeyEvent.KEYCODE_NUMPAD_DIVIDE to 0x135, KeyEvent.KEYCODE_META_LEFT to 0x15b, KeyEvent.KEYCODE_META_RIGHT to 0x15c,
    )

    private val plain = mapOf(
        KeyEvent.KEYCODE_ESCAPE to 0x01, KeyEvent.KEYCODE_MINUS to 0x0c, KeyEvent.KEYCODE_EQUALS to 0x0d, KeyEvent.KEYCODE_DEL to 0x0e, KeyEvent.KEYCODE_TAB to 0x0f,
        KeyEvent.KEYCODE_LEFT_BRACKET to 0x1a, KeyEvent.KEYCODE_RIGHT_BRACKET to 0x1b, KeyEvent.KEYCODE_ENTER to 0x1c, KeyEvent.KEYCODE_CTRL_LEFT to 0x1d,
        KeyEvent.KEYCODE_SEMICOLON to 0x27, KeyEvent.KEYCODE_APOSTROPHE to 0x28, KeyEvent.KEYCODE_GRAVE to 0x29, KeyEvent.KEYCODE_SHIFT_LEFT to 0x2a,
        KeyEvent.KEYCODE_BACKSLASH to 0x2b, KeyEvent.KEYCODE_COMMA to 0x33, KeyEvent.KEYCODE_PERIOD to 0x34, KeyEvent.KEYCODE_SLASH to 0x35, KeyEvent.KEYCODE_SHIFT_RIGHT to 0x36,
        KeyEvent.KEYCODE_ALT_LEFT to 0x38, KeyEvent.KEYCODE_SPACE to 0x39, KeyEvent.KEYCODE_CAPS_LOCK to 0x3a, KeyEvent.KEYCODE_F11 to 0x57, KeyEvent.KEYCODE_F12 to 0x58,
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY to 0x37, KeyEvent.KEYCODE_NUM_LOCK to 0x45, KeyEvent.KEYCODE_SCROLL_LOCK to 0x46,
        KeyEvent.KEYCODE_NUMPAD_7 to 0x47, KeyEvent.KEYCODE_NUMPAD_8 to 0x48, KeyEvent.KEYCODE_NUMPAD_9 to 0x49, KeyEvent.KEYCODE_NUMPAD_SUBTRACT to 0x4a,
        KeyEvent.KEYCODE_NUMPAD_4 to 0x4b, KeyEvent.KEYCODE_NUMPAD_5 to 0x4c, KeyEvent.KEYCODE_NUMPAD_6 to 0x4d, KeyEvent.KEYCODE_NUMPAD_ADD to 0x4e,
        KeyEvent.KEYCODE_NUMPAD_1 to 0x4f, KeyEvent.KEYCODE_NUMPAD_2 to 0x50, KeyEvent.KEYCODE_NUMPAD_3 to 0x51, KeyEvent.KEYCODE_NUMPAD_0 to 0x52, KeyEvent.KEYCODE_NUMPAD_DOT to 0x53,
    )

    private const val LETTERS = "1e302e2012212223172425263231181910131f1416" + "2f112d152c"

    fun scan(code: Int): Int = when (code) {
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> LETTERS.substring((code - KeyEvent.KEYCODE_A) * 2).take(2).toInt(16)
        KeyEvent.KEYCODE_0 -> 0x0b
        in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> 0x02 + code - KeyEvent.KEYCODE_1
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F10 -> 0x3b + code - KeyEvent.KEYCODE_F1
        else -> extra[code] ?: plain[code] ?: 0
    }

    fun send(e: KeyEvent): Boolean {
        val s = scan(e.keyCode)
        if (s == 0) return false
        Screen.key(s and 0xff, (if (s and 0x100 != 0) Screen.KEY_EXTENDED else 0) or (if (e.action == KeyEvent.ACTION_UP) Screen.KEY_UP else 0))
        return true
    }
}
