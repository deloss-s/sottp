package net.delosss.home.iptv.ui

import android.view.KeyEvent.KEYCODE_0
import android.view.KeyEvent.KEYCODE_9
import android.view.KeyEvent.KEYCODE_NUMPAD_0
import android.view.KeyEvent.KEYCODE_NUMPAD_9
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type

val KeyEvent.code: Int get() = nativeKeyEvent.keyCode

/** The press itself, not the repeats while the button is held. */
fun KeyEvent.isFirstDown(): Boolean = type == KeyEventType.KeyDown && nativeKeyEvent.repeatCount == 0

fun KeyEvent.digit(): Int? = when (code) {
    in KEYCODE_0..KEYCODE_9 -> code - KEYCODE_0
    in KEYCODE_NUMPAD_0..KEYCODE_NUMPAD_9 -> code - KEYCODE_NUMPAD_0
    else -> null
}
