package com.novaos.graphics

import android.view.KeyEvent

/** X11 key symbols for Android keys and characters. */
object Keysyms {
    const val BACKSPACE = 0xFF08
    const val TAB = 0xFF09
    const val ENTER = 0xFF0D
    const val ESCAPE = 0xFF1B
    const val LEFT = 0xFF51
    const val UP = 0xFF52
    const val RIGHT = 0xFF53
    const val DOWN = 0xFF54
    const val CONTROL = 0xFFE3
    const val SHIFT = 0xFFE1
    const val ALT = 0xFFE9
    const val DELETE = 0xFFFF
    const val F1 = 0xFFBE

    private val special = mapOf(
        KeyEvent.KEYCODE_DEL to BACKSPACE, KeyEvent.KEYCODE_TAB to TAB, KeyEvent.KEYCODE_ENTER to ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER to 0xFF8D, KeyEvent.KEYCODE_ESCAPE to ESCAPE, KeyEvent.KEYCODE_FORWARD_DEL to DELETE,
        KeyEvent.KEYCODE_DPAD_LEFT to LEFT, KeyEvent.KEYCODE_DPAD_UP to UP,
        KeyEvent.KEYCODE_DPAD_RIGHT to RIGHT, KeyEvent.KEYCODE_DPAD_DOWN to DOWN,
        KeyEvent.KEYCODE_MOVE_HOME to 0xFF50, KeyEvent.KEYCODE_MOVE_END to 0xFF57,
        KeyEvent.KEYCODE_PAGE_UP to 0xFF55, KeyEvent.KEYCODE_PAGE_DOWN to 0xFF56, KeyEvent.KEYCODE_INSERT to 0xFF63,
        KeyEvent.KEYCODE_SHIFT_LEFT to SHIFT, KeyEvent.KEYCODE_SHIFT_RIGHT to 0xFFE2,
        KeyEvent.KEYCODE_CTRL_LEFT to CONTROL, KeyEvent.KEYCODE_CTRL_RIGHT to 0xFFE4,
        KeyEvent.KEYCODE_ALT_LEFT to ALT, KeyEvent.KEYCODE_ALT_RIGHT to 0xFE03, KeyEvent.KEYCODE_CAPS_LOCK to 0xFFE5,
    )

    fun of(event: KeyEvent): Int? {
        special[event.keyCode]?.let { return it }
        if (event.keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) return F1 + event.keyCode - KeyEvent.KEYCODE_F1
        // Ctrl and Alt are sent as separate keys, so the character itself must be looked up without them.
        val shifts = event.metaState and (KeyEvent.META_SHIFT_MASK or KeyEvent.META_CAPS_LOCK_ON or KeyEvent.META_ALT_RIGHT_ON)
        val character = event.getUnicodeChar(shifts)
        return if (character > 0) of(character) else null
    }

    fun of(codePoint: Int): Int = when (codePoint) {
        '\n'.code -> ENTER
        '\t'.code -> TAB
        in 0x20..0x7E, in 0xA0..0xFF -> codePoint
        else -> 0x01000000 or codePoint
    }
}
