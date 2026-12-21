package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.rohandacoder.phonewheel.R

/** Parking-brake switch face: lit texture while [latchedOn], dim face otherwise (toggled per tap by caller). */
@Composable
fun HandbrakeButton(
    latchedOn: Boolean,
    modifier: Modifier = Modifier,
    onPress: () -> Unit,
    onRelease: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .pressable(onPress, onRelease) { pressed = it }
            .semantics { contentDescription = "Parking brake, press to toggle in game" },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(if (latchedOn) R.drawable.handbrake_on else R.drawable.handbrake_off),
            null,
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }
}
