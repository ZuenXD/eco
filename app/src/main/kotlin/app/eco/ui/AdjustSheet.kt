package app.eco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.eco.core.Adjust
import app.eco.core.Strings
import app.eco.core.Track
import app.eco.core.t
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private fun decimal(n: Float, digits: Int) = NumberFormat.getNumberInstance(Locale.forLanguageTag(Strings.language)).apply { minimumFractionDigits = 0; maximumFractionDigits = digits }.format(n)
private fun speedText(speed: Float) = decimal(speed, 2) + "×"
private fun toneText(tone: Float) = (if (tone > 0) "+" else "") + decimal(tone, 0)
private fun preciseTime(ms: Long) = formatTime(ms) + "." + ms / 100 % 10

/** Speed, tone, volume and trimming of a sound. Everything is heard at once and nothing touches the saved file. */
@Composable
fun AdjustSheet(ui: EcoUi, track: Track) {
    var a by remember(track.id) { mutableStateOf(track.adjust ?: Adjust()) }
    fun keep(next: Adjust = a) { a = next; ui.repo.update { it.adjust(track.id, next) } }
    val here = ui.player.currentId == track.id

    Column(Modifier.padding(horizontal = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(t("Modificar el sonido"), style = MaterialTheme.typography.titleLarge)
                Text(track.title, Modifier.padding(top = 2.dp), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PlayButton(here && ui.player.isPlaying, 52.dp) { if (here) ui.player.toggle() else ui.player.play(listOf(track), track.id) }
        }

        Heading(t("Velocidad"), speedText(a.speed))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for ((name, speed) in listOf(t("Slowed") to 0.85f, t("Normal") to 1f, t("Sped up") to 1.25f))
                FilterChip(abs(a.speed - speed) < 0.005f, { keep(a.copy(speed = speed)) }, { Text(name, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1) }, Modifier.weight(1f).height(44.dp),
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent, selectedLabelColor = OnAccent))
        }
        Slide(t("Velocidad"), speedText(a.speed), a.speed, Adjust.SPEEDS, { a = a.copy(speed = (it * 20).roundToInt() / 20f) }, ::keep)
        SwitchLine(t("El tono cambia con la velocidad"), t("Más rápido suena más agudo y más lento, más grave."), a.tone == null) { keep(a.copy(tone = if (it) null else 0f)) }
        a.tone?.let { tone ->
            Heading(t("Tono"), toneText(tone))
            Slide(t("Tono"), toneText(tone), tone, Adjust.TONES, { a = a.copy(tone = it.roundToInt().toFloat()) }, ::keep)
            Ends(t("Más grave"), t("Más agudo"))
        }

        Heading(t("Volumen de este sonido"), "${(a.volume * 100).roundToInt()} %")
        Slide(t("Volumen de este sonido"), "${(a.volume * 100).roundToInt()} %", a.volume, Adjust.VOLUMES, { a = a.copy(volume = (it * 20).roundToInt() / 20f) }, ::keep)
        Ends(t("Más bajo"), t("Más alto"))

        if (track.durationMs > 2 * Adjust.MIN_MS) Trim(ui, track, a, { a = it }, ::keep)
        SwitchLine(t("Repetir en bucle"), t("Al acabar, este sonido vuelve a empezar."), here && ui.player.repeat == Player.REPEAT_MODE_ONE) {
            if (!here) ui.player.play(listOf(track), track.id)
            ui.player.loop()
        }

        Text(t("El sonido original no se toca: puedes volver a él cuando quieras."), Modifier.padding(top = 14.dp), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ keep(Adjust()) }, Modifier.weight(1f).height(50.dp), enabled = a.clean(track.durationMs) != null) {
                Icon(Icons.Rounded.Restore, null, Modifier.size(20.dp)); Text(t("Volver al original"), Modifier.padding(start = 6.dp), maxLines = 1)
            }
            Button({ ui.overlay = null }, Modifier.weight(0.6f).height(50.dp)) { Text(t("Listo")) }
        }
    }
}

@Composable
private fun Trim(ui: EcoUi, track: Track, a: Adjust, show: (Adjust) -> Unit, keep: (Adjust) -> Unit) {
    val total = track.durationMs
    val end = a.endMs ?: total
    val wave by produceState<ByteArray?>(null, track.id) { value = ui.wave(track) }
    fun with(from: Long, to: Long): Adjust {
        val start = from.coerceIn(0, total - Adjust.MIN_MS)
        return a.copy(startMs = start, endMs = to.coerceIn(start + Adjust.MIN_MS, total).takeIf { it < total })
    }
    Heading(t("Recortar"), t("dura {0}", formatTime(a.playedMs(total))))
    Canvas(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 10.dp)) {
        val bars = wave?.takeIf { it.isNotEmpty() } ?: return@Canvas
        val step = size.width / bars.size; val width = step * 0.58f
        bars.forEachIndexed { i, level ->
            val h = maxOf(3.dp.toPx(), (level.toInt() and 0xFF) / 255f * size.height)
            val at = (i + 0.5f) / bars.size * total
            drawRoundRect(if (at >= a.startMs && at <= end) Accent else Paper.copy(alpha = 0.22f), Offset(i * step, (size.height - h) / 2), Size(width, h), CornerRadius(width / 2))
        }
    }
    RangeSlider(a.startMs.toFloat()..end.toFloat(), { r ->
        // The end that did not move stays exactly where it was.
        val from = r.start.roundToLong(); val to = r.endInclusive.roundToLong()
        if (to - from >= Adjust.MIN_MS) show(with(from, to))
    }, Modifier.semantics { contentDescription = t("Trozo que suena") }, valueRange = 0f..total.toFloat(), onValueChangeFinished = { keep(a) })
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Fine(t("Empieza"), a.startMs) { keep(with((a.startMs + it).coerceAtMost(end - Adjust.MIN_MS), end)) }
        Fine(t("Termina"), end) { keep(with(a.startMs, end + it)) }
    }
}

/** Moves one end by tenths of a second, which a finger on the bar cannot do. */
@Composable
private fun Fine(name: String, at: Long, move: (Long) -> Unit) = Row(Modifier.clip(RoundedCornerShape(12.dp)).background(CardHigh), verticalAlignment = Alignment.CenterVertically) {
    IconButton({ move(-100) }) { Icon(Icons.Rounded.Remove, "$name −0,1 s") }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, style = MaterialTheme.typography.labelSmall, color = Muted)
        Text(preciseTime(at), fontWeight = FontWeight.SemiBold)
    }
    IconButton({ move(100) }) { Icon(Icons.Rounded.Add, "$name +0,1 s") }
}

@Composable
private fun Heading(name: String, value: String) = Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Text(value, color = Accent, fontWeight = FontWeight.Bold)
}

@Composable
private fun Slide(name: String, said: String, value: Float, range: ClosedFloatingPointRange<Float>, show: (Float) -> Unit, keep: () -> Unit) =
    Slider(value, show, Modifier.semantics { contentDescription = name; stateDescription = said }, valueRange = range, onValueChangeFinished = keep)

@Composable
private fun Ends(left: String, right: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(left, style = MaterialTheme.typography.bodySmall, color = Muted); Text(right, style = MaterialTheme.typography.bodySmall, color = Muted)
}

@Composable
fun SwitchLine(title: String, detail: String, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).toggleable(on, role = Role.Switch, onValueChange = change).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
    Switch(on, null)
}
