package app.eco

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.eco.core.Library
import app.eco.core.Track
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Fills the app with sample sounds, so the screens can be looked at. Run on its own. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    @Test fun fillLibrary() {
        val i = InstrumentationRegistry.getInstrumentation()
        val app = i.targetContext.applicationContext as EcoApp
        fun copy(asset: String, name: String) = i.context.assets.open(asset).use { a -> app.repo.newFile(name).outputStream().use(a::copyTo) }
        val names = listOf("Noche en la azotea (sped up)" to "@velvet.edits", "Mar adentro" to "Lucía Prado", "esta parte uff" to "@k.lune",
            "Neón y lluvia (slowed)" to "Marea Alta", "Verano 03" to "Los del Muelle")
        app.repo.library.value.tracks.forEach(app.repo::delete)
        var lib = Library()
        names.forEachIndexed { n, (title, artist) ->
            copy("v.mp4", "s$n.audio"); copy("c${n + 1}.jpg", "s$n.jpg")
            lib = lib.add(Track("s$n", title, artist, "s$n.audio", "s$n.jpg", 12_000, n.toLong(), favorite = n % 2 == 0,
                lyrics = if (n == 4) "Primera línea de la letra\nsegunda línea de la letra\n\ny aquí el estribillo" else null))
        }
        lib = lib.createPlaylist("p1", "late night").addToPlaylist("p1", "s1").addToPlaylist("p1", "s3").addToPlaylist("p1", "s0")
            .createPlaylist("p2", "gym").addToPlaylist("p2", "s4")
        app.repo.update { lib }
        Thread.sleep(2000)
        check(File(app.filesDir, "music/library.json").exists())
    }
}
