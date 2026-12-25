package app.cautley

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** What the clock stands on with the dock this much higher, and as far up as it may go. */
private fun Stage.foot(risen: Float) = dockY - 8 * dp - risen * stands()
private val Stage.foot get() = foot(rise * (1 - smooth(0f, .4f, motion.open)))
private val Stage.ceiling get() = statusBar + 8 * dp + asking
/** How high that is at rest. */
val Stage.standing get() = dockY - 8 * dp - ceiling

/** How much smaller it gets when the dock needs the room. */
val Stage.shrunk get() = shrunk(foot, rest())
private fun Stage.shrunk(foot: Float, rest: Rest): Float {
    val high = foot - ceiling
    val fits = min(high / -rest.top.coerceAtMost(-1f), (high - text) / -rest.words.top.coerceAtMost(-1f))
    return lerp(1f, fits.coerceIn(.2f, 1f), stands())
}

/** Where the middle of its foot will be, and how much smaller it is there, once nothing moves any more. */
fun Stage.settled(): Pair<Offset, Float> {
    val foot = foot(if (motion.cardOpen && !motion.lookOpen) upper() else 0f)
    return Offset(size.width / 2, foot) to shrunk(foot, form.rest)
}

/** Where on the screen something is that goes with the clock. */
fun Stage.spot(at: Offset) = Offset(size.width / 2, foot) + at * shrunk

/** All of the clock that the dock does not cover. */
val Stage.clock: Rect
    get() = rest().run { Rect(spot(Offset(box.left, top)), spot(box.bottomRight)) }.let { it.copy(bottom = min(it.bottom, foot - 30 * dp)) }

/** Anything that stands on the clock goes wherever its top line goes. */
fun Stage.withClock(layer: GraphicsLayerScope) = with(layer) {
    translationX = -motion.lateOut(0f) * motion.side * this@withClock.size.width * 1.15f
    translationY = arriving(false) - up(true)
}

/** How far up the list sends the clock: until nothing of it is left, no shadow and no ray of the sun. The top line goes a little further. */
private fun Stage.up(top: Boolean) = motion.clockOpen() * (max(travel * 1.15f, dockY + 24 * dp + rest().box.bottom.coerceAtLeast(0f)) + if (top) .03f * travel else 0f)

/** Whether the clock is where it belongs, and not out of the way of something else. */
private val Motion.telling get() = arrived > .5f && clockOpen() < .5f && lateOut(0f) < .5f

/** The digits come up from behind the dock whenever the home screen does, the lower ones first. */
private fun Stage.arriving(lower: Boolean) = (1 - motion.arrived) * (if (lower) 34 else 74) * dp

/** The letters it is set in. Those that gain weight are laid out at their widest. */
fun Choices.cut(context: Context) = Cut.of(context, type, if (seconds == Seconds.Weight) type.heaviest else type.weight)

/** What the clock is to show [now]. */
@Composable
private fun wish(now: Long, choices: Choices): Wish {
    val context = LocalContext.current
    val sky = remember { Sky(context, choices) }
    val face = choices.face
    val seconds = choices.seconds
    val day = choices.day
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ENGLISH
    val spelt = remember(face, seconds, locale) { if (face == Face.Words && seconds == Seconds.Full) context.spell().let { spell -> List(60, spell) } else emptyList() }
    return remember(now, face, choices.type, seconds, day, locale) {
        val (up, through) = if (face == Face.Sun) sky.at(now) else true to .5f
        val date = if (day == Day.Row) context.date(now, "EEEd") else if (day == Day.Between) context.date(now, "EEEEdMMMM").uppercase(locale) else ""
        Wish(face, choices.cut(context), Cut.small(context), context.said(now, face, up), seconds, day, date, spelt, through)
    }
}

