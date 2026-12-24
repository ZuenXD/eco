package app.eco

import app.eco.core.Hosts
import app.eco.core.LyricsHit
import app.eco.core.SafeHttp
import app.eco.core.lyricsSearchUrl
import app.eco.core.parseLrcLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Looks lyrics up in lrclib.net. Only runs when asked to, and only sends the song and artist typed. */
class LyricsFinder {
    private val http = SafeHttp(Hosts::isLyrics)

    suspend fun search(song: String, artist: String): List<LyricsHit> = withContext(Dispatchers.IO) {
        parseLrcLib(http.getText(lyricsSearchUrl(song, artist), mapOf("User-Agent" to "Eco/1.0")).body).take(20)
    }
}
