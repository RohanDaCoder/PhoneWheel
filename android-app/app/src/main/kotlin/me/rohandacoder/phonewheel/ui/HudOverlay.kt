package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import me.rohandacoder.phonewheel.hud.HudConfig
import me.rohandacoder.phonewheel.hud.HudData
import kotlin.math.roundToInt

/**
 * Drive-mode HUD overlay: draws every visible element centered at its
 * fractional screen position. Z-order = element list order (last on top).
 * The overlay consumes no touch input — buttons underneath stay usable.
 */
@Composable
fun HudOverlay(config: HudConfig, data: HudData, modifier: Modifier = Modifier) {
    Box(modifier) {
        for (el in config.elements) {
            if (!el.visible) continue
            key(el.id) {
                HudElementView(
                    element = el,
                    data = data,
                    modifier = Modifier.centerAtFraction(el.x, el.y),
                )
            }
        }
    }
}

/**
 * Full-canvas layout slot that places the measured content with its center
 * at (x, y) fractions of the available space. Keeps the element's real
 * footprint for hit-testing/positioning in the editor.
 */
internal fun Modifier.centerAtFraction(x: Float, y: Float): Modifier =
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val px = (x * w - p.width / 2f).roundToInt()
        val py = (y * h - p.height / 2f).roundToInt()
        layout(w, h) { p.place(px, py) }
    }
