package uk.co.jwgardenservices.crm.ui.common

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * A short tick when something is saved: logged, booked, sent, paid. Felt
 * through gloves or with the phone half out of a pocket, so a tap is known to
 * have worked without looking. Follows the phone's own touch-vibration setting.
 */
@Composable
fun rememberConfirmHaptic(): () -> Unit {
    val view = LocalView.current
    return remember(view) {
        {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
            )
        }
    }
}
