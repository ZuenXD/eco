package app.eco.core.sync

import app.eco.core.Adjust
import app.eco.core.Library
import app.eco.core.SoundTimes
import app.eco.core.Track
import app.eco.core.t
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val SYNC_PORT = 47813

/** A change made on the computer, sent to the phone at the next sync. Repeating one has no further effect. */
@Serializable
sealed interface Operation {
    @Serializable @SerialName("favorite") data class Favorite(val trackId: String, val value: Boolean) : Operation
    @Serializable @SerialName("createPlaylist") data class CreatePlaylist(val id: String, val name: String) : Operation
    @Serializable @SerialName("renamePlaylist") data class RenamePlaylist(val id: String, val name: String) : Operation
    @Serializable @SerialName("deletePlaylist") data class DeletePlaylist(val id: String) : Operation
    @Serializable @SerialName("addToPlaylist") data class AddToPlaylist(val playlistId: String, val trackId: String) : Operation
    @Serializable @SerialName("removeFromPlaylist") data class RemoveFromPlaylist(val playlistId: String, val trackId: String) : Operation
    /** Since 1.5: the computer only sends it to phones that say they understand it. */
    @Serializable @SerialName("adjust") data class SetAdjust(val trackId: String, val adjust: Adjust? = null) : Operation
}

private val plainId = Regex("[A-Za-z0-9_-]{1,80}")

/** What the phone accepts of a sound saved on the computer, or null when it is not one: its files can only have its own name. */
fun Track.fromComputer(now: Long): Track? {
    if (!Regex("(tt|f)-[A-Za-z0-9_-]{1,40}").matches(id) || audioFile != "$id.audio" || (coverFile != null && coverFile != "$id.jpg") || durationMs <= 0) return null
    fun clean(s: String) = s.filter { !it.isISOControl() }.trim().take(120)
    return Track(id, clean(title).ifEmpty { t("Sonido guardado") }, clean(artist), audioFile, coverFile, durationMs, addedAt.coerceIn(1, now), favorite, adjust = adjust?.clean(durationMs))
}

fun Library.apply(op: Operation): Library = when (op) {
    is Operation.Favorite -> setFavorite(op.trackId, op.value)
    is Operation.CreatePlaylist -> if (plainId.matches(op.id)) createPlaylist(op.id, op.name.take(120)) else this
    is Operation.RenamePlaylist -> renamePlaylist(op.id, op.name.take(120))
    is Operation.DeletePlaylist -> deletePlaylist(op.id)
    is Operation.AddToPlaylist -> addToPlaylist(op.playlistId, op.trackId)
    is Operation.RemoveFromPlaylist -> removeFromPlaylist(op.playlistId, op.trackId)
    is Operation.SetAdjust -> adjust(op.trackId, op.adjust)
}

@Serializable data class PairRequest(val id: String, val name: String, val nonce: String, val proof: String)
@Serializable data class PairAnswer(val proof: String, val token: String, val phone: String)
@Serializable data class SyncRequest(val ops: List<Operation> = emptyList(), val listening: Map<Int, Long> = emptyMap(), val sounds: SoundTimes = emptyMap())
@Serializable data class SyncAnswer(val phone: String, val library: Library, val listening: Map<Int, Long>, val files: Map<String, Long>, val repeated: Set<String> = emptySet(),
    /** Each repeated sound with the one it repeats, and the time spent on each sound away from this computer. */
    val originals: Map<String, String> = emptyMap(), val sounds: SoundTimes = emptyMap(),
    /** Picture of each sound: [app.eco.core.waveform] in base 64. */
    val waves: Map<String, String> = emptyMap(),
    /** Whether this phone understands [Operation.SetAdjust]. */
    val adjusts: Boolean = false)

/** Files of a new sound that the phone still lacks. With none missing, it is in the library. */
@Serializable data class AddAnswer(val missing: List<String>)

/** A computer that was given a key. Only a hash of the key is kept here. */
@Serializable data class Computer(val id: String, val name: String, val tokenHash: String, val lastSync: Long = 0)

/** What a device is playing. [queue] only travels when the other one is to go on with it. [atMs] counts as it is heard, trimmed and at its speed. */
@Serializable data class Playing(val sound: String, val atMs: Long = 0, val playing: Boolean = true, val repeat: String = "off", val shuffle: Boolean = false, val queue: List<String> = emptyList())

/**
 * The computer tells once a second what it plays and learns what the phone does; that is also how music moves from one to the other.
 * [play]: go on with this. [give]: stop, and answer with what was playing in [PlayerAnswer.play]. [took]: whether the last thing handed over could be played.
 */
@Serializable data class PlayerAsk(val now: Playing? = null, val play: Playing? = null, val give: Boolean = false, val took: Boolean? = null)
@Serializable data class PlayerAnswer(val now: Playing? = null, val play: Playing? = null, val give: Boolean = false, val took: Boolean? = null)
