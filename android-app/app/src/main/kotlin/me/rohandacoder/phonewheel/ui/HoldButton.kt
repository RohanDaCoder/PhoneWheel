package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class BtnStyle { Normal, Primary, Danger }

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
    blinkPhase: Boolean = true,
    onPress: () -> Unit,
    onRelease: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val effectivePressed = pressed || externalPressed
    val showBlink = blinking && effectivePressed && blinkPhase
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
