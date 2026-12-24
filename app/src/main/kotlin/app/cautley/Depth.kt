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

/** How much of something the subject hides, and how much of the letter that is worst off. */
data class Hidden(val part: Float, val worst: Float)

/** What the subject hides of each line of the clock that it is in the way of, or [why] there is nothing to see. */
class Depth(private val hidden: Map<Int, Hidden> = emptyMap(), val why: String? = null) {
    /** What goes behind it: every line that is still mostly there, or else the one that loses least. */
    val lines = hidden.filterValues { it.part <= MOST }.keys.ifEmpty { setOfNotNull(hidden.minByOrNull { it.value.part }?.key) }

    /** How far that shines through it, less if it is [solid]. Where the photo is only seen through the clock, it is the subject around it that gets fainter. */
    fun through(window: Boolean, solid: Boolean) =
        if (window) .65f * smooth(.02f, .4f, hidden.values.maxOfOrNull { it.worst } ?: 0f)
        else (if (solid) .5f else .75f) * smooth(.3f, .9f, lines.maxOfOrNull { hidden.getValue(it).worst } ?: 0f)

    companion object {
        const val NO_PHOTO = "Choose a wallpaper first"
        const val NO_SUBJECT = "No clear subject in this photo"
        const val APART = "The subject is not near the clock"
    }
}

/** How much of a line may be hidden while another is still to be seen. */
private const val MOST = .65f

@Composable
fun depth(choices: Choices, picture: Picture?, stage: Stage): Depth {
    val context = LocalContext.current
    val subject = picture?.subject
    // Whoever is about to choose wants to know whether it works.
    val wanted = choices.behind || stage.motion.lookOpen
    val hidden by produceState<Map<Int, Hidden>?>(null, wanted, picture, subject) {
        val photo = picture?.sharp?.run { Size(width.toFloat(), height.toFloat()) }
        if (!wanted) value = null
        else if (photo != null && subject != null) snapshotFlow { Triple(stage.form, stage.size, stage.settled()) to choices.cut(context) }.collectLatest { (at, cut) ->
            val (form, screen, foot) = at
            if (form.places.isNotEmpty()) value = withContext(Dispatchers.Default) { hidden(subject.shape, subject.on(screen.width, screen.height, photo), form, cut, screen, foot.first, foot.second) }
        }
    }
    val why = when {
        picture?.sharp == null -> Depth.NO_PHOTO
        picture.search == Search.Nothing -> Depth.NO_SUBJECT
        subject != null && hidden?.isEmpty() == true && !choices.bare(picture) -> Depth.APART
        else -> null
    }
    return remember(hidden, why, choices.behind) { Depth(hidden.takeIf { choices.behind } ?: emptyMap(), why) }
}

/** Each line by the digit that loses most, whichever may stand there, so that nothing changes with the time. */
private fun hidden(subject: Bitmap, area: RectF, form: Form, cut: Cut, screen: Size, foot: Offset, by: Float): Map<Int, Hidden> {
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
    fun hidden(mark: Mark, says: String, shape: Path? = null): Hidden {
        cut.lay(mark, says, shape, foot + mark.at * by, by, Matrix(), path)
        path.transform(less)
        path.computeBounds(box, false)
        seen.eraseColor(0)
        canvas.drawPath(path, paint)
        val ink = read()
        // Its letters are taken to be as wide as each other.
        val whole = IntArray(if (shape == null) says.length else 1)
        val gone = IntArray(whole.size)
        for (y in max(0, box.top.toInt())..min(tall - 1, box.bottom.toInt())) for (x in max(0, box.left.toInt())..min(wide - 1, box.right.toInt())) {
            if (ink[y * row + x] >= 0) continue
            val letter = ((x - box.left) / box.width() * whole.size).toInt().coerceIn(whole.indices)
            whole[letter]++
            if (there[y * row + x] < 0) gone[letter]++
        }
        return Hidden(gone.sum() / whole.sum().coerceAtLeast(1).toFloat(), whole.indices.maxOf { gone[it] / whole[it].coerceAtLeast(1).toFloat() })
    }
    val disc = Path().apply { addCircle(0f, -.5f, .5f, Path.Direction.CW) }
    fun hand(hour: Int) = Path().apply {
        addRect(-.05f, -.86f, .05f, -.5f, Path.Direction.CW)
        transform(Matrix().apply { setRotate(hour * 30f, 0f, -.5f) })
    }
    return form.places.groupBy(Mark::line) { mark ->
        when {
            // Small letters, and words that change every second, stay in front.
            mark.says == SPELT || mark.shape != null -> emptyList()
            // The dial is read by its hands, and they go everywhere.
            mark.says == DIAL -> listOf(Hidden(hidden(mark, DIAL, disc).part, (0 until 12).maxOf { hidden(mark, DIAL, hand(it)).part }))
            mark.says == SUN || mark.says == MOON -> listOf(hidden(mark, SUN, disc))
            mark.says == TENS || mark.says == ONES || mark.says.length == 1 -> ('0'..'9').map { hidden(mark, it.toString()) }
            else -> listOf(hidden(mark, mark.says))
        }
    }.mapValues { (_, all) -> all.flatten().let { Hidden(it.maxOfOrNull(Hidden::part) ?: 0f, it.maxOfOrNull(Hidden::worst) ?: 0f) } }.filterValues { it.part > .01f }
}

/** How small the screen is drawn to find out. */
private const val LESS = .125f
