package app.eco.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** How a sound is played instead of as it was saved. The file itself is never touched, so there is always a way back. */
@Serializable
data class Adjust(
    val speed: Float = 1f,
    /** Semitones away from the original. With none, the tone goes along with the speed, as in a sped up or a slowed. */
    val tone: Float? = null,
    val startMs: Long = 0,
    /** Where it stops, or the end of the sound. */
    val endMs: Long? = null,
    /** 1 is as saved. */
    val volume: Float = 1f,
) {
    /** What the tone is multiplied by. */
    val pitch get() = tone?.let { 2f.pow(it / 12) } ?: speed
    val trimmed get() = startMs > 0 || endMs != null

    fun playedMs(durationMs: Long) = (((endMs ?: durationMs) - startMs).coerceAtLeast(0) / speed.toDouble()).roundToLong()

    /** Within what the players can do, or null when nothing would change. It may come from another device or from a file. */
    fun clean(durationMs: Long): Adjust? {
        if (!speed.isFinite() || !volume.isFinite() || tone?.isFinite() == false) return null
        val start = if (durationMs < MIN_MS) 0 else startMs.coerceIn(0, durationMs - MIN_MS)
        val end = endMs?.takeIf { durationMs >= MIN_MS }?.coerceIn(start + MIN_MS, durationMs)?.takeIf { it < durationMs }
        fun near(a: Float, b: Float) = abs(a - b) < 0.005f
        val s = speed.coerceIn(SPEEDS).let { if (near(it, 1f)) 1f else it }
        val v = volume.coerceIn(VOLUMES).let { if (near(it, 1f)) 1f else it }
        // At its own speed, following it or staying where it was are the same.
        val p = tone?.coerceIn(TONES)?.takeIf { s != 1f || !near(it, 0f) }
        return Adjust(s, p, start, end, v).takeIf { it != Adjust() }
    }

    companion object {
        val SPEEDS = 0.5f..2f
        val TONES = -12f..12f
        val VOLUMES = 0.1f..2f
        const val MIN_MS = 500L
    }
}

/** The part of a picture between two moments of the sound, from 0 to 1, with as many bars as the whole. */
fun waveBetween(wave: ByteArray, from: Float, to: Float): ByteArray =
    ByteArray(wave.size) { i -> wave[((from + (to - from) * (i + 0.5f) / wave.size) * wave.size).toInt().coerceIn(wave.indices)] }
