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

    @Test fun soundsAreCountedPerYearAndDevice() {
        val l = Listening().add(30 * minute, at(2027, 1, 1, 0, 10), madrid, "a").add(minute, at(2027, 2, 1, 0, 0), madrid, "b")
            .withDevice("pc", mapOf(2027 to 5 * minute), mapOf(2027 to mapOf("a" to 5 * minute)))
        assertEquals(mapOf("a" to 20 * minute), l.soundTotals(2026))
        assertEquals(mapOf("a" to 15 * minute, "b" to minute), l.soundTotals(2027))
        assertEquals(l, l.merge(l)); assertEquals(l, l.withDevice("pc", mapOf(2027 to minute), mapOf(2027 to mapOf("a" to minute))))
        assertEquals(mapOf("a" to 10 * minute, "b" to minute), l.without("pc").allSoundTotals()[2027])
    }

    @Test fun readsFilesFromEarlierVersions() {
        val f = File(Files.createTempDirectory("eco").toFile(), "listening.json").apply { writeText("""{"years":{"2026":120000},"devices":{"pc":{"2026":60000}}}""") }
        assertEquals(3, ListeningFile(f).load().minutes(2026)); f.parentFile.deleteRecursively()
    }

    @Test fun summaryOfTheYear() {
        fun t(id: String, artist: String, y: Int) = Track(id, id, artist, "$id.audio", durationMs = 10_000, addedAt = at(y, 6, 1, 0, 0))
        val lib = Library((1..7).map { t("s$it", if (it < 3) "Ana" else "móvil", if (it == 7) 2025 else 2026) })
        var l = Listening()
        for (i in 1..7) l = l.add(i * minute, at(2026, 7, 1, 12, 0), madrid, "s$i")
        l = l.add(9 * minute, at(2026, 7, 1, 12, 0), madrid, "deleted").add(1_000, at(2026, 7, 1, 12, 0), madrid, "s1")
        val s = yearSummary(lib, l, 2026, madrid, notArtists = setOf("móvil"))
        assertEquals(37, s.minutes); assertEquals(listOf("s7", "s6", "s5", "s4", "s3"), s.top.map { it.track.id })
        assertEquals(42, s.top.first().times); assertEquals("Ana" to 3 * minute + 1000, s.artist); assertEquals(6, s.saved)
        val none = yearSummary(lib, l, 2030, madrid); assertTrue(none.top.isEmpty()); assertNull(none.artist)
    }
}
