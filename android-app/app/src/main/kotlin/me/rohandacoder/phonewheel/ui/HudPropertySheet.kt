package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rohandacoder.phonewheel.hud.colorToHex
import me.rohandacoder.phonewheel.hud.hexToColor
import me.rohandacoder.phonewheel.hud.HudElement
import java.util.Locale

/** Swatches offered for text/accent colors (ARGB Longs). */
private val SWATCHES = longArrayOf(
    0xFFE6EDF3, 0xFF34D399, 0xFFFBBF24, 0xFFEF4444, 0xFF8B98A8,
    0xFF60A5FA, 0xFFF472B6, 0xFF22D3EE, 0xFFFFFFFF,
)

/** Right-hand sheet of the HUD editor: properties of the selected element. */
@Composable
fun HudPropertySheet(
    element: HudElement,
    onChange: (HudElement) -> Unit,
    onDelete: () -> Unit,
    onFront: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                element.type.label.uppercase(Locale.US),
                color = AppColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(element.id, color = AppColors.TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }

        SwitchRow("Visible", element.visible) { onChange(element.copy(visible = it)) }
        SliderRow("Size", "${"%.1f".format(Locale.US, element.scale)}x", element.scale, 0.4f..3f) {
            onChange(element.copy(scale = it))
        }
        SliderRow("Opacity", "${(element.opacity * 100).toInt()}%", element.opacity, 0.15f..1f) {
            onChange(element.copy(opacity = it))
        }
        if (element.type.hasLabel) {
            SwitchRow("Label", element.showLabel) { onChange(element.copy(showLabel = it)) }
        }

        ColorSection("Text color", element.textColor) { onChange(element.copy(textColor = it)) }
        if (element.type.hasAccent) {
            ColorSection("On color", element.accentColor) { onChange(element.copy(accentColor = it)) }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SheetButton("FRONT", Modifier.weight(1f)) { onFront() }
            SheetButton("BACK", Modifier.weight(1f)) { onBack() }
            SheetButton("DELETE", Modifier.weight(1f), danger = true) { onDelete() }
        }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = AppColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = AppColors.Accent, checkedTrackColor = AppColors.AccentDark),
        )
    }
}

@Composable
private fun SliderRow(title: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text("$title  $valueText", color = AppColors.TextSecondary, fontSize = 12.sp)
        Slider(
            value = value.coerceIn(range),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth().height(34.dp),
            colors = SliderDefaults.colors(thumbColor = AppColors.Accent, activeTrackColor = AppColors.Accent),
        )
    }
}

@Composable
private fun ColorSection(title: String, color: Long, onPick: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(title, color = AppColors.TextSecondary, fontSize = 12.sp)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (sw in SWATCHES) {
                    val selected = sw == color
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(sw))
                            .then(
                                if (selected) Modifier.border(2.dp, AppColors.Accent, CircleShape)
                                else Modifier.border(1.dp, AppColors.PanelStroke, CircleShape),
                            )
                            .semantics { contentDescription = "Pick color ${colorToHex(sw)}" }
                            .pressable(onPress = { onPick(sw) }, onRelease = {}, onPressedChange = {}),
                    )
                }
            }
            HexField(color, onPick)
        }
    }
}

/** Free-form hex input (RRGGBB / AARRGGBB). Applies on every valid parse. */
@Composable
private fun HexField(color: Long, onPick: (Long) -> Unit) {
    var text by remember { mutableStateOf(colorToHex(color).removePrefix("#")) }
    LaunchedEffect(color) {
        if (hexToColor(text, Long.MIN_VALUE) != color) {
            text = colorToHex(color).removePrefix("#")
        }
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(AppColors.Btn)
            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val clean = raw.filter { it.isLetterOrDigit() }.take(8)
                text = clean
                if (clean.length == 6 || clean.length == 8) {
                    val v = clean.toLongOrNull(16)
                    if (v != null) {
                        onPick(if (clean.length == 6) 0xFF000000L or v else v)
                    }
                }
            },
            textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace),
            singleLine = true,
            modifier = Modifier.width(72.dp).semantics { contentDescription = "Custom color hex" },
        )
    }
}

@Composable
private fun SheetButton(text: String, modifier: Modifier = Modifier, danger: Boolean = false, onPress: () -> Unit) {
    HoldButton(
        text = text,
        modifier = modifier,
        style = if (danger) BtnStyle.Danger else BtnStyle.Normal,
        fontSize = 11.sp,
        contentPadding = PaddingValues(vertical = 7.dp),
        onPress = onPress,
        onRelease = {},
    )
}