@Composable
fun Clock(now: Long, stage: Stage, palette: () -> Palette, picture: Picture?, change: Change, bare: () -> Float, depth: Depth, light: () -> Light, choices: Choices, arrivals: Int, air: Air) {
    val context = LocalContext.current
    val motion = stage.motion
    val wish = wish(now, choices)
    val face = wish.face
    val seconds = wish.seconds
    val small = wish.small
    val form = remember(wish, stage.size, stage.standing) {
        if (stage.size.height == 0f) Form() else form(wish, stage.size.width - 2 * MARGIN * stage.dp, stage.standing, stage.dp, stage.text)
    }
    val stands = animateFloatAsState(if (face == Face.Corner) 0f else 1f, spring(.72f, 220f, .0005f))
    val settling = remember { Settling() }
    SideEffect {
        stage.form = form
        // Until it has moved for the first time, it is simply where it belongs.
        stage.rest = { if (settling.started) settling.now else form.rest }
        stage.stands = stands::value
    }
    val figures = remember { List(8) { Figure() } }
    val hands = remember { Hands(now) }
    val last = remember { longArrayOf(now) }
    // To save the battery, a new minute is simply there. So is one that came while nobody could see the clock.
    val lately = now - last[0] in 0..(if (Thrift.on) 0 else 61_000) && Snapshot.withoutReadObservation { motion.telling }
    LaunchedEffect(now) { last[0] = now }
    val turns = stage.turns
    val hour = hour(now)
    val came = remember { intArrayOf(0) }
    // Only for somebody who sees all of the clock, or is about to. Otherwise the new hour is simply there.
    val acts = remember(hour) {
        Snapshot.withoutReadObservation {
            choices.hourly && !Thrift.on && ValueAnimator.areAnimatorsEnabled() && choices.hour.let { it != 0 && it != hour } &&
                turns.knows(wish.said) && !motion.settingsOpen && !motion.lookOpen && (motion.telling || came[0] != arrivals)
        }.also { if (it && !lately) turns.ready(wish.said) }
    }
    LaunchedEffect(arrivals) { came[0] = arrivals }
    LaunchedEffect(hour) {
        choices.hour = hour
        if (!acts) return@LaunchedEffect
        if (lately || withTimeoutOrNull(600) { snapshotFlow { motion.telling }.first { it } } != null) turns.play(wish.said, after = if (lately) 3 * NEXT + SINKS else 0)
        else turns.drop()
    }
    LaunchedEffect(turns.asked) { if (turns.asked > 0 && turns.knows(wish.said)) turns.play(wish.said, there = true) }
    LaunchedEffect(now) { hands.turn(now, lately) }
    LaunchedEffect(form) { if (form.places.isNotEmpty()) settling.become(form.rest, lately) }
    val places = remember(form) { List(figures.size) { i -> form.places.find { it.slot == i } } }
    figures.forEachIndexed { i, figure ->
        val place = places[i]
        LaunchedEffect(place, if (acts && i < 4) hour else 0) {
            if (form.places.isNotEmpty()) figure.become(place, lately, after = (3 - i).coerceAtLeast(0) * NEXT, waits = i < 4 && turns.waits, acts = i < 4 && turns.acts)
        }
    }
    val style = choices.fill
    // These can be seen through already. What the seconds fill them with cannot.
    val hollow = style == Fill.Outline || style == Fill.Glass
    val brush = remember(picture) { Brushes(picture) }
    // Each figure goes behind the subject, or comes back, by itself.
    val behind = List(figures.size) { animateFloatAsState(if (it in depth.behind) 1f else 0f, spring(1f, 300f)) }
    val window = choices.window(picture)
    val out = shown(depth.out)
    val beat = beat(seconds != Seconds.None && !motion.listOpen && !motion.settingsOpen, seconds.glides(face) && !Thrift.on, if (Thrift.on && !seconds.read) 5 else 1)
    val week = remember(now) { Week(context, now) }
    val taped = shown(form.rest.tape != null)
    val weekly = shown(form.rest.week != null)
    val stopped = shown(form.rest.disc != null)
    val weave = remember { Weave() }
    val shade = remember { Path() }
    val falls = remember { Falls() }
    val lies = remember(wish, form) { HashMap<Any, Edges>() }
    // Every weight it goes through takes a moment to make.
    LaunchedEffect(wish.cut.type, seconds) { if (seconds == Seconds.Weight) withContext(Dispatchers.Default) { for (i in 0..WEIGHTS) Cut.of(context, wish.cut.type, wish.cut.type.at(i)) } }
    // The number is punched into the biggest figure there is, the last of them if there are more.
    val target = form.places.filter { it.slot < 4 }.maxWithOrNull(compareBy({ it.size }, { it.slot }))
    val over = picture?.front?.shape?.takeIf { target?.slot in depth.behind }
    // On a disc it has its place, unless something is in front of that.
    val spot = remember(target, seconds, over, now.takeIf { face == Face.Dial && over != null }) {
        if (target == null || seconds != Seconds.Punched || form.rest.disc != null || face.round && over == null) null else roomiest(
            drawn(target.says, wish.cut.type, Hands(now)) ?: wish.cut[target.says].run { Path(path).apply { offset(-middle, 0f) } },
            // What is behind the dock is no place for it.
            ((-40 * stage.dp - target.at.y) / target.size).coerceAtMost(0f),
            small,
            over,
            over?.let { stage.size.under(picture.sharp!!.asAndroidBitmap()) }?.let {
                it.offset(-stage.size.width / 2 - target.at.x, -stage.dockY + 8 * stage.dp - target.at.y)
                RectF(it.left / target.size, it.top / target.size, it.right / target.size, it.bottom / target.size)
            },
        )
    }
    val lit by remember(light) { derivedStateOf { light().lamp > 0 } }
    val near = picture?.near?.takeIf { lit }
    val shine by produceState<Shine?>(null, lit, near, brush) { value = if (lit) Shine(brush, near, near?.let { withContext(Dispatchers.Default) { leaning(it) } }) else null }

    fun said(place: Mark, second: Int) = when (place.says) {
        TENS -> two(second).take(1)
        ONES -> two(second).takeLast(1)
        SPELT -> wish.spelt.getOrElse(second) { "" }
        else -> place.says
    }

    fun turned(figure: Figure, place: Mark, says: String, cut: Cut) = if (figure.leaves) null else turns.shape(place, says, cut, stage, places)

    fun outline(figure: Figure, place: Mark, says: String, cut: Cut, turned: Path?, sweep: Float? = null, fat: Float? = null) =
        figure.draw(place, says, stage, cut, turned ?: place.shape ?: drawn(says, wish.cut.type, hands, sweep, fat))

    /** The clock with what of the photo is in front of it, up to that or [from] there on. */
    @Composable
    fun Figures(until: Boolean, from: Boolean) = Canvas(Modifier.fillMaxSize()) {
        if (stage.size.height == 0f) return@Canvas
        val dp = stage.dp
        brush.out = out.value
        brush.tone = light().far
        change.before?.tone = light().far
        val colours = palette()
        val shines = light().on(colours)
        val second = if (seconds == Seconds.None) 0 else beat.now
        val part = if (seconds == Seconds.None) 0f else beat.part
        val letters = if (seconds == Seconds.Weight) Cut.of(context, wish.cut.type, wish.cut.type.at((part * WEIGHTS).roundToInt())) else wish.cut
        val rest = stage.rest()
        val moved = stage.arriving(false) - stage.up(false)
        val aside = -motion.lateOut(0f) * motion.side * size.width * 1.15f
        val level = stage.spot(Offset(0f, lerp(min(rest.box.bottom, -30 * dp), rest.box.top, part))).y + moved

        val weather = air.now
        val touched = weather.touches
        air.hits.clock.removeAll { if (it.back) until else from }

        fun lies(edge: Edge) {
            falls.run { coat(edge, weather, stage.airy) }
            air.hits.clock += edge
        }

        /** Lets the weather lie on a figure that has just been drawn. It falls off what begins to move by itself. */
        fun stands(figure: Figure, place: Mark, says: String, path: Path, back: Boolean, fat: Float?) {
            if (!touched) return
            val box = RectF().also { path.computeBounds(it, false) }
            val still = if (says == DIAL) hands.still else 0f
            // The same wherever it is and however big, as long as it has the same shape.
            val edges = lies.getOrPut(listOf(place.slot, says, still, fat?.let { (it * WEIGHTS).roundToInt() })) {
                val shape = when {
                    still == null -> Path().apply { addOval(box, Path.Direction.CW) }
                    // Not on the hand that goes on.
                    says == DIAL && seconds == Seconds.Full -> figure.lay(drawn(says, wish.cut.type, hands, null, fat)!!)
                    else -> path
                }
                Edges.of(shape, dp)
            }
            lies(Edge(edges, box.left / dp, box.top / dp, box.width() / dp / edges.wide, back, (place.size / (300 * dp)).coerceAtMost(1f).pow(.6f).coerceAtLeast(.12f)))
        }

        fun draw(back: Boolean) = figures.forEachIndexed { i, figure ->
            val place = (if (figure.started) figure.now else places[i]) ?: return@forEachIndexed
            val under = behind[place.slot].value
            val much = if (!back) 1 - under else if (under > 0) 1f else 0f
            if (much <= 0) return@forEachIndexed
            val says = said(place, second)
            if (says.isEmpty()) return@forEachIndexed
            val fat = if (seconds == Seconds.Weight) part else null
            val sky = says == SUN || says == MOON
            val turned = turned(figure, place, says, letters)
            val path = outline(figure, place, says, letters, turned, if (seconds == Seconds.Full) beat.passed / 60 else null, fat)
            val ink = shines.on(colours.ink(place.hue))
            val inks = if (sky && colours.inks.isNotEmpty()) colours.inks.distinct().map { shines.on(it) } else listOf(ink)
            fun fill(how: Fill = style, alpha: Float = 1f) {
                fill(path, inks, how, colours, stage, brush, alpha, place.size)
                // A window shows nothing before there is ground around it.
                if (window && bare() < 1) fill(path, inks, Fill.Solid, colours, stage, brush, alpha * (1 - bare()), place.size)
            }
            // Small letters are only ever plain.
            if (place.shape != null) {
                small(path, ink, 1f, colours.halo)
                return@forEachIndexed stands(figure, place, says, path, under > .5f, fat)
            }
            faded(much, path, 40 * dp) {
                // The sun sets behind the dock, not below it.
                clipRect(bottom = if (sky) stage.dock else size.height) {
                    when (seconds) {
                        // The date is above it all, so nothing would ever reach it.
                        Seconds.Rise, Seconds.Level -> if (place.slot == DATE) fill() else {
                            fill(alpha = if (hollow) 1f else .42f)
                            clipRect(top = level) { fill(if (hollow) Fill.Solid else style) }
                        }
                        Seconds.Woven -> {
                            // The thinner the letters, the less of a number is in them.
                            fill(alpha = if (hollow) 1f else lerp(.65f, .38f, smooth(3 * dp, 8 * dp, wish.cut.solid(small) * place.size)))
                            drawContext.canvas.nativeCanvas.drawPath(path, weave.paint(small, second, 15 * dp, ink, 1f))
                        }
                        Seconds.Shadow -> {
                            shadow(path, beat.passed / 60, 30 * dp * (place.size / (360 * dp)).coerceIn(.35f, 1f), shade)
                            drawPath(shade.asComposePath(), if (colours.dark) ink else Color.Black, if (colours.dark) .42f else .2f)
                            fill()
                        }
                        else -> fill()
                    }
                    // With colours to spare, the hands of the dial get some.
                    if (says == DIAL && colours.inks.isNotEmpty()) hands.each(wish.cut.type, fat = fat).forEachIndexed { hand, it ->
                        val paint = colours.ink(2 + hand)
                        val plain = window || style == Fill.Solid
                        fill(figure.lay(it), listOf(if (plain) colours.against(paint) else paint), if (plain) Fill.Solid else style, colours, stage, brush, 1f, place.size)
                    }
                    if (seconds == Seconds.Full && sky) rays(figure.point(Offset(0f, -.5f)), place.size / 2, stage.shrunk, second, says == MOON, ink, dp)
                }
                if (turned == null) stands(figure, place, says, path, under > .5f, fat)
                if (seconds == Seconds.Punched && place.slot == target?.slot) {
                    val ground = if (style == Fill.Solid || style == Fill.Window) colours.ground else colours.text
                    val usual = when (says) {
                        DIAL -> Spot(hands.free() - Offset(0f, .5f), .11f)
                        SUN -> Spot(Offset(0f, -.62f), .21f)
                        MOON -> Spot(Offset(-.27f, -.36f), .11f)
                        else -> spot
                    }
                    if (usual != null) figure.count(this, small, second, turns.spot(spot?.at ?: usual.at, place, letters, stage, places), min(spot?.high ?: 1f, usual.high) / small.cap, ground)
                }
            }
        }
        val come = change.come.value
        val front = out.value * (1 - stage.quiet)
        val high = (1 - stands.value).coerceIn(0f, 1f) * (1 - stage.quiet) * (1 - bare()) * (1 - light().lamp)
        if (until) {
            change.before?.picture?.let { haze(it, high * (1 - come)) }
            picture?.let { haze(it, high * come) }
            draw(back = true)
            if (touched) falls.run { touch(weather, stage.airy, air, air.hits.clock.filter { it.back }, colours.dark) }
            change.before?.front(this, stage, front * (1 - come))
            brush.front(this, stage, front * come)
        }
        if (!from) return@Canvas
        draw(back = false)

        val foot = stage.spot(Offset.Zero) + Offset(aside, moved)
        val by = stage.shrunk
        val later = ArrayList<Edge>()
        /** The same for a letter of this [size], or a disc that big, with its foot or its middle at [at]. */
        fun letter(text: String, at: Offset, size: Float) {
            if (!touched) return
            val disc = text == DISCS
            val edges = lies.getOrPut(text to size) { Edges.of(if (disc) Path().apply { addCircle(0f, 0f, size, Path.Direction.CW) } else Path(small[text].path).apply { transform(Matrix().apply { setScale(size, size) }) }, dp) }
            val box = if (disc) RectF(-size, -size, size, size) else RectF().also { small[text].path.computeBounds(it, false) }.run { RectF(left * size, top * size, right * size, bottom * size) }
            later += Edge(edges, (foot.x + (at.x + box.left) * by) / dp, (foot.y + (at.y + box.top) * by) / dp, by, large = if (disc) .22f else .12f)
        }

        withTransform({
            stage.spot(Offset.Zero).let { translate(it.x + aside, it.y + moved) }
            scale(stage.shrunk, stage.shrunk, Offset.Zero)
        }) {
            rest.tape?.let { tape(beat, it, small, colours, dp, taped.value) { text, at, size -> if (taped.value > .5f) letter(text, at, size) } }
            rest.week?.let { week(week, it, small, colours, dp, weekly.value) { text, at, size -> if (weekly.value > .5f) letter(text, at, size) } }
            rest.disc?.invoke(part)?.let { at ->
                drawCircle(colours.ink, DISC * dp * stopped.value, at)
                if (stopped.value > .5f) letter(DISCS, at, DISC * dp)
                count(small, second, at + Offset(0f, 5.8f * dp), 16 * dp, colours.ground, alpha = stopped.value)
            }
        }
        later.forEach(::lies)
    }

    val lamp = shine ?: return Figures(until = true, from = true)

    /** The outline and the colour of all that shines, first what is behind the subject. */
    fun shining(): List<List<Pair<Path, Color>>> {
        val colours = palette()
        return figures.mapIndexedNotNull { i, figure ->
            val place = (if (figure.started) figure.now else places[i])?.takeIf { it.shape == null && it.says != SPELT } ?: return@mapIndexedNotNull null
            val says = said(place, if (place.says == TENS || place.says == ONES) beat.now else 0)
            place.slot to (outline(figure, place, says, wish.cut, turned(figure, place, says, wish.cut)) to Bulb.of(colours.ink(place.hue)).shines)
        }.partition { behind[it.first].value > .5f }.toList().map { all -> all.map { it.second } }
    }

    // It is only worked out again when the figures move, not with every second or when the phone is tilted.
    val figured by rememberUpdatedState(::shining)
    val shed by remember(lamp) { derivedStateOf { if (stage.size.height == 0f) null else figured().let { (behind, before) -> lamp.shed(stage.size, behind, before) } } }

    @Composable
    fun Lit(draw: DrawScope.(Shed, Light, Float) -> Unit) = Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val much = (1 - stage.quiet) * change.come.value
        val shines = light().on(palette())
        if (much > 0 && shines.lamp > 0) shed?.let { draw(it, shines, much) }
    }

    Lit { shed, light, much -> lamp.air(this, light, much, shed) }
    Figures(until = true, from = false)
    if (out.value > 0) Lit { shed, light, much -> lamp.draw(this, stage, light, much * out.value, shed) }
    Figures(until = false, from = true)
}

