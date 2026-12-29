package com.ahmedsoliman.asmusic.core

/**
 * Picks the equalizer preset for whatever is playing the sound right now. The car
 * wins over other Bluetooth (a car is Bluetooth too), Bluetooth over a wired or USB
 * headset, and the phone speaker uses the user's own main preset (null). A blank
 * preference means "no special preset for this output".
 */
object OutputEq {

    // Subtractive only: keep headroom and leave the user's preset intact.
    fun adapt(bands: List<Int>, brightness: Float?, energy: Float?): List<Int> {
        if (brightness == null || energy == null || bands.size < 5) return bands
        return bands.mapIndexed { index, gain ->
            when {
                index >= bands.size - 3 && brightness > 0.70f -> gain - 2
                index < 3 && brightness < 0.25f -> gain - 1
                index < 2 && energy > 0.82f -> gain - 1
                else -> gain
            }
        }
    }

    enum class Output { CAR, BLUETOOTH, WIRED, SPEAKER }

    fun output(car: Boolean, bluetooth: Boolean, wired: Boolean): Output = when {
        car -> Output.CAR
        bluetooth -> Output.BLUETOOTH
        wired -> Output.WIRED
        else -> Output.SPEAKER
    }

    /** The preset name to use, or null for the user's main preset. */
    fun pick(out: Output, carEq: String, btEq: String, wiredEq: String): String? = when (out) {
        // a car with no preset of its own still gets the Bluetooth one, as before
        Output.CAR -> carEq.ifBlank { btEq }.ifBlank { null }
        Output.BLUETOOTH -> btEq.ifBlank { null }
        Output.WIRED -> wiredEq.ifBlank { null }
        Output.SPEAKER -> null
    }
}
