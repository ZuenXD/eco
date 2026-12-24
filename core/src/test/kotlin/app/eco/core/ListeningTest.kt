package app.eco.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime

class ListeningTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, madrid).toInstant().toEpochMilli()
    private val minute = 60_000L

    @Test fun addsUpWithinTheYear() {
        val l = Listening().add(10 * minute, at(2026, 5, 1, 12, 0), madrid).add(5 * minute, at(2026, 8, 1, 12, 0), madrid)
        assertEquals(15, l.minutes(2026)); assertEquals(0, l.minutes(2027))
    }

    @Test fun splitsListeningAcrossNewYearInLocalTime() {
        val l = Listening().add(30 * minute, at(2027, 1, 1, 0, 10), madrid)
        assertEquals(20, l.minutes(2026)); assertEquals(10, l.minutes(2027))
    }

    @Test fun shortStretchesAreNotLost() {
        var l = Listening()
        repeat(6) { l = l.add(30_500, at(2026, 5, 1, 12, 0), madrid) }
        assertEquals(3, l.minutes(2026))
    }

    @Test fun ignoresImpossibleAmounts() =
        assertEquals(Listening(), Listening().add(0, at(2026, 1, 5, 0, 0), madrid).add(-5, at(2026, 1, 5, 0, 0), madrid))

    @Test fun earlierYearsNewestFirstWithoutTheCurrentOne() {
        val l = Listening(mapOf(2026 to 10_000 * minute, 2028 to 5 * minute, 2027 to 7 * minute))
        assertEquals(listOf(2027 to 7L, 2026 to 10_000L), l.earlier(2028))
    }

    @Test fun savesAndLoads() {
        val f = File(Files.createTempDirectory("eco").toFile(), "listening.json")
        val l = Listening(mapOf(2026 to 90_000L))
        ListeningFile(f).save(l)
        assertEquals(l, ListeningFile(f).load())
        f.parentFile.deleteRecursively()
    }
}
