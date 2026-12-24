package app.cautley

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The [lines] of the clock that go behind the subject, whether that is seen [out] in front, or [why] not. */
class Depth(val lines: Set<Int> = emptySet(), val out: Boolean = false, val why: String? = null) {
    companion object {
        const val NO_PHOTO = "Choose a wallpaper first"
        const val NO_SUBJECT = "No clear subject in this photo"
        const val APART = "The subject is not near the clock"
        const val HIDES = "The subject would hide the clock"
    }
}

/** How much of a line may be hidden. If it were more, it stays in front. */
private const val MOST = .65f

@Composable
fun depth(choices: Choices, picture: Picture?, stage: Stage): Depth {
    val context = LocalContext.current
    val subject = picture?.subject
    // Whoever is about to choose wants to know whether it works.
    val wanted = choices.behind || stage.motion.lookOpen
    val hidden by produceState<Map<Int, Float>?>(null, wanted, picture, subject) {
        val photo = picture?.sharp?.run { Size(width.toFloat(), height.toFloat()) }
        if (!wanted || photo == null || subject == null) value = null
        else snapshotFlow { Triple(stage.form, stage.size, stage.settled()) to choices.cut(context) }.collectLatest { (at, cut) ->
            val (form, screen, foot) = at
            if (form.places.isNotEmpty()) value = withContext(Dispatchers.Default) { hidden(subject.shape, subject.on(screen.width, screen.height, photo), form, cut, screen, foot.first, foot.second) }
        }
    }
    val bare = choices.bare(picture)
    val window = choices.window(picture)
    return remember(hidden, picture, choices.behind, bare, window) {
        val all = hidden.orEmpty()
        val lines = all.filterValues { it <= MOST }.keys
        val why = when {
            picture?.sharp == null -> Depth.NO_PHOTO
            picture.search == Search.Nothing -> Depth.NO_SUBJECT
            subject == null || hidden == null -> null
            // In front of itself the photo cannot be seen.
            window -> Depth.HIDES.takeIf { lines.size < all.size }
            bare || lines.isNotEmpty() -> null
            else -> if (all.isEmpty()) Depth.APART else Depth.HIDES
        }
        if (!choices.behind || hidden == null || why != null) Depth(why = why) else Depth(lines, true)
    }
}

/** Each line by the digit that loses most, whichever may stand there, so that nothing changes with the time. */
private fun hidden(subject: Bitmap, area: RectF, form: Form, cut: Cut, screen: Size, foot: Offset, by: Float): Map<Int, Float> {
    val less = Matrix().apply { setScale(LESS, LESS) }
    val wide = (screen.width * LESS).roundToInt()
    val tall = (screen.height * LESS).roundToInt()
    val seen = createBitmap(wide, tall, Bitmap.Config.ALPHA_8)
    val canvas = Canvas(seen)
    val row = seen.rowBytes
    fun read() = ByteBuffer.allocate(row * tall).also(seen::copyPixelsToBuffer).array()
    canvas.drawBitmap(subject, null, area.also(less::mapRect), Paint(Paint.FILTER_BITMAP_FLAG))
    val there = read()

    val path = Path()
    val paint = Paint()
    val box = RectF()
    fun hidden(mark: Mark, says: String, shape: Path? = null): Float {
        cut.lay(mark, says, shape, foot + mark.at * by, by, Matrix(), path)
        path.transform(less)
        path.computeBounds(box, false)
        seen.eraseColor(0)
        canvas.drawPath(path, paint)
        val ink = read()
        var whole = 0
        var gone = 0
        for (y in max(0, box.top.toInt())..min(tall - 1, box.bottom.toInt())) for (x in max(0, box.left.toInt())..min(wide - 1, box.right.toInt())) {
            if (ink[y * row + x] >= 0) continue
            whole++
            if (there[y * row + x] < 0) gone++
        }
        return gone / whole.coerceAtLeast(1).toFloat()
    }
    val disc = Path().apply { addCircle(0f, -.5f, .5f, Path.Direction.CW) }
    fun hand(hour: Int) = Path().apply {
        addRect(-.05f, -.9f, .05f, -.5f, Path.Direction.CW)
        transform(Matrix().apply { setRotate(hour * 30f, 0f, -.5f) })
    }
    return form.places.groupBy(Mark::line) { mark ->
        when {
            // Small letters, and words that change every second, stay in front.
            mark.says == SPELT || mark.shape != null -> emptyList()
            // The dial is read by its hands, and they go everywhere.
            mark.says == DIAL -> listOf((0 until 12).map { hidden(mark, DIAL, hand(it)) }.average().toFloat())
            mark.says == SUN || mark.says == MOON -> listOf(hidden(mark, SUN, disc))
            mark.says == TENS || mark.says == ONES || mark.says.length == 1 -> ('0'..'9').map { hidden(mark, it.toString()) }
            else -> listOf(hidden(mark, mark.says))
        }
    }.mapValues { (_, all) -> all.flatten().maxOrNull() ?: 0f }.filterValues { it > .01f }
}

/** How small the screen is drawn to find out. */
private const val LESS = .125f
