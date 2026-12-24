package app.eco

import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.eco.core.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a device whose DNS points to tools/fake-tiktok. */
@RunWith(AndroidJUnit4::class)
class SaveFlowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as EcoApp
    private val lib get() = app.repo.library.value

    @Before fun empty() = lib.tracks.forEach(app.repo::delete)

    private fun file(name: String) = Uri.parse("content://fixtures/$name")

    private fun save(make: suspend () -> Draft): Track = runBlocking {
        val d = make(); app.saver.save(d, d.title, d.artist, null); lib.track(d.trackId)!!
    }

    private fun failure(make: suspend () -> Unit): String = runBlocking {
        try { make(); fail("should fail"); "" } catch (e: SaveException) { e.message!! }
    }

    private fun mimes(t: Track): List<String> = MediaExtractor().run {
        setDataSource(app.repo.audio(t).path)
        (0 until trackCount).map { getTrackFormat(it).getString(MediaFormat.KEY_MIME)!! }.also { release() }
    }

    @Test fun linkSavesExactAudioAndSquareCover() {
        val t = save { app.saver.fromLink("Mira https://vm.tiktok.com/ZMok/ jaja") }
        assertEquals("esta parte uff", t.title); assertEquals("@velvet.edits", t.artist)
        assertTrue("${t.durationMs}", t.durationMs in 11_500..12_500)
        assertEquals(listOf("audio/mp4a-latm"), mimes(t))
        val cover = BitmapFactory.decodeFile(app.repo.cover(t)!!.path)
        assertEquals(cover.width, cover.height)
        runBlocking { assertTrue(app.saver.fromLink("https://vm.tiktok.com/ZMok/").alreadySaved) }
    }

    @Test fun waitingPageIsPassedWithTheBrowser() {
        val t = save { app.saver.fromLink("https://www.tiktok.com/@wait/video/88") }
        assertEquals("@wait", t.artist); assertTrue(t.durationMs > 11_000)
    }

    @Test fun photoPostsGiveTheirMusic() {
        val t = save { app.saver.fromLink("https://vm.tiktok.com/ZMphoto/") }
        assertEquals("@pics", t.artist); assertEquals(listOf("audio/mpeg"), mimes(t)); assertNotNull(app.repo.cover(t))
        assertEquals("@waitpics", save { app.saver.fromLink("https://www.tiktok.com/@waitpics/photo/44") }.artist)
    }

    @Test fun deletedVideoExplainsItself() {
        assertTrue("borrado" in failure { app.saver.fromLink("https://www.tiktok.com/@gone/video/99") })
        assertTrue(lib.tracks.isEmpty())
    }

    @Test fun silentVideoUsesItsLinkedSound() {
        val t = save { app.saver.fromLink("https://www.tiktok.com/@mute/video/66") }
        assertEquals(listOf("audio/mpeg"), mimes(t))
    }

    @Test fun redirectOutsideTikTokGoesNowhere() {
        failure { app.saver.fromLink("https://vm.tiktok.com/ZMbad/") }
        assertTrue(lib.tracks.isEmpty())
    }

    @Test fun filesFromThePhone() {
        val mp4 = save { app.saver.fromFile(file("v.mp4")) }
        assertEquals(listOf("audio/mp4a-latm"), mimes(mp4)); assertTrue(app.repo.cover(mp4)!!.length() > 1000)
        val webm = save { app.saver.fromFile(file("w.webm")) }
        assertTrue("audio/opus" in mimes(webm))
        val mp3 = save { app.saver.fromFile(file("song.mp3")) }
        assertEquals("Canción mp3", mp3.title); assertEquals("Ana", mp3.artist)
        assertEquals(3, lib.tracks.size)
        assertEquals("Ese vídeo no tiene sonido.", failure { save { app.saver.fromFile(file("silent.mp4")) } })
        assertTrue("abrir" in failure { app.saver.fromFile(file("c1.jpg")) })
        failure { app.saver.fromFile(Uri.fromFile(app.repo.audio(mp4))) }
        assertEquals(3, lib.tracks.size)
    }

    @Test fun playsPausesAndMovesOn() {
        val a = save { app.saver.fromFile(file("v.mp4")) }
        val b = save { app.saver.fromFile(file("w.webm")) }
        runBlocking {
            withContext(Dispatchers.Main) {
                val p = PlayerConnection(app)
                p.connect(); p.play(listOf(a, b), a.id)
                withTimeout(60_000) { while (!p.isPlaying || p.position < 1000) delay(100) }
                assertEquals(a.id, p.currentId)
                p.next()
                withTimeout(60_000) { while (p.currentId != b.id || p.position < 500) delay(100) }
                p.toggle()
                withTimeout(20_000) { while (p.isPlaying) delay(100) }
                p.forget(b.id); p.forget(a.id)
                withTimeout(20_000) { while (p.currentId != null) delay(100) }
                p.disconnect()
            }
        }
    }

    @Test fun countsListeningOnlyWhilePlaying() {
        val a = save { app.saver.fromFile(file("v.mp4")) }
        fun total() = app.repo.listening.value.years.values.sum()
        val before = total()
        runBlocking {
            withContext(Dispatchers.Main) {
                val p = PlayerConnection(app)
                p.connect(); p.play(listOf(a), a.id)
                withTimeout(60_000) { while (p.position < 3000) delay(100) }
                p.toggle()
                withTimeout(20_000) { while (total() == before) delay(100) }
                delay(1000)
                val counted = total() - before
                assertTrue("$counted", counted in 1_000..60_000)
                delay(4000)
                assertEquals("paused time must not count", counted, total() - before)
                p.forget(a.id); p.disconnect()
            }
        }
        assertEquals(total(), Repository(app.filesDir.resolve("music")).listening.value.years.values.sum())
    }

    @Test fun playButtonRecoversAfterAnError() {
        val a = save { app.saver.fromFile(file("v.mp4")) }
        val hidden = app.repo.newFile("hidden")
        assertTrue(app.repo.audio(a).renameTo(hidden))
        runBlocking {
            withContext(Dispatchers.Main) {
                val p = PlayerConnection(app)
                p.connect(); p.play(listOf(a), a.id)
                withTimeout(60_000) { while (!p.failed) delay(100) }
                assertFalse(p.isPlaying)
                assertTrue(hidden.renameTo(app.repo.audio(a)))
                p.toggle()
                withTimeout(60_000) { while (p.position < 500) delay(100) }
                p.forget(a.id); p.disconnect()
            }
        }
    }

    @Test fun findsLyrics() = runBlocking {
        assertEquals("Primera línea\nSegunda línea", app.lyrics.search("Die For You", "").single().lyrics)
    }
}
