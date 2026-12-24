package app.eco

import app.eco.core.Library
import app.eco.core.LibraryFile
import app.eco.core.Listening
import app.eco.core.ListeningFile
import app.eco.core.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.Executors

/** The saved library and its files, all inside the app's private storage. */
class Repository(private val dir: File) {
    init { dir.mkdirs() }

    private val file = LibraryFile(File(dir, "library.json"))
    private val state = MutableStateFlow(file.load())
    private val disk = Executors.newSingleThreadExecutor()
    val library: StateFlow<Library> = state.asStateFlow()

    private val listeningFile = ListeningFile(File(dir, "listening.json"))
    private val listeningState = MutableStateFlow(listeningFile.load())
    val listening: StateFlow<Listening> = listeningState.asStateFlow()

    @Synchronized
    fun addListening(ms: Long) {
        val next = listeningState.value.add(ms, System.currentTimeMillis())
        listeningState.value = next
        disk.execute { runCatching { listeningFile.save(next) } }
    }

    fun audio(track: Track) = File(dir, track.audioFile)
    fun cover(track: Track) = track.coverFile?.let { File(dir, it) }
    fun newFile(name: String) = File(dir, name)

    @Synchronized
    fun update(change: (Library) -> Library) {
        val next = change(state.value)
        if (next == state.value) return
        state.value = next
        disk.execute { runCatching { file.save(next) } }
    }

    fun delete(track: Track) {
        update { it.delete(track.id) }
        audio(track).delete()
        cover(track)?.delete()
    }
}
