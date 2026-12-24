package app.eco.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.eco.PlayerConnection
import app.eco.core.Track
import kotlinx.coroutines.delay

/** Playback position, refreshed only while this is on screen. */
@Composable
private fun rememberPosition(player: PlayerConnection): LongState {
    val state = remember { mutableLongStateOf(player.position) }
    var position by state
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(player.currentId, player.isPlaying) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do { position = player.position; delay(250) } while (player.isPlaying)
            position = player.position
        }
    }
    return state
}

@Composable
fun MiniPlayer(ui: EcoUi, track: Track, onOpen: () -> Unit) {
    val cover = ui.cover(track)
    val tint by animateColorAsState(rememberCover(cover, small = true)?.tint ?: CardHigh, label = "tint")
    val position = rememberPosition(ui.player)
    Column(Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(10.dp)).background(tint).clickable(onClickLabel = "Abrir reproductor", onClick = onOpen)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(cover, Modifier.size(44.dp), RoundedCornerShape(6.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Paper.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FavoriteButton(ui, track)
            IconButton(ui.player::toggle) {
                Icon(if (ui.player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ui.player.isPlaying) "Pausar" else "Reproducir", Modifier.size(32.dp))
            }
        }
        val total = track.durationMs.coerceAtLeast(1)
        // Reads the position while drawing, so progress repaints this line and nothing else.
        Canvas(Modifier.fillMaxWidth().height(2.dp)) {
            drawRect(Paper.copy(alpha = 0.2f))
            drawRect(Paper, size = size.copy(width = size.width * (position.longValue.toFloat() / total).coerceIn(0f, 1f)))
        }
    }
}

@Composable
private fun FavoriteButton(ui: EcoUi, track: Track) = IconButton({ ui.repo.update { it.toggleFavorite(track.id) } }) {
    Icon(if (track.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if (track.favorite) "Quitar de favoritos" else "Añadir a favoritos", tint = if (track.favorite) Accent else Paper)
}

@Composable
fun NowPlaying(ui: EcoUi, track: Track, onClose: () -> Unit) {
    val cover = ui.cover(track)
    val tint by animateColorAsState(rememberCover(cover)?.tint ?: Color(0xFF5B2C1B), label = "tint")
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, Ink)))) {
        val coverSize = minOf(maxWidth - 48.dp, maxHeight * 0.46f)
        Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Cerrar reproductor", Modifier.size(32.dp)) }
                Text("Reproduciendo", Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                IconButton({ ui.overlay = Overlay.TrackMenu(track.id, null) }) { Icon(Icons.Rounded.MoreVert, "Opciones") }
            }
            Spacer(Modifier.height(18.dp))
            CoverImage(cover, Modifier.size(coverSize), RoundedCornerShape(12.dp), small = false)
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, Modifier.padding(top = 2.dp), color = Paper.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FavoriteButton(ui, track)
            }
            SeekBar(ui.player, track)
            Controls(ui.player)
            LyricsCard(ui, track, tint)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(player: PlayerConnection, track: Track) {
    val position by rememberPosition(player)
    val total = (player.duration.takeIf { it > 0 } ?: track.durationMs).coerceAtLeast(1)
    var dragging by remember(track.id) { mutableStateOf<Float?>(null) }
    val shown = dragging ?: (position.toFloat() / total).coerceIn(0f, 1f)
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Slider(shown, { dragging = it }, Modifier.semantics { contentDescription = "Posición" },
            onValueChangeFinished = { dragging?.let { player.seek((it * total).toLong()) }; dragging = null },
            thumb = { Box(Modifier.size(14.dp).background(Paper, CircleShape)) },
            track = { state ->
                Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                    val round = CornerRadius(size.height / 2)
                    drawRoundRect(Paper.copy(alpha = 0.25f), cornerRadius = round)
                    drawRoundRect(Paper, size = size.copy(width = size.width * state.value), cornerRadius = round)
                }
            })
        Row(Modifier.padding(horizontal = 4.dp)) {
            Text(formatTime((shown * total).toLong()), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Paper.copy(alpha = 0.75f))
            Text(formatTime(total), style = MaterialTheme.typography.bodySmall, color = Paper.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun Controls(player: PlayerConnection) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    IconButton(player::toggleShuffle) {
        Icon(Icons.Rounded.Shuffle, if (player.shuffle) "Aleatorio activado" else "Aleatorio desactivado", tint = if (player.shuffle) Accent else Paper)
    }
    IconButton(player::previous, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Anterior", Modifier.size(42.dp)) }
    PlayButton(player.isPlaying, 70.dp, player::toggle)
    IconButton(player::next, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Siguiente", Modifier.size(42.dp)) }
    IconButton(player::cycleRepeat) {
        Icon(if (player.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            when (player.repeat) { Player.REPEAT_MODE_ONE -> "Repite este sonido"; Player.REPEAT_MODE_ALL -> "Repite la lista"; else -> "Sin repetir" },
            tint = if (player.repeat == Player.REPEAT_MODE_OFF) Paper else Accent)
    }
}

@Composable
private fun LyricsCard(ui: EcoUi, track: Track, tint: Color) = Column(
    Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(14.dp)).background(tint).padding(18.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Letra", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        if (track.lyrics != null) IconButton({ ui.overlay = Overlay.WriteLyrics(track.id) }) { Icon(Icons.Rounded.Edit, "Editar letra") }
    }
    val lyrics = track.lyrics
    if (lyrics != null) Text(lyrics, Modifier.padding(top = 8.dp), fontSize = 20.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
    else {
        Text("Este sonido aún no tiene letra.", Modifier.padding(top = 4.dp, bottom = 12.dp), color = Paper.copy(alpha = 0.8f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ ui.overlay = Overlay.FindLyrics(track.id) }) { Text("Buscar letra") }
            TextButton({ ui.overlay = Overlay.WriteLyrics(track.id) }, colors = ButtonDefaults.textButtonColors(contentColor = Paper)) { Text("Escribirla") }
        }
    }
}
