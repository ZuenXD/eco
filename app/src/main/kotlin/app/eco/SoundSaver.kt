package app.eco

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.eco.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Problem with a message meant for the person using the app. */
class SaveException(message: String, val suggestFile: Boolean = false) : Exception(message)

/** The sound is already saved, under [original]. */
class RepeatedException(val original: Track) : Exception()

/** A sound that has been recognised but not saved yet. */
class Draft(
    val trackId: String,
    val title: String,
    val artist: String,
    val cover: File?,
    val alreadySaved: Boolean,
    /** File chosen from the phone, copied while the card is open. */
    private val copy: File? = null,
    internal val fetchAudio: (File) -> File,
) {
    /** The audio, once fetched, so that saving after a warning does not download it twice. */
    internal var audio: File? = null
    internal var heard: Heard? = null

    /** Removes the working copies when the person closes the card without saving. */
    fun discard() { cover?.delete(); copy?.delete(); audio?.delete() }
}

class SoundSaver(private val context: Context, private val repo: Repository, private val repeats: RepeatFinder) {
    private val work = File(context.cacheDir, "work")

    private val working = AtomicInteger()
    val busy get() = working.get() > 0

    fun clearLeftovers() { work.deleteRecursively() }

    suspend fun fromLink(text: String): Draft = guarded {
        val url = findTikTokUrl(text) ?: throw SaveException(t("Aquí no hay ningún enlace de TikTok."))
        val http = SafeHttp(Hosts::isTikTok)
        val sound = findSound(http, url)
        val id = "tt-${sound.id}"
        Draft(id, sound.title, sound.artist, fetchCover(http, sound), repo.library.value.track(id) != null) { fetchAudio(http, sound, it) }
    }

    suspend fun fromFile(uri: Uri): Draft = guarded {
        // Only documents handed over by other apps, never a path or this app's own files.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority?.startsWith(context.packageName) == true)
            throw SaveException(t("No se puede abrir ese archivo."))
        val copy = temp()
        val input = context.contentResolver.openInputStream(uri) ?: throw SaveException(t("No se puede abrir ese archivo."))
        try {
            input.use { i -> copy.outputStream().use { copyLimited(i, it, MAX_FILE) } }
            if (!hasAudio(copy)) throw NoAudioException()
        } catch (e: IOException) {
            copy.delete()
            throw e
        }
        val info = readInfo(copy, wantPicture = true)
        val name = displayName(uri)?.substringBeforeLast('.')?.takeIf { n -> n.any { it.isLetter() } && !Regex("[0-9a-f]{16,}.*").matches(n) }
        val id = "f-${sha256(copy).take(24)}"
        Draft(id, (info.title ?: name ?: t("Sonido guardado")).take(120), (info.artist ?: t("Desde tu móvil")).take(120),
            info.picture?.let { p -> temp().also { saveSquareCover(p, it) } }, repo.library.value.track(id) != null, copy) { copy }
    }

    /** Throws [RepeatedException] when the same audio is already saved, unless [evenIfRepeated]. */
    suspend fun save(draft: Draft, title: String, artist: String, playlistId: String?, evenIfRepeated: Boolean = false): Unit = guarded {
        if (repo.library.value.track(draft.trackId) == null) {
            val audio = draft.audio ?: run {
                val source = draft.fetchAudio(temp()); val m4a = temp()
                if (extractAudio(source, m4a)) m4a.also { source.delete() } else source
            }.also { draft.audio = it }
            val heard = draft.heard ?: repeats.listen(audio).also { draft.heard = it }
            if (!evenIfRepeated) repeats.find(heard.print)?.let { throw RepeatedException(it) }
            val duration = readInfo(audio, wantPicture = false).durationMs
            if (duration <= 0) throw NoAudioException()
            val audioName = "${draft.trackId}.audio"
            move(audio, repo.newFile(audioName))
            val coverName = draft.cover?.let { c -> "${draft.trackId}.jpg".also { move(c, repo.newFile(it)) } }
            val track = Track(draft.trackId, title.trim().ifEmpty { draft.title }, artist.trim().ifEmpty { draft.artist },
                audioName, coverName, duration, System.currentTimeMillis())
            repeats.keep(track, heard)
            repo.update { it.add(track) }
        }
        if (playlistId != null) repo.update { it.addToPlaylist(playlistId, draft.trackId) }
    }

