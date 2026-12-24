package app.eco.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LibraryTest {
    private fun t(id: String, title: String = id, artist: String = "x") =
        Track(id = id, title = title, artist = artist, audioFile = "$id.m4a", addedAt = id.hashCode().toLong())

    private val lib = Library().add(t("a")).add(t("b"))

    @Test fun newestFirstAndSameTikTokIsNotDuplicated() {
        assertEquals(listOf("b", "a"), lib.tracks.map { it.id })
        val again = lib.add(t("a", "otro"))
        assertEquals(2, again.tracks.size)
        assertEquals("a", again.track("a")!!.title)
    }

    @Test fun playlistsKeepOrderWithoutRepeats() {
        val l = lib.createPlaylist("p1", "  noche ").addToPlaylist("p1", "a").addToPlaylist("p1", "b").addToPlaylist("p1", "a").addToPlaylist("p1", "nope")
        assertEquals("noche", l.playlist("p1")!!.name)
        assertEquals(listOf("a", "b"), l.tracksOf("p1").map { it.id })
        assertEquals(listOf("b"), l.removeFromPlaylist("p1", "a").tracksOf("p1").map { it.id })
        assertTrue(l.deletePlaylist("p1").playlists.isEmpty())
    }

    @Test fun deletingTrackRemovesItEverywhere() {
        val l = lib.createPlaylist("p", "p").addToPlaylist("p", "a").delete("a")
        assertNull(l.track("a")); assertTrue(l.tracksOf("p").isEmpty())
    }

    @Test fun editsTrack() {
        val l = lib.rename("a", " Nuevo ", " Yo ").toggleFavorite("a").setLyrics("a", "la la")
        val a = l.track("a")!!
        assertEquals("Nuevo", a.title); assertEquals("Yo", a.artist); assertTrue(a.favorite); assertEquals("la la", a.lyrics)
        assertEquals("a", lib.rename("a", "  ", "").track("a")!!.title)
        assertNull(l.setLyrics("a", " ").track("a")!!.lyrics)
    }

    @Test fun searchIgnoresAccentsAndCase() {
        val l = Library().add(t("1", "Canción Triste", "Ana")).add(t("2", "Otra", "José"))
        assertEquals(listOf("1"), l.search("cancion").map { it.id })
        assertEquals(listOf("2"), l.search("JOSE otra").map { it.id })
        assertTrue(l.search("  ").isEmpty())
    }

    @Test fun savesAndLoads() {
        val dir = Files.createTempDirectory("eco").toFile()
        val f = LibraryFile(File(dir, "library.json"))
        assertEquals(Library(), f.load())
        f.save(lib)
        assertEquals(lib, LibraryFile(File(dir, "library.json")).load())
        dir.deleteRecursively()
    }

    @Test fun damagedFileIsKeptAsideAndAppStillOpens() {
        val dir = Files.createTempDirectory("eco").toFile()
        val file = File(dir, "library.json").apply { writeText("{\"tracks\":[{") }
        assertEquals(Library(), LibraryFile(file).load())
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("library.json.damaged") })
        dir.deleteRecursively()
    }
}
