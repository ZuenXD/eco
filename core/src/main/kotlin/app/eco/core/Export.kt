package app.eco.core

import kotlinx.serialization.Serializable

/** File extension that other players expect, judged by the first bytes of the audio. */
fun audioExtension(start: ByteArray): String {
    fun at(i: Int) = start.getOrElse(i) { 0 }.toInt() and 0xFF
    fun text(from: Int, s: String) = s.indices.all { at(from + it) == s[it].code }
    return when {
        text(4, "ftyp") -> "m4a"
        text(0, "ID3") -> "mp3"
        text(0, "OggS") -> "ogg"
        text(0, "fLaC") -> "flac"
        text(0, "RIFF") -> "wav"
        at(0) == 0x1A && at(1) == 0x45 -> "webm"
        at(0) == 0xFF && at(1) and 0xF6 == 0xF0 -> "aac"
        at(0) == 0xFF && at(1) and 0xE0 == 0xE0 -> "mp3"
        else -> "m4a"
    }
}

private val forbidden = Regex("""[<>:"/\\|?*\p{Cc}\x{202A}-\x{202E}\x{2066}-\x{2069}]""")

/** Name that is valid in Windows, Android and Linux. */
fun safeFileName(name: String): String =
    name.replace(forbidden, " ").replace(Regex("""\s+"""), " ").take(120).trim(' ', '.').ifEmpty { "Sonido" }

/** "Artista - Título.ext" for each track id. Repeated names are numbered from the oldest, so they stay the same next time. */
fun exportNames(tracks: List<Track>, extension: (Track) -> String): Map<String, String> {
    val used = mutableSetOf<String>()
    return tracks.asReversed().associate { t ->
        val base = safeFileName("${t.artist} - ${t.title}")
        val ext = extension(t)
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) "$base.$ext" else "$base ($it).$ext" }.first { used.add(it.lowercase()) }
        t.id to name
    }
}

fun playlistFile(tracks: List<Track>, names: Map<String, String>): String = buildString {
    append("#EXTM3U\n")
    for (t in tracks) {
        append("#EXTINF:${t.durationMs / 1000},${t.artist} - ${t.title}\n".replace('\r', ' '))
        append(names.getValue(t.id)).append('\n')
    }
}

/** Names given at the last export, to rename instead of repeat when a title changes. */
@Serializable
data class Exported(val folder: String = "", val names: Map<String, String> = emptyMap())
