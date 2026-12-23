package app.cautley

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.icu.text.MessageFormat
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Where the clock is. The lower part of most of them stands behind the dock, so the glass has something to bend. */
val Stage.clock: Rect
    get() {
        val box = form.box
        val foot = foot
        val shrunk = shrunk
        return Rect(
            size.width / 2 + box.left * shrunk, foot + box.top * shrunk,
            size.width / 2 + box.right * shrunk, foot + box.bottom * shrunk - if (face == Face.Corner) 0f else 30 * dp,
        )
    }

/** Where the line about what comes next has its foot. */
val Stage.perch get() = if (face.tall) clock.top - 8 * dp - strips * STRIP * dp else statusBar + 48 * dp

/** The middle of a strip that goes with the clock: right on top of a tall one, otherwise by the line about what comes next. */
fun Stage.strip(i: Int) = when {
    face.tall -> clock.top - (28 + i * STRIP) * dp
    face == Face.Corner -> clock.bottom + (68 + i * STRIP) * dp
    else -> statusBar + (76 + i * STRIP) * dp
}
private const val STRIP = 44

/** What the clock stands on, and how much smaller it gets when the dock needs the room. */
private val Stage.foot get() = dockY - 8 * dp - rise * (1 - smooth(0f, .4f, motion.open)) * stands()
internal val Stage.shrunk get() = lerp(1f, fits(foot + lift), stands())
fun Stage.fits(foot: Float) = ((foot - statusBar - 46 * dp) / -form.box.top.coerceAtMost(-1f)).coerceIn(.3f, 1f)

/** Anything that stands on the clock goes wherever its top line goes. */
fun Stage.withClock(layer: GraphicsLayerScope) = with(layer) {
    translationX = -motion.lateOut(0f) * motion.side * this@withClock.size.width * 1.15f
    translationY = arriving(false) - motion.clockOpen() * travel * 1.18f
}

/** The digits come up from behind the dock whenever the home screen does, the lower ones first. */
private fun Stage.arriving(lower: Boolean) = (1 - motion.arrived) * (if (lower) 34 else 74) * dp

/** The letters it is set in. Those that gain weight are laid out at their widest. */
fun Choices.cut(context: Context) = if (seconds == Seconds.Weight) Cut.of(context, Type.Hairline, 900) else Cut.of(context, type)

