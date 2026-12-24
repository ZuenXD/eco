package app.eco

import app.eco.core.JsonFile
import app.eco.core.Repeats
import app.eco.core.SoundPrint
import app.eco.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Listens to each saved sound once and notes which ones are the same. Everything happens on the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class RepeatFinder(private val repo: Repository, scope: CoroutineScope) {
    private val file = JsonFile(repo.newFile("repeats.json"), Repeats.serializer(), Repeats())
    private val one = Dispatchers.Default.limitedParallelism(1)
    // A sound without a print could not be read the last time: it is compared again.
    private var known = file.load().let { saved -> repo.library.value.tracks.filter { repo.print(it).length() == 0L }.fold(saved) { k, t -> k.without(t.id) } }

    /** Sounds that Android could not decode since the app was opened; they are tried again the next time. */
    private val unreadable = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val state = MutableStateFlow(known.originals)

    /** Id of each repeated sound, with the id of the one it repeats. */
    val repeated: StateFlow<Map<String, String>> = state.asStateFlow()

    init {
        scope.launch(one) {
            repo.library.map { l -> l.tracks.map { it.id } }.distinctUntilChanged().conflate().collect {
                val next = known.refresh(repo.library.value.tracks, ::printOf)
                if (next != known) { known = next; runCatching { file.save(next) }; state.value = next.originals }
                // Sounds saved by earlier versions have no picture yet.
                repo.library.value.tracks.filter { repo.wave(it).length() == 0L }.forEach(::learn)
            }
        }
    }

    suspend fun listen(audio: File): Heard = withContext(one) { listenTo(audio) }

    /** The oldest saved sound that is the same. */
    suspend fun find(print: SoundPrint): Track? = withContext(one) {
        repo.library.value.tracks.asReversed().firstOrNull { printOf(it)?.sameSoundAs(print) == true }
    }

    /** Picture of a saved sound, drawn now if it is not yet. Empty when it cannot be decoded. */
    suspend fun wave(track: Track): ByteArray = withContext(Dispatchers.IO) {
        val saved = repo.wave(track)
        if (saved.length() == 0L) learn(track)
        runCatching { saved.readBytes() }.getOrDefault(ByteArray(0))
    }

    private fun printOf(track: Track): SoundPrint? {
        val saved = repo.print(track)
        return if (saved.length() > 0) SoundPrint.fromBytes(saved.readBytes()) else learn(track)?.print
    }

    private fun learn(track: Track): Heard? {
        if (track.id in unreadable) return null
        val heard = listenTo(repo.audio(track))
        if (heard.wave.isEmpty()) { unreadable += track.id; return null }
        runCatching { keep(track, heard) }
        return heard
    }

    /** Nothing is kept of a sound that could not be decoded, so that it is tried again. */
    fun keep(track: Track, heard: Heard) {
        if (heard.wave.isEmpty()) return
        repo.print(track).writeBytes(heard.print.toBytes())
        repo.wave(track).writeBytes(heard.wave)
    }
}
