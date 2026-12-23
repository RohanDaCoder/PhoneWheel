package me.rohandacoder.phonewheel.net

/** ETS2/ATS telemetry subset synced from the game via HELLO (SCS plugin subscriptions). */
data class TelemetrySnapshot(
    val available: Boolean,
    val flags: Int,
    val fuelL: Float,
    val fuelCap: Float,
    val fuelCons: Float,
    val routeM: Float,
)
