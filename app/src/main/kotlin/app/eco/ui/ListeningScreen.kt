package app.eco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.eco.core.HeardSound
import app.eco.core.Library
import app.eco.core.Strings
import app.eco.core.t
import app.eco.core.tn
import app.eco.core.yearSummary
import java.text.NumberFormat
import java.time.Year
import java.util.Locale

fun formatNumber(n: Long): String = NumberFormat.getIntegerInstance(Locale.forLanguageTag(Strings.language)).format(n)
fun formatMinutes(minutes: Long): String = tn("{0} minuto", "{0} minutos", minutes, formatNumber(minutes))
fun formatTimes(n: Int): String = tn("{0} vez", "unas {0} veces", n.toLong(), formatNumber(n.toLong()))

@Composable
fun ListeningScreen(ui: EcoUi, library: Library, year: Int = Year.now().value, back: () -> Unit) {
    val listening by ui.repo.listening.collectAsStateWithLifecycle()
    val summary = remember(library, listening, year) { yearSummary(library, listening, year, notArtists = notArtists()) }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF7A3018), Ink))).verticalScroll(rememberScrollState()).statusBarsPadding()) {
        IconButton(back, Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("Volver")) }
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(t("Tu tiempo de escucha"), style = MaterialTheme.typography.titleMedium, color = Paper.copy(alpha = 0.8f))
            Text("$year", Modifier.padding(top = 20.dp), fontSize = 92.sp, lineHeight = 92.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.05).em)
            Text(formatMinutes(summary.minutes), Modifier.padding(top = 6.dp), fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = Accent)
            if (summary.top.isEmpty()) Text(t("Aquí saldrán tus sonidos más escuchados en cuanto pongas alguno."), Modifier.padding(top = 20.dp), color = Paper.copy(alpha = 0.8f))
            else {
                Button({ ui.story = year }, Modifier.padding(top = 22.dp).fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null); Text(t("Ver tu resumen de {0}", year), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                }
                Text(t("Lo más escuchado"), Modifier.padding(top = 30.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
                summary.top.forEachIndexed { i, h -> HeardRow(ui, i + 1, h) { ui.player.play(summary.top.map { it.track }, h.track.id) } }
            }
            val earlier = listening.earlier(year)
            if (earlier.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(top = 28.dp, bottom = 12.dp), color = Paper.copy(alpha = 0.18f))
                earlier.forEach { (y, minutes) ->
                    val story = listening.soundTotals(y).isNotEmpty()
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(story) { ui.story = y }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$y", Modifier.width(64.dp), fontWeight = FontWeight.Bold)
                        Text(formatMinutes(minutes), Modifier.weight(1f), color = Muted)
                        if (story) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, t("Ver tu resumen de {0}", y), tint = Muted)
                    }
                }
            }
        }
    }
}

@Composable
fun HeardRow(ui: EcoUi, rank: Int, heard: HeardSound, onPlay: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = t("Reproducir"), onClick = onPlay).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text("$rank", Modifier.width(30.dp), fontSize = 22.sp, fontWeight = FontWeight.Black, color = if (rank == 1) Accent else Paper)
    CoverImage(ui.cover(heard.track), Modifier.size(52.dp), RoundedCornerShape(6.dp))
    Column(Modifier.padding(start = 12.dp)) {
        Text(heard.track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(heardFor(heard), color = Paper.copy(alpha = 0.7f), style = MaterialTheme.typography.bodyMedium)
    }
}

fun heardFor(h: HeardSound) = if (h.minutes < 1) formatTimes(h.times) else formatMinutes(h.minutes) + " · " + formatTimes(h.times)
