package app.cautley

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas as Drawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A wallpaper, a blurred copy for behind lists, and what to colour the launcher with. */
class Picture(val sharp: ImageBitmap, val soft: ImageBitmap, val accent: Color, val dark: Boolean)

/** One picture for the day and, if wanted, another for dark mode. */
class Pictures(private val context: Context) {
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    var day by mutableStateOf<Picture?>(null)
        private set
    var night by mutableStateOf<Picture?>(null)
        private set
    var ready by mutableStateOf(false)
        private set

    fun of(dark: Boolean) = if (dark) night ?: day else day
    private fun file(dark: Boolean) = File(context.filesDir, if (dark) "night.jpg" else "day.jpg")

    suspend fun load(darkFirst: Boolean) = withContext(Dispatchers.Default) {
        for (dark in listOf(darkFirst, !darkFirst)) {
            val found = file(dark).takeIf(File::exists)?.let { BitmapFactory.decodeFile(it.path) }?.let { picture(it, dark) }
            if (dark) night = found else day = found
        }
        ready = true
    }

    /** Keeps the middle of the photo at [uri], at the size of the screen. */
    suspend fun choose(uri: Uri, dark: Boolean, width: Int, height: Int) = withContext(Dispatchers.IO) {
        runCatching {
            val photo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val cover = max(width / info.size.width.toFloat(), height / info.size.height.toFloat())
                val wide = (info.size.width * cover).roundToInt().coerceAtLeast(width)
                val tall = (info.size.height * cover).roundToInt().coerceAtLeast(height)
                decoder.setTargetSize(wide, tall)
                decoder.crop = android.graphics.Rect(0, 0, width, height).apply { offset((wide - width) / 2, (tall - height) / 2) }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            file(dark).outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            picture(photo, dark).let { if (dark) night = it else day = it }
        }.isSuccess
    }

    fun remove(dark: Boolean) {
        file(dark).delete()
        if (dark) night = null else day = null
    }

    /** Gives the phone the same wallpaper, so that Recents and the rest match. Slow, so only while nobody is looking. */
    suspend fun share(dark: Boolean) = withContext(Dispatchers.IO) {
        val from = file(dark).takeIf(File::exists) ?: file(false).takeIf(File::exists) ?: return@withContext
        val key = from.name + from.lastModified()
        if (prefs.getString("shared", null) == key) return@withContext
        prefs.edit { putString("shared", key) }
        runCatching {
            from.inputStream().use { context.getSystemService(WallpaperManager::class.java).setStream(it, null, true, WallpaperManager.FLAG_SYSTEM) }
        }
    }

    private fun picture(photo: Bitmap, night: Boolean): Picture {
        val small = photo.scale(54, (54f * photo.height / photo.width).roundToInt().coerceAtLeast(1))
        // Judged by where the clock and the dock are, not the sky above them.
        val from = small.height / 4
        val behind = List((small.height - from) * small.width / 3) { it * 3 }.map { Color(small.getPixel(it % small.width, from + it / small.width)) }
        // How well the clock stands out from the fifth of the photo that is worst for it.
        fun clear(dark: Boolean, veil: Float): Float {
            val ink = if (dark) .64f else .05f
            fun under(part: Float) = part + ((if (dark) 0 else 1) - part) * veil
            return behind.map { Color(under(it.red), under(it.green), under(it.blue)).luminance() }
                .map { (max(it, ink) + .05f) / (min(it, ink) + .05f) }.sorted()[behind.size / 5]
        }
        val dark = clear(true, 0f) * (if (night) 1.4f else 1f) > clear(false, 0f)
        val veil = (0..9).map { it * .05f }.let { all -> all.firstOrNull { clear(dark, it) >= 2.2f } ?: all.last() }
        val shade = Paint().apply { color = (if (dark) Color.Black else Color.White).copy(alpha = veil).toArgb() }
        fun Bitmap.veiled() = if (veil == 0f) this else copy(Bitmap.Config.ARGB_8888, true).also { Canvas(it).drawPaint(shade) }
        val colours = WallpaperColors.fromBitmap(photo).run { listOfNotNull(primaryColor, secondaryColor, tertiaryColor) }.map { it.toArgb() }
        val accent = colours.firstOrNull { Lab(it).chroma > .05f } ?: colours[0]
        return Picture(photo.veiled().asImageBitmap(), blur(small.veiled()).asImageBitmap(), Color(accent), dark)
    }
}

/** Three passes of a plain average in each direction come close to a soft lens. */
private fun blur(image: Bitmap): Bitmap {
    val w = image.width
    val h = image.height
    var from = IntArray(w * h).also { image.getPixels(it, 0, w, 0, 0, w, h) }
    repeat(6) { pass ->
        val dx = if (pass % 2 == 0) 1 else 0
        val to = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (i in -REACH..REACH) {
                val c = from[(y + i * (1 - dx)).coerceIn(0, h - 1) * w + (x + i * dx).coerceIn(0, w - 1)]
                r += c shr 16 and 255
                g += c shr 8 and 255
                b += c and 255
            }
            val n = 2 * REACH + 1
            to[y * w + x] = (255 shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
        }
        from = to
    }
    return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
}

private const val REACH = 2

fun DrawScope.cover(image: ImageBitmap, area: Size, zoom: Float = 1f, alpha: Float = 1f) {
    val scale = max(area.width / image.width, area.height / image.height) * zoom
    withTransform({
        translate((area.width - image.width * scale) / 2, (area.height - image.height * scale) / 2)
        scale(scale, scale, Offset.Zero)
    }) { drawImage(image, alpha = alpha, filterQuality = FilterQuality.Medium) }
}

/** Behind everything: the wallpaper, which goes soft and quiet behind a list. */
@Composable
fun Backdrop(picture: Picture?, stage: Stage, palette: Palette) = Drawing(Modifier.fillMaxSize()) {
    drawRect(palette.ground)
    if (picture == null) return@Drawing
    val motion = stage.motion
    val quiet = max(smooth(0f, .7f, motion.open), smooth(0f, .8f, motion.out))
    val zoom = lerp(1.05f, 1f, motion.arrived.coerceAtMost(1f)) + quiet * .04f
    if (quiet < 1) cover(picture.sharp, size, zoom)
    if (quiet > 0) {
        cover(picture.soft, size, zoom, quiet)
        drawRect(palette.ground, alpha = .55f * quiet)
    }
}
