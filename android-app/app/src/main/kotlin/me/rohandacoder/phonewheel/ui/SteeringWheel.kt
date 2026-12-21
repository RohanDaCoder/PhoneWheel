package me.rohandacoder.phonewheel.ui

import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private fun wrap180(a: Float): Float {
    var v = a
    while (v > 180f) v -= 360f
    while (v < -180f) v += 360f
    return v
}

/** Fraction of the texture image width spanned by the rim's outer diameter. */
private const val TEXTURE_RIM_FRACTION = 0.86f

/**
 * Steering wheel: Canvas (or textured) rim rotating with [angle], fixed
 * ticks/labels and a glowing deflection arc. Drag anywhere: raw pointer
 * angle deltas are reported via [onDragDelta] (caller applies gain/clamp).
 */
@Composable
fun SteeringWheel(
    angle: Float,
    active: Boolean,
    centerYFrac: Float,
    sizeFrac: Float,
    texture: Painter?,
    modifier: Modifier = Modifier,
    onDragDelta: (Float) -> Unit,
    onTouchStart: () -> Unit,
    onTouchEnd: () -> Unit,
) {
    val view = LocalView.current
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF5B6B7F.toInt()
            textAlign = Paint.Align.CENTER
        }
    }
    val labelTextSize = with(LocalDensity.current) { 11.dp.toPx() }

    Box(
        modifier
            .semantics { contentDescription = "Steering wheel, drag to steer in TOUCH mode" }
            .onGloballyPositioned { pos ->
                if (Build.VERSION.SDK_INT >= 29) {
                    val b = pos.boundsInWindow()
                    view.setSystemGestureExclusionRects(
                        listOf(Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())),
                    )
                }
            }
            .pointerInput(centerYFrac) {
                awaitPointerEventScope {
                    var id: PointerId? = null
                    var lastDeg = 0f
                    fun degOf(p: Offset): Float {
                        val cx = size.width / 2f
                        val cy = size.height * centerYFrac
                        return Math.toDegrees(atan2((p.y - cy).toDouble(), (p.x - cx).toDouble())).toFloat()
                    }
                    while (true) {
                        val e = awaitPointerEvent()
                        val tracked = e.changes.firstOrNull { it.id == id }
                        if (tracked == null) {
                            val down = e.changes.firstOrNull { it.changedToDown() }
                            if (down != null) {
                                id = down.id
                                lastDeg = degOf(down.position)
                                onTouchStart()
                                down.consume()
                            }
                            continue
                        }
                        when {
                            !tracked.pressed -> {
                                id = null
                                onTouchEnd()
                                tracked.consume()
                            }
                            tracked.pressed -> {
                                val cur = degOf(tracked.position)
                                onDragDelta(wrap180(cur - lastDeg))
                                lastDeg = cur
                                tracked.consume()
                            }
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height * centerYFrac
            val r = size.width * sizeFrac

            // Fixed tick ring
            for (d in -50..50 step 10) {
                val major = d % 30 == 0
                val rad = Math.toRadians((-90 + d).toDouble())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                drawLine(
                    color = if (major) Color(0xFF4A586A) else Color(0xFF3A4656),
                    start = Offset(cx + c * (r + 10f), cy + s * (r + 10f)),
                    end = Offset(cx + c * (r + if (major) 26f else 17f), cy + s * (r + if (major) 26f else 17f)),
                    strokeWidth = if (major) 5f else 3f,
                    cap = StrokeCap.Round,
                )
            }
            // Fixed labels
            labelPaint.textSize = labelTextSize
            val lblDeg = intArrayOf(-50, 0, 50)
            val lblTxt = arrayOf("−50", "0", "+50")
            for (i in 0..2) {
                val rad = Math.toRadians((-90 + lblDeg[i]).toDouble())
                val x = cx + cos(rad).toFloat() * (r + 40f)
                val y = cy + sin(rad).toFloat() * (r + 40f) + 4f
                drawContext.canvas.nativeCanvas.drawText(lblTxt[i], x, y, labelPaint)
            }
            // Deflection arc + glow
            val clamped = angle.coerceIn(-50f, 50f)
            val col = if (kotlin.math.abs(clamped) > 40f) Color(0xFFEF4444) else Color(0xFF34D399)
            val arcSize = Size(2f * (r + 11f), 2f * (r + 11f))
            val arcTopLeft = Offset(cx - r - 11f, cy - r - 11f)
            drawArc(
                color = col.copy(alpha = (if (active) 80 else 45) / 255f),
                startAngle = -90f, sweepAngle = clamped, useCenter = false,
                topLeft = arcTopLeft, size = arcSize,
                style = Stroke(width = if (active) 18f else 13f, cap = StrokeCap.Round),
            )
            drawArc(
                color = col,
                startAngle = -90f, sweepAngle = clamped, useCenter = false,
                topLeft = arcTopLeft, size = arcSize,
                style = Stroke(width = if (active) 8f else 7f, cap = StrokeCap.Round),
            )
            // Rotating wheel body
            if (texture != null) {
                val side = 2f * r / TEXTURE_RIM_FRACTION
                clipPath(Path().apply {
                    addOval(
                        androidx.compose.ui.geometry.Rect(
                            Offset(cx - r - 2f, cy - r - 2f),
                            Offset(cx + r + 2f, cy + r + 2f),
                        ),
                    )
                }) {
                    withTransform({ translate(cx, cy); rotate(angle, pivot = Offset.Zero); translate(-side / 2f, -side / 2f) }) {
                        with(texture) { draw(size = Size(side, side)) }
                    }
                }
                // Rim edge highlight so the black texture reads against the dark panel
                drawCircle(
                    color = Color.White.copy(alpha = 0.18f),
                    radius = r,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2f),
                )
            } else {
                withTransform({ translate(cx, cy); rotate(angle, pivot = Offset.Zero) }) {
                    drawCircle(
                        color = if (active) Color.White else Color(0xFFE6EDF3),
                        radius = r,
                        style = Stroke(width = 14f, cap = StrokeCap.Round),
                    )
                    drawCircle(
                        color = Color(0xFF2A3442),
                        radius = (r - 12f).coerceAtLeast(0f),
                        style = Stroke(width = 2f),
                    )
                    for (i in 0..2) {
                        withTransform({ rotate(i * 120f, pivot = Offset.Zero) }) {
                            drawLine(
                                color = Color(0xFF8B98A8),
                                start = Offset(0f, 0f),
                                end = Offset(0f, -r),
                                strokeWidth = 10f,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }
            // Hub + fixed top marker
            drawCircle(color = Color(0xFF1B222C), radius = 18f, center = Offset(cx, cy))
            drawCircle(
                color = col, radius = 18f, center = Offset(cx, cy),
                style = Stroke(width = 3f),
            )
            drawLine(
                color = Color(0xFFEF4444),
                start = Offset(cx, cy - r - 24f),
                end = Offset(cx, cy - r - 6f),
                strokeWidth = 6f,
                cap = StrokeCap.Round,
            )
        }
    }
}
