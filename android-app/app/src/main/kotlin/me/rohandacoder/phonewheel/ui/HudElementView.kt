package me.rohandacoder.phonewheel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rohandacoder.phonewheel.R
import me.rohandacoder.phonewheel.hud.HUD_RED
import me.rohandacoder.phonewheel.hud.HudData
import me.rohandacoder.phonewheel.hud.HudElement
import me.rohandacoder.phonewheel.hud.HudElementType
import java.util.Locale
import kotlin.math.abs

/**
 * Renders one HUD element for [data]. Shared by the drive overlay and the
 * editor preview so the two can never drift. [onBounds] reports the element's
 * root-space bounds each layout pass (editor hit-testing); null disables it.
 * [selected] draws an edit frame; [ghost] renders a hidden element faintly so
 * it stays reachable in the editor.
 */
@Composable
fun HudElementView(
    element: HudElement,
    data: HudData,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    ghost: Boolean = false,
    onBounds: ((id: String, rect: androidx.compose.ui.geometry.Rect) -> Unit)? = null,
) {
    val s = element.scale
    val alpha = if (ghost) element.opacity * 0.2f else element.opacity
    Box(
        modifier
            .graphicsLayer { this.alpha = alpha }
            .onGloballyPositioned { c -> onBounds?.invoke(element.id, c.boundsInRoot()) },
    ) {
        when (element.type) {
            HudElementType.ANGLE -> {
                val col = if (abs(data.angleDeg) > 40f) AppColors.Red else element.textColorCompose()
                HudText(String.format(Locale.US, "%+.1f°", data.angleDeg), col, 46f * s, bold = true)
            }
            HudElementType.SPEED -> Row(verticalAlignment = Alignment.Bottom) {
                HudText("${data.speedKmh}", element.textColorCompose(), 26f * s, bold = true)
                if (element.showLabel) {
                    HudText(" km/h", element.textColorCompose().copy(alpha = 0.8f), 12f * s)
                }
            }
            HudElementType.FUEL_TEXT -> HudText(fuelText(data, element.showLabel), element.textColorCompose(), 12f * s)
            HudElementType.FUEL_CONS -> HudText(
                if (data.telAvailable) String.format(
                    Locale.US,
                    if (element.showLabel) "%.1f L/100km" else "%.1f",
                    data.fuelCons,
                ) else "--",
                element.textColorCompose(),
                12f * s,
            )
            HudElementType.ROUTE -> HudText(
                if (data.telAvailable) {
                    String.format(
                        Locale.US,
                        if (element.showLabel) "NAV %.1f km" else "%.1f km",
                        data.routeM / 1000f,
                    )
                } else "NAV --",
                element.textColorCompose(),
                12f * s,
            )
            HudElementType.FUEL_BAR -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (element.showLabel) {
                    HudText(
                        if (data.telAvailable) "FUEL ${data.fuelL.toInt()} L" else "FUEL --",
                        element.textColorCompose(),
                        9f * s,
                    )
                    Spacer(Modifier.height(2.dp * s))
                }
                HudBar(
                    fill = if (data.telAvailable && data.fuelCap > 0f) (data.fuelL / data.fuelCap).coerceIn(0f, 1f) else 0f,
                    horizontal = true,
                    lowFuel = data.telAvailable && data.fuelCap > 0f && data.fuelL / data.fuelCap < 0.15f,
                    element = element,
                    s = s,
                )
            }
            HudElementType.THROTTLE_BAR -> HudPedalBar(data.throttle, "THR", element, s)
            HudElementType.BRAKE_BAR -> HudPedalBar(data.brake, "BRK", element, s)
            HudElementType.PARK -> HudStatusChip(null, "PARK", data.parkOn, null, element, s)
            HudElementType.INDICATOR_LEFT -> HudStatusChip(
                R.drawable.ic_indicator_left, "IL", data.ilOn, data.ilPhase, element, s,
            )
            HudElementType.INDICATOR_RIGHT -> HudStatusChip(
                R.drawable.ic_indicator_right, "IR", data.irOn, data.irPhase, element, s,
            )
            HudElementType.HAZARD -> HudStatusChip(R.drawable.ic_hazard, "HZ", data.hzOn, data.ilPhase, element, s)
            HudElementType.ENGINE -> HudStatusChip(R.drawable.ic_engine, "ENG", data.engineOn, null, element, s)
            HudElementType.LIGHTS -> HudStatusChip(R.drawable.ic_light, "LIGHT", data.lightsOn, null, element, s)
            HudElementType.HIGH_BEAM -> HudStatusChip(R.drawable.ic_dip, "HI", data.highBeamOn, null, element, s)
            HudElementType.WIPER -> HudStatusChip(R.drawable.ic_wiper, "WIP", data.wiperOn, null, element, s)
        }
        if (selected) {
            Box(
                Modifier.matchParentSize()
                    .border(1.dp, AppColors.Accent, RectangleShape),
            )
        }
    }
}

