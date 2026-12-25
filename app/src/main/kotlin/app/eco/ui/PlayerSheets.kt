package app.eco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.eco.Handoff
import app.eco.SleepTimer
import app.eco.core.Library
import app.eco.core.Track
import app.eco.core.t

/** What can be done with the sound that is playing, with its name under each picture. */
@Composable
fun PlayerTools(ui: EcoUi, track: Track) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
    val sleep = ui.sleep; val peer = ui.handoff.peer
    Tool(Icons.Rounded.Tune, t("Modificar"), track.adjust != null) { ui.overlay = Overlay.Adjust(track.id) }
    Tool(Icons.Rounded.Bedtime, sleepText(sleep) ?: t("Temporizador"), sleep.on) { ui.overlay = Overlay.Sleep }
    Tool(Icons.Rounded.Devices, t("Dispositivos"), peer != null) { ui.overlay = Overlay.Devices }
}

@Composable
private fun RowScope.Tool(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, on: Boolean, onClick: () -> Unit) = Column(
    Modifier.weight(1f).pressable(onClick).clip(RoundedCornerShape(14.dp)).background(Paper.copy(alpha = 0.1f)).padding(horizontal = 6.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(icon, null, tint = if (on) Accent else Paper)
    Text(text, Modifier.padding(top = 4.dp), color = if (on) Accent else Paper, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private fun sleepText(sleep: SleepTimer): String? = when {
    sleep.afterSound -> t("Al acabar")
    else -> sleep.left?.let { if (it < 60_000) "${it / 1000 + 1} s" else "${(it + 59_999) / 60_000} min" }
}

@Composable
fun SleepSheet(ui: EcoUi, close: () -> Unit) = Column {
    val sleep = ui.sleep
    Text(t("Apagar la música sola"), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
    Text(sleepText(sleep)?.takeIf { sleep.left != null }?.let { t("Se parará en {0}.", it) } ?: if (sleep.afterSound) t("Se parará al acabar este sonido.") else t("Para dormirte escuchando: baja poco a poco y se para."),
        Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = if (sleep.on) Accent else Muted)
    for (n in listOf(10, 20, 30, 45, 60)) MenuLine(Icons.Rounded.Bedtime, t("En {0} minutos", n)) { sleep.minutes(n); close() }
    MenuLine(Icons.Rounded.MusicNote, t("Al acabar este sonido")) { sleep.afterThisSound(); close() }
    if (sleep.on) MenuLine(Icons.Rounded.Close, t("Quitar el temporizador")) { sleep.cancel(); close() }
}

@Composable
fun DevicesSheet(ui: EcoUi, library: Library, close: () -> Unit) = Column {
    val hand = ui.handoff; val peer = hand.peer
    val there = peer?.now?.playing == true && !ui.player.isPlaying
    // The music has arrived where it was sent.
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(hand.moving) { if (hand.moving) asked = true else if (asked && hand.problem == null) close() }
    Text(t("¿Dónde quieres escucharlo?"), Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
    Device(Icons.Rounded.Smartphone, t("Este móvil"), if (there) t("Traer aquí la música") else null, !there, hand.moving) { if (there) hand.bringHere() else close() }
    if (peer != null) Device(Icons.Rounded.Computer, peer.name, peer.now?.takeIf { there }?.let { library.track(it.sound)?.title } ?: t("Pasar aquí la música").takeIf { ui.player.currentId != null }, there, hand.moving) { if (there) close() else hand.sendToComputer() }
    if (hand.moving) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp))
    if (peer == null) Text(if (ui.repo.computers.collectAsState().value.isEmpty()) t("Para escuchar en tu ordenador, primero conéctalo en Ajustes.") else t("Abre Eco en tu ordenador, con el mismo wifi que el móvil, y saldrá aquí."),
        Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Muted)
}

@Composable
private fun Device(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, detail: String?, here: Boolean, busy: Boolean, onClick: () -> Unit) = Row(
    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardHigh).pressable { if (!busy) onClick() }.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, tint = if (here) Accent else Paper)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
        Text(name, color = if (here) Accent else Paper, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, color = Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (here) Icon(Icons.Rounded.GraphicEq, null, tint = Accent)
}

/** Shown over the bar while the computer plays and this phone does not. */
@Composable
fun PlayingElsewhere(ui: EcoUi, peer: Handoff.Peer, library: Library) = Row(
    Modifier.padding(horizontal = 8.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CardHigh).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.Rounded.Computer, null, Modifier.size(20.dp), tint = Accent)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Text(t("Suena en {0}", peer.name), style = MaterialTheme.typography.bodySmall, color = Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(peer.now?.let { library.track(it.sound)?.title }.orEmpty(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    TextButton(ui.handoff::bringHere, enabled = !ui.handoff.moving) { Text(t("Traer aquí")) }
}
