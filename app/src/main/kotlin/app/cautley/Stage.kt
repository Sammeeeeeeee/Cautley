package app.cautley

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Where everything is, in pixels, for the current state of [motion]. */
class Stage(val motion: Motion, density: Density, private val keyboard: () -> Int) {
    var size by mutableStateOf(Size.Zero)
    var statusBar by mutableFloatStateOf(0f)
    var navigationBar by mutableFloatStateOf(0f)
    /** The keyboard's height last time, so the bar can be there before it. */
    var usualKeyboard by mutableFloatStateOf(0f)

    /** While its picture is taken, the home screen says nothing about whose it is. */
    var posing by mutableStateOf(false)

    val turns = Turns()
    val tilt = Tilt()

    var letters by mutableStateOf(emptyList<Char>())

    val dp = with(density) { 1.dp.toPx() }
    val row = max(68 * dp, with(density) { 19.sp.toPx() } * 1.7f)
    val column = (MARGIN + ICON / 2) * dp
    val words = (MARGIN + ICON + GAP) * dp

    val first get() = statusBar + 56 * dp
    val dockY get() = size.height - max(navigationBar + 8 * dp, 26 * dp) - 38 * dp
    val travel get() = dockY - first

    val keyboardTop: Float
        get() {
            val now = keyboard().toFloat()
            return size.height - lerp(now, max(now, usualKeyboard), motion.waiting)
        }

    /** How far from the wallpaper to a page we are. */
    val paged get() = max(smooth(0f, .5f, motion.open), smooth(0f, .5f, motion.out))

    /** The dock at rest. */
    val dockWide get() = 2 * min(size.width / 2 - SIDE * dp, 220 * dp)
    /** Where it begins, and the pills with it. */
    val side get() = (size.width - dockWide) / 2
    /** It comes up a little narrower than that. */
    private val near get() = lerp(.92f, 1f, motion.arrived)

    /** 1 when search waits in its bubble. Pulling the sheet down turns the bubble back into the dock. */
    val gathered get() = motion.gathered * smooth(.4f, 1f, motion.open)
    /** The same for work: on the way home it turns back into the apps in the dock. */
    val worked get() = motion.worked * smooth(.4f, 1f, motion.open)
    /** How much of the bar the way to work takes up. */
    var door by mutableStateOf({ 0f })

    /** Where the dock is now. It comes up as the home screen arrives, and leaves when the alphabet takes its place. */
    val dock get() = lifted(motion.arrived)
    private fun lifted(arrived: Float) = dockY + (1 - arrived) * 44 * dp + motion.out.coerceAtLeast(0f) * (size.height - dockY + 76 * dp)

    /** Coming home sends a ripple through the dock, from the icon of the app just closed. */
    var source by mutableIntStateOf(0)
    fun landed(i: Int) = motion.landed(abs(i - source))
    fun seat(i: Int) = Offset(slot(i), lifted(landed(i)))

    /** Where the search bar rests, over the keyboard if there is one. */
    val barY get() = min(keyboardTop - 14 * dp, size.height - max(navigationBar + 8 * dp, 26 * dp)) - 28 * dp

    /** The lower floor: a dock at 0, a search bar at 1, one shape all the way between. */
    val bar: Rect
        get() {
            val open = motion.open
            val y = lerp(dock, barY, open)
            val turned = smooth(.08f, .9f, open)
            val pull = min(abs(motion.speed) * 2.2f, 9f) * dp
            val half = dockWide / 2 * near - pull * 1.6f
            val tall = lerp(38f, 28f, turned) * dp + pull * .9f
            val low = motion.sunk * smooth(.4f, 1f, open) * 130 * dp
            return Rect(
                lerp(size.width / 2 - half, size.width - 80 * dp - door(), gathered),
                y - tall + low,
                lerp(size.width / 2 + half, size.width - 24 * dp, gathered),
                y + tall + low,
            )
        }

    /** The one piece of glass. */
    val glass get() = bar.run { copy(top = top - rise) }
    val round get() = bar.height / 2
    /** How wide the glass is, next to the dock at rest. The upper floor is laid out for that, and shrinks along. */
    val fit get() = bar.width / dockWide

