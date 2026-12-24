package app.eco.core

import org.junit.Assert.*
import org.junit.Test

class UpdatesTest {
    @Test fun comparesVersions() {
        assertTrue(isNewer("1.10", "1.9.9")); assertTrue(isNewer("1.3.1", "1.3")); assertTrue(isNewer("2", "1.9"))
        assertFalse(isNewer("1.3", "1.3.0")); assertFalse(isNewer("1.2.9", "1.3"))
    }

    @Test fun acceptsOnlyReleasesOfThisProject() {
        fun r(tag: String, page: String) = parseRelease("""{"tag_name":"$tag","html_url":"$page","body":"Novedades"}""", "yo/eco")
        assertEquals(Release("1.4", "Novedades", "https://github.com/yo/eco/releases/tag/v1.4"), r("v1.4", "https://github.com/yo/eco/releases/tag/v1.4"))
        assertNull(r("v1.4", "https://evil.com/eco")); assertNull(r("v1.4/../x", "https://github.com/yo/eco/releases/tag/v1.4/../x"))
        assertNull(parseRelease("""{"message":"Not Found"}""", "yo/eco")); assertNull(parseRelease("<html>", "yo/eco"))
    }

    @Test fun addressesAreAllowedOnesOnly() {
        assertTrue(Hosts.isUpdates(latestReleaseUrl("yo/eco"))); assertFalse(Hosts.isUpdates("https://github.com/yo/eco"))
        assertEquals("https://github.com/yo/eco/issues/new?template=sugerencia.yml&version=1.3+%28Android%29", issuesUrl("yo/eco", "sugerencia.yml", "1.3 (Android)"))
    }
}
