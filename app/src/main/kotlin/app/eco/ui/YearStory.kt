package app.eco.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.eco.core.YearSummary
import app.eco.core.t
import app.eco.core.tn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The year in four cards that pass like stories: tap the right side for the next, the left for the one before. */
@Composable
fun YearStory(ui: EcoUi, summary: YearSummary, firstPage: Int = 0, onClose: () -> Unit) {
    val pages = 4
    val pager = rememberPagerState(firstPage) { pages }
    val scope = rememberCoroutineScope()
    val best = summary.top.first()
    val tints = listOf(Color(0xFF9C3A1A), rememberCover(ui.cover(best.track))?.tint ?: Color(0xFF5B2C1B), Color(0xFF3B1F4E), Color(0xFF14474A))
    Box(Modifier.fillMaxSize().background(Ink)) {
        HorizontalPager(pager, Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { p ->
                val to = pager.currentPage + if (p.x > size.width / 3) 1 else -1
                if (to >= pages) onClose() else if (to >= 0) scope.launch { pager.animateScrollToPage(to) }
            }
        }) { page ->
            val here = pager.settledPage == page
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tints[page], Ink))).systemBarsPadding().padding(horizontal = 28.dp).padding(top = 72.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.Center) {
                when (page) {
                    0 -> {
                        Appear(here, 0) { Text(t("Tu año en Eco"), style = MaterialTheme.typography.titleLarge) }
                        Appear(here, 1) { Text("${summary.year}", fontSize = 116.sp, lineHeight = 120.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.06).em) }
                        val shown by animateFloatAsState(if (here || LocalInspectionMode.current) summary.minutes.toFloat() else 0f, tween(1_300, 250, FastOutSlowInEasing), label = "minutes")
                        Text(formatMinutes(shown.toLong()), fontSize = 38.sp, lineHeight = 46.sp, fontWeight = FontWeight.ExtraBold, color = Accent)
                        if (summary.minutes >= 120) Appear(here, 5) { Text(t("Son {0} horas con tus sonidos.", formatNumber(summary.minutes / 60)), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
                    }
                    1 -> {
                        Appear(here, 0) { Text(t("Tu sonido del año"), style = MaterialTheme.typography.titleLarge) }
                        Appear(here, 1) { CoverImage(ui.cover(best.track), Modifier.padding(vertical = 22.dp).fillMaxWidth().aspectRatio(1f), RoundedCornerShape(16.dp), small = false) }
                        Appear(here, 2) { Text(best.track.title, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        Appear(here, 3) { Text(best.track.artist, Modifier.padding(top = 4.dp), color = Paper.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Appear(here, 4) { Text(heardFor(best), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium, color = Accent) }
                    }
                    2 -> {
                        Appear(here, 0) { Text(t("Lo más escuchado"), Modifier.padding(bottom = 18.dp), fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black) }
                        summary.top.forEachIndexed { i, h -> Appear(here, i + 1) { HeardRow(ui, i + 1, h) { ui.player.play(summary.top.map { it.track }, h.track.id) } } }
                        Appear(here, 7) {
                            Button({ ui.player.play(summary.top.map { it.track }, best.track.id) }, Modifier.padding(top = 22.dp).fillMaxWidth().height(52.dp)) {
                                Icon(Icons.Rounded.PlayArrow, null); Text(t("Escucharlos seguidos"), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                    else -> {
                        summary.artist?.let { (name, ms) ->
                            Appear(here, 0) { Text(t("Tu artista del año"), style = MaterialTheme.typography.titleLarge) }
                            Appear(here, 1) { Text(name, Modifier.padding(top = 8.dp), fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight.Black, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                            Appear(here, 2) { Text(formatMinutes(ms / 60_000), Modifier.padding(top = 6.dp, bottom = 44.dp), style = MaterialTheme.typography.titleLarge, color = Accent) }
                        }
                        Appear(here, 3) { Text(tn("Has guardado {0} sonido este año.", "Has guardado {0} sonidos este año.", summary.saved.toLong(), formatNumber(summary.saved.toLong())), style = MaterialTheme.typography.titleLarge) }
                        Appear(here, 5) { Text(t("Y los que quedan. ¡Sigue sumando!"), Modifier.padding(top = 10.dp), color = Paper.copy(alpha = 0.8f)) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 24.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(pages) { i ->
                val full by animateFloatAsState(if (i <= pager.currentPage) 1f else 0.3f, label = "page")
                Box(Modifier.weight(1f).padding(end = 6.dp).height(3.dp).clip(CircleShape).background(Paper.copy(alpha = full)))
            }
            val context = LocalContext.current
            var drawing by remember { mutableStateOf(false) }
            IconButton({
                drawing = true
                scope.launch { try { ui.share(withContext(Dispatchers.IO) { saveYearPicture(context, ui, summary) }, t("Compartir mi resumen")) } finally { drawing = false } }
            }, enabled = !drawing) { Icon(Icons.Rounded.Share, t("Compartir mi resumen"), tint = Paper) }
            IconButton(onClose) { Icon(Icons.Rounded.Close, t("Cerrar"), tint = Paper) }
        }
    }
}

/** Fades and rises into place when its card arrives, one after another. */
@Composable
private fun Appear(here: Boolean, order: Int, content: @Composable () -> Unit) {
    val still = LocalInspectionMode.current
    val shown = animateFloatAsState(if (here || still) 1f else 0f, if (here) tween(420, 90 * order, FastOutSlowInEasing) else snap(), label = "appear")
    Box(Modifier.graphicsLayer { alpha = shown.value; translationY = (1 - shown.value) * 48.dp.toPx() }) { content() }
}