    /** Four apps, then a narrower place for the chevron. Everything on the glass lines up with them. */
    val pitch get() = (dockWide - 76 * dp) / 3.8f
    /** How far into the dock at rest that is. */
    fun inset(i: Int) = 44 * dp + (if (i < TOP) i.toFloat() else i - .2f) * pitch
    fun slot(i: Int) = size.width / 2 + (inset(i) - dockWide / 2) * near
    val touch get() = min(72 * dp, pitch)
    /** Where the player has the cover of what is playing. */
    val cover get() = Rect(glass.topLeft + Offset(inset(0), ROOM / 2 * dp) * fit, 27 * dp * fit)

    val lettersX get() = side(28 * dp - (1 - motion.out) * 70 * dp)

    /** The alphabet is the dock turned on its side. */
    val rail: Rect
        get() {
            val x = side(28 * dp - (1 - motion.out) * 70 * dp)
            val wide = 17 * dp * (1 + motion.pulse * .06f)
            return Rect(x - wide, letterAside(0) - 22 * dp, x + wide, letterAside(letters.lastIndex) + 22 * dp)
        }
    /** Where the round end of its upper half and that of the lower one have their middles. As long as it is whole, that is the same place. */
    val halves: Offset
        get() = rail.run {
            val apart = split(motion.free) * (DROP * dp + AIR * dp + width / 2)
            Offset(max(motion.drop - apart, top + width / 2), min(motion.drop + apart, bottom - width / 2))
        }
    private fun split(free: Float) = ((free - .3f) / .7f).coerceAtLeast(0f)

    val drop: Rect
        get() {
            val unfolded = motion.lateOut(.05f).coerceAtLeast(0f)
            // When it swings too far, the edge of the screen is close.
            val aside = (1 - motion.free).let { if (it > 0) 64 * it else 14 * it }
            val away = 28 * dp + (unfolded - 1) * 70 * dp + aside * dp * unfolded
            val size = lerp(38f, DROP, motion.free) * dp * unfolded * (1 + motion.pulse * .13f)
            val rush = (abs(motion.dropSpeed) / (2600 * dp)).coerceAtMost(.2f)
            val fall = (abs(motion.freeSpeed) * .022f).coerceAtMost(.16f)
            val half = Size(size * (1 - rush * .7f) * (1 + fall), size * (1 + rush) * (1 - fall * .8f))
            return Rect(Offset(side(away) - half.width, motion.drop - half.height), Size(half.width * 2, half.height * 2))
        }

    private val railY get() = (statusBar + dockY - 38 * dp) / 2
    val gap get() = min(30 * dp, (dockY - 38 * dp - statusBar - 84 * dp) / max(letters.size - 1, 1))

    fun letterY(i: Int) = railY + (i - (letters.size - 1) / 2f) * gap
    /** The same, moved over for the drop when that is in line with them. The closest jump first. */
    fun letterAside(i: Int): Float {
        val y = letterY(i)
        val n = (y - motion.drop) / gap
        val far = (abs(n) - 1).coerceAtLeast(0f)
        val room = ((DROP + AIR + 15) * dp - gap).coerceAtLeast(0f)
        return y + split(motion.lateFree((far * .009f).coerceAtMost(.12f))) * room * n.coerceIn(-1f, 1f) * exp(-far / 5)
    }
    fun letterAt(y: Float) = letters.indices.minBy { abs(letterAside(it) - y) }

    val floor get() = size.height - navigationBar - 24 * dp

    fun overflows(rows: Int) = rows * row > floor - first + row / 2

    /** Rows of one letter gather round it. Too many to fit start at the top, and scroll. */
    fun gather(rows: Int, letter: Char?): Float {
        val top = first - row / 2
        val middle = letterY(letters.indexOf(letter).coerceAtLeast(0))
        return (middle - rows * row / 2).coerceIn(top, max(top, floor - rows * row))
    }

    /** As tall as a widget may be made. */
    val tallest get() = max(size.height * .44f, 212 * dp)

    /** How tall the thing on the dock's upper floor is. */
    var upper: () -> Float = { 0f }

    /** The dock grows a floor for the widgets. Letters and the list want the room back. */
    val rise get() = max(if (motion.card > 0) motion.card * upper() * fit else 0f, changed) * (1 - away)

