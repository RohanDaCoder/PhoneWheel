package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rohandacoder.phonewheel.R

/** Left column: truck functions — handbrake switch, lights, steering wheel. */
@Composable
fun TruckPanel(
    handbrakeLatched: Boolean,
    lightsExternalPressed: Boolean,
    wheelAngle: Float,
    wheelActive: Boolean,
    centerYFrac: Float,
    sizeFrac: Float,
    onHandbrakePress: () -> Unit,
    onLightsPress: () -> Unit,
    onLightsRelease: () -> Unit,
    onWheelDragDelta: (Float) -> Unit,
    onWheelTouchStart: () -> Unit,
    onWheelTouchEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxHeight().padding(end = 8.dp)
            .clip(RoundedCornerShape(8.dp)).background(AppColors.Panel)
            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp)),
    ) {
        Text(
            "TRUCK",
            Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
            color = AppColors.TextSecondary,
            fontSize = 10.sp,
            letterSpacing = 0.18.sp,
            textAlign = TextAlign.Center,
        )
        Box(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 6.dp, vertical = 3.dp)) {
            HandbrakeButton(
                latchedOn = handbrakeLatched,
                modifier = Modifier.fillMaxSize(),
                onPress = onHandbrakePress,
                onRelease = {},
            )
        }
        Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp, vertical = 3.dp)) {
            HoldButton(
                "LIGHT", Modifier.fillMaxSize(),
                iconRes = R.drawable.ic_light, fontSize = 11.sp,
                contentDesc = "Lights, double-click for high beam latch",
                externalPressed = lightsExternalPressed,
                onPress = onLightsPress, onRelease = onLightsRelease,
            )
        }
        SteeringWheel(
            angle = wheelAngle,
            active = wheelActive,
            centerYFrac = centerYFrac,
            sizeFrac = sizeFrac,
            texture = painterResource(R.drawable.steering_wheel),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp).padding(bottom = 6.dp),
            onDragDelta = onWheelDragDelta,
            onTouchStart = onWheelTouchStart,
            onTouchEnd = onWheelTouchEnd,
        )
    }
}
