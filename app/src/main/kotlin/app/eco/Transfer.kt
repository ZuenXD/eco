package app.eco

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.eco.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Takes the music out as normal files, and brings a copy back. */
class Transfer(private val context: Context, private val repo: Repository, private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State
        data class Working(val text: String, val part: Float?) : State
        data class Done(val text: String) : State
        data class Failed(val text: String) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set
    private val index = JsonFile(repo.newFile("exported.json"), Exported.serializer(), Exported())

    fun export(folder: Uri) = run(t("Exportando…")) {
        val n = exportTo(folder)
        tn("Listo: {0} sonido en la carpeta «Eco». Dentro está también Eco-copia.zip.", "Listo: {0} sonidos en la carpeta «Eco». Dentro está también Eco-copia.zip.", n.toLong())
    }

    fun restore(copy: Uri) = run(t("Recuperando la copia…")) {
        val n = restoreFrom(copy)
        if (n == 0) t("Ya tenías todo lo de esta copia.") else tn("Recuperado {0} sonido.", "Recuperados {0} sonidos.", n.toLong())
    }

    private fun run(text: String, job: suspend () -> String) {
        if (state is State.Working) return
        state = State.Working(text, null)
        scope.launch {
            state = try { State.Done(job()) }
            catch (e: CancellationException) { throw e }
            catch (e: BadBackupException) { State.Failed("${e.message}.") }
            catch (e: Exception) { State.Failed(t("No se ha podido terminar. Comprueba que quede espacio y vuelve a intentarlo.")) }
        }
    }

    suspend fun exportTo(tree: Uri): Int = withContext(Dispatchers.IO) {
        val library = repo.library.value
        val folder = Folder(tree)
        val names = exportNames(library.tracks) { t -> audioExtension(repo.audio(t).start()) }
        val before = index.load().takeIf { it.folder == tree.toString() }?.names.orEmpty()
        val tracks = library.tracks.filter { repo.audio(it).isFile }
        // Free every changed name first: two sounds may have swapped theirs.
        for ((id, old) in before) if (names[id] != old) folder.delete(old)
        tracks.forEachIndexed { i, t ->
            withContext(Dispatchers.Main) { state = State.Working(t("Exportando {0} de {1}", i + 1, tracks.size), i / tracks.size.toFloat()) }
            val file = repo.audio(t)
            val name = names.getValue(t.id)
            if (folder.size(name) != file.length()) folder.write(name) { out -> file.inputStream().use { it.copyTo(out) } }
        }
        val used = mutableSetOf<String>()
        for (p in library.playlists) {
            val base = safeFileName(p.name)
            val name = generateSequence(1) { it + 1 }.map { if (it == 1) "$base.m3u8" else "$base ($it).m3u8" }.first { used.add(it.lowercase()) }
            folder.write(name) { it.write(playlistFile(library.tracksOf(p.id).filter { t -> repo.audio(t).isFile }, names).toByteArray()) }
        }
        withContext(Dispatchers.Main) { state = State.Working(t("Guardando la copia…"), null) }
        // The previous copy is only replaced once the new one is complete.
        folder.write(NEW_COPY) { writeBackup(it, Backup(library = library, listening = repo.listening.value), repo::newFile) }
        folder.delete(COPY)
        folder.rename(NEW_COPY, COPY)
        index.save(Exported(tree.toString(), names))
        tracks.size
    }

    suspend fun restoreFrom(uri: Uri): Int = withContext(Dispatchers.IO) {
        val work = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            val backup = input.use { readBackup(it, work) }
            val have = repo.library.value
            val fresh = backup.library.tracks.filter { have.track(it.id) == null }.map { t ->
                // Files are named after the new sound, so they can never replace one that is already here.
                val audio = "${t.id}.audio"; val cover = t.coverFile?.let { _ -> "${t.id}.jpg" }
                move(File(work, t.audioFile), repo.newFile(audio))
                if (cover != null) move(File(work, t.coverFile!!), repo.newFile(cover))
                t.copy(audioFile = audio, coverFile = cover, title = t.title.take(200), artist = t.artist.take(200))
            }
            val known = backup.library.tracks.filter { have.track(it.id) != null }
            repo.update { it.merge(Library(fresh + known, backup.library.playlists)) }
            repo.updateListening { it.merge(backup.listening) }
            fresh.size
        } finally {
            work.deleteRecursively()
        }
    }

    private fun move(from: File, to: File) { if (!from.renameTo(to)) { from.copyTo(to, overwrite = true); from.delete() } }

    private fun File.start() = ByteArray(12).also { b -> if (isFile) inputStream().use { it.read(b) } }

    /** The "Eco" folder inside the one the person chose. */
    private inner class Folder(private val tree: Uri) {
        private val resolver = context.contentResolver
        private val dir: Uri
        private val files = mutableMapOf<String, Pair<Uri, Long>>()

        init {
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            dir = list(root).find { it.first == "Eco" && it.third == Document.MIME_TYPE_DIR }?.second
                ?: DocumentsContract.createDocument(resolver, root, Document.MIME_TYPE_DIR, "Eco") ?: throw IOException()
            for ((name, uri, _, size) in listSized(dir)) files[name] = uri to size
        }

        fun size(name: String) = files[name]?.second

        fun delete(name: String) { files.remove(name)?.let { DocumentsContract.deleteDocument(resolver, it.first) } }

        fun write(name: String, content: (OutputStream) -> Unit) {
            delete(name)
            // A neutral type keeps Android from adding an extension of its own.
            val uri = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", name) ?: throw IOException()
            try {
                (resolver.openOutputStream(uri) ?: throw IOException()).use(content)
                files[name] = uri to 0
            } catch (e: IOException) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                throw e
            }
        }

        fun rename(from: String, to: String) {
            val uri = files.remove(from)?.first ?: throw IOException()
            files[to] = (DocumentsContract.renameDocument(resolver, uri, to) ?: uri) to 0
        }

        private fun list(of: Uri) = listSized(of).map { Triple(it.name, it.uri, it.type) }

        private fun listSized(of: Uri): List<Entry> {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(of))
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
            return resolver.query(children, columns, null, null, null)?.use { c ->
                buildList { while (c.moveToNext()) add(Entry(c.getString(1).orEmpty(), DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), c.getString(2).orEmpty(), c.getLong(3))) }
            } ?: throw IOException()
        }
    }

    private data class Entry(val name: String, val uri: Uri, val type: String, val size: Long)

    private companion object { const val COPY = "Eco-copia.zip"; const val NEW_COPY = "Eco-copia-nueva.zip" }
}
