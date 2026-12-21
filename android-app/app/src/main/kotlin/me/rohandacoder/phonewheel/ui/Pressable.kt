package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

internal fun Modifier.pressable(
    onPress: () -> Unit,
    onRelease: () -> Unit,
    onPressedChange: (Boolean) -> Unit,
): Modifier = pointerInput(Unit) {
    detectTapGestures(onPress = {
        onPressedChange(true)
        onPress()
        try { awaitRelease() } finally { onPressedChange(false); onRelease() }
    })
}
