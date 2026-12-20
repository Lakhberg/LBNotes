package dev.lakhberg.inkpad

import android.content.SharedPreferences
import android.view.KeyEvent

/** Focus Pen Pro gestures, as measured on the Pad: they arrive as keys from the pen's Bluetooth keyboard. */
enum class Gesture(val label: String, val keyCodes: Set<Int>, val default: PenAction) {
    // Real pen: the Pad remaps the pen's keys to BUTTON_8/9/10 (pinch is BUTTON_7, left to Xiaomi).
    // The Numpad codes are what `adb shell input keyevent` can inject for testing.
    DoublePress("Double press", setOf(KeyEvent.KEYCODE_BUTTON_8, KeyEvent.KEYCODE_NUMPAD_ENTER), PenAction.ToggleEraser),
    SlideUp("Slide up", setOf(KeyEvent.KEYCODE_BUTTON_9, KeyEvent.KEYCODE_NUMPAD_9), PenAction.NextColor),
    SlideDown("Slide down", setOf(KeyEvent.KEYCODE_BUTTON_10, KeyEvent.KEYCODE_NUMPAD_3), PenAction.Undo);

    companion object { fun forKey(code: Int) = entries.firstOrNull { code in it.keyCodes } }
}

enum class PenAction(val label: String) {
    None("Nothing"), ToggleEraser("Toggle eraser"), Undo("Undo"), Redo("Redo"),
    NextColor("Next color"), CycleSize("Cycle pen size"), ThickerPen("Thicker pen"), ThinnerPen("Thinner pen"),
}

class GestureMap(private val prefs: SharedPreferences) {
    fun get(g: Gesture): PenAction =
        prefs.getString(g.name, null)?.let { n -> PenAction.entries.firstOrNull { it.name == n } } ?: g.default

    fun cycle(g: Gesture): PenAction {
        val next = PenAction.entries[(get(g).ordinal + 1) % PenAction.entries.size]
        prefs.edit().putString(g.name, next.name).apply()
        return next
    }

}
