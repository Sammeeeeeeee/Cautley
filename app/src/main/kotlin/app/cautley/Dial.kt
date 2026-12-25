package app.cautley

import android.graphics.Matrix
import android.graphics.Path
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Offset
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** What a typeface makes of the dial, the sun and the moon: a disc with an [edge] of its own, and hands to go with its letters. */
private class Disc(val hour: Pointer, val minute: Pointer, edge: (much: (Float) -> Float) -> Path) {
    val sun by lazy { edge { 1f } }
    /** Its edge gets plain towards the horns. */
    val moon by lazy {
        edge { 1 - smooth(1.4f, 1.9f, abs(it - 4.2f).let { far -> min(far, 2 * PI.toFloat() - far) }) }
            .apply { op(Path().apply { addCircle(.2f, -.62f, .42f, Path.Direction.CW) }, Path.Op.DIFFERENCE) }
    }
}

private class Pointer(val long: Float, val wide: Float, val shape: Path.(Float, Float) -> Unit = Path::round)

private fun Path.round(long: Float, wide: Float) = addRoundRect(-wide / 2, -long - wide / 2, wide / 2, wide / 2, wide / 2, wide / 2, Path.Direction.CW)
private fun Path.straight(long: Float, wide: Float) {
    addRect(-wide / 2, -long, wide / 2, 0f, Path.Direction.CW)
    addCircle(0f, 0f, wide * .8f, Path.Direction.CW)
}
private fun Path.pointed(long: Float, wide: Float) {
    moveTo(0f, -long)
    lineTo(wide / 2, 0f)
    arcTo(-wide / 2, -wide / 2, wide / 2, wide / 2, 0f, 180f, false)
    close()
}
private fun Path.leaf(long: Float, wide: Float) {
    moveTo(0f, 0f)
    quadTo(-wide, -long * .4f, 0f, -long)
    quadTo(wide, -long * .4f, 0f, 0f)
    addCircle(0f, 0f, wide * .4f, Path.Direction.CW)
}
private fun Path.dotted(long: Float, wide: Float) {
    val dots = (long / wide / 1.2f).toInt()
    for (i in 0..dots) addCircle(0f, -long * i / dots, wide / 2, Path.Direction.CW)
}

private val discs = mapOf(
    Type.Familjen to Disc(Pointer(.21f, .083f), Pointer(.38f, .044f)) { waves(0, 0f, it) { 1f } },
    Type.Hairline to Disc(Pointer(.24f, .016f), Pointer(.4f, .016f)) { waves(48, .022f, it, ::soft) },
    Type.Condensed to Disc(Pointer(.24f, .1f, Path::pointed), Pointer(.37f, .07f, Path::pointed)) { waves(16, .07f, it) { abs(2 * it - 1) } },
    Type.Serif to Disc(Pointer(.22f, .1f, Path::leaf), Pointer(.37f, .075f, Path::leaf)) { waves(12, .05f, it, ::soft) },
    Type.Wide to Disc(Pointer(.16f, .12f), Pointer(.31f, .085f)) { waves(4, .055f, it, ::soft) },
    Type.Tall to Disc(Pointer(.23f, .055f, Path::straight), Pointer(.38f, .055f, Path::straight)) { waves(16, .06f, it) { smooth(.38f, .56f, abs(2 * it - 1)) } },
    Type.Dots to Disc(Pointer(.21f, .06f, Path::dotted), Pointer(.33f, .045f, Path::dotted)) { much ->
        waves(0, .1f, much) { 0f }.apply {
            for (i in 0 until 30) (i * PI.toFloat() / 15).let { if (much(it) > .4f) addCircle(.468f * sin(it), -.5f - .468f * cos(it), .032f * much(it), Path.Direction.CW) }
        }
    },
    Type.Bubble to Disc(Pointer(.13f, .15f), Pointer(.27f, .11f)) { waves(8, .07f, it) { sin(it * PI.toFloat()) } },
)

private fun soft(part: Float) = (1 + cos(part * 2 * PI.toFloat())) / 2

/** A disc with so many waves round its edge, [deep] where there is [much] of them. [edge] is how far out it is, a part of the way through each. */
private fun waves(count: Int, deep: Float, much: (Float) -> Float, edge: (Float) -> Float) = Path().apply {
    for (i in 0 until ROUND) {
        val turn = i * 2 * PI.toFloat() / ROUND
        val r = .5f - deep * much(turn) * (1 - edge((i * count / ROUND.toFloat() + .5f).mod(1f)))
        if (i == 0) moveTo(0f, -.5f - r) else lineTo(r * sin(turn), -.5f - r * cos(turn))
    }
    close()
}
private const val ROUND = 480

/** What is a picture, not a word. With seconds or while it gains weight, the dial shows that too. */
fun drawn(says: String, type: Type, hands: Hands, seconds: Float? = null, fat: Float? = null) = when (says) {
    DIAL -> hands.dial(type, seconds, fat)
    SUN -> discs.getValue(type).sun.grown(fat)
    MOON -> discs.getValue(type).moon.grown(fat)
    else -> null
}

private fun Path.grown(fat: Float?) = if (fat == null) this else Path(this).also { it.transform(Matrix().apply { lerp(.6f, 1f, fat).let { setScale(it, it, 0f, -.5f) } }) }

/** The hands of the dial, in minutes since they first showed. */
class Hands(now: Long) {
    private val first = minutes(now)
    private val gone = Animatable(0f)
    private var drawn: Any? = null
    private val path = Path()

    /** Where they rest, or nothing while they move. */
    val still get() = at.takeUnless { gone.isRunning }

    suspend fun turn(now: Long, animate: Boolean) {
        val to = (minutes(now) - first).toFloat()
        if (animate) gone.animateTo(to, spring(.55f, 160f)) else gone.snapTo(to)
    }

    private fun minutes(now: Long) = (now + TimeZone.getDefault().getOffset(now)) / 60_000

    private val at get() = (first % 720).toFloat() + gone.value

    /** The side of the dial that both hands point away from, seen from its middle. */
    fun free(): Offset {
        fun way(turns: Float) = (turns * 2 * PI.toFloat()).let { Offset(sin(it), -cos(it)) }
        val hour = way(at / 720)
        val minute = way(at / 60)
        // When they point opposite ways, both sides are as good.
        val from = (hour + minute).let { if (it.getDistance() < .3f) Offset(-minute.y, minute.x) else it }
        return from / -from.getDistance() * .3f
    }

    /** One hand after the other: for the hours, the minutes and, if they are to be seen, the seconds. */
    fun each(type: Type, seconds: Float? = null, fat: Float? = null): List<Path> {
        val disc = discs.getValue(type)
        fun hand(it: Pointer, turns: Float) = Path().apply {
            it.shape(this, it.long, if (fat == null) it.wide else lerp(it.wide * .3f, it.wide + .055f, fat))
            transform(Matrix().apply { setRotate(turns * 360); postTranslate(0f, -.5f) })
        }
        return listOfNotNull(hand(disc.hour, at / 720), hand(disc.minute, at / 60), seconds?.let { hand(Pointer(disc.minute.long + .03f, .014f), it) })
    }

    /** A disc with the hands cut out of it. */
    fun dial(type: Type, seconds: Float? = null, fat: Float? = null): Path {
        val now = listOf(type, at, seconds, fat)
        if (now == drawn) return path
        drawn = now
        path.set(discs.getValue(type).sun)
        path.addPath(each(type, seconds, fat).reduce { all, it -> all.apply { op(it, Path.Op.UNION) } })
        path.fillType = Path.FillType.EVEN_ODD
        return path
    }
}
