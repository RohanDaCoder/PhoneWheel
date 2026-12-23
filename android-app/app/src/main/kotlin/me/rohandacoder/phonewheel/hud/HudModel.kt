package me.rohandacoder.phonewheel.hud

import androidx.compose.ui.graphics.Color

/**
 * HUD element types. Every type is fed from data the app already receives
 * (link HELLO telemetry, local control state); nothing here invents values.
 */
enum class HudElementType(
    val label: String,
    /** Whether the "label" property (unit/prefix/icon text) applies to this type. */
    val hasLabel: Boolean,
    /** Whether the accent/on color property applies (bars, chips, warning fill). */
    val hasAccent: Boolean,
) {
    ANGLE("Steering angle", false, false),
    SPEED("Speed", true, false),
    FUEL_BAR("Fuel bar", true, true),
    FUEL_TEXT("Fuel level", true, false),
    FUEL_CONS("Consumption", true, false),
    ROUTE("Route distance", true, false),
    THROTTLE_BAR("Throttle bar", true, true),
    BRAKE_BAR("Brake bar", true, true),
    PARK("Parking brake", true, true),
    INDICATOR_LEFT("Left indicator", true, true),
    INDICATOR_RIGHT("Right indicator", true, true),
    HAZARD("Hazard", true, true),
    ENGINE("Engine", true, true),
    LIGHTS("Lights", true, true),
    HIGH_BEAM("High beam", true, true),
    WIPER("Wipers", true, true),
}

/** Default HUD colors (ARGB Longs) mirrored from AppColors. */
const val HUD_DEFAULT_TEXT: Long = 0xFFE6EDF3
const val HUD_DEFAULT_ACCENT: Long = 0xFF34D399
const val HUD_RED: Long = 0xFFEF4444

/** One customizable HUD widget. [x]/[y] are the element center in [0,1] screen
 *  fractions; the list position is the z-order (last = frontmost). */
data class HudElement(
    val id: String,
    val type: HudElementType,
    val x: Float,
    val y: Float,
    val scale: Float = 1f,
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val textColor: Long = HUD_DEFAULT_TEXT,
    val accentColor: Long = HUD_DEFAULT_ACCENT,
    val showLabel: Boolean = true,
) {
    fun textColorCompose(): Color = Color(textColor)
    fun accentColorCompose(): Color = Color(accentColor)
}

/** A complete HUD layout. Element list order = draw order (z-order). */
data class HudConfig(val name: String, val elements: List<HudElement>) {
    fun updateElement(id: String, transform: (HudElement) -> HudElement): HudConfig =
        copy(elements = elements.map { if (it.id == id) transform(it) else it })

    fun removeElement(id: String): HudConfig = copy(elements = elements.filterNot { it.id == id })

    fun addElement(element: HudElement): HudConfig = copy(elements = elements + element)

    fun moveElementToFront(id: String): HudConfig = move(id, toFront = true)

    fun moveElementToBack(id: String): HudConfig = move(id, toFront = false)

    private fun move(id: String, toFront: Boolean): HudConfig {
        val el = elements.firstOrNull { it.id == id } ?: return this
        val rest = elements.filterNot { it.id == id }
        return if (toFront) copy(elements = rest + el) else copy(elements = listOf(el) + rest)
    }
}

/** Per-frame values the HUD renders. Built by MainActivity's 16 ms ticker
 *  (live) or the DEMO instance (editor preview). */
data class HudData(
    val angleDeg: Float,
    val speedKmh: Int,
    val telAvailable: Boolean,
    val fuelL: Float,
    val fuelCap: Float,
    val fuelCons: Float,
    val routeM: Float,
    val throttle: Float,
    val brake: Float,
    val parkOn: Boolean,
    val ilOn: Boolean,
    val irOn: Boolean,
    val hzOn: Boolean,
    val ilPhase: Boolean,
    val irPhase: Boolean,
    val engineOn: Boolean,
    val lightsOn: Boolean,
    val highBeamOn: Boolean,
    val wiperOn: Boolean,
) {
    companion object {
        /** Everything off — the state before the first ticker frame. */
        val ZERO = HudData(
            angleDeg = 0f, speedKmh = 0, telAvailable = false,
            fuelL = 0f, fuelCap = 0f, fuelCons = 0f, routeM = 0f,
            throttle = 0f, brake = 0f,
            parkOn = false, ilOn = false, irOn = false, hzOn = false,
            ilPhase = false, irPhase = false,
            engineOn = false, lightsOn = false, highBeamOn = false, wiperOn = false,
        )

        /** Static preview values so the editor shows every element in a live-looking state. */
        val DEMO = HudData(
            angleDeg = 12.5f,
            speedKmh = 82,
            telAvailable = true,
            fuelL = 340f,
            fuelCap = 600f,
            fuelCons = 32.4f,
            routeM = 412_000f,
            throttle = 0.62f,
            brake = 0.1f,
            parkOn = false,
            ilOn = true,
            irOn = false,
            hzOn = false,
            ilPhase = true,
            irPhase = false,
            engineOn = true,
            lightsOn = true,
            highBeamOn = false,
            wiperOn = false,
        )
    }
}

/** Stable element id: `<type-lowercase>-<n>` with n past any existing suffix. */
fun newElementId(type: HudElementType, existing: List<HudElement>): String {
    val prefix = "${type.name.lowercase()}-"
    var max = 0
    for (e in existing) {
        if (e.id.startsWith(prefix)) {
            e.id.removePrefix(prefix).toIntOrNull()?.let { if (it > max) max = it }
        }
    }
    return "$prefix${max + 1}"
}

/** New element with type-appropriate defaults (brake/park warn red, angle unlabeled). */
fun newHudElement(type: HudElementType, x: Float, y: Float, existing: List<HudElement>): HudElement =
    HudElement(
        id = newElementId(type, existing),
        type = type,
        x = x,
        y = y,
        accentColor = if (type == HudElementType.BRAKE_BAR || type == HudElementType.PARK) HUD_RED else HUD_DEFAULT_ACCENT,
        showLabel = type != HudElementType.ANGLE,
    )

/** Classic center-panel strip replicated as the stock layout. */
fun defaultHudConfig(): HudConfig = HudConfig(
    name = "Default",
    elements = listOf(
        HudElement(id = "angle-1", type = HudElementType.ANGLE, x = 0.52f, y = 0.35f),
        HudElement(id = "speed-1", type = HudElementType.SPEED, x = 0.52f, y = 0.44f),
        HudElement(id = "engine-1", type = HudElementType.ENGINE, x = 0.345f, y = 0.515f),
        HudElement(id = "lights-1", type = HudElementType.LIGHTS, x = 0.425f, y = 0.515f),
        HudElement(id = "wiper-1", type = HudElementType.WIPER, x = 0.495f, y = 0.515f),
        HudElement(id = "fuel_text-1", type = HudElementType.FUEL_TEXT, x = 0.615f, y = 0.515f),
        HudElement(id = "fuel_cons-1", type = HudElementType.FUEL_CONS, x = 0.52f, y = 0.565f, showLabel = false),
        HudElement(id = "route-1", type = HudElementType.ROUTE, x = 0.52f, y = 0.605f),
    ),
)
