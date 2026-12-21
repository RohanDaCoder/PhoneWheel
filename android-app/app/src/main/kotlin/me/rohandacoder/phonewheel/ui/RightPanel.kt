package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rohandacoder.phonewheel.R

/** Right column: cameras, dip/horn, indicators, brake/throttle pedals. */
@Composable
fun RightPanel(
    ilExternal: Boolean, ilBlink: Boolean, ilPhase: Boolean,
    hzBlink: Boolean,
    irExternal: Boolean, irBlink: Boolean, irPhase: Boolean,
    dipExternal: Boolean,
    onCam1Press: () -> Unit, onCam1Release: () -> Unit,
    onCam2Press: () -> Unit, onCam2Release: () -> Unit,
    onCam3Press: () -> Unit, onCam3Release: () -> Unit,
    onDipPress: () -> Unit, onDipRelease: () -> Unit,
    onHornPress: () -> Unit, onHornRelease: () -> Unit,
    onIndicatorLeft: () -> Unit,
    onHazard: () -> Unit,
    onIndicatorRight: () -> Unit,
    onBrakePress: () -> Unit, onBrakeRelease: () -> Unit,
    onThrottlePress: () -> Unit, onThrottleRelease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxHeight()
            .clip(RoundedCornerShape(8.dp)).background(AppColors.Panel)
            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp)),
    ) {
        HoldButton(
            "CAM 1", Modifier.weight(1f).fillMaxWidth().padding(start = 9.dp, end = 9.dp, top = 9.dp, bottom = 4.dp),
            fontSize = 16.sp, contentDesc = "Camera 1, hold",
            onPress = onCam1Press, onRelease = onCam1Release,
        )
        HoldButton(
            "CAM 2", Modifier.weight(1f).fillMaxWidth().padding(start = 9.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
            fontSize = 16.sp, contentDesc = "Camera 2, hold",
            onPress = onCam2Press, onRelease = onCam2Release,
        )
        HoldButton(
            "CAM 3", Modifier.weight(1f).fillMaxWidth().padding(start = 9.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
            fontSize = 16.sp, contentDesc = "Camera 3, hold",
            onPress = onCam3Press, onRelease = onCam3Release,
        )
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HoldButton(
                "DIP", Modifier.weight(1f).fillMaxHeight(),
                iconRes = R.drawable.ic_dip, fontSize = 11.sp, contentDesc = "Dipper flash, hold",
                externalPressed = dipExternal,
                onPress = onDipPress, onRelease = onDipRelease,
            )
            HoldButton(
                "HORN", Modifier.weight(1f).fillMaxHeight(),
                iconRes = R.drawable.ic_horn, fontSize = 11.sp, contentDesc = "Horn, hold",
                onPress = onHornPress, onRelease = onHornRelease,
            )
        }
        Row(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HoldButton(
                "", Modifier.weight(1f).fillMaxHeight(),
                iconRes = R.drawable.ic_indicator_left, contentDesc = "Left indicator, hold",
                externalPressed = ilExternal,
                blinking = ilBlink,
                blinkPhase = ilPhase,
                onPress = onIndicatorLeft, onRelease = {},
            )
            HoldButton(
                "", Modifier.weight(1f).fillMaxHeight(),
                iconRes = R.drawable.ic_hazard, contentDesc = "Hazard warning lights, hold",
                externalPressed = hzBlink,
                blinking = hzBlink,
                blinkPhase = ilPhase,
                onPress = onHazard, onRelease = {},
            )
            HoldButton(
                "", Modifier.weight(1f).fillMaxHeight(),
                iconRes = R.drawable.ic_indicator_right, contentDesc = "Right indicator, hold",
                externalPressed = irExternal,
                blinking = irBlink,
                blinkPhase = irPhase,
                onPress = onIndicatorRight, onRelease = {},
            )
        }
        Row(
            Modifier.fillMaxWidth().height(88.dp).padding(start = 9.dp, end = 9.dp, top = 4.dp, bottom = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PedalButton(
                R.drawable.brake, Modifier.weight(1f).fillMaxHeight(),
                contentDesc = "Brake, hold to brake",
                onPress = onBrakePress,
                onRelease = onBrakeRelease,
            )
            PedalButton(
                R.drawable.accelerator, Modifier.weight(1f).fillMaxHeight(),
                contentDesc = "Throttle, hold to accelerate",
                onPress = onThrottlePress,
                onRelease = onThrottleRelease,
            )
        }
    }
}