@Composable
fun Clock(now: Long, stage: Stage, palette: () -> Palette, picture: Picture?, depth: Depth, choices: Choices) {
    val context = LocalContext.current
    val motion = stage.motion
    val face = choices.face
    val cut = choices.cut(context)
    val small by remember { lazy { Cut.small(context) } }
    val day = choices.day.takeIf { it.why(face) == null } ?: Day.None
    val seconds = choices.seconds.takeIf { it.why(face, cut, day) == null } ?: Seconds.None
    val sky = remember { Sky(context) }
    val (up, through) = remember(now, face) { if (face == Face.Sun) sky.at(now) else true to .5f }
    val said = remember(now, face) { context.said(now, face, up) }
    val today = if (day == Day.Row) context.date(now, "EEEd") else if (day == Day.Between) context.date(now, "EEEEdMMMM").uppercase() else null
    val spelt = remember(face, seconds) { if (face == Face.Words && seconds == Seconds.Full) context.spell().let { spell -> List(60, spell) } else emptyList() }
    val form = remember(said, cut, stage.size, stage.statusBar, stage.navigationBar, through, day, today, seconds == Seconds.Full, seconds == Seconds.Travel) {
        if (stage.size.height == 0f) Form(emptyList(), 0f, 0f)
        else form(
            face, cut, said, stage.size.width - 2 * MARGIN * stage.dp, stage.dockY - stage.statusBar - 16 * stage.dp, stage.dp, through,
            Extra(
                seconds == Seconds.Full, (if (day == Day.Between) 11 else if (seconds == Seconds.Travel) 13 else 0) * stage.dp,
                today.takeIf { day == Day.Row }, today?.takeIf { day == Day.Between }?.let { it to small }, spelt,
            ),
        )
    }
    val stands = animateFloatAsState(if (face == Face.Corner) 0f else 1f, spring(.72f, 220f, .0005f))
    // Beside the line about what comes next, unless the clock is too low for that line.
    val perched = form.places.maxOfOrNull { it.size }?.let { if (face == Face.Corner) it * .42f else (it * .2f).coerceIn(44 * stage.dp, 72 * stage.dp) } ?: 0f
    SideEffect {
        stage.face = face
        stage.form = form
        stage.stands = stands::value
        stage.strips = (if (seconds == Seconds.Tape) 1 else 0) + if (day == Day.Week) 1 else 0
        stage.beside = if (seconds == Seconds.Perched && face.tall) (2 * cut.wide + .1f) * perched + 12 * stage.dp else 0f
    }
    val figures = remember { List(8) { Figure() } }
    val hands = remember { Hands(now) }
    val last = remember { longArrayOf(now) }
    val lately = now - last[0] in 0..61_000
    LaunchedEffect(now) { last[0] = now }
    LaunchedEffect(now) { hands.turn(now, lately) }
    val places = remember(form) { List(figures.size) { i -> form.places.find { it.slot == i } } }
    figures.forEachIndexed { i, figure ->
        val place = places[i]
        LaunchedEffect(place) { if (form.places.isNotEmpty()) figure.become(place, lately, after = (3 - i).coerceAtLeast(0) * 60L) }
    }
    val brush = remember(picture) { Brushes(picture) }
    val behind = animateFloatAsState(if (depth.lines.isEmpty() || !choices.behind) 0f else 1f, spring(1f, 300f))
    val beat = beat(seconds != Seconds.None && !motion.listOpen && !motion.settingsOpen, seconds.glides(face))
    val week = remember(now, day) { if (day == Day.Week) Week(context, now) else null }
    val weave = remember { Weave() }
    val shade = remember { Path() }
    // The number is punched into the biggest figure there is, the last of them if there are more.
    val target = form.places.filter { it.slot < 6 }.maxWithOrNull(compareBy({ it.size }, { it.slot }))
    val over = picture?.subject?.takeIf { choices.behind && target?.line in depth.lines }
    val spot = remember(target, cut, seconds, over) {
        if (target == null || seconds != Seconds.Punched || drawn(target.says, hands) != null) null else roomiest(
            Path().apply { cut[target.says].let { set(it.path); offset(-(it.left + it.right) / 2, 0f) } },
            // What is behind the dock is no place for it.
            if (target.at.y > -40 * stage.dp) -40 * stage.dp / target.size else 0f,
            (2 * small.wide + .05f) / small.cap,
            over?.shape,
            over?.on(stage.size.width, stage.size.height, picture.sharp!!.run { Size(width.toFloat(), height.toFloat()) })?.let {
                val foot = stage.dockY - 8 * stage.dp
                val fits = if (face == Face.Corner) 1f else stage.fits(foot)
                it.offset(-stage.size.width / 2 - target.at.x * fits, -foot - target.at.y * fits)
                RectF(it.left / fits / target.size, it.top / fits / target.size, it.right / fits / target.size, it.bottom / fits / target.size)
            },
        )
    }
    Canvas(Modifier.fillMaxSize()) {
        if (stage.size.height == 0f) return@Canvas
        val dp = stage.dp
        val colours = palette()
        val second = if (seconds == Seconds.None) 0 else beat.now
        val letters = if (seconds == Seconds.Weight) Cut.of(context, Type.Hairline, 100 + (beat.part * 16).roundToInt() * 50) else cut
        val clock = stage.clock
        val moved = stage.arriving(false) - motion.clockOpen() * stage.travel * 1.15f
        val aside = -motion.lateOut(0f) * motion.side * size.width * 1.15f
        val level = if (seconds != Seconds.Rise && seconds != Seconds.Level) 0f
        else lerp(min(clock.bottom, stage.glass.top), clock.top, beat.part) + moved

        fun draw(back: Boolean) = figures.forEachIndexed { i, figure ->
            // Until it has moved for the first time, it is simply where it belongs.
            val place = (if (figure.started) figure.now else places[i]) ?: return@forEachIndexed
            if ((place.line in depth.lines && behind.value > 0) != back) return@forEachIndexed
            val says = when (place.says) {
                TENS -> "${second / 10}"
                ONES -> "${second % 10}"
                SPELT -> spelt.getOrElse(second) { "" }
                else -> place.says
            }
            if (says.isEmpty()) return@forEachIndexed
            val path = figure.draw(place, says, stage, letters, place.shape ?: drawn(says, hands, if (seconds == Seconds.Full) beat.passed / 60 else null))
            val ink = colours.ink(place.hue)
            fun fill(style: Fill = choices.fill, alpha: Float = 1f) = fill(path, ink, style, colours, stage, brush, alpha)
            // Small letters are only ever plain.
            if (place.shape != null) return@forEachIndexed fill(Fill.Solid)
            // The sun sets behind the dock, not below it.
            clipRect(bottom = if (says == SUN || says == MOON) stage.dock else size.height) {
                when (seconds) {
                    Seconds.Rise, Seconds.Level -> {
                        fill(alpha = if (choices.fill == Fill.Outline) 1f else .42f)
                        clipRect(top = level) { fill(if (choices.fill == Fill.Outline) Fill.Solid else choices.fill) }
                    }
                    Seconds.Woven -> {
                        fill(alpha = if (choices.fill == Fill.Outline) 1f else .26f)
                        drawContext.canvas.nativeCanvas.drawPath(path, weave.paint(small, second, 15 * dp, ink, 1f))
                    }
                    Seconds.Shadow -> {
                        shadow(path, beat.passed / 60, 30 * dp * (place.size / (360 * dp)).coerceIn(.35f, 1f), shade)
                        drawPath(shade.asComposePath(), if (colours.dark) ink else Color.Black, if (colours.dark) .42f else .2f)
                        fill()
                    }
                    else -> fill()
                }
            }
            if (seconds == Seconds.Punched && place.slot == target?.slot) {
                val ground = if (choices.fill == Fill.Solid || choices.fill == Fill.Window && picture?.sharp == null) colours.ground else colours.text
                if (says == DIAL) hands.free().let { free -> figure.count(this, small, second, Offset(free.x, free.y - .5f), .15f, ground) }
                else if (says == SUN) figure.count(this, small, second, Offset(0f, -.62f), .3f, ground)
                else if (says == MOON) figure.count(this, small, second, Offset(-.27f, -.36f), .16f, ground)
                else if (spot != null) figure.count(this, small, second, spot.at, spot.room * .72f / small.cap, ground)
            }
        }
        // With another floor on the dock the clock is not where it was judged.
        val shown = behind.value * (1 - stage.quiet) * (1 - smooth(0f, .5f, motion.card))
        val subject = picture?.subject
        if (subject != null && behind.value > 0) {
            draw(back = true)
            if (shown > 0) brush.subject(this, subject, stage, shown)
        }
        draw(back = false)

        translate(aside, moved) {
            fun disc(at: Offset) {
                drawCircle(colours.ink, 17 * dp, at)
                count(small, second, at + Offset(0f, 5.8f * dp), 16 * dp, colours.ground)
            }
            when (seconds) {
                // It stays clear of the dock.
                Seconds.Level -> disc(Offset(clock.right + (if (face == Face.Corner) 24 else -17) * dp, min(level - moved, stage.glass.top - 21 * dp)))
                // The screen has a size a moment before the clock has any figures.
                Seconds.Travel -> form.places.find { it.slot == 2 }?.let { first ->
                    val y = clock.bottom + (30 * dp + (first.at.y - (cut.cap + cut.type.below * .56f) * first.size - 6.5f * dp) * stage.shrunk)
                    disc(Offset(lerp(clock.left + 17 * dp, clock.right - 17 * dp, beat.part * 60 / 59), y))
                }
                Seconds.Perched -> count(
                    cut, second, if (face == Face.Corner) Offset(clock.right + 12 * dp, clock.top + cut.cap * perched) else Offset(clock.right, clock.top - 12 * dp), perched, colours.ink,
                    if (face == Face.Corner) 0f else 1f,
                )
                Seconds.Tape -> tape(beat, stage.strip(0), small, colours, dp)
                else -> {}
            }
            week?.let { week(it, stage.strip(if (seconds == Seconds.Tape) 1 else 0), small, colours, dp) }
        }
    }
}

