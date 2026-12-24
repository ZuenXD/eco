package app.eco.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/** For each year, the time spent on each sound. */
typealias SoundTimes = Map<Int, Map<String, Long>>

/**
 * Time spent listening, in milliseconds, kept apart for each calendar year: here ([years], and [sounds] one by one)
 * and on paired computers ([devices] and [deviceSounds]).
 */
@Serializable
data class Listening(
    val years: Map<Int, Long> = emptyMap(),
    val devices: Map<String, Map<Int, Long>> = emptyMap(),
    val sounds: SoundTimes = emptyMap(),
    val deviceSounds: Map<String, SoundTimes> = emptyMap(),
) {
    /** Adds a stretch of [ms] of [sound] that ended at [endedAt]. One that crosses New Year is shared between both years. */
    fun add(ms: Long, endedAt: Long, zone: ZoneId = ZoneId.systemDefault(), sound: String? = null): Listening {
        if (ms <= 0) return this
        val end = Instant.ofEpochMilli(endedAt).atZone(zone)
        val year = end.year
        val newYear = end.toLocalDate().withDayOfYear(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val thisYear = minOf(ms, endedAt - newYear)
        val next = if (thisYear <= 0) this else copy(
            years = years + (year to (years[year] ?: 0) + thisYear),
            sounds = if (sound == null) sounds else {
                val heard = sounds[year].orEmpty()
                sounds + (year to heard + (sound to (heard[sound] ?: 0) + thisYear))
            })
        return next.add(ms - thisYear, newYear - 1, zone, sound)
    }

    fun total(year: Int): Long = (years[year] ?: 0) + devices.values.sumOf { it[year] ?: 0 }
    fun minutes(year: Int): Long = total(year) / 60_000

    /** Time spent on each sound in [year], everywhere. */
    fun soundTotals(year: Int): Map<String, Long> = (listOf(sounds) + deviceSounds.values).fold(emptyMap()) { all, one -> plus(all, one[year].orEmpty()) }

    /** Notes the running totals of another device. Totals only grow, so an old report changes nothing. */
    fun withDevice(id: String, theirs: Map<Int, Long>, theirSounds: SoundTimes = emptyMap()) = copy(
        devices = devices + (id to highest(devices[id].orEmpty(), theirs)),
        deviceSounds = if (theirSounds.isEmpty()) deviceSounds else deviceSounds + (id to highestSounds(deviceSounds[id].orEmpty(), theirSounds)))

    /** The same without what device [id] reported. */
    fun without(id: String) = copy(devices = devices - id, deviceSounds = deviceSounds - id)

    fun allTotals(): Map<Int, Long> = allYears().associateWith(::total)
    fun allSoundTotals(): SoundTimes = (sounds.keys + deviceSounds.values.flatMap { it.keys }).associateWith(::soundTotals)

    fun merge(other: Listening): Listening = (other.devices.keys + other.deviceSounds.keys)
        .fold(copy(years = highest(years, other.years), sounds = highestSounds(sounds, other.sounds))) { l, id ->
            l.withDevice(id, other.devices[id].orEmpty(), other.deviceSounds[id].orEmpty())
        }

    /** Every other year with something in it, newest first. */
    fun earlier(current: Int): List<Pair<Int, Long>> =
        allYears().filter { it != current }.sortedDescending().map { it to minutes(it) }

    private fun allYears() = years.keys + devices.values.flatMap { it.keys }
}

private fun <K> highest(a: Map<K, Long>, b: Map<K, Long>) = (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }
private fun <K> plus(a: Map<K, Long>, b: Map<K, Long>) = (a.keys + b.keys).associateWith { (a[it] ?: 0) + (b[it] ?: 0) }
private fun highestSounds(a: SoundTimes, b: SoundTimes) = (a.keys + b.keys).associateWith { highest(a[it].orEmpty(), b[it].orEmpty()) }
