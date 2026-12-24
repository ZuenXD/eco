package app.eco.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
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
import kotlin.math.PI
import kotlin.math.sin
import app.eco.core.t
import app.eco.core.tn

fun formatTime(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

fun countLabel(n: Int) = tn("{0} sonido", "{0} sonidos", n.toLong())

/** What stands in for the artist when there is none. */
fun notArtists() = setOf("TikTok", "Desde tu móvil", t("Desde tu móvil"))

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(track: Track, cover: File?, playing: Boolean, note: String?, onPlay: () -> Unit, moving: Boolean = false, onMenu: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClickLabel = t("Reproducir"), onLongClickLabel = t("Opciones"), onLongClick = onMenu, onClick = onPlay)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            CoverImage(cover, Modifier.size(52.dp), RoundedCornerShape(6.dp))
            androidx.compose.animation.AnimatedVisibility(playing, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(Ink.copy(alpha = 0.55f)), Alignment.Center) { Beat(moving) }
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, color = animateColorAsState(if (playing) Accent else Paper, label = "title").value, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.favorite) Icon(Icons.Rounded.Favorite, t("Favorito"), Modifier.padding(end = 4.dp).size(13.dp), tint = Accent)
                Text("${track.artist} · ${formatTime(track.durationMs)}", style = MaterialTheme.typography.bodyMedium, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onMenu) { Icon(Icons.Rounded.MoreVert, t("Opciones de {0}", track.title), tint = Muted) }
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

/** Three bars that dance over the sound being played, and rest while it is paused. */
@Composable
private fun Beat(moving: Boolean) {
    val phase = if (moving && !LocalInspectionMode.current) rememberInfiniteTransition(label = "beat").animateFloat(0f, 1f, infiniteRepeatable(tween(1_100, easing = LinearEasing)), label = "beat") else null
    Canvas(Modifier.size(20.dp)) {
        val w = size.width / 5
        for (i in 0..2) {
            val h = size.height * (if (phase == null) 0.3f else 0.55f + 0.45f * sin((phase.value * (1 + i % 2) + i * 0.37f) * 2 * PI.toFloat()))
            drawRoundRect(Accent, Offset(i * 2 * w, size.height - h), Size(w, h), CornerRadius(w / 2))
        }
    }
}

/** Shrinks a little under the finger. */
fun Modifier.pressable(onClick: () -> Unit): Modifier = composed {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(0.55f, Spring.StiffnessMedium), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }.clickable(touch, null, onClick = onClick)
}

@Composable
fun PlayButton(playing: Boolean, size: Dp, onClick: () -> Unit) = Box(
    Modifier.size(size).pressable(onClick).clip(CircleShape).background(Accent), Alignment.Center,
) {
    AnimatedContent(playing, transitionSpec = { (scaleIn(initialScale = 0.5f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.5f) + fadeOut()) }, label = "play") { on ->
        Icon(if (on) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (on) t("Pausar") else t("Reproducir"), Modifier.size(size * 0.58f), tint = OnAccent)
    }
}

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
        dismissButton = { TextButton(onDismiss) { Text(t("Cancelar")) } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onConfirm) { Text(confirm) } },
    dismissButton = { TextButton(onDismiss) { Text(t("Cancelar")) } },
)
