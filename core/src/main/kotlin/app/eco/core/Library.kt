package app.eco.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Normalizer

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val audioFile: String,
    val coverFile: String? = null,
    val durationMs: Long = 0,
    val addedAt: Long = 0,
    val favorite: Boolean = false,
    val lyrics: String? = null,
)

@Serializable
data class Playlist(val id: String, val name: String, val trackIds: List<String> = emptyList())

/** Everything the user has saved. Immutable: each operation returns a new library. */
@Serializable
data class Library(val tracks: List<Track> = emptyList(), val playlists: List<Playlist> = emptyList()) {
    fun track(id: String) = tracks.find { it.id == id }
    fun playlist(id: String) = playlists.find { it.id == id }
    val favorites get() = tracks.filter { it.favorite }
    fun tracksOf(playlistId: String) = playlist(playlistId)?.trackIds.orEmpty().mapNotNull(::track)

    fun add(track: Track) = if (track(track.id) != null) this else copy(tracks = listOf(track) + tracks)
    fun delete(id: String) = copy(
        tracks = tracks.filter { it.id != id },
        playlists = playlists.map { it.copy(trackIds = it.trackIds - id) })

    fun rename(id: String, title: String, artist: String) = edit(id) {
        it.copy(title = title.trim().ifEmpty { it.title }, artist = artist.trim().ifEmpty { it.artist })
    }
    fun toggleFavorite(id: String) = edit(id) { it.copy(favorite = !it.favorite) }
    fun setLyrics(id: String, lyrics: String?) = edit(id) { it.copy(lyrics = lyrics?.trim()?.ifEmpty { null }) }

    fun createPlaylist(id: String, name: String) = copy(playlists = playlists + Playlist(id, name.trim().ifEmpty { "Mi playlist" }))
    fun renamePlaylist(id: String, name: String) = editPlaylist(id) { it.copy(name = name.trim().ifEmpty { it.name }) }
    fun deletePlaylist(id: String) = copy(playlists = playlists.filter { it.id != id })
    fun addToPlaylist(playlistId: String, trackId: String) = editPlaylist(playlistId) {
        if (track(trackId) == null || trackId in it.trackIds) it else it.copy(trackIds = it.trackIds + trackId)
    }
    fun removeFromPlaylist(playlistId: String, trackId: String) =
        editPlaylist(playlistId) { it.copy(trackIds = it.trackIds - trackId) }

    fun search(query: String): List<Track> {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return tracks.filter { t -> plain("${t.title} ${t.artist}").let { text -> words.all { it in text } } }
    }

    private fun edit(id: String, change: (Track) -> Track) = copy(tracks = tracks.map { if (it.id == id) change(it) else it })
    private fun editPlaylist(id: String, change: (Playlist) -> Playlist) =
        copy(playlists = playlists.map { if (it.id == id) change(it) else it })
}

private val accents = Regex("\\p{Mn}+")
private fun plain(s: String) = accents.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase().trim()

/** Keeps the library on disk. Saving replaces the file in one step, so a crash never leaves it half written. */
class LibraryFile(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun load(): Library {
        if (!file.exists()) return Library()
        return runCatching { json.decodeFromString<Library>(file.readText()) }.getOrElse {
            file.renameTo(File(file.parentFile, "${file.name}.damaged-${System.currentTimeMillis()}"))
            Library()
        }
    }

    fun save(library: Library) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use {
            it.write(json.encodeToString(library).toByteArray())
            it.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
