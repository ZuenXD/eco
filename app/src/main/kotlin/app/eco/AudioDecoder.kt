package app.eco

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import app.eco.core.SoundPrint
import app.eco.core.waveform
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/** What Eco learns from listening to a sound: its fingerprint, from the first three minutes, and its picture. */
class Heard(val print: SoundPrint, val wave: ByteArray)

/** Empty when Android cannot decode [file]. */
fun listenTo(file: File): Heard = runCatching {
    val levels = FloatArrayList()
    val samples = decode(file, SoundPrint.RATE, SoundPrint.RATE * 180, levels)
    Heard(SoundPrint.of(samples), waveform(levels.toArray()))
}.getOrElse { Heard(SoundPrint(IntArray(0)), ByteArray(0)) }

private class FloatArrayList {
    private var data = FloatArray(1024); private var size = 0
    fun add(v: Float) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = v }
    fun toArray() = data.copyOf(size)
}

/** Twenty minutes are enough for a picture; whatever comes after is left out. */
private const val WAVE_LIMIT_US = 20 * 60 * 1_000_000L

/** Decodes to mono at [rate], averaging the samples that fall together, up to [limit]; [levels] gets the loudness every 50 ms of it all. */
private fun decode(file: File, rate: Int, limit: Int, levels: FloatArrayList): FloatArray {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        var out = FloatArray(rate * 60); var size = 0
        var sum = 0f; var count = 0; var phase = 0
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var from = format.getInteger(MediaFormat.KEY_SAMPLE_RATE); var float = false
        val info = MediaCodec.BufferInfo()
        var fed = false; var idle = 0
        var block = FloatArray(0); var shorts = ShortArray(0)
        var square = 0.0; var inLevel = 0; val perLevel = rate / 20
        while (true) {
            if (!fed) codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                if (n < 0 || extractor.sampleTime > WAVE_LIMIT_US) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
            }
            val i = codec.dequeueOutputBuffer(info, 5_000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) codec.outputFormat.let { f ->
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); from = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            }
            if (i < 0) { if (++idle > 2_000) throw IOException("El descodificador no responde"); continue }
            idle = 0
            val data = codec.getOutputBuffer(i)!!.order(ByteOrder.nativeOrder())
            data.position(info.offset); data.limit(info.offset + info.size)
            val n = info.size / (if (float) 4 else 2)
            if (block.size < n) { block = FloatArray(n); shorts = ShortArray(n) }
            if (float) data.asFloatBuffer().get(block, 0, n)
            else { data.asShortBuffer().get(shorts, 0, n); for (k in 0 until n) block[k] = shorts[k] / 32768f }
            var k = 0
            while (k + channels <= n) {
                var v = 0f
                for (c in 0 until channels) v += block[k++]
                sum += v / channels; count++; phase += rate
                if (phase >= from) {
                    phase -= from
                    val sample = sum / count
                    if (size < limit) { if (size == out.size) out = out.copyOf(out.size * 2); out[size++] = sample }
                    square += sample * sample
                    if (++inLevel == perLevel) { levels.add(kotlin.math.sqrt(square / perLevel).toFloat()); square = 0.0; inLevel = 0 }
                    sum = 0f; count = 0
                }
            }
            codec.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        return out.copyOf(size)
    } finally {
        runCatching { codec?.stop() }
        codec?.release()
        extractor.release()
    }
}
