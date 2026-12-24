package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What came of looking for a subject. */
enum class Search { Looking, Found, Nothing }

/** Finds the subject of a photo, on the phone itself. What it finds is kept in a file, so each photo is looked at once. */
class Finder(private val context: Context) {
    fun find(photo: Bitmap, file: File): Subject? {
        if (!file.exists()) keep(look(photo.copy(Bitmap.Config.ARGB_8888, false)), file)
        return kept(file)
    }

    /** Its first line says where in the photo it is. An empty file means there was nothing to find. */
    fun keep(found: Subject?, file: File) = file.outputStream().use { out ->
        if (found == null) return@use
        out.write(found.box.run { "$left $top $right $bottom\n" }.toByteArray())
        found.shape.compress(Bitmap.CompressFormat.PNG, 100, out)
    }

    private fun kept(file: File): Subject? {
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return null
        val end = bytes.indexOf('\n'.code.toByte())
        val (left, top, right, bottom) = String(bytes, 0, end).split(' ').map(String::toFloat)
        return Subject(BitmapFactory.decodeByteArray(bytes, end + 1, bytes.size - end - 1), Rect(left, top, right, bottom))
    }

    /** One network knows what stands out, the other knows people. The surer of the two is right. */
    private fun look(photo: Bitmap): Subject? {
        fun at(short: Int, step: Int = 1): Sheet {
            val by = short / step / min(photo.width, photo.height).toFloat()
            return photo.sheet((photo.width * by).roundToInt() * step, (photo.height * by).roundToInt() * step)
        }
        val from = ByteBuffer.wrap(context.resources.openRawResource(R.raw.finder).use { it.readBytes() })
        val seen = at(192, 32)
        val light = seen.at.max().coerceAtLeast(.01f)
        val things = Net(from).run(sheet(3, seen.wide, seen.tall) { i, x, y -> (seen[i, x, y] / light - MIDDLE[i]) / RANGE[i] })
        val people = Net(from).run(photo.sheet(256, 256))

        val rough = at(270)
        val thing = things.sized(rough.wide, rough.tall)
        val person = people.sized(rough.wide, rough.tall)
        val sure = sheet(1, rough.wide, rough.tall) { _, x, y -> max(thing[0, x, y], person[0, x, y]) }
        val some = sure.at.count { it > .2f }
        if (some < rough.wide * rough.tall * .01f || sure.at.count { it > .2f && it < .8f } > some * .45f) return null

        val fine = at(min(720, min(photo.width, photo.height)))
        val mix = mix(rough, sure).sized(fine.wide, fine.tall)
        return subject(sheet(1, fine.wide, fine.tall) { _, x, y ->
            smooth(.35f, .65f, mix[0, x, y] * fine[0, x, y] + mix[1, x, y] * fine[1, x, y] + mix[2, x, y] * fine[2, x, y] + mix[3, x, y])
        })
    }

    private companion object {
        /** What the first network takes for the middle of red, green and blue, and for how far they range. */
        val MIDDLE = floatArrayOf(.485f, .456f, .406f)
        val RANGE = floatArrayOf(.229f, .224f, .225f)
    }
}

/** What stands out from a photo: its [shape], and the part of the photo that [box] is, from 0 to 1 each way. */
class Subject(val shape: Bitmap, val box: Rect) {
    /** Where it is when the [photo] covers this much. */
    fun on(width: Float, height: Float, photo: Size): RectF {
        val by = max(width / photo.width, height / photo.height)
        val left = (width - photo.width * by) / 2
        val top = (height - photo.height * by) / 2
        return RectF(left + box.left * photo.width * by, top + box.top * photo.height * by, left + box.right * photo.width * by, top + box.bottom * photo.height * by)
    }
}

/** The part of [all] that is not empty. */
fun subject(all: Sheet): Subject? {
    val columns = (0 until all.wide).filter { x -> (0 until all.tall).any { all[0, x, it] > .01f } }
    val rows = (0 until all.tall).filter { y -> (0 until all.wide).any { all[0, it, y] > .01f } }
    if (rows.isEmpty()) return null
    val left = columns.first()
    val top = rows.first()
    val wide = columns.last() + 1 - left
    val tall = rows.last() + 1 - top
    val shape = createBitmap(wide, tall)
    shape.setPixels(IntArray(wide * tall) { (all[0, left + it % wide, top + it / wide] * 255).roundToInt() shl 24 }, 0, wide, 0, 0, wide, tall)
    return Subject(shape, Rect(left / all.wide.toFloat(), top / all.tall.toFloat(), (left + wide) / all.wide.toFloat(), (top + tall) / all.tall.toFloat()))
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

private const val LITTLE = 1e-4f

/** For each pixel the mean of the square around it, taken from sums that run from the corner. */
private fun Sheet.around(): Sheet {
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
        val left = max(x - REACH, 0)
        val right = min(x + REACH + 1, wide)
        val top = max(y - REACH, 0) * row
        val bottom = min(y + REACH + 1, tall) * row
        val sum = sums[i]
        ((sum[bottom + right] - sum[bottom + left] - sum[top + right] + sum[top + left]) * row / ((right - left) * (bottom - top))).toFloat()
    }
}

private const val REACH = 8
