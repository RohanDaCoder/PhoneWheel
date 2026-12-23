package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.rohandacoder.phonewheel.hud.HudData
import me.rohandacoder.phonewheel.hud.HudStore
import me.rohandacoder.phonewheel.hud.HudConfig
import me.rohandacoder.phonewheel.hud.newHudElement

private enum class HudSheet { NONE, ADD, PRESETS }

/**
 * Full-screen HUD editor: aspect-correct preview canvas (drag to move, tap to
 * select), right-hand sheet with element properties / add palette / presets,
 * and the top bar with reset + done. All mutations flow through [onChange]
 * (live-editing: MainActivity persists every change immediately).
 */
@Composable
fun HudEditorDialog(
    config: HudConfig,
    store: HudStore,
    message: String?,
    onChange: (HudConfig) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedId by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf(HudSheet.NONE) }
    var localMsg by remember { mutableStateOf<String?>(null) }
    var presets by remember { mutableStateOf(store.listPresets()) }
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val canvasOrigin = remember { mutableStateOf(Offset.Zero) }

    val dm = LocalContext.current.resources.displayMetrics
    val screenAspect = if (dm.heightPixels > 0) dm.widthPixels.toFloat() / dm.heightPixels else 16f / 9f

    val currentConfig by rememberUpdatedState(config)
    val selected = config.elements.firstOrNull { it.id == selectedId }

    fun status(text: String?) {
        localMsg = text
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(AppColors.Bg)) {
            // ---- Top bar ----
            Row(
                Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "HUD EDITOR",
                    color = AppColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                ChipButton(
                    "ADD", fontSize = 10.sp, contentDesc = "Add HUD element",
                    onPress = {
                        selectedId = null
                        sheet = if (sheet == HudSheet.ADD) HudSheet.NONE else HudSheet.ADD
                    },
                    onRelease = {},
                )
                Spacer(Modifier.width(4.dp))
                ChipButton(
                    "PRESETS", fontSize = 10.sp, contentDesc = "Saved layouts, import and export",
                    onPress = {
                        selectedId = null
                        sheet = if (sheet == HudSheet.PRESETS) HudSheet.NONE else HudSheet.PRESETS
                        presets = store.listPresets()
                    },
                    onRelease = {},
                )
                Spacer(Modifier.width(4.dp))
                ChipButton(
                    "RESET", fontSize = 10.sp, contentDesc = "Reset HUD to default layout",
                    onPress = {
                        onReset()
                        selectedId = null
                        sheet = HudSheet.NONE
                        status("reset to default layout")
                    },
                    onRelease = {},
                )
                Spacer(Modifier.width(4.dp))
                ChipButton(
                    "DONE", fontSize = 10.sp, contentDesc = "Close HUD editor",
                    onPress = onDismiss, onRelease = {},
                )
            }

            // ---- Body: preview canvas + right sheet ----
            Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
                Box(Modifier.weight(1.45f).fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .aspectRatio(screenAspect)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AppColors.Bg)
                            .border(1.dp, AppColors.PanelStroke, RoundedCornerShape(8.dp))
                            .onGloballyPositioned { c ->
                                canvasSize = c.size
                                canvasOrigin.value = c.boundsInRoot().topLeft
                            },
                    ) {
                        for (el in config.elements) {
                            key(el.id) {
                                HudElementView(
                                    element = el,
                                    data = HudData.DEMO,
                                    modifier = Modifier.centerAtFraction(el.x, el.y),
                                    selected = el.id == selectedId,
                                    ghost = !el.visible,
                                    onBounds = { id, r -> bounds[id] = r },
                                )
                            }
                        }
                        // Gesture layer: tap selects, drag moves the selected element.
                        Box(
                            Modifier
                                .matchParentSize()
                                .pointerInput(Unit) {
                                    detectTapGestures { off ->
                                        val root = off + canvasOrigin.value
                                        val hit = currentConfig.elements.reversed()
                                            .firstOrNull { el -> bounds[el.id]?.contains(root) == true }
                                        selectedId = hit?.id
                                        if (hit != null) sheet = HudSheet.NONE
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { off ->
                                            val root = off + canvasOrigin.value
                                            val hit = currentConfig.elements.reversed()
                                                .firstOrNull { el -> bounds[el.id]?.contains(root) == true }
                                            selectedId = hit?.id
                                            if (hit != null) sheet = HudSheet.NONE
                                        },
                                        onDrag = { change, amount ->
                                            val id = selectedId
                                            if (id == null) {
                                                change.consume()
                                                return@detectDragGestures
                                            }
                                            val el = currentConfig.elements.firstOrNull { it.id == id }
                                            if (el == null || canvasSize.width == 0 || canvasSize.height == 0) {
                                                change.consume()
                                                return@detectDragGestures
                                            }
                                            val nx = (el.x + amount.x / canvasSize.width).coerceIn(0.02f, 0.98f)
                                            val ny = (el.y + amount.y / canvasSize.height).coerceIn(0.02f, 0.98f)
                                            if (nx != el.x || ny != el.y) {
                                                onChange(currentConfig.updateElement(id) { it.copy(x = nx, y = ny) })
                                            }
                                            change.consume()
                                        },
                                    )
                                },
                        )
                    }
                }

                // ---- Right sheet ----
                Box(Modifier.weight(1f).fillMaxSize().padding(start = 8.dp)) {
                    when {
                        selected != null -> HudPropertySheet(
                            element = selected,
                            onChange = { el -> onChange(currentConfig.updateElement(el.id) { el }) },
                            onDelete = {
                                onChange(currentConfig.removeElement(selected.id))
                                selectedId = null
                            },
                            onFront = { onChange(currentConfig.moveElementToFront(selected.id)) },
                            onBack = { onChange(currentConfig.moveElementToBack(selected.id)) },
                        )
                        sheet == HudSheet.ADD -> HudPaletteSheet(
                            onAdd = { type ->
                                val el = newHudElement(type, 0.5f, 0.5f, currentConfig.elements)
                                onChange(currentConfig.addElement(el))
                                selectedId = el.id
                                sheet = HudSheet.NONE
                            },
                        )
                        sheet == HudSheet.PRESETS -> HudPresetsSheet(
                            presets = presets,
                            onSave = { name ->
                                val err = store.savePreset(name, currentConfig)
                                presets = store.listPresets()
                                status(err ?: "saved \"${name.trim()}\"")
                            },
                            onLoad = { name ->
                                val res = store.loadPreset(name)
                                val cfg = res.config
                                if (cfg != null) {
                                    onChange(cfg)
                                    status("loaded \"${cfg.name}\"" + if (res.skipped > 0) " (${res.skipped} skipped)" else "")
                                } else {
                                    status(res.error)
                                }
                            },
                            onDelete = { name ->
                                store.deletePreset(name)
                                presets = store.listPresets()
                            },
                            onImport = onImport,
                            onExport = onExport,
                        )
                        else -> Column(Modifier.fillMaxSize().padding(top = 10.dp)) {
                            Text(
                                "Tap an element to edit it. Drag on the canvas to move it.",
                                color = AppColors.TextSecondary, fontSize = 11.sp,
                            )
                            Text(
                                "ADD creates elements, PRESETS saves/loads layouts, including JSON file import/export.",
                                color = AppColors.TextSecondary, fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            // ---- Status line ----
            Text(
                localMsg ?: message ?: "editing \"${config.name}\" · ${config.elements.size} elements",
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                color = AppColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                maxLines = 1, softWrap = false,
            )
        }
    }
}
