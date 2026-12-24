package app.eco.core

import org.junit.Assert.*
import org.junit.Test

class WaveformTest {
    private fun heights(levels: FloatArray, bars: Int = WAVE_BARS) = waveform(levels, bars).map { it.toInt() and 0xFF }

    @Test fun followsTheLoudness() {
        val h = heights(FloatArray(1000) { if (it < 500) 0.1f else 0.4f }, 10)
        assertEquals(List(5) { h[0] }, h.take(5)); assertEquals(List(5) { 255 }, h.drop(5)); assertTrue(h[0] in 60..120)
    }

    @Test fun anyLengthGivesAllBars() {
        for (n in listOf(1, 3, 79, 80, 81, 5000)) assertEquals(List(WAVE_BARS) { 255 }, heights(FloatArray(n) { 0.2f }))
        assertEquals(List(WAVE_BARS) { 0 }, heights(FloatArray(0))); assertEquals(List(WAVE_BARS) { 0 }, heights(FloatArray(50)))
    }
}