/** The day the way it is written here, without anything between its parts. */
fun Context.date(now: Long, parts: String): String {
    val locale = resources.configuration.locales[0] ?: Locale.ENGLISH
    return DateFormat.format(DateFormat.getBestDateTimePattern(locale, parts), now).toString().replace(Regex("[,.]"), "")
}

/** Slow to make, so it is kept for as long as the language stays the same. */
private var speller: Pair<Locale, MessageFormat>? = null
private fun speller(locale: Locale) = (speller?.takeIf { it.first == locale } ?: (locale to MessageFormat("{0,spellout}", locale)).also { speller = it }).second

private fun Context.spell(): (Int) -> String {
    val spell = speller(resources.configuration.locales[0] ?: Locale.ENGLISH)
    return { spell.format(arrayOf<Any>(it)).replace('-', ' ').replace("\u00AD", "") }
}

fun Context.said(now: Long, face: Face, up: Boolean): List<String> = when (face) {
    Face.Dial -> listOf(DIAL)
    Face.Sun -> listOf(if (up) SUN else MOON)
    Face.Words -> {
        val locale = resources.configuration.locales[0] ?: Locale.ENGLISH
        val spell = speller(locale)
        val at = Calendar.getInstance().apply { timeInMillis = now }
        words(at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE), locale.language == "en") { spell.format(arrayOf<Any>(it)) }
    }
    else -> DateFormat.format(if (DateFormat.is24HourFormat(this)) "HHmm" else "hhmm", now).map(Char::toString)
}

