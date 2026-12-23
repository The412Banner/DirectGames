package com.directgames.play

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/** The game's surface; it also takes what is typed on the phone's keyboard. */
class GameView(context: Context) : SurfaceView(context) {
    var typing = false

    override fun onCheckIsTextEditor() = typing

    override fun onCreateInputConnection(info: EditorInfo): InputConnection? {
        if (!typing) return null
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence, position: Int): Boolean { text.forEach { type(it) }; return true }
            override fun setComposingText(text: CharSequence, position: Int) = true
            override fun deleteSurroundingText(before: Int, after: Int): Boolean { repeat(before) { press(0x0e, false) }; return true }
            override fun performEditorAction(action: Int): Boolean { press(0x1c, false); return true }
            override fun sendKeyEvent(e: KeyEvent): Boolean = Keys.send(e)
        }
    }

    private fun press(scan: Int, shift: Boolean) {
        if (shift) Screen.key(0x2a, 0)
        Screen.key(scan, 0)
        // Games look at the keyboard once per frame: too short a press would be missed.
        postDelayed({ Screen.key(scan, Screen.KEY_UP); if (shift) Screen.key(0x2a, Screen.KEY_UP) }, 30)
    }

    private fun type(c: Char) {
        val lower = c.lowercaseChar()
        val key = when (lower) {
            in 'a'..'z' -> KeyEvent.KEYCODE_A + (lower - 'a')
            in '0'..'9' -> KeyEvent.KEYCODE_0 + (lower - '0')
            ' ' -> KeyEvent.KEYCODE_SPACE
            '\n' -> KeyEvent.KEYCODE_ENTER
            '-' -> KeyEvent.KEYCODE_MINUS
            '.' -> KeyEvent.KEYCODE_PERIOD
            ',' -> KeyEvent.KEYCODE_COMMA
            else -> 0
        }
        if (key != 0) press(Keys.scan(key), c != lower) else Screen.text(c.code)
    }
}
