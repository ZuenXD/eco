package app.eco.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.eco.LyricsFinder
import app.eco.PlayerConnection
import app.eco.Repository
import app.eco.core.Track
import java.util.UUID

/** Collections every library has, next to the user's own playlists. */
const val ALL = "all"
const val FAVORITES = "favorites"

/** The listening-time screen. */
const val LISTENING = "listening"

sealed interface Overlay {
    data class TrackMenu(val trackId: String, val playlistId: String?) : Overlay
    data class PickPlaylist(val trackId: String) : Overlay
    data class NewPlaylist(val trackId: String?) : Overlay
    data class RenameTrack(val trackId: String) : Overlay
    data class DeleteTrack(val trackId: String) : Overlay
    data class RenamePlaylist(val playlistId: String) : Overlay
    data class DeletePlaylist(val playlistId: String) : Overlay
    data class FindLyrics(val trackId: String) : Overlay
    data class WriteLyrics(val trackId: String) : Overlay
    data object AddSound : Overlay
}

/** Shared by all screens: data, player and what is open on top. */
class EcoUi(
    val repo: Repository,
    val player: PlayerConnection,
    val lyrics: LyricsFinder,
    val pasteLink: () -> Unit,
    val pickFile: () -> Unit,
) {
    var overlay by mutableStateOf<Overlay?>(null)

    fun cover(t: Track) = repo.cover(t)

    fun createPlaylist(name: String, firstTrack: String?) {
        val id = UUID.randomUUID().toString()
        repo.update { lib -> lib.createPlaylist(id, name).let { if (firstTrack != null) it.addToPlaylist(id, firstTrack) else it } }
    }

    fun delete(track: Track) {
        player.forget(track.id)
        repo.delete(track)
    }
}