/** Paints with the wallpaper, exactly where the wallpaper is. */
class Brushes(private val picture: Picture?) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sharp = picture?.sharp?.let(::shader)
    private val soft = picture?.soft?.let(::shader)
    private val matrix = Matrix()
    private var cut: Pair<Subject, ComposeShader>? = null
    private var mask: BitmapShader? = null

    private fun shader(image: ImageBitmap) = BitmapShader(image.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)

    private fun lay(image: ImageBitmap, area: Size, stage: Stage) = matrix.apply {
        val by = max(area.width / image.width, area.height / image.height) * stage.zoom
        setScale(by, by)
        postTranslate((area.width - image.width * by) / 2, (area.height - image.height * by) / 2 - stage.lift)
    }

    /** Fills [path] with the wallpaper, or its [blurred] copy. False if there is none to be had. */
    fun fill(scope: DrawScope, path: Path, blurred: Boolean, stage: Stage, alpha: Float): Boolean {
        val image = (if (blurred) picture?.soft else picture?.sharp) ?: return false
        val shader = (if (blurred) soft else sharp) ?: return false
        shader.setLocalMatrix(lay(image, scope.size, stage))
        paint.shader = shader
        paint.alpha = (alpha * 255).roundToInt()
        scope.drawContext.canvas.nativeCanvas.drawPath(path, paint)
        return true
    }

    /** Draws only what stands out from the photo, over whatever is there. */
    fun subject(scope: DrawScope, subject: Subject, stage: Stage, alpha: Float) {
        val image = picture?.sharp ?: return
        val photo = sharp ?: return
        if (cut?.first !== subject) {
            val shape = BitmapShader(subject.shape, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            mask = shape
            cut = subject to ComposeShader(photo, shape, PorterDuff.Mode.DST_IN)
        }
        val at = lay(image, scope.size, stage)
        photo.setLocalMatrix(at)
        val area = RectF(subject.box.left * image.width, subject.box.top * image.height, subject.box.right * image.width, subject.box.bottom * image.height)
        at.mapRect(area)
        mask?.setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, subject.shape.width.toFloat(), subject.shape.height.toFloat()), area, Matrix.ScaleToFit.FILL) })
        paint.shader = cut?.second
        paint.alpha = (alpha * 255).toInt()
        scope.drawContext.canvas.nativeCanvas.drawRect(area, paint)
    }
}

/** Fills the outline of a figure. */
private fun DrawScope.fill(path: Path, ink: Color, fill: Fill, palette: Palette, stage: Stage, brush: Brushes, alpha: Float) {
    val shape = path.asComposePath()
    when (fill) {
        Fill.Solid -> drawPath(shape, ink, alpha)
        Fill.Outline -> drawPath(shape, ink, alpha, Stroke(4 * stage.dp, join = StrokeJoin.Round))
        Fill.Window -> if (!brush.fill(this, path, false, stage, alpha)) drawPath(shape, ink, alpha)
        Fill.Glass -> {
            if (palette.photo) brush.fill(this, path, true, stage, alpha)
            drawPath(shape, lerp(Color.White, ink, .14f), (if (palette.dark) .32f else .5f) * alpha)
            // Lit from the upper left, with an answer from the lower right, like the dock.
            val at = shape.getBounds()
            drawPath(
                shape,
                Brush.linearGradient(0f to Color.White.copy(alpha = .95f), .5f to Color.White.copy(alpha = .12f), 1f to Color.White.copy(alpha = .6f), start = at.topLeft, end = at.bottomRight),
                alpha, Stroke(1.4f * stage.dp, join = StrokeJoin.Round),
            )
        }
    }
}

/** The hands of the dial, in minutes since they first showed. */
class Hands(now: Long) {
    private val first = minutes(now)
    private val gone = Animatable(0f)
    private var drawn = Float.NaN
    private val path = Path()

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

