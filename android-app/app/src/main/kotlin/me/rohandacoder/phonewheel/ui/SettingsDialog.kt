package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.roundToInt

/** Settings dialog + HUD overlay toggle. */
@Composable
fun SettingsDialog(
    autoHardness: Boolean,
    maxDeg: Float,
    centerYFrac: Float,
    sizeFrac: Float,
    hudEnabled: Boolean,
    onHudEnabled: (Boolean) -> Unit,
    onAutoHardness: (Boolean) -> Unit,
    onMaxDeg: (Float) -> Unit,
    onCenterY: (Float) -> Unit,
    onSize: (Float) -> Unit,
    updateVersionText: String,
    updateStatusText: String,
    updateProgressPct: Int?,
    updateActionLabel: String?,
    onUpdateAction: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = AppColors.Panel,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.85f),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Text("SETTINGS", color = AppColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Speed-sensitive hardness", color = AppColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = autoHardness,
                        onCheckedChange = onAutoHardness,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppColors.Accent,
                            checkedTrackColor = AppColors.AccentDark,
                        ),
                    )
                }
                SliderRow("Full-lock angle", "${maxDeg.roundToInt()}°", maxDeg, 30f..90f, onMaxDeg)
                SliderRow("Wheel center Y", "${(centerYFrac * 100).roundToInt()}%", centerYFrac * 100f, 80f..130f) { onCenterY(it / 100f) }
                SliderRow("Wheel size", "${(sizeFrac * 100).roundToInt()}%", sizeFrac * 100f, 35f..80f) { onSize(it / 100f) }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Custom HUD overlay", color = AppColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = hudEnabled,
                        onCheckedChange = onHudEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AppColors.Accent,
                            checkedTrackColor = AppColors.AccentDark,
                        ),
                    )
                }
                Text(
                    "Use the HUD chip in the center panel to edit the overlay.",
                    color = AppColors.TextSecondary, fontSize = 12.sp,
                )
                Spacer(Modifier.height(16.dp))
                Text("APP UPDATE", color = AppColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Current: $updateVersionText", color = AppColors.TextSecondary, fontSize = 13.sp)
                Text(updateStatusText, color = AppColors.TextPrimary, fontSize = 12.sp)
                if (updateProgressPct != null) {
                    LinearProgressIndicator(progress = { updateProgressPct / 100f }, modifier = Modifier.fillMaxWidth())
                }
                if (updateActionLabel != null) {
                    TextButton(onClick = onUpdateAction) { Text(updateActionLabel, color = AppColors.Accent) }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(onClick = onReset, modifier = Modifier.weight(1f)) {
                        Text("RESET", color = AppColors.Red)
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("CLOSE", color = AppColors.TextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderRow(title: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Text("$title  $valueText", color = AppColors.TextSecondary, fontSize = 13.sp)
    Slider(
        value = value.coerceIn(range),
        onValueChange = onChange,
        valueRange = range,
        colors = SliderDefaults.colors(
            thumbColor = AppColors.Accent,
            activeTrackColor = AppColors.Accent,
        ),
    )
}
