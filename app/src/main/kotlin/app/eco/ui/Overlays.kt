package app.eco.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.eco.core.Library
import app.eco.core.LyricsHit
import app.eco.core.Track
import app.eco.core.cleanSongQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun Overlays(ui: EcoUi, library: Library) {
    val close = { ui.overlay = null }
    when (val o = ui.overlay) {
        null -> {}
        Overlay.AddSound -> Sheet(close) {
            Text("Añadir un sonido", Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            MenuLine(Icons.Rounded.Link, "Pegar un enlace de TikTok") { close(); ui.pasteLink() }
            MenuLine(Icons.Rounded.VideoFile, "Elegir un vídeo o audio del móvil") { close(); ui.pickFile() }
            Text("Lo más rápido: en TikTok, pulsa Compartir y elige Eco.", Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Muted)
        }
        is Overlay.TrackMenu -> library.track(o.trackId)?.let { TrackMenu(ui, it, o.playlistId, close) }
        is Overlay.PickPlaylist -> Sheet(close) {
            Text("Añadir a…", Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            MenuLine(Icons.Rounded.Add, "Nueva playlist") { ui.overlay = Overlay.NewPlaylist(o.trackId) }
            library.playlists.reversed().forEach { p ->
                val inside = o.trackId in p.trackIds
                MenuLine(if (inside) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.QueueMusic, p.name) {
                    ui.repo.update { it.addToPlaylist(p.id, o.trackId) }; close()
                }
            }
        }
        is Overlay.NewPlaylist -> FieldsDialog("Nueva playlist", listOf("Nombre"), listOf(""), "Crear", close) { ui.createPlaylist(it[0], o.trackId); close() }
        is Overlay.RenamePlaylist -> library.playlist(o.playlistId)?.let { p ->
            FieldsDialog("Cambiar nombre", listOf("Nombre"), listOf(p.name), "Guardar", close) { v -> ui.repo.update { it.renamePlaylist(p.id, v[0]) }; close() }
        }
        is Overlay.DeletePlaylist -> library.playlist(o.playlistId)?.let { p ->
            ConfirmDialog("¿Eliminar «${p.name}»?", "Los sonidos seguirán en tu biblioteca.", "Eliminar", close) { ui.repo.update { it.deletePlaylist(p.id) }; close() }
        }
        is Overlay.RenameTrack -> library.track(o.trackId)?.let { t ->
            FieldsDialog("Editar sonido", listOf("Título", "Artista"), listOf(t.title, t.artist), "Guardar", close) { v -> ui.repo.update { it.rename(t.id, v[0], v[1]) }; close() }
        }
        is Overlay.DeleteTrack -> library.track(o.trackId)?.let { t ->
            ConfirmDialog("¿Eliminar «${t.title}»?", "Se borrará del móvil. Si el TikTok ya no existe, no podrás recuperarlo.", "Eliminar", close) { ui.delete(t); close() }
        }
        is Overlay.ForgetComputer -> ui.repo.computers.value.find { it.id == o.id }?.let { c ->
            ConfirmDialog("¿Desvincular «${c.name}»?", "Dejará de ponerse al día. Los sonidos que ya tenga allí no se borran.", "Desvincular", close) { ui.link.forget(c); close() }
        }
        is Overlay.FindLyrics -> library.track(o.trackId)?.let { FindLyrics(ui, it, close) }
        is Overlay.WriteLyrics -> library.track(o.trackId)?.let { WriteLyrics(ui, it, close) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Card,
) { Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp), content = content) }

@Composable
private fun TrackMenu(ui: EcoUi, t: Track, playlistId: String?, close: () -> Unit) = Sheet(close) {
    Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        CoverImage(ui.cover(t), Modifier.size(52.dp), RoundedCornerShape(6.dp))
        Column(Modifier.padding(start = 14.dp)) {
            Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.artist, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ui.repeated[t.id]?.let(ui.repo.library.value::track)?.let { Text("Suena igual que «${it.title}»", color = Accent, style = MaterialTheme.typography.bodySmall) }
        }
    }
    HorizontalDivider()
    MenuLine(if (t.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (t.favorite) "Quitar de favoritos" else "Añadir a favoritos") {
        ui.repo.update { it.toggleFavorite(t.id) }; close()
    }
    MenuLine(Icons.AutoMirrored.Rounded.PlaylistAdd, "Añadir a una playlist") { ui.overlay = Overlay.PickPlaylist(t.id) }
    MenuLine(Icons.AutoMirrored.Rounded.QueueMusic, "Reproducir a continuación") { ui.player.playNext(t); close() }
    MenuLine(Icons.Rounded.Lyrics, if (t.lyrics == null) "Buscar letra" else "Cambiar letra") { ui.overlay = Overlay.FindLyrics(t.id) }
    MenuLine(Icons.Rounded.Edit, "Editar título y artista") { ui.overlay = Overlay.RenameTrack(t.id) }
    if (playlistId != null) MenuLine(Icons.Rounded.RemoveCircleOutline, "Quitar de esta playlist") { ui.repo.update { it.removeFromPlaylist(playlistId, t.id) }; close() }
    MenuLine(Icons.Rounded.Delete, "Eliminar del móvil") { ui.overlay = Overlay.DeleteTrack(t.id) }
}

private sealed interface Search {
    data object Idle : Search
    data object Running : Search
    data object Failed : Search
    data class Done(val hits: List<LyricsHit>) : Search
}

@Composable
private fun FindLyrics(ui: EcoUi, t: Track, close: () -> Unit) {
    var song by remember { mutableStateOf(cleanSongQuery(t.title)) }
    var artist by remember { mutableStateOf(t.artist.takeUnless { it.startsWith("@") || it == "TikTok" || it == "Desde tu móvil" }.orEmpty()) }
    var search by remember { mutableStateOf<Search>(Search.Idle) }
    val scope = rememberCoroutineScope()
    Sheet(close) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Buscar letra", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(song, { song = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Canción") }, singleLine = true)
            OutlinedTextField(artist, { artist = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Artista (opcional)") }, singleLine = true)
            Text("Solo se envía lo que escribas aquí, a lrclib.net.", color = Muted, style = MaterialTheme.typography.bodySmall)
            Button({
                search = Search.Running
                scope.launch {
                    search = try { Search.Done(ui.lyrics.search(song, artist)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Search.Failed }
                }
            }, Modifier.fillMaxWidth(), enabled = song.isNotBlank() && search != Search.Running) { Text(if (search == Search.Running) "Buscando…" else "Buscar") }
            when (val s = search) {
                Search.Failed -> Text("No se ha podido buscar. Comprueba la conexión.", color = MaterialTheme.colorScheme.error)
                is Search.Done -> Text(if (s.hits.isEmpty()) "No hay resultados. Revisa el nombre o escribe la letra a mano." else "Elige la que corresponda:", color = Muted)
                else -> {}
            }
        }
        (search as? Search.Done)?.hits?.forEach { hit ->
            Column(Modifier.fillMaxWidth().clickable { ui.repo.update { it.setLyrics(t.id, hit.lyrics) }; close() }.padding(horizontal = 24.dp, vertical = 10.dp)) {
                Text("${hit.title} · ${hit.artist}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hit.lyrics.lineSequence().filter { it.isNotBlank() }.take(2).joinToString(" / "), color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton({ ui.overlay = Overlay.WriteLyrics(t.id) }, Modifier.padding(horizontal = 16.dp)) { Text("Escribirla a mano") }
    }
}

@Composable
private fun WriteLyrics(ui: EcoUi, t: Track, close: () -> Unit) {
    var text by remember { mutableStateOf(t.lyrics.orEmpty()) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Letra") },
        text = { OutlinedTextField(text, { text = it.take(20_000) }, Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 380.dp), placeholder = { Text("Escribe o pega la letra") }) },
        confirmButton = { TextButton({ ui.repo.update { it.setLyrics(t.id, text) }; close() }) { Text("Guardar") } },
        dismissButton = { TextButton(close) { Text("Cancelar") } },
    )
}
