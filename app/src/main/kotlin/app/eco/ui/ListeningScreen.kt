package app.eco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat
import java.time.Year
import java.util.Locale

fun formatMinutes(minutes: Long): String =
    NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-ES")).format(minutes) + if (minutes == 1L) " minuto" else " minutos"

@Composable
fun ListeningRow(ui: EcoUi, onClick: () -> Unit) {
    val listening by ui.repo.listening.collectAsStateWithLifecycle()
    val year = Year.now().value
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(Icons.Rounded.BarChart, 60.dp)
        Column(Modifier.padding(start = 14.dp)) {
            Text("Tu tiempo de escucha", style = MaterialTheme.typography.titleMedium)
            Text("$year · ${formatMinutes(listening.minutes(year))}", color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun ListeningScreen(ui: EcoUi, year: Int = Year.now().value, back: () -> Unit) {
    val listening by ui.repo.listening.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF7A3018), Ink))).verticalScroll(rememberScrollState()).statusBarsPadding()) {
        IconButton(back, Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
        Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text("Tu tiempo de escucha", style = MaterialTheme.typography.titleMedium, color = Paper.copy(alpha = 0.8f))
            Text("$year", Modifier.padding(top = 20.dp), fontSize = 92.sp, lineHeight = 92.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.05).em)
            Text(formatMinutes(listening.minutes(year)), Modifier.padding(top = 6.dp), fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = Accent)
            val earlier = listening.earlier(year)
            if (earlier.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(top = 32.dp, bottom = 12.dp), color = Paper.copy(alpha = 0.18f))
                earlier.forEach { (y, minutes) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text("$y", Modifier.width(64.dp), fontWeight = FontWeight.Bold)
                        Text(formatMinutes(minutes), color = Muted)
                    }
                }
            }
        }
    }
}
