package app.eco.core

import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.sin

/**
 * Acoustic fingerprint: one 32-bit number every 46 ms. Each bit says whether the difference in energy between two
 * neighbouring pitch bands grew or shrank, which survives other encodings, volumes and trims, but not a change of speed.
 */
class SoundPrint(val frames: IntArray) {
    fun toBytes(): ByteArray = ByteBuffer.allocate(frames.size * 4).also { b -> frames.forEach(b::putInt) }.array()

    /** Whether most of the shorter sound is found, in order, inside the other. */
    fun sameSoundAs(other: SoundPrint): Boolean {
        val (short, long) = if (frames.size <= other.frames.size) frames to other.frames else other.frames to frames
        if (short.size < MIN_FRAMES) return false
        val places = HashMap<Int, MutableList<Int>>()
        long.forEachIndexed { i, v -> if (v != 0) places.getOrPut(v) { ArrayList(1) }.add(i) }
        // Equal numbers vote for how far apart both sounds are.
        val votes = HashMap<Int, Int>()
        short.forEachIndexed { i, v -> places[v]?.take(MAX_PLACES)?.forEach { votes.merge(it - i, 1, Int::plus) } }
        return votes.entries.sortedByDescending { it.value }.take(8).any { (shift, _) -> matches(short, long, shift) }
    }

    private fun matches(short: IntArray, long: IntArray, shift: Int): Boolean {
        val from = maxOf(0, -shift); val to = minOf(short.size, long.size - shift)
        val length = to - from
        if (length < maxOf(MIN_FRAMES, (short.size * MIN_SHARE).toInt())) return false
        var wrong = 0L; var used = 0
        for (i in from until to) {
            val a = short[i]; val b = long[i + shift]
            if (a == 0 && b == 0) continue
            wrong += Integer.bitCount(a xor b); used++
        }
        return used >= MIN_FRAMES && wrong < used * 32L * MAX_ERROR
    }

    companion object {
        const val RATE = 11_025
        private const val WINDOW = 4096
        private const val HOP = 512
        private const val BANDS = 33
        private const val MIN_FRAMES = 86 // 4 seconds
        private const val MIN_SHARE = 0.8
        private const val MAX_ERROR = 0.28
        private const val MAX_PLACES = 20

        fun fromBytes(bytes: ByteArray) = SoundPrint(ByteBuffer.wrap(bytes).let { b -> IntArray(bytes.size / 4) { b.getInt() } })

        /** [samples] are mono, between -1 and 1, at [RATE]. Silent stretches give 0. */
        fun of(samples: FloatArray): SoundPrint {
            if (samples.size < WINDOW) return SoundPrint(IntArray(0))
            val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / WINDOW)).toFloat() }
            val edges = IntArray(BANDS + 1) { i -> (exp(ln(300.0) + (ln(3000.0) - ln(300.0)) * i / BANDS) * WINDOW / RATE).toInt() }
            val fft = Fft(WINDOW)
            val re = FloatArray(WINDOW); val im = FloatArray(WINDOW)
            var before: DoubleArray? = null
            return SoundPrint(IntArray((samples.size - WINDOW) / HOP + 1) { n ->
                val at = n * HOP
                for (i in 0 until WINDOW) { re[i] = samples[at + i] * hann[i]; im[i] = 0f }
                fft.run(re, im)
                val energy = DoubleArray(BANDS) { b ->
                    var e = 0.0
                    for (k in edges[b] until maxOf(edges[b + 1], edges[b] + 1)) e += re[k].toDouble() * re[k] + im[k].toDouble() * im[k]
                    e
                }
                val last = before
                before = energy
                if (last == null || energy.sum() < 0.01) 0 else {
                    var bits = 0
                    for (b in 0 until 32) if (energy[b] - energy[b + 1] - (last[b] - last[b + 1]) > 0) bits = bits or (1 shl b)
                    bits
                }
            })
        }
    }

    private class Fft(private val n: Int) {
        private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
        private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }

        fun run(re: FloatArray, im: FloatArray) {
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
            }
            var size = 2
            while (size <= n) {
                val half = size / 2; val step = n / size
                for (start in 0 until n step size) for (k in 0 until half) {
                    val a = start + k; val b = a + half
                    val x = re[b] * c[k * step] - im[b] * s[k * step]
                    val y = re[b] * s[k * step] + im[b] * c[k * step]
                    re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
                }
                size *= 2
            }
        }
    }
}

/**
 * Which tracks repeat an older one ([originals]: repeated id to original id). The first of each group is never marked,
 * so everything marked can be deleted without losing the sound. Remembers what it has compared, to do it only once.
 */
@Serializable
data class Repeats(val compared: Set<String> = emptySet(), val originals: Map<String, String> = emptyMap()) {
    /** Forgets that [id] was compared, to do it again. */
    fun without(id: String) = Repeats(compared - id, originals - id)

    fun refresh(tracks: List<Track>, print: (Track) -> SoundPrint?): Repeats {
        val here = tracks.mapTo(mutableSetOf()) { it.id }
        val still = originals.filter { (copy, original) -> copy in here && original in here }.toMutableMap()
        // Copies of a deleted original have to be compared again among themselves.
        val done = compared.filterTo(mutableSetOf()) { it in here && (it !in originals || it in still) }
        val fresh = tracks.filter { it.id !in done }.sortedBy { it.addedAt }
        if (fresh.isEmpty()) return Repeats(done, still)
        val kept = tracks.filter { it.id in done && it.id !in still }.mapNotNullTo(mutableListOf()) { t -> print(t)?.let { t.id to it } }
        for (t in fresh) {
            // One that could not be listened to this time is left for the next.
            val p = print(t) ?: continue
            done += t.id
            val original = kept.firstOrNull { it.second.sameSoundAs(p) }
            if (original != null) still[t.id] = original.first else kept += t.id to p
        }
        return Repeats(done, still)
    }
}
