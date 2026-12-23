package app.cautley

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val SIZE = 144

/**
 * Any app icon as one white shape, ready to tint. Uses the app's themed icon if it has one.
 * Otherwise finds the plate the logo sits on and keeps whatever stands out from it.
 */
fun singleColour(icon: Drawable): ImageBitmap {
    val adaptive = icon as? AdaptiveIconDrawable
    val themed = adaptive?.monochrome
    val pixels = IntArray(SIZE * SIZE)
    draw {
        // An adaptive layer is half as big again as the part that shows.
        val over = SIZE / 4
        val layer = Rect(-over, -over, SIZE + over, SIZE + over)
        when {
            themed != null -> themed.apply { bounds = layer }.draw(this)
            adaptive != null -> listOfNotNull(adaptive.background, adaptive.foreground)
                .forEach { it.bounds = layer; it.draw(this) }
            else -> icon.apply { setBounds(0, 0, SIZE, SIZE) }.draw(this)
        }
    }.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)

    val alpha = FloatArray(pixels.size) { Color.alpha(pixels[it]) / 255f }
    if (themed == null) standOut(pixels, alpha)
    return fit(alpha)
}

private fun standOut(pixels: IntArray, alpha: FloatArray) {
    val shades = IntArray(4096)
    var solid = 0
    for (i in pixels.indices) if (alpha[i] > .9f) {
        shades[shade(pixels[i])]++
        solid++
    }
    // A bare logo with no plate behind it is already the shape we want.
    if (solid < pixels.size * .45f) return
    val plate = shades.indices.maxBy { shades[it] }
    var r = 0
    var g = 0
    var b = 0
    for (i in pixels.indices) if (alpha[i] > .9f && shade(pixels[i]) == plate) {
        r += Color.red(pixels[i])
        g += Color.green(pixels[i])
        b += Color.blue(pixels[i])
    }
    r /= shades[plate]
    g /= shades[plate]
    b /= shades[plate]
    val distances = IntArray(443)
    val far = FloatArray(pixels.size) { i ->
        val dr = Color.red(pixels[i]) - r
        val dg = Color.green(pixels[i]) - g
        val db = Color.blue(pixels[i]) - b
        sqrt((dr * dr + dg * dg + db * db).toFloat()).also { if (alpha[i] > .9f) distances[it.toInt()]++ }
    }
    var beyond = (solid * .03f).toInt()
    var most = distances.lastIndex
    while (most > 0 && distances[most] <= beyond) beyond -= distances[most--]
    if (most < 24) return
    for (i in alpha.indices) alpha[i] *= smooth(.2f, .65f, far[i] / most)
}

/** Four bits of each channel, so that near-identical colours count as one. */
private fun shade(pixel: Int) = (Color.red(pixel) shr 4 shl 8) or (Color.green(pixel) shr 4 shl 4) or (Color.blue(pixel) shr 4)

/** Crops to the shape and balances its size, so wide, tall and square logos look equal. */
private fun fit(alpha: FloatArray): ImageBitmap {
    var left = SIZE
    var right = 0
    var top = SIZE
    var bottom = 0
    for (i in alpha.indices) if (alpha[i] > .15f) {
        left = min(left, i % SIZE)
        right = max(right, i % SIZE + 1)
        top = min(top, i / SIZE)
        bottom = max(bottom, i / SIZE + 1)
    }
    if (right <= left) return createBitmap(SIZE, SIZE).asImageBitmap()
    val w = (right - left).toFloat()
    val h = (bottom - top).toFloat()
    val scale = min(SIZE / max(w, h), .88f * SIZE / sqrt(w * h))
    val shape = Bitmap.createBitmap(
        IntArray(alpha.size) { Color.argb((alpha[it] * 255).toInt(), 255, 255, 255) },
        SIZE, SIZE, Bitmap.Config.ARGB_8888,
    )
    return draw {
        val target = RectF(0f, 0f, w * scale, h * scale)
        target.offset((SIZE - target.width()) / 2, (SIZE - target.height()) / 2)
        drawBitmap(shape, Rect(left, top, right, bottom), target, Paint(Paint.FILTER_BITMAP_FLAG))
    }.asImageBitmap()
}

private inline fun draw(block: Canvas.() -> Unit): Bitmap = createBitmap(SIZE, SIZE).also { Canvas(it).block() }
