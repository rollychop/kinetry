package app.klabs.kinetry.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import app.klabs.kinetry.data.HapticsLevel

/**
 * B7's haptics through the view (no vibrate permission, and the phone's own haptics setting applies).
 * Light keeps the confirmations and rejections; Full adds the rest countdown ticks. Every haptic is
 * paired with something on screen.
 */
class Haptics(private val view: View, private val level: HapticsLevel) {
    /** Rest countdown at 3, 2, 1. Full only. */
    fun tick() {
        if (level == HapticsLevel.FULL) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** Set logged, rest over, hold done, PR. */
    fun confirm() {
        if (level == HapticsLevel.OFF) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun reject() {
        if (level == HapticsLevel.OFF) return
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
    }
}

@Composable
fun rememberHaptics(level: HapticsLevel): Haptics {
    val view = LocalView.current
    return remember(view, level) { Haptics(view, level) }
}