/** How long a figure takes to leave, and the next one waits for it. */
private const val SINKS = 420
private const val NEXT = 60L

/** From nothing to all of it, or back. */
@Composable
fun shown(on: Boolean) = animateFloatAsState(if (on) 1f else 0f, spring(1f, 400f))

/** How heavy it is after so many of the [WEIGHTS] steps that a minute takes. */
private const val WEIGHTS = 16
private fun Type.at(step: Int) = 100 + (heaviest - 100) * step / WEIGHTS

/** The day the way it is written here, without anything between its parts. */
fun Context.date(now: Long, parts: String): String {
    val locale = resources.configuration.locales[0] ?: Locale.ENGLISH
    return undotted(DateFormat.format(DateFormat.getBestDateTimePattern(locale, parts), now).toString())
}

/** Without its commas and dots, other than the dot between two numbers. */
fun undotted(date: String) = date.replace(Regex("[,،]|(?<!\\d)\\.|\\.(?!\\s?\\d)"), "")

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

/** What goes with the figures, on its way from one layout to the next. */
private class Settling {
    private var from by mutableStateOf(Rest())
    private var to by mutableStateOf(Rest())
    private val way = Animatable(1f)
    var started by mutableStateOf(false)
        private set
    val now get() = way.value.let { if (it == 1f) to else from.towards(to, it) }

