package app.eco.core.sync

import app.eco.core.Library
import app.eco.core.Listening
import app.eco.core.Track
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class SyncServerTest {
    private val dir = Files.createTempDirectory("eco").toFile().apply { File(this, "a.audio").writeText("sonido"); File(this, "private.txt").writeText("no") }
    private val phone = FakePhone(dir, Library(listOf(Track("a", "A", "Ana", "a.audio", "falta.jpg"))).createPlaylist("p", "noche"))
    private val b64 = Base64.getEncoder()
    private val json = Json { encodeDefaults = true }
    @After fun stop() { phone.server.close(); dir.deleteRecursively() }

    private val anyCert = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = Unit
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }), null)
    }

    private fun call(path: String, body: String? = null, token: String? = null): Pair<Int, String> {
        val c = URL("https://127.0.0.1:${phone.port}$path").openConnection() as HttpsURLConnection
        c.sslSocketFactory = anyCert.socketFactory; c.setHostnameVerifier { _, _ -> true }; c.readTimeout = 10_000
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
        return try { c.responseCode to (if (c.responseCode == 200) c.inputStream.reader().readText() else "") } catch (e: java.io.IOException) { -1 to "" }
    }

    private fun pair(code: String, fingerprint: ByteArray = phone.fingerprint, id: String = "0".repeat(32)): Pair<Int, PairAnswer?> {
        val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val key = Pairing.key(code, fingerprint)
        val (status, text) = call("/pair", json.encodeToString(PairRequest.serializer(), PairRequest(id, "PC", b64.encodeToString(nonce), b64.encodeToString(Pairing.proof(key, "pc", nonce, fingerprint)))))
        val answer = if (status == 200) json.decodeFromString(PairAnswer.serializer(), text) else null
        if (answer != null) assertArrayEquals(Pairing.proof(key, "phone", nonce, fingerprint), Base64.getDecoder().decode(answer.proof))
        return status to answer
    }

    @Test fun takesASoundSavedOnTheComputer() {
        fun missing(r: Pair<Int, String>) = json.decodeFromString(AddAnswer.serializer(), r.second.also { assertEquals(200, r.first) }).missing
        fun track(id: String, audio: String = "$id.audio", cover: String? = "$id.jpg") = json.encodeToString(Track.serializer(), Track(id, " Nuevo\n ", "PC", audio, cover, 5000, Long.MAX_VALUE, true))
        assertEquals(401, call("/add", track("tt-1")).first)
        val token = pair(phone.code).second!!.token
        // Nothing arrives that was not announced, nor under a name that is not the sound's own.
        assertEquals(404, call("/add/tt-1.audio", "x", token).first)
        for (bad in listOf(track("a"), track("tt-1", "a.audio"), track("tt-1", "../x.audio"), track("tt-../1"), track("tt-1", cover = "library.json"))) assertEquals(400, call("/add", bad, token).first)
        assertEquals(listOf("tt-1.audio", "tt-1.jpg"), missing(call("/add", track("tt-1"), token)))
        for (bad in listOf("a.audio", "../x", "tt-2.audio")) assertEquals(404, call("/add/$bad", "x", token).first)
        assertEquals(200, call("/add/tt-1.audio", "música", token).first)
        assertEquals(404, call("/add/tt-1.audio", "otra", token).first)
        assertEquals(listOf("tt-1.jpg"), missing(call("/add", track("tt-1"), token)))
        assertNull(phone.lib.track("tt-1"))
        assertEquals(200, call("/add/tt-1.jpg", "foto", token).first)
        repeat(2) { assertEquals(emptyList<String>(), missing(call("/add", track("tt-1"), token))) }
        val saved = phone.lib.tracks.single { it.id == "tt-1" }
        assertEquals("Nuevo", saved.title); assertTrue(saved.favorite && saved.addedAt <= System.currentTimeMillis())
        assertEquals("música", File(dir, "tt-1.audio").readText()); assertEquals("sonido", File(dir, "a.audio").readText())
        assertTrue(dir.list()!!.none { it.endsWith(".in") })
        assertEquals("música", call("/file/tt-1.audio", token = token).second)
    }

    @Test fun pairsSyncsAndSendsFiles() {
        phone.heard = Listening(mapOf(2026 to 1000L))
        val token = pair(phone.code).second!!.token
        val ops = """{"ops":[{"type":"favorite","trackId":"a","value":true},{"type":"createPlaylist","id":"q","name":"pc"},{"type":"addToPlaylist","playlistId":"q","trackId":"a"},{"type":"deletePlaylist","id":"p"}],"listening":{"2026":5000},"sounds":{"2026":{"a":4000,"zz":9}}}"""
        repeat(2) {
            val (status, text) = call("/sync", ops, token)
            assertEquals(200, status)
            val a = json.decodeFromString(SyncAnswer.serializer(), text)
            assertTrue(a.library.track("a")!!.favorite); assertEquals(listOf("q"), a.library.playlists.map { it.id })
            assertEquals(mapOf("a.audio" to 6L), a.files); assertEquals(mapOf(2026 to 1000L), a.listening)
        }
        assertEquals(6000L, phone.heard.total(2026)); assertEquals(mapOf("a" to 4000L), phone.heard.soundTotals(2026))
        assertEquals(200 to "sonido", call("/file/a.audio", token = token))
        for (bad in listOf("private.txt", "../a.audio", "%2e%2e/x", "falta.jpg", "")) assertEquals(bad, 404, call("/file/$bad", token = token).first)
    }

    @Test fun aKnownComputerNeedsNoCode() {
        val token = pair(phone.code).second!!.token
        val seen = phone.code
        phone.server.inviting = false
        assertEquals(200, call("/sync", "{}", token).first)
        assertEquals(404, pair(seen).first); assertEquals(404, pair(phone.code).first)
        phone.server.inviting = true
        assertEquals(403, pair(seen).first); assertEquals(200, pair(phone.code).first)
    }

    @Test fun musicMovesFromOneToTheOther() {
        val token = pair(phone.code).second!!.token
        assertEquals(401, call("/player", "{}").first)
        phone.says = PlayerAnswer(now = Playing("a", 1500), give = true)
        val (status, text) = call("/player", """{"now":{"sound":"a","atMs":5},"play":{"sound":"a","queue":["a","b"],"repeat":"one"}}""", token)
        assertEquals(200, status); assertEquals(phone.says, json.decodeFromString(PlayerAnswer.serializer(), text))
        assertEquals(listOf("a", "b"), phone.asked!!.play!!.queue); assertEquals("one", phone.asked!!.play!!.repeat)
    }

    @Test fun nothingWithoutTheKey() {
        assertEquals(401, call("/sync", "{}").first)
        assertEquals(401, call("/file/a.audio", token = b64.encodeToString(ByteArray(32))).first)
        assertEquals(401, call("/", token = "%%%").first)
    }

    @Test fun codeWorksOnceAndChangesAfterFiveMistakes() {
        val first = phone.code
        assertEquals(200, pair(first).first); assertNotEquals(first, phone.code)
        assertEquals(403, pair(first).first)
        val second = phone.code
        repeat(4) { assertEquals(403, pair("0000000000").first) }
        assertNotEquals(second, phone.code)
        assertEquals(200, pair(phone.code).first)
    }

    @Test fun proofMadeForAnotherCertificateIsRefused() = assertEquals(403, pair(phone.code, ByteArray(32)).first)

    @Test fun survivesNonsense() {
        assertEquals(-1, call("/pair", "{").first)
        assertEquals(-1, call("/pair", "x".repeat(6_000_000)).first)
        val token = pair(phone.code).second!!.token
        assertEquals(-1, call("/sync", """{"ops":[{"type":"format"}]}""", token).first)
        assertEquals(200, call("/sync", "{}", token).first)
        assertEquals(200, call("/sync", """{"ops":[{"type":"createPlaylist","id":"../x","name":"x"},{"type":"favorite","trackId":"zz","value":true}]}""", token).first)
        assertEquals(listOf("p"), phone.lib.playlists.map { it.id })
    }

    @Test fun codesAreLongAndReadable() {
        val codes = List(200) { Pairing.newCode() }
        assertEquals(200, codes.toSet().size)
        assertTrue(codes.all { it.length == 10 && it.none { c -> c in "ILOU" } })
    }
}
