package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import androidx.compose.ui.geometry.Size
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Finds out what of a photo the clock can go behind, on the phone itself. */
class Finder(private val context: Context) {
    /** How near everything in this [photo] is: the nearer, the lighter. It is kept in a [file], so each photo is looked at once. */
    fun near(photo: Bitmap, file: File): Bitmap {
        BitmapFactory.decodeFile(file.path)?.let { return it }
        val net = Net(ByteBuffer.wrap(context.resources.openRawResource(R.raw.finder).use { it.readBytes() }))
        val seen = photo.copy(Bitmap.Config.ARGB_8888, false).at(SHORT, Net.PATCH)
        val near = net.run(sheet(3, seen.wide, seen.tall) { i, x, y -> (seen[i, x, y] - MIDDLE[i]) / RANGE[i] })
        // Around it the sheet is empty.
        val all = (0 until near.tall).flatMap { y -> (0 until near.wide).map { near[0, it, y] } }
        val least = all.min()
        val range = (all.max() - least).coerceAtLeast(.01f)
        val found = picture(near.wide, near.tall) { x, y -> ((near[0, x, y] - least) / range * 255).roundToInt() * 0x010101 or (255 shl 24) }
        // Half of it could pass for all of it.
        val fresh = File("${file.path}.new")
        fresh.outputStream().use { found.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fresh.renameTo(file)
        return found
    }

    /** How much of each pixel is nearer [than] this. Where nothing ends there, as on the ground, it fades. */
    fun front(photo: Bitmap, near: Bitmap, than: Int): Bitmap {
        val soft = photo.copy(Bitmap.Config.ARGB_8888, false)
        val rough = soft.at(ROUGH)
        val levels = near.levels(rough)
        val mix = mix(rough, sheet(1, rough.wide, rough.tall) { _, x, y -> ((levels[y * rough.wide + x] - than) / SOFT + .5f).coerceIn(0f, 1f) })
        val fine = soft.at(min(720, min(photo.width, photo.height)))
        val sure = mix.sized(fine.wide, fine.tall).on(fine)
        return picture(fine.wide, fine.tall) { x, y -> (smooth(.35f, .65f, sure[0, x, y]) * 255).roundToInt() shl 24 }
    }

    /** What is further [than] this, with so much [blur]: the further, the more. Nothing of what is nearer shines through it. */
    fun far(photo: Bitmap, near: Bitmap, than: Int, blur: Int): Bitmap {
        val rough = photo.copy(Bitmap.Config.ARGB_8888, false).at(ROUGH)
        val levels = near.levels(rough)
        val soft = min(30f, (than + 1) / 2f)
        val away = mix(rough, sheet(1, rough.wide, rough.tall) { _, x, y -> ((than - levels[y * rough.wide + x]) / soft).coerceIn(0f, 1f) }).on(rough)
        var all = sheet(4, rough.wide, rough.tall) { i, x, y -> away[0, x, y].coerceIn(.004f, 1f) * if (i < 3) rough[i, x, y] else 1f }
        // Three times is as good as round.
        repeat(3) { all = all.around(1 shl blur - 1) }
        return picture(rough.wide, rough.tall) { x, y ->
            (0..2).fold((away[0, x, y].coerceIn(0f, 1f) * 255).roundToInt()) { so, i -> so shl 8 or (all[i, x, y] / all[3, x, y] * 255).roundToInt().coerceIn(0, 255) }
        }
    }

    private fun Bitmap.at(short: Int, step: Int = 1): Sheet {
        val by = short / step / min(width, height).toFloat()
        return sheet((width * by).roundToInt() * step, (height * by).roundToInt() * step)
    }

    /** From 0 to 255, at the size of the [photo]. */
    private fun Bitmap.levels(photo: Sheet) = IntArray(photo.wide * photo.tall).also { scale(photo.wide, photo.tall).getPixels(it, 0, photo.wide, 0, 0, photo.wide, photo.tall) }.also { for (i in it.indices) it[i] = it[i] and 255 }

    private companion object {
        /** How many pixels the short side has where the network looks, and where edges are looked for. */
        const val SHORT = 196
        const val ROUGH = 270
        /** Over how many of 255 levels it fades. */
        const val SOFT = 24f
        /** What the network takes for the middle of red, green and blue, and for how far they range. */
        val MIDDLE = floatArrayOf(.485f, .456f, .406f)
        val RANGE = floatArrayOf(.229f, .224f, .225f)
    }
}

private inline fun picture(wide: Int, tall: Int, of: (x: Int, y: Int) -> Int) =
    createBitmap(wide, tall).apply { setPixels(IntArray(wide * tall) { of(it % wide, it / wide) }, 0, wide, 0, 0, wide, tall) }

/** Where a [photo] is when it covers this much. */
fun Size.under(photo: Bitmap): RectF {
    val by = max(width / photo.width, height / photo.height)
    val left = (width - photo.width * by) / 2
    val top = (height - photo.height * by) / 2
    return RectF(left, top, width - left, height - top)
}

/** Red, green and blue, from 0 to 1. Halved until it is nearly there, so that no pixel goes unseen. */
private fun Bitmap.sheet(wide: Int, tall: Int): Sheet {
    var near = this
    while (near.width >= wide * 2 && near.height >= tall * 2) near = near.scale(near.width / 2, near.height / 2)
    val pixels = IntArray(wide * tall).also { near.scale(wide, tall).getPixels(it, 0, wide, 0, 0, wide, tall) }
    return sheet(3, wide, tall) { i, x, y -> (pixels[y * wide + x] shr (16 - 8 * i) and 255) / 255f }
}

/**
 * Makes [sure] follow the edges in the [photo]. Around each pixel it is taken to be a plain mix of the colours there.
 * This finds the mix: how much red, green and blue, and what to add. From "Guided Image Filtering" by He, Sun and Tang.
 */
private fun mix(photo: Sheet, sure: Sheet): Sheet {
    val means = sheet(13, photo.wide, photo.tall) { i, x, y ->
        when {
            i < 3 -> photo[i, x, y]
            i == 3 -> sure[0, x, y]
            i < 7 -> photo[i - 4, x, y] * sure[0, x, y]
            i < 10 -> photo[0, x, y] * photo[i - 7, x, y]
            i < 12 -> photo[1, x, y] * photo[i - 9, x, y]
            else -> photo[2, x, y] * photo[2, x, y]
        }
    }.around()
    val mix = Sheet(4, photo.wide, photo.tall)
    each(photo.tall) { y ->
        for (x in 0 until photo.wide) {
            val r = means[0, x, y]
            val g = means[1, x, y]
            val b = means[2, x, y]
            val s = means[3, x, y]
            // How they vary together. A little is added, so that a plain area stays plain.
            val rs = means[4, x, y] - r * s
            val gs = means[5, x, y] - g * s
            val bs = means[6, x, y] - b * s
            val rr = means[7, x, y] - r * r + LITTLE
            val rg = means[8, x, y] - r * g
            val rb = means[9, x, y] - r * b
            val gg = means[10, x, y] - g * g + LITTLE
            val gb = means[11, x, y] - g * b
            val bb = means[12, x, y] - b * b + LITTLE
            val one = gg * bb - gb * gb
            val two = rb * gb - rg * bb
            val three = rg * gb - rb * gg
            val by = 1 / (rr * one + rg * two + rb * three)
            val red = (one * rs + two * gs + three * bs) * by
            val green = (two * rs + (rr * bb - rb * rb) * gs + (rg * rb - rr * gb) * bs) * by
            val blue = (three * rs + (rg * rb - rr * gb) * gs + (rr * gg - rg * rg) * bs) * by
            mix.at[mix.start(0, y) + x] = red
            mix.at[mix.start(1, y) + x] = green
            mix.at[mix.start(2, y) + x] = blue
            mix.at[mix.start(3, y) + x] = s - red * r - green * g - blue * b
        }
    }
    return mix.around()
}

/** What this mix makes of the [photo]. */
private fun Sheet.on(photo: Sheet) = sheet(1, wide, tall) { _, x, y -> this[0, x, y] * photo[0, x, y] + this[1, x, y] * photo[1, x, y] + this[2, x, y] * photo[2, x, y] + this[3, x, y] }

private const val LITTLE = 1e-3f

/** For each pixel the mean of the square around it, taken from sums that run from the corner. */
private fun Sheet.around(reach: Int = 8): Sheet {
    val row = wide + 1
    val sums = List(many) { DoubleArray(row * (tall + 1)) }
    each(many) { i ->
        for (y in 0 until tall) {
            var sum = 0.0
            for (x in 0 until wide) {
                sum += this[i, x, y]
                sums[i][(y + 1) * row + x + 1] = sums[i][y * row + x + 1] + sum
            }
        }
    }
    return sheet(many, wide, tall) { i, x, y ->
        val left = max(x - reach, 0)
        val right = min(x + reach + 1, wide)
        val top = max(y - reach, 0) * row
        val bottom = min(y + reach + 1, tall) * row
        val sum = sums[i]
        ((sum[bottom + right] - sum[bottom + left] - sum[top + right] + sum[top + left]) * row / ((right - left) * (bottom - top))).toFloat()
    }
}
