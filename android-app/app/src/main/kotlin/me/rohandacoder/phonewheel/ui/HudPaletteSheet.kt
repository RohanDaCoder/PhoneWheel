package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rohandacoder.phonewheel.hud.HudElementType

/** Add-element palette: a list of every element type, tap to add one. */
@Composable
fun HudPaletteSheet(onAdd: (HudElementType) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp)) {
        Text("ADD ELEMENT", color = AppColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        for (type in HudElementType.entries) {
            HoldButton(
                text = type.label,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                fontSize = 11.sp,
                contentPadding = PaddingValues(vertical = 8.dp),
                onPress = { onAdd(type) },
                onRelease = {},
            )
        }
    }
}

/** Presets sheet: save current layout under a name; load/delete saved ones;
 *  import/export JSON config files. */
@Composable
fun HudPresetsSheet(
    presets: List<String>,
    onSave: (String) -> Unit,
    onLoad: (String) -> Unit,
    onDelete: (String) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp)) {
        Text("PRESETS (saved on this device)", color = AppColors.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            var name by remember { mutableStateOf("") }
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(AppColors.Btn)
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            ) {
                if (name.isEmpty()) {
                    Text("layout name", color = AppColors.TextSecondary, fontSize = 11.sp)
                }
                BasicTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            HoldButton(
                text = "SAVE",
                fontSize = 11.sp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                onPress = {
                    if (name.isNotBlank()) {
                        onSave(name)
                        name = ""
                    }
                },
                onRelease = {},
            )
        }
        if (presets.isEmpty()) {
            Text("No saved layouts yet.", color = AppColors.TextSecondary, fontSize = 11.sp)
        }
        for (p in presets) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    p,
                    color = AppColors.TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                HoldButton(
                    text = "LOAD",
                    fontSize = 10.sp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    onPress = { onLoad(p) },
                    onRelease = {},
                )
                Spacer(Modifier.width(6.dp))
                HoldButton(
                    text = "DEL",
                    style = BtnStyle.Danger,
                    fontSize = 10.sp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    onPress = { onDelete(p) },
                    onRelease = {},
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HoldButton(
                text = "IMPORT JSON",
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
                contentDesc = "Import a HUD layout from a JSON file",
                contentPadding = PaddingValues(vertical = 7.dp),
                onPress = onImport,
                onRelease = {},
            )
            HoldButton(
                text = "EXPORT JSON",
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
                contentDesc = "Export the current HUD layout to a JSON file",
                contentPadding = PaddingValues(vertical = 7.dp),
                onPress = onExport,
                onRelease = {},
            )
        }
    }
}
