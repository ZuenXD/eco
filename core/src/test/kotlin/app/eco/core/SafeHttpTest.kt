package app.eco.core

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress

class SafeHttpTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private var seenCookie: String? = null
    private var forbiddenHit = false

    init {
        fun route(p: String, h: (com.sun.net.httpserver.HttpExchange) -> Unit) = server.createContext(p) { h(it); it.close() }
        route("/ok") { it.sendResponseHeaders(200, 4); it.responseBody.write("hola".toByteArray()) }
        route("/go") { it.responseHeaders.add("Location", "/end"); it.responseHeaders.add("Set-Cookie", "t=1; Path=/"); it.sendResponseHeaders(302, -1) }
        route("/end") { seenCookie = it.requestHeaders.getFirst("Cookie"); it.sendResponseHeaders(200, 3); it.responseBody.write("fin".toByteArray()) }
        route("/leave") { it.responseHeaders.add("Location", "/forbidden"); it.sendResponseHeaders(302, -1) }
        route("/forbidden") { forbiddenHit = true; it.sendResponseHeaders(200, -1) }
        route("/loop") { it.responseHeaders.add("Location", "/loop"); it.sendResponseHeaders(302, -1) }
        route("/chunked") { it.sendResponseHeaders(200, 0); runCatching { repeat(100) { _ -> it.responseBody.write(ByteArray(1000)) } } }
        route("/404") { it.sendResponseHeaders(404, -1) }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun http() = SafeHttp(allow = { it.startsWith(base) && "forbidden" !in it })

    @Test fun readsTextAndFollowsAllowedRedirectWithCookies() {
        assertEquals("hola", http().getText("$base/ok").body)
        val r = http().getText("$base/go")
        assertEquals("fin", r.body); assertEquals("$base/end", r.finalUrl); assertEquals("t=1", seenCookie)
    }

    @Test fun neverContactsForbiddenRedirect() {
        assertThrows(BlockedAddressException::class.java) { http().getText("$base/leave") }
        assertFalse(forbiddenHit)
    }

    @Test fun stopsRedirectLoopsAndErrors() {
        assertThrows(HttpException::class.java) { http().getText("$base/loop") }
        assertThrows(HttpException::class.java) { http().getText("$base/404") }
    }

    @Test fun enforcesSizeLimitAndRemovesPartialFile() {
        val f = File.createTempFile("eco", ".tmp")
        assertThrows(TooLargeException::class.java) { http().download("$base/chunked", f, maxBytes = 5000) }
        assertFalse(f.exists())
        assertThrows(TooLargeException::class.java) { http().getText("$base/chunked", maxBytes = 5000) }
    }

    @Test fun downloadsFile() {
        val f = File.createTempFile("eco", ".tmp")
        http().download("$base/ok", f, maxBytes = 10)
        assertEquals("hola", f.readText()); f.delete()
    }
}
