package app.eco.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/** Time spent listening, in milliseconds, kept apart for each calendar year: here ([years]) and on paired computers. */
@Serializable
data class Listening(val years: Map<Int, Long> = emptyMap(), val devices: Map<String, Map<Int, Long>> = emptyMap()) {
    /** Adds a stretch of [ms] that ended at [endedAt]. One that crosses New Year is shared between both years. */
    fun add(ms: Long, endedAt: Long, zone: ZoneId = ZoneId.systemDefault()): Listening {
        if (ms <= 0) return this
        val year = Instant.ofEpochMilli(endedAt).atZone(zone).year
        val newYear = Instant.ofEpochMilli(endedAt).atZone(zone).toLocalDate().withDayOfYear(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val thisYear = minOf(ms, endedAt - newYear)
        val next = if (thisYear > 0) copy(years = years + (year to (years[year] ?: 0) + thisYear)) else this
        return next.add(ms - thisYear, newYear - 1, zone)
    }

    fun total(year: Int): Long = (years[year] ?: 0) + devices.values.sumOf { it[year] ?: 0 }
    fun minutes(year: Int): Long = total(year) / 60_000

    /** Notes the running totals of another device. Totals only grow, so an old report changes nothing. */
    fun withDevice(id: String, theirs: Map<Int, Long>) = copy(devices = devices + (id to highest(devices[id].orEmpty(), theirs)))

    /** Totals per year without counting device [id]. */
    fun without(id: String): Map<Int, Long> =
        copy(devices = devices - id).let { rest -> rest.allYears().associateWith(rest::total) }

    fun merge(other: Listening): Listening = other.devices.entries
        .fold(copy(years = highest(years, other.years))) { l, (id, theirs) -> l.withDevice(id, theirs) }

    private fun allYears() = years.keys + devices.values.flatMap { it.keys }
    private fun highest(a: Map<Int, Long>, b: Map<Int, Long>) = (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }

    /** Every other year with something in it, newest first. */
    fun earlier(current: Int): List<Pair<Int, Long>> =
        allYears().filter { it != current }.sortedDescending().map { it to minutes(it) }
}
