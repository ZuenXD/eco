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
import app.eco.core.Strings
import app.eco.core.Track
import app.eco.core.cleanSongQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.eco.core.t

@Composable
fun Overlays(ui: EcoUi, library: Library) {
    val close = { ui.overlay = null }
    when (val o = ui.overlay) {
        null -> {}
        Overlay.AddSound -> Sheet(close) {
            Text(t("Añadir un sonido"), Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            MenuLine(Icons.Rounded.Link, t("Pegar un enlace de TikTok")) { close(); ui.pasteLink() }
            MenuLine(Icons.Rounded.VideoFile, t("Elegir un vídeo o audio del móvil")) { close(); ui.pickFile() }
            Text(t("Lo más rápido: en TikTok, pulsa Compartir y elige Eco."), Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Muted)
        }
        Overlay.PickLanguage -> Sheet(close) {
            Text(t("Idioma"), Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            (listOf<Pair<String?, String>>(null to t("Automático (el del móvil)")) + Strings.languages.toList()).forEach { (code, name) ->
                MenuLine(if (ui.languages.chosen == code) Icons.Rounded.Check else Icons.Rounded.Language, name) { close(); ui.languages.choose(code) }
            }
        }
        Overlay.Suggest -> Sheet(close) {
            Text(t("Enviar una sugerencia"), Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            Text(t("Se abrirá la página de Eco en GitHub, donde hace falta una cuenta gratuita. Lo que escribas allí será público; Eco solo añade su versión y la de Android."),
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Muted)
            MenuLine(Icons.Rounded.Lightbulb, t("Tengo una idea")) { close(); ui.openPage(ui.updates.issue("sugerencia.yml")) }
            MenuLine(Icons.Rounded.BugReport, t("Algo no funciona")) { close(); ui.openPage(ui.updates.issue("fallo.yml")) }
        }
        is Overlay.Adjust -> library.track(o.trackId)?.let { Sheet(close) { AdjustSheet(ui, it) } }
        Overlay.Sleep -> Sheet(close) { SleepSheet(ui, close) }
        Overlay.Devices -> Sheet(close) { DevicesSheet(ui, library, close) }
        is Overlay.TrackMenu -> library.track(o.trackId)?.let { TrackMenu(ui, it, o.playlistId, close) }
        is Overlay.PickPlaylist -> Sheet(close) {
            Text(t("Añadir a…"), Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            MenuLine(Icons.Rounded.Add, t("Nueva playlist")) { ui.overlay = Overlay.NewPlaylist(o.trackId) }
            library.playlists.reversed().forEach { p ->
                val inside = o.trackId in p.trackIds
                MenuLine(if (inside) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.QueueMusic, p.name) {
                    ui.repo.update { it.addToPlaylist(p.id, o.trackId) }; close()
                }
            }
        }
        is Overlay.NewPlaylist -> FieldsDialog(t("Nueva playlist"), listOf(t("Nombre")), listOf(""), t("Crear"), close) { ui.createPlaylist(it[0], o.trackId); close() }
        is Overlay.RenamePlaylist -> library.playlist(o.playlistId)?.let { p ->
            FieldsDialog(t("Cambiar nombre"), listOf(t("Nombre")), listOf(p.name), t("Guardar"), close) { v -> ui.repo.update { it.renamePlaylist(p.id, v[0]) }; close() }
        }
        is Overlay.DeletePlaylist -> library.playlist(o.playlistId)?.let { p ->
            ConfirmDialog(t("¿Eliminar «{0}»?", p.name), t("Los sonidos seguirán en tu biblioteca."), t("Eliminar"), close) { ui.repo.update { it.deletePlaylist(p.id) }; close() }
        }
        is Overlay.RenameTrack -> library.track(o.trackId)?.let { t ->
            FieldsDialog(t("Editar sonido"), listOf(t("Título"), t("Artista")), listOf(t.title, t.artist), t("Guardar"), close) { v -> ui.repo.update { it.rename(t.id, v[0], v[1]) }; close() }
        }
        is Overlay.DeleteTrack -> library.track(o.trackId)?.let { t ->
            ConfirmDialog(t("¿Eliminar «{0}»?", t.title), t("Se borrará del móvil. Si el TikTok ya no existe, no podrás recuperarlo."), t("Eliminar"), close) { ui.delete(t); close() }
        }
        is Overlay.ForgetComputer -> ui.repo.computers.value.find { it.id == o.id }?.let { c ->
            ConfirmDialog(t("¿Desvincular «{0}»?", c.name), t("Dejará de ponerse al día. Los sonidos que ya tenga allí no se borran."), t("Desvincular"), close) { ui.link.forget(c); close() }
        }
        is Overlay.FindLyrics -> library.track(o.trackId)?.let { FindLyrics(ui, it, close) }
        is Overlay.WriteLyrics -> library.track(o.trackId)?.let { WriteLyrics(ui, it, close) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Card,
) { Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp), content = content) }

@Composable
private fun TrackMenu(ui: EcoUi, t: Track, playlistId: String?, close: () -> Unit) = Sheet(close) {
    Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        CoverImage(ui.cover(t), Modifier.size(52.dp), RoundedCornerShape(6.dp))
        Column(Modifier.padding(start = 14.dp)) {
            Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.artist, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ui.repeatNote(t.id)?.let { Text(it, color = Accent, style = MaterialTheme.typography.bodySmall) }
        }
    }
    HorizontalDivider()
    MenuLine(if (t.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (t.favorite) t("Quitar de favoritos") else t("Añadir a favoritos")) {
        ui.repo.update { it.toggleFavorite(t.id) }; close()
    }
    MenuLine(Icons.AutoMirrored.Rounded.PlaylistAdd, t("Añadir a una playlist")) { ui.overlay = Overlay.PickPlaylist(t.id) }
    MenuLine(Icons.AutoMirrored.Rounded.QueueMusic, t("Reproducir a continuación")) { ui.player.playNext(t); close() }
    MenuLine(Icons.Rounded.Tune, t("Modificar el sonido")) { ui.overlay = Overlay.Adjust(t.id) }
    MenuLine(Icons.Rounded.Lyrics, if (t.lyrics == null) t("Buscar letra") else t("Cambiar letra")) { ui.overlay = Overlay.FindLyrics(t.id) }
    MenuLine(Icons.Rounded.Edit, t("Editar título y artista")) { ui.overlay = Overlay.RenameTrack(t.id) }
    if (playlistId != null) MenuLine(Icons.Rounded.RemoveCircleOutline, t("Quitar de esta playlist")) { ui.repo.update { it.removeFromPlaylist(playlistId, t.id) }; close() }
    MenuLine(Icons.Rounded.Delete, t("Eliminar del móvil")) { ui.overlay = Overlay.DeleteTrack(t.id) }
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
    var artist by remember { mutableStateOf(t.artist.takeUnless { it.startsWith("@") || it in notArtists() }.orEmpty()) }
    var search by remember { mutableStateOf<Search>(Search.Idle) }
    val scope = rememberCoroutineScope()
    Sheet(close) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("Buscar letra"), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(song, { song = it.take(120) }, Modifier.fillMaxWidth(), label = { Text(t("Canción")) }, singleLine = true)
            OutlinedTextField(artist, { artist = it.take(120) }, Modifier.fillMaxWidth(), label = { Text(t("Artista (opcional)")) }, singleLine = true)
            Text(t("Solo se envía lo que escribas aquí, a lrclib.net."), color = Muted, style = MaterialTheme.typography.bodySmall)
            Button({
                search = Search.Running
                scope.launch {
                    search = try { Search.Done(ui.lyrics.search(song, artist)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Search.Failed }
                }
            }, Modifier.fillMaxWidth(), enabled = song.isNotBlank() && search != Search.Running) { Text(if (search == Search.Running) t("Buscando…") else t("Buscar")) }
            when (val s = search) {
                Search.Failed -> Text(t("No se ha podido buscar. Comprueba la conexión."), color = MaterialTheme.colorScheme.error)
                is Search.Done -> Text(if (s.hits.isEmpty()) t("No hay resultados. Revisa el nombre o escribe la letra a mano.") else t("Elige la que corresponda:"), color = Muted)
                else -> {}
            }
        }
        (search as? Search.Done)?.hits?.forEach { hit ->
            Column(Modifier.fillMaxWidth().clickable { ui.repo.update { it.setLyrics(t.id, hit.lyrics) }; close() }.padding(horizontal = 24.dp, vertical = 10.dp)) {
                Text("${hit.title} · ${hit.artist}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(hit.lyrics.lineSequence().filter { it.isNotBlank() }.take(2).joinToString(" / "), color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton({ ui.overlay = Overlay.WriteLyrics(t.id) }, Modifier.padding(horizontal = 16.dp)) { Text(t("Escribirla a mano")) }
    }
}

@Composable
private fun WriteLyrics(ui: EcoUi, t: Track, close: () -> Unit) {
    var text by remember { mutableStateOf(t.lyrics.orEmpty()) }
    AlertDialog(
        onDismissRequest = close, title = { Text(t("Letra")) },
        text = { OutlinedTextField(text, { text = it.take(20_000) }, Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 380.dp), placeholder = { Text(t("Escribe o pega la letra")) }) },
        confirmButton = { TextButton({ ui.repo.update { it.setLyrics(t.id, text) }; close() }) { Text(t("Guardar")) } },
        dismissButton = { TextButton(close) { Text(t("Cancelar")) } },
    )
}