    private suspend fun findSound(http: SafeHttp, url: String): TikTokSound {
        val headers = mapOf("User-Agent" to TikTokBrowser.USER_AGENT, "Accept" to "text/html", "Accept-Language" to "es,en;q=0.8")
        var address = url
        val direct = try {
            var page = http.getText(address, headers)
            photoPostAsVideo(page.finalUrl)?.let { address = it; page = http.getText(it, headers) }
            parseTikTokPage(page.body)
        } catch (e: UnknownHostException) {
            throw e
        } catch (e: BlockedAddressException) {
            throw SaveException(t("Ese enlace lleva a una página que no es de TikTok."))
        } catch (e: IOException) {
            PageResult.Unreadable
        }
        val result = if (direct != PageResult.Unreadable) direct else {
            val page = TikTokBrowser(context).read(address)
            page?.cookies?.takeIf { it.isNotEmpty() }?.let { http.addCookies("https://www.tiktok.com/", ".tiktok.com", it) }
            page?.result
        }
        return when (result) {
            is PageResult.Found -> result.sound
            PageResult.Unavailable -> throw SaveException(t("Esa publicación es privada, se ha borrado o TikTok no deja verla."))
            PageResult.NoSound -> throw SaveException(t("Esa publicación no tiene música que se pueda guardar."))
            else -> throw SaveException(t("TikTok no ha dejado leer esta publicación."), suggestFile = true)
        }
    }

    private fun fetchCover(http: SafeHttp, sound: TikTokSound): File? = sound.coverUrls.firstNotNullOfOrNull { url ->
        runCatching {
            val raw = temp()
            http.download(url, raw, MAX_COVER, MEDIA_HEADERS)
            val image = decodeImage(raw.readBytes()).also { raw.delete() } ?: return@runCatching null
            temp().also { saveSquareCover(image, it) }
        }.getOrNull()
    }

    /** The video first, because it has the exact audio; the linked sound if no video works. */
    private fun fetchAudio(http: SafeHttp, sound: TikTokSound, target: File): File {
        var silent = false
        for (url in sound.videoUrls.take(4) + listOfNotNull(sound.musicUrl)) {
            try {
                http.download(url, target, MAX_VIDEO, MEDIA_HEADERS)
                if (hasAudio(target)) return target
                silent = true
            } catch (e: IOException) {
                continue
            }
        }
        throw if (silent) NoAudioException() else SaveException(t("TikTok no ha dejado descargar el audio."), suggestFile = true)
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        working.incrementAndGet()
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SaveException) {
            throw e
        } catch (e: RepeatedException) {
            throw e
        } catch (e: UnknownHostException) {
            throw SaveException(t("Parece que no hay conexión a internet."))
        } catch (e: NoAudioException) {
            throw SaveException(t("Ese vídeo no tiene sonido."))
        } catch (e: TooLargeException) {
            throw SaveException(t("Ese archivo es demasiado grande."))
        } catch (e: Exception) {
            throw SaveException(t("No se ha podido abrir. Comprueba que sea un vídeo o un audio y que quede espacio en el móvil."))
        } finally {
            working.decrementAndGet()
        }
    }

    private fun temp(): File { work.mkdirs(); return File(work, UUID.randomUUID().toString()) }

    private fun move(from: File, to: File) {
        if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; digest.update(b, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_COVER = 10_000_000L
        const val MAX_VIDEO = 200_000_000L
        const val MAX_FILE = 500_000_000L
        val MEDIA_HEADERS = mapOf("User-Agent" to TikTokBrowser.USER_AGENT, "Referer" to "https://www.tiktok.com/")
    }
}