    /** A disc with the hands cut out of it. */
    fun dial(seconds: Float? = null): Path {
        val now = at + (seconds ?: 0f) * 1000
        if (now == drawn) return path
        drawn = now
        path.set(disc())
        val hands = hand(at / 720, .21f, .083f).apply { op(hand(at / 60, .38f, .044f), Path.Op.UNION) }
        if (seconds != null) hands.op(hand(seconds, .42f, .016f), Path.Op.UNION)
        path.op(hands, Path.Op.DIFFERENCE)
        return path
    }

    private fun hand(turns: Float, long: Float, wide: Float) = Path().apply {
        addRoundRect(-wide / 2, -long - wide / 2, wide / 2, wide / 2, wide / 2, wide / 2, Path.Direction.CW)
        transform(Matrix().apply { setRotate(turns * 360); postTranslate(0f, -.5f) })
    }
}

private fun disc() = Path().apply { addCircle(0f, -.5f, .5f, Path.Direction.CW) }
private val sun = disc()
private val moon = disc().apply { op(Path().apply { addCircle(.2f, -.62f, .42f, Path.Direction.CW) }, Path.Op.DIFFERENCE) }

/** What is a picture, not a word. */
fun drawn(says: String, hands: Hands, seconds: Float? = null) = when (says) {
    DIAL -> hands.dial(seconds)
    SUN -> sun
    MOON -> moon
    else -> null
}

/** Something the clock says. When that changes, it sinks behind the dock and comes back up as the next. When only its place does, it moves there. */
private class Figure {
    private var from by mutableStateOf<Mark?>(null)
    private var place by mutableStateOf<Mark?>(null)
    private val depth = Animatable(0f)
    private val moved = Animatable(1f)
    private val matrix = Matrix()
    private val path = Path()
    var started by mutableStateOf(false)
        private set

    val now: Mark?
        get() {
            val to = place ?: return null
            val was = from ?: return to
            val t = moved.value
            if (t == 1f) return to
            return Mark(to.says, lerp(was.at, to.at, t), lerp(was.size, to.size, t), to.lower, to.slot, to.line, to.hue, lerp(was.turn, to.turn, t), to.shape)
        }

    suspend fun become(next: Mark?, animate: Boolean, after: Long) {
        val was = now
        if (!animate || !started) {
            started = true
            from = next
            place = next
            moved.snapTo(1f)
            depth.snapTo(0f)
        } else if (was != null && was.says == next?.says) {
            moved.snapTo(0f)
            from = was
            place = next
            if (depth.value != 0f) depth.animateTo(0f, spring(.7f, 200f, .0005f))
            moved.animateTo(1f, spring(.72f, 220f, .0005f))
        } else {
            delay(after)
            if (was != null) depth.animateTo(1f, tween(420, easing = FastOutLinearInEasing)) else depth.snapTo(1f)
            from = next
            place = next
            moved.snapTo(1f)
            if (next != null) depth.animateTo(0f, spring(.7f, 90f, .0005f))
        }
    }

    fun draw(at: Mark, says: String, stage: Stage, cut: Cut, shape: Path?): Path {
        val motion = stage.motion
        val small = stage.shrunk
        val foot = Offset(stage.size.width / 2, stage.foot)
        val stand = foot.y + at.at.y
        val late = if (at.lower) 0f else 1f
        val y = at.at.y + depth.value * depth(stand, at.size, stage.size.height) -
            motion.clockOpen() * stage.travel * (1.15f + .03f * late) + stage.arriving(at.lower)
        val x = at.at.x - motion.lateOut(.04f * (1 - late)) * motion.side * stage.size.width * 1.15f
        // Words that keep changing stay where they begin.
        val from = if (at.says == SPELT) cut[says].run { right - left } / 2 * at.size else 0f
        cut.lay(at, says, shape, Offset(foot.x + (x + from) * small, foot.y + y * small), small, matrix, path)
        middle = if (shape == null) cut[says].run { left + right } / 2 else 0f
        by = at.size * small
        return path
    }

    private var middle = 0f
    private var by = 0f
    private val point = FloatArray(2)

    /** Writes a number of this [size] around [at] in the figure as it was just drawn. */
    fun count(scope: DrawScope, cut: Cut, number: Int, at: Offset, size: Float, colour: Color) {
        point[0] = at.x + middle
        point[1] = at.y
        matrix.mapPoints(point)
        scope.count(cut, number, Offset(point[0], point[1] + size * by * cut.cap / 2), size * by, colour)
    }
}

const val DIAL = "dial"
const val SUN = "sun"
const val MOON = "moon"
