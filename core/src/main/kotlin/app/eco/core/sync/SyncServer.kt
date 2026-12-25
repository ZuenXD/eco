package app.eco.core.sync

import app.eco.core.Library
import app.eco.core.Listening
import app.eco.core.Track
import app.eco.core.t
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** What the server needs from the app. */
interface SyncData {
    val phoneName: String
    fun library(): Library
    fun listening(): Listening
    /** Each repeated sound with the one it repeats. */
    fun repeated(): Map<String, String>
    fun file(name: String): File
    fun computers(): List<Computer>
    fun saveComputer(computer: Computer)
    fun update(change: (Library) -> Library)
    fun updateListening(change: (Listening) -> Listening)
    fun player(computer: Computer, ask: PlayerAsk): PlayerAnswer = PlayerAnswer()
}

sealed interface SyncEvent {
    data class NewCode(val code: String) : SyncEvent
    data class Paired(val computer: String) : SyncEvent
    data class Synced(val computer: String) : SyncEvent
    /** The computer says it has every file. */
    data class Done(val computer: String) : SyncEvent
    data class Receiving(val computer: String, val file: String) : SyncEvent
    data class Sending(val computer: String, val file: String) : SyncEvent
}

/**
 * The phone's side of the sync: a very small HTTPS server that understands six requests and nothing else.
 * [socket] must be a TLS socket whose certificate has this SHA-256 [fingerprint]. Computers that were already paired are always
 * let in; new ones, only while [inviting].
 */
