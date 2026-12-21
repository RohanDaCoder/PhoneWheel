package me.rohandacoder.phonewheel.net

/** Mutable drive inputs written by the UI layer, read by [PhoneWheelClient]. No UI types. */
class DriveControls {
    @Volatile var angleDeg: Float = 0f
    @Volatile var throttle: Float = 0f
    @Volatile var brake: Float = 0f
    @Volatile var btnMask: Int = 0
    /** Wired by the client: mark dirty + wake the sender thread. */
    @Volatile var kickAction: (() -> Unit)? = null
    fun kick() { kickAction?.invoke() }
}
