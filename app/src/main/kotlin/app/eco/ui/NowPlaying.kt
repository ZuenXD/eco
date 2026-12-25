package app.eco.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import app.eco.core.waveBetween
import kotlinx.coroutines.delay
import kotlin.math.abs
import app.eco.core.t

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
    Column(Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(10.dp)).background(tint).clickable(onClickLabel = t("Abrir reproductor"), onClick = onOpen)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(cover, Modifier.size(44.dp), RoundedCornerShape(6.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Paper.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FavoriteButton(ui, track)
            IconButton(ui.player::toggle) {
                Icon(if (ui.player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ui.player.isPlaying) t("Pausar") else t("Reproducir"), Modifier.size(32.dp))
            }
        }
        val total = track.playedMs.coerceAtLeast(1)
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
        if (track.favorite) t("Quitar de favoritos") else t("Añadir a favoritos"), tint = if (track.favorite) Accent else Paper)
}

@Composable
fun NowPlaying(ui: EcoUi, track: Track, onClose: () -> Unit) {
    val cover = ui.cover(track)
    val tint by animateColorAsState(rememberCover(cover)?.tint ?: Color(0xFF5B2C1B), label = "tint")
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, Ink)))) {
        val coverSize = minOf(maxWidth - 48.dp, maxHeight * 0.46f)
        Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Rounded.KeyboardArrowDown, t("Cerrar reproductor"), Modifier.size(32.dp)) }
                Text(t("Reproduciendo"), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                IconButton({ ui.overlay = Overlay.TrackMenu(track.id, null) }) { Icon(Icons.Rounded.MoreVert, t("Opciones")) }
            }
            Spacer(Modifier.height(18.dp))
            // The cover steps back while paused.
            val scale by animateFloatAsState(if (ui.player.isPlaying) 1f else 0.9f, spring(0.6f, Spring.StiffnessLow), label = "cover")
            CoverImage(cover, Modifier.size(coverSize).graphicsLayer { scaleX = scale; scaleY = scale }.shadow(24.dp, RoundedCornerShape(12.dp)), RoundedCornerShape(12.dp), small = false)
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, Modifier.padding(top = 2.dp), color = Paper.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FavoriteButton(ui, track)
            }
            SeekBar(ui, track)
            Controls(ui.player)
            PlayerTools(ui, track)
            LyricsCard(ui, track, tint)
        }
    }
}

@Composable
private fun SeekBar(ui: EcoUi, track: Track) {
    val player = ui.player
    val position = rememberPosition(player)
    val total = (player.duration.takeIf { it > 0 } ?: track.playedMs).coerceAtLeast(1)
    val wave by produceState<ByteArray?>(null, track.id, track.adjust) {
        value = null
        val a = track.adjust; val length = track.durationMs.coerceAtLeast(1).toFloat()
        value = ui.wave(track).let { if (a == null || !a.trimmed) it else waveBetween(it, a.startMs / length, (a.endMs ?: track.durationMs) / length) }
    }
    var dragging by remember(track.id) { mutableStateOf<Float?>(null) }
    // Glides between the four readings a second instead of jumping.
    val smooth = remember(track.id) { Animatable(0f) }
    LaunchedEffect(track.id, total) { snapshotFlow { position.longValue.toFloat() / total }.collect { to -> if (abs(to - smooth.value) > 0.05f || to < smooth.value) smooth.snapTo(to) else smooth.animateTo(to, tween(250, easing = LinearEasing)) } }
    Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp)) {
        Waveform(wave, { dragging ?: smooth.value }, { dragging = it }, { player.seek((it * total).toLong()); dragging = null })
        Row(Modifier.padding(top = 6.dp)) {
            Text(formatTime(dragging?.let { (it * total).toLong() } ?: position.longValue), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Paper.copy(alpha = 0.75f))
            Text(formatTime(total), style = MaterialTheme.typography.bodySmall, color = Paper.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun Controls(player: PlayerConnection) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    IconButton(player::toggleShuffle) {
        Icon(Icons.Rounded.Shuffle, if (player.shuffle) t("Aleatorio activado") else t("Aleatorio desactivado"), tint = if (player.shuffle) Accent else Paper)
    }
    IconButton(player::previous, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, t("Anterior"), Modifier.size(42.dp)) }
    PlayButton(player.isPlaying, 70.dp, player::toggle)
    IconButton(player::next, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, t("Siguiente"), Modifier.size(42.dp)) }
    IconButton(player::cycleRepeat) {
        Icon(if (player.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            when (player.repeat) { Player.REPEAT_MODE_ONE -> t("Repite este sonido"); Player.REPEAT_MODE_ALL -> t("Repite la lista"); else -> t("Sin repetir") },
            tint = if (player.repeat == Player.REPEAT_MODE_OFF) Paper else Accent)
    }
}

@Composable
private fun LyricsCard(ui: EcoUi, track: Track, tint: Color) = Column(
    Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(14.dp)).background(tint).padding(18.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t("Letra"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        if (track.lyrics != null) IconButton({ ui.overlay = Overlay.WriteLyrics(track.id) }) { Icon(Icons.Rounded.Edit, t("Editar letra")) }
    }
    val lyrics = track.lyrics
    if (lyrics != null) Text(lyrics, Modifier.padding(top = 8.dp), fontSize = 20.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
    else {
        Text(t("Este sonido aún no tiene letra."), Modifier.padding(top = 4.dp, bottom = 12.dp), color = Paper.copy(alpha = 0.8f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ ui.overlay = Overlay.FindLyrics(track.id) }) { Text(t("Buscar letra")) }
            TextButton({ ui.overlay = Overlay.WriteLyrics(track.id) }, colors = ButtonDefaults.textButtonColors(contentColor = Paper)) { Text(t("Escribirla")) }
        }
    }
}
