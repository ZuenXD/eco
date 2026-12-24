package app.eco.core

import org.junit.Assert.*
import org.junit.Test

class LinksTest {
    @Test fun findsShortLinkInsideSharedText() = assertEquals(
        "https://vm.tiktok.com/ZMabc123/",
        findTikTokUrl("Mira este vídeo de @ana! https://vm.tiktok.com/ZMabc123/ #fyp"))

    @Test fun findsFullLinkAndTrimsPunctuation() = assertEquals(
        "https://www.tiktok.com/@a.b/video/123",
        findTikTokUrl("(https://www.tiktok.com/@a.b/video/123)."))

    @Test fun upgradesHttpAndAcceptsLinkWithoutScheme() {
        assertEquals("https://vt.tiktok.com/ZS1/", findTikTokUrl("http://vt.tiktok.com/ZS1/"))
        assertEquals("https://vm.tiktok.com/ZS1/", findTikTokUrl("vm.tiktok.com/ZS1/"))
    }

    @Test fun skipsOtherLinksBeforeTheGoodOne() = assertEquals(
        "https://vm.tiktok.com/ok/", findTikTokUrl("https://example.com/x https://vm.tiktok.com/ok/"))

    @Test fun rejectsLookalikes() {
        for (bad in listOf(
            "https://tiktok.com.evil.com/x", "https://evil-tiktok.com/x", "https://evil.com/tiktok.com/x",
            "https://www.tiktok.com@evil.com/x", "https://user:pw@www.tiktok.com/x", "https://www.tiktok.com:8443/x", "hola", "",
        )) assertNull(bad, findTikTokUrl(bad))
    }

    @Test fun photoPostsAreAskedForAsVideos() {
        assertEquals("https://www.tiktok.com/@a.b_1/video/7240568259186019630",
            photoPostAsVideo("https://www.tiktok.com/@a.b_1/photo/7240568259186019630?_r=1&_t=ZM"))
        assertNull(photoPostAsVideo("https://www.tiktok.com/@a/video/7240568259186019630"))
        assertNull(photoPostAsVideo("https://evil.com/@a/photo/7240568259186019630"))
    }

    @Test fun allowsOnlyKnownHttpsHosts() {
        assertTrue(Hosts.isTikTok("https://v16-webapp-prime.tiktok.com/video/tos/a?x=1"))
        assertTrue(Hosts.isTikTok("https://p16-sign-va.tiktokcdn.com/a.jpeg"))
        assertTrue(Hosts.isTikTok("https://p16-common-sign.tiktokcdn-us.com/a.jpeg"))
        assertFalse(Hosts.isTikTok("http://www.tiktok.com/"))
        assertFalse(Hosts.isTikTok("https://faketiktokcdn.com/a"))
        assertFalse(Hosts.isTikTok("https://127.0.0.1/"))
        assertFalse(Hosts.isTikTok("file:///data/data"))
        assertTrue(Hosts.isLyrics("https://lrclib.net/api/search?q=a"))
        assertFalse(Hosts.isLyrics("https://www.tiktok.com/"))
    }
}
