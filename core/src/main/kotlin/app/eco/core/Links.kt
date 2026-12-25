package app.eco.core

import java.net.URI

/** Closed list of servers the app may contact. Everything else is refused, redirects included. */
object Hosts {
    private val tiktok = listOf(
        "tiktok.com", "tiktokv.com", "tiktokv.us", "tiktokv.eu",
        "tiktokcdn.com", "tiktokcdn-us.com", "tiktokcdn-eu.com",
    )

    fun isTikTok(url: String): Boolean = hostOf(url)?.let { h -> tiktok.any { h == it || h.endsWith(".$it") } } ?: false

    /** What the built-in browser may load: the above plus the server of TikTok's own page scripts. */
    fun isTikTokPage(url: String): Boolean =
        isTikTok(url) || hostOf(url)?.let { it == "ttwstatic.com" || it.endsWith(".ttwstatic.com") } ?: false

    /** The TikTok site itself, without its media servers. */
    fun isTikTokSite(url: String): Boolean = hostOf(url)?.let { it == "tiktok.com" || it.endsWith(".tiktok.com") } ?: false

    fun isUpdates(url: String): Boolean = hostOf(url) == "api.github.com"

    /** Where GitHub keeps the files of a published version. */
    fun isUpdateFiles(url: String): Boolean =
        hostOf(url).let { it == "github.com" || it == "release-assets.githubusercontent.com" || it == "objects.githubusercontent.com" }

    fun isLyrics(url: String): Boolean = hostOf(url) == "lrclib.net"

    /** Host of a plain https address, or null when anything about the address is unusual. */
    private fun hostOf(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)) return null
        return uri.host?.lowercase()
    }
}

private val linkPattern = Regex("""(?:https?://)?[A-Za-z0-9.-]*tiktok\.com[^\s"'<>]*""", RegexOption.IGNORE_CASE)

/** First genuine TikTok link in a shared text, as https. */
fun findTikTokUrl(text: String): String? = linkPattern.findAll(text.take(10_000)).map { m ->
    // A match glued to other characters is a fragment of a different address.
    val before = text.getOrNull(m.range.first - 1)
    if (before != null && (before.isLetterOrDigit() || before in "/@:.-_=")) return@map null
    val bare = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
        .replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
    "https://$bare".takeIf { Hosts.isTikTokSite(it) && URI(it).rawPath.orEmpty().length > 1 }
}.firstOrNull { it != null }

private val photoPath = Regex("/(@[^/]*)/photo/([0-9]+)/?")

/**
 * TikTok only includes the sound in its answer when a photo post is asked for as if it were a video.
 * Returns that address, or null when [url] is not a photo post.
 */
fun photoPostAsVideo(url: String): String? {
    if (!Hosts.isTikTokSite(url)) return null
    val (user, id) = photoPath.matchEntire(URI(url).rawPath.orEmpty())?.destructured ?: return null
    return "https://www.tiktok.com/$user/video/$id"
}
