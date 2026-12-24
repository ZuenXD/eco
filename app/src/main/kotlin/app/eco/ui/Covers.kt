package app.eco.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class Cover(val image: ImageBitmap, /** Dark tone of the picture, to tint the screen behind it. */ val tint: Color)

private object CoverCache : LruCache<String, Cover>(48 * 1024) {
    override fun sizeOf(key: String, value: Cover) = value.image.width * value.image.height * 4 / 1024
}

private fun loadCover(file: File, small: Boolean): Cover? {
    val options = BitmapFactory.Options().apply { inSampleSize = if (small) 4 else 1 }
    val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
    return Cover(bitmap.asImageBitmap(), tintOf(bitmap))
}

/** Average colour that favours vivid pixels, then darkened so white text always reads well on it. */
private fun tintOf(bitmap: Bitmap): Color {
    val tiny = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
    var r = 0f; var g = 0f; var b = 0f; var total = 0f
    val hsl = FloatArray(3)
    for (x in 0 until 16) for (y in 0 until 16) {
        val c = tiny.getPixel(x, y)
        ColorUtils.colorToHSL(c, hsl)
        val w = 0.05f + hsl[1] * (1 - kotlin.math.abs(2 * hsl[2] - 1))
        r += w * android.graphics.Color.red(c); g += w * android.graphics.Color.green(c); b += w * android.graphics.Color.blue(c); total += w
    }
    ColorUtils.RGBToHSL((r / total).toInt(), (g / total).toInt(), (b / total).toInt(), hsl)
    hsl[1] = (hsl[1] * 1.25f).coerceAtMost(0.7f)
    hsl[2] = hsl[2].coerceIn(0.2f, 0.32f)
    return Color(ColorUtils.HSLToColor(hsl))
}

@Composable
fun rememberCover(file: File?, small: Boolean = false): Cover? {
    // Previews and drawn tests show a single moment, so there it is read at once.
    if (LocalInspectionMode.current) return remember(file, small) { file?.let { loadCover(it, small) } }
    val key = file?.let { "${it.path}|$small" }
    val cover by produceState(key?.let(CoverCache::get), key) {
        value = key?.let(CoverCache::get)
        if (value == null && file != null) value = withContext(Dispatchers.IO) {
            runCatching { loadCover(file, small) }.getOrNull()?.also { CoverCache.put(key!!, it) }
        }
    }
    return cover
}

@Composable
fun CoverImage(file: File?, modifier: Modifier, shape: Shape, small: Boolean = true) {
    val cover = rememberCover(file, small)
    Box(modifier.clip(shape).background(Brush.linearGradient(listOf(Color(0xFF5B2C1B), CardHigh))), Alignment.Center) {
        Crossfade(cover, animationSpec = tween(if (LocalInspectionMode.current) 0 else 220), label = "cover") { c ->
            if (c != null) Image(c.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(Icons.Rounded.GraphicEq, null, Modifier.fillMaxSize(0.42f), tint = Accent.copy(alpha = 0.75f)) }
        }
    }
}
