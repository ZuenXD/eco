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
    private var known = file.load()
    private val state = MutableStateFlow(known.originals)

    /** Id of each repeated sound, with the id of the one it repeats. */
    val repeated: StateFlow<Map<String, String>> = state.asStateFlow()

    init {
        scope.launch(one) {
            repo.library.map { l -> l.tracks.map { it.id } }.distinctUntilChanged().conflate().collect {
                val next = known.refresh(repo.library.value.tracks, ::printOf)
                if (next != known) { known = next; runCatching { file.save(next) }; state.value = next.originals }
            }
        }
    }

    /** Fingerprint of a sound that is not saved yet. */
    suspend fun listen(audio: File): SoundPrint = withContext(one) { soundPrint(audio) ?: SoundPrint(IntArray(0)) }

    /** The oldest saved sound that is the same. */
    suspend fun find(print: SoundPrint): Track? = withContext(one) {
        repo.library.value.tracks.asReversed().firstOrNull { printOf(it)?.sameSoundAs(print) == true }
    }

    private fun printOf(track: Track): SoundPrint? {
        val saved = repo.print(track)
        if (saved.isFile) return SoundPrint.fromBytes(saved.readBytes())
        // An empty print is kept for sounds that cannot be decoded, so as not to try each time.
        return (soundPrint(repo.audio(track)) ?: SoundPrint(IntArray(0))).also { runCatching { saved.writeBytes(it.toBytes()) } }
    }
}
