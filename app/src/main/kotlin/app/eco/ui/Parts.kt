package app.eco.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.eco.core.Track
import java.io.File

fun formatTime(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

fun countLabel(n: Int) = if (n == 1) "1 sonido" else "$n sonidos"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(track: Track, cover: File?, playing: Boolean, repeated: Boolean, onPlay: () -> Unit, onMenu: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClickLabel = "Reproducir", onLongClickLabel = "Opciones", onLongClick = onMenu, onClick = onPlay)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(cover, Modifier.size(52.dp), RoundedCornerShape(6.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, color = if (playing) Accent else Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.favorite) Icon(Icons.Rounded.Favorite, "Favorito", Modifier.padding(end = 4.dp).size(13.dp), tint = Accent)
                Text("${track.artist} · ${formatTime(track.durationMs)}", style = MaterialTheme.typography.bodyMedium, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (repeated) Text("Audio repetido", style = MaterialTheme.typography.bodySmall, color = Accent)
        }
        IconButton(onMenu) { Icon(Icons.Rounded.MoreVert, "Opciones de ${track.title}", tint = Muted) }
    }
}

@Composable
fun SectionTitle(text: String) =
    Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 26.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge)

/** Square with an icon, for collections that have no picture of their own. */
@Composable
fun IconTile(icon: ImageVector, size: Dp, corner: Dp = 6.dp) = Box(
    Modifier.size(size).clip(RoundedCornerShape(corner)).background(Brush.linearGradient(listOf(Accent, androidx.compose.ui.graphics.Color(0xFF9C2F4E)))),
    Alignment.Center,
) { Icon(icon, null, Modifier.size(size * 0.45f), tint = Paper) }

@Composable
fun PlayButton(playing: Boolean, size: Dp, onClick: () -> Unit) = Box(
    Modifier.size(size).clip(CircleShape).background(Accent).clickable(onClick = onClick), Alignment.Center,
) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pausar" else "Reproducir", Modifier.size(size * 0.58f), tint = OnAccent) }

@Composable
fun EmptyNote(title: String, text: String, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    Text(text, Modifier.padding(top = 8.dp), color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
fun MenuLine(icon: ImageVector, text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 15.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, tint = Muted)
    Text(text, Modifier.padding(start = 20.dp), style = MaterialTheme.typography.bodyLarge)
}

/** One or two short fields with a confirm button. */
@Composable
fun FieldsDialog(title: String, labels: List<String>, initial: List<String>, confirm: String, onDismiss: () -> Unit, onConfirm: (List<String>) -> Unit) {
    val values = remember { initial.toMutableStateList() }
    val ready = values.first().isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                labels.forEachIndexed { i, label ->
                    OutlinedTextField(values[i], { values[i] = it.take(120) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (i == labels.lastIndex) ImeAction.Done else ImeAction.Next),
                        keyboardActions = KeyboardActions(onDone = { if (ready) onConfirm(values) }))
                }
            }
        },
        confirmButton = { TextButton({ onConfirm(values) }, enabled = ready) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onConfirm) { Text(confirm) } },
    dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
)
