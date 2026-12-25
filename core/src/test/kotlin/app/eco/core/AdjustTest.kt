package app.eco.core

import app.eco.core.sync.Operation
import app.eco.core.sync.apply
import app.eco.core.sync.fromComputer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AdjustTest {
    private val lib = Library(listOf(Track("f-a", "A", "Ana", "f-a.audio", durationMs = 20_000, addedAt = 1)))

    @Test fun theToneFollowsTheSpeedUnlessTold() {
        assertEquals(1.25f, Adjust(1.25f).pitch, 0f); assertEquals(1f, Adjust(1.25f, tone = 0f).pitch, 0f); assertEquals(2f, Adjust(tone = 12f).pitch, 1e-4f)
    }

    @Test fun lastsWhatIsPlayed() {
        assertEquals(20_000, lib.tracks[0].playedMs)
        assertEquals(8_000, lib.adjust("f-a", Adjust(1.25f, startMs = 5_000, endMs = 15_000)).tracks[0].playedMs)
        assertEquals(30_000, Adjust(0.5f, startMs = 5_000).playedMs(20_000))
    }

    @Test fun onlyWhatCanBePlayedIsKept() {
        fun clean(a: Adjust) = a.clean(20_000)
        assertNull(clean(Adjust())); assertNull(clean(Adjust(1.001f, 0f, 0, 20_000, 0.999f))); assertNull(clean(Adjust(Float.NaN)))
        assertEquals(Adjust(2f, -12f, 0, null, 2f), clean(Adjust(9f, -40f, -5, 99_000, 7f)))
        assertEquals(Adjust(startMs = 19_500), clean(Adjust(startMs = 50_000, endMs = 3)))
        assertEquals(Adjust(startMs = 4_000, endMs = 4_500), clean(Adjust(startMs = 4_000, endMs = 1_000)))
        assertEquals(Adjust(1.5f, tone = 0f), clean(Adjust(1.5f, tone = 0f)))
        assertEquals(Adjust(1.5f), Adjust(1.5f, startMs = 100, endMs = 200).clean(0))
    }

    @Test fun comesFromTheComputer() {
        val json = """{"type":"adjust","trackId":"f-a","adjust":{"speed":9.0,"startMs":1000}}"""
        val op = Json.decodeFromString(Operation.serializer(), json)
        assertEquals(Adjust(2f, startMs = 1_000), lib.apply(op).tracks[0].adjust)
        assertNull(lib.apply(op).apply(Json.decodeFromString(Operation.serializer(), """{"type":"adjust","trackId":"f-a","adjust":null}""")).tracks[0].adjust)
        assertEquals(Adjust(0.5f), lib.tracks[0].copy(adjust = Adjust(0.1f)).fromComputer(5)!!.adjust)
    }

    @Test fun picturesOnlyThePartThatIsPlayed() {
        val wave = ByteArray(80) { it.toByte() }
        assertArrayEquals(wave, waveBetween(wave, 0f, 1f))
        val half = waveBetween(wave, 0.5f, 1f)
        assertEquals(80, half.size); assertEquals(40, half.first().toInt()); assertEquals(79, half.last().toInt())
    }
}
