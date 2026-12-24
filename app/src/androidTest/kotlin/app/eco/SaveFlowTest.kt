package app.eco

import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.eco.core.BadBackupException
import app.eco.core.Strings
import app.eco.core.Track
import app.eco.core.WAVE_BARS
import app.eco.core.sync.Pairing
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

    @Before fun empty() {
        Strings.use("es", "es")
        lib.tracks.forEach(app.repo::delete)
    }

    private fun file(name: String) = Uri.parse("content://fixtures/$name")

    private fun save(make: suspend () -> Draft): Track = runBlocking {
        val d = make(); app.saver.save(d, d.title, d.artist, null, evenIfRepeated = true); lib.track(d.trackId)!!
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
        assertTrue(app.repo.listening.value.sounds.values.sumOf { it[a.id] ?: 0 } >= 1_000)
        val wave = runBlocking { app.repeats.wave(a) }
        assertEquals(WAVE_BARS, wave.size); assertTrue(wave.any { (it.toInt() and 0xFF) > 200 })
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

    @Test fun warnsBeforeSavingTheSameAudioAndMarksCopies() {
        val first = save { app.saver.fromLink("https://vm.tiktok.com/ZMsong/") }
        val again = runBlocking { app.saver.fromFile(file("tune_low.mp3")) }
        val warning = runBlocking { runCatching { app.saver.save(again, "otra", "x", null) }.exceptionOrNull() }
        assertEquals(first.id, (warning as RepeatedException).original.id)
        assertEquals(1, lib.tracks.size)
        val copy = save { again }
        val fast = save { app.saver.fromFile(file("tune_fast.m4a")) }
        runBlocking { withTimeout(120_000) { while (app.repo.print(fast).length() == 0L || app.repeats.repeated.value.isEmpty()) delay(200) }; delay(1500) }
        assertEquals(mapOf(copy.id to first.id), app.repeats.repeated.value)
        app.repo.delete(first)
        runBlocking { withTimeout(60_000) { while (app.repeats.repeated.value.isNotEmpty()) delay(200) } }
    }

    @Test fun exportsNormalFilesAndBringsThemBack() = runBlocking {
        app.contentResolver.getType(Uri.parse("content://fixtures/allow"))
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("fixtures.documents", "root")
        fun names(): Map<String, Long> {
            val dir = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, "root/Eco")
            return app.contentResolver.query(dir, arrayOf("_display_name", "_size"), null, null, null)!!.use { c -> buildMap { while (c.moveToNext()) put(c.getString(1), c.getLong(3)) } }
        }
        val a = save { app.saver.fromFile(file("v.mp4")) }; val b = save { app.saver.fromFile(file("song.mp3")) }
        app.repo.update { it.rename(a.id, "Uno: dos?", "Ana").createPlaylist("p-export", "noche").addToPlaylist("p-export", b.id) }
        assertEquals(2, app.transfer.exportTo(tree))
        assertEquals(setOf("Ana - Uno dos.m4a", "Ana - Canción mp3.mp3", "noche.m3u8", "Eco-copia.zip"), names().keys)
        assertEquals(app.repo.audio(a).length(), names()["Ana - Uno dos.m4a"])
        app.repo.update { it.rename(a.id, "Tres", "Ana") }
        app.transfer.exportTo(tree)
        assertEquals(setOf("Ana - Tres.m4a", "Ana - Canción mp3.mp3", "noche.m3u8", "Eco-copia.zip"), names().keys)
        val zip = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "root/Eco/Eco-copia.zip")
        assertEquals(0, app.transfer.restoreFrom(zip))
        lib.tracks.forEach(app.repo::delete); app.repo.update { it.deletePlaylist("p-export") }
        assertEquals(2, app.transfer.restoreFrom(zip))
        assertEquals("Tres", lib.track(a.id)!!.title); assertEquals(listOf(b.id), lib.playlist("p-export")!!.trackIds)
        assertEquals(listOf("audio/mp4a-latm"), mimes(lib.track(a.id)!!)); assertTrue(app.repo.cover(lib.track(a.id)!!)!!.isFile)
        app.repo.update { it.deletePlaylist("p-export") }
        assertThrows(BadBackupException::class.java) { runBlocking { app.transfer.restoreFrom(file("v.mp4")) } }
        Unit
    }

    /** The real server, with the certificate from Android's own key store. */
    @Test fun computerPairsAndSyncsOverTls() {
        val t = save { app.saver.fromFile(file("v.mp4")) }
        app.repo.updateComputers { emptyList() }
        val main = InstrumentationRegistry.getInstrumentation()
        main.runOnMainSync { app.link.start { java.net.InetAddress.getByName("127.0.0.1") } }
        fun on() = app.link.state as ComputerLink.State.On
        runBlocking { withTimeout(20_000) { while (on().code.isEmpty()) delay(100) } }
        val seen = arrayOfNulls<ByteArray>(1)
        val ssl = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(c: Array<java.security.cert.X509Certificate>, a: String) = Unit
            override fun checkServerTrusted(c: Array<java.security.cert.X509Certificate>, a: String) { seen[0] = Pairing.sha256(c[0].encoded) }
            override fun getAcceptedIssuers() = emptyArray<java.security.cert.X509Certificate>()
        }), null) }
        fun call(path: String, body: String?, token: String?): ByteArray {
            val c = java.net.URL("https://127.0.0.1:47813$path").openConnection() as javax.net.ssl.HttpsURLConnection
            c.sslSocketFactory = ssl.socketFactory; c.setHostnameVerifier { _, _ -> true }
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            return c.inputStream.readBytes()
        }
        runCatching { call("/", null, null) }
        val b64 = java.util.Base64.getEncoder(); val nonce = ByteArray(32) { 7 }; val print = seen[0]!!
        val key = Pairing.key(on().code, print)
        val answer = String(call("/pair", """{"id":"${"a".repeat(32)}","name":"PC","nonce":"${b64.encodeToString(nonce)}","proof":"${b64.encodeToString(Pairing.proof(key, "pc", nonce, print))}"}""", null))
        val token = Regex("\"token\":\"([^\"]+)").find(answer)!!.groupValues[1]
        val sync = String(call("/sync", """{"ops":[{"type":"favorite","trackId":"${t.id}","value":true}],"listening":{"2020":120000}}""", token))
        assertTrue(t.id in sync); assertTrue(lib.track(t.id)!!.favorite); assertEquals(2, app.repo.listening.value.minutes(2020))
        assertArrayEquals(app.repo.audio(t).readBytes(), call("/file/${t.audioFile}", null, token))
        assertEquals("PC", app.repo.computers.value.single().name)
        main.runOnMainSync { app.link.stop() }
        assertTrue(runCatching { call("/sync", "{}", token) }.isFailure)
        app.repo.updateComputers { emptyList() }
    }

    @Test fun findsLyrics() = runBlocking {
        assertEquals("Primera línea\nSegunda línea", app.lyrics.search("Die For You", "").single().lyrics)
    }
}
