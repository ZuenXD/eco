package app.eco.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Keeps one value on disk. Saving replaces the file in one step, so a crash never leaves it half written;
 * a file that cannot be read is set aside rather than lost.
 */
class JsonFile<T>(private val file: File, private val serializer: KSerializer<T>, private val empty: T) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun load(): T {
        if (!file.exists()) return empty
        return runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse {
            file.renameTo(File(file.parentFile, "${file.name}.damaged-${System.currentTimeMillis()}"))
            empty
        }
    }

    fun save(value: T) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use {
            it.write(json.encodeToString(serializer, value).toByteArray())
            it.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

fun LibraryFile(file: File) = JsonFile(file, Library.serializer(), Library())
fun ListeningFile(file: File) = JsonFile(file, Listening.serializer(), Listening())