private fun fuelText(data: HudData, withLabel: Boolean): String {
    if (!data.telAvailable) return if (withLabel) "FUEL --" else "--"
    val body = "${data.fuelL.toInt()}/${data.fuelCap.toInt()} L"
    return if (withLabel) "FUEL $body" else body
}

@Composable
private fun HudText(text: String, color: Color, sizeSp: Float, bold: Boolean = false) {
    Text(
        text,
        color = color,
        fontSize = sizeSp.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun HudBar(fill: Float, horizontal: Boolean, lowFuel: Boolean, element: HudElement, s: Float) {
    val w = if (horizontal) 140.dp * s else 16.dp * s
    val h = if (horizontal) 10.dp * s else 90.dp * s
    val track = element.textColorCompose().copy(alpha = 0.22f)
    val fillCol = if (lowFuel) Color(HUD_RED) else element.accentColorCompose()
    Box(
        Modifier.size(w, h)
            .clip(RoundedCornerShape(4.dp * s))
            .background(track),
        contentAlignment = if (horizontal) Alignment.CenterStart else Alignment.BottomCenter,
    ) {
        if (fill > 0f) {
            val fillMod = if (horizontal) {
                Modifier.fillMaxHeight().fillMaxWidth(fill)
            } else {
                Modifier.fillMaxWidth().fillMaxHeight(fill)
            }
            Box(fillMod.clip(RoundedCornerShape(4.dp * s)).background(fillCol))
        }
    }
}

@Composable
private fun HudPedalBar(value: Float, label: String, element: HudElement, s: Float) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HudBar(fill = value.coerceIn(0f, 1f), horizontal = false, lowFuel = false, element = element, s = s)
        if (element.showLabel) {
            Spacer(Modifier.height(2.dp * s))
            HudText(label, element.textColorCompose().copy(alpha = 0.8f), 9f * s)
        }
    }
}

@Composable
private fun HudStatusChip(
    iconRes: Int?,
    label: String?,
    on: Boolean,
    blinkPhase: Boolean?,
    element: HudElement,
    s: Float,
) {
    val lit = on && (blinkPhase ?: true)
    val border = if (lit) element.accentColorCompose() else AppColors.PanelStroke
    val content = if (lit) element.accentColorCompose() else element.textColorCompose().copy(alpha = 0.55f)
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp * s))
            .background(AppColors.Btn)
            .border(1.dp, border, RoundedCornerShape(6.dp * s))
            .padding(horizontal = 8.dp * s, vertical = 4.dp * s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(painterResource(iconRes), null, tint = content, modifier = Modifier.size(14.dp * s))
            if (!label.isNullOrEmpty()) Spacer(Modifier.width(4.dp * s))
        }
        if (!label.isNullOrEmpty()) {
            Text(
                label,
                color = content,
                fontSize = (10f * s).sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
