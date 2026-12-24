package app.eco

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.eco.core.Playlist
import app.eco.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.eco.core.t

sealed interface CardState {
    data object Loading : CardState
    data class Ready(val draft: Draft) : CardState
    data class Saving(val draft: Draft) : CardState
    data class Saved(val draft: Draft) : CardState
    data class Repeated(val draft: Draft, val original: String, val saveAnyway: () -> Unit) : CardState
    data class Failed(val message: String, val suggestFile: Boolean) : CardState
}

class ShareModel(private val app: Application) : AndroidViewModel(app) {
    var state by mutableStateOf<CardState>(CardState.Loading); private set
    private var started = false

    fun start(text: String?, file: Uri?) {
        if (started) return
        started = true
        viewModelScope.launch {
            state = try {
                CardState.Ready(if (file != null) app.eco.saver.fromFile(file) else app.eco.saver.fromLink(text.orEmpty()))
            } catch (e: SaveException) { failed(e) }
        }
    }

    fun save(draft: Draft, title: String, artist: String, playlistId: String?, evenIfRepeated: Boolean = false) {
        state = CardState.Saving(draft)
        app.eco.scope.launch {
            state = try { app.eco.saver.save(draft, title, artist, playlistId, evenIfRepeated); CardState.Saved(draft) }
            catch (e: RepeatedException) { CardState.Repeated(draft, e.original.title) { save(draft, title, artist, playlistId, evenIfRepeated = true) } }
            catch (e: SaveException) { failed(e) }
        }
    }

    override fun onCleared() { when (val s = state) { is CardState.Ready -> s.draft.discard(); is CardState.Repeated -> s.draft.discard(); else -> {} } }

    private fun failed(e: SaveException) = CardState.Failed(e.message.orEmpty(), e.suggestFile)
}

/** The card that appears over TikTok after choosing Eco in the share menu. */
class ShareActivity : ComponentActivity() {
    private val model by viewModels<ShareModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        val file = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        model.start(intent.getStringExtra(Intent.EXTRA_TEXT), file)
        setContent {
            EcoTheme {
                val library by eco.repo.library.collectAsStateWithLifecycle()
                ShareCard(model.state, library.playlists.reversed(), model::save, ::finish)
            }
        }
    }
}

@Composable
fun ShareCard(state: CardState, playlists: List<Playlist>, onSave: (Draft, String, String, String?) -> Unit, onClose: () -> Unit) {
    if (state is CardState.Saved) LaunchedEffect(Unit) { delay(1_400); onClose() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onClose), Alignment.BottomCenter) {
        Surface(Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {}, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp), Card, Paper) {
            Column(Modifier.navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).animateContentSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (state) {
                    CardState.Loading -> {
                        CircularProgressIndicator(Modifier.padding(top = 24.dp))
                        Text(t("Buscando el sonido…"), Modifier.padding(top = 18.dp, bottom = 24.dp), color = Muted)
                    }
                    is CardState.Failed -> {
                        Text(state.message, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                        if (state.suggestFile) Text(
                            t("Prueba así: en TikTok pulsa Compartir > Guardar vídeo. Después abre Eco, pulsa + y elige ese vídeo."),
                            Modifier.padding(top = 10.dp), color = Muted, textAlign = TextAlign.Center)
                        Button(onClose, Modifier.padding(top = 20.dp).fillMaxWidth().height(50.dp)) { Text(t("Entendido")) }
                    }
                    is CardState.Repeated -> {
                        CoverImage(state.draft.cover, Modifier.size(130.dp), RoundedCornerShape(12.dp), small = false)
                        Text(t("Ya tienes este audio"), Modifier.padding(top = 18.dp), style = MaterialTheme.typography.headlineMedium)
                        Text(t("Suena igual que «{0}».", state.original), Modifier.padding(top = 6.dp), color = Muted, textAlign = TextAlign.Center)
                        Button(onClose, Modifier.padding(top = 20.dp).fillMaxWidth().height(50.dp)) { Text(t("No guardar")) }
                        TextButton(state.saveAnyway, Modifier.padding(top = 4.dp)) { Text(t("Guardar igualmente")) }
                    }
                    is CardState.Saved -> {
                        CoverImage(state.draft.cover, Modifier.size(130.dp), RoundedCornerShape(12.dp), small = false)
                        Icon(Icons.Rounded.CheckCircle, null, Modifier.padding(top = 18.dp).size(44.dp), tint = Accent)
                        Text(t("Guardado"), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineMedium)
                    }
                    is CardState.Ready -> DraftForm(state.draft, playlists, false, onSave)
                    is CardState.Saving -> DraftForm(state.draft, playlists, true, onSave)
                }
            }
        }
    }
}

@Composable
private fun DraftForm(draft: Draft, playlists: List<Playlist>, saving: Boolean, onSave: (Draft, String, String, String?) -> Unit) {
    var title by remember(draft) { mutableStateOf(draft.title) }
    var artist by remember(draft) { mutableStateOf(draft.artist) }
    var playlist by remember(draft) { mutableStateOf<String?>(null) }
    CoverImage(draft.cover, Modifier.size(150.dp), RoundedCornerShape(12.dp), small = false)
    if (draft.alreadySaved) Text(t("Ya tienes este sonido"), Modifier.padding(top = 14.dp), color = Accent)
    else {
        OutlinedTextField(title, { title = it.take(120) }, Modifier.padding(top = 16.dp).fillMaxWidth(), !saving, label = { Text(t("Título")) }, singleLine = true)
        OutlinedTextField(artist, { artist = it.take(120) }, Modifier.padding(top = 8.dp).fillMaxWidth(), !saving, label = { Text(t("Artista")) }, singleLine = true)
    }
    if (playlists.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        playlists.forEach { p -> FilterChip(playlist == p.id, { playlist = if (playlist == p.id) null else p.id }, { Text(p.name) }, enabled = !saving) }
    }
    Button({ onSave(draft, title, artist, playlist) }, Modifier.padding(top = 16.dp).fillMaxWidth().height(52.dp), !saving && (!draft.alreadySaved || playlist != null)) {
        if (saving) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Paper)
        else Text(if (draft.alreadySaved) t("Añadir a la playlist") else t("Guardar"), style = MaterialTheme.typography.titleMedium)
    }
}