class SyncServer(
    private val socket: ServerSocket,
    private val fingerprint: ByteArray,
    private val data: SyncData,
    inviting: Boolean = true,
    private val onEvent: (SyncEvent) -> Unit,
) : Closeable {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    // At most 8 connections at once and none queued: a flood is turned away instead of piling up.
    private val workers = ThreadPoolExecutor(0, 8, 10, TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue()) { _, _ -> throw java.util.concurrent.RejectedExecutionException() }
    private val open = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())
    private var code = ""
    private var key: ByteArray? = null
    private var failures = 0
    /** Changing it also changes the code, so that one seen earlier is of no use. */
    @Volatile var inviting = inviting
        set(value) { if (value != field) { field = value; renewCode() } }
    /** Names of the files announced by a computer, and of those that have already arrived. */
    private val expected = mutableSetOf<String>()
    private val incoming = mutableSetOf<String>()

    fun start() {
        renewCode()
        Thread({
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: IOException) { if (socket.isClosed) break else continue }
                open += client
                try { workers.execute { serve(client) } } catch (e: java.util.concurrent.RejectedExecutionException) { drop(client) }
            }
        }, "eco-sync").start()
    }

    override fun close() {
        runCatching { socket.close() }
        synchronized(open) { open.toList() }.forEach(::drop)
        synchronized(incoming) { incoming.forEach { data.file("$it.in").delete() }; incoming.clear() }
        workers.shutdown()
    }

    private fun drop(client: Socket) { runCatching { client.close() }; open -= client }

    @Synchronized private fun renewCode() {
        code = Pairing.newCode(); key = null; failures = 0
        onEvent(SyncEvent.NewCode(code))
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = 20_000
            client.tcpNoDelay = true
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream().buffered(64 * 1024)
            while (true) {
                val request = readRequest(input) ?: break
                if (!answer(request, output)) break
            }
        } catch (e: IOException) {
            // The other side left or did not speak our language.
        } catch (e: IllegalArgumentException) {
            // Malformed message.
        } finally {
            drop(client)
        }
    }

    private class Request(val method: String, val path: String, val token: String?, val body: String, /** Set when the body is a file still to be read. */ val file: InputStream? = null, val length: Long = 0)

    private fun readRequest(input: InputStream): Request? {
        var left = 8 * 1024
        fun line(): String? {
            val s = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (s.isEmpty()) null else throw IOException()
                if (--left < 0) throw IOException()
                if (c == '\n'.code) return s.toString().trimEnd('\r')
                s.append(c.toChar())
            }
        }
        val first = (line() ?: return null).split(' ')
        if (first.size != 3) throw IOException()
        var size = 0L; var token: String? = null
        while (true) {
            val h = line() ?: throw IOException()
            if (h.isEmpty()) break
            val value = h.substringAfter(':').trim()
            when (h.substringBefore(':').lowercase()) {
                "content-length" -> size = value.toLongOrNull()?.takeIf { it in 0..MAX_FILE } ?: throw IOException()
                "transfer-encoding" -> throw IOException()
                "authorization" -> token = value.removePrefix("Bearer ")
            }
        }
        // A file goes straight to storage; it is only read once the computer has been recognised.
        if (first[0] == "POST" && first[1].startsWith("/add/")) return Request(first[0], first[1], token, "", input, size)
        if (size > MAX_BODY) throw IOException()
        val length = size.toInt()
        val body = ByteArray(length)
        var at = 0
        while (at < length) { val n = input.read(body, at, length - at); if (n < 0) throw IOException(); at += n }
        return Request(first[0], first[1], token, String(body))
    }

    /** Returns whether the connection may be used again. */
    private fun answer(r: Request, out: OutputStream): Boolean {
        if (r.method == "POST" && r.path == "/pair") return if (inviting) pair(r, out) else reply(out, 404)
        val computer = r.token?.let(::owner) ?: return reply(out, 401)
        return when {
            r.method == "POST" && r.path == "/sync" -> sync(computer, r, out)
            r.method == "GET" && r.path.startsWith("/file/") -> sendFile(computer, r.path.removePrefix("/file/"), out)
            r.method == "POST" && r.path == "/player" -> reply(out, PlayerAnswer.serializer(), data.player(computer, json.decodeFromString(PlayerAsk.serializer(), r.body)))
            r.method == "POST" && r.path == "/add" -> add(computer, r, out)
            r.file != null -> receive(computer, r.path.removePrefix("/add/"), r.file, r.length, out)
            r.method == "POST" && r.path == "/done" -> { onEvent(SyncEvent.Done(computer.name)); reply(out, SyncRequest.serializer(), SyncRequest()) }
            else -> reply(out, 404)
        }
    }

    private fun owner(token: String): Computer? {
        val hash = runCatching { Pairing.sha256(Base64.getDecoder().decode(token)) }.getOrNull() ?: return null
        return data.computers().firstOrNull { MessageDigest.isEqual(Base64.getDecoder().decode(it.tokenHash), hash) }
    }

    @Synchronized private fun pair(r: Request, out: OutputStream): Boolean {
        val ask = json.decodeFromString(PairRequest.serializer(), r.body)
        val nonce = Base64.getDecoder().decode(ask.nonce)
        require(nonce.size == 32 && Regex("[0-9a-f]{32}").matches(ask.id))
        val k = key ?: Pairing.key(code, fingerprint).also { key = it }
        if (!MessageDigest.isEqual(Pairing.proof(k, "pc", nonce, fingerprint), Base64.getDecoder().decode(ask.proof))) {
            if (++failures >= MAX_FAILURES) renewCode()
            return reply(out, 403)
        }
        val token = Pairing.newToken()
        val b64 = Base64.getEncoder()
        val name = ask.name.filter { !it.isISOControl() }.take(60).ifBlank { t("Ordenador") }
        data.saveComputer(Computer(ask.id, name, b64.encodeToString(Pairing.sha256(token))))
        val answer = PairAnswer(b64.encodeToString(Pairing.proof(k, "phone", nonce, fingerprint)), b64.encodeToString(token), data.phoneName)
        // A code works once.
        renewCode()
        onEvent(SyncEvent.Paired(name))
        return reply(out, PairAnswer.serializer(), answer)
    }

    private fun sync(computer: Computer, r: Request, out: OutputStream): Boolean {
        val ask = json.decodeFromString(SyncRequest.serializer(), r.body)
        if (ask.ops.isNotEmpty()) data.update { lib -> ask.ops.fold(lib) { l, op -> l.apply(op) } }
        if (ask.listening.isNotEmpty()) data.updateListening { l ->
            val known = data.library().tracks.mapTo(mutableSetOf()) { it.id }
            l.withDevice(computer.id, ask.listening.filterValues { it >= 0 }, ask.sounds.mapValues { (_, heard) -> heard.filter { (id, ms) -> id in known && ms >= 0 } })
        }
        data.saveComputer(computer.copy(lastSync = System.currentTimeMillis()))
        val library = data.library()
        val files = names(library).map { it to data.file(it) }.filter { it.second.isFile }.associate { it.first to it.second.length() }
        onEvent(SyncEvent.Synced(computer.name))
        val elsewhere = data.listening().without(computer.id)
        val originals = data.repeated()
        return reply(out, SyncAnswer.serializer(), SyncAnswer(data.phoneName, library, elsewhere.allTotals(), files, originals.keys, originals, elsewhere.allSoundTotals(), waves(library), adjusts = true))
    }

    /** Announces a sound saved on the computer. It joins the library once its files have arrived. */
    private fun add(computer: Computer, r: Request, out: OutputStream): Boolean = synchronized(incoming) {
        val track = json.decodeFromString(Track.serializer(), r.body).fromComputer(System.currentTimeMillis()) ?: return reply(out, 400)
        val names = listOfNotNull(track.audioFile, track.coverFile)
        if (data.library().track(track.id) != null) return reply(out, AddAnswer.serializer(), AddAnswer(emptyList()))
        val missing = names.filter { it !in incoming }
        if (missing.isEmpty()) {
            for (n in names) {
                val target = data.file(n)
                target.delete()
                if (!data.file("$n.in").renameTo(target)) throw IOException()
                incoming -= n
            }
            data.update { it.add(track) }
        } else expected += names
        return reply(out, AddAnswer.serializer(), AddAnswer(missing))
    }

    private fun receive(computer: Computer, name: String, input: InputStream, length: Long, out: OutputStream): Boolean {
        // Only the files of a sound just announced, never one of the library.
        synchronized(incoming) { if (!expected.remove(name) || name in names(data.library())) return reply(out, 404) }
        onEvent(SyncEvent.Receiving(computer.name, name))
        val part = data.file("$name.in")
        try {
            part.outputStream().use { file ->
                val buffer = ByteArray(64 * 1024)
                var left = length
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) throw IOException()
                    file.write(buffer, 0, n); left -= n
                }
            }
        } catch (e: IOException) {
            part.delete()
            throw e
        }
        synchronized(incoming) { incoming += name }
        return reply(out, AddAnswer.serializer(), AddAnswer(emptyList()))
    }

    private fun sendFile(computer: Computer, name: String, out: OutputStream): Boolean {
        // Only names that belong to the library, so no other file of the phone can be asked for.
        if (name !in names(data.library())) return reply(out, 404)
        val file = data.file(name)
        if (!file.isFile) return reply(out, 404)
        onEvent(SyncEvent.Sending(computer.name, name))
        val length = file.length()
        head(out, 200, "application/octet-stream", length)
        file.inputStream().use { input ->
            if (input.copyTo(out, 64 * 1024) != length) throw IOException()
        }
        out.flush()
        return true
    }

    private fun waves(l: Library) = l.tracks.mapNotNull { t ->
        runCatching { data.file("${t.id}.wave").readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() && it.size <= 1_000 }?.let { t.id to Base64.getEncoder().encodeToString(it) }
    }.toMap()

    private fun names(l: Library) = l.tracks.flatMapTo(mutableSetOf()) { listOfNotNull(it.audioFile, it.coverFile) }

    private fun <T> reply(out: OutputStream, type: KSerializer<T>, value: T): Boolean {
        val body = json.encodeToString(type, value).toByteArray()
        head(out, 200, "application/json", body.size.toLong()); out.write(body); out.flush()
        return true
    }

    private fun reply(out: OutputStream, status: Int): Boolean { head(out, status, "text/plain", 0); out.flush(); return false }

    private fun head(out: OutputStream, status: Int, type: String, length: Long) =
        out.write("HTTP/1.1 $status Eco\r\nContent-Type: $type\r\nContent-Length: $length\r\n${if (status == 200) "" else "Connection: close\r\n"}\r\n".toByteArray())

    private companion object { const val MAX_BODY = 5_000_000L; const val MAX_FILE = 500_000_000L; const val MAX_FAILURES = 5 }
}
