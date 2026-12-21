package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Small header chip used for link status / settings / F5. */
@Composable
fun ChipButton(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 11.sp,
    contentDesc: String? = null,
    onPress: () -> Unit,
    onRelease: () -> Unit,
) {
    HoldButton(
        text = text,
        modifier = modifier,
        fontSize = fontSize,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        contentDesc = contentDesc,
        onPress = onPress,
        onRelease = onRelease,
    )
}
