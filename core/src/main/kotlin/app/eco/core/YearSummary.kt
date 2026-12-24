package app.eco.core

import java.time.Instant
import java.time.ZoneId

/** A sound in the summary: how long it was heard, and about how many times that is. */
data class HeardSound(val track: Track, val ms: Long) {
    val minutes get() = ms / 60_000
    val times get() = (ms.toDouble() / track.durationMs.coerceAtLeast(1_000)).toInt().coerceAtLeast(1)
}

/** A year at a glance. Sounds that were deleted count for [minutes], but cannot be shown among the [top] ones. */
data class YearSummary(
    val year: Int,
    val minutes: Long,
    val top: List<HeardSound>,
    /** Most heard artist and the time spent on them. */
    val artist: Pair<String, Long>?,
    val saved: Int,
)

fun yearSummary(library: Library, listening: Listening, year: Int, zone: ZoneId = ZoneId.systemDefault(), notArtists: Set<String> = emptySet()): YearSummary {
    val heard = listening.soundTotals(year).mapNotNull { (id, ms) -> library.track(id)?.let { HeardSound(it, ms) } }
        // Less than five seconds is a slip of the finger.
        .filter { it.ms >= 5_000 }.sortedByDescending { it.ms }
    val artist = heard.filter { it.track.artist !in notArtists }.groupBy { it.track.artist }
        .mapValues { (_, l) -> l.sumOf { it.ms } }.maxByOrNull { it.value }
    return YearSummary(
        year = year,
        minutes = listening.minutes(year),
        top = heard.take(5),
        artist = artist?.toPair(),
        saved = library.tracks.count { it.addedAt > 0 && Instant.ofEpochMilli(it.addedAt).atZone(zone).year == year },
    )
}
