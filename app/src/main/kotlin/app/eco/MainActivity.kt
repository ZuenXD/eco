package app.eco

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.SystemBarStyle
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.eco.core.findTikTokUrl
import app.eco.core.yearSummary
import kotlinx.coroutines.launch
import java.io.File
import app.eco.ui.*
import app.eco.core.t

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerConnection

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        eco.picking = false
        if (uri != null) openCard { setType("video/*"); putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { eco.picking = false; if (it != null) eco.transfer.export(it) }
    private val copy = registerForActivityResult(ActivityResultContracts.OpenDocument()) { eco.picking = false; if (it != null) eco.transfer.restore(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        player = PlayerConnection(this).apply { connect() }
        val ui = EcoUi(eco.repo, player, eco.lyrics, ::pasteLink, { eco.picking = true; picker.launch(arrayOf("video/*", "audio/*")) }, eco.link, eco.transfer,
            exportMusic = { eco.picking = true; folder.launch(null) }, restoreCopy = { eco.picking = true; copy.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
            updates = eco.updates, languages = LanguageChoice(this) { recreate() }, openPage = ::openPage, wave = eco.repeats::wave, handoff = eco.handoff, sleep = eco.sleep, installUpdate = ::installUpdate, share = ::share)
        lifecycleScope.launch { eco.repeats.repeated.collect { ui.repeated = it } }
        setContent { EcoTheme { EcoApp(ui) { toast(t("No se ha podido reproducir este sonido.")) } } }
    }

    override fun onStart() {
        super.onStart()
        eco.updates.arrived(::installUpdate)
        eco.handoff.start = { p -> player.resume(p.queue.mapNotNull(eco.repo.library.value::track), p) }
    }

    override fun onStop() { eco.handoff.start = null; super.onStop() }

    private fun installUpdate() {
        val open = { i: Intent -> runCatching { startActivity(i) }; Unit }
        if (eco.updates.askPermission(open)) toast(t("Activa «Permitir desde esta fuente» y vuelve a Eco. Solo hace falta la primera vez."))
        else eco.updates.install(open)
    }

    private fun share(picture: File, title: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.share", picture)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(title, uri)
        startActivity(Intent.createChooser(send, title))
    }

    override fun onDestroy() { player.disconnect(); super.onDestroy() }

    private fun pasteLink() {
        val text = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val link = findTikTokUrl(text)
        if (link == null) toast(t("Primero copia el enlace en TikTok: Compartir > Copiar enlace."))
        else openCard { setType("text/plain"); putExtra(Intent.EXTRA_TEXT, link) }
    }

    private fun openPage(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (e: ActivityNotFoundException) { toast(t("No hay ningún navegador para abrir la página.")) }
    }

    private fun openCard(fill: Intent.() -> Unit) = startActivity(Intent(this, ShareActivity::class.java).setAction(Intent.ACTION_SEND).apply(fill))

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}

private class Tab(val name: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private fun tabs() = listOf(Tab("home", t("Inicio"), Icons.Rounded.Home), Tab("search", t("Buscar"), Icons.Rounded.Search), Tab("library", t("Biblioteca"), Icons.Rounded.LibraryMusic))

@Composable
fun EcoApp(ui: EcoUi, onPlayError: () -> Unit) {
    val library by ui.repo.library.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("home") }
    var collection by rememberSaveable { mutableStateOf<String?>(null) }
    var fullPlayer by rememberSaveable { mutableStateOf(false) }
    val current = ui.player.currentId?.let(library::track)

    if (ui.player.failed) LaunchedEffect(Unit) { onPlayError(); ui.player.failed = false }
    BackHandler(tab != "home" && collection == null) { tab = "home" }
    BackHandler(collection != null) { collection = null }

    Scaffold(
        containerColor = Ink,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            Column {
                val away = ui.handoff.peer?.takeIf { it.now?.playing == true && !ui.player.isPlaying }
                AnimatedVisibility(away != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    val shown = remember { mutableStateOf(away) }.apply { if (away != null) value = away }.value
                    if (shown != null) PlayingElsewhere(ui, shown, library)
                }
                AnimatedVisibility(current != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    val shown = remember { mutableStateOf(current) }.apply { if (current != null) value = current }.value
                    if (shown != null) MiniPlayer(ui, shown) { fullPlayer = true }
                }
                NavigationBar(containerColor = Ink) {
                    tabs().forEach { tab_ ->
                        NavigationBarItem(tab == tab_.name, { tab = tab_.name; collection = null }, { Icon(tab_.icon, null) }, label = { Text(tab_.label) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = Paper, selectedTextColor = Paper, unselectedIconColor = Muted, unselectedTextColor = Muted, indicatorColor = CardHigh))
                    }
                }
            }
        },
    ) { padding ->
        // Each screen keeps its place in the list while others are open.
        val kept = rememberSaveableStateHolder()
        AnimatedContent(collection ?: tab, Modifier.fillMaxSize().padding(padding), transitionSpec = { between(initialState, targetState) }, label = "screen") { id ->
            kept.SaveableStateProvider(id) {
                Box(Modifier.fillMaxSize().background(Ink)) {
                    when (id) {
                        "home" -> HomeScreen(ui, library) { collection = it }
                        "search" -> SearchScreen(ui, library)
                        "library" -> LibraryScreen(ui, library) { collection = it }
                        SETTINGS -> SettingsScreen(ui) { collection = null }
                        LISTENING -> ListeningScreen(ui, library) { collection = null }
                        else -> CollectionScreen(ui, library, id) { collection = null }
                    }
                }
            }
        }
    }
    AnimatedVisibility(fullPlayer && current != null, enter = slideInVertically(spring(0.9f, 380f)) { it }, exit = slideOutVertically(tween(260)) { it }) {
        // Keeps showing the last track while the screen slides away.
        val shown = remember { mutableStateOf(current) }.apply { if (current != null) value = current }.value
        BackHandler { fullPlayer = false }
        if (shown != null) Surface(color = Color.Transparent, contentColor = Paper) { NowPlaying(ui, shown) { fullPlayer = false } }
    }
    AnimatedVisibility(ui.story != null, enter = fadeIn(tween(250)) + scaleIn(tween(300), 0.92f), exit = fadeOut(tween(200)) + scaleOut(tween(200), 0.95f)) {
        val listening by ui.repo.listening.collectAsStateWithLifecycle()
        val year = remember { ui.story } ?: return@AnimatedVisibility
        val summary = remember(year) { yearSummary(library, listening, year, notArtists = notArtists()) }
        BackHandler { ui.story = null }
        if (summary.top.isNotEmpty()) Surface(color = Ink, contentColor = Paper) { YearStory(ui, summary) { ui.story = null } }
        else LaunchedEffect(Unit) { ui.story = null }
    }
    Overlays(ui, library)
    ui.handoff.problem?.let { text ->
        val context = LocalContext.current
        LaunchedEffect(text) { Toast.makeText(context, text, Toast.LENGTH_LONG).show(); ui.handoff.problem = null }
    }
}

/** Screens of the bar cross over; lists come from the side; the ones behind a top button grow out of it. */
private fun between(from: String, to: String): ContentTransform {
    val tabs = setOf("home", "search", "library"); val buttons = setOf(SETTINGS, LISTENING)
    val corner = TransformOrigin(0.8f, 0.04f)
    return when {
        to in buttons -> (scaleIn(tween(320, easing = FastOutSlowInEasing), 0.6f, corner) + fadeIn(tween(200))) togetherWith fadeOut(tween(250))
        from in buttons -> (fadeIn(tween(200)) togetherWith (scaleOut(tween(260, easing = FastOutSlowInEasing), 0.6f, corner) + fadeOut(tween(220)))).apply { targetContentZIndex = -1f }
        to !in tabs -> (slideInHorizontally(tween(300)) { it / 3 } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(300)) { -it / 8 } + fadeOut(tween(200)))
        from !in tabs -> (slideInHorizontally(tween(280)) { -it / 8 } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(280)) { it / 3 } + fadeOut(tween(180)))
        else -> (fadeIn(tween(220, 60)) + scaleIn(tween(260, 60), 0.97f)) togetherWith fadeOut(tween(90))
    }
}
