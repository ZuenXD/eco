package app.eco.core

import kotlinx.serialization.json.Json
import java.net.URLEncoder

data class LyricsHit(val title: String, val artist: String, val album: String, val lyrics: String)

private val brackets = Regex("""[(\[{][^)\]}]*[)\]}]""")
private val versionWords =
    Regex("""\b(sped[\s-]?up|speed[\s-]?up|slowed|reverb|nightcore|remix|tiktok|version|versión|acelerad[oa]|8d|audio|edit)\b""", RegexOption.IGNORE_CASE)

/** Turns "Die For You (sped up)" into "Die For You". Empty when the title says nothing about the song. */
fun cleanSongQuery(title: String): String {
    if (isOriginalSoundName(title)) return ""
    return title.replace(brackets, " ").replace(versionWords, " ")
        .replace(Regex("""\s+[+&|]\s+|\s+[+&|-]+\s*$"""), " ").replace(Regex("""\s+"""), " ").trim(' ', '-', '+', '|', ',')
}

fun lyricsSearchUrl(title: String, artist: String): String {
    fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")
    val base = "https://lrclib.net/api/search"
    return if (artist.isBlank()) "$base?q=${enc(title)}" else "$base?track_name=${enc(title)}&artist_name=${enc(artist)}"
}

private val timestamps = Regex("""^(\[[0-9:.]+])+\s?""")

fun parseLrcLib(json: String): List<LyricsHit> {
    val list = runCatching { Json.parseToJsonElement(json) }.getOrNull().items()
    return list.mapNotNull { hit ->
        val text = hit["plainLyrics"].text()
            ?: hit["syncedLyrics"].text()?.lines()?.joinToString("\n") { it.replace(timestamps, "") }
        text?.trim()?.takeIf { it.isNotEmpty() }?.let {
            LyricsHit(hit["trackName"].text().orEmpty(), hit["artistName"].text().orEmpty(), hit["albumName"].text().orEmpty(), it.take(20_000))
        }
    }
}
