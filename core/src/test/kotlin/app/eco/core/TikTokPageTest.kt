package app.eco.core

import org.junit.Assert.*
import org.junit.Test

class TikTokPageTest {
    private fun page(scope: String) =
        """<html><script nonce="x" id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">{"__DEFAULT_SCOPE__":{$scope}}</script></html>"""

    private val item = """{"id":"77","desc":"esta parte uff #edit #fyp","author":{"uniqueId":"velvet.edits","nickname":"Velvet"},
      "music":{"title":"original sound","authorName":"Velvet","original":true,"playUrl":"https://sf16.tiktokcdn.com/m.mp3"},
      "video":{"duration":12,"cover":"https://p16.tiktokcdn.com/c.jpeg","originCover":"https://p16.tiktokcdn.com/o.jpeg",
        "playAddr":"https://v16-webapp-prime.tiktok.com/v.mp4",
        "bitrateInfo":[
          {"Bitrate":900,"CodecType":"h264","PlayAddr":{"UrlKey":"k_h264_540p","UrlList":["https://www.tiktok.com/aweme/v1/play/?a=1","https://v19-webapp.tiktok.com/b.mp4"]}},
          {"Bitrate":300,"CodecType":"bvc2","PlayAddr":{"UrlKey":"k_bytevc2_720p","UrlList":["https://v19-webapp.tiktok.com/bad.mp4"]}},
          {"Bitrate":200,"CodecType":"h265_hvc1","PlayAddr":{"UrlKey":"k_bytevc1_540p","UrlList":["https://v19-webapp.tiktok.com/x/media-video-hvc1/"]}}]}}"""

    private fun found(html: String) = (parseTikTokPage(html) as PageResult.Found).sound

    @Test fun readsVideoAndNamesOriginalSoundFromCaption() {
        val s = found(page(""""webapp.video-detail":{"statusCode":0,"itemInfo":{"itemStruct":$item}}"""))
        assertEquals("77", s.id)
        assertEquals("esta parte uff", s.title)
        assertEquals("@velvet.edits", s.artist)
        assertEquals("https://p16.tiktokcdn.com/o.jpeg", s.coverUrls.first())
        assertEquals(listOf("https://v16-webapp-prime.tiktok.com/v.mp4", "https://v19-webapp.tiktok.com/b.mp4"), s.videoUrls)
        assertEquals("https://sf16.tiktokcdn.com/m.mp3", s.musicUrl)
    }

    @Test fun keepsRealSongName() {
        val named = item.replace("\"title\":\"original sound\"", "\"title\":\"Die For You\"")
            .replace("\"authorName\":\"Velvet\"", "\"authorName\":\"The Weeknd\"").replace("\"original\":true", "\"original\":false")
        val s = found(page(""""webapp.video-detail":{"itemInfo":{"itemStruct":$named}}"""))
        assertEquals("Die For You", s.title); assertEquals("The Weeknd", s.artist)
    }

    @Test fun originalSoundWithoutCaptionGetsReadableName() {
        val s = found(page(""""webapp.video-detail":{"itemInfo":{"itemStruct":${item.replace("esta parte uff ", "")}}}"""))
        assertEquals("Sonido original", s.title)
    }

    @Test fun readsMobilePageAndPhotoPosts() {
        val photo = """{"id":"5","desc":"fotos","author":{"uniqueId":"a"},"music":{"title":"X","authorName":"Y","playUrl":"https://sf16.tiktokcdn.com/m.mp3"},
          "video":{"cover":"","duration":0},"imagePost":{"images":[{"imageURL":{"urlList":["https://p16.tiktokcdn.com/1.jpeg"]}}]}}"""
        val s = found(page(""""webapp.reflow.video.detail":{"itemInfo":{"itemStruct":$photo}}"""))
        assertTrue(s.videoUrls.isEmpty())
        assertEquals(listOf("https://p16.tiktokcdn.com/1.jpeg"), s.coverUrls)
    }

    @Test fun postWithoutAnySoundSaysSo() {
        val item = """{"id":"5","author":{"uniqueId":"a"},"music":{"title":"X","playUrl":""},"video":{"playAddr":""},"imagePost":{"images":[]}}"""
        assertEquals(PageResult.NoSound, parseTikTokPage(page(""""webapp.video-detail":{"itemInfo":{"itemStruct":$item}}""")))
    }

    @Test fun ignoresAddressesOutsideTikTok() {
        val s = found(page(""""webapp.video-detail":{"itemInfo":{"itemStruct":${item.replace("https://v16-webapp-prime.tiktok.com", "https://evil.com")}}}"""))
        assertFalse(s.videoUrls.any { "evil" in it })
    }

    @Test fun refusesIdsThatAreNotPlain() = assertEquals(PageResult.Unreadable,
        parseTikTokPage(page(""""webapp.video-detail":{"itemInfo":{"itemStruct":${item.replace("\"77\"", "\"../../x\"")}}}""")))

    /** With ECO_PAGES=<folder of saved .html pages>, checks the parser against real ones. */
    @Test fun readsRealPagesWhenGiven() {
        val pages = java.io.File(System.getenv("ECO_PAGES") ?: return).listFiles()!!.filter { it.name.endsWith(".html") && "_video_" in it.name }
        assertTrue(pages.isNotEmpty())
        for (f in pages) { val s = found(f.readText()); println("${f.name}: ${s.title} | ${s.artist} | covers ${s.coverUrls.size} | videos ${s.videoUrls.size} | music ${s.musicUrl != null}"); assertNotNull(s.musicUrl); assertTrue(s.coverUrls.isNotEmpty()) }
    }

    @Test fun reportsUnavailable() =
        assertEquals(PageResult.Unavailable, parseTikTokPage(page(""""webapp.video-detail":{"statusCode":10204,"statusMsg":"item doesn't exist"}""")))

    @Test fun reportsUnreadableForChallengeOrGarbage() {
        for (h in listOf("", "<html>Please wait...</html>", page("\"x\":1"),
            """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">{roto</script>""",
            page(""""webapp.video-detail":[]"""), page(""""webapp.video-detail":{"itemInfo":{"itemStruct":{"id":{"a":1}}}}""")))
            assertEquals(PageResult.Unreadable, parseTikTokPage(h))
    }
}