    /** The pills float above the search bar, which they come out of. They make way for whatever is typed, and for work. */
    var shelved by mutableStateOf(false)
    var stocked by mutableStateOf({ 0f })
    /** Where each is, from the middle of the row. The one that is held is a little bigger and higher. */
    var lined by mutableStateOf({ emptyList<Rect>() })
    val chip = with(density) { max(44 * dp, 15.sp.toPx() * 1.7f + 8 * dp) }
    val tier = chip + 10 * dp
    val shelf get() = stocked().coerceAtLeast(0f) * tier * smooth(.5f, 1f, motion.open) * (1 - motion.gathered.coerceIn(0f, 1f)) * (1 - motion.worked.coerceIn(0f, 1f))
    val shelfY get() = lerp(bar.center.y, bar.top - 10 * dp - chip / 2, shelf / tier)

    /** What is likeliest stands above the dock, as long as nothing else is open, and the clock makes room for it. */
    var hints by mutableStateOf(false)
    var hinted by mutableStateOf({ 0f })
    /** The same, from where the dock begins. */
    var stood by mutableStateOf({ emptyList<Rect>() })
    /** Whether the menu is that of a pill. It leaves them where they are, and that of an app needs the room. */
    var pilled by mutableStateOf(false)
    val above get() = hinted().coerceAtLeast(0f) * (1 - away) * (if (pilled) 1f else 1 - smooth(0f, .3f, motion.menu)) * (1 - smooth(0f, .3f, motion.look))
    val hintY get() = glass.top - 12 * dp * above - chip / 2 * lerp(.7f, 1f, above) + (1 - above.coerceAtMost(1f)) * 30 * dp

    /** All of them that can be seen. */
    val pills: List<Rect>
        get() {
            if (above > .01f) return lerp(.7f, 1f, above).let { by -> stood().map { Rect(it.left * by, it.top * by, it.right * by, it.bottom * by).translate(side, hintY) } }.filter { it.width >= chip / 2 }
            if (shelf < .01f * tier) return emptyList()
            // At first none of them reaches further than the search bar.
            val edge = lerp(bar.left, -200 * dp, shelf / tier)
            return lined().map { it.translate(0f, shelfY) }.map { it.copy(left = max(it.left, edge), right = min(it.right, size.width - edge)) }
                .filter { it.right > 0 && it.left < size.width && it.width >= chip / 2 }.take(PILLS)
        }
    /** Figures reach behind the dock, but not behind so small a thing. */
    val room = chip + 54 * dp
    val hint get() = above * room
    private val away get() = max(smooth(0f, .3f, motion.open), smooth(0f, .7f, motion.out))

    /** Whether there is another floor on top of that, and how much of it is there. */
    var more by mutableStateOf(false)
    var unfolded: () -> Float = { 0f }
    private val changed get() = motion.look * (ROOM + MORE * unfolded()) * dp

    /** How far the whole scene moves up while the clock is being changed, so that it looks as it will afterwards. */
    val lift get() = changed.coerceAtLeast(0f) * (1 - away) * stands()

    /** How big what stands in the dock at [i] still is, while it makes way for changing the clock. */
    fun aside(i: Int) = 1 - smooth(i * .06f, .45f + i * .06f, motion.look)

    /** The clock as it is set now, and what goes with its figures, on the way there. */
    var form by mutableStateOf(Form())
    var rest = { Rest() }
    /** How high the words that go with it are, and how much of the top of the screen others need. */
    val text = with(density) { 11.sp.toPx() }
    var asking by mutableFloatStateOf(0f)
    /** 1 when it stands on the dock and moves with it, 0 when it is up in the corner. */
    var stands: () -> Float = { 1f }

    /** What is being held, and where its menu opens. */
    var held by mutableStateOf(Rect.Zero)
    var menuSize by mutableStateOf(Size.Zero)
    val menuOpen: Rect
        get() {
            val left = (if (pilled) held.left else held.center.x - 36 * dp).coerceIn(SIDE * dp, max(SIDE * dp, size.width - SIDE * dp - menuSize.width))
            val top = if (held.center.y < size.height * .45f) held.bottom + 14 * dp else min(held.top, glass.top + 12 * dp) - 22 * dp - menuSize.height
            return Rect(Offset(left, top), menuSize)
        }
    val menu get() = androidx.compose.ui.geometry.lerp(held, menuOpen, motion.menu)

    private fun side(inset: Float) = if (motion.side > 0) size.width - inset else inset
}

/** How big the drop is in line with the letters, and the air on both sides of it. */
private const val DROP = 24f
private const val AIR = 5f

/** A floor with one row on it. */
const val ROOM = 86
const val MORE = 68
