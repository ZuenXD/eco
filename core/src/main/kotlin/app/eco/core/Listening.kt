package app.eco.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/** Time spent listening, in milliseconds, kept apart for each calendar year. */
@Serializable
data class Listening(val years: Map<Int, Long> = emptyMap()) {
    /** Adds a stretch of [ms] that ended at [endedAt]. One that crosses New Year is shared between both years. */
    fun add(ms: Long, endedAt: Long, zone: ZoneId = ZoneId.systemDefault()): Listening {
        if (ms <= 0) return this
        val year = Instant.ofEpochMilli(endedAt).atZone(zone).year
        val newYear = Instant.ofEpochMilli(endedAt).atZone(zone).toLocalDate().withDayOfYear(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val thisYear = minOf(ms, endedAt - newYear)
        val next = if (thisYear > 0) copy(years = years + (year to (years[year] ?: 0) + thisYear)) else this
        return next.add(ms - thisYear, newYear - 1, zone)
    }

    fun minutes(year: Int): Long = (years[year] ?: 0) / 60_000

    /** Every other year with something in it, newest first. */
    fun earlier(current: Int): List<Pair<Int, Long>> =
        years.keys.filter { it != current }.sortedDescending().map { it to minutes(it) }
}
