package app.eco.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import app.eco.core.WAVE_BARS
import app.eco.core.t

/**
 * Picture of the sound with a bar where it is playing. Tapping or dragging moves it: [onDrag] while the finger is down,
 * [onSeek] when it lifts. [at] is read while drawing, so playing only repaints this.
 */
@Composable
fun Waveform(wave: ByteArray?, at: () -> Float, onDrag: (Float?) -> Unit, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val rise = remember { Animatable(0f) }
    LaunchedEffect(wave) { rise.snapTo(0f); if (wave != null && wave.isNotEmpty()) rise.animateTo(1f, tween(450)) }
    val drag by rememberUpdatedState(onDrag); val seek by rememberUpdatedState(onSeek)
    // Screen readers hear about whole hundredths, not about every frame.
    val told by remember { derivedStateOf { (at() * 100).toInt() / 100f } }
    Canvas(modifier.fillMaxWidth().height(72.dp)
        .semantics {
            contentDescription = t("Posición")
            progressBarRangeInfo = ProgressBarRangeInfo(told, 0f..1f)
            setProgress { seek(it.coerceIn(0f, 1f)); true }
        }
        .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) {
            var x = 0f
            detectHorizontalDragGestures(
                onDragStart = { x = it.x; drag((x / size.width).coerceIn(0f, 1f)) },
                onDragEnd = { seek((x / size.width).coerceIn(0f, 1f)) },
                onDragCancel = { drag(null) },
            ) { change, by -> change.consume(); x += by; drag((x / size.width).coerceIn(0f, 1f)) }
        }) {
        val now = at().coerceIn(0f, 1f)
        val bars = wave?.size?.takeIf { it > 0 } ?: WAVE_BARS
        val step = size.width / bars; val width = step * 0.58f; val least = 3.dp.toPx()
        for (i in 0 until bars) {
            val level = if (wave == null || wave.isEmpty()) 0f else (wave[i].toInt() and 0xFF) / 255f * rise.value
            val h = maxOf(least, level * size.height * 0.92f)
            val left = i * step + (step - width) / 2
            // The bar being played fills from the left.
            val done = ((now * bars) - i).coerceIn(0f, 1f)
            val place = Offset(left, (size.height - h) / 2)
            drawRoundRect(Paper.copy(alpha = 0.28f), place, Size(width, h), CornerRadius(width / 2))
            if (done > 0f) drawRoundRect(Accent, place, Size(width, h), CornerRadius(width / 2), alpha = done)
        }
        val x = now * size.width
        drawRoundRect(Paper, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
    }
}
