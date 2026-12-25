package app.eco.core

import org.junit.Assert.*
import org.junit.Test

class UpdatesTest {
    @Test fun comparesVersions() {
        assertTrue(isNewer("1.10", "1.9.9")); assertTrue(isNewer("1.3.1", "1.3")); assertTrue(isNewer("2", "1.9"))
        assertFalse(isNewer("1.3", "1.3.0")); assertFalse(isNewer("1.2.9", "1.3"))
    }

    @Test fun acceptsOnlyReleasesOfThisProject() {
        fun r(tag: String, page: String, vararg files: String) =
            parseRelease("""{"tag_name":"$tag","html_url":"$page","body":"Novedades","assets":[${files.joinToString { """{"browser_download_url":"$it"}""" }}]}""", "yo/eco")
        val page = "https://github.com/yo/eco/releases/tag/v1.6"; val apk = "https://github.com/yo/eco/releases/download/v1.6/Eco-1.6.apk"
        assertEquals(Release("1.6", "Novedades", apk), r("v1.6", page, "https://github.com/yo/eco/releases/download/v1.6/Eco-Setup-1.6.exe", apk))
        assertNull(r("v1.6", page)!!.apk); assertNull(r("v1.6", page, "https://evil.com/Eco-1.6.apk", apk.replace("yo", "otro"), apk.replace("Eco-1.6", "Eco-1.5"))!!.apk)
        assertNull(r("v1.4", "https://evil.com/eco")); assertNull(r("v1.4/../x", "https://github.com/yo/eco/releases/tag/v1.4/../x"))
        assertNull(parseRelease("""{"message":"Not Found"}""", "yo/eco")); assertNull(parseRelease("<html>", "yo/eco"))
        assertTrue(Hosts.isUpdateFiles(apk)); assertFalse(Hosts.isUpdateFiles(apk.replace("https", "http"))); assertFalse(Hosts.isUpdateFiles("https://github.com.evil.com/a"))
    }

    @Test fun addressesAreAllowedOnesOnly() {
        assertTrue(Hosts.isUpdates(latestReleaseUrl("yo/eco"))); assertFalse(Hosts.isUpdates("https://github.com/yo/eco"))
        assertEquals("https://github.com/yo/eco/issues/new?template=sugerencia.yml&version=1.3+%28Android%29", issuesUrl("yo/eco", "sugerencia.yml", "1.3 (Android)"))
    }
}
