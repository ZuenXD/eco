package app.eco.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BadBackupException(message: String) : IOException(message)

@Serializable
data class Backup(val version: Int = 1, val library: Library, val listening: Listening = Listening())

private val json = Json { ignoreUnknownKeys = true }
private val plainFile = Regex("""[A-Za-z0-9_-]{1,80}\.(audio|jpg)""")
private val plainId = Regex("""[A-Za-z0-9_-]{1,80}""")

/** One file with everything: the list first, then each audio and cover. */
fun writeBackup(output: OutputStream, backup: Backup, file: (String) -> File) = ZipOutputStream(output.buffered()).use { zip ->
    zip.setLevel(Deflater.NO_COMPRESSION)
    zip.putNextEntry(ZipEntry("eco.json"))
    zip.write(json.encodeToString(Backup.serializer(), backup).toByteArray())
    for (name in backup.library.tracks.flatMap { listOfNotNull(it.audioFile, it.coverFile) }.distinct()) {
        val source = file(name).takeIf { it.isFile } ?: continue
        zip.putNextEntry(ZipEntry("files/$name"))
        source.inputStream().use { it.copyTo(zip) }
    }
}

/**
 * Unpacks a backup into [into], an empty folder. The file may come from anywhere, so only the plain names listed
 * in it are written, up to [maxFile] bytes each. Tracks whose audio is missing are left out.
 */
fun readBackup(input: InputStream, into: File, maxFile: Long = 500_000_000): Backup {
    try {
        ZipInputStream(input.buffered()).use { zip ->
            if (zip.nextEntry?.name != "eco.json") throw BadBackupException(t("No es una copia de Eco"))
            val text = ByteArrayOutputStream().also { copyLimited(zip, it, 50_000_000) }.toString("UTF-8")
            val backup = json.decodeFromString(Backup.serializer(), text)
            if (backup.version != 1) throw BadBackupException(t("Copia de una versión más nueva de Eco"))
            val wanted = backup.library.tracks.flatMap { listOfNotNull(it.audioFile, it.coverFile) }.filter(plainFile::matches).toMutableSet()
            while (true) {
                val name = (zip.nextEntry ?: break).name.removePrefix("files/")
                if (wanted.remove(name)) File(into, name).outputStream().use { copyLimited(zip, it, maxFile) }
            }
            val here = into.list().orEmpty().toSet()
            val tracks = backup.library.tracks.filter { plainId.matches(it.id) && it.audioFile in here }
                .map { it.copy(coverFile = it.coverFile?.takeIf(here::contains), adjust = it.adjust?.clean(it.durationMs)) }.distinctBy { it.id }
            return backup.copy(library = Library(tracks, backup.library.playlists.filter { plainId.matches(it.id) }))
        }
    } catch (e: BadBackupException) {
        throw e
    } catch (e: TooLargeException) {
        throw BadBackupException(t("La copia contiene un archivo demasiado grande"))
    } catch (e: IllegalArgumentException) {
        throw BadBackupException(t("La copia está dañada"))
    } catch (e: java.util.zip.ZipException) {
        throw BadBackupException(t("La copia está dañada"))
    } catch (e: java.io.EOFException) {
        throw BadBackupException(t("La copia está incompleta"))
    }
}
