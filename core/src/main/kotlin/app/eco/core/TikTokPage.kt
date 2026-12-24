package app.eco.core

import kotlinx.serialization.json.*
import java.net.URI

data class TikTokSound(
    val id: String,
    val title: String,
    val artist: String,
    val coverUrls: List<String>,
    /** Best first. The video carries the exact audio that was heard. */
    val videoUrls: List<String>,
    /** The sound TikTok links to the video: used for photo posts or when the video fails. */
    val musicUrl: String?,
)

sealed interface PageResult {
    data class Found(val sound: TikTokSound) : PageResult
    /** Deleted, private or region-locked. */
    data object Unavailable : PageResult
    /** The post is there but TikTok offers no sound for it. */
    data object NoSound : PageResult
    /** Not a video page we understand (for instance, TikTok's "please wait" page). */
    data object Unreadable : PageResult
}

private val dataScript =
    Regex("""<script[^>]+\bid="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

private val originalSoundNames = Regex(
    """^(original sound|sonido original|son original|som original|suono originale|originalton|оригинальный звук|オリジナル楽曲)\b.*""",
    RegexOption.IGNORE_CASE)

fun isOriginalSoundName(title: String) = originalSoundNames.matches(title.trim())

fun parseTikTokPage(html: String): PageResult {
    val raw = dataScript.find(html)?.groupValues?.get(1) ?: return PageResult.Unreadable
    return parseTikTokData(raw)
}

fun parseTikTokData(json: String): PageResult {
    val scope = runCatching { Json.parseToJsonElement(json) }.getOrNull()["__DEFAULT_SCOPE__"]
    val detail = scope["webapp.video-detail"] ?: scope["webapp.reflow.video.detail"]
    val item = detail["itemInfo"]["itemStruct"]
    // The id becomes a file name later on, so only plain ones are accepted.
    val id = item["id"].text()?.takeIf { Regex("[A-Za-z0-9_-]{1,40}").matches(it) }
    if (id == null) {
        val status = detail["statusCode"].text()?.toIntOrNull() ?: 0
        return if (status != 0) PageResult.Unavailable else PageResult.Unreadable
    }

    val video = item["video"]
    val music = item["music"]
    val videoUrls = buildList {
        add(video["playAddr"].text())
        video["bitrateInfo"].items().forEach { b ->
            val kind = (b["PlayAddr"]["UrlKey"].text().orEmpty() + " " + b["CodecType"].text().orEmpty()).lowercase()
            // bytevc2 is a private ByteDance codec that Android cannot open.
            if ("bytevc2" !in kind && "bvc2" !in kind) b["PlayAddr"]["UrlList"].items().forEach { add(it.text()) }
        }
        add(video["downloadAddr"].text())
    }.mapNotNull(::mediaUrl)
        // These two kinds of address answer with an error or with video that has no audio.
        .filter { URI(it).host != "www.tiktok.com" && !it.substringBefore('?').endsWith("/media-video-hvc1/") }
        .distinct()

    val covers = (listOf(video["originCover"].text(), video["cover"].text()) +
        item["imagePost"]["images"].items().take(1).flatMap { i -> i["imageURL"]["urlList"].items().map { it.text() } } +
        listOf(music["coverLarge"].text())).mapNotNull(::mediaUrl).distinct()

    val musicUrl = mediaUrl(music["playUrl"].text())
    if (videoUrls.isEmpty() && musicUrl == null) return PageResult.NoSound

    val user = item["author"]["uniqueId"].text() ?: item["author"].text()
    val song = music["title"].text()?.trim().orEmpty()
    val isOriginal = song.isEmpty() || music["original"].text() == "true" || isOriginalSoundName(song)
    val caption = item["desc"].text().orEmpty().replace(Regex("""[#@]\S+"""), " ").replace(Regex("""\s+"""), " ").trim()
    return PageResult.Found(TikTokSound(
        id = id,
        title = (if (!isOriginal) song else caption.ifEmpty { t("Sonido original") }).take(120),
        artist = ((if (!isOriginal) music["authorName"].text() else null) ?: user?.let { "@$it" } ?: "TikTok").take(120),
        coverUrls = covers,
        videoUrls = videoUrls,
        musicUrl = musicUrl,
    ))
}

private fun mediaUrl(raw: String?): String? {
    val url = if (raw?.startsWith("//") == true) "https:$raw" else raw
    return url?.takeIf(Hosts::isTikTok)
}

internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
internal fun JsonElement?.items(): List<JsonElement> = (this as? JsonArray).orEmpty()
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