    suspend fun become(next: Rest, animate: Boolean) {
        if (animate && started) {
            from = now
            way.snapTo(0f)
            to = next
            way.animateTo(1f, spring(.72f, 220f, .0005f))
        } else {
            started = true
            to = next
            way.snapTo(1f)
        }
    }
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
    /** Whether it is still what it was, on its way out before a turn. */
    var leaves by mutableStateOf(false)
        private set

    val now: Mark?
        get() {
            val to = place ?: return null
            val was = from ?: return to
            val t = moved.value
            if (t == 1f) return to
            return Mark(to.says, lerp(was.at, to.at, t), lerp(was.size, to.size, t), to.lower, to.slot, to.hue, lerp(was.turn, to.turn, t), to.shape)
        }

    /** If a turn [waits] for it, it only leaves: the turn brings it back. While it [acts] in one, it changes there and then. */
    suspend fun become(next: Mark?, animate: Boolean, after: Long, waits: Boolean, acts: Boolean) {
        val was = now
        leaves = waits && animate && started
        if (!animate || !started || acts && was?.says != next?.says) {
            started = true
            from = next
            place = next
            moved.snapTo(1f)
            depth.snapTo(0f)
        } else if (was != null && was.says == next?.says && !waits) {
            moved.snapTo(0f)
            from = was
            place = next
            coroutineScope {
                launch { depth.animateTo(0f, spring(.7f, 200f, .0005f)) }
                moved.animateTo(1f, spring(.72f, 220f, .0005f))
            }
        } else {
            delay(after)
            if (was != null) depth.animateTo(1f, tween(SINKS, easing = FastOutLinearInEasing)) else depth.snapTo(1f)
            from = next
            place = next
            moved.snapTo(1f)
            if (waits) depth.snapTo(0f) else if (next != null) depth.animateTo(0f, spring(.7f, 90f, .0005f))
            leaves = false
        }
    }

