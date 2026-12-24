package app.eco.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExportTest {
    private fun t(id: String, title: String = id, artist: String = "Ana", at: Long = 0) =
        Track(id, title, artist, "$id.audio", "$id.jpg", 12_000, at)
    private fun folder() = Files.createTempDirectory("eco").toFile()

    @Test fun namesAreValidInWindowsAndNeverClash() {
        val names = exportNames(listOf(t("c", "hola"), t("b", "HOLA"), t("a", "hola"), t("d", "¿Qué? a/b: \"x\" *", "@k.")) ) { "m4a" }
        assertEquals("Ana - hola.m4a", names["a"]); assertEquals("Ana - HOLA (2).m4a", names["b"]); assertEquals("Ana - hola (3).m4a", names["c"])
        assertEquals("@k. - ¿Qué a b x.m4a", names["d"])
        assertEquals("Sonido", safeFileName(" ... ")); assertTrue(safeFileName("x".repeat(400)).length <= 120)
    }

    @Test fun recognisesAudio() {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        assertEquals("m4a", audioExtension(b(0, 0, 0, 32) + "ftypM4A".toByteArray()))
        assertEquals("mp3", audioExtension("ID3".toByteArray())); assertEquals("mp3", audioExtension(b(0xFF, 0xFB)))
        assertEquals("aac", audioExtension(b(0xFF, 0xF1))); assertEquals("webm", audioExtension(b(0x1A, 0x45, 0xDF, 0xA3)))
        assertEquals("m4a", audioExtension(b()))
    }

    @Test fun writesPlaylist() = assertEquals("#EXTM3U\n#EXTINF:12,Ana - a\nx.m4a\n", playlistFile(listOf(t("a")), mapOf("a" to "x.m4a")))

    @Test fun backupGoesAndComesBack() {
        val from = folder(); val to = folder()
        File(from, "a.audio").writeText("sonido"); File(from, "a.jpg").writeText("foto"); File(from, "b.audio").writeText("otro")
        val lib = Library(listOf(t("b"), t("a"), t("gone"))).createPlaylist("p", "noche").addToPlaylist("p", "a")
        val out = ByteArrayOutputStream()
        writeBackup(out, Backup(library = lib, listening = Listening(mapOf(2026 to 5L)))) { File(from, it) }
        val back = readBackup(out.toByteArray().inputStream(), to)
        assertEquals(listOf("b", "a"), back.library.tracks.map { it.id })
        assertNull(back.library.track("b")!!.coverFile)
        assertEquals("sonido", File(to, "a.audio").readText()); assertEquals("noche", back.library.playlists.single().name)
        assertEquals(5L, back.listening.years[2026])
    }

    @Test fun hostileBackupWritesNothingOutside() {
        val base = folder(); val into = File(base, "in").apply { mkdir() }
        fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> e.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()) } } }.toByteArray().inputStream()
        val evil = """{"library":{"tracks":[{"id":"x","title":"x","artist":"x","audioFile":"../evil.audio"},{"id":"../y","title":"","artist":"","audioFile":"ok.audio"}]}}"""
        val b = readBackup(zip("eco.json" to evil, "files/../evil.audio" to "1", "../evil.audio" to "1", "files/ok.audio" to "1", "files/extra.audio" to "1"), into)
        assertTrue(b.library.tracks.isEmpty())
        assertEquals(listOf("in"), base.list()!!.toList()); assertEquals(listOf("ok.audio"), into.list()!!.toList())
        for (bad in listOf(zip("otro" to "1"), zip("eco.json" to "{"), "no es zip".byteInputStream(), zip("eco.json" to """{"version":9,"library":{}}""")))
            assertThrows(BadBackupException::class.java) { readBackup(bad, into) }
        val big = """{"library":{"tracks":[{"id":"x","title":"x","artist":"x","audioFile":"x.audio"}]}}"""
        assertThrows(BadBackupException::class.java) { readBackup(zip("eco.json" to big, "files/x.audio" to "x".repeat(100)), into, maxFile = 50) }
    }

    @Test fun mergingAddsWithoutOverwriting() {
        val here = Library(listOf(t("a", "mío", at = 1))).createPlaylist("p", "aquí").addToPlaylist("p", "a")
        val there = Library(listOf(t("b", at = 5), t("a", "suyo", at = 1).copy(lyrics = "la"))).createPlaylist("p", "allí").addToPlaylist("p", "b").createPlaylist("q", "nueva")
        val m = here.merge(there)
        assertEquals(listOf("b", "a"), m.tracks.map { it.id }); assertEquals("mío", m.track("a")!!.title); assertEquals("la", m.track("a")!!.lyrics)
        assertEquals("aquí", m.playlist("p")!!.name); assertEquals(listOf("a", "b"), m.playlist("p")!!.trackIds); assertNotNull(m.playlist("q"))
        assertEquals(m, m.merge(there))
    }

    @Test fun listeningAddsUpDevicesOnce() {
        val l = Listening(mapOf(2026 to 60_000L)).withDevice("pc", mapOf(2026 to 120_000L, 2025 to 60_000L)).withDevice("pc", mapOf(2026 to 60_000L))
        assertEquals(3, l.minutes(2026)); assertEquals(listOf(2025 to 1L), l.earlier(2026))
        assertEquals(mapOf(2026 to 60_000L), l.without("pc").allTotals()); assertEquals(l, l.merge(l))
    }
}
