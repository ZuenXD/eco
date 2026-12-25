package app.eco.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.eco.core.YearSummary
import app.eco.core.t
import app.eco.core.tn
import java.io.File

const val PICTURE_WIDTH = 1080
const val PICTURE_HEIGHT = 1920

/** The year on one picture with the shape of a story. The computer draws the same one: `yearPicture` in app.js. */
fun yearPicture(summary: YearSummary, cover: (Int) -> File?): Bitmap {
    val out = Bitmap.createBitmap(PICTURE_WIDTH, PICTURE_HEIGHT, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 1500f, intArrayOf(0xFFB4431C.toInt(), 0xFF5B2438.toInt(), Ink.toArgb()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP) })
    val left = 90f; val right = PICTURE_WIDTH - 90f
    fun text(s: String, y: Float, size: Float, color: Color = Paper, x: Float = left, to: Float = right, heavy: Boolean = true, least: Float = size) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color.toArgb(); typeface = Typeface.create("sans-serif${if (heavy) "-black" else "-medium"}", Typeface.NORMAL); letterSpacing = if (heavy) -0.02f else 0f }
        while (p.textSize > least && p.measureText(s) > to - x) p.textSize -= 2f
        c.drawText(TextUtils.ellipsize(s, p, to - x, TextUtils.TruncateAt.END).toString(), x, y, p)
    }
    // Stories cover the top and the bottom with their own buttons, so nothing goes there.
    text(t("Tu año en Eco"), 300f, 50f, heavy = false)
    text("${summary.year}", 530f, 270f)
    text(formatMinutes(summary.minutes), 640f, 84f, Accent, least = 50f)
    text(t("Lo más escuchado"), 790f, 44f, Paper.copy(alpha = 0.75f), heavy = false)
    summary.top.forEachIndexed { i, h ->
        val top = 830f + i * 138f
        text("${i + 1}", top + 80f, 58f, if (i == 0) Accent else Paper)
        val box = RectF(left + 70, top, left + 184, top + 114)
        c.save()
        c.clipPath(Path().apply { addRoundRect(box, 18f, 18f, Path.Direction.CW) })
        c.drawColor(CardHigh.toArgb())
        cover(i)?.let { BitmapFactory.decodeFile(it.path) }?.let { c.drawBitmap(it, null, box, Paint(Paint.FILTER_BITMAP_FLAG)) }
        c.restore()
        text(h.track.title, top + 50f, 44f, x = left + 214)
        text(heardFor(h), top + 98f, 34f, Paper.copy(alpha = 0.7f), x = left + 214, heavy = false)
    }
    summary.artist?.let { text(t("Tu artista del año") + ": " + it.first, 1590f, 44f, heavy = false) }
    text(tn("{0} sonido guardado", "{0} sonidos guardados", summary.saved.toLong(), formatNumber(summary.saved.toLong())), 1650f, 38f, Paper.copy(alpha = 0.7f), heavy = false)
    text("Eco", 1740f, 56f, Accent)
    return out
}

fun saveYearPicture(context: Context, ui: EcoUi, summary: YearSummary): File {
    val file = File(context.cacheDir, "share/Eco-${summary.year}.png").apply { parentFile!!.mkdirs() }
    val picture = yearPicture(summary) { ui.cover(summary.top[it].track) }
    file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file
}
