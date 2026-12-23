package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rohandacoder.phonewheel.R
import me.rohandacoder.phonewheel.net.Protocol
import me.rohandacoder.phonewheel.net.TelemetrySnapshot
import java.util.Locale

/** Center column: link bar, HUD chip, angle/speed readouts (hidden when the custom
 *  HUD overlay is enabled), telemetry strip, gain/stream row. */
@Composable
fun CenterPanel(
    linkText: String,
    linkColor: Color,
    readoutText: String,
    readoutColor: Color,
    speedKmh: Int,
    tel: TelemetrySnapshot,
    gainLabel: String,
    streaming: Boolean,
    hudEnabled: Boolean,
    onHudEditorPress: () -> Unit,
    onSettingsPress: () -> Unit,
    onF5Press: () -> Unit,
    onF5Release: () -> Unit,
    onProfilerPress: () -> Unit,
    onGainPress: () -> Unit,
    onStreamToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxHeight().padding(end = 8.dp)
            .clip(RoundedCornerShape(8.dp)).background(AppColors.Panel)
            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(start = 10.dp, end = 10.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.clip(RoundedCornerShape(6.dp)).background(AppColors.Btn)
                    .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(linkText, color = linkColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.padding(end = 4.dp))
            ChipButton(
                "⚙", fontSize = 16.sp, contentDesc = "Open settings",
                onPress = onSettingsPress, onRelease = {},
            )
            Spacer(Modifier.padding(end = 4.dp))
            ChipButton(
                "F5", contentDesc = "F5 route advisor, hold",
                onPress = onF5Press, onRelease = onF5Release,
            )
            Spacer(Modifier.padding(end = 4.dp))
            ChipButton(
                "PROF", contentDesc = "Open profiler",
                onPress = onProfilerPress, onRelease = {},
            )
            Spacer(Modifier.padding(end = 4.dp))
            ChipButton(
                "HUD", contentDesc = "Open HUD editor",
                onPress = onHudEditorPress, onRelease = {},
            )
            Spacer(Modifier.weight(1f))
        }

        Spacer(Modifier.weight(1f))
        if (!hudEnabled) {
            Text(
                readoutText, Modifier.fillMaxWidth(),
                color = readoutColor, fontSize = 46.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
            )
            Text(
                "$speedKmh km/h", Modifier.fillMaxWidth(),
                color = AppColors.TextPrimary, fontSize = 17.sp,
                fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
            )
            if (tel.available) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TelChip(R.drawable.ic_engine, "ENG", (tel.flags and Protocol.TF_ENGINE) != 0)
                    TelChip(R.drawable.ic_light, "LIGHT", (tel.flags and (Protocol.TF_LIGHT_PARK or Protocol.TF_LIGHT_LOW or Protocol.TF_LIGHT_HIGH)) != 0)
                    TelChip(R.drawable.ic_wiper, "WIPER", (tel.flags and Protocol.TF_WIPER) != 0)
                    Text(
                        "FUEL ${tel.fuelL.toInt()}/${tel.fuelCap.toInt()}L · ${String.format(Locale.US, "%.1f", tel.fuelCons)} L/100km · NAV ${String.format(Locale.US, "%.1f", tel.routeM / 1000f)} km",
                        Modifier.padding(start = 8.dp),
                        color = AppColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))

        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp).padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HoldButton(
                "GAIN: $gainLabel", Modifier.weight(1f).fillMaxHeight(),
                fontSize = 12.sp, contentDesc = "Steering mode wheel or tilt",
                onPress = onGainPress,
                onRelease = {},
            )
            HoldButton(
                "STREAM", Modifier.weight(1f).fillMaxHeight(),
                style = if (streaming) BtnStyle.Primary else BtnStyle.Normal,
                fontSize = 14.sp, contentDesc = "Toggle streaming",
                onPress = onStreamToggle,
                onRelease = {},
            )
        }
    }
}

@Composable
private fun TelChip(iconRes: Int, label: String, on: Boolean) {
    Row(
        Modifier.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(iconRes), null,
            tint = if (on) AppColors.Accent else AppColors.TextSecondary.copy(alpha = 0.4f),
            modifier = Modifier.size(16.dp),
        )
        Text(
            label, Modifier.padding(start = 3.dp),
            color = if (on) AppColors.Accent else AppColors.TextSecondary.copy(alpha = 0.4f),
            fontSize = 10.sp, fontWeight = FontWeight.Bold,
        )
    }
}
