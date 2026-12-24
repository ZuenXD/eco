package app.eco.core

import org.junit.Assert.*
import org.junit.Test

class LyricsTest {
    @Test fun cleansVersionWords() {
        assertEquals("Die For You", cleanSongQuery("Die For You (sped up)"))
        assertEquals("Kill Bill", cleanSongQuery("Kill Bill - Slowed + Reverb"))
        assertEquals("Kill Bill", cleanSongQuery("kill bill sped up version".replace("kill bill", "Kill Bill")))
        assertEquals("Upgrade", cleanSongQuery("Upgrade"))
        assertEquals("", cleanSongQuery("Sonido original"))
        assertEquals("", cleanSongQuery("original sound - k.lune"))
    }

    @Test fun parsesHitsAndDropsEmptyOnes() {
        val json = """[{"id":1,"trackName":"A","artistName":"B","albumName":"C","instrumental":false,"plainLyrics":"uno\ndos","syncedLyrics":null},
          {"id":2,"trackName":"A2","artistName":"B","plainLyrics":null,"syncedLyrics":"[00:01.20] hola\n[00:03.00] adiós"},
          {"id":3,"trackName":"I","artistName":"B","instrumental":true,"plainLyrics":null,"syncedLyrics":null}]"""
        val hits = parseLrcLib(json)
        assertEquals(listOf("uno\ndos", "hola\nadiós"), hits.map { it.lyrics })
        assertEquals("A", hits[0].title)
        assertTrue(parseLrcLib("<html>").isEmpty())
        assertTrue(parseLrcLib("""{"code":404}""").isEmpty())
    }

    @Test fun buildsEncodedUrl() = assertEquals(
        "https://lrclib.net/api/search?track_name=Qu%C3%A9+tal&artist_name=A%26B", lyricsSearchUrl("Qué tal", "A&B"))

    @Test fun omitsUnknownArtist() = assertEquals("https://lrclib.net/api/search?q=Hola", lyricsSearchUrl("Hola", ""))
}
