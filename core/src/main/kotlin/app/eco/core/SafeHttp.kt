package app.eco.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI

class BlockedAddressException : IOException("Dirección no permitida")
class TooLargeException : IOException("Archivo demasiado grande")
class HttpException(val code: Int) : IOException("Respuesta $code")

/** Small HTTP client that refuses any address, including redirects, that [allow] does not accept. */
class SafeHttp(private val allow: (String) -> Boolean) {
    data class Text(val body: String, val finalUrl: String)

    private val cookies = CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)

    fun getText(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Long = 8_000_000): Text =
        open(url, headers) { stream, finalUrl ->
            val out = ByteArrayOutputStream()
            copyLimited(stream, out, maxBytes)
            Text(out.toString("UTF-8"), finalUrl)
        }

    /** On any failure the partial file is removed. */
    fun download(url: String, target: File, maxBytes: Long, headers: Map<String, String> = emptyMap()) {
        try {
            open(url, headers) { stream, _ -> target.outputStream().use { copyLimited(stream, it, maxBytes) } }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    /** Adopts cookies written as "a=1; b=2" for [url]'s domain. */
    fun addCookies(url: String, domain: String, header: String) {
        val list = header.split(';').map { it.trim() }.filter { '=' in it }.map { "$it; Domain=$domain; Path=/" }
        cookies.put(URI(url), mapOf("Set-Cookie" to list))
    }

    private fun <T> open(start: String, headers: Map<String, String>, use: (InputStream, String) -> T): T {
        var url = start
        repeat(MAX_REDIRECTS) {
            if (!allow(url)) throw BlockedAddressException()
            val uri = URI(url)
            val conn = uri.toURL().openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                headers.forEach(conn::setRequestProperty)
                cookies.get(uri, emptyMap())["Cookie"]?.takeIf { it.isNotEmpty() }
                    ?.let { conn.setRequestProperty("Cookie", it.joinToString("; ")) }
                val code = conn.responseCode
                cookies.put(uri, conn.headerFields.filterKeys { it != null })
                when (code) {
                    200, 206 -> return conn.inputStream.use { use(it, url) }
                    301, 302, 303, 307, 308 ->
                        url = uri.resolve(conn.getHeaderField("Location") ?: throw HttpException(code)).toString()
                    else -> throw HttpException(code)
                }
            } catch (e: IllegalArgumentException) {
                throw IOException("Dirección no válida", e)
            } finally {
                conn.disconnect()
            }
        }
        throw HttpException(310)
    }

    private companion object { const val MAX_REDIRECTS = 8 }
}

fun copyLimited(input: InputStream, output: OutputStream, maxBytes: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) return total
        total += n
        if (total > maxBytes) throw TooLargeException()
        output.write(buffer, 0, n)
    }
}
