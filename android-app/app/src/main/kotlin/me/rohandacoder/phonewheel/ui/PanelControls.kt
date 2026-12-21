package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import me.rohandacoder.phonewheel.R

/** Palette mirrored from res/values/colors.xml. */
object AppColors {
    val Bg = Color(0xFF0B0E13)
    val Panel = Color(0xFF151A21)
    val PanelStroke = Color(0xFF232B36)
    val Btn = Color(0xFF1B222C)
    val BtnPressed = Color(0xFF26313F)
    val Accent = Color(0xFF34D399)
    val AccentDark = Color(0xFF14532D)
    val Amber = Color(0xFFFBBF24)
    val Red = Color(0xFFEF4444)
    val RedDark = Color(0xFF7F1D1D)
    val TextPrimary = Color(0xFFE6EDF3)
    val TextSecondary = Color(0xFF8B98A8)
    val PrimaryBtn = Color(0xFF059669)
    val PrimaryBtnPressed = Color(0xFF10B981)
}

enum class BtnStyle { Normal, Primary, Danger }

private fun Modifier.pressable(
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

/** Hold-to-activate button: onPress while finger down, onRelease on up/cancel. */
@Composable
fun HoldButton(
    text: String,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    iconTint: Color = AppColors.TextPrimary,
    style: BtnStyle = BtnStyle.Normal,
    fontSize: TextUnit = 14.sp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    contentDesc: String? = null,
    externalPressed: Boolean = false,
    blinking: Boolean = false,
    onPress: () -> Unit,
    onRelease: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val effectivePressed = pressed || externalPressed
    var blinkOn by remember { mutableStateOf(true) }
    LaunchedEffect(blinking) {
        blinkOn = true
        while (blinking) { delay(450); blinkOn = !blinkOn }
    }
    val showBlink = blinking && effectivePressed && blinkOn
    val bg = when {
        showBlink -> AppColors.BtnPressed
        style == BtnStyle.Normal -> if (effectivePressed) AppColors.BtnPressed else AppColors.Btn
        style == BtnStyle.Primary -> if (effectivePressed) AppColors.PrimaryBtnPressed else AppColors.PrimaryBtn
        else -> if (effectivePressed) AppColors.Red else AppColors.RedDark
    }
    val fg = if (style == BtnStyle.Normal) AppColors.TextPrimary else Color.White
    val borderColor = if (showBlink) AppColors.Amber
        else if (effectivePressed && style == BtnStyle.Normal && !blinking) AppColors.Accent else AppColors.PanelStroke
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .pressable(onPress, onRelease) { pressed = it }
            .then(if (contentDesc != null) Modifier.semantics { this.contentDescription = contentDesc } else Modifier)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != null) {
                Icon(painterResource(iconRes), null, tint = if (showBlink) AppColors.Amber else iconTint, modifier = Modifier.size(18.dp))
                if (text.isNotEmpty()) Spacer(Modifier.width(6.dp))
            }
            if (text.isNotEmpty()) {
                Text(text, color = if (showBlink) AppColors.Amber else fg, fontSize = fontSize, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}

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
