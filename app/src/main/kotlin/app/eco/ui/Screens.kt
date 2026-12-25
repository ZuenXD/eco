package app.eco.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.eco.Updater
import app.eco.core.Library
import app.eco.core.Track
import java.util.Calendar
import app.eco.core.t

@Composable
private fun ScreenHeader(title: String, action: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
    action()
}

@Composable
private fun HeaderButtons(ui: EcoUi, open: (String) -> Unit) = Row {
    IconButton({ open(LISTENING) }) { Icon(Icons.Rounded.BarChart, t("Tu tiempo de escucha"), tint = Paper) }
    IconButton({ open(SETTINGS) }) { Icon(Icons.Rounded.Settings, t("Ajustes"), tint = Paper) }
    FilledIconButton({ ui.overlay = Overlay.AddSound }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = CardHigh, contentColor = Paper)) {
        Icon(Icons.Rounded.Add, t("Añadir un sonido"))
    }
}

@Composable
fun HomeScreen(ui: EcoUi, library: Library, open: (String) -> Unit) {
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val mood = ui.player.currentId?.let(library::track) ?: library.tracks.firstOrNull()
    val tint by animateColorAsState(rememberCover(mood?.let(ui::cover), small = true)?.tint?.copy(alpha = 0.55f) ?: Ink, tween(700), label = "mood")
    LazyColumn(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(listOf(tint, Color.Transparent), endY = 320.dp.toPx())) }, contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            ScreenHeader(when (hour) { in 6..12 -> t("Buenos días"); in 13..20 -> t("Buenas tardes"); else -> t("Buenas noches") }) {
                HeaderButtons(ui, open)
            }
        }
        if (ui.updates.waitsForTap) item { UpdateCard(ui) }
        if (library.tracks.isEmpty()) {
            item { Welcome(ui) }
            return@LazyColumn
        }
        item {
            val tiles = listOf(Triple(FAVORITES, t("Favoritos"), null), Triple(ALL, t("Todos"), null)) +
                library.playlists.takeLast(4).reversed().map { p -> Triple(p.id, p.name, library.tracksOf(p.id).firstOrNull()) }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tiles.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (id, name, first) -> QuickTile(ui, id, name, first, Modifier.weight(1f)) { open(id) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        item { SectionTitle(t("Añadidos hace poco")) }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(library.tracks.take(10), key = { it.id }) { t ->
                    Column(Modifier.width(138.dp).animateItem().pressable { ui.player.play(library.tracks, t.id) }) {
                        CoverImage(ui.cover(t), Modifier.size(138.dp), RoundedCornerShape(10.dp), small = false)
                        Text(t.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.artist, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        item { SectionTitle(t("Tus sonidos")) }
        items(library.tracks, key = { it.id }) { t ->
            TrackRow(t, ui.cover(t), ui.player.currentId == t.id, ui.repeatNote(t.id), { ui.player.play(library.tracks, t.id) }, ui.player.isPlaying) { ui.overlay = Overlay.TrackMenu(t.id, null) }
        }
    }
}

@Composable
private fun UpdateCard(ui: EcoUi) = Row(
    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardHigh).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.Rounded.SystemUpdate, null, tint = Accent)
    Text(t("Eco {0} ya está listo", (ui.updates.state as? Updater.State.Ready)?.version.orEmpty()), Modifier.weight(1f).padding(horizontal = 14.dp), fontWeight = FontWeight.SemiBold)
    Button(ui.installUpdate) { Text(t("Instalar")) }
}

@Composable
private fun QuickTile(ui: EcoUi, id: String, name: String, first: Track?, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.height(56.dp).pressable(onClick).clip(RoundedCornerShape(6.dp)).background(CardHigh),
    verticalAlignment = Alignment.CenterVertically,
) {
    when {
        id == FAVORITES -> IconTile(Icons.Rounded.Favorite, 56.dp, 0.dp)
        id == ALL -> IconTile(Icons.Rounded.GraphicEq, 56.dp, 0.dp)
        else -> CoverImage(first?.let(ui::cover), Modifier.size(56.dp), RoundedCornerShape(0.dp))
    }
    Text(name, Modifier.padding(horizontal = 10.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Welcome(ui: EcoUi) = Column(Modifier.padding(16.dp)) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(20.dp)) {
        Text(t("Guarda tu primer sonido"), style = MaterialTheme.typography.titleLarge)
        listOf(t("En TikTok, pulsa Compartir en el vídeo"), t("Elige Eco (si no sale, pulsa Más)"), t("Pulsa Guardar")).forEachIndexed { i, step ->
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Accent), Alignment.Center) { Text("${i + 1}", color = OnAccent, fontWeight = FontWeight.Bold) }
                Text(step, Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    Text(t("También puedes"), Modifier.padding(top = 24.dp, bottom = 10.dp), color = Muted)
    Button(ui.pasteLink, Modifier.fillMaxWidth().height(50.dp)) { Icon(Icons.Rounded.Link, null); Text(t("Pegar un enlace"), Modifier.padding(start = 10.dp)) }
    Spacer(Modifier.height(10.dp))
    FilledTonalButton(ui.pickFile, Modifier.fillMaxWidth().height(50.dp)) { Icon(Icons.Rounded.VideoFile, null); Text(t("Elegir un vídeo del móvil"), Modifier.padding(start = 10.dp)) }
}

@Composable
fun SearchScreen(ui: EcoUi, library: Library) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(query, library) { library.search(query) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t("Buscar"))
        TextField(query, { query = it.take(100) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text(t("Título o artista")) }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, t("Borrar")) } },
            shape = RoundedCornerShape(10.dp),
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = CardHigh, unfocusedContainerColor = CardHigh))
        when {
            query.isBlank() -> EmptyNote(t("Busca entre tus sonidos"), t("Escribe parte del título o del artista."))
            found.isEmpty() -> EmptyNote(t("Nada con «{0}»", query.trim()), t("Prueba con otra palabra."))
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 10.dp)) {
                items(found, key = { it.id }) { t ->
                    TrackRow(t, ui.cover(t), ui.player.currentId == t.id, ui.repeatNote(t.id), { ui.player.play(found, t.id) }, ui.player.isPlaying) { ui.overlay = Overlay.TrackMenu(t.id, null) }
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(ui: EcoUi, library: Library, open: (String) -> Unit) = LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
    item { ScreenHeader(t("Tu biblioteca")) { HeaderButtons(ui, open) } }
    item { CollectionRow(t("Favoritos"), library.favorites.size, { IconTile(Icons.Rounded.Favorite, 60.dp) }) { open(FAVORITES) } }
    item { CollectionRow(t("Todos los sonidos"), library.tracks.size, { IconTile(Icons.Rounded.GraphicEq, 60.dp) }) { open(ALL) } }
    if (ui.repeated.isNotEmpty()) item {
        CollectionRow(t("Audios repetidos"), ui.repeatedTracks(library).size, { IconTile(Icons.Rounded.ContentCopy, 60.dp) }) { open(REPEATED) }
    }
    items(library.playlists.reversed(), key = { it.id }) { p ->
        val tracks = library.tracksOf(p.id)
        CollectionRow(p.name, tracks.size, { CoverImage(tracks.firstOrNull()?.let(ui::cover), Modifier.size(60.dp), RoundedCornerShape(6.dp)) }) { open(p.id) }
    }
    item {
        Row(Modifier.fillMaxWidth().clickable { ui.overlay = Overlay.NewPlaylist(null) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(60.dp).clip(RoundedCornerShape(6.dp)).background(CardHigh), Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = Muted) }
            Text(t("Crear playlist"), Modifier.padding(start = 14.dp), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun CollectionRow(name: String, count: Int, picture: @Composable () -> Unit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    picture()
    Column(Modifier.padding(start = 14.dp)) {
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(countLabel(count), color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun CollectionScreen(ui: EcoUi, library: Library, id: String, back: () -> Unit) {
    val playlist = library.playlist(id)
    val tracks = when (id) { ALL -> library.tracks; FAVORITES -> library.favorites; REPEATED -> ui.repeatedTracks(library); else -> library.tracksOf(id) }
    val name = when (id) { ALL -> t("Todos los sonidos"); FAVORITES -> t("Favoritos"); REPEATED -> t("Audios repetidos"); else -> playlist?.name }
    if (name == null) { LaunchedEffect(id) { back() }; return }
    val picture = tracks.firstOrNull()?.let(ui::cover).takeIf { playlist != null }
    val tint = rememberCover(picture, small = true)?.tint ?: Color(0xFF5B2C1B)
    val playingHere = ui.player.isPlaying && tracks.any { it.id == ui.player.currentId }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(tint, Ink))).statusBarsPadding()) {
                IconButton(back, Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("Volver")) }
                Box(Modifier.fillMaxWidth(), Alignment.Center) {
                    if (picture != null) CoverImage(picture, Modifier.size(190.dp), RoundedCornerShape(10.dp), small = false)
                    else IconTile(when (id) { FAVORITES -> Icons.Rounded.Favorite; REPEATED -> Icons.Rounded.ContentCopy; else -> Icons.Rounded.GraphicEq }, 150.dp, 10.dp)
                }
                Text(name, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp), style = MaterialTheme.typography.headlineMedium)
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${countLabel(tracks.size)} · ${formatTime(tracks.sumOf { it.playedMs })}", Modifier.weight(1f), color = Muted)
                    if (playlist != null) {
                        IconButton({ ui.overlay = Overlay.RenamePlaylist(id) }) { Icon(Icons.Rounded.Edit, t("Cambiar nombre"), tint = Muted) }
                        IconButton({ ui.overlay = Overlay.DeletePlaylist(id) }) { Icon(Icons.Rounded.Delete, t("Eliminar playlist"), tint = Muted) }
                    }
                    if (tracks.isNotEmpty()) {
                        IconButton({ ui.player.playShuffled(tracks) }) { Icon(Icons.Rounded.Shuffle, t("Reproducir en aleatorio"), tint = Paper) }
                        Spacer(Modifier.width(8.dp))
                        PlayButton(playingHere, 54.dp) { if (playingHere) ui.player.toggle() else ui.player.play(tracks, tracks.first().id) }
                    }
                }
            }
        }
        if (id == REPEATED && tracks.isNotEmpty()) item {
            Text(t("Cada sonido va seguido de sus copias. Escúchalos y elimina los que te sobren."), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), color = Muted)
        }
        if (tracks.isEmpty()) item {
            EmptyNote(t("Aquí no hay nada todavía"), if (id == REPEATED) t("No tienes audios repetidos.") else if (id == FAVORITES) t("Toca el corazón de un sonido para verlo aquí.") else t("En las opciones de un sonido, elige «Añadir a una playlist»."))
        }
        items(tracks, key = { it.id }) { t ->
            TrackRow(t, ui.cover(t), ui.player.currentId == t.id, ui.repeatNote(t.id), { ui.player.play(tracks, t.id) }, ui.player.isPlaying) { ui.overlay = Overlay.TrackMenu(t.id, playlist?.id) }
        }
    }
}
