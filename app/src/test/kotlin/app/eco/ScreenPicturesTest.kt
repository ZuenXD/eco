package app.eco

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eco.core.Adjust
import app.eco.core.Library
import app.eco.core.Listening
import app.eco.core.Release
import app.eco.core.Strings
import app.eco.core.Track
import app.eco.core.sync.Computer
import app.eco.core.sync.PlayerAsk
import app.eco.core.sync.Playing
import app.eco.core.waveform
import app.eco.core.yearSummary
import app.eco.ui.*
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/** Draws each screen to build/pictures, to look at them without a phone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "es-w393dp-h851dp-420dpi")
class ScreenPicturesTest {
    private val app get() = ApplicationProvider.getApplicationContext<EcoApp>()
    private val out = File("build/pictures").apply { mkdirs() }
    private lateinit var lib: Library

    @Before fun fill() {
        // Loads the graphics library here, not on the thread that reads the covers.
        val bytes = javaClass.getResourceAsStream("/c1.jpg")!!.readBytes()
        Bitmap.createScaledBitmap(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size), 16, 16, true).getPixel(0, 0)
        android.graphics.Path().approximate(0.5f); android.graphics.Matrix().mapPoints(floatArrayOf(0f, 0f))
        java.nio.FloatBuffer.allocate(1); android.graphics.Typeface.create("sans-serif", 0)
        val names = listOf("Noche en la azotea (sped up)" to "@velvet.edits", "Mar adentro" to "Lucía Prado", "esta parte uff" to "@k.lune",
            "Neón y lluvia (slowed)" to "Marea Alta", "Verano 03" to "Los del Muelle")
        lib = Library()
        names.forEachIndexed { n, (title, artist) ->
            app.repo.newFile("s$n.jpg").writeBytes(javaClass.getResourceAsStream("/c${n + 1}.jpg")!!.readBytes())
            lib = lib.add(Track("s$n", title, artist, "s$n.audio", "s$n.jpg", 12_000L + n * 7_300, n.toLong(), n % 2 == 0,
                if (n == 0) "Primera línea de la letra\nsegunda línea de la letra\n\ny aquí el estribillo" else null))
        }
        lib = lib.createPlaylist("p1", "late night").addToPlaylist("p1", "s1").addToPlaylist("p1", "s3").addToPlaylist("p1", "s0")
            .createPlaylist("p2", "gym").addToPlaylist("p2", "s4")
    }

    private fun ui(playing: String? = null): EcoUi {
        val player = PlayerConnection(app)
        if (playing != null) {
            state(player, "currentId", playing); state(player, "isPlaying", true)
        }
        return ui(app.repo, player)
    }

    private fun ui(repo: Repository, player: PlayerConnection) = EcoUi(repo, player, app.lyrics, {}, {}, ComputerLink(repo) { emptyMap() }, app.transfer, {}, {},
        Updater(app, app.scope, "yo/eco", "1.3"), LanguageChoice(app) {}, {}, { t -> waveform(FloatArray(900) { i -> (0.35f + 0.3f * kotlin.math.sin(i / 23f + t.title.length) + 0.3f * kotlin.math.sin(i / 7f)).coerceAtLeast(0.02f) }) },
        app.handoff, app.sleep, {}, { _, _ -> })

    private fun state(p: PlayerConnection, name: String, value: Any) {
        val f = PlayerConnection::class.java.getDeclaredField("$name\$delegate").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val target = f.get(p) as MutableState<Any>
        target.value = value
    }

    private fun picture(name: String, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { CompositionLocalProvider(LocalInspectionMode provides true) { EcoTheme { Surface(color = Ink, contentColor = Paper) { content() } } } }
        // Covers load on another thread.
        repeat(25) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); Thread.sleep(60) }
        val views = Class.forName("android.view.WindowManagerGlobal").let { c ->
            val g = c.getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST")
            (c.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<View>).toList()
        }
        val base = activity.window.decorView
        val bitmap = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        views.dropWhile { it !== base }.forEach { v ->
            if (v !== base) canvas.drawColor(0x99000000.toInt())
            canvas.save(); val at = IntArray(2).also(v::getLocationOnScreen); canvas.translate(at[0].toFloat(), at[1].toFloat()); v.draw(canvas); canvas.restore()
        }
        val file = File(out, "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.length() > 5_000)
        activity.finish()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun welcome() = picture("1-bienvenida") { EcoApp(ui()) {} }
    @Test fun home() { app.repo.update { lib }; picture("2-inicio") { EcoApp(ui("s0")) {} } }
    @Test fun library() = picture("3-biblioteca") { LibraryScreen(ui(), lib) {} }
    @Test fun playlist() { app.repo.update { lib }; picture("4-playlist") { CollectionScreen(ui("s3").apply { repeated = mapOf("s0" to "s1") }, lib, "p1") {} } }
    @Test fun player() = picture("5-reproductor") { NowPlaying(ui("s0"), lib.track("s0")!!) {} }
    private val heard get() = Listening(mapOf(2028 to 205_260_000L, 2027 to 741_000_000L, 2026 to 600_000_000L),
        sounds = mapOf(2028 to mapOf("s0" to 64_000_000L, "s3" to 41_000_000L, "s1" to 30_500_000L, "s4" to 9_000_000L, "s2" to 2_400_000L), 2027 to mapOf("s1" to 9_000_000L)))
    @Test fun listening() { app.repo.updateListening { heard }; picture("11-escucha") { ListeningScreen(ui(), lib, year = 2028) {} } }
    private fun story(page: Int) = picture("2$page-resumen") { YearStory(ui(), yearSummary(lib, heard, 2028).copy(saved = 5), page) {} }
    @Test fun story0() = story(0)
    @Test fun story1() = story(1)
    @Test fun story2() = story(2)
    @Test fun story3() = story(3)
    @Test fun settings() = picture("12-ajustes") { SettingsScreen(ui().apply { updates.state = Updater.State.Found(Release("1.4", "- Más rápido\n- Arreglos", "x")) }) {} }
    @Test fun german() { Strings.use("de", "es"); try { picture("30-aleman") { SettingsScreen(ui()) {} } } finally { Strings.use("es", "es") } }
    @Test fun repeatedList() { app.repo.update { lib }; picture("15-repetidos") { CollectionScreen(ui().apply { repeated = mapOf("s3" to "s1", "s4" to "s2") }, lib, REPEATED) {} } }
    @Test fun connection() = picture("13-codigo") {
        Column(Modifier.padding(20.dp)) { Connection(ComputerLink.State.On("K7QM2XPD9F", "192.168.1.34", "Esperando al ordenador…")) }
    }
    @Test fun adjust() = picture("16-modificar") { Column { AdjustSheet(ui("s1"), lib.track("s1")!!.copy(adjust = Adjust(1.25f, startMs = 4_000, endMs = 15_300, volume = 1.3f))) } }
    @Test fun adjustTone() = picture("17-tono") { Column { AdjustSheet(ui("s1"), lib.track("s1")!!.copy(adjust = Adjust(0.85f, tone = -2f))) } }
    @Test fun sleep() { app.sleep.minutes(30); try { picture("18-temporizador") { Column { SleepSheet(ui("s1")) {} } } } finally { app.sleep.cancel() } }
    @Test fun devices() {
        app.repo.update { lib }
        app.handoff.reply(Computer("pc", "PC-DE-ANA", ""), PlayerAsk(now = Playing("s1")))
        picture("19-dispositivos") { Column { DevicesSheet(ui(), lib) {} } }
        app.handoff.reply(Computer("pc", "PC-DE-ANA", ""), PlayerAsk(now = Playing("s1")))
        picture("19-suena-en-el-pc") { EcoApp(ui()) {} }
    }
    @Test fun updateReady() { app.repo.update { lib }; picture("2-actualizar") { EcoApp(ui().apply { updates.state = Updater.State.Ready("1.6") }) {} } }
    @Test fun yearPicture() {
        val p = yearPicture(yearSummary(lib, heard, 2028).copy(saved = 5)) { app.repo.cover(lib.track(listOf("s0", "s3", "s1", "s4", "s2")[it])!!) }
        File(out, "25-imagen-resumen.png").outputStream().use { p.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun search() = picture("6-buscar") { SearchScreen(ui(), lib) }
    @Test fun trackMenu() = picture("7-menu") { Overlays(ui().apply { overlay = Overlay.TrackMenu("s1", "p1") }, lib) }
    @Test fun lyrics() = picture("8-letra") { Overlays(ui().apply { overlay = Overlay.FindLyrics("s0") }, lib) }

    private val draft get() = Draft("x", "esta parte uff", "@velvet.edits", app.repo.newFile("s2.jpg"), false) { it }
    @Test fun shareReady() = picture("9-guardar") { ShareCard(CardState.Ready(draft), lib.playlists, { _, _, _, _ -> }, {}) }
    @Test fun shareRepeated() = picture("14-repetido") { ShareCard(CardState.Repeated(draft, "Verano 03") {}, emptyList(), { _, _, _, _ -> }, {}) }
    @Test fun shareFailed() = picture("10-error") { ShareCard(CardState.Failed("TikTok no ha dejado leer este vídeo.", true), emptyList(), { _, _, _, _ -> }, {}) }
}