    fun draw(at: Mark, says: String, stage: Stage, cut: Cut, shape: Path?): Path {
        val motion = stage.motion
        val small = stage.shrunk
        val foot = Offset(stage.size.width / 2, stage.foot)
        val stand = foot.y + at.at.y * small
        val late = if (at.lower) 0f else 1f
        // Off the top already, it must not sink back into view.
        val sunk = depth.value * (1 - motion.clockOpen().coerceIn(0f, 1f)) * depth(stand, at.size * small, stage.size.height) / small
        val y = at.at.y + sunk - stage.up(!at.lower) + stage.arriving(at.lower)
        val x = at.at.x - motion.lateOut(.04f * (1 - late)) * motion.side * stage.size.width * 1.15f
        // Words that keep changing stay where they begin.
        val from = if (at.says == SPELT) cut[says].wide / 2 * at.size else 0f
        cut.lay(at, says, shape, Offset(foot.x + (x + from) * small, foot.y + y * small), small, matrix, path)
        middle = if (shape == null) cut[says].middle else 0f
        by = at.size * small
        turn = at.turn
        return path
    }

    private var middle = 0f
    private var by = 0f
    private var turn = 0f
    private val point = FloatArray(2)

    /** Puts [shape] where the figure was just drawn. */
    fun lay(shape: Path) = Path().also { shape.transform(matrix, it) }

    /** Where [at] is in it. */
    fun point(at: Offset): Offset {
        point[0] = at.x + middle
        point[1] = at.y
        matrix.mapPoints(point)
        return Offset(point[0], point[1])
    }

    /** Writes a number of this [size] around [at] in it. */
    fun count(scope: DrawScope, cut: Cut, number: Int, at: Offset, size: Float, colour: Color) = point(at).let { middle ->
        scope.rotate(turn, middle) { count(cut, number, middle + Offset(0f, size * by * cut.cap / 2), size * by, colour) }
    }
}
