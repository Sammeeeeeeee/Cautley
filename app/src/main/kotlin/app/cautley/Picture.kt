package app.cautley

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.WallpaperManager.FLAG_SYSTEM
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import android.os.Environment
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A wallpaper, a blurred copy for behind lists, and what to colour the launcher with.
 * Android shows the phone's own wallpaper to everyone but lets few read it. Unread, it has no copies, and shows through instead.
 */
class Picture(val sharp: ImageBitmap?, val soft: ImageBitmap?, val accent: Color, val dark: Boolean, val veil: Float = 0f)

/** The phone's wallpaper, or a picture chosen here for the day, and if wanted another for dark mode. */
class Pictures(private val context: Context) {
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(WallpaperManager::class.java)
    var day by mutableStateOf<Picture?>(null)
        private set
    var night by mutableStateOf<Picture?>(null)
        private set
    private var phone by mutableStateOf<Picture?>(null)
    private var seen: Any? = null
    private val turn = Mutex()

    /** Whether the colours of the wallpaper are known. Until then there is nothing worth showing. */
    var ready by mutableStateOf(false)
        private set

    /** Whether the phone's wallpaper may be read, so that the glass can bend it. */
    var readable by mutableStateOf(true)
        private set

    fun of(dark: Boolean) = (if (dark) night ?: day else day) ?: phone
    private fun file(dark: Boolean) = File(context.filesDir, if (dark) "night.jpg" else "day.jpg")

    suspend fun load(darkFirst: Boolean) = turn.withLock { withContext(Dispatchers.Default) {
        for (dark in listOf(darkFirst, !darkFirst)) {
            val found = file(dark).takeIf(File::exists)?.let { BitmapFactory.decodeFile(it.path) }?.let { picture(it, dark) }
            if (dark) night = found else day = found
            if (of(darkFirst) != null) ready = true
        }
    } }

    /** The phone's wallpaper as it is now. One chosen in Android after ours takes its place. */
    suspend fun look(dark: Boolean) = turn.withLock { withContext(Dispatchers.Default) {
        val id = manager.getWallpaperId(FLAG_SYSTEM)
        val ours = prefs.getInt("sharedId", 0)
        if (ours != 0 && ours != id) {
            prefs.edit { remove("sharedId") }
            remove(true)
            remove(false)
        }
        readable = Environment.isExternalStorageManager()
        val colours = manager.getWallpaperColors(FLAG_SYSTEM)
        val now = listOf(id, readable, dark, colours)
        if (now == seen) return@withContext
        seen = now
        val photo = if (readable && manager.wallpaperInfo == null) runCatching { manager.drawable?.toBitmap() }.getOrNull() else null
        // Android would hold on to all of it for as long as we run.
        manager.forgetLoadedWallpaper()
        phone = if (photo != null) picture(photo.fitted(), dark) else colours?.let {
            val main = listOfNotNull(it.primaryColor, it.secondaryColor, it.tertiaryColor).map { Color(it.toArgb()) }
            val (ink, veil) = stand(main, dark)
            Picture(null, null, accent(it), ink, veil)
        }
        ready = true
    } }

