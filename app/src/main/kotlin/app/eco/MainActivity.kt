package app.eco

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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.eco.core.findTikTokUrl
import kotlinx.coroutines.launch
import app.eco.ui.*

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerConnection

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) openCard { setType("video/*"); putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) eco.transfer.export(it) }
    private val copy = registerForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) eco.transfer.restore(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        player = PlayerConnection(this).apply { connect() }
        val ui = EcoUi(eco.repo, player, eco.lyrics, ::pasteLink, { picker.launch(arrayOf("video/*", "audio/*")) }, eco.link, eco.transfer,
            exportMusic = { folder.launch(null) }, restoreCopy = { copy.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) })
        lifecycleScope.launch { eco.repeats.repeated.collect { ui.repeated = it } }
        setContent { EcoTheme { EcoApp(ui) { toast("No se ha podido reproducir este sonido.") } } }
    }

    override fun onDestroy() { player.disconnect(); super.onDestroy() }

    private fun pasteLink() {
        val text = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val link = findTikTokUrl(text)
        if (link == null) toast("Primero copia el enlace en TikTok: Compartir > Copiar enlace.")
        else openCard { setType("text/plain"); putExtra(Intent.EXTRA_TEXT, link) }
    }

    private fun openCard(fill: Intent.() -> Unit) = startActivity(Intent(this, ShareActivity::class.java).setAction(Intent.ACTION_SEND).apply(fill))

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}

private class Tab(val name: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val tabs = listOf(Tab("home", "Inicio", Icons.Rounded.Home), Tab("search", "Buscar", Icons.Rounded.Search), Tab("library", "Biblioteca", Icons.Rounded.LibraryMusic))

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
                if (current != null) MiniPlayer(ui, current) { fullPlayer = true }
                NavigationBar(containerColor = Ink) {
                    tabs.forEach { t ->
                        NavigationBarItem(tab == t.name, { tab = t.name; collection = null }, { Icon(t.icon, null) }, label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = Paper, selectedTextColor = Paper, unselectedIconColor = Muted, unselectedTextColor = Muted, indicatorColor = CardHigh))
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val id = collection
            when {
                id == COMPUTER -> ComputerScreen(ui) { collection = null }
                id == LISTENING -> ListeningScreen(ui) { collection = null }
                id != null -> CollectionScreen(ui, library, id) { collection = null }
                tab == "search" -> SearchScreen(ui, library)
                tab == "library" -> LibraryScreen(ui, library) { collection = it }
                else -> HomeScreen(ui, library) { collection = it }
            }
        }
    }
    AnimatedVisibility(fullPlayer && current != null, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
        // Keeps showing the last track while the screen slides away.
        val shown = remember { mutableStateOf(current) }.apply { if (current != null) value = current }.value
        BackHandler { fullPlayer = false }
        if (shown != null) Surface(color = Color.Transparent, contentColor = Paper) { NowPlaying(ui, shown) { fullPlayer = false } }
    }
    Overlays(ui, library)
}
