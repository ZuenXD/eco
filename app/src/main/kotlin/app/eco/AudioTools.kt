package app.eco

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

class NoAudioException : IOException("Sin audio")

/**
 * Copies the audio track of [source] into an .m4a without re-encoding it.
 * Returns false when its format cannot live in an .m4a, in which case the original file is playable as it is.
 */
fun extractAudio(source: File, target: File): Boolean {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(source.path)
        val index = (0 until extractor.trackCount).firstOrNull { extractor.mime(it).startsWith("audio/") } ?: throw NoAudioException()
        if (extractor.mime(index) != MediaFormat.MIMETYPE_AUDIO_AAC) return false
        extractor.selectTrack(index)
        val format = extractor.getTrackFormat(index)
        val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        val buffer = ByteBuffer.allocate(size.coerceIn(256 * 1024, 4 * 1024 * 1024))
        val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val out = muxer.addTrack(format)
            muxer.start()
            val info = MediaCodec.BufferInfo()
            var last = -1L
            while (true) {
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) break
                last = maxOf(extractor.sampleTime, last + 1, 0)
                info.set(0, n, last, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(out, buffer, info)
                extractor.advance()
            }
            if (last < 0) throw NoAudioException()
            muxer.stop()
        } finally {
            muxer.release()
        }
        return true
    } catch (e: IllegalStateException) {
        target.delete()
        return false
    } catch (e: IllegalArgumentException) {
        target.delete()
        return false
    } catch (e: Throwable) {
        target.delete()
        throw e
    } finally {
        extractor.release()
    }
}

private fun MediaExtractor.mime(track: Int) = getTrackFormat(track).getString(MediaFormat.KEY_MIME).orEmpty()

class MediaInfo(val durationMs: Long, val title: String?, val artist: String?, val picture: Bitmap?)

fun readInfo(file: File, wantPicture: Boolean): MediaInfo {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(file.path)
        fun get(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
        val duration = get(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        val picture = if (!wantPicture) null else
            r.embeddedPicture?.let(::decodeImage) ?: runCatching { r.getFrameAtTime(duration * 1000 / 4) }.getOrNull()
        return MediaInfo(duration, get(MediaMetadataRetriever.METADATA_KEY_TITLE), get(MediaMetadataRetriever.METADATA_KEY_ARTIST), picture)
    } catch (e: RuntimeException) {
        throw IOException("Archivo ilegible", e)
    } finally {
        r.release()
    }
}

/** Decodes an image from outside at a bounded size. */
fun decodeImage(bytes: ByteArray): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (minOf(options.outWidth, options.outHeight) / (options.inSampleSize * 2) >= COVER_SIZE) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** Saves the centre of [image] as a square cover, like the ones in any music player. */
fun saveSquareCover(image: Bitmap, target: File) {
    val side = minOf(image.width, image.height)
    val square = Bitmap.createBitmap(image, (image.width - side) / 2, (image.height - side) / 2, side, side)
    val scaled = if (side > COVER_SIZE) Bitmap.createScaledBitmap(square, COVER_SIZE, COVER_SIZE, true) else square
    target.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
}

private const val COVER_SIZE = 640

fun hasAudio(file: File): Boolean {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.path)
        (0 until extractor.trackCount).any { extractor.mime(it).startsWith("audio/") }
    } finally {
        extractor.release()
    }
}
