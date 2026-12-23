package me.rohandacoder.phonewheel

import android.os.Handler
import android.os.Looper
import me.rohandacoder.phonewheel.net.DriveControls

/**
 * Registers a single 120 ms in-game click per tap: set the button bit, then
 * schedule its clear on the main looper. Re-tapping cancels and re-arms the
 * clear. Used by the indicators and the parking-brake pulse (identical
 * pattern, one implementation).
 */
class BitPulses(private val controls: DriveControls) {
    private val handler = Handler(Looper.getMainLooper())
    private val clears = HashMap<Int, Runnable>()

    fun pulse(bit: Int) {
        controls.btnMask = controls.btnMask or bit
        controls.kick()
        val clear = clears.getOrPut(bit) {
            Runnable {
                controls.btnMask = controls.btnMask and bit.inv()
                controls.kick()
            }
        }
        handler.removeCallbacks(clear)
        handler.postDelayed(clear, 120)
    }

    fun cancelAll() {
        clears.values.forEach { handler.removeCallbacks(it) }
    }
}
