package app.eco.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.eco.ComputerLink
import app.eco.Handoff
import app.eco.LanguageChoice
import app.eco.LyricsFinder
import app.eco.PlayerConnection
import app.eco.Repository
import app.eco.Transfer
import app.eco.SleepTimer
import app.eco.Updater
import app.eco.core.Library
import app.eco.core.Track
import java.io.File
import java.util.UUID
import app.eco.core.t
import app.eco.core.tn

/** Collections every library has, next to the user's own playlists. */
const val ALL = "all"
const val FAVORITES = "favorites"

/** The listening-time screen. */
const val LISTENING = "listening"

const val SETTINGS = "settings"

/** Every repeated sound next to the one it repeats. */
const val REPEATED = "repeated"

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
    data class ForgetComputer(val id: String) : Overlay
    data class Adjust(val trackId: String) : Overlay
    data object Sleep : Overlay
    data object Devices : Overlay
    data object PickLanguage : Overlay
    data object Suggest : Overlay
    data object AddSound : Overlay
}

/** Shared by all screens: data, player and what is open on top. */
class EcoUi(
    val repo: Repository,
    val player: PlayerConnection,
    val lyrics: LyricsFinder,
    val pasteLink: () -> Unit,
    val pickFile: () -> Unit,
    val link: ComputerLink,
    val transfer: Transfer,
    val exportMusic: () -> Unit,
    val restoreCopy: () -> Unit,
    val updates: Updater,
    val languages: LanguageChoice,
    val openPage: (String) -> Unit,
    val wave: suspend (Track) -> ByteArray,
    val handoff: Handoff,
    val sleep: SleepTimer,
    val installUpdate: () -> Unit,
    /** Hands a picture to another app, with a title for the list of apps. */
    val share: (File, String) -> Unit,
) {
    var overlay by mutableStateOf<Overlay?>(null)

    /** Year whose summary is open. */
    var story by mutableStateOf<Int?>(null)

    /** Repeated sounds, each with the one it repeats. */
    var repeated by mutableStateOf(emptyMap<String, String>())

    /** For both a copy and its original, so that each points to the other. */
    fun repeatNote(id: String): String? {
        val library = repo.library.value
        repeated[id]?.let(library::track)?.let { return t("Audio repetido · igual que «{0}»", it.title) }
        val copies = repeated.count { it.value == id && library.track(it.key) != null }
        return if (copies == 0) null else tn("Audio repetido · tiene {0} copia", "Audio repetido · tiene {0} copias", copies.toLong())
    }

    fun repeatedTracks(library: Library): List<Track> = repeated.entries.groupBy({ it.value }, { it.key })
        .flatMap { (original, copies) -> listOf(original) + copies }.mapNotNull(library::track)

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
