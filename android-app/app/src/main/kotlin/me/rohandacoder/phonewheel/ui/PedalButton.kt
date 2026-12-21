package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Full-cell pedal with photographic texture + label overlay. */
@Composable
fun PedalButton(
    textureRes: Int,
    modifier: Modifier = Modifier,
    contentDesc: String? = null,
    onPress: () -> Unit,
    onRelease: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(10.dp))
            .pressable(onPress, onRelease) { pressed = it }
            .then(if (contentDesc != null) Modifier.semantics { this.contentDescription = contentDesc } else Modifier),
    ) {
        Image(
            painterResource(textureRes), null,
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        if (pressed) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.12f)))
    }
}
