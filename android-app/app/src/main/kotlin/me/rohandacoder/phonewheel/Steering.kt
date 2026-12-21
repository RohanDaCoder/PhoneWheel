package me.rohandacoder.phonewheel

/** Touch steering math (identical to pre-Compose Java). Pure functions: no UI state. */
object Steering {
    val GAIN = floatArrayOf(1.20f, 1.00f, 0.72f) // LOOSE / NORMAL / HEAVY
    val GAIN_LBL = arrayOf("LOOSE", "NORMAL", "HEAVY")
    const val LIMIT_DEG = 90f

    /** Fraction of speed-sensitive hardness active (0..1, 80 km/h = full). */
    fun speedFrac(autoHardness: Boolean, speedKmh: Int): Float {
        if (!autoHardness) return 0f
        val f = speedKmh / 80f
        return f.coerceIn(0f, 1f)
    }

    fun touchGain(autoHardness: Boolean, speedKmh: Int, gainIdx: Int): Float =
        0.90f * (1f - 0.74f * speedFrac(autoHardness, speedKmh)) * GAIN[gainIdx]

    fun speedSpring(autoHardness: Boolean, speedKmh: Int): Float =
        0.88f - 0.18f * speedFrac(autoHardness, speedKmh)
}
