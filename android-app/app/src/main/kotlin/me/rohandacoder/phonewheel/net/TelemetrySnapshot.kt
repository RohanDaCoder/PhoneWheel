package me.rohandacoder.phonewheel.net

/** ETS2 telemetry subset synced from the bridge (SimTelemetryETS2 rev5). */
data class TelemetrySnapshot(
    val available: Boolean,
    val flags: Int,
    val fuelL: Float,
    val fuelCap: Float,
    val fuelCons: Float,
    val routeM: Float,
)