    /** No bigger than the screen. */
    private fun Bitmap.fitted(): Bitmap {
        val soft = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
        val by = context.resources.displayMetrics.run { max(widthPixels / width.toFloat(), heightPixels / height.toFloat()) }
        return if (by < .9f) soft.scale((width * by).roundToInt(), (height * by).roundToInt()) else soft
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

    /**
     * Gives the phone the same wallpaper, so that Recents and the rest match. Slow, so only while nobody is looking.
     * With a picture for dark mode alone, the phone keeps its own for the day.
     */
    suspend fun share(dark: Boolean) = withContext(Dispatchers.IO) {
        val day = file(false).takeIf(File::exists) ?: return@withContext
        val from = file(dark).takeIf(File::exists) ?: day
        val key = from.name + from.lastModified()
        if (prefs.getString("shared", null) == key) return@withContext
        runCatching {
            val id = from.inputStream().use { manager.setStream(it, null, true, FLAG_SYSTEM) }
            prefs.edit { putString("shared", key).putInt("sharedId", id) }
        }
    }

    private fun accent(of: WallpaperColors): Color {
        val main = listOfNotNull(of.primaryColor, of.secondaryColor, of.tertiaryColor).map { it.toArgb() }
        return Color(main.firstOrNull { Lab(it).chroma > .05f } ?: main[0])
    }

    /** Whether light ink stands out better from [behind], and how much veil it still needs. */
    private fun stand(behind: List<Color>, night: Boolean): Pair<Boolean, Float> {
        // How well the clock stands out from the fifth that is worst for it.
        fun clear(dark: Boolean, veil: Float): Float {
            val ink = if (dark) .64f else .05f
            fun under(part: Float) = part + ((if (dark) 0 else 1) - part) * veil
            return behind.map { Color(under(it.red), under(it.green), under(it.blue)).luminance() }
                .map { (max(it, ink) + .05f) / (min(it, ink) + .05f) }.sorted()[behind.size / 5]
        }
        val dark = clear(true, 0f) * (if (night) 1.4f else 1f) > clear(false, 0f)
        return dark to (0..9).map { it * .05f }.let { all -> all.firstOrNull { clear(dark, it) >= 2.2f } ?: all.last() }
    }

    private fun picture(photo: Bitmap, night: Boolean): Picture {
        val small = photo.scale(54, (54f * photo.height / photo.width).roundToInt().coerceAtLeast(1))
        // Judged by where the clock and the dock are, not the sky above them.
        val from = small.height / 4
        val behind = List((small.height - from) * small.width / 3) { it * 3 }.map { Color(small.getPixel(it % small.width, from + it / small.width)) }
        val (dark, veil) = stand(behind, night)
        val shade = Paint().apply { color = (if (dark) Color.Black else Color.White).copy(alpha = veil).toArgb() }
        fun Bitmap.veiled() = if (veil == 0f) this else copy(Bitmap.Config.ARGB_8888, true).also { Canvas(it).drawPaint(shade) }
        // Straight to where the screen is drawn from. Otherwise the first frame has to take it there, and there are two of it.
        val sharp = photo.veiled().run { copy(Bitmap.Config.HARDWARE, false) ?: this }
        return Picture(sharp.asImageBitmap(), blur(small.veiled()).asImageBitmap(), accent(WallpaperColors.fromBitmap(photo)), dark)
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

fun DrawScope.cover(image: ImageBitmap, area: Size, at: Offset) = translate(at.x, at.y) { cover(image, area) }

fun DrawScope.cover(image: ImageBitmap, area: Size, zoom: Float = 1f, alpha: Float = 1f) {
    val scale = max(area.width / image.width, area.height / image.height) * zoom
    withTransform({
        translate((area.width - image.width * scale) / 2, (area.height - image.height * scale) / 2)
        scale(scale, scale, Offset.Zero)
    }) { drawImage(image, alpha = alpha, filterQuality = FilterQuality.Medium) }
}

/** Behind everything: the wallpaper, which goes quiet behind a list, in the light or the dark of the [page]. */
@Composable
fun Backdrop(picture: Picture?, stage: Stage, page: Palette) = Drawing(Modifier.fillMaxSize()) {
    val motion = stage.motion
    val quiet = max(smooth(0f, .7f, motion.open), smooth(0f, .8f, motion.out))
    val zoom = lerp(1.05f, 1f, motion.arrived.coerceAtMost(1f)) + quiet * .04f
    val sharp = picture?.sharp
    val soft = picture?.soft
    if (sharp == null || soft == null) {
        if (picture != null) drawRect(if (picture.dark) Color.Black else Color.White, alpha = picture.veil)
        return@Drawing drawRect(page.ground, alpha = .92f * quiet)
    }
    if (quiet < 1) cover(sharp, size, zoom)
    if (quiet > 0) {
        cover(soft, size, zoom, quiet)
        drawRect(page.ground, alpha = (if (picture.dark == page.dark) .55f else .86f) * quiet)
    }
}
