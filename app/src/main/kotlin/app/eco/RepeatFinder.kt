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
                // Sounds saved by earlier versions have no picture yet.
                repo.library.value.tracks.filter { !repo.wave(it).isFile }.forEach(::learn)
            }
        }
    }

    suspend fun listen(audio: File): Heard = withContext(one) { listenTo(audio) }

    /** The oldest saved sound that is the same. */
    suspend fun find(print: SoundPrint): Track? = withContext(one) {
        repo.library.value.tracks.asReversed().firstOrNull { printOf(it).sameSoundAs(print) }
    }

    /** Picture of a saved sound, drawn now if it is not yet. Empty when it cannot be decoded. */
    suspend fun wave(track: Track): ByteArray = withContext(Dispatchers.IO) {
        val saved = repo.wave(track)
        if (!saved.isFile) learn(track)
        runCatching { saved.readBytes() }.getOrDefault(ByteArray(0))
    }

    private fun printOf(track: Track): SoundPrint {
        val saved = repo.print(track)
        return if (saved.isFile) SoundPrint.fromBytes(saved.readBytes()) else learn(track).print
    }

    /** Kept even when empty, so as not to try each time. */
    private fun learn(track: Track): Heard = listenTo(repo.audio(track)).also { runCatching { keep(track, it) } }

    fun keep(track: Track, heard: Heard) {
        repo.print(track).writeBytes(heard.print.toBytes())
        repo.wave(track).writeBytes(heard.wave)
    }
}
