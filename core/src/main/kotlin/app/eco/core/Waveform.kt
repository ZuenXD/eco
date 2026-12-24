package app.eco.core

import kotlin.math.pow
import kotlin.math.sqrt

const val WAVE_BARS = 80

/** Heights, 0 to 255, of the [bars] that picture a sound, from its loudness over time ([levels], any number of them). */
fun waveform(levels: FloatArray, bars: Int = WAVE_BARS): ByteArray {
    if (levels.isEmpty()) return ByteArray(bars)
    val loud = FloatArray(bars) { b ->
        val from = (b.toLong() * levels.size / bars).toInt()
        val to = ((b + 1L) * levels.size / bars).toInt().coerceIn(from + 1, maxOf(from + 1, levels.size))
        var sum = 0.0
        for (i in from until to) { val v = levels[minOf(i, levels.lastIndex)]; sum += v * v }
        sqrt(sum / (to - from)).toFloat()
    }
    val top = loud.max()
    if (top < 1e-4f) return ByteArray(bars)
    // Quiet passages are raised a little, as the ear does.
    return ByteArray(bars) { (255 * (loud[it] / top).pow(0.75f)).toInt().toByte() }
}
