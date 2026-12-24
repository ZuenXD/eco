package app.eco.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SoundPrintTest {
    private val rate = SoundPrint.RATE

    /** Made-up tune: chords with harmonics, a bass and a beat. */
    private fun tune(seed: Int, seconds: Int, speed: Double = 1.0): FloatArray {
        val r = Random(seed); val step = 0.25
        val notes = List((seconds * speed / step).toInt() + 2) { List(3) { 110 * Math.pow(2.0, r.nextInt(36) / 12.0) } }
        val noise = Random(seed + 1)
        return FloatArray(seconds * rate) { i ->
            val t = i / rate.toDouble() * speed; val n = (t / step).toInt(); val at = t - n * step
            var v = 0.0
            for (f in notes[n]) for (h in 1..5) v += sin(2 * PI * f * h * t) / h * exp(-at * 4)
            if (n % 2 == 0) v += (noise.nextDouble() - 0.5) * exp(-at * 40) * 2
            (v / 8).toFloat()
        }
    }
    private fun print(s: FloatArray) = SoundPrint.of(s)

    @Test fun sameSoundInOtherQualityVolumeAndCut() {
        val a = tune(1, 20)
        val r = Random(9)
        // Quieter, noisier, muffled and starting 1.23 s later.
        var low = 0f
        val worse = FloatArray(15 * rate) { i -> low += 0.6f * (a[i + (1.23 * rate).toInt()] * 0.4f - low); low + (r.nextFloat() - 0.5f) * 0.02f }
        assertTrue(print(a).sameSoundAs(print(worse))); assertTrue(print(worse).sameSoundAs(print(a)))
    }

    @Test fun differentTunesAreDifferent() {
        val prints = (1..14).map { print(tune(it * 31, 15)) }
        for (i in prints.indices) for (j in 0 until i) assertFalse("$i $j", prints[i].sameSoundAs(prints[j]))
    }

    @Test fun spedUpVersionIsNotARepeat() = assertFalse(print(tune(5, 15)).sameSoundAs(print(tune(5, 15, speed = 1.25))))

    @Test fun sharingOnlyAFragmentIsNotARepeat() {
        val a = tune(3, 20); val b = a.copyOf(6 * rate) + tune(4, 14)
        assertFalse(print(a).sameSoundAs(print(b)))
    }

    @Test fun silenceAndVeryShortSoundsNeverMatch() {
        assertFalse(print(FloatArray(10 * rate)).sameSoundAs(print(FloatArray(10 * rate))))
        val short = print(tune(1, 2)); assertFalse(short.sameSoundAs(short))
        assertEquals(0, print(FloatArray(10)).frames.size)
    }

    @Test fun survivesStorage() { val p = print(tune(2, 6)); assertArrayEquals(p.frames, SoundPrint.fromBytes(p.toBytes()).frames) }

    @Test fun marksTheNewerCopiesAndComparesOnce() {
        val x = print(tune(1, 8)); val y = print(tune(2, 8))
        val prints = mapOf("new" to x, "other" to y, "old" to x, "newest" to x)
        val tracks = listOf("newest" to 9L, "new" to 5L, "other" to 3L, "old" to 1L, "noprint" to 0L).map { (id, at) -> Track(id, id, "", "$id.audio", addedAt = at) }
        val r = Repeats().refresh(tracks) { prints[it.id] }
        assertEquals(mapOf("new" to "old", "newest" to "old"), r.originals)
        val heard = tracks.filter { it.id != "noprint" }
        assertEquals(r, r.refresh(heard) { error("compared again") })
        // What could not be read before gets another chance.
        assertEquals("other", r.refresh(tracks) { if (it.id == "noprint") y else prints[it.id] }.originals["noprint"])
        // Without the original, the oldest copy takes its place.
        assertEquals(mapOf("newest" to "new"), r.refresh(tracks.filter { it.id != "old" }) { prints[it.id] }.originals)
        assertTrue(r.refresh(tracks.filter { it.id in listOf("old", "other") }) { prints[it.id] }.originals.isEmpty())
    }
}
